package io.github.dszsu.smapix

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.edit
import io.github.dszsu.smapix.xposed.SmapiXposedModule
import io.github.libxposed.service.XposedService
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class ImportedSmapiInfo(
    val versionLabel: String,
    val fileCount: Int,
    val sizeBytes: Long,
    val stamp: String
)

data class InstalledModInfo(
    val folderName: String,
    val displayName: String,
    val version: String,
    val author: String,
    val uniqueId: String,
    val description: String,
    val enabled: Boolean,
    val hasManifest: Boolean,
    val modifiedEpochSec: Long = 0L,
    val hasConfigJson: Boolean = false,
    val sizeKb: Long = 0L,
    val disabledViaSettings: Boolean = false
)

data class SmapiSettingsSnapshot(
    val exists: Boolean = false,
    val valid: Boolean = false,
    val noMods: Boolean = false,
    val adb: Boolean = false,
    val skipIntro: Boolean = false,
    val rewriteCacheEnabled: Boolean = true,
    val disabledModsSupported: Boolean = false,
    val disabledModKeys: Set<String> = emptySet()
)

data class SavedGameInfo(
    val folderName: String,
    val farmName: String,
    val farmType: Int = -1,
    val day: Int = 0,
    val season: Int = -1,
    val year: Int = 0,
    val hasGameDate: Boolean = false,
    val money: Long = 0L,
    val hasMoney: Boolean = false,
    val playTimeMs: Long = 0L,
    val hasPlayTime: Boolean = false,
    val lastModifiedSec: Long = 0L,
    val sizeKb: Long = 0L
)

data class SaveImportResult(
    val importedFolders: List<String>,
    val fileCount: Int
)

data class ModJsonFileEntry(
    val relativePath: String,
    val name: String,
    val sizeBytes: Long
)

data class ModInstallResult(
    val installedNames: List<String>,
    val targetFolders: List<String>,
    val fileCount: Int
)

data class RootStardewState(
    val hasRoot: Boolean,
    val mods: List<InstalledModInfo>,
    val latestLog: String?,
    val bootstrapLog: String?,
    val smapiMetaVersion: String? = null,
    val smapiMetaBuildCode: String? = null,
    val smapiMetaCommit: String? = null,
    val smapiMetaBuildType: String? = null,
    val smapiMetaBuildTimestamp: String? = null,
    val settings: SmapiSettingsSnapshot = SmapiSettingsSnapshot(),
    val saves: List<SavedGameInfo> = emptyList()
)

private data class ZipEntryData(
    val normPath: String,
    val entry: ZipEntry
)

private data class ModManifestFields(
    val name: String = "",
    val version: String = "",
    val author: String = "",
    val uniqueId: String = "",
    val description: String = ""
)

object SmapiPackageHelper {

    private const val TARGET_FILES_EXTERNAL =
        "/storage/emulated/0/Android/data/${SmapiXposedModule.TARGET_PACKAGE}/files"
    private const val TARGET_MODS_DIR = "$TARGET_FILES_EXTERNAL/Mods"
    private const val REAL_MODS_DIR =
        "/data/media/0/Android/data/${SmapiXposedModule.TARGET_PACKAGE}/files/Mods"
    private const val TARGET_SMAPI_LOG = "$TARGET_FILES_EXTERNAL/ErrorLogs/SMAPI-latest.txt"
    private const val TARGET_SMAPI_SETTINGS = "$TARGET_FILES_EXTERNAL/.smapi/settings.json"
    private const val REAL_SMAPI_SETTINGS =
        "/data/media/0/Android/data/${SmapiXposedModule.TARGET_PACKAGE}/files/.smapi/settings.json"
    private const val TARGET_SAVES_DIR = "$TARGET_FILES_EXTERNAL/Saves"
    private const val REAL_SAVES_DIR =
        "/data/media/0/Android/data/${SmapiXposedModule.TARGET_PACKAGE}/files/Saves"
    @SuppressLint("SdCardPath")
    private const val TARGET_SMAPIX_DIR =
        "/data/user/0/${SmapiXposedModule.TARGET_PACKAGE}/files/smapix"
    @SuppressLint("SdCardPath")
    private const val LEGACY_SMAPIX_DIR =
        "/data/data/${SmapiXposedModule.TARGET_PACKAGE}/files/smapix"

    private const val MARKER_ROOT_OK = "___SMAPIX_ROOT_OK___"
    private const val MARKER_SMAPI_LOG = "___SMAPIX_SMAPI_LOG___"
    private const val MARKER_BOOT_LOG = "___SMAPIX_BOOT_LOG___"
    private const val MARKER_SMAPI_META = "___SMAPIX_SMAPI_META___"
    private const val MARKER_SMAPI_SETTINGS = "___SMAPIX_SMAPI_SETTINGS___"
    private const val MARKER_SAVES = "___SMAPIX_SAVES___"
    internal const val MAX_EDITABLE_JSON_BYTES = 8_388_608L

    private val suFlagLock = Any()

    @Volatile
    private var cachedSuFlag: String? = null

    fun importSmapiZip(
        context: Context,
        uri: Uri,
        service: XposedService?
    ): Result<ImportedSmapiInfo> = runCatching {
        val cacheTmp = File(context.cacheDir, "smapi_import.tmp.zip")
        try {
            copyUriToFile(context, uri, cacheTmp)

            var hasSmapiDll = false
            var hasSmapiInternal = false
            var fileCount = 0
            var detectedVersion = ""
            var versionJsonText: String? = null
            ZipInputStream(cacheTmp.inputStream().buffered()).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        fileCount++
                        val name = entry.name.replace('\\', '/')
                        if (name.endsWith("/StardewModdingAPI.dll", ignoreCase = true) ||
                            name.equals("StardewModdingAPI.dll", ignoreCase = true)
                        ) {
                            hasSmapiDll = true
                            val folderPart = name.substringBeforeLast('/', "")
                            if (folderPart.isNotEmpty() && detectedVersion.isEmpty()) {
                                detectedVersion = folderPart.substringAfterLast('/')
                            }
                        }
                        if (name.contains("smapi-internal/", ignoreCase = true)) {
                            hasSmapiInternal = true
                        }
                        if (name.equals("SMAPI.version.json", ignoreCase = true) ||
                            name.endsWith("/SMAPI.version.json", ignoreCase = true)
                        ) {
                            versionJsonText = runCatching { zis.readBytes().toString(Charsets.UTF_8) }.getOrNull()
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }

            require(hasSmapiDll && hasSmapiInternal) {
                context.getString(R.string.err_zip_missing_smapi_dll)
            }

            if (!versionJsonText.isNullOrBlank()) {
                runCatching {
                    val obj = JSONObject(versionJsonText)
                    val ver = obj.optString("Version").trim()
                    val commit = obj.optString("Commit").trim()
                    if (ver.isNotEmpty()) {
                        detectedVersion = if (commit.isNotEmpty()) "SMAPI-$ver-$commit" else "SMAPI-$ver"
                    }
                }
            }

            if (detectedVersion.isEmpty()) {
                val archiveName = queryDisplayName(context, uri)?.substringBeforeLast('.')?.trim().orEmpty()
                if (archiveName.contains("SMAPI", ignoreCase = true) || SmapiNetworkHelper.extractDottedVersion(archiveName) != null) {
                    detectedVersion = archiveName
                }
            }

            val sizeBytes = cacheTmp.length()
            val stamp = "${sizeBytes}:${System.currentTimeMillis()}"

            val activeService = service ?: error(context.getString(R.string.err_lsposed_service_missing))
            runCatching { activeService.deleteRemoteFile(SmapiXposedModule.REMOTE_SMAPI_ZIP) }

            val pfd = activeService.openRemoteFile(SmapiXposedModule.REMOTE_SMAPI_ZIP)
            pfd.use { fd ->
                FileOutputStream(fd.fileDescriptor).use { out ->
                    out.channel.truncate(0)
                    cacheTmp.inputStream().use { inp -> inp.copyTo(out) }
                    out.fd.sync()
                }
            }

            val label = detectedVersion.ifEmpty { "SMAPI-Android" }
            val prefs = activeService.getRemotePreferences(SmapiXposedModule.PREFS_CONFIG)
            prefs.edit {
                putString(SmapiXposedModule.KEY_SMAPI_STAMP, stamp)
                putString("smapi_version_label", label)
            }

            ImportedSmapiInfo(
                versionLabel = detectedVersion.ifEmpty {
                    context.resources.getQuantityString(R.plurals.smapi_version_files_fallback, fileCount, fileCount)
                },
                fileCount = fileCount,
                sizeBytes = sizeBytes,
                stamp = stamp
            )
        } finally {
            cacheTmp.delete()
        }
    }

