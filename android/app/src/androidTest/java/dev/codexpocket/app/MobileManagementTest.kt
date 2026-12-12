package dev.codexpocket.app

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.test.platform.app.InstrumentationRegistry
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import org.json.JSONObject
import org.junit.*
import java.io.File

/** Uses a real isolated Node relay, the installed Android image decoder and real content URIs. */
class MobileManagementTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()
    private val instrument get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrument.targetContext
    private lateinit var api:AccountApi
    private lateinit var account:AccountModel
    private lateinit var store:SecureStore
    private lateinit var backup:JSONObject
    private lateinit var token:String
    private var contacts:ContactsModel?=null
    private var originalContacts:JSONObject?=null
    private val created=mutableListOf<Pair<String,String>>()
    private val images=mutableListOf<Uri>()
    private var dark by mutableStateOf(false)
    private var large by mutableStateOf(false)
    private var selected:Uri?=null
    private var holdPicker=false
    private var pendingPickerCode:Int?=null
    private val picker=object:ActivityResultRegistryOwner {
        override val activityResultRegistry=object:ActivityResultRegistry(){
            override fun <I,O> onLaunch(requestCode:Int,contract:ActivityResultContract<I,O>,input:I,options:ActivityOptionsCompat?){
                if(holdPicker){pendingPickerCode=requestCode;return}
                // Return the OS picker result at its public boundary; image reading and saving stay real.
                dispatchResult(requestCode,if(selected==null)Activity.RESULT_CANCELED else Activity.RESULT_OK,Intent().setData(selected))
            }
        }
    }
    @Before fun setup(){
        val args=InstrumentationRegistry.getArguments()
        requireNotNull(args.getString("accountRelay")){"Start account-ui-server and pass accountRelay"}
        api=AccountApi(JSONObject().put("relay",args.getString("accountRelay")).put("pin",args.getString("accountPin")))
        store=SecureStore(context,"pocket-account${AccountApi.suffix(context,api.defaults)}.enc");backup=store.load()
        store.save(JSONObject().put("deviceId",args.getString("accountDevice")))
        token=api.post("/api/account/login",JSONObject().put("username","owner").put("password","Local-ui-test-password-060").put("client","desktop").put("deviceId",Encoding.secret())).getString("token")
        compose.runOnUiThread{account=AccountModel(context,api);account.login("owner","Local-ui-test-password-060")}
        until{account.isAdmin&&!account.busy}
    }
    @After fun cleanup(){
        compose.runOnUiThread{contacts?.close();account.close()}
        originalContacts?.let{api.post("/api/admin/contacts",it,token);Assert.assertEquals(it.optString("groupQr"),api.post("/api/account/contacts").getJSONObject("contacts").optString("groupQr"))}
        created.forEach{(id,name)->api.post("/api/admin/users/delete",JSONObject().put("userId",id).put("confirmUsername",name),token)}
        val remaining=api.post("/api/admin/users",JSONObject().put("limit",100),token).getJSONArray("users").objects().map{it.getString("id")}
        Assert.assertTrue(created.none{it.first in remaining})
        images.forEach{uri->Assert.assertEquals(1,context.contentResolver.delete(uri,null,null))}
        store.save(backup)
        SecureStore(context,"pocket-contacts${AccountApi.suffix(context,api.defaults)}.enc").save(JSONObject())
    }
    private fun until(check:()->Boolean){compose.waitUntil(20000){var done=false;compose.runOnUiThread{done=check()};done}}
    private fun show(adminContacts:Boolean=false,settings:Boolean=false){
        if(adminContacts){originalContacts=api.post("/api/account/contacts").getJSONObject("contacts");compose.runOnUiThread{contacts=ContactsModel(context,account)}}
        compose.setContent{
            val density=LocalDensity.current
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker,LocalDensity provides Density(density.density,if(large)1.4f else 1f)){
                PocketTheme(if(dark)"dark"else"light"){
                    Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background){Box(Modifier.fillMaxSize(),contentAlignment=androidx.compose.ui.Alignment.Center){Box(Modifier.width(if(large)320.dp else 420.dp).fillMaxHeight()){
                        if(settings)Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())){AccountSettings(account,{},{})}
                        else if(adminContacts)ContactScreen(contacts!!,true){}else AdminScreen(account,"all")
                    }}}
                }
            }
        }
        if(adminContacts)until{contacts!!.editable&&!contacts!!.busy}
    }
    private fun image(size:Int,text:String):Uri {
        val matrix=MultiFormatWriter().encode(text,BarcodeFormat.QR_CODE,size,size)
        val bitmap=Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888)
        val pixels=IntArray(size*size){i->if(matrix[i%size,i/size])android.graphics.Color.BLACK else android.graphics.Color.WHITE}
        bitmap.setPixels(pixels,0,size,0,0,size,size)
        val uri=context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,ContentValues().apply{
            put(MediaStore.Images.Media.DISPLAY_NAME,"pocket-regression-$size-${System.nanoTime()}.png")
            put(MediaStore.Images.Media.MIME_TYPE,"image/png");put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/PocketTests");put(MediaStore.Images.Media.IS_PENDING,1)
        })!!
        images.add(uri)
        context.contentResolver.openOutputStream(uri)!!.use{Assert.assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))};bitmap.recycle()
        context.contentResolver.update(uri,ContentValues().apply{put(MediaStore.Images.Media.IS_PENDING,0)},null,null)
        return uri
    }
    private fun decode(value:String):String {
        val bitmap=contactBitmap(value)!!
        try{val pixels=IntArray(bitmap.width*bitmap.height);bitmap.getPixels(pixels,0,bitmap.width,0,0,bitmap.width,bitmap.height)
            return MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(bitmap.width,bitmap.height,pixels)))).text
        }finally{bitmap.recycle()}
    }
    private fun shot(name:String){compose.waitForIdle();File(compose.activity.getExternalFilesDir(null),"mobile-$name.png").outputStream().use{instrument.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG,100,it)}}
    @Test fun openingImagePickerKeepsTheContactDraftAcrossAccountReverification(){
        originalContacts=api.post("/api/account/contacts").getJSONObject("contacts")
        show(settings=true)
        compose.onNodeWithText("联系方式管理").performScrollTo().performClick()
        compose.waitUntil(15000){compose.onAllNodesWithTag("replace-groupQr").fetchSemanticsNodes().isNotEmpty()}
        selected=image(960,"pocket-test-picker-resume");holdPicker=true
        compose.onNodeWithTag("replace-groupQr").performScrollTo().performClick()
        Assert.assertNotNull(pendingPickerCode)
        // MainActivity revokes its in-memory grant in onStop while the system picker is open.
        compose.runOnUiThread{account.stop()};compose.waitForIdle()
        compose.onNodeWithTag("contact-screen").assertIsDisplayed()
        compose.runOnUiThread{picker.activityResultRegistry.dispatchResult(pendingPickerCode!!,Activity.RESULT_OK,Intent().setData(selected))}
        compose.waitUntil(15000){compose.onAllNodesWithTag("contact-unsaved").fetchSemanticsNodes().isNotEmpty()}
        compose.runOnUiThread{account.refresh()};until{account.isAdmin&&!account.busy}
        compose.onNodeWithText("保存联系方式").performClick()
        compose.waitUntil(15000){compose.onAllNodesWithText("联系方式已保存").fetchSemanticsNodes().isNotEmpty()}
        Assert.assertEquals("pocket-test-picker-resume",decode(api.post("/api/account/contacts").getJSONObject("contacts").getString("groupQr")))
    }
    @Test fun changingBothQrImagesSavesToRealRelayAndSurvivesAnotherModel(){
        // Keep all captured content synthetic and local to this isolated service.
        val before=api.post("/api/account/contacts").getJSONObject("contacts")
        originalContacts=before
        val seed=prepareContactImage(context,image(960,"pocket-test-old"))
        api.post("/api/admin/contacts",JSONObject(before.toString()).put("personalQr",seed).put("groupQr",seed).put("groupExpiresOn","2030-12-01"),token)
        show(true);originalContacts=before
        for((key,size) in listOf("personalQr" to 960,"groupQr" to 3600)){
            selected=image(size,"pocket-test-$key")
            compose.onNodeWithTag("replace-$key").performScrollTo().performClick()
            compose.waitUntil(15000){compose.onAllNodesWithTag("contact-unsaved").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("contact-error").assertDoesNotExist()
            compose.onNodeWithText("保存联系方式").assertIsDisplayed().assertIsEnabled().performClick()
            until{contacts!!.message!=null&&!contacts!!.busy}
            val read=api.post("/api/account/contacts").getJSONObject("contacts")
            Assert.assertEquals("pocket-test-$key",decode(read.getString(key)))
            compose.onNodeWithTag("contact-unsaved").assertDoesNotExist()
        }
        shot("contacts-saved-light");compose.runOnUiThread{dark=true;large=true};shot("contacts-large-dark")
        compose.onNodeWithText("保存联系方式").assertIsDisplayed().assertIsEnabled()
        val other=ContactsModel(context,api=api)
        try{compose.runOnUiThread{other.refresh()};until{!other.busy&&other.editable};Assert.assertEquals("pocket-test-groupQr",decode(other.contacts.getString("groupQr")))}finally{other.close()}
        val cached=ContactsModel(context,api=api)
        try{Assert.assertEquals("pocket-test-personalQr",decode(cached.contacts.getString("personalQr")))}finally{cached.close()}
    }
    @Test fun canceledAndInvalidSelectionsKeepTheSavedQrAndCanBeRetried(){
        show(true)
        val previous=api.post("/api/account/contacts").getJSONObject("contacts").getString("groupQr")
        selected=null
        compose.onNodeWithTag("replace-groupQr").performScrollTo().performClick()
        compose.onNodeWithTag("contact-unsaved").assertDoesNotExist()
        val invalid=File(context.cacheDir,"invalid-contact-image.txt");invalid.writeText("This is not an image")
        try{
            selected=Uri.fromFile(invalid)
            compose.onNodeWithTag("replace-groupQr").performClick()
            compose.waitUntil(15000){compose.onAllNodesWithTag("contact-error").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("contact-error").assertTextEquals("请选择有效的二维码图片")
            compose.onNodeWithTag("contact-unsaved").assertDoesNotExist()
            Assert.assertEquals(previous,api.post("/api/account/contacts").getJSONObject("contacts").getString("groupQr"))
            selected=image(960,"pocket-test-retry")
            compose.onNodeWithTag("replace-groupQr").performScrollTo().performClick()
            compose.waitUntil(15000){compose.onAllNodesWithTag("contact-unsaved").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("contact-error").assertDoesNotExist()
        }finally{invalid.delete()}
    }
    @Test fun searchAndStatusFiltersFindRealAccountsAndKeepManagementReachable(){
        fun user(name:String,label:String):JSONObject {
            val result=api.post("/api/admin/users/create",JSONObject().put("username",name).put("password","Local-ui-test-password-060").put("displayName",label).put("days",7),token).getJSONObject("user")
            created.add(result.getString("id") to name);return result
        }
        val prefix="ui_${System.currentTimeMillis()}"
        val active=user("${prefix}_active","研发团队 · 一个很长的用户称呼用来检查手机窄屏的换行与管理操作")
        val disabled=user("${prefix}_disabled","售后同事")
        api.post("/api/admin/users/decision",JSONObject().put("userId",disabled.getString("id")).put("action","disable"),token)
        compose.runOnUiThread{account.refresh()};until{!account.busy}
        show()
        compose.onNodeWithTag("admin-search").performTextReplacement("  ${prefix.uppercase()}_ACTIVE  ")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("account-card-${active.getString("id")}").assertIsDisplayed()
        compose.onNodeWithTag("account-card-${disabled.getString("id")}").assertDoesNotExist()
        shot("users-search-light")
        compose.onNodeWithTag("admin-search").performTextReplacement("售后")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("admin-state-menu").performClick()
        compose.onNodeWithTag("admin-state-disabled").performClick()
        compose.onNodeWithTag("account-card-${disabled.getString("id")}").assertIsDisplayed()
        compose.onNodeWithTag("admin-search").performTextReplacement("no-matching-user")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithText("没有找到匹配的账号").assertIsDisplayed();shot("users-empty")
        compose.onNodeWithTag("admin-search").performTextReplacement(prefix)
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("admin-state-menu").performClick()
        compose.onNodeWithTag("admin-state-all").performClick()
        compose.runOnUiThread{dark=true;large=true}
        compose.onNodeWithTag("admin-list").performScrollToNode(hasTestTag("manage-account-${active.getString("id")}"))
        compose.onNodeWithTag("manage-account-${active.getString("id")}").performClick()
        compose.onNodeWithTag("admin-list").performScrollToNode(hasText(active.getString("displayName")))
        val nameLayouts=mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        compose.onNodeWithText(active.getString("displayName")).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult){it(nameLayouts)}
        Assert.assertTrue(nameLayouts.isNotEmpty())
        Assert.assertFalse(nameLayouts.first().hasVisualOverflow)
        shot("users-large-name-dark")
        compose.onNodeWithTag("admin-list").performScrollToNode(hasTestTag("delete-account-${active.getString("id")}"))
        compose.onNodeWithTag("delete-account-${active.getString("id")}").assertIsDisplayed().assertIsEnabled();shot("users-large-dark")
    }
}
