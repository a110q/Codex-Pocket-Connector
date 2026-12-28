package dev.codexpocket.app

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal const val DEFAULT_UPLOAD_MB = 50
internal const val MAX_UPLOAD_MB = Int.MAX_VALUE
internal fun uploadBytes(limitMB: Int) = limitMB * 1024L * 1024

// Older computers always cap uploads at 50 MB. A fresh account response can
// tighten that cap immediately, but only a paired computer can raise it.
internal fun effectiveFileLimit(
    computerMB: Int?, computerRevision: Long?, accountMB: Int?, accountRevision: Long?
): Int {
    val computer = computerMB?.takeIf { it in 1..MAX_UPLOAD_MB } ?: DEFAULT_UPLOAD_MB
    val service = accountMB?.takeIf { it in 1..MAX_UPLOAD_MB } ?: return computer
    if (computerRevision != null && accountRevision != null && computerRevision > accountRevision) return computer
    return minOf(computer, service)
}

data class OutgoingFile(val id:String,val path:String,val name:String,val mime:String,val size:Long) {
    fun json()=JSONObject().put("id",id).put("path",path).put("name",name).put("mime",mime).put("size",size)
    companion object {
        fun restore(value:JSONObject)=OutgoingFile(value.getString("id"),value.getString("path"),value.getString("name"),value.getString("mime"),value.getLong("size"))
        fun import(context:Context,uri:Uri,maxFileMB:Int=DEFAULT_UPLOAD_MB):OutgoingFile {
            require(maxFileMB in 1..MAX_UPLOAD_MB) { "文件上传上限无效，请重新连接电脑" }
            val maxBytes = uploadBytes(maxFileMB)
            var name=if(uri.scheme=="file")File(uri.path.orEmpty()).name.ifBlank{"附件"}else"附件";var declared=-1L
            context.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE),null,null,null)?.use { cursor->
                if(cursor.moveToFirst()) { val n=cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);if(n>=0&&!cursor.isNull(n))name=cursor.getString(n);val s=cursor.getColumnIndex(OpenableColumns.SIZE);if(s>=0&&!cursor.isNull(s))declared=cursor.getLong(s) }
            }
            require(declared<=maxBytes){"单个文件最多 $maxFileMB MB"}
            name=name.replace(Regex("[\\x00-\\x1f<>:\"/\\\\|?*]"),"_").trim().trimEnd('.').take(150).ifBlank{"附件"}
            if(Regex("(?i)^(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(\\..*)?$").matches(name))name="file-$name"
            val mime=context.contentResolver.getType(uri)?.takeIf{it.matches(Regex("[-\\w.+]+/[-\\w.+]+"))}?:"application/octet-stream"
            val id=UUID.randomUUID().toString();val dir=File(context.filesDir,"outgoing-files").apply{mkdirs()};val file=File(dir,id)
            val noSpace="手机可用空间不足，请腾出空间再添加文件"
            if(declared>0)require(declared<=dir.usableSpace){noSpace}
            try {
                val total=context.contentResolver.openInputStream(uri)?.use { input->file.outputStream().use { output->
                    val bytes=ByteArray(64*1024)
                    var size=0L
                    while(true){
                        val count=input.read(bytes)
                        if(count<0)break
                        size+=count
                        require(size<=maxBytes){"单个文件最多 $maxFileMB MB"}
                        output.write(bytes,0,count)
                    }
                    size
                } }?:error("无法读取选中的文件")
                return OutgoingFile(id,file.path,name,mime,total)
            }catch(e:Exception){
                val insufficient=e is java.io.IOException && (e.message?.contains("ENOSPC")==true ||
                    generateSequence<Throwable>(e){it.cause}.filterIsInstance<android.system.ErrnoException>()
                        .any{it.errno==android.system.OsConstants.ENOSPC})
                file.delete()
                if(insufficient)throw java.io.IOException(noSpace,e)
                throw e
            }
        }
    }
}

val LocalOutgoingFilePicker=staticCompositionLocalOf<((PocketModel,String)->Unit)?>{null}
@Composable fun rememberFilePicker(model:PocketModel,key:String):()->Unit {
    val picker=LocalOutgoingFilePicker.current
    if(picker!=null)return {picker(model,key)}
    val launcher=rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()){uris->model.addFiles(uris,key)}
    return {launcher.launch(arrayOf("*/*"))}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun AttachmentPickerButton(model:PocketModel,key:String,onReference:(()->Unit)?=null) {
    var menu by remember{mutableStateOf(false)}
    val images=rememberImagePicker(model,key);val files=rememberFilePicker(model,key)
    IconButton(onClick={menu=true},enabled=!model.busy&&model.pendingOperation==null,modifier=Modifier.size(48.dp).semantics{contentDescription="添加附件"}){
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant){PocketIcon("附件",Modifier.size(20.dp))}
    }
    if(menu)ModalBottomSheet(onDismissRequest={menu=false},containerColor=MaterialTheme.colorScheme.surface,shape=androidx.compose.foundation.shape.RoundedCornerShape(topStart=18.dp,topEnd=18.dp)){
        Column(Modifier.fillMaxWidth().padding(horizontal=16.dp).padding(bottom=16.dp)){
            Text("附加到当前指令",Modifier.padding(bottom=10.dp),fontSize=16.sp,fontWeight=androidx.compose.ui.text.font.FontWeight.SemiBold)
            ChatMenuAction("图片","添加图片"){menu=false;images()}
            ChatMenuAction("文件","添加文件",model.supportsFiles){menu=false;files()}
            if(model.supportsFiles)Text(model.fileUploadHint,Modifier.padding(start=12.dp,end=12.dp,bottom=8.dp),style=MaterialTheme.typography.bodySmall,color=PocketPalette.muted)
            onReference?.let{ChatMenuAction("电脑","引用电脑文件",model.connected){menu=false;it()}}
            if(!model.supportsFiles)Text("添加文件需先更新电脑连接器",Modifier.padding(12.dp),fontSize=12.sp,color=PocketPalette.muted)
        }
    }

}

@Composable fun OutgoingFileStrip(model:PocketModel,key:String) {
    model.filesFor(key).forEach { file->
        Surface(color=MaterialTheme.colorScheme.surfaceContainerLow,modifier=Modifier.fillMaxWidth().padding(vertical=3.dp),shape=androidx.compose.foundation.shape.RoundedCornerShape(10.dp)) {
            Row(Modifier.padding(start=12.dp,end=4.dp),verticalAlignment=Alignment.CenterVertically){
                PocketIcon("文件",Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)){
                    Text(file.name,maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=13.sp)
                    if(file.size>uploadBytes(model.maxFileMB))
                        Text("超过 ${model.maxFileMB} MB 上限，请移除此文件",fontSize=12.sp,color=MaterialTheme.colorScheme.error)
                    else Text("${file.size/1024} KB",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                PocketAction("关闭","移除文件 ${file.name}",!model.busy){model.removeFile(key,file.id)}
            }
        }
    }
}

@Composable fun MessageFiles(files:List<JSONObject>,connected:Boolean,preview:(JSONObject)->Unit) {
    files.filter{it.optString("type")=="file"}.forEach { file->
        OutlinedButton(onClick={preview(file)},enabled=connected&&file.optBoolean("available"),modifier=Modifier.fillMaxWidth(),shape=androidx.compose.foundation.shape.RoundedCornerShape(10.dp)) {PocketIcon("文件",Modifier.size(18.dp));Spacer(Modifier.width(8.dp));Text(file.optString("name"),Modifier.weight(1f),maxLines=2,overflow=TextOverflow.Ellipsis,fontSize=12.sp)}
    }
}
