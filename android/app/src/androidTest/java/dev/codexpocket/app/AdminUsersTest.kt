package dev.codexpocket.app

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import okhttp3.mockwebserver.*
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.CopyOnWriteArrayList

class AdminUsersTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var server:MockWebServer
    private lateinit var account:AccountModel
    private val failing=AtomicBoolean(false)
    private val legacy=AtomicBoolean(false)
    private val offsets=CopyOnWriteArrayList<Int>()
    @Before fun setup(){
        val cert=HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        server=MockWebServer();server.useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory(),false);server.start()
        val pin=MessageDigest.getInstance("SHA-256").digest(cert.certificate.encoded).joinToString(""){"%02x".format(it)}
        val owner=JSONObject().put("id","owner").put("username","owner").put("role","admin").put("accessState","active")
        server.dispatcher=object:Dispatcher(){override fun dispatch(request:RecordedRequest):MockResponse {
            val result=when(request.path){
                "/api/account/login"->JSONObject().put("token",Encoding.secret()).put("user",owner)
                "/api/account/me"->JSONObject().put("user",owner)
                "/api/admin/users"->{
                    if(failing.get())return MockResponse().setResponseCode(503).setBody("{\"error\":\"测试服务暂时无法读取账号，请刷新重试\"}")
                    val body=JSONObject(request.body.readUtf8());val offset=body.optInt("offset");offsets.add(offset)
                    val count=if(legacy.get())500 else minOf(100,503-offset)
                    val users=JSONArray()
                    repeat(count){n->val i=offset+n;users.put(JSONObject().put("id","user-$i").put("username","user_$i").put("displayName",if(i==502)"较早注册的用户"else"用户 $i").put("role","user").put("accessState","active").put("computers",JSONArray().put(JSONObject().put("id","pc-$i").put("name",if(i==502)"研发电脑"else"电脑 $i"))))}
                    JSONObject().put("users",users).apply{if(!legacy.get())put("nextOffset",if(offset+count<503)offset+count else JSONObject.NULL)}
                }
                else->JSONObject()
            };return MockResponse().setBody(result.toString())
        }}
        val api=AccountApi(JSONObject().put("relay",server.url("/").toString()).put("pin",pin))
        compose.runOnUiThread{account=AccountModel(context,api);account.login("owner","admin-ui-test-password")}
        until{account.isAdmin&&!account.busy}
        compose.setContent{PocketTheme("light"){Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background){AdminScreen(account,"all")}}}
    }
    @After fun cleanup(){
        try{if(::account.isInitialized){compose.runOnUiThread{account.close()};SecureStore(context,"pocket-account${AccountApi.suffix(context,account.api.defaults)}.enc").save(JSONObject())}}
        finally{if(::server.isInitialized)server.shutdown()}
    }
    private fun until(check:()->Boolean){compose.waitUntil(20000){var done=false;compose.runOnUiThread{done=check()};done}}
    private fun shot(name:String){File(compose.activity.getExternalFilesDir(null),"mobile-$name.png").outputStream().use{InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG,100,it)}}
    @Test fun searchIncludesAccountsPastFiveHundredAndMatchesComputerNames(){
        Assert.assertEquals(503,account.users.size);Assert.assertEquals(listOf(0,100,200,300,400,500),offsets.toList())
        compose.onNodeWithTag("admin-search").performTextInput("较早 研发电脑")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithText("较早注册的用户").assertIsDisplayed()
        compose.onNodeWithText("1 个账号").assertIsDisplayed()
    }
    @Test fun failedRefreshKeepsSearchableCachedUsersButDisablesMutationsUntilRetry(){
        compose.onNodeWithTag("admin-search").performTextInput("user_502")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("admin-list").performScrollToNode(hasTestTag("manage-account-user-502"))
        compose.onNodeWithTag("manage-account-user-502").performClick()
        failing.set(true);compose.runOnUiThread{account.refresh()};until{!account.busy&&account.error!=null}
        compose.onNodeWithTag("admin-list").performScrollToNode(hasTestTag("admin-error"))
        compose.onNodeWithTag("admin-error").assertIsDisplayed();shot("users-refresh-error")
        compose.onNodeWithTag("admin-list").performScrollToNode(hasTestTag("delete-account-user-502"))
        compose.onNodeWithTag("delete-account-user-502").assertIsNotEnabled()
        failing.set(false);compose.onNodeWithText("刷新",substring=false).performClick();until{!account.busy&&account.usersVerified}
        compose.onNodeWithTag("admin-list").performScrollToNode(hasTestTag("delete-account-user-502"))
        compose.onNodeWithTag("delete-account-user-502").assertIsEnabled()
    }
    @Test fun legacyRelayStopsAfterOnePageAndClearlyLabelsTheSearchRange(){
        legacy.set(true);offsets.clear();compose.runOnUiThread{account.refresh()};until{!account.busy&&account.usersVerified}
        Assert.assertEquals(500,account.users.size);Assert.assertTrue(account.usersLimited);Assert.assertEquals(listOf(0),offsets.toList())
        compose.onNodeWithText("当前服务只返回最近 500 个账号，搜索仅在这些账号中进行。升级服务后可查询全部账号。").assertIsDisplayed()
    }
}
