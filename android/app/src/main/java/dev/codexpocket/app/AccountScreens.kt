package dev.codexpocket.app

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun accountStateLabel(value:String)=when(value){"active"->"正常使用";"pending"->"等待审批";"rejected"->"申请未通过";"disabled"->"账号已停用";"expired"->"使用已到期";else->"待验证"}
fun accountDate(value:Long)=SimpleDateFormat("yyyy-MM-dd",Locale.getDefault()).format(Date(value))

@Composable fun ConnectionMethodEntry(onClick:()->Unit,enabled:Boolean=true,mode:String?=null){
    val icon=when(mode){"局域网直连"->"局域网";"自建中继"->"中继";else->"网页"}
    SettingsRow("选择连接方式",mode?.let{"当前使用$it"}?:"公网、局域网或自建中继",icon,enabled=enabled,onClick=onClick)
}

@Composable fun AccountGate(account:AccountModel,onBack:(()->Unit)?=null){
    var register by rememberSaveable(account.loggedIn){mutableStateOf(false)}
    var username by remember(account.loggedIn,account.lastUsername){mutableStateOf(account.lastUsername)}
    var password by remember(account.loggedIn){mutableStateOf("")}
    var displayName by rememberSaveable{mutableStateOf("")};var reason by rememberSaveable{mutableStateOf("")}
    var submitted by remember{mutableStateOf(false)}
    val passwordError=if(password.isNotEmpty()||register&&submitted)accountPasswordError(password)else null
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()){
        onBack?.let{ConnectionSetupHeader("公网连接",it)}
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
        Text("默认公网服务",fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        if(account.loggedIn){
            account.error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
            account.notice?.let{Text(it,color=MaterialTheme.colorScheme.primary)}
            val user=account.user
            Text(user?.optString("displayName").orEmpty(),fontSize=21.sp,fontWeight=FontWeight.SemiBold)
            Text(if(!account.verified)"正在验证账号，请保持网络连接"else accountStateLabel(user?.optString("accessState").orEmpty()),fontSize=18.sp)
            user?.optString("rejectionReason")?.takeIf{it.isNotBlank()}?.let{Text("管理员说明：$it")}
            Text("账号批准后即可扫码添加电脑，配对还需在电脑上确认。",fontSize=14.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick=account::refresh,enabled=!account.busy,modifier=Modifier.fillMaxWidth().heightIn(min=50.dp)){Text(if(account.busy)"正在检查…"else"检查审批状态")}
            if(user?.optString("accessState") in listOf("rejected","expired")){
                OutlinedTextField(reason,{reason=it},label={Text("重新申请说明")},modifier=Modifier.fillMaxWidth(),minLines=3)
                OutlinedButton(onClick={account.apply(reason)},enabled=!account.busy&&reason.isNotBlank(),modifier=Modifier.fillMaxWidth()){Text("重新提交申请")}
            }
            TextButton(onClick=account::logout,enabled=!account.busy){Text("退出账号")}
        }else{
            Text(if(register)"申请使用"else"登录 Codex Pocket",style=MaterialTheme.typography.titleLarge)
            if(account.needsLogin&&!register){
                Text("登录已失效，请重新输入密码。使用原账号登录后，可以继续使用本机保留的配对和草稿。",
                    style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedTextField(username,{username=it.take(32);account.clearRecovery()},enabled=!account.busy,label={Text("登录账号")},isError=username.isNotEmpty()&&username.length<3,supportingText=if(register||username.isNotEmpty()&&username.length<3){{Text("3–32 位字母、数字、点、短横线或下划线，以字母或数字开头")}}else null,singleLine=true,modifier=Modifier.fillMaxWidth().semantics{contentType=if(register)ContentType.NewUsername else ContentType.Username})
            OutlinedTextField(password,{password=it;account.clearRecovery()},enabled=!account.busy,label={Text("密码")},isError=passwordError!=null,supportingText=if(register||passwordError!=null){{Text(passwordError?:"密码需要 10–128 个字符，无需强制组合大小写、数字或符号",modifier=Modifier.testTag("account-password-hint"))}}else null,visualTransformation=PasswordVisualTransformation(),singleLine=true,modifier=Modifier.fillMaxWidth().semantics{contentType=if(register)ContentType.NewPassword else ContentType.Password})
            if(register){
                OutlinedTextField(displayName,{displayName=it.take(60)},label={Text("你的称呼")},singleLine=true,modifier=Modifier.fillMaxWidth())
                OutlinedTextField(reason,{reason=it.take(500)},label={Text("申请说明")},placeholder={Text("告诉管理员你希望如何使用")},minLines=3,modifier=Modifier.fillMaxWidth())
            }
            account.error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
            account.notice?.let{Text(it,color=MaterialTheme.colorScheme.primary)}
            val recovery=account.phoneRecovery?.takeIf{!register&&username.isNotBlank()&&password.isNotEmpty()}
            if(recovery!=null)PhoneRecoveryOptions(recovery,account.busy,{account.requestRecovery(username,password,it)},account::cancelRecovery)
            PocketPrimaryButton(onClick={if(register){submitted=true;account.register(username,password,displayName,reason)}else account.login(username,password)},enabled=!account.busy&&(register||(username.length>=3&&password.length in 10..128)),modifier=Modifier.fillMaxWidth().heightIn(min=52.dp)){Text(if(account.busy)"正在处理…"else if(register)"提交申请" else if(recovery?.has("request")==true)"确认后登录" else if(recovery!=null)"重新登录" else "登录")}
            TextButton(onClick={
                if(!register){username="";password=""}
                else if(!submitted||account.notice==null){username=account.lastUsername;password=""}
                register=!register;submitted=false;account.clearRecovery()
            },enabled=!account.busy,modifier=Modifier.fillMaxWidth()){Text(if(register)"已有账号，前往登录"else"没有账号，申请使用")}
            if(register)Text("首次申请由当前服务的管理员批准。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ContactEntry(account)
        UpdateEntry()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable fun AccountSettings(account:AccountModel,onAdmin:()->Unit,onUsers:()->Unit=onAdmin){
    var logout by remember{mutableStateOf(false)};var password by remember{mutableStateOf(false)}
    val user=account.user;val context=LocalContext.current
    val colors=MaterialTheme.colorScheme
    // Opening the system picker temporarily clears verification in onStop.
    // Keep the editor registered; AccountModel and the service still authorize every write.
    val admin=account.loggedIn&&user?.optString("role")=="admin"&&user.optString("accessState")=="active"
    SettingsHeading(if(admin)"账号与管理"else"账号与安全")
    SettingsList{
        Row(Modifier.fillMaxWidth().background(colors.primaryContainer.copy(alpha=.35f)).padding(14.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
            PocketIconTile("用户",Modifier.size(36.dp))
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                    Text("账号：${user?.optString("username").orEmpty()}",style=MaterialTheme.typography.titleMedium)
                    if(admin)Surface(shape=MaterialTheme.shapes.extraSmall,color=colors.primaryContainer){
                        Text("超级管理员",Modifier.padding(horizontal=7.dp,vertical=3.dp),style=MaterialTheme.typography.bodySmall,
                            color=colors.onPrimaryContainer,fontWeight=FontWeight.Medium)
                    }
                }
                Text("服务：${account.api.defaults.getString("relay")}",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                if(!admin)Text(if(user?.isNull("expiresAt")!=false)"未设置到期日"else"有效期至 ${accountDate(user.optLong("expiresAt"))}",
                    style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
            }
        }
        if(admin){
            val userSummary=when{
                !account.usersVerified->"查看用户列表与设备额度"
                account.usersLimited->"已加载 ${account.users.size} 个账号 · 查看设备额度"
                else->"${account.users.size} 个账号 · 查看设备额度"
            }
            val reviewSummary=if(account.usersVerified)"${account.pending} 个待审批申请 · ${account.alerts} 条未处理提醒" else "查看待审批申请与提醒"
            val needsReview=account.usersVerified&&(account.pending>0||account.alerts>0)
            SettingsRow("用户中心",userSummary,"用户组",onClick=onUsers)
            SettingsDivider()
            SettingsRow("管理中心",reviewSummary,"权限",tint=if(needsReview)colors.tertiary else pocketSuccess(),onClick=onAdmin)
            SettingsDivider()
            if(account.isAdmin){
                key(account,user?.optString("id")){UploadSettingsEntry(account)}
                SettingsDivider()
            }
            ContactEntry(account,admin=true)
            SettingsDivider()
            SettingsRow("管理提醒通知","在系统设置中管理通知权限","通知"){
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,context.packageName))
            }
            SettingsDivider()
        }
        SettingsRow("修改登录密码","修改后，其他登录会话将失效","锁"){password=true}
        HorizontalDivider(color=colors.outlineVariant.copy(alpha=.65f))
        TextButton(onClick={logout=true},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)){Text("退出账号")}
    }
    if(logout)AlertDialog(onDismissRequest={logout=false},title={Text("退出当前账号？")},text={Text("退出不会解除手机绑定。清除应用数据、重装或换机后，需要重新验证身份。")},confirmButton={TextButton(onClick={account.logout();logout=false}){Text("退出")}},dismissButton={TextButton(onClick={logout=false}){Text("取消")}})
    if(password)AccountPasswordDialog("修改登录密码",true,{password=false},account.busy,account.error){old,next->account.changePassword(old,next){password=false}}
}

@Composable fun AccountPasswordDialog(title:String,oldRequired:Boolean,onDismiss:()->Unit,busy:Boolean=false,error:String?=null,submit:(String,String)->Unit){
    var old by remember{mutableStateOf("")};var next by remember{mutableStateOf("")};var confirm by remember{mutableStateOf("")}
    var sent by remember{mutableStateOf(false)}
    AlertDialog(onDismissRequest={if(!busy)onDismiss()},title={Text(title)},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
        if(oldRequired)OutlinedTextField(old,{old=it;sent=false},enabled=!busy,label={Text("原密码")},visualTransformation=PasswordVisualTransformation(),singleLine=true)
        OutlinedTextField(next,{next=it.take(128);sent=false},enabled=!busy,modifier=Modifier.testTag("password-new"),label={Text("新密码，至少 10 个字符")},visualTransformation=PasswordVisualTransformation(),singleLine=true)
        OutlinedTextField(confirm,{confirm=it.take(128);sent=false},enabled=!busy,modifier=Modifier.testTag("password-confirm"),label={Text("再次输入新密码")},visualTransformation=PasswordVisualTransformation(),singleLine=true)
        if(confirm.isNotEmpty()&&next!=confirm)Text("两次输入的密码不一致",color=MaterialTheme.colorScheme.error)
        if(sent&&!busy&&error!=null)Text(error,color=MaterialTheme.colorScheme.error,modifier=Modifier.testTag("password-error"))
    }},confirmButton={TextButton(onClick={sent=true;submit(old,next)},enabled=!busy&&next.length>=10&&next==confirm&&(!oldRequired||old.isNotBlank())){Text(if(busy&&sent)"正在保存…"else"保存")}},dismissButton={TextButton(onClick=onDismiss,enabled=!busy){Text("取消")}})
}

internal fun filterAdminUsers(users:List<JSONObject>,query:String,state:String="all"):List<JSONObject> {
    val words=query.trim().split(Regex("\\s+")).filter{it.isNotEmpty()}
    return users.filter{user->
        (state=="all"||user.optString("accessState")==state)&&words.all{word->
            val fields=listOf(user.optString("username"),user.optString("displayName"),user.optString("reason"),user.optString("phone"))+
                user.optJSONArray("computers").objects().ifEmpty{listOfNotNull(user.optJSONObject("computer"))}.map{it.optString("name")}
            fields.any{it.contains(word,ignoreCase=true)}
        }
    }
}

@OptIn(ExperimentalLayoutApi::class,ExperimentalMaterial3Api::class)
@Composable fun AdminScreen(account:AccountModel,initialFilter:String="pending"){
    if(!account.loggedIn||account.user?.optString("role")!="admin"||account.user?.optString("accessState")!="active"){Text("需要管理员权限",Modifier.padding(24.dp));return}
    var filter by rememberSaveable(initialFilter){mutableStateOf(initialFilter)}
    var query by rememberSaveable{mutableStateOf("")}
    var state by rememberSaveable{mutableStateOf("all")}
    var target by remember{mutableStateOf<JSONObject?>(null)}
    var action by remember{mutableStateOf("")};var create by remember{mutableStateOf(false)}
    var removing by remember{mutableStateOf<Pair<JSONObject,JSONObject>?>(null)}
    val colors=MaterialTheme.colorScheme
    val manageable=account.isAdmin&&account.usersVerified&&!account.busy
    val showingDeleted=filter=="deleted"
    val showingUsers=filter=="pending"||filter=="all"||showingDeleted
    DisposableEffect(account,showingDeleted){account.viewDeleted(showingDeleted);onDispose{account.viewDeleted(false)}}
    val users=remember(account.users,account.deletedUsers,query,filter,state){filterAdminUsers(if(showingDeleted)account.deletedUsers else account.users,query,if(filter=="pending")"pending" else if(showingDeleted)"all"else state)}
    val recoveries=if(filter=="pending")account.recoveryInbox.filter{row->
        query.isBlank()||row.optString("username").contains(query.trim(),true)||row.optString("deviceName").contains(query.trim(),true)
    }else emptyList()
    val events=account.events.filter{event->
        (filter=="events"||event.optString("severity")=="warning")&&
            (query.isBlank()||listOf(event.optString("summary"),event.optString("username"),event.optJSONObject("details")?.optString("username").orEmpty()).any{it.contains(query.trim(),ignoreCase=true)})
    }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(filter, query, state) { listState.scrollToItem(0) }
    Column(Modifier.fillMaxSize().navigationBarsPadding()){
        AdminToolbar(
            section = filter, onSection = { filter = it; query = "" },
            pending = account.pending, alerts = account.alerts,
            query = query, onQuery = { query = it }, busy = account.busy, onRefresh = account::refresh
        )
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().testTag("admin-list"), state = listState,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp)
        ){
            item{
                Column(Modifier.padding(bottom = 8.dp), verticalArrangement=Arrangement.spacedBy(8.dp)){
                    if(target==null||action!="phoneRecovery")account.error?.let{Text(it,color=colors.error,modifier=Modifier.testTag("admin-error"))}
                    account.notice?.let{Text(it,color=colors.primary)}
                    if(showingDeleted)account.deletedError?.let{Text(it,color=colors.error,modifier=Modifier.testTag("deleted-users-error"))}
                    if(account.busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                    if(showingUsers&&!(if(showingDeleted)account.deletedUsersVerified else account.usersVerified)&&users.isNotEmpty())Text("以下是上次读取的账号，刷新成功后可继续管理。",fontSize=12.sp,color=colors.onSurfaceVariant)
                    if(showingUsers&&!showingDeleted&&account.usersLimited)Text("当前服务只返回最近 500 个账号，搜索仅在这些账号中进行。升级服务后可查询全部账号。",fontSize=12.sp,color=colors.onSurfaceVariant)
                    if(showingDeleted)Text("误删的账号可在这里恢复。恢复后需要重新登录、配对设备。",fontSize=13.sp,color=colors.onSurfaceVariant)
                    AdminResultsHeader(
                        count = when {
                            showingDeleted -> "${users.size} 个已删除账号"
                            filter == "pending" && recoveries.isNotEmpty() -> "${users.size + recoveries.size} 个申请"
                            showingUsers -> "${users.size} 个账号"
                            else -> "${events.size} 条记录"
                        },
                        state = state.takeIf { filter == "all" }, onState = { state = it },
                        showCreate = showingUsers && !showingDeleted, enabled = manageable, onCreate = { create = true }
                    )
                    if(filter=="security")Text("这里是客户端状态报告，可能被伪造或遗漏。由你决定是否停用账号。",fontSize=12.sp,color=colors.onSurfaceVariant)
                    if(!showingUsers&&account.events.size>=200)Text("仅显示最近 200 条记录，搜索在这些记录中进行。",fontSize=12.sp,color=colors.onSurfaceVariant)
                }
            }
            if(showingUsers){
                items(recoveries.size,key={"recovery-${recoveries[it].getString("id")}"}){index->
                    val row = recoveries[index]
                    AdminListItem(index == 0, index == recoveries.lastIndex && users.isEmpty()) {
                        Text("恢复手机绑定 · ${row.getString("username")}",style=MaterialTheme.typography.titleMedium)
                        Text("申请手机：${row.getString("deviceName")}",style=MaterialTheme.typography.bodyMedium)
                        OutlinedButton({account.error=null;account.notice=null;target=row;action="phoneRecovery"},enabled=manageable,modifier=Modifier.testTag("review-${row.getString("id")}")){Text("核实并处理")}
                    }
                }
                if(users.isEmpty()&&recoveries.isEmpty()&&!account.busy&&(!showingDeleted||account.deletedUsersVerified))item{
                    AdminEmptyState(if(query.isNotBlank()||state!="all"&&filter=="all")"没有找到匹配的账号"else if(showingDeleted)"暂无已删除账号"else if(filter=="pending")"暂无待审批账号"else"暂无账号",if(query.isNotBlank()||state!="all"&&filter=="all")"换个关键词，或清空筛选后再试。"else if(showingDeleted)"删除后的账号会显示在这里，方便误删时恢复。"else if(filter=="pending")"新申请会显示在这里。"else"可以创建账号并分配使用期限。")
                }
                items(users.size,key={users[it].getString("id")}){index->
                    val user = users[index]
                    AdminListItem(index == 0 && recoveries.isEmpty(), index == users.lastIndex) {
                        if(showingDeleted)DeletedAccountRow(user,manageable&&account.deletedUsersVerified){account.error=null;target=user;action="restore"}
                        else AdminUserRow(user,account.usersVerified,manageable,account.user?.optString("id"),
                            onAction={next->account.error=null;account.notice=null;target=user;action=next},onRemove={computer->removing=user to computer})
                    }
                }
            }else{
                if(events.isEmpty()&&!account.busy)item{AdminEmptyState(if(query.isBlank())"暂无记录"else"没有找到匹配的记录",if(query.isBlank())"新的操作会显示在这里。"else"换个关键词再试。")}
                items(events.size,key={events[it].getString("id")}){index->
                    val event = events[index]
                    AdminListItem(index == 0, index == events.lastIndex) {
                            Text(event.optString("summary"),fontWeight=FontWeight.SemiBold)
                            val username=event.optString("username").takeIf{it.isNotBlank()&&it!="null"}?:event.optJSONObject("details")?.optString("username")?.takeIf{it.isNotBlank()}?:"已删除账号"
                            Text("$username · ${accountDate(event.optLong("createdAt"))}",fontSize=12.sp,color=colors.onSurfaceVariant)
                            if(event.optString("severity")=="warning"){
                                val status = if (event.isNull("acknowledgedAt")) "待处理" else "已处理"
                                Text("版本：${event.optJSONObject("details")?.optString("version").orEmpty()} · $status",style=MaterialTheme.typography.bodySmall,color=if(event.isNull("acknowledgedAt"))colors.tertiary else colors.onSurfaceVariant)
                                FlowRow{
                                    if(event.isNull("acknowledgedAt"))TextButton(onClick={account.acknowledge(event.getString("id"))},enabled=manageable){Text("标记已处理")}
                                    val user=account.users.find{it.optString("id")==event.optString("userId")}
                                    if(user!=null&&user.optString("role")!="admin"&&user.optString("accessState")=="active")TextButton(onClick={target=user;action="disable"},enabled=manageable){Text("停用此账号",color=colors.error)}
                                }
                            }
                    }
                }
            }
            item{Text("前台每 15 秒检查。后台提醒受系统调度和通知权限影响。",Modifier.padding(top=16.dp),style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)}
        }
    }
    target?.let{user->
        if(action=="phoneRecovery")PhoneRecoveryReview(user,account){account.error=null;target=null}
        else if(action=="extend")ExtendAccountDialog(user,account){target=null}
        else if(action=="quota")ComputerQuotaDialog(user,{target=null}){account.computerLimit(user.getString("id"),it);target=null}
        else if(action=="delete")DeleteAccountDialog(user,account.busy,{target=null},account.recoverySupported){account.deleteAccount(user.getString("id"),user.getString("username"));target=null}
        else if(action=="restore")RestoreAccountDialog(user,account.busy,account.error,{target=null}){password,days->account.restoreAccount(user.getString("id"),password,days){target=null}}
        else if(action=="password")AccountPasswordDialog("重置 ${user.optString("username")} 的密码",false,{target=null},account.busy,account.error){_,next->account.resetPassword(user.getString("id"),next){target=null}}
        else AdminDecisionDialog(user,action,{target=null}){days,note->if(action=="phone")account.removePhone(user.getString("id"))else account.decision(user.getString("id"),action,days,note);target=null}
    }
    removing?.let{(user,computer)->
        AlertDialog(onDismissRequest={removing=null},title={Text("移除这台电脑？")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
            Text(computer.optString("name").ifBlank{"未命名电脑"},fontWeight=FontWeight.SemiBold)
            Text("账号：${user.optString("username")}",fontSize=13.sp)
            Text("这台电脑的远程连接将断开，并解除账号绑定。再次使用需重新扫码配对。其他电脑不受影响，电脑上的任务不会停止。",fontSize=13.sp)
        }},confirmButton={TextButton(onClick={account.removeComputer(user.getString("id"),computer.getString("id"));removing=null},enabled=!account.busy){Text("确认移除",color=MaterialTheme.colorScheme.error)}},dismissButton={TextButton(onClick={removing=null}){Text("取消")}})
    }
    if(create)CreateAccountDialog({create=false}){name,pass,display,days->account.create(name,pass,display,days);create=false}
}

