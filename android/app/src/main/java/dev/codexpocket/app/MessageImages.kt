package dev.codexpocket.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import okhttp3.OkHttpClient
import okhttp3.Request

// Only complete originals for the current live conversation stay in memory.
// A cached file is never evidence of a current grant.
internal class ImageOriginals(private val verify: suspend (String, String, Long) -> Unit) {
    private val budget = minOf(12L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 16).toInt()
    private val cache = object : LruCache<String, ByteArray>(budget) {
        override fun sizeOf(key: String, value: ByteArray) = value.size
    }
    private val locks = Array(16) { Mutex() }

    suspend fun write(threadId: String, image: JSONObject, target: File, resolved: Boolean, download: suspend () -> Unit) {
        val id = image.getString("id")
        val size = image.getLong("size")
        if (size !in 1L..budget.toLong()) return download()
        val key = "$threadId:$id:$size"
        locks[key.hashCode() and (locks.size - 1)].withLock {
            val bytes = cache.get(key)
            if (bytes != null) {
                // A fresh file.resolve already checked the version and grant.
                if (!resolved) verify(threadId, id, size)
                coroutineContext.ensureActive()
                target.writeBytes(bytes)
            } else {
                download()
                coroutineContext.ensureActive()
                if (target.length() == size) cache.put(key, target.readBytes())
            }
        }
    }
}

// Apply the same checks to thumbnails, full previews and exported files.
internal suspend fun readFileParts(total: Long, output: java.io.OutputStream,
    progress: suspend (Long) -> Unit = {}, chunk: suspend (Long) -> JSONObject) {
    var offset = 0L
    do {
        val part = chunk(offset)
        val data = Base64.decode(part.getString("data"), Base64.DEFAULT)
        val next = offset + data.size
        require(part.getLong("total") == total && part.getLong("nextOffset") == next &&
            (data.isNotEmpty() || total == 0L) && next <= total && part.getBoolean("done") == (next == total)) {
            "文件传输不完整，请刷新后再试"
        }
        output.write(data)
        offset = next
        progress(offset)
    } while (offset < total)
}

internal suspend fun writeImageFile(threadId: String, image: JSONObject, target: File, originals: ImageOriginals?,
    resolved: Boolean, chunk: suspend (String, String, Long) -> JSONObject) {
    suspend fun download() {
        target.outputStream().use { output ->
            readFileParts(image.getLong("size"), output) { chunk(threadId, image.getString("id"), it) }
        }
    }
    if (originals == null) download() else originals.write(threadId, image, target, resolved, ::download)
}

// Share the existing encrypted, per-thread file reader. No arbitrary URL or path
// is fetched by the phone. Decode sampled bitmaps and bound the disk cache.
class MessageImageLoader(context: Context,computer:String="") {
    private val cache = File(context.cacheDir, "message-images/"+computer.replace(Regex("[^A-Za-z0-9_-]"),"_").ifBlank{"legacy"})
    private val slots = Semaphore(2)
    private val http=OkHttpClient.Builder().callTimeout(30,TimeUnit.SECONDS).build()
    suspend fun remote(source:String):Bitmap=slots.withPermit{withContext(Dispatchers.IO){
        // This client has no pairing headers, cookies, account tokens or custom
        // certificate trust. Only an explicit HTTP(S) Markdown image is fetched.
        val id=MessageDigest.getInstance("SHA-256").digest(source.toByteArray()).joinToString(""){"%02x".format(it)}
        cache.mkdirs();val target=File(cache,"remote-$id.jpg")
        if(target.exists()){target.setLastModified(System.currentTimeMillis());return@withContext decode(target)}
        val temp=File.createTempFile("remote-",".part",cache)
        try{
            http.newCall(Request.Builder().url(source).build()).execute().use{response->
                check(response.isSuccessful){"图片服务暂时不可用"}
                val body=response.body?:error("图片内容为空")
                require(body.contentLength()<=50L*1024*1024){"图片超过 50 MB"}
                body.byteStream().use{input->temp.outputStream().use{output->
                    val buffer=ByteArray(32768);var total=0L
                    while(true){coroutineContext.ensureActive();val count=input.read(buffer);if(count<0)break;total+=count;require(total<=50L*1024*1024){"图片超过 50 MB"};output.write(buffer,0,count)}
                }}
            }
            val bitmap=decode(temp)
            val saved=File.createTempFile("thumbnail-",".part",cache)
            try{saved.outputStream().use{check(bitmap.compress(Bitmap.CompressFormat.JPEG,88,it))};check(saved.renameTo(target))}finally{saved.delete()}
            trim(target);bitmap
        }finally{temp.delete()}
    }}
    internal suspend fun load(threadId: String, image: JSONObject, originals: ImageOriginals? = null,
        chunk: suspend (String, String, Long) -> JSONObject): Bitmap = slots.withPermit {
        withContext(Dispatchers.IO) {
            val id = image.optString("id")
            require(id.matches(Regex("[a-f0-9]{32}"))) { "图片不可用，电脑上的原文件可能已被清理" }
            require(image.optLong("size") in 1..50L * 1024 * 1024) { "图片超过 50 MB，请保存后查看" }
            cache.mkdirs()
            val scope = MessageDigest.getInstance("SHA-256").digest(threadId.toByteArray()).joinToString("") { "%02x".format(it) }
            val target = File(cache, "$scope-$id-${image.getLong("size")}.jpg")
            if (!target.exists()) {
                val temp = File.createTempFile("loading-", ".part", cache)
                try {
                    writeImageFile(threadId, image, temp, originals, false, chunk)
                    val bitmap = decode(temp)
                    val saved = File.createTempFile("thumbnail-", ".part", cache)
                    try {
                        saved.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it)) }
                        check(saved.renameTo(target)) { "缩略图保存失败，请重试" }
                    } finally { saved.delete() }
                    trim(target)
                    bitmap
                } finally { temp.delete() }
            } else {
                target.setLastModified(System.currentTimeMillis())
                decode(target)
            }
        }
    }
    private fun decode(file: File): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (bounds.outWidth / sample > 1024 || bounds.outHeight / sample > 1024) sample *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: error("图片格式暂不支持，可保存原图查看")
    }
    private fun trim(keep: File) {
        val files = cache.listFiles()?.filter { it.extension == "jpg" }?.sortedBy { it.lastModified() }.orEmpty()
        var total = files.sumOf { it.length() }
        for (file in files) if (total > 32L * 1024 * 1024 && file != keep) { total -= file.length(); file.delete() }
    }
}

