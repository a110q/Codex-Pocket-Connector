package dev.codexpocket.app

import android.content.ClipData
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.json.JSONObject
import org.json.JSONArray

internal data class QuestionReply(val question:String,val answer:String)
internal fun questionReplies(message:JSONObject):List<QuestionReply> {
    val values=message.optJSONArray("questionReplies")?:run {
        val match=Regex("^\\s*<send_user_message_question_reply>\\s*([\\s\\S]*?)\\s*</send_user_message_question_reply>\\s*$").matchEntire(message.optString("text"))?:return emptyList()
        try { JSONArray(match.groupValues[1]) } catch(_:Exception){return emptyList()}
    }
    if(values.length()==0)return emptyList()
    return (0 until values.length()).map { index->
        val value=values.optJSONObject(index)?:return emptyList()
        if(value.opt("question") !is String||value.opt("answer") !is String)return emptyList()
        QuestionReply(value.getString("question"),value.getString("answer"))
    }
}

@Composable fun MessageCard(
    message: JSONObject, onLink: (String) -> Unit, onDetail: (String) -> Unit = {},
    onRelated: (JSONObject) -> Unit = {}, imageSupport: MarkdownImageSupport? = null,
    onCodeInteraction: () -> Unit = {}, showAuthor: Boolean = true, queueControls: @Composable () -> Unit = {},
    timelineStart: Boolean = true, timelineEnd: Boolean = true, waitingForDesktop: Boolean = false, images: @Composable () -> Unit = {}
) {
    val role=message.optString("role");val text=message.optString("text")
    val replies=remember(message){questionReplies(message)}
    when(role){
        "tool","summary" -> ExecutionTimelineStep(message, timelineStart, timelineEnd, onDetail, onRelated, onCodeInteraction, images)
        "user"->BoxWithConstraints(Modifier.fillMaxWidth()){
            val bubbleWidth=minOf(maxWidth*.9f,560.dp)
            Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.End){
                Surface(color = PocketWorkspaceColors.bubble, contentColor = PocketWorkspaceColors.ink,
                    shape = RoundedCornerShape(20.dp), modifier = Modifier.widthIn(max = bubbleWidth)){
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 13.dp)){
                        images()
                        if(replies.isNotEmpty())Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
                            replies.forEach { reply->Column(verticalArrangement=Arrangement.spacedBy(5.dp)){
                                Text(reply.question,fontSize=13.sp,lineHeight=19.sp,color=PocketWorkspaceColors.muted)
                                SelectionContainer{Text(reply.answer,fontSize=16.sp,lineHeight=25.sp,fontWeight=FontWeight.Medium)}
                            } }
                        }else if(text.isNotBlank())SelectionContainer{Text(text,fontSize=16.sp,lineHeight=25.sp)}
                        if(!message.optBoolean("textComplete",true))TextButton(onClick={onDetail("text")}){Text("查看完整内容")}
                    }
                }
                if(message.optString("type")=="queuedUserMessage"){
                    val queuedLabel=when(message.optString("status")){
                        "sending"->"正在发送"
                        "paused"->"排队已暂停 · 请在电脑端查看"
                        "outcome-unknown"->"发送结果待确认 · 请在电脑端查看"
                        // Older connectors supplied the queued type without a status.
                        "queued",""->if(waitingForDesktop)"等待电脑接收 · 原对话未共享控制" else "已排队 · 等待电脑处理"
                        else->"正在核对电脑队列"
                    }
                    Row(Modifier.padding(top=4.dp,end=2.dp),verticalAlignment=Alignment.CenterVertically){
                        CompositionLocalProvider(LocalContentColor provides PocketWorkspaceColors.muted){PocketIcon("时钟",Modifier.size(12.dp))}
                        Spacer(Modifier.width(4.dp));Text(queuedLabel,Modifier.weight(1f,false),fontSize=13.sp,lineHeight=19.sp,color=PocketWorkspaceColors.muted)
                        queueControls()
                    }
                }
            }
        }
        else->Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(4.dp)){
            Row(Modifier.fillMaxWidth().heightIn(min=48.dp).padding(start=4.dp),verticalAlignment=Alignment.CenterVertically){
                if (showAuthor) {
                    Image(painterResource(R.drawable.codex_mark), contentDescription = null,
                        modifier = Modifier.size(26.dp).clip(RoundedCornerShape(7.dp)))
                    Spacer(Modifier.width(10.dp))
                    Text("Codex", style = MaterialTheme.typography.titleMedium, color = PocketWorkspaceColors.ink)
                    val rawDate = message.optString("createdAt")
                    val time = remember(rawDate) {
                        threadTimestamp(rawDate)?.takeIf { it > 0 }?.let { millis ->
                            DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(millis))
                        }
                    }
                    if (time != null) Text(time, Modifier.padding(start = 12.dp),
                        style = MaterialTheme.typography.labelMedium, color = PocketWorkspaceColors.muted)
                }
                Spacer(Modifier.weight(1f))
                ChatCopyAction("复制回复", text, partial = !message.optBoolean("textComplete", true))
            }
            MarkdownText(text,Modifier.fillMaxWidth(),imageSupport,onCodeInteraction,fileCitations=role=="assistant",onLink=onLink)
            if(!message.optBoolean("textComplete",true))TextButton(onClick={onDetail("text")}){Text("查看完整内容（${message.optInt("textLength")} 字符）",fontSize=12.sp)}
        }
    }
}

