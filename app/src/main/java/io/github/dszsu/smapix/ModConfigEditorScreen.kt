package io.github.dszsu.smapix

import android.widget.Toast
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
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

private sealed interface JsonEditNode {
    data class Obj(val entries: List<Pair<String, JsonEditNode>>) : JsonEditNode
    data class Arr(val items: List<JsonEditNode>) : JsonEditNode
    data class BoolVal(val value: Boolean) : JsonEditNode
    data class NumVal(val text: String, val isDecimal: Boolean) : JsonEditNode
    data class StrVal(val value: String) : JsonEditNode
    data object NullVal : JsonEditNode
}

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
    var saving by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }

    var rootNode by remember { mutableStateOf<JsonEditNode?>(null) }
    var rawText by remember { mutableStateOf("") }
    var rawMode by remember { mutableStateOf(false) }
    var parseError by remember { mutableStateOf<String?>(null) }
    var dirty by remember { mutableStateOf(false) }
    var savedAny by remember { mutableStateOf(false) }

    var pendingFileSwitchIndex by remember { mutableStateOf<Int?>(null) }
    var showDiscardExitDialog by remember { mutableStateOf(false) }

    fun openFileAt(index: Int, list: List<ModJsonFileEntry>) {
        val entry = list.getOrNull(index) ?: return
        loadingFile = true
        loadError = null
        parseError = null
        collapsedMap.clear()
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                SmapiPackageHelper.readModJsonFile(context, mod.folderName, entry.relativePath)
            }
            loadingFile = false
            res.onSuccess { text ->
                selectedFileIndex = index
                val parsed = parseJsonText(text)
                if (parsed != null) {
                    rootNode = parsed
                    rawText = serializeNode(parsed).getOrNull() ?: text
                    rawMode = false
                    parseError = null
                } else {
                    rootNode = null
                    rawText = text
                    rawMode = true
                    parseError = resources.getString(R.string.config_invalid_json_fallback_raw)
                }
                dirty = false
            }.onFailure { err ->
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
                openFileAt(0, listed)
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

    fun switchMode(targetRaw: Boolean) {
        if (targetRaw == rawMode) return
        if (targetRaw) {
            val node = rootNode
            if (node != null) {
                val serialized = serializeNode(node)
                serialized.onSuccess { formatted ->
                    rawText = formatted
                    parseError = null
                    rawMode = true
                }.onFailure { err ->
                    parseError = err.message
                }
            } else {
                rawMode = true
            }
        } else {
            val parsed = parseJsonText(rawText)
            if (parsed == null) {
                parseError = resources.getString(R.string.config_invalid_json_syntax)
            } else {
                rootNode = parsed
                parseError = null
                rawMode = false
            }
        }
    }

    fun saveCurrentFile() {
        val currentFile = files.getOrNull(selectedFileIndex) ?: return
        val contentResult = if (rawMode) {
            val parsed = parseJsonText(rawText)
            if (parsed == null) {
                parseError = resources.getString(R.string.config_invalid_json_syntax)
                return
            }
            serializeNode(parsed)
        } else {
            val node = rootNode ?: return
            serializeNode(node)
        }

        val jsonToSave = contentResult.getOrElse { err ->
            parseError = err.message ?: resources.getString(R.string.config_invalid_number_generic)
            return
        }

        saving = true
        parseError = null
        scope.launch {
            val writeRes = withContext(Dispatchers.IO) {
                SmapiPackageHelper.writeModJsonFile(context, mod.folderName, currentFile.relativePath, jsonToSave)
            }
            saving = false
            writeRes.onSuccess {
                rawText = jsonToSave
                rootNode = parseJsonText(jsonToSave) ?: rootNode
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
                        enabled = dirty && !saving && !loadingFile && files.isNotEmpty(),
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
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(12.dp)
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
                    Card(modifier = Modifier.fillMaxWidth()) {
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
                                onSelectedIndexChange = { newIdx ->
                                    if (newIdx != selectedFileIndex) {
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

                if (!parseError.isNullOrEmpty()) {
                    item(key = "cfg-parse-err") {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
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

                if (loadingFile) {
                    item(key = "cfg-loading-file") {
                        ConfigStatusCard(
                            text = stringResource(R.string.config_loading_content),
                            loading = true
                        )
                    }
                } else if (loadError != null) {
                    item(key = "cfg-file-err") {
                        ConfigStatusCard(text = loadError ?: "", loading = false, isError = true)
                    }
                } else if (rawMode) {
                    item(key = "cfg-raw-editor") {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            insideMargin = PaddingValues(14.dp)
                        ) {
                            TextField(
                                value = rawText,
                                onValueChange = {
                                    rawText = it
                                    dirty = true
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
                                onClick = {
                                    val parsed = parseJsonText(rawText)
                                    if (parsed == null) {
                                        parseError = resources.getString(R.string.config_invalid_json_syntax)
                                    } else {
                                        serializeNode(parsed).onSuccess { pretty ->
                                            rawText = pretty
                                            dirty = true
                                            parseError = null
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.textButtonColors()
                            )
                        }
                    }
                } else {
                    val node = rootNode
                    if (node != null) {
                        item(key = "cfg-form-body") {
                            Card(modifier = Modifier.fillMaxWidth()) {
                                JsonFormRoot(
                                    node = node,
                                    collapsedMap = collapsedMap,
                                    onNodeChange = { updated ->
                                        rootNode = updated
                                        dirty = true
                                        parseError = null
                                    }
                                )
                            }
                        }
                        item(key = "cfg-form-hint") {
                            Text(
                                text = stringResource(R.string.config_form_raw_tip),
                                fontSize = 12.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                modifier = Modifier.padding(horizontal = 4.dp)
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
private fun JsonFormRoot(
    node: JsonEditNode,
    collapsedMap: MutableMap<String, Boolean>,
    onNodeChange: (JsonEditNode) -> Unit
) {
    when (node) {
        is JsonEditNode.Obj -> {
            if (node.entries.isEmpty()) {
                Text(
                    text = "{}",
                    fontSize = 13.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(16.dp)
                )
            } else {
                node.entries.forEachIndexed { idx, (key, child) ->
                    if (idx > 0) HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    JsonNodeRow(
                        label = key,
                        path = key,
                        node = child,
                        depth = 0,
                        collapsedMap = collapsedMap,
                        onUpdate = { newChild ->
                            val next = node.entries.toMutableList()
                            next[idx] = key to newChild
                            onNodeChange(JsonEditNode.Obj(next))
                        }
                    )
                }
            }
        }
        is JsonEditNode.Arr -> {
            if (node.items.isEmpty()) {
                Text(
                    text = "[]",
                    fontSize = 13.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(16.dp)
                )
            } else {
                node.items.forEachIndexed { idx, child ->
                    if (idx > 0) HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    JsonNodeRow(
                        label = "[$idx]",
                        path = "[$idx]",
                        node = child,
                        depth = 0,
                        collapsedMap = collapsedMap,
                        onUpdate = { newChild ->
                            val next = node.items.toMutableList()
                            next[idx] = newChild
                            onNodeChange(JsonEditNode.Arr(next))
                        }
                    )
                }
            }
        }
        else -> JsonNodeRow(
            label = "value",
            path = "value",
            node = node,
            depth = 0,
            collapsedMap = collapsedMap,
            onUpdate = onNodeChange
        )
    }
}

@Composable
private fun JsonNodeRow(
    label: String,
    path: String,
    node: JsonEditNode,
    depth: Int,
    collapsedMap: MutableMap<String, Boolean>,
    onUpdate: (JsonEditNode) -> Unit
) {
    val indentStart = (16 + depth * 12).dp
    when (node) {
        is JsonEditNode.BoolVal -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onUpdate(JsonEditNode.BoolVal(!node.value)) }
                    .padding(start = indentStart, end = 16.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = label,
                    fontSize = 14.sp,
                    color = MiuixTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Switch(
                    checked = node.value,
                    onCheckedChange = { checked -> onUpdate(JsonEditNode.BoolVal(checked)) }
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
                    text = label,
                    fontSize = 13.sp,
                    color = if (isValid) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.error
                )
                TextField(
                    value = node.text,
                    onValueChange = { txt -> onUpdate(node.copy(text = txt)) },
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
                    text = label,
                    fontSize = 13.sp,
                    color = MiuixTheme.colorScheme.onSurface
                )
                TextField(
                    value = node.value,
                    onValueChange = { txt -> onUpdate(JsonEditNode.StrVal(txt)) },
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
                Text(text = label, fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurface)
                Text(text = "null", fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
        }

        is JsonEditNode.Obj -> {
            val count = node.entries.size
            val collapsed = collapsedMap[path] ?: (count > 5)
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { collapsedMap[path] = !collapsed }
                        .padding(start = indentStart, end = 16.dp, top = 13.dp, bottom = 13.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "$label {$count}",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = MiuixTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (collapsed) "▸" else "▾",
                        fontSize = 14.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantActions
                    )
                }
                if (!collapsed) {
                    node.entries.forEachIndexed { idx, (k, child) ->
                        HorizontalDivider(modifier = Modifier.padding(start = indentStart, end = 16.dp))
                        JsonNodeRow(
                            label = k,
                            path = "$path.$k",
                            node = child,
                            depth = depth + 1,
                            collapsedMap = collapsedMap,
                            onUpdate = { updated ->
                                val next = node.entries.toMutableList()
                                next[idx] = k to updated
                                onUpdate(JsonEditNode.Obj(next))
                            }
                        )
                    }
                }
            }
        }

        is JsonEditNode.Arr -> {
            val count = node.items.size
            val collapsed = collapsedMap[path] ?: (count > 5)
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { collapsedMap[path] = !collapsed }
                        .padding(start = indentStart, end = 16.dp, top = 13.dp, bottom = 13.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "$label [$count]",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = MiuixTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (collapsed) "▸" else "▾",
                        fontSize = 14.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantActions
                    )
                }
                if (!collapsed) {
                    node.items.forEachIndexed { idx, child ->
                        HorizontalDivider(modifier = Modifier.padding(start = indentStart, end = 16.dp))
                        JsonNodeRow(
                            label = "[$idx]",
                            path = "$path[$idx]",
                            node = child,
                            depth = depth + 1,
                            collapsedMap = collapsedMap,
                            onUpdate = { updated ->
                                val next = node.items.toMutableList()
                                next[idx] = updated
                                onUpdate(JsonEditNode.Arr(next))
                            }
                        )
                    }
                }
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
