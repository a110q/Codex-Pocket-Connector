package dev.codexpocket.app

import android.content.ContentValues
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import java.io.File

/** Run separately with a fresh test/support/upload-settings-ui-server.mjs fixture. */
class UploadSettingsIntegrationTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()
    private val instrument get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrument.targetContext
    private val thread="qa-upload-limit"
    private var fileMB=201
    private val raisedLimit get()=when(fileMB){51->100;1024->1024;else->512}
    private val receipt get()="电脑已核对 $fileMB MB 文件内容"
    private val showAdmin=mutableStateOf(true)
    private lateinit var api:AccountApi
    private lateinit var profile:JSONObject
    private lateinit var admin:AccountModel
    private lateinit var phone:PocketModel
    private lateinit var source:File

    private fun until(timeout:Long=25_000,condition:()->Boolean){
        compose.waitUntil(timeout){compose.runOnUiThread{condition()}}
    }

    private fun memberGrant(expected:UploadSettings):AccountAuthorization{
        val token=profile.getString("accountToken")
        val me=api.post("/api/account/me",token=token)
        val user=me.getJSONObject("user")
        check(user.getString("role")=="user"&&user.getString("accessState")=="active")
        val host=me.getJSONObject("host").getString("id")
        check(host==profile.getString("hostId"))
        val confirmed=checkNotNull(UploadSettings.parse(me,"uploadRevision"))
        assertEquals(expected,confirmed)
        return AccountAuthorization(user.getString("id"),token,host,api.defaults.getString("relay"),api.defaults.getString("pin"),
            maxFileMB=confirmed.maxFileMB,uploadRevision=confirmed.revision)
    }

    @Before fun connect(){
        val args=InstrumentationRegistry.getArguments()
        val arg=args.getString("uploadFixturePort")
        Assume.assumeNotNull(arg)
        val port=requireNotNull(arg?.toIntOrNull())
        require(port in 1024..65535)
        fileMB=(args.getString("uploadFileMB")?:"201").toInt()
        require(fileMB in listOf(51,201,1024))
        val fixture=JSONObject(File(context.filesDir,"qa-upload-$port.json").readText())
        profile=fixture.getJSONObject("profile")
        val relay="https://127.0.0.1:$port"
        require(profile.getString("relay")==relay&&profile.optBoolean("approved"))
        check(SecureStore(context,"pocket-account.enc").load().isNull("token")){"请使用未登录公网账号的隔离测试设备"}
        api=AccountApi(JSONObject().put("relay",relay).put("pin",profile.getString("pin")))
        val member=memberGrant(UploadSettings(50,0))
        val accountStore="pocket-account${AccountApi.suffix(context,api.defaults)}.enc"
        SecureStore(context,accountStore).save(fixture.getJSONObject("admin"))
        val workspace="qa-upload-$port.enc"
        SecureStore(context,workspace).save(JSONObject().put("profile",profile))
        source=File(context.cacheDir,"上传核对-$port.bin")
        val block=ByteArray(64*1024){(it%251).toByte()}
        source.outputStream().use{stream->repeat(fileMB*16){stream.write(block)}}
        assertEquals(fileMB*1024L*1024,source.length())
        compose.runOnUiThread{
            compose.activity.enableEdgeToEdge()
            // Keep the two identities separate. Only the member owns the paired phone.
            admin=AccountModel(context,api)
            admin.refresh()
            phone=PocketModel(context,workspace)
            phone.authorizeAccount(member)
            phone.start()
        }
        until{admin.isAdmin&&admin.usersVerified&&!admin.busy&&phone.connected&&phone.supportsFiles&&
            phone.threads.any{it.optString("id")==thread}}
        assertEquals(UploadSettings(50,0),admin.uploadSettings)
        assertEquals(50,phone.maxFileMB)
        compose.setContent{
            PocketTheme("light"){
                if(showAdmin.value){
                    Surface(Modifier.fillMaxSize()){
                        Column(Modifier.statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp)){
                            AccountSettings(admin,onAdmin={})
                        }
                    }
                }else{
                    CompositionLocalProvider(LocalOutgoingFilePicker provides {target,key->
                        check(target===phone&&key==thread)
                        target.addFiles(listOf(Uri.fromFile(source)),key)
                    }){
                        PocketApp(phone,{},null,{})
                    }
                }
            }
        }
    }

    @After fun stop(){
        if(::phone.isInitialized)compose.runOnUiThread{phone.stop()}
        if(::admin.isInitialized)compose.runOnUiThread{admin.close()}
    }

    private fun openEditor(expected:Int){
        compose.onNodeWithText("文件上传上限").performScrollTo().assertIsDisplayed().performClick()
        compose.waitUntil(15_000){compose.onAllNodesWithTag("upload-limit-input").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("upload-limit-input").assertIsDisplayed().assertTextContains(expected.toString())
        compose.onNodeWithTag("upload-limit-save").assertIsNotEnabled()
    }

    private fun changeLimit(previous:Int,limit:Int,revision:Long){
        compose.runOnUiThread{showAdmin.value=true}
        openEditor(previous)
        if(limit !in listOf(50,100,200)){
            val input=compose.onNodeWithTag("upload-limit-input")
            input.performTextReplacement(limit.toString())
            input.performImeAction()
        }else compose.onNodeWithTag("upload-limit-preset-$limit").performClick()
        compose.onNodeWithTag("upload-limit-save").assertIsEnabled().performClick()
        val expected=UploadSettings(limit,revision)
        // The live event must arrive before we read /me again or refresh the member.
        until(10_000){admin.uploadSettings==expected&&phone.connected&&phone.maxFileMB==limit}
        compose.onNodeWithText("每个文件最多 $limit MB · 所有账号").performScrollTo().assertIsDisplayed()
        openEditor(limit)
        compose.onNodeWithTag("upload-limit-cancel").performClick()
        val fresh=memberGrant(expected)
        compose.runOnUiThread{phone.authorizeAccount(fresh);showAdmin.value=false}
    }

    private fun shot(name:String){
        compose.waitForIdle()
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

    private fun readableError(text:String){
        val layouts=mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text,useUnmergedTree=true).assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult){it(layouts)}
        assertFalse("超限提示不应被折叠或截断",layouts.single().hasVisualOverflow)
    }

    private fun chooseFile(limit:Int,capture:Boolean=false){
        compose.onNodeWithContentDescription("添加附件").assertIsEnabled().performClick()
        compose.onNodeWithText("最多 4 个文件，单个文件不超过 $limit MB。").assertIsDisplayed()
        if(capture)shot("聊天附件-${limit}MB")
        compose.onNodeWithText("添加文件").assertIsDisplayed().assertIsEnabled().performClick()
        if(limit>=fileMB){
            until{!phone.busy&&phone.filesFor(thread).singleOrNull()?.size==source.length()}
            compose.onNodeWithText(source.name).assertIsDisplayed()
        }else{
            until{!phone.busy&&phone.error=="单个文件最多 $limit MB"}
            readableError("单个文件最多 $limit MB")
        }
    }

    @Test fun adminLimitsPropagateToPairedPhoneAndRealFileReceiver(){
        for(body in listOf(JSONObject(),JSONObject().put("maxFileMB",raisedLimit).put("revision",0))){
            try{
                api.post("/api/admin/upload-settings",body,profile.getString("accountToken"))
                fail("普通账号不应有上传上限管理权限")
            }catch(e:AccountException){assertEquals(403,e.status)}
        }
        changeLimit(50,raisedLimit,1)
        compose.runOnUiThread{phone.openThread(phone.threads.single{it.optString("id")==thread})}
        until{!phone.loadingThread&&phone.snapshot?.optJSONObject("thread")?.optString("id")==thread}
        chooseFile(raisedLimit,capture=true)
        val send=compose.onNodeWithContentDescription("发送")
        send.assertIsDisplayed().assertIsEnabled().performClick()
        until(if(fileMB>=201)600_000L else 180_000L){!phone.busy&&!phone.loadingThread&&phone.pendingOperation==null&&phone.filesFor(thread).isEmpty()&&
            phone.snapshot?.optJSONArray("messages").objects().count{it.optString("text")==receipt}==1}
        assertNull(phone.error)
        compose.waitForIdle()
        Espresso.onView(withText(receipt)).check(matches(isDisplayed()))

        chooseFile(raisedLimit)
        val draft="保留这条草稿"
        compose.onNodeWithContentDescription("聊天输入框").performTextInput(draft)
        Espresso.closeSoftKeyboard()
        val oldFile=compose.runOnUiThread{phone.filesFor(thread).single()}
        changeLimit(raisedLimit,1,2)
        compose.onNodeWithText("超过 1 MB 上限，请移除此文件").assertIsDisplayed()
        send.assertIsEnabled().performClick()
        until{!phone.busy&&phone.error?.contains("草稿已保留")==true}
        readableError("单个文件最多 1 MB，请移除超限文件后重试。草稿已保留。")
        shot("聊天附件-超限保留草稿")
        chooseFile(1)
        compose.onNodeWithContentDescription("聊天输入框").assertTextContains(draft)
        assertEquals(oldFile.id,phone.filesFor(thread).single().id)
        assertTrue(File(oldFile.path).length()==source.length())
        assertNull(phone.pendingOperation)
        compose.onNodeWithContentDescription("移除文件 ${source.name}").assertIsEnabled().performClick()
        until{phone.filesFor(thread).isEmpty()}
        compose.onNodeWithText(source.name).assertDoesNotExist()
        changeLimit(1,50,3)
        assertEquals(draft,phone.draft)
        assertEquals(1,phone.snapshot?.optJSONArray("messages").objects().count{it.optString("text")==receipt})
    }
}
