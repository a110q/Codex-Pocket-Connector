package dev.codexpocket.app

import android.net.Uri
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.SpannedString
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.noties.markwon.Markwon
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.node.Image
import org.commonmark.node.Link
import org.commonmark.node.Node
import org.commonmark.node.Text as MarkdownLiteral
import java.util.UUID

// Keep incomplete directives inert while a reply streams. Matching is line-local.
internal val fileCitationSyntax = Regex("""(?<![:\\])::?codex-file-citation\{[^{}\r\n\x60]*(?:\}|(?=[\r\n\x60]|\z))""")
private val citationAttribute = Regex("""([A-Za-z_][A-Za-z0-9_-]*)[ \t]*=[ \t]*(?:"([^"]*)"|'([^']*)')""")
private val driveRoot = Regex("^[A-Za-z]:/")

internal fun fileCitationPath(markup: String): String? {
    if (!markup.endsWith('}') || !fileCitationSyntax.matches(markup)) return null
    val body = markup.substringAfter('{').dropLast(1).trim(' ', '\t')
    val attributes = mutableMapOf<String, String>()
    var offset = 0
    while (offset < body.length) {
        val match = citationAttribute.matchAt(body, offset) ?: return null
        val key = match.groupValues[1]
        if (attributes.put(key, match.groups[2]?.value ?: match.groupValues[3]) != null) return null
        offset = match.range.last + 1
        if (offset < body.length && body[offset] != ' ' && body[offset] != '\t') return null
        while (offset < body.length && (body[offset] == ' ' || body[offset] == '\t')) offset++
    }
    if (attributes["purpose"] != "output") return null
    val raw = attributes["path"] ?: return null
    if (raw.length !in 1..4096 || raw != raw.trim() || raw.startsWith('\\') || raw.any { it.isISOControl() }) return null
    val path = raw.replace("\\\\", "/").replace('\\', '/')
    if (':' in path.replaceFirst(driveRoot, "") || "//" in path || ".." in path.split('/')) return null
    if (path.substringAfterLast('/').let { it.isBlank() || it == "." }) return null
    return path
}

// Protect literal paths from Markdown escapes, emphasis and URL auto-linking.
// Only tokens in actual prose are eligible. Reparse literal occurrences in code,
// existing links, images or tables before rendering, keeping their source intact.
internal class FileCitationMarkup(source: String) {
    private val prefix = "\uE000" + UUID.randomUUID() + ":"
    private val token = Regex(prefix + """(\d+)\uE001""")
    private val originals = mutableListOf<String>()
    private val masked = fileCitationSyntax.replace(source) { match ->
        originals.add(match.value)
        prefix + originals.lastIndex + "\uE001"
    }

    fun parse(markwon: Markwon): Node {
        val document = markwon.parse(masked)
        if (originals.isEmpty()) return document
        val eligible = mutableSetOf<Int>()
        fun inspect(node: Node) {
            if (node is Link || node is Image || node is TableBlock) return
            if (node is MarkdownLiteral) {
                // An unmatched opening backtick can still close in the next update.
                token.findAll(node.literal.substringBefore('\u0060')).forEach { eligible.add(it.groupValues[1].toInt()) }
            }
            var child = node.firstChild
            while (child != null) {
                inspect(child)
                child = child.next
            }
        }
        inspect(document)
        if (eligible.size == originals.size) return document
        return markwon.parse(token.replace(masked) {
            val index = it.groupValues[1].toInt()
            if (index in eligible) it.value else originals[index]
        })
    }

    fun appendParts(content: Spanned, parts: MutableList<MarkdownPart>) {
        if (prefix !in content) {
            parts.add(MarkdownPart.Prose(content))
            return
        }
        var start = 0
        var prose = SpannableStringBuilder()
        fun flush(end: Int) {
            prose.append(content, start, end)
            val body = prose.trim('\n', '\r')
            if (body.isNotBlank()) parts.add(MarkdownPart.Prose(SpannedString(body)))
            prose = SpannableStringBuilder()
        }
        for (match in token.findAll(content)) {
            val original = originals[match.groupValues[1].toInt()]
            val path = fileCitationPath(original)
            val link = path?.let { Uri.encode(it, "/:") }
            if (path != null && link != null && link.length <= 8192) {
                flush(match.range.first)
                parts.add(MarkdownPart.Citation(path.substringAfterLast('/'), link))
            } else {
                prose.append(content, start, match.range.first).append(original)
            }
            start = match.range.last + 1
        }
        flush(content.length)
    }
}

@Composable
internal fun FileCitationRow(file: MarkdownPart.Citation, ordinal: Int, onLink: (String) -> Unit) {
    val accent = PocketWorkspaceColors.accent
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(PocketWorkspaceColors.softBlue)
            .clickable(role = Role.Button) { onLink(file.link) }
            .testTag("file-citation-$ordinal").semantics { contentDescription = "预览文件 " + file.name }
            .heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        CompositionLocalProvider(LocalContentColor provides accent) {
            PocketIcon("文件", Modifier.size(23.dp))
            Text(file.name, Modifier.weight(1f), color = accent, fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
            PocketIcon("展开", Modifier.size(18.dp))
        }
    }
}
