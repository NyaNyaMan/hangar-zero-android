package com.hangarzero.android.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.hangarzero.android.core.MediaStoreSaver
import com.hangarzero.android.engine.LineEndingMode
import com.hangarzero.android.engine.TextEncodingDetector
import com.hangarzero.android.engine.TextEncodingOption
import com.hangarzero.android.engine.TextPreviewLine
import com.hangarzero.android.service.TaskForegroundService
import com.hangarzero.android.service.TaskSpec
import com.hangarzero.android.service.TextConvertFileItem
import com.hangarzero.android.ui.components.HzBadge
import com.hangarzero.android.ui.components.HzBadgeTone
import com.hangarzero.android.ui.components.HzCard
import com.hangarzero.android.ui.components.HzOutlineButton
import com.hangarzero.android.ui.components.HzPrimaryButton
import com.hangarzero.android.ui.components.HzSegmentedControl
import com.hangarzero.android.ui.theme.LocalHangarColors
import com.hangarzero.android.ui.theme.MonoTabularStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class SelectedTextEntry(
    val uri: Uri,
    val displayName: String,
    val sizeBytes: Long,
    val detectedEncoding: TextEncodingOption,
    val confidence: Int,
    val selectedSource: TextEncodingOption,
)

@Composable
fun TextConvertScreen(
    onBack: () -> Unit,
    onTaskSubmitted: () -> Unit,
) {
    val c = LocalHangarColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var entries by remember { mutableStateOf<List<SelectedTextEntry>>(emptyList()) }
    var targetEncoding by remember { mutableStateOf(TextEncodingOption.UTF8) }
    var lineEnding by remember { mutableStateOf(LineEndingMode.KEEP) }
    var outputTreeUri by remember { mutableStateOf<Uri?>(null) }
    var advancedExpanded by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var noticeText by remember { mutableStateOf<String?>(null) }

    var previewEntry by remember { mutableStateOf<SelectedTextEntry?>(null) }
    var previewRows by remember { mutableStateOf<List<TextPreviewLine>>(emptyList()) }
    var previewLoading by remember { mutableStateOf(false) }

    fun importUris(rawUris: List<Pair<Uri, String?>>) {
        if (rawUris.isEmpty()) return
        scope.launch {
            importing = true
            noticeText = null
            val (added, skipped) = withContext(Dispatchers.IO) {
                val existing = entries.map { it.uri.toString() }.toMutableSet()
                val newItems = mutableListOf<SelectedTextEntry>()
                var skipBinary = 0
                for ((uri, hintName) in rawUris) {
                    if (uri.toString() in existing) continue
                    val name = hintName ?: queryDocName(context, uri) ?: uri.lastPathSegment ?: "file.txt"
                    val size = queryDocSize(context, uri)
                    val sample = readSampleBytes(context, uri, 64 * 1024)
                    if (TextEncodingDetector.isLikelyBinary(sample)) {
                        skipBinary++
                        continue
                    }
                    val det = TextEncodingDetector.detect(sample)
                    existing.add(uri.toString())
                    newItems.add(
                        SelectedTextEntry(
                            uri = uri,
                            displayName = name,
                            sizeBytes = size,
                            detectedEncoding = det.encoding,
                            confidence = det.confidence,
                            selectedSource = det.encoding,
                        ),
                    )
                }
                newItems to skipBinary
            }
            entries = entries + added
            noticeText = buildString {
                append("已导入 ${added.size} 个文本文件")
                if (skipped > 0) append("，跳过 $skipped 个二进制文件")
            }
            importing = false
        }
    }

    val multiFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        importUris(uris.map { it to null })
    }

    val folderImportPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri ->
        if (treeUri != null) {
            scope.launch {
                val discovered = withContext(Dispatchers.IO) {
                    listSupportedTreeFiles(context, treeUri)
                }
                if (discovered.isEmpty()) {
                    noticeText = "该目录下未找到常见文本文件（.txt/.srt/.ass/.json/.md 等）"
                } else {
                    importUris(discovered)
                }
            }
        }
    }

    val outputTreePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri ->
        if (treeUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            outputTreeUri = treeUri
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "返回",
                        tint = c.textPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column {
                    Text(
                        text = "文本转码",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = c.textPrimary,
                    )
                    Text(
                        text = "纯原生 Charset 轻量探测，支持批量导入与前 20 行预览",
                        fontSize = 11.sp,
                        color = c.textSecondary,
                    )
                }
            }
        }

        item {
            HzCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    HzPrimaryButton(
                        text = if (importing) "探测中..." else "选择文件",
                        enabled = !importing,
                        modifier = Modifier.weight(1f),
                        onClick = { multiFilePicker.launch(arrayOf("text/*", "application/json", "application/xml", "*/*")) },
                    )
                    HzOutlineButton(
                        text = "导入目录",
                        enabled = !importing,
                        modifier = Modifier.weight(1f).height(42.dp),
                        onClick = { folderImportPicker.launch(null) },
                    )
                }
                if (noticeText != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(text = noticeText.orEmpty(), fontSize = 11.sp, color = c.textSecondary)
                }
            }
        }

        item {
            HzCard {
                Text(
                    text = "目标编码",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = c.textPrimary,
                )
                Spacer(modifier = Modifier.height(8.dp))
                HzSegmentedControl(
                    options = listOf(
                        TextEncodingOption.UTF8 to "UTF-8",
                        TextEncodingOption.UTF8_BOM to "UTF-8 BOM",
                        TextEncodingOption.GB18030 to "GB18030",
                    ),
                    selected = targetEncoding,
                    onSelect = { targetEncoding = it },
                )
                Spacer(modifier = Modifier.height(6.dp))
                HzSegmentedControl(
                    options = listOf(
                        TextEncodingOption.BIG5 to "Big5",
                        TextEncodingOption.SHIFT_JIS to "Shift_JIS",
                        TextEncodingOption.UTF16_LE to "UTF-16LE",
                    ),
                    selected = targetEncoding,
                    onSelect = { targetEncoding = it },
                )

                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { advancedExpanded = !advancedExpanded }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "高级选项（换行符 / 输出目录）",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = c.textSecondary,
                    )
                    Icon(
                        imageVector = if (advancedExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = null,
                        tint = c.textMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }

                if (advancedExpanded) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(text = "换行符规范化", fontSize = 11.sp, color = c.textSecondary)
                    Spacer(modifier = Modifier.height(4.dp))
                    HzSegmentedControl(
                        options = LineEndingMode.entries.map { it to it.label },
                        selected = lineEnding,
                        onSelect = { lineEnding = it },
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(text = "输出位置", fontSize = 11.sp, color = c.textSecondary)
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = if (outputTreeUri == null) {
                                "Download/HangarZero/TextConvert/"
                            } else {
                                "已选自定义目录"
                            },
                            style = MonoTabularStyle,
                            color = c.textMuted,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (outputTreeUri != null) {
                            HzOutlineButton(
                                text = "恢复默认",
                                onClick = { outputTreeUri = null },
                            )
                        }
                        HzOutlineButton(
                            text = "指定目录",
                            onClick = { outputTreePicker.launch(null) },
                        )
                    }
                }
            }
        }

        if (entries.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "待转码文件（${entries.size}）",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = c.textSecondary,
                    )
                    HzOutlineButton(
                        text = "清空",
                        onClick = { entries = emptyList() },
                    )
                }
            }

            itemsIndexed(entries, key = { _, item -> item.uri.toString() }) { idx, entry ->
                var sourceMenuOpen by remember { mutableStateOf(false) }
                HzCard(contentPadding = PaddingValues(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = entry.displayName,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = c.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${MediaStoreSaver.formatBytes(entry.sizeBytes)} · 探测: ${entry.detectedEncoding.label} (${entry.confidence}%)",
                                style = MonoTabularStyle,
                                color = c.textMuted,
                            )
                        }
                        IconButton(
                            onClick = { entries = entries.filterIndexed { i, _ -> i != idx } },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "移除",
                                tint = c.textMuted,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = c.bgSubtle,
                            border = BorderStroke(1.dp, c.borderSubtle),
                            modifier = Modifier.clickable { sourceMenuOpen = true },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = "源: ${entry.selectedSource.label}",
                                    fontSize = 11.sp,
                                    color = c.textPrimary,
                                )
                                Icon(
                                    imageVector = Icons.Outlined.ExpandMore,
                                    contentDescription = null,
                                    tint = c.textMuted,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                            DropdownMenu(
                                expanded = sourceMenuOpen,
                                onDismissRequest = { sourceMenuOpen = false },
                            ) {
                                TextEncodingOption.SOURCE_OPTIONS.forEach { opt ->
                                    DropdownMenuItem(
                                        text = { Text(text = opt.label, fontSize = 12.sp) },
                                        onClick = {
                                            sourceMenuOpen = false
                                            entries = entries.mapIndexed { i, item ->
                                                if (i == idx) item.copy(selectedSource = opt) else item
                                            }
                                        },
                                    )
                                }
                            }
                        }

                        if (entry.selectedSource != entry.detectedEncoding) {
                            HzBadge(text = "已覆盖", tone = HzBadgeTone.ACCENT)
                        }

                        Spacer(modifier = Modifier.weight(1f))
                        HzOutlineButton(
                            text = "对比预览",
                            onClick = {
                                previewEntry = entry
                                previewLoading = true
                                previewRows = emptyList()
                                scope.launch {
                                    val rows = withContext(Dispatchers.IO) {
                                        val bytes = readSampleBytes(context, entry.uri, 64 * 1024)
                                        TextEncodingDetector.previewLines(
                                            input = bytes,
                                            source = entry.selectedSource,
                                            target = targetEncoding,
                                            lineEnding = lineEnding,
                                            maxLines = 20,
                                        )
                                    }
                                    previewRows = rows
                                    previewLoading = false
                                }
                            },
                        )
                    }
                }
            }
        } else {
            item {
                HzCard(contentPadding = PaddingValues(20.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FolderOpen,
                            contentDescription = null,
                            tint = c.textMuted,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "支持 .txt / .srt / .ass / .lrc / .json / .csv / .md / .ini / .xml / .po 等文本文件",
                            fontSize = 11.sp,
                            color = c.textMuted,
                        )
                    }
                }
            }
        }

        item {
            HzPrimaryButton(
                text = "开始批量转码（${entries.size} 个文件）",
                enabled = entries.isNotEmpty() && !importing,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val spec = TaskSpec.BatchTextConvert(
                        files = entries.map {
                            TextConvertFileItem(
                                uri = it.uri.toString(),
                                displayName = it.displayName,
                                sourceEncoding = it.selectedSource,
                            )
                        },
                        targetEncoding = targetEncoding,
                        lineEnding = lineEnding,
                        outputTreeUri = outputTreeUri?.toString(),
                    )
                    TaskForegroundService.enqueueTask(context, spec)
                    onTaskSubmitted()
                },
            )
        }
    }

    previewEntry?.let { entry ->
        Dialog(onDismissRequest = { previewEntry = null }) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(8.dp),
                color = c.bgSurface,
                border = BorderStroke(1.dp, c.borderSubtle),
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "前 20 行对比预览 · ${entry.displayName}",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = c.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${entry.selectedSource.label} → ${targetEncoding.label} · ${lineEnding.label}",
                        style = MonoTabularStyle,
                        color = c.textMuted,
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                            .background(c.bgSubtle, RoundedCornerShape(4.dp))
                            .verticalScroll(rememberScrollState())
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (previewLoading) {
                            Text(text = "正在解析...", style = MonoTabularStyle, color = c.textMuted)
                        } else if (previewRows.isEmpty()) {
                            Text(text = "无可预览文本内容", style = MonoTabularStyle, color = c.textMuted)
                        } else {
                            previewRows.forEach { row ->
                                Column {
                                    Text(
                                        text = "${row.lineNumber.toString().padStart(2, '0')} 前 | ${row.before}",
                                        style = MonoTabularStyle,
                                        color = c.textSecondary,
                                    )
                                    Text(
                                        text = "${row.lineNumber.toString().padStart(2, '0')} 后 | ${row.after}",
                                        style = MonoTabularStyle,
                                        color = if (row.before != row.after) c.accent else c.textPrimary,
                                    )
                                }
                            }
                        }
                    }
                    HzOutlineButton(
                        text = "关闭",
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { previewEntry = null },
                    )
                }
            }
        }
    }
}

