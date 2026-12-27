package dev.codexpocket.app

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class SettingsLayoutTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()

    private fun verifySettings(lan:Boolean,width:Int,fontScale:Float,appearance:String){
        // This test never starts a connection or saves a pairing.
        val context=compose.activity.applicationContext
        val model=compose.runOnUiThread{
            compose.activity.enableEdgeToEdge()
            PocketModel(context,"settings-layout-empty.enc",requireLan=lan)
        }
        var connectionChooser=false
        var switched=false
        compose.setContent{
            val density=LocalDensity.current.density
            val updates=remember{
                val offline=UpdateConfig("https://127.0.0.1:1/unused","0".repeat(64),"unused",ByteArray(32))
                AppUpdateModel(context,UpdateClient(offline),preferencesName="settings-layout-updates")
            }
            DisposableEffect(updates){onDispose{updates.close()}}
            CompositionLocalProvider(LocalDensity provides Density(density,fontScale),LocalAppUpdateModel provides updates){
                PocketTheme(appearance){
                    Box(Modifier.width(width.dp).fillMaxHeight().testTag("settings-layout-viewport")){
                        PocketApp(model,scan={},incoming=null,dismissIncoming={},
                            onExitLan=if(lan){{switched=true}}else null,
                            onEnterLan=if(lan)null else {{switched=true}},
                            onSwitchService={connectionChooser=true})
                    }
                }
            }
        }
        compose.onNodeWithContentDescription("打开设置").performClick()
        compose.onNodeWithText(if(lan)"当前使用局域网直连"else"当前使用自建中继").assertIsDisplayed()
        compose.onNodeWithText("管理中心").assertDoesNotExist()
        compose.onNodeWithText("用户中心").assertDoesNotExist()
        val screenshot=compose.onNodeWithTag("settings-layout-viewport").captureToImage().asAndroidBitmap()
        File(context.getExternalFilesDir(null),"settings-$appearance-$width.png").outputStream().use{
            assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG,100,it))
        }
        compose.onNodeWithText("选择连接方式").assertHasClickAction().assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle{assertTrue(connectionChooser)}
        val switch=if(lan)"切换到公网远程登录"else"切换到局域网直连"
        compose.onNodeWithText(switch).performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle{assertTrue(switched)}
        compose.onNodeWithText("我的电脑").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("已添加的电脑（0）").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回工作空间").performClick()
        compose.onNodeWithContentDescription("打开设置").performClick()
        val overflows=mutableListOf<String>()
        listOf(switch,"后台任务提醒","跟随系统","移除当前电脑和缓存","检测更新").forEach{label->
            val layouts=mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(label,useUnmergedTree=true).performScrollTo().assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult){action->assertTrue(action(layouts))}
            val layout=layouts.single()
            val lines=(0 until layout.lineCount).joinToString{line->
                "${layout.getLineStart(line)}..${layout.getLineEnd(line,visibleEnd=true)} [${layout.getLineLeft(line)},${layout.getLineRight(line)}]"
            }
            val detail="$label size=${layout.size} text=${layout.multiParagraph.width}x${layout.multiParagraph.height} "+
                "widthOverflow=${layout.didOverflowWidth} heightOverflow=${layout.didOverflowHeight} lines=$lines"
            android.util.Log.i("SettingsLayout",detail)
            if(label==switch)assertTrue("切换方式标题末行不应只有一个字 $detail",
                label.length-layout.getLineStart(layout.lineCount-1)>1)
            if(layout.hasVisualOverflow||layout.getLineEnd(layout.lineCount-1,visibleEnd=true)!=label.length||
                (0 until layout.lineCount).any{layout.isLineEllipsized(it)})overflows.add(detail)
        }
        compose.onNodeWithText("移除当前电脑和缓存").performScrollTo().performClick()
        compose.onNodeWithText("移除本机连接？").assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("移除本机连接？").assertDoesNotExist()
        assertTrue("文字被截断 ${overflows.joinToString()}",overflows.isEmpty())
    }

    @Test fun lanSettingsUseLargeTextInDarkMode()=verifySettings(true,320,1.5f,"dark")
    @Test fun selfHostedSettingsKeepComputerAndLanRoutes()=verifySettings(false,390,1f,"light")
}
