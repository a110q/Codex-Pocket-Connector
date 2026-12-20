package dev.codexpocket.app

import android.graphics.Bitmap
import android.view.inspector.WindowInspector
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import java.io.File

/** Native UI -> real encrypted relay -> real companion/history -> isolated desktop records. */
class ConversationSearchTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()
    private val instrumentation get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrumentation.targetContext
    private val filename="qa-conversation-search.enc"
    private lateinit var fixture:JSONObject
    private lateinit var model:PocketModel
    private var activeModel by mutableStateOf<PocketModel?>(null)
    private var extraPeer:ConnectionRecoveryTest.Peer?=null
    private var fontScale by mutableFloatStateOf(1f)
    private var theme by mutableStateOf("light")
    @Before fun setup(){
        fixture=JSONObject(File(context.getExternalFilesDir(null),"search-fixture.json").readText())
        val profiles=fixture.getJSONArray("profiles")
        SecureStore(context,filename).save(JSONObject().put("profile",profiles.getJSONObject(0)).put("computers",profiles))
        compose.runOnUiThread{compose.activity.enableEdgeToEdge();compose.activity.window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);model=PocketModel(context,filename);activeModel=model;model.start()}
        until{model.connected&&model.supportsConversationSearch}
        openThread()
        compose.setContent{val density=LocalDensity.current;CompositionLocalProvider(LocalDensity provides Density(density.density,fontScale)){PocketTheme(theme){activeModel?.let{ChatScreen(it)}}}}
    }
    @After fun cleanup(){if(::model.isInitialized)compose.runOnUiThread{model.stop()};extraPeer?.close();SecureStore(context,filename).save(JSONObject());Assert.assertFalse(SecureStore(context,filename).load().has("profile"))}
    private fun until(timeout:Long=15000,condition:()->Boolean){
        try{compose.waitUntil(timeout){var ready=false;compose.runOnUiThread{ready=condition()};ready}}
        catch(failure:Throwable){
            shot("failed-wait")
            val state=JSONObject().put("searchOpen",model.chatSearch.open).put("searchError",model.chatSearch.error)
                .put("detailOpen",model.detailMessage!=null).put("detailLoading",model.detailLoading).put("detailDone",model.detailDone)
                .put("detailError",model.detailError).put("detailChunks",model.detailChunks.size).put("detailStartOffset",model.detailStartOffset)
                .put("historyLoading",model.loadingHistory).put("historyError",model.historyError).put("history",model.snapshot?.optJSONObject("history"))
                .put("messageCount",model.snapshot?.optJSONArray("messages")?.length())
            File(context.getExternalFilesDir(null),"search-failed-wait.json").writeText(state.toString(2))
            throw AssertionError("Search UI wait failed: $state",failure)
        }
    }
    private fun thread(id:String="search-qa")=JSONObject().put("id",id).put("hostId","local").put("title","搜索与历史阅读验证")
    private fun openThread(id:String="search-qa"){
        compose.runOnUiThread{model.openThread(thread(id))}
        if(id=="error"){
            until{!model.loadingThread && model.chatSyncIssue!=null}
            Assert.assertNull(model.snapshot)
            compose.onNodeWithText("这条对话暂未更新").assertIsDisplayed()
        }else until{!model.loadingThread && model.snapshot?.optJSONObject("thread")?.optString("id")==id}
    }
    private fun openSearch(){
        compose.onNodeWithContentDescription("对话更多操作").performClick()
        compose.onNodeWithText("搜索对话内容").performClick()
        compose.onNodeWithTag("conversation-search-input").assertIsDisplayed()
    }
    private fun search(query:String){
        compose.onNodeWithTag("conversation-search-input").performTextReplacement(query)
        compose.onNodeWithTag("conversation-search-input").performImeAction()
        until{!model.chatSearch.loading&&(model.chatSearch.searchedQuery==query||model.chatSearch.error!=null)}
    }
    private fun shot(name:String){
        compose.waitForIdle()
        // Compose idleness does not include the platform Dialog window fade.
        // Capture after accessibility/window activity settles, not mid-transition.
        instrumentation.uiAutomation.waitForIdle(300,3000)
        File(context.getExternalFilesDir(null),"search-$name.png").outputStream().use{instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG,100,it)}
    }
    private fun currentMessages()=model.snapshot!!.getJSONArray("messages").objects()
    private fun openResult(key:String){compose.onNodeWithTag("search-result:$key").performClick();until{!model.chatSearch.open&&model.locatedSearchResult!=null};compose.waitForIdle();compose.onNodeWithTag("search-location").assertIsDisplayed()}
    private fun assertOriginalHitVisible(query:String){
        val text=compose.onNode(hasText(query,substring=true) and hasAnyAncestor(hasTestTag("message-detail-content")))
        val layouts=mutableListOf<TextLayoutResult>()
        text.performSemanticsAction(SemanticsActions.GetTextLayoutResult){it(layouts)}
        val layout=layouts.single();val at=layout.layoutInput.text.text.indexOf(query)
        Assert.assertTrue(at>=0)
        val coordinates=text.fetchSemanticsNode().layoutInfo.coordinates;val visible=coordinates.boundsInWindow()
        for(index in at until at+query.length){
            val box=layout.getBoundingBox(index)
            val top=coordinates.localToWindow(box.topLeft);val bottom=coordinates.localToWindow(box.bottomRight)
            Assert.assertTrue("The actual highlighted text must be visible without scrolling",top.y>=visible.top-.5f&&bottom.y<=visible.bottom+.5f&&top.x>=visible.left-.5f&&bottom.x<=visible.right+.5f)
        }
    }

    @Test fun oldMessageSearchUsesComputerHistoryLocatesOriginalAndKeepsDraft(){
        Assert.assertTrue(currentMessages().none{it.optInt("order")==3})
        compose.runOnUiThread{model.draft="继续写的草稿，不要丢失"}
        openSearch();search("蓝鲸")
        Assert.assertEquals(1,model.chatSearch.total);Assert.assertTrue(model.chatSearch.complete);Assert.assertFalse(model.chatSearch.local)
        compose.onNodeWithText("找到 1 条记录").assertIsDisplayed();shot("old-result")
        openResult("t:m3");Assert.assertTrue(model.snapshot!!.getJSONObject("history").getBoolean("hasLater"));shot("located-old-message")
        Assert.assertEquals("继续写的草稿，不要丢失",model.draft)
        compose.onNodeWithText("查看命中原文").performClick();until{model.detailDone}
        Assert.assertTrue(model.detailChunks.joinToString("").contains("蓝鲸方案已经确认"))
        compose.onNodeWithContentDescription("关闭记录详情").performClick()
        // The derived history window is written, then re-read from encrypted storage.
        compose.runOnUiThread{model.stop()}
        val stored=SecureStore(context,filename).load()
        Assert.assertTrue(stored.getJSONObject("snapshot").getJSONObject("history").getBoolean("hasLater"))
        Assert.assertTrue(stored.getJSONObject("snapshot").getJSONArray("messages").objects().any{it.optInt("order")==3})
        Assert.assertTrue(stored.getJSONObject("drafts").toString().contains("继续写的草稿"))
    }

    @Test fun longCodeAndFoldedToolHitsReadTheActualUnclippedOriginal(){
        openSearch();search("深处关键词");openResult("t:m25")
        Assert.assertFalse(currentMessages().first{it.optInt("order")==25}.getBoolean("textComplete"))
        shot("long-located-before-original")
        compose.onNodeWithText("查看命中原文").assertIsDisplayed().performClick();until{model.detailDone}
        Assert.assertTrue(model.detailStartOffset>4000)
        Assert.assertTrue(model.detailChunks.joinToString("").contains("  深处关键词 🦊 [a+b].*"));assertOriginalHitVisible("深处关键词");shot("long-original")
        compose.onNodeWithText("从头查看").performClick();until{model.detailDone&&model.detailStartOffset==0}
        Assert.assertTrue(model.detailChunks.joinToString("").startsWith("```text\n保留原始"))
        compose.onNodeWithContentDescription("关闭记录详情").performClick()
        openSearch();search("工具深层证据");openResult("t:m28")
        // Its group header is above the lazy viewport after locating row 28.
        // Scroll to it to verify that the group was really expanded, then back.
        compose.onNodeWithTag("chat-history").performScrollToNode(hasContentDescription("收起执行过程"))
        compose.onNodeWithContentDescription("收起执行过程").assertIsDisplayed()
        compose.onNodeWithTag("chat-history").performScrollToNode(hasTestTag("search-location"))
        compose.onNodeWithText("查看命中原文").performClick();until{model.detailDone}
        Assert.assertTrue(model.detailChunks.joinToString("").contains("工具深层证据"));Assert.assertTrue(model.detailStartOffset>4000);assertOriginalHitVisible("工具深层证据");shot("tool-original")
    }

    @Test fun resultPagingKeepsEveryMatchExactlyOnce(){
        openSearch();search("记录");Assert.assertEquals(161,model.chatSearch.total);Assert.assertEquals(40,model.chatSearch.results.size)
        while(model.chatSearch.hasMore){
            val count=model.chatSearch.results.size
            compose.onNodeWithTag("conversation-search-results").performScrollToNode(hasText("加载更多结果"))
            compose.onNodeWithText("加载更多结果").performClick();until{!model.chatSearch.loading&&model.chatSearch.results.size>count}
        }
        Assert.assertEquals(161,model.chatSearch.results.size);Assert.assertEquals(161,model.chatSearch.results.map{it.getString("key")}.distinct().size)
        compose.onNodeWithTag("conversation-search-results").performScrollToIndex(0);shot("many-results")
    }

    @Test fun incomingLiveReplyKeepsLocatedWindowAndForwardPagingHasNoGaps(){
        openSearch();search("蓝鲸");openResult("t:m3")
        val before=compose.onNodeWithTag("search-location").fetchSemanticsNode().boundsInRoot.top
        val revision=model.snapshot!!.optInt("revision")
        val client=OkHttpClient()
        try{client.newCall(Request.Builder().url("http://127.0.0.1:${fixture.getInt("controlPort")}/append").header("Authorization","Bearer "+fixture.getString("controlToken")).post(ByteArray(0).toRequestBody()).build()).execute().use{Assert.assertEquals(200,it.code)}}finally{client.dispatcher.executorService.shutdown();client.connectionPool.evictAll()}
        until{model.snapshot!!.optInt("revision")>revision};compose.waitForIdle()
        Assert.assertEquals(before,compose.onNodeWithTag("search-location").fetchSemanticsNode().boundsInRoot.top,2f)
        Assert.assertEquals(40,currentMessages().size);Assert.assertEquals(0,currentMessages().first().getInt("order"));shot("live-reading-position")
        var pages=0
        while(model.snapshot!!.getJSONObject("history").getBoolean("hasLater")){
            val count=currentMessages().size
            compose.onNodeWithTag("chat-history").performScrollToNode(hasText("继续加载后面的记录"))
            shot("forward-before-$pages")
            compose.onNodeWithText("继续加载后面的记录").performClick();until{!model.loadingHistory&&currentMessages().size>count}
            Assert.assertTrue(++pages<6)
        }
        Assert.assertEquals((0 until currentMessages().size).toList(),currentMessages().map{it.getInt("order")})
        Assert.assertTrue(currentMessages().last().optString("text").contains("刚收到的新回复"));Assert.assertNull(model.historyError)
        openSearch();search("蓝鲸");openResult("t:m3")
        compose.onNodeWithContentDescription("跳到最新").performClick();until{!model.loadingHistory&&!model.snapshot!!.getJSONObject("history").getBoolean("hasLater")}
        Assert.assertEquals(40,currentMessages().size);Assert.assertNull(model.locatedSearchResult)
    }

    @Test fun emptyResultIsReadableWithKeyboardAndLargeTextAndDarkTheme(){
        openSearch();search("完全没有这个词")
        compose.onNodeWithText("没有找到相关内容").assertIsDisplayed();Assert.assertTrue(model.chatSearch.complete)
        // Reopen the real software keyboard after the submit action closed it.
        compose.onNodeWithTag("conversation-search-input").performClick().assertIsFocused()
        var keyboardTop=0f
        fun keyboardVisible(){
            until{
                val view=WindowInspector.getGlobalWindowViews().firstOrNull{it.hasWindowFocus()}
                val ime=view?.let{ViewCompat.getRootWindowInsets(it)?.getInsets(WindowInsetsCompat.Type.ime())?.bottom}?:0
                if(ime>0&&view!=null)keyboardTop=(view.height-ime).toFloat()
                ime>0
            }
        }
        keyboardVisible()
        fun readable(){
            for(text in listOf("没有找到相关内容","换个关键词试试。")){
                val c=compose.onNodeWithText(text).fetchSemanticsNode().layoutInfo.coordinates
                val fullTop=c.localToWindow(Offset.Zero).y;val fullBottom=c.localToWindow(Offset(0f,c.size.height.toFloat())).y;val visible=c.boundsInWindow()
                Assert.assertTrue("$text must fit above the real keyboard: full=$fullTop..$fullBottom, visible=$visible, keyboard=$keyboardTop",
                    fullTop>=visible.top-.5f&&fullBottom<=visible.bottom+.5f&&fullBottom<=keyboardTop+.5f)
            }
        }
        readable();shot("empty-keyboard")
        compose.runOnUiThread{fontScale=1.5f;theme="dark"};compose.waitForIdle()
        // Changing the density recreates Android's Dialog window; focus its new field.
        compose.onNodeWithTag("conversation-search-input").performClick().assertIsFocused()
        keyboardVisible();readable();shot("dark-large-keyboard")
        compose.onNodeWithText("没有找到相关内容").performSemanticsAction(SemanticsActions.GetTextLayoutResult){action->
            val layouts=mutableListOf<TextLayoutResult>();Assert.assertTrue(action(layouts));Assert.assertEquals(1.5f,layouts.single().layoutInput.density.fontScale,.01f)
        }
        search("保留原始缩进与上下文");compose.onNodeWithText("找到 1 条记录").assertIsDisplayed();shot("dark-large-result")
    }

    @Test fun longMultilineQueryKeepsOriginalActionFullyVisibleWithLargeType(){
        compose.runOnUiThread{fontScale=1.5f;theme="dark"}
        openSearch();search("保留原始缩进与上下文。\n".repeat(10).trim());openResult("t:m25")
        val button=compose.onNodeWithText("查看命中原文")
        val coordinates=button.fetchSemanticsNode().layoutInfo.coordinates
        val top=coordinates.localToWindow(Offset.Zero).y
        val bottom=coordinates.localToWindow(Offset(0f,coordinates.size.height.toFloat())).y
        val bounds=coordinates.boundsInWindow()
        Assert.assertTrue("Original action must fit in the actual viewport",top>=bounds.top-.5f&&bottom<=bounds.bottom+.5f)
        shot("long-query-large-located");button.performClick();until{model.detailDone}
        Assert.assertTrue(model.detailChunks.joinToString("").startsWith("```text\n保留原始"))
    }

    @Test fun partialHistoryAndReadFailureAreExplicitAndArchivedChatCanBeSearched(){
        openThread("partial");openSearch();search("蓝鲸")
        Assert.assertFalse(model.chatSearch.complete);compose.onNode(hasText("电脑历史尚未完整同步",substring=true)).assertIsDisplayed();shot("partial")
        compose.onNodeWithContentDescription("关闭对话搜索").performClick()
        openThread("error");openSearch();search("蓝鲸")
        Assert.assertNotNull(model.chatSearch.error);Assert.assertEquals("",model.chatSearch.searchedQuery)
        compose.onNodeWithTag("conversation-search-error").assertIsDisplayed();shot("error")
        compose.onNodeWithContentDescription("关闭对话搜索").performClick()
        openThread("archived");openSearch();search("归档证据");openResult("t:m4")
        Assert.assertTrue(model.snapshot!!.getJSONObject("thread").getBoolean("archived"))
    }

    @Test fun offlineSearchNamesItsLimitedScopeAndReadsOnlyLoadedText(){
        compose.runOnUiThread{model.stop()};openSearch();search("历史记录 150")
        Assert.assertTrue(model.chatSearch.local);Assert.assertEquals(1,model.chatSearch.total)
        compose.onNodeWithText("离线 · 仅手机已加载记录").assertIsDisplayed();shot("offline")
        openResult("t:m150");compose.onNodeWithText("查看命中原文").performClick();until{model.detailDone}
        Assert.assertTrue(model.detailChunks.joinToString("").contains("历史记录 150"))
        compose.onNodeWithContentDescription("关闭记录详情").performClick();openSearch();search("蓝鲸")
        Assert.assertEquals(0,model.chatSearch.total);Assert.assertFalse(model.chatSearch.complete)
    }

    @Test fun connectionChangesKeepSearchScopeHonestAndCannotOpenUnloadedOriginals(){
        openSearch();search("深处关键词");openResult("t:m25")
        openSearch();search("深处关键词")
        compose.runOnUiThread{model.stop()}
        compose.onNodeWithText("电脑历史结果 · 当前已离线").assertIsDisplayed()
        compose.onNodeWithTag("search-result:t:m25").performClick();until{!model.chatSearch.locating}
        Assert.assertTrue(model.chatSearch.open);Assert.assertNotNull(model.chatSearch.error)
        compose.onNodeWithText("这处原文尚未加载到手机，请连接电脑后查看").assertIsDisplayed()
        search("保留原始缩进与上下文");Assert.assertTrue(model.chatSearch.local)
        openResult("t:m25");compose.onNodeWithText("查看命中原文").performClick();until{model.detailDone}
        compose.onNodeWithText("手机已加载内容").assertIsDisplayed()
        compose.onNodeWithText("当前只显示手机已加载的部分。").assertIsDisplayed()
        Assert.assertFalse(model.detailChunks.joinToString("").contains("深处关键词"));shot("offline-clipped-original")
        compose.onNodeWithContentDescription("关闭记录详情").performClick();openSearch()
        compose.runOnUiThread{model.start()};until{model.connected&&model.supportsConversationSearch}
        compose.onNodeWithText("手机已加载结果 · 可重新搜索电脑").assertIsDisplayed()
        search("深处关键词");Assert.assertFalse(model.chatSearch.local);Assert.assertEquals(1,model.chatSearch.total)
    }

    @Test fun delayedSearchCannotReplaceChangedQueryThreadOrComputer(){
        openThread("slow");openSearch()
        compose.onNodeWithTag("conversation-search-input").performTextReplacement("蓝鲸");compose.onNodeWithTag("conversation-search-input").performImeAction()
        until{model.chatSearch.loading}
        compose.onNodeWithTag("conversation-search-input").performTextReplacement("不存在的新词");compose.onNodeWithTag("conversation-search-input").performImeAction()
        until{!model.chatSearch.loading&&model.chatSearch.searchedQuery=="不存在的新词"};Assert.assertEquals(0,model.chatSearch.total)
        compose.runOnUiThread{model.chatSearch.edit("蓝鲸");model.searchConversation();model.openThread(thread("archived"))}
        until{!model.loadingThread&&model.selected?.optString("id")=="archived"}
        Assert.assertFalse(model.chatSearch.open);Assert.assertTrue(model.chatSearch.results.isEmpty())
        compose.runOnUiThread{Assert.assertTrue(model.switchComputer(fixture.getJSONArray("profiles").getJSONObject(1).getString("hostId")))}
        until{model.connected&&model.supportsConversationSearch};openThread();openSearch();search("电脑乙专属")
        Assert.assertEquals(1,model.chatSearch.total);search("电脑甲专属");Assert.assertEquals(0,model.chatSearch.total)
        Assert.assertEquals("搜索验收电脑乙",model.profile!!.getString("name"))
    }

    @Test fun oldConnectorSearchesItsLoadedMessagesWithoutSendingUnsupportedActions(){
        compose.runOnUiThread{model.stop()}
        val peer=ConnectionRecoveryTest.Peer("legacy-search-abcdefghijklmnop");extraPeer=peer
        peer.extra={action,_->if(action=="thread.read")JSONObject().put("thread",thread()).put("messages",JSONArray().put(JSONObject().put("id","old").put("turnId","t").put("key","t:old").put("order",0).put("role","assistant").put("text","旧版缓存也可以搜索")))else null}
        SecureStore(context,filename).save(JSONObject().put("profile",peer.profile))
        compose.runOnUiThread{model=PocketModel(context,filename);activeModel=model;model.start()};until{model.connected};openThread()
        openSearch();search("旧版缓存")
        Assert.assertFalse(model.supportsConversationSearch);Assert.assertTrue(model.chatSearch.local);Assert.assertEquals(1,model.chatSearch.total)
        compose.onNodeWithText("旧版连接器 · 仅手机已加载记录").assertIsDisplayed()
        Assert.assertTrue(peer.actions.none{it=="thread.search"});shot("legacy")
    }
}
