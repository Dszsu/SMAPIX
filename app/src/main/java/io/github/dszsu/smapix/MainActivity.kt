package io.github.dszsu.smapix

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import androidx.core.net.toUri
import io.github.dszsu.smapix.xposed.SmapiXposedModule
import io.github.libxposed.service.XposedService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SearchBar
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.menu.OverlayIconDropdownMenu
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class MainTab(@param:StringRes val titleRes: Int, @param:StringRes val navLabelRes: Int) {
    Home(R.string.tab_home_title, R.string.tab_home_nav),
    Mods(R.string.tab_mods_title, R.string.tab_mods_nav),
    Saves(R.string.tab_saves_title, R.string.tab_saves_nav),
    Logs(R.string.tab_logs_title, R.string.tab_logs_nav)
}

private enum class ModFilterMode {
    All,
    Enabled,
    Disabled
}

private enum class LogSource(@param:StringRes val labelRes: Int) {
    Smapi(R.string.log_source_smapi),
    Bootstrap(R.string.log_source_bootstrap)
}

private enum class LogFilterOption(@param:StringRes val labelRes: Int, val severity: LogSeverity?) {
    All(R.string.logs_filter_all, null),
    Error(R.string.logs_filter_error, LogSeverity.Error),
    Warn(R.string.logs_filter_warn, LogSeverity.Warn),
    Info(R.string.logs_filter_info, LogSeverity.Info),
    Debug(R.string.logs_filter_debug, LogSeverity.Debug),
    Trace(R.string.logs_filter_trace, LogSeverity.Trace)
}

private enum class ModSortMode(@param:StringRes val labelRes: Int) {
    Name(R.string.mods_sort_name),
    Date(R.string.mods_sort_date),
    Size(R.string.mods_sort_size)
}

private sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data class Resolved(val result: ReleaseCheckResult) : UpdateUiState
}

private const val UI_PREFS_NAME = "smapix_ui_prefs"
private const val KEY_MOD_SORT_MODE = "mod_sort_mode_v2"
private const val KEY_MOD_SORT_DESC = "mod_sort_desc_v2"

class MainActivity : ComponentActivity() {

    private var refreshCounter by mutableIntStateOf(0)
    private var boundService by mutableStateOf<XposedService?>(null)
    private var homeStatusMessage by mutableStateOf("")
    private var modStatusMessage by mutableStateOf("")
    private var saveStatusMessage by mutableStateOf("")
    private var modBusy by mutableStateOf(false)
    private var saveBusy by mutableStateOf(false)
    private var logUploading by mutableStateOf(false)
    private var uploadedLogResult by mutableStateOf<LogUploadResult?>(null)
    private var latestRootState by mutableStateOf<RootStardewState?>(null)
    private var pendingExportSaveFolder by mutableStateOf<String?>(null)

    private var smapiUpdateState by mutableStateOf<UpdateUiState>(UpdateUiState.Idle)
    private var smapixUpdateState by mutableStateOf<UpdateUiState>(UpdateUiState.Idle)
    private var editingConfigMod by mutableStateOf<InstalledModInfo?>(null)

