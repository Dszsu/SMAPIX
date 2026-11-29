package io.github.dszsu.smapix

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.TabRow
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TextFieldDefaults
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

private const val MAX_SINGLE_RAW_CHARS = 16_000
private const val RAW_BLOCK_TARGET_LINES = 35
private const val RAW_BLOCK_MAX_CHARS = 2_400
private val CARD_CORNER_RADIUS = 16.dp

private data class RawTextBlock(
    val id: Long,
    val text: String,
    val joinedWithNewline: Boolean
)

private sealed interface JsonEditNode {
    data class Obj(val entries: List<Pair<String, JsonEditNode>>) : JsonEditNode
    data class Arr(val items: List<JsonEditNode>) : JsonEditNode
    data class BoolVal(val value: Boolean) : JsonEditNode
    data class NumVal(val text: String, val isDecimal: Boolean) : JsonEditNode
    data class StrVal(val value: String) : JsonEditNode
    data object NullVal : JsonEditNode
}

private sealed interface JsonPathSegment {
    data class Key(val name: String) : JsonPathSegment
    data class Index(val index: Int) : JsonPathSegment
}

private data class FlatFormRow(
    val pathKey: String,
    val pathSegments: List<JsonPathSegment>,
    val label: String,
    val depth: Int,
    val node: JsonEditNode,
    val isExpandedContainer: Boolean
)