    /**
     * Installs one or more SMAPI mods from a user-selected `.zip` archive into Android/data/.../Mods via Root.
     * Supports flat root manifests, standard single-folder archives, wrapped archives, and multi-mod packs.
     */
    fun installModZip(
        context: Context,
        uri: Uri,
        existingMods: List<InstalledModInfo> = emptyList()
    ): Result<ModInstallResult> = installModArchives(context, listOf(uri), existingMods)

    fun installModArchives(
        context: Context,
        uris: List<Uri>,
        existingMods: List<InstalledModInfo> = emptyList()
    ): Result<ModInstallResult> = runCatching {
        require(uris.isNotEmpty()) { context.getString(R.string.err_zip_missing_manifest) }
        val stageRoot = File(context.cacheDir, "mod_stage_${System.currentTimeMillis()}").apply { mkdirs() }
        val tmpZip = File(context.cacheDir, "mod_install_src.tmp.zip")
        try {
            val existingByUniqueId = mutableMapOf<String, String>()
            existingMods.forEach { mod ->
                if (mod.uniqueId.isNotBlank()) {
                    existingByUniqueId[mod.uniqueId.trim().lowercase()] = mod.folderName
                }
            }

            val usedFolders = mutableSetOf<String>()
            val names = mutableListOf<String>()
            val folders = mutableListOf<String>()
            var totalExtractedFiles = 0

            for (uri in uris) {
                copyUriToFile(context, uri, tmpZip)
                requireZipSignature(context, tmpZip)

                val fallbackName = queryDisplayName(context, uri)
                    ?.substringBeforeLast('.')
                    ?.let(::sanitizeFolderName)
                    .orEmpty()
                    .ifEmpty { "ImportedMod" }

                openZipWithFallbackCharset(tmpZip) { zip ->
                    val validEntries = collectValidZipEntries(zip)
                    val manifestEntries = validEntries.filter {
                        it.normPath.substringAfterLast('/').equals("manifest.json", ignoreCase = true)
                    }
                    require(manifestEntries.isNotEmpty()) {
                        context.getString(R.string.err_zip_missing_manifest)
                    }

                    // Keep only top-most mod roots so internal assets/manifest.json files aren't split into separate mods.
                    val sortedRoots = manifestEntries
                        .map { it.normPath.substringBeforeLast('/', "") }
                        .distinct()
                        .sortedBy { if (it.isEmpty()) 0 else it.count { ch -> ch == '/' } + 1 }

                    val modRoots = mutableListOf<String>()
                    for (candidate in sortedRoots) {
                        val covered = modRoots.any { root ->
                            root.isEmpty() || candidate.startsWith("$root/")
                        }
                        if (!covered) modRoots.add(candidate)
                    }

                    for (modRoot in modRoots) {
                        val manifestEntry = manifestEntries.first {
                            it.normPath.substringBeforeLast('/', "") == modRoot
                        }
                        val manifestRaw = zip.getInputStream(manifestEntry.entry).bufferedReader().use { it.readText() }
                        val manifest = parseManifestLenient(manifestRaw)

                        // Upstream Launcher 2.4 behavior: match existing installed folder by UniqueID first
                        val matchedExisting = manifest.uniqueId.trim().lowercase()
                            .takeIf { it.isNotEmpty() }
                            ?.let { existingByUniqueId[it] }
                            ?.removePrefix(".")

                        val baseFolder = matchedExisting?.takeIf { it.isNotEmpty() }
                            ?: if (modRoot.isEmpty()) {
                                sanitizeFolderName(manifest.name).ifEmpty { fallbackName }
                            } else {
                                sanitizeFolderName(modRoot.substringAfterLast('/'))
                                    .ifEmpty { sanitizeFolderName(manifest.name) }
                                    .ifEmpty { fallbackName }
                            }

                        var targetFolder = baseFolder
                        var suffix = 2
                        while (!usedFolders.add(targetFolder.lowercase())) {
                            targetFolder = "${baseFolder}_$suffix"
                            suffix++
                        }

                        val targetStageDir = File(stageRoot, targetFolder).apply { mkdirs() }
                        val stageCanonical = targetStageDir.canonicalPath

                        val rootPrefix = if (modRoot.isEmpty()) "" else "$modRoot/"
                        for ((normPath, entry) in validEntries) {
                            if (rootPrefix.isNotEmpty() && !normPath.startsWith(rootPrefix)) continue
                            val rel = if (rootPrefix.isEmpty()) normPath else normPath.removePrefix(rootPrefix)
                            if (rel.isEmpty()) continue

                            val outFile = File(targetStageDir, rel)
                            if (!outFile.canonicalPath.startsWith(stageCanonical + File.separator)) continue
                            outFile.parentFile?.mkdirs()
                            zip.getInputStream(entry).use { inp ->
                                FileOutputStream(outFile).use { out -> inp.copyTo(out) }
                            }
                            totalExtractedFiles++
                        }

                        names.add(manifest.name.ifEmpty { targetFolder })
                        folders.add(targetFolder)
                    }
                }
            }

            require(requestRootPermission()) { context.getString(R.string.err_root_required_mods) }

            val modsQ = shellQuote(TARGET_MODS_DIR)
            val realModsQ = shellQuote(REAL_MODS_DIR)
            val stageQ = shellQuote(stageRoot.absolutePath)
            val installScript = buildString {
                append("set -e; ")
                append("mkdir -p $modsQ; ")
                append($$"ug=$(stat -c '%u:%g' $$realModsQ 2>/dev/null || stat -c '%u:%g' $$modsQ 2>/dev/null || true); ")
                append("for src in $stageQ/*; do ")
                append($$"[ -d \"$src\" ] || continue; ")
                append($$"name=\"${src##*/}\"; ")
                append($$"dst=$$modsQ/\"$name\"; ")
                append($$"disabled_dst=$$modsQ/.\"$name\"; ")
                append($$"target_name=\"$name\"; ")
                // Preserve user config.json when updating an existing enabled or disabled mod
                append($$"if [ -f \"$dst/config.json\" ] && [ ! -f \"$src/config.json\" ]; then ")
                append($$"cp \"$dst/config.json\" \"$src/config.json\"; ")
                append($$"elif [ -f \"$disabled_dst/config.json\" ] && [ ! -f \"$src/config.json\" ]; then ")
                append($$"cp \"$disabled_dst/config.json\" \"$src/config.json\"; ")
                append("fi; ")
                append($$"if [ -d \"$disabled_dst\" ] && [ ! -d \"$dst\" ]; then dst=\"$disabled_dst\"; target_name=.\"$name\"; fi; ")
                append($$"rm -rf \"$dst\"; ")
                append($$"cp -r \"$src\" \"$dst\"; ")
                append($$"chmod -R ug+rwX,o-rwx \"$dst\" 2>/dev/null || chmod -R 0770 \"$dst\" 2>/dev/null || true; ")
                append($$"real_dst=$$realModsQ/\"$target_name\"; ")
                append($$"if [ -n \"$ug\" ] && [ -e \"$real_dst\" ]; then ")
                append($$"chown -R \"$ug\" \"$real_dst\" 2>/dev/null || true; ")
                append($$"chmod -R ug+rwX,o-rwx \"$real_dst\" 2>/dev/null || true; ")
                append("fi; ")
                append("done")
            }

            val result = runSuCommandDetailed(installScript, timeoutMs = 30_000, context = context)
            check(result.exitCode == 0) {
                result.stderr.ifBlank { context.getString(R.string.err_root_copy_mods_failed, result.exitCode) }
            }

            ModInstallResult(
                installedNames = names.toList(),
                targetFolders = folders.toList(),
                fileCount = totalExtractedFiles
            )
        } finally {
            tmpZip.delete()
            stageRoot.deleteRecursively()
        }
    }

