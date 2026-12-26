using System.IO.Compression;
using System.Text.Json;
using System.Text.Json.Nodes;
using Mono.Cecil;
using Mono.Cecil.Cil;

namespace SMAPI.LspBootstrap;

internal static class SmapiZipExtractor
{
    public static bool EnsureSmapiExtracted(
        string smapiZipPath,
        string assembliesDir,
        string smapiZipStamp,
        string gameVersionName = "1.6.15.3",
        string externalFilesDir = "",
        string smapixVersionName = "0.1.0",
        int smapixVersionCode = 1)
    {
        if (string.IsNullOrEmpty(smapiZipPath) || !File.Exists(smapiZipPath))
        {
            BootstrapLog.Warn($"SMAPI zip not found at {smapiZipPath}");
            return false;
        }

        Directory.CreateDirectory(assembliesDir);
        var smapiDllPath = Path.Combine(assembliesDir, "StardewModdingAPI.dll");
        var stampFile = Path.Combine(assembliesDir, ".smapi_stamp");
        var metaFile = ResolveSmapiMetaPath(assembliesDir);
        var effectiveVersion = NormalizeVersionString(gameVersionName);
        var effectiveHostVersion = NormalizeVersionString(smapixVersionName, "0.1.0");
        var effectiveHostBuild = smapixVersionCode > 0 ? smapixVersionCode : 1;
        var effectiveExternalDir = ResolveExternalFilesDir(externalFilesDir, assembliesDir);
        var actualStamp = (string.IsNullOrEmpty(smapiZipStamp)
            ? BuildFileStamp(smapiZipPath)
            : smapiZipStamp) + "|" + effectiveVersion + "|" + effectiveHostVersion + "|" + effectiveHostBuild;

        if (File.Exists(stampFile) && File.Exists(smapiDllPath))
        {
            var existing = File.ReadAllText(stampFile).Trim();
            if (existing == actualStamp)
            {
                BootstrapLog.Info("SMAPI assemblies up-to-date in Stardew Assemblies");
                PatchSmapiCompatibilityIfNeeded(smapiDllPath, assembliesDir, effectiveVersion, effectiveHostVersion, effectiveHostBuild);
                if (!File.Exists(metaFile) || !MetaHasExtendedFields(metaFile))
                {
                    WriteSmapiMetaBestEffort(smapiDllPath, assembliesDir, metaFile, smapiZipPath);
                }
                EnsureSmapiSettingsPresent(smapiZipPath, effectiveExternalDir);
                return true;
            }
        }

        BootstrapLog.Info($"Extracting SMAPI archive from {smapiZipPath} -> {assembliesDir}");
        using var zip = ZipFile.OpenRead(smapiZipPath);

        // Locate root folder inside zip containing StardewModdingAPI.dll (handles both root & SMAPI-Android-x.x.x.x/ prefix)
        var smapiEntry = zip.Entries.FirstOrDefault(e =>
            e.Name.Equals("StardewModdingAPI.dll", StringComparison.OrdinalIgnoreCase));
        if (smapiEntry == null)
        {
            BootstrapLog.Error("Invalid SMAPI zip: StardewModdingAPI.dll not found inside archive");
            return false;
        }

        var fullEntry = smapiEntry.FullName.Replace('\\', '/');
        var slashIdx = fullEntry.LastIndexOf('/');
        var prefix = slashIdx >= 0 ? fullEntry[..(slashIdx + 1)] : string.Empty;

        int extracted = 0;
        int smapiSettingsFiles = 0;
        string? versionJsonContent = null;
        foreach (var entry in zip.Entries)
        {
            var norm = entry.FullName.Replace('\\', '/');
            if (string.IsNullOrEmpty(entry.Name) || norm.EndsWith('/')) continue;

            if (norm.EndsWith("/SMAPI.version.json", StringComparison.OrdinalIgnoreCase) ||
                norm.Equals("SMAPI.version.json", StringComparison.OrdinalIgnoreCase))
            {
                using var vr = new StreamReader(entry.Open());
                versionJsonContent = vr.ReadToEnd();
            }

            if (TryExtractSmapiDataEntry(entry, norm, effectiveExternalDir))
            {
                smapiSettingsFiles++;
                continue;
            }

            if (!string.IsNullOrEmpty(prefix) && !norm.StartsWith(prefix, StringComparison.OrdinalIgnoreCase)) continue;

            var relPath = string.IsNullOrEmpty(prefix) ? norm : norm[prefix.Length..];
            if (string.IsNullOrEmpty(relPath) || relPath.Contains("..")) continue;

            // Preserve user's existing smapi-internal/config.json if already configured
            var outPath = Path.Combine(assembliesDir, relPath.Replace('/', Path.DirectorySeparatorChar));
            if (relPath.Equals("smapi-internal/config.json", StringComparison.OrdinalIgnoreCase) && File.Exists(outPath))
            {
                continue;
            }

            Directory.CreateDirectory(Path.GetDirectoryName(outPath)!);
            entry.ExtractToFile(outPath, overwrite: true);
            extracted++;
        }

        BootstrapLog.Info($"Extracted {extracted} SMAPI files into {assembliesDir} ({smapiSettingsFiles} .smapi data entries processed)");
        PatchSmapiCompatibilityIfNeeded(smapiDllPath, assembliesDir, effectiveVersion, effectiveHostVersion, effectiveHostBuild);
        WriteSmapiMetaBestEffort(smapiDllPath, assembliesDir, metaFile, null, versionJsonContent);
        File.WriteAllText(stampFile, actualStamp);
        return File.Exists(smapiDllPath);
    }

