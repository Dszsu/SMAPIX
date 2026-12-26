using System.Reflection;
using System.Reflection.Emit;
using System.Runtime.Loader;
using HarmonyLib;

namespace SMAPI.LspBootstrap;

internal static class MainActivityHooks
{
    private static string _assembliesDir = string.Empty;
    private static int _smapiStarted;
    private static Assembly? _smapiAssembly;
    private static Type? _cecilModuleDefType;
    private static Type? _cecilReaderParamsType;
    private static MethodInfo? _cecilReadModuleMethod;

    // Dedicated render-thread support (SMAPI 4.5.2.3+)
    private static bool _useRenderThread;
    private static FieldInfo? _fiRenderOnUiThread;
    private static FieldInfo? _fiMainActivityGame1;
    private static FieldInfo? _fiMainActivityIsPaused;
    private static MethodInfo? _miSetImmersive;
    private static MethodInfo? _miGameOnAppPause;
    private static MethodInfo? _miGameOnAppResume;
    private static MethodInfo? _miGame1EmergencyBackup;
    private static MethodInfo? _miEnqueueMainThread;
    private static Action<object>? _callBaseOnPause;
    private static Action<object>? _callBaseOnResume;
    private static MethodInfo? _miGameViewResume;
    private static PropertyInfo? _piGameViewRenderOnUiThread;

    public static void Install(string assembliesDir)
    {
        _assembliesDir = assembliesDir;
        var smapiDllPath = Path.Combine(assembliesDir, "StardewModdingAPI.dll");
        if (!File.Exists(smapiDllPath))
        {
            BootstrapLog.Error($"Cannot install MainActivity hooks: missing {smapiDllPath}");
            return;
        }

        // Load StardewModdingAPI.dll from Stardew Assemblies/ so EarlyConstants.GamePath
        // resolves to assembliesDir via Assembly.GetExecutingAssembly().Location.
        _smapiAssembly = AssemblyLoadContext.Default.LoadFromAssemblyPath(smapiDllPath);
        BootstrapLog.Info($"Loaded SMAPI assembly from {smapiDllPath}");

        var svAsm = AppDomain.CurrentDomain.GetAssemblies()
            .FirstOrDefault(a => string.Equals(a.GetName().Name, "StardewValley", StringComparison.OrdinalIgnoreCase))
            ?? Assembly.Load("StardewValley");
        var mgAsm = AppDomain.CurrentDomain.GetAssemblies()
            .FirstOrDefault(a => string.Equals(a.GetName().Name, "MonoGame.Framework", StringComparison.OrdinalIgnoreCase));

        LogAsmLocation("StardewValley", svAsm);
        LogAsmLocation("MonoGame.Framework", mgAsm);
        LogAsmLocation("StardewModdingAPI", _smapiAssembly);

        var mainActivityType = svAsm.GetType("StardewValley.MainActivity", throwOnError: true)!;
        var onCreatePartTwo = AccessTools.Method(mainActivityType, "OnCreatePartTwo");
        if (onCreatePartTwo == null)
        {
            BootstrapLog.Error("StardewValley.MainActivity.OnCreatePartTwo method not found");
            return;
        }

        var harmony = new Harmony("io.github.dszsu.smapix.bootstrap");
        harmony.Patch(
            onCreatePartTwo,
            prefix: new HarmonyMethod(typeof(MainActivityHooks), nameof(Prefix_OnCreatePartTwo)));

        var checkStorageMigration = AccessTools.Method(mainActivityType, "CheckStorageMigration");
        if (checkStorageMigration != null)
        {
            harmony.Patch(
                checkStorageMigration,
                prefix: new HarmonyMethod(typeof(MainActivityHooks), nameof(Prefix_CheckStorageMigration)));
        }

        var onCreate = mainActivityType.GetMethods(BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic)
            .FirstOrDefault(m => m.Name == "OnCreate" && m.GetParameters().Length == 1);
        if (onCreate != null)
        {
            harmony.Patch(
                onCreate,
                prefix: new HarmonyMethod(typeof(MainActivityHooks), nameof(Prefix_OnCreate_Guard)));
        }

        InstallRenderThreadAndLifecycleHooks(harmony, svAsm, mgAsm, mainActivityType);
        InstallSmapiDiagnosticsAndShims(harmony);
        ModMenuInputAdapter.Install(harmony, svAsm, mgAsm, _smapiAssembly);

        BootstrapLog.Info($"Installed Harmony hooks on StardewValley.MainActivity (renderThread={_useRenderThread})");
    }

