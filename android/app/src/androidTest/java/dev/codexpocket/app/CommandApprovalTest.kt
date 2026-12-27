package dev.codexpocket.app

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import java.io.File
import java.util.concurrent.atomic.AtomicReference

/** Loopback TLS peer. Test commands are display data only, and are never executed. */
class CommandApprovalTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context get() = compose.activity.applicationContext
    private lateinit var peer: ConnectionRecoveryTest.Peer
    private lateinit var model: PocketModel
    private val theme = mutableStateOf("light")
    private val threadId = "local-network-test"
    private val directory = "C:\\Projects\\Pocket"
    private val current = AtomicReference<JSONObject>()
    private val command = listOf(
        "powershell.exe -NoProfile -Command {",
        "  Set-Location 'C:\\Projects\\Pocket'",
        "  Get-ChildItem -Path '.\\reports' -File |",
        "    Sort-Object LastWriteTime -Descending |",
        "    Select-Object -First 5 Name, Length",
        "}"
    ).joinToString("\n")

    private fun request(version: String, text: String = command, choices: List<String> = listOf("accept", "decline")) =
        JSONObject().put("id", 27).put("requestVersion", version).put("method", "item/commandExecution/requestApproval")
            .put("params", JSONObject().put("threadId", threadId).put("turnId", "turn-1").put("command", text)
                .put("cwd", directory).put("reason", "查看最新的测试报告，核对重连测试结果。")
                .put("availableDecisions", JSONArray(choices)))

    private fun snapshotOf(entry: JSONObject? = null, waiting: Boolean = entry != null): JSONObject {
        val thread = JSONObject().put("id", threadId).put("hostId", "local").put("title", "检查自动重连")
            .put("cwd", directory).put("status", if (waiting) "active" else "idle")
        if (waiting) thread.put("activeTurnId", "turn-1").put("threadRuntimeStatus",
            JSONObject().put("type", "active").put("activeFlags", JSONArray().put("waitingOnApproval")))
        fun message(role: String, text: String) = JSONObject().put("id", role).put("role", role)
            .put("key", "turn-1:$role").put("turnId", "turn-1").put("text", text).put("textComplete", true)
        return JSONObject().put("thread", thread).put("live", true).put("historyComplete", true)
            .put("messages", JSONArray().put(message("user", "电脑断网后，手机能自动重新连上吗？"))
                .put(message("assistant", "重连测试已经跑完了。我想读一下最近的测试报告，确认断网恢复和超时两种情况。")))
            .put("requests", JSONArray().apply { if (entry != null) put(entry) })
    }

    @Before fun setup() {
        current.set(snapshotOf())
        peer = ConnectionRecoveryTest.Peer()
        peer.profile.put("alias", "工作电脑")
        peer.extra = { action, _ ->
            when (action) {
                "thread.read" -> current.get()
                "approval.respond" -> { current.set(snapshotOf()); JSONObject().put("accepted", true) }
                else -> null
            }
        }
    }

    private fun startModel(other: ConnectionRecoveryTest.Peer?) {
        val store = "qa-command-approval.enc"
        val computers = JSONArray().put(peer.profile)
        if (other != null) computers.put(other.profile)
        SecureStore(context, store).save(JSONObject().put("profile", peer.profile).put("computers", computers))
        compose.runOnUiThread {
            compose.activity.enableEdgeToEdge()
            model = PocketModel(context, store)
            model.start()
        }
        compose.setContent { PocketTheme(theme.value) { PocketApp(model, {}, null, {}) } }
        until { model.connected }
    }

    @After fun finish() {
        try { if (::model.isInitialized) compose.runOnUiThread { model.stop() } }
        finally { if (::peer.isInitialized) peer.close() }
    }

    private fun until(condition: () -> Boolean) = compose.waitUntil(15000) { compose.runOnUiThread { condition() } }
    private fun decisions() = peer.commands.filter { it.optString("action") == "approval.respond" }
    private fun open(data: JSONObject, other: ConnectionRecoveryTest.Peer? = null) {
        startModel(other)
        current.set(data)
        compose.runOnUiThread { model.openThread(data.getJSONObject("thread")) }
        until { !model.loadingThread && model.snapshot != null }
    }
    private fun showDetails() {
        compose.onNodeWithText("允许本次").assertDoesNotExist()
        compose.onNodeWithText("查看并审批").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("审批详情").assertIsDisplayed()
    }
    private fun shot(name: String) {
        compose.waitForIdle()
        // Compose can already be idle while Android is still animating a new dialog window.
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        android.os.SystemClock.sleep(350)
        instrumentation.waitForIdleSync()
        val screen = instrumentation.uiAutomation.takeScreenshot()
        File(context.getExternalFilesDir(null), "terminal-$name.png").outputStream().use {
            assertTrue(screen.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }
    private fun verifyReply(decision: String, version: String) {
        until { decisions().size == 1 && !model.busy && !model.loadingThread && model.pendingOperation == null &&
            model.snapshot?.optJSONArray("requests")?.length() == 0 }
        val args = decisions().single().getJSONObject("args")
        assertEquals("local", args.getString("hostId"))
        assertEquals(threadId, args.getString("threadId"))
        assertEquals(27, args.get("requestId"))
        assertEquals(version, args.getString("requestVersion"))
        assertEquals(decision, args.getString("decision"))
        assertFalse(args.has("response"))
        compose.onNodeWithText("审批详情").assertDoesNotExist()
        compose.onNodeWithText("查看并审批").assertDoesNotExist()
        assertTrue(peer.messages.isEmpty())
    }

    @Test fun powershellIsReviewedAndApprovedOnceOnTheOriginalRequest() {
        val entry = request("original")
        entry.getJSONObject("params").put("proposedExecpolicyAmendment", JSONArray().put("powershell.exe"))
            .put("proposedNetworkPolicyAmendments", JSONArray().put(JSONObject().put("host", "example.invalid").put("action", "allow")))
        open(snapshotOf(entry))
        compose.onNodeWithText("查看并审批").performScrollTo().assertIsEnabled()
        shot("summary")
        showDetails()
        compose.onNodeWithTag("full-terminal-command").assertTextEquals(command)
        compose.onNodeWithText(directory).assertIsDisplayed()
        compose.onNodeWithText("本次会话允许").assertDoesNotExist()
        compose.onAllNodes(hasText("保存", substring = true) and hasClickAction()).assertCountEquals(0)
        compose.onNodeWithTag("decline-command").assertIsEnabled().assertHeightIsAtLeast(48.dp)
        assertTrue(decisions().isEmpty())
        shot("details")
        compose.onNodeWithText("允许一次").assertIsEnabled().assertHeightIsAtLeast(48.dp).performClick()
        verifyReply("accept", "original")
    }

    @Test fun veryLongCommandHasPinnedRefusalAndNoApprovalBeforeItsEnd() {
        val longText = (1..44).joinToString("\n") { "Write-Output 'report-$it'" }
        compose.runOnUiThread { theme.value = "dark" }
        open(snapshotOf(request("long", longText)))
        showDetails()
        compose.onNodeWithTag("full-terminal-command").assertTextEquals(longText)
        compose.onNodeWithText("允许一次").assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithTag("decline-command").assertIsDisplayed().assertIsEnabled()
        shot("long-dark")
        repeat(4) { compose.onNodeWithTag("command-review").performTouchInput { swipeUp() } }
        compose.onNodeWithText(directory).assertIsDisplayed()
        compose.onNodeWithText("允许一次").assertIsEnabled()
        compose.onNodeWithTag("decline-command").performClick()
        verifyReply("decline", "long")
    }

    @Test fun statusOnlyRefreshRetrievesRealRequestAndCannotSubmitFromHistory() {
        open(snapshotOf(waiting = true))
        compose.onNodeWithTag("approval-sync-notice").assertIsDisplayed()
        compose.onNodeWithText("允许本次").assertDoesNotExist()
        compose.onNodeWithText("查看并审批").assertDoesNotExist()
        assertTrue(decisions().isEmpty())
        current.set(snapshotOf(request("late")))
        compose.onNode(hasText("刷新") and hasAnyAncestor(hasTestTag("approval-sync-notice"))).performClick()
        until { model.snapshot?.optJSONArray("requests")?.length() == 1 }
        compose.onNodeWithTag("approval-sync-notice").assertDoesNotExist()
        showDetails()
        compose.onNodeWithTag("decline-command").performClick()
        verifyReply("decline", "late")
    }

    @Test fun replacedVersionOrCompletedRequestClosesReviewWithoutSending() {
        open(snapshotOf(request("old")))
        showDetails()
        val old = compose.runOnUiThread { model.snapshot!!.getJSONArray("requests").getJSONObject(0) }
        current.set(snapshotOf(request("new")))
        peer.snapshot(current.get())
        until { model.snapshot?.optJSONArray("requests")?.optJSONObject(0)?.optString("requestVersion") == "new" }
        compose.onNodeWithText("审批详情").assertDoesNotExist()
        compose.runOnUiThread { assertFalse(model.canRespond(old)) }
        showDetails()
        current.set(snapshotOf(request("new").put("completed", true), waiting = false))
        peer.snapshot(current.get())
        until { model.snapshot?.optJSONArray("requests")?.optJSONObject(0)?.optBoolean("completed") == true }
        compose.onNodeWithText("审批详情").assertDoesNotExist()
        compose.onNodeWithText("允许一次").assertDoesNotExist()
        assertTrue(decisions().isEmpty())
    }

    @Test fun switchingComputersCannotCarryADecisionIntoAnIdenticallyNumberedCommand() {
        val other = ConnectionRecoveryTest.Peer("second-terminal-computer-0123456789")
        other.profile.put("alias", "另一台电脑")
        val next = AtomicReference(snapshotOf(request("second")))
        other.extra = { action, _ ->
            when (action) {
                "thread.read" -> next.get()
                "approval.respond" -> { next.set(snapshotOf()); JSONObject().put("accepted", true) }
                else -> null
            }
        }
        try {
            open(snapshotOf(request("first")), other)
            showDetails()
            val original = compose.runOnUiThread { model.snapshot!!.getJSONArray("requests").getJSONObject(0) }
            compose.runOnUiThread { assertTrue(model.switchComputer(other.profile.getString("hostId"))) }
            until { model.connected && other.hellos.get() > 0 }
            compose.onNodeWithText("审批详情").assertDoesNotExist()
            compose.runOnUiThread { model.openThread(next.get().getJSONObject("thread")) }
            until { !model.loadingThread && model.snapshot?.optJSONArray("requests")?.length() == 1 }
            compose.runOnUiThread { assertFalse(model.canRespond(original)) }
            showDetails()
            compose.onNode(hasText("另一台电脑") and hasAnyAncestor(isDialog())).assertIsDisplayed()
            compose.onNodeWithTag("decline-command").performClick()
            until { !model.busy && model.pendingOperation == null && model.snapshot?.optJSONArray("requests")?.length() == 0 }
            val args = other.commands.single { it.optString("action") == "approval.respond" }.getJSONObject("args")
            assertEquals(27, args.get("requestId"))
            assertEquals("second", args.getString("requestVersion"))
            assertEquals("decline", args.getString("decision"))
            assertTrue(decisions().isEmpty())
        } finally {
            if (::model.isInitialized) compose.runOnUiThread { model.stop() }
            other.close()
        }
    }

    @Test fun incompleteNetworkTargetCannotOfferOneTimeOrSessionApproval() {
        val entry = request("missing", text = "Get-Date", choices = listOf("accept", "acceptForSession", "decline"))
        entry.getJSONObject("params").put("networkApprovalContext", JSONObject().put("host", JSONObject.NULL))
        open(snapshotOf(entry))
        compose.onNodeWithText("允许本次").assertDoesNotExist()
        compose.onNodeWithText("查看详情").performScrollTo().performClick()
        compose.onNodeWithText("电脑未提供完整网络目标，请在电脑上核对。").assertIsDisplayed()
        compose.onNodeWithText("允许一次").assertDoesNotExist()
        compose.onNodeWithText("本次会话允许").assertDoesNotExist()
        compose.runOnUiThread { model.approve(model.snapshot!!.getJSONArray("requests").getJSONObject(0), "accept") }
        assertTrue(decisions().isEmpty())
        compose.onNodeWithTag("decline-command").assertIsEnabled().performClick()
        verifyReply("decline", "missing")
    }

    @Test fun missingCommandDoesNotOfferApprovalFromReasonAlone() {
        open(snapshotOf(request("no-command", text = "")))
        compose.onNodeWithText("查看详情").performScrollTo().performClick()
        compose.onNodeWithText("电脑未提供完整命令，请在电脑上核对。").assertIsDisplayed()
        compose.onNodeWithText("允许一次").assertDoesNotExist()
        compose.onNodeWithTag("decline-command").assertIsEnabled()
        assertTrue(decisions().isEmpty())
    }

    @Test fun networkOnlyRequestShowsItsRealHostBeforeAllowingOnce() {
        val entry = request("network", text = "")
        entry.getJSONObject("params").put("networkApprovalContext",
            JSONObject().put("host", "reports.example.invalid").put("protocol", "https"))
        open(snapshotOf(entry))
        showDetails()
        compose.onNodeWithText("网络目标：reports.example.invalid（https）").assertIsDisplayed()
        compose.onNodeWithTag("accept-command-once").assertIsEnabled().performClick()
        verifyReply("accept", "network")
    }

    @Test fun wrongTurnHistoryAndUnofferedDecisionsStayUnavailable() {
        val entry = request("limited", "Get-Date", listOf("decline"))
        open(snapshotOf(entry))
        compose.onNodeWithText("允许本次").assertDoesNotExist()
        compose.onNodeWithText("拒绝执行").assertIsEnabled()
        compose.runOnUiThread { model.approve(model.snapshot!!.getJSONArray("requests").getJSONObject(0), "accept") }
        assertTrue(decisions().isEmpty())
        val wrong = request("other").apply { getJSONObject("params").put("turnId", "other-turn") }
        current.set(snapshotOf(wrong))
        peer.snapshot(current.get())
        until { model.snapshot?.optJSONArray("requests")?.optJSONObject(0)?.optString("requestVersion") == "other" }
        compose.onNodeWithText("拒绝执行").assertIsNotEnabled()
        current.set(snapshotOf(request("history")).put("live", false))
        peer.snapshot(current.get())
        until { model.snapshot?.optBoolean("live") == false }
        compose.onNodeWithText("拒绝执行").assertIsNotEnabled()
        assertTrue(decisions().isEmpty())
    }
}
