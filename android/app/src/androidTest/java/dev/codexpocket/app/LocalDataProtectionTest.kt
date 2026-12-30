package dev.codexpocket.app

import android.content.Intent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.*
import java.io.File

class LocalDataProtectionTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    private val names=listOf("pocket-lan-state.enc","pocket-service.enc","pocket-state.enc","pocket-account.enc")
    private val originals=mutableMapOf<String,JSONObject>()
    private val prefs get()=context.getSharedPreferences("connection-mode",0)
    private var previousLan=false
    @Before fun setup(){
        previousLan=prefs.getBoolean("lan",false)
        prefs.edit().putBoolean("lan",false).commit()
        names.forEach { name ->
            val store=SecureStore(context,name)
            originals[name]=store.load()
            store.save(when(name){
                "pocket-account.enc" -> JSONObject().put("deviceId",Encoding.secret()).put("lastUsername","sample_phone").put("needsLogin",true)
                "pocket-state.enc" -> JSONObject().put("drafts",JSONObject().put("5:local:review","未发送的内容"))
                else -> JSONObject()
            })
        }
    }
    @After fun restore(){
        originals.forEach{(name,data)->SecureStore(context,name).save(data)}
        prefs.edit().putBoolean("lan",previousLan).commit()
    }
    private fun launch()=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    private fun bytes()=names.associateWith{File(context.filesDir,it).readBytes()}
    private fun unchanged(original:Map<String,ByteArray>){
        val after=bytes()
        for(name in names)Assert.assertTrue("Unexpected write to $name",original.getValue(name).contentEquals(after.getValue(name)))
    }
    @Test fun unreadableAccountProtectsEveryStoreUntilSuccessfulRetry(){
        val path=File(context.filesDir,"pocket-account.enc")
        val valid=path.readBytes()
        path.writeBytes(valid.copyOf(valid.size-1))
        val failed=bytes()
        launch().use { scenario ->
            compose.onNodeWithText("暂时无法读取本机数据").assertIsDisplayed()
            compose.onNodeWithText("登录账号").assertDoesNotExist()
            scenario.moveToState(Lifecycle.State.CREATED)
            unchanged(failed)
            scenario.moveToState(Lifecycle.State.RESUMED)
            compose.onNodeWithText("重新读取").performClick()
            compose.waitForIdle()
            compose.onNodeWithText("暂时无法读取本机数据").assertIsDisplayed()
            unchanged(failed)
            path.writeBytes(valid)
            compose.onNodeWithText("重新读取").performClick()
            compose.waitUntil(10000){compose.onAllNodesWithText("sample_phone").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText("sample_phone").assertIsDisplayed()
            compose.onNodeWithText("登录已失效",substring=true).assertIsDisplayed()
            compose.onNodeWithText("密码").assertTextEquals("密码","")
        }
        Assert.assertTrue(path.readBytes().contentEquals(valid))
        Assert.assertEquals("未发送的内容",SecureStore(context).load().getJSONObject("drafts").getString("5:local:review"))
    }
    @Test fun unreadableWorkspaceOrServiceNeverSwitchesToAnEmptyOne(){
        for(name in names.dropLast(1)){
            val path=File(context.filesDir,name)
            val valid=path.readBytes()
            try {
                path.writeBytes(byteArrayOf(1,2,3))
                val failed=bytes()
                launch().use {
                    compose.onNodeWithText("暂时无法读取本机数据").assertIsDisplayed()
                    compose.onNodeWithText("选择连接方式").assertDoesNotExist()
                }
                unchanged(failed)
            } finally { path.writeBytes(valid) }
        }
    }
    @Test fun legacyAtomicBackupIsReadAsExistingState(){
        val name="restore-${System.nanoTime()}.enc"
        val store=SecureStore(context,name)
        Assert.assertEquals(0,store.load().length())
        store.save(JSONObject().put("draft","恢复内容"))
        Assert.assertTrue(File(context.filesDir,name).renameTo(File(context.filesDir,"$name.bak")))
        Assert.assertEquals("恢复内容",store.load().getString("draft"))
    }
}
