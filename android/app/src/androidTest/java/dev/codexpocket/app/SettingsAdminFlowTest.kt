package dev.codexpocket.app

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList

class SettingsAdminFlowTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    private val appearance=mutableStateOf("light")
    private lateinit var server:MockWebServer
    private lateinit var account:AccountModel
    private val unexpectedRequests=CopyOnWriteArrayList<String>()

    private fun computer(id:String,name:String,online:Boolean)=JSONObject()
        .put("id",id).put("hostId",id).put("name",name).put("online",online).put("approved",true)

    private fun user(id:String,name:String,phone:String?=null,computers:List<JSONObject> = emptyList(),
                     reason:String?=null,days:Int?=null)=JSONObject().apply{
        put("id",id);put("username",id);put("displayName",name)
        put("role",if(id=="lin")"admin"else"user")
        put("accessState",if(reason==null)"active"else"pending")
        put("phoneBound",phone!=null);put("phone",phone)
        put("computers",JSONArray(computers));put("maxComputers",if(id=="lin")5 else 3)
        reason?.let{put("reason",it)}
        days?.let{put("expiresAt",System.currentTimeMillis()+it*86400000L)}
    }

    private fun prepareWorkspace():PocketModel{
        // A successful admin login schedules the real background worker. It must
        // have no public identity available on the isolated test device.
        check(SecureStore(context,"pocket-account.enc").load().isNull("token")){"请使用未登录公网账号的隔离测试设备"}
        val cert=HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        server=MockWebServer()
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory(),false)
        server.start()
        val pin=MessageDigest.getInstance("SHA-256").digest(cert.certificate.encoded).joinToString(""){"%02x".format(it)}
        val api=AccountApi(JSONObject().put("relay",server.url("/").toString().trimEnd('/')).put("pin",pin))
        val studio=computer("studio","工作室 Mac",true)
        val laptop=computer("laptop","随身笔记本",false)
        val owner=user("lin","林屿","Pixel 9 Pro",listOf(studio,laptop))
        val member=user("zhixia","知夏","小米 15",listOf(computer("desk","设计电脑",true)),days=90)
        val users=JSONArray().put(owner).put(member)
            .put(user("yunchuan","云川","一加 13",listOf(computer("mac","开发机",false)),days=180))
            .put(user("qingshan","青山",reason="想在手机上查看项目进度，及时处理审批。"))
            .put(user("muxi","木夕",reason="出差时需要远程连接办公室的电脑。"))
            .put(user("yutong","雨桐","荣耀 Magic7",days=30))
        val requests=users.objects().count{it.optString("accessState")=="pending"}
        server.dispatcher=object:Dispatcher(){
            override fun dispatch(request:RecordedRequest):MockResponse{
                val result=when(request.path){
                    "/api/account/login"->JSONObject().put("token",Encoding.secret()).put("user",owner)
                    "/api/account/me"->JSONObject().put("user",owner).put("hosts",JSONArray(listOf(studio,laptop)))
                    "/api/admin/users"->JSONObject().put("users",users).put("nextOffset",JSONObject.NULL).put("accountRecovery","recycle-v1")
                    "/api/admin/events"->JSONObject().put("pending",requests).put("alerts",0).put("events",JSONArray())
                    "/api/account/security/report"->JSONObject().put("ok",true)
                    else->{
                        unexpectedRequests.add(request.path.orEmpty())
                        return MockResponse().setResponseCode(404).setBody("{}")
                    }
                }
                return MockResponse().setBody(result.toString())
            }
        }
        val file=AccountApi.workspaceFile(context,api.defaults)
        SecureStore(context,file).save(JSONObject().put("profile",studio).put("computers",JSONArray(listOf(studio,laptop))))
        val model=compose.runOnUiThread{
            compose.activity.enableEdgeToEdge()
            account=AccountModel(context,api)
            account.login(owner.getString("username"),Encoding.secret())
            PocketModel(context,file)
        }
        compose.waitUntil(20000){compose.runOnUiThread{!account.busy}}
        compose.runOnUiThread{
            assertTrue(account.isAdmin&&account.usersVerified)
            assertEquals(users.length(),account.users.size)
            assertEquals(requests,account.pending)
        }
        return model
    }

    @After fun finish(){
        try{if(::account.isInitialized)compose.runOnUiThread{account.close()}}
        finally{if(::server.isInitialized)server.shutdown()}
    }

    private fun screenshot(name:String){
        compose.waitForIdle()
        val bitmap=compose.onRoot().captureToImage().asAndroidBitmap()
        File(context.getExternalFilesDir(null),"settings-admin-$name.png").outputStream().use{
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))
        }
    }

    @Test fun userAndReviewEntriesReturnViaSettings(){
        val model=prepareWorkspace()
        compose.setContent{
            val updates=remember{
                val offline=UpdateConfig("https://127.0.0.1:1/unused","0".repeat(64),"unused",ByteArray(32))
                AppUpdateModel(context,UpdateClient(offline),preferencesName="settings-admin-updates")
            }
            DisposableEffect(updates){onDispose{updates.close()}}
            CompositionLocalProvider(LocalAppUpdateModel provides updates){
                PocketTheme(appearance.value){
                    PocketApp(model,scan={},incoming=null,dismissIncoming={},account=account,onEnterLan={},onSwitchService={})
                }
            }
        }
        compose.onNodeWithContentDescription("打开设置").performClick()
        compose.onNodeWithText("设置").assertIsDisplayed()
        compose.onNodeWithText("账号：lin").assertIsDisplayed()
        compose.onNodeWithText("超级管理员").assertIsDisplayed()
        compose.onNodeWithText("2 个待审批申请 · 0 条未处理提醒").assertExists()
        screenshot("overview-light")
        compose.onNodeWithText("用户中心").performScrollTo().performClick()
        compose.onNodeWithText("账号管理").assertIsDisplayed()
        compose.onNodeWithTag("admin-tab-all").assertIsSelected()
        compose.onNodeWithText("6 个账号").assertIsDisplayed()
        compose.onNodeWithText("林屿").assertIsDisplayed()
        compose.onNodeWithText("知夏").assertIsDisplayed()
        screenshot("users-light")

        // Owner devices and ordinary accounts have different permitted actions.
        compose.onNodeWithTag("remove-phone-lin").assertDoesNotExist()
        compose.onNodeWithTag("manage-account-lin").performClick()
        compose.onNodeWithTag("delete-account-lin").assertDoesNotExist()
        compose.onNodeWithTag("remove-computer-studio").assertIsEnabled()
        compose.onNodeWithTag("computer-presence-studio").assertContentDescriptionEquals("电脑在线")
        compose.onNodeWithTag("manage-account-lin").performClick()
        compose.onNodeWithTag("admin-list").performScrollToNode(hasTestTag("remove-phone-zhixia"))
        compose.onNodeWithTag("remove-phone-zhixia").assertIsEnabled()
        compose.onNodeWithTag("manage-account-zhixia").performClick()
        compose.onNodeWithTag("admin-list").performScrollToNode(hasTestTag("delete-account-zhixia"))
        compose.onNodeWithTag("delete-account-zhixia").assertIsEnabled()

        compose.onNodeWithContentDescription("返回设置").performClick()
        compose.onNodeWithText("设置").assertIsDisplayed()
        compose.onNodeWithText("管理中心").performScrollTo().performClick()
        compose.onNodeWithTag("admin-tab-pending").assertIsSelected()
        compose.onNodeWithText("2 个账号").assertIsDisplayed()
        compose.onNodeWithText("青山").assertIsDisplayed()
        compose.onNodeWithText("林屿").assertDoesNotExist()
        compose.onAllNodesWithText("批准")[0].assertIsEnabled()
        compose.runOnUiThread{appearance.value="dark"}
        compose.onNodeWithText("账号管理").assertIsDisplayed()
        screenshot("pending-dark")
        Espresso.pressBack()
        compose.onNodeWithText("设置").assertIsDisplayed()
        compose.onNodeWithText("管理中心").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回工作空间").performClick()
        compose.onNodeWithContentDescription("打开设置").assertIsDisplayed()
        compose.onNodeWithText("工作空间").assertIsDisplayed()
        assertTrue(unexpectedRequests.isEmpty())
    }
}