    private val pickSmapiZipLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            handlePickedSmapiZip(uri)
        }
    }

    private val pickModZipLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            handlePickedModZips(uris)
        }
    }

    private val pickSaveZipLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            handlePickedSaveZips(uris)
        }
    }

    private val exportSaveZipLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        val folder = pendingExportSaveFolder
        pendingExportSaveFolder = null
        if (uri != null && !folder.isNullOrEmpty()) {
            handleExportSaveZip(folder, uri)
        }
    }

    private val serviceListener: (XposedService?) -> Unit = { service ->
        runOnUiThread {
            boundService = service
            refreshCounter++
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        App.addServiceListener(serviceListener)

        SmapiNetworkHelper.readCachedSmapiRelease(this)?.let {
            smapiUpdateState = UpdateUiState.Resolved(it)
        }
        SmapiNetworkHelper.readCachedSmapixRelease(this)?.let {
            smapixUpdateState = UpdateUiState.Resolved(it)
        }

        setContent {
            val dark = isSystemInDarkTheme()
            val scope = rememberCoroutineScope()

            LaunchedEffect(Unit) {
                launch {
                    val res = withContext(Dispatchers.IO) {
                        SmapiNetworkHelper.fetchLatestGitHubRelease(
                            context = this@MainActivity,
                            owner = "NRTnarathip",
                            repo = "SMAPI-Android",
                            cacheKeyPrefix = "smapi"
                        )
                    }
                    if (res is ReleaseCheckResult.Available || smapiUpdateState == UpdateUiState.Idle) {
                        smapiUpdateState = UpdateUiState.Resolved(res)
                    }
                }
                launch {
                    val res = withContext(Dispatchers.IO) {
                        SmapiNetworkHelper.fetchLatestGitHubRelease(
                            context = this@MainActivity,
                            owner = "Dszsu",
                            repo = "SMAPIX",
                            cacheKeyPrefix = "smapix"
                        )
                    }
                    if (res !is ReleaseCheckResult.Failed || smapixUpdateState == UpdateUiState.Idle) {
                        smapixUpdateState = UpdateUiState.Resolved(res)
                    }
                }
            }

            MiuixTheme(colors = if (dark) darkColorScheme() else lightColorScheme()) {
                val activeEditorMod = editingConfigMod
                if (activeEditorMod != null) {
                    ModConfigEditorScreen(
                        mod = activeEditorMod,
                        onClose = { savedAny ->
                            if (savedAny) refreshCounter++
                            editingConfigMod = null
                        }
                    )
                } else {
                    SmapixAppScreen(
                        service = boundService,
                        refreshTick = refreshCounter,
                        homeStatusMessage = homeStatusMessage,
                        modStatusMessage = modStatusMessage,
                        saveStatusMessage = saveStatusMessage,
                        modBusy = modBusy,
                        saveBusy = saveBusy,
                        logUploading = logUploading,
                        uploadedLogResult = uploadedLogResult,
                        smapiUpdateState = smapiUpdateState,
                        smapixUpdateState = smapixUpdateState,
                        onRootStateUpdated = { latestRootState = it },
                        onImportSmapiZip = {
                            pickSmapiZipLauncher.launch(
                                arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "*/*")
                            )
                        },
                        onInstallModZip = {
                            pickModZipLauncher.launch(
                                arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "*/*")
                            )
                        },
                        onImportSaveZip = {
                            pickSaveZipLauncher.launch(
                                arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "*/*")
                            )
                        },
                        onExportSave = { save ->
                            pendingExportSaveFolder = save.folderName
                            exportSaveZipLauncher.launch("${save.folderName}.zip")
                        },
                        onDeleteSave = { save ->
                            scope.launch {
                                saveBusy = true
                                val res = withContext(Dispatchers.IO) {
                                    SmapiPackageHelper.deleteSaveFolder(this@MainActivity, save.folderName)
                                }
                                saveBusy = false
                                res.onSuccess {
                                    val msg = getString(R.string.msg_save_deleted, save.farmName)
                                    saveStatusMessage = msg
                                    toast(msg)
                                    refreshCounter++
                                }.onFailure { err ->
                                    val msg = err.message ?: getString(R.string.msg_delete_failed)
                                    saveStatusMessage = msg
                                    toast(msg)
                                }
                            }
                        },
                        onSaveSmapiSettings = { noMods, skipIntro, adb, rewriteCacheEnabled ->
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    SmapiPackageHelper.writeSmapiSettings(
                                        context = this@MainActivity,
                                        noMods = noMods,
                                        skipIntro = skipIntro,
                                        adb = adb,
                                        rewriteCacheEnabled = rewriteCacheEnabled
                                    )
                                }
                                res.onSuccess {
                                    toast(getString(R.string.msg_smapi_settings_saved))
                                    refreshCounter++
                                }.onFailure { err ->
                                    toast(getString(R.string.msg_smapi_settings_save_failed, err.message ?: ""))
                                }
                            }
                        },
                        onToggleSmapi = { enabled ->
                            val prefs = boundService?.getRemotePreferences(SmapiXposedModule.PREFS_CONFIG)
                            if (prefs != null) {
                                prefs.edit { putBoolean(SmapiXposedModule.KEY_ENABLE_SMAPI, enabled) }
                                refreshCounter++
                            } else {
                                toast(getString(R.string.msg_enable_lsposed_first))
                            }
                        },
                        onToggleMod = { mod, enable ->
                            scope.launch {
                                modBusy = true
                                val res = withContext(Dispatchers.IO) {
                                    SmapiPackageHelper.setModEnabled(this@MainActivity, mod, enable)
                                }
                                modBusy = false
                                res.onSuccess {
                                    val msg = getString(
                                        if (enable) R.string.msg_mod_enabled else R.string.msg_mod_disabled,
                                        mod.displayName
                                    )
                                    modStatusMessage = msg
                                    toast(msg)
                                    refreshCounter++
                                }.onFailure { err ->
                                    val msg = err.message ?: getString(R.string.msg_operation_failed)
                                    modStatusMessage = msg
                                    toast(msg)
                                }
                            }
                        },
                        onDeleteMod = { mod ->
                            scope.launch {
                                modBusy = true
                                val res = withContext(Dispatchers.IO) {
                                    SmapiPackageHelper.deleteModFolder(this@MainActivity, mod.folderName)
                                }
                                modBusy = false
                                res.onSuccess {
                                    val msg = getString(R.string.msg_mod_deleted, mod.displayName)
                                    modStatusMessage = msg
                                    toast(msg)
                                    refreshCounter++
                                }.onFailure { err ->
                                    val msg = err.message ?: getString(R.string.msg_delete_failed)
                                    modStatusMessage = msg
                                    toast(msg)
                                }
                            }
                        },
                        onOpenModConfig = { mod -> editingConfigMod = mod },
                        onRequestScope = {
                            val svc = boundService ?: run {
                                toast(getString(R.string.msg_enable_lsposed_first))
                                return@SmapixAppScreen
                            }
                            svc.requestScope(
                                listOf(SmapiXposedModule.TARGET_PACKAGE),
                                object : XposedService.OnScopeEventListener {
                                    override fun onScopeRequestApproved(approved: List<String>) {
                                        runOnUiThread {
                                            homeStatusMessage = getString(R.string.msg_scope_added)
                                            refreshCounter++
                                        }
                                    }

                                    override fun onScopeRequestFailed(message: String) {
                                        runOnUiThread {
                                            homeStatusMessage = getString(R.string.msg_scope_failed, message)
                                        }
                                    }
                                }
                            )
                        },
                        onRequestRoot = {
                            scope.launch {
                                val granted = withContext(Dispatchers.IO) {
                                    SmapiPackageHelper.requestRootPermission()
                                }
                                homeStatusMessage = if (granted) {
                                    getString(R.string.msg_root_ready)
                                } else {
                                    getString(R.string.msg_root_grant_hint)
                                }
                                refreshCounter++
                            }
                        },
                        onLaunchGame = { launchStardewValley() },
                        onOpenUrl = { url -> openExternalUrl(url) },
                        onCheckSmapiUpdate = { installedVersion ->
                            if (smapiUpdateState == UpdateUiState.Checking) return@SmapixAppScreen
                            scope.launch {
                                smapiUpdateState = UpdateUiState.Checking
                                val res = withContext(Dispatchers.IO) {
                                    SmapiNetworkHelper.fetchLatestGitHubRelease(
                                        context = this@MainActivity,
                                        owner = "NRTnarathip",
                                        repo = "SMAPI-Android",
                                        cacheKeyPrefix = "smapi"
                                    )
                                }
                                smapiUpdateState = UpdateUiState.Resolved(res)
                                when (res) {
                                    is ReleaseCheckResult.Available -> {
                                        val hasNew = installedVersion != null &&
                                            SmapiNetworkHelper.compareDottedVersions(res.latestVersion, installedVersion) > 0
                                        toast(
                                            if (hasNew) {
                                                getString(R.string.msg_update_found, res.latestVersion)
                                            } else {
                                                getString(R.string.msg_update_already_latest, res.latestVersion)
                                            }
                                        )
                                    }
                                    is ReleaseCheckResult.NoPublishedRelease -> Unit
                                    is ReleaseCheckResult.Failed ->
                                        toast(getString(R.string.msg_update_check_failed, res.message))
                                }
                            }
                        },
                        onCheckSmapixUpdate = {
                            if (smapixUpdateState == UpdateUiState.Checking) return@SmapixAppScreen
                            scope.launch {
                                smapixUpdateState = UpdateUiState.Checking
                                val res = withContext(Dispatchers.IO) {
                                    SmapiNetworkHelper.fetchLatestGitHubRelease(
                                        context = this@MainActivity,
                                        owner = "Dszsu",
                                        repo = "SMAPIX",
                                        cacheKeyPrefix = "smapix"
                                    )
                                }
                                smapixUpdateState = UpdateUiState.Resolved(res)
                                when (res) {
                                    is ReleaseCheckResult.Available -> {
                                        val hasNew = SmapiNetworkHelper.compareDottedVersions(
                                            res.latestVersion,
                                            BuildConfig.VERSION_NAME
                                        ) > 0
                                        toast(
                                            if (hasNew) {
                                                getString(R.string.msg_update_found, res.latestVersion)
                                            } else {
                                                getString(R.string.msg_update_already_latest, res.latestVersion)
                                            }
                                        )
                                    }
                                    is ReleaseCheckResult.NoPublishedRelease -> Unit
                                    is ReleaseCheckResult.Failed ->
                                        toast(getString(R.string.msg_update_check_failed, res.message))
                                }
                            }
                        },
                        onCopyFullLog = { label, isBootstrap, fallbackPreview ->
                            scope.launch {
                                val full = withContext(Dispatchers.IO) {
                                    SmapiPackageHelper.readFullLogFile(this@MainActivity, isBootstrap)
                                        .getOrNull()
                                }
                                val textToCopy = full?.takeIf { it.isNotBlank() } ?: fallbackPreview
                                if (textToCopy.isNotBlank()) {
                                    copyToClipboard(label, textToCopy, getString(R.string.msg_log_copied))
                                }
                            }
                        },
                        onUploadSmapiLog = {
                            if (logUploading) return@SmapixAppScreen
                            scope.launch {
                                logUploading = true
                                val res = withContext(Dispatchers.IO) {
                                    runCatching {
                                        val fullLog = SmapiPackageHelper.readFullLogFile(
                                            context = this@MainActivity,
                                            isBootstrap = false
                                        ).getOrThrow()
                                        SmapiNetworkHelper.uploadLogToSmapiIo(this@MainActivity, fullLog).getOrThrow()
                                    }
                                }
                                logUploading = false
                                res.onSuccess { uploaded ->
                                    uploadedLogResult = uploaded
                                    val shareText = buildDiscordLogShareText(uploaded.url, latestRootState)
                                    copyToClipboard("SMAPI Log Share", shareText, getString(R.string.msg_log_share_copied))
                                }.onFailure { err ->
                                    toast(getString(R.string.msg_upload_failed, err.message ?: ""))
                                }
                            }
                        },
                        onDismissUploadDialog = { uploadedLogResult = null },
                        onCopyShareLink = { url ->
                            copyToClipboard("SMAPI Log URL", url, getString(R.string.msg_link_copied))
                        },
                        onRefresh = { refreshCounter++ }
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        App.removeServiceListener(serviceListener)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        refreshCounter++
    }

    private fun handlePickedSmapiZip(uri: Uri) {
        val result = SmapiPackageHelper.importSmapiZip(this, uri, boundService)
        result.onSuccess { info ->
            homeStatusMessage = getString(R.string.msg_smapi_imported, info.versionLabel, info.sizeBytes / 1024)
            toast(getString(R.string.toast_smapi_imported))
            refreshCounter++
        }.onFailure { err ->
            val msg = getString(R.string.msg_import_failed, err.message ?: "")
            homeStatusMessage = msg
            toast(msg)
        }
    }

    private fun handlePickedModZips(uris: List<Uri>) {
        if (modBusy) return
        modBusy = true
        val existingMods = latestRootState?.mods.orEmpty()
        Thread {
            val result = SmapiPackageHelper.installModArchives(this, uris, existingMods)
            runOnUiThread {
                modBusy = false
                result.onSuccess { installed ->
                    val summary = if (installed.installedNames.size == 1) {
                        getString(R.string.msg_mod_installed_one, installed.installedNames.first())
                    } else {
                        resources.getQuantityString(
                            R.plurals.msg_mod_installed_multi,
                            installed.installedNames.size,
                            installed.installedNames.size
                        )
                    }
                    modStatusMessage = summary
                    toast(summary)
                    refreshCounter++
                }.onFailure { err ->
                    val msg = getString(R.string.msg_install_failed, err.message ?: "")
                    modStatusMessage = msg
                    toast(msg)
                }
            }
        }.start()
    }

    private fun handlePickedSaveZips(uris: List<Uri>) {
        if (saveBusy) return
        saveBusy = true
        Thread {
            val result = SmapiPackageHelper.importSaveArchives(this, uris)
            runOnUiThread {
                saveBusy = false
                result.onSuccess { imported ->
                    val summary = if (imported.importedFolders.size == 1) {
                        getString(R.string.msg_save_imported_one, imported.importedFolders.first())
                    } else {
                        resources.getQuantityString(
                            R.plurals.msg_save_imported_multi,
                            imported.importedFolders.size,
                            imported.importedFolders.size
                        )
                    }
                    saveStatusMessage = summary
                    toast(summary)
                    refreshCounter++
                }.onFailure { err ->
                    val msg = err.message ?: getString(R.string.err_save_import_failed)
                    saveStatusMessage = msg
                    toast(msg)
                }
            }
        }.start()
    }

    private fun handleExportSaveZip(folderName: String, outUri: Uri) {
        if (saveBusy) return
        saveBusy = true
        Thread {
            val result = SmapiPackageHelper.exportSaveZip(this, folderName, outUri)
            runOnUiThread {
                saveBusy = false
                result.onSuccess { bytes ->
                    val msg = getString(R.string.msg_save_exported, folderName, bytes / 1024L)
                    saveStatusMessage = msg
                    toast(msg)
                }.onFailure { err ->
                    val msg = err.message ?: getString(R.string.err_save_export_failed)
                    saveStatusMessage = msg
                    toast(msg)
                }
            }
        }.start()
    }

    private fun buildDiscordLogShareText(logUrl: String, rootState: RootStardewState?): String {
        val gameVer = SmapiPackageHelper.readStardewVersion(this) ?: "Unknown"
        val hostLabel = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
        val smapiVer = rootState?.smapiMetaVersion?.takeIf { it.isNotBlank() } ?: "Unknown"
        val smapiParts = buildList {
            add(smapiVer)
            rootState?.smapiMetaCommit?.takeIf { it.isNotBlank() }?.let { add(it) }
            if (rootState?.smapiMetaBuildType.equals("Debug", ignoreCase = true)) add("Debug")
            rootState?.smapiMetaBuildTimestamp?.takeIf { it.isNotBlank() }?.let { add(it) }
        }.joinToString("-")
        return buildString {
            appendLine("## :notepad_spiral: [SMAPI Android Log]($logUrl)")
            appendLine(":video_game: Game $gameVer")
            appendLine(":mobile_phone: SMAPIX $hostLabel")
            appendLine(":gear: SMAPI $smapiParts")
        }.trimEnd()
    }

    private fun launchStardewValley() {
        val intent = packageManager.getLaunchIntentForPackage(SmapiXposedModule.TARGET_PACKAGE)
        if (intent == null) {
            toast(getString(R.string.msg_game_not_found, SmapiXposedModule.TARGET_PACKAGE))
            return
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        startActivity(intent)
    }

    private fun openExternalUrl(url: String) {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        }.onFailure {
            toast(getString(R.string.msg_open_browser_failed))
        }
    }

    private fun copyToClipboard(label: String, text: String, toastMessage: String) {
        val cm = getSystemService(ClipboardManager::class.java) ?: return
        @Suppress("UsePropertyAccessSyntax")
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        toast(toastMessage)
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun SmapixAppScreen(
    service: XposedService?,
    refreshTick: Int,
    homeStatusMessage: String,
    modStatusMessage: String,
    saveStatusMessage: String,
    modBusy: Boolean,
    saveBusy: Boolean,
    logUploading: Boolean,
    uploadedLogResult: LogUploadResult?,
    smapiUpdateState: UpdateUiState,
    smapixUpdateState: UpdateUiState,
    onRootStateUpdated: (RootStardewState) -> Unit,
    onImportSmapiZip: () -> Unit,
    onInstallModZip: () -> Unit,
    onImportSaveZip: () -> Unit,
    onExportSave: (SavedGameInfo) -> Unit,
    onDeleteSave: (SavedGameInfo) -> Unit,
    onSaveSmapiSettings: (Boolean, Boolean, Boolean, Boolean) -> Unit,
    onToggleSmapi: (Boolean) -> Unit,
    onToggleMod: (InstalledModInfo, Boolean) -> Unit,
    onDeleteMod: (InstalledModInfo) -> Unit,
    onOpenModConfig: (InstalledModInfo) -> Unit,
    onRequestScope: () -> Unit,
    onRequestRoot: () -> Unit,
    onLaunchGame: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onCheckSmapiUpdate: (String?) -> Unit,
    onCheckSmapixUpdate: () -> Unit,
    onCopyFullLog: (String, Boolean, String) -> Unit,
    onUploadSmapiLog: () -> Unit,
    onDismissUploadDialog: () -> Unit,
    onCopyShareLink: (String) -> Unit,
    onRefresh: () -> Unit
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val uiPrefs = remember(context) { context.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE) }

    var currentTab by rememberSaveable { mutableStateOf(MainTab.Home) }
    var rootState by remember { mutableStateOf<RootStardewState?>(null) }

    var modSearchQuery by rememberSaveable { mutableStateOf("") }
    var modSearchExpanded by rememberSaveable { mutableStateOf(false) }
    var modSortMode by remember {
        mutableStateOf(
            ModSortMode.entries.getOrNull(uiPrefs.getInt(KEY_MOD_SORT_MODE, 0)) ?: ModSortMode.Name
        )
    }
    var modSortDescending by remember {
        mutableStateOf(uiPrefs.getBoolean(KEY_MOD_SORT_DESC, false))
    }

    val collapseModSearch = {
        keyboardController?.hide()
        modSearchQuery = ""
        modSearchExpanded = false
        focusManager.clearFocus()
    }

    val homeScroll = MiuixScrollBehavior()
    val modsScroll = MiuixScrollBehavior()
    val savesScroll = MiuixScrollBehavior()
    val logsScroll = MiuixScrollBehavior()

    val homeListState = rememberLazyListState()
    val modsListState = rememberLazyListState()
    val savesListState = rememberLazyListState()
    val logsListState = rememberLazyListState()

    val activeScrollBehavior = when (currentTab) {
        MainTab.Home -> homeScroll
        MainTab.Mods -> modsScroll
        MainTab.Saves -> savesScroll
        MainTab.Logs -> logsScroll
    }

    LaunchedEffect(currentTab) {
        if (currentTab != MainTab.Mods && modSearchExpanded) {
            keyboardController?.hide()
            focusManager.clearFocus()
            modSearchExpanded = false
        }
    }

    LaunchedEffect(modSearchQuery) {
        if (currentTab == MainTab.Mods) {
            modsListState.scrollToItem(0)
            if (modSearchQuery.trim().isEmpty()) {
                modsScroll.state.heightOffset = 0f
                modsScroll.state.contentOffset = 0f
            }
        }
    }

    LaunchedEffect(refreshTick) {
        val loaded = withContext(Dispatchers.IO) {
            SmapiPackageHelper.readRootStardewState(40_000)
        }
        rootState = loaded
        onRootStateUpdated(loaded)
    }

    val moduleState = remember(service, refreshTick) {
        val scopeList = runCatching { service?.scope ?: emptyList() }.getOrDefault(emptyList())
        val inScope = scopeList.contains(SmapiXposedModule.TARGET_PACKAGE)
        val prefs = runCatching { service?.getRemotePreferences(SmapiXposedModule.PREFS_CONFIG) }.getOrNull()
        val enableSmapi = prefs?.getBoolean(SmapiXposedModule.KEY_ENABLE_SMAPI, true) ?: true
        val smapiLabel = prefs?.getString("smapi_version_label", "") ?: ""
        val remoteFiles = runCatching { service?.listRemoteFiles()?.toList() ?: emptyList() }.getOrDefault(emptyList())
        val hasSmapiZip = remoteFiles.contains(SmapiXposedModule.REMOTE_SMAPI_ZIP)
        val gameVer = SmapiPackageHelper.readStardewVersion(context)
        ModuleSnapshot(
            connected = service != null,
            frameworkDesc = service?.let { "${it.frameworkName} ${it.frameworkVersion} (API ${it.apiVersion})" },
            inScope = inScope,
            enableSmapi = enableSmapi,
            smapiLabel = smapiLabel,
            hasSmapiZip = hasSmapiZip,
            gameVersion = gameVer
        )
    }

    val canSortMods = rootState?.hasRoot == true && rootState?.mods?.isNotEmpty() == true

    Scaffold(
        topBar = {
            TopAppBar(
                title = stringResource(currentTab.titleRes),
                scrollBehavior = activeScrollBehavior,
                actions = {
                    if (currentTab == MainTab.Mods) {
                        OverlayIconDropdownMenu(
                            entries = listOf(
                                DropdownEntry(
                                    items = ModSortMode.entries.map { mode ->
                                        DropdownItem(
                                            text = stringResource(mode.labelRes),
                                            selected = modSortMode == mode,
                                            onClick = {
                                                modSortMode = mode
                                                uiPrefs.edit { putInt(KEY_MOD_SORT_MODE, mode.ordinal) }
                                            }
                                        )
                                    }
                                ),
                                DropdownEntry(
                                    items = listOf(
                                        DropdownItem(
                                            text = stringResource(R.string.mods_sort_order_desc),
                                            selected = modSortDescending,
                                            onClick = {
                                                val nextDesc = !modSortDescending
                                                modSortDescending = nextDesc
                                                uiPrefs.edit { putBoolean(KEY_MOD_SORT_DESC, nextDesc) }
                                            }
                                        )
                                    )
                                )
                            ),
                            enabled = canSortMods
                        ) {
                            Icon(
                                modifier = Modifier.size(22.dp),
                                imageVector = TabIcons.Sort,
                                contentDescription = stringResource(R.string.mods_sort_title),
                                tint = if (canSortMods) {
                                    MiuixTheme.colorScheme.onSurface
                                } else {
                                    MiuixTheme.colorScheme.disabledOnSecondaryVariant
                                }
                            )
                        }
                    }
                },
                bottomContent = {
                    if (currentTab == MainTab.Mods) {
                        SearchBar(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp, bottom = 10.dp),
                            insideMargin = DpSize(16.dp, 0.dp),
                            expanded = modSearchExpanded,
                            onExpandedChange = { expanded ->
                                if (expanded) {
                                    modSearchExpanded = true
                                } else {
                                    collapseModSearch()
                                }
                            },
                            outsideEndAction = {
                                Text(
                                    text = stringResource(R.string.btn_cancel),
                                    color = MiuixTheme.colorScheme.primary,
                                    style = MiuixTheme.textStyles.main,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier
                                        .padding(end = 16.dp)
                                        .clip(CircleShape)
                                        .clickable(onClick = collapseModSearch)
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                )
                            },
                            inputField = {
                                InputField(
                                    query = modSearchQuery,
                                    onQueryChange = { modSearchQuery = it },
                                    onSearch = {
                                        keyboardController?.hide()
                                        focusManager.clearFocus()
                                    },
                                    expanded = modSearchExpanded,
                                    onExpandedChange = { expanded ->
                                        if (expanded) {
                                            modSearchExpanded = true
                                        } else {
                                            collapseModSearch()
                                        }
                                    },
                                    label = stringResource(R.string.mods_search_label),
                                )
                            },
                            content = {},
                        )
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = currentTab == MainTab.Home,
                    onClick = { currentTab = MainTab.Home },
                    icon = TabIcons.Home,
                    label = stringResource(MainTab.Home.navLabelRes)
                )
                NavigationBarItem(
                    selected = currentTab == MainTab.Mods,
                    onClick = { currentTab = MainTab.Mods },
                    icon = TabIcons.Mods,
                    label = stringResource(MainTab.Mods.navLabelRes)
                )
                NavigationBarItem(
                    selected = currentTab == MainTab.Saves,
                    onClick = { currentTab = MainTab.Saves },
                    icon = TabIcons.Saves,
                    label = stringResource(MainTab.Saves.navLabelRes)
                )
                NavigationBarItem(
                    selected = currentTab == MainTab.Logs,
                    onClick = { currentTab = MainTab.Logs },
                    icon = TabIcons.Logs,
                    label = stringResource(MainTab.Logs.navLabelRes)
                )
            }
        }
    ) { innerPadding ->
        val contentPadding = PaddingValues(
            start = 16.dp,
            top = innerPadding.calculateTopPadding() + 8.dp,
            end = 16.dp,
            bottom = innerPadding.calculateBottomPadding() + 16.dp
        )
        Box(modifier = Modifier.fillMaxSize()) {
            when (currentTab) {
                MainTab.Home -> HomeTabContent(
                    listState = homeListState,
                    scrollBehavior = homeScroll,
                    contentPadding = contentPadding,
                    moduleState = moduleState,
                    rootState = rootState,
                    statusMessage = homeStatusMessage,
                    smapiUpdateState = smapiUpdateState,
                    smapixUpdateState = smapixUpdateState,
                    onImportSmapiZip = onImportSmapiZip,
                    onToggleSmapi = onToggleSmapi,
                    onSaveSmapiSettings = onSaveSmapiSettings,
                    onRequestScope = onRequestScope,
                    onRequestRoot = onRequestRoot,
                    onLaunchGame = onLaunchGame,
                    onOpenUrl = onOpenUrl,
                    onCheckSmapiUpdate = onCheckSmapiUpdate,
                    onCheckSmapixUpdate = onCheckSmapixUpdate
                )

                MainTab.Mods -> ModsTabContent(
                    listState = modsListState,
                    scrollBehavior = modsScroll,
                    contentPadding = contentPadding,
                    rootState = rootState,
                    searchQuery = modSearchQuery,
                    sortMode = modSortMode,
                    sortDescending = modSortDescending,
                    statusMessage = modStatusMessage,
                    modBusy = modBusy,
                    onInstallModZip = onInstallModZip,
                    onToggleMod = onToggleMod,
                    onDeleteMod = onDeleteMod,
                    onOpenModConfig = onOpenModConfig,
                    onRequestRoot = onRequestRoot,
                    onRefresh = onRefresh
                )

                MainTab.Saves -> SavesTabContent(
                    listState = savesListState,
                    scrollBehavior = savesScroll,
                    contentPadding = contentPadding,
                    rootState = rootState,
                    statusMessage = saveStatusMessage,
                    saveBusy = saveBusy,
                    onImportSaveZip = onImportSaveZip,
                    onExportSave = onExportSave,
                    onDeleteSave = onDeleteSave,
                    onRequestRoot = onRequestRoot,
                    onRefresh = onRefresh
                )

                MainTab.Logs -> LogsTabContent(
                    listState = logsListState,
                    scrollBehavior = logsScroll,
                    contentPadding = contentPadding,
                    rootState = rootState,
                    refreshTick = refreshTick,
                    logUploading = logUploading,
                    uploadedLogResult = uploadedLogResult,
                    onRequestRoot = onRequestRoot,
                    onCopyFullLog = onCopyFullLog,
                    onUploadSmapiLog = onUploadSmapiLog,
                    onDismissUploadDialog = onDismissUploadDialog,
                    onCopyShareLink = onCopyShareLink,
                    onOpenUrl = onOpenUrl,
                    onRefresh = onRefresh
                )
            }
        }
    }
}

