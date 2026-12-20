package dev.codexpocket.app

import org.json.JSONObject

internal fun JSONObject.isChatSend() = optString("action") in setOf("message.send", "message.submit")

internal fun JSONObject.targetsThread(thread: JSONObject): Boolean {
    val args = optJSONObject("args") ?: return false
    return args.optString("threadId") == thread.optString("id") && args.optString("hostId", "local") == thread.optString("hostId", "local")
}

internal enum class SubmissionMode(val wire: String, val label: String) {
    STEER("steer", "立即补充"), QUEUE("queue", "排队发送")
}

internal data class SendReceipt(val id: String, val serverId: String?, val queued: Boolean, val rejected: Boolean) {
    val statusUntil = android.os.SystemClock.elapsedRealtime() + 5_000L
    fun matches(message: JSONObject): Boolean {
        if (rejected || message.optString("role") != "user") return false
        val client = message.turnIdOrNull("clientUserMessageId")
        if (client != null) return client == id
        return serverId != null && message.optString("id") == serverId && (message.optString("type") == "queuedUserMessage") == queued
    }
}

internal fun JSONObject.sendPreview() = optJSONObject("args")?.optString("text").orEmpty().trim().take(72).replace('\n', ' ').ifBlank { "附件消息" }

// Use only public, typed activity. Never promote tool arguments, output or reasoning to the workspace.
internal fun turnProgress(messages: List<JSONObject>, turnId: String?): String? {
    if (turnId == null) return null
    var steps = 0
    var latest: String? = null
    for (message in messages) {
        if (message.optString("turnId") != turnId) continue
        val action = when (message.optString("type")) {
            "commandExecution" -> "执行命令"
            "fileChange" -> "修改文件"
            "webSearch" -> "搜索网页"
            "mcpToolCall", "dynamicToolCall", "functionCall" -> "调用工具"
            "imageGeneration" -> "生成图片"
            "agentMessage" -> { if (message.optString("text").isNotBlank()) latest = "已更新回复"; continue }
            else -> continue
        }
        steps++
        latest = when (message.optString("status")) {
            "inProgress", "running", "active" -> "正在$action"
            "completed", "success" -> "$action · 已完成"
            "failed", "error" -> "$action · 失败"
            else -> action
        }
    }
    return latest?.let { if (steps > 1) "$it · 已记录 $steps 步" else it }
}
