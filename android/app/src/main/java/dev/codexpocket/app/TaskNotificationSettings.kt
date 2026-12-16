package dev.codexpocket.app

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable fun TaskNotificationSettings() {
    val context=LocalContext.current
    var enabled by remember{mutableStateOf(TaskNotifications.enabled(context))}
    var problem by remember{mutableStateOf<String?>(null)}
    fun enable() {try{TaskNotifications.setEnabled(context,true);enabled=true;problem=null}catch(e:Exception){TaskNotifications.setEnabled(context,false);enabled=false;problem="无法启动后台提醒，请重新打开 App 后开启"}}
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){granted->if(granted)enable()else{problem="需要允许通知，才能接收任务结果与审批提醒";enabled=false}}
    Surface(color=MaterialTheme.colorScheme.surface,shape=MaterialTheme.shapes.medium,border=androidx.compose.foundation.BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text("后台任务提醒",fontSize=15.sp);Text("多台电脑的任务结果与审批提醒",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)};PocketSwitch(enabled,onCheckedChange={checked->if(!checked){TaskNotifications.setEnabled(context,false);enabled=false}else if(Build.VERSION.SDK_INT>=33&&!TaskNotifications.allowed(context))permission.launch(Manifest.permission.POST_NOTIFICATIONS)else enable()})}
            Text("切换电脑后，当前中继账号及已配对的局域网电脑仍会提醒。点通知可打开对应对话。电脑需保持运行。",fontSize=12.sp,lineHeight=20.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            if(enabled)Text("若锁屏后收不到提醒，请在系统设置中允许 Codex Pocket 后台运行。",fontSize=12.sp,lineHeight=20.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            problem?.let{Text(it,fontSize=12.sp,color=MaterialTheme.colorScheme.error)}
        }
    }
}