@Composable
internal fun ChatCopyAction(label: String, text: String, partial: Boolean = false) {
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var copied by remember(text) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1800)
            copied = false
        }
    }
    IconButton(
        enabled = text.isNotBlank(),
        onClick = {
            scope.launch {
                try {
                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Codex", text)))
                    copied = true
                    if (partial) Toast.makeText(context, "已复制当前片段", Toast.LENGTH_SHORT).show()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    copied = false
                    Toast.makeText(context, "复制失败，请重试或长按选择文字", Toast.LENGTH_SHORT).show()
                }
            }
        },
        colors = IconButtonDefaults.iconButtonColors(
            contentColor = if (copied) PocketWorkspaceColors.good else PocketWorkspaceColors.muted
        ),
        modifier = Modifier.size(48.dp).semantics {
            contentDescription = label
            if (copied) stateDescription = if (partial) "已复制当前片段" else "已复制"
            else if (partial) stateDescription = "仅复制当前片段"
            liveRegion = LiveRegionMode.Polite
        }
    ) {
        PocketIcon(if (copied) "检查" else "复制", Modifier.size(18.dp))
    }
}

@Composable fun TaskErrorCard(message:JSONObject?,onDetail:(JSONObject)->Unit){
    Surface(color=MaterialTheme.colorScheme.errorContainer,contentColor=MaterialTheme.colorScheme.onErrorContainer,shape=MaterialTheme.shapes.medium,border=BorderStroke(1.dp,PocketPalette.errorBorder),modifier=Modifier.fillMaxWidth()){
        Column(Modifier.padding(horizontal=14.dp,vertical=10.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Row(verticalAlignment=Alignment.CenterVertically){
                PocketIcon("异常",Modifier.size(16.dp));Spacer(Modifier.width(8.dp))
                Text("任务运行出错",Modifier.weight(1f),fontSize=14.sp,lineHeight=20.sp,fontWeight=FontWeight.SemiBold)
                if(message!=null)TextButton(onClick={onDetail(message)},colors=ButtonDefaults.textButtonColors(contentColor=MaterialTheme.colorScheme.onErrorContainer),contentPadding=PaddingValues(horizontal=8.dp)){Text("查看任务错误",fontSize=13.sp)}
            }
            Text("电脑报告当前任务出错。命令执行记录可在执行过程中展开查看。",fontSize=12.sp,lineHeight=18.sp)
        }
    }
}

@Composable fun ComposerSettings(settings: JSONObject, enabled: Boolean, onOpen: (String) -> Unit) {
    val model = settings.optString("model").takeIf { it.isNotBlank() && it != "null" } ?: "默认模型"
    val effort = effortLabel(settings.optString("reasoningEffort")) + "推理"
    val permission = permissionLabel(settings.optString("permissionMode"))
    val muted = PocketWorkspaceColors.muted
    Surface(
        onClick = { onOpen("model") }, enabled = enabled, color = Color.Transparent,
        contentColor = if (enabled) PocketWorkspaceColors.ink else muted, shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics {
            contentDescription = "打开模型与权限设置面板"
        }
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            CompositionLocalProvider(LocalContentColor provides muted) { PocketIcon("运行配置", Modifier.size(18.dp)) }
            Spacer(Modifier.width(10.dp))
            val style = MaterialTheme.typography.labelLarge.copy(lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
            BoxWithConstraints(Modifier.weight(1f)) {
                val density = LocalDensity.current
                val minWidth = with(density) { style.fontSize.toDp() } * (effort.length + permission.length + 8)
                if (density.fontScale > 1.2f || maxWidth < minWidth) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(model, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("$effort · $permission", style = MaterialTheme.typography.labelMedium, color = muted)
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(model, Modifier.weight(1f, false), style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("  ·  ", style = style, color = muted)
                        Text(effort, style = style)
                        Text("  ·  ", style = style, color = muted)
                        Text(permission, style = style)
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            CompositionLocalProvider(LocalContentColor provides muted) { PocketIcon("下拉", Modifier.size(18.dp)) }
        }
    }
}

@Composable internal fun StoppedTask(
    pause:TaskPause, durationMs:Long?, nextStep:String, collapsed:Boolean, onCollapse:(Boolean)->Unit,
    canAct:Boolean, onContinue:(()->Unit)?, onRefresh:()->Unit
){
    val elapsed=when {
        durationMs==null || durationMs<0 -> ""
        durationMs<1000 -> "，用时不到 1 秒"
        durationMs<60000 -> "，已用时 ${durationMs/1000} 秒"
        else -> "，已用时 ${durationMs/60000} 分 ${durationMs/1000%60} 秒"
    }
    val colors=PocketWorkspaceColors
    val tint=if(pause.interrupted)colors.waiting else colors.ink
    val title="任务${pause.label}"
    if(collapsed){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Text(title,Modifier.weight(1f),fontSize=13.sp,color=tint)
            TextButton(onClick={onCollapse(false)}){Text("查看选项")}
        }
        return
    }
    Surface(Modifier.fillMaxWidth(),color=if(pause.interrupted)colors.waitingFace else colors.control,shape=RoundedCornerShape(14.dp)){
        Column(Modifier.padding(horizontal=14.dp,vertical=10.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                CompositionLocalProvider(LocalContentColor provides tint){
                    PocketIcon(if(pause.interrupted)"异常" else "时钟",Modifier.size(18.dp))
                }
                Text(title+elapsed,Modifier.semantics{liveRegion=LiveRegionMode.Polite},
                    fontWeight=FontWeight.SemiBold,fontSize=14.sp,color=tint)
            }
            Text(nextStep,fontSize=13.sp,lineHeight=20.sp,color=colors.ink)
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                TextButton(onClick={onCollapse(true)},modifier=Modifier.weight(1f)){
                    Text(if(onContinue==null)"稍后处理" else "暂不继续",color=colors.muted)
                }
                Button(onClick=onContinue?:onRefresh,enabled=canAct,modifier=Modifier.weight(1f),
                    contentPadding=PaddingValues(horizontal=8.dp,vertical=8.dp)){
                    Text(if(onContinue==null)"刷新状态" else "继续任务")
                }
            }
        }
    }
}

@Composable internal fun LiveTaskProgress(activity:ThreadActivity,connected:Boolean,syncIssue:String?,messages:List<JSONObject>,turnId:String?,onRefresh:()->Unit){
    val running=connected&&activity==ThreadActivity.RUNNING
    val last=messages.lastOrNull{it.optString("turnId")==turnId && it.optString("role") in setOf("assistant","tool")}
    val executing=last?.takeIf{it.optString("status") in listOf("inProgress","running","active")}
    val title=when{!connected->"等待重新连接";syncIssue!=null->"这条对话暂未更新";running&&executing!=null->"正在执行";running->"任务运行中";else->"正在同步最新内容"}
    val detail=when{!connected->"当前显示已缓存的内容，连接后自动同步。";syncIssue!=null->syncIssue;else->turnProgress(messages,turnId)?:"电脑仍在处理，新的回复会自动显示。"}
    Surface(Modifier.fillMaxWidth().semantics{contentDescription="任务实时进度"},color=PocketPalette.subtle,shape=RoundedCornerShape(12.dp)){
        Row(Modifier.padding(horizontal=12.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically){
            if(connected&&syncIssue==null)CircularProgressIndicator(Modifier.size(16.dp),strokeWidth=1.8.dp)
            else CompositionLocalProvider(LocalContentColor provides PocketPalette.muted){PocketIcon("时钟",Modifier.size(16.dp))}
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                Text(title,fontSize=13.sp,fontWeight=FontWeight.Medium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                Text(detail,fontSize=12.sp,lineHeight=18.sp,color=PocketPalette.muted)
            }
            if(connected&&syncIssue!=null)TextButton(onClick=onRefresh){Text("刷新内容",fontSize=12.sp)}
        }
    }
}
