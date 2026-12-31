package dev.codexpocket.app

import org.json.JSONArray
import org.json.JSONObject

internal const val SETTINGS_ACTION = "thread.settings.update"
internal const val FORK_SETTINGS_ACTION = "thread.settings.fork"

internal fun PocketModel.supportedEfforts(modelId: String?) =
    models.find { it.optString("id") == modelId }?.optJSONArray("reasoningEfforts")
        ?.let { values -> (0 until values.length()).map { values.getString(it) } }.orEmpty()

// One outstanding write per conversation. Only the original request, never a
// callback or a draft, survives backgrounding, process death and upgrades.
internal data class ThreadSettingsState(
    val request: JSONObject,
    val phase: Phase,
    val issue: String? = null,
    val canContinueInNewChat: Boolean = false,
) {
    enum class Phase { SAVING, CHECKING, SAVED, FAILED }
    val id: String get() = request.getString("id")
    val args: JSONObject get() = request.getJSONObject("args")
    val active get() = phase == Phase.SAVING || phase == Phase.CHECKING
    val key get() = args.optString("hostId", "local") + ":" + args.getString("threadId")

    fun verified(result: JSONObject): Boolean {
        if (result.opt("verified") != true || result.opt("applied") == false) return false
        if (result.has("threadId") && result.optString("threadId") != args.getString("threadId")) return false
        if (result.has("hostId") && result.optString("hostId") != args.optString("hostId", "local")) return false
        // Older connectors sometimes return just the verified flag.
        if (!result.has("settings")) return true
        val settings = result.optJSONObject("settings") ?: return false
        return fields.all { !args.has(it) || settings.opt(it) == args.opt(it) }
    }

    companion object {
        private val fields = listOf("model", "reasoningEffort", "permissionMode")
        fun restore(cache: JSONObject): Map<String,ThreadSettingsState> {
            val records = cache.optJSONArray("settingsReceipts").objects() + listOfNotNull(cache.optJSONObject("pending"))
            return records.mapNotNull { op ->
                val args = op.optJSONObject("args") ?: return@mapNotNull null
                if (op.optString("action") != SETTINGS_ACTION || op.turnIdOrNull("id") == null ||
                    args.turnIdOrNull("threadId") == null || fields.none(args::has)) return@mapNotNull null
                ThreadSettingsState(op, Phase.CHECKING)
            }.associateBy { it.key }
        }
        fun pendingOther(cache: JSONObject) = cache.optJSONObject("pending")?.takeUnless { it.optString("action") == SETTINGS_ACTION }
        fun persisted(values: Collection<ThreadSettingsState>) = JSONArray(values.filter { it.active }.map { it.request })
    }
}

internal fun settingsFailure(reason: String?): String = when {
    reason == "电脑正在使用这条对话，暂时无法同步设置。请等对话恢复后再保存。" -> reason
    reason == "暂时无法读取电脑上的当前设置，请刷新对话后重试。" -> reason
    reason?.startsWith("电脑尚未收到这次设置") == true || reason?.startsWith("电脑上的 Codex 正在自动连接") == true ->
        "电脑暂未接收设置，请等连接恢复后再保存。"
    reason?.contains("思考强度") == true || reason?.contains("reasoning effort", ignoreCase = true) == true ||
        reason?.contains("推理强度") == true -> "当前模型不支持该推理强度，请重新选择。"
    reason == "模型不可用" || reason?.contains("不支持这个模型") == true || reason?.contains("model is not available", ignoreCase = true) == true ->
        "电脑上的可用模型已变化，请重新选择。"
    reason?.contains("concurrent", ignoreCase = true) == true || reason?.contains("设置已变化") == true ->
        "电脑端设置已变化，请核对后重新选择。"
    reason?.contains("权限") == true -> "电脑无法应用所选权限，请核对当前权限。"
    else -> "设置未保存，请检查电脑连接和可用选项后重试。"
}
