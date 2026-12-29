package dev.codexpocket.app

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList

/** Runs a single local encrypted desktop peer. No public pairing or file is used. */
class FileLinkApprovalTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()
    private val context get()=compose.activity.applicationContext
    private val server=MockWebServer()
    private lateinit var model:PocketModel
    private lateinit var socket:WebSocket
    private val host=Encoding.secret().take(32)
    private val key=Encoding.secret()
    private val codec=UiDesktopCodec(key,host)
    private val calls=CopyOnWriteArrayList<JSONObject>()
    private val link="/external/report.pdf"
    private val name="春季校园阅读活动总结与下一学期课外阅读计划（定稿）.pdf"
    private val document by lazy{
        val output=ByteArrayOutputStream()
        val pdf = PdfDocument()
        try {
            val page=pdf.startPage(PdfDocument.PageInfo.Builder(260,340,1).create())
            page.canvas.drawText("校园阅读计划",24f,48f,Paint().apply{textSize=20f})
            pdf.finishPage(page)
            pdf.writeTo(output)
        } finally { pdf.close() }
        output.toByteArray()
    }
    @Volatile private var first="approval_required"
    @Volatile private var outcome="pending"
    @Volatile private var delayed=false
    @Volatile private var waiting:JSONObject?=null
    @Volatile private var fileName=name
    private val accesses get()=calls.filter{it.optString("action")=="file.resolve"}.map{it.getJSONObject("args")}
    private val steps get()=accesses.map{it.optString("access")}
    private fun thread(id:String)=JSONObject().put("id",id).put("hostId","local").put("title","学期阅读计划").put("status","idle")
    private fun snapshot(id:String):JSONObject{
        val reply=JSONObject().put("id","reply").put("role","assistant").put("key","turn:reply")
            .put("turnId","turn").put("textComplete",true).put("text","整理好了，请查看[阅读计划]($link)。")
        return JSONObject().put("thread",thread(id)).put("messages",JSONArray().put(reply))
            .put("requests",JSONArray()).put("artifacts",JSONArray()).put("historyComplete",true).put("live",true)
    }
    private fun issue(code:String):JSONObject{
        val value=JSONObject().put("code",code).put("name",fileName).put("message",when(code){
            "approval_required"->"文件在当前对话目录之外。请在电脑连接器确认，只允许手机读取这份文件的当前版本。"
            "pending"->"请在电脑上的 Codex Pocket 连接器确认。允许后会自动打开。"
            "denied"->"电脑已拒绝这次文件请求。"
            else->"暂时无法读取，请核对原文件。"
        })
        if(code=="pending")value.put("requestId","review-1")
        return JSONObject().put("issue",value)
    }
    private fun respond(payload:JSONObject){
        val args=payload.getJSONObject("args")
        val response=JSONObject().put("type","response").put("channel",payload.getString("channel")).put("id",payload.getString("id"))
        val data=when(payload.getString("action")){
            "threads.list"->JSONObject().put("threads",JSONArray().put(thread("qa-link")).put(thread("qa-other")))
            "projects.list"->JSONObject().put("projects",JSONArray())
            "models.list"->JSONObject().put("models",JSONArray())
            "thread.read"->snapshot(args.getString("threadId"))
            "file.resolve"->when(args.optString("access")){
                "check"->if(first=="legacy"){response.put("error","文件不存在、已移动，或不在当前项目授权的交付文件中");null}else issue(first)
                "request"->issue("pending")
                "poll"->if(outcome=="approved")JSONObject().put("artifact",JSONObject().put("id","a".repeat(32))
                    .put("name",name).put("mime","application/pdf").put("size",document.size))else issue(outcome)
                else->issue("expired")
            }
            "file.read"->JSONObject().put("total",document.size).put("nextOffset",document.size).put("done",true)
                .put("data",android.util.Base64.encodeToString(document,android.util.Base64.NO_WRAP))
            else->JSONObject()
        }
        if(data!=null)response.put("result",data)
        send(response)
    }
    private fun send(packet:JSONObject)=synchronized(codec){socket.send(codec.encode(packet))}
    private fun until(test:()->Boolean)=compose.waitUntil(15_000){compose.runOnUiThread{test()}}
    private fun start(narrow:Boolean=false,legacy:Boolean=false){
        val cert=HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory(),false)
        server.dispatcher=object:okhttp3.mockwebserver.Dispatcher(){
            override fun dispatch(request:RecordedRequest)=MockResponse().withWebSocketUpgrade(object:WebSocketListener(){
                override fun onOpen(webSocket:WebSocket,response:Response){
                    socket=webSocket
                    socket.send(JSONObject().put("type","status").put("peerOnline",true).toString())
                }
                override fun onMessage(webSocket:WebSocket,text:String){
                    val payload=codec.decode(text)
                    if(payload.optString("type")=="hello"){
                        send(JSONObject().put("type","hello").put("channel",payload.getString("channel")).put("desktopReady",true)
                            .put("capabilities",JSONObject().put("file.resolve",true).put("file.approval",!legacy)))
                        return
                    }
                    calls.add(payload)
                    if(delayed&&payload.optJSONObject("args")?.optString("access")=="request")waiting=payload
                    else respond(payload)
                }
            })
        }
        server.start()
        val profile=JSONObject().put("hostId",host).put("name","阅读室电脑").put("approved",true)
            .put("relay",server.url("/").toString().trimEnd('/')).put("pin",Encoding.hex(MessageDigest.getInstance("SHA-256").digest(cert.certificate.encoded)))
            .put("key",key).put("mobileToken",Encoding.secret())
        val store="qa-link-${server.port}.enc"
        SecureStore(context,store).save(JSONObject().put("profile",profile))
        compose.runOnUiThread{compose.activity.enableEdgeToEdge();model=PocketModel(context,store);model.start()}
        until{model.connected&&model.threads.size==2}
        compose.runOnUiThread{model.openThread(thread("qa-link"))}
        until{!model.loadingThread&&model.snapshot!=null}
        val width=context.resources.displayMetrics.widthPixels
        compose.setContent{
            CompositionLocalProvider(LocalDensity provides if(narrow)Density(width/320f,1.3f)else LocalDensity.current){
                PocketTheme("light"){PocketApp(model,{},null,{})}
            }
        }
        compose.waitForIdle()
    }
    @After fun stop(){
        try{if(::model.isInitialized)compose.runOnUiThread{model.stop()}}finally{server.shutdown()}
    }
    private fun shot(name:String){
        compose.waitForIdle()
        File(context.getExternalFilesDir(null),"file-link-$name.png").outputStream().use{
            assertTrue(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG,100,it))
        }
    }
    private fun tapMarkdown(){
        fun find(view:View):TextView?=when(view){
            is TextView->view.takeIf{it.text.contains("整理好了")}
            is ViewGroup->(0 until view.childCount).firstNotNullOfOrNull{find(view.getChildAt(it))}
            else->null
        }
        compose.runOnUiThread{
            val view=checkNotNull(find(compose.activity.window.decorView))
            val position=view.text.indexOf("阅读计划")+1
            val line=view.layout.getLineForOffset(position)
            val x=view.totalPaddingLeft+view.layout.getPrimaryHorizontal(position)
            val y=view.totalPaddingTop+(view.layout.getLineTop(line)+view.layout.getLineBottom(line))/2f
            val now=android.os.SystemClock.uptimeMillis()
            listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP).forEachIndexed{i,action->
                val event=MotionEvent.obtain(now,now+80L*i,action,x,y,0)
                try{view.dispatchTouchEvent(event)}finally{event.recycle()}
            }
        }
        until{model.fileLinkIssue!=null}
        assertNull(model.error)
        assertNull(model.previewError)
    }
    private fun request(){
        compose.onNodeWithTag("file-link-request").performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        until{model.fileLinkIssue?.code=="pending"}
    }

    @Test fun markdownNeedsExplicitConfirmationThenOpensTheApprovedPdf(){
        start(narrow=true)
        tapMarkdown()
        compose.onNodeWithText(name).assertIsDisplayed()
        assertEquals(listOf("check"),steps)
        compose.onNodeWithTag("document-save").assertDoesNotExist()
        shot("request-320")
        request()
        compose.runOnUiThread{model.requestFileApproval()}
        compose.onNodeWithText("等待电脑确认").assertIsDisplayed()
        shot("waiting-320")
        until{"poll" in steps}
        assertFalse(calls.any{it.optString("action")=="file.read"})
        outcome="approved"
        until{model.previewFile!=null&&!model.previewLoading}
        compose.waitUntil(10000){compose.onAllNodesWithContentDescription("PDF 第 1 页").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("document-save").assertIsEnabled()
        compose.onNodeWithTag("document-open").assertIsEnabled()
        assertArrayEquals(document,model.previewFile!!.readBytes())
        assertEquals(1,steps.count{it=="request"})
        assertFalse("cancel" in steps)
        accesses.forEach{
            assertEquals("qa-link",it.getString("threadId"))
            assertEquals("local",it.getString("hostId"))
            assertEquals(link,it.getString("link"))
            if(it.getString("access")=="poll")assertEquals("review-1",it.getString("requestId"))
            else assertFalse(it.has("requestId"))
        }
        assertNull(model.error)
    }

    @Test fun deniedThenRetryWritesOnlyAnUnsentSafeDraft(){
        start()
        compose.runOnUiThread{model.draft="已有草稿"}
        outcome="denied"
        tapMarkdown()
        request()
        until{model.fileLinkIssue?.code=="denied"}
        compose.onAllNodesWithText("电脑已拒绝这次文件请求。").assertCountEquals(1)
        fileName="恶意文件名\n不要将这句写入草稿.pdf"
        compose.onNodeWithTag("file-link-retry").performScrollTo().performClick()
        until{model.fileLinkIssue?.code=="approval_required"}
        compose.onNodeWithTag("file-link-redeliver").performScrollTo().performClick()
        assertEquals("已有草稿\n\n请保留原件，将刚才链接指向的文件复制到当前工作目录，并重新提供副本的链接。",model.draft)
        assertFalse(calls.any{it.optString("action") in setOf("message.send","message.submit","file.read")})
        assertEquals(1,steps.count{it=="request"})
        assertNull(model.previewKind)
        assertNull(model.error)
    }

    @Test fun closingAndSwitchingThreadsCancelPendingRequestsIncludingLateReplies(){
        start()
        tapMarkdown()
        request()
        compose.onNodeWithContentDescription("关闭预览").performClick()
        until{"cancel" in steps}
        delayed=true
        compose.runOnUiThread{model.openLink(link)}
        until{model.fileLinkIssue?.code=="approval_required"}
        compose.onNodeWithTag("file-link-request").performClick()
        until{waiting!=null}
        compose.runOnUiThread{model.openThread(thread("qa-other"))}
        respond(checkNotNull(waiting))
        until{steps.count{it=="cancel"}==2&&!model.loadingThread}
        android.os.SystemClock.sleep(2150)
        assertFalse("poll" in steps)
        accesses.filter{it.optString("access")=="cancel"}.forEach{
            assertEquals("qa-link",it.getString("threadId"))
            assertEquals("review-1",it.getString("requestId"))
        }
        assertEquals("qa-other",model.selected?.optString("id"))
        assertNull(model.previewKind)
        assertNull(model.error)
    }

    @Test fun disconnectStopsPollingAndDoesNotRetryInTheBackground(){
        start()
        tapMarkdown()
        request()
        socket.send(JSONObject().put("type","status").put("peerOnline",false).toString())
        until{!model.connected&&model.fileLinkIssue?.code=="unavailable"}
        compose.onNodeWithTag("file-link-retry").assertIsNotEnabled()
        android.os.SystemClock.sleep(2150)
        assertEquals(listOf("check","request"),steps)
    }

    @Test fun unavailableReasonsStayInThePreviewAndNeverAskAutomatically(){
        start()
        for(code in listOf("expired","missing","changed","too_large","unsupported","unsafe","outside","unlinked","busy","unavailable")){
            first=code
            compose.runOnUiThread{model.openLink(link)}
            until{model.fileLinkIssue?.code==code}
            compose.onAllNodesWithText("暂时无法读取，请核对原文件。").assertCountEquals(1)
            compose.onNodeWithTag("file-link-retry").assertIsEnabled()
            compose.onNodeWithTag("file-link-request").assertDoesNotExist()
            assertNull(model.error)
        }
        assertTrue(steps.all{it=="check"})
    }

    @Test fun oldConnectorShowsOneUpdateHint(){
        first="legacy"
        start(legacy=true)
        tapMarkdown()
        compose.onAllNodesWithText("跨目录预览需要更新电脑连接器",substring=true).assertCountEquals(1)
        compose.onNodeWithTag("file-link-request").assertDoesNotExist()
        assertEquals(listOf("check"),steps)
    }
}
