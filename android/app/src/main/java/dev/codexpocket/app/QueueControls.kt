package dev.codexpocket.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONObject

private val queueLabels = linkedMapOf(
    "steer" to "引导当前任务", "edit" to "编辑消息",
    "side" to "在侧边聊天中打开", "remove" to "移出队列"
)
internal fun JSONObject.queueActions(): Set<String> {
    val actions = optJSONArray("queueActions") ?: return emptySet()
    return queueLabels.keys.filterTo(mutableSetOf()) { key ->
        (0 until actions.length()).any { actions.optString(it) == key }
    }
}

// Anchor the confirmation to the original version, even when the lazy row
// disappears or a refresh replaces the selected queue entry during editing.
internal data class QueuePrompt(val operation: String, val message: JSONObject? = null, val turn: String? = null)

@Composable internal fun QueueControls(model: PocketModel, message: JSONObject, activeId: String?, show: (QueuePrompt) -> Unit) {
    val actions = message.queueActions()
    if (actions.isEmpty() || message.optString("status") != "queued") return
    var menu by remember(message.optString("queueVersion")) { mutableStateOf(false) }
    Box {
        PocketAction("更多", "排队消息操作", enabled = model.canManageQueue(message)) { menu = true }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            actions.forEach { action ->
                val enabled = action != "steer" || SubmissionMode.STEER in model.submissionModes()
                DropdownMenuItem(enabled = enabled, text = {
                    Text(queueLabels.getValue(action), color = if (action == "remove") MaterialTheme.colorScheme.error else LocalContentColor.current)
                }, onClick = { menu = false; show(QueuePrompt(action, message, activeId)) })
            }
            HorizontalDivider()
            DropdownMenuItem(text = { Text(if (model.queueDisabled) "开启手机排队" else "关闭手机排队") },
                onClick = { menu = false; show(QueuePrompt("toggle")) })
        }
    }
}

@Composable internal fun QueueDialog(prompt: QueuePrompt, model: PocketModel, activeId: String?, close: () -> Unit, toggle: () -> Unit) {
    val action = prompt.operation
    val message = prompt.message
    val original = message?.optString("text").orEmpty()
    var text by remember(prompt) { mutableStateOf(original) }
    val valid = message == null || (model.canManageQueue(message, action) &&
        (action != "steer" || (prompt.turn == activeId && SubmissionMode.STEER in model.submissionModes())))
    val title = queueLabels[action] ?: if (model.queueDisabled) "开启手机排队" else "关闭手机排队"
    val confirm = when (action) {
        "edit" -> "保存修改"
        "remove" -> "确认移出"
        "steer" -> "确认引导"
        "side" -> "打开侧边聊天"
        else -> if (model.queueDisabled) "开启" else "关闭"
    }
    AlertDialog(onDismissRequest = close, title = { Text(title) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(when (action) {
                "edit" -> if ((message?.optInt("queueImageCount") ?: 0) > 0) "只修改文字，保留原图和排队顺序。" else "仅修改还在排队的内容，保留原来的顺序。"
                "remove" -> "仅移出这条排队消息，不会删除聊天记录或停止当前任务。"
                "steer" -> "先从队列取出这条消息，再交给当前任务。不会开始新一轮对话。"
                "side" -> "新建关联的侧边聊天，把消息复制为草稿，不会自动发送。原消息仍会排队。侧边聊天存在时无法删除主对话。"
                else -> if (model.queueDisabled) "这台手机在本对话中可以再次选择排队。已有队列和电脑设置不变。"
                    else "仅影响这台手机上的本对话，不改变已有队列和电脑设置。任务运行时只能引导当前任务；不支持引导时需等任务结束。"
            })
            if (action == "edit") {
                OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("排队内容") },
                    modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 6, isError = text.isBlank() || text.length > 4000)
                if (text.length > 4000) Text("最多可编辑 4000 个字符", color = MaterialTheme.colorScheme.error)
            } else if (original.isNotBlank()) SelectionContainer { Text(original) }
            if (!valid) Text("连接、队列或任务状态有变化，请保留需要的内容，刷新后再操作。", color = MaterialTheme.colorScheme.error)
        }
    }, confirmButton = {
        TextButton(enabled = valid && (action != "edit" || (text.isNotBlank() && text != original && text.length <= 4000)),
            onClick = {
                if (message == null) toggle() else model.manageQueue(message, action, prompt.turn, text)
                close()
            }) { Text(confirm) }
    }, dismissButton = { TextButton(onClick = close) { Text("取消") } })
}
