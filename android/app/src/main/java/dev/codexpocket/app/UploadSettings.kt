package dev.codexpocket.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

internal data class UploadSettings(val maxFileMB:Int,val revision:Long){
    companion object {
        // optInt/optLong would silently accept strings or round a fractional limit.
        fun parse(json:JSONObject,revisionKey:String="revision"):UploadSettings? {
            fun integer(key:String)=when(val value=json.opt(key)){
                is Int->value.toLong()
                is Long->value
                else->null
            }
            val limit=integer("maxFileMB")?.takeIf{it in 1L..MAX_UPLOAD_MB.toLong()}?:return null
            val revision=integer(revisionKey)?.takeIf{it in 0L..9_007_199_254_740_991L}?:return null
            return UploadSettings(limit.toInt(),revision)
        }
    }
}

@Composable internal fun UploadSettingsEntry(account:AccountModel){
    var open by remember{mutableStateOf(false)}
    val summary=account.uploadSettings?.let{"每个文件最多 ${it.maxFileMB} MB · 所有账号"}?:"设置当前服务的单个文件大小限制"
    SettingsRow("文件上传上限",summary,"文件",enabled=!account.busy){open=true}
    if(open)UploadSettingsDialog(account){open=false}
}

@Composable private fun UploadSettingsWindow(onDismiss:()->Unit,content:@Composable ()->Unit){
    // A platform dialog creates a new Compose root. Keep the settings page's
    // display density and font scaling when it moves to that separate window.
    val density=LocalDensity.current
    Dialog(onDismissRequest=onDismiss,properties=DialogProperties(usePlatformDefaultWidth=false)){
        CompositionLocalProvider(LocalDensity provides density,content=content)
    }
}

@Composable private fun UploadSettingsDialog(account:AccountModel,close:()->Unit){
    val scope=rememberCoroutineScope()
    val colors=MaterialTheme.colorScheme
    var base by remember{mutableStateOf<UploadSettings?>(null)}
    var draft by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    var failure by remember{mutableStateOf<String?>(null)}
    val conflict="上传上限已更改，请重新读取后再保存。"
    fun request(change:UploadSettings?=null){
        if(busy||!account.isAdmin)return
        busy=true
        failure=null
        scope.launch{
            try{
                val confirmed=account.adminUploadSettings(change)
                base=confirmed
                draft=confirmed.maxFileMB.toString()
                if(change!=null)close()
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                failure=when((e as? AccountException)?.status){
                    401,403->"管理员权限已失效，请重新登录。"
                    404->"当前服务尚不支持设置文件上传上限，请先更新服务。"
                    409->conflict
                    else->if(change==null)"无法读取上传上限，请检查网络后重试。" else "未能确认保存结果，请重新读取当前上限。"
                }
            }finally{busy=false}
        }
    }
    LaunchedEffect(account){request()}
    val error=failure?:conflict.takeIf{!busy&&base!=null&&base!=account.uploadSettings}
    val enabled=!busy&&base!=null&&error==null
    val digits=draft.isNotEmpty()&&draft.all{it in '0'..'9'}
    val parsed=if(digits)draft.toIntOrNull() else null
    val value=parsed?.takeIf{it>0}
    val hint=when{
        digits&&parsed==null->"数值过大，请输入较小的整数"
        value==null->"请输入正整数"
        else->"输入正整数，可超过 200 MB"
    }
    val saving=busy&&base!=null
    UploadSettingsWindow(onDismiss={if(!saving)close()}){
        val focus=LocalFocusManager.current
        Surface(Modifier.widthIn(max=448.dp).fillMaxWidth().padding(16.dp).imePadding().testTag("upload-limit-dialog"),
            shape=MaterialTheme.shapes.extraLarge,color=colors.surface){
            Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
                Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
                    Text("文件上传上限",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold)
                    Text("适用于当前账号服务的所有账号。每条消息最多 4 个文件，图片大小单独限制。",
                        style=MaterialTheme.typography.bodyMedium,color=colors.onSurfaceVariant)
                    if(busy){
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(if(saving)"正在保存并核对…" else "正在读取当前上限…",style=MaterialTheme.typography.bodyMedium)
                    }
                    if(base!=null){
                        OutlinedTextField(draft,{draft=it},enabled=enabled,singleLine=true,
                            modifier=Modifier.fillMaxWidth().testTag("upload-limit-input"),shape=MaterialTheme.shapes.medium,
                            label={Text("单个文件")},suffix={Text("MB")},isError=value==null,
                            supportingText={Text(hint)},
                            keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number,imeAction=ImeAction.Done),
                            keyboardActions=KeyboardActions(onDone={focus.clearFocus()}))
                        Row(Modifier.fillMaxWidth().selectableGroup(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            listOf(DEFAULT_UPLOAD_MB,100,200).forEach{limit->
                                val selected=value==limit
                                Surface(Modifier.weight(1f),shape=MaterialTheme.shapes.small,
                                    color=if(selected)colors.primaryContainer else colors.surfaceContainer,
                                    contentColor=if(selected)colors.onPrimaryContainer else colors.onSurfaceVariant){
                                    Box(Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("upload-limit-preset-$limit")
                                        .selectable(selected,enabled=enabled,role=Role.RadioButton){focus.clearFocus();draft=limit.toString()},
                                        contentAlignment=Alignment.Center){
                                        Text("$limit MB",style=MaterialTheme.typography.labelLarge,textAlign=TextAlign.Center)
                                    }
                                }
                            }
                        }
                    }
                    error?.let{Text(it,Modifier.testTag("upload-limit-error"),style=MaterialTheme.typography.bodyMedium,color=colors.error)}
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)){
                    TextButton(onClick=close,enabled=!saving,modifier=Modifier.heightIn(min=48.dp).testTag("upload-limit-cancel")){
                        Text("取消")
                    }
                    if(error!=null){
                        PocketPrimaryButton({focus.clearFocus();base=null;request()},Modifier.weight(1f).testTag("upload-limit-retry")){
                            Text("重新读取")
                        }
                    }else{
                        PocketPrimaryButton({
                            val original=base?:return@PocketPrimaryButton
                            if(value!=null&&value!=original.maxFileMB){
                                focus.clearFocus()
                                request(UploadSettings(value,original.revision))
                            }
                        },Modifier.weight(1f).testTag("upload-limit-save"),enabled&&value!=null&&value!=base?.maxFileMB){
                            Text("保存")
                        }
                    }
                }
            }
        }
    }
}