    private static void InstallRenderThreadAndLifecycleHooks(
        Harmony harmony,
        Assembly svAsm,
        Assembly? mgAsm,
        Type mainActivityType)
    {
        if (_smapiAssembly == null || mgAsm == null) return;

        var hasAffinity = _smapiAssembly.GetType("StardewModdingAPI.Android.Threading.GameThreadAffinity") != null;
        var hasFullscreenPatch = _smapiAssembly.GetType("StardewModdingAPI.Android.Threading.FullscreenUiThreadPatch") != null;
        var hasSysUiPatch = _smapiAssembly.GetType("StardewModdingAPI.Android.Threading.SystemUiThreadPatch") != null;
        var dispatcherType = _smapiAssembly.GetType("StardewModdingAPI.Android.Threading.AsyncTaskDispatcher");
        _miEnqueueMainThread = dispatcherType?.GetMethod(
            "EnqueueMainThread",
            BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Static,
            null,
            new[] { typeof(Task), typeof(string) },
            null);

        if (!hasAffinity || !hasFullscreenPatch || !hasSysUiPatch || _miEnqueueMainThread == null)
        {
            BootstrapLog.Info($"SMAPI render-thread prerequisites missing (affinity={hasAffinity}, fullscreen={hasFullscreenPatch}, sysui={hasSysUiPatch}, queue={_miEnqueueMainThread != null}); keeping RenderOnUIThread=true");
            return;
        }

        var androidGameActivityType = mgAsm.GetType("Microsoft.Xna.Framework.AndroidGameActivity");
        var gameViewType = mgAsm.GetType("Microsoft.Xna.Framework.MonoGameAndroidGameView");
        _fiRenderOnUiThread = androidGameActivityType?.GetField("RenderOnUIThread", BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic);
        _piGameViewRenderOnUiThread = gameViewType?.GetProperty("RenderOnUIThread", BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic);
        _miGameViewResume = gameViewType?.GetMethod("Resume", BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic, null, Type.EmptyTypes, null);
        var gameViewRun = gameViewType?.GetMethod("Run", BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic, null, Type.EmptyTypes, null);

        if (_fiRenderOnUiThread == null || gameViewRun == null || _miGameViewResume == null || _piGameViewRenderOnUiThread == null)
        {
            BootstrapLog.Warn("MonoGame RenderOnUIThread members not found; keeping RenderOnUIThread=true");
            return;
        }

        _useRenderThread = true;

        // Exact equivalent of upstream RenderThreadTool.Apply: call Resume() before Run() when RenderOnUIThread=false
        harmony.Patch(
            gameViewRun,
            prefix: new HarmonyMethod(typeof(MainActivityHooks), nameof(Prefix_GameViewRun)));

        // Move MainActivity.OnPause / OnResume game callbacks off the Android UI thread
        try
        {
            _fiMainActivityGame1 = AccessTools.Field(mainActivityType, "_game1");
            _fiMainActivityIsPaused = AccessTools.Field(mainActivityType, "isPaused");
            _miSetImmersive = AccessTools.Method(mainActivityType, "SetImmersive", Type.EmptyTypes);
            var game1Type = svAsm.GetType("StardewValley.Game1");
            _miGameOnAppPause = _fiMainActivityGame1?.FieldType.GetMethod("OnAppPause", BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic, null, Type.EmptyTypes, null);
            _miGameOnAppResume = _fiMainActivityGame1?.FieldType.GetMethod("OnAppResume", BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic, null, Type.EmptyTypes, null);
            _miGame1EmergencyBackup = game1Type?.GetMethod("emergencyBackup", BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic, null, Type.EmptyTypes, null);

            var baseOnPause = androidGameActivityType?.GetMethod("OnPause", BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic, null, Type.EmptyTypes, null);
            var baseOnResume = androidGameActivityType?.GetMethod("OnResume", BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic, null, Type.EmptyTypes, null);
            var mainOnPause = mainActivityType.GetMethod("OnPause", BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.DeclaredOnly, null, Type.EmptyTypes, null);
            var mainOnResume = mainActivityType.GetMethod("OnResume", BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.DeclaredOnly, null, Type.EmptyTypes, null);

            if (baseOnPause != null && mainOnPause != null)
            {
                _callBaseOnPause = BuildNonVirtualVoidCall(baseOnPause);
                harmony.Patch(mainOnPause, prefix: new HarmonyMethod(typeof(MainActivityHooks), nameof(Prefix_MainActivityOnPause)));
            }
            if (baseOnResume != null && mainOnResume != null)
            {
                _callBaseOnResume = BuildNonVirtualVoidCall(baseOnResume);
                harmony.Patch(mainOnResume, prefix: new HarmonyMethod(typeof(MainActivityHooks), nameof(Prefix_MainActivityOnResume)));
            }

            BootstrapLog.Info($"RenderThread lifecycle patches installed (onPause={_callBaseOnPause != null}, onResume={_callBaseOnResume != null})");
        }
        catch (Exception ex)
        {
            BootstrapLog.Warn($"Lifecycle thread dispatch patch skipped: {ex.Message}");
        }
    }