@Composable
fun ModConfigEditorScreen(
    mod: InstalledModInfo,
    onClose: (savedAny: Boolean) -> Unit
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = MiuixScrollBehavior()
    val tabRowListState = rememberLazyListState()
    val collapsedMap = remember { mutableStateMapOf<String, Boolean>() }

    var files by remember(mod.folderName) { mutableStateOf<List<ModJsonFileEntry>>(emptyList()) }
    var selectedFileIndex by remember(mod.folderName) { mutableIntStateOf(0) }
    var loadingList by remember(mod.folderName) { mutableStateOf(true) }
    var loadingFile by remember { mutableStateOf(false) }
    var parsing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var loadGeneration by remember(mod.folderName) { mutableIntStateOf(0) }

    var rootNode by remember { mutableStateOf<JsonEditNode?>(null) }
    var rawSingleText by remember { mutableStateOf("") }
    val rawBlocks = remember { mutableStateListOf<RawTextBlock>() }
    var rawBlockMode by remember { mutableStateOf(false) }
    var nextBlockId by remember(mod.folderName) { mutableLongStateOf(1L) }
    var rawPreparedForFile by remember { mutableStateOf(false) }
    var rawSyncDirty by remember { mutableStateOf(false) }
    var formSyncDirty by remember { mutableStateOf(false) }
    var rawMode by remember { mutableStateOf(false) }
    var parseError by remember { mutableStateOf<String?>(null) }
    var dirty by remember { mutableStateOf(false) }
    var savedAny by remember { mutableStateOf(false) }
    var formTreeVersion by remember { mutableIntStateOf(0) }

    var pendingFileSwitchIndex by remember { mutableStateOf<Int?>(null) }
    var showDiscardExitDialog by remember { mutableStateOf(false) }

    val isBusy = loadingList || loadingFile || parsing || saving

    val formRows = remember(rootNode, formTreeVersion) {
        flattenFormTree(rootNode, collapsedMap)
    }

    fun applyPreparedRaw(prepared: PreparedRawState) {
        rawBlockMode = prepared.blockMode
        rawSingleText = prepared.singleText
        rawBlocks.clear()
        if (prepared.blocks.isNotEmpty()) {
            rawBlocks.addAll(prepared.blocks)
        }
        nextBlockId = prepared.nextBlockId
        rawPreparedForFile = true
        rawSyncDirty = false
    }

    fun openFileAt(index: Int, list: List<ModJsonFileEntry>) {
        val entry = list.getOrNull(index) ?: return
        val gen = ++loadGeneration
        val baseBlockId = nextBlockId
        selectedFileIndex = index
        loadingFile = true
        parsing = false
        loadError = null
        parseError = null
        collapsedMap.clear()
        formTreeVersion++
        rootNode = null
        rawSingleText = ""
        rawBlocks.clear()
        rawBlockMode = false
        rawPreparedForFile = false
        rawSyncDirty = false
        formSyncDirty = false
        dirty = false
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                SmapiPackageHelper.readModJsonFile(context, mod.folderName, entry.relativePath)
            }
            if (gen != loadGeneration) return@launch
            loadingFile = false
            res.onSuccess { text ->
                parsing = true
                val prepared = withContext(Dispatchers.Default) {
                    val parsed = parseJsonText(text)
                    if (parsed != null) {
                        val preparedRaw = if (text.length <= MAX_SINGLE_RAW_CHARS) {
                            val pretty = serializeNode(parsed).getOrNull() ?: text
                            buildPreparedRawState(pretty, baseBlockId)
                        } else {
                            null
                        }
                        PreparedOpenResult(
                            node = parsed,
                            fallbackRawText = text,
                            preparedRaw = preparedRaw
                        )
                    } else {
                        PreparedOpenResult(
                            node = null,
                            fallbackRawText = "",
                            preparedRaw = buildPreparedRawState(text, baseBlockId)
                        )
                    }
                }
                if (gen != loadGeneration) return@launch
                parsing = false
                rootNode = prepared.node
                if (prepared.preparedRaw != null) {
                    applyPreparedRaw(prepared.preparedRaw)
                } else {
                    rawSingleText = prepared.fallbackRawText
                    rawPreparedForFile = false
                    rawSyncDirty = true
                }
                if (prepared.node != null) {
                    rawMode = false
                    parseError = null
                } else {
                    rawMode = true
                    parseError = resources.getString(R.string.config_invalid_json_fallback_raw)
                }
                dirty = false
            }.onFailure { err ->
                parsing = false
                loadError = err.message ?: resources.getString(R.string.msg_operation_failed)
            }
        }
    }

    LaunchedEffect(mod.folderName) {
        loadingList = true
        loadError = null
        val res = withContext(Dispatchers.IO) {
            SmapiPackageHelper.listModJsonFiles(context, mod.folderName)
        }
        loadingList = false
        res.onSuccess { listed ->
            files = listed
            if (listed.isNotEmpty()) {
                val initialIndex = listed.indexOfFirst {
                    it.sizeBytes <= SmapiPackageHelper.MAX_EDITABLE_JSON_BYTES
                }.let { idx -> if (idx >= 0) idx else 0 }
                openFileAt(initialIndex, listed)
            }
        }.onFailure { err ->
            loadError = err.message ?: resources.getString(R.string.msg_operation_failed)
        }
    }

    fun requestExit() {
        if (saving) return
        keyboardController?.hide()
        focusManager.clearFocus()
        if (dirty) {
            showDiscardExitDialog = true
        } else {
            onClose(savedAny)
        }
    }

    BackHandler(enabled = !showDiscardExitDialog && pendingFileSwitchIndex == null) {
        requestExit()
    }

    fun snapshotCurrentRawText(blockSnapshot: List<RawTextBlock>?, singleSnapshot: String, useBlocks: Boolean): String =
        if (useBlocks && blockSnapshot != null) joinEditableBlocks(blockSnapshot) else singleSnapshot

    fun switchMode(targetRaw: Boolean) {
        if (isBusy || targetRaw == rawMode) return
        keyboardController?.hide()
        focusManager.clearFocus()
        val gen = loadGeneration
        if (targetRaw) {
            if (rawPreparedForFile && !rawSyncDirty) {
                parseError = null
                rawMode = true
                return
            }
            val node = rootNode
            val fallbackSnapshot = rawSingleText
            val baseBlockId = nextBlockId
            parsing = true
            scope.launch {
                val result = withContext(Dispatchers.Default) {
                    if (node != null) {
                        serializeNode(node).map { formatted ->
                            buildPreparedRawState(formatted, baseBlockId)
                        }
                    } else {
                        Result.success(buildPreparedRawState(fallbackSnapshot, baseBlockId))
                    }
                }
                if (gen != loadGeneration) return@launch
                parsing = false
                result.onSuccess { preparedRaw ->
                    applyPreparedRaw(preparedRaw)
                    formSyncDirty = false
                    parseError = null
                    rawMode = true
                }.onFailure { err ->
                    parseError = err.message
                }
            }
        } else {
            if (!formSyncDirty && rootNode != null) {
                parseError = null
                rawMode = false
                return
            }
            val useBlocks = rawBlockMode
            val blocksSnapshot = if (useBlocks) rawBlocks.toList() else null
            val singleSnapshot = rawSingleText
            parsing = true
            scope.launch {
                val parsed = withContext(Dispatchers.Default) {
                    val raw = snapshotCurrentRawText(blocksSnapshot, singleSnapshot, useBlocks)
                    parseJsonText(raw)
                }
                if (gen != loadGeneration) return@launch
                parsing = false
                if (parsed == null) {
                    parseError = resources.getString(R.string.config_invalid_json_syntax)
                } else {
                    rootNode = parsed
                    collapsedMap.clear()
                    formTreeVersion++
                    formSyncDirty = false
                    parseError = null
                    rawMode = false
                }
            }
        }
    }

    fun formatRawJson() {
        if (isBusy) return
        keyboardController?.hide()
        focusManager.clearFocus()
        val gen = loadGeneration
        val useBlocks = rawBlockMode
        val blocksSnapshot = if (useBlocks) rawBlocks.toList() else null
        val singleSnapshot = rawSingleText
        val baseBlockId = nextBlockId
        parsing = true
        scope.launch {
            val formatted = withContext(Dispatchers.Default) {
                val raw = snapshotCurrentRawText(blocksSnapshot, singleSnapshot, useBlocks)
                val parsed = parseJsonText(raw) ?: return@withContext null
                serializeNode(parsed).map { pretty ->
                    parsed to buildPreparedRawState(pretty, baseBlockId)
                }
            }
            if (gen != loadGeneration) return@launch
            parsing = false
            if (formatted == null) {
                parseError = resources.getString(R.string.config_invalid_json_syntax)
            } else {
                formatted.onSuccess { (parsed, preparedRaw) ->
                    rootNode = parsed
                    applyPreparedRaw(preparedRaw)
                    formSyncDirty = false
                    dirty = true
                    parseError = null
                }.onFailure { err ->
                    parseError = err.message ?: resources.getString(R.string.config_invalid_json_syntax)
                }
            }
        }
    }

    fun saveCurrentFile() {
        if (isBusy) return
        val currentFile = files.getOrNull(selectedFileIndex) ?: return
        keyboardController?.hide()
        focusManager.clearFocus()
        val gen = loadGeneration
        val useRawSource = rawMode
        val useBlocks = rawBlockMode
        val blocksSnapshot = if (useRawSource && useBlocks) rawBlocks.toList() else null
        val singleSnapshot = if (useRawSource && !useBlocks) rawSingleText else ""
        val nodeSnapshot = rootNode
        if (!useRawSource && nodeSnapshot == null) return
        val baseBlockId = nextBlockId

        saving = true
        parseError = null
        scope.launch {
            val serializedResult = withContext(Dispatchers.Default) {
                if (useRawSource || nodeSnapshot == null) {
                    val raw = snapshotCurrentRawText(blocksSnapshot, singleSnapshot, useBlocks)
                    val parsed = parseJsonText(raw)
                        ?: return@withContext Result.failure<Pair<JsonEditNode?, String>>(
                            IllegalArgumentException(resources.getString(R.string.config_invalid_json_syntax))
                        )
                    serializeNode(parsed).map { json -> parsed to json }
                } else {
                    serializeNode(nodeSnapshot).map { json -> nodeSnapshot to json }
                }
            }
            if (gen != loadGeneration) return@launch

            val (parsedNode, jsonToSave) = serializedResult.getOrElse { err ->
                saving = false
                parseError = err.message ?: resources.getString(R.string.config_invalid_number_generic)
                return@launch
            }

            val writeRes = withContext(Dispatchers.IO) {
                SmapiPackageHelper.writeModJsonFile(context, mod.folderName, currentFile.relativePath, jsonToSave)
            }
            if (gen != loadGeneration) return@launch

            val preparedRaw = if (writeRes.isSuccess && (rawMode || jsonToSave.length <= MAX_SINGLE_RAW_CHARS)) {
                withContext(Dispatchers.Default) {
                    buildPreparedRawState(jsonToSave, baseBlockId)
                }
            } else {
                null
            }
            if (gen != loadGeneration) return@launch

            saving = false
            writeRes.onSuccess {
                rootNode = parsedNode ?: rootNode
                if (preparedRaw != null) {
                    applyPreparedRaw(preparedRaw)
                } else {
                    rawSingleText = jsonToSave
                    rawPreparedForFile = false
                    rawSyncDirty = true
                }
                formSyncDirty = false
                dirty = false
                savedAny = true
                Toast.makeText(
                    context,
                    resources.getString(R.string.msg_config_saved, currentFile.relativePath),
                    Toast.LENGTH_SHORT
                ).show()
            }.onFailure { err ->
                Toast.makeText(
                    context,
                    err.message ?: resources.getString(R.string.msg_operation_failed),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = mod.displayName,
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    IconButton(onClick = { requestExit() }) {
                        Icon(
                            imageVector = EditorIcons.Back,
                            contentDescription = stringResource(R.string.btn_back),
                            tint = MiuixTheme.colorScheme.onBackground
                        )
                    }
                },
                actions = {
                    TextButton(
                        text = stringResource(if (saving) R.string.btn_saving else R.string.btn_save),
                        onClick = { saveCurrentFile() },
                        enabled = dirty && !isBusy && files.isNotEmpty(),
                        modifier = Modifier.padding(end = 12.dp),
                        colors = if (dirty) {
                            ButtonDefaults.textButtonColorsPrimary()
                        } else {
                            ButtonDefaults.textButtonColors()
                        }
                    )
                }
            )
        }
    ) { innerPadding ->
        val contentPadding = PaddingValues(
            start = 16.dp,
            top = innerPadding.calculateTopPadding() + 8.dp,
            end = 16.dp,
            bottom = innerPadding.calculateBottomPadding() + 24.dp
        )
        val surfaceColor = CardDefaults.defaultColors().color

        Box(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
                    .overScrollVertical(),
                contentPadding = contentPadding
            ) {
                if (loadingList) {
                    item(key = "cfg-loading-list") {
                        ConfigStatusCard(
                            text = stringResource(R.string.config_loading_files),
                            loading = true
                        )
                    }
                    return@LazyColumn
                }

                if (loadError != null && files.isEmpty()) {
                    item(key = "cfg-error") {
                        ConfigStatusCard(text = loadError ?: "", loading = false, isError = true)
                    }
                    return@LazyColumn
                }

                if (files.isEmpty()) {
                    item(key = "cfg-empty") {
                        ConfigStatusCard(
                            text = stringResource(R.string.config_no_json_files),
                            loading = false
                        )
                    }
                    return@LazyColumn
                }

                item(key = "cfg-header") {
                    val activeFile = files[selectedFileIndex]
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp)
                    ) {
                        if (files.size > 1) {
                            OverlayDropdownPreference(
                                title = stringResource(R.string.config_file_label),
                                summary = stringResource(
                                    R.string.config_file_meta,
                                    activeFile.relativePath,
                                    formatFileSize(activeFile.sizeBytes)
                                ),
                                items = files.map { it.relativePath },
                                selectedIndex = selectedFileIndex,
                                enabled = !isBusy,
                                onSelectedIndexChange = { newIdx ->
                                    if (!isBusy && newIdx != selectedFileIndex) {
                                        if (dirty) {
                                            pendingFileSwitchIndex = newIdx
                                        } else {
                                            openFileAt(newIdx, files)
                                        }
                                    }
                                }
                            )
                        } else {
                            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                                Text(
                                    text = activeFile.relativePath,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MiuixTheme.colorScheme.onSurfaceContainer
                                )
                                Text(
                                    text = formatFileSize(activeFile.sizeBytes),
                                    fontSize = 12.sp,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                                )
                            }
                        }
                    }
                }

                item(key = "cfg-mode-tabs") {
                    Box(modifier = Modifier.padding(bottom = 12.dp)) {
                        TabRow(
                            tabs = listOf(
                                stringResource(R.string.config_mode_form),
                                stringResource(R.string.config_mode_raw)
                            ),
                            selectedTabIndex = if (rawMode) 1 else 0,
                            onTabSelected = { idx -> switchMode(idx == 1) },
                            listState = tabRowListState
                        )
                    }
                }

                if (!parseError.isNullOrEmpty()) {
                    item(key = "cfg-parse-err") {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 12.dp),
                            insideMargin = PaddingValues(14.dp)
                        ) {
                            Text(
                                text = parseError.orEmpty(),
                                fontSize = 13.sp,
                                color = MiuixTheme.colorScheme.error
                            )
                        }
                    }
                }

                if (loadingFile || parsing) {
                    item(key = "cfg-loading-file") {
                        ConfigStatusCard(
                            text = stringResource(
                                if (parsing) R.string.config_parsing else R.string.config_loading_content
                            ),
                            loading = true
                        )
                    }
                } else if (loadError != null) {
                    item(key = "cfg-file-err") {
                        ConfigStatusCard(text = loadError ?: "", loading = false, isError = true)
                    }
                } else if (rawMode) {
                    if (rawBlockMode) {
                        val activeFile = files[selectedFileIndex]
                        item(key = "cfg-raw-block-header") {
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 12.dp),
                                insideMargin = PaddingValues(14.dp)
                            ) {
                                Text(
                                    text = pluralStringResource(
                                        R.plurals.config_raw_block_edit_hint,
                                        rawBlocks.size,
                                        formatFileSize(activeFile.sizeBytes),
                                        rawBlocks.size
                                    ),
                                    fontSize = 12.sp,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                TextButton(
                                    text = stringResource(R.string.btn_format_json),
                                    onClick = { formatRawJson() },
                                    enabled = !isBusy,
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.textButtonColors()
                                )
                            }
                        }
                        itemsIndexed(
                            items = rawBlocks,
                            key = { _, block -> "raw-block-${block.id}" }
                        ) { idx, block ->
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 12.dp),
                                insideMargin = PaddingValues(14.dp)
                            ) {
                                Text(
                                    text = stringResource(
                                        R.string.config_raw_block_label,
                                        idx + 1,
                                        rawBlocks.size
                                    ),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                TextField(
                                    value = block.text,
                                    onValueChange = { updated ->
                                        rawBlocks[idx] = block.copy(text = updated)
                                        dirty = true
                                        formSyncDirty = true
                                        parseError = null
                                    },
                                    singleLine = false,
                                    minLines = 3,
                                    textStyle = TextStyle(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                        lineHeight = 18.sp
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    } else {
                        item(key = "cfg-raw-editor") {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                insideMargin = PaddingValues(14.dp)
                            ) {
                                TextField(
                                    value = rawSingleText,
                                    onValueChange = {
                                        rawSingleText = it
                                        dirty = true
                                        formSyncDirty = true
                                        parseError = null
                                    },
                                    label = stringResource(R.string.config_raw_label),
                                    singleLine = false,
                                    minLines = 12,
                                    maxLines = 28,
                                    textStyle = TextStyle(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                        lineHeight = 18.sp
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                TextButton(
                                    text = stringResource(R.string.btn_format_json),
                                    onClick = { formatRawJson() },
                                    enabled = !isBusy,
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.textButtonColors()
                                )
                            }
                        }
                    }
                } else {
                    val node = rootNode
                    if (node != null) {
                        when {
                            node is JsonEditNode.Obj && node.entries.isEmpty() -> {
                                item(key = "cfg-form-empty-obj") {
                                    Card(modifier = Modifier.fillMaxWidth()) {
                                        Text(
                                            text = "{}",
                                            fontSize = 13.sp,
                                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                            modifier = Modifier.padding(16.dp)
                                        )
                                    }
                                }
                            }

                            node is JsonEditNode.Arr && node.items.isEmpty() -> {
                                item(key = "cfg-form-empty-arr") {
                                    Card(modifier = Modifier.fillMaxWidth()) {
                                        Text(
                                            text = "[]",
                                            fontSize = 13.sp,
                                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                            modifier = Modifier.padding(16.dp)
                                        )
                                    }
                                }
                            }

                            formRows.isNotEmpty() -> {
                                itemsIndexed(
                                    items = formRows,
                                    key = { _, row -> row.pathKey }
                                ) { idx, row ->
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(groupedRowShape(idx, formRows.size))
                                            .background(surfaceColor)
                                    ) {
                                        if (idx > 0) {
                                            HorizontalDivider(
                                                modifier = Modifier.padding(
                                                    start = (16 + row.depth * 12).dp,
                                                    end = 16.dp
                                                )
                                            )
                                        }
                                        FlatFormRowView(
                                            row = row,
                                            onToggleExpand = {
                                                collapsedMap[row.pathKey] = row.isExpandedContainer
                                                formTreeVersion++
                                            },
                                            onUpdateLeaf = { updatedLeaf ->
                                                rootNode = updateNodeAtPath(node, row.pathSegments) { updatedLeaf }
                                                dirty = true
                                                rawSyncDirty = true
                                                parseError = null
                                            }
                                        )
                                    }
                                }
                            }
                        }
                        item(key = "cfg-form-hint") {
                            Text(
                                text = stringResource(R.string.config_form_raw_tip),
                                fontSize = 12.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                modifier = Modifier.padding(start = 4.dp, top = 12.dp, end = 4.dp)
                            )
                        }
                    }
                }
            }

            OverlayDialog(
                show = showDiscardExitDialog,
                title = stringResource(R.string.config_discard_title),
                summary = stringResource(R.string.config_discard_summary),
                onDismissRequest = { showDiscardExitDialog = false }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TextButton(
                        text = stringResource(R.string.btn_cancel),
                        onClick = { showDiscardExitDialog = false },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColors()
                    )
                    TextButton(
                        text = stringResource(R.string.btn_discard),
                        onClick = {
                            showDiscardExitDialog = false
                            onClose(savedAny)
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColors(
                            color = MiuixTheme.colorScheme.error,
                            textColor = MiuixTheme.colorScheme.onError
                        )
                    )
                }
            }

            val switchTarget = pendingFileSwitchIndex
            OverlayDialog(
                show = switchTarget != null,
                title = stringResource(R.string.config_discard_title),
                summary = stringResource(R.string.config_switch_discard_summary),
                onDismissRequest = { pendingFileSwitchIndex = null }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TextButton(
                        text = stringResource(R.string.btn_cancel),
                        onClick = { pendingFileSwitchIndex = null },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColors()
                    )
                    TextButton(
                        text = stringResource(R.string.btn_discard),
                        onClick = {
                            val idx = pendingFileSwitchIndex
                            pendingFileSwitchIndex = null
                            if (idx != null) {
                                openFileAt(idx, files)
                            }
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColors(
                            color = MiuixTheme.colorScheme.error,
                            textColor = MiuixTheme.colorScheme.onError
                        )
                    )
                }
            }
        }
    }
}

