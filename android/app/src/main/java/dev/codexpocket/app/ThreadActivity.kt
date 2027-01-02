package dev.codexpocket.app

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

internal enum class ThreadActivity(val label: String, val wireStatus: String) {
    RUNNING("运行中", "active"),
    APPROVAL("等待审批", "waitingForApproval"),
    INPUT("等待回答", "waitingForUserInput"),
    WAITING("等待操作", "waiting"),
    ERROR("出错", "systemError"),
    IDLE("可继续", "idle"),
    UNKNOWN("状态未知", "unknown");

    val needsUserAction get() = this == APPROVAL || this == INPUT
    val waiting get() = needsUserAction || this == WAITING
    val inFlight get() = this == RUNNING || waiting
    val actionable get() = inFlight || this == ERROR
}

internal fun activityForStatus(status: String): ThreadActivity = when (status) {
    "running", "inProgress", "active", "working" -> ThreadActivity.RUNNING
    "waitingForApproval", "awaitingApproval", "waitingOnApproval" -> ThreadActivity.APPROVAL
    "waitingForUserInput", "awaitingUserInput", "waitingOnUserInput", "waitingForInput" -> ThreadActivity.INPUT
    "needs_attention", "waiting" -> ThreadActivity.WAITING
    "error", "failed", "systemError" -> ThreadActivity.ERROR
    "idle", "completed", "interrupted", "stopped", "cancelled" -> ThreadActivity.IDLE
    else -> ThreadActivity.UNKNOWN
}

internal fun isApprovalRequest(request: JSONObject) = request.optString("method").contains("requestApproval", true)

internal fun pendingThreadRequests(requests: JSONArray?): List<JSONObject> = requests.objects().filter {
    !it.optBoolean("completed") && it.optString("status") !in listOf("completed", "cancelled", "canceled", "resolved")
}

// Runtime flags and open requests can distinguish approval/input from an active
// turn. An explicit idle status wins over stale turn-history inProgress flags.
internal fun threadActivity(thread: JSONObject, requests: JSONArray? = null): ThreadActivity {
    val pending = pendingThreadRequests(requests)
    if (pending.any(::isApprovalRequest)) return ThreadActivity.APPROVAL
    if (pending.isNotEmpty()) return ThreadActivity.INPUT
    val raw = thread.optJSONObject("status") ?: thread.optJSONObject("threadRuntimeStatus")
    val activity = activityForStatus(raw?.optString("type") ?: thread.optString("status"))
    val flags = (raw?.optJSONArray("activeFlags") ?: thread.optJSONArray("activeFlags"))?.let { values ->
        (0 until values.length()).map { values.optJSONObject(it)?.optString("type") ?: values.optString(it) }
    }.orEmpty()
    if (activity == ThreadActivity.RUNNING || activity == ThreadActivity.UNKNOWN) {
        flags.map(::activityForStatus).firstOrNull { it.waiting }?.let { return it }
    }
    if (activity != ThreadActivity.UNKNOWN) return activity
    if (thread.optString("activeTurnId").let { it.isNotBlank() && it != "null" }) return ThreadActivity.RUNNING
    return activityForStatus(thread.optString("lastTurnStatus"))
}

internal fun threadIdentity(thread: JSONObject) = normalizeLocalThreadHost(thread).optString("hostId", "local") + ":" + thread.optString("id")

internal fun JSONObject.turnIdOrNull(field: String) = optString(field).takeIf { it.isNotBlank() && it != "null" }

internal const val COMPLETION_WINDOW_MS = 24 * 60 * 60 * 1000L

internal fun threadTimestamp(raw: String): Long? {
    val number = raw.toLongOrNull()
    if (number != null) return if (number in 1 until 100_000_000_000L) number * 1000 else number
    return runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()
}

// Local evidence lives in the encrypted, per-computer thread list, independently
// of the unread dot. Only an observed end or an explicit success can create it.
internal fun completionRecord(previous: JSONObject?, next: JSONObject, now: Long): JSONObject? {
    if (next.optBoolean("archived") || next.optBoolean("runtimeInvalidated")) return null
    val turn = next.turnIdOrNull("lastTurnId")
    val prior = previous?.optJSONObject("pocketCompletion")?.takeIf {
        turn == null || it.turnIdOrNull("turnId") == null || it.turnIdOrNull("turnId") == turn
    }
    val activity = threadActivity(next)
    if (activity == ThreadActivity.UNKNOWN) return prior
    if (activity != ThreadActivity.IDLE) return null
    val outcome = next.turnIdOrNull("lastTurnStatus")
    if (outcome != null && outcome != "completed") return null

    // Legacy idle-only updates must not move an old result to the top on every
    // poll, rename or visit. Prefer the real end time even when it has expired.
    val at = when {
        outcome == "completed" && next.optLong("lastTurnCompletedAt") > 0 -> next.optLong("lastTurnCompletedAt")
        prior != null -> prior.getLong("at")
        previous != null && threadActivity(previous).inFlight -> now
        outcome == "completed" -> threadTimestamp(next.optString("updatedAt")) ?: return null
        else -> return null
    }
    if (at <= 0 || at > now + 5 * 60_000L) return null
    return JSONObject().put("at", at).put("turnId", turn ?: prior?.turnIdOrNull("turnId"))
}

internal fun JSONObject.recentCompletionAt(now: Long): Long? {
    val at = optJSONObject("pocketCompletion")?.optLong("at") ?: return null
    return at.takeIf { it > now - COMPLETION_WINDOW_MS && !optBoolean("archived") &&
        optString("managementStatus") != "pending" && threadActivity(this) == ThreadActivity.IDLE }
}

// Displaying an interruption is independent of permission to submit a continuation.
internal enum class TaskPause(val label: String) {
    EXIT("已中断"), UNCERTAIN("可能中断"), STOPPED("已停止"), CANCELLED("已取消");

    val interrupted get() = this == EXIT || this == UNCERTAIN
}

internal fun taskPause(thread: JSONObject, requests: JSONArray? = null): TaskPause? {
    if (thread.optBoolean("archived") || thread.optBoolean("runtimeInvalidated") ||
        thread.turnIdOrNull("lastTurnId") == null || thread.turnIdOrNull("activeTurnId") != null ||
        threadActivity(thread, requests) != ThreadActivity.IDLE) return null
    return when (thread.optString("lastTurnStatus")) {
        "interrupted" -> when (thread.optString("interruptionReason")) {
            "desktopExit" -> TaskPause.EXIT
            "writerMissing" -> TaskPause.UNCERTAIN
            else -> TaskPause.STOPPED
        }
        "cancelled" -> TaskPause.CANCELLED
        "stopped" -> TaskPause.STOPPED
        else -> null
    }
}

internal fun stoppedTurnId(snapshot: JSONObject?): String? {
    val thread = snapshot?.optJSONObject("thread") ?: return null
    val pause = taskPause(thread, snapshot.optJSONArray("requests")) ?: return null
    if (pause == TaskPause.UNCERTAIN) return null
    val id = thread.turnIdOrNull("lastTurnId") ?: return null
    // A list event can update the thread inside an old live snapshot. It cannot
    // confirm the current writer or queue by itself. Keep legacy live support.
    val confirmed = snapshot.optJSONObject("stoppedTurn")?.optString("id")
    return id.takeIf { if (confirmed != null) confirmed == id else !pause.interrupted && snapshot.optBoolean("live", true) }
}
