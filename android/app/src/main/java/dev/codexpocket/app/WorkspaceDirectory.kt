package dev.codexpocket.app

// These are paths on the computer, not paths on Android. Never resolve them on
// the phone or use their display names as project identities.
internal data class WorkspaceDirectory(val path: String, val key: String, val leaf: String, val parent: String?) {
    val hint get() = if (parent == null) leaf else "$parent / $leaf"
}

private val drivePath = Regex("^[A-Za-z]:/")
private val generatedFolder = Regex("(?i)(?:pocket-)?[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}")
private val datedChat = Regex("(?i)(?:^|/)Documents/Codex/\\d{4}-\\d{2}-\\d{2}(?:/.*)?$")

internal fun workspaceDirectory(raw: String?): WorkspaceDirectory? {
    val path = raw?.trim()?.takeIf { it.isNotEmpty() && it.none(Char::isISOControl) } ?: return null
    val normalized = path.replace('\\', '/').removePrefix("//?/").trimEnd('/')
    val windows = drivePath.containsMatchIn(normalized) || normalized.startsWith("//")
    if (!windows && !normalized.startsWith('/') || datedChat.containsMatchIn(normalized)) return null
    val parts = normalized.split('/').filter { it.isNotEmpty() }
    if (parts.any { it == "." || it == ".." }) return null
    // Don't show drives, network hosts, account names or worktree IDs in the list.
    val start = when {
        normalized.startsWith("//") -> 1
        drivePath.containsMatchIn(normalized) -> 1
        else -> 0
    }
    val home = parts.indexOfLast { it.equals("users", true) || it.equals("home", true) }
    val worktree = parts.indexOfLast { it == "worktrees" && ".codex" in parts }
    val visible = parts.drop(maxOf(start, if (home >= 0) home + 2 else 0, if (worktree >= 0) worktree + 2 else 0))
    val leaf = visible.lastOrNull() ?: return null
    if (generatedFolder.matches(leaf) || leaf.equals("null", true)) return null
    val parent = visible.getOrNull(visible.lastIndex - 1)?.takeUnless {
        generatedFolder.matches(it) || it.lowercase() in setOf("documents", "desktop", "workspace", "projects")
    }
    return WorkspaceDirectory(path, if (windows) normalized.lowercase() else normalized, leaf, parent)
}