    private static string ResolveExternalFilesDir(string externalFilesDir, string assembliesDir)
    {
        if (!string.IsNullOrWhiteSpace(externalFilesDir)) return externalFilesDir;
        var parent = Path.GetDirectoryName(assembliesDir.TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar));
        return string.IsNullOrEmpty(parent) ? assembliesDir : parent;
    }

    private static void EnsureSmapiSettingsPresent(string smapiZipPath, string externalFilesDir)
    {
        try
        {
            var settingsPath = Path.Combine(externalFilesDir, ".smapi", "settings.json");
            if (File.Exists(settingsPath)) return;
            using var zip = ZipFile.OpenRead(smapiZipPath);
            foreach (var entry in zip.Entries)
            {
                var norm = entry.FullName.Replace('\\', '/');
                if (string.IsNullOrEmpty(entry.Name) || norm.EndsWith('/')) continue;
                TryExtractSmapiDataEntry(entry, norm, externalFilesDir);
            }
        }
        catch (Exception ex)
        {
            BootstrapLog.Warn($"EnsureSmapiSettingsPresent skipped: {ex.Message}");
        }
    }

    private static bool TryExtractSmapiDataEntry(ZipArchiveEntry entry, string normalizedPath, string externalFilesDir)
    {
        string? relUnderSmapi = null;
        if (normalizedPath.StartsWith(".smapi/", StringComparison.OrdinalIgnoreCase))
        {
            relUnderSmapi = normalizedPath[".smapi/".Length..];
        }
        else
        {
            var idx = normalizedPath.IndexOf("/.smapi/", StringComparison.OrdinalIgnoreCase);
            if (idx >= 0) relUnderSmapi = normalizedPath[(idx + "/.smapi/".Length)..];
        }

        if (string.IsNullOrEmpty(relUnderSmapi) || relUnderSmapi.Contains("..")) return false;

        var targetDir = Path.Combine(externalFilesDir, ".smapi");
        var outPath = Path.Combine(targetDir, relUnderSmapi.Replace('/', Path.DirectorySeparatorChar));
        Directory.CreateDirectory(Path.GetDirectoryName(outPath)!);

        if (relUnderSmapi.Equals("settings.json", StringComparison.OrdinalIgnoreCase))
        {
            using var sr = new StreamReader(entry.Open());
            var templateJson = sr.ReadToEnd();
            MergeAndWriteSettingsJson(outPath, templateJson);
            return true;
        }

        // Preserve other user-created files under .smapi/ if they already exist
        if (!File.Exists(outPath))
        {
            entry.ExtractToFile(outPath, overwrite: true);
        }
        return true;
    }

    private static void MergeAndWriteSettingsJson(string outPath, string templateJson)
    {
        try
        {
            var templateNode = JsonNode.Parse(templateJson, documentOptions: new JsonDocumentOptions
            {
                AllowTrailingCommas = true,
                CommentHandling = JsonCommentHandling.Skip
            }) as JsonObject;
            if (templateNode == null)
            {
                if (!File.Exists(outPath))
                {
                    File.WriteAllText(outPath, templateJson);
                }
                return;
            }

            JsonObject merged = templateNode;
            if (File.Exists(outPath))
            {
                try
                {
                    var existingText = File.ReadAllText(outPath);
                    var existingNode = JsonNode.Parse(existingText, documentOptions: new JsonDocumentOptions
                    {
                        AllowTrailingCommas = true,
                        CommentHandling = JsonCommentHandling.Skip
                    }) as JsonObject;

                    if (existingNode != null)
                    {
                        merged = MergeJsonObjects(templateNode, existingNode);
                        File.Copy(outPath, outPath + ".bak", overwrite: true);
                    }
                    else
                    {
                        File.Copy(outPath, outPath + ".bak", overwrite: true);
                    }
                }
                catch (Exception ex)
                {
                    BootstrapLog.Warn($"Existing .smapi/settings.json unparseable, backing up and resetting: {ex.Message}");
                    try { File.Copy(outPath, outPath + ".bak", overwrite: true); } catch { }
                }
            }

            var tmpPath = outPath + ".tmp";
            var jsonOut = merged.ToJsonString(new JsonSerializerOptions { WriteIndented = true });
            File.WriteAllText(tmpPath, jsonOut);
            File.Move(tmpPath, outPath, overwrite: true);
            BootstrapLog.Info($"Merged .smapi/settings.json -> {outPath}");
        }
        catch (Exception ex)
        {
            BootstrapLog.Warn($"MergeAndWriteSettingsJson failed: {ex.Message}");
        }
    }

    private static JsonObject MergeJsonObjects(JsonObject templateObj, JsonObject userObj)
    {
        var result = new JsonObject();
        foreach (var kv in templateObj)
        {
            if (userObj.TryGetPropertyValue(kv.Key, out var userVal))
            {
                if (kv.Value is JsonObject tChild && userVal is JsonObject uChild)
                {
                    result[kv.Key] = MergeJsonObjects(tChild, uChild);
                }
                else if (kv.Value == null || userVal == null)
                {
                    result[kv.Key] = userVal?.DeepClone();
                }
                else if (kv.Value.GetValueKind() == userVal.GetValueKind())
                {
                    result[kv.Key] = userVal.DeepClone();
                }
                else
                {
                    result[kv.Key] = kv.Value.DeepClone();
                }
            }
            else
            {
                result[kv.Key] = kv.Value?.DeepClone();
            }
        }

        // Preserve user-only keys not in template
        foreach (var kv in userObj)
        {
            if (!result.ContainsKey(kv.Key))
            {
                result[kv.Key] = kv.Value?.DeepClone();
            }
        }
        return result;
    }

    private static string ResolveSmapiMetaPath(string assembliesDir)
    {
        var filesDir = Path.GetDirectoryName(assembliesDir.TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar));
        return string.IsNullOrEmpty(filesDir)
            ? Path.Combine(assembliesDir, ".smapi_meta")
            : Path.Combine(filesDir, "smapix", ".smapi_meta");
    }

    private static bool MetaHasExtendedFields(string metaFile)
    {
        try
        {
            var text = File.ReadAllText(metaFile);
            return text.Contains("commit=", StringComparison.Ordinal);
        }
        catch { return false; }
    }

    private static void WriteSmapiMetaBestEffort(
        string smapiDllPath,
        string assembliesDir,
        string metaFile,
        string? smapiZipPath = null,
        string? versionJsonContent = null)
    {
        try
        {
            if (!File.Exists(smapiDllPath)) return;
            var resolver = new DefaultAssemblyResolver();
            resolver.AddSearchDirectory(assembliesDir);
            using var smapiAsm = AssemblyDefinition.ReadAssembly(
                smapiDllPath,
                new ReaderParameters { AssemblyResolver = resolver, ReadSymbols = false });
            var module = smapiAsm.MainModule;

            var earlyConstants = module.GetType("StardewModdingAPI.EarlyConstants");
            var versionVal = earlyConstants?.Fields
                .FirstOrDefault(f => f.Name == "RawApiVersionForAndroid")
                ?.Constant as string
                ?? earlyConstants?.Fields
                    .FirstOrDefault(f => f.Name == "RawApiVersion")
                    ?.Constant as string
                ?? string.Empty;

            var legacyBuild = module.GetType("StardewModdingAPI.Mobile.SMAPIAndroidBuild");
            var buildCodeVal = legacyBuild?.Fields
                .FirstOrDefault(f => f.Name == "BuildCode")
                ?.Constant?.ToString()
                ?? string.Empty;

            string commitLabel = string.Empty;
            string buildTimestamp = string.Empty;
            string buildType = string.Empty;

            var androidBuildInfo = module.GetType("StardewModdingAPI.Android.AndroidBuildInfo");
            if (androidBuildInfo != null)
            {
                var commitHash = androidBuildInfo.Fields.FirstOrDefault(f => f.Name == "CommitHash")?.Constant as string ?? string.Empty;
                var isDirty = androidBuildInfo.Fields.FirstOrDefault(f => f.Name == "IsDirty")?.Constant is true;
                if (!string.IsNullOrEmpty(commitHash))
                {
                    commitLabel = isDirty ? $"{commitHash}-dirty" : commitHash;
                }
                buildTimestamp = androidBuildInfo.Fields.FirstOrDefault(f => f.Name == "BuildTimestamp")?.Constant?.ToString() ?? string.Empty;
                buildType = androidBuildInfo.Fields.FirstOrDefault(f => f.Name == "BuildType")?.Constant as string ?? string.Empty;
            }

            if (string.IsNullOrEmpty(versionJsonContent) && !string.IsNullOrEmpty(smapiZipPath) && File.Exists(smapiZipPath))
            {
                try
                {
                    using var zip = ZipFile.OpenRead(smapiZipPath);
                    var vjEntry = zip.Entries.FirstOrDefault(e => e.Name.Equals("SMAPI.version.json", StringComparison.OrdinalIgnoreCase));
                    if (vjEntry != null)
                    {
                        using var sr = new StreamReader(vjEntry.Open());
                        versionJsonContent = sr.ReadToEnd();
                    }
                }
                catch { }
            }

            if (!string.IsNullOrEmpty(versionJsonContent))
            {
                try
                {
                    using var doc = JsonDocument.Parse(versionJsonContent);
                    var root = doc.RootElement;
                    if (string.IsNullOrEmpty(versionVal) && root.TryGetProperty("Version", out var vp))
                        versionVal = vp.GetString() ?? string.Empty;
                    if (string.IsNullOrEmpty(commitLabel) && root.TryGetProperty("Commit", out var cp))
                        commitLabel = cp.GetString() ?? string.Empty;
                    if (string.IsNullOrEmpty(buildTimestamp) && root.TryGetProperty("BuildTimestamp", out var btp))
                        buildTimestamp = btp.ToString();
                    if (string.IsNullOrEmpty(buildType) && root.TryGetProperty("BuildType", out var btyp))
                        buildType = btyp.GetString() ?? string.Empty;
                }
                catch { }
            }

            var dir = Path.GetDirectoryName(metaFile);
            if (!string.IsNullOrEmpty(dir)) Directory.CreateDirectory(dir);
            File.WriteAllText(
                metaFile,
                $"version={versionVal}\nbuildCode={buildCodeVal}\ncommit={commitLabel}\nbuildTimestamp={buildTimestamp}\nbuildType={buildType}\n");
            BootstrapLog.Info($"Wrote SMAPI meta: version='{versionVal}', commit='{commitLabel}', buildType='{buildType}', buildCode='{buildCodeVal}'");
        }
        catch (Exception ex)
        {
            BootstrapLog.Warn($"WriteSmapiMetaBestEffort skipped: {ex.Message}");
        }
    }

    private static string NormalizeVersionString(string? raw, string fallback = "1.6.15.3")
    {
        if (string.IsNullOrWhiteSpace(raw)) return fallback;
        var cleaned = new string(raw.Trim().TakeWhile(c => char.IsDigit(c) || c == '.').ToArray()).Trim('.');
        return Version.TryParse(cleaned, out _) ? cleaned : fallback;
    }

    private static string BuildFileStamp(string path)
    {
        var fi = new FileInfo(path);
        return $"{fi.Length}:{fi.LastWriteTimeUtc.Ticks}";
    }

    /// <summary>
    /// Patches upstream SMAPI-Android (both legacy 4.3.2.5 Mobile.* and modern 4.5.2.x Android.*)
    /// so it binds cleanly against the official trimmed Mono.Android.dll from Stardew Valley 1.6.15.3.
    /// </summary>
    private static void PatchSmapiCompatibilityIfNeeded(
        string smapiDllPath,
        string assembliesDir,
        string gameVersion,
        string hostVersion,
        int hostBuild)
    {
        var monoAndroidPath = Path.Combine(assembliesDir, "Mono.Android.dll");
        if (!File.Exists(smapiDllPath) || !File.Exists(monoAndroidPath)) return;

        using var monoAndroid = AssemblyDefinition.ReadAssembly(monoAndroidPath);
        bool hasSettingsGlobal = monoAndroid.MainModule.GetTypes().Any(t => t.FullName == "Android.Provider.Settings/Global");
        bool hasPkgInfoFlagsClass = monoAndroid.MainModule.GetTypes().Any(t => t.FullName == "Android.Content.PM.PackageManager/PackageInfoFlags");
        bool hasActivityManager = monoAndroid.MainModule.GetTypes().Any(t => t.FullName == "Android.App.ActivityManager");
        var pkgInfoType = monoAndroid.MainModule.GetType("Android.Content.PM.PackageInfo");
        bool hasVersionName = pkgInfoType?.Methods.Any(m => m.Name == "get_VersionName") == true;
        bool hasLongVersionCode = pkgInfoType?.Methods.Any(m => m.Name == "get_LongVersionCode") == true;

        if (hasSettingsGlobal && hasPkgInfoFlagsClass && hasActivityManager && hasVersionName && hasLongVersionCode)
        {
            BootstrapLog.Info("Official Mono.Android.dll contains all APIs; no Cecil patch needed.");
            return;
        }

        var resolver = new DefaultAssemblyResolver();
        resolver.AddSearchDirectory(assembliesDir);
        var readerParams = new ReaderParameters { AssemblyResolver = resolver, ReadSymbols = false };

        byte[] smapiBytes = File.ReadAllBytes(smapiDllPath);
        using var ms = new MemoryStream(smapiBytes);
        using var smapiAsm = AssemblyDefinition.ReadAssembly(ms, readerParams);
        var module = smapiAsm.MainModule;
        bool modified = false;

        // --- Legacy SMAPI 4.3.2.5 (StardewModdingAPI.Mobile.*) ---
        if (!hasSettingsGlobal)
        {
            var androidLogger = module.GetType("StardewModdingAPI.Mobile.AndroidLogger");
            var cctor = androidLogger?.Methods.FirstOrDefault(m => m.Name == ".cctor" && m.HasBody);
            if (cctor != null)
            {
                modified |= PatchAndroidLoggerCctor(cctor);
            }
        }

        var launcherAppInfo = module.GetType("StardewModdingAPI.Mobile.LauncherAppInfo");
        if (launcherAppInfo != null)
        {
            if (!hasPkgInfoFlagsClass)
            {
                var getPkgInfo = launcherAppInfo.Methods.FirstOrDefault(m => m.Name == "GetPackageInfo" && m.HasBody);
                if (getPkgInfo != null)
                {
                    modified |= PatchLauncherGetPackageInfo(module, monoAndroid.MainModule, getPkgInfo, "LauncherAppInfo.GetPackageInfo");
                }
            }
            if (!hasVersionName)
            {
                var getCurrentVersion = launcherAppInfo.Methods.FirstOrDefault(m => m.Name == "get_CurrentVersion" && m.HasBody);
                if (getCurrentVersion != null)
                {
                    modified |= PatchLauncherCurrentVersion(module, getCurrentVersion, gameVersion, "LauncherAppInfo.get_CurrentVersion");
                }
            }
        }

        if (!hasActivityManager)
        {
            var loopMgr = module.GetType("StardewModdingAPI.Mobile.AndroidGameLoopManager");
            var printMem = loopMgr?.Methods.FirstOrDefault(m => m.Name == "PrintMemory" && m.HasBody);
            if (printMem != null)
            {
                modified |= PatchPrintMemory(printMem, "AndroidGameLoopManager.PrintMemory");
            }
        }

        // --- Modern SMAPI 4.5.2.x (StardewModdingAPI.Android.*) ---
        if (!hasSettingsGlobal)
        {
            var androidLog = module.GetType("StardewModdingAPI.Android.Logging.AndroidLog");
            var queryAdb = androidLog?.Methods.FirstOrDefault(m => m.Name == "QueryAdbEnabled" && m.HasBody);
            if (queryAdb != null)
            {
                modified |= PatchAndroidLogQueryAdbEnabled(queryAdb);
            }
        }

        var launcherInfo = module.GetType("StardewModdingAPI.Android.Platform.LauncherInfo");
        if (launcherInfo != null)
        {
            if (!hasPkgInfoFlagsClass)
            {
                var getPackage = launcherInfo.Methods.FirstOrDefault(m => m.Name == "GetPackage" && m.HasBody);
                if (getPackage != null)
                {
                    modified |= PatchLauncherGetPackageInfo(module, monoAndroid.MainModule, getPackage, "LauncherInfo.GetPackage");
                }
            }
            if (!hasVersionName)
            {
                var getCurrentVersion = launcherInfo.Methods.FirstOrDefault(m => m.Name == "get_CurrentVersion" && m.HasBody);
                if (getCurrentVersion != null)
                {
                    modified |= PatchLauncherCurrentVersion(module, getCurrentVersion, hostVersion, "LauncherInfo.get_CurrentVersion");
                }
            }
            if (!hasLongVersionCode)
            {
                var getCurrentBuild = launcherInfo.Methods.FirstOrDefault(m => m.Name == "get_CurrentBuild" && m.HasBody);
                if (getCurrentBuild != null)
                {
                    modified |= PatchLauncherCurrentBuild(getCurrentBuild, hostBuild);
                }
            }
        }

        if (!hasActivityManager)
        {
            var dispatcher = module.GetType("StardewModdingAPI.Android.Threading.GameUpdateDispatcher");
            var logMem = dispatcher?.Methods.FirstOrDefault(m => m.Name == "LogMemoryUsage" && m.HasBody);
            if (logMem != null)
            {
                modified |= PatchPrintMemory(logMem, "GameUpdateDispatcher.LogMemoryUsage");
            }
        }

        if (modified)
        {
            using var outMs = new MemoryStream();
            smapiAsm.Write(outMs);
            File.WriteAllBytes(smapiDllPath, outMs.ToArray());
            BootstrapLog.Info("Patched StardewModdingAPI.dll compatibility shims via Mono.Cecil");
        }
    }

    private static bool PatchAndroidLogQueryAdbEnabled(MethodDefinition method)
    {
        bool usesSettingsGlobal = method.Body.Instructions.Any(i =>
            i.Operand is MemberReference mr &&
            mr.DeclaringType.FullName.Contains("Settings/Global", StringComparison.Ordinal));
        if (!usesSettingsGlobal) return false;

        method.Body.ExceptionHandlers.Clear();
        method.Body.Variables.Clear();
        method.Body.Instructions.Clear();
        method.Body.InitLocals = false;
        var il = method.Body.GetILProcessor();
        // Return true so AndroidSettings.Adb controls logcat mirroring without missing Settings.Global
        il.Append(il.Create(OpCodes.Ldc_I4_1));
        il.Append(il.Create(OpCodes.Ret));
        BootstrapLog.Info("Cecil patched AndroidLog.QueryAdbEnabled -> true (delegated to .smapi/settings.json Adb)");
        return true;
    }

    private static bool PatchLauncherCurrentBuild(MethodDefinition method, int buildCode)
    {
        bool usesLongVersionCode = method.Body.Instructions.Any(i =>
            i.Operand is MemberReference mr && mr.Name == "get_LongVersionCode");
        if (!usesLongVersionCode) return false;

        method.Body.ExceptionHandlers.Clear();
        method.Body.Variables.Clear();
        method.Body.Instructions.Clear();
        method.Body.InitLocals = false;
        var il = method.Body.GetILProcessor();
        il.Append(il.Create(OpCodes.Ldc_I4, buildCode));
        il.Append(il.Create(OpCodes.Ret));
        BootstrapLog.Info($"Cecil patched LauncherInfo.get_CurrentBuild -> {buildCode}");
        return true;
    }

    private static bool PatchPrintMemory(MethodDefinition method, string label)
    {
        bool usesActivityManager = method.Body.Variables.Any(v => v.VariableType.FullName.Contains("ActivityManager", StringComparison.Ordinal))
            || method.Body.Instructions.Any(i => i.Operand is MemberReference mr && mr.DeclaringType.FullName.Contains("ActivityManager", StringComparison.Ordinal));
        if (!usesActivityManager) return false;

        method.Body.ExceptionHandlers.Clear();
        method.Body.Variables.Clear();
        method.Body.Instructions.Clear();
        method.Body.InitLocals = false;
        var il = method.Body.GetILProcessor();
        il.Append(il.Create(OpCodes.Ret));
        BootstrapLog.Info($"Cecil patched {label} (removed missing ActivityManager)");
        return true;
    }

    private static bool PatchLauncherCurrentVersion(ModuleDefinition module, MethodDefinition method, string versionStr, string label)
    {
        bool usesVersionName = method.Body.Instructions.Any(i =>
            i.Operand is MemberReference mr && mr.Name == "get_VersionName");
        if (!usesVersionName) return false;

        var versionCtor = typeof(Version).GetConstructor(new[] { typeof(string) })
            ?? throw new InvalidOperationException("Version(string) ctor missing");
        var versionCtorRef = module.ImportReference(versionCtor);

        method.Body.ExceptionHandlers.Clear();
        method.Body.Variables.Clear();
        method.Body.Instructions.Clear();
        method.Body.InitLocals = false;
        var il = method.Body.GetILProcessor();
        il.Append(il.Create(OpCodes.Ldstr, versionStr));
        il.Append(il.Create(OpCodes.Newobj, versionCtorRef));
        il.Append(il.Create(OpCodes.Ret));
        BootstrapLog.Info($"Cecil patched {label} -> {versionStr}");
        return true;
    }

    private static bool PatchAndroidLoggerCctor(MethodDefinition cctor)
    {
        var il = cctor.Body.GetILProcessor();
        var instrs = cctor.Body.Instructions;
        bool changed = false;

        // Pass 1: replace any field access to Settings/Global (e.g., AdbEnabled) with empty/literal string
        for (int i = 0; i < instrs.Count; i++)
        {
            if (instrs[i].Operand is FieldReference fr &&
                fr.DeclaringType.FullName.Contains("Settings/Global", StringComparison.Ordinal))
            {
                instrs[i] = il.Create(OpCodes.Ldstr, "adb_enabled");
                changed = true;
            }
        }

        // Pass 2: replace calls to Settings/Global::GetInt(...) while maintaining exact IL stack balance
        for (int i = 0; i < instrs.Count; i++)
        {
            if ((instrs[i].OpCode == OpCodes.Call || instrs[i].OpCode == OpCodes.Callvirt) &&
                instrs[i].Operand is MethodReference mr &&
                mr.DeclaringType.FullName.Contains("Settings/Global", StringComparison.Ordinal))
            {
                int argCount = mr.Parameters.Count + (mr.HasThis ? 1 : 0);
                var target = instrs[i];
                for (int p = 0; p < argCount; p++)
                {
                    il.InsertBefore(target, il.Create(OpCodes.Pop));
                }
                if (mr.ReturnType.MetadataType != MetadataType.Void)
                {
                    il.Replace(target, il.Create(OpCodes.Ldc_I4_0));
                }
                else
                {
                    il.Replace(target, il.Create(OpCodes.Nop));
                }
                changed = true;
                i += argCount;
            }
        }

        if (changed)
        {
            BootstrapLog.Info("Cecil patched AndroidLogger..cctor (removed Settings.Global calls)");
        }
        return changed;
    }

    private static bool PatchLauncherGetPackageInfo(
        ModuleDefinition smapiModule,
        ModuleDefinition monoAndroidModule,
        MethodDefinition method,
        string label)
    {
        bool usesMissingFlags = method.Body.Instructions.Any(ins =>
            ins.Operand is MemberReference mr &&
            (mr.DeclaringType.FullName.Contains("PackageManager/PackageInfoFlags", StringComparison.Ordinal) ||
             mr.DeclaringType.FullName.Contains("PackageInfoFlagsLong", StringComparison.Ordinal)));
        if (!usesMissingFlags) return false;

        var appType = monoAndroidModule.GetType("Android.App.Application");
        var ctxType = monoAndroidModule.GetType("Android.Content.Context");
        var pmType = monoAndroidModule.GetType("Android.Content.PM.PackageManager");
        var enumType = monoAndroidModule.GetType("Android.Content.PM.PackageInfoFlags");

        var getContextDef = appType?.Methods.FirstOrDefault(m => m.Name == "get_Context" && m.Parameters.Count == 0);
        var getPmDef = ctxType?.Methods.FirstOrDefault(m => m.Name == "get_PackageManager" && m.Parameters.Count == 0);
        var getPkgDef = pmType?.Methods.FirstOrDefault(m =>
            m.Name == "GetPackageInfo" &&
            m.Parameters.Count == 2 &&
            m.Parameters[0].ParameterType.FullName == "System.String" &&
            m.Parameters[1].ParameterType.FullName == "Android.Content.PM.PackageInfoFlags");

        if (getContextDef == null || getPmDef == null || getPkgDef == null || enumType == null)
        {
            BootstrapLog.Error("Failed to find Mono.Android PackageManager.GetPackageInfo(string, PackageInfoFlags) for Cecil patch");
            return false;
        }

        var getContextRef = smapiModule.ImportReference(getContextDef);
        var getPmRef = smapiModule.ImportReference(getPmDef);
        var getPkgRef = smapiModule.ImportReference(getPkgDef);
        var isNullOrEmpty = typeof(string).GetMethod(nameof(string.IsNullOrEmpty), new[] { typeof(string) })!;
        var isNullOrEmptyRef = smapiModule.ImportReference(isNullOrEmpty);
        var pkgInfoType = monoAndroidModule.GetType("Android.Content.PM.PackageInfo");
        var pkgInfoRef = pkgInfoType != null ? smapiModule.ImportReference(pkgInfoType) : method.ReturnType;

        method.Body.ExceptionHandlers.Clear();
        method.Body.Variables.Clear();
        method.Body.Instructions.Clear();
        method.Body.InitLocals = true;

        var resultVar = new VariableDefinition(pkgInfoRef);
        method.Body.Variables.Add(resultVar);

        var il = method.Body.GetILProcessor();
        var retNull = il.Create(OpCodes.Ldnull);
        var tryStart = il.Create(OpCodes.Ldarg_0);
        var callGetPm = il.Create(OpCodes.Call, getContextRef);
        var pmNotNull = il.Create(OpCodes.Ldarg_0);
        var leaveTry = il.Create(OpCodes.Leave_S, il.Create(OpCodes.Ldloc_0));
        var catchStart = il.Create(OpCodes.Pop);
        var retInstr = (Instruction)leaveTry.Operand;

        // if (string.IsNullOrEmpty(packageName)) return null;
        il.Append(tryStart);
        il.Append(il.Create(OpCodes.Call, isNullOrEmptyRef));
        il.Append(il.Create(OpCodes.Brtrue_S, retNull));

        // var pm = Application.Context.PackageManager; if (pm == null) return null;
        il.Append(callGetPm);
        il.Append(il.Create(OpCodes.Callvirt, getPmRef));
        il.Append(il.Create(OpCodes.Dup));
        il.Append(il.Create(OpCodes.Brtrue_S, pmNotNull));
        il.Append(il.Create(OpCodes.Pop));
        il.Append(il.Create(OpCodes.Br_S, retNull));

        // return pm.GetPackageInfo(packageName, (PackageInfoFlags)0);
        il.Append(pmNotNull);
        il.Append(il.Create(OpCodes.Ldc_I4_0));
        il.Append(il.Create(OpCodes.Callvirt, getPkgRef));
        il.Append(il.Create(OpCodes.Stloc_0));
        il.Append(il.Create(OpCodes.Leave_S, retInstr));

        il.Append(retNull);
        il.Append(il.Create(OpCodes.Stloc_0));
        il.Append(il.Create(OpCodes.Leave_S, retInstr));

        // catch (Exception) { return null; }
        il.Append(catchStart);
        il.Append(il.Create(OpCodes.Ldnull));
        il.Append(il.Create(OpCodes.Stloc_0));
        il.Append(il.Create(OpCodes.Leave_S, retInstr));

        il.Append(retInstr);
        il.Append(il.Create(OpCodes.Ret));

        method.Body.ExceptionHandlers.Add(new ExceptionHandler(ExceptionHandlerType.Catch)
        {
            TryStart = tryStart,
            TryEnd = catchStart,
            HandlerStart = catchStart,
            HandlerEnd = retInstr,
            CatchType = smapiModule.ImportReference(typeof(Exception))
        });

        BootstrapLog.Info($"Cecil patched {label} -> null-safe GetPackageInfo(string, (PackageInfoFlags)0)");
        return true;
    }
}
