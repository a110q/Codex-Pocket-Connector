package dev.codexpocket.app

import android.content.Intent
import android.os.Bundle
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.ClipEntry
import kotlinx.coroutines.launch
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.Markwon
import io.noties.markwon.MarkwonConfiguration
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    private val updates by lazy{AppUpdateModel(applicationContext)}
    private lateinit var model: PocketModel
    private lateinit var account: AccountModel
    private var ready=false
    private var serviceRevision by mutableIntStateOf(0)
    private var pendingService by mutableStateOf<String?>(null)
    private var scanError by mutableStateOf<String?>(null)
    private var connectionPage by mutableStateOf<String?>(null)
    private lateinit var lanModel:PocketModel
    private var lanMode by mutableStateOf(false)
    private var selfHostedRelay by mutableStateOf<JSONObject?>(null)
    private val activeModel get()=if(lanMode)lanModel else model
    private val usesPublicAccount get()=!lanMode&&selfHostedRelay==null
    private fun startActive(){if(usesPublicAccount)account.start()else activeModel.start()}
    private fun switchMode(local:Boolean){
        activeModel.stop();account.stop();lanMode=local;getSharedPreferences("connection-mode",MODE_PRIVATE).edit().putBoolean("lan",local).apply()
        startActive()
    }
    private var imagePickKey:String?=null
    private var imagePickLan=false
    private val imagePicker=registerForActivityResult(ActivityResultContracts.GetMultipleContents()){uris->
        val key=imagePickKey;imagePickKey=null
        if(key!=null&&uris.isNotEmpty())(if(imagePickLan)lanModel else model).addImages(uris,key)
    }
    private var filePickKey:String?=null
    private var filePickLan=false
    private val filePicker=registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()){uris->
        val key=filePickKey;filePickKey=null
        if(key!=null&&uris.isNotEmpty())(if(filePickLan)lanModel else model).addFiles(uris,key)
    }
    private var incoming by mutableStateOf<String?>(null)
    private var openAdmin by mutableStateOf(false)
    private var pendingTask by mutableStateOf<JSONObject?>(null)
    private var taskError by mutableStateOf<String?>(null)
    private fun receiveTaskIntent(intent:Intent?) {
        val id=intent?.getStringExtra("taskThreadId")?:return;val host=intent.getStringExtra("taskHostId")?:return
        if(intent.getBooleanExtra("taskLan",false)!=lanMode)switchMode(!lanMode)
        val relay=intent.getStringExtra("taskRelay");val pin=intent.getStringExtra("taskPin")
        if(relay!=null&&activeModel.computers.none{it.optString("hostId")==host&&it.optString("relay")==relay&&(pin==null||it.optString("pin")==pin)}){taskError="这条提醒对应的电脑已移除或连接信息已更新，请重新连接对应电脑。";return}
        if(!activeModel.switchComputer(host)){taskError=activeModel.error?:"暂时无法切换电脑，请先确认当前操作结果后重试。";return}
        connectionPage=null;pendingTask=JSONObject().put("id",id).put("hostId",host)
        intent.removeExtra("taskThreadId");intent.removeExtra("taskHostId")
    }
    private val notifications=registerForActivityResult(ActivityResultContracts.RequestPermission()){}
    private fun scan(){scanner.launch(ScanOptions().setCaptureActivity(PocketCaptureActivity::class.java).setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt(if(connectionPage=="lan"||(connectionPage==null&&lanMode))"扫描电脑上的局域网配对码"else"扫描电脑上的 Codex Pocket 配对码").setBeepEnabled(false).setOrientationLocked(true))}
    private fun selectPublic(){
        val bundled=AccountApi.bundled(applicationContext)
        if(selfHostedRelay!=null)changeService(bundled)
        else{if(lanMode)switchMode(false);connectionPage=if(account.canUse)null else"account"}
    }
    private fun receivePair(text:String){
        try{
            val pair=PocketConnection.validatePairing(text)
            val public=AccountApi.same(pair,account.api.defaults)
            val local=!public&&PocketConnection.isLanPairing(pair)
            if(!public&&!local){
                require(pair.optString("mode")=="selfhost"){"请升级电脑连接器和自建中继，再扫描免账号配对码"}
                if(selfHostedRelay?.let{AccountApi.same(pair,it)}!=true){pendingService=text;return}
            }
            if(public&&selfHostedRelay!=null){changeService(account.api.defaults,text);return}
            if(local!=lanMode)switchMode(local)
            connectionPage=if(usesPublicAccount&&!account.canUse)"account"else null
            activeModel.scannedPair(text)
        }catch(e:Exception){scanError=e.message?:"配对码无效"}
    }
    private fun loadCloud(current:JSONObject=AccountApi.defaults(applicationContext)){
        val bundled=AccountApi.bundled(applicationContext)
        selfHostedRelay=current.takeUnless{AccountApi.same(it,bundled)}
        model=PocketModel(applicationContext,AccountApi.workspaceFile(applicationContext,current),selfHostedService=selfHostedRelay)
        account=AccountModel(applicationContext,AccountApi(bundled)){authorization->
            if(!usesPublicAccount)return@AccountModel
            if(authorization==null)model.clearAccountAccess()
            else{model.authorizeAccount(authorization);if(lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED))model.start()}
        }
    }
    private fun changeService(server:JSONObject,pair:String?=null){
        activeModel.stop();account.close();AccountNotifications.cancel(applicationContext)
        ready=false
        try{
            loadCloud(server)
            AccountApi.select(applicationContext,server)
        }catch(_:Exception){showRecovery();return}
        ready=true
        lanMode=false;getSharedPreferences("connection-mode",MODE_PRIVATE).edit().putBoolean("lan",false).apply()
        TaskMonitorService.configurationChanged(applicationContext)
        connectionPage=if(usesPublicAccount)"account"else null;pair?.let{model.scannedPair(it)};serviceRevision++;startActive()
    }
    private fun showRecovery(){
        setContent { PocketTheme {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
                    verticalArrangement=Arrangement.spacedBy(16.dp,Alignment.CenterVertically)){
                    Text("暂时无法读取本机数据",style=MaterialTheme.typography.headlineSmall)
                    Text("已暂停写入，保护这台手机上的账号、电脑配对和草稿。",style=MaterialTheme.typography.bodyLarge)
                    Text("请先解锁手机，再试一次。如果仍然打不开，请重启手机后重试。请勿卸载应用或清除应用数据。",
                        color=MaterialTheme.colorScheme.onSurfaceVariant)
                    PocketPrimaryButton(onClick={recreate()},modifier=Modifier.fillMaxWidth().heightIn(min=52.dp)){
                        Text("重新读取")
                    }
                }
            }
        } }
    }
    private val scanner = registerForActivityResult(ScanContract()) { result -> if(ready)result.contents?.let(::receivePair) }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState); enableEdgeToEdge()
        try{
            lanModel=PocketModel(applicationContext,"pocket-lan-state.enc",true)
            lanMode=getSharedPreferences("connection-mode",MODE_PRIVATE).getBoolean("lan",false)
            loadCloud()
        }catch(_:LocalStateUnavailable){showRecovery();return}
        ready=true
        connectionPage=savedInstanceState?.getString("connectionPage")
        filePickKey=savedInstanceState?.getString("filePickKey");filePickLan=savedInstanceState?.getBoolean("filePickLan")?:false
        imagePickKey=savedInstanceState?.getString("imagePickKey");imagePickLan=savedInstanceState?.getBoolean("imagePickLan")?:false
        incoming = activeModel.consumePairingIntent(intent?.dataString)
        openAdmin = intent?.getBooleanExtra("openAdmin",false)==true
        if(openAdmin)selectPublic()
        if(!ready)return
        receiveTaskIntent(intent)
        intent?.data = null
        setContent { PocketTheme(activeModel.appearance) {
            CompositionLocalProvider(LocalAppUpdateModel provides updates,LocalOutgoingImagePicker provides { target,key->imagePickKey=key;imagePickLan=target===lanModel;imagePicker.launch("image/*")},LocalOutgoingFilePicker provides {target,key->filePickKey=key;filePickLan=target===lanModel;filePicker.launch(arrayOf("*/*"))}) {
            LaunchedEffect(account.isAdmin){
                if(account.isAdmin&&android.os.Build.VERSION.SDK_INT>=33){
                    val preferences=getSharedPreferences("admin-alerts",MODE_PRIVATE)
                    if(!preferences.getBoolean("asked-notifications",false)){preferences.edit().putBoolean("asked-notifications",true).apply();notifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)}
                }
            }
            key(serviceRevision) {
                LaunchedEffect(pendingTask,activeModel.connected){pendingTask?.let{target->if(activeModel.connected&&activeModel.profile?.optString("hostId")==target.optString("hostId")){activeModel.openThread(JSONObject().put("id",target.getString("id")).put("hostId","local").put("title","任务通知"));pendingTask=null}}}
                LaunchedEffect(incoming){incoming?.let{receivePair(it);incoming=null}}
                LaunchedEffect(account.canUse,connectionPage){if(account.canUse&&connectionPage=="account")connectionPage=null}
                val hasWorkspace=if(usesPublicAccount)account.canUse else activeModel.profile!=null
                val page=connectionPage?.takeUnless{it=="account"&&!usesPublicAccount}?:if(hasWorkspace)"workspace"else if(usesPublicAccount&&(account.loggedIn||account.needsLogin))"account"else if(!lanMode&&selfHostedRelay!=null)"selfhost"else"choose"
                BackHandler(page!="workspace"&&(page!="choose"||hasWorkspace)){connectionPage=if(page=="choose")null else"choose"}
                when(page){
                    "choose"->ConnectionChooser(onCloud=::selectPublic,onLan={connectionPage="lan"},onSelfHost={connectionPage="selfhost"},onBack=if(hasWorkspace){{connectionPage=null}}else null)
                    "lan"->ConnectionGuide(local=true,onBack={connectionPage="choose"},onScan=::scan)
                    "selfhost"->ConnectionGuide(local=false,onBack={connectionPage="choose"},onScan=::scan,currentService=selfHostedRelay?.getString("relay"),onUseCurrent=if(selfHostedRelay!=null&&model.profile!=null){{if(lanMode)switchMode(false);connectionPage=null}}else null)
                    "account"->AccountGate(account,onBack={connectionPage="choose"})
                    else->PocketApp(activeModel,scan=::scan,incoming=null,dismissIncoming={incoming=null},account=if(usesPublicAccount)account else null,openAdmin=openAdmin,consumeAdmin={openAdmin=false},onExitLan=if(lanMode){{selectPublic()}}else null,onEnterLan=if(!lanMode){{connectionPage="lan"}}else null,onSwitchService={connectionPage="choose"})
                }
            }
            pendingService?.let{raw->
                val server=remember(raw){PocketConnection.validatePairing(raw)}
                AlertDialog(onDismissRequest={pendingService=null},title={Text("连接这个中继服务？")},text={Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
                    Text(server.getString("relay"));Text("证书指纹：${server.getString("pin").take(16)}…",fontSize=12.sp)
                    Text("仅连接你信任的服务。连接请求需在电脑上确认，无需登录账号。",fontSize=14.sp)
                }},confirmButton={TextButton(onClick={pendingService=null;changeService(server,raw)}){Text("发起配对")}},dismissButton={TextButton(onClick={pendingService=null}){Text("取消")}})
            }
            AutomaticUpdateHost(updates)
            taskError?.let{message->AlertDialog(onDismissRequest={taskError=null},title={Text("暂时无法打开提醒")},text={Text(message)},confirmButton={TextButton(onClick={taskError=null}){Text("知道了")}})}
            scanError?.let{message->AlertDialog(onDismissRequest={scanError=null},title={Text("无法读取配对码")},text={Text(message)},confirmButton={TextButton(onClick={scanError=null}){Text("知道了")}})}

        } } }
    }
    override fun onSaveInstanceState(outState:Bundle){super.onSaveInstanceState(outState);outState.putString("filePickKey",filePickKey);outState.putBoolean("filePickLan",filePickLan);outState.putString("imagePickKey",imagePickKey);outState.putBoolean("imagePickLan",imagePickLan);outState.putString("connectionPage",connectionPage)}
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent);setIntent(intent);if(!ready)return;receiveTaskIntent(intent); incoming = activeModel.consumePairingIntent(intent.dataString);openAdmin=intent.getBooleanExtra("openAdmin",false);if(openAdmin)selectPublic(); intent.data = null }
    override fun onStart() { super.onStart();if(!ready)return;updates.startAutomaticChecks();TaskMonitorService.foreground(this);startActive() }
    override fun onStop() {
        if(ready){
            updates.stopAutomaticChecks()
            if (isFinishing || isChangingConfigurations) activeModel.stop()
            else activeModel.pauseForBackground(imagePickKey != null || filePickKey != null)
            account.stop()
            TaskMonitorService.background(this)
        }
        super.onStop()
    }
    override fun onDestroy(){
        if (ready) { model.discardPausedConnection();lanModel.discardPausedConnection() }
        updates.close();super.onDestroy()
    }
}

