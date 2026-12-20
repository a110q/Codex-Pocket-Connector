package dev.codexpocket.app

import androidx.compose.foundation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable fun Welcome(scan:()->Unit,manual:()->Unit){
    Column(Modifier.fillMaxSize().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal=26.dp,vertical=32.dp)){
        Text("连接电脑",style=MaterialTheme.typography.titleLarge)
        Text("在电脑连接器中打开「配对手机」。扫描二维码后，在电脑上确认这台手机。",Modifier.padding(top=12.dp),style=MaterialTheme.typography.bodyLarge,color=MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(32.dp));PocketPrimaryButton(onClick=scan,modifier=Modifier.fillMaxWidth().heightIn(min=52.dp)){PocketIcon("扫码");Spacer(Modifier.width(8.dp));Text("扫码连接电脑",fontWeight=FontWeight.SemiBold)}
        TextButton(onClick=manual,modifier=Modifier.fillMaxWidth()){Text("粘贴配对内容",color=MaterialTheme.colorScheme.onSurfaceVariant)}
        Text("电脑保持开机、联网和 Codex 运行",Modifier.fillMaxWidth().padding(top=20.dp),fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,textAlign=TextAlign.Center)
    }
}

@Composable fun ComputerScreen(model:PocketModel,scan:()->Unit,manual:()->Unit){
    var removing by remember{mutableStateOf<org.json.JSONObject?>(null)}
    var renaming by remember{mutableStateOf<org.json.JSONObject?>(null)}
    var menuHost by remember{mutableStateOf<String?>(null)}
    Column(Modifier.fillMaxSize().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal=16.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        val currentId=model.profile?.optString("hostId")
        val computers=(listOfNotNull(model.profile)+model.computers).distinctBy{it.optString("hostId")}
        PocketSection("已添加的电脑（"+computers.size+"）")
        computers.forEach{computer->
            val current=computer.optString("hostId")==currentId
            Surface(shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surface){
                Row(Modifier.fillMaxWidth().padding(start=16.dp,end=4.dp,top=8.dp,bottom=8.dp),verticalAlignment=Alignment.CenterVertically){
                    PocketIcon("电脑",Modifier.size(22.dp));Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)){Text(computer.computerName(),fontWeight=FontWeight.Medium,maxLines=2);Text((if(current)"当前 · "else"")+(if(PocketConnection.isLanPairing(computer))"局域网直连"else"远程连接")+" · "+(if(current)model.status else"已保存"),fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                    if(current)PocketAction("编辑","重命名当前电脑"){renaming=computer}
                    else TextButton(onClick={model.switchComputer(computer.getString("hostId"))},enabled=model.canSwitchComputer){Text("连接")}
                    Box {
                        PocketAction("更多","电脑选项 ${computer.computerName()}"){menuHost=computer.getString("hostId")}
                        DropdownMenu(expanded=menuHost==computer.optString("hostId"),onDismissRequest={menuHost=null}){
                            if(current&&model.connected)DropdownMenuItem(text={Text("重新连接")},enabled=!model.busy&&model.pendingOperation==null,onClick={menuHost=null;model.reconnectNow()})
                            DropdownMenuItem(text={Text("重命名")},leadingIcon={PocketIcon("编辑")},onClick={menuHost=null;renaming=computer})
                            DropdownMenuItem(text={Text("移除电脑",color=MaterialTheme.colorScheme.error)},enabled=!model.busy&&model.pendingOperation==null,onClick={menuHost=null;removing=computer})
                        }
                    }
                }
            }
            if(current&&(!model.connected||model.pairing)){
                Text(if(model.pairing)"请在电脑确认这台手机的配对请求。"else"请保持电脑联网，并打开 Codex 和电脑连接器。",style=MaterialTheme.typography.bodyMedium)
                Button(onClick=model::reconnectNow,enabled=!model.busy&&model.pendingOperation==null,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp),shape=MaterialTheme.shapes.medium){Text(if(model.pairing)"检查配对状态"else"重新连接")}
            }
        }
        PocketSection("添加电脑")
        UtilityRow("扫码添加电脑","已有电脑会保留，添加后可随时切换","扫码",scan)
        UtilityRow("粘贴配对内容","使用完整的电脑配对信息","附件",manual)
    }
    removing?.let{computer->AlertDialog(onDismissRequest={removing=null},title={Text("移除这台电脑？")},text={Text("从手机移除 ${computer.computerName()} 的配对和缓存。电脑上的对话不会删除；公网设备额度请由管理员移除绑定释放。")},confirmButton={TextButton(onClick={model.removeComputer(computer.getString("hostId"));removing=null}){Text("移除")}},dismissButton={TextButton(onClick={removing=null}){Text("取消")}})}
    renaming?.let{computer->RenameComputerDialog(computer,{renaming=null}){name->if(model.renameComputer(computer.getString("hostId"),name))renaming=null}}
}