    /**
     * Toggles a mod using SMAPI 4.5+ `.smapi/settings.json` `DisabledMods` when present,
     * falling back to legacy dot-prefix folder renaming (`Foo` <-> `.Foo`).
     */
    fun setModEnabled(context: Context, mod: InstalledModInfo, enable: Boolean): Result<String> = runCatching {
        validateSingleFolderName(context, mod.folderName)
        val settingsRaw = readRawSmapiSettings()
        val settingsObj = settingsRaw?.let { parseSettingsJsonLenient(it) }
        val disabledArray = settingsObj?.optJSONArray("DisabledMods")

        if (settingsObj != null && disabledArray != null) {
            val cleanFolder = mod.folderName.removePrefix(".")
            val keyToStore = mod.uniqueId.trim().ifEmpty { cleanFolder }
            val matchKeys = buildSet {
                if (mod.uniqueId.isNotBlank()) add(normalizeDisabledKey(mod.uniqueId))
                add(normalizeDisabledKey(mod.folderName))
                add(normalizeDisabledKey(cleanFolder))
            }

            val newArray = JSONArray()
            var alreadyDisabled = false
            for (i in 0 until disabledArray.length()) {
                val entry = disabledArray.optString(i, "")
                val norm = normalizeDisabledKey(entry)
                if (norm.isEmpty()) continue
                if (matchKeys.any { it.equals(norm, ignoreCase = true) }) {
                    if (!enable) {
                        newArray.put(entry)
                        alreadyDisabled = true
                    }
                } else {
                    newArray.put(entry)
                }
            }
            if (!enable && !alreadyDisabled) {
                newArray.put(keyToStore)
            }
            settingsObj.put("DisabledMods", newArray)
            writeRawSmapiSettings(context, settingsObj.toString(2)).getOrThrow()

            if (enable && mod.folderName.startsWith(".")) {
                return@runCatching setModEnabled(context, mod.folderName, true).getOrThrow()
            }
            return@runCatching mod.folderName
        }

        setModEnabled(context, mod.folderName, enable).getOrThrow()
    }

    /**
     * Toggles a mod using SMAPI's legacy dot-prefix ignore convention (`Foo` <-> `.Foo`).
     */
    fun setModEnabled(context: Context, folderName: String, enable: Boolean): Result<String> = runCatching {
        validateSingleFolderName(context, folderName)
        val cleanName = folderName.removePrefix(".")
        require(cleanName.isNotEmpty()) { context.getString(R.string.err_invalid_mod_folder) }

        val targetName = if (enable) cleanName else ".$cleanName"
        if (folderName == targetName) return@runCatching targetName

        val srcQ = shellQuote("$TARGET_MODS_DIR/$folderName")
        val dstQ = shellQuote("$TARGET_MODS_DIR/$targetName")
        val script = buildString {
            append("if [ ! -d $srcQ ]; then exit 2; fi; ")
            append("if [ -e $dstQ ]; then exit 3; fi; ")
            append("mv $srcQ $dstQ")
        }
        val res = runSuCommandDetailed(script, timeoutMs = 12000, context = context)
        check(res.exitCode == 0) {
            when (res.exitCode) {
                2 -> context.getString(R.string.err_mod_folder_not_found)
                3 -> context.getString(R.string.err_mod_conflict_exists, targetName)
                else -> res.stderr.ifBlank { context.getString(R.string.err_toggle_failed) }
            }
        }
        targetName
    }

    fun deleteModFolder(context: Context, folderName: String): Result<Unit> = runCatching {
        validateSingleFolderName(context, folderName)
        val targetQ = shellQuote("$TARGET_MODS_DIR/$folderName")
        val res = runSuCommandDetailed("rm -rf $targetQ", timeoutMs = 8000, context = context)
        check(res.exitCode == 0) {
            res.stderr.ifBlank { context.getString(R.string.err_delete_mod_failed) }
        }
    }

    fun readStardewVersion(context: Context): String? = runCatching {
        val pm = context.packageManager
        val info = pm.getPackageInfo(SmapiXposedModule.TARGET_PACKAGE, 0)
        "${info.versionName} (${info.longVersionCode})"
    }.getOrNull()

    fun requestRootPermission(): Boolean =
        runSuCommand("id -u", timeoutMs = 4000)?.trim() == "0"

