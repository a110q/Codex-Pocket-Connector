package dev.codexpocket.app

import org.json.JSONObject

internal enum class SourceKind { PROJECT, DIRECTORY, UNKNOWN_PROJECT, INDEPENDENT }
internal data class SourceKey(val host: String, val kind: SourceKind, val id: String = "")
internal data class ThreadSource(
    val key: SourceKey,
    val label: String,
    val path: String? = null,
    val project: JSONObject? = null,
) {
    val icon get() = if (key.kind == SourceKind.INDEPENDENT) "会话" else "文件夹"
    fun matches(thread: JSONObject, query: String): Boolean {
        val term = query.trim()
        return term.isEmpty() || thread.label().contains(term, true) || label.contains(term, true)
    }
}

// Resolve against this computer's current catalogue. The fallback is a display
// hint only: a cwd may be shared by different projects or an independent chat.
internal class WorkspaceSources(private val projects: List<JSONObject>) {
    private val byName = projects.groupBy { it.label().lowercase() }
    private val projectSources = projects.associateWith { project ->
        val name = project.label()
        val path = workspaceDirectory(project.optString("path"))
            ?: workspaceDirectory(project.optJSONArray("rootPaths")?.optString(0))
        val siblings = byName.getValue(name.lowercase())
        val suffix = if (siblings.size == 1 || path == null) null else {
            if (path.leaf.equals(name, true)) path.parent else path.hint
        }
        val key = SourceKey(normalizeLocalProjectHost(project).optString("hostId", "local"),
            SourceKind.PROJECT, project.optString("projectId"))
        ThreadSource(key, if (suffix == null) name else "$name · $suffix", path?.path, project)
    }

    fun project(project: JSONObject) = projectSources.getValue(project)

    fun resolve(thread: JSONObject, snapshot: JSONObject? = null): ThreadSource {
        projects.firstOrNull { threadBelongsToProject(thread, it) }?.let { return project(it) }
        val host = normalizeLocalThreadHost(thread).optString("hostId", "local")
        val directory = workspaceDirectory(thread.optString("cwd")) ?: snapshot
            ?.takeIf { threadIdentity(it) == threadIdentity(thread) }
            ?.let { workspaceDirectory(it.optString("cwd")) }
        return when {
            directory != null -> ThreadSource(SourceKey(host, SourceKind.DIRECTORY, directory.key),
                "目录 · ${directory.hint}", directory.path)
            !thread.isNull("projectId") && thread.optString("projectId").isNotBlank() ->
                ThreadSource(SourceKey(host, SourceKind.UNKNOWN_PROJECT), "项目名未知")
            else -> ThreadSource(SourceKey(host, SourceKind.INDEPENDENT), "独立对话")
        }
    }
}
