package dev.codexpocket.app

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.json.JSONObject

// Only offer ACTION_VIEW for document/media types. In particular a downloaded
// program must never be passed to the package installer as a preview.
private val documentTypes = mapOf(
    "pdf" to "application/pdf",
    "doc" to "application/msword", "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "xls" to "application/vnd.ms-excel", "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "ppt" to "application/vnd.ms-powerpoint", "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    "wps" to "application/kswps", "et" to "application/kset", "dps" to "application/ksdps",
    "odt" to "application/vnd.oasis.opendocument.text", "ods" to "application/vnd.oasis.opendocument.spreadsheet",
    "odp" to "application/vnd.oasis.opendocument.presentation", "rtf" to "application/rtf",
    "epub" to "application/epub+zip", "csv" to "text/csv", "tsv" to "text/tab-separated-values",
    "md" to "text/markdown", "txt" to "text/plain", "json" to "application/json",
    "png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "gif" to "image/gif",
    "webp" to "image/webp", "bmp" to "image/bmp", "heic" to "image/heic", "heif" to "image/heif",
    "mp3" to "audio/mpeg", "wav" to "audio/wav", "m4a" to "audio/mp4",
    "mp4" to "video/mp4", "mov" to "video/quicktime", "webm" to "video/webm"
)

internal fun viewerType(name:String):String? = documentTypes[name.substringAfterLast('.', "").lowercase()]
internal fun officeExtension(name: String): String? = when(val ext = name.substringAfterLast('.', "").lowercase()) {
    "docx", "xlsx", "pptx" -> ext
    else -> null
}
internal fun JSONObject.documentMime():String = viewerType(optString("name")) ?: optString("mime").ifBlank { "application/octet-stream" }
internal fun JSONObject.needsViewer():Boolean {
    if(officeExtension(optString("name"))!=null)return false
    val type = viewerType(optString("name")) ?: return false
    return type !in setOf("application/pdf","application/json") && !type.startsWith("text/") && !type.startsWith("image/")
}

internal fun documentChooser(uri: Uri, mime: String): Intent {
    require(uri.scheme == "content" && uri.authority == "media" && mime in documentTypes.values)
    val view = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mime)
        clipData = ClipData.newRawUri("文件",uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return Intent.createChooser(view,"选择打开方式")
}

@Composable internal fun DocumentActions(model: PocketModel, artifact: JSONObject) {
    val context = LocalContext.current
    var saved by remember(artifact) { mutableStateOf<Uri?>(null) }
    var feedback by remember(artifact) { mutableStateOf<String?>(null) }
    var problem by remember(artifact) { mutableStateOf<String?>(null) }
    val type = viewerType(artifact.optString("name"))
    fun open(uri:Uri) {
        if(type==null)return
        feedback=try {
            context.startActivity(documentChooser(uri,type))
            "已保存到下载 / CodexPocket"
        } catch (_:android.content.ActivityNotFoundException) {
            "已保存到下载 / CodexPocket，请安装能打开此文件的应用。"
        } catch (_:SecurityException) {
            "已保存到下载 / CodexPocket，请从手机文件管理器打开。"
        }
    }
    fun save(openAfter:Boolean){
        val uri=saved
        if(uri!=null) { if(openAfter)open(uri); return }
        feedback=null;problem=null
        model.download(artifact,onFailure={problem=it}){result->
            saved=result
            feedback="已保存到下载 / CodexPocket"
            if(openAfter && model.foreground && model.previewArtifact===artifact)open(result)
        }
    }
    val tooLarge=artifact.optLong("size")>100L*1024*1024
    val ready=!tooLarge && (model.connected || model.previewFile!=null) && !model.previewLoading && model.downloadStatus==null
    Column(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=6.dp)){
        (if(tooLarge)"文件超过 100 MB 下载上限，请在电脑上查看" else problem)?.let {
            Text(it,Modifier.fillMaxWidth().padding(bottom=4.dp),textAlign=TextAlign.Center,
                style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
        }
        feedback?.let { Text(it,Modifier.fillMaxWidth().padding(bottom=4.dp),textAlign=TextAlign.Center,
            style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant) }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
            OutlinedButton(onClick={save(false)},enabled=saved==null && ready,
                modifier=Modifier.weight(1f).heightIn(min=48.dp).testTag("document-save"),
                contentPadding=PaddingValues(horizontal=8.dp,vertical=6.dp)){
                Text(if(saved==null)"保存到手机" else "已保存",textAlign=TextAlign.Center)
            }
            if(type!=null)FilledTonalButton(onClick={save(true)},enabled=saved!=null||ready,
                modifier=Modifier.weight(1.35f).heightIn(min=48.dp).testTag("document-open"),
                contentPadding=PaddingValues(horizontal=8.dp,vertical=6.dp)){
                Text(if(saved==null)"保存并选择应用" else "用其他应用打开",textAlign=TextAlign.Center)
            }
        }
    }
}
