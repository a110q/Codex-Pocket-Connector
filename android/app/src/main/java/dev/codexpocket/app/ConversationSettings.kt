package dev.codexpocket.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private data class DesktopSettings(val turn:String?, val model:String?, val effort:String?, val permission:String?)

private fun PocketModel.desktopSettings(): DesktopSettings {
    val current=snapshot?.optJSONObject("thread")?.optJSONObject("settings")
    return DesktopSettings(liveSettingsTurnId,current?.turnIdOrNull("model"),
        current?.turnIdOrNull("reasoningEffort"),current?.turnIdOrNull("permissionMode"))
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable fun ThreadSettingsSheet(model:PocketModel,initialSection:String="model",onDismiss:()->Unit){
    val current=model.desktopSettings()
    var baseline by remember { mutableStateOf(current) }
    val receipt = model.currentSettings
    val saving = receipt?.active == true
    // A writer can change an idle conversation without publishing a turn.
    // Recheck on open and while this sheet is visible, never in the background.
    LaunchedEffect(model,model.connected) {
        while(model.connected) {
            if(model.currentSettings?.active!=true)model.refreshSelectedSnapshot(force=true,refreshSettings=true)
            delay(10_000)
        }
    }
    var submitted by remember { mutableStateOf(receipt?.takeIf { it.active }?.id) }
    LaunchedEffect(receipt?.phase, submitted) {
        if (receipt?.phase == ThreadSettingsState.Phase.SAVED && receipt.id == submitted) onDismiss()
    }
    // Only explicitly edited fields can be sent. A background refresh must
    // never turn the old model or permission into an unintended override.
    val pending = receipt?.takeIf { it.active || it.retryOriginal }?.args
    var pickedModel by remember { mutableStateOf(pending?.turnIdOrNull("model")) }
    var pickedEffort by remember { mutableStateOf(pending?.turnIdOrNull("reasoningEffort")) }
    var pickedPermission by remember { mutableStateOf(pending?.turnIdOrNull("permissionMode")) }
    val modelId = pickedModel ?: current.model
    val effort = pickedEffort ?: current.effort
    val permission = pickedPermission ?: current.permission?.takeIf { it in listOf("read-only","auto","full-access") }
    val canChangePermissions = model.canChangePermissions && !saving
    var edited by remember(receipt?.id, receipt?.phase) { mutableStateOf(false) }
    val efforts=model.supportedEfforts(modelId)
    val retryOriginal = receipt?.retryOriginal == true && !saving
    val largeText=LocalDensity.current.fontScale>1.25f
    val modelColumns=if(largeText)1 else 2
    val effortColumns=if(largeText)1 else if(LocalDensity.current.fontScale>1.05f)2 else 3
    val newModel = pickedModel?.takeIf { it != current.model }
    val newEffort = pickedEffort?.takeIf { it != current.effort }
    val newPermission = pickedPermission?.takeIf { it != current.permission }
    val changed = newModel != null || newEffort != null || newPermission != null
    val turnChanged = changed && baseline.turn != current.turn
    val review = turnChanged || (newPermission != null && baseline.permission != current.permission) ||
        ((newModel != null || newEffort != null) && (baseline.model != current.model || baseline.effort != current.effort))
    fun beginEdit() {
        if (!review) baseline = current
        edited=true
    }
    // Once a value matches the writer it is no longer a pending edit. Keeping
    // it selected locally would mask the next desktop update.
    LaunchedEffect(current) {
        if(pickedModel==current.model)pickedModel=null
        if(pickedEffort==current.effort)pickedEffort=null
        if(pickedPermission==current.permission)pickedPermission=null
    }
    val invalidChoice = newModel != null && model.models.none { it.optString("id") == newModel } ||
        newEffort != null && newEffort !in efforts
    val hint = when {
        !model.connected -> "当前连接已断开，恢复后会核对设置。"
        saving -> if (receipt?.phase == ThreadSettingsState.Phase.CHECKING) "正在向电脑核对设置…" else "正在保存本对话的设置…"
        model.chatSyncIssue!=null -> "暂时无法核对电脑设置，正在重试。"
        turnChanged -> "任务已变化。请核对当前任务和设置，再决定是否保留选择。"
        review -> "电脑也改了这项设置。请核对上次同步值，再决定是否保留选择。"
        invalidChoice -> "模型或推理强度已变化，请重新选择。"
        retryOriginal -> receipt?.issue
        !edited && receipt?.issue != null -> receipt.issue
        model.pendingOperation != null -> "上一项操作仍在确认。可以调整模型和推理强度，权限暂时不能更改。"
        model.liveSettingsTurnId != null -> "电脑支持时，模型和推理从本轮下一步生效。权限从下条消息生效。"
        model.snapshot?.optBoolean("live", true) == false -> "保存时会核对原对话的控制状态。"
        else -> null
    }
    val effortFocus=remember{BringIntoViewRequester()};val permissionFocus=remember{BringIntoViewRequester()}
    ModalBottomSheet(onDismissRequest=onDismiss,dragHandle={PocketSheetHandle()},containerColor=MaterialTheme.colorScheme.surface,sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),shape=RoundedCornerShape(topStart=26.dp,topEnd=26.dp)){
        LaunchedEffect(initialSection){withFrameNanos{};when(initialSection){"effort"->effortFocus.bringIntoView();"permission"->permissionFocus.bringIntoView()}}
        Column(Modifier.fillMaxWidth().heightIn(max=790.dp)){
            Row(Modifier.fillMaxWidth().padding(start=16.dp,end=8.dp).padding(bottom=8.dp),verticalAlignment=Alignment.CenterVertically){
                Text("模型与权限",Modifier.weight(1f),fontSize=16.sp,fontWeight=FontWeight.SemiBold)
                PocketAction("关闭","关闭对话设置",onClick=onDismiss)
            }
            Column(Modifier.weight(1f,false).verticalScroll(rememberScrollState()).padding(horizontal=16.dp,vertical=4.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text("模型",fontSize=13.sp,fontWeight=FontWeight.SemiBold)
                if(model.models.isEmpty())Text("电脑暂未提供可切换的模型，保留当前设置。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                // The number and identity of models come from the connected computer.
                model.models.chunked(modelColumns).forEach{row->
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        row.forEach{option->
                            val id=option.getString("id");val selected=modelId==id
                            Surface(enabled=!saving, onClick={
                                beginEdit()
                                pickedModel=id.takeIf{it!=current.model}
                                val next=model.supportedEfforts(id)
                                pickedEffort=(effort?.takeIf{it in next}?:next.find{it=="high"}?:next.firstOrNull())
                                    ?.takeIf{it!=current.effort}
                            },
                                color=if(selected)MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                                contentColor=if(selected)MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                shape=RoundedCornerShape(12.dp),border=BorderStroke(1.dp,if(selected)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),modifier=Modifier.weight(1f).heightIn(min=48.dp).semantics{this.selected=selected}){
                                Row(Modifier.padding(horizontal=12.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically){
                                    Text(id,Modifier.weight(1f),fontSize=13.sp,fontWeight=FontWeight.Medium,maxLines=2,overflow=TextOverflow.Ellipsis)
                                    if(selected){Spacer(Modifier.width(6.dp));PocketIcon("检查",Modifier.size(14.dp))}
                                }
                            }
                        }
                        repeat(modelColumns-row.size){Spacer(Modifier.weight(1f))}
                    }
                }
                Column(Modifier.bringIntoViewRequester(effortFocus),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    Text("推理强度",fontSize=13.sp,fontWeight=FontWeight.SemiBold)
                    if(efforts.isEmpty())Text("当前模型未提供可切换的推理强度。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    else efforts.chunked(effortColumns).forEach{row->
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            row.forEach{value->ConfigOption(effortLabel(value),effort==value,Modifier.weight(1f),!saving){beginEdit();pickedEffort=value.takeIf{it!=current.effort}}}
                            repeat(effortColumns-row.size){Spacer(Modifier.weight(1f))}
                        }
                    }
                }
                Column(Modifier.bringIntoViewRequester(permissionFocus),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    Text("远程电脑访问权限",fontSize=13.sp,fontWeight=FontWeight.SemiBold)
                    val modes=listOf("read-only","auto","full-access")
                    val pick:(String)->Unit={id->beginEdit();pickedPermission=id.takeIf{it!=current.permission}}
                    BoxWithConstraints{
                        if(maxWidth<300.dp||largeText)Column(verticalArrangement=Arrangement.spacedBy(8.dp)){modes.forEach{id->PermissionOption(id,permission==id,Modifier.fillMaxWidth(),canChangePermissions){pick(id)}}}
                        else Row(Modifier.height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(8.dp)){modes.forEach{id->PermissionOption(id,permission==id,Modifier.weight(1f).fillMaxHeight(),canChangePermissions){pick(id)}}}
                    }
                    newPermission?.let{selected->Text(when(selected){"read-only"->"只查看文件，写入时需要审批。";"auto"->"可读写当前工作区文件。";else->"可访问电脑文件并执行命令。"},fontSize=12.sp,color=PocketPalette.muted)}
                    if(permission==null)Text(if(current.permission=="custom")"当前使用自定义权限，未选择新模式时保留。" else "电脑尚未提供当前权限，未选择时保留电脑设置。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal=16.dp).padding(top=16.dp,bottom=16.dp),horizontalAlignment=Alignment.CenterHorizontally){
                if (changed || retryOriginal) {
                    val synced = listOfNotNull(
                        current.model,
                        current.effort?.let(::effortLabel),
                        current.permission?.let(::permissionLabel)
                    ).joinToString(" · ")
                    Text(if (synced.isEmpty()) "电脑设置待核对" else "上次同步 · $synced",
                        modifier=Modifier.fillMaxWidth().padding(bottom=6.dp),fontSize=12.sp,lineHeight=17.sp,
                        color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (hint != null) Text(hint, modifier=Modifier.fillMaxWidth().padding(bottom=10.dp),
                    fontSize=13.sp, lineHeight=19.sp, color=if (!model.connected || invalidChoice || (!edited && receipt?.issue != null))
                        MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                if(review && !saving)TextButton(onClick={
                    pickedModel=null; pickedEffort=null; pickedPermission=null
                }){Text("改用电脑设置")}
                PocketPrimaryButton(
                    onClick = {
                        if (!changed) onDismiss()
                        else if(model.desktopSettings()==current) {
                            if(review)baseline=current
                            else submitted = model.updateSettings(newModel, newEffort, newPermission, current.turn)
                        }
                    },
                    enabled = !saving && (!changed || (model.canEditSettings && model.chatSyncIssue==null && !invalidChoice &&
                        (newPermission == null || canChangePermissions))),
                    modifier = Modifier.fillMaxWidth().heightIn(min=52.dp)
                ) {
                    Text(when { saving -> "正在核对设置"; review -> "核对后保留选择"; retryOriginal && changed -> "重试原对话"; changed -> "保存设置"; else -> "完成设置" },
                        fontSize=13.sp,fontWeight=FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable private fun ConfigOption(label:String,selected:Boolean,modifier:Modifier=Modifier,enabled:Boolean,onClick:()->Unit){
    Surface(onClick=onClick,enabled=enabled,color=if(selected)MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor=if(selected)MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
        shape=RoundedCornerShape(12.dp),border=BorderStroke(1.dp,if(selected)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),modifier=modifier.heightIn(min=48.dp).semantics{this.selected=selected}){
        Row(Modifier.padding(horizontal=6.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Center){
            Text(label,Modifier.weight(1f,false),fontSize=13.sp,lineHeight=19.sp,fontWeight=FontWeight.Medium)
            if(selected){Spacer(Modifier.width(4.dp));PocketIcon("检查",Modifier.size(15.dp))}
        }
    }
}

@Composable private fun PermissionOption(id:String,selected:Boolean,modifier:Modifier,enabled:Boolean,onClick:()->Unit){
    ConfigOption(if(id=="auto")"工作区"else permissionLabel(id),selected,modifier,enabled,onClick)
}