    fun readRootStardewState(maxChars: Int = 40_000): RootStardewState {
        val modsQ = shellQuote(TARGET_MODS_DIR)
        val smapiLogQ = shellQuote(TARGET_SMAPI_LOG)
        val settingsQ = shellQuote(TARGET_SMAPI_SETTINGS)
        val savesQ = shellQuote(TARGET_SAVES_DIR)
        val smapixDirsShell = listOf(TARGET_SMAPIX_DIR, LEGACY_SMAPIX_DIR)
            .joinToString(" ") { shellQuote(it) }

        val script = buildString {
            append("read_smapix_file() { ")
            append($$"rel=\"$1\"; limit=\"${2:-0}\"; ")
            append($$"for base in $$smapixDirsShell; do ")
            append($$"if [ -f \"$base/$rel\" ]; then ")
            append($$"if [ \"$limit\" -gt 0 ]; then tail -c \"$limit\" \"$base/$rel\" 2>/dev/null; else cat \"$base/$rel\" 2>/dev/null; fi; ")
            append("return 0; fi; done; ")
            append("if command -v nsenter >/dev/null 2>&1 && [ -d /proc/1/ns ]; then ")
            append($$"for base in $$smapixDirsShell; do ")
            append($$"if nsenter -t 1 -m -- test -f \"$base/$rel\" 2>/dev/null; then ")
            append($$"if [ \"$limit\" -gt 0 ]; then nsenter -t 1 -m -- tail -c \"$limit\" \"$base/$rel\" 2>/dev/null; else nsenter -t 1 -m -- cat \"$base/$rel\" 2>/dev/null; fi; ")
            append("return 0; fi; done; fi; ")
            append("return 1; }; ")
            append("if [ \"$(id -u)\" = \"0\" ]; then echo '$MARKER_ROOT_OK'; ")
            append("if [ -d $modsQ ]; then ")
            append("for d in $modsQ/* $modsQ/.*; do ")
            append($$"[ -d \"$d\" ] || continue; ")
            append($$"b=\"${d##*/}\"; ")
            append($$"[ \"$b\" = '.' ] || [ \"$b\" = '..' ] && continue; ")
            append($$"case \"$b\" in .DS_Store|.nomedia|.git|.trash|.Trash|.thumbnails|._*|__MACOSX) continue ;; esac; ")
            append("echo '__MOD_ITEM__'; ")
            append($$"printf '%s\\n' \"$b\"; ")
            append("m=''; ")
            append($$"for c in \"$d/manifest.json\" \"$d/Manifest.json\"; do ")
            append($$"if [ -f \"$c\" ]; then m=\"$c\"; break; fi; ")
            append("done; ")
            append($$"if [ -n \"$m\" ]; then ")
            append("echo '__HAS_MANIFEST__'; ")
            append($$"head -c 4096 \"$m\" 2>/dev/null; ")
            append("echo ''; ")
            append("fi; ")
            append("echo '__MOD_META__'; ")
            append($$"if [ -f \"$d/config.json\" ] || [ -f \"$d/Config.json\" ]; then echo 'cfg=1'; else echo 'cfg=0'; fi; ")
            append($$"mt=$(stat -c '%Y' \"$m\" 2>/dev/null || stat -c '%Y' \"$d\" 2>/dev/null || echo 0); ")
            append($$"echo \"mtime=$mt\"; ")
            append($$"sz=$(du -sk \"$d\" 2>/dev/null | cut -f1 || echo 0); ")
            append($$"echo \"sizekb=$sz\"; ")
            append("echo '__MOD_END__'; ")
            append("done; ")
            append("fi; ")
            append("echo '$MARKER_SMAPI_LOG'; ")
            append("if [ -f $smapiLogQ ]; then tail -c $maxChars $smapiLogQ 2>/dev/null; fi; ")
            append("echo ''; ")
            append("echo '$MARKER_BOOT_LOG'; ")
            append("read_smapix_file 'bootstrap.log' $maxChars || true; ")
            append("echo ''; ")
            append("echo '$MARKER_SMAPI_META'; ")
            append("read_smapix_file '.smapi_meta' 0 || true; ")
            append("echo ''; ")
            append("echo '$MARKER_SMAPI_SETTINGS'; ")
            append("if [ -f $settingsQ ]; then cat $settingsQ 2>/dev/null; fi; ")
            append("echo ''; ")
            append("echo '$MARKER_SAVES'; ")
            append("if [ -d $savesQ ]; then ")
            append("for sd in $savesQ/*; do ")
            append($$"[ -d \"$sd\" ] || continue; ")
            append($$"sgi=\"$sd/SaveGameInfo\"; ")
            append($$"[ -f \"$sgi\" ] || continue; ")
            append("echo '__SAVE_ITEM__'; ")
            append($$"printf '%s\\n' \"${sd##*/}\"; ")
            append($$"smt=$(stat -c '%Y' \"$sd\" 2>/dev/null || echo 0); ")
            append($$"ssz=$(du -sk \"$sd\" 2>/dev/null | cut -f1 || echo 0); ")
            append($$"echo \"mtime=$smt\"; ")
            append($$"echo \"sizekb=$ssz\"; ")
            append($$"grep -oE '<(farmName|dayOfMonthForSaveGame|seasonForSaveGame|yearForSaveGame|money|millisecondsPlayed|whichFarm)>[^<]*</[^>]+>' \"$sgi\" 2>/dev/null | head -n 16 || true; ")
            append("echo '__SAVE_END__'; ")
            append("done; ")
            append("fi; ")
            append("fi")
        }

        val out = runSuCommand(script, timeoutMs = 8000)
            ?: return RootStardewState(hasRoot = false, mods = emptyList(), latestLog = null, bootstrapLog = null)
        if (!out.contains(MARKER_ROOT_OK)) {
            return RootStardewState(hasRoot = false, mods = emptyList(), latestLog = null, bootstrapLog = null)
        }

        val afterOk = out.substringAfter("$MARKER_ROOT_OK\n", "")
        val modsBlock = afterOk.substringBefore(MARKER_SMAPI_LOG)
        val afterSmapiMarker = afterOk.substringAfter("$MARKER_SMAPI_LOG\n", "")
        val rawSmapiLog = afterSmapiMarker.substringBefore(MARKER_BOOT_LOG)
        val afterBootMarker = afterSmapiMarker.substringAfter("$MARKER_BOOT_LOG\n", "")
        val rawBootLog = afterBootMarker.substringBefore(MARKER_SMAPI_META)
        val afterMetaMarker = afterBootMarker.substringAfter("$MARKER_SMAPI_META\n", "")
        val rawMeta = afterMetaMarker.substringBefore(MARKER_SMAPI_SETTINGS)
        val afterSettingsMarker = afterMetaMarker.substringAfter("$MARKER_SMAPI_SETTINGS\n", "")
        val rawSettings = afterSettingsMarker.substringBefore(MARKER_SAVES)
        val rawSaves = afterSettingsMarker.substringAfter("$MARKER_SAVES\n", "")

        var metaVersion: String? = null
        var metaBuildCode: String? = null
        var metaCommit: String? = null
        var metaBuildType: String? = null
        var metaBuildTimestamp: String? = null
        rawMeta.lines().forEach { line ->
            val idx = line.indexOf('=')
            if (idx > 0) {
                val k = line.substring(0, idx).trim()
                val v = line.substring(idx + 1).trim()
                when (k) {
                    "version" -> if (v.isNotEmpty()) metaVersion = v
                    "buildCode" -> if (v.isNotEmpty() && v != "0") metaBuildCode = v
                    "commit" -> if (v.isNotEmpty()) metaCommit = v
                    "buildType" -> if (v.isNotEmpty()) metaBuildType = v
                    "buildTimestamp" -> if (v.isNotEmpty() && v != "0") metaBuildTimestamp = v
                }
            }
        }

        val settingsSnapshot = parseSmapiSettingsSnapshot(rawSettings)
        val mods = parseModBlocks(modsBlock, settingsSnapshot)
        val saves = parseSaveBlocks(rawSaves)

        return RootStardewState(
            hasRoot = true,
            mods = mods,
            latestLog = formatTailLog(rawSmapiLog, maxChars),
            bootstrapLog = formatTailLog(rawBootLog, maxChars),
            smapiMetaVersion = metaVersion,
            smapiMetaBuildCode = metaBuildCode,
            smapiMetaCommit = metaCommit,
            smapiMetaBuildType = metaBuildType,
            smapiMetaBuildTimestamp = metaBuildTimestamp,
            settings = settingsSnapshot,
            saves = saves
        )
    }

    fun writeSmapiSettings(
        context: Context,
        noMods: Boolean,
        skipIntro: Boolean,
        adb: Boolean,
        rewriteCacheEnabled: Boolean
    ): Result<Unit> = runCatching {
        val currentRaw = readRawSmapiSettings()
        val obj = currentRaw?.let { parseSettingsJsonLenient(it) } ?: JSONObject()
        obj.put("NoMods", noMods)
        obj.put("SkipIntro", skipIntro)
        obj.put("Adb", adb)
        val cacheObj = obj.optJSONObject("RewriteCache") ?: JSONObject()
        cacheObj.put("Enabled", rewriteCacheEnabled)
        obj.put("RewriteCache", cacheObj)
        writeRawSmapiSettings(context, obj.toString(2)).getOrThrow()
    }

    private fun readRawSmapiSettings(): String? {
        val settingsQ = shellQuote(TARGET_SMAPI_SETTINGS)
        val out = runSuCommand("if [ -f $settingsQ ]; then cat $settingsQ 2>/dev/null; fi", timeoutMs = 4000)
        return out?.takeIf { it.isNotBlank() }
    }