@Composable private fun SettingsTopBar(title:String,backLabel:String,onBack:()->Unit) {
    val colors=MaterialTheme.colorScheme
    val wash=Brush.verticalGradient(listOf(colors.primaryContainer,colors.background))
    Row(Modifier.fillMaxWidth().background(wash).statusBarsPadding().heightIn(min=64.dp)
        .padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically){
        IconButton(onClick=onBack,modifier=Modifier.size(48.dp).semantics{contentDescription=backLabel}){
            Surface(Modifier.size(40.dp),shape=CircleShape,color=colors.surface.copy(alpha=.88f)){
                Box(contentAlignment=Alignment.Center){PocketIcon("返回",Modifier.size(21.dp))}
            }
        }
        Text(title,Modifier.padding(start=10.dp),style=MaterialTheme.typography.titleLarge)
    }
}

@Composable fun PocketApp(model:PocketModel,scan:()->Unit,incoming:String?,dismissIncoming:()->Unit,account:AccountModel?=null,openAdmin:Boolean=false,consumeAdmin:()->Unit={},onExitLan:(()->Unit)?=null,onEnterLan:(()->Unit)?=null,onSwitchService:(()->Unit)?=null){
    var tab by rememberSaveable{mutableIntStateOf(0)}
    var adminFromSettings by rememberSaveable{mutableStateOf(false)}
    val returnToSettings=tab in 4..5 && adminFromSettings
    fun goBack(){tab=if(returnToSettings)3 else 0}
    LaunchedEffect(openAdmin,account?.isAdmin){if(openAdmin){if(account?.isAdmin==true){model.back();adminFromSettings=false;tab=4};consumeAdmin()}}
    var showTools by remember{mutableStateOf(false)}
    var showPair by remember{mutableStateOf(false)}
    var showNew by remember{mutableStateOf(false)}
    var presetProject by remember{mutableStateOf<String?>(null)}
    val snack=remember{SnackbarHostState()}
    val workspaceState=rememberSaveableStateHolder()
    // Keep the filter while a chat is open, but never save a computer path in
    // the activity bundle or carry the choice over to another computer.
    var completionSource by remember(model,model.profile?.optString("hostId"),model.showArchived,tab){mutableStateOf<SourceKey?>(null)}
    var pendingActionThread by remember(model){mutableStateOf<String?>(null)}
    val selectedIdentity=model.selected?.let(::threadIdentity)
    LaunchedEffect(selectedIdentity){if(pendingActionThread!=selectedIdentity)pendingActionThread=null}
    LaunchedEffect(model.notice){model.notice?.let{snack.showSnackbar(it);model.notice=null}}
    BackHandler(model.selected==null&&tab!=0){goBack()}
    BackHandler(model.selected!=null){if(model.previewKind!=null)model.closePreview()else model.back()}
    val focus=LocalFocusManager.current
    CompositionLocalProvider(LocalConnectionRecoveryNavigation provides ConnectionRecoveryNavigation(
        pair={focus.clearFocus();model.back();tab=2},
        account=account?.let{current->{focus.clearFocus();model.back();tab=3;current.refresh()}}
    )){
    val isDirectory=model.selected==null && tab in 0..1
    var directoryMenu by remember(isDirectory,tab){mutableStateOf(false)}
    val keyboardOpen=WindowInsets.ime.getBottom(LocalDensity.current)>0
    Scaffold(
        modifier=if(isDirectory || model.selected!=null)Modifier.workspaceWash() else Modifier,
        containerColor=Color.Transparent,contentColor=MaterialTheme.colorScheme.onBackground,
        snackbarHost={if(model.selected==null)SnackbarHost(snack)},
        bottomBar={
            if(isDirectory && !keyboardOpen)WorkspaceNavigation(tab){destination->
                focus.clearFocus()
                if(destination==2)showTools=true else tab=destination
            }
        },
        topBar={if(model.selected==null && tab in 3..5){
            SettingsTopBar(if(tab==3)"设置"else"账号管理",if(returnToSettings)"返回设置"else"返回工作空间",::goBack)
        }else if(model.selected==null && tab==0){
            DirectoryTopBar(model,onComputers={tab=2},onMenu={directoryMenu=true},onTasks={tab=1})
        }else if(model.selected==null){
            Column(Modifier.statusBarsPadding()){
                Row(Modifier.fillMaxWidth().heightIn(min=58.dp).padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){
                    PocketAction("返回","返回工作空间"){tab=0}
                    Text(if(tab==1)"任务动态"else"我的电脑",Modifier.weight(1f),fontSize=18.sp,fontWeight=FontWeight.SemiBold)
                    if(tab==1)PocketAction("刷新",enabled=model.connected){model.refresh()}
                }
                HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
            }
        }}
    ){padding->
        // Scaffold already reserves the navigation bar. Only add the remaining IME inset.
        val contentPadding=if(model.selected==null)padding else PaddingValues()
        Column(Modifier.fillMaxSize().padding(contentPadding).consumeWindowInsets(contentPadding).imePadding()){
            if(model.selected!=null)key(selectedIdentity){
                ChatScreen(model,snack,onComputers={model.back();tab=2},
                    focusPendingAction=pendingActionThread!=null&&pendingActionThread==selectedIdentity,
                    onPendingActionConsumed={pendingActionThread=null})
            }
            else{
                PendingCard(model);model.error?.let{ErrorBanner(it){model.error=null}}
                if(model.profile!=null&&!model.pairing&&!model.connected&&model.connectionState!=null&&tab in 0..1)ChatConnectionNotice(model)
                if(model.connected && model.pendingOperation==null && tab in 0..1)ConnectorUpdateNotice(model)
                if(model.pairing&&tab !in 2..5)PairingWaiting(model)
                else if(model.profile==null&&tab !in 2..5)Welcome(scan,{showPair=true})
                else when(tab){
                    0,1->workspaceState.SaveableStateProvider(tab){
                        ThreadList(model,{tab=if(tab==0)1 else 0},{presetProject=it;showNew=true},tab==1,
                            completionSource=completionSource,onCompletionSource={completionSource=it},
                            menuOpen=directoryMenu,onMenuDismiss={directoryMenu=false},
                            onCreate={presetProject=null;showNew=true},onOpenPending={thread->
                                pendingActionThread=threadIdentity(thread);model.openThread(thread)
                            })
                    }
                    2->ComputerScreen(model,scan,{showPair=true})
                    4,5->if(account!=null)key(tab){AdminScreen(account,if(tab==5)"all"else"pending")}else Text("需要管理员权限")
                    else->workspaceState.SaveableStateProvider(tab){
                        SettingsScreen(model,onComputer={tab=2},onTasks={tab=1},account=account,
                            onAdmin={adminFromSettings=true;tab=4},onUsers={adminFromSettings=true;tab=5},
                            onExitLan=onExitLan,onEnterLan=onEnterLan,onSwitchService=onSwitchService)
                    }
                }
            }
        }
    }
    if(showTools)ToolboxScreen(model,onClose={showTools=false})
    if(showPair||incoming!=null)PairDialog(incoming.orEmpty(),{showPair=false;dismissIncoming()}){model.pair(it);showPair=false;dismissIncoming()}
    if(showNew)NewTaskDialog(model,presetProject,{showNew=false}){text,project,id->
        if(model.filesFor("__new__").isEmpty()){model.create(text,project,id);showNew=false}
        else model.create(text,project,id){showNew=false}
    }
    }
}

@Composable fun ErrorBanner(message:String,dismiss:()->Unit) {
    Surface(color=MaterialTheme.colorScheme.errorContainer,shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=6.dp)) {
        Row(Modifier.padding(start=14.dp),verticalAlignment=Alignment.CenterVertically){Text(message,Modifier.weight(1f),fontSize=12.sp,color=MaterialTheme.colorScheme.onErrorContainer);PocketAction("关闭",onClick=dismiss)}
    }
}

@Composable fun StatusPill(model:PocketModel) {
    Row(verticalAlignment=Alignment.CenterVertically){Box(Modifier.size(6.dp).clip(RoundedCornerShape(50)).background(if(model.connected)pocketSuccess() else MaterialTheme.colorScheme.tertiary));Spacer(Modifier.width(7.dp));Text(model.status,fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
}

@Composable fun PendingCard(model: PocketModel, compact:Boolean=false, includeConnection:Boolean=false) {
    val op=model.pendingOperation?:return
    val pendingMessage=op.isChatSend() && model.selected?.let(op::targetsThread)==true
    var details by remember(op.optString("id")) { mutableStateOf(false) }
    var confirm by remember(op.optString("id")) { mutableStateOf(false) }
    val explanation=model.pendingStatus.ifBlank{"断线或超时后会自动查询执行结果。请先查看会话，避免重复发送。"}
    if(compact){
        Surface(color=MaterialTheme.colorScheme.tertiaryContainer,shape=RoundedCornerShape(10.dp),modifier=Modifier.fillMaxWidth().padding(vertical=4.dp)){
            Row(Modifier.padding(start=12.dp,end=4.dp).heightIn(min=44.dp),verticalAlignment=Alignment.CenterVertically){
                if(model.busy&&model.connected){CircularProgressIndicator(Modifier.size(12.dp),strokeWidth=1.5.dp);Spacer(Modifier.width(8.dp))}
                val hint=when{
                    model.connectionState==ConnectionState.DESKTOP_RELOCATING -> "正在重连 Codex，结果待核对"
                    model.connectionState==ConnectionState.DESKTOP_MISSING -> "未找到 Codex，结果待核对"
                    !model.connected->"连接未就绪 · 操作待确认"
                    pendingMessage && model.busy->explanation
                    pendingMessage->"送达待核对，暂勿重发"
                    model.busy->"正在确认操作结果…"
                    else->"上次操作结果待确认"
                }
                Text(hint,Modifier.weight(1f),fontSize=12.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                TextButton(onClick={details=true}){Text("查看",fontSize=12.sp)}
            }
        }
    }else if(model.busy){Row(Modifier.fillMaxWidth().padding(10.dp),verticalAlignment=Alignment.CenterVertically){CircularProgressIndicator(Modifier.size(16.dp),strokeWidth=2.dp);Spacer(Modifier.width(10.dp));Text(explanation,fontSize=12.sp)}}else{
    Card(colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.tertiaryContainer),modifier=Modifier.fillMaxWidth().padding(vertical=6.dp)) {
        Column(Modifier.padding(14.dp)) { Text("有一条操作等待确认",fontWeight=FontWeight.SemiBold);Text(explanation,fontSize=12.sp);Row { TextButton(onClick={model.confirmPending()},enabled=model.connected&&!model.busy){Text("重新确认")};TextButton(onClick={confirm=true}){Text("已查看，清除记录")} } }
    }
    }
    if(details)AlertDialog(onDismissRequest={details=false},title={Text("操作结果待确认")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){if(pendingMessage)Text(op.sendPreview(),maxLines=2,overflow=TextOverflow.Ellipsis);op.optString("queueText").takeIf{it.isNotBlank()}?.let{SelectionContainer{Text(it)}};if(includeConnection){Text(model.status);if(!model.connected)ConnectionRecoveryHelp(model,onActionFinished={details=false})};Text(explanation);model.error?.let{Text(it,fontSize=12.sp)};Text("清除记录不会停止电脑上的任务，请先核对会话中的实际结果。",fontSize=12.sp)}},confirmButton={TextButton(onClick={model.confirmPending();details=false},enabled=model.connected&&!model.busy){Text("重新确认")}},dismissButton={Row{TextButton(onClick={details=false;confirm=true},enabled=!model.busy){Text("已查看，清除记录")};TextButton(onClick={details=false}){Text("返回")}}})
    if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("清除待确认记录？")},text={Text("请先在会话中检查这次操作是否已经执行。清除记录不会停止或撤销电脑上的任务。")},confirmButton={TextButton(onClick={model.clearPendingAfterInspection();confirm=false}){Text("已检查，清除")}},dismissButton={TextButton(onClick={confirm=false}){Text("返回检查")}})
}

