package dev.codexpocket.app

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Rect
import android.provider.MediaStore
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.allViews
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

// Real encrypted TLS/WebSocket transport, isolated from user computers/chats.
class ThreadStatusTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val filename = "qa-thread-status.enc"
    private lateinit var backup: JSONObject
    private lateinit var peer: ConnectionRecoveryTest.Peer
    private var other: ConnectionRecoveryTest.Peer? = null
    private lateinit var model: PocketModel
    private var oldNotifications = false
    private val appearance = mutableStateOf("light")
    @Volatile private var catalog = emptyList<JSONObject>()
    @Volatile private var listHook: ((JSONObject) -> JSONObject)? = null
    private var releaseList: CountDownLatch? = null

    private fun thread(id: String, title: String, status: String, project: String) = JSONObject()
        .put("id", id).put("hostId", "local").put("title", title).put("status", status)
        .put("projectId", project).put("updatedAt", "2026-10-29T06:20:00Z")
    private fun data(id: String, status: String, revision: Int = 1, stream: String = "status-test", requests: JSONArray = JSONArray()): JSONObject = JSONObject()
        .put("thread", JSONObject(catalog.first { it.getString("id") == id }.toString()).put("status", status))
        .put("source", "desktop-live").put("streamId", stream).put("revision", revision)
        .put("messages", JSONArray()).put("requests", requests)
        .put("history", JSONObject().put("total", 0).put("hasEarlier", false).put("complete", true))
    private fun push(id: String, status: String, revision: Int = 1, requests: JSONArray = JSONArray()) {
        val update = data(id, status, revision, requests = requests)
        val activity = threadActivity(update.getJSONObject("thread"), requests)
        catalog = catalog.map { if (it.getString("id") == id) JSONObject(it.toString()).put("status", activity.wireStatus) else it }
        peer.snapshot(update)
    }
    @Before fun setup() {
        backup = SecureStore(context, filename).load()
        oldNotifications = TaskNotifications.enabled(context)
        context.getSharedPreferences("task-alerts", 0).edit().putBoolean("enabled", false).commit()
        peer = ConnectionRecoveryTest.Peer("thread-status-qa-abcdefghijklmnop")
        peer.profile.put("name", "办公室 Mac")
        catalog = listOf(
            thread("run", "重构手机工作空间", "active", "pocket"),
            thread("approval", "检查目录访问权限", "waitingForApproval", "pocket"),
            thread("idle", "整理安装说明", "idle", "pocket"),
            thread("web", "构建项目预览页面", "inProgress", "web"),
            thread("input", "确认发布说明", "waitingForUserInput", "web"),
        )
        peer.extra = { action, args -> when (action) {
            "threads.list" -> JSONObject().put("threads", JSONArray(catalog)).let { listHook?.invoke(it) ?: it }
            "projects.list" -> JSONObject().put("projects", JSONArray()
                .put(JSONObject().put("projectId", "pocket").put("hostId", "local").put("title", "codex_android"))
                .put(JSONObject().put("projectId", "web").put("hostId", "local").put("title", "web_project")))
            "thread.read" -> data(args.getString("threadId"), catalog.first { it.getString("id") == args.getString("threadId") }.getString("status"), 0)
            else -> null
        } }
    }
    @After fun cleanup() {
        releaseList?.countDown()
        if (::model.isInitialized) compose.runOnUiThread { model.stop() }
        peer.close(); other?.close()
        SecureStore(context, filename).save(backup)
        context.getSharedPreferences("task-alerts", 0).edit().putBoolean("enabled", oldNotifications).commit()
    }
    private fun start() {
        SecureStore(context, filename).save(JSONObject().put("profile", peer.profile)
            .put("computers", JSONArray().put(peer.profile).also { values -> other?.let { values.put(it.profile) } }))
        compose.runOnUiThread { compose.activity.enableEdgeToEdge(); model = PocketModel(context, filename); model.start() }
        until { model.connected && model.threads.size == 5 && model.projects.size == 2 }
    }
    private fun until(timeout: Long = 8000, condition: () -> Boolean) {
        compose.waitUntil(timeout) { var done = false; instrumentation.runOnMainSync { done = condition() }; done }
    }
    private fun activity(id: String) = threadActivity(model.threads.first { it.optString("id") == id })
    private fun runtimeEvent(revision:Int,run:String="active",web:String="active")=JSONObject().put("type","threads.status")
        .put("source","desktop-runtime").put("streamId","runtime-test").put("revision",revision)
        .put("threads",JSONArray().put(JSONObject().put("id","run").put("hostId","local").put("status",run))
            .put(JSONObject().put("id","web").put("hostId","local").put("status",web)))
    @Test fun handshakeAndStatusPushShowAllRunningChatsWithoutOpeningThemOrWaitingForTheListPoll(){
        catalog=catalog.map{JSONObject(it.toString()).put("status","notLoaded")}
        peer.threadStatuses=runtimeEvent(1)
        start()
        until(2000){activity("run")==ThreadActivity.RUNNING&&activity("web")==ThreadActivity.RUNNING}
        Assert.assertFalse(peer.actions.contains("thread.read"));Assert.assertNull(model.selected)
        peer.event(runtimeEvent(3,"idle","waitingForApproval"))
        until(2000){activity("run")==ThreadActivity.IDLE&&activity("web")==ThreadActivity.APPROVAL}
        peer.event(runtimeEvent(2))
        Thread.sleep(100);compose.waitForIdle()
        Assert.assertEquals(ThreadActivity.IDLE,activity("run"));Assert.assertEquals(ThreadActivity.APPROVAL,activity("web"))
        // Returning to the foreground must use the new handshake observation,
        // even when thread/list still has no runtime evidence.
        compose.runOnUiThread{model.stop()}
        peer.threadStatuses=runtimeEvent(1,"active","idle")
        compose.runOnUiThread{model.start()}
        until(2000){model.connected&&activity("run")==ThreadActivity.RUNNING&&activity("web")==ThreadActivity.IDLE}
        Assert.assertFalse(peer.actions.contains("thread.read"))
    }
    private fun show() { compose.setContent { PocketTheme(appearance.value) { PocketApp(model, {}, null, {}) } } }

    @Test fun missingRuntimeNeverClaimsZeroRunningAndRecoveryCannotBeUndoneByAnOlderFailure(){
        catalog=catalog.map{JSONObject(it.toString()).put("status","notLoaded")}
        peer.threadStatuses=runtimeEvent(1,"notLoaded","notLoaded").put("availability","unavailable")
        start();show()
        compose.onNodeWithContentDescription("筛选运行中对话").performClick()
        compose.onNodeWithText("正在确认对话状态").assertIsDisplayed()
        compose.onNodeWithText("暂无运行中的对话").assertDoesNotExist()
        Assert.assertFalse(model.runtimeStatusAvailable)
        peer.event(runtimeEvent(3).put("availability","available"))
        until{model.runtimeStatusAvailable&&activity("run")==ThreadActivity.RUNNING}
        peer.event(runtimeEvent(2,"notLoaded","notLoaded").put("availability","unavailable"))
        Thread.sleep(100);compose.waitForIdle()
        Assert.assertTrue(model.runtimeStatusAvailable)
        Assert.assertEquals(ThreadActivity.RUNNING,activity("run"))
        peer.event(runtimeEvent(4,"idle","idle").put("availability","available"))
        until{activity("run")==ThreadActivity.IDLE&&activity("web")==ThreadActivity.IDLE}
        compose.onNodeWithText("暂无运行中的对话").assertIsDisplayed()
        screenshot("runtime-status-recovered")
    }

    @Test fun invalidatedRuntimeClearsOldRunningEvidenceAndReconnectResetsAvailability(){
        catalog=catalog.map{JSONObject(it.toString()).put("status","notLoaded")}
        peer.threadStatuses=runtimeEvent(1).put("availability","available")
        start()
        val invalid=runtimeEvent(2,"unknown","active").put("availability","partial")
        invalid.getJSONArray("threads").getJSONObject(0).put("runtimeInvalidated",true)
        peer.event(invalid)
        until{activity("run")==ThreadActivity.UNKNOWN&&model.runtimeAvailability=="partial"}
        compose.runOnUiThread{model.stop()}
        peer.threadStatuses=runtimeEvent(1,"idle","idle").put("availability","available")
        compose.runOnUiThread{model.start()}
        until{model.connected&&model.runtimeStatusAvailable&&activity("run")==ThreadActivity.IDLE}
    }
    private fun screenshot(name: String) {
        compose.waitForIdle(); Thread.sleep(400)
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$name.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/CodexPocket-QA")
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)!!
        context.contentResolver.openOutputStream(uri)!!.use { instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun contextIndicatorIsOptionalFollowsThisChatAndNeverUsesCumulativeTokens(){
        val original=peer.extra
        peer.extra={action,args->if(action=="thread.read" && args.optBoolean("includeContextUsage") && args.optString("threadId")=="idle"){
            data("idle","idle",2).apply {
                put("historyComplete",true)
                getJSONObject("thread").put("settings",JSONObject().put("model","gpt-6.3-astra")
                    .put("reasoningEffort","high").put("permissionMode","auto"))
            }.put("tokenUsage",JSONObject().put("modelContextWindow",200000)
                .put("total",JSONObject().put("totalTokens",870000)).put("last",JSONObject().put("totalTokens",84000)))
        }else original?.invoke(action,args)}
        start()
        compose.runOnUiThread{model.openThread(catalog.first{it.getString("id")=="idle"})}
        until{!model.loadingThread&&model.snapshot!=null}
        compose.setContent{PocketTheme("light"){ChatScreen(model)}}
        compose.onNodeWithContentDescription("上下文已用 42%").assertDoesNotExist()
        compose.onNodeWithContentDescription("对话更多操作").performClick()
        compose.onNodeWithText("显示上下文占用").performScrollTo().performClick()
        until{model.snapshot?.has("tokenUsage")==true}
        compose.onNodeWithContentDescription("上下文已用 42%").assertIsDisplayed()
        screenshot("context-indicator")
        compose.onNodeWithContentDescription("上下文已用 42%").performClick()
        compose.onNodeWithText("84,000 / 200,000 Token").assertIsDisplayed()
        screenshot("context-window")
        compose.onNodeWithText("完成").performClick()
        Assert.assertTrue(SecureStore(context,filename).load().optBoolean("showContextUsage"))
        // A settings-only desktop push has no count, even when thread.read
        // just recovered a count from disk. Only a new usable value replaces it.
        peer.snapshot(data("idle","idle",3).put("tokenUsage",JSONObject.NULL))
        until{model.snapshot?.optInt("revision")==3}
        compose.onNodeWithContentDescription("上次上下文已用 42%").assertIsDisplayed()
        peer.snapshot(data("idle","idle",4).put("tokenUsage",JSONObject().put("modelContextWindow",200000)
            .put("last",JSONObject().put("totalTokens",96000))))
        until{model.snapshot?.optInt("revision")==4}
        compose.onNodeWithContentDescription("上下文已用 48%").assertIsDisplayed()
        compose.runOnUiThread{model.openThread(catalog.first{it.getString("id")=="run"})}
        until{!model.loadingThread&&model.snapshot?.getJSONObject("thread")?.getString("id")=="run"}
        compose.onNodeWithContentDescription("上下文已用 42%").assertDoesNotExist()
        compose.onNodeWithContentDescription("上下文暂无统计").assertIsDisplayed()
        compose.onNodeWithContentDescription("对话更多操作").performClick()
        compose.onNodeWithText("隐藏上下文占用").performScrollTo().performClick()
        compose.onNodeWithContentDescription("上下文暂无统计").assertDoesNotExist()
        Assert.assertFalse(SecureStore(context,filename).load().optBoolean("showContextUsage"))
        Assert.assertFalse(peer.actions.contains("account.usage"))
    }

    @Test fun openedChatConsumesRuntimeCompletionAndShowsProgressWhileOutputIsQuiet(){
        start()
        compose.runOnUiThread{model.openThread(catalog.first{it.getString("id")=="run"})}
        until{!model.loadingThread&&model.snapshot!=null}
        compose.setContent{PocketTheme("light"){ChatScreen(model)}}
        compose.onNodeWithContentDescription("任务实时进度").assertIsDisplayed()
        peer.event(runtimeEvent(10,"idle","active"))
        until{threadActivity(model.snapshot!!.getJSONObject("thread"))==ThreadActivity.IDLE}
        compose.onNodeWithContentDescription("任务实时进度").assertDoesNotExist()
    }
    @Test fun liveReadConfirmsCompletionAfterTheLastRuntimeSampleWasActive() {
        catalog = catalog.map { JSONObject(it.toString()).put("status", "notLoaded") }
        peer.threadStatuses = runtimeEvent(1)
        val original = peer.extra
        val readStatus = AtomicReference("idle")
        peer.extra = { action, args ->
            if (action == "thread.read") data(args.getString("threadId"), readStatus.get(), 2).put("live", true)
            else original?.invoke(action, args)
        }
        start()
        Assert.assertEquals(ThreadActivity.RUNNING, activity("run"))
        compose.runOnUiThread { model.openThread(model.threads.first { it.optString("id") == "run" }) }
        until { !model.loadingThread && activity("run") == ThreadActivity.IDLE }
        Assert.assertEquals(ThreadActivity.IDLE, threadActivity(model.snapshot!!.getJSONObject("thread")))
        compose.runOnUiThread { model.refresh() }
        peer.event(runtimeEvent(2, "notLoaded"))
        until { activity("run") == ThreadActivity.IDLE }
        // A later real start and pending approval are not masked by the completion.
        readStatus.set("active")
        peer.event(runtimeEvent(3, "active"))
        until { activity("run") == ThreadActivity.RUNNING }
        readStatus.set("waitingForApproval")
        peer.event(runtimeEvent(4, "waitingForApproval"))
        until { activity("run") == ThreadActivity.APPROVAL }
    }

    @Test fun detailDeleteAcceptsRunningAndWaitingThreadsAndOnlyClosesWhenComputerDeletes() {
        val original = peer.extra
        peer.extra = { action, args -> when (action) {
            "thread.delete" -> {
                Assert.assertEquals("run", args.getString("threadId"))
                Assert.assertEquals("local", args.getString("hostId"))
                catalog = catalog.map { if(it.optString("id")=="run") JSONObject(it.toString())
                    .put("managementAction","thread.delete").put("managementStatus","pending").put("managementReason","writer-busy") else it }
                JSONObject().put("pending", true).put("verified", false).put("managementReason", "writer-busy")
            }
            else -> original?.invoke(action, args)
        } }
        start(); show()
        compose.runOnUiThread { model.openThread(model.threads.first { it.optString("id") == "run" }) }
        until { !model.loadingThread && model.snapshot != null }
        fun openDeleteMenu() {
            compose.onNodeWithContentDescription("对话更多操作").performClick()
            // Delete is pinned below the scrolling actions, not an item in them.
            compose.onNodeWithText("删除对话").assertIsDisplayed().assertIsEnabled()
            compose.onNodeWithText("连接诊断").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("删除对话").assertIsDisplayed().assertIsEnabled()
        }
        openDeleteMenu()
        compose.onNodeWithText("删除对话").performClick()
        compose.onNodeWithText("删除对话？").assertIsDisplayed()
        compose.onNodeWithText("项目文件不会删除。", substring = true).assertIsDisplayed()
        screenshot("thread-delete-confirmation")
        compose.onNodeWithText("取消").performClick()
        Assert.assertFalse(peer.actions.contains("thread.delete"))

        push("run", "active", 2, requests = JSONArray().put(JSONObject().put("id", "ask").put("method", "item/tool/requestUserInput")))
        until { activity("run") == ThreadActivity.INPUT }
        openDeleteMenu()
        compose.onNodeWithText("删除对话").performClick()
        compose.onNodeWithText("确认删除").performClick()
        until { model.selected?.optString("managementStatus")=="pending" && !model.busy }
        compose.onNodeWithText("电脑暂时占用，待删除 · 电脑连接器会自动处理").assertIsDisplayed()
        compose.runOnUiThread { Assert.assertEquals("run", model.selected?.optString("id")) }

        catalog = catalog.map { if(it.optString("id")=="run") JSONObject(it.toString()).put("managementReason","verifying") else it }
        peer.event(JSONObject().put("type","catalog.updated"))
        until { model.selected?.optString("managementReason")=="verifying" }
        compose.onNodeWithText("正在确认删除结果").assertIsDisplayed()

        catalog = catalog.filterNot { it.optString("id") == "run" }
        peer.event(JSONObject().put("type","thread.managed").put("threadId","run").put("action","thread.delete").put("verified",true))
        until { model.selected == null && model.threads.none { it.optString("id") == "run" } }
        Assert.assertEquals(1, peer.actions.count { it == "thread.delete" })
    }

    private fun stoppedSnapshot(revision:Int=2) = data("idle","notLoaded",revision)
        .put("source","codex-app-server").put("live",false)
        .put("stoppedTurn",JSONObject().put("id","T1").put("durationMs",19123))
        .put("messages",JSONArray().put(JSONObject().put("role","assistant").put("id","partial").put("turnId","T1").put("text","中断前的回复")))
        .also{it.getJSONObject("thread").put("lastTurnId","T1").put("lastTurnStatus","interrupted")}

    private fun interruptionSnapshot(reason:String)=stoppedSnapshot().apply{
        val live=reason=="desktopExit"
        put("live",live).put("sendAccess",if(live)"direct" else "verify")
        if(!live)remove("stoppedTurn")
        getJSONObject("thread").put("interruptionReason",reason).put("status",if(live)"idle" else "notLoaded")
            .put("settings",JSONObject().put("model","gpt-6.3-astra").put("reasoningEffort","max").put("permissionMode","auto"))
        put("historyComplete",true)
        getJSONObject("history").put("total",2).put("hasLater",false)
        fun message(order:Int,role:String,text:String)=JSONObject().put("turnId","T1").put("order",order)
            .put("id","m$order").put("key","T1:m$order").put("role",role).put("text",text)
        put("messages",JSONArray()
            .put(message(0,"user","帮我整理一下安装说明，分开写手机和电脑的步骤。"))
            .put(message(1,"assistant","我已经整理好手机端的步骤，接下来核对电脑端的安装流程。")))
    }

    @Test fun desktopExitOffersAChoiceAndNeverResendsOnItsOwn(){
        val original=peer.extra
        catalog.first{it.getString("id")=="idle"}.put("lastTurnStatus","interrupted")
            .put("lastTurnId","T1").put("interruptionReason","desktopExit")
        peer.extra={action,args->when(action){
            "thread.read"->interruptionSnapshot("desktopExit")
            "message.send"->JSONObject().put("submitted",true)
            else->original?.invoke(action,args)
        }}
        start();show()
        compose.onNodeWithContentDescription("整理安装说明，已中断").assertIsDisplayed()
        screenshot("interrupted-list")
        compose.onNodeWithContentDescription("整理安装说明，已中断").performClick()
        until{stoppedTurnId(model.snapshot)=="T1"&&!model.loadingThread}
        compose.onNodeWithText("任务已中断，已用时 19 秒").assertIsDisplayed()
        compose.onNodeWithText("继续任务").assertIsEnabled()
        screenshot("interrupted-choice")
        compose.onNodeWithText("暂不继续").performClick()
        compose.onNodeWithContentDescription("继续任务").assertDoesNotExist()
        compose.runOnUiThread{model.refreshSelectedSnapshot(force=true)}
        compose.onNodeWithText("查看选项").assertIsDisplayed().performClick()
        Assert.assertTrue(peer.messages.isEmpty())
        compose.onNodeWithText("继续任务").performClick()
        until{peer.messages.size==1 && model.pendingOperation==null && !model.checkingContinuation}
        val sent=peer.messages.single()
        Assert.assertEquals("idle",sent.getString("threadId"))
        Assert.assertEquals("T1",sent.getString("expectedStoppedTurnId"))
        Assert.assertEquals("继续",sent.getString("text"))
        compose.onNodeWithText("继续任务").assertDoesNotExist()
    }

    @Test fun missingWriterOffersOnlyVerificationUntilANewTurnStarts(){
        val original=peer.extra
        val read=AtomicReference(interruptionSnapshot("writerMissing"))
        peer.extra={action,args->if(action=="thread.read")read.get() else original?.invoke(action,args)}
        start()
        compose.runOnUiThread{model.openThread(catalog.first{it.getString("id")=="idle"})}
        until{model.snapshot!=null&&!model.loadingThread}
        compose.setContent{PocketTheme("dark"){ChatScreen(model)}}
        compose.onNodeWithText("任务可能中断").assertIsDisplayed()
        compose.onNodeWithText("继续任务").assertDoesNotExist()
        compose.onNodeWithContentDescription("继续任务").assertDoesNotExist()
        compose.runOnUiThread{model.continueTurn("T1")}
        screenshot("interruption-check")
        read.set(data("idle","active",3).put("live",true).also{
            it.getJSONObject("thread").put("activeTurnId","T2").put("lastTurnId","T2")
        })
        compose.onNodeWithText("刷新状态").performClick()
        until{model.snapshot?.optInt("revision")==3}
        compose.onNodeWithText("任务可能中断").assertDoesNotExist()
        compose.onNodeWithText("任务运行中").assertIsDisplayed()
        Assert.assertTrue(peer.messages.isEmpty())
        Assert.assertNull(model.threads.first{it.optString("id")=="idle"}.recentCompletionAt(System.currentTimeMillis()))
    }

    @Test fun liveRecheckOverridesAnInferredInterruptionOfTheSameTurn(){
        val original=peer.extra
        val read=AtomicReference(interruptionSnapshot("writerMissing"))
        peer.extra={action,args->if(action=="thread.read")read.get() else original?.invoke(action,args)}
        start()
        compose.runOnUiThread{model.openThread(catalog.first{it.getString("id")=="idle"})}
        until{model.snapshot!=null&&!model.loadingThread}
        read.set(data("idle","active",3).put("live",true).also{
            it.getJSONObject("thread").put("activeTurnId","T1").put("lastTurnId","T1").put("lastTurnStatus","inProgress")
        })
        compose.runOnUiThread{model.refreshSelectedSnapshot(force=true)}
        until{model.snapshot?.optInt("revision")==3}
        val current=model.snapshot!!.getJSONObject("thread")
        Assert.assertEquals(ThreadActivity.RUNNING,threadActivity(current))
        Assert.assertFalse(current.has("interruptionReason"))
        Assert.assertEquals(ThreadActivity.RUNNING,activity("idle"))
        Assert.assertTrue(peer.messages.isEmpty())
    }

    @Test fun interruptionHintAloneCannotAuthorizeContinuationOrOverrideOtherOutcomes(){
        val sample=stoppedSnapshot().put("live",true)
        val thread=sample.getJSONObject("thread")
        thread.put("interruptionReason","writerMissing")
        Assert.assertNull(stoppedTurnId(sample))
        sample.remove("stoppedTurn")
        thread.put("interruptionReason","desktopExit")
        Assert.assertNull(stoppedTurnId(sample))
        Assert.assertNull(taskPause(thread,JSONArray().put(JSONObject().put("method","item/commandExecution/requestApproval"))))
        Assert.assertNull(taskPause(thread.put("runtimeInvalidated",true)))
        thread.remove("runtimeInvalidated")
        Assert.assertNull(taskPause(thread.put("lastTurnStatus","completed")))
        Assert.assertEquals(TaskPause.CANCELLED,taskPause(thread.put("lastTurnStatus","cancelled")))
        Assert.assertEquals(TaskPause.STOPPED,taskPause(thread.put("lastTurnStatus","stopped")))
    }

    @Test fun privateStopExplainsTheNextStepAndProjectErrorsStayOutOfChat(){
        val original=peer.extra
        val read=AtomicReference(stoppedSnapshot())
        peer.extra={action,args->if(action=="thread.read")read.get() else original?.invoke(action,args)}
        start()
        peer.requestError={action,_->if(action=="projects.list")"connect ENOENT ipc.sock" else null}
        compose.runOnUiThread{model.refresh()}
        until{model.projectListIssue!=null}
        compose.setContent{PocketTheme("light"){PocketApp(model,{},null,{})}}
        compose.onNodeWithText("项目列表暂时无法更新，正在重试。").assertIsDisplayed()
        Assert.assertEquals(2,model.projects.size)
        compose.runOnUiThread{model.openThread(catalog.first{it.getString("id")=="idle"})}
        until{stoppedTurnId(model.snapshot)=="T1"&&!model.loadingThread}
        compose.onNodeWithText("请在电脑的原对话中继续。").assertIsDisplayed()
        compose.onNodeWithContentDescription("请在电脑上继续").assertIsNotEnabled()
        compose.onNodeWithText("项目列表暂时无法更新，正在重试。").assertDoesNotExist()
        compose.onNodeWithContentDescription("继续任务").assertDoesNotExist()
        compose.runOnUiThread{model.continueTurn("T1")}
        Assert.assertTrue(peer.messages.isEmpty())
        Assert.assertNull(model.error)
        val queued=stoppedSnapshot(3)
        queued.getJSONArray("messages").put(JSONObject().put("role","user").put("type","queuedUserMessage").put("turnId","queued").put("id","next").put("text","补充说明"))
        read.set(queued);peer.requestError=null
        until(12000){model.snapshot?.optInt("revision")==3 && model.projectListIssue==null}
        compose.onNodeWithText("请在电脑的原对话中启动排队消息。").assertIsDisplayed()
        compose.onNodeWithContentDescription("请在电脑上继续").assertIsNotEnabled()
        compose.onNodeWithContentDescription("继续任务").assertDoesNotExist()
        Assert.assertNull(model.error)
    }

    @Test fun stoppedChatRechecksAnUnknownQueueAndRecoversWithoutLeavingThePage(){
        val original=peer.extra
        val read=AtomicReference(stoppedSnapshot().put("live",true).put("queueUnavailable",true))
        peer.extra={action,args->if(action=="thread.read")read.get() else original?.invoke(action,args)}
        start();compose.runOnUiThread{model.openThread(catalog.first{it.getString("id")=="idle"})}
        until{stoppedTurnId(model.snapshot)=="T1"&&!model.loadingThread}
        compose.setContent{PocketTheme("light"){ChatScreen(model)}}
        compose.onNodeWithContentDescription("正在核对排队消息").assertIsNotEnabled()
        compose.runOnUiThread{model.continueTurn("T1")}
        read.set(stoppedSnapshot(3).put("live",true))
        until(14000){model.snapshot?.optInt("revision")==3}
        compose.onNodeWithContentDescription("继续任务").assertIsEnabled()
        Assert.assertTrue(peer.messages.isEmpty())
    }

    @Test fun stoppingOnComputerUpdatesTheOpenChatAndContinueSubmitsOnlyOnce(){
        val original=peer.extra
        val read=AtomicReference(data("idle","active").put("live",false).put("source","codex-app-server").also{
            it.getJSONObject("thread").put("activeTurnId","T1").put("lastTurnId","T1").put("lastTurnStatus","inProgress")
        })
        peer.extra={action,args->when(action){
            "thread.read"->read.get()
            "message.send"->JSONObject().put("submitted",true)
            else->original?.invoke(action,args)
        }}
        start();compose.runOnUiThread{model.openThread(catalog.first{it.getString("id")=="idle"})}
        until{model.snapshot!=null&&!model.loadingThread}
        compose.setContent{PocketTheme("light"){ChatScreen(model)}}
        compose.onNodeWithText("任务运行中").assertIsDisplayed()
        compose.onNodeWithContentDescription("停止").assertDoesNotExist()
        read.set(stoppedSnapshot().put("live",true))
        until(12000){stoppedTurnId(model.snapshot)=="T1"}
        compose.onNodeWithText("任务已停止，已用时 19 秒").assertIsDisplayed()
        // Markdown replies are Android TextViews, outside the Compose text tree.
        until {
            compose.activity.window.decorView.allViews.filterIsInstance<TextView>().any {
                it.isShown && it.getGlobalVisibleRect(Rect()) && it.text.toString().trim() == "中断前的回复"
            }
        }
        compose.onNodeWithText("这条对话暂未更新").assertDoesNotExist()
        compose.onNodeWithContentDescription("聊天输入框").performTextInput("补充说明")
        compose.onNodeWithContentDescription("发送").assertIsEnabled()
        compose.onNodeWithContentDescription("聊天输入框").performTextClearance()
        compose.onNodeWithContentDescription("继续任务").assertIsEnabled().performClick()
        until{peer.messages.size==1 && model.pendingOperation==null && !model.loadingThread}
        compose.runOnUiThread{model.continueTurn("T1")}
        compose.onNodeWithContentDescription("继续任务").assertDoesNotExist()
        val sent=peer.messages.single()
        Assert.assertEquals("idle",sent.getString("threadId"));Assert.assertEquals("继续",sent.getString("text"))
        Assert.assertEquals("T1",sent.getString("expectedStoppedTurnId"));Assert.assertFalse(sent.has("fileReferences"))
        val queued=stoppedSnapshot(3)
        queued.getJSONArray("messages").put(JSONObject().put("role","user").put("type","queuedUserMessage").put("turnId","queued").put("id","next").put("text","继续"))
        read.set(queued);peer.snapshot(queued)
        until{model.snapshot?.optInt("revision")==3}
        compose.onNodeWithText(" · 已排队").assertIsDisplayed()
        val next=data("idle","active",4).also{it.getJSONObject("thread").put("activeTurnId","T2").put("lastTurnId","T2").put("lastTurnStatus","inProgress")}
        read.set(next);peer.snapshot(next)
        until{model.snapshot?.optInt("revision")==4}
        compose.onNodeWithContentDescription("停止").assertIsEnabled()
        Assert.assertEquals(1,peer.messages.size)
    }

    @Test fun continuationRechecksTheTurnAndNeverSubmitsAfterADesktopRestart(){
        val original=peer.extra
        val read=AtomicReference(stoppedSnapshot().put("live",true))
        peer.extra={action,args->if(action=="thread.read")read.get() else original?.invoke(action,args)}
        start();compose.runOnUiThread{model.openThread(catalog.first{it.getString("id")=="idle"})}
        until{stoppedTurnId(model.snapshot)=="T1"&&!model.loadingThread}
        read.set(data("idle","active",3).also{it.getJSONObject("thread").put("lastTurnId","T2").put("activeTurnId","T2")})
        compose.runOnUiThread{model.continueTurn("T1");model.continueTurn("T1")}
        until{model.snapshot?.optInt("revision")==3&&!model.checkingContinuation}
        Assert.assertEquals(ThreadActivity.RUNNING,threadActivity(model.snapshot!!.getJSONObject("thread")))
        Assert.assertTrue(peer.messages.isEmpty())
    }

    @Test fun continueStopsIfLiveControlDisappearsDuringRecheck(){
        val original=peer.extra
        val read=AtomicReference(stoppedSnapshot().put("live",true))
        peer.extra={action,args->if(action=="thread.read")read.get() else original?.invoke(action,args)}
        start();compose.runOnUiThread{model.openThread(catalog.first{it.getString("id")=="idle"})}
        until{stoppedTurnId(model.snapshot)=="T1"&&!model.loadingThread}
        read.set(stoppedSnapshot(3))
        compose.runOnUiThread{model.continueTurn("T1")}
        until{model.snapshot?.optInt("revision")==3&&!model.checkingContinuation}
        Assert.assertTrue(peer.messages.isEmpty())
        Assert.assertNull(model.pendingOperation)
    }

    @Test fun connectorReminderFollowsTheActiveHandshakeAndDoesNotInterruptChat(){
        peer.connectorVersion="0.9.29.1";peer.connectorBuild=89
        start();show()
        compose.onNodeWithTag("connector-update-notice").assertIsDisplayed().performClick()
        compose.onNodeWithText("电脑连接器 0.9.29.1（89）",substring=true).assertIsDisplayed()
        compose.onNodeWithText("无需退出 Codex",substring=true).assertIsDisplayed()
        compose.onNodeWithText("知道了").performClick()
        peer.connectorVersion=BuildConfig.VERSION_NAME;peer.connectorBuild=BuildConfig.VERSION_CODE
        compose.runOnUiThread{model.reconnectNow()}
        until{model.connected&&model.connectorRelease?.version==BuildConfig.VERSION_NAME}
        compose.onNodeWithTag("connector-update-notice").assertDoesNotExist()
        peer.connectorVersion=null;peer.connectorBuild=null
        compose.runOnUiThread{model.reconnectNow()}
        until{model.connected&&model.connectorRelease?.display=="未报告版本"}
        compose.onNodeWithText("电脑未报告版本，请检查连接器更新").assertIsDisplayed()
        Assert.assertTrue(peer.messages.isEmpty())
    }

    @Test fun readOnlyIsNotOfflineAndRefreshNeverAutoSendsADraft(){
        val original=peer.extra
        val access=AtomicReference("read-only")
        peer.extra={action,args->if(action=="thread.read")data("idle","idle").put("live",true).put("sendAccess",access.get()) else original?.invoke(action,args)}
        start();compose.runOnUiThread{model.openThread(catalog.first{it.getString("id")=="idle"})}
        until{model.chatSendAccess==ChatSendAccess.READ_ONLY}
        compose.setContent{PocketTheme("dark"){ChatScreen(model)}}
        compose.onNodeWithContentDescription("聊天输入框").performTextInput("手机草稿")
        compose.onNodeWithContentDescription("发送").assertIsNotEnabled()
        compose.onNodeWithTag("chat-send-access").assertTextContains("暂不可发送",substring=true)
        Assert.assertTrue(model.connected)
        compose.runOnUiThread{model.send(model.draft)}
        Assert.assertTrue(peer.messages.isEmpty());Assert.assertEquals("手机草稿",model.draft)
        access.set("direct")
        compose.onNodeWithText("刷新对话").performClick()
        until{model.chatSendAccess==ChatSendAccess.DIRECT}
        compose.onNodeWithText(" · 可发送").assertIsDisplayed()
        Assert.assertNull(model.error)
        Assert.assertTrue(peer.messages.isEmpty());Assert.assertEquals("手机草稿",model.draft)
        compose.onNodeWithContentDescription("发送").assertIsEnabled().performClick()
        until{peer.messages.size==1&&!model.busy&&model.pendingOperation==null}
        Assert.assertEquals("手机草稿",peer.messages.single().getString("text"))
    }

    @Test fun unchangedLiveSnapshotAfterRefusalDoesNotAnnounceRecoveryOrResend(){
        val original=peer.extra
        val reads=java.util.concurrent.atomic.AtomicInteger()
        peer.requestErrorCode="DESKTOP_OWNER_UNAVAILABLE"
        peer.requestError={action,_->if(action=="message.send")"原对话暂不可写" else null}
        peer.extra={action,args->if(action=="thread.read")data("idle","idle",reads.incrementAndGet()).put("live",true).put("sendAccess","direct") else original?.invoke(action,args)}
        start();compose.runOnUiThread{model.openThread(catalog.first{it.getString("id")=="idle"})}
        until{model.chatSendAccess==ChatSendAccess.DIRECT}
        compose.setContent{PocketTheme("light"){ChatScreen(model)}}
        compose.onNodeWithContentDescription("聊天输入框").performTextInput("只发一次")
        compose.onNodeWithContentDescription("发送").performClick()
        until{model.snapshot?.optInt("revision")==2 && model.pendingOperation==null}
        compose.onNodeWithText(" · 可发送").assertDoesNotExist()
        compose.onNodeWithText("检查版本").performClick()
        compose.onNodeWithText("未报告版本",substring=true).assertIsDisplayed()
        compose.onNodeWithText("知道了").performClick()
        Assert.assertEquals(ChatSendAccess.REFUSED,model.chatSendAccess)
        Assert.assertEquals("原对话暂不可写",model.error)
        Assert.assertEquals("只发一次",model.draft);Assert.assertEquals(1,peer.messages.size)
    }

    @Test fun idleHistoryDoesNotPromiseSendingBeforeTheDesktopIsAttached(){
        val original=peer.extra
        val live=java.util.concurrent.atomic.AtomicBoolean(false)
        val text="继续检查刚才的结果"
        peer.requestErrorCode="DESKTOP_OWNER_UNAVAILABLE"
        peer.requestError={action,_->if(action=="message.send"&&!live.get())"消息尚未发送，草稿已保留。请在 Mac 连接器的“连接 Codex”中开启“跨端同步”，打开原对话后再发送。" else null}
        peer.extra={action,args->when(action){
            "thread.read"->data("idle","idle").put("source","codex-app-server").put("live",live.get())
            "message.send"->JSONObject().put("submitted",true)
            else->original?.invoke(action,args)
        }}
        start();compose.runOnUiThread{model.openThread(catalog.first{it.getString("id")=="idle"})}
        until{model.snapshot?.optBoolean("live")==false&&!model.loadingThread}
        compose.setContent{PocketTheme("light"){ChatScreen(model)}}
        compose.onNodeWithText(" · 定时更新").assertIsDisplayed()
        compose.onNodeWithTag("chat-send-access").assertTextContains("发送时由电脑确认",substring=true)
        compose.onNodeWithText("排队",substring=true).assertDoesNotExist()
        compose.onNodeWithText("这条对话暂未更新").assertDoesNotExist()
        compose.onNodeWithContentDescription("聊天输入框").performTextInput(text)
        compose.onNodeWithContentDescription("发送").performClick()
        until{peer.messages.size==1&&model.pendingOperation==null&&model.draft==text}
        compose.onNodeWithText(" · 可继续").assertDoesNotExist()
        Assert.assertTrue(model.error.orEmpty().contains("跨端同步"))
        compose.onNodeWithTag("chat-send-access").assertTextContains("上次未发送",substring=true)
        Assert.assertEquals(text,SecureStore(context,filename).load().getJSONObject("drafts").getString("5:local:idle"))
        live.set(true)
        compose.onNodeWithText("刷新对话").assertIsEnabled().performClick()
        until(10000){model.chatSyncIssue==null&&model.snapshot?.optBoolean("live")==true}
        Assert.assertTrue(peer.commands.last{it.optString("action")=="thread.read"}.getJSONObject("args").optBoolean("recoverLive"))
        compose.onNodeWithText(" · 可继续").assertIsDisplayed()
        Assert.assertNull(model.error)
        Assert.assertEquals("对话已恢复，草稿未发送。请确认后点发送。",model.notice)
        Assert.assertEquals(1,peer.messages.size)
        compose.onNodeWithContentDescription("发送").performClick()
        until{peer.messages.size==2&&!model.busy&&model.pendingOperation==null&&model.draft.isEmpty()}
        Assert.assertTrue(peer.messages.all{it.getString("threadId")=="idle"&&it.getString("text")==text})
    }

    @Test fun pendingHistorySendShowsProcessingThenRestoresTheDraftOnConfirmedRefusal(){
        val original=peer.extra
        val queries=java.util.concurrent.atomic.AtomicInteger()
        val text="这条测试消息只发送一次"
        peer.capabilities.put("command.status",true).put("connection.ping",true)
        peer.ignoreMessages=true
        peer.extra={action,args->when(action){
            "thread.read"->data("idle","idle").put("source","codex-app-server").put("live",false)
            "command.status"->if(queries.incrementAndGet()==1)JSONObject().put("state","running") else
                JSONObject().put("state","rejected").put("errorCode","DESKTOP_OWNER_UNAVAILABLE")
                    .put("sendReason","desktop-not-verified").put("error","未能确认桌面应用正在运行。消息尚未发送，草稿已保留。")
            else->original?.invoke(action,args)
        }}
        start();compose.runOnUiThread{model.openThread(catalog.first{it.getString("id")=="idle"})}
        until{model.snapshot?.optBoolean("live")==false&&!model.loadingThread}
        compose.setContent{PocketTheme("light"){ChatScreen(model)}}
        compose.onNodeWithContentDescription("聊天输入框").performTextInput(text)
        compose.onNodeWithContentDescription("发送").performClick()
        until{peer.messages.size==1&&model.pendingOperation!=null}
        val id=model.pendingOperation!!.getString("id")
        val initial=model.pendingStatus
        until{queries.get()==1&&model.pendingStatus!=initial}
        compose.onNodeWithText("电脑正在处理发送请求…").assertIsDisplayed()
        compose.onNodeWithText("送达待核对，暂勿重发").assertDoesNotExist()
        until{model.pendingOperation==null&&!model.busy&&model.draft==text}
        Assert.assertTrue(model.connected)
        Assert.assertTrue(model.error.orEmpty().contains("消息尚未发送"))
        val saved=SecureStore(context,filename).load()
        Assert.assertTrue(saved.isNull("pending"))
        Assert.assertEquals(text,saved.getJSONObject("drafts").getString("5:local:idle"))
        Assert.assertEquals(listOf(id,id),peer.commands.filter{it.optString("action")=="command.status"}.map{it.getJSONObject("args").getString("id")})
        Assert.assertEquals(1,peer.messages.size)
        Assert.assertTrue(model.connectionDetails.contains("chat.send.rejected reason=desktop-not-verified"))
        Assert.assertFalse(model.connectionDetails.contains(text))
        compose.onNodeWithContentDescription("发送").assertIsEnabled()
    }

    @Test fun rejectedDraftAndRecoveryStayWithTheOriginalChat(){
        val original=peer.extra
        val text="仅留在第一条对话的草稿"
        peer.requestErrorCode="DESKTOP_OWNER_UNAVAILABLE"
        peer.requestError={action,_->if(action=="message.send")"消息尚未发送，草稿已保留。" else null}
        peer.extra={action,args->
            if(action=="thread.read"){
                val id=args.getString("threadId")
                data(id,"idle").put("live",id!="idle")
            }else original?.invoke(action,args)
        }
        start()
        compose.runOnUiThread{model.openThread(catalog.first{it.getString("id")=="idle"})}
        until{model.snapshot?.optBoolean("live")==false&&!model.loadingThread}
        compose.runOnUiThread{model.draft=text;model.send(text)}
        until{model.pendingOperation==null&&model.error!=null&&model.draft==text}
        compose.runOnUiThread{model.openThread(catalog.first{it.getString("id")=="web"})}
        until{model.snapshot?.optJSONObject("thread")?.optString("id")=="web"&&!model.loadingThread}
        peer.snapshot(data("idle","idle",2).put("live",true))
        peer.snapshot(data("web","idle",3).put("live",true))
        until{model.snapshot?.optInt("revision")==3}
        Assert.assertEquals("web",model.selected?.optString("id"))
        Assert.assertNull(model.notice);Assert.assertNull(model.error);Assert.assertTrue(model.draft.isEmpty())
        compose.runOnUiThread{model.openThread(catalog.first{it.getString("id")=="idle"})}
        until{!model.loadingThread&&model.draft==text}
        Assert.assertEquals("idle",peer.messages.single().getString("threadId"))
    }

    @Test fun foregroundChatRecoversOnTheSameConnectionAndResubmitsOnlyOnTap(){
        val original=peer.extra
        val live=java.util.concurrent.atomic.AtomicBoolean(false)
        val accepted=java.util.concurrent.atomic.AtomicInteger()
        val text="继续刚才的任务"
        peer.capabilities.put("connection.ping",true).put("command.status",true)
        peer.requestError={action,_->if(action=="message.send"&&!live.get())"消息尚未发送，草稿已保留" else null}
        peer.extra={action,args->when(action){
            "thread.read"->{
                if(peer.messages.isNotEmpty() && args.optBoolean("recoverLive") && peer.probes.get()>0)live.set(true)
                data("run","active",if(live.get())1 else 50,if(live.get())"new" else "old")
                    .put("live",live.get()).put("source",if(live.get())"desktop-live" else "codex-app-server")
                    .put("messages",JSONArray().put(JSONObject().put("id","reply").put("role","assistant")
                        .put("text",if(live.get())"已收到最新进度" else "历史进度")))
            }
            "message.send"->{accepted.incrementAndGet();JSONObject().put("submitted",true)}
            else->original?.invoke(action,args)
        }}
        start();compose.runOnUiThread{model.openThread(catalog.first())}
        until{model.snapshot?.optBoolean("live")==false&&!model.loadingThread}
        compose.setContent{PocketTheme("light"){ChatScreen(model)}}
        compose.onNodeWithText("任务运行中").assertIsDisplayed()
        compose.onNodeWithText("这条对话暂未更新").assertDoesNotExist()
        compose.onNodeWithContentDescription("聊天输入框").performTextInput(text)
        compose.onNodeWithContentDescription("发送").assertIsEnabled().performClick()
        until{peer.messages.size==1 && model.pendingOperation==null && !model.busy && model.draft==text}
        val saved=SecureStore(context,filename).load()
        Assert.assertTrue(saved.isNull("pending"))
        Assert.assertEquals(text,saved.getJSONObject("drafts").getString("5:local:run"))
        until(20000){live.get() && model.chatSyncIssue==null && model.snapshot?.optString("streamId")=="new"}
        compose.onNodeWithText("刷新内容").assertDoesNotExist()
        Assert.assertEquals(1,peer.messages.size);Assert.assertEquals(0,accepted.get())
        compose.onNodeWithContentDescription("发送").assertIsEnabled().performClick()
        until{accepted.get()==1 && !model.busy && model.pendingOperation==null && model.draft.isEmpty()}
        Assert.assertEquals(1,peer.opens.get());Assert.assertEquals(1,peer.hellos.get())
        Assert.assertEquals(listOf(text,text),peer.messages.map{it.getString("text")})
        Assert.assertEquals("run",model.selected?.optString("id"))
        Assert.assertFalse(model.connectionDetails.contains(text))
    }

    @Test fun initialReadFailureRetriesEvenWhenIdleAndALateHistoryReplyCannotUndoLiveData(){
        val original=peer.extra
        val started=CountDownLatch(1);val release=CountDownLatch(1)
        peer.requestError={action,args->if(action=="thread.read"&&!args.optBoolean("recoverLive"))"读取失败" else null}
        peer.extra={action,args->if(action=="thread.read"){
            started.countDown();release.await(5,TimeUnit.SECONDS)
            data("idle","idle",50,"obsolete").put("live",false).put("source","codex-app-server")
        }else original?.invoke(action,args)}
        start();compose.runOnUiThread{model.openThread(catalog.first{it.optString("id")=="idle"})}
        until{model.chatSyncIssue!=null&&!model.loadingThread}
        Assert.assertTrue(started.await(9,TimeUnit.SECONDS))
        try{
            peer.snapshot(data("idle","idle",1,"recovered").put("live",true))
            until{model.snapshot?.optString("streamId")=="recovered"&&model.chatSyncIssue==null}
        }finally{release.countDown()}
        // Wait for another response on this same socket, after the delayed history reply.
        val before=peer.actions.count{it=="models.list"}
        compose.runOnUiThread{model.refresh()}
        until{peer.actions.count{it=="models.list"}>before}
        compose.waitForIdle()
        Assert.assertEquals("recovered",model.snapshot?.optString("streamId"))
        Assert.assertNull(model.chatSyncIssue);Assert.assertEquals(1,peer.opens.get())
    }

    @Test fun storedFallbackRecoversWithoutReopeningChatAndStopsPollingInBackground(){
        var restored=false
        peer.extra={action,args->when(action){
            "threads.list"->JSONObject().put("threads",JSONArray(catalog))
            "projects.list"->JSONObject().put("projects",JSONArray().put(JSONObject().put("projectId","pocket")).put(JSONObject().put("projectId","web")))
            "thread.read"->data(args.getString("threadId"),"active",if(restored)2 else 1).put("live",restored)
                .put("source",if(restored)"desktop-live"else"codex-app-server")
                .put("messages",JSONArray().put(JSONObject().put("id","reply").put("key","t:reply").put("turnId","t").put("role","assistant").put("text",if(restored)"新的实时回复已恢复"else"旧的历史回复")))
            else->null
        }}
        start();compose.runOnUiThread{model.openThread(catalog.first{it.getString("id")=="run"})}
        until{model.snapshot?.optBoolean("live")==false&&!model.loadingThread}
        restored=true
        until(10000){model.chatSyncIssue==null&&model.snapshot!!.getJSONArray("messages").getJSONObject(0).optString("text")=="新的实时回复已恢复"}
        Assert.assertTrue(peer.actions.count{it=="thread.read"}>=2)
        compose.runOnUiThread{model.stop()};val reads=peer.actions.count{it=="thread.read"}
        Thread.sleep(5500);Assert.assertEquals(reads,peer.actions.count{it=="thread.read"})
    }
    @Test fun listCompletionUpdatesOpenChatAndStaleContentReadCannotReviveRunning(){
        val original=peer.extra
        peer.extra={action,args->if(action=="thread.read")data(args.getString("threadId"),"active",1).also{it.getJSONObject("thread").put("activeTurnId","old-turn")}else original?.invoke(action,args)}
        start();compose.runOnUiThread{model.openThread(catalog.first{it.getString("id")=="run"})}
        until{!model.loadingThread&&model.snapshot!=null}
        Assert.assertEquals("old-turn",model.snapshot!!.getJSONObject("thread").optString("activeTurnId"))
        peer.event(runtimeEvent(1))
        until{activity("run")==ThreadActivity.RUNNING}
        Assert.assertEquals("停止任务需要保留当前轮次标识","old-turn",model.snapshot!!.getJSONObject("thread").optString("activeTurnId"))
        catalog=catalog.map{JSONObject(it.toString()).put("status","idle")}
        until(12000){activity("run")==ThreadActivity.IDLE&&threadActivity(model.snapshot!!.getJSONObject("thread"))==ThreadActivity.IDLE}
        compose.runOnUiThread{model.refreshSelectedSnapshot(force=true)}
        Thread.sleep(600);compose.waitForIdle()
        Assert.assertEquals(ThreadActivity.IDLE,threadActivity(model.snapshot!!.getJSONObject("thread")))
    }
    @Test fun completionWindowFollowsRuntimeEvidenceNotListEditsOrOldEvents(){
        val now=System.currentTimeMillis()
        val end=now-90_000L
        val observed=runtimeEvent(2,"idle","idle")
        observed.getJSONArray("threads").getJSONObject(0).put("lastTurnId","done").put("lastTurnStatus","completed").put("lastTurnCompletedAt",end)
        observed.getJSONArray("threads").getJSONObject(1).put("lastTurnId","abort").put("lastTurnStatus","interrupted")
        start();show()
        peer.event(observed)
        until{activity("run")==ThreadActivity.IDLE && activity("web")==ThreadActivity.IDLE}
        fun row()=model.threads.first{it.getString("id")=="run"}
        Assert.assertEquals(end,row().recentCompletionAt(now))
        Assert.assertNotNull(row().recentCompletionAt(end+COMPLETION_WINDOW_MS-1))
        Assert.assertNull(row().recentCompletionAt(end+COMPLETION_WINDOW_MS))
        Assert.assertEquals(1,model.threads.count{it.recentCompletionAt(now)!=null})
        catalog=catalog.map{if(it.optString("id") in listOf("run","web"))JSONObject(it.toString()).put("status","idle").put("updatedAt",now) else it}
        peer.event(runtimeEvent(1))
        compose.runOnUiThread{model.refresh()}
        until{row().optLong("updatedAt")==now}
        Assert.assertEquals(end,row().recentCompletionAt(now))
        compose.onNodeWithContentDescription("项目列表").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithContentDescription("查看任务动态").assertIsDisplayed().assertHasClickAction().performClick().assertIsSelected()
        compose.onNodeWithText("任务动态").assertIsDisplayed()
        compose.onNodeWithContentDescription("筛选刚完成对话").assertTextContains("1").performClick()
        compose.onNodeWithText("重构手机工作空间").assertIsDisplayed()
        peer.event(runtimeEvent(3,"waitingForApproval","failed"))
        until{activity("run")==ThreadActivity.APPROVAL && activity("web")==ThreadActivity.ERROR}
        compose.onNodeWithContentDescription("筛选刚完成对话").assertTextContains("0")
        compose.onNodeWithText("重构手机工作空间").assertDoesNotExist()
        Assert.assertFalse(peer.actions.contains("thread.read"))
    }
    @Test fun completionDotsSurviveRestartShowOnCollapsedProjectsAndClearOnlyWhenRead(){
        start();val displayed=mutableStateOf(model)
        compose.setContent{PocketTheme("light"){PocketApp(displayed.value,{},null,{})}}
        Assert.assertFalse(model.hasUnseenCompletion(catalog.first{it.getString("id")=="idle"}))
        push("run","idle",2)
        until{model.hasUnseenCompletion(catalog.first{it.getString("id")=="run"})}
        val at=model.threads.first{it.optString("id")=="run"}.recentCompletionAt(System.currentTimeMillis())
        Assert.assertNotNull(at)
        compose.onNodeWithContentDescription("重构手机工作空间：任务已完成，未查看",useUnmergedTree=true).assertIsDisplayed()
        compose.onNodeWithText("codex_android").performClick()
        compose.onNodeWithContentDescription("codex_android：1 个任务刚完成，未查看",useUnmergedTree=true).assertIsDisplayed()
        screenshot("completion-dot-collapsed")
        compose.runOnUiThread{model.stop();model=PocketModel(context,filename);displayed.value=model;model.start()}
        until{model.connected&&model.threads.size==5}
        Assert.assertTrue("完成提示重启后丢失",model.hasUnseenCompletion(catalog.first{it.getString("id")=="run"}))
        screenshot("completion-dot-list")
        compose.onNodeWithContentDescription("重构手机工作空间，可继续").performClick()
        until{model.selected?.optString("id")=="run"&&!model.loadingThread}
        Assert.assertFalse(model.hasUnseenCompletion(catalog.first{it.getString("id")=="run"}))
        compose.runOnUiThread{model.stop();model=PocketModel(context,filename)}
        Assert.assertFalse("已查看状态没有持久化",model.hasUnseenCompletion(catalog.first{it.getString("id")=="run"}))
        Assert.assertEquals(at,model.threads.first{it.optString("id")=="run"}.recentCompletionAt(System.currentTimeMillis()))
    }
    @Test fun completionWhileViewingDoesNotLeaveUnreadDotButBackgroundCompletionDoes(){
        start()
        compose.runOnUiThread{model.openThread(catalog.first{it.getString("id")=="run"})}
        until{!model.loadingThread&&model.snapshot!=null}
        push("run","idle",2)
        until{activity("run")==ThreadActivity.IDLE}
        Assert.assertFalse(model.hasUnseenCompletion(catalog.first{it.getString("id")=="run"}))
        Assert.assertNotNull(model.threads.first{it.optString("id")=="run"}.recentCompletionAt(System.currentTimeMillis()))
        push("run","active",3);until{activity("run")==ThreadActivity.RUNNING}
        compose.runOnUiThread{model.stop()}
        catalog=catalog.map{JSONObject(it.toString()).put("status","idle")}
        compose.runOnUiThread{model=PocketModel(context,filename);model.start()}
        until{model.connected&&activity("run")==ThreadActivity.IDLE}
        Assert.assertTrue("后台完成必须提示",model.hasUnseenCompletion(catalog.first{it.getString("id")=="run"}))
    }
    @Test fun leftMarkersProjectCountsAndLiveCompletionStayInSync() {
        start(); show()
        compose.onNodeWithContentDescription("重构手机工作空间，运行中").assertIsDisplayed()
        compose.onNodeWithContentDescription("检查目录访问权限，等待审批").assertIsDisplayed()
        compose.onNodeWithContentDescription("确认发布说明，等待回答").assertIsDisplayed()
        compose.onNodeWithContentDescription("筛选运行中对话").assertTextContains("2")
        compose.onNodeWithContentDescription("筛选待我处理对话").assertTextContains("2")
        screenshot("task-status-light")
        compose.onNodeWithText("codex_android").performClick()
        compose.onNodeWithContentDescription("codex_android：1 个运行中").assertIsDisplayed()
        compose.onNodeWithContentDescription("codex_android：1 个等待处理").assertIsDisplayed()
        compose.onNodeWithContentDescription("重构手机工作空间，运行中").assertDoesNotExist()
        screenshot("task-status-collapsed")
        compose.onNodeWithText("codex_android").performClick()
        compose.runOnUiThread { appearance.value = "dark" }
        screenshot("task-status-dark")
        // No chat has been opened. An update for another chat must still repaint.
        push("run", "idle", 2); push("approval", "idle", 2)
        until { activity("run") == ThreadActivity.IDLE && activity("approval") == ThreadActivity.IDLE }
        compose.onNodeWithContentDescription("筛选运行中对话").assertTextContains("1")
        compose.onNodeWithContentDescription("筛选待我处理对话").assertTextContains("1")
        compose.onNodeWithContentDescription("重构手机工作空间，可继续").assertIsDisplayed()
        compose.onNodeWithContentDescription("重构手机工作空间，运行中").assertDoesNotExist()
        compose.onNodeWithContentDescription("codex_android：1 个运行中").assertDoesNotExist()
        compose.runOnUiThread { appearance.value = "light" }
        compose.onNodeWithContentDescription("工作空间选项").performClick()
        compose.onNode(hasText("任务动态") and hasAnyAncestor(isPopup())).assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("查看任务动态").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithText("任务动态").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回工作空间").assertIsDisplayed()
        compose.onNodeWithContentDescription("筛选全部对话").assertTextContains("2")
        compose.onNodeWithContentDescription("筛选运行中对话").assertTextContains("1")
        compose.onNodeWithContentDescription("筛选待我处理对话").assertTextContains("1")
        compose.onNodeWithText("整理安装说明").assertDoesNotExist()
        compose.onNodeWithContentDescription("构建项目预览页面，运行中").assertIsDisplayed()
        screenshot("task-status-active-filter")
        peer.status(false)
        until { !model.connected }
        compose.onNodeWithContentDescription("构建项目预览页面，上次状态：运行中").assertIsDisplayed()
        compose.onNodeWithText("当前显示上次状态，连接后自动更新").assertIsDisplayed()
        screenshot("task-status-offline")
        peer.status(true)
        until { model.connected }
        compose.onNodeWithContentDescription("构建项目预览页面，运行中").assertIsDisplayed()
        Assert.assertFalse(peer.actions.contains("thread.read"))
    }

    @Test fun summariesRefreshWithNotificationsOffAndStopInBackground() {
        start()
        Assert.assertFalse(TaskNotifications.enabled(context))
        catalog = catalog.map { JSONObject(it.toString()).put("status", "idle") }
        until(12000) { model.threads.all { threadActivity(it) == ThreadActivity.IDLE } && peer.actions.count { it == "projects.list" } >= 2 }
        Assert.assertTrue(peer.actions.count { it == "threads.list" } >= 2)
        Assert.assertFalse("List polling must never read histories", peer.actions.any { it in listOf("thread.read", "thread.history") })
        Assert.assertTrue("Project membership also refreshes, without extra polling loops",peer.actions.count { it == "projects.list" } <= peer.actions.count { it == "threads.list" } + 1)
        compose.runOnUiThread { model.stop() }
        val reads = peer.actions.size
        Thread.sleep(5500)
        Assert.assertEquals(reads, peer.actions.size)
        catalog = catalog.map { if (it.optString("id") == "run") JSONObject(it.toString()).put("status", "active") else it }
        compose.runOnUiThread { model.start() }
        until { model.connected && activity("run") == ThreadActivity.RUNNING }
        Assert.assertNull(model.error)
    }

    @Test fun defaultNetworkSwitchPreservesPendingApprovalWhenTheExistingRouteStillAnswers() {
        start()
        catalog = catalog.map { JSONObject(it.toString()).put("status","notLoaded") }
        peer.snapshot(data("run","active",12,requests=JSONArray().put(JSONObject()
            .put("method","item/commandExecution/requestApproval"))))
        until { activity("run")==ThreadActivity.APPROVAL }
        val polls=peer.actions.count { it=="threads.list" }
        compose.runOnUiThread { model.networkRestored() }
        until(12000) { peer.hellos.get() >= 2 && peer.actions.count { it=="threads.list" } > polls }
        compose.waitForIdle()
        Assert.assertEquals(1,peer.opens.get())
        Assert.assertEquals(ThreadActivity.APPROVAL,activity("run"))
        Assert.assertTrue(model.connected)
    }

    @Test fun unknownSummariesNeverEraseRunningWaitingOrCompletedRuntime() {
        start(); show()
        peer.snapshot(data("run", "active", 10).also {
            it.getJSONObject("thread").put("activeTurnId", "long-turn").put("lastTurnStatus", "inProgress")
        })
        until { model.threads.first { it.optString("id") == "run" }.optString("activeTurnId") == "long-turn" }
        // Simulate local catalog / unloaded desktop rows. They contain no
        // runtime evidence, even when they arrive well after the live event.
        catalog = catalog.map { JSONObject(it.toString()).put("status", "notLoaded") }
        peer.snapshot(data("run", "unknown", 11))
        val firstPoll = peer.actions.count { it == "threads.list" }
        until(75000) { peer.actions.count { it == "threads.list" } >= firstPoll + 12 }
        compose.waitForIdle()
        Assert.assertEquals(ThreadActivity.RUNNING, activity("run"))
        Assert.assertEquals(ThreadActivity.RUNNING, activity("web")) // List-only status also survives.
        compose.onNodeWithContentDescription("重构手机工作空间，运行中").assertIsDisplayed()
        compose.onNodeWithText("codex_android").performClick()
        compose.onNodeWithContentDescription("codex_android：1 个运行中").assertIsDisplayed()
        compose.onNodeWithText("codex_android").performClick()
        screenshot("task-status-sustained-running")

        peer.snapshot(data("run", "active", 12, requests = JSONArray().put(JSONObject()
            .put("method", "item/commandExecution/requestApproval"))))
        until { activity("run") == ThreadActivity.APPROVAL }
        val waitingPoll = peer.actions.count { it == "threads.list" }
        until(12000) { peer.actions.count { it == "threads.list" } >= waitingPoll + 1 }
        compose.waitForIdle()
        Assert.assertEquals(ThreadActivity.APPROVAL, activity("run"))

        peer.snapshot(data("run", "idle", 13).also {
            it.getJSONObject("thread").put("activeTurnId", JSONObject.NULL).put("lastTurnStatus", "completed")
        })
        until { activity("run") == ThreadActivity.IDLE }
        val completedPoll = peer.actions.count { it == "threads.list" }
        until(16000) { peer.actions.count { it == "threads.list" } >= completedPoll + 2 }
        compose.waitForIdle()
        Assert.assertEquals(ThreadActivity.IDLE, activity("run"))
        compose.onNodeWithContentDescription("重构手机工作空间，可继续").assertIsDisplayed()
        Assert.assertFalse("Status refresh must not read histories", peer.actions.any { it in listOf("thread.read", "thread.history") })
    }

    @Test fun authoritativeListCompletionClearsOldLiveRuntimeAndFreshConnectionsDoNotReuseIt() {
        start()
        peer.snapshot(data("run", "active", 20).also { it.getJSONObject("thread").put("activeTurnId", "old-turn").put("lastTurnStatus", "inProgress") })
        until { model.threads.first { it.optString("id") == "run" }.optString("activeTurnId") == "old-turn" }
        catalog = catalog.map { if (it.optString("id") == "run") JSONObject(it.toString()).put("status", "idle") else it }
        compose.runOnUiThread { model.refresh() }
        until { activity("run") == ThreadActivity.IDLE }
        catalog = catalog.map { JSONObject(it.toString()).put("status", "unknown") }
        val reads = peer.actions.count { it == "threads.list" }
        compose.runOnUiThread { model.refresh() }
        until { peer.actions.count { it == "threads.list" } > reads }
        compose.waitForIdle()
        Assert.assertEquals("An old live activeTurnId must not resurrect after list completion", ThreadActivity.IDLE, activity("run"))
        peer.snapshot(data("run", "active", 19))
        Thread.sleep(200); compose.waitForIdle()
        Assert.assertEquals(ThreadActivity.IDLE, activity("run"))

        // Both a new socket and a desktop returning on the same relay must
        // obtain fresh evidence rather than relabel cached activity as live.
        compose.runOnUiThread { model.reconnectNow() }
        until { peer.opens.get() == 2 && model.connected && activity("run") == ThreadActivity.UNKNOWN }
        peer.snapshot(data("run", "active", 0, stream = "new-desktop"))
        until { activity("run") == ThreadActivity.RUNNING }
        peer.status(false)
        until { !model.connected }
        peer.status(true)
        until { model.connected && activity("run") == ThreadActivity.UNKNOWN }
        Assert.assertNull(model.error)
    }

    @Test fun lateListsAndOldEventsCannotRollBackStatusAndArchiveChangesStayIsolated() {
        start()
        val entered = CountDownLatch(1); val release = CountDownLatch(1); releaseList = release
        listHook = { result -> listHook = null; entered.countDown(); release.await(10, TimeUnit.SECONDS); result }
        compose.runOnUiThread { model.refresh() }
        Assert.assertTrue(entered.await(5, TimeUnit.SECONDS))
        push("run", "idle", 20)
        until { activity("run") == ThreadActivity.IDLE }
        release.countDown()
        until { peer.actions.count { it == "models.list" } >= 2 }
        compose.waitForIdle()
        Assert.assertEquals(ThreadActivity.IDLE, activity("run"))
        peer.snapshot(data("run", "active", 19))
        Thread.sleep(200); compose.waitForIdle()
        Assert.assertEquals(ThreadActivity.IDLE, activity("run"))
        peer.snapshot(data("run", "active", 0, stream = "restarted"))
        until { activity("run") == ThreadActivity.RUNNING }
        // A freshly subscribed/selected snapshot updates the list too.
        catalog = catalog.map { if (it.optString("id") == "run") JSONObject(it.toString()).put("status", "idle") else it }
        compose.runOnUiThread { model.openThread(model.threads.first { it.optString("id") == "run" }) }
        until { !model.loadingThread && activity("run") == ThreadActivity.IDLE }
        Assert.assertEquals(ThreadActivity.IDLE, threadActivity(model.selected!!))

        val archiveEntered = CountDownLatch(1); val archiveRelease = CountDownLatch(1); releaseList = archiveRelease
        listHook = { result -> listHook = null; archiveEntered.countDown(); archiveRelease.await(10, TimeUnit.SECONDS); result }
        compose.runOnUiThread { model.refresh() }
        Assert.assertTrue(archiveEntered.await(5, TimeUnit.SECONDS))
        val archived = thread("archived", "已归档的对话", "idle", "pocket").put("archived", true)
        peer.extra = { action, args -> if (action == "threads.list") JSONObject().put("threads", if (args.optBoolean("includeArchived")) JSONArray().put(archived) else JSONArray(catalog)) else null }
        compose.runOnUiThread { model.toggleArchived() }
        archiveRelease.countDown()
        until { model.threads.size == 1 && model.threads.first().optString("id") == "archived" }
        Assert.assertTrue(model.showArchived)
    }

    @Test fun recentCompletionsNeverFollowAnIdenticalThreadIdToAnotherComputer(){
        other=ConnectionRecoveryTest.Peer("thread-completion-other-abcdefghijklmnop").also{next->
            next.extra={action,_->if(action=="threads.list") JSONObject().put("threads",JSONArray().put(thread("run","另一台电脑的对话","idle","pocket"))) else null}
        }
        start();push("run","idle",2)
        fun recent()=model.threads.firstOrNull{it.optString("id")=="run"}?.recentCompletionAt(System.currentTimeMillis())
        until{recent()!=null};val first=recent()
        compose.runOnUiThread{Assert.assertTrue(model.switchComputer(other!!.profile.getString("hostId")))}
        until{model.connected && model.threads.size==1}
        Assert.assertNull(recent())
        compose.runOnUiThread{Assert.assertTrue(model.switchComputer(peer.profile.getString("hostId")))}
        until{model.connected && model.threads.size==5}
        Assert.assertEquals(first,recent())
    }

    @Test fun statusCachesAndSocketEventsNeverLeakAcrossComputers() {
        peer.connectorVersion=BuildConfig.VERSION_NAME;peer.connectorBuild=BuildConfig.VERSION_CODE
        other = ConnectionRecoveryTest.Peer("thread-status-other-abcdefghijklmnop").also { next ->
            next.extra = { action, _ -> if (action == "threads.list") JSONObject().put("threads", JSONArray().put(thread("run", "另一台电脑的任务", "idle", "pocket"))) else null }
        }
        start(); push("run", "active", 50)
        until { activity("run") == ThreadActivity.RUNNING }
        Assert.assertEquals(BuildConfig.VERSION_NAME,model.connectorRelease?.version)
        compose.runOnUiThread {
            Assert.assertTrue(model.switchComputer(other!!.profile.getString("hostId")))
            Assert.assertNull(model.connectorRelease)
        }
        until { model.connected && model.threads.size == 1 && model.threads.first().optString("title") == "另一台电脑的任务" }
        Assert.assertEquals("未报告版本",model.connectorRelease?.display)
        peer.snapshot(data("run", "active", 51))
        Thread.sleep(200); compose.waitForIdle()
        Assert.assertEquals(ThreadActivity.IDLE, activity("run"))
        compose.runOnUiThread { model.switchComputer(peer.profile.getString("hostId")) }
        until { model.connected && model.threads.size == 5 }
        Assert.assertEquals(ThreadActivity.RUNNING, activity("run"))
        Assert.assertEquals(BuildConfig.VERSION_NAME,model.connectorRelease?.version)
        Assert.assertNull(model.error)
    }

    @Test fun runtimeShapesDistinguishApprovalsInputErrorsAndFinishedTurns() {
        Assert.assertEquals(ThreadActivity.APPROVAL, threadActivity(JSONObject().put("status", JSONObject().put("type", "active").put("activeFlags", JSONArray().put("waitingOnApproval")))))
        Assert.assertEquals(ThreadActivity.INPUT, threadActivity(JSONObject().put("status", JSONObject().put("type", "active").put("activeFlags", JSONArray().put("waitingOnUserInput")))))
        Assert.assertEquals(ThreadActivity.APPROVAL, threadActivity(JSONObject().put("status", JSONObject().put("type", "active").put("activeFlags", JSONArray().put("awaitingApproval")))))
        Assert.assertEquals(ThreadActivity.INPUT, threadActivity(JSONObject().put("status", JSONObject().put("type", "active").put("activeFlags", JSONArray().put("awaitingUserInput")))))
        Assert.assertEquals(ThreadActivity.APPROVAL, threadActivity(JSONObject().put("status", "active"), JSONArray().put(JSONObject().put("method", "item/commandExecution/requestApproval"))))
        Assert.assertEquals(ThreadActivity.INPUT, threadActivity(JSONObject().put("status", "active"), JSONArray().put(JSONObject().put("method", "item/tool/requestUserInput"))))
        Assert.assertEquals(ThreadActivity.IDLE, threadActivity(JSONObject().put("status", "idle").put("lastTurnStatus", "inProgress"), JSONArray().put(JSONObject().put("method", "item/commandExecution/requestApproval").put("completed", true))))
        Assert.assertEquals(ThreadActivity.ERROR, threadActivity(JSONObject().put("status", "systemError")))
        Assert.assertEquals(ThreadActivity.IDLE, threadActivity(JSONObject().put("status", JSONObject().put("type", "idle").put("activeFlags", JSONArray().put("awaitingApproval")))))
        Assert.assertEquals(ThreadActivity.UNKNOWN, threadActivity(JSONObject().put("status", "notLoaded")))
    }
}