    private fun writeRawSmapiSettings(context: Context, jsonText: String): Result<Unit> = runCatching {
        require(requestRootPermission()) { context.getString(R.string.err_root_required_mods) }
        val tmpFile = File(context.cacheDir, "smapi_settings_write.tmp.json")
        try {
            tmpFile.writeText(jsonText, Charsets.UTF_8)
            val tmpQ = shellQuote(tmpFile.absolutePath)
            val dstQ = shellQuote(TARGET_SMAPI_SETTINGS)
            val realDstQ = shellQuote(REAL_SMAPI_SETTINGS)
            val dstDirQ = shellQuote(TARGET_SMAPI_SETTINGS.substringBeforeLast('/'))
            val filesQ = shellQuote(TARGET_FILES_EXTERNAL)
            val script = buildString {
                append("set -e; ")
                append("mkdir -p $dstDirQ; ")
                append($$"ug=$(stat -c '%u:%g' $$filesQ 2>/dev/null || true); ")
                append("cp $tmpQ $dstQ.tmp; ")
                append("mv -f $dstQ.tmp $dstQ; ")
                append("chmod 0660 $dstQ 2>/dev/null || true; ")
                append($$"if [ -n \"$ug\" ] && [ -e $$realDstQ ]; then chown \"$ug\" $$realDstQ 2>/dev/null || true; fi")
            }
            val res = runSuCommandDetailed(script, timeoutMs = 8000, context = context)
            check(res.exitCode == 0) {
                res.stderr.ifBlank { context.getString(R.string.err_toggle_failed) }
            }
        } finally {
            tmpFile.delete()
        }
    }

    private fun normalizeDisabledKey(key: String): String =
        key.trim().replace('\\', '/').trimEnd('/')

    private fun parseSettingsJsonLenient(raw: String): JSONObject? = runCatching {
        val cleaned = raw.trim().removePrefix("\uFEFF")
        if (cleaned.isEmpty()) return null
        JSONObject(cleaned)
    }.getOrNull()

    private fun parseSmapiSettingsSnapshot(raw: String): SmapiSettingsSnapshot {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return SmapiSettingsSnapshot(exists = false, valid = false)
        val obj = parseSettingsJsonLenient(trimmed)
            ?: return SmapiSettingsSnapshot(exists = true, valid = false)
        val disabledArr = obj.optJSONArray("DisabledMods")
        val disabledKeys = mutableSetOf<String>()
        if (disabledArr != null) {
            for (i in 0 until disabledArr.length()) {
                val item = disabledArr.opt(i)
                if (item is String) {
                    val norm = normalizeDisabledKey(item).lowercase()
                    if (norm.isNotEmpty()) disabledKeys.add(norm)
                }
            }
        }
        val cacheObj = obj.optJSONObject("RewriteCache")
        return SmapiSettingsSnapshot(
            exists = true,
            valid = true,
            noMods = obj.optBoolean("NoMods", false),
            adb = obj.optBoolean("Adb", false),
            skipIntro = obj.optBoolean("SkipIntro", false),
            rewriteCacheEnabled = cacheObj?.optBoolean("Enabled", true) ?: true,
            disabledModsSupported = disabledArr != null,
            disabledModKeys = disabledKeys
        )
    }

    fun importSaveArchives(context: Context, uris: List<Uri>): Result<SaveImportResult> = runCatching {
        require(uris.isNotEmpty()) { context.getString(R.string.err_save_zip_invalid) }
        val stageRoot = File(context.cacheDir, "save_stage_${System.currentTimeMillis()}").apply { mkdirs() }
        val tmpZip = File(context.cacheDir, "save_import.tmp.zip")
        try {
            val importedFolders = mutableListOf<String>()
            var totalFiles = 0
            val usedFolders = mutableSetOf<String>()

            for (uri in uris) {
                copyUriToFile(context, uri, tmpZip)
                requireZipSignature(context, tmpZip)
                val fallbackName = queryDisplayName(context, uri)
                    ?.substringBeforeLast('.')
                    ?.let(::sanitizeFolderName)
                    .orEmpty()
                    .ifEmpty { "ImportedSave" }

                openZipWithFallbackCharset(tmpZip) { zip ->
                    val validEntries = collectValidZipEntries(zip)
                    val infoEntries = validEntries.filter {
                        it.normPath.substringAfterLast('/').equals("SaveGameInfo", ignoreCase = true)
                    }
                    require(infoEntries.isNotEmpty()) { context.getString(R.string.err_save_zip_invalid) }

                    val saveRoots = infoEntries
                        .map { it.normPath.substringBeforeLast('/', "") }
                        .distinct()

                    for (saveRoot in saveRoots) {
                        val baseName = if (saveRoot.isEmpty()) fallbackName else sanitizeFolderName(saveRoot.substringAfterLast('/')).ifEmpty { fallbackName }
                        var folder = baseName
                        var suffix = 2
                        while (!usedFolders.add(folder.lowercase())) {
                            folder = "${baseName}_$suffix"
                            suffix++
                        }

                        val destDir = File(stageRoot, folder).apply { mkdirs() }
                        val destCanonical = destDir.canonicalPath
                        val prefix = if (saveRoot.isEmpty()) "" else "$saveRoot/"
                        for ((normPath, entry) in validEntries) {
                            if (prefix.isNotEmpty() && !normPath.startsWith(prefix)) continue
                            val rel = if (prefix.isEmpty()) normPath else normPath.removePrefix(prefix)
                            if (rel.isEmpty()) continue
                            val outFile = File(destDir, rel)
                            if (!outFile.canonicalPath.startsWith(destCanonical + File.separator)) continue
                            outFile.parentFile?.mkdirs()
                            zip.getInputStream(entry).use { inp ->
                                FileOutputStream(outFile).use { out -> inp.copyTo(out) }
                            }
                            totalFiles++
                        }
                        importedFolders.add(folder)
                    }
                }
            }

            require(requestRootPermission()) { context.getString(R.string.err_root_required_mods) }
            val savesQ = shellQuote(TARGET_SAVES_DIR)
            val realSavesQ = shellQuote(REAL_SAVES_DIR)
            val stageQ = shellQuote(stageRoot.absolutePath)
            val filesQ = shellQuote(TARGET_FILES_EXTERNAL)
            val script = buildString {
                append("set -e; ")
                append("mkdir -p $savesQ; ")
                append($$"ug=$(stat -c '%u:%g' $$realSavesQ 2>/dev/null || stat -c '%u:%g' $$filesQ 2>/dev/null || true); ")
                append("for src in $stageQ/*; do ")
                append($$"[ -d \"$src\" ] || continue; ")
                append($$"name=\"${src##*/}\"; ")
                append($$"dst=$$savesQ/\"$name\"; ")
                append($$"rm -rf \"$dst\"; ")
                append($$"cp -r \"$src\" \"$dst\"; ")
                append($$"chmod -R ug+rwX,o-rwx \"$dst\" 2>/dev/null || chmod -R 0770 \"$dst\" 2>/dev/null || true; ")
                append($$"real_dst=$$realSavesQ/\"$name\"; ")
                append($$"if [ -n \"$ug\" ] && [ -e \"$real_dst\" ]; then chown -R \"$ug\" \"$real_dst\" 2>/dev/null || true; fi; ")
                append("done")
            }
            val res = runSuCommandDetailed(script, timeoutMs = 20_000, context = context)
            check(res.exitCode == 0) {
                res.stderr.ifBlank { context.getString(R.string.err_save_import_failed) }
            }
            SaveImportResult(importedFolders = importedFolders, fileCount = totalFiles)
        } finally {
            tmpZip.delete()
            stageRoot.deleteRecursively()
        }
    }

