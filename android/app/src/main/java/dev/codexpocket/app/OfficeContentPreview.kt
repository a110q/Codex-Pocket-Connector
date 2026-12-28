package dev.codexpocket.app

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Text and table preview only. Always export the original file, never these rows. */
@Composable
internal fun OfficeContentPreview(file: File, extension: String, modifier: Modifier) {
    var preview by remember(file, extension) { mutableStateOf<OfficePreview?>(null) }
    var failed by remember(file, extension) { mutableStateOf(false) }
    LaunchedEffect(file, extension) {
        try {
            preview = withContext(Dispatchers.IO) { readOfficePreview(file, extension) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    val document = preview
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth().testTag("office-preview")) {
        when {
            failed -> OfficeHint("这份文档可能已加密、损坏或过于复杂。请保存后用其他应用打开。")
            document == null -> {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                OfficeHint("正在读取文档…")
            }
            document.sections.isEmpty() -> OfficeHint(if (document.truncated)
                "文件较大或内容较复杂，请用其他应用查看原文件。" else "没有可预览的正文，请用其他应用查看原文件。")
            else -> {
                val sheets = extension == "xlsx"
                val slides = extension == "pptx"
                val sections = document.sections
                var index by remember(file, extension) { mutableIntStateOf(0) }
                val hint = when {
                    document.truncated -> "仅显示部分内容，请用其他应用查看完整文件。"
                    sheets -> "表格预览 · 公式结果以保存时为准"
                    slides -> "文字预览 · 用其他应用查看原版式"
                    else -> "正文预览 · 用其他应用查看原版式"
                }
                Text(hint, Modifier.fillMaxWidth().background(colors.surfaceContainerLow)
                    .padding(horizontal = 14.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant)
                when {
                    sheets -> Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        sections.forEachIndexed { i, sheet ->
                            FilterChip(index == i, { index = i }, label = { Text(sheet.title) },
                                modifier = Modifier.testTag("office-sheet-$i"))
                        }
                    }
                    slides -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically) {
                        TextButton({ if (index > 0) index-- }, enabled = index > 0) { Text("上一页") }
                        Text("${index + 1} / ${sections.size}", style = MaterialTheme.typography.labelLarge)
                        TextButton({ if (index < sections.lastIndex) index++ }, enabled = index < sections.lastIndex) { Text("下一页") }
                    }
                }
                key(file, index) {
                    val section = sections[index]
                    when {
                        section.rows.isEmpty() && !slides -> OfficeHint(
                            if (sheets) "这张工作表没有可预览的数据。" else "文档中没有可预览的文字。"
                        )
                        sheets -> OfficeTable(section)
                        else -> OfficeText(section, slides)
                    }
                }
            }
        }
    }
}

@Composable
private fun OfficeHint(message: String) {
    Text(message, Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(18.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun OfficeText(section: OfficeSection, slides: Boolean) {
    val title = if (slides) section.title.substringAfter(" · ", "") else ""
    val gridScroll = rememberScrollState()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (title.isNotBlank()) item {
            SelectionContainer { Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold) }
        }
        if (title.isBlank() && section.rows.isEmpty()) item { Text("本页没有可预览的文字。") }
        itemsIndexed(section.rows) { index, cells ->
            val first = cells.firstOrNull().orEmpty()
            if (cells.size > 1) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val cellWidth = maxOf(104.dp, maxWidth / cells.size)
                    Row(Modifier.horizontalScroll(gridScroll).background(MaterialTheme.colorScheme.surfaceContainerLow)) {
                        cells.forEach { cell ->
                            SelectionContainer {
                                Text(cell, Modifier.width(cellWidth).padding(9.dp), fontSize = 14.sp, lineHeight = 21.sp)
                            }
                        }
                    }
                }
            } else {
                val heading = !slides && index == 0 && first.length in 1..32
                SelectionContainer {
                    Text(first, Modifier.fillMaxWidth(), fontSize = if (heading) 21.sp else 16.sp,
                        lineHeight = if (heading) 30.sp else 26.sp,
                        fontWeight = if (heading) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
        }
    }
}

private fun columnName(index: Int): String {
    var number = index + 1
    var letters = ""
    while (number > 0) {
        number--
        letters = ('A' + number % 26) + letters
        number /= 26
    }
    return letters
}

@Composable
private fun OfficeTable(section: OfficeSection) {
    val rows = section.rows
    val colors = MaterialTheme.colorScheme
    val columns = remember(rows) { rows.maxOfOrNull { it.size }?.coerceAtLeast(1) ?: 1 }
    val scroll = rememberScrollState()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val rowHeader = if ((section.rowNumbers.lastOrNull() ?: 0) > 999) 72.dp else 42.dp
        val available = maxWidth - rowHeader
        val visible = (available / 104.dp).toInt().coerceIn(1, columns)
        val cellWidth = maxOf(104.dp, available / visible)
        val tableWidth = rowHeader + cellWidth * columns
        val overflow = visible < columns
        Column(Modifier.fillMaxSize()) {
            if (overflow) Text("左右滑动查看更多列", Modifier.padding(start = 14.dp, bottom = 6.dp),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            Box(Modifier.fillMaxSize().horizontalScroll(scroll).testTag("office-grid")) {
                Column(Modifier.width(tableWidth).fillMaxHeight()) {
                    Row(Modifier.fillMaxWidth().background(colors.surfaceContainer)) {
                        Spacer(Modifier.width(rowHeader))
                        repeat(columns) { i ->
                            Text(columnName(i), Modifier.width(cellWidth).padding(vertical = 6.dp),
                                textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium,
                                color = colors.onSurfaceVariant)
                        }
                    }
                    LazyColumn(Modifier.fillMaxSize()) {
                        itemsIndexed(rows) { i, cells ->
                            HorizontalDivider(color = colors.outlineVariant)
                            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                                Text((section.rowNumbers.getOrNull(i) ?: (i + 1)).toString(), Modifier.width(rowHeader).fillMaxHeight()
                                    .background(colors.surfaceContainerLow).padding(vertical = 10.dp),
                                    textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium,
                                    color = colors.onSurfaceVariant)
                                repeat(columns) { column ->
                                    Box(Modifier.width(cellWidth)) {
                                        VerticalDivider(color = colors.outlineVariant)
                                        SelectionContainer {
                                            Text(cells.getOrNull(column).orEmpty(), Modifier.fillMaxWidth().padding(9.dp),
                                                fontSize = 14.sp, lineHeight = 21.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
