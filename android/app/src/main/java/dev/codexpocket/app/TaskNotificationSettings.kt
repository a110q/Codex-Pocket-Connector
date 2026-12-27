package dev.codexpocket.app

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable fun TaskNotificationSettings() {
    val context=LocalContext.current
    var enabled by remember{mutableStateOf(TaskNotifications.enabled(context))}
    var problem by remember{mutableStateOf<String?>(null)}
    fun enable() {try{TaskNotifications.setEnabled(context,true);enabled=true;problem=null}catch(e:Exception){TaskNotifications.setEnabled(context,false);enabled=false;problem="无法启动后台提醒，请重新打开 App 后开启"}}
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){granted->if(granted)enable()else{problem="需要允许通知，才能接收任务结果与审批提醒";enabled=false}}
    val colors=MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(start=14.dp,end=14.dp,top=10.dp,bottom=14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
            PocketIconTile("通知",Modifier.size(36.dp))
            Column(Modifier.weight(1f)){
                Text("后台任务提醒",Modifier.fillMaxWidth(),style=MaterialTheme.typography.bodyLarge,fontWeight=FontWeight.SemiBold)
                Text("多台电脑的任务结果与审批提醒",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
            }
            PocketSwitch(enabled,onCheckedChange={checked->
                if(!checked){TaskNotifications.setEnabled(context,false);enabled=false}
                else if(Build.VERSION.SDK_INT>=33&&!TaskNotifications.allowed(context))permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                else enable()
            })
        }
        Text("切换电脑后，当前中继账号及已配对的局域网电脑仍会提醒。点通知可打开对应对话。电脑需保持运行。",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
        if(enabled)Text("若锁屏后收不到提醒，请在系统设置中允许 Codex Pocket 后台运行。",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
        problem?.let{Text(it,style=MaterialTheme.typography.bodySmall,color=colors.error)}
    }
}