    fun exportSaveZip(context: Context, folderName: String, outUri: Uri): Result<Long> = runCatching {
        validateSingleFolderName(context, folderName)
        require(requestRootPermission()) { context.getString(R.string.err_root_required_mods) }
        val tmpDir = File(context.cacheDir, "save_export_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val srcQ = shellQuote("$TARGET_SAVES_DIR/$folderName")
            val dstQ = shellQuote(File(tmpDir, folderName).absolutePath)
            val script = "set -e; [ -d $srcQ ]; cp -r $srcQ $dstQ; chmod -R a+rX $dstQ"
            val res = runSuCommandDetailed(script, timeoutMs = 20_000, context = context)
            check(res.exitCode == 0) {
                res.stderr.ifBlank { context.getString(R.string.err_save_export_failed) }
            }

            val exportedRoot = File(tmpDir, folderName)
            var bytesWritten = 0L
            val os = context.contentResolver.openOutputStream(outUri)
                ?: error(context.getString(R.string.err_save_export_failed))
            ZipOutputStream(BufferedOutputStream(os)).use { zos ->
                exportedRoot.walkTopDown().filter { it.isFile }.forEach { file ->
                    val rel = file.relativeTo(tmpDir).path.replace('\\', '/')
                    zos.putNextEntry(ZipEntry(rel))
                    file.inputStream().use { inp -> bytesWritten += inp.copyTo(zos) }
                    zos.closeEntry()
                }
            }
            bytesWritten
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    fun deleteSaveFolder(context: Context, folderName: String): Result<Unit> = runCatching {
        validateSingleFolderName(context, folderName)
        val targetQ = shellQuote("$TARGET_SAVES_DIR/$folderName")
        val res = runSuCommandDetailed("rm -rf $targetQ", timeoutMs = 8000, context = context)
        check(res.exitCode == 0) {
            res.stderr.ifBlank { context.getString(R.string.err_delete_mod_failed) }
        }
    }

    private fun parseSaveBlocks(savesBlock: String): List<SavedGameInfo> {
        val result = mutableListOf<SavedGameInfo>()
        var cursor = 0
        val tagRegex = Regex("<([A-Za-z0-9_]+)>([^<]*)</\\1>")
        while (true) {
            val startIdx = savesBlock.indexOf("__SAVE_ITEM__\n", cursor)
            if (startIdx < 0) break
            val bodyStart = startIdx + "__SAVE_ITEM__\n".length
            val endIdx = savesBlock.indexOf("__SAVE_END__", bodyStart)
            if (endIdx < 0) break
            cursor = endIdx + "__SAVE_END__".length

            val chunk = savesBlock.substring(bodyStart, endIdx)
            val lines = chunk.lineSequence().toList()
            val folderName = lines.firstOrNull()?.trim().orEmpty()
            if (folderName.isEmpty()) continue

            var mtime = 0L
            var sizeKb = 0L
            var farmName = ""
            var farmType = -1
            var day = 0
            var season = -1
            var year = 0
            var money = 0L
            var hasMoney = false
            var playTimeMs = 0L
            var hasPlayTime = false

            for (i in 1 until lines.size) {
                val line = lines[i].trim()
                when {
                    line.startsWith("mtime=") -> mtime = line.removePrefix("mtime=").toLongOrNull() ?: 0L
                    line.startsWith("sizekb=") -> sizeKb = line.removePrefix("sizekb=").toLongOrNull() ?: 0L
                    else -> {
                        tagRegex.findAll(line).forEach { m ->
                            val tag = m.groupValues[1]
                            val value = m.groupValues[2].trim()
                            when (tag) {
                                "farmName" -> if (farmName.isEmpty()) farmName = value
                                "whichFarm" -> farmType = value.toIntOrNull() ?: farmType
                                "dayOfMonthForSaveGame" -> day = value.toIntOrNull() ?: day
                                "seasonForSaveGame" -> season = value.toIntOrNull() ?: season
                                "yearForSaveGame" -> year = value.toIntOrNull() ?: year
                                "money" -> value.toLongOrNull()?.let { money = it; hasMoney = true }
                                "millisecondsPlayed" -> value.toLongOrNull()?.let { playTimeMs = it; hasPlayTime = true }
                            }
                        }
                    }
                }
            }

            result.add(
                SavedGameInfo(
                    folderName = folderName,
                    farmName = farmName.ifEmpty { folderName },
                    farmType = farmType,
                    day = day,
                    season = season,
                    year = year,
                    hasGameDate = day > 0 && season in 0..3 && year > 0,
                    money = money,
                    hasMoney = hasMoney,
                    playTimeMs = playTimeMs,
                    hasPlayTime = hasPlayTime,
                    lastModifiedSec = mtime,
                    sizeKb = sizeKb
                )
            )
        }
        return result.sortedByDescending { it.lastModifiedSec }
    }

    fun readFullLogFile(context: Context, isBootstrap: Boolean): Result<String> = runCatching {
        val script = if (!isBootstrap) {
            val smapiLogQ = shellQuote(TARGET_SMAPI_LOG)
            "if [ ! -f $smapiLogQ ]; then exit 2; fi; cat $smapiLogQ"
        } else {
            val smapixDirsShell = listOf(TARGET_SMAPIX_DIR, LEGACY_SMAPIX_DIR)
                .joinToString(" ") { shellQuote(it) }
            buildString {
                append($$"for base in $$smapixDirsShell; do ")
                append($$"if [ -f \"$base/bootstrap.log\" ]; then cat \"$base/bootstrap.log\"; exit 0; fi; ")
                append("done; ")
                append("if command -v nsenter >/dev/null 2>&1 && [ -d /proc/1/ns ]; then ")
                append($$"for base in $$smapixDirsShell; do ")
                append($$"if nsenter -t 1 -m -- test -f \"$base/bootstrap.log\" 2>/dev/null; then ")
                append($$"nsenter -t 1 -m -- cat \"$base/bootstrap.log\"; exit 0; fi; ")
                append("done; fi; exit 2")
            }
        }
        val res = runSuCommandDetailed(script, timeoutMs = 8000, context = context)
        check(res.exitCode == 0) {
            if (res.exitCode == 2) context.getString(R.string.err_log_file_not_found)
            else res.stderr.ifBlank { context.getString(R.string.err_read_log_failed) }
        }
        res.stdout.trimEnd('\r', '\n')
    }

    fun listModJsonFiles(context: Context, folderName: String): Result<List<ModJsonFileEntry>> = runCatching {
        validateSingleFolderName(context, folderName)
        val modDir = "$TARGET_MODS_DIR/$folderName"
        val modDirQ = shellQuote(modDir)
        val script = buildString {
            append("if [ ! -d $modDirQ ]; then exit 2; fi; ")
            append($$"find $$modDirQ -type f \\( -name '*.json' -o -name '*.JSON' \\) ! -path '*/.git/*' ! -path '*/__MACOSX/*' 2>/dev/null | ")
            append("while IFS= read -r f; do ")
            append($$"sz=$(stat -c '%s' \"$f\" 2>/dev/null || wc -c < \"$f\" 2>/dev/null || echo 0); ")
            append($$"printf '%s\\t%s\\n' \"$sz\" \"$f\"; ")
            append("done")
        }
        val res = runSuCommandDetailed(script, timeoutMs = 12000, context = context)
        check(res.exitCode == 0) {
            when (res.exitCode) {
                2 -> context.getString(R.string.err_mod_folder_not_found)
                else -> res.stderr.ifBlank { context.getString(R.string.err_operation_failed_detail, res.exitCode) }
            }
        }

        val prefix = "$modDir/"
        res.stdout.lineSequence()
            .filter { it.contains('\t') }
            .mapNotNull { line ->
                val tab = line.indexOf('\t')
                val size = line.substring(0, tab).trim().toLongOrNull() ?: 0L
                val absPath = line.substring(tab + 1).trimEnd('\r')
                if (!absPath.startsWith(prefix)) return@mapNotNull null
                val rel = absPath.removePrefix(prefix)
                if (rel.isEmpty()) return@mapNotNull null
                ModJsonFileEntry(
                    relativePath = rel,
                    name = rel.substringAfterLast('/'),
                    sizeBytes = size
                )
            }
            .sortedWith(
                compareBy<ModJsonFileEntry> { entry ->
                    val overLimit = entry.sizeBytes > MAX_EDITABLE_JSON_BYTES
                    when {
                        overLimit -> 4
                        entry.relativePath.equals("config.json", ignoreCase = true) -> 0
                        entry.relativePath.equals("manifest.json", ignoreCase = true) -> 2
                        entry.relativePath.equals("content.json", ignoreCase = true) -> 3
                        else -> 1
                    }
                }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.relativePath }
            )
            .toList()
    }

    fun readModJsonFile(context: Context, folderName: String, relativePath: String): Result<String> = runCatching {
        validateSingleFolderName(context, folderName)
        validateJsonRelativePath(context, relativePath)
        val fileQ = shellQuote("$TARGET_MODS_DIR/$folderName/$relativePath")
        val script = buildString {
            append("if [ ! -f $fileQ ]; then exit 2; fi; ")
            append("sz=$(stat -c '%s' $fileQ 2>/dev/null || wc -c < $fileQ 2>/dev/null || echo 0); ")
            append($$"if [ \"$sz\" -gt $$MAX_EDITABLE_JSON_BYTES ]; then exit 3; fi; ")
            append("cat $fileQ")
        }
        val res = runSuCommandDetailed(script, timeoutMs = 12000, context = context)
        check(res.exitCode == 0) {
            when (res.exitCode) {
                2 -> context.getString(R.string.err_config_file_not_found)
                3 -> context.getString(R.string.err_config_file_too_large)
                else -> res.stderr.ifBlank { context.getString(R.string.err_operation_failed_detail, res.exitCode) }
            }
        }
        res.stdout
    }

    fun writeModJsonFile(
        context: Context,
        folderName: String,
        relativePath: String,
        content: String
    ): Result<Unit> = runCatching {
        validateSingleFolderName(context, folderName)
        validateJsonRelativePath(context, relativePath)
        val tmpFile = File(context.cacheDir, "mod_cfg_${System.currentTimeMillis()}.json.tmp")
        try {
            tmpFile.writeText(content, Charsets.UTF_8)
            val tmpQ = shellQuote(tmpFile.absolutePath)
            val dstQ = shellQuote("$TARGET_MODS_DIR/$folderName/$relativePath")
            val realDstQ = shellQuote("$REAL_MODS_DIR/$folderName/$relativePath")
            val realModsQ = shellQuote(REAL_MODS_DIR)
            val modsQ = shellQuote(TARGET_MODS_DIR)
            val script = buildString {
                append("set -e; ")
                append("dst_dir=$(dirname $dstQ); ")
                append($$"mkdir -p \"$dst_dir\"; ")
                append($$"ug=$(stat -c '%u:%g' $$realModsQ 2>/dev/null || stat -c '%u:%g' $$modsQ 2>/dev/null || true); ")
                append("cp $tmpQ $dstQ; ")
                append("chmod 0660 $dstQ 2>/dev/null || true; ")
                append($$"if [ -n \"$ug\" ] && [ -e $$realDstQ ]; then ")
                append($$"chown \"$ug\" $$realDstQ 2>/dev/null || true; ")
                append("chmod 0660 $realDstQ 2>/dev/null || true; ")
                append("fi")
            }
            val res = runSuCommandDetailed(script, timeoutMs = 12000, context = context)
            check(res.exitCode == 0) {
                res.stderr.ifBlank { context.getString(R.string.err_save_config_failed, res.exitCode) }
            }
        } finally {
            tmpFile.delete()
        }
    }

    private fun parseModBlocks(
        modsBlock: String,
        settings: SmapiSettingsSnapshot = SmapiSettingsSnapshot()
    ): List<InstalledModInfo> {
        val result = mutableListOf<InstalledModInfo>()
        var cursor = 0
        while (true) {
            val startIdx = modsBlock.indexOf("__MOD_ITEM__\n", cursor)
            if (startIdx < 0) break
            val bodyStart = startIdx + "__MOD_ITEM__\n".length
            val endIdx = modsBlock.indexOf("__MOD_END__", bodyStart)
            if (endIdx < 0) break
            cursor = endIdx + "__MOD_END__".length

            val chunk = modsBlock.substring(bodyStart, endIdx)
            val nl = chunk.indexOf('\n')
            val folderName = (if (nl >= 0) chunk.substring(0, nl) else chunk).trimEnd('\r')
            if (folderName.isEmpty()) continue

            val rest = if (nl >= 0) chunk.substring(nl + 1) else ""
            val hasManifest = rest.startsWith("__HAS_MANIFEST__\n")
            val manifestRaw = when {
                !hasManifest -> ""
                rest.contains("__MOD_META__\n") ->
                    rest.removePrefix("__HAS_MANIFEST__\n").substringBefore("__MOD_META__\n")
                else -> rest.removePrefix("__HAS_MANIFEST__\n")
            }
            val metaBlock = rest.substringAfter("__MOD_META__\n", "")
            var hasConfigJson = false
            var modifiedEpochSec = 0L
            var sizeKb = 0L
            metaBlock.lineSequence().forEach { line ->
                val trimmed = line.trim()
                when {
                    trimmed == "cfg=1" -> hasConfigJson = true
                    trimmed.startsWith("mtime=") -> modifiedEpochSec = trimmed.removePrefix("mtime=").toLongOrNull() ?: 0L
                    trimmed.startsWith("sizekb=") -> sizeKb = trimmed.removePrefix("sizekb=").toLongOrNull() ?: 0L
                }
            }

            val fields = if (hasManifest) parseManifestLenient(manifestRaw) else ModManifestFields()
            val cleanName = folderName.removePrefix(".")
            val dotDisabled = folderName.startsWith(".")
            val settingsDisabled = settings.disabledModsSupported && (
                (fields.uniqueId.isNotBlank() && settings.disabledModKeys.contains(normalizeDisabledKey(fields.uniqueId).lowercase())) ||
                    settings.disabledModKeys.contains(normalizeDisabledKey(folderName).lowercase()) ||
                    settings.disabledModKeys.contains(normalizeDisabledKey(cleanName).lowercase())
                )
            val enabled = !dotDisabled && !settingsDisabled

            result.add(
                InstalledModInfo(
                    folderName = folderName,
                    displayName = fields.name.ifEmpty { cleanName },
                    version = fields.version,
                    author = fields.author,
                    uniqueId = fields.uniqueId,
                    description = fields.description,
                    enabled = enabled,
                    hasManifest = hasManifest,
                    modifiedEpochSec = modifiedEpochSec,
                    hasConfigJson = hasConfigJson,
                    sizeKb = sizeKb,
                    disabledViaSettings = settingsDisabled
                )
            )
        }
        return result.sortedWith(
            compareByDescending<InstalledModInfo> { it.enabled }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.displayName }
        )
    }