    private static Action<object> BuildNonVirtualVoidCall(MethodInfo baseMethod)
    {
        var dm = new DynamicMethod(
            "NonVirt_" + baseMethod.Name,
            typeof(void),
            new[] { typeof(object) },
            typeof(MainActivityHooks).Module,
            skipVisibility: true);
        var il = dm.GetILGenerator();
        il.Emit(OpCodes.Ldarg_0);
        if (baseMethod.DeclaringType != null)
        {
            il.Emit(OpCodes.Castclass, baseMethod.DeclaringType);
        }
        il.Emit(OpCodes.Call, baseMethod);
        il.Emit(OpCodes.Ret);
        return (Action<object>)dm.CreateDelegate(typeof(Action<object>));
    }

    private static void EnqueueOnGameThread(Action callback, string label)
    {
        if (_miEnqueueMainThread == null)
        {
            callback();
            return;
        }
        try
        {
            var task = new Task(callback);
            _miEnqueueMainThread.Invoke(null, new object?[] { task, label });
        }
        catch (Exception ex)
        {
            BootstrapLog.Error($"EnqueueOnGameThread({label}) failed: {ex.Message}");
        }
    }

    private static bool Prefix_OnCreate_Guard()
    {
        if (Volatile.Read(ref _smapiStarted) == 1)
        {
            BootstrapLog.Warn("MainActivity.OnCreate invoked after SMAPI already started; killing process for clean restart");
            try
            {
                var monoAndroid = AppDomain.CurrentDomain.GetAssemblies()
                    .FirstOrDefault(a => string.Equals(a.GetName().Name, "Mono.Android", StringComparison.OrdinalIgnoreCase));
                var procType = monoAndroid?.GetType("Android.OS.Process");
                var myPid = procType?.GetMethod("MyPid", BindingFlags.Public | BindingFlags.Static, null, Type.EmptyTypes, null);
                var killProc = procType?.GetMethod("KillProcess", BindingFlags.Public | BindingFlags.Static, null, new[] { typeof(int) }, null);
                if (myPid != null && killProc != null)
                {
                    var pid = (int)myPid.Invoke(null, null)!;
                    killProc.Invoke(null, new object[] { pid });
                    return false;
                }
            }
            catch (Exception ex)
            {
                BootstrapLog.Error($"KillProcess guard failed: {ex.Message}");
            }
            Environment.Exit(0);
            return false;
        }
        return true;
    }

