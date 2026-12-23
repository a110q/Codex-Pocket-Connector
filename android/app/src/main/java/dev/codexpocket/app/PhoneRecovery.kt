package dev.codexpocket.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun recoveryDeadline(request:JSONObject) = SimpleDateFormat("MM-dd HH:mm",Locale.getDefault()).format(Date(request.getLong("expiresAt")))

@Composable internal fun PhoneRecoveryOptions(options:JSONObject,busy:Boolean,request:(String)->Unit,cancel:()->Unit){
    val pending=options.optJSONObject("request")
    val computer=options.optBoolean("computer")
    val admin=options.optBoolean("admin")
    Column(Modifier.fillMaxWidth().testTag("phone-recovery"),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text(if(pending==null)"恢复手机绑定" else "等待${if(pending.optString("method")=="computer")"电脑确认" else "管理员审批"}",style=MaterialTheme.typography.titleMedium)
        if(pending!=null){
            Text("核对码  ${pending.getString("code")}",fontSize=21.sp,fontWeight=FontWeight.SemiBold,color=MaterialTheme.colorScheme.primary)
            Text("有效至 ${recoveryDeadline(pending)}",style=MaterialTheme.typography.bodySmall)
            Text(if(pending.optString("method")=="computer")
                "在原手机验证过的电脑上打开新版连接器，进入「账号与设备 → 刷新绑定」，输入核对码。不要先重置配对。"
                else "通过熟悉的联系方式向管理员确认身份，并提供上方核对码。不要提供密码。",style=MaterialTheme.typography.bodyMedium)
            Text("确认后在这里登录，再扫描电脑新生成的二维码。",style=MaterialTheme.typography.bodyMedium)
            TextButton(onClick=cancel,enabled=!busy){Text("撤回申请")}
        }else{
            val explanation=when{
                options.optBoolean("occupied")->"已有另一部手机在申请恢复。若不是你本人操作，请立即联系管理员。"
                options.optString("state")=="locked"->"核对码错误次数过多，申请已失效。请重新申请。"
                options.optString("state")=="rejected"->"申请未通过，原手机仍可使用。请核实身份后再申请。"
                options.optString("state")=="expired"->"申请已过期，原手机绑定不变。请重新申请。"
                else->"该账号已有手机绑定。即使没换手机，重装或清除应用数据后也需要重新验证。"
            }
            Text(explanation,style=MaterialTheme.typography.bodyMedium)
            if(!options.optBoolean("occupied")){
                if(!computer&&admin)Text("暂无原手机验证过的电脑，请申请管理员审批。",style=MaterialTheme.typography.bodyMedium)
                if(computer||admin)Text("通过后旧手机会退出，所有电脑需要重新扫码配对。",style=MaterialTheme.typography.bodyMedium)
                if(computer)OutlinedButton({request("computer")},enabled=!busy,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)){Text("用已验证的电脑确认")}
                if(admin)OutlinedButton({request("admin")},enabled=!busy,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)){Text("申请管理员审批")}
                if(!computer&&!admin)Text("暂无已验证的电脑。请使用原手机登录，或联系服务维护者核实身份。")
            }
        }
    }
}

@Composable internal fun PhoneRecoveryReview(request:JSONObject,account:AccountModel,dismiss:()->Unit){
    val id=request.getString("id")
    var code by remember(id){mutableStateOf("")}
    var sent by remember(id){mutableStateOf(false)}
    val active=account.recoveryInbox.any{it.optString("id")==id}
    val enabled=active && account.isAdmin && account.usersVerified && !account.busy
    fun decide(accept:Boolean){sent=true;account.reviewRecovery(id,accept,code,dismiss)}
    AlertDialog(onDismissRequest={if(!account.busy)dismiss()},title={Text("恢复手机绑定？")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
            Text("账号：${request.getString("username")}\n申请手机：${request.getString("deviceName")}\n有效至 ${recoveryDeadline(request)}")
            Text("先通过已知联系方式核实账号本人，再输入对方手机上的核对码。不能只凭型号或核对码批准。")
            Text("批准后旧手机会退出，远程连接将断开，所有电脑需要重新扫码配对。")
            OutlinedTextField(code,{code=it.filter{c->c in '0'..'9'}.take(6);sent=false},enabled=enabled,label={Text("6 位核对码")},
                isError=sent&&account.error?.contains("核对码不正确")==true,
                singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),modifier=Modifier.fillMaxWidth().testTag("recovery-code"))
            if(!active)Text("申请已结束，请返回刷新。",color=MaterialTheme.colorScheme.error)
            else if(sent)account.error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
            TextButton({decide(false)},enabled=enabled){Text("拒绝此申请",color=MaterialTheme.colorScheme.error)}
        }
    },confirmButton={TextButton({decide(true)},enabled=enabled&&code.length==6){Text("确认换绑")}},
        dismissButton={TextButton(dismiss,enabled=!account.busy){Text("取消")}})
}
