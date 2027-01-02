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

/** Runs local encrypted desktop peers. No public pairing or file is used. */
class FileLinkApprovalTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()
    private val context get()=compose.activity.applicationContext
    private val server=MockWebServer()
    private lateinit var model:PocketModel
    private lateinit var socket:WebSocket
    private val host=Encoding.secret().take(32)
    private val otherHost=Encoding.secret().take(32)
    private val key=Encoding.secret()
    private val codec=UiDesktopCodec(key,host)
    private val otherCodec=UiDesktopCodec(key,otherHost)
    private val calls=CopyOnWriteArrayList<JSONObject>()
    private val link get()=if(photo==null)"/external/report.pdf" else "/external/photo.jpg"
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
    @Volatile private var direct:Boolean?=null
    @Volatile private var directResult="approved"
    @Volatile private var photo:ByteArray?=null
    @Volatile private var photoId="c".repeat(32)
    @Volatile private var photoCapabilities=true
    @Volatile private var verify=true
    @Volatile private var truncated=false
    private val imageReads get()=calls.filter{it.optString("action")=="file.read"}.map{it.getJSONObject("args")}
    private fun fixture(file:String="desktop-attachment.jpg")=
        InstrumentationRegistry.getInstrumentation().context.assets.open(file).use{it.readBytes()}
    private var inlineImage=false
    private val accesses get()=calls.filter{it.optString("action")=="file.resolve"}.map{it.getJSONObject("args")}
    private val steps get()=accesses.map{it.optString("access")}
    private fun thread(id:String)=JSONObject().put("id",id).put("hostId","local").put("title","学期阅读计划").put("status","idle")
    private fun snapshot(id:String):JSONObject{
        val reply=JSONObject().put("id","reply").put("role","assistant").put("key","turn:reply")
            .put("turnId","turn").put("textComplete",true).put("text","整理好了，请查看[阅读计划]($link)。"+
                if(inlineImage)"\n\n![封面](/external/cover.png)" else "")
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
    private fun artifact()=photo?.let{
        JSONObject().put("id",photoId).put("name","photo.jpg").put("mime","image/jpeg").put("size",it.size)
    }?:JSONObject().put("id","a".repeat(32)).put("name",name).put("mime","application/pdf").put("size",document.size)
    private fun readImage(bytes:ByteArray,args:JSONObject):JSONObject {
        if(args.optBoolean("verifyOnly"))return JSONObject().put("verified",verify).put("total",bytes.size)
        val start=args.getInt("offset")
        val end=minOf(bytes.size,start+args.optInt("maxBytes",192*1024))
        val data=bytes.copyOfRange(start,end)
        return JSONObject().put("total",bytes.size).put("nextOffset",if(truncated)end-1 else end)
            .put("done",end==bytes.size).put("data",android.util.Base64.encodeToString(data,android.util.Base64.NO_WRAP))
    }
    private fun respond(payload:JSONObject,peer:UiDesktopCodec=codec,client:WebSocket=socket){
        val args=payload.getJSONObject("args")
        val response=JSONObject().put("type","response").put("channel",payload.getString("channel")).put("id",payload.getString("id"))
        val data=when(payload.getString("action")){
            "threads.list"->JSONObject().put("threads",JSONArray().put(thread("qa-link")).put(thread("qa-other")))
            "projects.list"->JSONObject().put("projects",JSONArray())
            "models.list"->JSONObject().put("models",JSONArray())
            "thread.read"->snapshot(args.getString("threadId"))
            "file.resolve"->when(args.optString("access")){
                "check"->if(first=="legacy"){response.put("error","文件不存在、已移动，或不在当前项目授权的交付文件中");null}else issue(first)
                "open"->when(val result=directResult){
                    "approved"->JSONObject().put("artifact",artifact())
                    "error"->{response.put("error","连接器暂时无法读取文件");null}
                    else->issue(result).put("artifact",artifact()) // An issue always takes precedence.
                }
                "request"->issue("pending")
                "poll"->if(outcome=="approved")JSONObject().put("artifact",artifact())else issue(outcome)
                else->issue("expired")
            }
            "file.read"->photo?.let{readImage(it,args)}?:JSONObject().put("total",document.size).put("nextOffset",document.size).put("done",true)
                .put("data",android.util.Base64.encodeToString(document,android.util.Base64.NO_WRAP))
            else->JSONObject()
        }
        if(data!=null)response.put("result",data)
        send(response,peer,client)
    }
    private fun send(packet:JSONObject,peer:UiDesktopCodec,client:WebSocket)=synchronized(peer){client.send(peer.encode(packet))}
    private fun until(test:()->Boolean)=compose.waitUntil(15_000){compose.runOnUiThread{test()}}
    private fun start(narrow:Boolean=false,legacy:Boolean=false,secondComputer:Boolean=false){
        val cert=HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory(),false)
        server.dispatcher=object:okhttp3.mockwebserver.Dispatcher(){
            override fun dispatch(request:RecordedRequest)=MockResponse().withWebSocketUpgrade(object:WebSocketListener(){
                private val peer=if(request.getHeader("X-Pocket-Host")==otherHost)otherCodec else codec
                override fun onOpen(webSocket:WebSocket,response:Response){
                    socket=webSocket
                    socket.send(JSONObject().put("type","status").put("peerOnline",true).toString())
                }
                override fun onMessage(webSocket:WebSocket,text:String){
                    val payload=peer.decode(text)
                    if(payload.optString("type")=="hello"){
                        val capabilities=JSONObject().put("file.resolve",true).put("file.approval",!legacy)
                        if(photo!=null&&photoCapabilities)capabilities.put("file.largeChunks",true).put("file.revalidate",true)
                        if(peer===codec)direct?.let{capabilities.put("file.directOpen",it)}
                        send(JSONObject().put("type","hello").put("channel",payload.getString("channel")).put("desktopReady",true)
                            .put("capabilities",capabilities),peer,webSocket)
                        return
                    }
                    calls.add(payload)
                    if(delayed&&payload.optJSONObject("args")?.optString("access") in setOf("request","open"))waiting=payload
                    else respond(payload,peer,webSocket)
                }
            })
        }
        server.start()
        val profile=JSONObject().put("hostId",host).put("name","阅读室电脑").put("approved",true)
            .put("relay",server.url("/").toString().trimEnd('/')).put("pin",Encoding.hex(MessageDigest.getInstance("SHA-256").digest(cert.certificate.encoded)))
            .put("key",key).put("mobileToken",Encoding.secret())
        val store="qa-link-${server.port}.enc"
        val saved=JSONObject().put("profile",profile)
        if(secondComputer)saved.put("computers",JSONArray().put(profile).put(
            JSONObject(profile.toString()).put("hostId",otherHost).put("name","教室电脑")))
        SecureStore(context,store).save(saved)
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
    private fun tapMarkdown(holdReply:Boolean=false){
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
        if(holdReply)until{waiting!=null} else until{model.fileLinkIssue!=null||(model.previewFile!=null&&!model.previewLoading)}
        assertNull(model.error)
        assertNull(model.previewError)
    }
    private fun request(){
        compose.onNodeWithTag("file-link-request").performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        until{model.fileLinkIssue?.code=="pending"}
    }

    @Test fun repeatedPhotoTapRechecksAccessWithoutRedownloadingAndHonoursReplacement(){
        direct=true
        photo=fixture()
        start()
        repeat(2) {
            tapMarkdown()
            compose.waitUntil(10000){compose.onAllNodesWithContentDescription("图片预览 100%").fetchSemanticsNodes().isNotEmpty()}
            assertArrayEquals(photo,model.previewFile!!.readBytes())
            compose.onNodeWithContentDescription("关闭预览").performClick()
            until{model.previewKind==null}
        }
        assertEquals(listOf("open","open"),steps)
        assertEquals(1,imageReads.size)
        assertEquals(512*1024,imageReads.single().getInt("maxBytes"))
        photoId="d".repeat(32)
        photo=fixture("desktop-attachment-keyboard.jpg")
        tapMarkdown()
        assertArrayEquals(photo,model.previewFile!!.readBytes())
        assertEquals(2,imageReads.size)
        compose.runOnUiThread{model.closePreview()}
        directResult="denied"
        tapMarkdown()
        assertNull(model.previewFile)
        assertEquals("denied",model.fileLinkIssue?.code)
        assertEquals(2,imageReads.size)
    }

    @Test fun thumbnailAndFullPreviewShareBytesButRefuseStaleGrantsAndOtherThreads(){
        photo=fixture()
        start()
        val picture=artifact()
        kotlinx.coroutines.runBlocking{model.attachmentBitmap(picture)}
        compose.runOnUiThread{model.preview(picture)}
        until{model.previewFile!=null&&!model.previewLoading}
        assertArrayEquals(photo,model.previewFile!!.readBytes())
        assertEquals(1,imageReads.count{!it.optBoolean("verifyOnly")})
        assertEquals(1,imageReads.count{it.optBoolean("verifyOnly")})
        verify=false
        compose.runOnUiThread{model.closePreview();model.preview(picture)}
        until{!model.previewLoading}
        assertNull(model.previewFile)
        assertNotNull(model.previewError)
        assertEquals(1,imageReads.count{!it.optBoolean("verifyOnly")})
        verify=true
        compose.runOnUiThread{model.openThread(thread("qa-other"))}
        until{model.snapshot?.optJSONObject("thread")?.optString("id")=="qa-other"&&!model.loadingThread}
        compose.runOnUiThread{model.preview(picture)}
        until{model.previewFile!=null&&!model.previewLoading}
        assertEquals("qa-other",imageReads.last().getString("threadId"))
        assertFalse(imageReads.last().optBoolean("verifyOnly"))
    }

    @Test fun incompletePhotoNeverEntersCacheAndLegacyDesktopUsesDefaultChunkSize(){
        photo=fixture()
        photoCapabilities=false
        truncated=true
        start()
        val picture=artifact()
        compose.runOnUiThread{model.preview(picture)}
        until{!model.previewLoading}
        assertNull(model.previewFile)
        assertNotNull(model.previewError)
        truncated=false
        compose.runOnUiThread{model.preview(picture)}
        until{model.previewFile!=null&&!model.previewLoading}
        assertArrayEquals(photo,model.previewFile!!.readBytes())
        assertTrue(imageReads.none{it.has("maxBytes")||it.has("verifyOnly")})
        assertEquals(2,imageReads.count{it.getInt("offset")==0})
    }

    @Test fun photoRequestsCoalesceAndCachedBytesNeverCrossConnectionsOrComputers(){
        direct=true
        delayed=true
        photo=fixture()
        start(secondComputer=true)
        tapMarkdown(holdReply=true)
        compose.runOnUiThread{repeat(3){model.openAssistantLink(link)}}
        delayed=false
        respond(checkNotNull(waiting))
        until{model.previewFile!=null&&!model.previewLoading}
        assertEquals(listOf("open"),steps)
        assertEquals(1,imageReads.size)
        compose.runOnUiThread{model.closePreview()}
        val reads=calls.count{it.optString("action")=="thread.read"}
        socket.send(JSONObject().put("type","status").put("peerOnline",false).toString())
        until{!model.connected}
        socket.send(JSONObject().put("type","status").put("peerOnline",true).toString())
        until{model.connected&&!model.loadingThread&&calls.count{it.optString("action")=="thread.read"}>reads}
        tapMarkdown()
        assertEquals(2,imageReads.size)
        assertFalse(imageReads.last().optBoolean("verifyOnly"))
        compose.runOnUiThread{assertTrue(model.switchComputer(otherHost))}
        until{model.connected&&model.threads.size==2}
        compose.runOnUiThread{model.openThread(thread("qa-link"))}
        until{!model.loadingThread&&model.snapshot!=null}
        val picture=artifact()
        compose.runOnUiThread{repeat(3){model.preview(picture)}}
        until{model.previewFile!=null&&!model.previewLoading}
        assertEquals(3,imageReads.size)
        assertFalse(imageReads.last().optBoolean("verifyOnly"))
        assertArrayEquals(photo,model.previewFile!!.readBytes())
    }

    @Test fun assistantTapOpensPdfOnceWhileInlineImagesOnlyCheck(){
        direct=true
        inlineImage=true
        start(narrow=true)
        until{"check" in steps}
        assertTrue(accesses.all{it.getString("link")=="/external/cover.png"&&it.getString("access")=="check"})
        assertNull(model.previewKind)
        assertFalse(calls.any{it.optString("action")=="file.read"})
        tapMarkdown()
        compose.waitUntil(10000){compose.onAllNodesWithContentDescription("PDF 第 1 页").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("file-link-issue").assertDoesNotExist()
        compose.onNodeWithTag("document-save").assertIsEnabled()
        compose.onNodeWithTag("document-open").assertIsEnabled()
        assertArrayEquals(document,model.previewFile!!.readBytes())
        val opened=accesses.single{it.getString("link")==link}
        assertEquals("open",opened.getString("access"))
        assertEquals("qa-link",opened.getString("threadId"))
        assertEquals("local",opened.getString("hostId"))
        assertFalse(opened.has("requestId"))
        assertTrue(accesses.filter{it!==opened}.all{it.getString("access")=="check"&&it.getString("link")=="/external/cover.png"})
        shot("direct-320")
    }

    @Test fun directErrorsNeverStartApprovalPollingOrReadAnUnapprovedFile(){
        direct=true
        directResult="pending"
        start(legacy=true)
        compose.runOnUiThread{model.draft="已有草稿"}
        tapMarkdown()
        for((index,result) in listOf("pending","approval_required","error","unsafe","too_large","denied").withIndex()){
            if(index>0){
                directResult=result
                compose.onNodeWithTag("file-link-retry").performScrollTo().performClick()
            }
            val code=if(index<3)"unavailable" else result
            until{steps.size>index&&model.fileLinkIssue?.code==code&&!model.previewLoading}
            compose.onNodeWithTag("file-link-pending").assertDoesNotExist()
            compose.onNodeWithTag("file-link-request").assertDoesNotExist()
            compose.onNodeWithText("更新电脑连接器",substring=true).assertDoesNotExist()
            if(index==0)android.os.SystemClock.sleep(2150)
            if(code!="unavailable"){
                compose.onNodeWithTag("file-link-redeliver").assertDoesNotExist()
                compose.runOnUiThread{model.draftFileRedelivery()}
                assertEquals("已有草稿",model.draft)
            }
            assertEquals(List(index+1){"open"},steps)
            assertFalse(calls.any{it.optString("action")=="file.read"})
        }
        compose.onNodeWithText("电脑已拒绝这次文件请求。").assertIsDisplayed()
    }

    @Test fun reconnectRenegotiatesHowToOpenOnlyAfterAnotherTap(){
        direct=true
        delayed=true
        start()
        tapMarkdown(holdReply=true)
        socket.send(JSONObject().put("type","status").put("peerOnline",false).toString())
        until{!model.connected&&model.fileLinkIssue?.code=="unavailable"}
        delayed=false
        direct=false
        val reads=calls.count{it.optString("action")=="thread.read"}
        socket.send(JSONObject().put("type","status").put("peerOnline",true).toString())
        until{model.connected&&!model.loadingThread&&calls.count{it.optString("action")=="thread.read"}>reads}
        respond(checkNotNull(waiting))
        assertEquals(listOf("open"),steps)
        compose.onNodeWithTag("file-link-retry").performScrollTo().performClick()
        until{model.fileLinkIssue?.code=="approval_required"}
        compose.onNodeWithText(DIRECT_OPEN_UPDATE_HINT).assertIsDisplayed()
        assertEquals(listOf("open","check"),steps)
        assertFalse(calls.any{it.optString("action")=="file.read"})
    }

    @Test fun leavingAThreadDiscardsLateDirectRepliesAndSwitchingComputerRestoresLegacyChecks(){
        direct=true
        delayed=true
        start(secondComputer=true)
        tapMarkdown(holdReply=true)
        compose.runOnUiThread{model.openThread(thread("qa-other"))}
        respond(checkNotNull(waiting))
        until{!model.loadingThread&&model.snapshot?.optJSONObject("thread")?.optString("id")=="qa-other"}
        assertNull(model.previewKind)
        assertFalse(calls.any{it.optString("action")=="file.read"})
        delayed=false
        compose.runOnUiThread{assertTrue(model.switchComputer(otherHost))}
        until{model.connected&&model.threads.size==2}
        compose.runOnUiThread{model.openThread(thread("qa-link"))}
        until{!model.loadingThread&&model.snapshot!=null}
        compose.waitForIdle()
        tapMarkdown()
        compose.onNodeWithTag("file-link-request").assertIsEnabled()
        compose.onNodeWithText(DIRECT_OPEN_UPDATE_HINT).assertIsDisplayed()
        assertEquals(listOf("open","check"),steps)
        compose.runOnUiThread{model.clearAccountAccess()}
        assertNull(model.previewKind)
        assertNull(model.fileLinkIssue)
        assertFalse(model.connected)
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
