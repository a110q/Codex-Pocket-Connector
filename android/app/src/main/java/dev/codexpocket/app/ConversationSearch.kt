package dev.codexpocket.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import org.json.JSONObject

internal fun messageKey(message:JSONObject)=message.optString("key").ifBlank{message.optString("turnId")+":"+message.optString("id")}

class ConversationSearchState {
    var open by mutableStateOf(false)
    var query by mutableStateOf("")
    var searchedQuery by mutableStateOf("")
    var results by mutableStateOf<List<JSONObject>>(emptyList())
    var total by mutableIntStateOf(0)
    var searchedRecords by mutableIntStateOf(0)
    var complete by mutableStateOf(false)
    var local by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var locating by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var cursor:JSONObject?=null
    var hasMore by mutableStateOf(false)
    var token:Any?=null
    fun cancel(){token=null;loading=false;locating=false}
    fun edit(value:String){cancel();query=value;searchedQuery="";results=emptyList();total=0;hasMore=false;cursor=null;error=null}
}

// Offline/legacy fallback deliberately searches only text already on the phone.
// It does not claim that clipped text or unloaded history have been searched.
internal fun searchLoadedMessages(messages:List<JSONObject>,query:String):List<JSONObject> = messages.mapNotNull{message->
    val text=message.optString("text");val offset=text.indexOf(query,ignoreCase=true)
    if(offset<0)null else {
        var start=(offset-65).coerceAtLeast(0);var end=(offset+query.length+110).coerceAtMost(text.length)
        if(start>0&&text[start].isLowSurrogate())start--
        if(end<text.length&&text[end-1].isHighSurrogate())end++
        var contextOffset=(offset-160).coerceAtLeast(0);var lines=0
        for(index in offset-1 downTo contextOffset){if(text[index]=='\n'&&++lines==3){contextOffset=index+1;break}}
        if(contextOffset>0&&text[contextOffset].isLowSurrogate())contextOffset--
        val prefix=if(start>0)"…"else""
        JSONObject().put("key",messageKey(message)).put("order",message.optInt("order")).put("role",message.optString("role"))
            .put("title",message.optString("title")).put("mode","text").put("offset",offset).put("contextOffset",contextOffset).put("version",message.optString("contentVersion"))
            .put("snippet",prefix+text.substring(start,end)+(if(end<text.length)"…"else""))
            .put("matchStart",prefix.length+offset-start).put("matchEnd",prefix.length+offset-start+query.length)
    }
}

@Composable internal fun highlightedSearchText(text:String,start:Int,end:Int):AnnotatedString {
    val color=MaterialTheme.colorScheme.primaryContainer;val ink=MaterialTheme.colorScheme.onPrimaryContainer
    return buildAnnotatedString{append(text);if(start>=0&&end>start&&end<=text.length)addStyle(SpanStyle(background=color,color=ink,fontWeight=FontWeight.SemiBold),start,end)}
}

@Composable internal fun highlightedOccurrences(text:String,query:String):AnnotatedString {
    val color=MaterialTheme.colorScheme.primaryContainer;val ink=MaterialTheme.colorScheme.onPrimaryContainer
    return remember(text,query,color,ink){buildAnnotatedString{
        append(text)
        if(query.isNotBlank()){
            var from=0
            while(from<text.length){val at=text.indexOf(query,from,ignoreCase=true);if(at<0)break;addStyle(SpanStyle(background=color,color=ink,fontWeight=FontWeight.SemiBold),at,at+query.length);from=at+query.length}
        }
    }}
}

private fun searchRole(result:JSONObject)=when(result.optString("role")){"user"->"我的消息";"assistant"->"Codex 回复";else->"执行记录"}

