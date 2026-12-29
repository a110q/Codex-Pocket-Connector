package dev.codexpocket.app

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

internal const val DIRECT_OPEN_UPDATE_HINT="将电脑连接器更新到 0.9.36 或以上版本，即可在手机上直接打开。"

internal data class FileLinkIssue(val code:String,val name:String,val message:String){
    val canRedeliver get()=code !in setOf("pending","denied","unsafe","too_large")
}

// The original link is kept in memory for this single preview. Display names
// never become an authorization target, a new URL or part of the chat draft.
internal class FilePreviewLink(thread:JSONObject,val link:String,val fromAssistant:Boolean=false){
    private val threadId=thread.getString("id")
    private val hostId=thread.optString("hostId","local")
    private val path=Uri.decode(link.removePrefix("file://").substringBefore('#').replace(Regex(":\\d+(?::\\d+)?$"),""))
    private var name=displayName(path).ifBlank{"链接中的文件"}
    var requestId:String?=null

    private fun displayName(value:String)=value.substringAfterLast('/').substringAfterLast('\\')
        .filterNot{it.isISOControl()||it in '\u202a'..'\u202e'||it in '\u2066'..'\u2069'}.trim().take(512)
    fun matches(thread:JSONObject?)=thread!=null&&thread.optString("id")==threadId&&thread.optString("hostId","local")==hostId
    fun threadArgs()=JSONObject().put("threadId",threadId).put("hostId",hostId)
    fun args(access:String,id:String?=null)=threadArgs().put("link",link).put("access",access).apply{
        if(id!=null)put("requestId",id)
    }
    fun legacyArtifact(data:JSONObject?)=data?.optJSONArray("artifacts").objects().find{
        it.optString("path")==path||it.optString("name")==path
    }
    fun issue(code:String,message:String)=FileLinkIssue(code,name,message)
    fun issue(data:JSONObject?):FileLinkIssue {
        (data?.opt("name") as? String)?.let(::displayName)?.takeIf{it.isNotBlank()}?.let{name=it}
        val code=(data?.opt("code") as? String).orEmpty()
        val message=(data?.opt("message") as? String)?.takeIf{it.isNotBlank()}?:when(code){
            "approval_required"->"文件在当前工作目录之外，需要在电脑上确认才能预览。"
            "pending"->"请在电脑连接器中核对文件。允许后，手机会自动打开预览。"
            else->"电脑未能打开这个文件。"
        }
        return issue(code,message)
    }
}

@Composable internal fun FileLinkProblem(model:PocketModel,issue:FileLinkIssue,modifier:Modifier=Modifier){
    val colors=MaterialTheme.colorScheme
    val needsApproval=issue.code=="approval_required"
    val pending=issue.code=="pending"
    val title=when(issue.code){
        "approval_required"->"需要电脑确认"
        "pending"->"等待电脑确认"
        "denied"->"电脑已拒绝"
        "expired"->"确认已过期"
        "changed"->"文件已变化"
        "missing"->"找不到文件"
        "too_large"->"文件过大"
        "outside","unsupported"->"暂不支持预览"
        "unsafe"->"无法直接读取"
        "unlinked"->"链接已失效"
        "busy"->"电脑正忙"
        else->"暂时无法预览"
    }
    val scroll=key(issue.code){rememberScrollState()}
    Column(modifier.fillMaxWidth().testTag("file-link-issue").verticalScroll(scroll)
        .padding(horizontal=18.dp,vertical=20.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
            if(pending)CircularProgressIndicator(Modifier.size(24.dp).testTag("file-link-pending"),strokeWidth=2.dp)
            else PocketIconTile(if(needsApproval)"锁" else "文件",Modifier.size(36.dp),
                tint=if(needsApproval)colors.primary else colors.onSurfaceVariant)
            Text(title,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
        }
        Text(issue.name,Modifier.fillMaxWidth(),fontSize=15.sp,lineHeight=22.sp,fontWeight=FontWeight.Medium)
        Text(issue.message,style=MaterialTheme.typography.bodyMedium,color=colors.onSurfaceVariant)
        if(needsApproval||pending){
            Text(DIRECT_OPEN_UPDATE_HINT,style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
        }
        if(pending){
            Text("最多等 2 分钟。关闭预览将取消申请。",style=MaterialTheme.typography.bodySmall,
                color=colors.onSurfaceVariant)
            OutlinedButton(model::closePreview,Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("file-link-cancel")){
                Text("取消申请")
            }
        }else{
            if(needsApproval){
                PocketPrimaryButton(model::requestFileApproval,Modifier.fillMaxWidth().testTag("file-link-request"),model.connected){
                    Text("请电脑确认")
                }
            }else{
                OutlinedButton(model::retryFileLink,Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("file-link-retry"),
                    enabled=model.connected){Text(if(model.connected)"重试" else "连接电脑后重试")}
            }
            if(model.chatSendAccess!=ChatSendAccess.READ_ONLY&&issue.canRedeliver){
                HorizontalDivider(color=colors.outlineVariant)
                Text("也可以请 Codex 将副本放到当前工作目录。请求会先写入草稿，由你确认后发送。",
                    style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                TextButton(model::draftFileRedelivery,Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("file-link-redeliver"),
                    enabled=!model.busy&&model.pendingOperation==null){Text("请 Codex 重新交付")}
            }
        }
    }
}