    private static void Prefix_GameViewRun(object __instance)
    {
        try
        {
            if (_piGameViewRenderOnUiThread?.GetValue(__instance) is false)
            {
                BootstrapLog.Info("RenderThreadTool: Resume() before MonoGameAndroidGameView.Run()");
                _miGameViewResume?.Invoke(__instance, null);
            }
        }
        catch (Exception ex)
        {
            BootstrapLog.Error($"Prefix_GameViewRun failed: {ex.Message}");
        }
    }

    private static bool Prefix_MainActivityOnPause(object __instance)
    {
        if (_callBaseOnPause == null) return true;
        try
        {
            _fiMainActivityIsPaused?.SetValue(__instance, true);
            var game = _fiMainActivityGame1?.GetValue(__instance);
            EnqueueOnGameThread(() =>
            {
                try
                {
                    if (game != null) _miGameOnAppPause?.Invoke(game, null);
                    _miGame1EmergencyBackup?.Invoke(null, null);
                }
                catch (Exception ex)
                {
                    BootstrapLog.Error($"Async OnPause game callback error: {ex.Message}");
                }
            }, "MainActivity.OnPause");
            _callBaseOnPause(__instance);
            return false;
        }
        catch (Exception ex)
        {
            BootstrapLog.Error($"Prefix_MainActivityOnPause fallback: {ex.Message}");
            return true;
        }
    }

    private static bool Prefix_MainActivityOnResume(object __instance)
    {
        if (_callBaseOnResume == null) return true;
        try
        {
            _callBaseOnResume(__instance);
            var game = _fiMainActivityGame1?.GetValue(__instance);
            EnqueueOnGameThread(() =>
            {
                try
                {
                    if (game != null) _miGameOnAppResume?.Invoke(game, null);
                }
                catch (Exception ex)
                {
                    BootstrapLog.Error($"Async OnResume game callback error: {ex.Message}");
                }
            }, "MainActivity.OnResume");
            _miSetImmersive?.Invoke(__instance, null);
            _fiMainActivityIsPaused?.SetValue(__instance, false);
            return false;
        }
        catch (Exception ex)
        {
            BootstrapLog.Error($"Prefix_MainActivityOnResume fallback: {ex.Message}");
            return true;
        }
    }

    private static void LogAsmLocation(string label, Assembly? asm)
    {
        if (asm == null)
        {
            BootstrapLog.Warn($"AsmLocation[{label}]: <not loaded>");
            return;
        }
        string loc = "<err>";
        string fqn = "<err>";
        try { loc = asm.Location ?? "<null>"; } catch (Exception ex) { loc = $"<ex:{ex.Message}>"; }
        try { fqn = asm.Modules.FirstOrDefault()?.FullyQualifiedName ?? "<null>"; } catch (Exception ex) { fqn = $"<ex:{ex.Message}>"; }
        BootstrapLog.Info($"AsmLocation[{label}]: Location='{loc}', ManifestFQN='{fqn}'");
    }

