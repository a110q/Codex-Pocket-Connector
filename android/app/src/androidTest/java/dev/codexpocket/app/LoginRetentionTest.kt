package dev.codexpocket.app

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONObject
import org.junit.*
import java.security.MessageDigest

class LoginRetentionTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    private val server=MockWebServer()
    private val device=Encoding.secret()
    private val token=Encoding.secret()
    private val owner=JSONObject().put("id","owner").put("role","admin").put("username","sample_phone")
        .put("displayName","测试昵称").put("accessState","active")
    private lateinit var api:AccountApi
    private lateinit var account:AccountModel
    private lateinit var store:SecureStore
    @Before fun setup(){
        val cert=HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory(),false)
        server.start()
        val pin=Encoding.hex(MessageDigest.getInstance("SHA-256").digest(cert.certificate.encoded))
        api=AccountApi(JSONObject().put("relay",server.url("/").toString()).put("pin",pin))
        store=SecureStore(context,"pocket-account${AccountApi.suffix(context,api.defaults)}.enc")
        // Exact 0.9.37 layout, without lastUsername or needsLogin.
        store.save(JSONObject().put("user",owner).put("token",token).put("deviceId",device))
        compose.runOnUiThread{account=AccountModel(context,api)}
    }
    @After fun close(){
        compose.runOnUiThread{if(::account.isInitialized)account.close()}
        server.shutdown()
    }
    private fun reply(status:Int,body:JSONObject=JSONObject())=server.enqueue(MockResponse().setResponseCode(status).setBody(body.toString()))
    private fun refresh(){
        compose.runOnUiThread{account.refresh()}
        compose.waitUntil(10000){var done=false;compose.runOnUiThread{done=!account.busy};done}
    }
    @Test fun onlyAccountVerificationCanExpireLogin(){
        reply(200,JSONObject().put("user",owner));reply(401)
        refresh()
        Assert.assertTrue(account.canUse&&account.isAdmin&&!account.usersVerified)
        Assert.assertTrue(store.load().optString("token")==token)
        reply(200,JSONObject().put("user",owner));reply(200,JSONObject().put("users",org.json.JSONArray()));reply(401)
        refresh()
        Assert.assertTrue(account.canUse&&!account.usersVerified)
        for(status in listOf(503,403)){
            reply(status);refresh()
            Assert.assertTrue(account.loggedIn&&!account.canUse&&!account.needsLogin)
            Assert.assertTrue(store.load().optString("token")==token)
        }
        reply(401);refresh()
        Assert.assertTrue(!account.loggedIn&&!account.canUse&&account.needsLogin)
        val saved=store.load()
        Assert.assertTrue(saved.isNull("token")&&saved.isNull("user")&&!saved.has("password"))
        Assert.assertTrue(saved.optString("deviceId")==device)
        compose.runOnUiThread{account.close();account=AccountModel(context,api)}
        Assert.assertTrue(account.needsLogin)
        compose.setContent{PocketTheme{AccountGate(account)}}
        compose.onNodeWithText("sample_phone").assertIsDisplayed()
        compose.onNodeWithText("测试昵称").assertDoesNotExist()
        compose.onNodeWithText("密码").performTextInput("test-input-only")
        compose.onNodeWithText("没有账号，申请使用").performScrollTo().performClick()
        compose.onNodeWithText("sample_phone").assertDoesNotExist()
        compose.onNodeWithText("已有账号，前往登录").performScrollTo().performClick()
        compose.onNodeWithText("sample_phone").assertExists()
        compose.onNodeWithText("登录",substring=false).assertIsNotEnabled()
    }
    @Test fun explicitLogoutForgetsUsernameAndKeepsDevice(){
        reply(200)
        compose.runOnUiThread{account.logout()}
        val saved=store.load()
        Assert.assertTrue(saved.isNull("lastUsername")&&saved.isNull("token")&&saved.isNull("user")&&!saved.optBoolean("needsLogin"))
        Assert.assertTrue(saved.optString("deviceId")==device)
    }
}
