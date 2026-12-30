package dev.codexpocket.app

import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class ConnectionLifecycleTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val peer = ConnectionRecoveryTest.Peer()
    private val store = SecureStore(context, "connection-lifecycle-test.enc")
    private lateinit var model: PocketModel
    private fun ui(block: () -> Unit) = instrumentation.runOnMainSync { block() }
    private fun waitFor(limit:Long = 5000, check:() -> Boolean) {
        val end = android.os.SystemClock.elapsedRealtime() + limit
        while (true) {
            var done = false
            ui { done = check() }
            if (done) return
            assertTrue("等待手机连接超时",android.os.SystemClock.elapsedRealtime() < end)
            Thread.sleep(25)
        }
    }
    @Before fun setup(){
        store.save(JSONObject().put("profile",peer.profile))
        ui { model=PocketModel(context,"connection-lifecycle-test.enc") }
    }
    @After fun close() {
        try { ui { model.stop() } } finally { peer.close() }
    }
    private fun start() {
        ui { model.start() }
        waitFor { model.connected && model.projects.isNotEmpty() }
    }

    @Test fun pickerReusesTransportAndRequiresNewHelloBeforeSending() {
        start()
        val firstReads = peer.actions.count { it=="projects.list" }
        ui { model.pauseForBackground(true) }
        peer.ignoreHellos=true
        ui { model.start() }
        waitFor { peer.hellos.get() >= 2 }
        ui { assertFalse(model.connected) }
        assertEquals(1,peer.opens.get())
        assertEquals(firstReads,peer.actions.count { it=="projects.list" })
        peer.ignoreHellos=false
        waitFor { model.connected && peer.actions.count { it=="projects.list" } > firstReads }
        assertEquals(1,peer.opens.get())
        assertTrue(peer.messages.isEmpty())
    }

    @Test fun replacementWhilePickingDoesNotRetakeTheComputer() {
        start()
        ui { model.pauseForBackground(true) }
        peer.closeLatest(4000,"replaced")
        waitFor { model.connectionDetails.substringAfterLast("connection.park").contains("connection.end state=REPLACED") }
        ui { model.start() }
        waitFor { model.connectionState==ConnectionState.REPLACED }
        assertEquals(1,peer.opens.get())
        assertFalse(model.connected)
    }

    @Test fun accountChangeCannotReuseAnOlderSocket() {
        val user = AccountAuthorization("fixture","first",peer.profile.getString("hostId"),peer.profile.getString("relay"),peer.profile.getString("pin"))
        ui { model.authorizeAccount(user) }
        start()
        ui { model.pauseForBackground(false);model.clearAccountAccess() }
        ui { model.authorizeAccount(user.copy(token="replacement"));model.start() }
        waitFor { model.connected && peer.opens.get()==2 }
        assertTrue(peer.messages.isEmpty())
    }

    @Test fun networkChangeRecoversButCannotOverrideRevocation() {
        peer.capabilities.put("connection.ping",true)
        peer.ignoreProbes=true
        start()
        ui { model.networkRestored() }
        waitFor { model.connected && peer.opens.get()==2 }
        peer.closeLatest(4001,"revoked")
        waitFor { model.connectionState==ConnectionState.REVOKED }
        ui { model.networkRestored() }
        Thread.sleep(950)
        assertEquals(2,peer.opens.get())
        assertEquals(ConnectionState.REVOKED,model.connectionState)
    }

    @Test fun healthyNetworkChangeKeepsTheSameSocketAndDoesNotReloadTheCatalog() {
        peer.capabilities.put("connection.ping",true)
        start()
        val reads=peer.actions.count { it=="projects.list" }
        ui { model.networkRestored(); model.networkRestored() }
        waitFor { peer.probes.get() > 0 }
        Thread.sleep(2750)
        assertTrue(model.connected)
        assertEquals(1,peer.opens.get())
        assertEquals(1,peer.probes.get())
        assertEquals(reads,peer.actions.count { it=="projects.list" })
    }

    @Test fun transportFailureRecoversPromptlyWithoutWaitingForTheOldFourSecondTimer() {
        start()
        peer.closeLatest(1001,"away")
        waitFor(3200) { model.connected && peer.opens.get()==2 }
        assertTrue(peer.messages.isEmpty())
    }
}
