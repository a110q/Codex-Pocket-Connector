package dev.codexpocket.app

import android.content.ContentValues
import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.webkit.WebView
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.espresso.action.*
import org.hamcrest.Matchers.*
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import okhttp3.*
import okhttp3.mockwebserver.*
import okhttp3.tls.*
import org.json.*
import org.junit.*
import java.net.Socket
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

// All requests terminate in this test process, using independent TLS credentials.
// No production pairing, chat, project, permission or computer setting is changed.
class UiRedesignTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()
    private val instrumentation get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrumentation.targetContext
    private lateinit var backup:JSONObject
    private lateinit var peer:UiPeer
    private lateinit var model:PocketModel
    private var testFontScale by mutableFloatStateOf(1f)
    private var testAccount by mutableStateOf<AccountModel?>(null)
    @Before fun setup(){
        backup=SecureStore(context).load();peer=UiPeer()
        SecureStore(context).save(JSONObject().put("profile",peer.profile).put("appearance","light"))
        compose.runOnUiThread{
            compose.activity.enableEdgeToEdge()
            // Match MainActivity's manifest so Compose receives keyboard insets, not a panned test window.
            compose.activity.window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            model=PocketModel(context);model.start()
        }
        compose.setContent{
            val density=androidx.compose.ui.platform.LocalDensity.current
            CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density,testFontScale)){
                PocketTheme(model.appearance){PocketApp(model,{},null,{},account=testAccount)}
            }
        }
        until{model.connected&&model.projects.size==3}
    }
    @After fun cleanup(){try{compose.runOnUiThread{model.stop()}}finally{try{peer.close()}finally{SecureStore(context).save(backup)}}}
    private fun until(timeout:Long=10000,condition:()->Boolean){compose.waitUntil(timeout){var result=false;compose.runOnUiThread{result=condition()};result}}
    private fun closeKeyboardForNavigation(){
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.waitUntil(5000){compose.onAllNodesWithContentDescription("查看任务动态").fetchSemanticsNodes().isNotEmpty()}
    }
    private fun chat(){compose.runOnUiThread{model.openThread(peer.threads.getJSONObject(0))};until{!model.loadingThread&&model.selected!=null};compose.waitForIdle()}
    private fun assertTextFullyAboveKeyboard(text:String,viewportBottom:Int){
        val coordinates=compose.onNodeWithText(text,useUnmergedTree=true).assertIsDisplayed().fetchSemanticsNode().layoutInfo.coordinates
        // boundsInWindow alone is clipped by the scrolling viewport, so a partly hidden
        // second line can appear to pass. Compare the full measured height as well.
        val top=coordinates.localToWindow(Offset.Zero).y
        val bottom=coordinates.localToWindow(Offset(0f,coordinates.size.height.toFloat())).y
        val visible=coordinates.boundsInWindow()
        Assert.assertTrue("Entire text must remain readable: $text, full=$top..$bottom, visible=$visible, keyboard=$viewportBottom",
            top>=visible.top-.5f&&bottom<=visible.bottom+.5f&&bottom<=viewportBottom)
    }
    private fun shot(name:String){
        compose.waitForIdle();Thread.sleep(400)
        val values=ContentValues().apply{put(MediaStore.Images.Media.DISPLAY_NAME,"$name-${System.currentTimeMillis()}.png");put(MediaStore.Images.Media.MIME_TYPE,"image/png");put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/CodexPocket-${BuildConfig.VERSION_NAME}");put(MediaStore.Images.Media.IS_PENDING,1)}
        val uri=context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values)!!
        context.contentResolver.openOutputStream(uri)!!.use{instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG,100,it)}
        context.contentResolver.update(uri,ContentValues().apply{put(MediaStore.Images.Media.IS_PENDING,0)},null,null)
    }
    @Test fun directoryAndTimelineOnPhone(){
        val now=System.currentTimeMillis()
        val turn="qa-active-turn"
        peer.reference=true
        peer.active=true
        peer.directWriter=true
        while(peer.threads.length()>0)peer.threads.remove(0)
        listOf(
            Triple("p1","修复自动重连","waitingForApproval"),
            Triple("p1","重新设计手机界面","running"),
            Triple("p1","图片预览优化","idle"),
            Triple("p1","模型切换与权限设置","idle"),
            Triple("p2","首页布局优化","running"),
            Triple("p2","添加博客文章页面","idle"),
            Triple("p3","生成销售数据图表","waitingForUserInput"),
            Triple("p3","修复数据导入脚本","idle")
        ).forEachIndexed{i,(project,title,status)->
            val at=now-listOf(1,5,12,32,45,120,150,185)[i]*60000L
            val row=JSONObject().put("id","ui-$i").put("hostId","local").put("projectId",project)
                .put("title",title).put("status",status).put("updatedAt",java.time.Instant.ofEpochMilli(at).toString())
            if(i==0)row.put("lastTurnId",turn).put("lastTurnStatus","inProgress")
            if(i in listOf(2,3,7))row.put("lastTurnId","done-$i").put("lastTurnStatus","completed").put("lastTurnCompletedAt",at)
            peer.threads.put(row)
        }
        fun message(id:String,role:String,text:String)=JSONObject().put("id",id).put("turnId",turn)
            .put("key","$turn:$id").put("role",role).put("text",text).put("textComplete",true)
        fun patch(path:String,before:List<String>,after:List<String>)=buildString{
            appendLine(path)
            appendLine("@@ -1,${before.size} +1,${after.size} @@")
            before.forEach{appendLine("-$it")}
            after.forEach{appendLine("+$it")}
        }
        val changes=patch("src/Reconnect.kt",listOf("fun onNetworkAvailable() {","    connect()","}"),
            listOf("fun onNetworkAvailable() {","    if (connected) return","    retry?.cancel()","    socket?.cancel()",
                "    retry = scope.launch {","        delay(200)","        connect()","    }","}"))+
            patch("test/ReconnectTest.kt",listOf("fun reconnect() {","    assertConnected()","}"),
                listOf("fun reconnect() = runTest {","    disconnect()","    onNetworkAvailable()","    onNetworkAvailable()",
                    "    advanceTimeBy(200)","    runCurrent()","    assertConnected()","    assertEquals(1, attempts)","}"))
        while(peer.messages.length()>0)peer.messages.remove(0)
        peer.messages.put(message("user","user","切回 Wi-Fi 后一直连不上，帮我修一下，再跑一次重连测试。").put("createdAt",now-120000L))
        peer.messages.put(message("reply","assistant","已更新重连逻辑，等你确认后运行测试。").put("createdAt",now-60000L))
        peer.messages.put(message("check","tool","切换网络后仍在等待旧连接超时").put("type","mcpToolCall")
            .put("title","排查连接状态").put("durationMs",2000L).put("status","completed"))
        peer.messages.put(message("edit","tool",changes).put("type","fileChange").put("title","文件修改").put("status","completed"))
        val command="Set-Location C:\\Projects\\Pocket\nnpm run test:reconnect"
        val params=JSONObject().put("threadId","ui-0").put("turnId",turn).put("cwd","C:\\Projects\\Pocket")
            .put("command",command).put("reason","运行重连测试").put("availableDecisions",JSONArray(listOf("accept","decline")))
        peer.pendingByThread["ui-0"]=JSONArray().put(JSONObject().put("id","timeline-review").put("requestVersion","timeline-v1")
            .put("method","item/commandExecution/requestApproval").put("params",params))
        compose.runOnUiThread{model.renameComputer(peer.profile.getString("hostId"),"工作电脑");model.notice=null;model.refresh()}
        until{model.connected&&model.threads.size==8&&model.threads.any{it.optString("id")=="ui-0"&&threadActivity(it)==ThreadActivity.APPROVAL}}
        compose.onNodeWithText("codex_android").assertIsDisplayed()
        val pending=compose.onNodeWithContentDescription("修复自动重连，等待审批").assertIsDisplayed()
        shot("A-工作空间")
        pending.performClick()
        until{!model.loadingThread&&model.snapshot?.optJSONObject("thread")?.optString("id")=="ui-0"&&model.snapshot?.optJSONArray("requests")?.length()==1}
        compose.onNodeWithContentDescription("收起执行过程").assertIsDisplayed()
        compose.onNodeWithText("2 秒").assertIsDisplayed()
        compose.onNodeWithText("文件修改 · 2 个文件").assertIsDisplayed()
        compose.onNodeWithText("+18").assertIsDisplayed()
        compose.onNodeWithText("−6").assertIsDisplayed()
        val review=compose.onNodeWithText("查看并审批").assertIsDisplayed()
        shot("A2-执行时间线")
        compose.onNodeWithContentDescription("收起执行过程").performClick()
        compose.onNodeWithText("2 秒").assertDoesNotExist()
        compose.onNodeWithContentDescription("展开执行过程").performClick()
        compose.onNodeWithText("2 秒").assertIsDisplayed()
        review.performClick()
        compose.onNodeWithTag("full-terminal-command").assertIsDisplayed().assertTextEquals(command)
            .assertTextContains("npm run test:reconnect",substring=true)
        compose.onNodeWithText("本次会话允许").assertDoesNotExist()
        Assert.assertFalse(peer.calls.any{it.optString("action")=="approval.respond"})
        val accept=compose.onNodeWithTag("accept-command-once").assertIsDisplayed()
        if(!androidx.compose.ui.test.isEnabled().matches(accept.fetchSemanticsNode()))compose.onNodeWithTag("command-review").performTouchInput{swipeUp()}
        accept.assertIsEnabled().performClick()
        until{!model.loadingThread&&!model.busy&&model.pendingOperation==null&&model.snapshot?.optJSONArray("requests")?.length()==0&&
            peer.calls.any{it.optString("action")=="approval.respond"}}
        val sent=peer.calls.single{it.optString("action")=="approval.respond"}.getJSONObject("args")
        Assert.assertEquals("ui-0",sent.getString("threadId"))
        Assert.assertEquals("timeline-review",sent.getString("requestId"))
        Assert.assertEquals("timeline-v1",sent.getString("requestVersion"))
        Assert.assertEquals("accept",sent.getString("decision"))
        Assert.assertNull(model.error)
        compose.onNodeWithText("审批详情").assertDoesNotExist()
        compose.onNodeWithText("查看并审批").assertDoesNotExist()
    }
    @Test fun desktopProjectAliasesKeepNewChatsInsideTheirFolderAndShowEmptyProjects(){
        peer.projects.put(0,JSONObject().put("projectId","empty").put("title","YunqiPay"))
        peer.projects.put(1,JSONObject().put("projectId","box-old").put("canonicalProjectId","box-new").put("title","全能文件保管箱"))
        peer.projects.put(2,JSONObject().put("projectId","clean").put("title","C盘清理大师"))
        peer.projects.put(JSONObject().put("projectId","excel").put("title","excel逆向修复"))
        while(peer.threads.length()>0)peer.threads.remove(0)
        peer.threads.put(JSONObject().put("id","ui-drawing").put("projectId","box-new").put("title","创建骑车 SVG 动画").put("status","idle"))
        compose.runOnUiThread{model.refresh()};until{model.projects.size==4&&model.threads.size==1}
        compose.onNodeWithText("YunqiPay").assertIsDisplayed()
        compose.onNodeWithText("全能文件保管箱").performClick()
        compose.onNodeWithText("创建骑车 SVG 动画").assertDoesNotExist()
        compose.onNodeWithText("独立对话").assertDoesNotExist()
        // A desktop-created conversation arrives while the project is collapsed.
        peer.threads.put(JSONObject().put("id","ui-greeting").put("projectId","box-new").put("title","回应问候").put("status","idle"))
        compose.runOnUiThread{model.refresh()};until{model.threads.size==2}
        compose.onNodeWithText("回应问候").assertDoesNotExist()
        compose.onNodeWithText("全能文件保管箱").performClick()
        compose.onNodeWithText("回应问候").assertIsDisplayed()
        compose.onNodeWithText("创建骑车 SVG 动画").assertIsDisplayed()
        shot("project-membership-matches-desktop")
        // The visible project may switch to its canonical ID before the next thread reply.
        peer.threads.getJSONObject(1).put("projectId","box-old").put("canonicalProjectId","box-new")
        peer.projects.getJSONObject(1).put("projectId","box-new")
        compose.runOnUiThread{model.refresh()};until{model.projects[1].optString("projectId")=="box-new"&&model.threads[1].optString("projectId")=="box-old"}
        compose.onNodeWithText("全能文件保管箱").performClick()
        compose.onNodeWithText("回应问候").assertDoesNotExist()
        compose.onNodeWithText("独立对话").assertDoesNotExist()
        peer.threads.put(JSONObject().put("id","ui-independent").put("projectId",JSONObject.NULL).put("title","创建骑车 SVG 动画").put("status","idle"))
        compose.runOnUiThread{model.refresh()};until{model.threads.size==3}
        compose.onNodeWithTag("workspace-list-ALL").performScrollToNode(hasText("创建骑车 SVG 动画"))
        compose.onNodeWithText("创建骑车 SVG 动画").assertIsDisplayed()
        compose.onNodeWithText("回应问候").assertDoesNotExist()
        Assert.assertEquals(3,model.threads.size)
    }
    @Test fun projectMembershipNeverGuessesByTitleOrCrossesHosts(){
        val project=JSONObject().put("projectId","box-old").put("canonicalProjectId","box-new").put("hostId","local")
        fun thread(projectId:Any)=JSONObject().put("projectId",projectId).put("hostId","local").put("title","同名会话")
        Assert.assertTrue(threadBelongsToProject(thread("box-new"),project))
        Assert.assertTrue(threadBelongsToProject(thread("box-old"),project))
        Assert.assertFalse(threadBelongsToProject(thread(JSONObject.NULL).put("canonicalProjectId","box-new"),project))
        Assert.assertFalse(threadBelongsToProject(thread("box-new").put("hostId","remote"),project))
        Assert.assertFalse(threadBelongsToProject(thread("different-project"),project))
        Assert.assertFalse(threadBelongsToProject(thread("different-project").put("canonicalProjectId",JSONObject.NULL),JSONObject(project.toString()).put("canonicalProjectId",JSONObject.NULL)))
        Assert.assertFalse(threadBelongsToProject(thread("different-project"),JSONObject().put("projectId",JSONObject.NULL)))
    }
    @Test fun workspaceFiltersFollowUpdatesWithoutOpeningConversations(){
        peer.threads.getJSONObject(1).put("status","waitingForApproval")
        peer.threads.getJSONObject(2).put("status","waitingForUserInput")
        compose.runOnUiThread{model.refresh()}
        until{model.threads.any{it.optString("id")=="ui-1"&&threadActivity(it)==ThreadActivity.APPROVAL}}
        compose.onNodeWithContentDescription("筛选运行中对话").performClick()
        compose.onNodeWithText("修复自动重连").assertIsDisplayed()
        compose.onNodeWithText("重新设计手机界面").assertDoesNotExist()
        compose.onNodeWithText("个人网站").assertDoesNotExist()
        shot("redesign-running-filter")
        peer.threads.getJSONObject(0).put("status","idle");peer.publish()
        until{model.threads.any{it.optString("id")=="ui-0"&&threadActivity(it)==ThreadActivity.IDLE}}
        compose.onNodeWithText("暂无运行中的对话").assertIsDisplayed()
        Assert.assertNull(model.selected)
        compose.onNodeWithContentDescription("筛选待我处理对话").assertTextContains("2").performClick()
        compose.onNodeWithContentDescription("重新设计手机界面，等待审批").assertIsDisplayed()
        compose.onNodeWithContentDescription("图片预览优化，等待回答").assertIsDisplayed()
        shot("pending-workspace")
        compose.onNodeWithContentDescription("展开搜索").performClick()
        compose.onNodeWithContentDescription("搜索项目或对话").performTextInput("没有匹配")
        compose.onNodeWithText("没有找到相关对话").assertIsDisplayed()
        compose.onNodeWithText("换个关键词或筛选试试。").assertIsDisplayed()
        shot("search-empty-keyboard")
        val ime=ViewCompat.getRootWindowInsets(compose.activity.window.decorView)!!.getInsets(WindowInsetsCompat.Type.ime()).bottom
        Assert.assertTrue("Search keyboard should be visible",ime>0)
        val viewportBottom=compose.activity.window.decorView.height-ime
        assertTextFullyAboveKeyboard("没有找到相关对话",viewportBottom)
        assertTextFullyAboveKeyboard("换个关键词或筛选试试。",viewportBottom)
        compose.onNodeWithContentDescription("清空搜索").performClick()
        compose.onNodeWithContentDescription("收起搜索").performClick()
        compose.onNodeWithContentDescription("筛选全部对话").performClick()
        compose.onNodeWithText("图片预览优化").assertIsDisplayed()
        compose.runOnUiThread{model.updateAppearance("dark")}
        shot("redesign-workspace-dark")
    }
    @Test fun completedChatsAreNewestFirstSearchableAndReopenTheOriginalThread(){
        val now=System.currentTimeMillis()
        fun finish(index:Int,at:Long)=peer.threads.getJSONObject(index).put("status","idle")
            .put("lastTurnStatus","completed").put("lastTurnId","done-$index").put("lastTurnCompletedAt",at)
        finish(1,now-3600_000)
        finish(6,now-60_000)
        finish(8,now-COMPLETION_WINDOW_MS).put("updatedAt",now)
        peer.threads.getJSONObject(2).put("status","interrupted")
        compose.runOnUiThread{model.refresh()}
        until{model.threads.count{it.recentCompletionAt(System.currentTimeMillis())!=null}==2}
        val tab=compose.onNodeWithContentDescription("筛选刚完成对话")
        tab.assertTextContains("2").performClick().assertIsSelected()
        compose.onNodeWithText("最近 24 小时").assertIsDisplayed()
        compose.onNodeWithText("生成销售数据图表").assertDoesNotExist()
        compose.onNodeWithText("图片预览优化").assertDoesNotExist()
        compose.onNodeWithText("模型切换与访问权限设置").assertDoesNotExist()
        fun top(title:String)=compose.onNodeWithText(title).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        Assert.assertTrue(top("添加博客文章页面")<top("重新设计手机界面"))
        finish(0,now);peer.publish()
        until{model.hasUnseenCompletion(peer.threads.getJSONObject(0))}
        tab.assertTextContains("3")
        Assert.assertTrue(top("修复自动重连")<top("添加博客文章页面"))
        shot("just-completed")
        compose.onNodeWithContentDescription("展开搜索").performClick()
        compose.onNodeWithContentDescription("搜索项目或对话").performTextInput("个人网站")
        tab.assertTextContains("1")
        compose.onNodeWithText("添加博客文章页面").assertIsDisplayed()
        compose.onNodeWithText("修复自动重连").assertDoesNotExist()
        compose.onNodeWithContentDescription("收起搜索").performClick()
        compose.onNodeWithText("修复自动重连").performClick()
        until{model.selected?.optString("id")=="ui-0" && !model.loadingThread}
        compose.onNodeWithContentDescription("返回项目").performClick()
        tab.assertIsSelected().assertTextContains("3")
        Assert.assertFalse(model.hasUnseenCompletion(peer.threads.getJSONObject(0)))
        compose.onNodeWithText("修复自动重连").performClick()
        until{!model.loadingThread}
        compose.onNodeWithContentDescription("聊天输入框").performTextInput("接着检查网络")
        compose.onNodeWithContentDescription("发送").assertIsEnabled().performClick()
        until{model.pendingOperation==null && peer.calls.any{it.optString("action")=="message.send"}}
        val sent=peer.calls.single{it.optString("action")=="message.send"}.getJSONObject("args")
        Assert.assertEquals("ui-0",sent.getString("threadId"));Assert.assertEquals("接着检查网络",sent.getString("text"))
        peer.threads.getJSONObject(0).put("status","running").put("lastTurnStatus","inProgress").put("lastTurnId","next")
        peer.publish();until{threadActivity(model.threads.first())==ThreadActivity.RUNNING}
        compose.onNodeWithContentDescription("返回项目").performClick()
        tab.assertIsSelected().assertTextContains("2")
        compose.onNodeWithText("修复自动重连").assertDoesNotExist()
        compose.onNodeWithContentDescription("筛选运行中对话").performClick()
        compose.onNodeWithText("修复自动重连").assertIsDisplayed()
        finish(0,System.currentTimeMillis()).put("lastTurnId","next");peer.publish()
        until{threadActivity(model.threads.first())==ThreadActivity.IDLE}
        tab.assertTextContains("3").performClick()
        Assert.assertTrue(top("修复自动重连")<top("添加博客文章页面"))
        compose.onNodeWithContentDescription("工作空间选项").performClick()
        compose.onNodeWithText("已归档").performClick()
        compose.onNodeWithContentDescription("筛选全部对话").assertIsSelected()
        tab.assertDoesNotExist()
        compose.onNodeWithContentDescription("工作空间选项").performClick()
        compose.onNodeWithText("返回全部对话").performClick()
        compose.onNodeWithContentDescription("筛选全部对话").assertIsSelected()
        tab.performClick().assertIsSelected()
        compose.onNodeWithText("修复自动重连").assertIsDisplayed()
    }
    @Test fun petTracksWorkApprovalAndRealCompletionWithoutSendingAnything() {
        val prefs = PetOptions.prefs(context)
        val previousMotion = prefs.getBoolean(PetOptions.MOTION,true)
        val previousShown = prefs.getBoolean(PetOptions.IN_APP,true)
        prefs.edit().putBoolean(PetOptions.IN_APP,true).putBoolean(PetOptions.MOTION,true).commit()
        val header=compose.onNodeWithTag("pet-header")
        fun expect(label:String){
            compose.waitUntil(8000){compose.onAllNodesWithContentDescription("口袋猫，$label").fetchSemanticsNodes().isNotEmpty()}
        }
        fun set(i:Int,value:String){
            val row=peer.threads.getJSONObject(i)
            row.put("status",value)
            if(value=="idle") row.put("lastTurnStatus","cancelled") else row.remove("lastTurnStatus")
        }
        try {
            expect("正在工作")
            header.performClick()
            compose.onNodeWithTag("pet-portrait").assertIsDisplayed()
            shot("pet-work")
            set(0,"idle")
            compose.runOnUiThread{model.refresh()}
            expect("休息中");shot("pet-sleep")
            set(0,"running");set(1,"running");set(5,"running")
            compose.runOnUiThread{model.refresh()}
            expect("3 个任务进行中");shot("pet-busy")
            set(1,"waitingForApproval")
            compose.runOnUiThread{model.refresh()}
            expect("1 个等待处理")
            compose.onNodeWithText("2 个运行中 · 1 个等待处理").assertIsDisplayed()
            shot("pet-wait")
            set(0,"idle");set(1,"systemError");set(5,"idle")
            compose.runOnUiThread{model.refresh()}
            expect("1 个任务出错");shot("pet-error")
            set(1,"running")
            compose.runOnUiThread{model.refresh()}
            expect("正在工作")
            peer.threads.getJSONObject(1).put("status","idle").put("lastTurnStatus","completed")
                .put("lastTurnId","pet-success").put("lastTurnCompletedAt",System.currentTimeMillis()+2000)
            compose.runOnUiThread{model.refresh()}
            expect("任务完成啦");shot("pet-done")
            compose.onNodeWithText("查看刚完成的对话").performClick()
            until{model.selected?.optString("id")=="ui-1" && !model.loadingThread}
            compose.onNodeWithContentDescription("返回项目").performClick()
            set(0,"running");set(5,"running")
            compose.runOnUiThread{model.refresh()}
            expect("2 个任务进行中");shot("pet-header")
            header.performClick()
            compose.onNodeWithText("查看任务动态").performClick()
            compose.onNodeWithText("任务动态").assertIsDisplayed()
            compose.onNodeWithContentDescription("返回工作空间").performClick()
            header.performClick()
            compose.onNodeWithText("桌面悬浮").performScrollTo().performClick()
            compose.onNodeWithText("开启桌面悬浮？").assertIsDisplayed()
            compose.onNodeWithText("取消").performClick()
            Assert.assertFalse(PetOptions.active(context))
            compose.onNodeWithText("播放动作").performScrollTo().performClick()
            compose.onNodeWithText("播放动作").assertIsOff()
            compose.onNodeWithText("在工作空间显示").performScrollTo().performClick()
            header.assertDoesNotExist()
            Assert.assertFalse(prefs.getBoolean(PetOptions.IN_APP,true))
            compose.onNodeWithText("播放动作").assertIsOff()
            compose.onNodeWithText("完成").performClick()
            compose.onNodeWithContentDescription("打开设置").performClick()
            compose.onNodeWithText("口袋猫").performScrollTo().performClick()
            compose.onNodeWithText("在工作空间显示").performScrollTo().performClick()
            compose.onNodeWithText("完成").performClick()
            compose.onNodeWithContentDescription("返回工作空间").performClick()
            header.assertIsDisplayed()
            Assert.assertFalse(peer.calls.any{it.optString("action") in setOf("message.send","approval.respond")})
        } finally {
            prefs.edit().putBoolean(PetOptions.IN_APP,previousShown).putBoolean(PetOptions.MOTION,previousMotion).commit()
        }
    }

    @Test fun chatPetRespondsLocallyAndProtectsDraft() {
        val prefs=PetOptions.prefs(context)
        val motion=prefs.getBoolean(PetOptions.MOTION,true)
        val shown=prefs.getBoolean(PetOptions.IN_APP,true)
        try {
            prefs.edit().putBoolean(PetOptions.IN_APP,true).putBoolean(PetOptions.MOTION,false).commit()
            peer.active=true
            peer.directWriter=true
            peer.threads.getJSONObject(0).put("status","running")
            chat()
            val cat=compose.onNodeWithTag("chat-pet")
            cat.assertIsDisplayed().assertHasClickAction()
            compose.onNodeWithTag("pet-header").assertDoesNotExist()
            shot("chat-pet-work")
            val draft="保留这条草稿"
            compose.runOnUiThread{model.draft=draft}
            cat.performClick()
            compose.onNodeWithTag("chat-pet-portrait").assertIsDisplayed().performClick()
            compose.onNodeWithText("呼噜呼噜，再摸一下好不好？").assertIsDisplayed()
            compose.onNodeWithText("喂小鱼").performScrollTo().performClick()
            compose.onNodeWithText("啊呜！小鱼干真香。").assertIsDisplayed()
            shot("chat-pet-fish")
            compose.onNodeWithText("击个掌").performScrollTo().performClick()
            compose.onNodeWithText("啪！我们真有默契。").assertIsDisplayed()
            compose.onNodeWithTag("chat-pet-close").performClick()
            cat.assertIsDisplayed()
            compose.onNodeWithContentDescription("聊天输入框").performClick()
            compose.waitUntil(5000){compose.onAllNodesWithTag("chat-pet").fetchSemanticsNodes().isEmpty()}
            shot("chat-pet-keyboard")
            androidx.test.espresso.Espresso.closeSoftKeyboard()
            compose.waitUntil(5000){compose.onAllNodesWithTag("chat-pet").fetchSemanticsNodes().isNotEmpty()}
            cat.assertIsDisplayed()
            prefs.edit().putBoolean(PetOptions.IN_APP,false).commit()
            compose.waitUntil(5000){compose.onAllNodesWithTag("chat-pet").fetchSemanticsNodes().isEmpty()}
            compose.onNodeWithContentDescription("打开模型与权限设置面板").assertIsDisplayed()
            prefs.edit().putBoolean(PetOptions.IN_APP,true).commit()
            compose.waitUntil(5000){compose.onAllNodesWithTag("chat-pet").fetchSemanticsNodes().isNotEmpty()}
            compose.runOnUiThread{Assert.assertEquals(draft,model.draft)}
            Assert.assertFalse(peer.calls.any{it.optString("action") in setOf("message.send","approval.respond","thread.settings.update")})
        } finally {
            prefs.edit().putBoolean(PetOptions.IN_APP,shown).putBoolean(PetOptions.MOTION,motion).commit()
        }
    }

    @Test fun chatPetUsesOnlyTheOpenConversationForActionAndCompletion() {
        val now=System.currentTimeMillis()
        fun row(id:String,status:String)=JSONObject().put("id",id).put("status",status)
        val current=row("opened","idle")
        val other=row("other","running")
        val done=row("other-done","idle").put("lastTurnStatus","completed").put("pocketCompletion",JSONObject().put("at",now))
        val catalog=listOf(current,other,done,row("pending","waitingForApproval"))
        fun mood(activity:ThreadActivity,availability:String="available")=
            conversationPetReport(current,activity,catalog,availability,now).mood(now)
        Assert.assertEquals(PetMood.SLEEP,mood(ThreadActivity.IDLE))
        Assert.assertEquals(PetMood.WAIT,mood(ThreadActivity.INPUT))
        Assert.assertEquals(PetMood.WAIT,mood(ThreadActivity.APPROVAL))
        Assert.assertEquals(PetMood.ERROR,mood(ThreadActivity.ERROR))
        Assert.assertEquals(PetMood.BUSY,mood(ThreadActivity.RUNNING))
        Assert.assertEquals(PetMood.WORK,mood(ThreadActivity.RUNNING,"pending"))
        other.put("archived",true)
        Assert.assertEquals(PetMood.WORK,mood(ThreadActivity.RUNNING))
        current.put("lastTurnStatus","completed").put("pocketCompletion",JSONObject().put("at",now))
        Assert.assertEquals(PetMood.DONE,mood(ThreadActivity.IDLE))
        current.put("lastTurnStatus","interrupted")
        Assert.assertEquals(PetMood.SLEEP,mood(ThreadActivity.IDLE))
        current.put("runtimeInvalidated",true)
        Assert.assertEquals(PetMood.SYNC,mood(ThreadActivity.RUNNING))
    }

    @Test fun petOnlyCountsVerifiedCurrentWork() {
        val now=System.currentTimeMillis()
        val reader=PetTaskReader()
        fun row(id:String,status:String)=JSONObject().put("id",id).put("status",status)
        fun report(vararg records:JSONObject, partial:Boolean=false): PetReport {
            val reply=JSONObject().put("threads",JSONArray(records.toList()))
                .put("pinnedThreads",JSONArray(records.take(1)))
            if(partial) reply.put("runtimeStatus",JSONObject().put("availability","partial"))
            return reader.read(reply,now)
        }
        Assert.assertEquals(PetMood.SLEEP,report(row("1","idle")).mood(now))
        Assert.assertEquals(PetMood.SYNC,report(row("1","idle"),partial=true).mood(now))
        Assert.assertEquals(PetMood.WORK,report(row("1","running"),row("2","running").put("archived",true)).mood(now))
        Assert.assertEquals(PetMood.BUSY,report(row("1","running"),row("2","active")).mood(now))
        Assert.assertEquals(PetMood.WAIT,report(row("1","waitingForUserInput"),row("2","active")).mood(now))
        Assert.assertEquals(PetMood.SLEEP,report(row("2","idle").put("lastTurnStatus","interrupted")).mood(now))
        for (stop in listOf("cancelled","stopped","interrupted")) {
            report(row("1","running"))
            Assert.assertEquals(PetMood.SLEEP,report(row("1",stop)).mood(now))
        }
        Assert.assertEquals(PetMood.ERROR,report(row("1","failed")).mood(now))
        Assert.assertEquals(PetMood.SYNC,report(row("1","unknown")).mood(now))
        val done=report(row("1","idle").put("lastTurnCompletedAt",now).put("lastTurnStatus","completed"))
        Assert.assertEquals(PetMood.DONE,done.mood(now))
        Assert.assertEquals(PetMood.SLEEP,done.mood(now+PET_CELEBRATION_MS))
        Assert.assertEquals(PetMood.OFFLINE,done.copy(offline=true).mood(now))
        Assert.assertEquals(PetMood.SYNC,reader.read(JSONObject(),now).mood(now))
    }

    @Test fun petUsesLocalTimeForSmallClockDifferences() {
        val now = 1_798_630_000_000L
        fun response(end: Long, outcome: String = "completed") = JSONObject().put("threads",
            JSONArray().put(JSONObject().put("id","clock").put("status","idle")
                .put("lastTurnStatus",outcome).put("lastTurnId","completed-turn").put("lastTurnCompletedAt",end)))
        val sample = listOf(-1000L, 0L, 1L, 1000L, 5000L)
        val actual = sample.map { PetTaskReader().read(response(now+it),now).mood(now) }
        Assert.assertEquals(sample.map { PetMood.DONE },actual)
        val reader = PetTaskReader()
        val early = response(now + 1000)
        val task = early.getJSONArray("threads").getJSONObject(0)
        task.put("pocketCompletion",observedCompletion(null,task,now))
        Assert.assertEquals(now+1000,task.recentCompletionAt(now))
        Assert.assertEquals(now,task.petCompletionAt(now))
        reader.read(early,now)
        Assert.assertEquals(PetMood.DONE,reader.read(early,now+29_999).mood(now+29_999))
        Assert.assertEquals(PetMood.SLEEP,reader.read(early,now+30_000).mood(now+30_000))
        Assert.assertEquals(PetMood.SLEEP,reader.read(response(now-31_000),now).mood(now))
        Assert.assertEquals(PetMood.SLEEP,reader.read(response(now+60_000),now).mood(now))
        Assert.assertEquals(PetMood.SLEEP,reader.read(response(now+500,"cancelled"),now).mood(now))
    }

    @Test fun sourceLabelsInCompletedListFollowThemeAndTextSize() {
        val now = System.currentTimeMillis()
        val longName = "warehouse_operations_mobile_release_qa_android"
        peer.projects.getJSONObject(2).put("title", longName)
        fun finish(index: Int, title: String, project: Any, cwd: String? = null) {
            peer.threads.getJSONObject(index).put("title", title).put("projectId", project).put("cwd", cwd)
                .put("status", "idle").put("lastTurnStatus", "completed").put("lastTurnId", "source-$index")
                .put("lastTurnCompletedAt", now - (1 + index * 11) * 60_000L)
        }
        finish(0, "整理本周的产品反馈", JSONObject.NULL)
        finish(1, "设计手机端 UI 改版方案供选择", "p1")
        finish(2, "审查全站 UI 并提出改进建议", "p2")
        finish(3, "核对投标承诺与需求规格功能差缺口", JSONObject.NULL)
        finish(4, "优化页面配色与布局", "p3")
        finish(5, "导出上月销售数据", JSONObject.NULL, "/workspace/报表/十二月")
        finish(6, "检查归档记录", "missing-project")
        compose.runOnUiThread { model.refresh() }
        until { model.threads.count { it.recentCompletionAt(System.currentTimeMillis()) != null } == 7 &&
            model.projects.any { it.label() == longName } }
        compose.onNodeWithContentDescription("筛选刚完成对话").performClick().assertIsSelected()
        fun checkSources() {
            compose.onNode(hasText("整理本周的产品反馈") and hasText("独立对话")).assertIsDisplayed()
            compose.onNode(hasText("设计手机端 UI 改版方案供选择") and hasText("codex_android")).assertIsDisplayed()
        }
        checkSources()
        shot("sources-light")
        compose.runOnUiThread { model.updateAppearance("dark") }
        checkSources()
        shot("sources-dark")
        compose.runOnUiThread { testFontScale = 1.5f; model.updateAppearance("light") }
        checkSources()
        shot("sources-large")
        compose.onNodeWithTag("workspace-list-COMPLETED").performScrollToIndex(5)
        compose.onNode(hasText("检查归档记录") and hasText("项目名未知")).assertIsDisplayed()
        shot("sources-details")
    }

    @Test fun completionSourcesSeparateProjectsDirectoriesAndIndependentChats(){
        val now=System.currentTimeMillis()
        fun finish(i:Int,title:String,id:Any,cwd:String?=null){
            peer.threads.getJSONObject(i).put("title",title).put("projectId",id).put("cwd",cwd)
                .put("status","idle").put("lastTurnStatus","completed").put("lastTurnId","demo-$i")
                .put("lastTurnCompletedAt",now-(i+1)*1200000L)
        }
        peer.projects.getJSONObject(0).put("title","商城").put("path","/workspace/华东/商城").put("canonicalProjectId","canonical-1")
        peer.projects.getJSONObject(1).put("title","商城").put("path","/workspace/华南/商城")
        finish(0,"核对订单导出结果","canonical-1")
        finish(1,"核对订单导出结果","p2")
        finish(2,"整理本周的访谈笔记",JSONObject.NULL,"C:\\Users\\tester\\产品研究\\访谈")
        finish(3,"补充开票页面的测试用例","p1")
        finish(4,"准备明天的评审",JSONObject.NULL,"/Users/tester/Documents/Codex/2026-12-12/new-chat")
        finish(5,"按月份汇总不同地区的销售数据并制作趋势图","p3")
        compose.runOnUiThread{model.refresh()}
        until{model.threads.count{it.recentCompletionAt(System.currentTimeMillis())!=null}==6 && model.projects.first().label()=="商城"}
        val tab=compose.onNodeWithContentDescription("筛选刚完成对话")
        val picker=compose.onNodeWithContentDescription("按来源筛选")
        val list=compose.onNodeWithTag("workspace-list-COMPLETED")
        fun choose(name:String,count:Int){
            list.performScrollToIndex(0)
            picker.assertIsDisplayed().performClick()
            compose.onNode(hasText(name) and hasAnyAncestor(isPopup())).assertTextContains("$count").performClick()
        }
        tab.assertTextContains("6").performClick().assertIsSelected()
        compose.onNode(hasText("核对订单导出结果") and hasText("商城 · 华东")).assertIsDisplayed()
        compose.onNode(hasText("核对订单导出结果") and hasText("商城 · 华南")).assertIsDisplayed()
        compose.onNodeWithText("tester",substring=true).assertDoesNotExist()
        shot("workspace-sources")
        picker.assertIsDisplayed().performClick();shot("workspace-source-menu")
        compose.onNode(hasText("商城 · 华南") and hasAnyAncestor(isPopup())).assertTextContains("1").performClick()
        tab.assertTextContains("1");compose.onNodeWithText("核对订单导出结果").performClick()
        until{model.selected?.optString("id")=="ui-1" && !model.loadingThread}
        compose.onNodeWithTag("chat-source",useUnmergedTree=true).assertTextEquals("商城 · 华南")
        compose.onNodeWithContentDescription("返回项目").performClick()
        tab.assertIsSelected().assertTextContains("1");picker.assertTextContains("商城 · 华南")
        choose("商城 · 华东",2);tab.assertTextContains("2")
        compose.onNodeWithText("补充开票页面的测试用例").assertIsDisplayed()
        choose("独立对话",1);compose.onNodeWithText("准备明天的评审").assertIsDisplayed()
        choose("全部来源",6);tab.assertTextContains("6")
        list.performScrollToNode(hasText("整理本周的访谈笔记"))
        compose.onNodeWithText("整理本周的访谈笔记").assertTextContains("目录 · 产品研究 / 访谈").performTouchInput{longClick()}
        compose.onNodeWithText("查看来源").performClick()
        compose.onNodeWithText("C:\\Users\\tester\\产品研究\\访谈").assertIsDisplayed()
        compose.onNodeWithText("完成").performClick()
        compose.onNodeWithContentDescription("展开搜索").performClick()
        compose.onNodeWithContentDescription("搜索项目或对话").performTextInput("产品研究")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        tab.assertTextContains("1");compose.onNodeWithContentDescription("筛选全部对话").assertTextContains("1")
        compose.onNodeWithText("整理本周的访谈笔记").performClick()
        until{model.selected?.optString("id")=="ui-2" && !model.loadingThread}
        Assert.assertTrue(model.selected!!.isNull("projectId"))
        compose.onNodeWithTag("chat-source",useUnmergedTree=true).assertTextEquals("目录 · 产品研究 / 访谈")
        compose.onNodeWithContentDescription("返回项目").performClick()
        compose.onNodeWithContentDescription("收起搜索").performClick()
        choose("目录 · 产品研究 / 访谈",1)
        peer.threads.getJSONObject(2).put("status","running").put("lastTurnStatus","inProgress")
        compose.runOnUiThread{model.refresh()}
        until{threadActivity(model.threads[2])==ThreadActivity.RUNNING}
        tab.assertTextContains("5");picker.assertTextContains("全部来源")
        compose.runOnUiThread{model.updateAppearance("dark");testFontScale=1.5f}
        picker.assertIsDisplayed().assertHasClickAction();shot("workspace-sources-dark-large")
        Assert.assertFalse(peer.calls.any{it.optString("action") in setOf("message.send","thread.create","thread.rename")})
    }

    @Test fun themeAndScaleMatrixKeepsLargeDirectoryAndComposerTappable(){
        val now=System.currentTimeMillis()
        for (i in 10 until 183) peer.threads.put(JSONObject().put("id","ui-$i").put("projectId",if(i%2==0)"p1" else "p2")
            .put("title","订单导出核对 · 任务 $i").put("status","idle").put("lastTurnStatus","completed")
            .put("lastTurnId","demo-$i").put("lastTurnCompletedAt",now-i*1000L))
        peer.settings.put("model","gpt-6.1-sol-a-very-long-model-name-for-layout")
        compose.runOnUiThread{model.renameComputer(peer.profile.getString("hostId"),"用于开发和设计验收的工作电脑");model.notice=null;model.refresh()}
        until{model.threads.size==183}
        fun variants(checks:(String)->Unit){
            for(scale in listOf(1f,1.3f,1.5f)) for(theme in listOf("light","dark")){
                compose.runOnUiThread{testFontScale=scale;model.updateAppearance(theme)}
                compose.waitForIdle();checks("$theme-${(scale*10).toInt()}")
            }
        }
        fun action(label:String){
            val item=compose.onNodeWithContentDescription(label).assertIsDisplayed().assertHasClickAction().fetchSemanticsNode()
            val bounds=item.layoutInfo.coordinates.boundsInWindow()
            val min=48*context.resources.displayMetrics.density-1
            Assert.assertTrue("$label: $bounds",bounds.width>=min && bounds.height>=min)
        }
        compose.onNodeWithContentDescription("筛选刚完成对话").assertTextContains("173").performClick()
        variants{key->
            for(label in listOf("全部","运行中","待我处理","刚完成")){
                action("筛选${label}对话")
                compose.onNodeWithText(label,useUnmergedTree=true).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult){op->
                    val result=mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                    Assert.assertTrue(op(result));Assert.assertEquals(1,result.single().lineCount);Assert.assertFalse(result.single().hasVisualOverflow)
                }
            }
            action("新建对话");action("快速切换电脑");action("展开搜索");action("按来源筛选")
            for(label in listOf("项目列表","查看任务动态","打开工作空间工具","打开设置"))action(label)
            compose.onNodeWithContentDescription("筛选全部对话").assertTextContains("183")
            shot("matrix-list-$key")
        }
        chat()
        variants{key->
            action("返回项目");action("对话更多操作");action("打开模型与权限设置面板");action("发送")
            shot("matrix-chat-$key")
        }
    }
    @Test fun largeTextSearchKeepsFeedbackAndFiltersAboveTheKeyboard(){
        compose.runOnUiThread{testFontScale=1.5f}
        compose.onNodeWithContentDescription("展开搜索").performClick()
        compose.onNodeWithContentDescription("搜索项目或对话").performTextInput("没有匹配")
        compose.onNodeWithText("没有找到相关对话").assertIsDisplayed()
        compose.onNodeWithText("换个关键词或筛选试试。").assertIsDisplayed()
        // The system IME animation finishes independently of Compose idleness.
        // Keep the real-keyboard assertions below; wait for its actual insets.
        until{ViewCompat.getRootWindowInsets(compose.activity.window.decorView)?.getInsets(WindowInsetsCompat.Type.ime())?.bottom?.let{it>0}==true}
        val ime=ViewCompat.getRootWindowInsets(compose.activity.window.decorView)!!.getInsets(WindowInsetsCompat.Type.ime()).bottom
        Assert.assertTrue("Search keyboard must be visible",ime>0)
        compose.onNodeWithContentDescription("查看任务动态").assertDoesNotExist()
        val viewportBottom=compose.activity.window.decorView.height-ime
        shot("large-text-search-keyboard")
        for(label in listOf("筛选全部对话","筛选运行中对话","筛选待我处理对话","筛选刚完成对话")){
            val bounds=compose.onNodeWithContentDescription(label).assertIsDisplayed().assertHasClickAction().fetchSemanticsNode().layoutInfo.coordinates.boundsInWindow()
            Assert.assertTrue("Filter must remain tappable above IME: $label $bounds",bounds.height>=48*context.resources.displayMetrics.density&&bounds.bottom<=viewportBottom)
        }
        for(label in listOf("全部","运行中","待我处理","刚完成")){
            compose.onNodeWithText(label,useUnmergedTree=true).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult){action->
                val layouts=mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                Assert.assertTrue(action(layouts))
                Assert.assertEquals("Filter label should fit at 1.5x font: $label",1,layouts.single().lineCount)
                val layout=layouts.single()
                Assert.assertFalse("Filter label must not overflow: $label, size=${layout.size}, text=${layout.multiParagraph.width}x${layout.multiParagraph.height}, widthOverflow=${layout.didOverflowWidth}, heightOverflow=${layout.didOverflowHeight}",layout.hasVisualOverflow)
            }
        }
        assertTextFullyAboveKeyboard("没有找到相关对话",viewportBottom)
        assertTextFullyAboveKeyboard("换个关键词或筛选试试。",viewportBottom)
        compose.onNodeWithContentDescription("收起搜索").performClick()
        compose.onNodeWithContentDescription("展开搜索").assertIsDisplayed()
    }
    @Test fun projectNameSearchFindsTheSameTasksInWorkspaceAndActivity(){
        peer.projects.getJSONObject(0).put("title","商城")
        peer.threads.getJSONObject(0).put("title","修复支付")
        peer.threads.getJSONObject(1).put("title","等待核对账单").put("status","waitingForApproval")
        peer.threads.getJSONObject(2).put("projectId",JSONObject.NULL).put("title","商城独立任务").put("status","waitingForUserInput")
        compose.runOnUiThread{model.refresh()}
        until{model.projects.first().label()=="商城"&&model.threads.first().label()=="修复支付"}
        val projects=compose.onNodeWithContentDescription("项目列表")
        val activity=compose.onNodeWithContentDescription("查看任务动态")
        projects.assertIsDisplayed().assertIsSelected()
        compose.onNodeWithContentDescription("展开搜索").performClick()
        compose.onNodeWithContentDescription("搜索项目或对话").assertIsFocused().performTextInput(" 商城 ")
        closeKeyboardForNavigation()
        compose.onNodeWithText("修复支付").assertIsDisplayed()
        compose.onNodeWithContentDescription("筛选运行中对话").assertTextContains("1").performClick()
        compose.onNodeWithText("修复支付").assertIsDisplayed()
        compose.onNodeWithContentDescription("筛选待我处理对话").assertTextContains("2").performClick()
        compose.onNodeWithText("等待核对账单").assertIsDisplayed()
        compose.onNodeWithTag("workspace-list-PENDING").performScrollToNode(hasText("商城独立任务"))
        compose.onNodeWithText("商城独立任务").assertIsDisplayed()
        activity.assertIsDisplayed().assertHasClickAction().performClick().assertIsSelected()
        compose.onNodeWithText("任务动态").assertIsDisplayed()
        compose.onNodeWithContentDescription("筛选全部对话").assertIsSelected()
        compose.onNodeWithContentDescription("展开搜索").performClick()
        compose.onNodeWithContentDescription("搜索项目或对话").assertIsFocused().performTextInput("商城")
        closeKeyboardForNavigation()
        compose.onNodeWithText("修复支付").assertIsDisplayed()
        compose.onNodeWithText("等待核对账单").assertIsDisplayed()
        compose.onNodeWithText("商城独立任务").assertIsDisplayed()
        compose.onNodeWithContentDescription("筛选运行中对话").assertTextContains("1").performClick()
        compose.onNodeWithText("修复支付").assertIsDisplayed()
        compose.onNodeWithText("等待核对账单").assertDoesNotExist()
        projects.assertIsDisplayed().assertHasClickAction().performClick().assertIsSelected()
        compose.onNodeWithContentDescription("搜索项目或对话").assertTextContains(" 商城 ")
        compose.onNodeWithContentDescription("筛选待我处理对话").assertIsSelected().assertTextContains("2")
        compose.onNodeWithText("商城独立任务").assertIsDisplayed()
        activity.assertIsDisplayed().performClick().assertIsSelected()
        compose.onNodeWithContentDescription("搜索项目或对话").assertTextContains("商城")
        compose.onNodeWithContentDescription("筛选运行中对话").assertIsSelected().assertTextContains("1")
        compose.onNodeWithText("修复支付").assertIsDisplayed()
        compose.onNodeWithContentDescription("筛选待我处理对话").assertTextContains("2").performClick()
        compose.onNodeWithText("等待核对账单").assertIsDisplayed()
        compose.onNodeWithText("商城独立任务").assertIsDisplayed()
        shot("project-search-task-activity")
        compose.onNodeWithContentDescription("搜索项目或对话").performTextReplacement("没有匹配")
        compose.onNodeWithText("没有找到相关对话").assertIsDisplayed()
        compose.onNodeWithContentDescription("筛选待我处理对话").assertTextContains("0")
        Assert.assertNull(model.selected)
        Assert.assertFalse(peer.calls.any{it.optString("action")=="message.send"})
    }
    @Test fun projectSearchNeverMatchesAnUnrelatedHostOrStandaloneThreadByProject(){
        val project=JSONObject().put("projectId","legacy").put("canonicalProjectId","current").put("hostId","local").put("title","商城")
        val thread=JSONObject().put("projectId","current").put("hostId","local").put("title","修复支付")
        val sources=WorkspaceSources(listOf(project.put("path","/workspace/shop")))
        fun matches(value:JSONObject,query:String)=sources.resolve(value).matches(value,query)
        Assert.assertTrue(matches(thread," 商城 "))
        val remote=JSONObject(thread.toString()).put("hostId","remote")
        Assert.assertFalse(matches(remote,"商城"))
        Assert.assertEquals("项目名未知",sources.resolve(remote).label)
        val independent=JSONObject(thread.toString()).put("projectId",JSONObject.NULL).put("membershipSource","desktop-projectless")
        Assert.assertFalse(matches(independent,"商城"));Assert.assertTrue(matches(independent,"支付"))
        Assert.assertEquals("独立对话",sources.resolve(independent).label)
        independent.put("cwd","/workspace/shop")
        Assert.assertEquals("目录 · shop",sources.resolve(independent).label)
        Assert.assertNull(sources.resolve(independent).project)
        Assert.assertFalse(matches(independent,"商城"));Assert.assertTrue(matches(independent,"SHOP"))
        Assert.assertNotEquals(sources.resolve(thread).key,sources.resolve(independent).key)
        Assert.assertFalse(matches(independent,"/workspace"))
    }
    @Test fun pendingWorkspaceLocatesMatchingLiveRequestAndKeepsTheFilterOnBack(){
        fun approval(id:String,command:String)=JSONObject().put("id",id).put("method","item/commandExecution/requestApproval")
            .put("params",JSONObject().put("command",command).put("cwd","/workspace/codex_android"))
        val approvalThread=peer.threads.getJSONObject(1).put("status","waitingForApproval")
        peer.threads.getJSONObject(2).put("status","waitingForUserInput")
        fun question(id:String)=JSONObject().put("id",id).put("method","item/tool/requestUserInput")
            .put("params",JSONObject().put("questions",JSONArray().put(JSONObject().put("id","scope").put("header","预览范围")
                .put("question","这次需要检查哪个页面？").put("options",JSONArray().put(JSONObject().put("label","工作空间").put("description","检查任务筛选"))))))
        peer.pendingByThread["ui-1"]=JSONArray().put(approval("resolved","已处理的命令").put("status","resolved"))
            .put(question("earlier-question")).put(approval("approval-first","npm run test:ui"))
            .also{array->repeat(5){array.put(approval("approval-$it","npm run test:case-$it"))}}
        peer.pendingByThread["ui-2"]=JSONArray().put(question("question-first"))
        compose.runOnUiThread{model.refresh()}
        until{model.threads.count{threadActivity(it).needsUserAction}==2}
        compose.onNodeWithContentDescription("筛选待我处理对话").assertTextContains("2").performClick()
        compose.onNodeWithContentDescription("重新设计手机界面，等待审批").performClick()
        until{!model.loadingThread&&model.snapshot?.optJSONObject("thread")?.optString("id")=="ui-1"}
        compose.onNodeWithText("npm run test:ui").assertIsDisplayed()
        compose.onNodeWithText("已处理的命令").assertDoesNotExist()
        compose.onNodeWithText("这次需要检查哪个页面？").assertIsNotDisplayed()
        shot("pending-approval-located")
        compose.onNodeWithTag("chat-history").performScrollToIndex(0)
        shot("pending-approval-scrolled")
        val history = compose.onNodeWithTag("chat-history").getUnclippedBoundsInRoot()
        val jump = compose.onNodeWithText("查看待处理（7）").getUnclippedBoundsInRoot()
        Assert.assertTrue("待处理入口不能盖住历史消息和交付文件", jump.top >= history.bottom)
        compose.onNodeWithText("查看待处理（7）").assertIsDisplayed().performClick()
        compose.onNodeWithText("npm run test:ui").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回项目").performClick()
        compose.onNodeWithContentDescription("筛选待我处理对话").assertIsSelected()
        compose.onNodeWithContentDescription("图片预览优化，等待回答").performClick()
        until{!model.loadingThread&&model.snapshot?.optJSONObject("thread")?.optString("id")=="ui-2"}
        compose.onNodeWithText("这次需要检查哪个页面？").assertIsDisplayed()
        compose.onNodeWithText("待回答").assertIsDisplayed()
        compose.onNodeWithText("回答问题").assertIsEnabled()
        shot("pending-question-located")
        compose.onNodeWithContentDescription("返回项目").performClick()
        approvalThread.put("status","idle");peer.pendingByThread.remove("ui-1");peer.publish("ui-1")
        until{model.threads.count{threadActivity(it).needsUserAction}==1}
        compose.onNodeWithContentDescription("筛选待我处理对话").assertIsSelected().assertTextContains("1")
        compose.onNodeWithText("重新设计手机界面").assertDoesNotExist()
        Assert.assertFalse("定位卡片不应提交审批、回复或指令",peer.calls.any{it.optString("action") in setOf("approval.respond","message.send")})
    }
    @Test fun stalePendingSummaryFallsBackToConversationWithoutSubmitting(){
        val thread=peer.threads.getJSONObject(1).put("status","waitingForApproval")
        compose.runOnUiThread{model.refresh()}
        until{model.threads.any{it.optString("id")=="ui-1"&&threadActivity(it)==ThreadActivity.APPROVAL}}
        compose.onNodeWithContentDescription("筛选待我处理对话").performClick()
        // Simulate a decision on desktop after the list was read but before the conversation opens.
        thread.put("status","idle")
        compose.onNodeWithContentDescription("重新设计手机界面，等待审批").performClick()
        compose.onNodeWithText("此对话当前没有待处理的请求").assertIsDisplayed()
        compose.onNodeWithText("允许本次").assertDoesNotExist()
        Assert.assertFalse(peer.calls.any{it.optString("action")=="approval.respond"})
        compose.onNodeWithContentDescription("返回项目").performClick()
        compose.onNodeWithContentDescription("筛选待我处理对话").assertIsSelected().assertTextContains("0")
        compose.onNodeWithText("暂无需要你处理的对话").assertIsDisplayed()
    }
    @Test fun deliverablesShowRealFilesAndChangesAndPreviewFromChat(){
        executionTranscript(listOf(execution("verify","检查连接")))
        val patch="diff --git a/app/login.kt b/app/login.kt\n--- a/app/login.kt\n+++ b/app/login.kt\n@@ -1 +1,2 @@\n-old\n+new\n+guard\n"
        peer.messages.put(execution("diff","文件修改").put("type","turnDiff").put("text",patch))
        peer.threads.getJSONObject(0).put("status","idle")
        chat()
        compose.onNodeWithText("交付与修改").assertIsDisplayed()
        compose.onNodeWithText("最近一轮 · 修改 1 个文件").assertDoesNotExist()
        compose.onNodeWithContentDescription("展开交付与修改").performClick()
        shot("expanded-deliverables-before-check")
        compose.onNodeWithText("最近一轮 · 修改 1 个文件").assertIsDisplayed()
        compose.onNodeWithText("app/login.kt").assertIsDisplayed()
        compose.onNodeWithText("+2").assertIsDisplayed();compose.onNodeWithText("−1").assertIsDisplayed()
        compose.onNodeWithText("Markdown 文档",substring=true).assertIsDisplayed()
        shot("redesign-chat-results")
        compose.onNodeWithContentDescription("查看最近一轮代码修改").performClick()
        compose.onNodeWithContentDescription("关闭交付文件").assertIsDisplayed()
        compose.onNodeWithContentDescription("关闭交付文件").performClick()
        compose.onNodeWithContentDescription("预览文件 验收说明.md").performClick()
        until{model.previewFile!=null&&!model.previewLoading}
        Assert.assertTrue(model.previewFile!!.readText().contains("隔离环境"))
        Assert.assertTrue(peer.calls.any{it.optString("action")=="file.read"&&it.getJSONObject("args").optString("artifactId")=="b".repeat(32)})
        shot("redesign-inline-preview")
        compose.onNodeWithContentDescription("关闭预览").performClick()
        compose.runOnUiThread{model.updateAppearance("dark")}
        shot("redesign-results-dark")
    }
    @Test fun deliverablesStartFoldedAndKeepTheUsersChoiceOnLiveRefresh(){
        chat()
        compose.onNodeWithContentDescription("展开交付与修改").assertIsDisplayed()
        compose.onNodeWithContentDescription("预览文件 验收说明.md").assertDoesNotExist()
        shot("deliverables-folded")
        compose.onNodeWithContentDescription("展开交付与修改").performClick()
        compose.onNodeWithContentDescription("预览文件 验收说明.md").assertIsDisplayed()
        peer.publish();compose.waitForIdle()
        compose.onNodeWithContentDescription("收起交付与修改").performClick()
        compose.onNodeWithContentDescription("预览文件 验收说明.md").assertDoesNotExist()
    }
    @Test fun codeReadingChoicesAndPositionSurviveLiveChatUpdates(){
        peer.reference=true;peer.active=true
        while(peer.messages.length()>0)peer.messages.remove(0)
        val code=(1..32).joinToString("\n",postfix="\n"){"    val item$it = \"第 $it 行\""}
        val reply=JSONObject().put("id","code-reply").put("turnId","ui-turn").put("key","ui-turn:code-reply").put("role","assistant").put("text","下面是连接状态的处理代码。\n\n```kotlin\n$code").put("textComplete",true)
        peer.messages.put(reply)
        chat()
        val list=compose.onNode(hasScrollToIndexAction())
        list.performScrollToIndex(0)
        shot("code-collapsed-light")
        list.performScrollToNode(hasTestTag("code-expand-0"))
        compose.onNodeWithTag("code-expand-0").performClick()
        list.performScrollToNode(hasTestTag("code-wrap-0"))
        compose.onNodeWithTag("code-wrap-0").performClick()
        val before=compose.onNodeWithTag("code-block-0").fetchSemanticsNode().layoutInfo.coordinates.localToWindow(Offset.Zero).y
        reply.put("text",reply.getString("text")+"    val appended = 33\n```\n\n末尾新增内容")
        peer.publish()
        until{model.snapshot!!.getJSONArray("messages").getJSONObject(0).getString("text").contains("末尾新增内容")}
        compose.waitForIdle()
        compose.onNodeWithTag("code-content-0").assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription,"已展开"))
        compose.onNodeWithTag("code-wrap-0").assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription,"横向滚动"))
        val after=compose.onNodeWithTag("code-block-0").fetchSemanticsNode().layoutInfo.coordinates.localToWindow(Offset.Zero).y
        Assert.assertTrue("正在阅读代码时，流式回复不能拉走页面: $before -> $after",kotlin.math.abs(before-after)<2f)
        shot("code-stream-reading-light")
        compose.runOnUiThread{model.updateAppearance("dark")};shot("code-stream-reading-dark")
        // A different conversation starts with its own code-reading choices.
        compose.runOnUiThread{model.openThread(peer.threads.getJSONObject(1))}
        until{!model.loadingThread&&model.snapshot!!.getJSONObject("thread").getString("id")=="ui-1"}
        list.performScrollToNode(hasTestTag("code-wrap-0"))
        compose.onNodeWithTag("code-wrap-0").assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription,"自动换行"))
        compose.onNodeWithTag("code-content-0").assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription,"已收起"))
    }
    @Test fun downloadedMarkdownUsesTheSameCodeReadingActions(){
        val document="# 文件里的代码\n\n```kotlin\n  val value = 42\n\n  println(value)\n```\n"
        peer.updateMarkdownFile(document)
        chat()
        compose.onNodeWithContentDescription("展开交付与修改").performClick()
        compose.onNodeWithContentDescription("预览文件 验收说明.md").performClick()
        until{model.previewFile!=null&&!model.previewLoading}
        Assert.assertEquals(document,model.previewFile!!.readText())
        compose.onNodeWithTag("code-copy-0").assertIsDisplayed()
        compose.onNodeWithTag("code-wrap-0").performClick()
        compose.onNodeWithTag("code-wrap-0").assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription,"横向滚动"))
        compose.onNodeWithContentDescription("关闭预览").performClick()
        compose.onNodeWithContentDescription("预览文件 验收说明.md").assertIsDisplayed()
    }
    @Test fun projectRemovalAndRenameAppearWithoutReenteringOrManualRefresh(){
        peer.projects.remove(2);peer.projects.getJSONObject(1).put("title","网站已改名")
        until(16000){model.projects.size==2&&model.projects.any{it.label()=="网站已改名"}}
        compose.onNodeWithText("数据分析",useUnmergedTree=true).assertDoesNotExist()
        compose.onNodeWithText("网站已改名").assertIsDisplayed()
        Assert.assertNull(model.selected)
        peer.projects.remove(1);peer.projects.remove(0)
        until(16000){model.projects.isEmpty()}
        compose.onNodeWithText("codex_android").assertDoesNotExist()
        Assert.assertEquals(10,model.threads.size)
    }
    @Test fun swipingAndTappingBothSwitchWorkspaceFilters(){
        peer.threads.getJSONObject(1).put("status","waitingForApproval")
        compose.runOnUiThread{model.refresh()}
        until{model.threads.any{threadActivity(it)==ThreadActivity.APPROVAL}}
        compose.onNodeWithTag("workspace-pages").performTouchInput{swipeLeft()}
        compose.onNodeWithContentDescription("筛选运行中对话").assertIsSelected()
        compose.onNodeWithText("修复自动重连").assertIsDisplayed()
        compose.onNodeWithTag("workspace-pages").performTouchInput{swipeLeft()}
        compose.onNodeWithContentDescription("筛选待我处理对话").assertIsSelected()
        compose.onNodeWithText("重新设计手机界面").assertIsDisplayed()
        compose.onNodeWithTag("workspace-pages").performTouchInput{swipeLeft()}
        compose.onNodeWithContentDescription("筛选刚完成对话").assertIsSelected()
        compose.onNodeWithText("最近 24 小时没有完成的对话").assertIsDisplayed()
        compose.onNodeWithTag("workspace-pages").performTouchInput{swipeRight()}
        compose.onNodeWithContentDescription("筛选待我处理对话").assertIsSelected()
        compose.onNodeWithTag("workspace-pages").performTouchInput{swipeRight()}
        compose.onNodeWithContentDescription("筛选运行中对话").assertIsSelected()
        compose.onNodeWithContentDescription("筛选全部对话").performClick()
        compose.onNodeWithContentDescription("筛选全部对话").assertIsSelected()
        compose.onNodeWithText("图片预览优化").assertIsDisplayed()
        Assert.assertNull(model.selected)
        shot("workspace-swipe-all")
    }
    @Test fun assistantMarkdownImagesLoadInsideTheReplyOverTheEncryptedFileChannel(){
        while(peer.messages.length()>0)peer.messages.remove(0)
        peer.messages.put(JSONObject().put("id","inline-reply").put("turnId","ui-turn").put("role","assistant").put("textComplete",true)
            .put("text","① 法式开衫：第一套\n\n![穿搭图](desktop-attachment.jpg)\n\n② 灰开衫：第二套\n\n| 搭配 | 风格 |\n| --- | --- |\n| 开衫＋衬衫 | 复古学院 |\n\n图片之后的结论。"))
        chat()
        fun picture(view:View):InlinePicture?{
            if(view is TextView){val text=view.text as? android.text.Spanned;val span=text?.getSpans(0,text.length,android.text.style.ImageSpan::class.java)?.firstOrNull();if(span?.drawable is InlinePicture)return span.drawable as InlinePicture}
            return if(view is ViewGroup)(0 until view.childCount).firstNotNullOfOrNull{picture(view.getChildAt(it))}else null
        }
        compose.onNodeWithTag("chat-history").performScrollToIndex(1)
        until(20000){picture(compose.activity.window.decorView)?.bitmap!=null}
        Assert.assertTrue(peer.calls.any{it.optString("action")=="file.read"})
        shot("assistant-inline-image")
        // The image occupies a real span between the first and second outfits.
        compose.runOnUiThread{
            fun find(view:View):TextView?=if(view is TextView&&view.text.contains("① 法式"))view else if(view is ViewGroup)(0 until view.childCount).firstNotNullOfOrNull{find(view.getChildAt(it))}else null
            val text=find(compose.activity.window.decorView)!!.text as android.text.Spanned
            val span=text.getSpans(0,text.length,MarkdownImageSource::class.java).single()
            Assert.assertTrue(text.getSpanStart(span)>text.indexOf("第一套"));Assert.assertTrue(text.getSpanEnd(span)<text.indexOf("第二套"))
            val click=text.getSpans(text.getSpanStart(span),text.getSpanEnd(span),android.text.style.ClickableSpan::class.java).single()
            click.onClick(find(compose.activity.window.decorView)!!)
        }
        until{model.previewKind=="image"&&!model.previewLoading}
    }
    @Test fun modificationSummaryUsesTransportedPathsAndDoesNotDoubleCountTurnDiff(){
        val snapshot=JSONObject().put("messages",JSONArray().put(JSONObject().put("type","fileChange").put("turnId","one").put("text","src/a.kt\n@@ -1 +1,2 @@\n-old\n+new\n+guard")))
        Assert.assertEquals(listOf(PatchFile("src/a.kt",2,1)),recentChanges(snapshot)!!.files)
        snapshot.getJSONArray("messages").put(JSONObject().put("type","turnDiff").put("turnId","one").put("text","--- a/src/a.kt\n+++ b/src/a.kt\n@@ -1 +1,2 @@\n-old\n+new\n+guard"))
        Assert.assertEquals(listOf(PatchFile("src/a.kt",2,1)),recentChanges(snapshot)!!.files)
        snapshot.getJSONArray("messages").getJSONObject(1).put("textComplete",false)
        Assert.assertFalse(recentChanges(snapshot)!!.complete)
    }
    @Test fun connectionDiagnosticsRemainAvailableAfterRecoveryAndContainNoPairingSecrets(){
        chat()
        compose.onNodeWithContentDescription("对话更多操作").performClick()
        compose.onNodeWithText("连接诊断").performScrollTo().performClick()
        compose.onNodeWithText("连接与操作状态").assertIsDisplayed()
        compose.onNodeWithText("hello.received",substring=true).assertExists()
        Assert.assertFalse(model.connectionDetails.contains(peer.profile.getString("key")))
        Assert.assertFalse(model.connectionDetails.contains(peer.profile.getString("mobileToken")))
        compose.onNodeWithText("复制诊断").assertIsEnabled().performClick()
        compose.onNodeWithText("知道了").performClick()
        Assert.assertFalse(peer.calls.any{it.optString("action")=="message.send"})
    }
    @Test fun revokedDeviceOpensTheRealPairingEntryWithoutRetrying(){
        chat();compose.runOnUiThread{model.draft="配对前保留的草稿"}
        peer.closeLatest(4001)
        until{model.connectionState==ConnectionState.REVOKED&&!model.connected}
        compose.onNodeWithText("重新配对",substring=false).assertIsDisplayed().performClick()
        compose.onNodeWithText("粘贴配对内容",substring=false).performScrollTo().performClick()
        compose.onNodeWithText("连接你的电脑",substring=false).assertIsDisplayed()
        compose.onNodeWithText("取消",substring=false).performClick()
        Assert.assertEquals(1,peer.server.requestCount)
        Assert.assertFalse(peer.calls.any{it.optString("action")=="message.send"})
        compose.runOnUiThread{model.stop()}
        val drafts=SecureStore(context).load().getJSONObject("drafts")
        Assert.assertTrue(drafts.keys().asSequence().any{drafts.getString(it)=="配对前保留的草稿"})
    }
    @Test fun localAccessDenialShowsPairingHelpWithoutRequestingAPublicAccount(){
        chat();peer.closeLatest(4003)
        until{model.connectionState==ConnectionState.ACCESS_DENIED}
        compose.onNodeWithText("检查登录").assertDoesNotExist()
        compose.onNodeWithText("详情",substring=false).performClick()
        compose.onNodeWithText("局域网和自建中继无需公网账号",substring=true).assertIsDisplayed()
        compose.onNode(hasText("重新配对") and hasAnyAncestor(isDialog())).assertIsEnabled()
        shot("recovery-device-authorization")
    }
    @Test fun publicAccountDenialRechecksTheAccountAndOpensSettings(){
        val name="pocket-account${AccountApi.suffix(context,peer.profile)}.enc"
        val store=SecureStore(context,name);val saved=store.load()
        try{
            store.save(JSONObject().put("token","isolated-ui-account-session").put("user",peer.accountUser))
            compose.runOnUiThread{testAccount=AccountModel(context,AccountApi(peer.profile))}
            chat();peer.closeLatest(4003)
            until{model.connectionState==ConnectionState.ACCESS_DENIED}
            compose.onNodeWithText("检查登录",substring=false).assertIsDisplayed().performClick()
            until{peer.accountChecks>0&&testAccount?.verified==true}
            compose.onNodeWithText("账号：隔离测试账号",substring=false).assertIsDisplayed()
            Assert.assertEquals(0,peer.calls.count{it.optString("action")=="message.send"})
        }finally{
            compose.runOnUiThread{testAccount?.close();testAccount=null}
            store.save(saved)
        }
    }
    @Test fun changedInstallationShowsRecoveryThenManualHelpAndKeepsTheDraft(){
        chat()
        compose.runOnUiThread{model.draft="恢复后继续编辑"}
        peer.desktopEvent("desktop.disconnected","installation-changed")
        until{model.connectionState==ConnectionState.DESKTOP_RELOCATING}
        compose.onNodeWithText("电脑在线，正在重新连接 Codex").assertIsDisplayed()
        compose.onNodeWithText("查看进度").performClick()
        compose.onNodeWithText("恢复后会自动刷新原对话",substring=true).assertIsDisplayed()
        compose.onNodeWithText("知道了").performClick()
        peer.desktopEvent("desktop.disconnected","installation-missing")
        until{model.connectionState==ConnectionState.DESKTOP_MISSING}
        compose.onNodeWithText("电脑在线，未找到更新后的 Codex").assertIsDisplayed()
        compose.onNodeWithText("查看办法").performClick()
        compose.onNodeWithText("保存并重新连接",substring=true).assertIsDisplayed()
        compose.onNodeWithText("知道了").performClick()
        peer.desktopEvent("desktop.ready")
        until{model.connected&&!model.loadingThread}
        Assert.assertEquals("恢复后继续编辑",model.draft)
        Assert.assertFalse(peer.calls.any{it.optString("action")=="message.send"})
    }
    @Test fun incompatibleDesktopShowsUpdateHelpAndCanBeCheckedAgain(){
        chat();peer.desktopEvent("desktop.incompatible")
        until{model.connectionState==ConnectionState.INCOMPATIBLE}
        compose.onNodeWithText("更新说明",substring=false).assertIsDisplayed().performClick()
        compose.onNodeWithText("在电脑安装适合当前系统的新版 Codex Pocket 连接器",substring=true).assertIsDisplayed()
        compose.onNodeWithText("复制诊断").assertIsEnabled()
        shot("recovery-desktop-update")
        compose.onNodeWithText("重新检查",substring=false).performClick()
        until{model.connected&&!model.loadingThread}
        Assert.assertEquals(ConnectionState.READY,model.connectionState)
        Assert.assertFalse(peer.calls.any{it.optString("action")=="message.send"})
    }
    @Test fun clockMismatchOpensSystemTimeSettingsAndPreservesTheDraft(){
        chat();peer.clockSkew=true
        compose.runOnUiThread{model.draft="校时后继续编辑";model.reconnectNow()}
        until{model.connectionState==ConnectionState.CLOCK_SKEW}
        compose.onNodeWithText("设置时间",substring=false).assertIsDisplayed().performClick()
        compose.waitUntil(5000){instrumentation.uiAutomation.rootInActiveWindow?.packageName?.toString()=="com.android.settings"}
        // Open the actual settings screen without changing the user's clock preferences.
        Assert.assertTrue(instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK))
        compose.waitUntil(5000){instrumentation.uiAutomation.rootInActiveWindow?.packageName?.toString()==context.packageName}
        peer.clockSkew=false
        compose.runOnUiThread{model.reconnectNow()};until{model.connected&&!model.loadingThread}
        Assert.assertEquals("校时后继续编辑",model.draft)
        Assert.assertFalse(peer.calls.any{it.optString("action")=="message.send"})
    }
    @Test fun workspaceOffersRecoveryBeforeOpeningAConversation(){
        peer.offline();until{model.connectionState==ConnectionState.COMPUTER_OFFLINE}
        compose.onNodeWithText("检查电脑",substring=false).assertIsDisplayed().performClick()
        compose.onNodeWithText("检查电脑是否开机、联网",substring=true).assertIsDisplayed()
        compose.onNodeWithText("重新检查",substring=false).performClick()
        until{model.connected}
        Assert.assertNull(model.selected)
    }
    @Test fun projectsSearchCollapseAndCreateReachTheAuthenticatedPeer(){
        shot("01-workspace")
        compose.onNodeWithContentDescription("展开搜索").performClick()
        compose.onNodeWithContentDescription("搜索项目或对话").performTextInput("图片")
        compose.onNodeWithText("图片预览优化").assertIsDisplayed()
        compose.onNodeWithText("个人网站").assertDoesNotExist()
        compose.onNodeWithContentDescription("清空搜索").performClick()
        compose.onNodeWithText("codex_android").performClick()
        compose.onNodeWithText("图片预览优化").assertDoesNotExist()
        compose.onNodeWithText("codex_android").performClick()
        compose.onNodeWithContentDescription("codex_android 项目选项").performClick()
        compose.onNodeWithText("新建对话",substring=false).performClick()
        compose.onNodeWithContentDescription("新对话指令").performTextInput("本地 UI 验收新对话")
        shot("06-new-chat")
        compose.onNodeWithText("开始对话").performClick()
        try{until{peer.calls.any{it.optString("action")=="thread.create"}&&model.selected?.optString("id")=="ui-created"&&!model.loadingThread}}
        catch(e:Throwable){throw AssertionError("Create did not finish: selected=${model.selected}, loading=${model.loadingThread}, busy=${model.busy}, pending=${model.pendingOperation}, error=${model.error}, calls=${peer.calls.map{it.optString("action")}}",e)}
        Assert.assertEquals("p1",peer.calls.first{it.optString("action")=="thread.create"}.getJSONObject("args").getString("projectId"))
    }
    @Test fun workspaceLongNamesAndLargeTextKeepActionsAndManagementReachable(){
        val title="检查跨设备同步与长标题排版，修复安卓和电脑端的连接状态显示"
        peer.threads.getJSONObject(0).put("title",title)
        compose.runOnUiThread{model.renameComputer(peer.profile.getString("hostId"),"用于开发和设计验收的工作电脑");model.notice=null;model.refresh();testFontScale=1.3f}
        until{model.threads.any{it.label()==title}}
        compose.onNodeWithContentDescription("快速切换电脑").assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithContentDescription("新建对话").assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithContentDescription("展开搜索").assertIsDisplayed()
        compose.onNodeWithContentDescription("$title，运行中").assertIsDisplayed()
        shot("workspace-long-text")
        compose.onNodeWithContentDescription("codex_android 项目选项").performClick()
        compose.onNodeWithText("新建对话",substring=false).assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("新对话指令").assertIsDisplayed()
        compose.onNodeWithContentDescription("取消新建对话").performClick()
        compose.runOnUiThread{model.updateAppearance("dark")}
        shot("workspace-long-text-dark")
    }
    @Test fun compactWorkspaceKeepsSearchAndNavigationAccessible(){
        compose.onNodeWithContentDescription("搜索项目或对话").assertDoesNotExist()
        compose.onNodeWithTag("workspace-list-ALL").performScrollToNode(hasText("移动端适配问题"))
        compose.onNodeWithText("移动端适配问题").assertIsDisplayed()
        compose.onNodeWithContentDescription("打开工作空间工具").assertIsDisplayed().performClick()
        compose.onNode(hasText("工作空间工具") and hasAnyAncestor(isDialog())).assertIsDisplayed()
        compose.onNodeWithContentDescription("关闭工具面板").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("项目列表").assertIsSelected()
        compose.onNodeWithText("移动端适配问题").assertIsDisplayed()
        compose.onNodeWithContentDescription("新建对话").assertIsDisplayed().assertIsEnabled().performClick()
        compose.onNodeWithContentDescription("新对话指令").assertIsDisplayed()
        compose.onNodeWithContentDescription("取消新建对话").performClick()
        compose.onNodeWithContentDescription("工作空间选项").performClick()
        compose.onNode(hasText("任务动态") and hasAnyAncestor(isPopup())).assertIsDisplayed()
        compose.onNode(hasText("已归档") and hasAnyAncestor(isPopup())).assertIsDisplayed()
        compose.onNode(hasText("刷新项目与对话") and hasAnyAncestor(isPopup())).assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("展开搜索").performClick()
        compose.onNodeWithContentDescription("搜索项目或对话").assertIsFocused().performTextInput("图片")
        val bounds=compose.onNodeWithContentDescription("搜索项目或对话").fetchSemanticsNode().boundsInRoot
        Assert.assertTrue("Expanded search must keep its touch height",bounds.height>=52*context.resources.displayMetrics.density-1)
        compose.onNodeWithText("图片预览优化").assertIsDisplayed()
        shot("12-compact-search-keyboard")
        closeKeyboardForNavigation()
        compose.onNodeWithContentDescription("收起搜索").performClick()
        compose.onNodeWithContentDescription("搜索项目或对话").assertDoesNotExist()
        compose.onNodeWithContentDescription("项目列表").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithText("个人网站").assertIsDisplayed()
    }
    @Test fun transcriptToolDetailsSettingsAndSendRemainFunctional(){
        chat()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasContentDescription("展开执行过程"))
        compose.onNodeWithContentDescription("展开执行过程").performClick()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("命令执行 · npm test"))
        compose.onNodeWithText("命令执行 · npm test").performClick()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        shot("02-chat")
        compose.onNodeWithText("查看完整详情").performScrollTo().performClick()
        until{model.detailDone}
        Assert.assertTrue(model.detailChunks.joinToString("").contains("LOCAL UI TEST"))
        compose.onNodeWithContentDescription("关闭记录详情").performClick()
        compose.onNodeWithContentDescription("打开模型与权限设置面板").performClick()
        compose.onNodeWithText("低",useUnmergedTree=true).performClick()
        shot("04-conversation-settings")
        compose.onNodeWithText("gpt-6-luna").performScrollTo().performClick()
        compose.onNodeWithText("只读").performScrollTo().performClick()
        compose.onNodeWithText("保存设置").performClick()
        until{!model.busy&&!model.loadingThread&&model.pendingOperation==null&&model.snapshot?.optJSONObject("thread")?.optJSONObject("settings")?.optString("model")=="gpt-6-luna"}
        Assert.assertEquals("read-only",peer.settings.getString("permissionMode"))
        compose.onNodeWithContentDescription("打开模型与权限设置面板").assertIsEnabled().performClick()
        shot("09-settings-reopen")
        compose.waitUntil(5000){compose.onAllNodesWithText("模型与权限").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("模型与权限").assertIsDisplayed()
        compose.onNodeWithText("完全访问").performScrollTo().performClick()
        compose.onNodeWithText("保存设置").performClick()
        until{!model.busy&&model.snapshot?.optJSONObject("thread")?.optJSONObject("settings")?.optString("permissionMode")=="full-access"}
        Assert.assertEquals("full-access",peer.settings.getString("permissionMode"))
        compose.onNodeWithContentDescription("聊天输入框").performTextInput("本地 UI 验收消息")
        compose.onNodeWithContentDescription("发送").performClick()
        until{peer.calls.any{it.optString("action")=="message.send"}&&!model.busy}
        Assert.assertEquals("本地 UI 验收消息",peer.calls.first{it.optString("action")=="message.send"}.getJSONObject("args").getString("text"))
    }
    @Test fun referenceStyleRunsRealChatActionsFromBottomSheets(){
        executionTranscript(listOf(execution("check","检查连接"),execution("retry","adb reverse tcp:8765 tcp:8765 → error: closed (exit 1)","failed").put("title","本机调试隧道未就绪").put("exitCode",1),execution("recover","恢复连接","inProgress")),reply=false)
        peer.messages.put(JSONObject().put("id","qa-reply").put("turnId","ui-turn").put("role","assistant").put("text","连接恢复逻辑已调整，正在检查断网重连和消息回执。\n\n> • 心跳超时阈值由 `30s` 收敛为指数退避 `2s → 16s`  \n> • 断线期间离线队列缓存序列号，重连后校验 ACK 回执"))
        peer.reference=true;peer.approval=true;peer.active=true
        peer.settings.put("model","gpt-6.1-sol")
        compose.runOnUiThread{model.renameComputer(peer.profile.getString("hostId"),"工作电脑");model.notice=null}
        chat()
        compose.onNode(hasScrollToIndexAction()).performTouchInput{swipeDown()}
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        shot("reference-chat")
        compose.onNodeWithContentDescription("快速切换电脑").assertIsDisplayed().performClick()
        compose.onNodeWithText("切换连接的电脑").assertIsDisplayed();shot("reference-hosts")
        instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_BACK").close()
        compose.onNodeWithContentDescription("打开模型与权限设置面板").performClick()
        compose.onNodeWithText("模型与权限").assertIsDisplayed();shot("reference-settings")
        compose.onNodeWithText("完成设置").assertIsEnabled().performClick()
        compose.onNodeWithContentDescription("添加附件").performClick()
        compose.onNodeWithText("引用电脑文件").assertIsDisplayed();shot("reference-attachments")
        instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_BACK").close()
        compose.onNodeWithContentDescription("对话更多操作").performClick()
        compose.onNodeWithText("打开项目文件").assertIsDisplayed()
        compose.onNodeWithText("打开网页预览").assertIsDisplayed();shot("reference-more")
        instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_BACK").close()
        compose.onNodeWithContentDescription("停止").assertIsDisplayed().assertIsEnabled().performClick()
        until{peer.calls.any{it.optString("action")=="turn.stop"}&&!model.busy&&model.pendingOperation==null}
        compose.onNodeWithContentDescription("聊天输入框").performTextInput("补充测试要求")
        // The system keyboard moves the touch target independently of Compose idleness.
        val decor=compose.activity.window.decorView
        val send=compose.onNodeWithContentDescription("发送")
        compose.waitUntil(10000){
            val ime=ViewCompat.getRootWindowInsets(decor)?.getInsets(WindowInsetsCompat.Type.ime())?.bottom?:0
            val bounds=send.fetchSemanticsNode().layoutInfo.coordinates.boundsInWindow()
            ime>0&&bounds.bottom<=decor.height-ime+1&&bounds.height>=48*context.resources.displayMetrics.density-1
        }
        send.assertIsDisplayed().assertIsEnabled().performClick()
        until{peer.calls.any{it.optString("action")=="message.send"}&&!model.busy&&model.pendingOperation==null}
        val sent=peer.calls.single{it.optString("action")=="message.send"}
        Assert.assertEquals("补充测试要求",sent.getJSONObject("args").getString("text"))
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("chat-history").performScrollToNode(hasText("允许本次"))
        compose.onNodeWithText("允许本次").performClick()
        until{peer.calls.any{it.optString("action")=="approval.respond"}&&!model.busy}
        compose.runOnUiThread{model.updateAppearance("dark")}
        shot("reference-dark")
    }
    @Test fun largeTextKeepsConfigurationAndSendAccessible(){
        executionTranscript(listOf(execution("running","检查连接","inProgress")),reply=false)
        peer.active=true;peer.reference=true;chat()
        compose.runOnUiThread{testFontScale=1.5f}
        val title=compose.onNodeWithTag("chat-title").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val computer=compose.onNodeWithContentDescription("快速切换电脑").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val density=context.resources.displayMetrics.density
        Assert.assertTrue("Chat title must keep at least 200 dp on narrow screens: $title",title.width>=200*density-1)
        Assert.assertTrue("Computer switching must move below the title at large font sizes",computer.top>=title.bottom)
        assertTitleClearsStatusBar("large text")
        compose.onNodeWithContentDescription("聊天输入框").performClick().performTextInput("键盘检查")
        shot("large-text-first-keyboard")
        assertTitleClearsStatusBar("before opening any sheets")
        compose.onNodeWithContentDescription("聊天输入框").performTextClearance()
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithContentDescription("快速切换电脑").performClick()
        compose.onNodeWithText("切换连接的电脑").assertIsDisplayed()
        androidx.test.espresso.Espresso.pressBack()
        compose.onNodeWithContentDescription("对话更多操作").performClick()
        compose.onNodeWithText("删除对话").assertIsDisplayed()
        androidx.test.espresso.Espresso.pressBack()
        compose.onNodeWithContentDescription("打开模型与权限设置面板").assertIsDisplayed().performClick()
        compose.onNodeWithText("完全访问").performScrollTo().assertIsDisplayed()
        shot("large-text-settings")
        compose.onNodeWithContentDescription("关闭对话设置").performClick()
        compose.onNodeWithContentDescription("聊天输入框").performClick().performTextInput("大字号消息")
        compose.onNodeWithContentDescription("发送").assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithContentDescription("打开模型与权限设置面板").assertIsDisplayed().assertIsEnabled()
        shot("large-text-keyboard")
        assertTitleClearsStatusBar("after closing settings and opening the keyboard")
        val decor=compose.activity.window.decorView
        val imeBottom=ViewCompat.getRootWindowInsets(decor)!!.getInsets(WindowInsetsCompat.Type.ime()).bottom
        val composer=compose.onNodeWithTag("chat-composer").fetchSemanticsNode().layoutInfo.coordinates.boundsInWindow()
        Assert.assertTrue("The software keyboard must be visible",imeBottom>0)
        Assert.assertTrue("The composer must stay above the keyboard: $composer",composer.bottom<=decor.height-imeBottom+1)
    }
    private fun assertTitleClearsStatusBar(stage:String){
        val node=compose.onNodeWithTag("chat-title").fetchSemanticsNode()
        val title=node.layoutInfo.coordinates.boundsInWindow()
        val statusBar=ViewCompat.getRootWindowInsets(compose.activity.window.decorView)!!.getInsets(WindowInsetsCompat.Type.statusBars()).top
        Assert.assertTrue("Chat title must stay below the status bar ($stage): title=$title, statusBar=$statusBar",title.top>=statusBar)
    }
    private fun execution(id:String,title:String,status:String="completed",turn:String="ui-turn")=JSONObject()
        .put("id",id).put("turnId",turn).put("key","$turn:$id").put("role","tool")
        .put("type","commandExecution").put("title","命令执行").put("command",title)
        .put("text","$title\n隔离测试中的完整执行输出").put("status",status).put("hasDetail",true)
    private fun executionTranscript(records:List<JSONObject>,reply:Boolean=true){
        while(peer.messages.length()>0)peer.messages.remove(0)
        peer.messages.put(JSONObject().put("id","qa-user").put("turnId","ui-turn").put("role","user").put("text","检查项目连接，完成后告诉我结果。"))
        records.forEach{peer.messages.put(it)}
        if(reply)peer.messages.put(JSONObject().put("id","qa-reply").put("turnId","ui-turn").put("role","assistant").put("text","连接已恢复，可以继续工作。"))
    }
    @Test fun imageToolOpensAuthorizedPictureAndIgnoresUnrelatedPaths(){
        val photo=peer.toolPicture()
        val record=execution("picture","unused").put("type","imageView").put("title","查看图片").put("command",JSONObject.NULL)
        fun detail(path:String)=JSONObject().put("id","picture").put("type","imageView").put("path",path).toString()
        record.put("text",detail("https://example.invalid/screen.jpg"))
        Assert.assertTrue(record.displayImages(listOf(photo)).isEmpty())
        record.put("text",detail("/outside/电脑截图.jpg"))
        Assert.assertTrue(record.displayImages(listOf(photo)).isEmpty())
        record.put("text",detail(photo.getString("path")))
        Assert.assertEquals(listOf(photo),record.displayImages(listOf(photo)))
        record.put("attachments",JSONArray().put(photo))
        executionTranscript(listOf(record));chat()
        compose.onNodeWithText("含 1 条图片记录").assertIsDisplayed()
        compose.onNodeWithContentDescription("展开执行过程").performClick()
        compose.onNodeWithTag("chat-history").performScrollToNode(hasText("查看图片"))
        compose.onNodeWithText("查看图片").performClick()
        val picture="图片附件：电脑截图.jpg，点击预览"
        compose.waitUntil(12000){compose.onAllNodesWithContentDescription(picture).fetchSemanticsNodes().isNotEmpty()}
        val thumbnail=compose.onNodeWithContentDescription(picture).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(record.getString("text")).assertDoesNotExist()
        shot("chat-image-tool")
        thumbnail.performClick()
        until{model.previewKind=="image" && model.previewFile!=null}
        val received=model.previewFile!!.readBytes()
        Assert.assertArrayEquals(instrumentation.context.assets.open("desktop-attachment.jpg").use{it.readBytes()},received)
        Assert.assertNotNull(android.graphics.BitmapFactory.decodeByteArray(received,0,received.size))
        Assert.assertTrue(peer.calls.any{it.optString("action")=="file.read"&&it.getJSONObject("args").getString("artifactId")==photo.getString("id")})
        Assert.assertFalse(peer.calls.any{it.optString("action")=="file.resolve"})
        compose.waitUntil(8000){compose.onAllNodesWithContentDescription("图片预览 100%").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithContentDescription("聊天输入框").assertDoesNotExist()
        compose.onNodeWithText("＋").performClick()
        compose.onNodeWithContentDescription("图片预览 150%").assertIsDisplayed()
        compose.onNodeWithText("重置").performClick()
        compose.onNodeWithContentDescription("图片预览 100%").assertIsDisplayed()
        shot("chat-image-preview")
        compose.onNodeWithContentDescription("关闭预览").performClick()
        compose.onNodeWithContentDescription("聊天输入框").assertIsDisplayed()
    }
    @Test fun executionGroupsCollapseWithoutHidingRepliesAndOpenFullDetails(){
        executionTranscript(listOf(execution("check","检查连接"),execution("retry","首次连接检查","failed"),execution("recover","恢复连接").put("role","summary").put("type","reasoning").put("command",JSONObject.NULL).put("title","思考摘要")))
        chat()
        compose.onNodeWithText("执行过程 · 3 项").assertIsDisplayed()
        compose.onNodeWithText("1 条未成功记录").assertIsDisplayed()
        compose.onNodeWithText("执行失败 ·",substring=true).assertDoesNotExist()
        compose.onNodeWithText("任务运行出错").assertDoesNotExist()
        compose.onNodeWithText("命令执行 · 检查连接").assertDoesNotExist()
        onView(withText("连接已恢复，可以继续工作。")).check(androidx.test.espresso.assertion.ViewAssertions.matches(isDisplayed()))
        shot("tool-process-collapsed")
        compose.onNodeWithContentDescription("展开执行过程").performClick()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("命令执行 · 检查连接"))
        compose.onNodeWithText("命令执行 · 检查连接").assertIsDisplayed()
        shot("tool-process-expanded")
        compose.onNodeWithText("命令执行 · 检查连接").performClick()
        compose.onNodeWithText("查看完整详情").performScrollTo().performClick()
        until{model.detailDone}
        Assert.assertEquals("ui-turn:check",peer.calls.last{it.optString("action")=="message.read"}.getJSONObject("args").getString("messageKey"))
        Assert.assertTrue(model.detailChunks.joinToString("").contains("LOCAL UI TEST"))
        compose.onNodeWithContentDescription("关闭记录详情").performClick()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasContentDescription("收起执行过程"))
        compose.onNodeWithContentDescription("收起执行过程").performClick()
        compose.onNodeWithText("命令执行 · 检查连接").assertDoesNotExist()
        onView(withText("连接已恢复，可以继续工作。")).check(androidx.test.espresso.assertion.ViewAssertions.matches(isDisplayed()))
        Assert.assertEquals(5,model.snapshot!!.getJSONArray("messages").length())
        compose.runOnUiThread{model.updateAppearance("dark")}
        compose.onNodeWithContentDescription("展开执行过程").assertIsDisplayed()
        shot("tool-process-dark")
    }
    @Test fun nonzeroCommandResultsNeverBecomeTaskFailuresDuringWorkOrAfterRecovery(){
        val failed=execution("query","npm view package-that-does-not-exist version","failed").put("exitCode",1)
        val running=execution("retry","继续检查项目","inProgress")
        peer.active=true
        executionTranscript(listOf(failed,execution("read","读取项目配置"),running),reply=false)
        chat()
        compose.onNodeWithText("执行过程 · 3 项").assertIsDisplayed()
        compose.onNodeWithText("任务运行出错").assertDoesNotExist()
        compose.onNodeWithText("执行失败 ·",substring=true).assertDoesNotExist()
        shot("command-result-running")
        compose.onNodeWithContentDescription("展开执行过程").performClick()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("命令返回非零 · 退出码 1"))
        compose.onNodeWithText("命令返回非零 · 退出码 1").assertIsDisplayed()
        compose.onNodeWithText("命令执行 · npm view package-that-does-not-exist version").performClick()
        compose.onNodeWithText("查看完整详情").performScrollTo().performClick()
        until{model.detailDone}
        Assert.assertEquals("ui-turn:query",peer.calls.last{it.optString("action")=="message.read"}.getJSONObject("args").getString("messageKey"))
        compose.onNodeWithContentDescription("关闭记录详情").performClick()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasContentDescription("收起执行过程"))
        compose.onNodeWithContentDescription("收起执行过程").performClick()
        running.put("status","completed");peer.active=false;peer.threads.getJSONObject(0).put("status","idle")
        peer.messages.put(JSONObject().put("id","recovered").put("turnId","ui-turn").put("role","assistant").put("text","问题已绕过，项目继续正常运行。"))
        peer.publish();until{model.snapshot!!.getJSONArray("messages").length()==5}
        compose.onNodeWithText("任务运行出错").assertDoesNotExist()
        compose.onNodeWithText("执行失败 ·",substring=true).assertDoesNotExist()
        onView(withText("问题已绕过，项目继续正常运行。")).check(androidx.test.espresso.assertion.ViewAssertions.matches(isDisplayed()))
        Assert.assertEquals(1,model.snapshot!!.getJSONArray("messages").getJSONObject(1).getInt("exitCode"))
        compose.runOnUiThread{model.updateAppearance("dark")};shot("command-result-recovered-dark")
    }
    @Test fun actualTaskErrorIsShownOnceAndClearsWhenTheTaskResumes(){
        peer.threads.getJSONObject(0).put("status","systemError")
        val error=execution("turn-error","","failed").put("type","turnError").put("title","运行错误").put("text","隔离测试：任务连接已终止")
        executionTranscript(listOf(execution("query","rg missing-pattern .","failed").put("exitCode",1),error),reply=false)
        chat()
        compose.onAllNodesWithText("任务运行出错").assertCountEquals(1)
        compose.onNodeWithText("查看任务错误").performClick();until{model.detailDone}
        Assert.assertEquals("ui-turn:turn-error",peer.calls.last{it.optString("action")=="message.read"}.getJSONObject("args").getString("messageKey"))
        compose.onNodeWithContentDescription("关闭记录详情").performClick()
        shot("actual-task-error")
        peer.threads.getJSONObject(0).put("status","running");peer.active=true;peer.publish()
        until{model.snapshot!!.getJSONObject("thread").optString("status")=="running"}
        compose.onNodeWithText("任务运行出错").assertDoesNotExist()
        Assert.assertEquals(3,model.snapshot!!.getJSONArray("messages").length())
    }
    @Test fun streamingExecutionGroupsKeepFoldChoiceAndUpdateTheirStatus(){
        val running=execution("check","检查连接","inProgress")
        executionTranscript(listOf(running,execution("read","读取状态")),reply=false)
        chat()
        compose.onNodeWithText("执行过程 · 2 项").assertIsDisplayed()
        compose.onNode(hasContentDescription("展开执行过程") and hasText("运行中")).assertIsDisplayed()
        val tail=execution("next","重新检查","inProgress")
        peer.messages.put(tail);peer.publish()
        until{model.snapshot!!.getJSONArray("messages").length()==4}
        compose.onNodeWithText("执行过程 · 3 项").assertIsDisplayed()
        compose.onNodeWithText("命令执行 · 检查连接").assertDoesNotExist()
        compose.onNodeWithContentDescription("展开执行过程").performClick()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("命令执行 · 重新检查"))
        compose.onNodeWithText("命令执行 · 重新检查").assertIsDisplayed()
        running.put("status","completed");tail.put("status","completed");peer.publish()
        until{model.snapshot!!.getJSONArray("messages").getJSONObject(3).getString("status")=="completed"}
        compose.onNodeWithText("命令执行 · 重新检查").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasContentDescription("收起执行过程"))
        compose.onNodeWithContentDescription("收起执行过程").performClick()
        compose.onNodeWithText("已完成").assertIsDisplayed()
        peer.messages.put(execution("last","检查文件"));peer.publish()
        until{model.snapshot!!.getJSONArray("messages").length()==5}
        compose.onNodeWithText("执行过程 · 4 项").assertIsDisplayed()
        compose.onNodeWithText("命令执行 · 检查文件").assertDoesNotExist()
    }
    @Test fun executionGroupsStayIndependentBetweenTurnsAndConversations(){
        executionTranscript(listOf(execution("first","第一步"),execution("second","第二步"),execution("other","另一轮",turn="other-turn")))
        chat()
        compose.onNodeWithText("执行过程 · 2 项").performClick()
        compose.onNodeWithContentDescription("收起执行过程").assertExists()
        compose.onNodeWithContentDescription("展开执行过程").assertExists()
        compose.onNodeWithText("命令执行 · 另一轮").assertDoesNotExist()
        compose.runOnUiThread{model.openThread(peer.threads.getJSONObject(1))}
        until{!model.loadingThread&&model.snapshot!!.getJSONObject("thread").getString("id")=="ui-1"}
        compose.onAllNodesWithContentDescription("展开执行过程").assertCountEquals(2)
        compose.onNodeWithContentDescription("收起执行过程").assertDoesNotExist()
        compose.onNodeWithText("命令执行 · 第一步").assertDoesNotExist()
    }
    @Test fun longExecutionGroupsCanCollapseAfterScrollingAndApprovalsStayAvailable(){
        executionTranscript((1..80).map{execution("tool-$it","执行步骤 $it")})
        peer.approval=true;chat()
        compose.onNodeWithText("允许本次").assertIsDisplayed().assertIsEnabled()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasContentDescription("展开执行过程"))
        compose.onNodeWithContentDescription("展开执行过程").performClick()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("命令执行 · 执行步骤 80"))
        compose.onNodeWithText("命令执行 · 执行步骤 80").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasContentDescription("收起执行过程"))
        compose.onNodeWithContentDescription("收起执行过程").performClick()
        compose.onNodeWithText("执行过程 · 80 项").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("允许本次"))
        compose.onNodeWithText("允许本次").performClick()
        until{peer.calls.any{it.optString("action")=="approval.respond"}&&!model.busy}
        Assert.assertEquals(82,model.snapshot!!.getJSONArray("messages").length())
        compose.onNodeWithText("命令执行 · 执行步骤 80").assertDoesNotExist()
    }
    @Test fun longModelAndMultilineInputKeepSendReachableWithKeyboard(){
        peer.settings.put("model","gpt-6.1-sol-a-very-long-model-name-for-layout")
        chat();compose.onNodeWithContentDescription("打开模型与权限设置面板").assertIsDisplayed()
        val hint=compose.onNodeWithText("发送消息，或补充任务要求…",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
        val send=compose.onNodeWithContentDescription("发送").fetchSemanticsNode().boundsInRoot
        if(hint.height<send.height*.75f)Assert.assertEquals("单行提示和发送按钮垂直对齐",send.center.y,hint.center.y,2f)
        compose.onNodeWithContentDescription("聊天输入框").performClick().performTextInput("第一行指令\n第二行补充\n第三行条件\n第四行说明\n第五行结果\n第六行仍可编辑")
        compose.onNodeWithContentDescription("发送").assertIsDisplayed().assertIsEnabled()
        shot("10-multiline-keyboard")
        instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_BACK").close()
        compose.waitUntil(5000){compose.onAllNodesWithContentDescription("打开模型与权限设置面板").fetchSemanticsNodes().isNotEmpty()}
        shot("11-long-model-composer")
    }
    @Test fun handoffUsesCurrentProjectAndOnlyTheLastVerifiedTurn(){
        peer.active=true
        peer.threads.getJSONObject(0).put("activeTurnId","qa-active-turn")
        peer.messages.put(JSONObject().put("id","step").put("turnId","qa-active-turn").put("role","tool").put("type","fileChange").put("status","inProgress").put("text","不放到列表的内容"))
        chat()
        compose.onNodeWithText("正在修改文件").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回项目").performClick()
        compose.onNodeWithTag("resume-chat").assertIsDisplayed().assertTextContains("回到上次对话 · codex_android")
        compose.onNodeWithText("正在修改文件").assertIsDisplayed()
        compose.onNodeWithText("不放到列表的内容").assertDoesNotExist()
        shot("handoff-workspace")
        compose.onNodeWithContentDescription("展开搜索").performClick()
        compose.onNodeWithTag("resume-chat").assertDoesNotExist()
        compose.onNodeWithContentDescription("收起搜索").performClick()
        compose.onNodeWithTag("resume-chat").performClick()
        until{model.selected?.optString("id")=="ui-0" && !model.loadingThread}
        compose.runOnUiThread{model.stop()}
        Assert.assertEquals("ui-0",SecureStore(context).load().getJSONObject("snapshot").getJSONObject("thread").getString("id"))
        peer.threads.getJSONObject(0).put("archived",true)
        compose.runOnUiThread{model.back();model.start()}
        until{model.connected && model.threads.any{it.optString("id")=="ui-0" && it.optBoolean("archived")}}
        compose.onNodeWithTag("resume-chat").assertDoesNotExist()
    }
    @Test fun largeTypeModesKeepInputAndSendAboveKeyboard(){
        peer.active=true;peer.sendModes=true;chat()
        compose.runOnUiThread{testFontScale=1.5f}
        compose.onNodeWithContentDescription("聊天输入框").performClick().performTextInput("核对变化\n完成后再处理")
        until{(ViewCompat.getRootWindowInsets(compose.activity.window.decorView)?.getInsets(WindowInsetsCompat.Type.ime())?.bottom?:0)>0}
        compose.onNodeWithText("排队发送").assertIsDisplayed().performClick().assertIsSelected()
        compose.onNodeWithText("立即补充").assertIsDisplayed()
        val send=compose.onNodeWithContentDescription("发送").assertIsDisplayed().assertIsEnabled()
        shot("handoff-large")
        val insets=ViewCompat.getRootWindowInsets(compose.activity.window.decorView)!!.getInsets(WindowInsetsCompat.Type.ime())
        Assert.assertTrue(insets.bottom>0)
        val bottom=compose.activity.window.decorView.height-insets.bottom
        Assert.assertTrue(send.fetchSemanticsNode().boundsInRoot.bottom<=bottom+1)
        assertTextFullyAboveKeyboard("排队发送",bottom)
        assertTextFullyAboveKeyboard("立即补充",bottom)
        send.performClick();until{model.sendReceipt?.second?.queued==true}
        Assert.assertEquals("queue",peer.calls.single{it.optString("action")=="message.submit"}.getJSONObject("args").getString("mode"))
    }
    private fun startWithQueue(configure:(JSONObject)->Unit={}){
        peer.active=true;peer.sendModes=true
        val record=JSONObject().put("id","ui-queued").put("turnId","queued").put("role","user").put("type","queuedUserMessage")
            .put("text","确认导出文件").put("status","queued").put("queueVersion","a".repeat(64))
            .put("queueActions",JSONArray(listOf("steer","edit","side","remove")))
        configure(record)
        executionTranscript(listOf(record),reply=false);chat()
    }
    private fun queuePick(label:String){
        val button=hasContentDescription("排队消息操作")
        compose.onNodeWithTag("chat-history").performScrollToNode(button)
        compose.onNode(button).assertIsEnabled().performClick()
        compose.onNodeWithText(label).assertIsDisplayed().performClick()
    }
    private fun mutations()=peer.calls.filter{it.optString("action")=="queue.manage"}.map{it.getJSONObject("args")}
    @Test fun idleDesktopHandoffDoesNotClaimAnotherJobIsRunning(){
        peer.threads.getJSONObject(0).put("status","idle")
        peer.offlineWriter=true
        startWithQueue {
            peer.active=false
            it.put("queueActions",JSONArray(listOf("remove")))
        }
        compose.onNodeWithText("等待电脑接收 · 原对话未共享控制").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("已排队 · 等待电脑处理").assertDoesNotExist()
        compose.onNodeWithText(" · 等待接收").assertIsDisplayed()
        shot("idle-handoff")
        peer.active=true
        peer.offlineWriter=false
        peer.threads.getJSONObject(0).put("status","active")
        peer.publish()
        compose.waitUntil(5000){compose.onAllNodesWithText("已排队 · 等待电脑处理").fetchSemanticsNodes().isNotEmpty()}
        Assert.assertEquals(0,peer.calls.count{it.optString("action") in listOf("message.send","message.submit","thread.create")})
    }
    @Test fun queuedPhotoPreviewAndTextEditKeepTheOriginalPicture(){
        val photo=peer.toolPicture().put("available",true)
        startWithQueue { it.put("queueImageCount",1).put("attachments",JSONArray().put(photo)).put("queueActions",JSONArray(listOf("edit","remove"))) }
        val picture="图片附件：电脑截图.jpg，点击预览"
        compose.waitUntil(12000){compose.onAllNodesWithContentDescription(picture).fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithContentDescription(picture).performScrollTo().performClick()
        until{model.previewKind=="image" && model.previewFile!=null}
        Assert.assertArrayEquals(instrumentation.context.assets.open("desktop-attachment.jpg").use{it.readBytes()},model.previewFile!!.readBytes())
        compose.onNodeWithContentDescription("关闭预览").performClick()
        queuePick("编辑消息")
        compose.onNodeWithText("只修改文字，保留原图和排队顺序。").assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("确认导出文件")).performTextReplacement("按截图核对导出文件")
        compose.onNodeWithText("保存修改").performClick()
        until{!model.busy&&!model.loadingThread&&model.snapshot?.optJSONArray("messages").objects().lastOrNull()?.optString("text")=="按截图核对导出文件"}
        val edit=mutations().single();Assert.assertEquals("edit",edit.getString("operation"))
        Assert.assertFalse(edit.toString().contains(photo.getString("path")))
        Assert.assertEquals(photo.getString("id"),model.snapshot!!.getJSONArray("messages").getJSONObject(1).getJSONArray("attachments").getJSONObject(0).getString("id"))
        compose.onNodeWithContentDescription(picture).performScrollTo().assertIsDisplayed();shot("queue-photo")
        queuePick("编辑消息")
        compose.onNode(hasSetTextAction() and hasText("按截图核对导出文件")).performTextReplacement("第二次编辑")
        peer.messages.getJSONObject(1).put("queueActions",JSONArray(listOf("remove")));peer.publish()
        until{model.snapshot?.optJSONArray("messages").objects().lastOrNull()?.queueActions()==setOf("remove")}
        compose.onNodeWithText("保存修改").assertIsNotEnabled();compose.onNodeWithText("取消").performClick()
        Assert.assertEquals(1,mutations().size)
    }
    @Test fun privateQueuedPhotoIsCountOnlyAndNeverFetched(){
        startWithQueue { it.put("queueImageCount",1).remove("queueVersion");it.remove("queueActions") }
        compose.onNodeWithText("1 张排队图片仅可在电脑查看").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("排队消息操作").assertDoesNotExist()
        Assert.assertFalse(peer.calls.any{it.optString("action") in setOf("file.read","file.resolve","queue.manage")})
    }
    @Test fun queuedEntryCanBeEditedDisabledAndSteeredExactlyOnce(){
        startWithQueue()
        compose.onNodeWithContentDescription("排队消息操作").performClick();shot("queue-actions")
        compose.onNodeWithText("编辑消息").performClick()
        compose.onNode(hasSetTextAction() and hasText("确认导出文件")).performTextReplacement("核对导出文件的日期")
        compose.onNodeWithText("保存修改").assertIsEnabled().performClick()
        until{!model.busy&&!model.loadingThread&&model.snapshot?.optJSONArray("messages").objects().lastOrNull()?.optString("text")=="核对导出文件的日期"}
        Assert.assertEquals("edit",mutations().single().getString("operation"))
        queuePick("关闭手机排队");compose.onNodeWithText("关闭").performClick()
        until{model.queueDisabled && model.submissionModes()==listOf(SubmissionMode.STEER)}
        Assert.assertTrue(SecureStore(context).load().getJSONArray("steerOnly").length()>0)
        queuePick("开启手机排队");compose.onNodeWithText("开启").performClick()
        until{!model.queueDisabled && SubmissionMode.QUEUE in model.submissionModes()}
        queuePick("移出队列");compose.onNodeWithText("取消").performClick()
        Assert.assertEquals(1,mutations().size)
        queuePick("引导当前任务");compose.onNodeWithText("确认引导").performClick()
        until{!model.busy&&!model.loadingThread&&model.snapshot?.optJSONArray("messages")?.length()==1}
        Assert.assertEquals(listOf("edit","steer"),mutations().map{it.getString("operation")})
        Assert.assertEquals("qa-active-turn",mutations().last().getString("expectedTurnId"))
        Assert.assertFalse(peer.calls.any{it.optString("action").startsWith("message.")})
    }
    @Test fun sideKeepsOriginalAndRemovalNeedsFreshConfirmation(){
        startWithQueue()
        queuePick("在侧边聊天中打开");compose.onNodeWithText("打开侧边聊天").performClick()
        until{!model.loadingThread&&model.selected?.optString("id")=="ui-side"&&model.draft=="确认导出文件"}
        Assert.assertEquals(2,peer.messages.length())
        compose.onNodeWithContentDescription("返回项目").performClick()
        until{!model.loadingThread&&model.selected?.optString("id")=="ui-0"}
        Assert.assertTrue(model.draft.isBlank())
        queuePick("移出队列")
        peer.messages.getJSONObject(1).put("queueVersion","c".repeat(64));peer.publish()
        until{model.snapshot?.optJSONArray("messages")?.optJSONObject(1)?.optString("queueVersion")=="c".repeat(64)}
        compose.onNodeWithText("确认移出").assertIsNotEnabled()
        compose.onNodeWithText("取消").performClick()
        queuePick("移出队列");compose.onNodeWithText("确认移出").performClick()
        until{!model.busy&&!model.loadingThread&&model.snapshot?.optJSONArray("messages")?.length()==1}
        Assert.assertEquals(listOf("side","remove"),mutations().map{it.getString("operation")})
        Assert.assertFalse(peer.calls.any{it.optString("action").startsWith("message.")})
    }
    @Test fun queueAndSteerAreSeparateAndExpiredSelectionCannotFallBack(){
        peer.active=true;peer.sendModes=true;chat()
        val input=compose.onNodeWithContentDescription("聊天输入框")
        input.performClick().performTextInput("本轮结束后再做")
        compose.onNodeWithText("立即补充").assertIsSelected()
        compose.onNodeWithText("排队发送").performClick().assertIsSelected()
        shot("handoff-modes")
        compose.onNodeWithContentDescription("发送").assertIsEnabled().performClick()
        until{model.sendReceipt?.second?.queued==true && !model.loadingThread}
        compose.onNodeWithText("已加入电脑队列").assertIsDisplayed()
        val sent=peer.calls.single{it.optString("action")=="message.submit"}.getJSONObject("args")
        Assert.assertEquals("queue",sent.getString("mode"));Assert.assertEquals("qa-active-turn",sent.getString("expectedTurnId"))
        Assert.assertEquals("本轮结束后再做",sent.getString("text"))
        shot("handoff-queued")
        input.performTextInput("补充本轮")
        compose.onNodeWithText("立即补充").performClick()
        compose.onNodeWithContentDescription("发送").performClick()
        until{model.sendReceipt?.second?.queued==false && !model.loadingThread}
        Assert.assertEquals("steer",peer.calls.last{it.optString("action")=="message.submit"}.getJSONObject("args").getString("mode"))
        input.performTextInput("保留的草稿")
        compose.onNodeWithText("排队发送").performClick()
        peer.active=false;peer.threads.getJSONObject(0).put("status","idle");peer.publish()
        until{model.submissionModes().isEmpty()}
        compose.onNodeWithContentDescription("发送").assertIsNotEnabled()
        Assert.assertEquals("保留的草稿",model.draft)
        Assert.assertEquals(2,peer.calls.count{it.optString("action").startsWith("message.s")})
        compose.onNodeWithText("任务状态已变化，重新选择发送方式").performClick()
        compose.onNodeWithContentDescription("发送").assertIsEnabled()
    }
    @Test fun queueReceiptNeverRepeatsMessageAndIntentionalSecondSendSurvives(){
        peer.active=true;peer.sendModes=true;chat()
        val input=compose.onNodeWithContentDescription("聊天输入框")
        fun submit(count:Int):String {
            input.performTextInput("好")
            compose.onNodeWithText("排队发送").performClick()
            compose.onNodeWithContentDescription("发送").performClick()
            until{peer.calls.count{it.optString("action")=="message.submit"}==count}
            val id=peer.calls.last{it.optString("action")=="message.submit"}.getString("id")
            until{model.sendReceipt?.second?.let{it.id==id && it.queued}==true && !model.loadingThread}
            return id
        }
        fun message(n:Int)=JSONObject().put("id","actual-$n").put("role","user").put("type","userMessage")
            .put("turnId","turn-$n").put("text","好")
        fun messageIds()=model.snapshot?.optJSONArray("messages").objects().filter{it.optString("text")=="好"}.map{it.getString("id")}
        val first=submit(1)
        compose.onNodeWithText("已加入电脑队列").assertIsDisplayed()
        // Older connectors can deliver the canonical row without the phone id.
        peer.messages.put(message(1));peer.publish()
        until{model.snapshot?.optJSONArray("messages").objects().any{it.optString("id")=="actual-1"}}
        Assert.assertEquals(listOf("actual-1"),messageIds())
        compose.onNodeWithTag("chat-history").performScrollToNode(hasText("好"))
        compose.onAllNodesWithText("好").assertCountEquals(1)
        shot("queue-once")
        val second=submit(2);Assert.assertNotEquals(first,second)
        val tail=peer.messages.length()
        peer.messages.put(message(2).put("id","queue-2").put("turnId","queued").put("type","queuedUserMessage").put("clientUserMessageId",second));peer.publish()
        until{model.snapshot?.optJSONArray("messages").objects().any{it.optString("id")=="queue-2"}}
        Assert.assertEquals(listOf("actual-1","queue-2"),messageIds())
        compose.onNodeWithTag("chat-history").performScrollToNode(hasText("已排队 · 等待电脑处理"))
        compose.onNodeWithText("已加入电脑队列").assertDoesNotExist()
        shot("queue-second-keyboard")
        // The IME + progress card can leave space for only one lazy row on a 320dp phone.
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("chat-history").performScrollToNode(hasText("已排队 · 等待电脑处理"))
        compose.onAllNodesWithText("好").assertCountEquals(2)
        peer.messages.put(tail,message(2).put("clientUserMessageId",second));peer.publish()
        until{model.snapshot?.optJSONArray("messages").objects().any{it.optString("id")=="actual-2"}}
        Assert.assertEquals(listOf("actual-1","actual-2"),messageIds())
        compose.onNodeWithTag("chat-history").performScrollToNode(hasText("电脑已接收"))
        compose.onAllNodesWithText("好").assertCountEquals(2)
        compose.onNodeWithText("已加入电脑队列").assertDoesNotExist()
        Assert.assertEquals(2,peer.calls.count{it.optString("action").startsWith("message.s")})
    }
    @Test fun pendingReconnectQueriesOriginalIdOnlyAndPreservesNextDraft(){
        peer.receipts=true;peer.ignoreMessages=true;compose.runOnUiThread{model.reconnectNow()}
        until{model.connected};chat()
        val input=compose.onNodeWithContentDescription("聊天输入框")
        input.performClick().performTextInput("原始消息")
        compose.onNodeWithContentDescription("发送").performClick()
        until{peer.calls.any{it.optString("action")=="message.send"}}
        val original=peer.calls.single{it.optString("action")=="message.send"}
        peer.offline();until{!model.connected&&!model.busy}
        input.performTextInput("下一条草稿")
        compose.onNodeWithText("送达待核对，暂勿重发").assertIsDisplayed()
        compose.onNodeWithText("等待重新连接").assertDoesNotExist()
        shot("handoff-disconnected")
        peer.messages.put(JSONObject().put("id","received").put("turnId","turn-new").put("role","user").put("text","原始消息").put("clientUserMessageId",original.getString("id")))
        compose.runOnUiThread{model.reconnectNow()}
        until{model.connected && model.pendingOperation==null && !model.loadingThread}
        val queries=peer.calls.filter{it.optString("action")=="command.status"}
        Assert.assertTrue(queries.isNotEmpty());queries.forEach{val args=it.getJSONObject("args");Assert.assertEquals(original.getString("id"),args.getString("id"));Assert.assertEquals(original.getJSONObject("args").toString(),args.getJSONObject("args").toString())}
        Assert.assertEquals(1,peer.calls.count{it.optString("action")=="message.send"})
        Assert.assertEquals("下一条草稿",model.draft)
        compose.onNodeWithTag("chat-history").performScrollToNode(hasText("电脑已接收"))
        compose.onNodeWithText("电脑已接收").assertIsDisplayed()
        compose.onAllNodesWithText("原始消息").assertCountEquals(1)
        shot("handoff-confirmed")
        compose.runOnUiThread{model.openThread(peer.threads.getJSONObject(1))};until{!model.loadingThread}
        compose.onNodeWithTag("send-receipt").assertDoesNotExist()
    }
    @Test fun onlyChosenCurrentApprovalCanBeSubmitted(){
        fun request(i:Int)=JSONObject().put("id","cmd-$i").put("method","item/commandExecution/requestApproval").put("params",JSONObject().put("command","npm test $i").put("threadId","ui-0").put("cwd","/workspace"))
        peer.pendingByThread["ui-0"]=JSONArray().put(request(1)).put(request(2)).put(request(3))
        chat()
        val stale=model.snapshot!!.getJSONArray("requests").getJSONObject(0)
        compose.onNodeWithText("第 1 条，共 3 条").assertIsDisplayed()
        compose.onAllNodesWithText("允许本次").assertCountEquals(1)
        compose.onNodeWithText("全部请求").performClick()
        shot("handoff-request-list")
        compose.onNodeWithText("npm test 2").performClick()
        compose.onNodeWithText("第 2 条，共 3 条").assertIsDisplayed()
        shot("handoff-request")
        compose.onNodeWithText("允许本次").performClick()
        until{!model.busy && !model.loadingThread && model.snapshot?.optJSONArray("requests")?.length()==2}
        peer.pendingByThread["ui-0"]=JSONArray().put(request(3));peer.publish()
        until{model.snapshot?.optJSONArray("requests")?.length()==1}
        compose.runOnUiThread{model.approve(stale,"accept")}
        Assert.assertNull(model.pendingOperation)
        val sent=peer.calls.single{it.optString("action")=="approval.respond"}.getJSONObject("args")
        Assert.assertEquals("cmd-2",sent.getString("requestId"));Assert.assertEquals("ui-0",sent.getString("threadId"))
    }
    @Test fun offlinePendingOperationDoesNotCollapseTheComposerBehindTheKeyboard(){
        peer.active=true;chat();peer.ignoreMessages=true
        compose.runOnUiThread{model.send("QA offline layout")}
        until{model.pendingOperation!=null&&peer.calls.any{it.optString("action")=="message.send"}}
        peer.offline();until{!model.connected&&!model.busy}
        compose.onNodeWithContentDescription("聊天输入框").performClick().performTextInput("断线时仍可编辑草稿")
        compose.waitForIdle()
        val input=compose.onNodeWithContentDescription("聊天输入框")
        input.assertIsDisplayed()
        shot("offline-pending-keyboard")
        val density=context.resources.displayMetrics.density
        val composer=compose.onNodeWithTag("chat-composer").fetchSemanticsNode().layoutInfo.coordinates.boundsInWindow()
        val textBounds=input.fetchSemanticsNode().boundsInRoot
        val imeBottom=ViewCompat.getRootWindowInsets(compose.activity.window.decorView)!!.getInsets(WindowInsetsCompat.Type.ime()).bottom
        Assert.assertTrue("The software keyboard must be visible",imeBottom>0)
        val history=compose.onNodeWithTag("chat-history").fetchSemanticsNode().layoutInfo.coordinates.boundsInWindow()
        Assert.assertTrue("Keyboard mode must retain at least 120 dp of conversation: $history",history.height>=120*density-1)
        compose.onNodeWithText("连接未就绪 · 操作待确认").assertIsDisplayed()

        Assert.assertTrue("Composer must retain a full touch row: $composer",composer.height>=48*density-1)
        // BasicTextField semantics exclude its 13 dp top and bottom padding.
        Assert.assertTrue("Input must retain a readable text line: $textBounds",textBounds.height>=22*density-1)
        Assert.assertTrue("Composer must stay above the keyboard: $composer",composer.bottom<=compose.activity.window.decorView.height-imeBottom+1)
        compose.onNodeWithContentDescription("发送").assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithText("Codex 正在处理").assertDoesNotExist()
        compose.onNodeWithText("查看",substring=false).performClick()
        compose.onNodeWithText("操作结果待确认").assertIsDisplayed()
        compose.onNodeWithText("已查看，清除记录").performClick()
        compose.onNodeWithText("返回检查").performClick()
        Assert.assertNotNull(model.pendingOperation)
        Assert.assertEquals("断线时仍可编辑草稿",model.draft)
        Assert.assertEquals(1,peer.calls.count{it.optString("action")=="message.send"})
        val operationId=model.pendingOperation!!.getString("id")
        compose.runOnUiThread{model.stop()}
        val saved=SecureStore(context).load()
        Assert.assertEquals(operationId,saved.getJSONObject("pending").getString("id"))
        val drafts=saved.getJSONObject("drafts")
        Assert.assertTrue(drafts.keys().asSequence().any{drafts.getString(it)=="断线时仍可编辑草稿"})
    }
    @Test fun webPreviewUsesTheRealTunnelAndCanCollapse(){
        chat();compose.runOnUiThread{model.openBrowser(peer.website.url("/").toString())}
        until(15000){peer.website.requestCount>0&&peer.calls.any{it.optString("action")=="preview.read"}}
        Thread.sleep(1200);shot("03-web-preview")
        compose.onNodeWithContentDescription("收起面板").performClick()
        compose.onNodeWithContentDescription("网页地址").assertDoesNotExist()
        compose.onNodeWithContentDescription("聊天输入框").assertIsDisplayed()
        compose.onNodeWithContentDescription("恢复预览").performClick()
        compose.onNodeWithContentDescription("网页地址").assertIsDisplayed()
        compose.onNodeWithContentDescription("关闭预览").performClick()
        compose.onNodeWithContentDescription("网页地址").assertDoesNotExist()
    }
    @Test fun chatLinksOpenTheDesktopWebsiteInAppAndCanReturnToTheConversation(){
        val url="http://127.0.0.1:${peer.website.port}/"
        peer.messages.put(JSONObject().put("id","web-link").put("turnId","ui-turn").put("role","assistant").put("text","项目已启动：[点击打开]($url)\n\n地址：$url").put("textComplete",true))
        chat()
        fun clickLink(label:String){
            onView(allOf(isAssignableFrom(TextView::class.java),withText(containsString("项目已启动：")))).perform(GeneralClickAction(Tap.SINGLE,{view->
                val text=view as TextView;val offset=text.text.indexOf(label)+label.length/2;val line=text.layout.getLineForOffset(offset)
                val location=IntArray(2);text.getLocationOnScreen(location)
                floatArrayOf(location[0]+text.totalPaddingLeft+text.layout.getPrimaryHorizontal(offset)-text.scrollX,location[1]+text.totalPaddingTop+(text.layout.getLineTop(line)+text.layout.getLineBottom(line))/2f-text.scrollY)
            },Press.FINGER,0,0))
        }
        fun webView(view:View):WebView?=if(view is WebView)view else if(view is ViewGroup)(0 until view.childCount).firstNotNullOfOrNull{webView(view.getChildAt(it))}else null
        fun awaitPage(){
            until(15000){peer.website.requestCount>0&&peer.calls.any{it.optString("action")=="preview.read"}}
            var html=""
            until(15000){webView(compose.activity.window.decorView)?.evaluateJavascript("document.body.innerText"){html=it};html.contains("构建下一种可能")}
            Assert.assertTrue(peer.calls.any{it.optString("action")=="preview.connect"&&it.getJSONObject("args").optString("host")=="127.0.0.1"})
        }
        clickLink("点击打开");until{model.previewExpanded&&model.previewKind=="browser"};awaitPage()
        compose.onNodeWithContentDescription("聊天输入框").assertDoesNotExist();shot("chat-link-fullscreen")
        compose.onNodeWithContentDescription("退出展开预览").performClick()
        compose.onNodeWithContentDescription("聊天输入框").assertIsDisplayed();shot("chat-link-small-window")
        compose.onNodeWithContentDescription("收起面板").performClick()
        clickLink("点击打开");until{model.previewExpanded};awaitPage()
        compose.onNodeWithContentDescription("聊天输入框").assertDoesNotExist()
        compose.onNodeWithContentDescription("关闭预览").performClick()
        clickLink(url);until{model.previewExpanded&&model.previewKind=="browser"};awaitPage()
        instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_BACK").close()
        until{!model.previewExpanded};compose.onNodeWithContentDescription("聊天输入框").assertIsDisplayed()
    }
    @Test fun approvalFilePreviewAppearancePersistenceAndErrorStates(){
        peer.approval=true;chat()
        compose.onNodeWithText("允许本次").performClick()
        until{peer.calls.any{it.optString("action")=="approval.respond"}&&!model.busy}
        Assert.assertEquals("accept",peer.calls.first{it.optString("action")=="approval.respond"}.getJSONObject("args").getString("decision"))
        compose.onNodeWithContentDescription("对话更多操作").performClick();compose.onNodeWithText("查看交付文件",substring=false).performClick()
        compose.onNode(hasText("验收说明.md") and hasAnyAncestor(isDialog())).performScrollTo().performClick()
        until{model.previewFile!=null&&!model.previewLoading}
        Assert.assertTrue(model.previewFile!!.readText().contains("隔离环境"));shot("07-file-preview")
        compose.onNodeWithContentDescription("关闭预览").performClick()
        compose.onNodeWithContentDescription("返回项目").performClick()
        compose.onNodeWithContentDescription("打开设置").performClick()
        compose.onNodeWithText("深色").performScrollTo().assertIsDisplayed().performClick()
        Assert.assertEquals("dark",SecureStore(context).load().getString("appearance"))
        compose.onNodeWithContentDescription("返回工作空间").performClick();shot("05-dark-workspace")
        compose.onNodeWithContentDescription("展开搜索").performClick()
        compose.onNodeWithContentDescription("搜索项目或对话").performTextInput("没有这样的项目或对话")
        compose.runOnUiThread{model.error="网络暂时不可用。已缓存的对话仍可查看，连接恢复后会重新同步。"}
        compose.onNodeWithText("没有找到相关对话").assertIsDisplayed();shot("08-empty-error")
    }

    internal class UiPeer {
        private val instrumentation get()=InstrumentationRegistry.getInstrumentation()
        private val context get()=instrumentation.targetContext
        val server=MockWebServer();val website=MockWebServer()
        val calls=CopyOnWriteArrayList<JSONObject>()
        private val sockets=CopyOnWriteArrayList<WebSocket>()
        private val channels=ConcurrentHashMap<WebSocket,String>()
        var ignoreMessages=false;var active=false;var offlineWriter=false
        @Volatile var clockSkew=false
        @Volatile var accountChecks=0
        val accountUser=JSONObject().put("id","isolated-ui-user").put("username","隔离测试账号").put("role","user").put("accessState","active").put("expiresAt",1893456000000L)
        fun closeLatest(code:Int){sockets.last().close(code,"Isolated recovery test")}
        @Volatile private var desktopIssue:String?=null
        fun desktopEvent(type:String,issue:String?=null){
            desktopIssue=issue
            sockets.forEach{socket->channels[socket]?.let{channel->send(socket,JSONObject().put("type","event").put("channel",channel).put("event",JSONObject().put("type",type).put("desktopIssue",issue)))}}
        }
        fun offline(){sockets.last().send(JSONObject().put("type","status").put("peerOnline",false).toString())}
        private val tcp=ConcurrentHashMap<String,Socket>()
        private val workers=Executors.newCachedThreadPool()
        // Each isolated peer must miss another test's disk image cache.
        private val host="ui-only-"+UUID.randomUUID().toString().replace("-","")
        private val key=Encoding.secret();private val codec=UiDesktopCodec(key,host)
        val profile:JSONObject
        var approval=false
        var reference=false
        val settings=JSONObject().put("model","gpt-6.1-sol").put("reasoningEffort","high").put("permissionMode","auto")
        val settingsByThread=ConcurrentHashMap<String,JSONObject>()
        private fun settingsFor(id:String)=settingsByThread[id]?:settings
        // Return a response body for a simulated failure, or null for the ordinary peer behavior.
        @Volatile var responseOverride:((String,JSONObject)->JSONObject?)?=null
        val projects=JSONArray().put(JSONObject().put("projectId","p1").put("title","codex_android").put("path","/workspace/codex_android")).put(JSONObject().put("projectId","p2").put("title","个人网站").put("path","/workspace/website")).put(JSONObject().put("projectId","p3").put("title","数据分析").put("path","/workspace/analysis"))
        val threads=JSONArray()
        val pendingByThread=ConcurrentHashMap<String,JSONArray>()
        @Volatile var directWriter=false
        @Volatile var sendModes=false
        @Volatile var receipts=false
        @Volatile var liveSettings=false
        val messages=JSONArray()
        private val files=mutableMapOf<String,ByteArray>()
        private val artifacts=JSONArray()
        init{
            listOf("修复自动重连","重新设计手机界面","图片预览优化","模型切换与访问权限设置","添加浏览器预览功能","首页布局优化","添加博客文章页面","移动端适配问题","生成销售数据图表","修复数据导入脚本").forEachIndexed{i,title->threads.put(JSONObject().put("id","ui-$i").put("hostId","local").put("projectId",if(i<5)"p1" else if(i<8)"p2" else "p3").put("title",title).put("status",if(i==0)"running" else "idle").put("updatedAt",java.time.Instant.now().minusSeconds(i*7200L).toString()))}
            fun message(id:String,role:String,text:String)=JSONObject().put("id",id).put("turnId","ui-turn").put("key","ui-turn:$id").put("role",role).put("text",text).put("textComplete",true)
            messages.put(message("user","user","电脑断网恢复后，手机一直连接不上。"))
            messages.put(message("progress","assistant","正在检查电脑与手机的连接状态。"))
            messages.put(message("tool","tool","LOCAL UI TEST\n✓ 连接恢复测试通过\n✓ 握手超时测试通过\n✓ 未确认消息没有重复发送\n\n3 tests passed").put("type","commandExecution").put("title","命令执行").put("command","npm test").put("status","completed").put("exitCode",0).put("hasDetail",true))
            messages.put(message("reply","assistant","已经定位到连接恢复的问题。\n\n修复包含：\n- 主动检测失效连接\n- 网络恢复后重新握手\n- 保留待确认的操作结果\n\n你可以继续查看工具详情和交付文件。"))
            val asset=instrumentation.context.assets.open("desktop-attachment.jpg").use{it.readBytes()};val imageId="a".repeat(32)
            files[imageId]=asset
            val image=JSONObject().put("id",imageId).put("path","desktop-attachment.jpg").put("name","电脑截图.jpg").put("size",asset.size).put("mime","image/jpeg").put("available",true)
            artifacts.put(image);messages.put(message("photo","user","这是我这边的错误截图。").put("attachments",JSONArray().put(image)))
            val docId="b".repeat(32);val doc="# 界面验收\n\n本页来自隔离环境，验证真实文件读取与 Markdown 预览。\n\n- 项目与对话\n- 工具记录\n- 模型与权限\n".toByteArray();files[docId]=doc
            artifacts.put(JSONObject().put("id",docId).put("path","验收说明.md").put("name","验收说明.md").put("size",doc.size).put("mime","text/markdown"))
            website.dispatcher=object:okhttp3.mockwebserver.Dispatcher(){override fun dispatch(request:RecordedRequest)=MockResponse().setHeader("Content-Type","text/html; charset=utf-8").setHeader("Connection","close").setBody("""<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1"><style>body{font:15px system-ui;margin:0;color:#172332;background:#f7faff}nav{padding:18px 22px;border-bottom:1px solid #e7edf5;background:white}main{padding:28px 23px}small{color:#147aff}h1{font-size:30px;line-height:1.35;margin:18px 0}p{color:#78879b;line-height:1.8}button{background:#147aff;border:0;border-radius:9px;padding:13px 22px;color:white}.card{background:white;padding:18px;border:1px solid #e7edf5;border-radius:12px;margin-top:26px}</style><nav><b>⌘ Pocket Studio</b><span style="float:right;color:#147aff">项目</span></nav><main><small>YOUR IDEAS, IN MOTION</small><h1>构建下一种可能。</h1><p>从一个想法开始，<br>在你的工作空间里完成。</p><button>探索项目 →</button><div class="card">真实网页预览<br><p>由本地隔离服务提供，经加密通道访问。</p></div></main>""")}
            website.start()
            val cert=HeldCertificate.Builder().commonName("localhost").addSubjectAlternativeName("localhost").build()
            server.useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory(),false)
            server.dispatcher=object:okhttp3.mockwebserver.Dispatcher(){override fun dispatch(request:RecordedRequest)=if(request.path=="/api/account/me"){accountChecks++;MockResponse().setBody(JSONObject().put("user",accountUser).put("hosts",JSONArray()).toString())}else MockResponse().withWebSocketUpgrade(object:WebSocketListener(){
                override fun onOpen(webSocket:WebSocket,response:Response){sockets.add(webSocket);webSocket.send(JSONObject().put("type","status").put("peerOnline",true).toString())}
                override fun onMessage(webSocket:WebSocket,text:String){
                    val payload=codec.decode(text);val channel=payload.getString("channel")
                    channels[webSocket]=channel
                    if(payload.optString("type")=="hello"){send(webSocket,JSONObject().put("type","hello").put("channel",channel).put("connectorVersion",BuildConfig.VERSION_NAME).put("connectorBuild",BuildConfig.VERSION_CODE).put("desktopReady",!clockSkew&&desktopIssue==null).put("desktopIssue",desktopIssue).put("connectionError",if(clockSkew)"clock-skew"else JSONObject.NULL).apply{if(receipts)put("capabilities",JSONObject().put("command.status",true).put("turn.settings.update",liveSettings))});return}
                    calls.add(payload)
                    if(ignoreMessages&&payload.optString("action")=="message.send")return
                    workers.execute{
                        try{
                            val action=payload.getString("action");val args=payload.getJSONObject("args")
                            val body=responseOverride?.invoke(action,args)?:JSONObject().put("result",handle(action,args))
                            send(webSocket,body.put("type","response").put("channel",channel).put("id",payload.getString("id")))
                        }
                        catch(e:Exception){send(webSocket,JSONObject().put("type","response").put("channel",channel).put("id",payload.getString("id")).put("error",e.message))}
                    }
                }
            })}
            server.start()
            profile=JSONObject().put("relay",server.url("/").toString().trimEnd('/')).put("hostId",host).put("key",key).put("pin",Encoding.hex(MessageDigest.getInstance("SHA-256").digest(cert.certificate.encoded))).put("mobileToken",Encoding.secret()).put("approved",true).put("name","本地 UI 验收电脑")
        }
        // Serialize encryption and enqueueing together so test workers cannot reorder sequence numbers.
        private fun send(socket:WebSocket,payload:JSONObject)=synchronized(codec){socket.send(codec.encode(payload))}
        fun publish(id:String="ui-0"){
            sockets.forEach{socket->channels[socket]?.let{channel->
                val event=JSONObject().put("type","thread.updated").put("data",snapshot(id))
                send(socket,JSONObject().put("type","event").put("channel",channel).put("event",event))
            }}
        }
        fun toolPicture():JSONObject {
            val image=artifacts.getJSONObject(0).put("path","/workspace/codex_android/电脑截图.jpg")
            return JSONObject(image.toString()).put("type","image")
        }
        fun updateMarkdownFile(text:String){
            val id="b".repeat(32);files[id]=text.toByteArray()
            artifacts.objects().first{it.optString("id")==id}.put("size",files[id]!!.size)
        }
        private fun snapshot(id:String):JSONObject{
            val thread=JSONObject((threads.objects().firstOrNull{it.optString("id")==id}?:threads.getJSONObject(0)).toString()).put("id",id).put("settings",JSONObject(settingsFor(id).toString())).put("cwd","/workspace/codex_android")
            if(active)thread.put("activeTurnId","qa-active-turn")
            return JSONObject().apply{if(offlineWriter)put("live",false).put("sendAccess","verify");if(directWriter)put("live",true).put("sendAccess","direct");if(sendModes&&active)put("live",true).put("sendModes",JSONArray(listOf("steer","queue")))}
                .put("thread",thread).put("messages",if(id=="ui-side")JSONArray()else JSONArray(messages.toString())).put("artifacts",if(reference)JSONArray()else artifacts).put("historyComplete",true).put("history",JSONObject().put("total",messages.length()).put("hasEarlier",false)).put("requests",pendingByThread[id]?:if(approval)JSONArray().put(JSONObject().put("id","ui-approval").put("method","item/commandExecution/requestApproval").put("params",JSONObject().put("command",if(reference)"./gradlew :app:testDebugUnitTest --tests \"*ReconnectAckTest\""else"npm test").put("reason","仅用于隔离界面验收").put("cwd","~/Projects/codex_android")))else JSONArray())
        }
        private fun handle(action:String,args:JSONObject):JSONObject=when(action){
            "projects.list"->JSONObject().put("projects",projects)
            "threads.list"->JSONObject().put("threads",threads)
            "models.list"->JSONObject().put("models",JSONArray().also{listOf("gpt-6.1-sol","gpt-6-sol","gpt-6-luna").forEach{id->it.put(JSONObject().put("id",id).put("reasoningEfforts",JSONArray(listOf("low","medium","high"))))}})
            "thread.read"->snapshot(args.getString("threadId"))
            "thread.create"->JSONObject().put("threadId","ui-created").put("hostId","local")
            "thread.settings.update"->{
                val target=settingsFor(args.getString("threadId"))
                listOf("model","reasoningEffort","permissionMode").forEach{if(args.has(it))target.put(it,args.get(it))}
                JSONObject().put("verified",true)
            }
            "queue.manage"->{
                val row=messages.getJSONObject(1)
                require(args.getString("threadId")=="ui-0" && args.getString("version")==row.getString("queueVersion"))
                require(args.getString("queuedSubmissionId")==row.getString("id"))
                val result=JSONObject().put("threadId","ui-0")
                when(args.getString("operation")){
                    "edit"->{row.put("text",args.getString("text")).put("queueVersion","b".repeat(64));result.put("edited",true)}
                    "side"->result.put("sideThreadId","ui-side")
                    "remove"->{messages.remove(1);result.put("removed",true)}
                    "steer"->{messages.remove(1);result.put("removed",true).put("steered",true)}
                    else->error("未知操作")
                }
            }
            "message.send"->JSONObject().put("sent",true)
            "message.submit"->JSONObject().put("queued",args.getString("mode")=="queue").put("threadId",args.getString("threadId"))
            "command.status"->JSONObject().put("state","done").put("result",JSONObject().put("messageId","received"))
            "turn.stop"->{active=false;JSONObject().put("interrupted",true)}
            "message.read"->JSONObject().put("text","LOCAL UI TEST\n完整工具记录，来自隔离服务。").put("nextOffset",30).put("done",true)
            "approval.respond"->{
                approval=false
                pendingByThread.computeIfPresent(args.getString("threadId")){_,list->JSONArray(list.objects().filterNot{it.optString("id")==args.optString("requestId")})}
                JSONObject().put("accepted",true)
            }
            "file.read"->{require(args.getString("threadId").startsWith("ui-"));val bytes=files[args.getString("artifactId")]!!;val offset=args.optInt("offset");val end=(offset+192*1024).coerceAtMost(bytes.size);JSONObject().put("data",android.util.Base64.encodeToString(bytes.copyOfRange(offset,end),android.util.Base64.NO_WRAP)).put("total",bytes.size).put("nextOffset",end).put("done",end==bytes.size)}
            "preview.open"->JSONObject().put("previewId","local-ui-preview")
            "preview.connect"->{require(args.getString("host") in listOf("localhost","127.0.0.1")&&args.getInt("port")==website.port);val id=UUID.randomUUID().toString();tcp[id]=Socket("127.0.0.1",website.port).apply{soTimeout=1500};JSONObject().put("socketId",id)}
            "preview.write"->{tcp[args.getString("socketId")]!!.getOutputStream().apply{write(android.util.Base64.decode(args.getString("data"),android.util.Base64.DEFAULT));flush()};JSONObject()}
            "preview.read"->{val buffer=ByteArray(192*1024);val count=try{tcp[args.getString("socketId")]!!.getInputStream().read(buffer)}catch(_:java.net.SocketTimeoutException){0};JSONObject().put("data",android.util.Base64.encodeToString(buffer.copyOf(count.coerceAtLeast(0)),android.util.Base64.NO_WRAP)).put("done",count<0)}
            "preview.disconnect"->{tcp.remove(args.getString("socketId"))?.close();JSONObject()}
            "preview.close"->{tcp.values.forEach{it.close()};tcp.clear();JSONObject()}
            else->error("Unexpected local UI test request: $action")
        }
        fun close(){
            try{sockets.forEach{it.close(1000,"Local UI test finished")};tcp.values.forEach{it.close()};workers.shutdownNow();server.shutdown();website.shutdown()}
            finally{val cache=java.io.File(context.cacheDir,"message-images/$host");check(!cache.exists()||cache.deleteRecursively()){"Cannot remove isolated UI-test image cache"}}
        }
    }
}