    private fun formatTailLog(raw: String, maxChars: Int): String? {
        val trimmed = raw.trimEnd('\r', '\n')
        if (trimmed.isBlank()) return null
        return if (trimmed.length >= maxChars) "...\n$trimmed" else trimmed
    }

    private fun copyUriToFile(context: Context, uri: Uri, dst: File) {
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(dst).use { output -> input.copyTo(output) }
        } ?: error(context.getString(R.string.err_read_archive_failed))
    }

    private fun requireZipSignature(context: Context, file: File) {
        require(file.length() >= 4) { context.getString(R.string.err_file_empty_invalid) }
        val header = ByteArray(2)
        file.inputStream().use { it.read(header) }
        require(header[0] == 0x50.toByte() && header[1] == 0x4B.toByte()) {
            context.getString(R.string.err_not_zip_archive)
        }
    }

    private fun <T> openZipWithFallbackCharset(file: File, block: (ZipFile) -> T): T {
        return try {
            ZipFile(file, Charsets.UTF_8).use { zip ->
                // Trigger entry enumeration inside UTF-8 so malformed non-UTF8 names fall back immediately
                zip.entries().toList()
                block(zip)
            }
        } catch (_: IllegalArgumentException) {
            val fallback = runCatching { Charset.forName("GBK") }.getOrDefault(Charsets.ISO_8859_1)
            ZipFile(file, fallback).use(block)
        }
    }

    private fun collectValidZipEntries(zip: ZipFile): List<ZipEntryData> {
        val list = mutableListOf<ZipEntryData>()
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            if (entry.isDirectory) continue
            val norm = entry.name.replace('\\', '/').trimStart('/')
            if (norm.isEmpty()) continue
            val segments = norm.split('/')
            if (segments.any { it.isEmpty() || it == "." || it == ".." }) continue
            val top = segments.first()
            val leaf = segments.last()
            if (top.equals("__MACOSX", ignoreCase = true) ||
                leaf.equals(".DS_Store", ignoreCase = true) ||
                leaf.equals("Thumbs.db", ignoreCase = true) ||
                leaf.startsWith("._")
            ) {
                continue
            }
            list.add(ZipEntryData(norm, entry))
        }
        return list
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
    }.getOrNull()

    private fun sanitizeFolderName(raw: String): String =
        raw.replace(Regex("[\\\\/:*?\"<>|\\r\\n\\t]+"), "_")
            .trim()
            .trimStart('.')
            .trim()

    private fun validateSingleFolderName(context: Context, folderName: String) {
        require(
            folderName.isNotEmpty() &&
                folderName != "." &&
                folderName != ".." &&
                !folderName.contains('/') &&
                !folderName.contains('\\') &&
                !folderName.contains('\u0000')
        ) { context.getString(R.string.err_invalid_folder_name) }
    }

    private fun validateJsonRelativePath(context: Context, relativePath: String) {
        val segments = relativePath.split('/')
        require(
            relativePath.isNotEmpty() &&
                !relativePath.startsWith('/') &&
                !relativePath.contains('\\') &&
                !relativePath.contains('\u0000') &&
                relativePath.endsWith(".json", ignoreCase = true) &&
                segments.none { it.isEmpty() || it == "." || it == ".." }
        ) { context.getString(R.string.err_invalid_config_path) }
    }

    private fun parseManifestLenient(raw: String): ModManifestFields {
        if (raw.isBlank()) return ModManifestFields()
        return runCatching {
            val cleaned = stripJsonCommentsAndTrailingCommas(raw.removePrefix("\uFEFF"))
            val obj = JSONObject(cleaned)
            ModManifestFields(
                name = obj.optString("Name", "").trim(),
                version = parseVersionField(obj),
                author = obj.optString("Author", "").trim(),
                uniqueId = obj.optString("UniqueID", "").trim(),
                description = obj.optString("Description", "").trim()
            )
        }.getOrDefault(ModManifestFields())
    }

    private fun parseVersionField(obj: JSONObject): String {
        val raw = obj.opt("Version") ?: return ""
        return when (raw) {
            is String -> raw.trim()
            is JSONObject -> {
                val major = raw.optInt("MajorVersion", -1)
                val minor = raw.optInt("MinorVersion", 0)
                val patch = raw.optInt("PatchVersion", 0)
                if (major >= 0) "$major.$minor.$patch" else ""
            }
            else -> ""
        }
    }

    // SMAPI manifest.json and config.json may use JSON5 line/block comments and trailing commas.
    internal fun stripJsonCommentsAndTrailingCommas(input: String): String {
        val noComments = StringBuilder(input.length)
        var i = 0
        var inString = false
        var escaped = false
        while (i < input.length) {
            val c = input[i]
            val next = if (i + 1 < input.length) input[i + 1] else '\u0000'
            if (inString) {
                noComments.append(c)
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == '"') {
                    inString = false
                }
                i++
            } else {
                when (c) {
                    '"' -> {
                        inString = true
                        noComments.append(c)
                        i++
                    }
                    '/' if next == '/' -> {
                        i += 2
                        while (i < input.length && input[i] != '\n') i++
                    }
                    '/' if next == '*' -> {
                        i += 2
                        while (i + 1 < input.length && !(input[i] == '*' && input[i + 1] == '/')) i++
                        i = (i + 2).coerceAtMost(input.length)
                    }
                    else -> {
                        noComments.append(c)
                        i++
                    }
                }
            }
        }

        // Remove trailing commas right before '}' or ']' outside string literals
        val out = StringBuilder(noComments.length)
        inString = false
        escaped = false
        val s = noComments.toString()
        i = 0
        while (i < s.length) {
            val c = s[i]
            if (inString) {
                out.append(c)
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == '"') inString = false
                i++
            } else if (c == '"') {
                inString = true
                out.append(c)
                i++
            } else if (c == ',') {
                var j = i + 1
                while (j < s.length && s[j].isWhitespace()) j++
                if (j < s.length && (s[j] == '}' || s[j] == ']')) {
                    i++
                    continue
                }
                out.append(c)
                i++
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }

    private fun shellQuote(value: String): String =
        "'${value.replace("'", "'\"'\"'")}'"

    private data class SuResult(
        val exitCode: Int,
        val stdout: String,
        val stderr: String
    )

    private fun runSuCommand(cmd: String, timeoutMs: Long): String? =
        runCatching {
            val res = runSuCommandDetailed(cmd, timeoutMs)
            if (res.exitCode == 0) res.stdout else null
        }.getOrNull()

    private fun buildSuArgs(flag: String, cmd: String): List<String> =
        if (flag.isEmpty()) listOf("su", "-c", cmd) else listOf("su", flag, "-c", cmd)

    private fun resolveWorkingSuFlag(timeoutMs: Long): String {
        cachedSuFlag?.let { return it }
        synchronized(suFlagLock) {
            cachedSuFlag?.let { return it }
            val probeCmd =
                "if [ \"$(id -u)\" = \"0\" ]; then " +
                    "if [ -d '/data/user/0/com.android.systemui' ] || [ -d '/data/data/com.android.systemui' ]; then echo GLOBAL; else echo ISOLATED; fi; " +
                    "fi"
            var firstRootFlag: String? = null
            for (flag in listOf("-mm", "-M", "--mount-master", "")) {
                val res = runCatching { executeSuProcess(buildSuArgs(flag, probeCmd), timeoutMs) }.getOrNull()
                if (res != null && res.exitCode == 0) {
                    val tag = res.stdout.trim()
                    if (tag == "GLOBAL") {
                        cachedSuFlag = flag
                        return flag
                    }
                    if (tag == "ISOLATED" && firstRootFlag == null) {
                        firstRootFlag = flag
                    }
                }
            }
            if (firstRootFlag != null) {
                cachedSuFlag = firstRootFlag
                return firstRootFlag
            }
            return ""
        }
    }

    private fun runSuCommandDetailed(cmd: String, timeoutMs: Long, context: Context? = null): SuResult {
        val flag = resolveWorkingSuFlag(minOf(timeoutMs, 3000L))
        return executeSuProcess(buildSuArgs(flag, cmd), timeoutMs, context)
    }

    private fun executeSuProcess(args: List<String>, timeoutMs: Long, context: Context? = null): SuResult {
        val proc = ProcessBuilder(args).start()
        var stdout = ""
        var stderr = ""
        val outThread = Thread { stdout = proc.inputStream.bufferedReader().readText() }.apply { start() }
        val errThread = Thread { stderr = proc.errorStream.bufferedReader().readText() }.apply { start() }
        val finished = proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        if (!finished) {
            proc.destroyForcibly()
            return SuResult(-1, stdout, context?.getString(R.string.err_root_cmd_timeout) ?: "Root command timed out")
        }
        outThread.join(1000)
        errThread.join(1000)
        return SuResult(proc.exitValue(), stdout, stderr.trim())
    }
}