@Composable private fun RenameComputerDialog(computer:org.json.JSONObject,onDismiss:()->Unit,onSave:(String)->Unit){
    var name by rememberSaveable(computer.optString("hostId")){mutableStateOf(computer.computerName())}
    val valid=name.trim().isNotEmpty()&&name.length<=80&&!name.any{it.isISOControl()}
    AlertDialog(onDismissRequest=onDismiss,title={Text("重命名电脑")},text={Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
        OutlinedTextField(name,{name=it},singleLine=true,label={Text("电脑名称")},modifier=Modifier.fillMaxWidth().semantics{contentDescription="电脑名称"},isError=name.length>80,supportingText={Text("${name.length}/80")},shape=RoundedCornerShape(12.dp))
        Text("例如：办公室 Windows、家里的 Mac。名称保存在这部手机上，不更改电脑系统名称。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }},confirmButton={TextButton(onClick={onSave(name)},enabled=valid){Text("保存")}},dismissButton={TextButton(onClick=onDismiss){Text("取消")}})
}

@Composable fun UtilityRow(title:String,description:String,icon:String,onClick:()->Unit){
    Surface(onClick=onClick,color=androidx.compose.ui.graphics.Color.Transparent,shape=MaterialTheme.shapes.small){
        Row(Modifier.fillMaxWidth().heightIn(min=56.dp).padding(horizontal=6.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically){CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant){PocketIcon(icon,Modifier.size(22.dp))};Spacer(Modifier.width(14.dp));Column(Modifier.weight(1f)){Text(title,style=MaterialTheme.typography.bodyLarge,fontWeight=FontWeight.Medium);if(description.isNotBlank())Text(description,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)};PocketIcon("展开",Modifier.size(15.dp))}
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable fun SettingsScreen(model:PocketModel,onComputer:()->Unit={},onTasks:()->Unit={},account:AccountModel?=null,onAdmin:()->Unit={},onUsers:()->Unit=onAdmin,onExitLan:(()->Unit)?=null,onEnterLan:(()->Unit)?=null,onSwitchService:(()->Unit)?=null){
    var forget by remember{mutableStateOf(false)}
    Column(Modifier.fillMaxSize().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal=16.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        PocketSection("连接")
        onSwitchService?.let{ConnectionMethodEntry(it,enabled=!model.busy&&model.pendingOperation==null)}
        if(onExitLan!=null){Text("局域网直连",fontWeight=FontWeight.SemiBold);Text("同一网络中使用，无需账号审批。离开局域网后，请切换公网远程。",fontSize=13.sp);OutlinedButton(onClick=onExitLan,modifier=Modifier.fillMaxWidth()){Text("切换到公网远程登录")}}
        if(onEnterLan!=null)OutlinedButton(onClick=onEnterLan,modifier=Modifier.fillMaxWidth()){Text("切换到局域网直连")}
        UtilityRow("我的电脑","${model.computers.size} 台已添加 · 点击切换","电脑",onComputer)
        account?.let{PocketSection("账号");AccountSettings(it,onAdmin,onUsers)}
        PocketSection("任务与通知")
        UtilityRow("任务动态","查看运行中、等待操作和出错的对话","任务",onTasks)
        TaskNotificationSettings()
        PocketSection("外观")
        val options=remember{listOf("system" to "跟随系统","light" to "浅色","dark" to "深色")}
        val selected=options.indexOfFirst{it.first==model.appearance}.coerceAtLeast(0)
        val page=animateFloatAsState(selected.toFloat(),tween(200),label="外观选中项")
        val weights=remember{listOf(1.45f,1f,1f)}
        Row(Modifier.fillMaxWidth().selectableGroup().liquidSelection(weights){page.value}.padding(4.dp),verticalAlignment=Alignment.CenterVertically){
            options.forEachIndexed{index,(id,label)->
                Box(Modifier.weight(weights[index]).heightIn(min=48.dp).selectable(selected==index,role=androidx.compose.ui.semantics.Role.RadioButton){model.updateAppearance(id)}.padding(vertical=8.dp),contentAlignment=Alignment.Center){
                    Text(label,style=MaterialTheme.typography.labelLarge,textAlign=TextAlign.Center,fontWeight=if(selected==index)FontWeight.SemiBold else FontWeight.Normal,color=if(selected==index)MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        PocketSection("连接与隐私")
        Surface(color=MaterialTheme.colorScheme.surface,shape=MaterialTheme.shapes.medium,border=BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant)){
            Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                Text("配对信息与聊天缓存加密保存在手机上。",fontSize=14.sp)
                Text("回到 App 会重新连接并读取状态。可开启后台任务提醒，在锁屏时接收任务动态。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                Text("要撤销手机访问权限，请在电脑配对页面撤销设备。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        OutlinedButton(onClick={forget=true},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp),shape=MaterialTheme.shapes.medium){Text("移除当前电脑和缓存",color=MaterialTheme.colorScheme.error)}
        ContactEntry(account)
        UpdateEntry()
    }
    if(forget)AlertDialog(onDismissRequest={forget=false},title={Text("移除本机连接？")},text={Text("清除手机保存的配对信息、草稿和缓存，电脑上的对话仍然保留。")},confirmButton={TextButton(onClick={model.forget();forget=false}){Text("移除")}},dismissButton={TextButton(onClick={forget=false}){Text("取消")}})
}

@OptIn(ExperimentalLayoutApi::class)
@Composable fun NewTaskDialog(model:PocketModel,preset:String?,onDismiss:()->Unit,create:(String,String?,String?)->Unit){
    val pickImages=rememberImagePicker(model,"__new__");val pickFiles=rememberFilePicker(model,"__new__")
    var text by rememberSaveable{mutableStateOf("")};var project by rememberSaveable{mutableStateOf(preset)};var selectedModel by rememberSaveable{mutableStateOf<String?>(null)}
    Dialog(onDismissRequest=onDismiss,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background){
            Column(Modifier.statusBarsPadding().navigationBarsPadding().imePadding()){
                Row(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically){PocketAction("关闭","取消新建对话",onClick=onDismiss);Text("新建对话",Modifier.weight(1f),fontSize=18.sp,fontWeight=FontWeight.SemiBold)}
                HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=16.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    Text("任务会在 ${model.profile?.computerName()?:"电脑"} 上执行。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    DropdownPicker("项目",model.projects.map{it.getString("projectId") to it.label()},project,"独立会话"){project=it}
                    OutlinedTextField(text,{text=it},placeholder={Text("描述要完成的工作",fontSize=14.sp)},modifier=Modifier.fillMaxWidth().heightIn(min=144.dp).semantics{contentDescription="新对话指令"},shape=MaterialTheme.shapes.medium)
                    FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        TextButton(onClick=pickImages,enabled=!model.busy){PocketIcon("图片");Spacer(Modifier.width(6.dp));Text("添加图片")}
                        TextButton(onClick=pickFiles,enabled=!model.busy&&model.supportsFiles){PocketIcon("文件");Spacer(Modifier.width(6.dp));Text("添加文件")}
                    }
                    Text(if(model.supportsFiles)"最多 4 张图片，单个文件不超过 50 MB。"else"最多 4 张图片。当前连接不支持添加文件。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    OutgoingImageStrip(model,"__new__")
                    OutgoingFileStrip(model,"__new__")
                    DropdownPicker("模型",model.models.map{it.getString("id") to it.getString("id")},selectedModel,"使用电脑默认模型"){selectedModel=it}
                }
                Button(onClick={create(text,project,selectedModel)},enabled=(text.isNotBlank()||model.imagesFor("__new__").isNotEmpty()||model.filesFor("__new__").isNotEmpty())&&model.connected&&!model.busy&&model.pendingOperation==null,modifier=Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=14.dp).heightIn(min=52.dp),shape=RoundedCornerShape(12.dp)){Text("开始对话",fontWeight=FontWeight.SemiBold);Spacer(Modifier.width(8.dp));PocketIcon("前往",Modifier.size(18.dp))}
            }
        }
    }
}