@Composable private fun AdminEmptyState(title:String,description:String){
    Column(Modifier.fillMaxWidth().padding(vertical=32.dp),verticalArrangement=Arrangement.spacedBy(8.dp),horizontalAlignment=Alignment.CenterHorizontally){
        PocketIcon("搜索",Modifier.size(28.dp))
        Text(title,fontWeight=FontWeight.SemiBold)
        Text(description,fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AdminListItem(first: Boolean, last: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val top = if (first) 18.dp else 0.dp
    val bottom = if (last) 18.dp else 0.dp
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().background(colors.surface, RoundedCornerShape(top, top, bottom, bottom))
            .padding(horizontal = 14.dp)
    ) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp), content = content
        )
        if (!last) HorizontalDivider(color = PocketPalette.subtle)
    }
}

@Composable
private fun AccountStateBadge(state: String, admin: Boolean) {
    val colors = MaterialTheme.colorScheme
    val tint = when {
        admin -> colors.primary
        state == "active" -> pocketSuccess()
        state == "pending" || state == "expired" -> colors.tertiary
        state == "disabled" || state == "rejected" -> colors.error
        else -> colors.onSurfaceVariant
    }
    Text(
        if (admin) "管理员" else accountStateLabel(state),
        Modifier.background(tint.copy(alpha = .10f), RoundedCornerShape(6.dp))
            .padding(horizontal = 7.dp, vertical = 2.dp),
        style = MaterialTheme.typography.bodySmall, color = tint, fontWeight = FontWeight.Medium
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun AdminUserRow(user:JSONObject,fresh:Boolean,enabled:Boolean,owner:String?,onAction:(String)->Unit,onRemove:(JSONObject)->Unit){
    val id = user.getString("id")
    val state = user.optString("accessState")
    val admin = user.optString("role") == "admin"
    val colors = MaterialTheme.colorScheme
    var expanded by rememberSaveable(id) { mutableStateOf(false) }
    val computers = user.optJSONArray("computers").objects().ifEmpty { listOfNotNull(user.optJSONObject("computer")) }
    val username = user.optString("username")
    val name = user.optString("displayName").ifBlank { username }
    Column(Modifier.fillMaxWidth().testTag("account-card-$id"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(name, style = MaterialTheme.typography.titleMedium,
                        maxLines = if (expanded) Int.MAX_VALUE else 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    AccountStateBadge(state, admin)
                }
                if (name != username) Text(username, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            TextButton(
                onClick = { expanded = !expanded }, contentPadding = PaddingValues(horizontal = 4.dp),
                modifier = Modifier.testTag("manage-account-$id").semantics {
                    contentDescription = if (expanded) "收起 $username 的详情" else "管理账号 $username"
                }
            ) {
                Text(if (expanded) "收起详情" else "管理账号", style = MaterialTheme.typography.labelMedium)
                PocketIcon(if (expanded) "上拉" else "下拉", Modifier.size(16.dp))
            }
        }
        if (state == "pending" || expanded) user.optString("reason").takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                maxLines = if (expanded) Int.MAX_VALUE else 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        CompositionLocalProvider(LocalContentColor provides colors.onSurfaceVariant) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PocketIcon("电脑", Modifier.size(16.dp))
                    Text("电脑 ${computers.size} / ${user.optInt("maxComputers", 5)} 台", style = MaterialTheme.typography.bodySmall)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PocketIcon("时钟", Modifier.size(16.dp))
                    Text(if (user.isNull("expiresAt")) "未设置到期日" else "有效期至 ${accountDate(user.optLong("expiresAt"))}",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        AdminPhoneDevice(user, enabled) { onAction("phone") }
        if (state == "pending" && !admin) Row {
            FilledTonalButton(onClick = { onAction("approve") }, enabled = enabled) { Text("批准") }
            TextButton(onClick = { onAction("reject") }, enabled = enabled) { Text("拒绝") }
        }
        if (expanded) {
            HorizontalDivider(Modifier.padding(vertical = 6.dp), color = PocketPalette.subtle)
            Text("电脑设备", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            if (computers.isEmpty()) Text("未绑定电脑", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            computers.forEach { computer ->
                Row(
                    Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PocketIcon("电脑", Modifier.size(18.dp))
                    Text(computer.optString("name").ifBlank { "未命名电脑" }, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    ComputerOnlineIndicator(computer, fresh)
                    if (!admin || id == owner) TextButton(
                        onClick = { onRemove(computer) }, enabled = enabled,
                        modifier = Modifier.testTag("remove-computer-${computer.getString("id")}").semantics {
                            contentDescription = "移除 ${username} 的电脑：${computer.optString("name")}"
                        }
                    ) { Text("移除", style = MaterialTheme.typography.labelMedium) }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if(!admin && state in listOf("active","expired") && user.optLong("expiresAt")>0){
                    FilledTonalButton(
                        onClick={onAction("extend")},enabled=enabled,
                        modifier=Modifier.testTag("extend-account-$id"),contentPadding=PaddingValues(horizontal=16.dp)
                    ){Text("账号延期")}
                }
                TextButton(onClick = { onAction("quota") }, enabled = enabled) { Text("调整电脑额度") }
                if (!admin) {
                    TextButton(onClick = { onAction("password") }, enabled = enabled) { Text("重置密码") }
                    if (state != "pending" && state != "expired") TextButton(
                        onClick = { onAction(if (state == "active") "disable" else "enable") }, enabled = enabled
                    ) { Text(if (state == "active") "停用账号" else "启用账号") }
                    TextButton(
                        onClick = { onAction("delete") }, enabled = enabled,
                        colors = ButtonDefaults.textButtonColors(contentColor = colors.error),
                        modifier = Modifier.testTag("delete-account-$id")
                    ) { Text("删除账号") }
                }
            }
        }
    }
}

@Composable private fun AdminPhoneDevice(user:JSONObject,enabled:Boolean,onRemove:()->Unit){
    val id=user.getString("id")
    val bound=user.optBoolean("phoneBound",user.has("phone")&&!user.isNull("phone"))
    val name=user.optString("phone").takeIf{it.isNotBlank()&&it!="null"}?:"Android 手机（未提供型号）"
    val removable=bound&&user.optString("role")!="admin"
    val largeText=androidx.compose.ui.platform.LocalDensity.current.fontScale>1.2f
    val label:@Composable (Modifier)->Unit={modifier->
        Row(modifier,verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
            AdminPhoneIcon()
            Text(if(bound)name else"未绑定手机",style=MaterialTheme.typography.bodyMedium,color=if(bound)MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.testTag("phone-name-$id"))
        }
    }
    val remove:@Composable ()->Unit={
        if(removable)TextButton(onClick=onRemove,enabled=enabled,colors=ButtonDefaults.textButtonColors(contentColor=MaterialTheme.colorScheme.error),modifier=Modifier.heightIn(min=48.dp).testTag("remove-phone-$id").semantics{contentDescription="移除 ${user.optString("username")} 的手机：$name"}){Text("移除手机",style=MaterialTheme.typography.labelMedium)}
    }
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("phone-device-$id")){
        if(maxWidth<248.dp||largeText)Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(4.dp)){
            label(Modifier.fillMaxWidth())
            if(removable)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){remove()}
        }else Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
            label(Modifier.weight(1f));remove()
        }
    }
}

@Composable fun ComputerOnlineIndicator(computer:JSONObject,fresh:Boolean=true){
    val online=if(fresh)computer.opt("online") as? Boolean else null
    val label=when(online){true->"电脑在线";false->"电脑离线";else->"电脑在线状态未知"}
    val color=if(online==true)pocketSuccess()else MaterialTheme.colorScheme.outline
    Text(when(online){true->"在线";false->"离线";else->"未知"},style=MaterialTheme.typography.bodySmall,color=if(online==true)color else MaterialTheme.colorScheme.onSurfaceVariant)
    Box(Modifier.size(9.dp).background(if(online==null)androidx.compose.ui.graphics.Color.Transparent else color,CircleShape).border(1.dp,color,CircleShape).testTag("computer-presence-${computer.optString("id")}").semantics{contentDescription=label})
}

@Composable fun DeleteAccountDialog(user:JSONObject,busy:Boolean,onDismiss:()->Unit,recoverable:Boolean=false,submit:()->Unit){
    var confirmation by remember(user.getString("id")){mutableStateOf("")}
    val username=user.getString("username")
    AlertDialog(onDismissRequest=onDismiss,title={Text("删除账号？")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
        Text(user.optString("displayName").ifBlank{username},fontWeight=FontWeight.SemiBold)
        Text(if(recoverable)"将删除账号 $username，退出该账号的所有登录，并解除手机和电脑绑定。误删后可在「已删除」中恢复账号。"else"将永久删除账号 $username，退出该账号的所有登录，并解除手机和电脑绑定。当前中继尚不支持恢复账号。",fontSize=13.sp)
        Text("电脑上的 Codex 对话和项目文件会保留，已开始的任务不会停止。",fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(confirmation,{confirmation=it.take(32)},label={Text("输入登录账号确认")},placeholder={Text(username)},singleLine=true,modifier=Modifier.fillMaxWidth().testTag("delete-account-confirmation"))
    }},confirmButton={TextButton(onClick=submit,enabled=!busy&&confirmation==username,modifier=Modifier.testTag("confirm-delete-account")){Text(if(recoverable)"删除账号"else"永久删除",color=if(!busy&&confirmation==username)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface.copy(alpha=.38f))}},dismissButton={TextButton(onClick=onDismiss){Text("取消")}})
}

@Composable private fun DeletedAccountRow(user: JSONObject, enabled: Boolean, restore: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val username = user.optString("username")
    val name = user.optString("displayName").ifBlank { username }
    val conflict = user.optBoolean("usernameInUse")
    Column(Modifier.fillMaxWidth().testTag("deleted-account-${user.getString("id")}"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium)
                if (name != username) Text(username, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                Text("删除于 ${accountDate(user.optLong("deletedAt"))}", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            TextButton(onClick = restore, enabled = enabled && !conflict, modifier = Modifier.testTag("restore-account-${user.getString("id")}")) { Text("恢复账号") }
        }
        if (user.optString("recoveryMode") == "history") Text("历史删除记录 · 恢复时需设置新密码和有效期", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        if (conflict) Text("该登录账号已被重新注册。请先确认现有账号归属，恢复不会替换它。", style = MaterialTheme.typography.bodySmall, color = colors.error)
    }
}

@Composable private fun RestoreAccountDialog(user:JSONObject,busy:Boolean,error:String?,onDismiss:()->Unit,submit:(String?,Int)->Unit){
    val historical=user.optString("recoveryMode")=="history"
    var password by remember(user.getString("id")){mutableStateOf("")}
    var days by remember(user.getString("id")){mutableStateOf("30")}
    AlertDialog(onDismissRequest=onDismiss,title={Text("恢复这个账号？")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
        Text(user.optString("username"),style=MaterialTheme.typography.titleMedium)
        if(historical){
            Text("历史记录只保留了账号和称呼，请设置新密码和使用天数。电脑额度设为 5 台，恢复后可调整。",style=MaterialTheme.typography.bodyMedium)
            OutlinedTextField(password,{password=it.take(128)},label={Text("新密码，10–128 个字符")},visualTransformation=PasswordVisualTransformation(),singleLine=true,enabled=!busy,modifier=Modifier.testTag("restore-password"))
            OutlinedTextField(days,{days=it.filter(Char::isDigit).take(4)},label={Text("使用天数（1–3650）")},singleLine=true,enabled=!busy,modifier=Modifier.testTag("restore-days"))
        }else{
            Text("恢复原账号资料、密码、使用期限和电脑额度。",style=MaterialTheme.typography.bodyMedium)
            if(user.optString("accessState")!="active")Text("原状态：${accountStateLabel(user.optString("accessState"))}。恢复后仍保留此状态，可在账号中调整。",style=MaterialTheme.typography.bodySmall)
        }
        Text("旧设备不会自动连接，请用户重新登录、配对。",style=MaterialTheme.typography.bodyMedium)
        error?.let{Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodyMedium,modifier=Modifier.testTag("restore-error"))}
    }},confirmButton={TextButton(onClick={submit(if(historical)password else null,days.toIntOrNull()?:30)},enabled=!busy&&(!historical||(password.length in 10..128&&(days.toIntOrNull()?:0) in 1..3650)),modifier=Modifier.testTag("confirm-restore-account")){Text(if(busy)"正在恢复…"else"确认恢复")}},dismissButton={TextButton(onClick=onDismiss){Text("取消")}})
}

@Composable fun ComputerQuotaDialog(user:JSONObject,onDismiss:()->Unit,submit:(Int)->Unit){
    var value by remember{mutableStateOf(user.optInt("maxComputers",5).toString())}
    AlertDialog(onDismissRequest=onDismiss,title={Text("电脑额度")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
        Text("账号：${user.optString("username")}")
        OutlinedTextField(value,{value=it.filter(Char::isDigit).take(2)},label={Text("最多绑定电脑（1–50 台）")},singleLine=true)
        Text("调低额度前需要先移除多余电脑。",fontSize=12.sp)
    }},confirmButton={TextButton(onClick={submit(value.toInt())},enabled=(value.toIntOrNull()?:0) in 1..50){Text("保存")}},dismissButton={TextButton(onClick=onDismiss){Text("取消")}})
}

@Composable fun AdminDecisionDialog(user:JSONObject,action:String,onDismiss:()->Unit,submit:(Int,String)->Unit){
    var days by remember{mutableStateOf("30")};var note by remember{mutableStateOf("")}
    val approving=action in listOf("approve","enable")
    val title=when(action){"approve"->"批准使用";"enable"->"启用或续期";"reject"->"拒绝申请";"phone"->"移除绑定手机";"computer"->"移除绑定电脑";else->"停用账号"}
    AlertDialog(onDismissRequest=onDismiss,title={Text(title)},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
        Text("账号：${user.optString("username")}")
        if(approving)OutlinedTextField(days,{days=it.filter(Char::isDigit).take(4)},label={Text("使用天数（1–3650）")},singleLine=true)
        if(action=="phone"){
            Text("手机：${user.optString("phone").takeIf{it.isNotBlank()&&it!="null"}?:"Android 手机（未提供型号）"}",fontSize=13.sp)
            Text("解除这部手机的绑定并退出旧手机登录，当前远程连接会断开。账号和电脑绑定保留，新手机可重新登录、配对。",fontSize=13.sp)
        }else if(action in listOf("disable","computer"))Text("现有远程连接将断开，后续访问会被阻止。电脑上已开始的任务不会自动停止。",fontSize=13.sp)
        if(action !in listOf("phone","computer"))OutlinedTextField(note,{note=it.take(500)},label={Text("说明（可选）")},minLines=2)
    }},confirmButton={TextButton(onClick={submit(days.toIntOrNull()?:30,note)},enabled=!approving||(days.toIntOrNull()?:0) in 1..3650){Text("确认")}},dismissButton={TextButton(onClick=onDismiss){Text("取消")}})
}

@Composable fun CreateAccountDialog(onDismiss:()->Unit,submit:(String,String,String,Int)->Unit){
    var username by remember{mutableStateOf("")};var password by remember{mutableStateOf("")};var name by remember{mutableStateOf("")};var days by remember{mutableStateOf("30")}
    AlertDialog(onDismissRequest=onDismiss,title={Text("创建用户账号")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
        OutlinedTextField(username,{username=it.take(32)},label={Text("登录账号")},singleLine=true)
        OutlinedTextField(name,{name=it.take(60)},label={Text("用户称呼")},singleLine=true)
        OutlinedTextField(password,{password=it.take(128)},label={Text("初始密码，至少 10 个字符")},visualTransformation=PasswordVisualTransformation(),singleLine=true)
        OutlinedTextField(days,{days=it.filter(Char::isDigit).take(4)},label={Text("有效天数")},singleLine=true)
    }},confirmButton={TextButton(onClick={submit(username,password,name,days.toInt())},enabled=username.length>=3&&name.isNotBlank()&&password.length>=10&&(days.toIntOrNull()?:0) in 1..3650){Text("创建并批准")}},dismissButton={TextButton(onClick=onDismiss){Text("取消")}})
}

