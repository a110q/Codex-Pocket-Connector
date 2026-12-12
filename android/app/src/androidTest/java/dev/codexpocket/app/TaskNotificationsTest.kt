package dev.codexpocket.app
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.NotificationManager
import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
class TaskNotificationsTest {
 @get:Rule val compose=createEmptyComposeRule()
 private val instrumentation get()=InstrumentationRegistry.getInstrumentation()
 private val context get()=instrumentation.targetContext
 private val manager get()=context.getSystemService(NotificationManager::class.java)
 private fun taskAlerts()=manager.activeNotifications.filter{
  it.notification.channelId==TaskNotifications.CHANNEL &&
      (it.notification.flags and android.app.Notification.FLAG_GROUP_SUMMARY)==0
 }
 private lateinit var peer:ConnectionRecoveryTest.Peer
 private var lanControl:ConnectionRecoveryTest.Peer?=null
 private val backups=mutableMapOf<String,JSONObject>()
 private var scenario:ActivityScenario<MainActivity>?=null
 private var oldLan=false
 private var oldEnabled=false
 private fun save(name:String,value:JSONObject){backups.putIfAbsent(name,SecureStore(context,name).load());SecureStore(context,name).save(value)}
 private fun until(timeout:Long=20000,condition:()->Boolean){val end=System.currentTimeMillis()+timeout;while(!condition()){Assert.assertTrue("Timed out waiting for task notification",System.currentTimeMillis()<end);Thread.sleep(50)}}
 private fun snapshot(active:Boolean)=JSONObject().put("thread",JSONObject().put("id","local-network-test").put("hostId","local").put("title","通知验收").put("lastTurnId","notification-turn").put("lastTurnStatus",if(active)"inProgress"else"completed").put("activeTurnId",if(active)"notification-turn"else JSONObject.NULL)).put("messages",JSONArray()).put("requests",JSONArray()).put("historyComplete",true)
 private fun workspace(profile:JSONObject) = JSONObject().put("profile",profile).put("computers",JSONArray().put(profile))
 @Before fun setup(){
  oldLan=context.getSharedPreferences("connection-mode",0).getBoolean("lan",false)
  oldEnabled=TaskNotifications.enabled(context)
  instrumentation.runOnMainSync{TaskNotifications.setEnabled(context,false)}
  peer=ConnectionRecoveryTest.Peer()
  save("pocket-service.enc",JSONObject().put("selected",JSONObject().put("relay",peer.profile.getString("relay")).put("pin",peer.profile.getString("pin"))))
  Assert.assertTrue(AccountApi.suffix(context).isNotEmpty())
  save("pocket-lan-state.enc",JSONObject())
  val current=snapshot(true);peer.extra={action,_->when(action){"thread.read"->current;"threads.list"->JSONObject().put("threads",JSONArray().put(JSONObject().put("id","local-network-test").put("hostId","local").put("status","active").put("updatedAt","1")));else->null}}
  instrumentation.uiAutomation.executeShellCommand("pm grant dev.codexpocket.app android.permission.POST_NOTIFICATIONS").close()
 }
 private fun launch(active:ConnectionRecoveryTest.Peer,lan:Boolean){
  context.getSharedPreferences("connection-mode",0).edit().putBoolean("lan",lan).commit()
  scenario=ActivityScenario.launch(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
  until{active.hellos.get()>0}
 }
 private fun goHome(active:ConnectionRecoveryTest.Peer){
  val before=active.hellos.get()
  Assert.assertTrue(instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
  until{scenario!!.state==Lifecycle.State.CREATED && active.hellos.get()>before}
 }
 private fun tapTaskNotification(text:String){
  // Sending our own PendingIntent from the background isn't a user notification tap.
  val ui=instrumentation.uiAutomation
  fun descendants(node:AccessibilityNodeInfo):Sequence<AccessibilityNodeInfo> = sequence {
   yield(node)
   for(index in 0 until node.childCount)node.getChild(index)?.let{yieldAll(descendants(it))}
  }
  val originalFlags=ui.serviceInfo.flags
  try{
   ui.serviceInfo=ui.serviceInfo.apply{
    flags=flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
   }
   Assert.assertTrue(ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS))
   val deadline=android.os.SystemClock.elapsedRealtime()+10000
   while(true){
    val roots=ui.windows.mapNotNull{it.root}.filter{it.packageName?.toString()=="com.android.systemui"}
    val nodes=roots.asSequence().flatMap{descendants(it)}.toList()
    val bodies=nodes.filter{it.isVisibleToUser && it.text?.toString()==text}
    val titles=nodes.filter{it.text?.toString()=="Codex 任务已完成"}
    val row=bodies.asSequence()
        .flatMap{body->generateSequence(body){it.parent}}
        .firstOrNull{candidate->candidate.isClickable && titles.any{title->generateSequence(title){it.parent}.contains(candidate)}}
    if(row!=null && row.performAction(AccessibilityNodeInfo.ACTION_CLICK))break
    Assert.assertTrue("无法点击任务通知：标题 ${titles.size}，匹配正文 ${bodies.size}", android.os.SystemClock.elapsedRealtime()<deadline)
    Thread.sleep(50)
   }
   until{scenario!!.state==Lifecycle.State.RESUMED && ui.rootInActiveWindow?.packageName?.toString()==context.packageName}
  }finally{
   ui.serviceInfo=ui.serviceInfo.apply{flags=originalFlags}
   if(ui.rootInActiveWindow?.packageName?.toString()=="com.android.systemui")ui.executeShellCommand("cmd statusbar collapse").close()
  }
 }
 @After fun cleanup(){
  instrumentation.runOnMainSync{TaskNotifications.setEnabled(context,false);TaskMonitorService.foreground(context)}
  scenario?.close();peer.close();lanControl?.close()
  backups.forEach{(file,value)->SecureStore(context,file).save(value)}
  context.getSharedPreferences("connection-mode",0).edit().putBoolean("lan",oldLan).commit()
  context.getSharedPreferences("task-alerts",0).edit().putBoolean("enabled",oldEnabled).commit()
  context.getSystemService(NotificationManager::class.java).cancelAll()
 }
 @Test fun backgroundServiceDeliversDeduplicatedEncryptedResultsAndTapRestoresTheChat(){
  peer.profile.put("mode","selfhost")
  save(AccountApi.workspaceFile(context),workspace(peer.profile))
  launch(peer,lan=false)
  instrumentation.runOnMainSync{TaskNotifications.setEnabled(context,true);TaskNotifications.observe(context,peer.profile,snapshot(true),false)}
  goHome(peer)
  peer.snapshot(snapshot(false))
  until{taskAlerts().isNotEmpty()}
  val alert=taskAlerts().single()
  Assert.assertEquals("Codex 任务已完成",alert.notification.extras.getString("android.title"))
  peer.snapshot(snapshot(false));Thread.sleep(250)
  val unchanged=taskAlerts().single()
  Assert.assertEquals(alert.id,unchanged.id)
  Assert.assertEquals(alert.postTime,unchanged.postTime)
  AccountNotifications.cancel(context);Assert.assertTrue(manager.activeNotifications.any{it.id==7101});Assert.assertTrue(manager.activeNotifications.any{it.id==alert.id})
  val readStart=peer.commands.size
  val text=alert.notification.extras.getString("android.text")!!
  Assert.assertTrue(text.contains("通知验收"))
  tapTaskNotification(text)
  compose.waitUntil(15000){compose.onAllNodesWithContentDescription("聊天输入框").fetchSemanticsNodes().isNotEmpty()}
  compose.onNodeWithContentDescription("聊天输入框").assertIsDisplayed()
  Assert.assertTrue(peer.commands.drop(readStart).any{
   it.optString("action")=="thread.read" && it.getJSONObject("args").optString("threadId")=="local-network-test"
  })
  Assert.assertFalse(peer.actions.any{it=="message.send"||it=="approval.respond"})
  val connected=peer.opens.get();Thread.sleep(750);Assert.assertEquals(connected,peer.opens.get())
  instrumentation.runOnMainSync{TaskNotifications.setEnabled(context,false)};until{manager.activeNotifications.none{it.id==7101}}
  Assert.assertEquals(0,peer.accountReads.get())
  repeat(peer.server.requestCount){
   val request=peer.server.takeRequest(1,java.util.concurrent.TimeUnit.SECONDS)!!
   Assert.assertFalse("自建中继不能收到公网账号凭据",request.headers.names().any{it.equals("X-Pocket-Session",ignoreCase=true)})
  }
 }
 @Test fun backgroundMonitoringRefusesAnInactiveAccountOnItsCustomService(){
  // A legacy account must not authorize a connection, even with a cached approval.
  val suffix=AccountApi.suffix(context)
  val user=JSONObject().put("id","qa-notify").put("accessState","active").put("status","approved")
  peer.accountResponse=JSONObject().put("user",JSONObject(user.toString()).put("accessState","suspended"))
      .put("hosts",JSONArray().put(JSONObject().put("id",peer.profile.getString("hostId"))))
  save("pocket-account$suffix.enc",JSONObject().put("token",Encoding.secret()).put("user",user))
  save("pocket-state$suffix.enc",workspace(peer.profile))
  save(AccountApi.workspaceFile(context),workspace(peer.profile))
  val control=ConnectionRecoveryTest.Peer("notification-lan-abcdefghijklmnop",true)
  lanControl=control
  save("pocket-lan-state.enc",workspace(control.profile))
  launch(control,lan=true)
  instrumentation.runOnMainSync{TaskNotifications.setEnabled(context,true)}
  goHome(control)
  Assert.assertTrue(context.getSystemService(NotificationManager::class.java).activeNotifications.any{it.id==7101})
  Assert.assertEquals(0,peer.accountReads.get())
  Assert.assertEquals(0,peer.opens.get())
  Assert.assertFalse(context.getSystemService(NotificationManager::class.java).activeNotifications.any{it.notification.channelId==TaskNotifications.CHANNEL})
 }

}
