package dev.codexpocket.app

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import java.io.File
import java.security.MessageDigest

/** Requires the loopback-only test/support/file-view-ui-server.mjs fixture. */
class FileViewIntegrationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var model: PocketModel
    private val context get() = compose.activity.applicationContext
    private val arguments get() = InstrumentationRegistry.getArguments()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @After fun stop() {
        if (::model.isInitialized) compose.runOnUiThread { model.stop() }
    }

    private fun until(test: () -> Boolean) = compose.waitUntil(25_000) { compose.runOnUiThread { test() } }
    private fun screenshot(name:String) {
        compose.waitForIdle()
        File(context.getExternalFilesDir(null),"file-view-$name.png").outputStream().use {
            assertTrue(instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG,100,it))
        }
    }
    private fun hash(bytes:ByteArray) = Encoding.hex(MessageDigest.getInstance("SHA-256").digest(bytes))

    private fun start(threadId: String): JSONObject {
        val argument=arguments.getString("viewFixturePort")
        Assume.assumeNotNull(argument)
        val port=requireNotNull(argument?.toIntOrNull())
        require(port in 1024..65535)
        val fixture=JSONObject(File(context.filesDir,"qa-view-$port.json").readText())
        if(threadId=="qa-office-view")Assume.assumeTrue(fixture.optJSONArray("office")?.length()==3)
        val profile=fixture.getJSONObject("profile")
        require(profile.getString("relay")=="https://127.0.0.1:$port")
        val store="qa-view-$threadId-$port.enc"
        SecureStore(context,store).save(JSONObject().put("profile",profile))
        compose.runOnUiThread {
            compose.activity.enableEdgeToEdge()
            model=PocketModel(context,store)
            model.start()
        }
        until { model.connected && model.threads.any { it.optString("id")==threadId } }
        compose.runOnUiThread { model.openThread(model.threads.single { it.getString("id")==threadId }) }
        until { !model.loadingThread && model.snapshot!=null }
        compose.setContent { PocketTheme("light"){ ChatScreen(model) } }
        return fixture
    }

    @Test fun chatCitationsOpenOfficeDocumentsAndExportOriginals() {
        val files=start("qa-office-view").getJSONArray("office").objects()
        assertEquals(3,model.snapshot!!.getJSONArray("artifacts").length())
        fun awaitText(value:String) {
            compose.waitUntil(15000){compose.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText(value).assertIsDisplayed()
        }
        for(file in files){
            val name=file.getString("name")
            val extension=name.substringAfterLast('.')
            compose.onNodeWithTag("chat-history").performScrollToNode(hasContentDescription("预览文件 $name"))
            if(extension=="docx")screenshot("office-chat")
            compose.onNodeWithContentDescription("预览文件 $name").assertIsDisplayed().performClick()
            until { model.previewFile!=null && !model.previewLoading || model.previewError!=null }
            assertNull(model.previewError)
            assertEquals(file.getString("sha256"),hash(model.previewFile!!.readBytes()))
            when(extension){
                "docx" -> {
                    awaitText("春季阅读计划")
                    compose.onNodeWithText("植物图鉴").performScrollTo().assertIsDisplayed()
                    compose.onNodeWithText("做一张观察卡").assertIsDisplayed()
                    screenshot("word")
                }
                "xlsx" -> {
                    awaitText("阅读进度")
                    compose.onNodeWithText("未发布草稿").assertDoesNotExist()
                    compose.onNodeWithText("向日葵组").assertIsDisplayed()
                    screenshot("excel")
                    compose.onNodeWithTag("office-grid").performTouchInput { swipeLeft() }
                    compose.onNodeWithText("植物观察").assertIsDisplayed()
                    compose.onNodeWithText("90%").performScrollTo().assertIsDisplayed()
                    compose.onNodeWithText("借阅统计").performClick()
                    awaitText("自然科学")
                    compose.onNodeWithText("38").assertIsDisplayed()
                    compose.onNodeWithText("月底复核").assertIsDisplayed()
                    screenshot("excel-second")
                }
                "pptx" -> {
                    awaitText("春天的第一本书")
                    compose.onNodeWithText("上一页").assertIsNotEnabled()
                    compose.onNodeWithText("下一页").assertIsEnabled().performClick()
                    awaitText("一起做观察卡")
                    compose.onNodeWithText("2 / 2").assertIsDisplayed()
                    compose.onNodeWithText("下一页").assertIsNotEnabled()
                    screenshot("slides")
                    compose.onNodeWithText("上一页").performClick()
                    awaitText("春天的第一本书")
                }
                else -> fail("未知的测试文件类型")
            }
            compose.onNodeWithTag("document-save").assertIsEnabled().performClick()
            awaitText("用其他应用打开")
            compose.onNodeWithTag("document-save").assertIsNotEnabled()
            val resolver=context.contentResolver
            val collection=MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val uri=resolver.query(collection,arrayOf("_id","mime_type","relative_path","is_pending"),
                "owner_package_name=? AND _display_name LIKE ?",arrayOf(context.packageName,name.substringBeforeLast('.')+"%."+extension),"_id DESC")!!.use {
                assertTrue(it.moveToFirst())
                assertEquals(viewerType(name),it.getString(1))
                assertEquals("Download/CodexPocket/",it.getString(2))
                assertEquals(0,it.getInt(3))
                Uri.withAppendedPath(collection,it.getLong(0).toString())
            }
            assertEquals(file.getString("sha256"),hash(resolver.openInputStream(uri)!!.use { it.readBytes() }))
            val chooser=documentChooser(uri,viewerType(name)!!)
            @Suppress("DEPRECATION") val view=chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
            assertEquals(Intent.ACTION_VIEW,view.action)
            assertEquals(uri,view.data)
            assertEquals(viewerType(name),view.type)
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION,view.flags)
            // Optional companion test activity displays the digest of the
            // content URI it opened using only the temporary read grant.
            if(arguments.getString("verifyOfficeViewer")=="true"){
                val automation=instrumentation.uiAutomation
                compose.onNodeWithTag("document-open").assertIsEnabled().performClick()
                compose.waitUntil(12_000){
                    val root=automation.rootInActiveWindow
                    root?.packageName=="dev.codexpocket.qa.viewer" &&
                        root.findAccessibilityNodeInfosByText(file.getString("sha256")).isNotEmpty()
                }
                assertTrue(automation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK))
                compose.waitUntil(12_000){automation.rootInActiveWindow?.packageName==context.packageName}
                awaitText("用其他应用打开")
            }
            compose.onNodeWithContentDescription("关闭预览").performClick()
            until { model.previewArtifact==null && model.previewFile==null }
        }
    }

    @Test fun chatCitationOpensRealPdfAndExportsExactlyOneReadableDocument() {
        val fixture=start("qa-file-view")
        val name=fixture.getString("name")
        val artifact=model.snapshot!!.getJSONArray("artifacts").objects().single()
        assertEquals(name,artifact.getString("name"))
        assertEquals("application/pdf",artifact.getString("mime"))
        compose.onNodeWithTag("chat-history").performScrollToNode(hasContentDescription("预览文件 $name"))
        val link=compose.onNodeWithContentDescription("预览文件 $name").assertIsDisplayed()
        screenshot("chat")
        link.performClick()
        until { model.previewFile!=null && !model.previewLoading || model.previewError!=null }
        assertNull(model.previewError)
        assertEquals(fixture.getString("sha256"),hash(model.previewFile!!.readBytes()))
        compose.waitUntil(15000){compose.onAllNodesWithContentDescription("PDF 第 1 页").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("1 / 16").assertIsDisplayed()
        compose.onNodeWithText("上一页").assertIsNotEnabled()
        compose.onNodeWithContentDescription("PDF 第 1 页").performTouchInput{ doubleClick() }
        compose.onNodeWithContentDescription("PDF 第 1 页").performTouchInput{ doubleClick() }
        compose.onNodeWithText("下一页").assertIsEnabled().performClick()
        compose.waitUntil(15000){compose.onAllNodesWithContentDescription("PDF 第 2 页").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("2 / 16").assertIsDisplayed()
        screenshot("pdf")
        compose.onNodeWithText("上一页").performClick()
        compose.waitUntil(15000){compose.onAllNodesWithContentDescription("PDF 第 1 页").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("document-save").assertIsEnabled().performClick()
        compose.waitUntil(15000){compose.onAllNodesWithText("用其他应用打开").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("document-save").assertIsNotEnabled()
        val resolver=context.contentResolver
        val collection=MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val uri=resolver.query(collection,arrayOf("_id","_display_name","mime_type","relative_path","is_pending"),
            "owner_package_name=? AND _display_name LIKE ?",arrayOf(context.packageName,"积分图解%pdf"),"_id DESC")!!.use {
            assertTrue(it.moveToFirst())
            assertTrue(it.getString(1).startsWith("积分图解 (手机版) #1"))
            assertEquals("application/pdf",it.getString(2))
            assertEquals("Download/CodexPocket/",it.getString(3))
            assertEquals(0,it.getInt(4))
            Uri.withAppendedPath(collection,it.getLong(0).toString())
        }
        assertEquals(fixture.getString("sha256"),hash(resolver.openInputStream(uri)!!.use { it.readBytes() }))
        val chooser=documentChooser(uri,"application/pdf")
        assertEquals(Intent.ACTION_CHOOSER,chooser.action)
        @Suppress("DEPRECATION") val view=chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_VIEW,view.action)
        assertEquals(uri,view.data)
        assertEquals("application/pdf",view.type)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION,view.flags)
        if(arguments.getString("launchViewer")=="true"){
            compose.onNodeWithTag("document-open").assertIsEnabled().performClick()
            compose.waitUntil(15000){
                val active=instrumentation.uiAutomation.rootInActiveWindow?.packageName?.toString()
                active!=null && active!=context.packageName
            }
            android.os.SystemClock.sleep(1400)
            File(context.getExternalFilesDir(null),"file-view-external.png").outputStream().use {
                assertTrue(instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG,100,it))
            }
        }
    }
}