internal fun JSONObject.isImageTool() = optString("role")=="tool" && optString("type") in setOf("imageView","imageGeneration")

// 0.9.28 links tool images only in the artifact list. Match the exact local
// path in this snapshot; never ask the phone to open a path or fetch a URL.
internal fun JSONObject.displayImages(artifacts:List<JSONObject>):List<JSONObject> {
    val attached=optJSONArray("attachments").objects().filter{it.optString("type")=="image"}
    if(!isImageTool())return attached
    val formats=setOf("image/png","image/jpeg","image/webp","image/gif","image/bmp","image/heic","image/heif")
    fun ready(file:JSONObject)=file.optBoolean("available",true) && file.optString("mime") in formats && file.optString("id").matches(Regex("[a-f0-9]{32}"))
    if(attached.isNotEmpty())return attached.filter(::ready)
    val tool=runCatching{JSONObject(optString("text"))}.getOrNull()?:return emptyList()
    if(tool.optString("type")!=optString("type") || tool.optString("id")!=optString("id"))return emptyList()
    val path=listOf("savedPath","path","result").firstNotNullOfOrNull{key->(tool.opt(key) as? String)?.takeIf{it.isNotBlank()}}?:return emptyList()
    if(!path.startsWith('/') && !Regex("^[A-Za-z]:[/\\\\]").containsMatchIn(path))return emptyList()
    return listOfNotNull(artifacts.firstOrNull{it.optString("path")==path && ready(it)})
}

@Composable fun MessageImages(images: List<JSONObject>, connected: Boolean, load: suspend (JSONObject) -> Bitmap, preview: (JSONObject) -> Unit) {
    if (images.isEmpty()) return
    Column(Modifier.widthIn(max=330.dp).fillMaxWidth().padding(bottom=8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        images.chunked(2).forEach { row ->
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                row.forEachIndexed { index, image ->
                    key(image.optString("id").ifBlank { image.optString("path") }, index) {
                        var bitmap by remember(image.optString("id")) { mutableStateOf<Bitmap?>(null) }
                        var failure by remember(image.optString("id")) { mutableStateOf<String?>(null) }
                        var retry by remember { mutableIntStateOf(0) }
                        LaunchedEffect(image.optString("id"),connected,retry) {
                            failure=null
                            try { bitmap=load(image) }
                            catch(e: CancellationException) { throw e }
                            catch(e: Exception) { failure=if(!image.optBoolean("available",true)) "原图片已失效" else if(!connected) "连接电脑后加载" else e.message ?: "图片加载失败" }
                        }
                        Surface(onClick={if(image.optString("id").isNotBlank()) { if(bitmap!=null)preview(image) else if(failure!=null)retry++ }},modifier=Modifier.weight(1f).height(168.dp),shape=RoundedCornerShape(14.dp),color=MaterialTheme.colorScheme.surfaceVariant,border=BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant)) {
                            Box(contentAlignment=Alignment.Center) {
                                val ready=bitmap
                                if(ready!=null)Image(ready.asImageBitmap(),"图片附件：${image.optString("name")}，点击预览",Modifier.fillMaxSize(),contentScale=ContentScale.Fit)
                                else if(failure!=null)Column(Modifier.padding(12.dp),horizontalAlignment=Alignment.CenterHorizontally) { PocketIcon("图片");Spacer(Modifier.height(8.dp));Text(failure!!,fontSize=12.sp);Text(image.optString("name"),fontSize=12.sp,maxLines=2,overflow=TextOverflow.Ellipsis);if(connected&&image.has("id"))Text("点击重试",fontSize=12.sp,color=MaterialTheme.colorScheme.secondary) }
                                else CircularProgressIndicator(Modifier.size(22.dp),strokeWidth=2.dp)
                            }
                        }
                    }
                }
            }
        }
    }
}
