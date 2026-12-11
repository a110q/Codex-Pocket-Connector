package dev.codexpocket.app

import android.content.ClipData
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

// Navigation belongs to the workspace; a standalone chat can still show the recovery instructions.
internal data class ConnectionRecoveryNavigation(val pair:(()->Unit)?=null,val account:(()->Unit)?=null)
internal val LocalConnectionRecoveryNavigation=staticCompositionLocalOf{ConnectionRecoveryNavigation()}

@Composable internal fun ConnectionRecoveryButton(model:PocketModel,showDetails:()->Unit,detailsOpen:Boolean=false,onActionFinished:()->Unit={}){
    val navigation=LocalConnectionRecoveryNavigation.current
    val guide=connectionRecoveryGuide(model.connectionState,navigation.account!=null)
    val context=LocalContext.current
    val missingNavigation=guide.action==ConnectionRecoveryAction.PAIR&&navigation.pair==null
    TextButton(onClick={
        when(guide.action){
            ConnectionRecoveryAction.RETRY->{model.reconnectNow();onActionFinished()}
            ConnectionRecoveryAction.PAIR->{if(navigation.pair!=null){navigation.pair.invoke();onActionFinished()}else showDetails()}
            ConnectionRecoveryAction.ACCOUNT->{navigation.account?.invoke();onActionFinished()}
            ConnectionRecoveryAction.CLOCK->{
                try{context.startActivity(Intent(Settings.ACTION_DATE_SETTINGS));onActionFinished()}
                catch(_:android.content.ActivityNotFoundException){model.notice="这台设备无法打开日期设置，请在系统设置中手动开启自动校时。";showDetails()}
            }
            ConnectionRecoveryAction.DESKTOP->{if(detailsOpen){model.reconnectNow();onActionFinished()}else showDetails()}
        }
    },modifier=Modifier.heightIn(min=48.dp)){
        Text(if(missingNavigation)"配对说明"else if(detailsOpen&&guide.action==ConnectionRecoveryAction.DESKTOP)"重新检查"else guide.actionLabel,fontSize=12.sp)
    }
}

@Composable internal fun ConnectionRecoveryHelp(model:PocketModel,onActionFinished:()->Unit={}){
    val navigation=LocalConnectionRecoveryNavigation.current
    val guide=connectionRecoveryGuide(model.connectionState,navigation.account!=null)
    Text(guide.explanation,fontSize=13.sp)
    if(guide.action!=ConnectionRecoveryAction.PAIR||navigation.pair!=null)
        ConnectionRecoveryButton(model,showDetails={},detailsOpen=true,onActionFinished=onActionFinished)
}

@Composable internal fun ChatConnectionNotice(model:PocketModel){
    var details by remember{mutableStateOf(false)}
    if(model.connected&&model.error==null)return
    val guide=connectionRecoveryGuide(model.connectionState,LocalConnectionRecoveryNavigation.current.account!=null)
    Surface(color=if(model.connected)MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer){
        Row(Modifier.fillMaxWidth().padding(start=16.dp,end=4.dp),verticalAlignment=Alignment.CenterVertically){
            Text(if(model.connected)model.error.orEmpty()else guide.title,Modifier.weight(1f),fontSize=12.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
            if(!model.connected)ConnectionRecoveryButton(model,showDetails={details=true})
            TextButton(onClick={details=true},modifier=Modifier.heightIn(min=48.dp)){Text("详情",fontSize=12.sp)}
        }
    }
    if(details)ConnectionDetailsDialog(model){details=false}
}

@Composable internal fun ConnectionDetailsDialog(model:PocketModel,onDismiss:()->Unit){
    val clipboard=LocalClipboard.current;val scope=rememberCoroutineScope()
    val guide=connectionRecoveryGuide(model.connectionState,LocalConnectionRecoveryNavigation.current.account!=null)
    val log=remember(model.connectionState){model.connectionDetails}
    AlertDialog(onDismissRequest=onDismiss,title={Text("连接与操作状态")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
            Text(if(model.connected)model.status else guide.title)
            model.error?.let{Text(it)}
            if(!model.connected)ConnectionRecoveryHelp(model,onActionFinished=onDismiss)
            SelectionContainer{Text(log,fontSize=11.sp)}
        }
    },confirmButton={TextButton(onClick=onDismiss){Text("知道了")}},dismissButton={
        TextButton(onClick={scope.launch{clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("连接诊断",model.status+"\n"+log)))}}){Text("复制诊断")}
    })
}
