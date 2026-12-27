package dev.codexpocket.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

private enum class ExecutionState { RUNNING, WAITING, FAILED, COMPLETED, UNKNOWN }

private fun executionState(message: JSONObject): ExecutionState {
    val status = message.optString("status")
    val code = message.optString("exitCode").toIntOrNull()
    return when {
        status in listOf("inProgress", "running", "active") -> ExecutionState.RUNNING
        status in listOf("waitingForApproval", "waitingForUserInput") -> ExecutionState.WAITING
        status in listOf("failed", "error", "declined", "cancelled", "canceled") ||
            (code != null && code != 0) -> ExecutionState.FAILED
        status == "completed" || code == 0 -> ExecutionState.COMPLETED
        else -> ExecutionState.UNKNOWN
    }
}

@Composable
fun ExecutionGroupHeader(records: List<JSONObject>, expanded: Boolean, onToggle: () -> Unit) {
    val states = records.map(::executionState)
    val pictures = records.count { it.isImageTool() }
    val failed = states.count { it == ExecutionState.FAILED }
    val state = when {
        ExecutionState.WAITING in states -> ExecutionState.WAITING
        ExecutionState.RUNNING in states -> ExecutionState.RUNNING
        ExecutionState.UNKNOWN in states -> ExecutionState.UNKNOWN
        failed > 0 -> ExecutionState.FAILED
        else -> ExecutionState.COMPLETED
    }
    val status = when (state) {
        ExecutionState.WAITING -> "等待操作"
        ExecutionState.RUNNING -> "运行中"
        ExecutionState.COMPLETED -> "已完成"
        ExecutionState.FAILED -> "已结束"
        ExecutionState.UNKNOWN -> "查看记录"
    }
    val muted = PocketWorkspaceColors.muted
    Surface(
        onClick = onToggle, color = Color.Transparent, contentColor = muted, shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().semantics {
            contentDescription = if (expanded) "收起执行过程" else "展开执行过程"
            stateDescription = if (expanded) "已展开" else "已折叠"
        }
    ) {
        Row(Modifier.heightIn(min = 48.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(36.dp), contentAlignment = Alignment.Center) {
                if (expanded) PocketIcon("终端", Modifier.size(18.dp))
                else ExecutionNode(state)
            }
            Spacer(Modifier.width(4.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("执行过程 · ${records.size} 项", style = MaterialTheme.typography.labelLarge,
                    color = if (expanded) muted else PocketWorkspaceColors.ink, lineHeight = 20.sp)
                if (failed > 0) Text("$failed 条未成功记录", style = MaterialTheme.typography.bodySmall)
                if (!expanded && pictures > 0) Text("含 $pictures 条图片记录", style = MaterialTheme.typography.bodySmall)
            }
            Text(status, style = MaterialTheme.typography.labelMedium, color = when (state) {
                ExecutionState.RUNNING -> PocketWorkspaceColors.accent
                ExecutionState.WAITING -> PocketWorkspaceColors.waiting
                else -> muted
            })
            Spacer(Modifier.width(8.dp))
            PocketIcon(if (expanded) "上拉" else "下拉", Modifier.size(16.dp))
        }
    }
}

@Composable
private fun ExecutionNode(state: ExecutionState) {
    val tint = when (state) {
        ExecutionState.COMPLETED -> PocketWorkspaceColors.good
        ExecutionState.WAITING -> PocketWorkspaceColors.waiting
        ExecutionState.FAILED -> MaterialTheme.colorScheme.error
        ExecutionState.RUNNING -> PocketWorkspaceColors.accent
        ExecutionState.UNKNOWN -> PocketWorkspaceColors.muted
    }
    Box(
        Modifier.size(18.dp).background(tint.copy(alpha = .10f), CircleShape)
            .border(1.dp, tint.copy(alpha = .18f), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        CompositionLocalProvider(LocalContentColor provides tint) {
            when (state) {
                ExecutionState.COMPLETED -> PocketIcon("检查", Modifier.size(16.dp))
                ExecutionState.FAILED -> PocketIcon("关闭", Modifier.size(16.dp))
                ExecutionState.WAITING -> PocketIcon("时钟", Modifier.size(16.dp))
                ExecutionState.RUNNING -> CircularProgressIndicator(Modifier.size(14.dp), color = tint, strokeWidth = 1.7.dp)
                ExecutionState.UNKNOWN -> Box(Modifier.size(5.dp).background(tint, CircleShape))
            }
        }
    }
}

private fun durationLabel(ms: Long): String? = when {
    ms < 0 -> null
    ms < 1000 -> "不到 1 秒"
    ms < 60000 -> "${ms / 1000} 秒"
    else -> "${ms / 60000} 分 ${ms / 1000 % 60} 秒"
}

// A clipped preview must never be counted as a complete patch.
private fun executionFiles(message: JSONObject): List<PatchFile> {
    val type = message.optString("type")
    if (type != "fileChange" && type != "turnDiff") return emptyList()
    if (message.optBoolean("sourceTruncated") || !message.optBoolean("textComplete", true)) return emptyList()
    return patchFiles(message.optString("text"), fileChange = type == "fileChange")
}

@Composable
internal fun ExecutionTimelineStep(
    message: JSONObject, first: Boolean, last: Boolean, onDetail: (String) -> Unit,
    onRelated: (JSONObject) -> Unit, onInteraction: () -> Unit, images: @Composable () -> Unit
) {
    var expanded by rememberSaveable(message.optString("turnId"), message.optString("id")) { mutableStateOf(false) }
    val state = executionState(message)
    val command = message.optString("command").takeIf { it.isNotBlank() && it != "null" }
    val tool = message.optString("tool").takeIf { it.isNotBlank() && it != "null" }
    val picture = message.isImageTool()
    val files = remember(message) { executionFiles(message) }
    val title = message.optString("title").ifBlank {
        if (message.optString("role") == "summary") "思考摘要" else "工具调用"
    }
    val heading = when {
        command != null -> "$title · ${command.lineSequence().first().take(100)}"
        files.isNotEmpty() -> "$title · ${files.size} 个文件"
        else -> title
    }
    val outcome = when {
        state == ExecutionState.RUNNING -> "正在执行…"
        state == ExecutionState.WAITING -> if (message.optString("status") == "waitingForApproval") "等待审批" else "等待输入"
        message.optString("status") == "declined" -> "已拒绝"
        message.optString("status") in listOf("cancelled", "canceled") -> "已取消"
        state == ExecutionState.FAILED && !message.isNull("exitCode") && message.optInt("exitCode") != 0 ->
            "命令返回非零 · 退出码 ${message.optInt("exitCode")}"
        state == ExecutionState.FAILED -> "工具返回错误"
        picture -> if (expanded) "收起图片" else "展开查看图片"
        state == ExecutionState.COMPLETED && files.isNotEmpty() -> files.take(2)
            .joinToString("、") { it.path.substringAfterLast('/').substringAfterLast('\\') }
        state == ExecutionState.COMPLETED && !expanded && message.optBoolean("hasDetail") -> "已完成，点按查看输出"
        state == ExecutionState.COMPLETED -> "已完成"
        expanded -> "点击收起记录"
        else -> "点击查看记录"
    }
    val muted = PocketWorkspaceColors.muted
    val connector = PocketWorkspaceColors.accent.copy(alpha = .24f)
    val nodeY = 8.dp + with(LocalDensity.current) { 11.sp.toDp().coerceAtLeast(9.dp) }
    // Each lazy row owns its side of the connector, including any open output.
    Column(Modifier.fillMaxWidth().drawBehind {
        val x = if (layoutDirection == LayoutDirection.Ltr) 18.dp.toPx() else size.width - 18.dp.toPx()
        if (!first) drawLine(connector, Offset(x, 0f), Offset(x, (nodeY - 11.dp).toPx()), 1.5.dp.toPx())
        if (!last) drawLine(connector, Offset(x, (nodeY + 11.dp).toPx()), Offset(x, size.height), 1.5.dp.toPx())
    }) {
        Row(
            Modifier.fillMaxWidth().clickable(
                role = Role.Button, onClickLabel = if (expanded) "收起执行记录" else "展开执行记录"
            ) { onInteraction(); expanded = !expanded }
                .semantics { stateDescription = if (expanded) "已展开" else "已折叠" }
                .heightIn(min = 66.dp).padding(top = 8.dp, bottom = 12.dp)
        ) {
            Box(Modifier.width(36.dp).padding(top = nodeY - 8.dp - 9.dp), contentAlignment = Alignment.Center) {
                ExecutionNode(state)
            }
            Spacer(Modifier.width(4.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(Modifier.fillMaxWidth()) {
                    Text(heading, Modifier.weight(1f), fontSize = 15.sp, lineHeight = 22.sp,
                        fontWeight = FontWeight.SemiBold, color = PocketWorkspaceColors.ink,
                        maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
                    ExecutionMetric(files, durationLabel(message.optLong("durationMs", -1)))
                    Spacer(Modifier.width(8.dp))
                    CompositionLocalProvider(LocalContentColor provides muted) {
                        PocketIcon(if (expanded) "下拉" else "展开",
                            Modifier.padding(top = nodeY - 8.dp - 8.dp).size(16.dp))
                    }
                }
                Text(if (tool != null) "$tool · $outcome" else outcome, fontSize = 13.sp, lineHeight = 20.sp,
                    maxLines = if (files.isEmpty()) 2 else 1, overflow = TextOverflow.Ellipsis,
                    color = when (state) {
                        ExecutionState.FAILED -> MaterialTheme.colorScheme.error
                        ExecutionState.WAITING -> PocketWorkspaceColors.waiting
                        ExecutionState.RUNNING -> PocketWorkspaceColors.accent
                        else -> muted
                    })
            }
        }
        if (expanded) ExecutionDetails(message, command, files, onDetail, onRelated, images)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExecutionMetric(files: List<PatchFile>, duration: String?) {
    val added = files.sumOf { it.added }
    val removed = files.sumOf { it.removed }
    if (added + removed == 0 && duration == null) return
    val style = MaterialTheme.typography.labelMedium.copy(lineHeight = 22.sp)
    FlowRow(Modifier.padding(start = 8.dp).widthIn(max = 116.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (added + removed > 0) {
            Text("+$added", style = style, color = PocketWorkspaceColors.good, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { contentDescription = "新增 $added 行" })
            Text("−$removed", style = style, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { contentDescription = "移除 $removed 行" })
        } else if (duration != null) {
            Text(duration, style = style, color = PocketWorkspaceColors.muted)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExecutionDetails(
    message: JSONObject, command: String?, files: List<PatchFile>,
    onDetail: (String) -> Unit, onRelated: (JSONObject) -> Unit, images: @Composable () -> Unit
) {
    val muted = PocketWorkspaceColors.muted
    val text = message.optString("text")
    val partial = message.optBoolean("sourceTruncated") || !message.optBoolean("textComplete", true)
    val picture = message.isImageTool()
    Column(
        Modifier.fillMaxWidth().padding(start = 40.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (message.optBoolean("sourceTruncated")) Text("桌面接口已截断这段输出",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        else if (partial) Text("手机仅加载了部分内容", style = MaterialTheme.typography.bodySmall, color = muted)
        if (picture) images()
        else {
            if (files.size > 1) files.forEach { file ->
                Row(Modifier.fillMaxWidth()) {
                    Text(file.path, Modifier.weight(1f), color = muted, style = MaterialTheme.typography.labelMedium)
                    ExecutionMetric(listOf(file), null)
                }
            }
            val output = (command?.let { "> $it\n\n" } ?: "") + text
            if (output.isNotBlank()) {
                SelectionContainer {
                    Text(output, Modifier.fillMaxWidth().background(PocketWorkspaceColors.control, RoundedCornerShape(12.dp))
                        .padding(12.dp), fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 20.sp,
                        maxLines = 18, overflow = TextOverflow.Ellipsis, color = PocketWorkspaceColors.ink)
                }
            }
        }
        FlowRow(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                onClick = { onDetail(if (message.optBoolean("hasDetail")) "detail" else "text") },
                modifier = Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 4.dp)
            ) { Text("查看完整详情", style = MaterialTheme.typography.labelMedium) }
            if (!message.isNull("exitCode")) Text("退出 ${message.optInt("exitCode")}",
                style = MaterialTheme.typography.bodySmall, color = muted)
            if (!picture && text.isNotBlank()) ChatCopyAction("复制执行输出", text, partial)
        }
        message.optJSONArray("relatedThreads").objects().forEach { agent ->
            TextButton(onClick = { onRelated(agent) }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("查看 ${agent.label()} 对话", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
