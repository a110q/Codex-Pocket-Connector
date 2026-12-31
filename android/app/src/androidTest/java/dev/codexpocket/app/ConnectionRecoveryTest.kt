package dev.codexpocket.app

import androidx.test.platform.app.InstrumentationRegistry
import okhttp3.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

// A local TLS peer exercises the real OkHttp socket, encryption, handshake,
// PocketModel retry timer, and reload. It never pairs to the user's relay.
class ConnectionRecoveryTest {
    private val instrumentation get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrumentation.targetContext
    private lateinit var backup:JSONObject
    private lateinit var peer:Peer
    private var model:PocketModel?=null
    @Before fun setup(){backup=SecureStore(context).load();peer=Peer()}
    @After fun cleanup(){
        try{instrumentation.runOnMainSync{model?.stop()}}
        finally{try{peer.close()}finally{SecureStore(context).save(backup)}}
    }
    private fun start(){
        SecureStore(context).save(JSONObject().put("profile",peer.profile))
        instrumentation.runOnMainSync{model=PocketModel(context);model!!.start()}
    }
    private fun until(timeout:Long=5000,condition:()->Boolean){val end=System.currentTimeMillis()+timeout;while(true){var done=false;instrumentation.runOnMainSync{done=condition()};if(done)return;Assert.assertTrue("Timed out waiting for connection recovery",System.currentTimeMillis()<end);Thread.sleep(25)}}
    @Test fun slowCodexInitializationShowsProgressAndEncryptedProbeRecoversWithoutAnotherSocket(){
        peer.desktopReady=false;peer.capabilities.put("connection.ping",true)
        start();until{model!!.status==ConnectionState.DESKTOP_UNAVAILABLE.label}
        Assert.assertFalse(model!!.connected);Assert.assertTrue(peer.actions.isEmpty())
        Assert.assertNull(model!!.error)
        peer.desktopReady=true
        until(15000){model!!.connected&&model!!.projects.isNotEmpty()}
        Assert.assertEquals(1,peer.opens.get());Assert.assertEquals(1,peer.hellos.get())
        Assert.assertTrue(peer.probes.get()>0)
    }
    @Test fun installationProgressChangesOnProbesBeforeCodexIsReady(){
        peer.desktopReady=false;peer.capabilities.put("connection.ping",true)
        peer.desktopIssue="installation-changed"
        peer.desktopError="Codex 安装位置已变化，正在重新连接。请勿重复发送。"
        val states=CopyOnWriteArrayList<ConnectionState>()
        val events=CopyOnWriteArrayList<JSONObject>()
        val log=CopyOnWriteArrayList<String>()
        val connection=PocketConnection(peer.profile,{states.add(it)},{events.add(it)},2500,150,1000,{log.add(it)})
        try{
            connection.connect();until{states.lastOrNull()==ConnectionState.DESKTOP_RELOCATING}
            Assert.assertFalse(connection.ready)
            peer.desktopError="未找到更新后的 Codex，请在电脑连接器中检查安装位置。"
            peer.desktopIssue="installation-missing"
            until{states.lastOrNull()==ConnectionState.DESKTOP_MISSING&&events.lastOrNull()?.optString("error")==peer.desktopError}
            Assert.assertFalse(connection.ready)
            Assert.assertEquals("desktop.status",events.last().getString("type"))
            peer.desktopReady=true
            until{connection.ready&&events.lastOrNull()?.optBoolean("desktopReady")==true}
            Assert.assertEquals("",events.last().getString("error"))
            Assert.assertFalse(events.last().has("desktopIssue"))
            Assert.assertTrue(log.none{it.contains("安装位置")})
            Assert.assertTrue(peer.actions.isEmpty())
            Assert.assertEquals(1,peer.opens.get());Assert.assertEquals(1,peer.hellos.get())
        }finally{connection.close()}
    }
    @Test fun changedInstallationKeepsDraftAndChecksOnePendingReceiptOnTheOriginalComputer(){
        peer.capabilities.put("command.status",true).put("connection.ping",true)
        peer.connectorVersion=BuildConfig.VERSION_NAME
        peer.ignoreMessages=true
        peer.extra={action,_->if(action=="command.status")JSONObject().put("state","done").put("result",JSONObject().put("submitted",true))else null}
        start();until{model!!.connected}
        instrumentation.runOnMainSync{model!!.openThread(JSONObject().put("id","local-network-test").put("hostId","local"))}
        until{!model!!.loadingThread}
        instrumentation.runOnMainSync{model!!.send("已送达但回执暂时丢失")}
        until{peer.messages.size==1}
        peer.desktopReady=false
        peer.event(JSONObject().put("type","desktop.disconnected").put("desktopIssue","installation-changed")
            .put("error","Codex 安装位置已变化，正在重新连接。请勿重复发送。"))
        until{model!!.connectionState==ConnectionState.DESKTOP_RELOCATING&&!model!!.busy}
        Assert.assertFalse(model!!.connected)
        Assert.assertNotNull(model!!.pendingOperation)
        Assert.assertEquals(BuildConfig.VERSION_NAME,model!!.connectorRelease?.version)
        instrumentation.runOnMainSync{model!!.draft="恢复后继续编辑"}
        val reads=peer.actions.count{it=="thread.read"}
        peer.desktopReady=true;peer.desktopEvent("desktop.ready")
        until{model!!.connected&&model!!.pendingOperation==null&&!model!!.loadingThread&&peer.actions.count{it=="thread.read"}>reads}
        Assert.assertEquals("恢复后继续编辑",model!!.draft)
        Assert.assertEquals("local-network-test",model!!.selected?.optString("id"))
        Assert.assertEquals(1,peer.actions.count{it=="command.status"})
        Assert.assertEquals(1,peer.messages.size);Assert.assertEquals(1,peer.opens.get())
        Assert.assertNull(model!!.error)
    }
    @Test fun disconnectedCodexRecoversOnTheSameRelayWithoutResendingAnUncertainMessage(){
        peer.capabilities.put("connection.ping",true)
        start();until{model!!.connected}
        instrumentation.runOnMainSync{model!!.openThread(JSONObject().put("id","local-network-test").put("hostId","local"))}
        until{!model!!.loadingThread};peer.ignoreMessages=true
        instrumentation.runOnMainSync{model!!.send("ONE UNCERTAIN MESSAGE")}
        until{peer.messages.size==1}
        peer.desktopReady=false;peer.desktopEvent("desktop.disconnected")
        until{!model!!.connected&&model!!.pendingOperation!=null&&!model!!.busy}
        peer.desktopReady=true
        until(15000){model!!.connected&&!model!!.loadingThread}
        Assert.assertEquals(1,peer.opens.get());Assert.assertEquals(1,peer.messages.size)
        Assert.assertNotNull(model!!.pendingOperation)
    }
    @Test fun healthyRelayWithSilentDesktopExpiresEndToEndDeadlineExactlyOnce(){
        peer.capabilities.put("connection.ping",true);peer.ignoreProbes=true
        val states=CopyOnWriteArrayList<ConnectionState>();val callbacks=AtomicInteger()
        val connection=PocketConnection(peer.profile,{states.add(it)},{},2000,200,300)
        try{
            connection.connect();until{connection.ready};peer.ignoreMessages=true
            connection.request("message.send",JSONObject().put("threadId","local-network-test").put("text","one message")){_,_->callbacks.incrementAndGet()}
            until{states.contains(ConnectionState.HEARTBEAT_TIMEOUT)}
            Assert.assertFalse(connection.ready);Assert.assertEquals(1,callbacks.get())
            Thread.sleep(600)
            Assert.assertEquals(1,callbacks.get());Assert.assertEquals(1,peer.messages.size)
            Assert.assertEquals(1,states.count{it==ConnectionState.HEARTBEAT_TIMEOUT})
        }finally{connection.close()}
    }
    @Test fun olderConnectorIsProbedAgainWhileCodexIsUnavailable(){
        peer.desktopReady=false;start();until{model!!.status==ConnectionState.DESKTOP_UNAVAILABLE.label}
        peer.desktopReady=true
        until(9000){model!!.connected&&model!!.projects.isNotEmpty()}
        Assert.assertEquals(1,peer.opens.get());Assert.assertEquals(2,peer.hellos.get())
    }
    @Test fun lostFirstHelloRecoversOnTheFirstSocketWithoutDisplayingTimeout(){
        peer.dropFirstHello=true;start()
        until(8000){model!!.connected&&model!!.projects.isNotEmpty()}
        Assert.assertEquals(1,peer.opens.get())
        Assert.assertEquals(2,peer.hellos.get())
        Assert.assertTrue(peer.auth.all{it=="Bearer ${peer.profile.getString("mobileToken")}"})
        Assert.assertTrue(peer.actions.contains("projects.list"))
    }
    @Test fun firstConnectionDoesNotDependOnReceivingTheRelayStatusFrame(){
        peer.sendStatus=false;start()
        until{model!!.connected&&model!!.projects.isNotEmpty()}
        Assert.assertEquals(1,peer.opens.get());Assert.assertEquals(1,peer.hellos.get())
        Assert.assertFalse(peer.actions.contains("message.send"))
    }
    @Test fun persistentHelloLossKeepsTheDeadlineAndRecordsItsStageWithoutSendingMessages(){
        peer.ignoreHellos=true
        val states=CopyOnWriteArrayList<ConnectionState>();val logs=CopyOnWriteArrayList<String>()
        val connection=PocketConnection(peer.profile,{states.add(it)},{},800,onDiagnostic={logs.add(it)})
        try{
            connection.connect();until{states.contains(ConnectionState.HANDSHAKE_TIMEOUT)}
            Assert.assertTrue(peer.hellos.get()>1);Assert.assertEquals(1,peer.opens.get())
            Assert.assertTrue(logs.any{it.contains("hello.timeout")})
            Assert.assertTrue(logs.none{it.contains(peer.profile.getString("key"))||it.contains(peer.profile.getString("mobileToken"))})
            Assert.assertTrue(peer.actions.isEmpty())
        }finally{connection.close()}
    }
    @Test fun aLostFirstPongIsRetriedBeforeTheDeadlineWithoutDisconnecting(){
        peer.capabilities.put("connection.ping",true);peer.dropFirstProbe=true
        val states=CopyOnWriteArrayList<ConnectionState>();val logs=CopyOnWriteArrayList<String>()
        val connection=PocketConnection(peer.profile,{states.add(it)},{},2000,100,900,onDiagnostic={logs.add(it)})
        try{
            connection.connect();until{peer.probes.get()>=2&&logs.any{it.contains("pong.received")}}
            Assert.assertTrue(connection.ready);Assert.assertEquals(1,peer.opens.get())
            Assert.assertFalse(states.contains(ConnectionState.HEARTBEAT_TIMEOUT));Assert.assertTrue(logs.any{it.contains("ping.retry")})
        }finally{connection.close()}
    }
    @Test fun lostPongsCanBeConfirmedOnceOnTheSameChannelWithoutReloading(){
        peer.capabilities.put("connection.ping",true)
        peer.echoHelloId=true
        val states=CopyOnWriteArrayList<ConnectionState>()
        val events=CopyOnWriteArrayList<JSONObject>()
        val logs=CopyOnWriteArrayList<String>()
        val connection=PocketConnection(peer.profile,{states.add(it)},{events.add(it)},3000,60000,1200,{logs.add(it)})
        try {
            connection.connect();until{connection.ready}
            peer.ignoreProbes=true
            connection.probeNow()
            until(2000){logs.any{it.contains("ping.verified") } || connection.endedState!=null}
            Assert.assertTrue(connection.ready)
            Assert.assertNull(connection.endedState)
            Assert.assertEquals(1,peer.opens.get())
            Assert.assertEquals(2,peer.greetings.size)
            Assert.assertEquals(1,peer.greetings.map{it.getString("channel")}.distinct().size)
            Assert.assertEquals(2,peer.greetings.map{it.getString("helloId")}.distinct().size)
            Assert.assertEquals(1,states.count{it==ConnectionState.READY})
            Assert.assertEquals(1,events.count{it.optString("type")=="hello"})
            Assert.assertTrue(peer.actions.isEmpty())
            peer.ignoreProbes=false
            connection.probeNow()
            until{logs.any{it.contains("pong.received")}}
        } finally { connection.close() }
    }
    @Test fun staleHelloCannotRescueASilentProbe(){
        peer.capabilities.put("connection.ping",true);peer.echoHelloId=true
        val states=CopyOnWriteArrayList<ConnectionState>()
        val connection=PocketConnection(peer.profile,{states.add(it)},{},3000,60000,1200)
        try {
            connection.connect();until{connection.ready}
            peer.ignoreHellos=true;peer.ignoreProbes=true
            connection.probeNow()
            until{peer.greetings.size>1||connection.endedState!=null}
            Assert.assertEquals(2,peer.greetings.size)
            peer.replyHello(0,true)
            peer.echoHelloId=false;peer.replyHello(1,true)
            until(1800){states.contains(ConnectionState.HEARTBEAT_TIMEOUT)}
            Assert.assertEquals(1,states.count{it==ConnectionState.HEARTBEAT_TIMEOUT})
        } finally { connection.close() }
    }
    @Test fun lateHelloAndRepeatedOnlineDoNotReloadOrDowngradeAHealthyPeer(){
        peer.dropFirstHello=true;peer.echoHelloId=true;peer.capabilities.put("connection.ping",true)
        val states=CopyOnWriteArrayList<ConnectionState>();val events=CopyOnWriteArrayList<JSONObject>()
        val logs=CopyOnWriteArrayList<String>()
        val connection=PocketConnection(peer.profile,{states.add(it)},{events.add(it)},3000,60000,2000,{logs.add(it)})
        try{
            connection.connect();until{connection.ready&&peer.greetings.size>=2}
            val attempts=peer.hellos.get()
            Assert.assertEquals(1,peer.greetings.map{it.getString("helloId")}.distinct().size)
            peer.replyHello(0,false)
            repeat(3){peer.desktopEvent("desktop.ready")}
            repeat(3){peer.status(true)}
            until{logs.any{it.contains("pong.received")}}
            Assert.assertTrue(connection.ready)
            Assert.assertEquals(1,states.count{it==ConnectionState.READY})
            Assert.assertFalse(states.any{it.waitingForCodex})
            Assert.assertEquals(1,events.count{it.optString("type")=="hello"})
            Assert.assertEquals(attempts,peer.hellos.get())
            Assert.assertTrue(peer.actions.isEmpty())
        }finally{connection.close()}
    }
    @Test fun realDisconnectAdvancesOnlyTheIdleProbeOnTheExistingRelay(){
        peer.capabilities.put("connection.ping",true)
        val states=CopyOnWriteArrayList<ConnectionState>()
        val connection=PocketConnection(peer.profile,{states.add(it)},{},3000,60000,2000)
        try{
            connection.connect();until{connection.ready}
            peer.desktopReady=false;peer.desktopEvent("desktop.disconnected")
            until{states.lastOrNull()==ConnectionState.DESKTOP_DISCONNECTED}
            // No desktop.ready event. The 60-second idle timer must yield to
            // the first recovery probe without reconnecting the relay.
            peer.desktopReady=true
            until(5000){connection.ready&&states.count{it==ConnectionState.READY}==2}
            Assert.assertEquals(1,peer.probes.get())
            Assert.assertEquals(1,peer.opens.get());Assert.assertEquals(1,peer.hellos.get())
            Assert.assertTrue(peer.actions.isEmpty())
        }finally{connection.close()}
    }
    @Test fun resumeChecksANewGreetingAndKeepsThePendingReceiptWithoutResending(){
        peer.echoHelloId=true;peer.ignoreMessages=true
        val events=CopyOnWriteArrayList<JSONObject>();val replies=CopyOnWriteArrayList<Boolean>()
        val connection=PocketConnection(peer.profile,{},{events.add(it)},3000)
        try{
            Assert.assertFalse(connection.resumeReadySession())
            connection.connect();until{connection.ready}
            val operation=UUID.randomUUID().toString()
            connection.request("message.send",JSONObject().put("text","一次"),operation){response,error->
                replies.add(response?.optBoolean("_confirmed")==true&&error==null)
            }
            until{peer.messages.size==1}
            peer.ignoreHellos=true
            Assert.assertTrue(connection.resumeReadySession())
            Assert.assertFalse(connection.resumeReadySession())
            until{peer.greetings.size>=2}
            val first=peer.greetings[0];val resumed=peer.greetings[1]
            Assert.assertEquals(first.getString("channel"),resumed.getString("channel"))
            Assert.assertNotEquals(first.getString("helloId"),resumed.getString("helloId"))
            peer.replyHello(0,true);peer.desktopEvent("desktop.ready")
            peer.confirm(operation);until{replies.isNotEmpty()}
            Assert.assertEquals(listOf(true),replies.toList())
            Assert.assertFalse(connection.ready)
            peer.replyHello(1,true)
            until{connection.ready&&events.count{it.optString("type")=="hello"}==2}
            Assert.assertEquals(1,peer.opens.get());Assert.assertEquals(1,peer.messages.size)
        }finally{connection.close()}
        Assert.assertFalse(connection.resumeReadySession())
    }
    @Test fun offlineWaitRetiresThePreviousChannelAndAcceptsALegacyGreeting(){
        peer.ignoreHellos=true
        val states=CopyOnWriteArrayList<ConnectionState>();val events=CopyOnWriteArrayList<JSONObject>()
        val connection=PocketConnection(peer.profile,{states.add(it)},{events.add(it)},1200)
        try{
            connection.connect();until{peer.greetings.isNotEmpty()}
            peer.status(false);peer.status(false)
            until{states.lastOrNull()==ConnectionState.COMPUTER_OFFLINE}
            val attempts=peer.greetings.size
            connection.probeNow();peer.replyHello(0,true);peer.desktopEvent("desktop.ready")
            Thread.sleep(1400)
            Assert.assertFalse(connection.ready);Assert.assertFalse(connection.resumeReadySession())
            Assert.assertEquals(1,states.count{it==ConnectionState.COMPUTER_OFFLINE})
            Assert.assertEquals(attempts,peer.greetings.size)
            Assert.assertFalse(states.contains(ConnectionState.HANDSHAKE_TIMEOUT))
            peer.status(true);until{peer.greetings.size>attempts}
            Assert.assertNotEquals(peer.greetings[0].getString("channel"),peer.greetings[attempts].getString("channel"))
            peer.replyHello(0,false);peer.replyHello(attempts,true)
            until{connection.ready}
            Assert.assertFalse(states.any{it.waitingForCodex})
            Assert.assertEquals(1,peer.opens.get())
        }finally{connection.close()}
    }
    @Test fun probeHintsCannotRestartTheDeadlineAndLocalPauseDoesNotLogASocketFailure(){
        peer.capabilities.put("connection.ping",true);peer.ignoreProbes=true
        val states=CopyOnWriteArrayList<ConnectionState>();val logs=CopyOnWriteArrayList<String>()
        val connection=PocketConnection(peer.profile,{states.add(it)},{},2500,60000,900,{logs.add(it)})
        try{
            connection.connect();until{connection.ready}
            peer.ignoreHellos=true
            connection.probeNow();until{peer.probes.get()>0}
            repeat(6){connection.probeNow();peer.desktopEvent("desktop.ready");peer.status(true);Thread.sleep(70)}
            until(2000){states.contains(ConnectionState.HEARTBEAT_TIMEOUT)}
            Assert.assertEquals(1,logs.count{it.endsWith("ping.send")})
            Assert.assertEquals(1,logs.count{it.endsWith("pong.timeout")})
            Assert.assertEquals(1,states.count{it==ConnectionState.HEARTBEAT_TIMEOUT})
        }finally{connection.close()}
        peer.ignoreHellos=false
        val paused=PocketConnection(peer.profile,{},{},2000,60000,500,{logs.add(it)})
        try{
            paused.connect();until{paused.ready}
            val probes=peer.probes.get();paused.probeNow();until{peer.probes.get()>probes}
        }finally{paused.close()}
        Thread.sleep(650)
        Assert.assertTrue(logs.none{it.contains("socket.failure")})
        Assert.assertTrue(logs.last().endsWith("connection.pause"))
        Assert.assertTrue(peer.messages.isEmpty())
    }
    @Test fun legacyOnlineRecheckDoesNotReloadButForegroundResumeDoes(){
        val events=CopyOnWriteArrayList<JSONObject>()
        val connection=PocketConnection(peer.profile,{},{events.add(it)})
        try{
            connection.connect();until{connection.ready}
            peer.status(true);until{peer.greetings.size>=2}
            peer.desktopEvent("catalog.updated")
            until{events.any{it.optJSONObject("event")?.optString("type")=="catalog.updated"}}
            Assert.assertEquals(1,events.count{it.optString("type")=="hello"})
            Assert.assertTrue(connection.resumeReadySession())
            until{connection.ready&&events.count{it.optString("type")=="hello"}==2}
            Assert.assertEquals(1,peer.opens.get())
            Assert.assertEquals(0,peer.probes.get())
        }finally{connection.close()}
    }
    @Test fun desktopReturnsOnTheSameRelayAndUncertainMessageIsNeverResent(){
        start();until{model!!.connected&&model!!.projects.isNotEmpty()}
        instrumentation.runOnMainSync{model!!.openThread(JSONObject().put("id","local-network-test").put("hostId","local").put("title","本地断网验证"))}
        until{!model!!.loadingThread}
        peer.ignoreMessages=true
        instrumentation.runOnMainSync{model!!.send("LOCAL TEST ONLY")}
        until{peer.actions.count{it=="message.send"}==1}
        peer.status(false)
        until{!model!!.connected&&!model!!.busy&&model!!.pendingOperation!=null}
        Thread.sleep(4500)
        Assert.assertEquals(1,peer.opens.get())
        peer.status(true)
        until{model!!.connected&&peer.hellos.get()==2&&!model!!.loadingThread}
        Assert.assertEquals(1,peer.opens.get())
        Assert.assertEquals(1,peer.actions.count{it=="message.send"})
        Assert.assertNotNull(model!!.pendingOperation)
    }
    @Test fun rejectedAuthorizationDoesNotStartARetryLoop(){
        peer.rejectAuthorization=true;start()
        until{model!!.status==ConnectionState.AUTH_FAILED.label}
        Thread.sleep(4500)
        Assert.assertEquals(1,peer.server.requestCount)
        Assert.assertFalse(model!!.connected)
    }
    @Test fun replacedConnectionDoesNotRetakeTheNewConnectionsSocket(){
        start();until{model!!.connected}
        peer.closeLatest(4000,"Reconnected")
        until{!model!!.connected}
        Thread.sleep(4500)
        Assert.assertEquals("A replaced connection must not repeatedly evict another client",1,peer.opens.get())
    }
    @Test fun accountDenialAndRevocationDoNotCauseReconnectionLoops(){
        peer.rejectAuthorization=true;peer.authorizationStatus=403;start()
        until{model!!.status==ConnectionState.ACCESS_DENIED.label}
        Thread.sleep(4500);Assert.assertEquals(1,peer.server.requestCount)
        peer.rejectAuthorization=false
        instrumentation.runOnMainSync{model!!.reconnectNow()};until{model!!.connected}
        peer.closeLatest(4003,"Account no longer authorized")
        until{model!!.status==ConnectionState.ACCESS_DENIED.label}
        Thread.sleep(4500);Assert.assertEquals(1,peer.opens.get())
    }
    @Test fun repeatedForegroundAndAccountStartsKeepTheExistingConnection(){
        start();until{model!!.connected&&model!!.projects.isNotEmpty()}
        instrumentation.runOnMainSync{
            repeat(3){
                model!!.authorizeAccount(AccountAuthorization("local-test-user","local-test-session",peer.profile.getString("hostId"),peer.profile.getString("relay"),peer.profile.getString("pin")))
                model!!.start()
            }
        }
        instrumentation.waitForIdleSync()
        Assert.assertTrue(model!!.connected)
        Assert.assertFalse(model!!.projects.isEmpty())
        Assert.assertEquals(1,peer.opens.get())
        Assert.assertEquals(1,peer.hellos.get())
        Assert.assertNull(model!!.error)
    }
    @Test fun pausingDuringAnApprovalQueryDoesNotDisplayCancellationAsAnError(){
        peer.holdPairStatus=true
        SecureStore(context).save(JSONObject().put("profile",JSONObject(peer.profile.toString()).put("approved",false)))
        instrumentation.runOnMainSync{model=PocketModel(context);model!!.start()}
        until{peer.pairStatusRequests.get()==1}
        instrumentation.runOnMainSync{model!!.stop()}
        peer.releasePairStatus.countDown()
        until{!peer.holdPairStatus}
        // The canceled IO continuation is dispatched back to the main thread.
        instrumentation.waitForIdleSync()
        Assert.assertNull(model!!.error)
        Assert.assertFalse(model!!.connected)
        instrumentation.runOnMainSync{model!!.start()}
        until{model!!.connected&&model!!.projects.isNotEmpty()}
        Assert.assertNull(model!!.error)
    }
    @Test fun stoppedWorkspaceCannotOverwriteAReplacementWithItsDelayedCacheWrite(){
        start();until{model!!.connected&&model!!.projects.isNotEmpty()}
        instrumentation.runOnMainSync{model!!.openThread(JSONObject().put("id","local-network-test").put("hostId","local"))}
        until{!model!!.loadingThread}
        instrumentation.runOnMainSync{model!!.draft="QA deferred draft";model!!.stop()}
        val replacement=JSONObject().put("qaReplacement",true)
        SecureStore(context).save(replacement)
        Thread.sleep(1300);instrumentation.waitForIdleSync()
        Assert.assertTrue(SecureStore(context).load().optBoolean("qaReplacement"))
    }
    @Test fun pausingWhileSendingDoesNotLeaveTheComposerPermanentlyBusy(){
        start();until{model!!.connected&&model!!.projects.isNotEmpty()}
        instrumentation.runOnMainSync{model!!.openThread(JSONObject().put("id","local-network-test").put("hostId","local"))}
        until{!model!!.loadingThread};peer.ignoreMessages=true
        instrumentation.runOnMainSync{model!!.send("QA pending lifecycle")}
        until{peer.actions.count{it=="message.send"}==1&&model!!.busy}
        val reloading=CountDownLatch(1);val releaseRead=CountDownLatch(1)
        peer.extra={action,_->
            if(action=="thread.read"){reloading.countDown();releaseRead.await(10,TimeUnit.SECONDS)}
            null
        }
        try{
            instrumentation.runOnMainSync{model!!.stop();model!!.start()}
            Assert.assertTrue(reloading.await(5,TimeUnit.SECONDS))
            until{model!!.connected&&peer.hellos.get()==2&&!model!!.busy&&model!!.loadingThread}
            // A legacy connector can only refresh the chat. Reuse the reconnect read while it is in flight.
            instrumentation.runOnMainSync{model!!.confirmPending()}
            Assert.assertTrue(model!!.pendingStatus.contains("暂不支持查询"))
        }finally{releaseRead.countDown()}
        until{!model!!.loadingThread}
        Assert.assertNotNull(model!!.pendingOperation)
        Assert.assertEquals(2,peer.actions.count{it=="thread.read"})
        instrumentation.runOnMainSync{model!!.confirmPending()}
        until{peer.commands.any{it.optString("action")=="thread.read"&&it.getJSONObject("args").optBoolean("tailOnly")}}
        Assert.assertEquals(3,peer.actions.count{it=="thread.read"})
        Assert.assertFalse(peer.actions.contains("command.status"))
        Assert.assertNotNull(model!!.pendingOperation)
        Assert.assertEquals(1,peer.actions.count{it=="message.send"})
    }
    @Test fun manualReceiptCheckBypassesThePollingDelayWithoutRepeatingTheMessage(){
        peer.capabilities.put("command.status",true);peer.ignoreMessages=true
        peer.extra={action,_->if(action=="command.status")JSONObject().put("state",if(peer.actions.count{it=="command.status"}==1)"uncertain" else "done")else null}
        start();until{model!!.connected}
        instrumentation.runOnMainSync{model!!.openThread(JSONObject().put("id","local-network-test").put("hostId","local"))}
        until{!model!!.loadingThread}
        instrumentation.runOnMainSync{model!!.send("QA confirm once")}
        until(8000){!model!!.busy&&model!!.pendingStatus.contains("核对")}
        instrumentation.runOnMainSync{model!!.confirmPending()}
        until(2500){model!!.pendingOperation==null}
        Assert.assertEquals(1,peer.messages.size)
        Assert.assertEquals(2,peer.actions.count{it=="command.status"})
    }
    @Test fun lostAcknowledgementIsRecoveredByReadingTheReceiptWithoutResending(){
        peer.capabilities.put("command.status",true);peer.ignoreMessages=true
        peer.extra={action,_->if(action=="command.status")JSONObject().put("state","done").put("result",JSONObject().put("submitted",true))else null}
        start();until{model!!.connected}
        instrumentation.runOnMainSync{model!!.openThread(JSONObject().put("id","local-network-test").put("hostId","local"))};until{!model!!.loadingThread}
        instrumentation.runOnMainSync{model!!.send("QA receipt recovery")};until{peer.actions.count{it=="message.send"}==1}
        instrumentation.runOnMainSync{model!!.stop();model!!.start()}
        until{model!!.connected&&model!!.pendingOperation==null&&!model!!.busy}
        Assert.assertTrue(peer.actions.contains("command.status"));Assert.assertEquals(1,peer.actions.count{it=="message.send"})
        Assert.assertNull(model!!.error)
    }
    @Test fun missingReceiptNeverAutomaticallyResendsAndSlowReceiptDoesNotFreezeInput(){
        peer.capabilities.put("command.status",true);peer.ignoreMessages=true
        peer.extra={action,_->if(action=="command.status")JSONObject().put("state","not_found")else null}
        start();until{model!!.connected}
        instrumentation.runOnMainSync{model!!.openThread(JSONObject().put("id","local-network-test").put("hostId","local"))};until{!model!!.loadingThread}
        instrumentation.runOnMainSync{model!!.send("QA missing receipt")}
        until(8000){peer.actions.contains("command.status")&&!model!!.busy}
        Assert.assertNotNull(model!!.pendingOperation);Assert.assertTrue(model!!.pendingStatus.contains("未找到"))
        instrumentation.runOnMainSync{model!!.confirmPending()};until{peer.actions.count{it=="command.status"}>=2}
        Assert.assertEquals(1,peer.actions.count{it=="message.send"})
    }
    @Test fun desktopStreamRestartAcceptsNewHistoryEvenWhenItsRevisionStartsAtZero(){
        fun snapshot(stream:String,revision:Int,text:String)=JSONObject()
            .put("thread",JSONObject().put("id","local-network-test").put("hostId","local"))
            .put("source","desktop-live").put("streamId",stream).put("revision",revision)
            .put("messages",JSONArray().put(JSONObject().put("key","turn:message").put("id","message").put("turnId","turn").put("order",0).put("role","assistant").put("text",text)))
            .put("requests",JSONArray()).put("history",JSONObject().put("total",1).put("hasEarlier",false).put("complete",true))
        peer.extra={action,_->if(action=="thread.read")snapshot("first",100,"before reconnect")else null}
        start();until{model!!.connected}
        instrumentation.runOnMainSync{model!!.openThread(JSONObject().put("id","local-network-test").put("hostId","local"))}
        until{!model!!.loadingThread&&model!!.snapshot?.optLong("revision")==100L}
        peer.snapshot(snapshot("second",0,"after reconnect"))
        until{model!!.snapshot?.optString("streamId")=="second"}
        Assert.assertEquals("after reconnect",model!!.snapshot!!.getJSONArray("messages").getJSONObject(0).getString("text"))
        peer.snapshot(snapshot("second",2,"latest"));until{model!!.snapshot?.optLong("revision")==2L}
        peer.snapshot(snapshot("second",1,"late old reply"))
        Thread.sleep(200);instrumentation.waitForIdleSync()
        Assert.assertEquals("latest",model!!.snapshot!!.getJSONArray("messages").getJSONObject(0).getString("text"))
        Assert.assertNull(model!!.error)
    }
    internal class Peer(testHost:String="network-test-host-abcdefghijklmnop",lan:Boolean=false) {
        var requestError:((String,JSONObject)->String?)?=null
        var requestErrorCode:String?=null
        val server=MockWebServer()
        val opens=AtomicInteger();val hellos=AtomicInteger()
        val actions=CopyOnWriteArrayList<String>();val auth=CopyOnWriteArrayList<String?>()
        @Volatile var simulatePairing=false
        @Volatile var postedPair=false
        @Volatile var approvePair=false
        @Volatile var denyPair=false
        @Volatile var transientPairStatus=0
        val messages=CopyOnWriteArrayList<JSONObject>()
        val commands=CopyOnWriteArrayList<JSONObject>()
        var extra:((String,JSONObject)->JSONObject?)?=null
        var capabilities=JSONObject()
        @Volatile var connectorVersion:String?=null
        @Volatile var connectorBuild:Int?=null
        var threadStatuses:JSONObject?=null
        @Volatile var desktopReady=true
        @Volatile var desktopIssue:String?=null
        @Volatile var desktopError:String?=null
        @Volatile var ignoreProbes=false
        val probes=AtomicInteger()
        var accountResponse:JSONObject?=null
        val accountReads=AtomicInteger()
        private val channels=java.util.concurrent.ConcurrentHashMap<WebSocket,String>()
        val imageBytes=java.io.ByteArrayOutputStream()
        var dropFirstHello=false;var ignoreMessages=false;var rejectAuthorization=false;var authorizationStatus=401
        var sendStatus=true;var dropFirstProbe=false
        @Volatile var ignoreHellos=false
        var echoHelloId=false
        val greetings=CopyOnWriteArrayList<JSONObject>()
        @Volatile var holdPairStatus=false
        val pairStatusRequests=AtomicInteger()
        val releasePairStatus=CountDownLatch(1)
        private val sockets=CopyOnWriteArrayList<WebSocket>()
        private val host=testHost
        private val key=Encoding.secret()
        private val codec=DesktopCodec(key,host)
        val profile:JSONObject
        init{
            val address=if(lan)java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces()).flatMap{java.util.Collections.list(it.inetAddresses)}.first{it is java.net.Inet4Address&&it.isSiteLocalAddress}.hostAddress else null
            val certificate=HeldCertificate.Builder().commonName("localhost").addSubjectAlternativeName("localhost")
            address?.let{certificate.addSubjectAlternativeName(it)}
            val cert=certificate.build()
            val tls=HandshakeCertificates.Builder().heldCertificate(cert).build()
            server.useHttps(tls.sslSocketFactory(),false)
            server.dispatcher=object:okhttp3.mockwebserver.Dispatcher(){override fun dispatch(request:okhttp3.mockwebserver.RecordedRequest):MockResponse{
                if(rejectAuthorization)return MockResponse().setResponseCode(authorizationStatus).setBody("{}")
                if(request.path=="/api/account/me"){accountReads.incrementAndGet();return MockResponse().setBody((accountResponse?:JSONObject()).toString())}
                if(request.path=="/api/pair") {postedPair=true;return MockResponse().setBody("{\"state\":\"pending\"}")}
                if(request.path=="/api/pair/status"){
                    if(simulatePairing){
                        if(!postedPair||denyPair)return MockResponse().setResponseCode(401).setBody("{\"error\":\"配对已失效或被拒绝\"}")
                        if(transientPairStatus>0){transientPairStatus--;return MockResponse().setResponseCode(503).setBody("{\"error\":\"temporary failure\"}")}
                        return MockResponse().setBody(if(approvePair)"{\"state\":\"approved\"}"else"{\"state\":\"pending\"}")
                    }
                    pairStatusRequests.incrementAndGet()
                    if(holdPairStatus){releasePairStatus.await(10,TimeUnit.SECONDS);holdPairStatus=false}
                    return MockResponse().setHeader("Content-Type","application/json").setBody("{\"state\":\"approved\"}")
                }
                return MockResponse().withWebSocketUpgrade(object:WebSocketListener(){
                    override fun onOpen(webSocket:WebSocket,response:Response){sockets.add(webSocket);opens.incrementAndGet();auth.add(request.getHeader("Authorization"));if(sendStatus)webSocket.send(JSONObject().put("type","status").put("peerOnline",true).toString())}
                    override fun onMessage(webSocket:WebSocket,text:String){
                        val payload=codec.decode(text);val channel=payload.getString("channel")
                        if(payload.optString("type")=="hello"){
                            channels[webSocket]=channel;val n=hellos.incrementAndGet();greetings.add(payload)
                            if(ignoreHellos||(dropFirstHello&&n==1))return
                            sendGreeting(webSocket,payload,desktopReady);return
                        }
                        if(payload.optString("type")=="ping"){
                            val n=probes.incrementAndGet()
                            if(!ignoreProbes&&!(dropFirstProbe&&n==1))webSocket.send(codec.encode(JSONObject().put("type","pong").put("channel",channel).put("id",payload.getString("id")).put("desktopReady",desktopReady)
                                .put("desktopIssue",desktopIssue).put("error",desktopError)))
                            return
                        }
                        val action=payload.getString("action");actions.add(action)
                        if(action=="message.send"){messages.add(payload.getJSONObject("args"));if(ignoreMessages)return}
                        val args=payload.getJSONObject("args");commands.add(payload)
                        requestError?.invoke(action,args)?.let{problem->
                            val response=JSONObject().put("type","response").put("channel",channel).put("id",payload.getString("id")).put("error",problem)
                            requestErrorCode?.let{response.put("result",JSONObject().put("errorCode",it))}
                            webSocket.send(codec.encode(response));return
                        }
                        val result=extra?.invoke(action,args)?:when(action){
                            "image.upload.start"->JSONObject().put("nextOffset",imageBytes.size())
                            "image.upload.chunk"->{Assert.assertEquals(imageBytes.size(),args.getInt("offset"));imageBytes.write(android.util.Base64.decode(args.getString("data"),android.util.Base64.DEFAULT));JSONObject().put("nextOffset",imageBytes.size())}
                            "image.upload.finish"->JSONObject().put("done",true)
                            "projects.list"->JSONObject().put("projects",JSONArray().put(JSONObject().put("projectId","network-qa").put("title","已恢复的测试项目").put("hostId","local")))
                            "threads.list"->JSONObject().put("threads",JSONArray())
                            "models.list"->JSONObject().put("models",JSONArray())
                            "thread.read"->JSONObject().put("thread",JSONObject().put("id","local-network-test").put("hostId","local")).put("messages",JSONArray()).put("requests",JSONArray()).put("historyComplete",true)
                            else->JSONObject()
                        }
                        webSocket.send(codec.encode(JSONObject().put("type","response").put("channel",channel).put("id",payload.getString("id")).put("result",result)))
                    }
                    override fun onFailure(webSocket:WebSocket,t:Throwable,response:Response?){}
                })
            }}
            if(lan)server.start(java.net.InetAddress.getByName("0.0.0.0"),0)else server.start()
            val relay=if(lan)"https://$address:${server.port}"else server.url("/").toString().trimEnd('/')
            val pin=Encoding.hex(MessageDigest.getInstance("SHA-256").digest(cert.certificate.encoded))
            profile=JSONObject().put("mode",if(lan)"lan"else"cloud").put("relay",relay).put("hostId",host).put("key",key).put("pin",pin).put("mobileToken",Encoding.secret()).put("approved",true)
        }
        fun snapshot(value:JSONObject){channels.forEach{(socket,channel)->socket.send(codec.encode(JSONObject().put("type","event").put("channel",channel).put("event",JSONObject().put("type","thread.updated").put("threadId",value.getJSONObject("thread").getString("id")).put("data",value))))}}
        fun event(value:JSONObject){channels.forEach{(socket,channel)->socket.send(codec.encode(JSONObject().put("type","event").put("channel",channel).put("event",value)))}}
        private fun sendGreeting(socket:WebSocket,request:JSONObject,ready:Boolean){
            val greeting=JSONObject().put("type","hello").put("channel",request.getString("channel")).put("desktopReady",ready)
                .put("desktopIssue",desktopIssue).put("error",desktopError)
                .put("connectorVersion",connectorVersion).put("connectorBuild",connectorBuild)
                .put("capabilities",capabilities).put("threadStatuses",threadStatuses)
            if(echoHelloId)greeting.put("helloId",request.getString("helloId"))
            socket.send(codec.encode(greeting))
        }
        fun replyHello(index:Int,ready:Boolean){sendGreeting(sockets.last(),greetings[index],ready)}
        fun confirm(id:String){
            val socket=sockets.last()
            socket.send(codec.encode(JSONObject().put("type","response").put("channel",channels.getValue(socket)).put("id",id).put("result",JSONObject().put("submitted",true))))
        }
        fun status(online:Boolean){sockets.last().send(JSONObject().put("type","status").put("peerOnline",online).toString())}
        fun desktopEvent(type:String){channels.forEach{(socket,channel)->socket.send(codec.encode(JSONObject().put("type","event").put("channel",channel).put("event",JSONObject().put("type",type))))}}
        fun closeLatest(code:Int,reason:String){sockets.last().close(code,reason)}
        fun close(){releasePairStatus.countDown();try{sockets.forEach{it.close(1000,"Local test finished")}}finally{server.shutdown()}}
    }
    // The fixture's server role follows the wire specification independently
    // of PocketConnection's handshake implementation.
    private class DesktopCodec(pairKey:String,private val host:String){
        private val sid=UUID.randomUUID().toString();private var seq=0L
        private val root=Encoding.decode(pairKey)
        private fun key(direction:String):ByteArray{
            val extract=Mac.getInstance("HmacSHA256").apply{init(SecretKeySpec(host.toByteArray(),"HmacSHA256"))}.doFinal(root)
            return Mac.getInstance("HmacSHA256").apply{init(SecretKeySpec(extract,"HmacSHA256"))}.doFinal("codex-pocket/v1/$direction".toByteArray()+byteArrayOf(1))
        }
        @Synchronized fun encode(payload:JSONObject):String{
            val direction="desktop-to-mobile";val n=++seq;val iv=ByteArray(12).also{java.security.SecureRandom().nextBytes(it)}
            val cipher=Cipher.getInstance("AES/GCM/NoPadding").apply{init(Cipher.ENCRYPT_MODE,SecretKeySpec(key(direction),"AES"),GCMParameterSpec(128,iv));updateAAD("codex-pocket/v1|$host|$direction|$sid|$n".toByteArray())}
            return JSONObject().put("v",1).put("sid",sid).put("seq",n).put("iv",Encoding.encode(iv)).put("data",Encoding.encode(cipher.doFinal(payload.toString().toByteArray()))).toString()
        }
        fun decode(text:String):JSONObject{
            val frame=JSONObject(text);val direction="mobile-to-desktop"
            val cipher=Cipher.getInstance("AES/GCM/NoPadding").apply{init(Cipher.DECRYPT_MODE,SecretKeySpec(key(direction),"AES"),GCMParameterSpec(128,Encoding.decode(frame.getString("iv"))));updateAAD("codex-pocket/v1|$host|$direction|${frame.getString("sid")}|${frame.getLong("seq")}".toByteArray())}
            return JSONObject(String(cipher.doFinal(Encoding.decode(frame.getString("data")))))
        }
    }
}