@Composable
private fun HomeTabContent(
    listState: LazyListState,
    scrollBehavior: top.yukonga.miuix.kmp.basic.ScrollBehavior,
    contentPadding: PaddingValues,
    moduleState: ModuleSnapshot,
    rootState: RootStardewState?,
    statusMessage: String,
    smapiUpdateState: UpdateUiState,
    smapixUpdateState: UpdateUiState,
    onImportSmapiZip: () -> Unit,
    onToggleSmapi: (Boolean) -> Unit,
    onSaveSmapiSettings: (Boolean, Boolean, Boolean, Boolean) -> Unit,
    onRequestScope: () -> Unit,
    onRequestRoot: () -> Unit,
    onLaunchGame: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onCheckSmapiUpdate: (String?) -> Unit,
    onCheckSmapixUpdate: () -> Unit
) {
    val hasRoot = rootState?.hasRoot == true
    val allReady = moduleState.connected &&
        moduleState.inScope &&
        hasRoot &&
        moduleState.gameVersion != null &&
        (!moduleState.enableSmapi || moduleState.hasSmapiZip)

    val installedSmapiVersion = remember(moduleState.smapiLabel, rootState?.smapiMetaVersion) {
        SmapiNetworkHelper.extractDottedVersion(rootState?.smapiMetaVersion)
            ?: SmapiNetworkHelper.extractDottedVersion(moduleState.smapiLabel)
    }

    val smapiLatestAvailable = (smapiUpdateState as? UpdateUiState.Resolved)
        ?.result as? ReleaseCheckResult.Available
    val smapiHasUpdate = smapiLatestAvailable != null &&
        installedSmapiVersion != null &&
        SmapiNetworkHelper.compareDottedVersions(smapiLatestAvailable.latestVersion, installedSmapiVersion) > 0

    val badgeText = stringResource(
        when {
            !moduleState.connected -> R.string.badge_inactive
            !moduleState.inScope -> R.string.badge_no_scope
            rootState == null -> R.string.badge_checking
            !hasRoot -> R.string.badge_no_root
            moduleState.gameVersion == null -> R.string.badge_no_game
            moduleState.enableSmapi && !moduleState.hasSmapiZip -> R.string.badge_need_smapi
            else -> R.string.badge_ready
        }
    )

    val headlineText = stringResource(
        when {
            moduleState.gameVersion == null -> R.string.headline_no_game
            !moduleState.connected -> R.string.headline_enable_lsposed
            !moduleState.inScope -> R.string.headline_add_scope
            rootState != null && !hasRoot -> R.string.headline_grant_root
            moduleState.enableSmapi && !moduleState.hasSmapiZip -> R.string.headline_import_smapi
            else -> R.string.headline_ready
        }
    )

    val gameVerLabel = moduleState.gameVersion ?: stringResource(R.string.subline_game_not_installed)
    val frameworkLabel = moduleState.frameworkDesc ?: stringResource(R.string.status_framework_inactive)
    val rootSuffix = when (rootState) {
        null -> ""
        else -> " · " + stringResource(
            if (hasRoot) R.string.subline_root_granted else R.string.subline_root_denied
        )
    }
    val sublineText = stringResource(R.string.subline_game_framework, gameVerLabel, frameworkLabel) + rootSuffix

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection)
            .overScrollVertical(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "hero") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                insideMargin = PaddingValues(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = headlineText,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MiuixTheme.colorScheme.onSurfaceContainer
                        )
                        Text(
                            text = sublineText,
                            fontSize = 12.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                        )
                    }

                    // Explicit ready green vs theme error token from Miuix color-lookup.md
                    val pillBg = if (allReady) Color(0x1A2EBD66) else Color(0x1AE94634)
                    val pillFg = if (allReady) Color(0xFF1B9A50) else MiuixTheme.colorScheme.error
                    Card(
                        colors = CardDefaults.defaultColors(color = pillBg, contentColor = pillFg),
                        cornerRadius = 10.dp,
                        insideMargin = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = badgeText,
                            color = pillFg,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                if (statusMessage.isNotEmpty()) {
                    Text(
                        text = statusMessage,
                        modifier = Modifier.padding(top = 10.dp),
                        fontSize = 13.sp,
                        color = MiuixTheme.colorScheme.primary
                    )
                } else if (smapiHasUpdate) {
                    Text(
                        text = stringResource(R.string.hint_smapi_update_banner, smapiLatestAvailable.latestVersion),
                        modifier = Modifier
                            .padding(top = 10.dp)
                            .clickable { onOpenUrl(smapiLatestAvailable.releaseUrl) },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = MiuixTheme.colorScheme.primary
                    )
                } else if (moduleState.enableSmapi && !moduleState.hasSmapiZip) {
                    Text(
                        text = stringResource(R.string.hint_nexus_download_import),
                        modifier = Modifier.padding(top = 10.dp),
                        fontSize = 12.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                    )
                }

                if (moduleState.enableSmapi && !moduleState.hasSmapiZip) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        TextButton(
                            text = stringResource(R.string.btn_download_smapi),
                            onClick = { onOpenUrl(SmapiNetworkHelper.URL_NEXUS_SMAPI) },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.textButtonColors()
                        )
                        TextButton(
                            text = stringResource(R.string.btn_launch_game),
                            onClick = onLaunchGame,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.textButtonColorsPrimary()
                        )
                    }
                } else {
                    TextButton(
                        text = stringResource(
                            if (moduleState.enableSmapi) R.string.btn_launch_smapi else R.string.btn_launch_vanilla
                        ),
                        onClick = onLaunchGame,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 14.dp),
                        colors = ButtonDefaults.textButtonColorsPrimary()
                    )
                }
            }
        }

        item(key = "section-setup") {
            SectionTitle(text = stringResource(R.string.section_setup))
        }

        item(key = "setup-card") {
            Card(modifier = Modifier.fillMaxWidth()) {
                if (moduleState.connected && !moduleState.inScope) {
                    ArrowPreference(
                        title = stringResource(R.string.pref_add_scope_title),
                        summary = stringResource(R.string.pref_add_scope_summary),
                        onClick = onRequestScope
                    )
                }
                if (rootState != null && !hasRoot) {
                    ArrowPreference(
                        title = stringResource(R.string.pref_grant_root_title),
                        summary = stringResource(R.string.pref_grant_root_summary),
                        onClick = onRequestRoot
                    )
                }
                val installedDisplay = buildString {
                    val ver = installedSmapiVersion
                        ?: moduleState.smapiLabel.ifEmpty { stringResource(R.string.pref_smapi_zip_imported_default) }
                    append(ver)
                    val commit = rootState?.smapiMetaCommit
                    if (!commit.isNullOrEmpty()) {
                        append('-').append(commit)
                    }
                    if (rootState?.smapiMetaBuildType.equals("Debug", ignoreCase = true)) {
                        append("-Debug")
                    }
                    val build = rootState?.smapiMetaBuildCode
                    if (!build.isNullOrEmpty()) {
                        append(" (Build ").append(build).append(')')
                    }
                }
                val smapiSummary = if (moduleState.hasSmapiZip) {
                    stringResource(R.string.pref_smapi_zip_summary_imported, installedDisplay)
                } else {
                    stringResource(R.string.pref_smapi_zip_summary_empty)
                }
                ArrowPreference(
                    title = stringResource(R.string.pref_smapi_zip_title),
                    summary = smapiSummary,
                    onClick = onImportSmapiZip
                )
                val smapiUpdateSummary = formatUpdateSummary(
                    state = smapiUpdateState,
                    currentVersion = installedSmapiVersion
                )
                ArrowPreference(
                    title = stringResource(R.string.pref_smapi_update_title),
                    summary = smapiUpdateSummary,
                    onClick = {
                        if (smapiHasUpdate) {
                            onOpenUrl(smapiLatestAvailable.releaseUrl)
                        } else {
                            onCheckSmapiUpdate(installedSmapiVersion)
                        }
                    }
                )
                ArrowPreference(
                    title = stringResource(R.string.pref_get_smapi_title),
                    summary = stringResource(R.string.pref_get_smapi_summary),
                    onClick = { onOpenUrl(SmapiNetworkHelper.URL_NEXUS_SMAPI) }
                )
                SwitchPreference(
                    title = stringResource(R.string.pref_enable_smapi_title),
                    summary = stringResource(R.string.pref_enable_smapi_summary),
                    checked = moduleState.enableSmapi,
                    onCheckedChange = onToggleSmapi
                )
                if (hasRoot) {
                    var showSettingsDialog by remember { mutableStateOf(false) }
                    val curSettings = rootState.settings
                    var draftNoMods by remember(showSettingsDialog) { mutableStateOf(curSettings.noMods) }
                    var draftSkipIntro by remember(showSettingsDialog) { mutableStateOf(curSettings.skipIntro) }
                    var draftAdb by remember(showSettingsDialog) { mutableStateOf(curSettings.adb) }
                    var draftRewriteCache by remember(showSettingsDialog) { mutableStateOf(curSettings.rewriteCacheEnabled) }

                    ArrowPreference(
                        title = stringResource(R.string.pref_smapi_settings_title),
                        summary = stringResource(R.string.pref_smapi_settings_summary),
                        onClick = { showSettingsDialog = true }
                    )

                    OverlayDialog(
                        show = showSettingsDialog,
                        title = stringResource(R.string.smapi_settings_dialog_title),
                        onDismissRequest = { showSettingsDialog = false }
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            SwitchPreference(
                                title = stringResource(R.string.smapi_setting_no_mods_title),
                                summary = stringResource(R.string.smapi_setting_no_mods_summary),
                                checked = draftNoMods,
                                onCheckedChange = { draftNoMods = it }
                            )
                            SwitchPreference(
                                title = stringResource(R.string.smapi_setting_skip_intro_title),
                                summary = stringResource(R.string.smapi_setting_skip_intro_summary),
                                checked = draftSkipIntro,
                                onCheckedChange = { draftSkipIntro = it }
                            )
                            SwitchPreference(
                                title = stringResource(R.string.smapi_setting_adb_title),
                                summary = stringResource(R.string.smapi_setting_adb_summary),
                                checked = draftAdb,
                                onCheckedChange = { draftAdb = it }
                            )
                            SwitchPreference(
                                title = stringResource(R.string.smapi_setting_rewrite_cache_title),
                                summary = stringResource(R.string.smapi_setting_rewrite_cache_summary),
                                checked = draftRewriteCache,
                                onCheckedChange = { draftRewriteCache = it }
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                TextButton(
                                    text = stringResource(R.string.btn_cancel),
                                    onClick = { showSettingsDialog = false },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.textButtonColors()
                                )
                                TextButton(
                                    text = stringResource(R.string.btn_save),
                                    onClick = {
                                        showSettingsDialog = false
                                        onSaveSmapiSettings(draftNoMods, draftSkipIntro, draftAdb, draftRewriteCache)
                                    },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.textButtonColorsPrimary()
                                )
                            }
                        }
                    }
                }
            }
        }

        item(key = "section-about") {
            SectionTitle(text = stringResource(R.string.section_about))
        }

        item(key = "about-card") {
            val smapixAvailable = (smapixUpdateState as? UpdateUiState.Resolved)
                ?.result as? ReleaseCheckResult.Available
            val smapixHasUpdate = smapixAvailable != null &&
                SmapiNetworkHelper.compareDottedVersions(smapixAvailable.latestVersion, BuildConfig.VERSION_NAME) > 0
            val smapixSummaryStatus = formatUpdateSummary(
                state = smapixUpdateState,
                currentVersion = BuildConfig.VERSION_NAME
            )
            Card(modifier = Modifier.fillMaxWidth()) {
                ArrowPreference(
                    title = stringResource(R.string.about_smapix_version_title),
                    summary = stringResource(
                        R.string.about_smapix_version_summary,
                        BuildConfig.VERSION_NAME,
                        BuildConfig.VERSION_CODE,
                        smapixSummaryStatus
                    ),
                    onClick = {
                        if (smapixHasUpdate) {
                            onOpenUrl(smapixAvailable.releaseUrl)
                        } else {
                            onCheckSmapixUpdate()
                        }
                    }
                )
                ArrowPreference(
                    title = stringResource(R.string.about_smapix_repo_title),
                    summary = stringResource(R.string.about_author),
                    onClick = { onOpenUrl(SmapiNetworkHelper.URL_SMAPIX_REPO) }
                )
            }
        }
    }
}

