package dev.codexpocket.app

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class OfficePreviewTest {
    private val cache get() = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
    private val relations = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private val packages = "http://schemas.openxmlformats.org/package/2006/relationships"
    private val word = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private val excel = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private val presentation = "http://schemas.openxmlformats.org/presentationml/2006/main"
    private val drawing = "http://schemas.openxmlformats.org/drawingml/2006/main"

    private fun archive(extension: String, vararg parts: Pair<String, String>): File {
        val file = File.createTempFile("qa-preview-", ".$extension", cache)
        ZipOutputStream(file.outputStream().buffered()).use { zip ->
            for ((path, xml) in parts) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(xml.toByteArray())
                zip.closeEntry()
            }
        }
        return file
    }

    private fun document(body: String) = archive("docx", "word/document.xml" to
        """<w:document xmlns:w="$word"><w:body>$body</w:body></w:document>""")

    private fun paragraph(text: String) = "<w:p><w:r><w:t>$text</w:t></w:r></w:p>"

    @Test fun wordCombinesRunsPreservesTableBoundariesAndSkipsDeletedText() {
        val file = document("""
            <w:p><w:r><w:t>第一</w:t></w:r><w:r><w:t>段 &amp; 示例</w:t><w:br/><w:t>下一行</w:t></w:r></w:p>
            <w:tbl><w:tr><w:tc>${paragraph("项目")}</w:tc><w:tc>${paragraph("说明")}</w:tc></w:tr>
            <w:tr><w:tc><w:p/></w:tc><w:tc>${paragraph("甲")}${paragraph("乙")}</w:tc></w:tr></w:tbl>
            <w:del>${paragraph("删除内容")}</w:del>
            ${paragraph("结束")}
        """.trimIndent())
        val result = readOfficePreview(file, "docx")
        assertFalse(result.truncated)
        assertEquals("正文", result.sections.single().title)
        assertEquals(listOf(listOf("第一段 & 示例\n下一行"), listOf("项目", "说明"),
            listOf("", "甲\n乙"), listOf("结束")), result.sections.single().rows)
        assertTrue(readOfficePreview(document("<w:p/>"), "docx").sections.single().rows.isEmpty())
    }

    private fun workbook(data: String, epoch: String = "0") = archive("xlsx",
        "xl/workbook.xml" to """
            <workbook xmlns="$excel" xmlns:r="$relations"><workbookPr date1904="$epoch"/><sheets>
            <sheet name="收入 &amp; 支出" sheetId="13" r:id="rB"/>
            <sheet name="隐藏" state="hidden" sheetId="14" r:id="hide"/>
            <sheet name="汇总" sheetId="1" r:id="rA"/>
            </sheets></workbook>""".trimIndent(),
        "xl/_rels/workbook.xml.rels" to """
            <Relationships xmlns="$packages">
            <Relationship Id="rA" Type="$relations/worksheet" Target="/xl/worksheets/sheet1.xml"/>
            <Relationship Id="rB" Type="$relations/worksheet" Target="worksheets/sheet7.xml"/>
            <Relationship Id="external" Type="$relations/hyperlink" TargetMode="External" Target="https://example.invalid"/>
            </Relationships>""".trimIndent(),
        "xl/worksheets/sheet1.xml" to """<worksheet xmlns="$excel"><sheetData><row r="1"><c><v>12</v></c></row></sheetData></worksheet>""",
        "xl/worksheets/sheet7.xml" to """<worksheet xmlns="$excel"><dimension ref="A1:XFD1048576"/><sheetData>$data</sheetData></worksheet>""",
        "xl/sharedStrings.xml" to """<sst xmlns="$excel" uniqueCount="999999999999999"><si><r><t>示</t></r><r><t>例</t></r><rPh><t>不显示</t></rPh></si></sst>""",
        "xl/styles.xml" to """<styleSheet xmlns="$excel"><cellStyleXfs><xf numFmtId="999"/></cellStyleXfs>
            <cellXfs><xf numFmtId="0"/><xf numFmtId="14"/><xf numFmtId="10"/><xf numFmtId="22"/><xf numFmtId="168"/></cellXfs></styleSheet>""",
        "xl/vbaProject.bin" to "不读取宏内容"
    )

    @Test fun sheetsFollowRelationshipsAndAlignGapsWithoutComputingFormulas() {
        val result = readOfficePreview(workbook("""
            <row r="1"><c r="B1" t="s"><v>0</v></c><c r="D1" t="inlineStr"><is><r><t>本</t></r><r><t>月</t></r></is></c></row>
            <row r="3"><c r="A3"><f>1+1</f><v>37.25</v></c><c r="B3"><f>1+1</f></c><c r="C3" t="b"><v>1</v></c></row>
            <row r="4"><c s="1"><v>45292</v></c><c s="2"><v>0.2567</v></c><c s="3"><v>45292.5</v></c><c s="4"><v>0.125</v></c></row>
        """.trimIndent()), "xlsx")
        assertFalse(result.truncated)
        assertEquals(listOf("收入 & 支出", "汇总"), result.sections.map { it.title })
        assertEquals(listOf(1, 2, 3, 4), result.sections[0].rowNumbers)
        assertEquals(listOf(listOf("", "示例", "", "本月"), listOf(""), listOf("37.25", "", "TRUE"),
            listOf("2024-01-01", "25.67%", "2024-01-01 12:00", "0.125")), result.sections.first().rows)
        assertEquals(listOf(listOf("12")), result.sections.last().rows)
        val old = readOfficePreview(workbook("""<row><c s="1"><v>0</v></c></row>""", "1"), "xlsx")
        assertEquals("1904-01-01", old.sections.first().rows.single().single())
    }

    @Test fun largeAddressesAndNumbersDoNotAllocateAWholeSheetOrExpandExponents() {
        val sparse = readOfficePreview(workbook("""
            <row r="3"><c r="A3"><v>42</v></c></row>
            <row r="38"><c r="B38"><v>17</v></c></row>
        """.trimIndent()), "xlsx")
        assertFalse(sparse.truncated)
        assertEquals(listOf(1, 2, 3, 38), sparse.sections.first().rowNumbers)
        assertEquals(listOf(listOf(""), listOf(""), listOf("42"), listOf("", "17")), sparse.sections.first().rows)

        val digits = "9".repeat(20000)
        val result = readOfficePreview(workbook("""
            <row r="3"><c r="B3" s="2"><v>1E+999999999</v></c><c r="XFD3"><v>250</v></c></row>
            <row r="1048576"><c r="A1048576"><v>$digits</v></c><c r="B1048576" t="s"><v>$digits</v></c></row>
        """.trimIndent()), "xlsx")
        assertTrue(result.truncated)
        val sheet = result.sections.first()
        assertEquals(listOf(1, 2, 3, 1048576), sheet.rowNumbers)
        assertEquals(listOf("", "1E+999999999"), sheet.rows[2])
        assertEquals(4096, sheet.rows[3][0].length)
        assertEquals("", sheet.rows[3][1])
    }

    @Test fun slideOrderUsesRelationshipIdsAndExternalTargetsAreNeverOpened() {
        fun slide(title: String, body: String) = """
            <p:sld xmlns:p="$presentation" xmlns:a="$drawing"><p:cSld><p:spTree>
              <p:sp><p:nvSpPr><p:nvPr><p:ph type="ctrTitle"/></p:nvPr></p:nvSpPr>
              <p:txBody><a:p><a:r><a:t>$title</a:t></a:r></a:p></p:txBody></p:sp>
              <p:sp><p:txBody><a:p><a:r><a:t>$body</a:t></a:r></a:p></p:txBody></p:sp>
            </p:spTree></p:cSld></p:sld>""".trimIndent()
        val file = archive("pptx",
            "ppt/presentation.xml" to """
                <p:presentation xmlns:p="$presentation" xmlns:r="$relations"><p:sldIdLst>
                <p:sldId id="170" r:id="r3"/><p:sldId id="172" r:id="r1"/><p:sldId id="171" r:id="r2"/>
                </p:sldIdLst></p:presentation>""".trimIndent(),
            "ppt/_rels/presentation.xml.rels" to """
                <Relationships xmlns="$packages">
                <Relationship Id="r1" Type="$relations/slide" Target="/ppt/slides/slide1.xml"/>
                <Relationship Id="r2" TargetMode="External" Target="slides/slide2.xml"/>
                <Relationship Id="r3" Type="$relations/slide" Target="slides/slide3.xml"/>
                </Relationships>""".trimIndent(),
            "ppt/slides/slide1.xml" to slide("总结", "结果"),
            "ppt/slides/slide2.xml" to slide("不可用", "外部关系"),
            "ppt/slides/slide3.xml" to slide("开场", "正文")
        )
        val result = readOfficePreview(file, "pptx")
        assertTrue(result.truncated)
        assertEquals(listOf("第 1 页 · 开场", "第 2 页 · 总结"), result.sections.map { it.title })
        assertEquals(listOf("正文", "结果"), result.sections.map { it.rows.single().single() })
    }

    private fun reject(file: File, extension: String = "docx") {
        try {
            readOfficePreview(file, extension)
            fail("应拒绝无效文档")
        } catch (error: IllegalArgumentException) {
            assertTrue(error.message.orEmpty().contains("文件") || error.message.orEmpty().contains("文档"))
        }
    }

    @Test fun emptyCorruptMissingAndUnsafePartsAreRejected() {
        val file = File.createTempFile("qa-broken-", ".docx", cache)
        reject(file)
        file.writeText("损坏的压缩文件")
        reject(file)
        reject(archive("docx", "word/settings.xml" to "<settings/>"))
        reject(archive("docx", "word/document.xml" to "<document><p></document>"))
        reject(archive("docx", "word/document.xml" to """<!DOCTYPE document [
            <!ENTITY unsafe SYSTEM "https://example.invalid/ignored">]><document>&unsafe;</document>"""))
        reject(document(paragraph("测试")), "docm")
    }

    @Test fun rowTextDepthAndInflatedByteLimitsKeepOnlyBoundedContent() {
        val rows = readOfficePreview(document(paragraph("一行").repeat(550)), "docx")
        assertTrue(rows.truncated)
        assertEquals(500, rows.sections.single().rows.size)
        val text = readOfficePreview(document(paragraph("字".repeat(4000)).repeat(40)), "docx")
        assertTrue(text.truncated)
        assertEquals(120000, text.sections.single().rows.sumOf { it.first().length })
        val depth = readOfficePreview(document("<w:body>".repeat(80) + "</w:body>".repeat(80)), "docx")
        assertTrue(depth.truncated)
        val large = document(paragraph("保留开头") + paragraph("a".repeat(2 * 1024 * 1024)))
        val prefix = readOfficePreview(large, "docx")
        assertTrue(prefix.truncated)
        assertEquals(listOf("保留开头"), prefix.sections.single().rows.first())
    }
}