    private static void InstallSmapiDiagnosticsAndShims(Harmony harmony)
    {
        if (_smapiAssembly == null) return;

        TaskScheduler.UnobservedTaskException += (_, e) =>
        {
            BootstrapLog.Error($"UnobservedTaskException: {e.Exception}");
        };

        try
        {
            // Fix PlatformAssemblyMap module loading when StardewValley.dll / MonoGame.Framework.dll
            // were loaded from Xamarin AssemblyStore instead of Stardew Assemblies/ directory
            var pamType = _smapiAssembly.GetType("StardewModdingAPI.Framework.ModLoading.PlatformAssemblyMap");
            var pamNested = pamType?.GetNestedType("<>c", BindingFlags.NonPublic);
            var modLoaderSelector = pamNested?.GetMethods(BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Instance | BindingFlags.Static)
                .FirstOrDefault(m =>
                    m.ReturnType.FullName == "Mono.Cecil.ModuleDefinition" &&
                    m.GetParameters().Length == 1 &&
                    m.GetParameters()[0].ParameterType == typeof(Assembly));
            if (modLoaderSelector != null)
            {
                var cecilAsm = modLoaderSelector.ReturnType.Assembly;
                _cecilModuleDefType = modLoaderSelector.ReturnType;
                _cecilReaderParamsType = cecilAsm.GetType("Mono.Cecil.ReaderParameters");
                if (_cecilModuleDefType != null && _cecilReaderParamsType != null)
                {
                    _cecilReadModuleMethod = _cecilModuleDefType.GetMethod(
                        "ReadModule",
                        BindingFlags.Public | BindingFlags.Static,
                        null,
                        new[] { typeof(string), _cecilReaderParamsType },
                        null);
                }

                harmony.Patch(
                    modLoaderSelector,
                    prefix: new HarmonyMethod(typeof(MainActivityHooks), nameof(Prefix_PlatformAssemblyMapReadModule)));
                BootstrapLog.Info($"Patched PlatformAssemblyMap selector: {modLoaderSelector.Name} (Cecil asm={cecilAsm.GetName().Version})");
            }
            else
            {
                BootstrapLog.Warn("PlatformAssemblyMap<>c ModuleDefinition selector not found");
            }

            // Capture silent background exceptions in SCore.LoadMods / InitializeBeforeFirstAssetLoaded
            var sCoreType = _smapiAssembly.GetType("StardewModdingAPI.Framework.SCore");
            if (sCoreType != null)
            {
                var finMethod = AccessTools.Method(typeof(MainActivityHooks), nameof(Finalizer_LogException));
                foreach (var name in new[] { "LoadMods", "InitializeBeforeFirstAssetLoaded", "OnGameUpdateForModLoader" })
                {
                    var m = AccessTools.Method(sCoreType, name);
                    if (m != null)
                    {
                        harmony.Patch(m, finalizer: new HarmonyMethod(finMethod));
                    }
                }
                BootstrapLog.Info("Installed SCore diagnostic finalizers");
            }
        }
        catch (Exception ex)
        {
            BootstrapLog.Error($"InstallSmapiDiagnosticsAndShims failed: {ex}");
        }
    }

    private static object? ReadCecilModuleInMemory(string path)
    {
        if (_cecilReadModuleMethod == null || _cecilReaderParamsType == null) return null;
        var rp = Activator.CreateInstance(_cecilReaderParamsType)!;
        _cecilReaderParamsType.GetProperty("InMemory")?.SetValue(rp, true);
        return _cecilReadModuleMethod.Invoke(null, new[] { path, rp });
    }

    // Handles Assembly.Modules.Single().FullyQualifiedName returning <Unknown> or APK-internal path
    // when game/MonoGame assemblies are loaded from Xamarin AssemblyStore instead of disk.
    private static bool Prefix_PlatformAssemblyMapReadModule(Assembly assembly, ref object __result)
    {
        try
        {
            var fqn = assembly.Modules.FirstOrDefault()?.FullyQualifiedName ?? string.Empty;
            var candidate = Path.Combine(_assembliesDir, fqn);
            BootstrapLog.Info($"PlatformAssemblyMap resolving '{assembly.GetName().Name}': fqn='{fqn}', candidate='{candidate}', exists={File.Exists(candidate)}");
            if (File.Exists(candidate))
            {
                var loaded = ReadCecilModuleInMemory(candidate);
                if (loaded != null) { __result = loaded; return false; }
            }

            var shortName = assembly.GetName().Name + ".dll";
            var fallback = Path.Combine(_assembliesDir, shortName);
            BootstrapLog.Warn($"PlatformAssemblyMap fallback for '{assembly.GetName().Name}': '{fallback}', exists={File.Exists(fallback)}");
            if (File.Exists(fallback))
            {
                var loaded = ReadCecilModuleInMemory(fallback);
                if (loaded != null) { __result = loaded; return false; }
            }
        }
        catch (Exception ex)
        {
            BootstrapLog.Error($"Prefix_PlatformAssemblyMapReadModule error: {ex}");
        }
        return true;
    }