@Composable fun ConversationSearchScreen(model:PocketModel) {
    val state=model.chatSearch
    val contentDensity=LocalDensity.current
    val canSearch=state.query.isNotBlank()&&state.query.trim().length<=256&&!state.loading&&!state.locating
    Dialog(onDismissRequest=model::closeChatSearch,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)){
        CompositionLocalProvider(LocalDensity provides contentDensity){
        val focus=LocalFocusManager.current
        val keyboardOpen=WindowInsets.ime.getBottom(contentDensity)>0
        val view=LocalView.current;val light=MaterialTheme.colorScheme.background.luminance()>.5f
        SideEffect{(view.parent as? DialogWindowProvider)?.window?.let{window->
            androidx.core.view.WindowCompat.getInsetsController(window,view).apply{isAppearanceLightStatusBars=light;isAppearanceLightNavigationBars=light}
        }}
        fun submit(){if(canSearch){focus.clearFocus();model.searchConversation()}}
        Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background){
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()){
                Row(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=if(keyboardOpen)4.dp else 6.dp).pocketGlass(18.dp),verticalAlignment=Alignment.CenterVertically){
                    PocketAction("返回","关闭对话搜索",onClick=model::closeChatSearch)
                    Column(Modifier.weight(1f).padding(vertical=if(keyboardOpen)4.dp else 10.dp)){
                        Text("搜索对话内容",fontSize=17.sp,fontWeight=FontWeight.SemiBold)
                        Text(model.selected?.label().orEmpty(),fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                }
                OutlinedTextField(state.query,{state.edit(it)},Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=if(keyboardOpen)4.dp else 8.dp).testTag("conversation-search-input"),
                    placeholder={Text("搜索消息、代码、执行记录")},shape=MaterialTheme.shapes.medium,singleLine=true,isError=state.query.trim().length>256,
                    supportingText=if(state.query.trim().length>256){{Text("搜索词请控制在 256 个字符以内")}}else null,
                    leadingIcon={PocketIcon("搜索",Modifier.size(20.dp))},
                    trailingIcon={if(state.query.isNotEmpty())PocketAction("关闭","清空搜索词"){state.edit("")}},
                    keyboardOptions=KeyboardOptions(imeAction=ImeAction.Search),keyboardActions=KeyboardActions(onSearch={submit()}))
                Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically){
                    val scope=when {
                        state.searchedQuery.isNotEmpty()&&!state.local->if(model.connected)"本对话 · 电脑历史"else"电脑历史结果 · 当前已离线"
                        state.searchedQuery.isNotEmpty()&&state.local&&model.connected&&model.supportsConversationSearch->"手机已加载结果 · 可重新搜索电脑"
                        model.connected&&model.supportsConversationSearch->"本对话 · 电脑历史"
                        !model.connected->"离线 · 仅手机已加载记录"
                        else->"旧版连接器 · 仅手机已加载记录"
                    }
                    Text(scope,
                        Modifier.weight(1f),fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick={submit()},enabled=canSearch){Text("搜索")}
                }
                if(state.loading||state.locating)LinearProgressIndicator(Modifier.fillMaxWidth().testTag("conversation-search-progress"))
                LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("conversation-search-results"),contentPadding=PaddingValues(horizontal=16.dp,vertical=8.dp)){
                    item(key="status"){
                        Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                            when {
                                state.locating->Text("正在定位原文…",fontSize=13.sp)
                                state.loading&&state.results.isEmpty()->Text(if(state.local)"正在搜索手机已加载的记录…"else"正在搜索电脑上的历史记录…",fontSize=13.sp)
                                state.searchedQuery.isNotEmpty()->{
                                    Text(if(state.total==0)"没有找到相关内容"else"找到 ${state.total} 条记录",Modifier.testTag("conversation-search-count"),fontWeight=FontWeight.SemiBold,fontSize=15.sp)
                                    if(state.local)Text("只查了手机已加载的 ${state.searchedRecords} 条记录；更早记录和未展开的完整内容需要连接新版电脑端后搜索。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                    else if(!state.complete)Text("电脑历史尚未完整同步，已查 ${state.searchedRecords} 条记录；结果可能不全，可重新搜索。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                    if(state.total==0)Text("换个关键词试试。",fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                state.error==null->Text("输入关键词，找到这条对话中的原文。",fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            state.error?.let{Text(it,Modifier.testTag("conversation-search-error"),color=MaterialTheme.colorScheme.error,fontSize=13.sp);TextButton(onClick={model.searchConversation()},enabled=!state.loading&&!state.locating&&state.query.isNotBlank()){Text("重新搜索")}}
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    items(state.results,key={it.getString("key")}){result->
                        Column(Modifier.fillMaxWidth().clickable(enabled=!state.locating){focus.clearFocus();model.locateSearchResult(result)}.testTag("search-result:"+result.getString("key")).padding(vertical=14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                            Text("${searchRole(result)} · 第 ${result.optInt("order")+1} 条",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            if(result.optString("role") !in listOf("user","assistant")&&result.optString("title").isNotBlank())Text(result.optString("title"),fontSize=13.sp,fontWeight=FontWeight.Medium,maxLines=2,overflow=TextOverflow.Ellipsis)
                            Text(highlightedSearchText(result.optString("snippet"),result.optInt("matchStart"),result.optInt("matchEnd")),fontSize=14.sp,lineHeight=22.sp)
                        }
                        HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
                    }
                    if(state.hasMore)item{TextButton(onClick={model.searchConversation(more=true)},enabled=!state.loading&&!state.locating,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)){Text("加载更多结果")}}
                }
            }
        }
        }
    }
}

@Composable internal fun SearchLocationNotice(hit:JSONObject,onOriginal:()->Unit,onDismiss:()->Unit) {
    // This is a compact navigation marker; the original retains its whitespace.
    val snippet=hit.optString("snippet");val matchStart=hit.optInt("matchStart").coerceIn(0,snippet.length);val matchEnd=hit.optInt("matchEnd").coerceIn(matchStart,snippet.length)
    fun compact(value:String)=value.replace(Regex("\\s+")," ")
    val before=compact(snippet.substring(0,matchStart));val after=compact(snippet.substring(matchEnd))
    var start=(before.length-24).coerceAtLeast(0);if(start>0&&before[start].isLowSurrogate())start--
    var end=after.length.coerceAtMost(48);if(end<after.length&&end>0&&after[end-1].isHighSurrogate())end++
    val prefix=(if(start>0)"…"else"")+before.substring(start)
    val match=compact(snippet.substring(matchStart,matchEnd))
    val preview=prefix+match+after.substring(0,end)+(if(end<after.length)"…"else"")
    Surface(color=MaterialTheme.colorScheme.secondaryContainer,shape=androidx.compose.foundation.shape.RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().testTag("search-location")){
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Row(verticalAlignment=Alignment.CenterVertically){
                TextButton(onClick=onOriginal,modifier=Modifier.weight(1f).heightIn(min=48.dp),contentPadding=PaddingValues(horizontal=4.dp)){
                    Text("查看命中原文",Modifier.fillMaxWidth(),fontWeight=FontWeight.SemiBold)
                }
                PocketAction("关闭","清除定位标记",onClick=onDismiss)
            }
            Text(highlightedSearchText(preview,prefix.length,prefix.length+match.length),fontSize=13.sp,lineHeight=20.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