private data class PreparedRawState(
    val blockMode: Boolean,
    val singleText: String,
    val blocks: List<RawTextBlock>,
    val nextBlockId: Long
)

private data class PreparedOpenResult(
    val node: JsonEditNode?,
    val fallbackRawText: String,
    val preparedRaw: PreparedRawState?
)

private fun groupedRowShape(index: Int, totalCount: Int): Shape = when {
    totalCount <= 1 -> RoundedCornerShape(CARD_CORNER_RADIUS)
    index == 0 -> RoundedCornerShape(topStart = CARD_CORNER_RADIUS, topEnd = CARD_CORNER_RADIUS)
    index == totalCount - 1 -> RoundedCornerShape(bottomStart = CARD_CORNER_RADIUS, bottomEnd = CARD_CORNER_RADIUS)
    else -> RectangleShape
}

private fun buildPreparedRawState(text: String, startId: Long): PreparedRawState {
    if (text.length <= MAX_SINGLE_RAW_CHARS) {
        return PreparedRawState(
            blockMode = false,
            singleText = text,
            blocks = emptyList(),
            nextBlockId = startId
        )
    }
    val (blocks, nextId) = splitIntoEditableBlocks(text, startId)
    return PreparedRawState(
        blockMode = true,
        singleText = "",
        blocks = blocks,
        nextBlockId = nextId
    )
}