fun statusLabel(status:String)=when(activityForStatus(status)){ThreadActivity.RUNNING->"进行中";ThreadActivity.APPROVAL,ThreadActivity.INPUT,ThreadActivity.WAITING->"等待操作";ThreadActivity.ERROR->"出错";else->"可继续"}

@Composable fun EmptyState(title:String,subtitle:String,compact:Boolean=false) {
    Column(Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=if(compact)12.dp else 32.dp),horizontalAlignment=Alignment.CenterHorizontally){
        Text(title,fontWeight=FontWeight.SemiBold,fontSize=16.sp,textAlign=TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(subtitle,fontSize=13.sp,lineHeight=21.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,textAlign=TextAlign.Center)
    }
}

@Composable fun PairDialog(initial:String,onDismiss:()->Unit,connect:(String)->Unit){var text by remember(initial){mutableStateOf(initial)};AlertDialog(onDismissRequest=onDismiss,title={Text("连接你的电脑")},text={Column{Text("粘贴电脑配对页面提供的完整配对内容。",fontSize=14.sp);Spacer(Modifier.height(14.dp));OutlinedTextField(text,{text=it},modifier=Modifier.fillMaxWidth().heightIn(min=130.dp,max=250.dp),label={Text("配对内容")},visualTransformation=PasswordVisualTransformation(),maxLines=6)}},confirmButton={TextButton(onClick={connect(text)},enabled=text.isNotBlank()){Text("连接")}},dismissButton={TextButton(onClick=onDismiss){Text("取消")}})}

