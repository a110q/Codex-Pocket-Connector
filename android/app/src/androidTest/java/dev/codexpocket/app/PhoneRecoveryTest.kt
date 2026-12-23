package dev.codexpocket.app

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.*

// Run on a disposable emulator with the project account UI fixture, via adb reverse.
class PhoneRecoveryTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var model:AccountModel
    private fun awaitIdle()=compose.waitUntil(15000){!model.busy}
    private fun click(label:String)=compose.onNodeWithText(label).performScrollTo().performClick()
    private fun capture(name:String,node:SemanticsNodeInteraction){
        if(InstrumentationRegistry.getArguments().getString("captureRecovery")!="true")return
        val image=node.captureToImage().asAndroidBitmap()
        context.openFileOutput("recovery-$name.png",android.content.Context.MODE_PRIVATE).use{
            check(image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it))
        }
    }
    @After fun stop(){if(::model.isInitialized)compose.runOnUiThread{model.close()}}

    @Test fun recoverAfterLosingInstallationAndApproveFromAdminInbox(){
        val args=InstrumentationRegistry.getArguments()
        val relay=requireNotNull(args.getString("accountRelay"))
        require(android.net.Uri.parse(relay).host in listOf("localhost","127.0.0.1"))
        val api=AccountApi(JSONObject().put("relay",relay).put("pin",args.getString("accountPin")))
        val name="recover_${System.currentTimeMillis()}"
        val pass=Encoding.secret()
        val adminPassword="Local-ui-test-password-060"
        fun credentials(user:String,password:String,device:String,client:String="android")=JSONObject().put("username",user)
            .put("password",password).put("deviceId",device).put("client",client).put("deviceName","原安装")
        val admin=api.post("/api/account/login",credentials("owner",adminPassword,Encoding.secret(),"desktop")).getString("token")
        api.post("/api/admin/users/create",JSONObject().put("username",name).put("password",pass).put("days",7),admin)
        val original=credentials(name,pass,Encoding.secret())
        val oldSession=api.post("/api/account/login",original).getString("token")
        api.post("/api/account/logout",token=oldSession)
        compose.runOnUiThread{
            model=AccountModel(context,api)
            if(model.loggedIn)model.logout()
        }
        compose.setContent { PocketTheme("light"){Surface(Modifier.fillMaxSize()){
            if(model.isAdmin)AdminScreen(model) else AccountGate(model)
        }} }
        fun enter(){
            compose.onNodeWithText("登录账号").performTextReplacement(name)
            compose.onNodeWithText("密码").performTextReplacement(pass)
            click("登录");awaitIdle()
        }
        enter()
        val options=compose.onNodeWithTag("phone-recovery").performScrollTo().assertIsDisplayed()
        capture("options",options)
        compose.onNodeWithText("用已验证的电脑确认").assertDoesNotExist()
        click("申请管理员审批");awaitIdle()
        val request=model.phoneRecovery!!.getJSONObject("request")
        val code=request.getString("code")
        compose.onNodeWithText("等待管理员审批").assertExists()
        click("确认后登录");awaitIdle()
        Assert.assertEquals(request.getString("id"),model.phoneRecovery!!.getJSONObject("request").getString("id"))
        compose.runOnUiThread{model.login("owner",adminPassword)};awaitIdle()
        Assert.assertTrue(model.isAdmin)
        val review=hasTestTag("review-${request.getString("id")}")
        compose.onNodeWithTag("admin-list").performScrollToNode(review)
        compose.onNode(review).performClick()
        compose.onNodeWithText("确认换绑").assertIsNotEnabled()
        capture("review",compose.onNode(isDialog()))
        val input=compose.onNodeWithTag("recovery-code")
        input.performTextReplacement(if(code=="000000")"111111" else "000000")
        compose.onNodeWithText("确认换绑").performClick();awaitIdle()
        compose.onNodeWithText("核对码不正确",substring=true).assertExists()
        input.performTextReplacement(code)
        compose.onNodeWithText("核对码不正确",substring=true).assertDoesNotExist()
        compose.onNodeWithText("确认换绑").performClick();awaitIdle()
        Assert.assertTrue(model.recoveryInbox.none{it.getString("id")==request.getString("id")})
        compose.runOnUiThread{model.logout()};awaitIdle()
        enter();Assert.assertTrue(model.canUse);Assert.assertEquals(name,model.user?.getString("username"))
        try{api.post("/api/account/login",original);Assert.fail("Original installation must no longer be authorized")}
        catch(e:AccountException){Assert.assertEquals(409,e.status)}
        compose.runOnUiThread{model.logout()}
        val reopened=compose.runOnUiThread{AccountModel(context,api)}
        try {
            Assert.assertFalse(reopened.loggedIn)
            compose.runOnUiThread{reopened.login(name,pass)}
            compose.waitUntil(15000){!reopened.busy}
            Assert.assertTrue(reopened.canUse)
        } finally {compose.runOnUiThread{reopened.close()}}
    }
}
