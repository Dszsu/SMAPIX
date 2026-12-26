# SMAPIX

基于 LSPosed 的安卓《星露谷物语》原生进程 SMAPI 加载器。  
An LSPosed module for native-process SMAPI loading in Stardew Valley on Android.

[中文说明](#中文说明) | [English](#english)

---

<a id="中文说明"></a>

## 中文说明

### 特性亮点

- **原生进程加载**：直接注入正版《星露谷物语》（`com.chucklefish.stardewvalley`）原应用进程加载 SMAPI，无需克隆游戏资源或另起独立包名启动器，完整保留原包名环境、原生入口与存档路径。
- **一键切换原版 / SMAPI**：在模块主页开关「启用 SMAPI」，无需卸载重装即可切换模组模式与原版模式。
- **更新检测**：自动检测 [SMAPI for Android](https://github.com/NRTnarathip/SMAPI-Android/releases) 与 SMAPIX 最新版本并提示升级。
- **兼容 SMAPI 4.5.2.x 与独立渲染线程**：适配新版 `StardewModdingAPI.Android.*` 命名空间与 `.smapi/settings.json` 合并迁移；在支持 `GameThreadAffinity` 的版本上自动启用独立游戏线程（`RenderOnUIThread = false`）并异步派发生命周期回调，避免模组加载期间触发 ANR。
- **内置模组管理与配置编辑**：支持多选导入 `.zip` 模组包（按 `UniqueID` 匹配覆盖并保留原有 `config.json`）、`All` / `Enabled` / `Disabled` 状态筛选、按名称 / 修改时间 / 大小排序、优先使用 `settings.json` 的 `DisabledMods` 启停（兼容旧版 `.目录名` 回退）、`NoMods` 全局警告横幅，并内置模组 `.json` 配置编辑器。
- **存档管理**：新增「存档」标签页，支持查看农场名称、日期、类型、金币与游玩时长，支持 `.zip` 存档导入、导出备份与删除。
- **模组菜单触控与游标适配**：在第三方 SMAPI 模组菜单（如 Generic Mod Config Menu、CJB Cheats Menu 等）下自动接管触控并显示星露谷官方箭头光标，支持悬停点击、下拉框选择、滑条横拖、垂直滑动与惯性滚动以及长按右键；SMAPI 内置日志查看器打开时自动退让避免输入冲突。
- **完整日志筛选、复制与一键上传分享**：支持完整载入与复制 `SMAPI 日志`（`SMAPI-latest.txt`）及`引导日志`（`bootstrap.log`），支持按严重级别筛选，以及一键上传至 [smapi.io/log](https://smapi.io/log) 并复制带游戏/SMAPIX/SMAPI 版本与提交号的 Discord Markdown 分享文本。
- **多语言界面**：默认英文，自动适配简体中文与繁体中文。

### 环境要求

- **Android 9+**，仅支持 **arm64-v8a** 架构设备
- **正版 / 原版《星露谷物语》Android 版**（包名 `com.chucklefish.stardewvalley`）
- **Root 权限**（KernelSU / Magisk 等，用于读写游戏 `Mods` 目录与日志）
- **LSPosed 框架**（需支持 `libxposed API 102`）
- **SMAPI 核心压缩包**（`SMAPI-Android-*.zip`，可在应用内跳转到 Nexus Mods 下载）

### 使用步骤

#### 1. 激活模块与权限准备
1. 安装 **SMAPIX**。
2. 打开 **LSPosed 管理器**，启用 **SMAPIX** 模块，并确保作用域勾选 **《星露谷物语》**（`com.chucklefish.stardewvalley`）；也可进入 SMAPIX 主页点击「**添加游戏作用域**」自动申请。
3. 在 SMAPIX 主页（或 KernelSU / Magisk 中）点击「**授予 Root 权限**」，用于管理模组目录与读取日志。

#### 2. 导入 SMAPI 核心包
1. 前往 [SMAPI for Android (Nexus Mods)](https://www.nexusmods.com/stardewvalley/mods/44436) 的 **Files** 页面下载 `SMAPI-Android-*.zip`（也可在 SMAPIX 主页点击「**下载 SMAPI**」直接跳转）。
2. 在 SMAPIX **主页 → 运行设置 → SMAPI 核心包** 中选择刚才下载的 `.zip` 压缩包（内部应包含 `StardewModdingAPI.dll`）。
3. 确认顶部状态卡片显示「**就绪**」后，点击「**启动星露谷 (SMAPI)**」即可加载启动。

### 功能说明

#### 主页
- 查看当前环境检测状态（游戏版本、LSPosed 框架与作用域、Root 授权状态、SMAPI 核心包版本与 Build Code）。
- 「**启用 SMAPI**」开关：开启时注入加载 SMAPI 与模组；关闭时以原版游戏直接启动。
- **「SMAPI 设置 (settings.json)」**：在主页直接开关 `NoMods`、`SkipIntro`、`Adb` 与 `RewriteCache.Enabled`。
- **「SMAPI 核心包」**：随时导入或更换新版本的 `SMAPI-Android-*.zip`（校验 `StardewModdingAPI.dll` 与 `smapi-internal/`）。
- 「**SMAPI 更新检测**」与「**SMAPIX 更新检测**」：检查 GitHub Releases 最新版本并在有更新时直接跳转发布页。

#### 模组
- 点击「**安装模组 (.zip)**」选取模组压缩包，自动解压到 `Android/data/com.chucklefish.stardewvalley/files/Mods`。
- 支持通过顶部搜索栏按名称、目录、作者或 `UniqueID` 实时搜索，并可通过右上角排序下拉菜单按名称或修改时间升降序排列（默认启用模组优先）。
- 通过列表右侧开关启用/禁用模组（禁用会按 SMAPI 原生规则将目录重命名为 `.目录名`）。
- 点击单个模组条目可查看版本、作者、`UniqueID` 与简介，点击「**编辑配置**」可在表单或源码模式下修改该模组目录下的 `.json` 文件（大文件自动后台解析并分段编辑，无截断），或执行删除操作。

#### 日志
- 切换查看完整 **SMAPI 日志** 与 **引导日志**，支持按 **全部 / 错误 / 警告 / 信息 / 调试 / 追踪** 筛选日志行。
- 支持一键复制完整日志文件，或将 `SMAPI-latest.txt` 一键上传至 [smapi.io/log](https://smapi.io/log) 生成排查分享链接（日志未变化时自动复用缓存链接）。

### 常见问题

<details>
<summary>模组界面不能滑动、没有鼠标光标或无法点击非按钮项？</summary>

SMAPIX 已内置官方风格游标与滚动物理适配，仅在当前最顶层的第三方模组菜单激活（原版游戏菜单与实体手柄控制保持原生逻辑）：
- **点击**：点按（移动不超过拖拽阈值）会先更新悬停坐标再触发左键点击与释放；
- **滑动滚动**：上下滑动转为滚轮事件并带阻尼惯性；
- **拖条**：左右滑动自动转为按住左键拖拽（适配 GMCM / CJB 滑条）；
- **右键**：单点按住不放达到 650ms 触发右键。

</details>

<details>
<summary>需要配合虚拟键盘模组触发快捷键？</summary>

许多 PC 移植模组（如 CJB 作弊菜单等）需要按键打开菜单，建议配合安装 **Virtual Keyboard** 等移动端虚拟按键模组使用。

</details>

<details>
<summary>关闭 SMAPI 后会删除我的模组或存档吗？</summary>

不会。关闭主页「启用 SMAPI」开关只会跳过 SMAPI 引导以原版方式启动游戏，`Mods` 目录、模组配置和存档均完整保留。

</details>

### 仓库结构

```text
SMAPIX/
├── app/                                      # Android 应用与 LSPosed 模块主工程
│   ├── src/main/java/io/github/dszsu/smapix/
│   │   ├── App.kt                            # libxposed 服务监听与 HiddenApiBypass
│   │   ├── LogParser.kt                      # SMAPI 与引导日志严重级别解析
│   │   ├── MainActivity.kt                   # Miuix UI（主页 / 模组 / 完整日志）
│   │   ├── ModConfigEditorScreen.kt          # 模组 JSON 配置表单与大文件分段源码编辑器
│   │   ├── SmapiNetworkHelper.kt             # GitHub 更新检测与 smapi.io 日志上传分享
│   │   ├── SmapiPackageHelper.kt             # SMAPI 核心包导入、Root 模组/配置读写与日志读取
│   │   ├── nativebridge/NativeBridge.kt      # JNI 原生钩子与托管引导入口
│   │   └── xposed/SmapiXposedModule.kt       # LSPosed API 102 入口（Hook Mono 启动与资源同步）
│   ├── src/main/cpp/                         # Native 注入层（ARM64 内联 Hook、Mono BCL 替换）
│   ├── src/main/assets/                      # 运行时资产目录（构建时生成 bcl.zip、bootstrap/*.dll、libSkiaSharp.so，已忽略）
│   └── src/main/resources/META-INF/xposed/   # Xposed 模块声明与作用域配置
├── managed/                                  # .NET 9 托管引导层
│   ├── SMAPI.LspBootstrap/                   # SMAPI 注入引导、程序集解包与模组菜单触控/光标适配
│   ├── AssemblyStore/                        # Xamarin/Android 程序集商店（blobs）读取工具
│   └── SharedLibs/                           # 0Harmony 与 MonoMod 运行库
├── tools/                                    # 资产构建与打包脚本
│   ├── StageAssets/                          # .NET 9 BCL / SkiaSharp 等 NuGet 依赖清单
│   └── build_assets.ps1                      # 还原 NuGet、编译托管引导并生成 app/src/main/assets/
├── gradle/                                   # Gradle Wrapper 与版本目录（libs.versions.toml）
├── build.gradle.kts / settings.gradle.kts    # 根工程构建配置
└── LICENSE                                   # GPL-3.0 开源协议
```

### 构建说明（开发者）

需要提前安装 **Android SDK / NDK** 与 **.NET 9 SDK**。

1. （可选，Gradle 构建时也会按需自动执行）运行 `tools/build_assets.ps1` 还原 .NET 9.0.8 BCL 与 SkiaSharp，编译托管引导并生成 `app/src/main/assets/`：
   ```powershell
   powershell -ExecutionPolicy Bypass -File .\tools\build_assets.ps1
   ```
2. 使用 Gradle 构建 Release APK：
   ```powershell
   ./gradlew :app:assembleRelease
   ```

### 致谢与协议

- 作者：[Dszsu](https://github.com/Dszsu)
- 基于 [NRTnarathip 的 SMAPI Launcher (SMAPI-Android-Launcher)](https://github.com/NRTnarathip/SMAPI-Android-Launcher) 方案演进构建
- 使用了 `libxposed`、`0Harmony` / `MonoMod`、`Mono.Cecil`、`Miuix` 等开源项目
- 本项目遵循 [GNU General Public License v3.0](LICENSE) 开源

---

<a id="english"></a>

## English

### Highlights

- **Native-Process Loading**: Injects SMAPI directly into the official Stardew Valley app process (`com.chucklefish.stardewvalley`) without cloning game assets or running a separate wrapper launcher package, preserving the original app identity, entry point, and save environment.
- **One-Tap Vanilla / SMAPI Toggle**: Toggle **Enable SMAPI** on the Home tab to switch between modded and vanilla launches without reinstalling anything.
- **Update Checks**: Checks [SMAPI for Android](https://github.com/NRTnarathip/SMAPI-Android/releases) and SMAPIX GitHub Releases and opens the download page when an update is available.
- **SMAPI 4.5.2.x & Dedicated Render Thread**: Supports the modern `StardewModdingAPI.Android.*` namespace and `.smapi/settings.json` merging; enables `RenderOnUIThread = false` with async lifecycle dispatching on SMAPI builds providing `GameThreadAffinity`, preventing ANRs during mod loading.
- **Built-in Mod Manager & Config Editor**: Multi-select `.zip` mod installation (updates match existing folders by `UniqueID` and preserve `config.json`), `All` / `Enabled` / `Disabled` filter chips, sort by Name / Date / Size, `DisabledMods` toggling via `settings.json` (with legacy `.folder` fallback), `NoMods` warning banner, and virtualized Form / segmented Raw `.json` config editor.
- **Save Manager**: Dedicated **Saves** tab showing farm name, in-game date, farm type, gold, and play time, with `.zip` import, backup export, and deletion.
- **Mod Menu Touch & Cursor Adapter**: Automatically enables Stardew-style arrow cursor and touch translation on top-level third-party mod menus (such as Generic Mod Config Menu and CJB Cheats Menu), yielding automatically when SMAPI's built-in log viewer is open.
- **Full Log Viewer & smapi.io Upload**: View and copy the full `SMAPI-latest.txt` and `bootstrap.log` without truncation, filter by severity, and upload logs to [smapi.io/log](https://smapi.io/log) copying a Discord-ready Markdown header with Game, SMAPIX, and SMAPI version/commit metadata.
- **Multilingual UI**: Defaults to English and automatically follows Simplified and Traditional Chinese system locales.

### Requirements

- **Android 9+**, **arm64-v8a** only
- **Official Stardew Valley for Android** (`com.chucklefish.stardewvalley`)
- **Root access** (KernelSU / Magisk, etc., for managing `Mods` and reading game logs)
- **LSPosed** supporting `libxposed API 102`
- **SMAPI core archive** (`SMAPI-Android-*.zip`, downloadable from Nexus Mods via the in-app shortcut)

### Setup

#### 1. Activate Module & Grant Permissions
1. Install **SMAPIX**.
2. Open **LSPosed Manager**, enable **SMAPIX**, and select **Stardew Valley** (`com.chucklefish.stardewvalley`) in its scope (or tap **Add Game Scope** on the SMAPIX Home tab).
3. Tap **Grant Root Permission** in SMAPIX (or approve in KernelSU / Magisk).

#### 2. Import SMAPI Core Package
1. Download `SMAPI-Android-*.zip` from [SMAPI for Android (Nexus Mods)](https://www.nexusmods.com/stardewvalley/mods/44436) **Files** (or tap **Get SMAPI** inside SMAPIX).
2. On **Home → Setup → SMAPI Core Package**, pick the downloaded `.zip` archive containing `StardewModdingAPI.dll`.
3. Once the status card shows **Ready**, tap **Launch Stardew (SMAPI)**.

### Features

#### Home
- Inspect environment status (game version, LSPosed framework & scope, Root status, installed SMAPI version & build code).
- **Enable SMAPI** switch: load SMAPI and mods when enabled, or launch vanilla when disabled.
- **SMAPI Settings (`settings.json`)**: toggle `NoMods`, `SkipIntro`, `Adb`, and `RewriteCache.Enabled` directly from the Home tab.
- **SMAPI Core Package**: import or replace `SMAPI-Android-*.zip` anytime (validates `StardewModdingAPI.dll` and `smapi-internal/`).
- **Check SMAPI Update** & **Check SMAPIX Update**: check GitHub Releases for newer builds.

#### Mods
- Tap **Install Mod (.zip)** to extract `.zip` archives into `Android/data/com.chucklefish.stardewvalley/files/Mods`.
- Real-time search by name, folder, author, or `UniqueID`, plus sort dropdown by name or modified time (ascending/descending, enabled mods grouped first).
- Toggle individual mods on/off (disabling renames the directory to `.folder` per SMAPI convention).
- Tap any mod to inspect version, author, `UniqueID`, and description, edit `.json` configs (Form or block-segmented Raw JSON), or delete the mod.

#### Logs
- Switch between full **SMAPI Log** and **Bootstrap Log**, and filter by **All / Error / Warn / Info / Debug / Trace**.
- Copy full log contents or upload `SMAPI-latest.txt` directly to [smapi.io/log](https://smapi.io/log) (reuses cached share link when unchanged).

### FAQ

<details>
<summary>Mod menu cannot scroll, lacks cursor, or does not register taps on custom controls?</summary>

SMAPIX activates cursor and scroll translation only when a third-party mod menu is on top (vanilla menus and physical controllers remain untouched):
- **Left Click**: tap moves the cursor first, then clicks and releases;
- **Scroll**: vertical drag emits smooth damped scroll-wheel events;
- **Slider Drag**: horizontal drag holds left mouse button for sliders (GMCM / CJB, etc.);
- **Right Click**: 650ms stationary long-press.

</details>

<details>
<summary>Need virtual hotkeys for PC-ported mods?</summary>

Mods like CJB Cheats Menu expect keyboard hotkeys; install a companion Android overlay hotkey mod such as **Virtual Keyboard**.

</details>

<details>
<summary>Does disabling SMAPI delete my mods or saves?</summary>

No. Turning off **Enable SMAPI** simply skips SMAPI bootstrap and launches the vanilla game; `Mods`, configs, and saves stay intact.

</details>

### Repository Layout

```text
SMAPIX/
├── app/                                      # Android app & LSPosed module project
│   ├── src/main/java/io/github/dszsu/smapix/
│   │   ├── App.kt                            # libxposed service listener & HiddenApiBypass
│   │   ├── LogParser.kt                      # SMAPI & bootstrap log severity parser
│   │   ├── MainActivity.kt                   # Miuix UI (Home / Mods / Full Logs)
│   │   ├── ModConfigEditorScreen.kt          # Virtualized Form & segmented Raw JSON editor
│   │   ├── SmapiNetworkHelper.kt             # GitHub release checker & smapi.io log uploader
│   │   ├── SmapiPackageHelper.kt             # SMAPI zip import, root mod/config I/O & log reader
│   │   ├── nativebridge/NativeBridge.kt      # JNI native hooks & managed bootstrap entry
│   │   └── xposed/SmapiXposedModule.kt       # LSPosed API 102 entry (Mono startup hooks)
│   ├── src/main/cpp/                         # Native layer (ARM64 ShadowHook, Mono BCL redirect)
│   ├── src/main/assets/                      # Runtime assets staged at build time (gitignored)
│   └── src/main/resources/META-INF/xposed/   # Xposed metadata & default scope
├── managed/                                  # .NET 9 managed bootstrap
│   ├── SMAPI.LspBootstrap/                   # SMAPI loader, assembly extraction & menu input adapter
│   ├── AssemblyStore/                        # Xamarin/Android assembly store reader
│   └── SharedLibs/                           # 0Harmony & MonoMod libraries
├── tools/                                    # Build tooling scripts
│   ├── StageAssets/                          # .NET 9 BCL / SkiaSharp NuGet manifest
│   └── build_assets.ps1                      # Restores NuGet, builds bootstrap, stages assets
├── gradle/                                   # Gradle wrapper & version catalog
├── build.gradle.kts / settings.gradle.kts    # Root Gradle scripts
└── LICENSE                                   # GPL-3.0
```

### Build (Developers)

Requires **Android SDK / NDK** and **.NET 9 SDK**.

1. (Optional — Gradle also runs this automatically via `stageManagedAssets`) Stage runtime assets into `app/src/main/assets/`:
   ```powershell
   powershell -ExecutionPolicy Bypass -File .\tools\build_assets.ps1
   ```
2. Build the Release APK:
   ```powershell
   ./gradlew :app:assembleRelease
   ```

### Credits & License

- Author: [Dszsu](https://github.com/Dszsu)
- Evolved from [NRTnarathip's SMAPI Launcher (SMAPI-Android-Launcher)](https://github.com/NRTnarathip/SMAPI-Android-Launcher)
- Uses `libxposed`, `0Harmony` / `MonoMod`, `Mono.Cecil`, `Miuix`, and other open-source projects
- Licensed under [GNU General Public License v3.0](LICENSE)