private fun splitIntoEditableBlocks(text: String, startId: Long): Pair<List<RawTextBlock>, Long> {
    if (text.isEmpty()) return listOf(RawTextBlock(startId, "", joinedWithNewline = false)) to (startId + 1L)
    val blocks = ArrayList<RawTextBlock>(64)
    val builder = StringBuilder(RAW_BLOCK_MAX_CHARS)
    var linesInBlock = 0
    var nextId = startId

    fun flushPending(joinedWithNewline: Boolean) {
        if (linesInBlock > 0) {
            blocks.add(
                RawTextBlock(
                    id = nextId++,
                    text = builder.toString(),
                    joinedWithNewline = joinedWithNewline
                )
            )
            builder.setLength(0)
            linesInBlock = 0
        }
    }

    var lineStart = 0
    val len = text.length
    while (lineStart < len) {
        val nl = text.indexOf('\n', lineStart)
        val hasNewlineAfter = nl >= 0
        val lineEnd = if (hasNewlineAfter) nl else len
        val lineLen = lineEnd - lineStart

        if (lineLen > RAW_BLOCK_MAX_CHARS) {
            flushPending(joinedWithNewline = true)
            var offset = lineStart
            while (offset < lineEnd) {
                val segEnd = (offset + RAW_BLOCK_MAX_CHARS).coerceAtMost(lineEnd)
                val isLastSeg = segEnd >= lineEnd
                blocks.add(
                    RawTextBlock(
                        id = nextId++,
                        text = text.substring(offset, segEnd),
                        joinedWithNewline = isLastSeg && hasNewlineAfter
                    )
                )
                offset = segEnd
            }
        } else {
            val projectedLen = builder.length + (if (linesInBlock > 0) 1 else 0) + lineLen
            if (linesInBlock > 0 && (linesInBlock >= RAW_BLOCK_TARGET_LINES || projectedLen > RAW_BLOCK_MAX_CHARS)) {
                flushPending(joinedWithNewline = true)
            }
            if (linesInBlock > 0) builder.append('\n')
            builder.append(text, lineStart, lineEnd)
            linesInBlock++
        }

        if (!hasNewlineAfter) break
        lineStart = nl + 1
    }
    flushPending(joinedWithNewline = false)
    if (blocks.isEmpty()) {
        blocks.add(RawTextBlock(nextId++, "", joinedWithNewline = false))
    }
    return blocks to nextId
}