private fun listSupportedTreeFiles(context: Context, treeUri: Uri): List<Pair<Uri, String?>> {
    val result = mutableListOf<Pair<Uri, String?>>()
    val resolver = context.contentResolver
    val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootDocId)
    val projection = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
    )
    runCatching {
        resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val docId = cursor.getString(0) ?: continue
                val name = cursor.getString(1) ?: continue
                val mime = cursor.getString(2).orEmpty()
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) continue
                if (!TextEncodingDetector.isSupportedTextFileName(name)) continue
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                result.add(docUri to name)
            }
        }
    }
    return result
}

private fun readSampleBytes(context: Context, uri: Uri, maxBytes: Int): ByteArray {
    return runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val buf = ByteArray(maxBytes)
            var total = 0
            while (total < maxBytes) {
                val n = input.read(buf, total, maxBytes - total)
                if (n <= 0) break
                total += n
            }
            if (total == maxBytes) buf else buf.copyOf(total)
        } ?: ByteArray(0)
    }.getOrDefault(ByteArray(0))
}

private fun queryDocName(context: Context, uri: Uri): String? {
    return runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0)?.takeIf(String::isNotBlank) else null
        }
    }.getOrNull()
}

private fun queryDocSize(context: Context, uri: Uri): Long {
    return runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.SIZE),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else 0L
        } ?: 0L
    }.getOrDefault(0L)
}
