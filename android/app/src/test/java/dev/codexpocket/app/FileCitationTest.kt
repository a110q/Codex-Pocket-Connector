package dev.codexpocket.app

import org.junit.Assert.*
import org.junit.Test

class FileCitationTest {
    private fun citation(path: String) = ":codex-file-citation{path=\"$path\" purpose=\"output\"}"

    @Test fun normalizesLocalPathsWithoutDecodingTheirFileNames() {
        val cases = mapOf(
            """D:\课程 资料\(第一章)\章节_1.pdf""" to "D:/课程 资料/(第一章)/章节_1.pdf",
            """d:\\课程\\图例.png""" to "d:/课程/图例.png",
            "/项目/示例 #3%20?.txt" to "/项目/示例 #3%20?.txt",
            "./素材/./图标.svg" to "./素材/./图标.svg",
            "学习计划 (修订).md" to "学习计划 (修订).md"
        )
        for ((source, expected) in cases) assertEquals(expected, fileCitationPath(citation(source)))
        assertEquals("目录/说明.pdf", fileCitationPath("::codex-file-citation{ purpose = 'output' label='资料' path='目录/说明.pdf' }"))
    }

    @Test fun recognizesMultipleDirectivesButNeverActivatesPartialOrEscapedSyntax() {
        val first = citation("甲.pdf")
        val second = ":" + citation("乙.pdf")
        val text = "请查看$first$second。\\$first ::$first " + citation("丙.pdf").dropLast(1)
        assertEquals(listOf("甲.pdf","乙.pdf"), fileCitationSyntax.findAll(text).mapNotNull { fileCitationPath(it.value) }.toList())
        for (end in first.indices) assertNull(fileCitationPath(first.take(end)))
        assertNull(fileCitationPath("::$first"))
        assertNull(fileCitationPath("\\$first"))
    }

    @Test fun rejectsRemotePathsParentTraversalAmbiguousAttributesAndNonOutputPurposes() {
        val blocked = listOf(
            "", "/路径/", " ", "/目录/.", "..", "../报告.pdf", "/目录/../报告.pdf", "A:报告.pdf",
            "https://example.invalid/a.pdf", "file:///素材/a.png", "content://media/1", "mailto:x",
            "//remote/a.pdf", """\\remote\共享\a.pdf""", """\a.pdf""", "D://server/a.pdf",
            "D:/a.pdf:1", "a\tb", "a\nb", "a\u0000b", " 目录/a.pdf", "a.pdf ", "a".repeat(4097)
        )
        for (path in blocked) assertNull(path, fileCitationPath(citation(path)))
        for (attributes in listOf(
            "path='a'", "path='a' purpose='input'", "purpose='output'", "path='a'purpose='output'",
            "path='a' path='b' purpose='output'", "purpose='output' path='a' purpose='output'",
            "path='a' purpose='output' junk", "path='a\" purpose='output'", "path=a purpose='output'"
        )) assertNull(attributes, fileCitationPath(":codex-file-citation{$attributes}"))
    }
}
