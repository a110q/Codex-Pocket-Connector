package dev.codexpocket.app

import android.content.ContentValues
import android.graphics.Bitmap
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class SettingsAdminFlowTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    private val appearance=mutableStateOf("light")
    private lateinit var server:MockWebServer
    private lateinit var account:AccountModel
    private val unexpectedRequests=CopyOnWriteArrayList<String>()
    private val grants=CopyOnWriteArrayList<Pair<Int?,Long?>>()
    private val uploads=CopyOnWriteArrayList<JSONObject>()
    @Volatile private var advertised=JSONObject()
    @Volatile private var stored=UploadSettings(50,0)
    @Volatile private var failReads=false
    @Volatile private var writeBarrier:CountDownLatch?=null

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
        val ownerToken=Encoding.secret()
        val memberToken=Encoding.secret()
        server.dispatcher=object:Dispatcher(){
            override fun dispatch(request:RecordedRequest):MockResponse{
                val admin=request.getHeader("Authorization")=="Bearer $ownerToken"
                val result=when(request.path){
                    "/api/account/login"->{
                        val asAdmin=JSONObject(request.body.readUtf8()).getString("username")=="lin"
                        JSONObject().put("token",if(asAdmin)ownerToken else memberToken).put("user",if(asAdmin)owner else member)
                    }
                    "/api/account/logout"->JSONObject()
                    "/api/account/me"->JSONObject(advertised.toString()).put("user",if(admin)owner else member)
                        .put("hosts",if(admin)JSONArray(listOf(studio,laptop))else member.getJSONArray("computers"))
                    "/api/admin/upload-settings"->{
                        if(!admin||request.method!="POST"){
                            unexpectedRequests.add("未授权的文件设置请求")
                            return MockResponse().setResponseCode(403).setBody("{}")
                        }
                        val body=JSONObject(request.body.readUtf8())
                        uploads.add(body)
                        if(body.length()==0){
                            if(failReads)return MockResponse().setResponseCode(503).setBody("{}")
                        }else{
                            if(body.length()!=2||body.opt("maxFileMB") !is Int||body.optInt("maxFileMB")<=0||
                                body.opt("revision") !is Number)return MockResponse().setResponseCode(400).setBody("{}")
                            if(body.getLong("revision")!=stored.revision)return MockResponse().setResponseCode(409).setBody("{}")
                            stored=UploadSettings(body.getInt("maxFileMB"),stored.revision+1)
                            writeBarrier?.await(10,TimeUnit.SECONDS)
                        }
                        JSONObject().put("maxFileMB",stored.maxFileMB).put("revision",stored.revision)
                    }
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
            account=AccountModel(context,api){grants.add(it?.maxFileMB to it?.uploadRevision)}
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

    private fun openSettings(narrow:Boolean=false){
        val model=prepareWorkspace()
        val width=compose.runOnUiThread{compose.activity.window.decorView.width.takeIf{it>0}?:context.resources.displayMetrics.widthPixels}
        compose.setContent{
            val updates=remember{
                val offline=UpdateConfig("https://127.0.0.1:1/unused","0".repeat(64),"unused",ByteArray(32))
                AppUpdateModel(context,UpdateClient(offline),preferencesName="settings-admin-updates")
            }
            DisposableEffect(updates){onDispose{updates.close()}}
            val density=if(narrow)Density(width/320f,1.3f) else LocalDensity.current
            CompositionLocalProvider(LocalAppUpdateModel provides updates,LocalDensity provides density){
                PocketTheme(appearance.value){
                    PocketApp(model,scan={},incoming=null,dismissIncoming={},account=account,onEnterLan={},onSwitchService={})
                }
            }
        }
        compose.onNodeWithContentDescription("打开设置").performClick()
        compose.onNodeWithText("设置").assertIsDisplayed()
    }

    private fun awaitTag(tag:String){
        compose.waitUntil(10000){compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()}
    }

    private fun uploadShot(name:String){
        compose.waitForIdle()
        val instrument=InstrumentationRegistry.getInstrumentation()
        instrument.waitForIdleSync()
        android.os.SystemClock.sleep(400)
        val values=ContentValues().apply{
            put(MediaStore.Images.Media.DISPLAY_NAME,"$name-${System.currentTimeMillis()}.png")
            put(MediaStore.Images.Media.MIME_TYPE,"image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/CodexPocket-${BuildConfig.VERSION_NAME}")
            put(MediaStore.Images.Media.IS_PENDING,1)
        }
        val uri=context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values)!!
        context.contentResolver.openOutputStream(uri)!!.use{
            assertTrue(instrument.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG,100,it))
        }
        context.contentResolver.update(uri,ContentValues().apply{put(MediaStore.Images.Media.IS_PENDING,0)},null,null)
    }

    @Test fun uploadLimitNarrowPhoneValidatesReadsBackAndIgnoresStaleAccountRefresh(){
        advertised=JSONObject().put("maxFileMB",50).put("uploadRevision",0)
        openSettings(narrow=true)
        assertEquals(50 to 0L,grants.last())
        compose.onNodeWithText("文件上传上限").performScrollTo().performClick()
        awaitTag("upload-limit-input")
        val input=compose.onNodeWithTag("upload-limit-input").assertIsDisplayed().assertTextContains("50")
        val save=compose.onNodeWithTag("upload-limit-save").assertIsNotEnabled()
        val bounds=compose.onNodeWithTag("upload-limit-dialog").getUnclippedBoundsInRoot()
        assertTrue("窄屏弹窗尺寸 $bounds",bounds.right-bounds.left<=320.dp)
        for(limit in listOf(50,100,200)){
            compose.onNodeWithTag("upload-limit-preset-$limit").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
                .performClick().assertIsSelected()
            input.assertTextContains(limit.toString())
        }
        for(text in listOf("0","-1","1.5","20MB","1e3","")){
            input.performTextReplacement(text)
            save.assertIsNotEnabled()
            compose.onNodeWithText("请输入正整数").assertExists()
        }
        for(text in listOf("2147483648","99999999999999999999")){
            input.performTextReplacement(text)
            save.assertIsNotEnabled()
            compose.onNodeWithText("数值过大，请输入较小的整数").assertExists()
        }
        input.performTextReplacement("1")
        save.assertIsEnabled()
        assertEquals(1,uploads.size)
        input.performTextReplacement("1024")
        input.performImeAction()
        save.assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithText("输入正整数，可超过 200 MB").assertIsDisplayed()
        compose.onNodeWithTag("upload-limit-preset-200").assertIsNotSelected()
        uploadShot("文件上传上限-窄屏")
        val barrier=CountDownLatch(1)
        writeBarrier=barrier
        try{
            save.performClick()
            compose.waitUntil(10000){uploads.size==2}
            input.assertIsNotEnabled()
            save.assertIsNotEnabled()
            compose.onNodeWithTag("upload-limit-cancel").assertIsNotEnabled()
            assertEquals(50 to 0L,grants.last())
        }finally{barrier.countDown()}
        compose.waitUntil(10000){compose.onAllNodesWithTag("upload-limit-dialog").fetchSemanticsNodes().isEmpty()}
        compose.onNodeWithText("每个文件最多 1024 MB · 所有账号").performScrollTo().assertIsDisplayed()
        assertEquals(listOf(0,2,0),uploads.map{it.length()})
        assertEquals(1024,uploads[1].getInt("maxFileMB"))
        assertEquals(0L,uploads[1].getLong("revision"))
        assertEquals(UploadSettings(1024,1),stored)
        assertEquals(1024 to 1L,grants.last())
        compose.runOnUiThread{account.refresh()}
        compose.waitUntil(10000){compose.runOnUiThread{!account.busy}}
        assertEquals(stored,account.uploadSettings)
        assertEquals(1024 to 1L,grants.last())
        compose.onNodeWithText("文件上传上限").performScrollTo().performClick()
        awaitTag("upload-limit-input")
        input.assertTextContains("1024")
        compose.onNodeWithTag("upload-limit-cancel").performClick()
        assertEquals(listOf(0,2,0,0),uploads.map{it.length()})
        assertTrue(unexpectedRequests.isEmpty())
    }

    @Test fun customUploadLimitsBeyondPresetsAreSavedAsIntegersAndReadBack(){
        openSettings()
        for((index,limit) in listOf(201,512,2048,4096,Int.MAX_VALUE).withIndex()){
            compose.onNodeWithText("文件上传上限").performScrollTo().performClick()
            awaitTag("upload-limit-input")
            val field=compose.onNodeWithTag("upload-limit-input")
            field.assertTextContains(stored.maxFileMB.toString())
            field.performTextReplacement(limit.toString())
            field.performImeAction()
            compose.onNodeWithTag("upload-limit-save").assertIsEnabled().performClick()
            compose.waitUntil(10000){compose.onAllNodesWithTag("upload-limit-dialog").fetchSemanticsNodes().isEmpty()}
            assertEquals(UploadSettings(limit,index+1L),stored)
            assertEquals(limit to (index+1L),grants.last())
            assertEquals(listOf(0,2,0),uploads.takeLast(3).map{it.length()})
        }
        assertTrue(unexpectedRequests.isEmpty())
    }

    @Test fun uploadLimitRetryNeverResubmitsAStaleOrUnconfirmedWrite(){
        failReads=true
        openSettings()
        assertEquals(null to null,grants.last())
        compose.onNodeWithText("文件上传上限").performScrollTo().performClick()
        awaitTag("upload-limit-retry")
        compose.onNodeWithTag("upload-limit-error").assertIsDisplayed()
        compose.onNodeWithTag("upload-limit-input").assertDoesNotExist()
        failReads=false
        compose.onNodeWithTag("upload-limit-retry").performClick()
        awaitTag("upload-limit-input")
        compose.onNodeWithTag("upload-limit-preset-100").performClick()
        stored=UploadSettings(125,1)
        compose.onNodeWithTag("upload-limit-save").performClick()
        awaitTag("upload-limit-retry")
        compose.onNodeWithTag("upload-limit-error").assertTextContains("上传上限已更改",substring=true)
        assertEquals(UploadSettings(125,1),stored)
        compose.onNodeWithTag("upload-limit-retry").performClick()
        awaitTag("upload-limit-input")
        compose.onNodeWithTag("upload-limit-input").assertTextContains("125")
        compose.onNodeWithTag("upload-limit-preset-200").performClick()
        failReads=true
        compose.onNodeWithTag("upload-limit-save").performClick()
        awaitTag("upload-limit-retry")
        compose.onNodeWithTag("upload-limit-error").assertTextContains("未能确认保存结果",substring=true)
        assertEquals(UploadSettings(200,2),stored)
        assertEquals(125 to 1L,grants.last())
        failReads=false
        compose.onNodeWithTag("upload-limit-retry").performClick()
        awaitTag("upload-limit-input")
        compose.onNodeWithTag("upload-limit-input").assertTextContains("200")
        compose.onNodeWithTag("upload-limit-save").assertIsNotEnabled()
        assertEquals(200 to 2L,grants.last())
        assertEquals(listOf(0,0,2,0,2,0,0),uploads.map{it.length()})
        assertTrue(unexpectedRequests.isEmpty())
    }

    @Test fun switchingToMemberHidesUploadEntryAndDiscardsPendingAdminEdit(){
        advertised=JSONObject().put("maxFileMB",50).put("uploadRevision",0)
        openSettings()
        compose.onNodeWithText("文件上传上限").performScrollTo().performClick()
        awaitTag("upload-limit-input")
        compose.onNodeWithTag("upload-limit-preset-100").performClick()
        val barrier=CountDownLatch(1)
        writeBarrier=barrier
        try{
            compose.onNodeWithTag("upload-limit-save").performClick()
            compose.waitUntil(10000){uploads.size==2}
            advertised=JSONObject().put("maxFileMB",Int.MAX_VALUE.toLong()+1).put("uploadRevision",2)
            compose.runOnUiThread{account.logout();account.login("zhixia",Encoding.secret())}
            compose.waitUntil(10000){compose.runOnUiThread{!account.busy&&account.canUse&&!account.isAdmin}}
            compose.onNodeWithText("账号：zhixia").performScrollTo().assertIsDisplayed()
        }finally{barrier.countDown()}
        compose.onNodeWithTag("upload-limit-dialog").assertDoesNotExist()
        compose.onNodeWithText("文件上传上限").assertDoesNotExist()
        assertNull(account.uploadSettings)
        assertEquals(null to null,grants.last())
        advertised=JSONObject().put("maxFileMB",25).put("uploadRevision",3)
        compose.runOnUiThread{account.refresh()}
        compose.waitUntil(10000){compose.runOnUiThread{!account.busy}}
        assertEquals(25 to 3L,grants.last())
        compose.onNodeWithText("文件上传上限").assertDoesNotExist()
        assertEquals(listOf(0,2),uploads.map{it.length()})
        assertTrue(unexpectedRequests.isEmpty())
    }

    @Test fun userAndReviewEntriesReturnViaSettings(){
        openSettings()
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
