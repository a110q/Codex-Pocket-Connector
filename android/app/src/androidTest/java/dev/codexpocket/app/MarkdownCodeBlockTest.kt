package dev.codexpocket.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.text.style.ClickableSpan
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.Markwon
import org.commonmark.ext.gfm.tables.TablesExtension
import org.json.JSONObject
import org.junit.*
import java.io.File

class MarkdownCodeBlockTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()
    private val context get()=compose.activity
    private val clipboard get()=context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private var previousClip:ClipData?=null
    private var copiedInTest=false
    private val source=(1..32).joinToString("\n",postfix="\n"){"    val item$it = \"第 $it 行\""}
    @Before fun backup(){compose.runOnUiThread{previousClip=clipboard.primaryClip}}
    @After fun cleanup(){if(copiedInTest)compose.runOnUiThread{previousClip?.let{clipboard.setPrimaryClip(it)}?:clipboard.clearPrimaryClip()}}
    private fun clip():String {var text="";compose.runOnUiThread{text=clipboard.primaryClip?.getItemAt(0)?.text.toString()};return text}
    private fun layout(tag:String):TextLayoutResult {
        val results=mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag(tag,useUnmergedTree=true).performSemanticsAction(SemanticsActions.GetTextLayoutResult){it(results)}
        return results.single()
    }
    private fun shot(name:String){
        compose.waitForIdle()
        val output=File(context.getExternalFilesDir(null),"code-reading-$name.png")
        output.outputStream().use{InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG,100,it)}
    }
    @Test fun parsingPreservesLiteralWhitespaceTablesReferencesAndNestedMarkdown(){
        val markwon=Markwon.builder(context).usePlugin(object:AbstractMarkwonPlugin(){
            override fun configureParser(builder:org.commonmark.parser.Parser.Builder){builder.extensions(listOf(TablesExtension.create()))}
        }).build()
        val literal="  val x = 1\n\n    println(x)\n\n"
        val markdown="前文 [文档][doc]\n\n```kotlin title=test\n${literal}```\n\n| 项目 | 值 |\n|---|---|\n| 甲 | 乙 |\n\n    indented\n      child\n\n> 引用\n>\n> ```\n> nested\n> ```\n\n~~~bash\n![不是图片](./not-an-image.png)\n~~~\n\n结尾\n\n[doc]: https://example.invalid/docs"
        val parts=markdownParts(markwon,markdown)
        Assert.assertEquals(listOf("Prose","Code","Grid","Code","Prose","Code","Prose"),parts.map{it.javaClass.simpleName})
        val codes=parts.filterIsInstance<MarkdownPart.Code>()
        Assert.assertEquals(MarkdownPart.Code(literal,"kotlin"),codes[0])
        Assert.assertEquals(MarkdownPart.Code("indented\n  child\n",""),codes[1])
        Assert.assertEquals("![不是图片](./not-an-image.png)\n",codes[2].text)
        val first=(parts.first() as MarkdownPart.Prose).content
        Assert.assertTrue(first.toString().contains("前文 文档"))
        Assert.assertTrue(first.getSpans(0,first.length,ClickableSpan::class.java).isNotEmpty())
        Assert.assertTrue((parts[4] as MarkdownPart.Prose).content.contains("nested"))
        Assert.assertTrue((parts.last() as MarkdownPart.Prose).content.contains("结尾"))
    }
    @Test fun emptyAndUnclosedFencesGrowWithoutTrimmingCode(){
        val markwon=Markwon.create(context)
        fun code(markdown:String)=markdownParts(markwon,markdown).filterIsInstance<MarkdownPart.Code>().single()
        Assert.assertEquals(MarkdownPart.Code("",""),code("```\n```"))
        Assert.assertEquals("  x\n",code("```text\n  x").text)
        Assert.assertEquals("  x\n\n y\n",code("```text\n  x\n\n y").text)
        Assert.assertEquals("`inline`\n",code("~~~text\n`inline`\n~~~").text)
    }
    @Test fun copiesEachWholeCodeBlockAndStillCopiesTheOriginalReply(){
        copiedInTest=true
        val first="  first\n\n  last\n\n";val second="second\n"
        val markdown="代码说明\n\n```text\n${first}```\n\n~~~sh\n${second}~~~\n\n```\n```"
        compose.setContent{PocketTheme("light"){Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)){
            MessageCard(JSONObject().put("role","assistant").put("text",markdown),onLink={})
        }}}
        compose.onNodeWithTag("code-copy-0").performClick()
        Assert.assertEquals(first,clip())
        compose.onNodeWithTag("code-copy-0").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"已复制"))
        compose.onNodeWithTag("code-copy-1").performScrollTo().performClick()
        Assert.assertEquals(second,clip())
        compose.onNodeWithTag("code-copy-2").performScrollTo().performClick()
        Assert.assertEquals("",clip())
        compose.onNodeWithContentDescription("复制回复").performScrollTo().performClick()
        Assert.assertEquals(markdown,clip())
    }
    @Test fun foldedCopyIncludesHiddenLinesAndReadingChoicesSurviveStreamingAndRestoration(){
        copiedInTest=true
        var code by mutableStateOf(source)
        val restoration=StateRestorationTester(compose)
        restoration.setContent{PocketTheme("light"){Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)){
            MarkdownText("```kotlin\n$code")
        }}}
        Assert.assertEquals(12,layout("code-content-0").lineCount)
        compose.onNodeWithTag("code-copy-0").performClick()
        Assert.assertEquals(source,clip())
        compose.onNodeWithTag("code-expand-0").performScrollTo().performClick()
        compose.onNodeWithTag("code-wrap-0").performScrollTo().performClick()
        Assert.assertEquals(32,layout("code-content-0").lineCount)
        compose.runOnUiThread{code+="    val appended = 33\n"}
        compose.onNodeWithTag("code-content-0").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"已展开"))
        Assert.assertEquals(33,layout("code-content-0").lineCount)
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("code-wrap-0").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"横向滚动"))
        Assert.assertEquals(33,layout("code-content-0").lineCount)
        compose.onNodeWithTag("code-copy-0").performScrollTo().performClick()
        Assert.assertEquals(code,clip())
        compose.onNodeWithTag("code-expand-0").performScrollTo().performClick()
        Assert.assertEquals(12,layout("code-content-0").lineCount)
    }
    @Test fun oneLongLineCanExpandAndHorizontalSwipesDoNotBlockVerticalReading(){
        val longLine="val message = \""+"手机阅读长代码并保留原文 ".repeat(70)+"\"\n"
        compose.setContent{PocketTheme("light"){
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).testTag("page").padding(16.dp)){
                MarkdownText("```kotlin\n${longLine}```")
                repeat(30){Text("后续说明第 $it 段",Modifier.height(48.dp))}
            }
        }}
        compose.onNodeWithTag("code-expand-0").performScrollTo().assertIsDisplayed().performClick()
        Assert.assertTrue(layout("code-content-0").lineCount>12)
        compose.onNodeWithTag("code-wrap-0").performScrollTo().performClick()
        Assert.assertEquals(1,layout("code-content-0").lineCount)
        val scroller=compose.onNodeWithTag("code-scroll-0")
        val axis=scroller.fetchSemanticsNode().config[SemanticsProperties.HorizontalScrollAxisRange]
        Assert.assertTrue(axis.maxValue()>0f)
        scroller.performTouchInput{swipeLeft(durationMillis=300)}
        compose.waitForIdle();Assert.assertTrue("横滑应实际移动代码",axis.value()>0f)
        val vertical=compose.onNodeWithTag("page").fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        Assert.assertTrue("测试正文应长于当前视口",vertical.maxValue()>0f)
        compose.onNodeWithTag("page").performTouchInput{swipeUp(durationMillis=300)}
        Assert.assertTrue("仍能纵向阅读后续回复",vertical.value()>0f)
        compose.onNodeWithTag("code-wrap-0").performScrollTo().performClick()
        Assert.assertTrue(layout("code-content-0").lineCount>12)
    }
    @Test fun lazyRowsKeepIndependentChoicesWhenOffscreenRowsAreRecreated(){
        compose.setContent{PocketTheme("light"){
            LazyColumn(Modifier.fillMaxSize().testTag("history"),contentPadding=PaddingValues(16.dp)){
                items((0..35).toList(),key={it}){index->
                    if(index==0)MarkdownText("```kotlin\n${source}```\n\n```sh\necho other\n```")
                    else Text("其他消息 $index",Modifier.height(80.dp))
                }
            }
        }}
        compose.onNodeWithTag("code-expand-0").performScrollTo().performClick()
        compose.onNodeWithTag("history").performScrollToIndex(0)
        compose.onNodeWithTag("code-wrap-0").performClick()
        compose.onNodeWithTag("history").performScrollToIndex(30)
        compose.onNodeWithTag("history").performScrollToIndex(0)
        compose.onNodeWithTag("code-content-0").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"已展开"))
        compose.onNodeWithTag("code-wrap-0").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"横向滚动"))
        compose.onNodeWithTag("code-wrap-1").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"自动换行"))
    }
    @Test fun largeTypeAndLongLanguageKeepActionsReachableInBothThemes(){
        var theme by mutableStateOf("light")
        val longLanguage="very-long-language-用户自定义语言名称"
        compose.setContent{
            val density=LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density,1.5f)){
                PocketTheme(theme){Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)){
                    MarkdownText("```$longLanguage\nval message = \"手机代码阅读\"\n\nprintln(message)\n```\n\n```\n```")
                }}
            }
        }
        fun check(){
            for(tag in listOf("code-copy-0","code-wrap-0")){
                val node=compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().fetchSemanticsNode()
                val c=node.layoutInfo.coordinates;val visible=c.boundsInWindow();val top=c.localToWindow(Offset.Zero);val bottom=c.localToWindow(Offset(c.size.width.toFloat(),c.size.height.toFloat()))
                Assert.assertTrue("按钮需至少48dp",node.size.width>=48*context.resources.displayMetrics.density&&node.size.height>=48*context.resources.displayMetrics.density)
                Assert.assertTrue("按钮不能被裁掉: $tag",top.x>=visible.left-.5f&&top.y>=visible.top-.5f&&bottom.x<=visible.right+.5f&&bottom.y<=visible.bottom+.5f)
            }
            compose.onNodeWithText(longLanguage).assertIsDisplayed()
            compose.onNodeWithText("空代码块").performScrollTo().assertIsDisplayed()
        }
        check();shot("large-light")
        compose.runOnUiThread{theme="dark"};check();shot("large-dark")
    }
}
