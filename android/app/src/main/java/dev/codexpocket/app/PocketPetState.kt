package dev.codexpocket.app

import org.json.JSONObject

internal enum class PetMood { SLEEP, WORK, BUSY, WAIT, DONE, ERROR, SYNC, OFFLINE }
internal const val PET_CELEBRATION_MS = 30_000L

// Only counts and timestamps leave the task reader. Never put a title, path, prompt or host in a window.
internal data class PetReport(
    val running: Int = 0,
    val waiting: Int = 0,
    val errors: Int = 0,
    val lastDone: Long = 0,
    val uncertain: Boolean = false,
    val offline: Boolean = false
) {
    fun mood(now: Long): PetMood = when {
        offline -> PetMood.OFFLINE
        waiting > 0 -> PetMood.WAIT
        running > 1 -> PetMood.BUSY
        running == 1 -> PetMood.WORK
        errors > 0 -> PetMood.ERROR
        uncertain -> PetMood.SYNC
        lastDone > 0 && now in lastDone until (lastDone + PET_CELEBRATION_MS) -> PetMood.DONE
        else -> PetMood.SLEEP
    }
    fun label(mood: PetMood): String = when (mood) {
        PetMood.SLEEP -> "休息中"
        PetMood.WORK -> "正在工作"
        PetMood.BUSY -> "$running 个任务进行中"
        PetMood.WAIT -> "$waiting 个等待处理"
        PetMood.DONE -> "任务完成啦"
        PetMood.ERROR -> "$errors 个任务出错"
        PetMood.SYNC -> "正在确认状态"
        PetMood.OFFLINE -> "电脑未连接"
    }
    val counts get() = listOfNotNull(
        if (running > 0) "$running 个运行中" else null,
        if (waiting > 0) "$waiting 个等待处理" else null,
        if (errors > 0) "$errors 个出错" else null
    ).joinToString(" · ")
}

private fun JSONObject.stopped() = (optJSONObject("status")?.optString("type") ?: optString("status"))
    .let { it == "cancelled" || it == "canceled" || it == "interrupted" || it == "stopped" }

// Preserve the connector's timestamp for sorting and the unread indicator. For a
// slightly fast desktop clock, start the pet's timer at the first local sighting.
// A later poll of the same turn must never extend the celebration.
internal fun observedCompletion(previous: JSONObject?, next: JSONObject, now: Long): JSONObject? {
    val record = completionRecord(previous, next, now) ?: return null
    val at = record.getLong("at")
    val prior = previous?.optJSONObject("pocketCompletion")
    if (prior != null && prior.has("petAt") && prior.optLong("at") == at &&
        prior.turnIdOrNull("turnId") == record.turnIdOrNull("turnId")) {
        record.put("petAt", prior.getLong("petAt"))
    } else if (at > now) {
        record.put("petAt", if (at - now <= 5_000L) now else 0L)
    }
    return record
}

internal fun JSONObject.petCompletionAt(now: Long): Long? {
    val at = recentCompletionAt(now) ?: return null
    if (stopped() || turnIdOrNull("lastTurnStatus")?.let { it != "completed" } == true) return null
    return optJSONObject("pocketCompletion")?.optLong("petAt",at)?.takeIf { it in 1..now }
}

internal fun petReport(threads: List<JSONObject>, availability: String, now: Long): PetReport {
    if (availability != "available" && availability != "partial") return PetReport(uncertain = true)
    var running = 0
    var waiting = 0
    var errors = 0
    var lastDone = 0L
    var unknown = availability != "available"
    for (thread in threads) {
        if (thread.optBoolean("archived") || thread.optString("managementStatus") == "pending") continue
        if (thread.optBoolean("runtimeInvalidated")) { unknown = true; continue }
        when (threadActivity(thread)) {
            ThreadActivity.RUNNING -> running++
            ThreadActivity.APPROVAL, ThreadActivity.INPUT, ThreadActivity.WAITING -> waiting++
            ThreadActivity.ERROR -> errors++
            ThreadActivity.UNKNOWN -> unknown = true
            ThreadActivity.IDLE -> {
                val at = thread.petCompletionAt(now) ?: continue
                lastDone = maxOf(at,lastDone)
            }
        }
    }
    return PetReport(running, waiting, errors, lastDone, unknown)
}

// Background lists can contain the same thread in pinnedThreads and threads.
// Retain only minimal state, scoped to this connection, to recognize a live completion.
internal class PetTaskReader {
    private var previous = emptyMap<String,JSONObject>()
    fun read(reply: JSONObject, now: Long): PetReport {
        if (reply.optJSONArray("threads") == null) return PetReport(uncertain = true)
        val availability = reply.optJSONObject("runtimeStatus")?.optString("availability","available") ?: "available"
        val live = linkedMapOf<String,JSONObject>()
        val listed = reply.optJSONArray("pinnedThreads").objects() + reply.optJSONArray("threads").objects()
        for (row in listed) {
            if (row.optString("kind","codex") != "codex" || row.optString("id").isBlank()) continue
            val key = threadIdentity(row)
            if (key in live) continue
            val state = JSONObject().put("status",threadActivity(row).wireStatus)
            for (field in listOf("archived","managementStatus","runtimeInvalidated","lastTurnStatus","lastTurnCompletedAt","lastTurnId","updatedAt")) {
                if (row.has(field)) state.put(field,row.opt(field))
            }
            if (row.stopped()) state.put("lastTurnStatus","interrupted")
            state.put("pocketCompletion",observedCompletion(previous[key],state,now))
            live[key] = state
        }
        previous = live
        return petReport(live.values.toList(),availability,now)
    }
}
