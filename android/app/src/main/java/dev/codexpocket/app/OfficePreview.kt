package dev.codexpocket.app

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.File
import java.io.StringReader
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalTime
import java.util.zip.CRC32
import java.util.zip.ZipFile
import kotlin.math.roundToInt

internal data class OfficePreview(val sections: List<OfficeSection>, val truncated: Boolean)
internal data class OfficeSection(val title: String, val rows: List<List<String>>, val rowNumbers: List<Int> = emptyList())

// These are preview budgets, independent of transfer limits. Never size a list
// from a ZIP header, a shared-string count, a sheet dimension or a row number.
private const val MAX_ARCHIVE_BYTES = 50L * 1024 * 1024
private const val MAX_ENTRIES = 4096
private const val MAX_PART_BYTES = 1536 * 1024
private const val MAX_XML_BYTES = 6 * 1024 * 1024
private const val MAX_SECTIONS = 32
private const val MAX_ROWS = 500
private const val MAX_COLUMNS = 40
private const val MAX_CELLS = 6000
private const val MAX_TEXT = 120000
private const val MAX_CELL_LENGTH = 4096
private const val MAX_SHARED_STRINGS = 8192
private const val MAX_SHARED_TEXT = 256 * 1024
private const val MAX_TITLE = 128
private const val INVALID_DOCUMENT = "无法读取办公文档，请检查文件格式、是否加密或内容是否损坏。"

private class PreviewLimit : RuntimeException()
private fun invalidDocument(): Nothing = throw IllegalArgumentException(INVALID_DOCUMENT)

internal fun readOfficePreview(file: File, extension: String): OfficePreview {
    require(extension in setOf("docx", "xlsx", "pptx")) { "暂不支持预览此办公文件格式。" }
    require(file.isFile && file.length() > 0) { "文件为空或不可用，无法预览。" }
    if (file.length() > MAX_ARCHIVE_BYTES) return OfficePreview(emptyList(), true)
    return try {
        ZipFile(file).use { OfficeReader(it).read(extension) }
    } catch (_: Exception) {
        invalidDocument()
    }
}

private fun XmlPullParser.attr(key: String): String? {
    for (i in 0 until attributeCount) if (getAttributeName(i) == key) return getAttributeValue(i)
    return null
}

// A presentation's sldId has both a numeric id and a separate r:id.
private fun XmlPullParser.relationId(): String? {
    for (i in 0 until attributeCount) {
        if (getAttributeName(i) == "id" && !getAttributePrefix(i).isNullOrEmpty()) return getAttributeValue(i)
    }
    return null
}

private class OfficeReader(private val zip: ZipFile) {
    private val sections = mutableListOf<OfficeSection>()
    private var truncated = false
    private val bytes = ByteArray(MAX_PART_BYTES)
    private var bytesLeft = MAX_XML_BYTES
    private var eventsLeft = 180000
    private var rowsLeft = MAX_ROWS
    private var cellsLeft = MAX_CELLS
    private var textLeft = MAX_TEXT

