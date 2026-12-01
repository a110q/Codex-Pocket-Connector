package dev.codexpocket.app

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.*
import java.io.File

// Native Compose controls call the actual isolated relay and SQLite database.
class AccountRecoveryTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()
    private val instrument get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrument.targetContext
    private lateinit var api:AccountApi
    private lateinit var account:AccountModel
    private lateinit var backup:JSONObject
    private lateinit var token:String
    private var theme by mutableStateOf("light")
    private val password="Local-ui-test-password-060"
    @Before fun setup(){
        val args=InstrumentationRegistry.getArguments()
        Assert.assertNotNull("Start account-recovery-ui-server.mjs",args.getString("accountRelay"))
        api=AccountApi(JSONObject().put("relay",args.getString("accountRelay")).put("pin",args.getString("accountPin")))
        val store=SecureStore(context,"pocket-account${AccountApi.suffix(context,api.defaults)}.enc");backup=store.load();store.save(JSONObject().put("deviceId",args.getString("accountDevice")))
        token=api.post("/api/account/login",JSONObject().put("username","owner").put("password",password).put("client","desktop").put("deviceId",Encoding.secret())).getString("token")
        compose.runOnUiThread{account=AccountModel(context,api);account.login("owner",password)}
        until{!account.busy}
        Assert.assertTrue(account.error?:"Expected an active administrator",account.isAdmin)
        compose.setContent{PocketTheme(theme){Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background){AdminScreen(account,"all")}}}
    }
    @After fun cleanup(){
        try{if(::account.isInitialized)compose.runOnUiThread{account.close()}}
        finally{if(::backup.isInitialized)SecureStore(context,"pocket-account${AccountApi.suffix(context,api.defaults)}.enc").save(backup)}
    }
    private fun until(check:()->Boolean){compose.waitUntil(20000){var done=false;compose.runOnUiThread{done=check()};done}}
    private fun shot(name:String){
        compose.waitForIdle();instrument.waitForIdleSync()
        // Window/dialog transitions finish outside the Compose test clock.
        android.os.SystemClock.sleep(400)
        instrument.waitForIdleSync()
        File(context.getExternalFilesDir(null),"recovery-$name.png").outputStream().use{instrument.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG,100,it)}
    }
    private fun create(prefix:String):JSONObject=api.post("/api/admin/users/create",JSONObject().put("username","${prefix}_${System.currentTimeMillis()}").put("password",password).put("displayName","账号恢复与设备管理测试用户").put("days",7),token).getJSONObject("user")
    private fun refresh(){compose.runOnUiThread{account.refresh()};until{!account.busy&&account.usersVerified}}
    private fun search(value:String){compose.onNodeWithTag("admin-search").performTextClearance();compose.onNodeWithTag("admin-search").performTextInput(value);androidx.test.espresso.Espresso.closeSoftKeyboard()}
    private fun deletedTab(){compose.onNodeWithText("已删除",substring=false).performScrollTo().performClick();until{!account.busy&&account.deletedUsersVerified}}
    @Test fun unnamedBoundPhoneIsVisibleWithoutExpandingAndCanBeRemovedAndReplaced(){
        val user=create("phone");val id=user.getString("id");val username=user.getString("username")
        val old=api.post("/api/account/login",JSONObject().put("username",username).put("password",password).put("client","android").put("deviceId",Encoding.secret()).put("deviceName",""))
        refresh();search(username)
        compose.onNodeWithTag("admin-list").performScrollToNode(hasTestTag("remove-phone-$id"))
        compose.onNodeWithTag("phone-name-$id").assertTextEquals("Android 手机（未提供型号）")
        compose.onNodeWithTag("remove-phone-$id").assertIsDisplayed();shot("phone-visible-light")
        compose.onNodeWithTag("remove-phone-$id").performClick();compose.onNodeWithText("取消",substring=false).performClick()
        Assert.assertTrue(account.users.first{it.getString("id")==id}.getBoolean("phoneBound"))
        compose.onNodeWithTag("remove-phone-$id").performClick();compose.onNodeWithText("确认",substring=false).performClick()
        until{!account.busy&&account.users.first{it.getString("id")==id}.optBoolean("phoneBound")==false}
        compose.onNodeWithTag("phone-name-$id").assertTextEquals("未绑定手机");compose.onNodeWithTag("remove-phone-$id").assertDoesNotExist()
        try{api.post("/api/account/me",token=old.getString("token"));Assert.fail("Old phone login must stay revoked")}catch(e:AccountException){Assert.assertEquals(401,e.status)}
        api.post("/api/account/login",JSONObject().put("username",username).put("password",password).put("client","android").put("deviceId",Encoding.secret()).put("deviceName","这是一部型号名称很长的 Android 手机，用来验证设备名称换行后仍可看见移除按钮"))
        refresh();compose.runOnUiThread{theme="dark"}
        compose.onNodeWithTag("admin-list").performScrollToNode(hasTestTag("remove-phone-$id"))
        compose.onNodeWithTag("remove-phone-$id").assertIsDisplayed();shot("phone-long-dark")
    }
    @Test fun deletedAccountCanBeCancelledThenRestoredThroughTheRealUiAndReadBack(){
        val user=create("restore");val id=user.getString("id");val username=user.getString("username")
        api.post("/api/admin/users/computers",JSONObject().put("userId",id).put("limit",3),token)
        refresh();search(username)
        compose.onNodeWithTag("manage-account-$id").performClick()
        compose.onNodeWithTag("admin-list").performScrollToNode(hasTestTag("delete-account-$id"));compose.onNodeWithTag("delete-account-$id").performClick()
        compose.onNodeWithTag("delete-account-confirmation").performTextInput(username);androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("confirm-delete-account").assertTextEquals("删除账号");compose.onNodeWithTag("confirm-delete-account").performClick()
        until{!account.busy&&account.users.none{it.getString("id")==id}}
        deletedTab();search(username)
        val record=account.deletedUsers.first{it.getString("userId")==id};val recovery=record.getString("id")
        compose.onNodeWithTag("restore-account-$recovery").performScrollTo().performClick();compose.onNodeWithText("取消",substring=false).performClick()
        Assert.assertTrue(api.post("/api/admin/users/deleted",token=token).getJSONArray("users").objects().any{it.optString("userId")==id})
        shot("deleted-list-light")
        compose.onNodeWithTag("restore-account-$recovery").performClick();shot("restore-confirm-light");compose.onNodeWithTag("confirm-restore-account").performClick()
        until{!account.busy&&account.users.any{it.getString("id")==id}&&account.deletedUsers.none{it.getString("userId")==id}}
        compose.onNodeWithText("全部账号",substring=false).performScrollTo().performClick();search(username)
        val restored=api.post("/api/admin/users",token=token).getJSONArray("users").objects().first{it.getString("id")==id}
        Assert.assertEquals(3,restored.getInt("maxComputers"));Assert.assertFalse(restored.getBoolean("phoneBound"));Assert.assertEquals(0,restored.getJSONArray("computers").length())
        compose.onNodeWithTag("phone-name-$id").assertTextEquals("未绑定手机")
        Assert.assertEquals(id,api.post("/api/account/login",JSONObject().put("username",username).put("password",password).put("client","desktop").put("deviceId",Encoding.secret())).getJSONObject("user").getString("id"))
        search("不存在的恢复测试账号");compose.onNodeWithText("没有找到匹配的账号").assertIsDisplayed();shot("search-empty")
    }
    @Test fun historicalDeletionShowsItsLimitsAndRequiresNewCredentials(){
        deletedTab();search("history_restore")
        val record=account.deletedUsers.first{it.getString("username")=="history_restore"};val id=record.getString("id")
        compose.onNodeWithTag("restore-account-$id").performScrollTo().performClick()
        compose.onNodeWithTag("confirm-restore-account").assertIsNotEnabled()
        compose.runOnUiThread{theme="dark"};shot("history-restore-dark")
        val newPassword="Historical-new-password-920"
        compose.onNodeWithTag("restore-password").performTextInput(newPassword)
        compose.onNodeWithTag("restore-days").performTextClearance();compose.onNodeWithTag("restore-days").performTextInput("14");androidx.test.espresso.Espresso.closeSoftKeyboard()
        // A concurrent registration produces a real server-side conflict after the form was opened.
        val conflict=api.post("/api/admin/users/create",JSONObject().put("username","history_restore").put("password",password).put("displayName","隔离测试中的同名账号").put("days",7),token).getJSONObject("user")
        compose.onNodeWithTag("confirm-restore-account").performClick()
        until{!account.busy&&account.error!=null}
        compose.onNodeWithTag("restore-error").assertIsDisplayed()
        compose.onNodeWithTag("restore-days").assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.EditableText,androidx.compose.ui.text.AnnotatedString("14")))
        compose.onNodeWithTag("confirm-restore-account").assertIsEnabled();Assert.assertNull(account.notice)
        shot("history-restore-error-dark")
        api.post("/api/admin/users/delete",JSONObject().put("userId",conflict.getString("id")).put("confirmUsername","history_restore"),token)
        // Retry the unchanged form; successful login and the saved 14-day term verify both inputs survived.
        compose.onNodeWithTag("confirm-restore-account").performClick()
        until{!account.busy&&account.deletedUsers.none{it.getString("id")==id}}
        compose.onNodeWithTag("confirm-restore-account").assertDoesNotExist()
        val login=api.post("/api/account/login",JSONObject().put("username","history_restore").put("password",newPassword).put("client","desktop").put("deviceId",Encoding.secret()))
        Assert.assertEquals(record.getString("userId"),login.getJSONObject("user").getString("id"))
        Assert.assertEquals(5,login.getJSONObject("user").getInt("maxComputers"))
        Assert.assertEquals(14*86400_000L,login.getJSONObject("user").getLong("expiresAt")-login.getJSONObject("user").getLong("updatedAt"))
    }
}