@Composable
private fun formatUpdateSummary(state: UpdateUiState, currentVersion: String?): String = when (state) {
    UpdateUiState.Idle -> stringResource(R.string.update_tap_to_check)
    UpdateUiState.Checking -> stringResource(R.string.update_checking)
    is UpdateUiState.Resolved -> when (val res = state.result) {
        is ReleaseCheckResult.Available -> when {
            currentVersion == null -> stringResource(R.string.update_latest_info, res.latestVersion)
            SmapiNetworkHelper.compareDottedVersions(res.latestVersion, currentVersion) > 0 ->
                stringResource(R.string.update_new_available, res.latestVersion)
            else -> stringResource(R.string.update_up_to_date, res.latestVersion)
        }
        is ReleaseCheckResult.NoPublishedRelease -> stringResource(R.string.update_no_release)
        is ReleaseCheckResult.Failed -> stringResource(R.string.update_failed, res.message)
    }
}

private fun matchesModSearchQuery(query: String, mod: InstalledModInfo): Boolean {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return true
    val terms = trimmed.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (terms.isEmpty()) return true
    val haystack = listOf(mod.displayName, mod.folderName, mod.author, mod.uniqueId)
        .joinToString(" ")
        .lowercase()
    return terms.all { haystack.contains(it) }
}

