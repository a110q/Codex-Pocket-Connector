package dev.codexpocket.app

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.text.Spanned
import android.text.style.ClickableSpan
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.view.allViews
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class FileCitationUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val fileName = "春季课程_课后练习与详细解答 (第二版) #1%20.pdf"
    private val source = """D:\课堂 资料\$fileName"""
    private val citation = """:codex-file-citation{path="$source" purpose="output"}"""
    private fun message(body: String, role: String = "assistant") = JSONObject().put("role",role).put("text",body)
    private fun markdownViews() = compose.activity.window.decorView.allViews.filterIsInstance<MarkdownTextView>()

    @Test fun fileRowsKeepFormattingOrderAndOriginalCopyAtLargeFont() {
        val clicks = mutableListOf<String>()
        val second = "::codex-file-citation{purpose='output' path='./项目/分组 (2).txt'}"
        val body = "**资料清单** [说明][ref]\n\n| 章节 | 页数 |\n|---|---|\n| 一 | 16 |\n\n" +
            "$citation\n\n补充材料 $second\n\n| 文件 | 状态 |\n|---|---|\n| 附件 | 完成 |\n\n[ref]: https://example.invalid/"
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density,1.5f)) {
                PocketTheme("light") {
                    Column(Modifier.width(320.dp).verticalScroll(rememberScrollState()).padding(16.dp)) {
                        MessageCard(message(body),onLink={ clicks.add(it) })
                    }
                }
            }
        }
        compose.onAllNodesWithContentDescription("表格",substring=true).assertCountEquals(2)
        val row = compose.onNodeWithTag("file-citation-0")
        row.performScrollTo().assertIsDisplayed().assertHasClickAction().assertHeightIsAtLeast(48.dp)
            .assertContentDescriptionEquals("预览文件 $fileName").assertTextContains(fileName)
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(fileName,useUnmergedTree=true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertTrue(layouts.single().lineCount > 1)
        assertFalse(layouts.single().hasVisualOverflow)
        row.performClick()
        compose.onNodeWithTag("file-citation-1").performScrollTo().assertIsDisplayed()
            .assertTextContains("分组 (2).txt").performClick()
        compose.runOnIdle {
            assertEquals(2,clicks.size)
            assertEquals("D:/课堂 资料/$fileName",Uri.decode(clicks[0]))
            assertTrue(clicks[0].endsWith("%20%231%2520.pdf"))
            assertEquals("./项目/分组 (2).txt",Uri.decode(clicks[1]))
            val texts = markdownViews().map { it.text as Spanned }.toList()
            val opening = texts.single { it.contains("资料清单") }
            assertTrue(opening.getSpans(0,opening.length,ClickableSpan::class.java).isNotEmpty())
            assertTrue(texts.any { it.contains("补充材料") })
            assertTrue(texts.none { it.contains("codex-file-citation") })
        }
        val clipboard = compose.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val before = compose.runOnIdle { clipboard.primaryClip }
        try {
            compose.onNodeWithContentDescription("复制回复").performScrollTo().performClick()
            compose.runOnIdle { assertEquals(body,clipboard.primaryClip?.getItemAt(0)?.text.toString()) }
        } finally {
            compose.runOnIdle { before?.let { clipboard.setPrimaryClip(it) } ?: clipboard.clearPrimaryClip() }
        }
    }

    @Test fun incompleteStreamingReferencesAreInertUntilClosedAndUseTheLatestPath() {
        var text by mutableStateOf(citation.dropLast(1))
        var clicked: String? = null
        compose.setContent { PocketTheme("dark") { MessageCard(message(text),onLink={clicked=it}) } }
        val row = compose.onNodeWithTag("file-citation-0")
        row.assertDoesNotExist()
        compose.runOnIdle { assertNull(clicked); text = citation }
        row.assertIsDisplayed().assertTextContains(fileName)
        compose.runOnIdle { text = ":codex-file-citation{path='/课程/新说明?.md' purpose='output'}\n\n正文继续" }
        row.assertTextContains("新说明?.md").performClick()
        compose.runOnIdle { assertEquals("/课程/新说明?.md", Uri.decode(clicked)); assertTrue(clicked!!.endsWith("%3F.md")) }
    }

    @Test fun userMessagesCodeAndRemoteReferencesRemainLiteral() {
        var role by mutableStateOf("user")
        var text by mutableStateOf(citation)
        compose.setContent { PocketTheme("light") {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                MessageCard(message(text,role),onLink={fail("不应触发预览")})
            }
        } }
        compose.onNodeWithText(citation).assertIsDisplayed()
        val row = compose.onNodeWithTag("file-citation-0")
        row.assertDoesNotExist()
        val remote = """:codex-file-citation{path="https://example.invalid/remote.pdf" purpose="output"}"""
        compose.runOnIdle {
            role = "assistant"
            text = "示例 \u0060$citation\u0060\n\n~~~text\n$citation\n~~~\n\n    $citation\n\n$remote"
        }
        row.assertDoesNotExist()
        compose.onNodeWithTag("code-content-0").assertTextContains(citation,substring=true)
        compose.onNodeWithTag("code-content-1").assertTextContains(citation,substring=true)
        compose.runOnIdle {
            val raw = markdownViews().map { it.text as Spanned }.toList()
            assertTrue(raw.any { it.contains(citation) })
            val rejected = raw.single { it.contains(remote) }
            assertTrue(rejected.getSpans(0,rejected.length,ClickableSpan::class.java).isEmpty())
            text += "\n\n$citation"
        }
        row.performScrollTo().assertIsDisplayed().assertTextContains(fileName)
        compose.onNodeWithTag("file-citation-1").assertDoesNotExist()
    }
}