private fun joinEditableBlocks(blocks: List<RawTextBlock>): String {
    if (blocks.isEmpty()) return ""
    val totalChars = blocks.sumOf { it.text.length + 1 }
    val out = StringBuilder(totalChars)
    blocks.forEachIndexed { idx, block ->
        out.append(block.text)
        if (idx < blocks.lastIndex && block.joinedWithNewline) {
            out.append('\n')
        }
    }
    return out.toString()
}

private fun flattenFormTree(
    root: JsonEditNode?,
    collapsedMap: Map<String, Boolean>
): List<FlatFormRow> {
    if (root == null) return emptyList()
    val rows = ArrayList<FlatFormRow>(64)

    fun visitChild(
        label: String,
        pathKey: String,
        pathSegments: List<JsonPathSegment>,
        node: JsonEditNode,
        depth: Int
    ) {
        when (node) {
            is JsonEditNode.Obj -> {
                val count = node.entries.size
                val collapsed = collapsedMap[pathKey] ?: (count > 5)
                rows.add(
                    FlatFormRow(
                        pathKey = pathKey,
                        pathSegments = pathSegments,
                        label = label,
                        depth = depth,
                        node = node,
                        isExpandedContainer = !collapsed
                    )
                )
                if (!collapsed) {
                    node.entries.forEachIndexed { idx, (k, child) ->
                        val escaped = k.replace("/", "\\/")
                        visitChild(
                            label = k,
                            pathKey = "$pathKey/$idx:$escaped",
                            pathSegments = pathSegments + JsonPathSegment.Key(k),
                            node = child,
                            depth = depth + 1
                        )
                    }
                }
            }

            is JsonEditNode.Arr -> {
                val count = node.items.size
                val collapsed = collapsedMap[pathKey] ?: (count > 5)
                rows.add(
                    FlatFormRow(
                        pathKey = pathKey,
                        pathSegments = pathSegments,
                        label = label,
                        depth = depth,
                        node = node,
                        isExpandedContainer = !collapsed
                    )
                )
                if (!collapsed) {
                    node.items.forEachIndexed { idx, child ->
                        visitChild(
                            label = "[$idx]",
                            pathKey = "$pathKey/[$idx]",
                            pathSegments = pathSegments + JsonPathSegment.Index(idx),
                            node = child,
                            depth = depth + 1
                        )
                    }
                }
            }

            else -> {
                rows.add(
                    FlatFormRow(
                        pathKey = pathKey,
                        pathSegments = pathSegments,
                        label = label,
                        depth = depth,
                        node = node,
                        isExpandedContainer = false
                    )
                )
            }
        }
    }

    when (root) {
        is JsonEditNode.Obj -> {
            root.entries.forEachIndexed { idx, (k, child) ->
                val escaped = k.replace("/", "\\/")
                visitChild(
                    label = k,
                    pathKey = "root/$idx:$escaped",
                    pathSegments = listOf(JsonPathSegment.Key(k)),
                    node = child,
                    depth = 0
                )
            }
        }

        is JsonEditNode.Arr -> {
            root.items.forEachIndexed { idx, child ->
                visitChild(
                    label = "[$idx]",
                    pathKey = "root/[$idx]",
                    pathSegments = listOf(JsonPathSegment.Index(idx)),
                    node = child,
                    depth = 0
                )
            }
        }

        else -> visitChild(
            label = "value",
            pathKey = "root/value",
            pathSegments = emptyList(),
            node = root,
            depth = 0
        )
    }

    return rows
}