    private static Exception? Finalizer_LogException(MethodBase __originalMethod, Exception? __exception)
    {
        if (__exception != null)
        {
            BootstrapLog.Error($"Exception inside {__originalMethod.DeclaringType?.Name}.{__originalMethod.Name}: {__exception}");
        }
        return __exception;
    }

    // Bypass legacy /sdcard/StardewValley migration prompt blocking SMAPI boot if desired,
    // returning false lets OnCreate run OnCreatePartTwo immediately unless user has unmigrated legacy data.
    private static bool Prefix_CheckStorageMigration(ref bool __result)
    {
        return true; // Run official check; OnCreatePartTwo hook captures after migration too
    }

    private static bool Prefix_OnCreatePartTwo(object __instance)
    {
        if (Interlocked.Exchange(ref _smapiStarted, 1) == 1)
        {
            BootstrapLog.Warn("Prefix_OnCreatePartTwo called more than once");
            return false;
        }

        try
        {
            BootstrapLog.Info($"Entering Prefix_OnCreatePartTwo -> launching SMAPI (useRenderThread={_useRenderThread})");
            var svAsm = __instance.GetType().Assembly;

            // 0. Switch MonoGame game loop off the Android UI thread on SMAPI 4.5.2.3+
            if (_useRenderThread && _fiRenderOnUiThread != null)
            {
                _fiRenderOnUiThread.SetValue(__instance, false);
                BootstrapLog.Info("Set AndroidGameActivity.RenderOnUIThread = false");
            }

            // 1. MobileDisplay.SetupDisplaySettings()
            var mobileDisplay = svAsm.GetType("StardewValley.Mobile.MobileDisplay");
            AccessTools.Method(mobileDisplay, "SetupDisplaySettings")?.Invoke(null, null);

            // 2. MainActivity.SetPaddingForMenus()
            AccessTools.Method(__instance.GetType(), "SetPaddingForMenus")?.Invoke(__instance, null);

            // 3. StardewModdingAPI.Program.Main(Array.Empty<string>())
            var programType = _smapiAssembly?.GetType("StardewModdingAPI.Program", throwOnError: true)
                ?? throw new InvalidOperationException("StardewModdingAPI.Program not found");
            var mainMethod = AccessTools.Method(programType, "Main", new[] { typeof(string[]) })
                ?? throw new InvalidOperationException("StardewModdingAPI.Program.Main(string[]) not found");

            mainMethod.Invoke(null, new object[] { Array.Empty<string>() });

            // 4. Populate MainActivity._game1 from GameRunner.instance.gamePtr cleanly
            var gameRunnerType = svAsm.GetType("StardewValley.GameRunner");
            var grInstance = AccessTools.Field(gameRunnerType, "instance")?.GetValue(null);
            var gamePtr = grInstance != null
                ? AccessTools.Field(gameRunnerType, "gamePtr")?.GetValue(grInstance)
                : null;
            if (gamePtr != null)
            {
                AccessTools.Field(__instance.GetType(), "_game1")?.SetValue(__instance, gamePtr);
            }

            // 5. Run MainActivity.DoLicenseCheck() just like official OnCreatePartTwo
            AccessTools.Method(__instance.GetType(), "DoLicenseCheck")?.Invoke(__instance, null);

            BootstrapLog.Info("SMAPI Program.Main launched inside MainActivity.OnCreatePartTwo!");
            return false;
        }
        catch (Exception ex)
        {
            BootstrapLog.Error($"Failed inside Prefix_OnCreatePartTwo: {ex}");
            // Fallback to vanilla OnCreatePartTwo if SMAPI threw before setting up GameRunner
            return true;
        }
    }
}