@Composable fun DropdownPicker(label:String,options:List<Pair<String,String>>,selected:String?,defaultLabel:String,onChange:(String?)->Unit) {
    var expanded by remember{mutableStateOf(false)}
    Box { Surface(onClick={expanded=true},color=MaterialTheme.colorScheme.surface,shape=MaterialTheme.shapes.medium,border=BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant)) {
        Row(Modifier.fillMaxWidth().padding(16.dp),verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text(label,fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant);Spacer(Modifier.height(6.dp));Text(options.find{it.first==selected}?.second?:selected?:defaultLabel,fontSize=14.sp,maxLines=2,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.Medium)};PocketIcon("下拉",Modifier.size(16.dp))}
    };DropdownMenu(expanded=expanded,onDismissRequest={expanded=false}){DropdownMenuItem(text={Text(defaultLabel)},onClick={onChange(null);expanded=false});options.forEach{(id,name)->DropdownMenuItem(text={Text(name)},onClick={onChange(id);expanded=false})}} }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun ChatScreen(model:PocketModel,snackbar:SnackbarHostState?=null,onComputers:()->Unit={},focusPendingAction:Boolean=false,onPendingActionConsumed:()->Unit={}) {
    key(model.profile?.optString("relay"),model.profile?.optString("hostId"),model.selected?.optString("id")){
        ChatContent(model,snackbar,onComputers,focusPendingAction,onPendingActionConsumed)
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun ChatContent(model:PocketModel,snackbar:SnackbarHostState?,onComputers:()->Unit,focusPendingAction:Boolean,onPendingActionConsumed:()->Unit) {
    val thread=model.selected?:return;val focus=LocalFocusManager.current
    val snapshot=model.snapshot;val messages=snapshot?.optJSONArray("messages").objects();val list=rememberLazyListState()
    val firstReplies=remember(snapshot){messages.filter{it.optString("role")=="assistant"}.distinctBy{it.optString("turnId")}.toSet()}
    val blockIdentity=remember{TranscriptBlockIdentity<JSONObject>()}
    val blocks=blockIdentity.update(messages,key={it.optString("turnId")+":"+it.optString("id")},turn={it.optString("turnId")},execution={it.optString("role") in listOf("tool","summary")})
    var expandedGroups by rememberSaveable(model.profile?.optString("relay"),model.profile?.optString("hostId"),thread.optString("id")){mutableStateOf(emptyList<String>())}
    val runtimeThread=snapshot?.optJSONObject("thread")?:thread
    val activity=threadActivity(runtimeThread,snapshot?.optJSONArray("requests"))
    val deleteBlock=model.threadManagementBlock()
    var deleting by remember(threadIdentity(thread)){mutableStateOf(false)}
    val artifacts=snapshot?.optJSONArray("artifacts").objects()
    val changes=recentChanges(snapshot)
    val taskFailed=snapshot!=null&&threadActivity(runtimeThread,snapshot.optJSONArray("requests"))==ThreadActivity.ERROR
    val taskTurnId=runtimeThread.optString("lastTurnId").takeIf{it.isNotBlank()&&it!="null"}?:messages.lastOrNull{it.optString("type")!="queuedUserMessage"}?.optString("turnId")
    val taskError=messages.lastOrNull{it.optString("type")=="turnError"&&it.optString("turnId")==taskTurnId}
    val chatScope=rememberCoroutineScope()
    var showResults by remember{mutableStateOf(false)};var showSettings by remember(model.profile?.optString("hostId"),threadIdentity(thread)){mutableStateOf(false)};var settingsSection by remember{mutableStateOf("model")}
    var tools by remember{mutableStateOf<String?>(null)};var rename by remember{mutableStateOf(false)}
    var addressFocused by remember { mutableStateOf(false) }
    var composerFocused by remember { mutableStateOf(false) }
    var previewCollapsed by remember{mutableStateOf(false)}
    LaunchedEffect(model.previewKind,model.previewArtifact?.optString("id"),model.previewUrl,model.previewRevision){if(model.previewKind!=null){focus.clearFocus();previewCollapsed=false}}
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val editingAddress = model.previewKind == "browser" && addressFocused && keyboardOpen
    val previewExpanded = (model.previewExpanded || editingAddress) && !previewCollapsed
    val browserFullscreen = previewExpanded && model.previewKind == "browser"
    val mediaFullscreen = previewExpanded && model.previewKind in listOf("image","file")
    BackHandler(enabled=browserFullscreen){focus.clearFocus();model.expandPreview(false)}
    val requests=pendingThreadRequests(snapshot?.optJSONArray("requests")).sortedByDescending(::isApprovalRequest)
    val approvalNotSynced=activity==ThreadActivity.APPROVAL && requests.isEmpty() && snapshot!=null &&
        model.connected && !model.loadingThread && model.chatSyncIssue==null
    var requestId by rememberSaveable{mutableStateOf<String?>(null)}
    val currentRequest=requests.firstOrNull{it.optString("id")==requestId}?:requests.firstOrNull()
    val activeId=runtimeThread.turnIdOrNull("activeTurnId");val active=activity.inFlight && activeId!=null
    val modes=model.submissionModes()
    val sendAccess=model.chatSendAccess
    val readOnly=sendAccess==ChatSendAccess.READ_ONLY
    val archived=thread.optBoolean("archived")
    val archiveBlock=model.archiveBlock(thread)
    var pickedMode by rememberSaveable{mutableStateOf<SubmissionMode?>(null)}
    var pickedTurn by rememberSaveable{mutableStateOf<String?>(null)}
    val queueBlocked=model.queueDisabled && activity.inFlight && modes.isEmpty()
    var prompt by remember{mutableStateOf<QueuePrompt?>(null)}
    prompt?.let{QueueDialog(it,model,activeId,close={prompt=null},toggle={model.toggleQueue();pickedMode=null;pickedTurn=null})}
    val mode=pickedMode?:modes.firstOrNull()
    val expiredChoice=pickedMode!=null && (pickedTurn!=activeId || pickedMode !in modes)
    val hasContent=model.draft.isNotBlank()||model.imagesFor(thread.getString("id")).isNotEmpty()||model.filesFor(thread.getString("id")).isNotEmpty()
    LaunchedEffect(model.sendReceipt){
        model.sendReceipt?.takeIf{it.first==threadIdentity(thread) && !it.second.rejected}?.let{pickedMode=null;pickedTurn=null}
    }
    val pendingMessage=model.pendingOperation?.takeIf{it.isChatSend() && it.targetsThread(thread)}
    val receipt=model.sendReceipt?.takeIf{it.first==threadIdentity(thread)}?.second
    val delivered=receipt?.let{r->messages.lastOrNull(r::matches)}
    // History is the only source of message bodies. A queue id may disappear
    // before an older connector publishes the final message without a client id.
    var showAck by remember(receipt){mutableStateOf(receipt!=null && android.os.SystemClock.elapsedRealtime()<receipt.statusUntil)}
    LaunchedEffect(receipt,delivered!=null){
        if(receipt!=null && delivered==null)kotlinx.coroutines.delay(receipt.statusUntil-android.os.SystemClock.elapsedRealtime())
        showAck=false
    }
    val showReceipt=(pendingMessage!=null && !model.connected) ||
        (receipt!=null && delivered==null && (receipt.rejected || showAck))
    val settings=snapshot?.optJSONObject("thread")?.optJSONObject("settings")?:JSONObject()
    val history=snapshot?.optJSONObject("history")
    val hasLater=history?.optBoolean("hasLater")==true
    val stoppedId=stoppedTurnId(snapshot)
    val pause=snapshot?.let{taskPause(runtimeThread,it.optJSONArray("requests"))}
        ?.takeIf{!hasLater && !archived && thread.optString("managementStatus")!="pending" && (stoppedId!=null || it.interrupted)}
    var pauseCollapsed by rememberSaveable(taskTurnId){mutableStateOf(false)}
    val queued=messages.any{it.optString("type")=="queuedUserMessage"}
    val waitingForDesktop=activity==ThreadActivity.IDLE && snapshot?.optBoolean("live",true)==false &&
        snapshot.optString("sendAccess")=="verify" && stoppedId==null
    val accepted=model.continuationAccepted
    val continueOnComputer=readOnly || sendAccess==ChatSendAccess.REFUSED || snapshot?.optBoolean("live",true)==false || queued
    val queueUnavailable=snapshot?.optBoolean("queueUnavailable")==true
    val shownPause=pause?.takeIf{(!accepted || queued) && model.connected && model.chatSyncIssue==null}
    val allowContinue=stoppedId!=null && !continueOnComputer && !queueUnavailable
    val canContinue=allowContinue && stoppedId!=null && model.canContinue(thread,stoppedId)
    val showProgress=model.connected && (activity==ThreadActivity.RUNNING || model.chatSyncIssue!=null || shownPause!=null || (accepted && !queued))
    val historyNotice=hasLater || history?.optBoolean("hasEarlier")==true || snapshot?.optBoolean("historyLimited")==true || (snapshot!=null&&snapshot.optBoolean("historyComplete")!=true)||snapshot?.optString("source")=="desktop-history-summary"
    val lastText=messages.lastOrNull()?.optString("text")?.length?:0
    // Only expand live steps when their turn is unambiguous. Manual folds survive stream updates.
    val requestedTurn=currentRequest?.optJSONObject("params")?.turnIdOrNull("turnId")
    val liveTurn=activeId?:requestedTurn
    val liveGroup=blocks.lastOrNull()?.takeIf{block->
        block.execution && !hasLater && activity.inFlight && liveTurn!=null &&
            block.records.last().turnIdOrNull("turnId")==liveTurn
    }
    val terminalPending=currentRequest?.optString("method")=="item/commandExecution/requestApproval"
    val adjacentApproval=terminalPending && requests.size==1 && liveGroup!=null &&
        (requestedTurn==null || requestedTurn==liveTurn)
    val inlineGroup=liveGroup?.takeIf{adjacentApproval && it.records.size<=4}
    var collapsedGroups by rememberSaveable(model.profile?.optString("relay"),model.profile?.optString("hostId"),thread.optString("id")){mutableStateOf(emptyList<String>())}
    fun expanded(block:TranscriptBlock<JSONObject>)=block.key in expandedGroups ||
        (block===liveGroup && block.key !in collapsedGroups)
    fun toggleGroup(block:TranscriptBlock<JSONObject>){
        if(expanded(block)){
            expandedGroups=expandedGroups-block.key
            collapsedGroups=collapsedGroups+block.key
        }else{
            collapsedGroups=collapsedGroups-block.key
            expandedGroups=expandedGroups+block.key
        }
    }
    // While an approval is outstanding, its own inline file step already leads to the diff.
    // Keep any actual artifact reachable, even when a command is pending.
    val inlineDiff=adjacentApproval && liveGroup!=null && expanded(liveGroup) &&
        liveGroup.records.any{it.optString("type") in listOf("fileChange","turnDiff")}
    val showArtifacts=artifacts.isNotEmpty() || (changes!=null && !inlineDiff)
    val emptyChat=messages.isEmpty() && requests.isEmpty() && !approvalNotSynced && !showArtifacts
    val rowKeys=buildList<String>{
        if(historyNotice)add("history-header")
        if(emptyChat)add("empty-chat")
        blocks.forEach{block->
            if(block.execution && block!==inlineGroup)add(block.key)
            if(!block.execution||expanded(block))block.records.forEach{add("message:"+it.optString("turnId")+":"+it.optString("id"))}
        }
        if(hasLater)add("history-footer")
        if(!hasLater){
            if(showArtifacts)add("artifacts")
            currentRequest?.let{add("approval:"+it.optString("id"))}
            if(showProgress)add("task-progress")
            if(taskFailed)add("task-error")
            if(showReceipt)add("send-receipt")
        }
    }
    val pendingIndex=currentRequest?.let{rowKeys.indexOf("approval:"+it.optString("id"))}?:-1
    val pendingRowHeight = with(LocalDensity.current) { 48.dp.roundToPx() }
    val pendingInView by remember(list, pendingRowHeight){derivedStateOf{
        // LazyColumn can still report the card when just its top edge is visible.
        val layout = list.layoutInfo
        layout.visibleItemsInfo.any { item ->
            item.key.toString().startsWith("approval:") &&
                minOf(item.offset + item.size, layout.viewportEndOffset) -
                maxOf(item.offset, layout.viewportStartOffset) >= minOf(pendingRowHeight, item.size)
        }
    }}
    var jumpToPending by remember{mutableStateOf(false)}
    fun revealPending(){
        focus.clearFocus()
        if(model.previewKind!=null){previewCollapsed=true;model.expandPreview(false)}
        if(hasLater)model.loadLatest()
        jumpToPending=true
    }
    var initialScroll by remember{mutableStateOf(false)}
    var followLatest by remember{mutableStateOf(true)}
    var revealDeliverables by remember{mutableStateOf(false)}
    LaunchedEffect(revealDeliverables){
        if(revealDeliverables){
            val index=rowKeys.indexOf("artifacts")
            if(index>=0)list.scrollToItem(index)
            revealDeliverables=false
        }
    }
    var topGesture by remember{mutableStateOf(false)}
    var pagingPending by remember{mutableStateOf(false)}
    var historyAnchor by remember{mutableStateOf<Pair<String,Int>?>(null)}
    fun loadHistory(earlier:Boolean=true){
        if(model.loadingHistory||pagingPending)return
        pagingPending=true
        historyAnchor=list.layoutInfo.visibleItemsInfo.firstOrNull{it.key!="history-header"}?.let{it.key.toString() to it.offset}
        topGesture=false;followLatest=false;if(earlier)model.loadEarlier()else model.loadLater()
    }
    LaunchedEffect(list){
        snapshotFlow{if(model.loadingHistory&&pagingPending)list.layoutInfo.visibleItemsInfo.firstOrNull{it.key!="history-header"}?.let{it.key.toString() to it.offset}else null}.collect{anchor->
            if(anchor!=null)historyAnchor=anchor
        }
    }
    LaunchedEffect(model.loadingHistory,pagingPending,messages.firstOrNull()?.optString("key"),messages.lastOrNull()?.optString("key")){
        if(!model.loadingHistory&&pagingPending){
            historyAnchor?.let{(key,offset)->val index=rowKeys.indexOf(key);if(index>=0)list.scrollToItem(index,-offset)}
            historyAnchor=null;topGesture=false;pagingPending=false
        }
    }
    var lastScrollRequest by remember{mutableIntStateOf(model.scrollRequest)}
    var lastSearchLocationRequest by remember{mutableIntStateOf(0)}
    LaunchedEffect(model.searchLocationRequest,rowKeys){
        val hit=model.locatedSearchResult
        if(hit!=null&&lastSearchLocationRequest!=model.searchLocationRequest){
            followLatest=false;initialScroll=true;topGesture=false;pagingPending=false;historyAnchor=null
            if(model.previewKind!=null){previewCollapsed=true;model.expandPreview(false)}
            val block=blocks.find{group->group.records.any{messageKey(it)==hit.optString("key")}}
            if(block?.execution==true&&!expanded(block)){toggleGroup(block);return@LaunchedEffect}
            val target=messages.find{messageKey(it)==hit.optString("key")}
            val index=target?.let{rowKeys.indexOf("message:"+it.optString("turnId")+":"+it.optString("id"))}?:-1
            if(index>=0){list.scrollToItem(index);lastSearchLocationRequest=model.searchLocationRequest}
        }
    }
    val scrollConnection=remember { object:NestedScrollConnection {
        override fun onPreScroll(available:Offset,source:NestedScrollSource):Offset {
            if(source==NestedScrollSource.UserInput){followLatest=false;if(available.y>0)topGesture=true}
            return Offset.Zero
        }
    } }
    val followBottom by remember { derivedStateOf { !list.canScrollForward } }
    // The keyboard and a growing draft can move the bottom without changing a single message.
    LaunchedEffect(list,hasLater,previewExpanded,model.previewKind){
        if(hasLater || (previewExpanded && model.previewKind!=null))return@LaunchedEffect
        snapshotFlow{list.layoutInfo.viewportSize.height}.collect{height->
            if(height>0 && initialScroll && followLatest && !pagingPending && !model.loadingHistory &&
                !list.isScrollInProgress && list.canScrollForward){
                val last=list.layoutInfo.totalItemsCount-1
                if(last>=0)list.scrollToItem(last)
            }
        }
    }
    LaunchedEffect(list){
        var wasScrolling=false
        snapshotFlow{Triple(list.isScrollInProgress,!list.canScrollForward,model.loadingHistory)}.collect{(scrolling,bottom,loading)->
            if(wasScrolling&&!scrolling&&bottom&&!loading&&model.snapshot?.optJSONObject("history")?.optBoolean("hasLater")!=true)followLatest=true
            wasScrolling=scrolling
        }
    }
    LaunchedEffect(list){
        snapshotFlow{initialScroll&&topGesture&&!pagingPending&&list.firstVisibleItemIndex<=2&&model.connected&&!model.loadingHistory&&model.historyError==null&&model.snapshot?.optJSONObject("history")?.optBoolean("hasEarlier")==true}.collect{load->
            if(load)loadHistory()
        }
    }
    LaunchedEffect(messages.lastOrNull()?.optString("key"),lastText,requests.size,model.scrollRequest,previewExpanded,model.previewKind,rowKeys.size,activity,model.chatSyncIssue,
        focusPendingAction,jumpToPending,pendingIndex,model.loadingThread,model.connected,snapshot!=null){
        if(lastScrollRequest!=model.scrollRequest){lastScrollRequest=model.scrollRequest;followLatest=true;if(hasLater){model.loadLatest();return@LaunchedEffect}}
        if(model.locatedSearchResult!=null&&lastSearchLocationRequest!=model.searchLocationRequest)return@LaunchedEffect
        if(focusPendingAction||jumpToPending){
            if(hasLater||model.loadingHistory)return@LaunchedEffect
            // A workspace entry uses the fresh thread snapshot, not a cached request that may have been answered on desktop.
            if(focusPendingAction&&model.connected&&model.loadingThread)return@LaunchedEffect
            if(previewExpanded&&model.previewKind!=null)return@LaunchedEffect
            if(pendingIndex>=0){
                list.scrollToItem(pendingIndex)
                initialScroll=true;followLatest=false
            }else if(focusPendingAction&&!approvalNotSynced&&model.connected&&snapshot!=null&&model.chatSyncIssue==null&&model.error==null){
                model.notice=if(activity.needsUserAction)"暂未同步到待处理请求，可刷新对话"else"此对话当前没有待处理的请求"
            }
            jumpToPending=false
            if(focusPendingAction)onPendingActionConsumed()
            if(pendingIndex>=0)return@LaunchedEffect
        }
        if((messages.isNotEmpty() || currentRequest!=null)&&(!initialScroll||followLatest)&&!hasLater&&!(previewExpanded&&model.previewKind!=null)){
            list.scrollToItem(rowKeys.lastIndex.coerceAtLeast(0));initialScroll=true
        }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        var menu by remember{mutableStateOf(false)}
        var connectionDetails by remember{mutableStateOf(false)}
        if(!browserFullscreen&&!mediaFullscreen){
            val sources=remember(model.projects){WorkspaceSources(model.projects)}
            val source=remember(sources,thread,runtimeThread.optString("cwd")){sources.resolve(thread,runtimeThread)}
            val stale=!model.connected || model.chatSyncIssue!=null
            val stateLabel=if(snapshot!=null && (model.connected || model.pendingOperation==null)){
                val taskLabel=when{
                    activity.actionable->activity.label
                    queued && waitingForDesktop && messages.any{it.optString("type")=="queuedUserMessage" && it.optString("status","queued")=="queued"}->"等待接收"
                    queued->"已排队"
                    accepted->"已发送"
                    pause!=null->pause.label
                    !stale && readOnly->"只读"
                    !snapshot.optBoolean("live",true)->"定时更新"
                    !stale && sendAccess==ChatSendAccess.REFUSED->"上次未发送"
                    activity==ThreadActivity.UNKNOWN->activity.label
                    !stale && sendAccess==ChatSendAccess.DIRECT && !model.busy && model.pendingOperation==null->"可发送"
                    !stale && sendAccess==ChatSendAccess.VERIFY && snapshot.has("sendAccess")->"待核对"
                    else->activity.label
                }
                if(stale)"上次：$taskLabel" else taskLabel
            }else null
            ConversationTopBar(model,thread.label(),source.label,stateLabel,activity,stale,keyboardOpen,
                onComputers=onComputers,onBack={model.back()},
                onConfigure={focus.clearFocus();settingsSection="model";showSettings=true},
                onMenu={focus.clearFocus();menu=true})
        }
        if(menu)ModalBottomSheet(onDismissRequest={menu=false},sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),containerColor=MaterialTheme.colorScheme.surface,shape=RoundedCornerShape(topStart=26.dp,topEnd=26.dp)){
            Column(Modifier.fillMaxWidth().padding(horizontal=16.dp).padding(bottom=12.dp)){
              Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState())){
                Text("会话操作",style=MaterialTheme.typography.titleMedium)
                ChatMenuAction("搜索","搜索对话内容"){menu=false;followLatest=false;model.openChatSearch()}
                ChatMenuAction("编辑","重命名对话",model.connected){menu=false;rename=true}
                ChatMenuAction("刷新","刷新对话",model.connected){menu=false;model.openThread(thread)}
                ChatMenuAction(if(archived)"恢复" else "归档",if(archived)"恢复对话" else "归档对话",
                    archiveBlock==null,supportingText=archiveBlock){
                    menu=false
                    model.manageThread(thread,if(archived)"unarchive" else "archive")
                }
                PocketSection("文件与工具")
                ChatMenuAction("差异","查看交付文件"){menu=false;showResults=true}
                ChatMenuAction("文件","打开项目文件",model.connected){menu=false;tools="files"}
                ChatMenuAction("网页","打开网页预览",model.connected){menu=false;model.showPreviewTab("browser")}
                ChatMenuAction("工具","工作空间工具",model.connected){menu=false;tools="home"}
                PocketSection("运行与连接")
                ChatMenuAction("运行配置","模型与权限",model.canEditSettings){menu=false;settingsSection="model";showSettings=true}
                ChatMenuAction("检查",if(model.showContextUsage)"隐藏上下文占用" else "显示上下文占用"){
                    menu=false
                    model.toggleContextUsage()
                }
                if(model.queueDisabled || SubmissionMode.QUEUE in modes || messages.any{it.optString("type")=="queuedUserMessage"}){
                    ChatMenuAction("时钟",if(model.queueDisabled)"开启手机排队" else "关闭手机排队"){menu=false;prompt=QueuePrompt("toggle")}
                }
                ChatMenuAction("电脑","管理连接的电脑"){menu=false;onComputers()}
                ChatMenuAction("检查","连接诊断"){menu=false;connectionDetails=true}
              }
                HorizontalDivider(Modifier.padding(vertical=6.dp))
                ChatMenuAction("删除","删除对话",deleteBlock==null,destructive=true,supportingText=deleteBlock?:threadManagementLabel(thread)){menu=false;deleting=true}
            }
        }
        if(connectionDetails)ConnectionDetailsDialog(model){connectionDetails=false}
        HorizontalDivider(color=PocketWorkspaceColors.rule)
        if(model.pendingOperation==null)ChatConnectionNotice(model)
        threadManagementLabel(thread)?.let{label->
            Text(if(thread.optString("managementStatus")=="pending"&&thread.optString("managementReason")!="verifying")"$label · 电脑连接器会自动处理" else label,
                Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp),fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if(model.loadingThread)LinearProgressIndicator(Modifier.fillMaxWidth(),color=MaterialTheme.colorScheme.secondary)
        if(previewExpanded&&model.previewKind!=null&&!browserFullscreen&&requests.isNotEmpty())TextButton(onClick=::revealPending,modifier=Modifier.fillMaxWidth()){
            Text("${requests.size} 项待处理 · 回到对话查看",fontSize=12.sp)
        }
        if(model.previewKind!=null)PreviewPane(model,if(previewCollapsed)Modifier.fillMaxWidth() else Modifier.fillMaxWidth().weight(if(previewExpanded)1f else 1.1f),previewExpanded,toggleExpand={focus.clearFocus();previewCollapsed=false;model.expandPreview(!model.previewExpanded)},onAddressFocusChange={addressFocused=it},minimized=previewCollapsed,onMinimize={focus.clearFocus();previewCollapsed=!previewCollapsed;model.expandPreview(false)})
        if(!(previewExpanded&&model.previewKind!=null))Box(Modifier.weight(1f).fillMaxWidth()){
        LazyColumn(state=list,modifier=Modifier.fillMaxSize().testTag("chat-history").nestedScroll(scrollConnection),contentPadding=PaddingValues(start=16.dp,end=16.dp,top=18.dp,bottom=10.dp)) {
            if(historyNotice)item(key="history-header") {
                Column(Modifier.fillMaxWidth().heightIn(min=32.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                    if(history?.optBoolean("hasEarlier")==true){
                        if(model.loadingHistory)Row(verticalAlignment=Alignment.CenterVertically){CircularProgressIndicator(Modifier.size(14.dp),strokeWidth=2.dp);Spacer(Modifier.width(8.dp));Text("正在加载历史…",fontSize=12.sp)}
                        else TextButton(onClick={loadHistory()},enabled=model.connected){Text(if(model.historyError!=null)"加载失败，点击重试"else"向上滚动加载更早记录",fontSize=12.sp)}
                        model.historyError?.let{Text(it,fontSize=12.sp,color=MaterialTheme.colorScheme.error)}
                    }else if(messages.isNotEmpty() && snapshot?.optBoolean("historyComplete")==true)Text("已到最早记录",fontSize=12.sp,color=PocketPalette.muted)
                    if(history?.optBoolean("hasEarlier")==true)Text("已显示 ${messages.size} / ${history?.optInt("total")} 条记录",fontSize=12.sp,color=PocketPalette.muted)
                    if(snapshot?.optBoolean("historyLimited")==true)Text("对话较大，仅显示近期记录或摘要。更早的内容请在电脑查看。",fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    else if(snapshot?.optBoolean("historyComplete")!=true)Text("完整历史尚未同步，返回后重新进入可重试。",fontSize=12.sp,color=MaterialTheme.colorScheme.error)
                    if(snapshot?.optString("source")=="desktop-history-summary")Text("当前仅取得摘要，实时记录暂不可用。",fontSize=12.sp,color=MaterialTheme.colorScheme.error)
                }
            }
            if(emptyChat)item(key="empty-chat"){EmptyState(if(model.loadingThread)"正在读取对话" else "暂无消息",if(model.connected)"发送指令，交给电脑上的 Codex。" else "连接后会读取最新内容。")}
            blocks.forEachIndexed{index,block->
                val newTurn=index>0 && blocks[index-1].records.last().optString("turnId")!=block.records.first().optString("turnId")
                if(block.execution && block!==inlineGroup)item(key=block.key){
                    // Prepending an older page must not change the header's offset inside its lazy row.
                    Spacer(Modifier.height(8.dp))
                    ExecutionGroupHeader(block.records,expanded(block)){
                        followLatest=false
                        toggleGroup(block)
                    }
                }
                // Expanded records remain independent lazy rows, including very long tool runs.
                if(!block.execution||expanded(block))items(block.records,key={"message:"+it.optString("turnId")+":"+it.optString("id")}){message->
                    val gap=when{
                        index==0 && !historyNotice -> 0.dp
                        block===inlineGroup && message===block.records.first() -> 12.dp
                        block.execution -> 0.dp
                        newTurn -> 20.dp
                        message in firstReplies -> 16.dp
                        else -> 8.dp
                    }
                    Column(Modifier.padding(top=gap),verticalArrangement=Arrangement.spacedBy(8.dp)){
                        model.locatedSearchResult?.takeIf{it.optString("key")==messageKey(message)}?.let{hit->SearchLocationNotice(hit,model::showSearchOriginal,model::clearSearchLocation)}
                        val onLink=if(message.optString("role")=="assistant")model::openAssistantLink else model::openLink
                        MessageCard(message,onLink,onDetail={mode->model.showMessage(message,mode)},onRelated=model::openAgentThread,imageSupport=MarkdownImageSupport("${model.profile?.optString("hostId")}:${thread.optString("id")}:${model.connected}",model::inlineImageBitmap,model::openLink),onCodeInteraction={followLatest=false},
                            showAuthor=message in firstReplies,
                            timelineStart=message===block.records.first(),
                            timelineEnd=message===block.records.last() && !(block===liveGroup && adjacentApproval && !showArtifacts),
                            waitingForDesktop=waitingForDesktop,
                            queueControls={QueueControls(model,message,activeId){focus.clearFocus();prompt=it}},
                            images={
                                val pictures=message.displayImages(artifacts)
                                if(message.optString("type")=="queuedUserMessage"){
                                    val unavailable=message.optInt("queueImageCount")-pictures.size
                                    if(unavailable>0)Text("$unavailable 张排队图片仅可在电脑查看",Modifier.padding(bottom=6.dp),style=MaterialTheme.typography.labelMedium)
                                }
                                if(message.isImageTool() && pictures.isEmpty())Text("图片不可用或不在项目授权范围内，请在电脑查看。",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                else MessageImages(pictures,model.connected,model::attachmentBitmap){picture->
                                    focus.clearFocus();model.preview(picture);model.expandPreview(true)
                                }
                                if(!message.isImageTool())MessageFiles(message.optJSONArray("attachments").objects(),model.connected,model::preview)
                            })
                        if(message===delivered && message.optString("type")!="queuedUserMessage")ReceiptLine("电脑已接收")
                    }
                }
            }
            if(hasLater)item(key="history-footer"){
                Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally){
                    TextButton(onClick={loadHistory(false)},enabled=model.connected&&!model.loadingHistory){Text(if(model.loadingHistory)"正在加载历史…"else if(model.historyError!=null)"加载失败，点击重试"else"继续加载后面的记录")}
                    model.historyError?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=12.sp)}
                    TextButton(onClick=model::loadLatest,enabled=model.connected&&!model.loadingHistory){Text("回到最新消息")}
                }
            }
            if(!hasLater&&showArtifacts)item(key="artifacts"){
                Spacer(Modifier.height(8.dp))
                key(thread.optString("id")){ChatDeliverables(artifacts,changes,model.connected,onPreview={file->focus.clearFocus();model.preview(file)},onAll={focus.clearFocus();showResults=true},onExpanded={followLatest=false;revealDeliverables=true})}
            }
            if(!browserFullscreen&&!hasLater && currentRequest!=null)item(key="approval:"+currentRequest.optString("id")){
                Column{
                    if(requests.size>1)RequestPicker(requests,currentRequest){ requestId=it;revealPending() }
                    key(currentRequest.optString("method"),currentRequest.optString("requestVersion"),
                        snapshot?.optString("streamId"),currentRequest.optJSONObject("params")?.toString()){
                        if(terminalPending)CommandApprovalNode(currentRequest,
                            connectedToSteps=adjacentApproval && !showArtifacts && liveGroup!=null && expanded(liveGroup),
                            expanded=inlineGroup?.let{expanded(it)},
                            onToggle={inlineGroup?.let{followLatest=false;toggleGroup(it)}})
                        else Spacer(Modifier.height(8.dp))
                        ApprovalCard(currentRequest,model)
                    }
                }
            }
            if(!hasLater&&showProgress)item(key="task-progress"){
                Spacer(Modifier.height(8.dp))
                when {
                    shownPause!=null -> {
                        val nextStep=when {
                            queued -> "请在电脑的原对话中启动排队消息。"
                            stoppedId==null && shownPause==TaskPause.UNCERTAIN -> "请先刷新，确认任务是否还在运行。"
                            stoppedId==null -> "桌面应用已退出。恢复跨端同步后请刷新。"
                            continueOnComputer -> "请在电脑的原对话中继续。"
                            queueUnavailable -> "正在核对排队消息，也可以在电脑上继续。"
                            hasContent || model.referencesFor().isNotEmpty() -> "草稿已保留。你可以直接发送补充说明，或清空输入后继续任务。"
                            shownPause==TaskPause.EXIT -> "退出时任务未完成。在原对话发送「继续」吗？"
                            else -> "要在原对话发送「继续」吗？"
                        }
                        StoppedTask(shownPause,snapshot?.optJSONObject("stoppedTurn")?.takeIf{it.optString("id")==stoppedId}?.optLong("durationMs",-1L),
                            nextStep,pauseCollapsed,{pauseCollapsed=it},
                            canAct=if(allowContinue)canContinue else !model.loadingThread && !model.loadingHistory && !model.busy,
                            onContinue=if(allowContinue && stoppedId!=null)({model.continueTurn(stoppedId)})else null,
                            onRefresh={model.refreshSelectedSnapshot(force=true)})
                    }
                    accepted && model.connected && model.chatSyncIssue==null -> Text("已发送“继续”，等待电脑处理。",fontSize=13.sp,color=PocketPalette.muted)
                    else -> LiveTaskProgress(activity,model.connected,model.chatSyncIssue,messages,activeId){model.refreshSelectedSnapshot(force=true)}
                }
            }
            if(!hasLater&&taskFailed)item(key="task-error"){TaskErrorCard(taskError){message->model.showMessage(message,if(message.optBoolean("hasDetail"))"detail"else"text")}}
            if(!hasLater && showReceipt)item(key="send-receipt"){
                when{
                    pendingMessage!=null->ReceiptLine("送达待核对，暂勿重发",pending=true)
                    receipt?.rejected==true->ReceiptLine("未发送",rejected=true)
                    receipt?.queued==true->ReceiptLine(if(waitingForDesktop)"已交给电脑，等待原对话接收" else "已加入电脑队列",pending=true)
                    else->ReceiptLine("电脑已接收")
                }
            }

        }
            if(messages.isNotEmpty()&&requests.isEmpty()&&(hasLater||(!followLatest&&!followBottom)))SmallFloatingActionButton(onClick={if(hasLater)model.loadLatest()else{followLatest=true;chatScope.launch{list.animateScrollToItem((list.layoutInfo.totalItemsCount-1).coerceAtLeast(0))}}},modifier=Modifier.align(Alignment.BottomEnd).padding(12.dp).size(48.dp).semantics{contentDescription="跳到最新"},containerColor=PocketPalette.lavender,contentColor=MaterialTheme.colorScheme.primary,shape=MaterialTheme.shapes.medium){
                PocketIcon("下拉",Modifier.size(20.dp))
            }
        }
        snackbar?.let{SnackbarHost(it,Modifier.fillMaxWidth().padding(horizontal=14.dp))}
        if(!editingAddress&&!browserFullscreen&&!mediaFullscreen)Column(Modifier.fillMaxWidth()){

            if (requests.isNotEmpty() && !pendingInView && !model.loadingThread && !focusPendingAction &&
                !jumpToPending && !(previewExpanded && model.previewKind != null)) {
                FilledTonalButton(
                    onClick = ::revealPending, shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(min = 48.dp)
                ) {
                    Text("查看待处理（${requests.size}）")
                    PocketIcon("下拉", Modifier.size(16.dp))
                }
            }
            PendingCard(model,compact=true,includeConnection=true)
            if(approvalNotSynced && model.pendingOperation==null)ApprovalSyncNotice(!model.loadingHistory && !model.busy){
                focus.clearFocus()
                if(hasLater)model.loadLatest() else model.refreshSelectedSnapshot(force=true)
            }
            FileMentionSuggestions(model){tools="files"}
            OutgoingImageStrip(model,thread.getString("id"))
            OutgoingFileStrip(model,thread.getString("id"))
            if(model.referencesFor().isNotEmpty())Row(Modifier.horizontalScroll(rememberScrollState())){model.referencesFor().forEach{path->InputChip(true,{model.removeReference(path)},label={Text("@$path ×",fontSize=12.sp)})}}
            model.imageStatus?.let{Text(it,fontSize=12.sp,color=MaterialTheme.colorScheme.primary)}
            Column(Modifier.padding(horizontal=14.dp).padding(top=2.dp,bottom=if(keyboardOpen)4.dp else 18.dp)){
                if(!keyboardOpen)Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    Box(Modifier.weight(1f)){
                        ComposerSettings(settings,model.canEditSettings){section->focus.clearFocus();settingsSection=section;showSettings=true}
                    }
                    if(model.showContextUsage)key(model.profile?.optString("hostId"),threadIdentity(thread)){
                        val current=snapshot?.takeIf{it.optJSONObject("thread")?.let(::threadIdentity)==threadIdentity(thread)}
                        ChatContextUsage(current?.optJSONObject("tokenUsage"),model.connected && model.chatSyncIssue==null){
                            model.toggleContextUsage()
                        }
                    }
                    if(petSetting(PetOptions.IN_APP))ConversationPet(model,activity,hasLater)
                }
                if(model.currentSettings?.active == true && !showSettings)
                    Text("正在核对本对话的设置，完成后可发送",Modifier.padding(start=10.dp,bottom=4.dp),
                        fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                if(model.connected && model.pendingOperation==null && !model.busy && !model.loadingThread){
                    when{
                        archived -> Row(Modifier.fillMaxWidth().padding(start=10.dp),verticalAlignment=Alignment.CenterVertically){
                            Text(threadManagementLabel(thread) ?: "对话已归档，恢复后可继续",
                                Modifier.weight(1f).testTag("chat-send-access"),fontSize=13.sp)
                            TextButton(onClick={model.manageThread(thread,"unarchive")},enabled=archiveBlock==null,
                                modifier=Modifier.heightIn(min=48.dp)){ Text("恢复对话") }
                        }
                        readOnly || (sendAccess == ChatSendAccess.REFUSED && modes.isEmpty() && !expiredChoice && !queueBlocked) ->
                        Row(Modifier.fillMaxWidth().padding(start=10.dp),verticalAlignment=Alignment.CenterVertically){
                            Text(sendAccess.label,Modifier.weight(1f).testTag("chat-send-access"),fontSize=13.sp)
                            TextButton(onClick={model.refreshSelectedSnapshot(force=true)},enabled=!model.loadingHistory,modifier=Modifier.heightIn(min=48.dp)){Text("刷新对话")}
                        }
                        !hasContent && (sendAccess==ChatSendAccess.DIRECT || queueBlocked)->Unit
                        expiredChoice->TextButton(onClick={pickedMode=null;pickedTurn=null},modifier=Modifier.heightIn(min=48.dp)){
                            Text("任务状态已变化，重新选择发送方式",style=MaterialTheme.typography.labelMedium)
                        }
                        queueBlocked->Text("手机排队已关闭，当前任务暂不支持引导。请等待结束或在更多中开启排队。",style=MaterialTheme.typography.labelMedium)
                        sendAccess!=ChatSendAccess.DIRECT && modes.isEmpty()->Text(sendAccess.label,Modifier.padding(start=10.dp,bottom=4.dp).testTag("chat-send-access"),fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        !hasContent->Unit
                        modes.size>1->Row(Modifier.fillMaxWidth().testTag("send-modes").liquidSelection(listOf(1f,1f)){modes.indexOf(mode).toFloat()}.padding(3.dp)){
                            modes.forEach{option->
                                Surface(onClick={pickedMode=option;pickedTurn=activeId},color=Color.Transparent,
                                    modifier=Modifier.weight(1f).heightIn(min=48.dp).semantics{selected=option==mode},shape=RoundedCornerShape(50)){
                                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Center){
                                        PocketIcon(if(option==SubmissionMode.QUEUE)"时钟"else"发送",Modifier.size(15.dp))
                                        Spacer(Modifier.width(6.dp));Text(option.label,style=MaterialTheme.typography.labelMedium,fontWeight=if(option==mode)FontWeight.SemiBold else FontWeight.Normal)
                                    }
                                }
                            }
                        }
                        activity==ThreadActivity.RUNNING->Text(mode?.label?:"由电脑决定补充或排队",Modifier.padding(start=12.dp,bottom=4.dp),style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(2.dp))
                Surface(modifier=Modifier.testTag("chat-composer").heightIn(min=64.dp).pocketShadow(RoundedCornerShape(32.dp)),shape=RoundedCornerShape(32.dp),
                    color=PocketWorkspaceColors.base,contentColor=PocketWorkspaceColors.ink,
                    border=BorderStroke(if(composerFocused)2.dp else 1.dp,if(composerFocused)PocketWorkspaceColors.accent else PocketWorkspaceColors.accent.copy(alpha=.16f))){
                    Row(Modifier.fillMaxWidth().padding(8.dp),horizontalArrangement=Arrangement.spacedBy(4.dp),verticalAlignment=Alignment.Bottom){
                        AttachmentPickerButton(model,thread.getString("id"),onReference={tools="files"})
                        BasicTextField(model.draft,{model.draft=it},textStyle=MaterialTheme.typography.bodyMedium.copy(fontSize=15.sp,lineHeight=22.sp,color=MaterialTheme.colorScheme.onSurface),cursorBrush=SolidColor(MaterialTheme.colorScheme.primary),
                            modifier=Modifier.weight(1f).heightIn(min=48.dp,max=136.dp).padding(vertical=6.dp).onFocusChanged{composerFocused=it.isFocused}.semantics{contentDescription="聊天输入框"},maxLines=5,decorationBox={inner->
                                Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.CenterStart){if(model.draft.isEmpty())Text("发送消息，或补充任务要求…",fontSize=15.sp,lineHeight=22.sp,color=PocketWorkspaceColors.muted,maxLines=2,overflow=TextOverflow.Ellipsis);inner()}
                            })
                        val empty=!hasContent && model.referencesFor().isEmpty()
                        val showStop=active && snapshot?.optBoolean("live",true)==true && model.chatSyncIssue==null && !hasLater
                        val stop=showStop && empty
                        val resume=shownPause!=null && !pauseCollapsed && stoppedId!=null && empty
                        val ready=model.connected&&!model.busy&&!model.checkingContinuation&&model.pendingOperation==null
                        val enabled=ready && ((hasContent && model.currentSettings?.active!=true && !readOnly && !expiredChoice && !queueBlocked) || stop || (resume && canContinue))
                        if (showStop && !empty) PocketAction("停止", enabled=ready) { model.stopTurn(activeId) }
                        val kind=when{stop->"停止";resume->"继续";else->"发送"}
                        val actionLabel=when{!resume->kind;continueOnComputer->"请在电脑上继续";queueUnavailable->"正在核对排队消息";else->"继续任务"}
                        val sendTouch=remember{androidx.compose.foundation.interaction.MutableInteractionSource()}
                        Surface(onClick={when{stop->model.stopTurn(activeId);resume->stoppedId?.let(model::continueTurn);else->model.sendDraft(model.draft,null,mode,pickedTurn?:activeId)}},enabled=enabled,interactionSource=sendTouch,
                            modifier=Modifier.size(48.dp).liquidPress(sendTouch).semantics{contentDescription=actionLabel},shape=RoundedCornerShape(24.dp),
                            color=when{resume&&enabled->MaterialTheme.colorScheme.onSurface;hasContent&&enabled->MaterialTheme.colorScheme.primary;else->PocketWorkspaceColors.accentFace},
                            contentColor=when{resume&&enabled->MaterialTheme.colorScheme.surface;hasContent&&enabled->MaterialTheme.colorScheme.onPrimary;else->PocketWorkspaceColors.accent.copy(alpha=if(enabled)1f else .45f)}){
                            Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
                                if(model.busy||model.checkingContinuation)CircularProgressIndicator(Modifier.size(17.dp),strokeWidth=1.5.dp)else PocketIcon(kind,Modifier.size(if(stop)25.dp else 21.dp))
                            }
                        }
                    }
                }
            }

        }
    }

    if(rename)RenameThreadDialog(model,thread){rename=false}
    if(deleting)DeleteThreadDialog(model,thread,deleteBlock){deleting=false}
    tools?.let{initial->ToolboxScreen(model,initial){tools=null}}
    if(showSettings)key(model.profile?.optString("hostId"),threadIdentity(thread)){ThreadSettingsSheet(model,settingsSection){showSettings=false}}
    if(showResults)ResultsDialog(model){showResults=false}
    if(model.chatSearch.open)ConversationSearchScreen(model)
    if(model.detailMessage!=null)MessageDetails(model)
}

