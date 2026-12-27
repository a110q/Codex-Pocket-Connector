package dev.codexpocket.app

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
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
    private val narrow = mutableStateOf(false)
    private val failing=AtomicBoolean(false)
    private val legacy=AtomicBoolean(false)
    private val recovery=AtomicBoolean(false)
    private val deletedFailing=AtomicBoolean(false)
    private val resetUnavailable=AtomicBoolean(true)
    private val resetReceived=AtomicBoolean(false)
    private val managementWrites=CopyOnWriteArrayList<String>()
    private val offsets=CopyOnWriteArrayList<Int>()
    private val deletedOffsets=CopyOnWriteArrayList<Int>()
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
                    if (offset == 0) users.getJSONObject(0).put("phoneBound", true).put("phone", "测试手机")
                    JSONObject().put("users",users).apply{if(recovery.get())put("accountRecovery","recycle-v1");if(!legacy.get())put("nextOffset",if(offset+count<503)offset+count else JSONObject.NULL)}
                }
                "/api/admin/users/create", "/api/admin/devices/remove" -> {
                    managementWrites.add(request.path.orEmpty())
                    JSONObject()
                }
                "/api/admin/users/deleted"->{
                    if(deletedFailing.get())return MockResponse().setResponseCode(503).setBody("{\"error\":\"已删除账号暂时无法读取，请刷新重试\"}")
                    val offset=JSONObject(request.body.readUtf8()).optInt("offset");deletedOffsets.add(offset)
                    val count=minOf(100,503-offset);val users=JSONArray()
                    repeat(count){n->val i=offset+n;users.put(JSONObject().put("id","deleted-$i").put("userId","old-$i").put("username","deleted_$i").put("displayName","已删除用户 $i").put("deletedAt",System.currentTimeMillis()).put("recoveryMode","complete").put("accessState","active"))}
                    JSONObject().put("users",users).put("nextOffset",if(offset+count<503)offset+count else JSONObject.NULL).put("accountRecovery","recycle-v1")
                }
                "/api/admin/password/reset"->{
                    if(resetUnavailable.get())return MockResponse().setResponseCode(503).setBody("{\"error\":\"暂时无法重置，请重试\"}")
                    val body=JSONObject(request.body.readUtf8())
                    resetReceived.set(body.optString("userId")=="user-502"&&body.optString("password").length>=10)
                    JSONObject().put("ok",resetReceived.get())
                }
                "/api/admin/users/restore"->return MockResponse().setResponseCode(500).setBody("{\"error\":\"Internal server error\"}")
                else->JSONObject()
            };return MockResponse().setBody(result.toString())
        }}
        val api=AccountApi(JSONObject().put("relay",server.url("/").toString()).put("pin",pin))
        compose.runOnUiThread{account=AccountModel(context,api);account.login("owner","admin-ui-test-password")}
        until{account.isAdmin&&!account.busy}
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides if (narrow.value) Density(density.density, 1.5f) else density) {
                PocketTheme(if (narrow.value) "dark" else "light") {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Box { Box(if (narrow.value) Modifier.width(320.dp) else Modifier.fillMaxSize()) { AdminScreen(account,"all") } }
                    }
                }
            }
        }
    }
    @After fun cleanup(){
        try{if(::account.isInitialized){compose.runOnUiThread{account.close()};SecureStore(context,"pocket-account${AccountApi.suffix(context,account.api.defaults)}.enc").save(JSONObject())}}
        finally{if(::server.isInitialized)server.shutdown()}
    }
    private fun until(check:()->Boolean){compose.waitUntil(20000){var done=false;compose.runOnUiThread{done=check()};done}}
    private fun shot(name:String){
        compose.waitForIdle()
        val instrument=InstrumentationRegistry.getInstrumentation()
        instrument.waitForIdleSync();android.os.SystemClock.sleep(400);instrument.waitForIdleSync()
        File(compose.activity.getExternalFilesDir(null),"mobile-$name.png").outputStream().use{instrument.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG,100,it)}
    }
    @Test fun allFiveSectionsFitAndCanBeSelectedWithoutHorizontalScrolling() {
        val tabs = listOf("pending" to "待审批", "security" to "安全提醒", "events" to "操作记录",
            "deleted" to "已删除", "all" to "全部账号")
        for (compact in listOf(false, true)) {
            compose.runOnUiThread { narrow.value = compact }
            for ((id, label) in tabs) {
                val layouts = mutableListOf<TextLayoutResult>()
                compose.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                val layout = layouts.single()
                val details = "$label compact=$compact text=${layout.size} " +
                    "paragraph=${layout.multiParagraph.width}x${layout.multiParagraph.height} " +
                    "x=${layout.getLineLeft(0)}..${layout.getLineRight(0)} " +
                    "y=${layout.getLineTop(0)}..${layout.getLineBottom(0)} " +
                    "widthOverflow=${layout.didOverflowWidth} heightOverflow=${layout.didOverflowHeight}"
                Assert.assertFalse(details, layout.hasVisualOverflow)
                Assert.assertEquals(details, 1, layout.lineCount)
                Assert.assertFalse(details, layout.isLineEllipsized(0))
                Assert.assertEquals(details, label.length, layout.getLineEnd(0, visibleEnd = true))
                compose.onNodeWithTag("admin-tab-$id").assertIsDisplayed().performClick().assertIsSelected()
                if (id == "deleted") until { !account.busy && account.deletedError != null }
                val hints = mutableListOf<TextLayoutResult>()
                compose.onNodeWithTag("admin-search-hint", useUnmergedTree = true).assertIsDisplayed()
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(hints) }
                Assert.assertEquals("$label 搜索提示换行", 1, hints.single().lineCount)
                Assert.assertFalse("$label 搜索提示溢出", hints.single().hasVisualOverflow)
            }
            compose.onNodeWithText("新建账号").assertIsDisplayed().assertIsEnabled()
            shot(if (compact) "admin-narrow-dark" else "admin-overview")
        }
    }
    @Test fun cancelCreateAndDirectPhoneRemovalWithoutChangingTheAccount() {
        compose.onNodeWithText("新建账号").assertIsDisplayed().performClick()
        compose.onNodeWithText("创建并批准").assertIsNotEnabled()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("创建用户账号").assertDoesNotExist()
        compose.onNodeWithTag("admin-search").performTextInput("测试手机")
        compose.onNodeWithTag("admin-search").performImeAction()
        compose.onNodeWithText("1 个账号").assertIsDisplayed()
        compose.onNodeWithTag("remove-phone-user-0").assertIsDisplayed().performClick()
        compose.onNodeWithText("移除绑定手机").assertIsDisplayed()
        compose.onNodeWithText("手机：测试手机").assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithTag("phone-name-user-0").assertTextEquals("测试手机")
        compose.onNodeWithContentDescription("清空搜索", useUnmergedTree = true).performClick()
        compose.onNodeWithText("503 个账号").assertIsDisplayed()
        Assert.assertTrue(managementWrites.isEmpty())
    }
    @Test fun statusFilterPreservesSearchAndUpdatesResults(){
        compose.onNodeWithTag("admin-search").performTextInput("user_502")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithText("1 个账号").assertIsDisplayed()
        compose.onNodeWithTag("admin-state-menu").performClick()
        compose.onNodeWithTag("admin-state-disabled").performClick()
        compose.onNodeWithText("0 个账号").assertIsDisplayed()
        compose.onNodeWithText("没有找到匹配的账号").assertIsDisplayed()
        compose.onNodeWithTag("admin-state-menu").performClick()
        compose.onNodeWithTag("admin-state-all").performClick()
        compose.onNodeWithText("1 个账号").assertIsDisplayed()
        compose.onNodeWithText("较早注册的用户").assertIsDisplayed()
    }
    @Test fun passwordResetStaysOpenUntilServerAcceptsAndReloadsUsers(){
        compose.onNodeWithTag("admin-search").performTextInput("user_502")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("manage-account-user-502").performClick()
        compose.onNodeWithTag("admin-list").performScrollToNode(hasText("重置密码"))
        compose.onNodeWithText("重置密码").performClick()
        val next=Encoding.secret().take(16)
        compose.onNodeWithTag("password-new").performTextInput(next)
        compose.onNodeWithText("保存").assertIsNotEnabled()
        compose.onNodeWithTag("password-confirm").performTextInput(next)
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithText("保存").performClick()
        until{!account.busy&&account.error!=null}
        compose.onNodeWithTag("password-error").performScrollTo().assertIsDisplayed()
        Assert.assertFalse(resetReceived.get())
        resetUnavailable.set(false);offsets.clear()
        compose.onNodeWithText("保存").assertIsEnabled().performClick()
        until{resetReceived.get()&&!account.busy&&account.usersVerified}
        compose.onNodeWithTag("password-new").assertDoesNotExist()
        Assert.assertNull(account.error)
        Assert.assertEquals(listOf(0,100,200,300,400,500),offsets.toList())
    }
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
    @Test fun legacyRelayExplainsRecoverySupportWithoutBreakingExistingAccountManagement(){
        compose.onNodeWithText("已删除",substring=false).assertIsDisplayed().performClick()
        until{!account.busy&&account.deletedError!=null}
        compose.onNodeWithTag("deleted-users-error").assertTextEquals("当前中继尚不支持恢复账号，请先更新中继服务。")
        Assert.assertTrue(deletedOffsets.isEmpty());Assert.assertTrue(account.usersVerified)
        compose.onNodeWithText("全部账号",substring=false).assertIsDisplayed().performClick()
        compose.onNodeWithText("新建账号",substring=false).assertIsEnabled()
    }
    @Test fun deletedPaginationAndReadOrWriteFailuresNeverPretendRecoverySucceeded(){
        recovery.set(true);compose.runOnUiThread{account.refresh()};until{!account.busy&&account.recoverySupported}
        compose.onNodeWithText("已删除",substring=false).assertIsDisplayed().performClick();until{!account.busy&&account.deletedUsersVerified}
        Assert.assertEquals(503,account.deletedUsers.size);Assert.assertEquals(listOf(0,100,200,300,400,500),deletedOffsets.toList())
        compose.onNodeWithTag("admin-search").performTextInput("deleted_502");androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("admin-list").performScrollToNode(hasTestTag("restore-account-deleted-502"))
        compose.onNodeWithTag("restore-account-deleted-502").assertIsEnabled()
        deletedFailing.set(true);compose.onNodeWithText("刷新",substring=false).performClick();until{!account.busy&&account.deletedError!=null}
        Assert.assertEquals(503,account.deletedUsers.size);Assert.assertTrue(account.usersVerified)
        compose.onNodeWithTag("admin-list").performScrollToNode(hasTestTag("deleted-users-error"));compose.onNodeWithTag("deleted-users-error").assertIsDisplayed();shot("deleted-refresh-error")
        compose.onNodeWithTag("admin-list").performScrollToNode(hasTestTag("restore-account-deleted-502"));compose.onNodeWithTag("restore-account-deleted-502").assertIsNotEnabled()
        deletedFailing.set(false);compose.onNodeWithText("刷新",substring=false).performClick();until{!account.busy&&account.deletedUsersVerified}
        compose.onNodeWithTag("admin-list").performScrollToNode(hasTestTag("restore-account-deleted-502"));compose.onNodeWithTag("restore-account-deleted-502").performClick()
        compose.onNodeWithTag("confirm-restore-account").performClick();until{!account.busy&&account.error!=null}
        Assert.assertEquals(503,account.deletedUsers.size);Assert.assertNull(account.notice)
        compose.onNodeWithTag("restore-error").assertTextEquals("服务暂时无法完成操作，请稍后重试")
        compose.onNodeWithTag("confirm-restore-account").assertIsEnabled();shot("restore-write-error")
    }
}