private fun updateNodeAtPath(
    node: JsonEditNode,
    segments: List<JsonPathSegment>,
    depth: Int = 0,
    transform: (JsonEditNode) -> JsonEditNode
): JsonEditNode {
    if (depth >= segments.size) return transform(node)
    return when (val seg = segments[depth]) {
        is JsonPathSegment.Key -> {
            if (node !is JsonEditNode.Obj) return node
            val idx = node.entries.indexOfFirst { it.first == seg.name }
            if (idx < 0) return node
            val next = node.entries.toMutableList()
            val updated = updateNodeAtPath(node.entries[idx].second, segments, depth + 1, transform)
            next[idx] = seg.name to updated
            JsonEditNode.Obj(next)
        }

        is JsonPathSegment.Index -> {
            if (node !is JsonEditNode.Arr || seg.index !in node.items.indices) return node
            val next = node.items.toMutableList()
            next[seg.index] = updateNodeAtPath(node.items[seg.index], segments, depth + 1, transform)
            JsonEditNode.Arr(next)
        }
    }
}

@Composable
private fun ConfigStatusCard(text: String, loading: Boolean, isError: Boolean = false) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        insideMargin = PaddingValues(16.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (loading) {
                InfiniteProgressIndicator()
            }
            Text(
                text = text,
                fontSize = 13.sp,
                color = if (isError) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.onSurfaceVariantSummary
            )
        }
    }
}

