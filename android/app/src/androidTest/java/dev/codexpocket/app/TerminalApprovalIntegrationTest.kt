package dev.codexpocket.app

import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import java.io.File
import java.net.URI

/** Uses the local test/support/terminal-approval-ui-server.mjs relay only. */
class TerminalApprovalIntegrationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var model: PocketModel
    private lateinit var fixture: JSONObject

    @Before fun connect() {
        val argument = InstrumentationRegistry.getArguments().getString("terminalFixturePort")
        Assume.assumeNotNull(argument)
        val port = requireNotNull(argument?.toIntOrNull())
        require(port in 1024..65535)
        val context = compose.activity.applicationContext
        fixture = JSONObject(File(context.filesDir, "qa-terminal-approval-$port.json").readText())
        val profile = fixture.getJSONObject("profile")
        val relay = URI(profile.getString("relay"))
        require(relay.host in listOf("localhost", "127.0.0.1") && relay.port == port && relay.scheme == "https")
        val store = "qa-terminal-$port.enc"
        SecureStore(context, store).save(JSONObject().put("profile", profile))
        compose.runOnUiThread {
            compose.activity.enableEdgeToEdge()
            model = PocketModel(context, store)
            model.start()
        }
        compose.setContent { PocketTheme("light") { PocketApp(model, {}, null, {}) } }
        until { model.connected }
    }

    private fun until(test: () -> Boolean) = compose.waitUntil(25_000) { compose.runOnUiThread { test() } }

    @After fun stop() {
        if (::model.isInitialized) compose.runOnUiThread { model.stop() }
    }

    private fun exercise(action: String, id: Int, tail: String, receipt: String) {
        val threadId = fixture.getString("${action}ThreadId")
        require(threadId == "qa-terminal-$action")
        until { model.threads.any { it.optString("id") == threadId } }
        compose.runOnUiThread { model.openThread(model.threads.single { it.optString("id") == threadId }) }
        until { !model.loadingThread && model.snapshot?.optJSONArray("requests")?.length() == 1 }
        val request = compose.runOnUiThread { model.snapshot!!.getJSONArray("requests").getJSONObject(0) }
        assertEquals(id, request.get("id"))
        assertTrue(request.getString("requestVersion").isNotBlank())
        assertTrue(request.getJSONObject("params").getString("command").contains(tail))
        compose.onNodeWithTag("chat-history").performScrollToNode(hasText("查看并审批"))
        compose.onNodeWithText("查看并审批").performClick()
        compose.onNodeWithTag("full-terminal-command").assertTextEquals(request.getJSONObject("params").getString("command"))
        compose.onNodeWithText("本次会话允许").assertDoesNotExist()
        if (action == "accept") {
            val accept = compose.onNodeWithTag("accept-command-once").assertIsDisplayed()
            for (i in 0..18) {
                if (isEnabled().matches(accept.fetchSemanticsNode())) break
                compose.onNodeWithTag("command-review").performTouchInput { swipeUp() }
            }
            accept.assertIsEnabled().performClick()
        } else {
            compose.onNodeWithTag("decline-command").assertIsDisplayed().assertIsEnabled().performClick()
        }
        until {
            !model.loadingThread && !model.busy && model.pendingOperation == null &&
                model.snapshot?.optJSONArray("requests")?.length() == 0 &&
                model.snapshot?.optJSONArray("messages").objects().any { it.optString("text") == receipt }
        }
        assertNull(model.error)
        compose.onNodeWithText("审批详情").assertDoesNotExist()
        compose.onNodeWithText("查看并审批").assertDoesNotExist()
        // Verify the original conversation after closing and reopening it.
        compose.onNodeWithContentDescription("返回项目").performClick()
        compose.runOnUiThread { model.openThread(model.threads.single { it.optString("id") == threadId }) }
        until { !model.loadingThread && model.snapshot?.optJSONObject("thread")?.optString("id") == threadId }
        assertEquals(0, model.snapshot!!.getJSONArray("requests").length())
        assertEquals(receipt, model.snapshot!!.getJSONArray("messages").objects().last().getString("text"))
        compose.onNodeWithContentDescription("返回项目").performClick()
    }

    @Test fun allowAndDeclineThroughConnectorThenReopenBothThreads() {
        exercise("accept", 0, "QA_ACCEPT_END", "电脑已收到允许一次")
        exercise("decline", 7, "QA_DECLINE_END", "电脑已收到拒绝")
    }
}
