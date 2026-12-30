package dev.codexpocket.app

import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay

@Composable
internal fun petSetting(key: String): Boolean {
    val context = LocalContext.current
    val prefs = remember(context) { PetOptions.prefs(context) }
    fun read() = if (key == PetOptions.DESKTOP) PetOptions.active(context) else prefs.getBoolean(key,true)
    var enabled by remember(prefs,key) { mutableStateOf(read()) }
    DisposableEffect(prefs,key) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, changed ->
            if (changed == key) enabled = read()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return enabled
}

@Composable
private fun petState(model: PocketModel): Pair<PetReport,PetMood> {
    val data = remember(model.threads,model.connected,model.petAvailability,model.connectionState) {
        when {
            model.connected -> petReport(model.threads,model.petAvailability,System.currentTimeMillis())
            model.connectionState?.waitingForCodex == true -> PetReport(uncertain=true)
            else -> PetReport(offline=true)
        }
    }
    return data to petMood(data)
}

@Composable
internal fun petMood(data: PetReport): PetMood {
    var mood by remember(data) { mutableStateOf(data.mood(System.currentTimeMillis())) }
    LaunchedEffect(data) {
        if (mood == PetMood.DONE) {
            delay((data.lastDone + PET_CELEBRATION_MS - System.currentTimeMillis()).coerceAtLeast(1))
            mood = data.mood(System.currentTimeMillis())
        }
    }
    return mood
}

@Composable
internal fun Cat(mood: PetMood, modifier: Modifier, reaction: CatReaction? = null) {
    val moving=petSetting(PetOptions.MOTION)
    AndroidView(factory={PocketPetView(it)},modifier=modifier,update={it.mood=mood;it.moving=moving;it.reaction=reaction})
}