@Composable private fun ExtendAccountDialog(user:JSONObject,account:AccountModel,dismiss:()->Unit) {
    var input by remember(user.getString("id")){mutableStateOf("30")}
    val days=input.toIntOrNull()?.takeIf{it in 1..3650}
    val previous=user.getLong("expiresAt")
    val now=account.serverNow
    val expired=previous<=now
    val colors=MaterialTheme.colorScheme
    val busy=account.busy
    val cancel={if(!busy){account.error=null;dismiss()}}
    AlertDialog(
        onDismissRequest=cancel,
        title={Text("账号延期")},
        text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
                Text(user.getString("username"),style=MaterialTheme.typography.titleMedium)
                Column(Modifier.fillMaxWidth().background(colors.surfaceVariant.copy(alpha=.5f),RoundedCornerShape(14.dp)).padding(14.dp),
                    verticalArrangement=Arrangement.spacedBy(6.dp)){
                    Text("原到期日  ${accountDate(previous)}",color=colors.onSurfaceVariant)
                    Text("预计到期  "+(days?.let{accountDate(maxOf(previous,now)+it*86_400_000L)}?:"—"),
                        style=MaterialTheme.typography.titleMedium,color=colors.primary,modifier=Modifier.testTag("extension-preview"))
                }
                Text(if(expired)"账号已到期，从今天起算。" else "从原到期日顺延，保留剩余天数。",
                    style=MaterialTheme.typography.bodyMedium)
                Column {
                    for(pair in listOf(7,30,90,365).chunked(2)){
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
                            for(preset in pair){
                                FilterChip(selected=days==preset,enabled=!busy,onClick={input=preset.toString()},
                                    label={Text("$preset 天",Modifier.fillMaxWidth(),textAlign=androidx.compose.ui.text.style.TextAlign.Center)},
                                    modifier=Modifier.weight(1f).testTag("extend-$preset"))
                            }
                        }
                    }
                }
                OutlinedTextField(input,{input=it.take(12)},enabled=!busy,label={Text("延期天数")},isError=days==null,
                    singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),
                    supportingText={Text("请输入 1–3650 的整数")},
                    modifier=Modifier.fillMaxWidth().testTag("extend-days"))
                account.error?.let{Text(it,color=colors.error,modifier=Modifier.testTag("extend-error"))}
            }
        },
        confirmButton={
            TextButton(onClick={days?.let{account.extendAccount(user,it,dismiss)}},
                enabled=days!=null&&account.isAdmin&&account.usersVerified&&!busy,
                modifier=Modifier.testTag("confirm-extend")){Text(if(busy)"处理中…" else "确认延期")}
        },
        dismissButton={TextButton(onClick=cancel,enabled=!busy){Text("取消")}}
    )
}