@Composable internal fun ChatMenuAction(icon:String,label:String,enabled:Boolean=true,destructive:Boolean=false,supportingText:String?=null,onClick:()->Unit){
    val tint=when{
        !enabled->MaterialTheme.colorScheme.onSurfaceVariant
        destructive->MaterialTheme.colorScheme.error
        else->MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(onClick=onClick,enabled=enabled,color=Color.Transparent,shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)){
        Row(Modifier.padding(horizontal=12.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
            CompositionLocalProvider(LocalContentColor provides tint){PocketIcon(icon,Modifier.size(22.dp))}
            Spacer(Modifier.width(12.dp))
            Column {
                Text(label,fontSize=14.sp,color=if(destructive||!enabled)tint else LocalContentColor.current)
                supportingText?.let{Text(it,fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
            }
        }
    }
}

@Composable fun ArtifactRow(file:JSONObject,enabled:Boolean=true,onClick:()->Unit) {
    val available=enabled&&file.optBoolean("available",true)
    val kind=artifactType(file)
    Surface(onClick=onClick,enabled=available,color=Color.Transparent,shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().semantics{contentDescription="预览文件 ${file.optString("name")}"}) {
        Row(Modifier.heightIn(min=64.dp).padding(horizontal=12.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically){
            Surface(color=PocketPalette.subtle,contentColor=MaterialTheme.colorScheme.onSurfaceVariant,shape=RoundedCornerShape(8.dp),modifier=Modifier.size(32.dp)){Box(contentAlignment=Alignment.Center){PocketIcon(if(kind=="图片")"图片"else if(kind=="网页")"网页"else"文件",Modifier.size(19.dp))}}
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
                Text(file.optString("name").ifBlank{file.optString("path").substringAfterLast('/').ifBlank{"未命名文件"}},fontSize=13.sp,fontWeight=FontWeight.Medium,maxLines=2,overflow=TextOverflow.Ellipsis)
                Text(listOfNotNull(kind,artifactSize(file),if(!file.optBoolean("available",true))"文件不可用"else if(!enabled)"连接电脑后预览"else null).joinToString(" · "),fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(8.dp));Text(if(available)"预览"else if(!enabled)"待连接"else"不可用",fontSize=12.sp,color=if(available)MaterialTheme.colorScheme.primary else PocketPalette.muted)
        }
    }
}

fun permissionLabel(mode:String)=when(mode){"read-only"->"只读";"auto"->"工作区权限";"full-access"->"完全访问";"custom"->"自定义权限";else->"权限待核对"}
fun effortLabel(value:String)=when(value){"none"->"无";"minimal"->"最低";"low"->"低";"medium"->"中";"high"->"高";"xhigh"->"极高";"max"->"最大";"ultra"->"超高";"persistent"->"持续";else->"默认"}





@Composable fun MessageDetails(model:PocketModel) {
    val contentDensity=LocalDensity.current
    Dialog(onDismissRequest=model::closeMessage,properties=DialogProperties(usePlatformDefaultWidth=false)) {
        CompositionLocalProvider(LocalDensity provides contentDensity){
        Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.surface){Column(Modifier.statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(8.dp),verticalAlignment=Alignment.CenterVertically){PocketAction("返回","关闭记录详情",onClick=model::closeMessage);Text(model.detailMessage?.optString("title")?.ifBlank{"完整内容"}?:"完整内容",Modifier.weight(1f),fontWeight=FontWeight.SemiBold);Text(if(model.detailLocal)"手机已加载内容"else if(model.detailStartOffset>0)"命中位置"else if(model.detailDone)"已加载完整" else "分段加载",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
            if(model.detailStartOffset>0)Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically){Text("从命中附近开始，前面的内容未显示",Modifier.weight(1f),fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant);TextButton(onClick=model::readMessageFromStart,enabled=model.connected||(model.detailLocal&&model.detailDone)){Text("从头查看")}}
            if(model.detailLocal&&(model.detailMessage?.optBoolean("textComplete",true)==false||model.detailMessage?.optBoolean("sourceTruncated")==true))Text("当前只显示手机已加载的部分。",Modifier.padding(horizontal=16.dp,vertical=8.dp),fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
            LazyColumn(Modifier.weight(1f).testTag("message-detail-content"),contentPadding=PaddingValues(18.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                items(model.detailChunks){chunk->SelectionContainer{Text(highlightedOccurrences(chunk,model.detailSearchQuery),fontFamily=FontFamily.Monospace,fontSize=12.sp,lineHeight=19.sp)}}
                model.detailError?.let{item{Text(it,color=MaterialTheme.colorScheme.error,fontSize=13.sp)}}
            }
            if(!model.detailDone)Button(onClick=model::loadMoreMessage,enabled=!model.detailLoading&&model.connected,modifier=Modifier.fillMaxWidth().padding(16.dp)){Text(if(model.detailLoading)"正在读取…" else if(model.detailError!=null)"重试" else "继续加载完整内容")}
        }}
        }
    }
}

@Composable fun MarkdownText(text:String,modifier:Modifier=Modifier,imageSupport:MarkdownImageSupport?=null,onCodeInteraction:()->Unit={},fileCitations:Boolean=false,onLink:(String)->Unit={}){
    val colors=MaterialTheme.colorScheme;val context=LocalContext.current
    val bubbleBorder=PocketPalette.bubbleBorder
    val linkCallback by rememberUpdatedState(onLink)
    fun argb(c:Color)=android.graphics.Color.argb((c.alpha*255).toInt(),(c.red*255).toInt(),(c.green*255).toInt(),(c.blue*255).toInt())
    val markwon=remember(context,colors,bubbleBorder){Markwon.builder(context).usePlugin(io.noties.markwon.linkify.LinkifyPlugin.create(android.text.util.Linkify.WEB_URLS)).usePlugin(object:AbstractMarkwonPlugin(){
        override fun configureConfiguration(builder:MarkwonConfiguration.Builder){builder.linkResolver{_,link->linkCallback(link)}}
        override fun configureTheme(builder:io.noties.markwon.core.MarkwonTheme.Builder){builder.linkColor(argb(colors.primary)).codeBackgroundColor(0x01FFFFFF).codeBlockBackgroundColor(argb(colors.surfaceVariant))
            .blockQuoteColor(argb(bubbleBorder)).blockQuoteWidth((2*context.resources.displayMetrics.density).toInt()).blockMargin((12*context.resources.displayMetrics.density).toInt())}
        override fun configureParser(builder:org.commonmark.parser.Parser.Builder){builder.extensions(listOf(org.commonmark.ext.gfm.tables.TablesExtension.create()))}
        override fun configureVisitor(builder:io.noties.markwon.MarkwonVisitor.Builder){
            builder.on(org.commonmark.node.Image::class.java){visitor,node->
                val start=visitor.length()
                val label=node.title?.takeIf{it.isNotBlank()}?:buildString{
                    fun collect(child:org.commonmark.node.Node?){var current=child;while(current!=null){if(current is org.commonmark.node.Text)append(current.literal);collect(current.firstChild);current=current.next}}
                    collect(node.firstChild)
                }.ifBlank{"对话图片"}
                visitor.builder().append("[图片：$label]")
                visitor.builder().setSpan(MarkdownImageSource(node.destination,label),start,visitor.length())
            }
            // The stock table drawing plugin consumes cell text. Our table has
            // separate native cells, so render only each cell's inline children.
            builder.on(org.commonmark.ext.gfm.tables.TableCell::class.java){visitor,node->visitor.visitChildren(node)}
            builder.blockHandler(object:io.noties.markwon.BlockHandlerDef(){
                override fun blockEnd(visitor:io.noties.markwon.MarkwonVisitor,node:org.commonmark.node.Node){
                    if(visitor.hasNext(node)){
                        visitor.ensureNewLine();val start=visitor.length();visitor.forceNewLine()
                        val gap=android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,14f,context.resources.displayMetrics).toInt()
                        visitor.builder().setSpan(android.text.style.LineHeightSpan.Standard(gap),start,visitor.length())
                    }
                }
            })
        }
        override fun configureSpansFactory(builder:io.noties.markwon.MarkwonSpansFactory.Builder){
            builder.appendFactory(org.commonmark.node.BlockQuote::class.java){_,_->arrayOf<Any>(android.text.style.RelativeSizeSpan(.87f),android.text.style.ForegroundColorSpan(argb(colors.onSurfaceVariant)),android.text.style.LineHeightSpan.Standard(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,20f,context.resources.displayMetrics).toInt()))}
        }
    }).build()}
    val parts=remember(markwon,text,fileCitations){markdownParts(markwon,text,fileCitations)}
    Column(modifier,verticalArrangement=Arrangement.spacedBy(8.dp)){
        var codeOrdinal=0
        var fileOrdinal=0
        parts.forEach{part->when(part){
            is MarkdownPart.Prose->MarkdownSpanned(part.content,argb(colors.onSurface),argb(colors.primary),imageSupport=imageSupport)
            is MarkdownPart.Grid->MarkdownTable(part.table,argb(colors.onSurface),argb(colors.primary),imageSupport)
            is MarkdownPart.Code->{val ordinal=codeOrdinal++;key("code:$ordinal"){MarkdownCodeBlock(part.text,part.language,ordinal,onCodeInteraction)}}
            is MarkdownPart.Citation->FileCitationRow(part,fileOrdinal++,onLink)
        }}
    }
}

@Composable private fun ReceiptLine(label:String,pending:Boolean=false,rejected:Boolean=false){
    val tint=when{rejected->MaterialTheme.colorScheme.error;pending->MaterialTheme.colorScheme.tertiary;else->MaterialTheme.colorScheme.onSurfaceVariant}
    Row(Modifier.fillMaxWidth().testTag("send-receipt"),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.End){
        CompositionLocalProvider(LocalContentColor provides tint){PocketIcon(when{rejected->"关闭";pending->"时钟";else->"检查"},Modifier.size(14.dp))}
        Spacer(Modifier.width(5.dp));Text(label,color=tint,style=MaterialTheme.typography.bodySmall)
    }
}

@Composable private fun RequestPicker(requests:List<JSONObject>,current:JSONObject,onSelect:(String)->Unit){
    var expanded by remember{mutableStateOf(false)}
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        Text("第 ${requests.indexOf(current)+1} 条，共 ${requests.size} 条",Modifier.weight(1f),style=MaterialTheme.typography.labelLarge)
        TextButton(onClick={expanded=true},modifier=Modifier.heightIn(min=48.dp)){
            Text("全部请求");Spacer(Modifier.width(4.dp));PocketIcon("下拉",Modifier.size(16.dp))
        }
    }
    if(expanded)AlertDialog(onDismissRequest={expanded=false},title={Text("待处理请求")},text={
        LazyColumn(Modifier.fillMaxWidth().heightIn(max=400.dp)){
            items(requests.size){i->
                val request=requests[i];val params=request.optJSONObject("params")
                val summary=listOf(params?.optString("command"),params?.optJSONArray("questions")?.optJSONObject(0)?.optString("question"),params?.optString("reason"),params?.optString("message"))
                    .firstOrNull{!it.isNullOrBlank() && it!="null"}?:if(isApprovalRequest(request))"授权请求"else"等待回答"
                Row(Modifier.fillMaxWidth().clickable{expanded=false;onSelect(request.optString("id"))}.semantics{selected=request===current}.heightIn(min=56.dp).padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
                    Text("${i+1}.",Modifier.widthIn(min=28.dp),style=MaterialTheme.typography.labelMedium)
                    Text(summary,Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium,maxLines=2,overflow=TextOverflow.Ellipsis)
                    if(request===current)PocketIcon("检查",Modifier.size(18.dp))
                }
            }
        }
    },confirmButton={TextButton(onClick={expanded=false}){Text("返回")}})
}

@Composable fun ApprovalCard(request:JSONObject,model:PocketModel) {
    if(request.optString("method") in listOf("item/permissions/requestApproval","mcpServer/elicitation/request")){ExtendedApprovalCard(request,model);return}
    val method=request.optString("method");val params=request.optJSONObject("params")?:JSONObject()
    val question=method=="item/tool/requestUserInput"
    val supported=question||method=="item/fileChange/requestApproval"
    var details by remember(request.optString("id")){mutableStateOf(false)}
    if(method=="item/commandExecution/requestApproval"){
        CommandApprovalPreview(request,model){details=true}
        if(details)CommandApprovalDetails(request,model){details=false}
        return
    }
    val enabled=model.canRespond(request)
    Surface(color=MaterialTheme.colorScheme.surface,shape=MaterialTheme.shapes.medium,border=BorderStroke(1.dp,MaterialTheme.colorScheme.primary.copy(alpha=.30f)),modifier=Modifier.fillMaxWidth()){
        Column(Modifier.padding(horizontal=14.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            val command=params.opt("command") as? String
            val summary=if(question)params.optJSONArray("questions").objects().firstOrNull()?.optString("question").orEmpty()
                else command?.takeIf{it.isNotBlank()} ?: (params.opt("reason") as? String).orEmpty()
            val offered=approvalDecisions(request)
            Row(verticalAlignment=Alignment.CenterVertically){
                Surface(Modifier.size(20.dp),color=MaterialTheme.colorScheme.tertiaryContainer,contentColor=MaterialTheme.colorScheme.tertiary,shape=RoundedCornerShape(6.dp)){
                    Box(contentAlignment=Alignment.Center){PocketIcon("权限",Modifier.size(13.dp))}
                }
                Spacer(Modifier.width(8.dp));Text(if(question)"Codex 需要你的回答"else"请求在电脑执行"+if(method=="item/fileChange/requestApproval")"文件修改"else"终端命令",Modifier.weight(1f),fontWeight=FontWeight.SemiBold,fontSize=14.sp,lineHeight=20.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                if(!supported)TextButton(onClick={details=true},modifier=Modifier.heightIn(min=48.dp),contentPadding=PaddingValues(horizontal=8.dp,vertical=0.dp)){Text("查看详情",fontSize=12.sp)}
                else Surface(color=MaterialTheme.colorScheme.tertiaryContainer,contentColor=MaterialTheme.colorScheme.onTertiaryContainer,shape=RoundedCornerShape(8.dp),border=BorderStroke(1.dp,MaterialTheme.colorScheme.tertiary.copy(alpha=.25f))){Text(if(question)"待回答"else"待审批",Modifier.padding(horizontal=8.dp,vertical=3.dp),fontSize=12.sp,lineHeight=16.sp,fontWeight=FontWeight.SemiBold)}
            }
            if(summary.isNotBlank())Surface(color=PocketPalette.subtle,shape=RoundedCornerShape(10.dp),border=BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant)){
                SelectionContainer{Text(summary,Modifier.fillMaxWidth().padding(horizontal=10.dp,vertical=8.dp),fontSize=13.sp,lineHeight=18.sp,maxLines=3,overflow=TextOverflow.Ellipsis,fontFamily=if(question)FontFamily.SansSerif else FontFamily.Monospace)}
            }
            Row(verticalAlignment=Alignment.CenterVertically){
                val cwd=params.optString("cwd").takeIf{it.isNotBlank()&&it!="null"}
                Text(cwd?.let{"目录：$it"}?:"${model.profile?.computerName()?:"电脑"} · 等待你的决定",Modifier.weight(1f),fontSize=12.sp,lineHeight=16.sp,color=PocketPalette.muted,maxLines=2,overflow=TextOverflow.Ellipsis)
            }
            if(!supported)Text("此类授权请在电脑处理。",fontSize=12.sp)
            else if(question)Button(onClick={details=true},enabled=enabled,shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)){Text("回答问题")}
            else Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                if("decline" in offered)OutlinedButton(onClick={model.approve(request,"decline")},enabled=enabled,shape=RoundedCornerShape(12.dp),contentPadding=PaddingValues(6.dp),colors=ButtonDefaults.outlinedButtonColors(containerColor=PocketPalette.subtle,contentColor=MaterialTheme.colorScheme.onSurfaceVariant),border=BorderStroke(1.dp,PocketPalette.inputBorder),modifier=Modifier.weight(1f).heightIn(min=48.dp)){
                    PocketIcon("关闭",Modifier.size(15.dp));Spacer(Modifier.width(6.dp));Text("拒绝执行",fontSize=14.sp)
                }
                Button(onClick={details=true},shape=RoundedCornerShape(12.dp),contentPadding=PaddingValues(6.dp),modifier=Modifier.weight(1f).heightIn(min=48.dp)){
                    Text(if(!enabled||"accept" !in offered)"查看详情"else"查看并审批")
                }
            }
        }
    }

    if(details) {
        var answers by remember(request.optString("id")){mutableStateOf(mapOf<String,String>())}
        Dialog(onDismissRequest={details=false},properties=DialogProperties(usePlatformDefaultWidth=false)) {
            Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.surface) {
                Column(Modifier.statusBarsPadding().navigationBarsPadding().imePadding().padding(20.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically){Text(if(question)"回答 Codex" else "审批详情",fontSize=22.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f));PocketAction("关闭"){details=false}}
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical=18.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
                        if(question)params.optJSONArray("questions").objects().forEach{q->
                            val id=q.getString("id");Text(q.optString("question"),fontWeight=FontWeight.Medium)
                            q.optJSONArray("options").objects().forEach{o->FilterChip(selected=answers[id]==o.optString("label"),onClick={answers=answers+(id to o.optString("label"))},label={Column{Text(o.optString("label"));val d=o.optString("description");if(d.isNotBlank())Text(d,fontSize=12.sp)}})}
                            OutlinedTextField(answers[id].orEmpty(),{answers=answers+(id to it)},label={Text("回答")},modifier=Modifier.fillMaxWidth(),visualTransformation=if(q.optBoolean("isSecret"))PasswordVisualTransformation()else VisualTransformation.None)
                        }else {
                            val command=params.optString("command");if(command.isNotBlank()&&!params.isNull("command")){Text("命令",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant);SelectionContainer{Text(command,fontFamily=FontFamily.Monospace,fontSize=13.sp,lineHeight=21.sp)}}
                            val reason=params.optString("reason");if(reason.isNotBlank()&&reason!="null")Text(reason,fontSize=14.sp)
                            if(!params.isNull("cwd")){Text("工作目录",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant);SelectionContainer{Text(params.optString("cwd"),fontSize=12.sp)}}
                            if(method=="item/fileChange/requestApproval"){
                                Text("文件修改请求",style=MaterialTheme.typography.labelLarge)
                                SelectionContainer{Text(params.toString(2),fontFamily=FontFamily.Monospace,fontSize=12.sp)}
                            }
                            if(supported)ApprovalDecisionList(request,model){details=false}
                            else Text("此类授权请在电脑处理。")
                        }
                    }
                    if(question)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        Button(onClick={val response=JSONObject();answers.forEach{(id,value)->response.put(id,JSONObject().put("answers",org.json.JSONArray().put(value)))};model.approve(request,"answer",response);details=false},enabled=enabled&&params.optJSONArray("questions").objects().all{answers[it.optString("id")]?.isNotBlank()==true},modifier=Modifier.fillMaxWidth()){Text("提交回答")}
                    }
                }
            }
        }
    }
}