@Composable
internal fun RowScope.PetHeader(model: PocketModel, onOpen: () -> Unit) {
    val (report,mood) = petState(model)
    val label = report.label(mood)
    val small = LocalDensity.current.fontScale > 1.2f
    Row(Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
        .clickable(role=Role.Button,onClickLabel="查看口袋猫与任务",onClick=onOpen)
        .testTag("pet-header").semantics { contentDescription="口袋猫，$label" },
        verticalAlignment=Alignment.CenterVertically) {
        Cat(mood, Modifier.size(if (small) 48.dp else 60.dp))
        Spacer(Modifier.width(5.dp))
        BoxWithConstraints(Modifier.weight(1f)) {
            val compact = maxWidth < (if (small) 94.dp else 109.dp) * LocalDensity.current.fontScale
            val description = if (!compact) label else when (mood) {
                PetMood.BUSY -> "${report.running} 项\n进行中"
                PetMood.WAIT -> "${report.waiting} 项\n待处理"
                PetMood.ERROR -> "${report.errors} 项\n出错"
                PetMood.SYNC -> "同步中"
                PetMood.OFFLINE -> "未连接"
                PetMood.DONE -> "已完成"
                PetMood.WORK -> "工作中"
                PetMood.SLEEP -> "休息中"
            }
            Column {
                if (!compact) Text("Codex Pocket",color=PocketWorkspaceColors.ink,fontWeight=FontWeight.Bold,
                    fontSize=if(small) 14.sp else 17.sp,lineHeight=20.sp,letterSpacing=(-.45).sp,maxLines=1)
                Text(description,style=MaterialTheme.typography.bodySmall,
                    fontWeight=if (compact) FontWeight.Bold else FontWeight.Medium,
                    color=when(mood) {
                        PetMood.WAIT -> PocketWorkspaceColors.waiting
                        PetMood.ERROR -> MaterialTheme.colorScheme.error
                        PetMood.WORK, PetMood.BUSY -> PocketWorkspaceColors.accent
                        PetMood.DONE -> PocketWorkspaceColors.good
                        else -> PocketWorkspaceColors.muted
                    },maxLines=if (compact) 2 else 1,overflow=TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun PetSettingsRow(model: PocketModel, onTasks: () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val enabled = petSetting(PetOptions.IN_APP)
    val desktop = petSetting(PetOptions.DESKTOP)
    val (_,mood) = petState(model)
    Row(Modifier.fillMaxWidth().clickable(role=Role.Button){open=true}.padding(horizontal=12.dp,vertical=9.dp),
        verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Cat(mood,Modifier.size(45.dp))
        Column(Modifier.weight(1f)) {
            Text("口袋猫",style=MaterialTheme.typography.bodyLarge,fontWeight=FontWeight.SemiBold)
            Text(when {
                desktop && enabled -> "应用内和桌面悬浮已开启"
                desktop -> "桌面悬浮已开启"
                enabled -> "应用内已开启 · 桌面悬浮已关闭"
                else -> "已隐藏 · 点此设置"
            },style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        PocketIcon("展开",Modifier.size(18.dp))
    }
    if(open) PetSheet(model,onTasks){open=false}
}

@Composable
private fun PetToggle(name: String, checked: Boolean, change: (Boolean)->Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min=52.dp)
        .toggleable(checked,role=Role.Switch,onValueChange=change).padding(horizontal=14.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Text(name,Modifier.weight(1f),style=MaterialTheme.typography.bodyLarge,fontWeight=FontWeight.Medium)
        Switch(checked,onCheckedChange=null)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PetSheet(model: PocketModel, onTasks: () -> Unit, dismiss: () -> Unit) {
    val ctx=LocalContext.current
    val prefs=PetOptions.prefs(ctx)
    val desktop=petSetting(PetOptions.DESKTOP)
    val (report,mood)=petState(model)
    val colors=MaterialTheme.colorScheme
    var explain by rememberSaveable { mutableStateOf(false) }
    var issue by rememberSaveable { mutableStateOf<String?>(null) }
    fun enable() {
        issue=when {
            model.profile?.optBoolean("approved")!=true -> "请先配对电脑，再开启桌面悬浮。"
            !Settings.canDrawOverlays(ctx) -> "未获得悬浮窗权限，桌面悬浮仍然关闭。"
            !PetOptions.desktop(ctx,true) -> "没有启动桌面悬浮，请回到应用后重试。"
            else -> null
        }
    }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){enable()}
    ModalBottomSheet(onDismissRequest=dismiss,sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),
        containerColor=colors.surface) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=20.dp).padding(bottom=20.dp),
            horizontalAlignment=Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text("口袋猫",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                TextButton(onClick=dismiss){Text("完成")}
            }
            val hint = when (mood) {
                PetMood.SLEEP -> "暂时没有任务，我先眯一会儿。"
                PetMood.WORK -> "我在盯着进度。"
                PetMood.BUSY -> "几个对话一起忙，爪子都快不够用了。"
                PetMood.DONE -> "收工！回到对话看看结果吧。"
                PetMood.WAIT -> "有任务在等你，去看看吧。"
                PetMood.ERROR -> "有任务遇到问题，点开查看详情。"
                PetMood.SYNC -> if(model.showArchived) "返回未归档列表后继续同步。" else "等电脑同步后再告诉你。"
                PetMood.OFFLINE -> "电脑连接后，我会跟着任务动起来。"
            }
            Cat(mood,Modifier.size(144.dp).testTag("pet-portrait"))
            Text(report.label(mood),fontWeight=FontWeight.Bold,style=MaterialTheme.typography.titleLarge)
            Text(hint,Modifier.padding(top=5.dp),color=colors.onSurfaceVariant,style=MaterialTheme.typography.bodyMedium)
            if (report.counts.isNotBlank()) Text(report.counts,Modifier.padding(top=8.dp),color=colors.primary,
                style=MaterialTheme.typography.labelLarge)
            if (report.uncertain && !model.showArchived) Text("部分状态尚未确认",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
            Spacer(Modifier.height(14.dp))
            val finished = if(mood==PetMood.DONE) model.threads.firstOrNull {it.petCompletionAt(System.currentTimeMillis())==report.lastDone} else null
            if (model.connected && !model.showArchived && (finished!=null || report.counts.isNotBlank())) {
                Button(onClick={dismiss();if(finished!=null) model.openThread(finished) else onTasks()},
                    modifier=Modifier.fillMaxWidth().heightIn(min=48.dp),shape=RoundedCornerShape(14.dp)) {
                    Text(if(finished!=null)"查看刚完成的对话" else "查看任务动态")
                }
                Spacer(Modifier.height(14.dp))
            }
            Column(Modifier.fillMaxWidth().background(colors.surfaceContainerLow,RoundedCornerShape(16.dp))) {
                PetToggle("在工作空间显示",petSetting(PetOptions.IN_APP)) { prefs.edit().putBoolean(PetOptions.IN_APP,it).apply() }
                Text("同时控制对话输入框上方的小猫。",Modifier.padding(horizontal=14.dp),
                    style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                PetToggle("播放动作",petSetting(PetOptions.MOTION)) { prefs.edit().putBoolean(PetOptions.MOTION,it).apply() }
                PetToggle("桌面悬浮",desktop) { on ->
                    issue=null
                    if (!on) PetOptions.desktop(ctx,false)
                    else if(model.profile?.optBoolean("approved")!=true) issue="请先配对电脑，再开启桌面悬浮。"
                    else explain=true
                }
            }
            Text("只跟随当前电脑。离开应用后，小猫会浮在桌面和其他应用上。拖动换位置，轻点返回，长按关闭。锁屏时隐藏。",
                Modifier.fillMaxWidth().padding(top=12.dp),style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
            issue?.let { Text(it,Modifier.fillMaxWidth().padding(top=8.dp),style=MaterialTheme.typography.bodyMedium,color=colors.error) }
        }
    }
    if(explain) AlertDialog(onDismissRequest={explain=false},title={Text("开启桌面悬浮？")},
        text={Text("需要允许 Codex Pocket 显示在其他应用上层。后台连接会消耗一些电量和流量。悬浮猫只展示状态和数量，不显示消息或项目名。")},
        confirmButton={TextButton(onClick={
            explain=false
            if(Settings.canDrawOverlays(ctx)) enable() else {
                try { permission.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:${ctx.packageName}"))) }
                catch (_: Exception) { issue="请在系统设置中允许 Codex Pocket 显示在其他应用上层，再回来开启。" }
            }
        }){Text(if(Settings.canDrawOverlays(ctx))"开启" else "前往授权")}},
        dismissButton={TextButton(onClick={explain=false}){Text("取消")}})
}
