package dev.codexpocket.app

import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import dev.codexpocket.app.UiRedesignTest.UiPeer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Real chat UI and encrypted desktop protocol, using a separate app-state file. */
class ThreadSettingsRecoveryTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    private val filename="qa-thread-settings-${UUID.randomUUID()}.enc"
    private val store get()=SecureStore(context,filename)
    private val peer=UiPeer().apply{receipts=true;directWriter=true}
    private var other:UiPeer?=null
    private lateinit var model:PocketModel
    private val release=CountDownLatch(1)
    private val update="thread.settings.update"
    private fun UiPeer.callsFor(action:String)=calls.filter{it.optString("action")==action}
    private fun UiPeer.queriesFor(action:String)=callsFor("command.status").map{it.getJSONObject("args")}.filter{it.optString("action")==action}
    private fun status(state:String)=JSONObject().put("result",JSONObject().put("state",state))
    private fun settings()=model.snapshot?.optJSONObject("thread")?.optJSONObject("settings")
    private fun until(condition:()->Boolean)=compose.waitUntil(15_000){compose.runOnUiThread{condition()}}

    private fun start(pending:JSONObject?=null){
        val state=JSONObject().put("profile",peer.profile).put("appearance","light").put("timelineFormat",3)
        if(pending!=null)state.put("pending",pending)
        other?.let{state.put("computers",JSONArray().put(peer.profile).put(it.profile))}
        store.save(state)
        compose.runOnUiThread{
            compose.activity.enableEdgeToEdge()
            model=PocketModel(context,filename)
            model.start()
        }
        compose.setContent{PocketTheme(model.appearance){PocketApp(model,{},null,{})}}
        chat()
    }
    private fun chat(index:Int=0,computer:UiPeer=peer){
        until{model.connected&&model.profile?.optString("hostId")==computer.profile.getString("hostId")&&model.models.size==3}
        val thread=computer.threads.getJSONObject(index)
        compose.runOnUiThread{model.openThread(thread)}
        until{!model.loadingThread&&model.snapshot?.optJSONObject("thread")?.optString("id")==thread.getString("id")&&settings()!=null}
        compose.waitForIdle()
    }
    private fun openPanel(){
        compose.onNodeWithContentDescription("打开模型与权限设置面板").assertIsEnabled().performClick()
        compose.onNodeWithText("模型与权限").assertIsDisplayed()
    }
    // The composer underneath the sheet can contain the same model name.
    private fun option(label:String)=compose.onNode(hasText(label) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected))
    private fun choose(label:String)=option(label).performScrollTo().assertIsEnabled().performClick().assertIsSelected()
    private fun save()=compose.onNodeWithText("保存设置").assertIsEnabled().performClick()
    private fun saved(effort:String,id:String="gpt-6.1-sol"){
        until{!model.loadingThread&&settings()?.optString("reasoningEffort")==effort&&settings()?.optString("model")==id}
        compose.waitUntil(10_000){compose.onAllNodesWithText("模型与权限").fetchSemanticsNodes().isEmpty()}
    }
    private fun assertOriginalQuery(op:JSONObject){
        val queries=peer.queriesFor(update)
        assertTrue(queries.isNotEmpty())
        queries.forEach{
            assertEquals(op.getString("id"),it.getString("id"))
            val expected=op.getJSONObject("args")
            val actual=it.getJSONObject("args")
            assertEquals(expected.length(),actual.length())
            expected.keys().forEach{key->assertEquals(expected.get(key),actual.get(key))}
        }
    }
    @After fun finish(){
        release.countDown()
        try{if(::model.isInitialized)compose.runOnUiThread{model.stop()}}
        finally{try{peer.close()}finally{other?.close()}}
    }

    @Test fun archivedChatOffersRecoveryInsteadOfSettingsOrResend(){
        val thread=peer.threads.getJSONObject(0).put("status","idle").put("archived",true)
        peer.responseOverride={action,args->
            if(action=="thread.unarchive"){
                thread.put("archived",false)
                JSONObject().put("result",JSONObject().put("verified",true).put("threadId",args.getString("threadId")))
            }else null
        }
        start()
        compose.runOnUiThread{model.toggleArchived()}
        until{model.showArchived && model.selected?.optBoolean("archived")==true}
        compose.onNodeWithTag("chat-send-access").assertTextContains("已归档",substring=true)
        compose.onNodeWithContentDescription("打开模型与权限设置面板").assertIsNotEnabled()
        compose.onNodeWithContentDescription("发送").assertIsNotEnabled()
        compose.onNodeWithText("恢复对话").assertIsEnabled().performClick()
        until{model.selected==null && !model.busy && model.pendingOperation==null}
        compose.waitUntil(6500){compose.onAllNodesWithText("暂无已归档对话").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("连接电脑后，项目与对话会同步到这里。").assertDoesNotExist()
        assertEquals("ui-0",peer.callsFor("thread.unarchive").single().getJSONObject("args").getString("threadId"))
        assertFalse(peer.calls.any{it.optString("action") in listOf("thread.delete",update,"thread.create","message.send")})
    }

    @Test fun chatMenuArchivesAndRestoresOnlyTheSelectedLegacyContinuation(){
        val child = peer.threads.getJSONObject(0).put("title","续聊 · 项目计划").put("status","idle")
        peer.threads.getJSONObject(1).put("title","项目计划")
        peer.responseOverride={action,args->
            if(action in listOf("thread.archive","thread.unarchive")){
                val archived=action=="thread.archive"
                child.put("archived",archived)
                JSONObject().put("result",JSONObject().put("verified",true).put("archived",archived).put("threadId",args.getString("threadId")))
            }else null
        }
        start()
        for((action,label) in listOf("thread.archive" to "归档对话","thread.unarchive" to "恢复对话")){
            compose.onNodeWithContentDescription("对话更多操作").performClick()
            compose.onNode(hasText(label) and hasAnyAncestor(isDialog())).performScrollTo().assertIsEnabled().performClick()
            until{model.selected==null && model.pendingOperation==null}
            val args=peer.callsFor(action).single().getJSONObject("args")
            assertEquals("ui-0",args.getString("threadId"))
            assertEquals("local",args.getString("hostId"))
            assertFalse(peer.threads.getJSONObject(1).optBoolean("archived"))
            if(action=="thread.archive"){
                compose.runOnUiThread{model.toggleArchived()}
                until{model.threads.any{it.optString("id")=="ui-0" && it.optBoolean("archived")}}
                chat()
            }
        }
        assertFalse(peer.calls.any{it.optString("action") in listOf("thread.delete","thread.settings.fork","thread.create","message.send","turn.stop")})
    }

    @Test fun existingWriterRejectionExplainsWhatToWaitForAndPreservesTheSelection(){
        val reason = "电脑正在使用这条对话，暂时无法同步设置。请等对话恢复后再保存。"
        peer.responseOverride={action,_->if(action==update)JSONObject().put("error",reason) else null}
        start()
        openPanel()
        choose("低")
        save()
        compose.waitUntil(10_000){compose.onAllNodesWithText(reason).fetchSemanticsNodes().isNotEmpty()}
        option("低").assertIsSelected()
        assertEquals(1,peer.callsFor(update).size)
        assertEquals("high",peer.settings.getString("reasoningEffort"))
        assertNull(model.pendingOperation)
        compose.onNodeWithText("带上下文继续").assertDoesNotExist()
    }

    @Test fun macPrivateWriterShowsTheLastVerifiedSettingsAndWhereToEnableSharing(){
        peer.responseOverride={action,_->if(action==update)
            JSONObject().put("error","对话控制连接不可用").put("result",JSONObject()
                .put("errorCode","ORIGINAL_THREAD_UNAVAILABLE").put("desktopPlatform","darwin").put("controlState","running"))
            else null
        }
        start()
        openPanel()
        choose("gpt-6-luna")
        choose("低")
        save()
        compose.waitUntil(6000){compose.onAllNodesWithText("重试原对话").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("上次同步 · gpt-6.1-sol · 高 · 工作区权限").assertIsDisplayed()
        compose.onNodeWithText("Mac 上的应用已打开",substring=true).assertIsDisplayed()
        option("gpt-6-luna").assertIsSelected()
        assertEquals(1,peer.callsFor(update).size)
        assertEquals(0,peer.callsFor("thread.create").size)
    }

    @Test fun privateWriterKeepsOriginalSelectionAndDraftAcrossRetryWithoutCreatingAChat(){
        peer.responseOverride={action,_->if(action==update)
            JSONObject().put("error","电脑正在使用这条对话，暂时无法同步设置。请等对话恢复后再保存。")
                .put("result",JSONObject().put("errorCode","DESKTOP_SETTINGS_UNAVAILABLE"))
            else null
        }
        start()
        val source=peer.threads.getJSONObject(0).getString("id")
        compose.runOnUiThread{model.draft="留在原对话的草稿"}
        openPanel()
        choose("gpt-6-luna")
        choose("低")
        save()
        compose.waitUntil(6000){compose.onAllNodesWithText("重试原对话").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("带上下文继续").assertDoesNotExist()
        compose.onNodeWithText("确认创建").assertDoesNotExist()
        option("gpt-6-luna").assertIsSelected()
        option("低").assertIsSelected()
        assertEquals(1,peer.callsFor(update).size)
        assertEquals(source,model.selected?.optString("id"))
        peer.responseOverride=null
        compose.onNodeWithText("重试原对话").assertIsEnabled().performClick()
        saved("low","gpt-6-luna")
        assertEquals(listOf(source,source),peer.callsFor(update).map{it.getJSONObject("args").getString("threadId")})
        assertEquals(source,model.selected?.getString("id"))
        assertEquals("留在原对话的草稿",model.draft)
        assertFalse(peer.calls.any{it.optString("action") in listOf("thread.settings.fork","thread.create","message.send","message.submit")})
    }

    @Test fun obsoletePendingCopyDoesNotReplayOrSwitchChatsOnUpgrade(){
        val old=JSONObject().put("id",UUID.randomUUID().toString()).put("action","thread.settings.fork")
            .put("args",JSONObject().put("threadId","ui-0").put("confirmed",true))
        start(old)
        assertNull(model.pendingOperation)
        assertTrue(peer.callsFor("thread.settings.fork").isEmpty())
        assertTrue(peer.queriesFor("thread.settings.fork").isEmpty())
        assertEquals("ui-0",model.selected?.getString("id"))
    }

    @Test fun unknownPermissionHasNoPresetAndComposerFollowsDesktopWithoutOpeningSettings(){
        peer.threads.getJSONObject(0).put("status","idle")
        peer.settings.remove("permissionMode")
        start()
        compose.onNodeWithText("权限待核对",substring=true).assertIsDisplayed()
        peer.settings.put("permissionMode","full-access")
        peer.publish()
        until{settings()?.optString("permissionMode")=="full-access"}
        compose.onNodeWithText("完全访问",substring=true).assertIsDisplayed()
        peer.settings.put("permissionMode",JSONObject.NULL)
        peer.publish()
        until{settings()?.isNull("permissionMode")==true}
        openPanel()
        listOf("只读","工作区","完全访问").forEach{option(it).assertIsNotSelected()}
        compose.onNodeWithText("电脑尚未提供当前权限",substring=true).performScrollTo().assertIsDisplayed()
        peer.settings.put("permissionMode","custom")
        peer.publish()
        until{settings()?.optString("permissionMode")=="custom"}
        compose.onNodeWithText("当前使用自定义权限",substring=true).performScrollTo().assertIsDisplayed()
        assertTrue(peer.callsFor(update).isEmpty())
    }

    @Test fun openingIdlePanelRechecksDesktopAndTracksNewTurnWithoutReopening(){
        peer.liveSettings=true
        val row=peer.threads.getJSONObject(0).put("status","idle")
        peer.settings.put("permissionMode","read-only")
        start()
        // The writer changed while the phone was idle and sent no notification.
        peer.settings.put("permissionMode","full-access")
        openPanel()
        until{settings()?.optString("permissionMode")=="full-access"}
        option("完全访问").assertIsSelected()
        option("只读").assertIsNotSelected()
        assertTrue(peer.callsFor(update).isEmpty())
        row.put("status","active").put("activeTurnId","qa-active-turn")
        peer.active=true
        peer.settings.put("model","gpt-6-luna").put("reasoningEffort","medium").put("permissionMode","auto")
        peer.publish()
        until{model.liveSettingsTurnId=="qa-active-turn" && settings()?.optString("permissionMode")=="auto"}
        option("工作区").assertIsSelected()
        option("gpt-6-luna").assertIsSelected()
        option("中").assertIsSelected()
        choose("低")
        save()
        saved("low","gpt-6-luna")
        val args=peer.callsFor(update).single().getJSONObject("args")
        assertEquals("qa-active-turn",args.getString("turnId"))
        assertFalse(args.has("model") || args.has("permissionMode"))
    }

    @Test fun changedDesktopPermissionRequiresReviewWithoutDiscardingLocalChoice(){
        peer.threads.getJSONObject(0).put("status","idle")
        start()
        openPanel()
        choose("完全访问")
        peer.settings.put("permissionMode","read-only")
        peer.publish()
        until{settings()?.optString("permissionMode")=="read-only"}
        option("完全访问").assertIsSelected()
        compose.onNodeWithText("上次同步 · gpt-6.1-sol · 高 · 只读").assertIsDisplayed()
        compose.onNodeWithText("核对后保留选择").assertIsEnabled().performClick()
        assertTrue(peer.callsFor(update).isEmpty())
        save()
        until{settings()?.optString("permissionMode")=="full-access"}
        assertEquals("full-access",peer.callsFor(update).single().getJSONObject("args").getString("permissionMode"))
        assertEquals("full-access",peer.settings.getString("permissionMode"))
    }

    @Test fun liveSettingsAndStopKeepTheActiveConversationAndUnsentDraft(){
        peer.liveSettings=true
        peer.active=true
        peer.threads.getJSONObject(0).put("status","running").put("activeTurnId","qa-active-turn")
        start()
        compose.runOnUiThread{model.draft="草稿不能发出去"}
        openPanel()
        choose("gpt-6-luna")
        choose("低")
        save()
        saved("low","gpt-6-luna")
        val args=peer.callsFor(update).single().getJSONObject("args")
        assertEquals("ui-0",args.getString("threadId"))
        assertEquals("qa-active-turn",args.getString("turnId"))
        compose.onNodeWithContentDescription("停止").assertIsDisplayed().assertIsEnabled().performClick()
        until{peer.callsFor("turn.stop").size==1 && model.pendingOperation==null}
        val stopped=peer.callsFor("turn.stop").single().getJSONObject("args")
        assertEquals("ui-0",stopped.getString("threadId"))
        assertEquals("qa-active-turn",stopped.getString("turnId"))
        assertEquals("草稿不能发出去",model.draft)
        assertFalse(peer.calls.any{it.optString("action") in listOf("thread.settings.fork","thread.create","message.send","message.submit")})
    }

    @Test fun rejectedChoiceStaysSelectedUntilAnotherChoiceIsSaved(){
        peer.responseOverride={action,_->if(action==update)JSONObject().put("error","电脑拒绝了这次设置") else null}
        start()
        openPanel()
        choose("gpt-6-luna")
        choose("低")
        save()
        until{peer.callsFor(update).size==1}
        compose.waitUntil(10_000){compose.onAllNodes(hasText("保存设置") and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("模型与权限").assertIsDisplayed()
        option("gpt-6-luna").assertIsSelected()
        option("低").assertIsSelected()
        assertEquals("high",peer.settings.getString("reasoningEffort"))
        assertNull(model.pendingOperation)
        peer.responseOverride=null
        choose("中")
        save()
        saved("medium","gpt-6-luna")
        assertEquals(listOf("low","medium"),peer.callsFor(update).map{it.getJSONObject("args").getString("reasoningEffort")})
        assertEquals("medium",peer.settings.getString("reasoningEffort"))
        assertNull(model.pendingOperation)
        openPanel()
        option("中").assertIsSelected()
        option("gpt-6-luna").assertIsSelected()
    }

    @Test fun legacyPendingSettingsAreQueriedByOriginalIdAndNeverReplayed(){
        val old=JSONObject().put("id",UUID.randomUUID().toString()).put("action",update).put("args",
            JSONObject().put("hostId","local").put("threadId","ui-0").put("reasoningEffort","low"))
        peer.responseOverride={action,_->if(action=="command.status")status("not_found") else null}
        start(old)
        until{peer.queriesFor(update).isNotEmpty()&&model.pendingOperation==null}
        assertOriginalQuery(old)
        assertTrue(peer.callsFor(update).isEmpty())
        openPanel()
        choose("中")
        save()
        saved("medium")
        val request=peer.callsFor(update).single()
        assertNotEquals(old.getString("id"),request.getString("id"))
        assertEquals("medium",request.getJSONObject("args").getString("reasoningEffort"))
        compose.runOnUiThread{model.stop()}
        val saved=store.load()
        assertNull(saved.optJSONObject("pending"))
        assertNull(saved.getJSONObject("computerStates").getJSONObject(peer.profile.getString("hostId")).optJSONObject("pending"))
    }

    @Test fun pendingMessageStillBlocksSendingAndPermissionsButNotModelOrEffort(){
        peer.ignoreMessages=true
        peer.responseOverride={action,_->if(action=="command.status")status("running") else null}
        start()
        compose.runOnUiThread{model.draft="只发送一次"}
        compose.onNodeWithContentDescription("发送").assertIsEnabled().performClick()
        until{peer.callsFor("message.send").size==1&&model.busy}
        val original=peer.callsFor("message.send").single()
        fun assertStillPending(pending:JSONObject?){
            assertNotNull(pending)
            assertEquals("message.send",pending!!.getString("action"))
            assertEquals(original.getString("id"),pending.getString("id"))
            assertEquals(original.getJSONObject("args").toString(),pending.getJSONObject("args").toString())
        }
        assertStillPending(model.pendingOperation)
        compose.runOnUiThread{model.draft="下一条草稿"}
        openPanel()
        option("完全访问").performScrollTo().assertIsNotEnabled()
        option("只读").assertIsNotEnabled()
        choose("gpt-6-luna")
        choose("中")
        save()
        saved("medium","gpt-6-luna")
        assertStillPending(model.pendingOperation)
        assertStillPending(store.load().optJSONObject("pending"))
        assertEquals("下一条草稿",model.draft)
        compose.onNodeWithContentDescription("发送").assertIsNotEnabled()
        val args=peer.callsFor(update).single().getJSONObject("args")
        assertEquals("medium",args.getString("reasoningEffort"))
        assertEquals("gpt-6-luna",args.getString("model"))
        assertFalse(args.has("permissionMode"))
        // A direct model call must obey the same restrictions as the disabled controls.
        compose.runOnUiThread{
            model.updateSettings(null,null,"full-access")
            model.send("不应重复发送")
        }
        chat()
        assertEquals("auto",peer.settings.getString("permissionMode"))
        assertEquals(1,peer.callsFor(update).size)
        assertEquals(1,peer.callsFor("message.send").size)
        assertStillPending(model.pendingOperation)
    }

    @Test fun uncertainSettingsReadBackTheConversationWithoutResubmitting(){
        peer.responseOverride={action,_->when(action){
            update->JSONObject().put("uncertain",true).put("error","电脑暂时无法确认保存结果")
            "command.status"->status("not_found")
            else->null
        }}
        start()
        openPanel()
        choose("低")
        val before=peer.callsFor("thread.read").size
        save()
        until{peer.queriesFor(update).isNotEmpty()&&peer.callsFor("thread.read").size>before&&!model.loadingThread}
        val original=peer.callsFor(update).single()
        assertOriginalQuery(original)
        assertNull(model.pendingOperation)
        assertEquals("high",settings()?.optString("reasoningEffort"))
        peer.responseOverride=null
        compose.waitUntil(10_000){compose.onAllNodes(hasText("中") and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        choose("中")
        save()
        saved("medium")
        assertEquals(listOf("low","medium"),peer.callsFor(update).map{it.getJSONObject("args").getString("reasoningEffort")})
        assertNull(model.pendingOperation)
    }

    @Test fun interruptedSaveRecoversByStatusAndReadOnlyAfterReconnection(){
        // The desktop applied the change before the original response was lost.
        peer.responseOverride={action,args->when(action){
            update->{
                peer.settings.put("reasoningEffort",args.getString("reasoningEffort"))
                check(release.await(30,TimeUnit.SECONDS))
                JSONObject().put("result",JSONObject().put("verified",true))
            }
            "command.status"->JSONObject().put("result",JSONObject().put("state","done").put("result",JSONObject().put("verified",true)))
            else->null
        }}
        start()
        openPanel()
        choose("低")
        save()
        until{peer.settings.optString("reasoningEffort")=="low"}
        assertNull(model.pendingOperation)
        val before=peer.callsFor("thread.read").size
        peer.offline()
        until{!model.connected}
        assertNull(model.pendingOperation)
        compose.runOnUiThread{model.reconnectNow()}
        until{model.connected&&peer.queriesFor(update).isNotEmpty()&&peer.callsFor("thread.read").size>before}
        release.countDown()
        saved("low")
        assertOriginalQuery(peer.callsFor(update).single())
        assertNull(model.pendingOperation)
        openPanel()
        option("低").assertIsSelected()
    }

    @Test fun permanentlyRunningReceiptDoesNotLockSettingsOrResend(){
        peer.responseOverride={action,_->when(action){
            update->JSONObject().put("uncertain",true).put("error","设置尚未核实")
            "command.status"->status("running")
            else->null
        }}
        start()
        openPanel()
        choose("低")
        val before=peer.callsFor("thread.read").size
        save()
        until{peer.queriesFor(update).isNotEmpty() && model.currentSettings?.active==false &&
            peer.callsFor("thread.read").size>before && !model.loadingThread}
        assertEquals(4,peer.queriesFor(update).size)
        assertOriginalQuery(peer.callsFor(update).single())
        assertEquals("high",settings()?.optString("reasoningEffort"))
        peer.responseOverride=null
        choose("中")
        save()
        saved("medium")
        assertEquals(2,peer.callsFor(update).size)
    }

    @Test fun delayedSaveDoesNotLockOrOverwriteAnotherConversation(){
        val second=JSONObject(peer.settings.toString())
        peer.settingsByThread["ui-1"]=second
        peer.responseOverride={action,args->
            if(action==update&&args.optString("threadId")=="ui-0")check(release.await(30,TimeUnit.SECONDS))
            null
        }
        start()
        openPanel()
        choose("低")
        save()
        until{peer.callsFor(update).size==1}
        assertNull(model.pendingOperation)
        chat(index=1)
        openPanel()
        option("高").assertIsSelected()
        choose("中")
        save()
        saved("medium")
        release.countDown()
        until{peer.settings.optString("reasoningEffort")=="low"}
        assertEquals("medium",second.getString("reasoningEffort"))
        assertEquals(listOf("ui-0","ui-1"),peer.callsFor(update).map{it.getJSONObject("args").getString("threadId")})
        assertEquals("ui-1",model.selected?.optString("id"))
        openPanel()
        option("中").assertIsSelected()
        compose.onNodeWithContentDescription("关闭对话设置").performClick()
        chat()
        assertEquals("low",settings()?.optString("reasoningEffort"))
        assertNull(model.pendingOperation)
    }

    @Test fun switchingComputersDoesNotReuseSettingsForTheSameThreadId(){
        val second=UiPeer().apply{receipts=true;directWriter=true}
        other=second
        peer.responseOverride={action,_->when(action){
            update->{check(release.await(30,TimeUnit.SECONDS));null}
            "command.status"->status("running")
            else->null
        }}
        start()
        openPanel()
        choose("低")
        save()
        until{peer.callsFor(update).size==1}
        compose.runOnUiThread{assertTrue(model.switchComputer(second.profile.getString("hostId")))}
        chat(computer=second)
        assertNull(model.pendingOperation)
        openPanel()
        option("高").assertIsSelected()
        choose("中")
        release.countDown()
        until{peer.settings.optString("reasoningEffort")=="low"}
        option("中").assertIsSelected()
        save()
        saved("medium")
        assertEquals("medium",second.settings.getString("reasoningEffort"))
        assertTrue(second.queriesFor(update).isEmpty())
        assertEquals("medium",second.callsFor(update).single().getJSONObject("args").getString("reasoningEffort"))
        assertEquals(1,peer.callsFor(update).size)
        assertNull(model.pendingOperation)
    }
}