@Composable
private fun FlatFormRowView(
    row: FlatFormRow,
    onToggleExpand: () -> Unit,
    onUpdateLeaf: (JsonEditNode) -> Unit
) {
    val indentStart = (16 + row.depth * 12).dp
    when (val node = row.node) {
        is JsonEditNode.BoolVal -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onUpdateLeaf(JsonEditNode.BoolVal(!node.value)) }
                    .padding(start = indentStart, end = 16.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = row.label,
                    fontSize = 14.sp,
                    color = MiuixTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Switch(
                    checked = node.value,
                    onCheckedChange = { checked -> onUpdateLeaf(JsonEditNode.BoolVal(checked)) }
                )
            }
        }

        is JsonEditNode.NumVal -> {
            val isValid = parseNumToken(node.text, node.isDecimal) != null
            val errorColors = TextFieldDefaults.textFieldColors(
                labelColor = MiuixTheme.colorScheme.error,
                borderColor = MiuixTheme.colorScheme.error
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = indentStart, end = 16.dp, top = 10.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = row.label,
                    fontSize = 13.sp,
                    color = if (isValid) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.error
                )
                TextField(
                    value = node.text,
                    onValueChange = { txt -> onUpdateLeaf(node.copy(text = txt)) },
                    singleLine = true,
                    colors = if (isValid) TextFieldDefaults.textFieldColors() else errorColors,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (node.isDecimal) KeyboardType.Decimal else KeyboardType.Number
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                if (!isValid) {
                    Text(
                        text = stringResource(R.string.config_invalid_number_hint),
                        fontSize = 11.sp,
                        color = MiuixTheme.colorScheme.error
                    )
                }
            }
        }

        is JsonEditNode.StrVal -> {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = indentStart, end = 16.dp, top = 10.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = row.label,
                    fontSize = 13.sp,
                    color = MiuixTheme.colorScheme.onSurface
                )
                TextField(
                    value = node.value,
                    onValueChange = { txt -> onUpdateLeaf(JsonEditNode.StrVal(txt)) },
                    singleLine = !node.value.contains('\n'),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        is JsonEditNode.NullVal -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = indentStart, end = 16.dp, top = 12.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = row.label, fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurface)
                Text(text = "null", fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
        }

        is JsonEditNode.Obj -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .padding(start = indentStart, end = 16.dp, top = 13.dp, bottom = 13.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${row.label} {${node.entries.size}}",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (row.isExpandedContainer) "▾" else "▸",
                    fontSize = 14.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantActions
                )
            }
        }

        is JsonEditNode.Arr -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .padding(start = indentStart, end = 16.dp, top = 13.dp, bottom = 13.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${row.label} [${node.items.size}]",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (row.isExpandedContainer) "▾" else "▸",
                    fontSize = 14.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantActions
                )
            }
        }
    }
}

