package dev.codexpocket.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.json.JSONObject

internal enum class CatGesture(val label: String, val reply: String) {
    STROKE("摸摸头","呼噜呼噜，再摸一下好不好？"),
    FISH("喂小鱼","啊呜！小鱼干真香。"),
    HIGH_FIVE("击个掌","啪！我们真有默契。")
}

// Each tap starts a new gesture, even when the user taps the same button twice.
internal class CatReaction(val gesture: CatGesture)

// The current chat takes precedence over the workspace. Other chats can only
// add a second task card while this one is running.
internal fun conversationPetReport(
    current: JSONObject, activity: ThreadActivity, threads: List<JSONObject>,
    availability: String, now: Long
): PetReport {
    if (current.optBoolean("runtimeInvalidated") || current.optString("managementStatus") == "pending")
        return PetReport(uncertain=true)
    val key=threadIdentity(current)
    return when(activity) {
        ThreadActivity.APPROVAL, ThreadActivity.INPUT, ThreadActivity.WAITING -> PetReport(waiting=1)
        ThreadActivity.ERROR -> PetReport(errors=1)
        ThreadActivity.UNKNOWN -> PetReport(uncertain=true)
        ThreadActivity.RUNNING -> {
            val others=if (availability=="available" || availability=="partial") threads.count {
                threadIdentity(it)!=key && !it.optBoolean("archived") && !it.optBoolean("runtimeInvalidated") &&
                    it.optString("managementStatus")!="pending" && threadActivity(it)==ThreadActivity.RUNNING
            } else 0
            PetReport(running=1+others)
        }
        ThreadActivity.IDLE -> {
            val match=threads.firstOrNull{threadIdentity(it)==key}
            val turn=current.turnIdOrNull("lastTurnId")
            val done=match?.takeIf {
                !current.optBoolean("archived") && !it.optBoolean("runtimeInvalidated") &&
                    (turn==null || turn==it.turnIdOrNull("lastTurnId")) &&
                    current.turnIdOrNull("lastTurnStatus")?.let { status -> status=="completed" } != false
            }?.petCompletionAt(now)
            PetReport(lastDone=done ?: 0L)
        }
    }
}

@Composable
internal fun ConversationPet(model: PocketModel, activity: ThreadActivity, hasLater: Boolean) {
    val current=model.snapshot?.optJSONObject("thread")
    val report=when {
        !model.connected && model.connectionState?.waitingForCodex != true -> PetReport(offline=true)
        !model.connected || current==null || model.chatSyncIssue!=null || model.loadingThread || hasLater ||
            threadIdentity(current)!=model.selected?.let(::threadIdentity) -> PetReport(uncertain=true)
        else -> remember(current,activity,model.threads,model.petAvailability) {
            conversationPetReport(current,activity,model.threads,model.petAvailability,System.currentTimeMillis())
        }
    }
    val mood=petMood(report)
    val status=when (mood) {
        PetMood.WAIT -> activity.label
        PetMood.ERROR -> "当前任务出错"
        else -> report.label(mood)
    }
    var open by remember { mutableStateOf(false) }
    if (open) {
        // Keep the settings row's dimensions stable while the sheet is open.
        Spacer(Modifier.size(52.dp))
        ConversationPetSheet(mood,status) { open=false }
    } else {
        Box(Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).testTag("chat-pet")
            .semantics { contentDescription="口袋猫，$status" }
            .clickable(role=Role.Button,onClickLabel="和口袋猫互动"){open=true}) {
            Cat(mood,Modifier.fillMaxSize())
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class,ExperimentalLayoutApi::class)
@Composable
private fun ConversationPetSheet(mood: PetMood, status: String, dismiss: ()->Unit) {
    val colors=MaterialTheme.colorScheme
    var reaction by remember(mood) { mutableStateOf<CatReaction?>(null) }
    LaunchedEffect(reaction) {
        if (reaction!=null) {
            delay(2300L)
            reaction=null
        }
    }
    val greeting=when (mood) {
        PetMood.SLEEP -> "我在打盹，摸摸头就醒啦。"
        PetMood.WORK -> "这边还在忙，来击个掌吧！"
        PetMood.BUSY -> "爪子有点忙，陪我加个油吧！"
        PetMood.WAIT -> "有件事等你回到对话里处理。"
        PetMood.DONE -> "这一轮完成啦，击掌庆祝一下！"
        PetMood.ERROR -> "这次没跑完，回对话看看原因吧。"
        PetMood.SYNC -> "我还在等这条对话的最新消息。"
        PetMood.OFFLINE -> "电脑还没连上，我先陪陪你。"
    }
    ModalBottomSheet(onDismissRequest=dismiss,containerColor=colors.surface,
        sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=20.dp).padding(bottom=20.dp),
            horizontalAlignment=Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("口袋猫",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold)
                    Text(status,style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                }
                TextButton(onClick=dismiss,modifier=Modifier.testTag("chat-pet-close")) { Text("收起") }
            }
            Cat(mood,Modifier.size(156.dp).clip(RoundedCornerShape(28.dp))
                .testTag("chat-pet-portrait").semantics { contentDescription="摸摸口袋猫" }
                .clickable(role=Role.Button){reaction=CatReaction(CatGesture.STROKE)},reaction)
            Surface(shape=RoundedCornerShape(18.dp),color=colors.primaryContainer,contentColor=colors.onPrimaryContainer) {
                Text(reaction?.gesture?.reply ?: greeting,
                    Modifier.semantics { liveRegion=LiveRegionMode.Polite }.padding(horizontal=18.dp,vertical=12.dp),
                    style=MaterialTheme.typography.bodyLarge,textAlign=TextAlign.Center)
            }
            Spacer(Modifier.height(16.dp))
            FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp,Alignment.CenterHorizontally),
                verticalArrangement=Arrangement.spacedBy(6.dp)) {
                CatGesture.entries.forEach { gesture ->
                    FilledTonalButton(onClick={reaction=CatReaction(gesture)},
                        modifier=Modifier.heightIn(min=48.dp),contentPadding=PaddingValues(horizontal=17.dp,vertical=10.dp)) {
                        Text(gesture.label)
                    }
                }
            }
        }
    }
}