@Composable fun ResultsDialog(model:PocketModel,onDismiss:()->Unit){
    Dialog(onDismissRequest=onDismiss,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background){
            Column(Modifier.statusBarsPadding().navigationBarsPadding()){
                Row(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
                    PocketAction("返回","关闭交付文件",onClick=onDismiss)
                    Text("交付与修改",Modifier.weight(1f),fontSize=18.sp,fontWeight=FontWeight.SemiBold)
                }
                HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
                LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(18.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                    val artifacts=model.snapshot?.optJSONArray("artifacts").objects()
                    item{Text("交付文件",fontWeight=FontWeight.SemiBold,fontSize=14.sp)}
                    if(artifacts.isEmpty())item{EmptyState("暂无交付文件","当前对话可访问的文件和图片会显示在这里。")}
                    items(artifacts){file->
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                            Box(Modifier.weight(1f)){ArtifactRow(file,enabled=model.connected){onDismiss();model.preview(file)}}
                            TextButton(onClick={model.download(file)},enabled=model.connected&&file.optBoolean("available",true)&&model.downloadStatus==null){Text("保存到手机",fontSize=13.sp)}
                        }
                    }
                    model.downloadStatus?.let{item{Text(it,fontSize=12.sp,color=MaterialTheme.colorScheme.primary)}}
                    val diffs=model.snapshot?.optJSONArray("messages").objects().filter{it.optString("type") in listOf("fileChange","turnDiff")}
                    item{Text("代码修改",Modifier.padding(top=12.dp),fontWeight=FontWeight.SemiBold,fontSize=14.sp)}
                    if(diffs.isEmpty())item{Text("已加载的记录中暂无代码修改；可在对话顶部加载更早记录。",fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                    items(diffs){diff->MessageCard(diff,model::openLink,onDetail={mode->onDismiss();model.showMessage(diff,mode)})}
                    model.error?.let{item{Text(it,color=MaterialTheme.colorScheme.error,fontSize=13.sp)}}
                }
            }
        }
    }
}

@Composable fun PairingWaiting(model:PocketModel) {
    Column(Modifier.fillMaxWidth().padding(28.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(18.dp)) {
        Spacer(Modifier.height(36.dp))
        if(model.error==null)CircularProgressIndicator(Modifier.size(38.dp),strokeWidth=3.dp)
        Text(if(model.error==null)"配对中，等待电脑确认"else"配对尚未完成",fontSize=21.sp,fontWeight=FontWeight.SemiBold)
        Text(model.profile?.computerName().orEmpty(),color=MaterialTheme.colorScheme.onSurfaceVariant)
        Text(if(model.error==null)"请在电脑连接器中点击「允许连接」。确认后会自动打开工作空间。"else"可返回电脑更新二维码，然后重新扫码。",fontSize=14.sp,lineHeight=23.sp)
        if(model.status.contains("网络"))Text(model.status,fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick=model::cancelPairing){Text("取消配对")}
    }
}