    fun read(extension: String): OfficePreview {
        try {
            if (zip.size() > MAX_ENTRIES) throw PreviewLimit()
            val names = HashSet<String>()
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                if (!names.add(entries.nextElement().name)) invalidDocument()
            }
            when (extension) {
                "docx" -> paragraphs("word/document.xml", null)
                "xlsx" -> sheets()
                "pptx" -> slides()
            }
        } catch (_: PreviewLimit) {
            truncated = true
        }
        return OfficePreview(sections, truncated)
    }

    private fun section(title: String, rowNumbers: List<Int> = emptyList()): MutableList<List<String>> {
        if (sections.size >= MAX_SECTIONS) throw PreviewLimit()
        if (title.length > MAX_TITLE) truncated = true
        val rows = mutableListOf<List<String>>()
        sections.add(OfficeSection(title.take(MAX_TITLE), rows, rowNumbers))
        return rows
    }

    private fun row(rows: MutableList<List<String>>, cells: List<String>) {
        if (rowsLeft <= 0 || cellsLeft <= 0 || textLeft <= 0) throw PreviewLimit()
        val count = minOf(cells.size, MAX_COLUMNS, cellsLeft)
        if (count < cells.size) truncated = true
        val result = ArrayList<String>(count)
        for (i in 0 until count) {
            val cell = cells[i]
            val keep = minOf(cell.length, textLeft, MAX_CELL_LENGTH)
            if (keep < cell.length) truncated = true
            result.add(cell.take(keep))
            textLeft -= keep
        }
        rows.add(result)
        rowsLeft--
        cellsLeft -= count
    }

    private fun StringBuilder.textPart(value: String) {
        val count = minOf(value.length, MAX_CELL_LENGTH - length)
        if (count < value.length) truncated = true
        append(value, 0, count)
    }

    // Only the named XML parts are read. Count actual inflated bytes, verify
    // complete parts and reject DTDs before the parser can see an entity.
    private fun xml(part: String, root: String, visit: XmlPullParser.(Int) -> Unit) {
        val entry = zip.getEntry(part) ?: invalidDocument()
        if (bytesLeft <= 0) throw PreviewLimit()
        val limit = minOf(MAX_PART_BYTES, bytesLeft)
        var read = 0
        zip.getInputStream(entry).use { input ->
            while (read < limit) {
                val count = input.read(bytes, read, minOf(8192, limit - read))
                if (count < 0) break
                if (count == 0) invalidDocument()
                read += count
                bytesLeft -= count
            }
        }
        val partial = read == limit && entry.size > read
        if (partial) truncated = true
        else if (read.toLong() != entry.size || CRC32().apply { update(bytes, 0, read) }.value != entry.crc) invalidDocument()
        val utf16 = read >= 2 && ((bytes[0] == 0xff.toByte() && bytes[1] == 0xfe.toByte()) ||
            (bytes[0] == 0xfe.toByte() && bytes[1] == 0xff.toByte()))
        val source = String(bytes, 0, read, if (utf16) Charsets.UTF_16 else Charsets.UTF_8).removePrefix("\uFEFF")
        if ('\u0000' in source || "<!DOCTYPE" in source || "<!ENTITY" in source) invalidDocument()
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        parser.setInput(StringReader(source))
        var sawRoot = false
        try {
            while (true) {
                if (--eventsLeft < 0) throw PreviewLimit()
                val event = parser.nextToken()
                if (event == XmlPullParser.END_DOCUMENT) break
                if (event == XmlPullParser.DOCDECL) invalidDocument()
                if (event == XmlPullParser.START_TAG) {
                    if (parser.depth > 64 || parser.attributeCount > 64) throw PreviewLimit()
                    if (parser.depth == 1) {
                        if (sawRoot || parser.name != root) invalidDocument()
                        sawRoot = true
                    }
                }
                when (event) {
                    XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.ENTITY_REF -> {
                        if (parser.text == null) invalidDocument()
                        parser.visit(XmlPullParser.TEXT)
                    }
                    XmlPullParser.START_TAG, XmlPullParser.END_TAG -> parser.visit(event)
                }
            }
            if (!sawRoot) invalidDocument()
        } catch (error: XmlPullParserException) {
            // A bounded prefix can end inside a tag. Keep only completed rows.
            if (!partial) throw error
        }
    }

    // Word and DrawingML share paragraph, text-run, row and cell element names.
    // Keep a paragraph together across formatting runs and preserve table cells.
    private fun paragraphs(part: String, page: Int?) {
        val title = if (page == null) "正文" else "第 $page 页"
        val rows = section(title)
        var paragraph: StringBuilder? = null
        var tableRow: MutableList<String>? = null
        var cell: StringBuilder? = null
        var inText = false
        var skipDepth = 0
        var titleShape = false
        var hasTitle = false
        xml(part, if (page == null) "document" else "sld") { event ->
            if (skipDepth != 0) {
                if (event == XmlPullParser.END_TAG && depth == skipDepth) skipDepth = 0
                return@xml
            }
            when (event) {
                XmlPullParser.START_TAG -> when (name) {
                    "del", "moveFrom" -> skipDepth = depth
                    "sp" -> titleShape = false
                    "ph" -> titleShape = page != null && attr("type") in listOf("title", "ctrTitle")
                    "tr" -> if (tableRow == null) tableRow = mutableListOf() else {
                        truncated = true
                        skipDepth = depth
                    }
                    "tc" -> cell = StringBuilder()
                    "p" -> paragraph = StringBuilder()
                    "t" -> inText = true
                    "br", "cr" -> paragraph?.textPart("\n")
                    "tab" -> paragraph?.textPart("\t")
                }
                XmlPullParser.TEXT -> if (inText) paragraph?.textPart(text)
                XmlPullParser.END_TAG -> when (name) {
                    "sp" -> titleShape = false
                    "t" -> inText = false
                    "p" -> {
                        val value = paragraph?.toString().orEmpty()
                        val current = cell
                        if (current != null) {
                            if (current.isNotEmpty()) current.textPart("\n")
                            current.textPart(value)
                        } else if (value.isNotBlank()) {
                            if (titleShape && !hasTitle) {
                                if (value.length > MAX_TITLE) truncated = true
                                sections[sections.lastIndex] = OfficeSection(title + " · " + value.take(MAX_TITLE), rows)
                                hasTitle = true
                            } else row(rows, listOf(value))
                        }
                        paragraph = null
                    }
                    "tc" -> {
                        tableRow?.let {
                            if (it.size < MAX_COLUMNS) it.add(cell?.toString().orEmpty()) else truncated = true
                        }
                        cell = null
                    }
                    "tr" -> {
                        tableRow?.takeIf { it.isNotEmpty() }?.let { row(rows, it) }
                        tableRow = null
                    }
                }
            }
        }
    }

    // Resolve only local package relationships to the expected folder. Never
    // follow an external relationship or derive a local filesystem path.
    private fun relationships(folder: String, main: String, subfolder: String): Map<String, String> {
        val targets = mutableMapOf<String, String>()
        xml("$folder/_rels/$main.xml.rels", "Relationships") { event ->
            if (event != XmlPullParser.START_TAG || name != "Relationship") return@xml
            val id = attr("Id") ?: return@xml
            val target = attr("Target") ?: return@xml
            if (id.length > 128 || target.length > 512 || attr("TargetMode")?.let { it != "Internal" } == true) return@xml
            val relative = if (target.startsWith('/')) target.removePrefix("/$folder/") else target.removePrefix("./")
            if (!relative.startsWith("$subfolder/") || !relative.endsWith(".xml") ||
                relative.substringAfter('/').any { it in "/\\:?#%" }) return@xml
            if (targets.size >= 1024) throw PreviewLimit()
            if (targets.put(id, "$folder/$relative") != null) invalidDocument()
        }
        return targets
    }

    private fun slides() {
        val order = mutableListOf<String>()
        xml("ppt/presentation.xml", "presentation") { event ->
            if (event == XmlPullParser.START_TAG && name == "sldId") {
                val id = relationId()
                if (id != null && id.length <= 128 && order.size < MAX_SECTIONS) order.add(id) else truncated = true
            }
        }
        if (order.isEmpty()) return
        val targets = relationships("ppt", "presentation", "slides")
        order.forEachIndexed { index, id ->
            val target = targets[id]
            if (target != null) paragraphs(target, index + 1) else truncated = true
        }
    }

    private fun sheets() {
        val order = mutableListOf<Pair<String, String>>()
        var date1904 = false
        xml("xl/workbook.xml", "workbook") { event ->
            if (event == XmlPullParser.START_TAG && name == "workbookPr") {
                date1904 = attr("date1904") == "1" || attr("date1904") == "true"
            }
            if (event == XmlPullParser.START_TAG && name == "sheet" && attr("state") !in listOf("hidden", "veryHidden")) {
                val id = relationId()
                val title = attr("name").orEmpty()
                if (id != null && id.length <= 128 && order.size < MAX_SECTIONS) {
                    if (title.length > MAX_TITLE) truncated = true
                    order.add(id to title.take(MAX_TITLE))
                } else truncated = true
            }
        }
        if (order.isEmpty()) return
        val targets = relationships("xl", "workbook", "worksheets")
        val strings = sharedStrings()
        val formats = numberFormats()
        for ((id, name) in order) {
            val part = targets[id]
            if (part != null) sheet(part, name, strings, formats, date1904) else truncated = true
        }
    }

    private fun numberFormats(): List<Int> {
        val formats = mutableListOf<Int>()
        if (zip.getEntry("xl/styles.xml") == null) return formats
        var inCells = false
        xml("xl/styles.xml", "styleSheet") { event ->
            if (name == "cellXfs") inCells = event == XmlPullParser.START_TAG
            if (inCells && name == "xf" && event == XmlPullParser.START_TAG) {
                if (formats.size >= 4096) truncated = true
                else formats.add(attr("numFmtId")?.takeIf { it.length <= 5 }?.toIntOrNull() ?: 0)
            }
        }
        return formats
    }

    private fun formatted(raw: String, format: Int?, date1904: Boolean): String {
        if (format == null || raw.length !in 1..32) return raw
        if (format == 9 || format == 10) {
            // Never expand a huge exponent into a decimal string.
            if (raw.contains('e', ignoreCase = true)) return raw
            val number = raw.toBigDecimalOrNull() ?: return raw
            return number.movePointRight(2).setScale(if (format == 9) 0 else 2, RoundingMode.HALF_UP).toPlainString() + "%"
        }
        if (format !in 14..22) return raw
        val serial = raw.toDoubleOrNull()?.takeIf { it in 0.0..2958465.0 } ?: return raw
        val days = serial.toLong()
        val seconds = ((serial - days) * 86400).roundToInt().coerceIn(0, 86399)
        val clock = LocalTime.ofSecondOfDay(seconds.toLong()).toString()
        val time = if (clock.length == 5) "$clock:00" else clock
        if (format in 18..21) return if (format == 18 || format == 20) time.take(5) else time
        val date = when {
            date1904 -> LocalDate.of(1904, 1, 1).plusDays(days).toString()
            days == 60L -> "1900-02-29" // Excel's historical leap-year convention.
            else -> LocalDate.of(1899, 12, 31).plusDays(if (days > 60) days - 1 else days).toString()
        }
        return when (format) {
            16 -> date.takeLast(5)
            17 -> date.take(7)
            22 -> date + " " + time.take(5)
            else -> date
        }
    }

    private fun sharedStrings(): List<String> {
        val values = mutableListOf<String>()
        if (zip.getEntry("xl/sharedStrings.xml") == null) return values
        var budget = MAX_SHARED_TEXT
        var value = StringBuilder()
        var inText = false
        var phonetic = false
        xml("xl/sharedStrings.xml", "sst") { event ->
            if (values.size >= MAX_SHARED_STRINGS || budget <= 0) {
                if (event == XmlPullParser.START_TAG) truncated = true
                return@xml
            }
            when (event) {
                XmlPullParser.START_TAG -> when (name) {
                    "si" -> value = StringBuilder()
                    "rPh" -> phonetic = true
                    "t" -> inText = !phonetic
                }
                XmlPullParser.TEXT -> if (inText) value.textPart(text)
                XmlPullParser.END_TAG -> when (name) {
                    "rPh" -> phonetic = false
                    "t" -> inText = false
                    "si" -> {
                        if (value.length > budget) truncated = true
                        val keep = value.toString().take(budget)
                        values.add(keep)
                        budget -= keep.length
                    }
                }
            }
        }
        return values
    }

    private fun columnIndex(reference: String): Int {
        if (reference.length !in 2..12) return MAX_COLUMNS
        var column = 0
        for (c in reference) {
            val letter = c.uppercaseChar()
            if (letter !in 'A'..'Z') break
            column = column * 26 + (letter - 'A') + 1
            if (column > MAX_COLUMNS) return MAX_COLUMNS
        }
        return if (column == 0) MAX_COLUMNS else column - 1
    }

    private fun cellValue(kind: String?, raw: String, strings: List<String>): String = when (kind) {
        "s" -> {
            val index = raw.takeIf { it.length in 1..9 }?.toIntOrNull()
            index?.let(strings::getOrNull) ?: run { truncated = true; "" }
        }
        "b" -> when (raw) { "1" -> "TRUE"; "0" -> "FALSE"; else -> raw }
        // Use only cached results. Never execute workbook formulas or coerce a
        // decimal exponent into a number of characters for the display.
        else -> raw
    }

    private fun sheet(part: String, title: String, strings: List<String>, formats: List<Int>, date1904: Boolean) {
        val numbers = mutableListOf<Int>()
        val rows = section(title.ifBlank { "工作表" }, numbers)
        var current: MutableList<String>? = null
        var previous = 0
        var column = 0
        var kind: String? = null
        var style = 0
        var capture = false
        var phonetic = false
        val value = StringBuilder()
        xml(part, "worksheet") { event ->
            when (event) {
                XmlPullParser.START_TAG -> when (name) {
                    "row" -> {
                        val ref = attr("r")
                        val number = ref?.takeIf { it.length <= 7 }?.toIntOrNull()
                        if (number != null && number in (previous + 1)..1048576) {
                            val gap = number - previous - 1
                            // Missing rows have no cells. Keep small gaps for readability,
                            // but don't spend the last available row on a placeholder.
                            if (gap <= 20 && gap < rowsLeft && gap < cellsLeft) repeat(gap) {
                                row(rows, listOf(""))
                                numbers.add(previous + it + 1)
                            }
                            previous = number
                        } else {
                            if (ref != null) truncated = true
                            previous++
                        }
                        current = mutableListOf()
                        column = 0
                    }
                    "c" -> {
                        val reference = attr("r")
                        if (reference != null) column = columnIndex(reference)
                        if (column >= MAX_COLUMNS) truncated = true
                        kind = attr("t")
                        style = attr("s")?.takeIf { it.length <= 6 }?.toIntOrNull() ?: 0
                        value.setLength(0)
                    }
                    "v" -> capture = kind != "inlineStr"
                    "rPh" -> phonetic = true
                    "t" -> capture = kind == "inlineStr" && !phonetic
                }
                XmlPullParser.TEXT -> if (capture && column < MAX_COLUMNS) value.textPart(text)
                XmlPullParser.END_TAG -> when (name) {
                    "v", "t" -> capture = false
                    "rPh" -> phonetic = false
                    "c" -> {
                        current?.let { cells ->
                            if (column < MAX_COLUMNS) {
                                while (cells.size <= column) cells.add("")
                                val raw = value.toString()
                                cells[column] = if (kind == null || kind == "n") formatted(raw, formats.getOrNull(style), date1904)
                                    else cellValue(kind, raw, strings)
                            }
                        }
                        column++
                    }
                    "row" -> {
                        current?.let {
                            row(rows, it.ifEmpty { listOf("") })
                            numbers.add(previous)
                        }
                        current = null
                    }
                }
            }
        }
    }
}