private fun parseJsonText(raw: String): JsonEditNode? {
    val cleaned = SmapiPackageHelper.stripJsonCommentsAndTrailingCommas(raw.removePrefix("\uFEFF")).trim()
    if (cleaned.isEmpty()) return null
    return runCatching {
        when (val tok = JSONTokener(cleaned).nextValue()) {
            is JSONObject -> toEditNode(tok)
            is JSONArray -> toEditNode(tok)
            else -> null
        }
    }.getOrNull()
}

private fun toEditNode(value: Any?): JsonEditNode = when (value) {
    null, JSONObject.NULL -> JsonEditNode.NullVal
    is JSONObject -> {
        val entries = mutableListOf<Pair<String, JsonEditNode>>()
        val keys = value.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            entries.add(k to toEditNode(value.opt(k)))
        }
        JsonEditNode.Obj(entries)
    }
    is JSONArray -> {
        val items = (0 until value.length()).map { idx -> toEditNode(value.opt(idx)) }
        JsonEditNode.Arr(items)
    }
    is Boolean -> JsonEditNode.BoolVal(value)
    is Int, is Long -> JsonEditNode.NumVal(value.toString(), isDecimal = false)
    is Number -> {
        val str = value.toString()
        val dec = value is Double || value is Float || str.contains('.') || str.contains('e', ignoreCase = true)
        JsonEditNode.NumVal(str, isDecimal = dec)
    }
    else -> JsonEditNode.StrVal(value.toString())
}

private fun parseNumToken(text: String, isDecimal: Boolean): Number? {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return null
    return if (isDecimal) trimmed.toDoubleOrNull()?.takeIf { it.isFinite() } else trimmed.toLongOrNull()
}

private fun serializeNode(node: JsonEditNode): Result<String> = runCatching {
    when (val jsonValue = toOrgJson(node, "")) {
        is JSONObject -> jsonValue.toString(2) + "\n"
        is JSONArray -> jsonValue.toString(2) + "\n"
        else -> error("Root JSON must be object or array")
    }
}

private fun toOrgJson(node: JsonEditNode, path: String): Any = when (node) {
    is JsonEditNode.NullVal -> JSONObject.NULL
    is JsonEditNode.BoolVal -> node.value
    is JsonEditNode.StrVal -> node.value
    is JsonEditNode.NumVal -> parseNumToken(node.text, node.isDecimal)
        ?: throw IllegalArgumentException("Invalid number for ${path.ifEmpty { "root" }}")
    is JsonEditNode.Obj -> JSONObject().apply {
        for ((k, child) in node.entries) {
            val childPath = if (path.isEmpty()) k else "$path.$k"
            put(k, toOrgJson(child, childPath))
        }
    }
    is JsonEditNode.Arr -> JSONArray().apply {
        node.items.forEachIndexed { idx, child ->
            put(toOrgJson(child, "$path[$idx]"))
        }
    }
}

private fun formatFileSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    return if (kb < 1024.0) "${"%.1f".format(kb)} KB" else "${"%.1f".format(kb / 1024.0)} MB"
}

private object EditorIcons {
    val Back: ImageVector by lazy {
        ImageVector.Builder("EditorBack", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.Black), pathFillType = PathFillType.NonZero) {
                moveTo(20f, 11f)
                horizontalLineTo(7.83f)
                lineTo(13.42f, 5.41f)
                lineTo(12f, 4f)
                lineTo(4f, 12f)
                lineTo(12f, 20f)
                lineTo(13.41f, 18.59f)
                lineTo(7.83f, 13f)
                horizontalLineTo(20f)
                verticalLineTo(11f)
                close()
            }
        }.build()
    }
}