@Composable
private fun ModsTabContent(
    listState: LazyListState,
    scrollBehavior: top.yukonga.miuix.kmp.basic.ScrollBehavior,
    contentPadding: PaddingValues,
    rootState: RootStardewState?,
    searchQuery: String,
    sortMode: ModSortMode,
    sortDescending: Boolean,
    statusMessage: String,
    modBusy: Boolean,
    onInstallModZip: () -> Unit,
    onToggleMod: (InstalledModInfo, Boolean) -> Unit,
    onDeleteMod: (InstalledModInfo) -> Unit,
    onOpenModConfig: (InstalledModInfo) -> Unit,
    onRequestRoot: () -> Unit,
    onRefresh: () -> Unit
) {
    val hasRoot = rootState?.hasRoot == true
    val mods = rootState?.mods.orEmpty()
    val noModsActive = rootState?.settings?.noMods == true
    val enabledCount = mods.count { it.enabled }
    val disabledCount = mods.size - enabledCount
    var filterMode by rememberSaveable { mutableStateOf(ModFilterMode.All) }

    val visibleMods = remember(mods, searchQuery, sortMode, sortDescending, filterMode) {
        val filtered = mods.filter { mod ->
            val matchesFilter = when (filterMode) {
                ModFilterMode.All -> true
                ModFilterMode.Enabled -> mod.enabled
                ModFilterMode.Disabled -> !mod.enabled
            }
            matchesFilter && matchesModSearchQuery(searchQuery, mod)
        }
        val secondaryComparator: Comparator<InstalledModInfo> = when (sortMode) {
            ModSortMode.Name -> {
                if (sortDescending) {
                    compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.displayName }
                } else {
                    compareBy(String.CASE_INSENSITIVE_ORDER) { it.displayName }
                }
            }
            ModSortMode.Date -> {
                if (sortDescending) {
                    compareByDescending<InstalledModInfo> { it.modifiedEpochSec }
                        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.displayName }
                } else {
                    compareBy<InstalledModInfo> { it.modifiedEpochSec }
                        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.displayName }
                }
            }
            ModSortMode.Size -> {
                if (sortDescending) {
                    compareByDescending<InstalledModInfo> { it.sizeKb }
                        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.displayName }
                } else {
                    compareBy<InstalledModInfo> { it.sizeKb }
                        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.displayName }
                }
            }
        }
        filtered.sortedWith(
            compareByDescending<InstalledModInfo> { it.enabled }.then(secondaryComparator)
        )
    }

    var activeMod by remember { mutableStateOf<InstalledModInfo?>(null) }
    var showModDialog by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection)
            .overScrollVertical(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "mods-action-card") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                insideMargin = PaddingValues(16.dp)
            ) {
                Text(
                    text = when {
                        rootState == null -> stringResource(R.string.mods_checking_root)
                        !hasRoot -> stringResource(R.string.mods_need_root)
                        mods.isEmpty() -> stringResource(R.string.mods_none_installed)
                        else -> pluralStringResource(R.plurals.mods_count_summary, mods.size, mods.size, enabledCount)
                    },
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurfaceContainer
                )
                Text(
                    text = stringResource(R.string.mods_install_hint),
                    modifier = Modifier.padding(top = 4.dp),
                    fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                )
                if (statusMessage.isNotEmpty()) {
                    Text(
                        text = statusMessage,
                        modifier = Modifier.padding(top = 8.dp),
                        fontSize = 12.sp,
                        color = MiuixTheme.colorScheme.primary
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (rootState != null && !hasRoot) {
                        TextButton(
                            text = stringResource(R.string.btn_grant_root),
                            onClick = onRequestRoot,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.textButtonColorsPrimary()
                        )
                    } else {
                        TextButton(
                            text = stringResource(if (modBusy) R.string.btn_processing else R.string.btn_install_mod_zip),
                            onClick = onInstallModZip,
                            enabled = hasRoot && !modBusy,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.textButtonColorsPrimary()
                        )
                    }
                    TextButton(
                        text = stringResource(R.string.btn_refresh),
                        onClick = onRefresh,
                        colors = ButtonDefaults.textButtonColors()
                    )
                }
            }
        }

        if (hasRoot) {
            if (noModsActive) {
                item(key = "mods-nomods-banner") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.defaultColors(
                            color = MiuixTheme.colorScheme.errorContainer
                        ),
                        insideMargin = PaddingValues(14.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.mods_no_mods_banner),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = MiuixTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            if (mods.isNotEmpty()) {
                item(key = "mods-filter-chips") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val chipData = listOf(
                            ModFilterMode.All to stringResource(R.string.mods_filter_all, mods.size),
                            ModFilterMode.Enabled to stringResource(R.string.mods_filter_enabled, enabledCount),
                            ModFilterMode.Disabled to stringResource(R.string.mods_filter_disabled, disabledCount)
                        )
                        chipData.forEach { (mode, label) ->
                            val selected = filterMode == mode
                            TextButton(
                                text = label,
                                onClick = { filterMode = mode },
                                modifier = Modifier.weight(1f),
                                colors = if (selected) {
                                    ButtonDefaults.textButtonColorsPrimary()
                                } else {
                                    ButtonDefaults.textButtonColors()
                                },
                                insideMargin = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
            }

            item(key = "mods-section-title") {
                val title = when {
                    mods.isEmpty() -> stringResource(R.string.mods_list_empty_title)
                    searchQuery.isNotBlank() -> pluralStringResource(
                        R.plurals.mods_filtered_count,
                        mods.size,
                        visibleMods.size,
                        mods.size
                    )
                    else -> stringResource(R.string.mods_list_title)
                }
                SectionTitle(text = title)
            }

            if (mods.isEmpty()) {
                item(key = "mods-empty-card") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        insideMargin = PaddingValues(16.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.mods_empty_desc),
                            fontSize = 13.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                        )
                    }
                }
            } else if (visibleMods.isEmpty()) {
                item(key = "mods-no-match-card") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        insideMargin = PaddingValues(16.dp)
                    ) {
                        Text(
                            text = if (searchQuery.isNotBlank()) {
                                stringResource(R.string.mods_no_match, searchQuery.trim())
                            } else {
                                stringResource(R.string.mods_no_match_filter)
                            },
                            fontSize = 13.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                        )
                    }
                }
            } else {
                item(key = "mods-list-card") {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        visibleMods.forEachIndexed { index, mod ->
                            if (index > 0) {
                                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                            }
                            val summaryText = buildModRowSummary(mod)
                            BasicComponent(
                                title = mod.displayName,
                                summary = summaryText,
                                enabled = !modBusy,
                                titleColor = BasicComponentDefaults.titleColor(
                                    color = if (mod.enabled && !noModsActive) {
                                        MiuixTheme.colorScheme.onSurface
                                    } else {
                                        MiuixTheme.colorScheme.onSurfaceVariantSummary
                                    }
                                ),
                                endActions = {
                                    Switch(
                                        checked = mod.enabled,
                                        onCheckedChange = { checked -> onToggleMod(mod, checked) },
                                        enabled = !modBusy && !noModsActive
                                    )
                                },
                                onClick = {
                                    activeMod = mod
                                    confirmDelete = false
                                    showModDialog = true
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    val dialogMod = activeMod
    val versionLine = if (dialogMod != null && dialogMod.version.isNotEmpty()) {
        stringResource(R.string.mod_dialog_version, dialogMod.version)
    } else {
        ""
    }
    val authorLine = if (dialogMod != null && dialogMod.author.isNotEmpty()) {
        stringResource(R.string.mod_dialog_author, dialogMod.author)
    } else {
        ""
    }
    val uniqueIdLine = if (dialogMod != null && dialogMod.uniqueId.isNotEmpty()) {
        stringResource(R.string.mod_dialog_unique_id, dialogMod.uniqueId)
    } else {
        ""
    }
    val descriptionLine = dialogMod?.description
        ?.replace(Regex("\\s+"), " ")
        ?.trim()
        .orEmpty()
    val dialogSummary = dialogMod?.let {
        listOfNotNull(
            versionLine.takeIf { s -> s.isNotEmpty() },
            authorLine.takeIf { s -> s.isNotEmpty() },
            uniqueIdLine.takeIf { s -> s.isNotEmpty() }
        ).joinToString("\n").ifEmpty { null }
    }
    OverlayDialog(
        show = showModDialog && dialogMod != null,
        title = dialogMod?.displayName,
        summary = dialogSummary,
        onDismissRequest = {
            showModDialog = false
            confirmDelete = false
        },
        onDismissFinished = {
            activeMod = null
            confirmDelete = false
        }
    ) {
        if (dialogMod != null) {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (!confirmDelete && descriptionLine.isNotEmpty()) {
                    if (dialogSummary != null) {
                        HorizontalDivider(modifier = Modifier.padding(bottom = 12.dp))
                    }
                    Text(
                        text = descriptionLine,
                        fontSize = MiuixTheme.textStyles.body1.fontSize,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 14.dp)
                    )
                }
                if (confirmDelete) {
                    Text(
                        text = stringResource(R.string.mod_dialog_confirm_delete, dialogMod.folderName),
                        fontSize = 13.sp,
                        color = MiuixTheme.colorScheme.error,
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        TextButton(
                            text = stringResource(R.string.btn_cancel),
                            onClick = { confirmDelete = false },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.textButtonColors()
                        )
                        TextButton(
                            text = stringResource(R.string.btn_confirm_delete),
                            onClick = {
                                showModDialog = false
                                onDeleteMod(dialogMod)
                            },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.textButtonColors(
                                color = MiuixTheme.colorScheme.error,
                                textColor = MiuixTheme.colorScheme.onError
                            )
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        TextButton(
                            text = stringResource(R.string.btn_edit_config),
                            onClick = {
                                showModDialog = false
                                onOpenModConfig(dialogMod)
                            },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.textButtonColorsPrimary()
                        )
                        TextButton(
                            text = stringResource(if (dialogMod.enabled) R.string.btn_disable else R.string.btn_enable),
                            onClick = {
                                showModDialog = false
                                onToggleMod(dialogMod, !dialogMod.enabled)
                            },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.textButtonColors()
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        TextButton(
                            text = stringResource(R.string.btn_delete),
                            onClick = { confirmDelete = true },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.textButtonColors(
                                color = Color(0x1AE94634),
                                textColor = MiuixTheme.colorScheme.error
                            )
                        )
                        TextButton(
                            text = stringResource(R.string.btn_close),
                            onClick = { showModDialog = false },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.textButtonColors()
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LogsTabContent(
    listState: LazyListState,
    scrollBehavior: top.yukonga.miuix.kmp.basic.ScrollBehavior,
    contentPadding: PaddingValues,
    rootState: RootStardewState?,
    refreshTick: Int,
    logUploading: Boolean,
    uploadedLogResult: LogUploadResult?,
    onRequestRoot: () -> Unit,
    onCopyFullLog: (String, Boolean, String) -> Unit,
    onUploadSmapiLog: () -> Unit,
    onDismissUploadDialog: () -> Unit,
    onCopyShareLink: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onRefresh: () -> Unit
) {
    val context = LocalContext.current
    val hasRoot = rootState?.hasRoot == true
    var source by rememberSaveable { mutableStateOf(LogSource.Smapi) }
    var filterOption by rememberSaveable { mutableStateOf(LogFilterOption.All) }
    val sourceLabel = stringResource(source.labelRes)

    val tailLogText = when (source) {
        LogSource.Smapi -> rootState?.latestLog
        LogSource.Bootstrap -> rootState?.bootstrapLog
    }
    var fullLogText by remember(source, refreshTick, hasRoot) { mutableStateOf<String?>(null) }
    LaunchedEffect(source, refreshTick, hasRoot) {
        fullLogText = if (hasRoot) {
            withContext(Dispatchers.IO) {
                SmapiPackageHelper.readFullLogFile(context, isBootstrap = source == LogSource.Bootstrap)
                    .getOrNull()
                    ?.takeIf { it.isNotEmpty() }
            }
        } else {
            null
        }
    }

    val activeLogText = fullLogText ?: tailLogText

    var parsedLines by remember { mutableStateOf<List<ParsedLogLine>>(emptyList()) }
    LaunchedEffect(activeLogText) {
        parsedLines = if (activeLogText.isNullOrEmpty()) {
            emptyList()
        } else {
            withContext(Dispatchers.Default) {
                LogParser.parseLines(activeLogText)
            }
        }
    }

    val severityCounts = remember(parsedLines) {
        parsedLines.groupingBy { it.severity }.eachCount()
    }

    val matchingLines = remember(parsedLines, filterOption) {
        val targetSeverity = filterOption.severity
        if (targetSeverity == null) parsedLines
        else parsedLines.filter { it.severity == targetSeverity }
    }

    val logChunks = remember(matchingLines) { matchingLines.chunked(25) }
    val surfaceColor = CardDefaults.defaultColors().color
    val errorColor = MiuixTheme.colorScheme.error
    val warnColor = Color(0xFFD97706)
    val infoColor = MiuixTheme.colorScheme.primary
    val debugTraceColor = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val otherColor = MiuixTheme.colorScheme.onSurfaceContainerVariant

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection)
            .overScrollVertical(),
        contentPadding = contentPadding
    ) {
        item(key = "logs-controls") {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                insideMargin = PaddingValues(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LogSource.entries.forEach { entry ->
                        val selected = source == entry
                        TextButton(
                            text = stringResource(entry.labelRes),
                            onClick = { source = entry },
                            modifier = Modifier.weight(1f),
                            colors = if (selected) {
                                ButtonDefaults.textButtonColorsPrimary()
                            } else {
                                ButtonDefaults.textButtonColors()
                            }
                        )
                    }
                }

                if (hasRoot && parsedLines.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        LogFilterOption.entries.forEach { option ->
                            val selected = filterOption == option
                            val count = if (option.severity == null) {
                                parsedLines.size
                            } else {
                                severityCounts[option.severity] ?: 0
                            }
                            if (option == LogFilterOption.All || count > 0 || selected) {
                                val bgColor = if (selected) {
                                    MiuixTheme.colorScheme.tertiaryContainer
                                } else {
                                    MiuixTheme.colorScheme.secondaryContainer
                                }
                                val fgColor = if (selected) {
                                    MiuixTheme.colorScheme.onTertiaryContainer
                                } else {
                                    MiuixTheme.colorScheme.onSecondaryContainer
                                }
                                Card(
                                    colors = CardDefaults.defaultColors(color = bgColor, contentColor = fgColor),
                                    cornerRadius = 10.dp,
                                    insideMargin = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    modifier = Modifier.clickable { filterOption = option }
                                ) {
                                    Text(
                                        text = if (option == LogFilterOption.All) {
                                            stringResource(option.labelRes)
                                        } else {
                                            "${stringResource(option.labelRes)} ($count)"
                                        },
                                        fontSize = 12.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = fgColor
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (rootState != null && !hasRoot) {
                        TextButton(
                            text = stringResource(R.string.btn_grant_root),
                            onClick = onRequestRoot,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.textButtonColorsPrimary()
                        )
                    } else {
                        TextButton(
                            text = stringResource(R.string.btn_copy_log),
                            onClick = {
                                val text = activeLogText.orEmpty()
                                if (text.isNotBlank()) {
                                    onCopyFullLog(sourceLabel, source == LogSource.Bootstrap, text)
                                }
                            },
                            enabled = !activeLogText.isNullOrBlank(),
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.textButtonColors()
                        )
                        if (source == LogSource.Smapi) {
                            TextButton(
                                text = stringResource(if (logUploading) R.string.btn_uploading else R.string.btn_upload_log),
                                onClick = onUploadSmapiLog,
                                enabled = !logUploading && !activeLogText.isNullOrBlank(),
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.textButtonColorsPrimary()
                            )
                        }
                    }
                    TextButton(
                        text = stringResource(R.string.btn_refresh),
                        onClick = onRefresh,
                        colors = ButtonDefaults.textButtonColors()
                    )
                }
            }
        }

        when {
            rootState == null -> item(key = "logs-loading") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    insideMargin = PaddingValues(16.dp)
                ) {
                    Text(
                        text = stringResource(R.string.logs_loading),
                        fontSize = 13.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                    )
                }
            }

            !hasRoot -> item(key = "logs-noroot") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    insideMargin = PaddingValues(16.dp)
                ) {
                    Text(
                        text = stringResource(R.string.logs_no_root),
                        fontSize = 13.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                    )
                }
            }

            parsedLines.isEmpty() -> item(key = "logs-empty") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    insideMargin = PaddingValues(16.dp)
                ) {
                    Text(
                        text = if (!activeLogText.isNullOrBlank()) {
                            stringResource(R.string.logs_loading)
                        } else {
                            stringResource(R.string.logs_empty, sourceLabel)
                        },
                        fontSize = 13.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                    )
                }
            }

            matchingLines.isEmpty() -> item(key = "logs-filter-empty") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    insideMargin = PaddingValues(16.dp)
                ) {
                    Text(
                        text = stringResource(R.string.logs_filter_empty),
                        fontSize = 13.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                    )
                }
            }

            else -> itemsIndexed(
                items = logChunks,
                key = { idx, _ -> "logs-chunk-$idx" }
            ) { chunkIdx, chunk ->
                val chunkShape: Shape = when {
                    logChunks.size <= 1 -> RoundedCornerShape(16.dp)
                    chunkIdx == 0 -> RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
                    chunkIdx == logChunks.lastIndex -> RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)
                    else -> RectangleShape
                }
                val chunkAnnotated = remember(
                    chunk,
                    errorColor,
                    warnColor,
                    infoColor,
                    debugTraceColor,
                    otherColor
                ) {
                    buildAnnotatedString {
                        chunk.forEachIndexed { lineIdx, entry ->
                            if (lineIdx > 0) append('\n')
                            val lineColor = when (entry.severity) {
                                LogSeverity.Error -> errorColor
                                LogSeverity.Warn -> warnColor
                                LogSeverity.Info -> infoColor
                                LogSeverity.Debug, LogSeverity.Trace -> debugTraceColor
                                LogSeverity.Other -> otherColor
                            }
                            withStyle(SpanStyle(color = lineColor)) {
                                append(entry.text.ifEmpty { " " })
                            }
                        }
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(chunkShape)
                        .background(surfaceColor)
                        .padding(
                            start = 14.dp,
                            end = 14.dp,
                            top = if (chunkIdx == 0) 14.dp else 1.dp,
                            bottom = if (chunkIdx == logChunks.lastIndex) 14.dp else 1.dp
                        )
                ) {
                    SelectionContainer {
                        Text(
                            text = chunkAnnotated,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }

    OverlayDialog(
        show = uploadedLogResult != null,
        title = if (uploadedLogResult?.reused == true) {
            stringResource(R.string.log_share_title_reused)
        } else {
            stringResource(R.string.log_share_title_uploaded)
        },
        summary = uploadedLogResult?.let { res ->
            stringResource(
                if (res.reused) R.string.log_share_summary_reused else R.string.log_share_summary_uploaded,
                res.url
            )
        },
        onDismissRequest = onDismissUploadDialog
    ) {
        val url = uploadedLogResult?.url
        if (url != null) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TextButton(
                        text = stringResource(R.string.btn_copy_link),
                        onClick = { onCopyShareLink(url) },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColors()
                    )
                    TextButton(
                        text = stringResource(R.string.btn_open_browser),
                        onClick = {
                            onDismissUploadDialog()
                            onOpenUrl(url)
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColorsPrimary()
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                TextButton(
                    text = stringResource(R.string.btn_close),
                    onClick = onDismissUploadDialog,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.textButtonColors()
                )
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    // Match Card inner content margin (16.dp) inside the 16.dp LazyColumn contentPadding.
    SmallTitle(
        text = text,
        insideMargin = PaddingValues(horizontal = 16.dp, vertical = 4.dp)
    )
}

@Composable
private fun buildModRowSummary(mod: InstalledModInfo): String {
    val disabledText = if (mod.disabledViaSettings) {
        stringResource(R.string.mods_disabled_via_settings)
    } else {
        stringResource(R.string.mod_row_disabled)
    }
    val folderFallback = stringResource(R.string.mod_row_folder_fallback)
    return buildString {
        if (!mod.enabled) append(disabledText)
        if (mod.version.isNotEmpty()) {
            if (isNotEmpty()) append(" · ")
            append("v${mod.version}")
        }
        if (mod.author.isNotEmpty()) {
            if (isNotEmpty()) append(" · ")
            append(mod.author)
        }
        if (mod.sizeKb > 0L) {
            if (isNotEmpty()) append(" · ")
            append(formatSizeKb(mod.sizeKb))
        }
        if (mod.modifiedEpochSec > 0L) {
            if (isNotEmpty()) append(" · ")
            append(formatEpochDate(mod.modifiedEpochSec))
        }
        if (isEmpty()) {
            append(if (mod.hasManifest) mod.folderName else folderFallback)
        }
    }
}

private fun formatSizeKb(sizeKb: Long): String {
    return if (sizeKb >= 1024L) {
        String.format(Locale.US, "%.1f MB", sizeKb / 1024.0)
    } else {
        "$sizeKb KB"
    }
}

@Composable
private fun SavesTabContent(
    listState: LazyListState,
    scrollBehavior: top.yukonga.miuix.kmp.basic.ScrollBehavior,
    contentPadding: PaddingValues,
    rootState: RootStardewState?,
    statusMessage: String,
    saveBusy: Boolean,
    onImportSaveZip: () -> Unit,
    onExportSave: (SavedGameInfo) -> Unit,
    onDeleteSave: (SavedGameInfo) -> Unit,
    onRequestRoot: () -> Unit,
    onRefresh: () -> Unit
) {
    val hasRoot = rootState?.hasRoot == true
    val saves = rootState?.saves.orEmpty()
    var activeSave by remember { mutableStateOf<SavedGameInfo?>(null) }
    var showSaveDialog by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection)
            .overScrollVertical(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "saves-action-card") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                insideMargin = PaddingValues(16.dp)
            ) {
                Text(
                    text = when {
                        rootState == null -> stringResource(R.string.mods_checking_root)
                        !hasRoot -> stringResource(R.string.mods_need_root)
                        saves.isEmpty() -> stringResource(R.string.saves_none)
                        else -> pluralStringResource(R.plurals.saves_count_summary, saves.size, saves.size)
                    },
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurfaceContainer
                )
                Text(
                    text = stringResource(R.string.saves_install_hint),
                    modifier = Modifier.padding(top = 4.dp),
                    fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                )
                if (statusMessage.isNotEmpty()) {
                    Text(
                        text = statusMessage,
                        modifier = Modifier.padding(top = 8.dp),
                        fontSize = 12.sp,
                        color = MiuixTheme.colorScheme.primary
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (rootState != null && !hasRoot) {
                        TextButton(
                            text = stringResource(R.string.btn_grant_root),
                            onClick = onRequestRoot,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.textButtonColorsPrimary()
                        )
                    } else {
                        TextButton(
                            text = stringResource(if (saveBusy) R.string.btn_processing else R.string.btn_import_save_zip),
                            onClick = onImportSaveZip,
                            enabled = hasRoot && !saveBusy,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.textButtonColorsPrimary()
                        )
                    }
                    TextButton(
                        text = stringResource(R.string.btn_refresh),
                        onClick = onRefresh,
                        colors = ButtonDefaults.textButtonColors()
                    )
                }
            }
        }

        if (hasRoot) {
            item(key = "saves-section-title") {
                SectionTitle(text = stringResource(R.string.saves_list_title))
            }
            if (saves.isEmpty()) {
                item(key = "saves-empty-card") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        insideMargin = PaddingValues(16.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.saves_empty_desc),
                            fontSize = 13.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                        )
                    }
                }
            } else {
                item(key = "saves-list-card") {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        saves.forEachIndexed { index, save ->
                            if (index > 0) {
                                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                            }
                            BasicComponent(
                                title = save.farmName,
                                summary = buildSaveRowSummary(save),
                                enabled = !saveBusy,
                                onClick = {
                                    activeSave = save
                                    confirmDelete = false
                                    showSaveDialog = true
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    val dialogSave = activeSave
    OverlayDialog(
        show = showSaveDialog && dialogSave != null,
        title = dialogSave?.farmName.orEmpty(),
        summary = dialogSave?.let { save ->
            if (confirmDelete) {
                stringResource(R.string.save_dialog_confirm_delete, save.folderName)
            } else {
                buildSaveRowSummary(save) + "\nSaves/${save.folderName}"
            }
        },
        onDismissRequest = {
            showSaveDialog = false
            confirmDelete = false
        }
    ) {
        if (dialogSave != null) {
            if (confirmDelete) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TextButton(
                        text = stringResource(R.string.btn_cancel),
                        onClick = { confirmDelete = false },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColors()
                    )
                    TextButton(
                        text = stringResource(R.string.btn_confirm_delete),
                        onClick = {
                            showSaveDialog = false
                            confirmDelete = false
                            onDeleteSave(dialogSave)
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColors(
                            color = MiuixTheme.colorScheme.error,
                            textColor = Color.White
                        )
                    )
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TextButton(
                        text = stringResource(R.string.btn_export_save),
                        onClick = {
                            showSaveDialog = false
                            onExportSave(dialogSave)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.textButtonColorsPrimary()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        TextButton(
                            text = stringResource(R.string.btn_delete),
                            onClick = { confirmDelete = true },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.textButtonColors(
                                textColor = MiuixTheme.colorScheme.error
                            )
                        )
                        TextButton(
                            text = stringResource(R.string.btn_close),
                            onClick = { showSaveDialog = false },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.textButtonColors()
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun buildSaveRowSummary(save: SavedGameInfo): String {
    val seasonName = when (save.season) {
        0 -> stringResource(R.string.save_season_spring)
        1 -> stringResource(R.string.save_season_summer)
        2 -> stringResource(R.string.save_season_fall)
        3 -> stringResource(R.string.save_season_winter)
        else -> ""
    }
    val dateLabel = if (save.hasGameDate && seasonName.isNotEmpty()) {
        stringResource(R.string.save_date_format, save.year, seasonName, save.day)
    } else ""
    val farmTypeLabel = when (save.farmType) {
        0 -> stringResource(R.string.save_farm_standard)
        1 -> stringResource(R.string.save_farm_riverland)
        2 -> stringResource(R.string.save_farm_forest)
        3 -> stringResource(R.string.save_farm_hilltop)
        4 -> stringResource(R.string.save_farm_wilderness)
        5 -> stringResource(R.string.save_farm_four_corners)
        6 -> stringResource(R.string.save_farm_beach)
        7 -> stringResource(R.string.save_farm_meadowlands)
        else -> ""
    }
    val playTimeLabel = if (save.hasPlayTime) {
        val totalMinutes = save.playTimeMs / 60_000L
        stringResource(R.string.save_playtime_format, totalMinutes / 60L, totalMinutes % 60L)
    } else ""
    return buildList {
        if (dateLabel.isNotEmpty()) add(dateLabel)
        if (farmTypeLabel.isNotEmpty()) add(farmTypeLabel)
        if (save.hasMoney) add("${save.money}g")
        if (playTimeLabel.isNotEmpty()) add(playTimeLabel)
        if (save.sizeKb > 0L) add(formatSizeKb(save.sizeKb))
        if (save.lastModifiedSec > 0L) add(formatEpochDate(save.lastModifiedSec))
    }.joinToString(" · ").ifEmpty { save.folderName }
}

private fun formatEpochDate(epochSec: Long): String {
    val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
    return fmt.format(Date(epochSec * 1000L))
}

private object TabIcons {
    val Sort: ImageVector by lazy {
        ImageVector.Builder("TabSort", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.Black), pathFillType = PathFillType.NonZero) {
                moveTo(3f, 18f)
                horizontalLineTo(9f)
                verticalLineTo(16f)
                horizontalLineTo(3f)
                verticalLineTo(18f)
                close()
                moveTo(3f, 6f)
                verticalLineTo(8f)
                horizontalLineTo(21f)
                verticalLineTo(6f)
                horizontalLineTo(3f)
                close()
                moveTo(3f, 13f)
                horizontalLineTo(15f)
                verticalLineTo(11f)
                horizontalLineTo(3f)
                verticalLineTo(13f)
                close()
            }
        }.build()
    }
    val Home: ImageVector by lazy {
        ImageVector.Builder("TabHome", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.Black), pathFillType = PathFillType.NonZero) {
                moveTo(10f, 20f)
                verticalLineTo(14f)
                horizontalLineTo(14f)
                verticalLineTo(20f)
                horizontalLineTo(19f)
                verticalLineTo(12f)
                horizontalLineTo(22f)
                lineTo(12f, 3f)
                lineTo(2f, 12f)
                horizontalLineTo(5f)
                verticalLineTo(20f)
                close()
            }
        }.build()
    }

    val Mods: ImageVector by lazy {
        ImageVector.Builder("TabMods", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.Black), pathFillType = PathFillType.NonZero) {
                moveTo(20.5f, 11f)
                horizontalLineTo(19f)
                verticalLineTo(7f)
                curveTo(19f, 5.9f, 18.1f, 5f, 17f, 5f)
                horizontalLineTo(13f)
                verticalLineTo(3.5f)
                curveTo(13f, 2.12f, 11.88f, 1f, 10.5f, 1f)
                reflectiveCurveTo(8f, 2.12f, 8f, 3.5f)
                verticalLineTo(5f)
                horizontalLineTo(4f)
                curveTo(2.9f, 5f, 2f, 5.9f, 2f, 7f)
                verticalLineTo(10.8f)
                horizontalLineTo(3.5f)
                curveTo(5f, 10.8f, 6.2f, 12f, 6.2f, 13.5f)
                reflectiveCurveTo(5f, 16.2f, 3.5f, 16.2f)
                horizontalLineTo(2f)
                verticalLineTo(20f)
                curveTo(2f, 21.1f, 2.9f, 22f, 4f, 22f)
                horizontalLineTo(7.8f)
                verticalLineTo(20.5f)
                curveTo(7.8f, 19f, 9f, 17.8f, 10.5f, 17.8f)
                reflectiveCurveTo(13.2f, 19f, 13.2f, 20.5f)
                verticalLineTo(22f)
                horizontalLineTo(17f)
                curveTo(18.1f, 22f, 19f, 21.1f, 19f, 20f)
                verticalLineTo(16f)
                horizontalLineTo(20.5f)
                curveTo(21.88f, 16f, 23f, 14.88f, 23f, 13.5f)
                reflectiveCurveTo(21.88f, 11f, 20.5f, 11f)
                close()
            }
        }.build()
    }

    val Logs: ImageVector by lazy {
        ImageVector.Builder("TabLogs", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.Black), pathFillType = PathFillType.NonZero) {
                moveTo(14f, 2f)
                horizontalLineTo(6f)
                curveTo(4.9f, 2f, 4f, 2.9f, 4f, 4f)
                verticalLineTo(20f)
                curveTo(4f, 21.1f, 4.9f, 22f, 6f, 22f)
                horizontalLineTo(18f)
                curveTo(19.1f, 22f, 20f, 21.1f, 20f, 20f)
                verticalLineTo(8f)
                lineTo(14f, 2f)
                close()
                moveTo(16f, 18f)
                horizontalLineTo(8f)
                verticalLineTo(16f)
                horizontalLineTo(16f)
                verticalLineTo(18f)
                close()
                moveTo(16f, 14f)
                horizontalLineTo(8f)
                verticalLineTo(12f)
                horizontalLineTo(16f)
                verticalLineTo(14f)
                close()
                moveTo(13f, 9f)
                verticalLineTo(3.5f)
                lineTo(18.5f, 9f)
                horizontalLineTo(13f)
                close()
            }
        }.build()
    }

    val Saves: ImageVector by lazy {
        ImageVector.Builder("TabSaves", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.Black), pathFillType = PathFillType.NonZero) {
                moveTo(17f, 3f)
                horizontalLineTo(5f)
                curveTo(3.89f, 3f, 3f, 3.9f, 3f, 5f)
                verticalLineTo(19f)
                curveTo(3f, 20.1f, 3.89f, 21f, 5f, 21f)
                horizontalLineTo(19f)
                curveTo(20.1f, 21f, 21f, 20.1f, 21f, 19f)
                verticalLineTo(7f)
                lineTo(17f, 3f)
                close()
                moveTo(12f, 19f)
                curveTo(10.34f, 19f, 9f, 17.66f, 9f, 16f)
                curveTo(9f, 14.34f, 10.34f, 13f, 12f, 13f)
                curveTo(13.66f, 13f, 15f, 14.34f, 15f, 16f)
                curveTo(15f, 17.66f, 13.66f, 19f, 12f, 19f)
                close()
                moveTo(15f, 9f)
                horizontalLineTo(5f)
                verticalLineTo(5f)
                horizontalLineTo(15f)
                verticalLineTo(9f)
                close()
            }
        }.build()
    }
}

private data class ModuleSnapshot(
    val connected: Boolean,
    val frameworkDesc: String?,
    val inScope: Boolean,
    val enableSmapi: Boolean,
    val smapiLabel: String,
    val hasSmapiZip: Boolean,
    val gameVersion: String?
)
