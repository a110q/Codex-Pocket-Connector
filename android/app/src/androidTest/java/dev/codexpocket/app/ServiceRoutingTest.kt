package dev.codexpocket.app

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.*

class ServiceRoutingTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    private val backups=mutableMapOf<String,JSONObject>()
    private var previousLan:Boolean?=null
    private var scenario:ActivityScenario<MainActivity>?=null
    private fun backup(file:String){backups[file]=SecureStore(context,file).load()}
    @After fun cleanup(){scenario?.close();backups.forEach{(file,value)->SecureStore(context,file).save(value)};previousLan?.let{context.getSharedPreferences("connection-mode",0).edit().putBoolean("lan",it).commit()}}
    @Test fun scanningCurrentPublicServiceFromLanReturnsToPublicLogin(){
        val preferences=context.getSharedPreferences("connection-mode",0)
        previousLan=preferences.getBoolean("lan",false)
        listOf("pocket-service.enc","pocket-account.enc","pocket-state.enc","pocket-lan-state.enc").forEach{backup(it);SecureStore(context,it).save(JSONObject())}
        preferences.edit().putBoolean("lan",true).commit()
        val bundled=AccountApi.bundled(context)
        val pair=JSONObject(InstrumentationRegistry.getArguments().getString("servicePairing")!!)
            .put("relay",bundled.getString("relay")).put("pin",bundled.getString("pin"))
            .put("expiresAt",System.currentTimeMillis()+600000)
        scenario=ActivityScenario.launch(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        context.startActivity(Intent(context,MainActivity::class.java).setData(Uri.parse("codexpocket://pair?data="+Encoding.encode(pair.toString().toByteArray()))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        compose.waitUntil(10000){compose.onAllNodesWithText("登录 Codex Pocket").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("默认公网服务").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回选择连接方式").assertIsDisplayed()
        Assert.assertFalse("A public QR must leave LAN mode without bypassing login",preferences.getBoolean("lan",true))
    }
    @Test fun scanningAnotherServerRequiresConfirmationAndNeverReusesBuiltinCredentials(){
        val args=InstrumentationRegistry.getArguments()
        val pair=JSONObject(args.getString("servicePairing")!!).put("expiresAt",System.currentTimeMillis()+600000)
        backup("pocket-service.enc");backup("pocket-account.enc");backup("pocket-state.enc")
        val custom="pocket-account${AccountApi.suffix(context,pair)}.enc";backup(custom)
        val stateFile=AccountApi.workspaceFile(context,pair);backup(stateFile)
        SecureStore(context,"pocket-service.enc").save(JSONObject());SecureStore(context,"pocket-account.enc").save(JSONObject());SecureStore(context,custom).save(JSONObject());SecureStore(context,stateFile).save(JSONObject())
        val intent=Intent(context,MainActivity::class.java).setData(Uri.parse("codexpocket://pair?data="+Encoding.encode(pair.toString().toByteArray()))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        scenario=ActivityScenario.launch(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        context.startActivity(intent)
        compose.waitUntil(10000){compose.onAllNodesWithText("连接这个中继服务？").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("连接这个中继服务？").assertIsDisplayed()
        val sentinel="builtin-local-test-token-never-forward"
        SecureStore(context,"pocket-account.enc").save(JSONObject().put("token",sentinel))
        compose.onNodeWithText("发起配对").performClick()
        compose.waitUntil(10000){SecureStore(context,stateFile).load().optJSONObject("profile")?.optBoolean("pairSubmitted")==true}
        compose.onNodeWithText("登录账号").assertDoesNotExist()
        val profile=SecureStore(context,stateFile).load().getJSONObject("profile")
        Assert.assertFalse(profile.optBoolean("approved"));Assert.assertFalse(profile.has("accountToken"))
        val hash=java.security.MessageDigest.getInstance("SHA-256").digest(profile.getString("mobileToken").toByteArray())
        PocketConnection.post(JSONObject(pair.toString()).put("accountToken",args.getString("serviceDesktop")),"/api/pair/decision",JSONObject().put("hostId",pair.getString("hostId")).put("fingerprint",Encoding.hex(hash).take(12)).put("accept",true))
        compose.waitUntil(10000){SecureStore(context,stateFile).load().optJSONObject("profile")?.optBoolean("approved")==true}
        scenario!!.recreate()
        compose.onNodeWithText("登录账号").assertDoesNotExist()
        Assert.assertEquals(pair.getString("relay"),AccountApi.defaults(context).getString("relay"))
        Assert.assertEquals(sentinel,SecureStore(context,"pocket-account.enc").load().getString("token"))
        Assert.assertTrue(SecureStore(context,custom).load().optString("token").isBlank())
        SecureStore(context,"pocket-account.enc").save(JSONObject())
        compose.onNodeWithContentDescription("打开设置").performClick()
        compose.onNodeWithText("选择连接方式").performClick()
        compose.onNodeWithText("公网连接").performClick()
        compose.onNodeWithText("默认公网服务").assertIsDisplayed()
        Assert.assertTrue(AccountApi.same(AccountApi.defaults(context),AccountApi.bundled(context)))
    }
}
