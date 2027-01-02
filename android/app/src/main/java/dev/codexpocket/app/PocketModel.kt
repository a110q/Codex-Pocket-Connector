package dev.codexpocket.app

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.io.File

fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
fun JSONObject.label(): String = optString("title").ifBlank { optString("label").ifBlank { "未命名会话" } }
fun JSONObject.computerName():String=optString("alias").takeIf{it.isNotBlank()&&it!="null"}?:optString("name").takeIf{it.isNotBlank()&&it!="null"}?:"我的电脑"

class PocketModel(private val context: Context,filename:String="pocket-state.enc",private val requireLan:Boolean=false,private val selfHostedService:JSONObject?=null) {
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val handler = Handler(Looper.getMainLooper())
    private val store = SecureStore(context,filename)
    private val connectionLog=ConnectionLog(File(context.filesDir,"connection-diagnostics.log"))
    val connectionDetails:String get()=connectionLog.recent()
    private var saved = store.load()
    var profile by mutableStateOf(saved.optJSONObject("profile")); private set
    var computers by mutableStateOf(saved.optJSONArray("computers").objects().ifEmpty{listOfNotNull(profile)});private set
    private var computerStates=(saved.optJSONObject("computerStates")?:JSONObject()).also { states ->
        // Older snapshots can contain already-merged placeholder duplicates.
        // Reload only this derived cache; keep pairings, drafts and operations.
        if (saved.optInt("timelineFormat") < 3) {
            saved.remove("snapshot")
            states.keys().forEach { states.optJSONObject(it)?.remove("snapshot") }
        }
    }
    private var pendingScannedPair=saved.optString("pendingScan").takeIf{it.isNotBlank()&&it!="null"}
    var status by mutableStateOf(if (profile == null) "尚未连接电脑" else "等待连接"); private set
    var connected by mutableStateOf(false); private set
    internal var connectorRelease by mutableStateOf<ConnectorRelease?>(null); private set
    var connectionState by mutableStateOf<ConnectionState?>(null); private set
    var runtimeAvailability by mutableStateOf("pending"); private set
    val runtimeStatusAvailable get() = connected && runtimeAvailability == "available"
    val runtimeStatusNotice get() = when {
        !connected -> "当前显示上次状态，连接后自动更新"
        runtimeAvailability == "unavailable" -> "运行状态暂未同步，正在自动重试"
        runtimeAvailability == "partial" -> "部分对话的状态尚未确认，数量可能不完整"
        runtimeAvailability == "pending" -> "正在同步电脑上的运行状态"
        else -> null
    }
    var threads by mutableStateOf(saved.optJSONArray("threads").objects().map(::normalizeLocalThreadHost)); private set
    var projects by mutableStateOf<List<JSONObject>>(localProjects(saved.optJSONArray("projects").objects())); private set
    var projectListIssue by mutableStateOf<String?>(null); private set
    var models by mutableStateOf<List<JSONObject>>(emptyList()); private set
    var snapshot by mutableStateOf(saved.optJSONObject("snapshot")); private set
    var selected by mutableStateOf<JSONObject?>(null); private set
    private var listVerified by mutableStateOf(false)
    internal val petAvailability get() = if (listVerified && !showArchived) runtimeAvailability else "pending"
    private var snapshotFresh by mutableStateOf(false)
    // Legacy live snapshots can confirm a transition out of history, not a
    // standing guarantee that the next send will be accepted.
    private fun JSONObject.hasWriterSignal():Boolean = if(has("sendAccess"))
        optString("sendAccess")=="direct" && optBoolean("live",true) else optBoolean("live")
    internal val chatSendAccess:ChatSendAccess get() {
        val thread=selected ?: return ChatSendAccess.VERIFY
        val data=snapshot
        val key=threadIdentity(thread)
        if(thread.optBoolean("archived") || thread.optString("managementStatus")=="pending")return ChatSendAccess.READ_ONLY
        if(!connected || !snapshotFresh || data?.optJSONObject("thread")?.let(::threadIdentity)!=key)return ChatSendAccess.VERIFY
        if(data.optString("sendAccess")=="read-only")return ChatSendAccess.READ_ONLY
        if(ownerRefusal?.first==key)return ChatSendAccess.REFUSED
        if(loadingThread || loadingHistory || chatSyncIssue!=null || data.optJSONObject("history")?.optBoolean("hasLater")==true ||
            !data.has("sendAccess") || !data.hasWriterSignal())return ChatSendAccess.VERIFY
        return ChatSendAccess.DIRECT
    }
    private var progressByThread by mutableStateOf(emptyMap<String,Pair<String,String>>())
    internal fun progressFor(thread:JSONObject):String? = progressByThread[threadIdentity(thread)]
        ?.takeIf { it.first == thread.turnIdOrNull("activeTurnId") && threadActivity(thread)==ThreadActivity.RUNNING }?.second
    // The encrypted per-computer snapshot already remembers the last successfully opened chat.
    internal val recentThread:JSONObject? get() {
        if(!connected || !listVerified || profile?.optBoolean("approved")!=true)return null
        val key=snapshot?.optJSONObject("thread")?.let(::threadIdentity)?:return null
        return threads.firstOrNull { threadIdentity(it)==key && !it.optBoolean("archived") && it.optString("managementStatus")!="pending" }
    }
    internal var sendReceipt by mutableStateOf<Pair<String,SendReceipt>?>(null);private set
    private fun queuePreferences(cache:JSONObject)=cache.optJSONArray("steerOnly")?.let{a->(0 until a.length()).map{a.getString(it)}.toSet()}.orEmpty()
    private var steerOnly by mutableStateOf(queuePreferences(saved))
    val queueDisabled get()=selected?.let{threadIdentity(it) in steerOnly}==true
    fun toggleQueue(){
        val key=selected?.let(::threadIdentity)?:return
        steerOnly=if(key in steerOnly)steerOnly-key else steerOnly+key
        persist()
    }
    internal fun submissionModes():List<SubmissionMode> {
        val data=snapshot?:return emptyList()
        val thread=data.optJSONObject("thread")?:return emptyList()
        val modes=data.optJSONArray("sendModes")?:return emptyList()
        if(!connected || !snapshotFresh || chatSendAccess==ChatSendAccess.READ_ONLY || !data.optBoolean("live") || chatSyncIssue!=null || loadingThread || loadingHistory ||
            data.optJSONObject("history")?.optBoolean("hasLater")==true || selected?.let(::threadIdentity)!=threadIdentity(thread) ||
            thread.turnIdOrNull("activeTurnId")==null || threadActivity(thread,data.optJSONArray("requests"))!=ThreadActivity.RUNNING)return emptyList()
        return SubmissionMode.entries.filter { mode -> (!queueDisabled || mode!=SubmissionMode.QUEUE) && (0 until modes.length()).any { modes.optString(it)==mode.wire } }
    }
    private var completedChats by mutableStateOf(saved.optJSONArray("completedChats")?.let{a->(0 until a.length()).map{a.getString(it)}.toSet()}.orEmpty())
    fun hasUnseenCompletion(thread:JSONObject)=threadIdentity(thread) in completedChats
    private fun observeCompletion(previous:JSONObject?,next:JSONObject):JSONObject{
        if(previous===next)return next
        // Always derive this local field here, never accept it from a remote row.
        val record=observedCompletion(previous,next,System.currentTimeMillis())
        next.put("pocketCompletion",record)
        val key=threadIdentity(next);val activity=threadActivity(next)
        val viewing=foreground&&selected?.let(::threadIdentity)==key
        if(activity.actionable||viewing||next.optBoolean("archived"))completedChats=completedChats-key
        else if(record!=null&&previous!=null&&threadActivity(previous).inFlight)completedChats=completedChats+key
        return next
    }
    private val threadBackStack = mutableListOf<Pair<JSONObject,JSONObject?>>()
    var error by mutableStateOf<String?>(null)
    var notice by mutableStateOf<String?>(null)
    var projectSearch by mutableStateOf("")
    var taskSearch by mutableStateOf("")
    var showArchived by mutableStateOf(false);private set
    var scrollRequest by mutableIntStateOf(0); private set
    var collapsedProjects by mutableStateOf(setOf<String>())
    var busy by mutableStateOf(false); private set
    var pairing by mutableStateOf(profile != null && profile?.optBoolean("approved") != true); private set
    var pendingOperation by mutableStateOf(ThreadSettingsState.pendingOther(saved)); private set
    private var settingsByThread by mutableStateOf(ThreadSettingsState.restore(saved))
    private val settingsChecks = mutableMapOf<String, Job>()
    internal val currentSettings get() = selected?.let { settingsByThread[threadIdentity(it)] }
    internal val canEditSettings get() = connected && !loadingThread && !checkingContinuation &&
        selected?.optBoolean("archived") != true && selected?.optString("managementStatus") != "pending" &&
        (!busy || pendingOperation?.isChatSend() == true) && selected?.let(::threadIdentity) != null &&
        snapshot?.optJSONObject("thread")?.let(::threadIdentity) == selected?.let(::threadIdentity)
    internal val canChangePermissions get() = canEditSettings && !busy && pendingOperation == null
    var pendingStatus by mutableStateOf(""); private set
    private var computerGeneration=0
    private var supportsReceipts=false
    private var supportsTurnSettings=false
    private var supportsFileLinks=false
    private var supportsFileApproval=false
    private var supportsFileDirectOpen=false
    private var supportsLargeChunks=false
    @Volatile private var imageOriginals: ImageOriginals? = null
    private fun resetImageOriginals(enabled: Boolean = imageOriginals != null) {
        imageOriginals = if (enabled) ImageOriginals(::verifyImage) else null
    }
    private fun clearFileLinkCapabilities(){
        supportsFileLinks=false
        supportsFileApproval=false
        supportsFileDirectOpen=false
        supportsLargeChunks=false
        resetImageOriginals(false)
    }
    private var supportsHtmlPreview=false
    private var receiptPolling:Job?=null
    private var pendingCompletion:Pair<String,(JSONObject)->Unit>?=null
    val canSwitchComputer get()=!busy||pendingOperation!=null
    var appearance by mutableStateOf(saved.optString("appearance", "system")); private set
    var showContextUsage by mutableStateOf(saved.optBoolean("showContextUsage")); private set
    fun toggleContextUsage() {
        showContextUsage = !showContextUsage
        saved.put("showContextUsage",showContextUsage)
        persist()
        if (showContextUsage) refreshSelectedSnapshot(force=true)
    }
    private var drafts by mutableStateOf(DraftBook(saved.optJSONObject("drafts")?.let { obj -> obj.keys().asSequence().associateWith { obj.optString(it) } }.orEmpty()))
    var draft: String
        get() = selected?.let { drafts.text(it.optString("hostId", "local"), it.optString("id")) }.orEmpty()
        set(text) { selected?.let { drafts = drafts.withDraft(it.optString("hostId", "local"), it.optString("id"), text); persistSoon() } }
    init {
        val legacy = saved.optString("draft")
        val thread = snapshot?.optJSONObject("thread")
        if (legacy.isNotEmpty() && thread != null && thread.optString("id").isNotBlank()) {
            drafts = drafts.withDraft(thread.optString("hostId", "local"), thread.optString("id"), legacy)
        }
    }
    private var referenceDrafts by mutableStateOf(saved.optJSONObject("referenceDrafts")?.let{obj->obj.keys().asSequence().associateWith{key->obj.optJSONArray(key)?.let{a->(0 until a.length()).map{a.getString(it)}}.orEmpty()}}.orEmpty())
    fun referencesFor(key:String=imageDraftKey)=referenceDrafts[key].orEmpty()
    fun addReference(path:String){val key=imageDraftKey;if(referencesFor(key).size>=20){error="每条消息最多引用 20 个文件";return};referenceDrafts=referenceDrafts+(key to (referencesFor(key)+path).distinct());if(!draft.contains("@$path"))draft=draft+" @$path ";persist()}
    fun removeReference(path:String){val key=imageDraftKey;referenceDrafts=referenceDrafts+(key to referencesFor(key).filter{it!=path});persist()}
    fun toolMutation(action:String,args:JSONObject,onSuccess:(JSONObject)->Unit={}){if(!connected||busy)return;mutate(action,args,onSuccess)}
    fun renameThread(thread:JSONObject,name:String){toolMutation("thread.rename",JSONObject().put("threadId",thread.getString("id")).put("hostId",thread.optString("hostId","local")).put("name",name)){r->if(r.optBoolean("verified")){val copy=JSONObject(thread.toString()).put("title",r.optString("name",name));threads=threads.map{if(it.optString("id")==thread.optString("id"))copy else it};if(selected?.optString("id")==thread.optString("id"))selected=copy;notice="对话已重命名"}else error="名称已提交，请刷新确认"}}
    private var outgoing by mutableStateOf(saved.optJSONObject("outgoingImages")?.let{obj->obj.keys().asSequence().associateWith{key->obj.optJSONArray(key).objects().mapNotNull{try{OutgoingImage.restore(it).takeIf{image->File(image.path).isFile}}catch(_:Exception){null}}}}.orEmpty())
    private fun restoredFiles(value:JSONObject?)=value?.let{obj->obj.keys().asSequence().associateWith{key->obj.optJSONArray(key).objects().mapNotNull{try{OutgoingFile.restore(it).takeIf{f->File(f.path).isFile}}catch(_:Exception){null}}}}.orEmpty()
    private var outgoingFiles by mutableStateOf(restoredFiles(saved.optJSONObject("outgoingFiles")))
    var toolRevision by mutableIntStateOf(0);private set
    var supportsFiles by mutableStateOf(false);private set
    private var computerLimitMB: Int? = null
    private var computerLimitRevision: Long? = null
    var maxFileMB by mutableIntStateOf(DEFAULT_UPLOAD_MB); private set
    private var needsFileUpdate by mutableStateOf(false)
    val fileUploadHint get() = "最多 4 个文件，单个文件不超过 $maxFileMB MB。" +
        if (needsFileUpdate) "更新电脑连接器后可使用更高上限。" else ""
    private fun updateFileLimit() {
        maxFileMB = effectiveFileLimit(computerLimitMB, computerLimitRevision, account?.maxFileMB, account?.uploadRevision)
        needsFileUpdate = computerLimitMB == null && (account?.maxFileMB ?: 0) > DEFAULT_UPLOAD_MB
    }
    private fun receiveFileLimit(data: JSONObject?) {
        computerLimitMB = (data?.opt("maxFileMB") as? Int)?.takeIf { it in 1..MAX_UPLOAD_MB }
        computerLimitRevision = (data?.opt("uploadRevision") as? Number)?.takeIf { it is Long || it is Int }
            ?.toLong()?.takeIf { it >= 0 && computerLimitMB != null }
        updateFileLimit()
    }
    private fun checkFileSize(file: OutgoingFile) {
        require(file.size <= uploadBytes(maxFileMB)) { "单个文件最多 $maxFileMB MB，请移除超限文件后重试。草稿已保留。" }
    }
    fun filesFor(key:String)=outgoingFiles[key].orEmpty()
    fun addFiles(uris:List<android.net.Uri>,key:String=imageDraftKey) {
        if(busy||uris.isEmpty())return
        if(!supportsFiles){error="请先更新电脑连接器，再上传文件";return}
        if(filesFor(key).size+uris.size>4){error="每条消息最多添加 4 个文件";return}
        val limit = maxFileMB
        scope.launch { busy=true;imageStatus="正在读取附件…";error=null
            try { val added=withContext(Dispatchers.IO){val result=mutableListOf<OutgoingFile>();try{uris.forEach{result.add(OutgoingFile.import(context,it,limit))};result}catch(e:Exception){result.forEach{File(it.path).delete()};throw e}}
                outgoingFiles=outgoingFiles+(key to (filesFor(key)+added));persist()
                added.forEach(::checkFileSize)
            }catch(e:CancellationException){throw e}catch(e:Exception){error=e.message?:"无法读取文件"}finally{busy=false;imageStatus=null}
        }
    }
    fun removeFile(key:String,id:String) {
        if(busy)return
        val file = filesFor(key).find { it.id == id } ?: return
        // Release any unfinished reservation on this computer. A completed file
        // is kept by the receiver and offline reservations still expire normally.
        if(connected && supportsFiles)request("file.upload.cancel",JSONObject().put("uploadId",id)){_,_->}
        File(file.path).delete()
        outgoingFiles=outgoingFiles+(key to filesFor(key).filter{it.id!=id});persist()
    }
    private suspend fun uploadFiles(key:String):List<String> {
        if(filesFor(key).isNotEmpty())require(supportsFiles){"电脑连接器尚不支持附件，请先更新电脑端"}
        return filesFor(key).mapIndexed { index,file->
            checkFileSize(file)
            val sha=withContext(Dispatchers.IO){val hash=java.security.MessageDigest.getInstance("SHA-256");File(file.path).inputStream().use{input->val bytes=ByteArray(64*1024);while(true){val count=input.read(bytes);if(count<0)break;hash.update(bytes,0,count)}};hash.digest().joinToString(""){"%02x".format(it)}}
            checkFileSize(file)
            val start=rpc("file.upload.start",JSONObject().put("uploadId",file.id).put("threadId",key).put("size",file.size).put("name",file.name).put("mime",file.mime).put("sha256",sha))
            var offset=start.getLong("nextOffset");require(offset in 0..file.size){"文件上传进度无效"}
            while(offset<file.size) {
                checkFileSize(file)
                imageStatus="上传附件 ${index+1}/${filesFor(key).size} · ${offset*100/file.size}%"
                val bytes=withContext(Dispatchers.IO){java.io.RandomAccessFile(file.path,"r").use{input->input.seek(offset);ByteArray(minOf(192L*1024,file.size-offset).toInt()).also{input.readFully(it)}}}
                val next=offset+bytes.size
                val part=rpc("file.upload.chunk",JSONObject().put("uploadId",file.id).put("offset",offset).put("data",android.util.Base64.encodeToString(bytes,android.util.Base64.NO_WRAP)))
                require(part.getLong("nextOffset")==next){"文件传输不完整"};offset=next
            }
            checkFileSize(file)
            rpc("file.upload.finish",JSONObject().put("uploadId",file.id));file.id
        }
    }
    var imageStatus by mutableStateOf<String?>(null);private set
    val imageDraftKey get()=selected?.optString("id")?:"__new__"
    fun imagesFor(key:String)=outgoing[key].orEmpty()
    fun addImages(uris:List<android.net.Uri>,key:String=imageDraftKey) {
        if(busy||uris.isEmpty())return
        if(imagesFor(key).size+uris.size>4){error="每条消息最多添加 4 张图片";return}
        scope.launch {
            busy=true;imageStatus="正在处理图片…";error=null
            try { val added=withContext(Dispatchers.IO){val result=mutableListOf<OutgoingImage>();try{uris.forEach{result.add(OutgoingImage.import(context,it))};result}catch(e:Exception){result.forEach{File(it.path).delete()};throw e}}
                outgoing=outgoing+(key to (imagesFor(key)+added));persist()
            }catch(e:CancellationException){throw e}catch(e:Exception){error=e.message?:"无法读取图片"}finally{busy=false;imageStatus=null}
        }
    }
    fun removeImage(key:String,id:String) { if(busy)return;imagesFor(key).find{it.id==id}?.let{File(it.path).delete()};outgoing=outgoing+(key to imagesFor(key).filter{it.id!=id});persist() }
    private suspend fun uploadImages(key:String):List<String> {
        return imagesFor(key).mapIndexed{index,image->
            val bytes=withContext(Dispatchers.IO){File(image.path).readBytes()}
            val sha=java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}
            val start=rpc("image.upload.start",JSONObject().put("uploadId",image.id).put("threadId",key).put("size",bytes.size).put("mime",image.mime).put("sha256",sha))
            var offset=start.getInt("nextOffset")
            require(offset in 0..bytes.size){"图片上传进度无效"}
            while(offset<bytes.size){
                imageStatus="上传图片 ${index+1}/${imagesFor(key).size} · ${offset*100/bytes.size}%"
                val end=minOf(offset+192*1024,bytes.size)
                val part=rpc("image.upload.chunk",JSONObject().put("uploadId",image.id).put("offset",offset).put("data",android.util.Base64.encodeToString(bytes.copyOfRange(offset,end),android.util.Base64.NO_WRAP)))
                require(part.getInt("nextOffset")==end){"图片传输不完整"};offset=end
            }
            rpc("image.upload.finish",JSONObject().put("uploadId",image.id));image.id
        }
    }
    private fun sendWithImages(action:String,args:JSONObject,key:String,success:(JSONObject)->Unit={}) {
        if(pendingOperation!=null){error="上一条操作结果待确认，请先检查会话";return}
        if(busy)return
        busy=true;error=null
        scope.launch {
            try {
                filesFor(key).forEach(::checkFileSize)
                val ids=uploadImages(key)
                args.put("fileReferences",JSONArray(referencesFor(key))).put("imageUploadIds",JSONArray(ids)).put("fileUploadIds",JSONArray(uploadFiles(key)))
                filesFor(key).forEach(::checkFileSize)
                check(connected && pendingOperation==null){"连接状态已变化，草稿未发送。"}
                if(action!="thread.create"){
                    val host=args.optString("hostId","local")
                    check(selected?.optString("id")==key && selected?.optString("hostId","local")==host){"已切换对话，草稿未发送。"}
                    check(chatSendAccess!=ChatSendAccess.READ_ONLY){ChatSendAccess.READ_ONLY.label}
                    if(action=="message.submit")check(submissionModes().any{it.wire==args.optString("mode")} &&
                        snapshot?.optJSONObject("thread")?.turnIdOrNull("activeTurnId")==args.optString("expectedTurnId")){"任务已变化，草稿未发送。"}
                    if(drafts.text(host,key)==args.optString("text"))drafts=drafts.withDraft(host,key,"")
                    scrollRequest++
                }
                busy=false
                mutate(action,args){result->success(result)}
            }catch(e:CancellationException){throw e}catch(e:Exception){busy=false;error=e.message?:"附件发送失败，草稿已保留"}finally{imageStatus=null}
        }
    }
    var loadingThread by mutableStateOf(false); private set
    var loadingHistory by mutableStateOf(false); private set
    var historyError by mutableStateOf<String?>(null); private set
    private var historyRequest: Any? = null
    private fun resetHistoryRequest() { historyRequest=null;loadingHistory=false;historyError=null }
    var supportsConversationSearch by mutableStateOf(false); private set
    var chatSearch by mutableStateOf(ConversationSearchState()); private set
    var locatedSearchResult by mutableStateOf<JSONObject?>(null); private set
    var locatedSearchQuery by mutableStateOf(""); private set
    var searchLocationRequest by mutableIntStateOf(0); private set
    fun clearSearchLocation(){locatedSearchResult=null;locatedSearchQuery=""}
    private fun resetChatSearch(){chatSearch.cancel();chatSearch=ConversationSearchState();clearSearchLocation()}
    var detailMessage by mutableStateOf<JSONObject?>(null); private set
    var detailChunks by mutableStateOf<List<String>>(emptyList()); private set
    var detailLoading by mutableStateOf(false); private set
    var detailDone by mutableStateOf(false); private set
    var detailError by mutableStateOf<String?>(null); private set
    var detailSearchQuery by mutableStateOf(""); private set
    var detailStartOffset by mutableIntStateOf(0); private set
    var detailLocal by mutableStateOf(false); private set
    private var detailOffset = 0
    private var detailMode = "text"
    private var detailGeneration = 0
    var downloadStatus by mutableStateOf<String?>(null); private set
    var previewKind by mutableStateOf<String?>(null); private set
    var previewUrl by mutableStateOf(""); private set
    var previewExpanded by mutableStateOf(false); private set
    var previewArtifact by mutableStateOf<JSONObject?>(null); private set
    var previewFile by mutableStateOf<File?>(null); private set
    var previewLoading by mutableStateOf(false); private set
    var previewError by mutableStateOf<String?>(null); private set
    var previewRevision by mutableIntStateOf(0); private set
    private var previewJob: Job? = null
    private var messageImages = MessageImageLoader(context,profile?.optString("hostId").orEmpty())
    suspend fun attachmentBitmap(image: JSONObject): android.graphics.Bitmap {
        val threadId = selected?.optString("id") ?: error("请先打开对话")
        val loader = messageImages
        val originals = imageOriginals
        val bitmap = loader.load(threadId, image, originals) { id, file, offset ->
            check(loader === messageImages && originals === imageOriginals && selected?.optString("id") == id) { "对话已切换" }
            chunk(id, file, offset)
        }
        check(loader === messageImages && originals === imageOriginals && selected?.optString("id") == threadId) { "对话已切换" }
        return bitmap
    }
    suspend fun inlineImageBitmap(link:String):android.graphics.Bitmap {
        if(link.startsWith("https://",true)||link.startsWith("http://",true))return messageImages.remote(link)
        val thread=selected?:error("请先打开对话")
        val threadId=thread.getString("id");val generation=computerGeneration
        val artifact=snapshot?.optJSONArray("artifacts").objects().find{it.optString("path")==link}
            ?:rpc("file.resolve",FilePreviewLink(thread,link).args("check")).optJSONObject("artifact")
            ?:error("图片尚未获准读取，请点开链接查看。")
        check(generation==computerGeneration&&selected?.optString("id")==threadId){"对话已切换"}
        require(artifact.optString("mime").startsWith("image/")){"此链接不是图片"}
        return attachmentBitmap(artifact)
    }
    var foreground = false; private set
    private var connection: PocketConnection? = null
    private var account: AccountAuthorization? = null
    fun authorizeAccount(next: AccountAuthorization) {
        val previous=saved.optString("accountUserId")
        if(previous.isNotBlank()&&previous!=next.userId)forgetAll()
        account=next;updateFileLimit();saved.put("accountUserId",next.userId)
        computers.forEach{it.put("accountToken",next.token)};profile?.put("accountToken",next.token);persist();TaskMonitorService.configurationChanged(context)
        pendingScannedPair?.let{text->pendingScannedPair=null;persist();pair(text)}
    }
    fun clearAccountAccess() {
        if (foreground || pausedLink == null) stop()
        account=null;computers.forEach{it.remove("accountToken")};profile?.remove("accountToken");persist()
    }
    private var pairingJob: Job? = null
    private var pairingRequest: Job? = null
    private var reconnect: Runnable? = null
    private var failures = 0
    private var networkWatch: ConnectivityManager.NetworkCallback? = null
    private val connectivity get() = context.getSystemService(ConnectivityManager::class.java)
    private fun watchNetwork() {
        if (networkWatch != null) return
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var last: Network? = null
            private var lost = false
            override fun onLost(network: Network) {
                if (last == network) lost = true
            }
            override fun onAvailable(network: Network) {
                if (networkWatch !== this || !foreground) return
                val changed = lost || (last != null && last != network)
                lost = false
                last = network
                if (changed || connectionState?.retry == true) networkRestored()
            }
        }
        try {
            connectivity.registerDefaultNetworkCallback(callback, handler)
            networkWatch = callback
        } catch (_: RuntimeException) { /* Socket deadlines and normal retry still apply. */ }
    }
    internal fun networkRestored() {
        val state = connectionState ?: return
        if (!foreground || profile?.optBoolean("approved") != true) return
        if (state.ready || state.waitingForCodex) {
            connection?.verifyNetwork()
        } else if (state.retry || (!requireLan && (
                state == ConnectionState.COMPUTER_OFFLINE || state == ConnectionState.CONNECTING_DESKTOP ||
                state == ConnectionState.RELAY_CONNECTED || state == ConnectionState.CONNECTING))) {
            connectionLog.record("network.changed reconnect")
            connect()
        }
    }
    private class PausedLink(val socket:PocketConnection, val peer:JSONObject, val authorization:AccountAuthorization?, val until:Long)
    private var pausedLink:PausedLink? = null
    private val expireLink = Runnable { discardPausedConnection() }
    internal fun discardPausedConnection() {
        handler.removeCallbacks(expireLink)
        pausedLink?.socket?.close()
        pausedLink = null
    }
    internal fun pauseForBackground(pickingAttachment:Boolean) {
        // The monitor owns its own socket. Hand off immediately when enabled.
        val peer = profile
        val socket = connection
        val monitor = (TaskNotifications.enabled(context) && TaskNotifications.allowed(context)) || PetOptions.active(context)
        if (monitor || !connected || socket?.ready != true || peer == null) {
            stop()
            return
        }
        val grace = if (pickingAttachment) 25000L else 8000L
        val keep = PausedLink(socket, peer, account, android.os.SystemClock.elapsedRealtime() + grace)
        // Detach before stop. No UI request or event can use an unverified session.
        connection = null
        stop()
        pausedLink = keep
        handler.postDelayed(expireLink, grace)
        connectionLog.record("connection.park")
    }
    private fun resumeLink(peer:JSONObject):Boolean {
        val keep = pausedLink ?: return false
        pausedLink = null
        handler.removeCallbacks(expireLink)
        val previous = keep.authorization
        val verified = if (previous == null) account == null else account?.let {
            it.userId == previous.userId && it.token == previous.token && it.pin == previous.pin &&
                it.relay == previous.relay && peer.optString("hostId") in it.hostIds
        } == true
        if (verified && peer === keep.peer && android.os.SystemClock.elapsedRealtime() < keep.until) {
            connection = keep.socket
            if (keep.socket.resumeReadySession()) {
                connectionLog.record("connection.resume")
                return true
            }
            connection = null
            // A session replaced or revoked during an attachment picker is
            // terminal. A foreground transition must not retake the socket.
            keep.socket.endedState?.takeUnless { it.retry }?.let {
                connectionState=it;status=it.label
                return true
            }
        }
        keep.socket.close()
        return false
    }
    private var cacheWrite: Runnable? = null
    private fun persist() {
        try {
            saved.put("referenceDrafts",JSONObject().also{obj->referenceDrafts.forEach{(key,refs)->obj.put(key,JSONArray(refs))}})
            saved.put("outgoingFiles",JSONObject().also{obj->outgoingFiles.forEach{(key,files)->obj.put(key,JSONArray(files.map{it.json()}))}})
            saved.put("outgoingImages",JSONObject().also{obj->outgoing.forEach{(key,images)->obj.put(key,JSONArray(images.map{it.json()}))}})
            saved.put("timelineFormat", 3).put("profile", profile ?: JSONObject.NULL).put("threads", JSONArray(threads)).put("snapshot", snapshot ?: JSONObject.NULL)
                .put("completedChats",JSONArray(completedChats.toList()))
                .put("steerOnly",JSONArray(steerOnly.toList()))
                .put("settingsReceipts", ThreadSettingsState.persisted(settingsByThread.values))
                .put("pending", pendingOperation ?: JSONObject.NULL).put("drafts", JSONObject(drafts.entries)).put("projects", JSONArray(projects)).put("appearance", appearance)
            saved.remove("draft")
            profile?.let{p->
                computers=computers.filter{it.optString("hostId")!=p.optString("hostId")}+JSONObject(p.toString())
                val cache=JSONObject();listOf("threads","projects","snapshot","pending","settingsReceipts","drafts","outgoingImages","outgoingFiles","referenceDrafts","completedChats","steerOnly").forEach{cache.put(it,saved.opt(it))};computerStates.put(p.getString("hostId"),cache)
            }
            saved.put("computers",JSONArray(computers)).put("computerStates",computerStates)
            saved.put("pendingScan",pendingScannedPair?:JSONObject.NULL)
            store.save(saved)
        } catch (_: Exception) { error = "本地状态保存失败，请保留电脑端配对信息" }
    }
    private fun persistSoon() {
        cacheWrite?.let(handler::removeCallbacks)
        cacheWrite = Runnable { persist() }.also { handler.postDelayed(it, 1000) }
    }
    var chatSyncIssue by mutableStateOf<String?>(null); private set
    var checkingContinuation by mutableStateOf(false); private set
    private var continuedTurns by mutableStateOf(emptyMap<String,String>())
    val continuationAccepted get() = stoppedTurnId(snapshot)?.let { id ->
        selected?.let { continuedTurns[threadIdentity(it)] } == id
    } == true
    private var ownerRefusal by mutableStateOf<Pair<String,String>?>(null)
    private var chatSyncRequest:Any?=null
    private var liveChatUpdates=0L
    private var lastChatSnapshotAt=0L
    private fun resetChatSync(){
        snapshotFresh=false
        chatSyncRequest=null;chatSyncIssue=null;lastChatSnapshotAt=0L;loadingThread=false;checkingContinuation=false
    }
    private var taskPolling:Job?=null
    private var catalogPolling:Job?=null
    private var threadListRequest:Any?=null
    private var threadListQueued=false
    private var summaryVersion=0L
    private data class SummaryUpdate(val metadata:JSONObject,val version:Long,val source:String,val stream:String,val revision:Long?)
    private val summaryUpdates=mutableMapOf<String,SummaryUpdate>()
    private val summaryRuntime=mutableMapOf<String,JSONObject>()
    private val turnFields=listOf("activeTurnId","lastTurnId","lastTurnStatus","lastTurnCompletedAt","interruptionReason")
    private val runtimeFields=listOf("status","threadRuntimeStatus","activeFlags","runtimeInvalidated")+turnFields
    private var runtimeStream=""
    private var runtimeRevision=-1L
    private val retiredRuntimeStreams=mutableSetOf<String>()
    fun start() {
        foreground = true
        if(requireLan&&profile!=null&&!PocketConnection.isLanPairing(profile!!)){error="局域网模式只允许连接私有 IPv4 地址，请重新扫码";return}
        if(selfHostedService!=null&&profile?.let{!matchesSelfHostedService(it)}==true){error="请重新扫描当前自建中继的配对码";return}
        if (profile != null) {
            if (profile?.optBoolean("approved") == true) {
                TaskMonitorService.claimUi(context,this,profile!!)
                watchNetwork()
                if(catalogPolling?.isActive!=true)catalogPolling=scope.launch{
                    // Only fetch summaries. Opening every chat would download its
                    // history and make the list increasingly expensive to refresh.
                    while(isActive&&foreground){delay(5000);if(connected){refreshThreads();refreshProjects();refreshSelectedSnapshot()}}
                }
                if(taskPolling?.isActive!=true)taskPolling=scope.launch{
                    val peer=JSONObject(profile!!.toString());val poller=TaskComputerPoller(context,peer)
                    while(isActive&&foreground){
                        if(TaskNotifications.enabled(context)&&connected)try{poller.poll({action,args->rpc(action,args)},skipThread={selected?.optString("id")},canRead={foreground&&connected&&TaskNotifications.enabled(context)})}catch(e:CancellationException){throw e}catch(_:Exception){}
                        delay(15000)
                    }
                }
                if (connection == null) connect()
            } else if (pairingRequest?.isActive != true) waitForApproval()
        }
    }
    fun stop() {
        discardPausedConnection()
        networkWatch?.let { try { connectivity.unregisterNetworkCallback(it) } catch (_: RuntimeException) {} }
        networkWatch=null;failures=0
        closePreview();clearFileLinkCapabilities();resetHistoryRequest()
        chatSearch.cancel()
        connectionState=null;connectorRelease=null
        pauseSettingsChecks()
        foreground = false; resetChatSync(); reconnect?.let(handler::removeCallbacks); reconnect = null
        cacheWrite?.let(handler::removeCallbacks);cacheWrite=null
        receiptPolling?.cancel();receiptPolling=null
        if(pendingOperation!=null)busy=false
        pairingJob?.cancel(); pairingJob = null;taskPolling?.cancel();taskPolling=null;catalogPolling?.cancel();catalogPolling=null;projectListRequest=null;projectListQueued=false;threadListRequest=null;threadListQueued=false; connection?.close(); connection = null; connected = false; persist()
        TaskMonitorService.releaseUi(context,this)
    }
    private fun connect() {
        val p = profile ?: return
        pauseSettingsChecks()
        connectorRelease=null;snapshotFresh=false
        connectionState=ConnectionState.CONNECTING;status=ConnectionState.CONNECTING.label;connected=false
        clearFileLinkCapabilities();interruptFileLink()
        reconnect?.let(handler::removeCallbacks);reconnect=null
        resetSummaryConnection()
        connection?.close()
        if (resumeLink(p)) return
        lateinit var candidate: PocketConnection
        candidate = PocketConnection(p, { state -> handler.post {
            if (connection !== candidate || !foreground) return@post
            connectionState=state;status = state.label; connected = state.ready
            if (connected) failures=0
            if(!connected){
                clearFileLinkCapabilities();interruptFileLink()
                if(!state.waitingForCodex)connectorRelease=null
                pauseSettingsChecks()
                snapshotFresh=false;receiptPolling?.cancel();receiptPolling=null
                if(pendingOperation!=null){busy=false;pendingStatus="连接恢复后会继续确认操作结果。"}
            }
            reconnect?.let(handler::removeCallbacks);reconnect=null
            if (state.retry) {
                val delayMs = (650L shl failures.coerceAtMost(4))
                failures = (failures+1).coerceAtMost(4)
                reconnect = Runnable { if (foreground && !connected && connection===candidate) connect() }.also { handler.postDelayed(it, delayMs) }
            }
        } }, { event -> handler.post {
            if (connection !== candidate || !foreground) return@post
            when (event.optString("type")) {
                "desktop.status" -> if(connectionState?.waitingForCodex==true){
                    error=event.optString("error").takeIf{it.isNotBlank()}
                }
                "hello" -> {
                    resetSummaryConnection();resetHistoryRequest()
                    val capabilities=event.optJSONObject("capabilities")
                    connectorRelease=ConnectorRelease.from(event.opt("connectorVersion") as? String,
                        event.opt("connectorBuild") as? Int,BuildConfig.VERSION_NAME)
                    supportsTurnSettings=capabilities?.optBoolean("turn.settings.update")==true
                    supportsConversationSearch=capabilities?.optBoolean("thread.search")==true
                    event.optJSONObject("threadStatuses")?.let(::applyRuntimeStatuses)
                    supportsFileLinks=capabilities?.optBoolean("file.resolve")==true
                    supportsFileApproval=capabilities?.optBoolean("file.approval")==true
                    supportsFileDirectOpen=supportsFileLinks&&capabilities?.opt("file.directOpen")==true
                    supportsLargeChunks=capabilities?.opt("file.largeChunks")==true
                    resetImageOriginals(capabilities?.opt("file.revalidate")==true)
                    supportsHtmlPreview=capabilities?.optBoolean("preview.file.open")==true
                    if(event.has("capabilities")){
                        receiveFileLimit(event)
                        supportsFiles=capabilities?.optBoolean("file.upload")==true
                        supportsReceipts=capabilities?.optBoolean("command.status")==true
                    }
                    previewRevision++; error = event.optString("error").takeIf { it.isNotBlank() }
                    if(connected){watchPendingReceipt(0);resumeSettingsChecks();selected?.let { openThread(it) };refresh()}
                }
                "event" -> {
                    val change = event.optJSONObject("event") ?: return@post
                    if(change.optString("type")=="file.upload.limit")receiveFileLimit(change)
                    if(change.optString("type")=="threads.status")applyRuntimeStatuses(change)
                    if(change.optString("type")=="runtime.unavailable")applyRuntimeStatuses(JSONObject(change.toString()).put("availability","unavailable"))
                    if(change.optString("type")=="thread.managed"&&change.optBoolean("verified")){
                        applyThreadManagement("local:"+change.getString("threadId"),change.getString("action"));refresh()
                    }
                    if(change.optString("type") in listOf("mcp.updated","automation.updated","catalog.updated")){toolRevision++;if(change.optString("type")=="catalog.updated")refresh()}
                    if(change.optString("type")=="thread.updated")change.optJSONObject("data")?.let{data->
                        if(data.optJSONObject("thread")?.let(::threadIdentity)==selected?.let(::threadIdentity)){
                            if(data.optBoolean("live",true))liveChatUpdates++
                            acceptSnapshot(data);loadingThread=false;persistSoon()
                        }else if(updateThreadSummary(data)){
                            profile?.let{TaskNotifications.observe(context,it,data,true)};persistSoon()
                        }
                    }
                    if (change.optString("type") == "desktop.disconnected" || change.optString("type") == "desktop.incompatible") error = change.optString("error", "电脑上的 Codex 连接已变化")
                }
            }
        } }, onDiagnostic=connectionLog::record)
        connection = candidate; candidate.connect()
    }
    fun reconnectNow() { if (profile?.optBoolean("approved") == true) connect() else if (profile != null) waitForApproval() }
    private fun activateComputer(next:JSONObject?) {
        sendReceipt=null;progressByThread=emptyMap();listVerified=false;ownerRefusal=null
        continuedTurns=emptyMap()
        resetChatSearch();supportsConversationSearch=false
        val resume=foreground;stop();scope.cancel();pairingRequest=null;scope=CoroutineScope(SupervisorJob()+Dispatchers.Main)
        computerGeneration++;supportsHtmlPreview=false;resetHistoryRequest();supportsReceipts=false;supportsTurnSettings=false;pendingStatus="";pendingCompletion=null
        profile=next?.let{JSONObject(it.toString())};account?.let{profile?.put("accountToken",it.token)}
        val cache=next?.let{computerStates.optJSONObject(it.optString("hostId"))}?:JSONObject()
        threads=cache.optJSONArray("threads").objects().map(::normalizeLocalThreadHost);projects=localProjects(cache.optJSONArray("projects").objects());snapshot=cache.optJSONObject("snapshot");pendingOperation=ThreadSettingsState.pendingOther(cache)
        settingsByThread=ThreadSettingsState.restore(cache)
        completedChats=cache.optJSONArray("completedChats")?.let{a->(0 until a.length()).map{a.getString(it)}.toSet()}.orEmpty()
        steerOnly=queuePreferences(cache)
        referenceDrafts=cache.optJSONObject("referenceDrafts")?.let{obj->obj.keys().asSequence().associateWith{key->obj.optJSONArray(key)?.let{a->(0 until a.length()).map{a.getString(it)}}.orEmpty()}}.orEmpty()
        drafts=DraftBook(cache.optJSONObject("drafts")?.let{obj->obj.keys().asSequence().associateWith{obj.optString(it)}}.orEmpty())
        outgoing=cache.optJSONObject("outgoingImages")?.let{obj->obj.keys().asSequence().associateWith{key->obj.optJSONArray(key).objects().mapNotNull{try{OutgoingImage.restore(it).takeIf{image->File(image.path).isFile}}catch(_:Exception){null}}}}.orEmpty()
        outgoingFiles=restoredFiles(cache.optJSONObject("outgoingFiles"));supportsFiles=false;receiveFileLimit(null)
        selected=null;threadBackStack.clear();closeMessage();models=emptyList();busy=false;loadingThread=false;loadingHistory=false
        projectSearch="";taskSearch="";showArchived=false;collapsedProjects=emptySet();error=null;downloadStatus=null
        pairing=profile!=null&&profile?.optBoolean("approved")!=true;status=if(profile==null)"尚未连接电脑"else"等待连接"
        messageImages=MessageImageLoader(context,profile?.optString("hostId").orEmpty());persist();if(resume)start()
    }
    fun switchComputer(id:String):Boolean {
        if(profile?.optString("hostId")==id)return true
        if(!canSwitchComputer){error="请等待当前附件准备完成后再切换电脑";return false}
        val next=computers.find{it.optString("hostId")==id}?:return false
        activateComputer(next)
        return true
    }
    fun removeComputer(id:String) {
        if(busy||pendingOperation!=null){error="请先确认当前操作的结果，再移除电脑";return}
        if(profile?.optString("hostId")==id){activateComputer(null)}
        computers=computers.filter{it.optString("hostId")!=id};computerStates.remove(id);persist()
        TaskMonitorService.configurationChanged(context)
        if(profile==null&&computers.isNotEmpty())activateComputer(computers.first())
    }
    fun renameComputer(id:String,value:String):Boolean {
        val name=value.trim()
        if(name.isEmpty()||name.length>80||name.any{it.isISOControl()}){error="电脑名称需要 1–80 个字符，不能包含换行";return false}
        if(computers.none{it.optString("hostId")==id})return false
        computers=computers.map{if(it.optString("hostId")==id)JSONObject(it.toString()).put("alias",name)else it}
        if(profile?.optString("hostId")==id){profile=JSONObject(profile.toString()).put("alias",name);taskPolling?.cancel();taskPolling=null}
        persist();TaskMonitorService.configurationChanged(context)
        if(foreground)start()
        notice="电脑名称已更新";return true
    }
    fun updateAppearance(value: String) { if (value in listOf("system", "light", "dark")) { appearance = value; persist() } }
    fun consumePairingIntent(text:String?):String? {
        if(text==null||!text.startsWith("codexpocket://pair?"))return null
        val fingerprint=java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString(""){"%02x".format(it)}
        if(saved.optString("lastPairingIntent")==fingerprint)return null
        saved.put("lastPairingIntent",fingerprint);persist();return text
    }
    private fun matchesSelfHostedService(next:JSONObject)=selfHostedService?.let{next.optString("mode")=="selfhost"&&AccountApi.same(next,it)}==true
    fun pair(text: String) {
        if (busy) return
        if (pendingOperation != null) { error = "请先检查并确认上一条操作的结果，再更换配对"; return }
        try {
            val next = PocketConnection.validatePairing(text)
            if(requireLan)require(PocketConnection.isLanPairing(next)){"请扫描局域网配对码；公网远程连接需要登录已批准的账号"}
            if(selfHostedService!=null)require(matchesSelfHostedService(next)){"请重新扫描当前自建中继的配对码"}
            if(!PocketConnection.isLanPairing(next)&&selfHostedService==null)require(account!=null){"请先登录已批准的账号，再扫描公网配对码"}
            next.remove("accountToken")
            account?.let { auth ->
                require(next.getString("relay").trimEnd('/')==auth.relay.trimEnd('/')&&next.getString("pin")==auth.pin){"请使用当前服务的电脑配对码"}
                require(next.getString("hostId") in auth.hostIds||next.optBoolean("claimFromMobile")){"这台电脑不属于当前账号，请使用新的电脑配对码"}
                next.put("accountToken",auth.token)
            }
            val existing=computers.find{it.optString("hostId")==next.optString("hostId")&&it.optString("pairCode")==next.optString("pairCode")}
            next.remove("alias")
            computers.find{TaskNotifications.namespace(it)==TaskNotifications.namespace(next)}?.optString("alias")?.takeIf{it.isNotBlank()}?.let{next.put("alias",it)}
            val attempts=saved.optJSONObject("pairAttempts")?:JSONObject()
            val attempt=attempts.optJSONObject(next.getString("hostId"))?.takeIf{it.optString("pairCode")==next.getString("pairCode")}
            next.put("mobileToken",existing?.optString("mobileToken")?.takeIf{it.isNotBlank()}?:attempt?.optString("mobileToken")?.takeIf{it.isNotBlank()}?:Encoding.secret())
            attempts.put(next.getString("hostId"),JSONObject().put("pairCode",next.getString("pairCode")).put("mobileToken",next.getString("mobileToken")));saved.put("pairAttempts",attempts)
            next.put("approved", false)
            persist();cacheWrite?.let(handler::removeCallbacks);cacheWrite=null;pairingJob?.cancel();pairingJob=null;reconnect?.let(handler::removeCallbacks);reconnect=null;connection?.close(); connection = null; connected = false;scope.cancel();pairingRequest=null;taskPolling=null;scope=CoroutineScope(SupervisorJob()+Dispatchers.Main)
            closePreview(); closeMessage(); threadBackStack.clear(); threads = emptyList(); projects = emptyList(); models = emptyList(); snapshot = null; selected = null; completedChats=emptySet(); steerOnly=emptySet(); drafts = DraftBook(); outgoing=emptyMap()
            computerGeneration++;resetChatSearch();supportsConversationSearch=false;clearFileLinkCapabilities();supportsHtmlPreview=false;resetHistoryRequest();supportsReceipts=false;supportsTurnSettings=false;receiptPolling?.cancel();receiptPolling=null
            connectorRelease=null;snapshotFresh=false
            pauseSettingsChecks();settingsByThread=emptyMap()
            profile = next;messageImages=MessageImageLoader(context,next.getString("hostId")); pairing = true; error = null; persist()
            sendReceipt=null;progressByThread=emptyMap();listVerified=false;ownerRefusal=null
            TaskMonitorService.releaseUi(context,this)
            status = "配对中，等待电脑确认"
            waitForApproval()
        } catch (e: Exception) { error = e.message ?: "配对内容无效，请重新扫码" }
    }
    fun scannedPair(text:String){
        if(requireLan||selfHostedService!=null||account!=null){pair(text);return}
        try{
            PocketConnection.validatePairing(text)
            pendingScannedPair=text;error=null;status="正在验证登录状态，扫码结果已保留";persist()
        }catch(e:Exception){error=e.message?:"配对内容无效，请重新扫码"}
    }
    fun cancelPairing() {
        if(!pairing)return
        val p=profile?:return
        // This job outlives the pairing scope that removeComputer cancels.
        CoroutineScope(SupervisorJob()+Dispatchers.IO).launch {
            try { PocketConnection.post(p,"/api/pair/cancel",JSONObject().put("hostId",p.getString("hostId")).put("mobileToken",p.getString("mobileToken"))) }catch(_:Exception){}
        }
        removeComputer(p.getString("hostId"))
    }
    private fun waitForApproval() {
        if (!foreground || pairingJob?.isActive == true) return
        val p = profile ?: return
        pairingJob = scope.launch {
            status = "配对中，等待电脑确认"; pairing = true; error = null
            while (foreground && profile === p && !p.optBoolean("approved")) {
                try {
                    val result = withContext(Dispatchers.IO) {
                        if(!p.optBoolean("pairSubmitted")) {
                            try { PocketConnection.post(p,"/api/pair/status",JSONObject().put("hostId",p.getString("hostId")).put("mobileToken",p.getString("mobileToken"))) }
                            catch(e:PairingHttpException) { if(e.status !in listOf(401,403))throw e
                            PocketConnection.post(p, "/api/pair", JSONObject().put("hostId",p.getString("hostId")).put("pairCode",p.getString("pairCode")).put("mobileToken",p.getString("mobileToken")).put("name","${Build.MANUFACTURER} ${Build.MODEL}")) }
                        } else PocketConnection.post(p,"/api/pair/status",JSONObject().put("hostId",p.getString("hostId")).put("mobileToken",p.getString("mobileToken")))
                    }
                    p.put("pairSubmitted",true); error=null; status="配对中，等待电脑确认";persist()
                    if (result.optString("state") == "approved") {
                        p.put("approved", true); p.remove("pairCode"); pairing = false; persist(); start(); return@launch
                    }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    if(e is PairingHttpException && e.status in listOf(400,401,403,404,409,410)) {
                        error=e.message?:"配对已失效，请重新扫码";status="配对未完成，请重新扫码";return@launch
                    }
                    error=null;status="配对中，网络恢复后继续等待电脑确认"
                }
                delay(2500)
            }
        }
    }
    private fun request(action: String, args: JSONObject = JSONObject(), id: String = UUID.randomUUID().toString(), done: (JSONObject?, String?) -> Unit) {
        val c = connection
        if (c == null || !c.ready) { done(null, "电脑尚未连接"); return }
        val generation=computerGeneration
        c.request(action, args, id) { result, problem -> handler.post {
            if(generation==computerGeneration) {
                if(connection===c)done(result,problem)
                else done(null,"连接已更新，操作结果将在恢复连接后确认")
            }
        } }
    }
    fun refresh() {
        if (!connected) return
        refreshThreads(reportErrors=true)
        refreshProjects(reportErrors=true)
        request("models.list") { r, _ -> models = r?.optJSONArray("models").objects() }
    }
    private var projectListRequest:Any?=null
    private var projectListQueued=false
    private fun refreshProjects(reportErrors:Boolean=false){
        if(!connected)return
        if(projectListRequest!=null){if(reportErrors)projectListQueued=true;return}
        val token=Any();projectListRequest=token
        request("projects.list"){r,e->
            if(projectListRequest!==token)return@request
            projectListRequest=null
            if(e!=null || r?.optJSONArray("projects")==null){
                projectListIssue="项目列表暂时无法更新，正在重试。"
            }else{
                projectListIssue=null
                val next=localProjects(r.optJSONArray("projects").objects())
                if(next.map{it.toString()}!=projects.map{it.toString()}){projects=next;persistSoon()}
            }
            if(projectListQueued){projectListQueued=false;refreshProjects(reportErrors=true)}
        }
    }
    private fun refreshThreads(reportErrors:Boolean=false) {
        if(!connected)return
        if(threadListRequest!=null){if(reportErrors)threadListQueued=true;return}
        val token=Any();threadListRequest=token
        val archived=showArchived;val version=summaryVersion
        request("threads.list",JSONObject().put("includeArchived",archived)){r,e->
            if(threadListRequest!==token)return@request
            threadListRequest=null
            if(archived!=showArchived){threadListQueued=false;refreshThreads(reportErrors);return@request}
            if(e!=null){if(reportErrors)error=e}else{
                listVerified=r?.optJSONArray("threads")!=null
                r?.optJSONObject("runtimeStatus")?.let(::applyRuntimeStatuses)
                // Earlier connectors do not advertise source availability.
                if(r?.has("runtimeStatus")!=true&&runtimeAvailability=="pending"&&r?.optJSONArray("threads").objects().any{threadActivity(it)!=ThreadActivity.UNKNOWN})runtimeAvailability="available"
                r?.optJSONArray("completedManagement").objects().forEach{completed->
                    val key="local:"+completed.optString("threadId");val action=completed.optString("action")
                    if((threads+listOfNotNull(selected)).any{threadIdentity(it)==key&&it.optString("managementStatus")=="pending"&&it.optString("managementAction")==action})
                        applyThreadManagement(key,action,invalidateList=false)
                }
                val previous=threads.associateBy(::threadIdentity)
                val refreshed=(r?.optJSONArray("pinnedThreads").objects()+r?.optJSONArray("threads").objects())
                    .filter{it.optString("kind","codex")=="codex"}.map(::normalizeLocalThreadHost).distinctBy(::threadIdentity).map{thread->
                        // A list reply that was already in flight must not erase
                        // a newer running/completed event received on the socket.
                        val key=threadIdentity(thread)
                        val update=summaryUpdates[key]?.takeIf{it.version>version}
                        observeCompletion(previous[key],reconcileSummaryRuntime(if(update==null)thread else mergeSummary(thread,update.metadata)))
                    }
                if(refreshed.size!=threads.size||refreshed.zip(threads).any{(next,old)->next.toString()!=old.toString()}){
                    threads=refreshed
                    selected?.let{current->threads.find{threadIdentity(it)==threadIdentity(current)}?.let{selected=mergeSummary(JSONObject(current.toString()).apply{remove("managementStatus");remove("managementAction");remove("managementReason")},it)}}
                    if(syncOpenThreadRuntime())refreshSelectedSnapshot(force=true)
                    persistSoon()
                }
            }
            if(threadListQueued){threadListQueued=false;refreshThreads(reportErrors=true)}
        }
    }
    private fun resetSummaryConnection(){
        listVerified=false;snapshotFresh=false;supportsReceipts=false;supportsTurnSettings=false;progressByThread=emptyMap()
        projectListRequest=null;projectListQueued=false;projectListIssue=null
        threadListRequest=null;threadListQueued=false;summaryUpdates.clear();summaryRuntime.clear()
        runtimeAvailability="pending";runtimeStream="";runtimeRevision=-1L;retiredRuntimeStreams.clear()
    }
    private fun applyRuntimeStatuses(event:JSONObject){
        val stream=event.optString("streamId")
        val revision=event.optLong("revision",-1L)
        if(stream.isNotBlank()){
            if(stream in retiredRuntimeStreams || (stream==runtimeStream&&revision>=0&&revision<runtimeRevision))return
            if(stream!=runtimeStream){if(runtimeStream.isNotBlank())retiredRuntimeStreams.add(runtimeStream);runtimeStream=stream;runtimeRevision=-1L}
            if(revision>=0)runtimeRevision=revision
        }
        runtimeAvailability=event.optString("availability","available").takeIf{it in listOf("available","partial","unavailable","pending")}?:"unavailable"
        var changed=false
        event.optJSONArray("threads").objects().map(::normalizeLocalThreadHost).filter{it.optString("hostId","local")=="local"}.forEach { thread->
            changed=updateThreadSummary(JSONObject().put("thread",thread).put("source",event.optString("source","desktop-runtime"))
                .put("streamId",event.optString("streamId")).put("revision",event.opt("revision")?:JSONObject.NULL))||changed
        }
        val refreshOpenChat=syncOpenThreadRuntime()
        if(changed)persistSoon()
        if(refreshOpenChat)refreshSelectedSnapshot(force=true)
    }
    private fun syncOpenThreadRuntime():Boolean{
        var changed=false
        snapshot?.let { current->
            val metadata=current.optJSONObject("thread")
            if(metadata!=null&&selected?.let(::threadIdentity)==threadIdentity(metadata)) {
                summaryRuntime[threadIdentity(metadata)]?.let{runtime->
                    // The open chat must consume the same authoritative status
                    // as the sidebar, including completion without text deltas.
                    val merged=mergeSnapshotRuntime(metadata,runtime)
                    if(merged!==metadata){
                        changed=threadActivity(metadata)!=threadActivity(merged) ||
                            metadata.turnIdOrNull("lastTurnId")!=merged.turnIdOrNull("lastTurnId") ||
                            metadata.optString("lastTurnStatus")!=merged.optString("lastTurnStatus") ||
                            metadata.optString("interruptionReason")!=merged.optString("interruptionReason")
                        snapshot=JSONObject(current.toString()).put("thread",merged)
                    }
                }
            }
        }
        return changed
    }
    private fun mergeSnapshotRuntime(previous:JSONObject,metadata:JSONObject):JSONObject{
        val merged=mergeSummary(previous,metadata)
        if(merged===previous)return previous
        val sameTurn=metadata.turnIdOrNull("lastTurnId")==null || metadata.turnIdOrNull("lastTurnId")==previous.turnIdOrNull("lastTurnId")
        if(sameTurn && threadActivity(previous).inFlight && threadActivity(metadata).inFlight && !metadata.has("activeTurnId") && previous.has("activeTurnId"))merged.put("activeTurnId",previous.opt("activeTurnId"))
        // An idle list row has no opinion about how the last turn ended.
        if(sameTurn && threadActivity(previous)==ThreadActivity.IDLE && threadActivity(metadata)==ThreadActivity.IDLE &&
            !metadata.has("lastTurnStatus") && previous.turnIdOrNull("lastTurnId")!=null){
            merged.put("lastTurnId",previous.opt("lastTurnId")).put("lastTurnStatus",previous.opt("lastTurnStatus"))
                .put("interruptionReason",previous.opt("interruptionReason"))
        }
        return merged
    }
    private fun mergeSummary(previous:JSONObject,metadata:JSONObject)=JSONObject(previous.toString()).also{merged->
        // Runtime fields form one observation. In particular an idle catalog
        // row must clear an old activeTurnId instead of reviving it next poll.
        if(runtimeFields.any(metadata::has))runtimeFields.forEach(merged::remove)
        metadata.keys().forEach{key->merged.put(key,metadata.opt(key))}
    }.let{if(it.toString()==previous.toString())previous else it}
    private fun reconcileSummaryRuntime(thread:JSONObject,requests:JSONArray?=null):JSONObject {
        val key=threadIdentity(thread);val activity=threadActivity(thread,requests)
        val runtime=if(thread.optBoolean("runtimeInvalidated")){
            JSONObject().put("status","unknown").put("runtimeInvalidated",true).also{summaryRuntime[key]=it}
        }else if(activity!=ThreadActivity.UNKNOWN){
            JSONObject().put("status",activity.wireStatus).also{value->
                turnFields.forEach{field->if(thread.has(field))value.put(field,thread.opt(field))}
                val status=(thread.optJSONObject("status")?:thread.optJSONObject("threadRuntimeStatus"))?.optString("type")?:thread.optString("status")
                if(status in listOf("completed","interrupted","stopped","cancelled"))value.put("lastTurnStatus",status)
                if(!activity.inFlight)value.remove("activeTurnId")
                summaryRuntime[key]=value
            }
        }else{
            // Local metadata and notLoaded rows say nothing about execution.
            // Keep confirmed runtime through any number of quiet refreshes;
            // explicit completion/error/waiting observations still replace it.
            // Only evidence from this desktop connection is eligible.
            summaryRuntime[key]?:JSONObject().put("status","unknown")
        }
        return mergeSummary(thread,runtime)
    }
    private fun updateThreadSummary(data:JSONObject):Boolean {
        val thread=data.optJSONObject("thread")?.let(::normalizeLocalThreadHost)?:return false
        if(thread.optString("id").isBlank())return false
        val key=threadIdentity(thread);val previous=summaryUpdates[key]
        val revision=if(data.isNull("revision"))null else data.optLong("revision")
        val source=data.optString("source");val stream=data.optString("streamId")
        if(previous!=null&&previous.source==source&&previous.stream==stream&&revision!=null&&previous.revision!=null&&revision<previous.revision)return false
        val metadata=JSONObject().put("id",thread.getString("id")).put("hostId",thread.optString("hostId","local"))
        val normalized=reconcileSummaryRuntime(thread,data.optJSONArray("requests"))
        val turn=normalized.turnIdOrNull("activeTurnId")
        val progress=turnProgress(data.optJSONArray("messages").objects(),turn)
        if(turn!=null && progress!=null)progressByThread=progressByThread+(key to (turn to progress))
        else if(turn==null || progressByThread[key]?.first!=turn)progressByThread=progressByThread-key
        (runtimeFields+listOf("updatedAt","recencyAt")).forEach{field->if(normalized.has(field))metadata.put(field,normalized.opt(field))}
        thread.optString("title").takeIf{it.isNotBlank()&&it!="null"&&it!="Untitled"}?.let{metadata.put("title",it)}
        summaryUpdates[key]=SummaryUpdate(metadata,++summaryVersion,source,stream,revision)
        threads=threads.map{if(threadIdentity(it)==key)observeCompletion(it,mergeSummary(it,metadata))else it}
        selected?.takeIf{threadIdentity(it)==key}?.let{selected=mergeSummary(it,metadata)}
        return true
    }
    fun openThread(value: JSONObject) {
        val thread=normalizeLocalThreadHost(value)
        val changed=selected?.let(::threadIdentity)!=threadIdentity(thread)
        if(changed){resetChatSearch();closeMessage();resetHistoryRequest();resetChatSync();closePreview();resetImageOriginals();error=null}
        selected = thread
        completedChats=completedChats-threadIdentity(thread);persistSoon()
        if (snapshot?.optJSONObject("thread")?.let(::threadIdentity) != threadIdentity(thread)) snapshot = null
        if (!connected) return
        readSelectedChat(thread,tailOnly=false)
    }
    // A stored fallback is readable but has no live subscription. Re-read only
    // the selected chat after silence, retry sequentially, and stop in background.
    fun refreshSelectedSnapshot(force:Boolean=false,refreshSettings:Boolean=false) {
        val thread=selected?:return
        val current=snapshot
        if(!foreground||!connected||loadingThread||loadingHistory||chatSyncRequest!=null)return
        val activity=threadActivity(current?.optJSONObject("thread")?:thread,current?.optJSONArray("requests"))
        val degraded=current?.optBoolean("live",true)==false||chatSyncIssue!=null
        val awaitingChange=activity.inFlight || stoppedTurnId(current)!=null ||
            current?.optJSONObject("thread")?.has("interruptionReason")==true ||
            current?.optJSONArray("messages").objects().any{it.optString("type")=="queuedUserMessage"}
        if(!force&&!degraded&&!continuationAccepted&&(!awaitingChange||android.os.SystemClock.elapsedRealtime()-lastChatSnapshotAt<5000))return
        readSelectedChat(thread,tailOnly=true,refreshSettings=refreshSettings)
    }
    private fun readSelectedChat(thread:JSONObject,tailOnly:Boolean,continueId:String?=null,refreshSettings:Boolean=false){
        val token=Any();val computer=computerGeneration;val identity=threadIdentity(thread);val version=summaryVersion
        val liveBefore=liveChatUpdates
        val recovering=chatSyncIssue!=null||snapshot?.optBoolean("live",true)==false||
            ownerRefusal?.first==identity
        val args=JSONObject().put("threadId",thread.getString("id")).put("hostId",thread.optString("hostId","local"))
            .put("refreshLive",true)
        if(showContextUsage)args.put("includeContextUsage",true)
        if(tailOnly)args.put("tailOnly",true) else loadingThread=true
        if(recovering)args.put("recoverLive",true)
        if(refreshSettings)args.put("refreshSettings",true)
        chatSyncRequest=token;checkingContinuation=continueId!=null
        request("thread.read",args){r,e->
            if(chatSyncRequest!==token||computerGeneration!=computer||selected?.let(::threadIdentity)!=identity)return@request
            chatSyncRequest=null;loadingThread=false;checkingContinuation=false
            // A live push may win the race with a slow history read or its timeout.
            if(liveChatUpdates!=liveBefore && (refreshSettings || e!=null || r?.optBoolean("live",true)!=true ||
                r.optString("source")!=snapshot?.optString("source") || r.optString("streamId")!=snapshot?.optString("streamId")))return@request
            if(e!=null||r==null){
                chatSyncIssue="读取失败，手机会自动重试。"
                connectionLog.record("chat.sync.retry")
            }else{
                val freshStop=if(continueId!=null && r.optBoolean("live",true))stoppedTurnId(r) else null
                acceptSnapshot(reconcileReadSnapshot(r,version,preserveRuntime=tailOnly));persistSoon()
                if(continueId!=null && freshStop==continueId && canContinue(thread,continueId)){
                    scrollRequest++
                    mutate("message.send",JSONObject().put("threadId",thread.getString("id")).put("hostId",thread.optString("hostId","local"))
                        .put("text","继续").put("expectedStoppedTurnId",continueId))
                }
            }
        }
    }
    private fun reconcileReadSnapshot(value:JSONObject,version:Long,preserveRuntime:Boolean=false):JSONObject{
        val thread=value.optJSONObject("thread")?:return value
        val key=threadIdentity(thread);val update=summaryUpdates[key]
        // A newer event wins. A stored transcript is authoritative only for
        // an identified, finished turn, never for an inferred interruption.
        val cached=summaryRuntime[key]
        val readId=thread.turnIdOrNull("lastTurnId")
        val activeId=cached?.turnIdOrNull("activeTurnId")
        val finished=readId!=null && (stoppedTurnId(value)!=null || thread.optString("lastTurnStatus")=="completed") &&
            (activeId==null || activeId==readId) && cached?.let { threadActivity(it).waiting }!=true
        val newTurn=readId!=null && readId!=cached?.turnIdOrNull("lastTurnId") && cached?.let{threadActivity(it).inFlight}!=true
        // Rechecking the same turn can find its original writer still running.
        // A cached interruption hint must not override that live observation.
        val liveRecheck=cached?.has("interruptionReason")==true && value.optBoolean("live") &&
            (threadActivity(thread).inFlight || threadActivity(thread)==ThreadActivity.ERROR)
        val liveCompletion=value.optBoolean("live",true) && activityForStatus(thread.optJSONObject("status")?.optString("type")
            ?: thread.optJSONObject("threadRuntimeStatus")?.optString("type") ?: thread.optString("status"))==ThreadActivity.IDLE &&
            pendingThreadRequests(value.optJSONArray("requests")).isEmpty() && cached?.let { threadActivity(it).inFlight }==true
        val metadata=update?.takeIf{it.version>version}?.metadata ?: when {
            liveRecheck || liveCompletion || finished || newTurn || pendingThreadRequests(value.optJSONArray("requests")).isNotEmpty() -> null
            preserveRuntime -> cached
            else -> update?.takeIf{it.source=="desktop-runtime"}?.metadata
        }
        if(metadata==null)return value
        return JSONObject(value.toString()).put("thread",mergeSnapshotRuntime(thread,metadata)).also{
            if(!threadActivity(metadata).inFlight)it.put("requests",JSONArray())
        }
    }
    private fun acceptSnapshot(next: JSONObject, olderPage: Boolean = false, replaceWindow:Boolean=false) {
        if(next.optJSONObject("thread")?.let(::threadIdentity)!=selected?.let(::threadIdentity))return
        val current = snapshot
        val same = current?.optJSONObject("history") != null && current.optJSONObject("thread")?.let(::threadIdentity) == next.optJSONObject("thread")?.let(::threadIdentity)
        val sameSource = same && current?.optString("source") == next.optString("source") && current.optString("streamId") == next.optString("streamId")
        fun entries(value: JSONObject?) = value?.optJSONArray("messages").objects().mapIndexed { index, message -> TimelineEntry(message.optString("key", message.optString("turnId")+":"+message.optString("id")), message.optInt("order",index), message) }
        val stale = sameSource && !next.isNull("revision") && current?.isNull("revision") == false && (current.optLong("revision") > next.optLong("revision") || (current.optLong("revision") == next.optLong("revision") && current.optLong("queueRevision") > next.optLong("queueRevision")))
        if (stale && !olderPage && !replaceWindow) return
        if (olderPage && same && !sameSource) { selected?.let { openThread(it) }; return }
        // Queue entries are transient. A fresh tail may start after a removed
        // queue entry when more than forty messages are loaded; never retain
        // such entries as older conversation history.
        val previous = if (sameSource) entries(current).filter { olderPage || it.value.optString("type") != "queuedUserMessage" } else emptyList()
        val incoming = entries(next).filter { !olderPage || !stale || it.value.optString("type") != "queuedUserMessage" }
        val readingWindow = sameSource && current?.optJSONObject("history")?.optBoolean("hasLater") == true
        val merged = when {
            replaceWindow -> incoming
            olderPage && sameSource -> mergeTimeline(incoming, previous)
            readingWindow && incoming.firstOrNull()?.order?.let{it>(previous.lastOrNull()?.order?:-1)+1}==true -> {
                // A distant live tail must not leave a hidden hole in the
                // middle of a search window or displace its reading position.
                val updates=incoming.associateBy{it.key};previous.map{updates[it.key]?:it}
            }
            else -> replaceTimelineTail(previous, incoming, next.optJSONObject("history")?.optBoolean("hasEarlier") == true)
        }
        val accepted = if (olderPage && sameSource) JSONObject(current.toString()).also{value->
            // A page can discover newer records before the next live event.
            // Keep the live thread state but use the fresh history boundaries.
            if(!stale){value.put("history",next.optJSONObject("history"));value.put("historyComplete",next.optBoolean("historyComplete"))}
        } else next
        accepted.optJSONObject("thread")?.let{accepted.put("thread",normalizeLocalThreadHost(it))}
        // A settings or progress event can omit the optional count. Keep only
        // this chat's last measurement, clearly marked as historical.
        if (showContextUsage && same && !accepted.optJSONObject("tokenUsage").hasContextCount()) {
            val last = current?.optJSONObject("tokenUsage")
            if (last.hasContextCount()) accepted.put("tokenUsage", JSONObject(last.toString()).put("source","last-known"))
        }
        accepted.put("messages", JSONArray(merged.map { it.value }))
        accepted.optJSONObject("history")?.apply {
            put("before", merged.firstOrNull()?.key ?: JSONObject.NULL);put("after",merged.lastOrNull()?.key?:JSONObject.NULL)
            put("hasEarlier", (merged.firstOrNull()?.order ?: 0) > 0)
            put("hasLater", merged.isNotEmpty()&&(merged.last().order+1<optInt("total",merged.last().order+1)))
        }
        if(!sameSource&&!replaceWindow)clearSearchLocation()
        snapshot = accepted
        if(!olderPage){
            snapshotFresh=!replaceWindow && !stale && connected
            lastChatSnapshotAt=android.os.SystemClock.elapsedRealtime()
            val live=accepted.optBoolean("live",true)
            val refusal=ownerRefusal
            // A later direct connection supersedes a refusal from history.
            // Keep the current selection in the open sheet, never resubmit it.
            if (snapshotFresh && current?.hasWriterSignal() == false && accepted.hasWriterSignal()) {
                currentSettings?.takeIf { it.retryOriginal && accepted.optJSONObject("thread")?.let(::threadIdentity) == it.key }?.let {
                    settingsByThread = settingsByThread - it.key
                    notice = "原对话已恢复控制，可以重新保存设置。"
                }
            }
            if(snapshotFresh && error==ChatSendAccess.READ_ONLY.label && accepted.optString("sendAccess")=="direct" && live)
                error=null
            // The automatic reread after a refusal can return the exact same
            // live state. This is not evidence that input has recovered.
            if(refusal!=null && current?.hasWriterSignal()==false && accepted.hasWriterSignal() && snapshotFresh && pendingOperation==null &&
                accepted.optJSONObject("thread")?.let(::threadIdentity)==refusal.first){
                if(error==refusal.second && selected?.let(::threadIdentity)==refusal.first){
                    error=null
                    notice="对话已恢复，草稿未发送。请确认后点发送。"
                }
                ownerRefusal=null
            }
            if(chatSyncIssue!=null || (live && current?.optBoolean("live",true)==false))connectionLog.record("chat.sync.recovered")
            if(!live && (!same || current?.optBoolean("live",true)!=false))connectionLog.record("chat.sync.history")
            chatSyncIssue=null
        }
        if(!olderPage)updateThreadSummary(accepted)
        if(!olderPage)profile?.let{TaskNotifications.observe(context,it,accepted,false)}
    }
    fun loadEarlier() = loadHistoryPage(true)
    fun loadLater() = loadHistoryPage(false)
    private fun loadHistoryPage(earlier:Boolean) {
        val thread = selected ?: return
        val history = snapshot?.optJSONObject("history") ?: return
        if (loadingHistory || !connected || !history.optBoolean(if(earlier)"hasEarlier"else"hasLater")) return
        val token=Any();val computer=computerGeneration
        historyRequest=token;loadingHistory=true;historyError=null
        val position=if(earlier)"before"else"after"
        request("thread.history", JSONObject().put("threadId",thread.getString("id")).put("hostId",thread.optString("hostId","local")).put(position,history.getString(position))) { r,e ->
            if(historyRequest!==token||computerGeneration!=computer||selected?.let(::threadIdentity)!=threadIdentity(thread))return@request
            historyRequest=null;loadingHistory=false
            if(e!=null)historyError=e else { r?.let{acceptSnapshot(it,olderPage=true)};persistSoon() }
        }
    }
    fun loadLatest() {
        val thread=selected?:return
        if(!connected||loadingHistory)return
        val token=Any();historyRequest=token;loadingHistory=true;historyError=null
        request("thread.history",JSONObject().put("threadId",thread.getString("id")).put("hostId",thread.optString("hostId","local"))){r,e->
            if(historyRequest!==token||selected?.let(::threadIdentity)!=threadIdentity(thread))return@request
            resetHistoryRequest()
            if(e!=null)historyError=e else if(r!=null){
                clearSearchLocation();acceptSnapshot(r,replaceWindow=true);scrollRequest++;persistSoon()
                // History pages are not live authority for approvals or delivery modes.
                refreshSelectedSnapshot(force=true)
            }
        }
    }
    fun openChatSearch(){chatSearch.open=true;chatSearch.error=null}
    fun closeChatSearch(){chatSearch.cancel();chatSearch.open=false}
    fun searchConversation(more:Boolean=false) {
        val thread=selected?:return;val state=chatSearch;val query=state.query.trim()
        if(state.loading||state.locating)return
        if(query.isBlank()||query.length>256){state.error="请输入 1–256 个字符的搜索词";return}
        if(more&&(!state.hasMore||state.local||state.searchedQuery!=query))return
        val token=Any();state.token=token;state.loading=true;state.error=null
        val computer=computerGeneration;val identity=threadIdentity(thread)
        fun current()=chatSearch===state&&state.token===token&&computer==computerGeneration&&selected?.let(::threadIdentity)==identity
        if(!more){state.results=emptyList();state.searchedQuery="";state.total=0;state.hasMore=false;state.cursor=null;state.complete=false;state.local=!connected||!supportsConversationSearch}
        if(!connected||!supportsConversationSearch){
            if(more){state.loading=false;state.error="连接已变化，请重新搜索手机已加载的内容";return}
            val messages=snapshot?.optJSONArray("messages").objects()
            scope.launch{
                val results=withContext(Dispatchers.Default){searchLoadedMessages(messages,query)}
                if(!current())return@launch
                state.results=results;state.total=results.size;state.searchedQuery=query;state.searchedRecords=messages.size
                state.local=true;state.complete=false;state.loading=false
            }
            return
        }
        val args=JSONObject().put("threadId",thread.getString("id")).put("hostId",thread.optString("hostId","local")).put("query",query)
        if(more)args.put("cursor",state.cursor)
        request("thread.search",args){r,e->
            if(!current())return@request
            state.loading=false
            if(e!=null){state.error=e;return@request}
            if(r!=null){
                state.results=(if(more)state.results else emptyList())+r.optJSONArray("results").objects()
                state.total=r.optInt("total");state.searchedRecords=r.optInt("searchedRecords");state.complete=r.optBoolean("complete")
                state.local=false;state.searchedQuery=query;state.cursor=r.optJSONObject("nextCursor");state.hasMore=state.cursor!=null
            }
        }
    }
    fun locateSearchResult(hit:JSONObject){
        val thread=selected?:return;val state=chatSearch
        if(state.locating)return
        val token=Any();state.token=token;state.loading=false;state.locating=true;state.error=null
        val computer=computerGeneration;val identity=threadIdentity(thread)
        fun current()=chatSearch===state&&state.token===token&&computer==computerGeneration&&selected?.let(::threadIdentity)==identity
        fun locate(value:JSONObject){
            if(!current())return
            val message=value.optJSONArray("messages").objects().find{messageKey(it)==hit.optString("key")}
            val version=message?.optString(if(hit.optString("mode")=="detail")"detailVersion"else"contentVersion")
            state.locating=false
            if(message==null){state.error="这条记录尚未加载，请连接电脑后重新搜索";return}
            if(hit.optString("version").isNotBlank()&&version!=hit.optString("version")){state.error="这条记录已更新，请重新搜索后查看";return}
            if(!connected&&(hit.optString("mode")=="detail"||hit.optInt("offset")+state.searchedQuery.length>message.optString("text").length)){
                state.error="这处原文尚未加载到手机，请连接电脑后查看";return
            }
            resetHistoryRequest();acceptSnapshot(value,replaceWindow=true)
            closeMessage();state.open=false
            locatedSearchResult=hit;locatedSearchQuery=state.searchedQuery;searchLocationRequest++;persistSoon()
        }
        if(state.local||!connected){snapshot?.let(::locate)?:run{state.locating=false;state.error="请先连接电脑读取这条记录"};return}
        request("thread.history",JSONObject().put("threadId",thread.getString("id")).put("hostId",thread.optString("hostId","local")).put("around",hit.getString("key"))){r,e->
            if(!current())return@request
            if(e!=null){state.locating=false;state.error=e}else if(r!=null)locate(r)
        }
    }
    fun showSearchOriginal(){
        val hit=locatedSearchResult?:return
        val message=snapshot?.optJSONArray("messages").objects().find{messageKey(it)==hit.optString("key")}?:return
        val version=message.optString(if(hit.optString("mode")=="detail")"detailVersion"else"contentVersion")
        if(hit.optString("version").isNotBlank()&&version!=hit.optString("version")){openChatSearch();chatSearch.error="这条记录已更新，请重新搜索后查看";return}
        closeMessage();detailMessage=message;detailMode=hit.optString("mode","text");detailSearchQuery=locatedSearchQuery
        detailStartOffset=hit.optInt("contextOffset",hit.optInt("offset")).coerceAtLeast(0);detailOffset=detailStartOffset
        if(!connected||!supportsConversationSearch){
            detailLocal=true
            val text=message.optString("text")
            if(detailMode!="text"||hit.optInt("offset")+locatedSearchQuery.length>text.length){detailError="这处原文尚未加载到手机，请连接电脑后查看";return}
            if(detailStartOffset>0&&text[detailStartOffset].isLowSurrogate())detailStartOffset--
            detailOffset=detailStartOffset;detailChunks=listOf(text.substring(detailStartOffset));detailDone=true
        }else loadMoreMessage()
    }
    fun readMessageFromStart(){
        val message=detailMessage?:return
        if(detailLocal&&detailDone){detailStartOffset=0;detailChunks=listOf(message.optString("text"));return}
        val mode=detailMode;val query=detailSearchQuery;showMessage(message,mode);detailSearchQuery=query
    }
    fun showMessage(message: JSONObject, mode: String = "text") {
        closeMessage(); detailMessage=message; detailMode=mode; loadMoreMessage()
    }
    fun closeMessage() { detailGeneration++;detailMessage=null;detailChunks=emptyList();detailOffset=0;detailLoading=false;detailDone=false;detailError=null;detailSearchQuery="";detailStartOffset=0;detailLocal=false }
    fun loadMoreMessage() {
        val message=detailMessage ?: return
        val thread=selected ?: return
        if(detailLoading||detailDone)return
        val generation=detailGeneration;detailLoading=true;detailError=null
        request("message.read",JSONObject().put("threadId",thread.getString("id")).put("hostId",thread.optString("hostId","local")).put("messageKey",message.getString("key")).put("mode",detailMode).put("version",message.optString(if(detailMode=="detail")"detailVersion" else "contentVersion")).put("offset",detailOffset)) { r,e ->
            if(generation!=detailGeneration)return@request
            detailLoading=false
            if(e!=null)detailError=e else if(r!=null){if(detailChunks.isEmpty())detailStartOffset=r.optInt("offset",detailStartOffset);detailLocal=false;detailChunks=detailChunks+r.optString("text");detailOffset=r.optInt("nextOffset");detailDone=r.optBoolean("done")}
        }
    }
    fun openAgentThread(thread:JSONObject) { selected?.let { threadBackStack.add(it to snapshot) };openThread(thread) }
    fun back() {
        resetChatSearch();resetChatSync()
        closeMessage();closePreview();resetImageOriginals();resetHistoryRequest()
        if(threadBackStack.isNotEmpty()){val previous=threadBackStack.removeAt(threadBackStack.lastIndex);selected=previous.first;snapshot=previous.second;openThread(previous.first)}
        else{selected=null;refresh()}
    }
    internal fun canManageQueue(message:JSONObject,operation:String?=null):Boolean {
        val data=snapshot?:return false
        val thread=data.optJSONObject("thread")?:return false
        return connected && snapshotFresh && !loadingThread && !loadingHistory && !busy && pendingOperation==null &&
            chatSyncIssue==null && selected?.let(::threadIdentity)==threadIdentity(thread) && !thread.optBoolean("archived") &&
            data.optJSONObject("history")?.optBoolean("hasLater")!=true && message.optString("queueVersion").isNotBlank() &&
            data.optJSONArray("messages").objects().any{it.optString("type")=="queuedUserMessage" && it.optString("status")=="queued" &&
                it.optString("id")==message.optString("id") && it.optString("queueVersion")==message.optString("queueVersion") &&
                (operation==null || operation in it.queueActions())}
    }
    internal fun manageQueue(message:JSONObject,operation:String,expectedTurnId:String?,text:String){
        val thread=selected?:return
        if(!canManageQueue(message,operation) || operation !in message.queueActions() || (operation=="steer" &&
            (expectedTurnId==null || expectedTurnId!=snapshot?.optJSONObject("thread")?.turnIdOrNull("activeTurnId") || SubmissionMode.STEER !in submissionModes()))){
            error="排队消息或任务已变化，请刷新后再操作。";return
        }
        val args=JSONObject().put("threadId",thread.getString("id")).put("hostId",thread.optString("hostId","local"))
            .put("queuedSubmissionId",message.getString("id")).put("operation",operation).put("version",message.getString("queueVersion"))
        if(operation=="edit")args.put("text",text)
        if(operation=="steer")args.put("expectedTurnId",expectedTurnId)
        // Keep recoverable text on the phone, outside the wire command and desktop receipt.
        val op=JSONObject().put("id",UUID.randomUUID().toString()).put("action","queue.manage").put("args",args)
        if(operation!="remove")op.put("queueText",if(operation=="edit")text else message.optString("text"))
        pendingOperation=op;persist();deliver(op)
    }
    private fun finishQueue(op:JSONObject,result:JSONObject){
        val args=op.getJSONObject("args");val host=args.optString("hostId","local");val source=args.getString("threadId")
        val text=op.optString("queueText")
        val side=result.turnIdOrNull("sideThreadId")
        if(result.optString("threadId")!=source){error="未能核对排队结果，请检查电脑上的原对话。";return}
        if(args.optString("operation")=="side" && side!=null && side!=source){
            if(drafts.text(host,side).isEmpty())drafts=drafts.withDraft(host,side,text)
            persist()
            if(selected?.let(op::targetsThread)==true)openAgentThread(JSONObject().put("id",side).put("hostId",host).put("title","侧边聊天"))
        }else if(args.optString("operation")=="steer" && result.optBoolean("removed") && !result.optBoolean("steered")){
            val existing=drafts.text(host,source)
            drafts=drafts.withDraft(host,source,if(existing.isBlank())text else "$existing\n$text")
            persist();error="排队消息已取出，但未能引导当前任务。原文已放回草稿，请核对后再发送。"
        }
    }
    private fun mutate(action: String, args: JSONObject, onSuccess: (JSONObject) -> Unit = {}) {
        if (pendingOperation != null) { error = "上一条操作结果待确认，请先检查会话"; return }
        val op = JSONObject().put("id", UUID.randomUUID().toString()).put("action", action).put("args", args)
        pendingOperation = op; persist(); deliver(op, onSuccess)
    }
    private fun deliver(op: JSONObject, onSuccess: (JSONObject) -> Unit = {}) {
        busy = true;pendingCompletion=op.getString("id") to onSuccess
        pendingStatus=if(op.isChatSend())"正在等待电脑接收…" else "正在等待电脑确认操作…"
        if(op.isChatSend()){
            sendReceipt=null;ownerRefusal=null
            sendStartedAt=op.getString("id") to android.os.SystemClock.elapsedRealtime()
            connectionLog.record("chat.send.request")
        }
        request(op.getString("action"), op.getJSONObject("args"), op.getString("id")) { result, problem ->
            completePending(op,result,problem)
        }
        watchPendingReceipt()
    }
    private var sendStartedAt:Pair<String,Long>? = null
    private fun completePending(op:JSONObject,result:JSONObject?,problem:String?) {
            if(pendingOperation?.optString("id")!=op.optString("id"))return
            busy = false
            val completion=pendingCompletion?.takeIf{it.first==op.optString("id")}?.second
            val message=op.isChatSend()
            val continuation=op.optJSONObject("args")?.turnIdOrNull("expectedStoppedTurnId")
            if(result?.optBoolean("_confirmed")!=true||result.optBoolean("_uncertain")){
                if(message)connectionLog.record("chat.send.pending")
                pendingStatus=if(supportsReceipts)"正在核对上次操作结果，请勿重复发送。" else "电脑暂不支持查询结果，请在对话中核对后再清除记录。"
                error=problem
                return
            }
            pendingOperation = null;pendingCompletion=null;pendingStatus="";receiptPolling?.cancel();receiptPolling=null
            if(message && continuation==null){
                val args=op.getJSONObject("args")
                val key=args.optString("hostId","local")+":"+args.optString("threadId")
                val queued=result.optBoolean("queued")
                val serverId=result.turnIdOrNull(if(queued)"queuedSubmissionId" else "messageId")
                sendReceipt=key to SendReceipt(op.getString("id"),serverId,queued,problem!=null)
            }
            if(message)sendStartedAt?.takeIf{it.first==op.getString("id")}?.let {
                connectionLog.record("chat.send.elapsed durationMs=${android.os.SystemClock.elapsedRealtime()-it.second}")
                sendStartedAt=null
            }
            if(message)connectionLog.record(when{
                problem!=null->connectionLog.rejectedSend(result.optString("errorCode"),result.optString("sendReason"),result.optString("desktopPlatform"))
                result.optBoolean("queued")->"chat.send.queued"
                else->"chat.send.confirmed"
            })
            if (problem != null) {
                error = if (op.optString("action") == "approval.respond") when {
                    problem.startsWith("Approval is no longer pending") -> "这条审批已失效，请刷新对话查看结果。"
                    problem.startsWith("Unsupported approval decision") -> "电脑没有提供此授权选项，请刷新对话后核对。"
                    problem.startsWith("Invalid question answer") -> "回答格式无效，请检查后再提交。"
                    else -> problem
                } else problem
                if(op.optString("action") in listOf("queue.manage","approval.respond") && selected?.let(op::targetsThread)==true)
                    refreshSelectedSnapshot(force=true)
                if (message) {
                    val args = op.getJSONObject("args"); val host = args.optString("hostId", "local"); val id = args.optString("threadId")
                    if (continuation==null && drafts.text(host, id).isEmpty()) drafts = drafts.withDraft(host, id, args.optString("text"))
                    if(selected?.optString("id")==id && selected?.optString("hostId","local")==host){
                        if(continuation==null && result.optString("errorCode")=="DESKTOP_OWNER_UNAVAILABLE")ownerRefusal=selected?.let{threadIdentity(it) to problem}
                        refreshSelectedSnapshot(force=true)
                    }
                }
                persist()
            } else {
                if(continuation!=null){
                    val args=op.getJSONObject("args")
                    continuedTurns=continuedTurns+(args.optString("hostId","local")+":"+args.getString("threadId") to continuation)
                }
                persist()
                val sentIds=op.optJSONObject("args")?.optJSONArray("imageUploadIds")?.let{array->(0 until array.length()).map{array.getString(it)}.toSet()}.orEmpty()
                if(sentIds.isNotEmpty()){outgoing=outgoing.mapValues{(_,images)->images.filter{it.id !in sentIds}};persist()}
                val fileIds=op.optJSONObject("args")?.optJSONArray("fileUploadIds")?.let{array->(0 until array.length()).map{array.getString(it)}.toSet()}.orEmpty()
                if(fileIds.isNotEmpty()){outgoingFiles.values.flatten().filter{it.id in fileIds}.forEach{File(it.path).delete()};outgoingFiles=outgoingFiles.mapValues{(_,files)->files.filter{it.id !in fileIds}};persist()}
                if(continuation==null && (message || op.optString("action")=="thread.create")){val key=if(op.optString("action")=="thread.create")"__new__"else op.optJSONObject("args")?.optString("threadId").orEmpty();referenceDrafts=referenceDrafts-key;persist()}
                error = null
                if(op.optString("action")=="queue.manage")finishQueue(op,result)
                else if(op.optString("action") in listOf("thread.archive","thread.unarchive","thread.delete"))finishThreadManagement(op,result)
                else if(completion!=null)completion(result)
                else if(op.optString("action")=="thread.create")result.optString("threadId").takeIf{it.isNotBlank()}?.let{id->openThread(JSONObject().put("id",id).put("hostId",result.optString("hostId","local")).put("title",op.optJSONObject("args")?.optString("text").orEmpty().take(40)))}
                refresh(); if(!result.has("sideThreadId") && op.optString("action") !in listOf("thread.archive","thread.unarchive","thread.delete"))selected?.let { openThread(it) } }
    }
    private fun watchPendingReceipt(firstDelay:Long=3000) {
        if(!supportsReceipts||!foreground||!connected||receiptPolling?.isActive==true)return
        val op=pendingOperation?:return
        val generation=computerGeneration
        receiptPolling=scope.launch {
            try {
                delay(firstDelay)
                while(isActive&&foreground&&connected&&computerGeneration==generation&&pendingOperation?.optString("id")==op.optString("id")) {
                    try {
                        val receipt=rpc("command.status",JSONObject().put("id",op.getString("id")).put("action",op.getString("action")).put("args",op.getJSONObject("args")))
                        if(pendingOperation?.optString("id")!=op.optString("id"))break
                        when(receipt.optString("state")) {
                            "done"->{completePending(op,(receipt.optJSONObject("result")?:JSONObject()).put("_confirmed",true),null);break}
                            "rejected"->{completePending(op,receipt.put("_confirmed",true),receipt.optString("error","操作未执行，请重试"));break}
                            "not_found"->{busy=false;pendingStatus="电脑未找到这次操作的记录，请先检查会话再重发。";break}
                            "running"->{
                                // The connector is still handling this ID, not reporting a lost receipt.
                                busy=op.isChatSend()
                                pendingStatus=if(busy)"电脑正在处理发送请求…" else "电脑已收到操作，正在确认结果…"
                            }
                            "uncertain"->{busy=false;pendingStatus="正在核对上次操作结果，请勿重复发送。"}
                            else->{busy=false;pendingStatus="暂时无法确认，请检查会话。";break}
                        }
                    }catch(e:CancellationException){throw e}catch(_:Exception){busy=false;pendingStatus="连接恢复后会继续确认操作结果。"}
                    delay(5000)
                }
            }finally{if(receiptPolling===coroutineContext[Job])receiptPolling=null}
        }
    }
    fun confirmPending() {
        if(pendingOperation==null||busy||!connected)return
        if(supportsReceipts){
            receiptPolling?.cancel();receiptPolling=null
            pendingStatus="正在向电脑查询操作结果…"
            watchPendingReceipt(0)
        }else{
            pendingStatus="电脑暂不支持查询结果，请在对话中核对后再清除记录。"
            refreshSelectedSnapshot(force=true)
        }
    }
    fun clearPendingAfterInspection() { receiptPolling?.cancel();receiptPolling=null;pendingCompletion=null;pendingStatus="";pendingOperation = null;busy=false;persist();error=null }
    fun send(text: String, model: String? = null) = sendDraft(text,model,null,null)
    internal fun sendDraft(text:String,model:String?,mode:SubmissionMode?,expectedTurnId:String?) {
        val thread = selected ?: return
        if(currentSettings?.active==true){notice="请等本对话的设置保存完成后再发送";return}
        if(chatSendAccess==ChatSendAccess.READ_ONLY){error=ChatSendAccess.READ_ONLY.label;return}
        if(queueDisabled && mode==null && threadActivity(snapshot?.optJSONObject("thread")?:thread).inFlight){
            error="本对话已关闭手机排队。请等待当前任务结束，或开启排队后再发送。";return
        }
        if ((text.isBlank() && imagesFor(imageDraftKey).isEmpty() && filesFor(imageDraftKey).isEmpty()) || busy || !connected) return
        if (pendingOperation != null) { error = "上一条操作结果待确认，请先检查会话"; return }
        val args = JSONObject().put("threadId", thread.getString("id")).put("hostId", thread.optString("hostId", "local")).put("text", text)
        if (!model.isNullOrBlank()) args.put("model", model)
        if(mode!=null){
            if(mode !in submissionModes() || expectedTurnId==null || snapshot?.optJSONObject("thread")?.turnIdOrNull("activeTurnId")!=expectedTurnId){
                error="任务已变化，草稿未发送。请重新选择发送方式。";return
            }
            args.put("mode",mode.wire).put("expectedTurnId",expectedTurnId)
        }
        sendWithImages(if(mode==null)"message.send" else "message.submit",args,thread.getString("id"))
    }
    fun create(text: String, projectId: String?, model: String?, onCreated:()->Unit = {}) {
        if ((text.isBlank() && imagesFor("__new__").isEmpty() && filesFor("__new__").isEmpty()) || busy || !connected) return
        val args = JSONObject().put("text", text)
        if (!projectId.isNullOrBlank()) args.put("projectId", projectId)
        if (!model.isNullOrBlank()) args.put("model", model)
        sendWithImages("thread.create", args,"__new__") { result ->
            onCreated()
            result.optString("threadId").takeIf { it.isNotBlank() }?.let { id -> openThread(JSONObject().put("id", id).put("title", text.take(40)).put("hostId", result.optString("hostId", "local"))) }
        }
    }
    internal fun canContinue(thread:JSONObject,turnId:String):Boolean {
        val current=snapshot?:return false
        return foreground && connected && snapshotFresh && currentSettings?.active!=true &&
            chatSendAccess!=ChatSendAccess.READ_ONLY && chatSendAccess!=ChatSendAccess.REFUSED && !busy && !checkingContinuation && !loadingThread && !loadingHistory &&
            pendingOperation==null && chatSyncIssue==null && !continuationAccepted && !thread.optBoolean("archived") &&
            thread.optString("managementStatus")!="pending" && current.optJSONObject("thread")?.let(::threadIdentity)==threadIdentity(thread) &&
            current.optBoolean("live",true) && !current.optBoolean("queueUnavailable") && stoppedTurnId(current)==turnId &&
            current.optJSONObject("history")?.optBoolean("hasLater")!=true &&
            current.optJSONArray("messages").objects().none{it.optString("type")=="queuedUserMessage"} &&
            draft.isBlank() && imagesFor(imageDraftKey).isEmpty() && filesFor(imageDraftKey).isEmpty() && referencesFor().isEmpty()
    }
    fun continueTurn(turnId:String){
        val thread=selected?:return
        if(canContinue(thread,turnId))readSelectedChat(thread,tailOnly=true,continueId=turnId)
    }
    private val currentLiveTurnId: String? get() {
        val data = snapshot ?: return null
        val thread = data.optJSONObject("thread") ?: return null
        if (!connected || !snapshotFresh || loadingThread || chatSyncIssue != null ||
            !data.optBoolean("live", true) || data.optJSONObject("history")?.optBoolean("hasLater") == true ||
            threadIdentity(thread) != selected?.let(::threadIdentity) ||
            !threadActivity(thread, data.optJSONArray("requests")).inFlight) return null
        return thread.turnIdOrNull("activeTurnId")
    }
    internal val liveSettingsTurnId get() = currentLiveTurnId?.takeIf { supportsTurnSettings }
    fun stopTurn(expectedTurnId: String?) {
        val thread = snapshot?.optJSONObject("thread") ?: return
        if (busy || pendingOperation != null || checkingContinuation) return
        val turnId = currentLiveTurnId?.takeIf { it == expectedTurnId }
            ?: run { error = "当前任务已变化，请刷新对话后再停止。"; return }
        mutate("turn.stop", JSONObject().put("threadId", thread.getString("id")).put("hostId", thread.optString("hostId", "local")).put("turnId", turnId))
    }
    private fun pauseSettingsChecks() {
        settingsChecks.values.forEach { it.cancel() }
        settingsChecks.clear()
    }
    private fun resumeSettingsChecks() {
        settingsByThread.values.filter { it.active }.forEach { watchSettings(it, immediately = true) }
    }
    private fun activeSettings(op: ThreadSettingsState) =
        settingsByThread[op.key]?.let { it.id == op.id && it.active } == true

    // A settings receipt has its own lifetime. It must never complete, clear
    // or replay a message, an approval or a write in another conversation.
    private fun watchSettings(op: ThreadSettingsState, immediately: Boolean) {
        if (!foreground || !connected || !activeSettings(op)) return
        if (!immediately && settingsChecks[op.key]?.isActive == true) return
        settingsChecks.remove(op.key)?.cancel()
        val channel = connection
        val generation = computerGeneration
        fun current() = foreground && connected && generation == computerGeneration && channel === connection && activeSettings(op)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            if (!immediately) delay(3000)
            if (!current()) return@launch
            settingsByThread = settingsByThread + (op.key to op.copy(phase = ThreadSettingsState.Phase.CHECKING))
            // Query only the original ID. Never issue a second settings write.
            if (supportsReceipts) {
                var attempts = 0
                var unknown = 0
                // Even a connector stuck in "running" cannot pin the sheet.
                // Allow a fresh read, but never retry the original write.
                while (current() && attempts++ < 4) {
                    val receipt = try { withTimeoutOrNull(6000) { rpc("command.status", op.request) } }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { null }
                    if (!current()) return@launch
                    when (receipt?.optString("state")) {
                        "done" -> {
                            finishSettings(op, receipt.optJSONObject("result"))
                            return@launch
                        }
                        "rejected" -> {
                            finishSettings(op, receipt, settingsFailure(receipt.optString("error")))
                            return@launch
                        }
                        "running" -> {
                            if (attempts < 4) delay(2500)
                            continue
                        }
                        "not_found" -> break
                        else -> if (++unknown >= 2) break
                    }
                    delay(1200)
                }
            }
            if (current()) finishSettings(op, null)
        }
        settingsChecks[op.key] = job
        job.start()
    }

    private fun finishSettings(op: ThreadSettingsState, result: JSONObject?, problem: String? = null) {
        if (!activeSettings(op)) return
        val ok = problem == null && result != null && op.verified(result)
        val retryOriginal = problem != null && result?.optString("errorCode") in
            setOf("ORIGINAL_THREAD_UNAVAILABLE", "DESKTOP_SETTINGS_UNAVAILABLE") &&
            op.args.optString("hostId", "local") == "local"
        val issue = when {
            ok -> null
            retryOriginal -> when (result?.optString("controlState")) {
                "running" -> if (result.optString("desktopPlatform") == "darwin")
                    "设置未生效。Mac 上的应用已打开，尚未共享控制。完成工作后退出 Codex 或 ChatGPT，在电脑连接器点「开启跨端同步」，再重试。"
                    else "设置未生效。电脑应用尚未共享控制，恢复连接后可重试原对话。"
                "open-failed" -> "设置未生效。电脑未能开启跨端同步，请在连接器核对安装位置后重试。"
                "unavailable" -> "设置未生效。电脑已连接，但还未接入这条原对话，请稍后重试。"
                "unconfirmed" -> "设置未生效。尚未确认电脑的共享状态，请保持电脑在线，刷新后重试。"
                else -> "原对话暂未共享控制，设置没改。恢复跨端同步后可重试，草稿会保留。"
            }
            problem != null -> problem
            op.args.has("permissionMode") -> "未能核实权限变更，请先核对电脑端的当前权限。没有自动重试。"
            else -> "未能核实保存结果，已请求刷新当前设置。请核对后重新选择。"
        }
        settingsChecks.remove(op.key)?.cancel()
        settingsByThread = settingsByThread + (op.key to op.copy(
            phase = if (ok) ThreadSettingsState.Phase.SAVED else ThreadSettingsState.Phase.FAILED,
            issue = issue, retryOriginal = retryOriginal))
        persist()
        if (!connected || selected?.let(::threadIdentity) != op.key) return
        notice = when {
            ok -> op.savedNotice(requireNotNull(result))
            retryOriginal -> "设置未生效，已保留选择和草稿。"
            else -> issue
        }
        // Invalidate a read started before this write. Do not reuse a stale
        // snapshot or synthesize a successful value from a local selection.
        if (!checkingContinuation && !loadingHistory) readSelectedChat(selected!!, tailOnly = !loadingThread)
        if (!ok) request("models.list") { response, _ ->
            response?.optJSONArray("models")?.objects()?.takeIf { it.isNotEmpty() }?.let { models = it }
        }
    }

    fun updateSettings(model: String?, effort: String?, permission: String?, turnId: String? = liveSettingsTurnId): String? {
        val thread = selected ?: return null
        if (!canEditSettings || currentSettings?.active == true || (permission != null && !canChangePermissions)) return null
        if (model == null && effort == null && permission == null) return null
        val args = JSONObject().put("threadId", thread.getString("id")).put("hostId", thread.optString("hostId", "local"))
        model?.let { args.put("model", it) }
        effort?.let { args.put("reasoningEffort", it) }
        permission?.let { args.put("permissionMode", it) }
        if (turnId != liveSettingsTurnId) return null
        turnId?.let { args.put("turnId", it) }
        val id = UUID.randomUUID().toString()
        val op = ThreadSettingsState(JSONObject().put("id", id).put("action", SETTINGS_ACTION).put("args", args), ThreadSettingsState.Phase.SAVING)
        settingsByThread = settingsByThread + (op.key to op)
        persist()
        val channel = connection
        request(SETTINGS_ACTION, args, id) { result, problem ->
            if (!activeSettings(op) || channel !== connection || !foreground || !connected) return@request
            when {
                result?.optBoolean("_confirmed") != true || result.optBoolean("_uncertain") -> watchSettings(op, immediately = true)
                problem != null -> finishSettings(op, result, settingsFailure(problem))
                else -> finishSettings(op, result)
            }
        }
        watchSettings(op, immediately = false)
        return id
    }
    fun toggleArchived(){showArchived=!showArchived;refresh()}
    internal fun threadManagementBlock():String? = when {
        !connected -> "请先连接电脑"
        pendingOperation!=null || busy -> "正在确认上一条操作"
        else -> null
    }
    internal fun archiveBlock(thread:JSONObject):String? = threadManagementBlock() ?:
        if(thread.optString("managementStatus")=="pending")threadManagementLabel(thread) ?: "正在确认对话操作" else null

    fun manageThread(thread:JSONObject,action:String){
        if(action !in listOf("archive","unarchive","delete"))return
        if(!connected){error="连接电脑后才能管理对话";return}
        if(busy||pendingOperation!=null){error="请先确认上一条操作的结果";return}
        mutate("thread.$action",JSONObject().put("threadId",thread.getString("id")).put("hostId",thread.optString("hostId","local")).apply{
            thread.optString("cwd").takeIf{it.isNotBlank()}?.let{put("cwd",it)}
        })
    }
    private fun finishThreadManagement(op:JSONObject,result:JSONObject){
        val args=op.getJSONObject("args")
        val key=args.optString("hostId","local")+":"+args.getString("threadId")
        val action=op.getString("action")
        if(result.optBoolean("pending")){
            val pendingAction=result.optString("pendingAction",action)
            if(threads.none{threadIdentity(it)==key}&&selected?.let(::threadIdentity)!=key)return
            threadListRequest=null;threadListQueued=false
            fun mark(thread:JSONObject)=JSONObject(thread.toString()).put("managementAction",pendingAction).put("managementStatus","pending").apply {
                remove("managementReason")
                result.optString("managementReason").takeIf{it.isNotEmpty()}?.let{put("managementReason",it)}
            }
            threads=threads.map{if(threadIdentity(it)==key)mark(it)else it}
            selected?.takeIf{threadIdentity(it)==key}?.let{selected=mark(it)}
            notice=if(pendingAction==action)"已提交${managementActionLabel(action)}请求，电脑会自动处理" else "电脑正在确认上一次${managementActionLabel(pendingAction)}，尚未提交本次操作"
            persistSoon();return
        }
        if(!result.optBoolean("verified")){error=result.optString("error","操作结果尚未确认，请刷新电脑列表");return}
        applyThreadManagement(key,action)
    }
    private fun applyThreadManagement(key:String,action:String,invalidateList:Boolean=true){
        if(invalidateList){threadListRequest=null;threadListQueued=false}
        summaryUpdates.remove(key);summaryRuntime.remove(key)
        completedChats=completedChats-key
        progressByThread=progressByThread-key
        if(sendReceipt?.first==key)sendReceipt=null
        threadBackStack.removeAll{threadIdentity(it.first)==key}
        threads=threads.filterNot{threadIdentity(it)==key}
        if(selected?.let(::threadIdentity)==key){
            closeMessage();closePreview();resetImageOriginals();resetHistoryRequest();chatSyncRequest=null;chatSyncIssue=null;loadingThread=false
            selected=null;snapshot=null;threadBackStack.clear()
        }
        notice=when(action){"thread.archive"->"对话已归档";"thread.unarchive"->"对话已恢复";else->"对话已从电脑删除"}
        persistSoon()
    }
    suspend fun rpc(action: String, args: JSONObject): JSONObject = suspendCancellableCoroutine { continuation ->
        handler.post { request(action, args) { r, e ->
            if (continuation.isActive) { if (e != null) continuation.resumeWith(Result.failure(IllegalStateException(e))) else continuation.resumeWith(Result.success(r ?: JSONObject())) }
        } }
    }
    fun expandPreview(value:Boolean){previewExpanded=value}
    fun openBrowser(url: String, expand:Boolean=false):Boolean {
        return try {
            val normalized=url.trim()
            val uri = java.net.URI(normalized)
            require(uri.scheme?.lowercase() in listOf("http", "https") && uri.host != null && uri.userInfo == null) { "请输入完整的 HTTP 或 HTTPS 地址" }
            closePreview(); previewUrl = normalized; previewKind = "browser";previewExpanded=expand;previewRevision++
            true
        } catch (e: Exception) { error = e.message ?: "网页地址无效";false }
    }
    fun reopenBrowser(url:String):Boolean {
        val artifact=previewArtifact
        if(artifact!=null&&url.trim()==previewUrl&&artifact.optString("mime").startsWith("text/html")){preview(artifact);return true}
        return openBrowser(url,expand=previewExpanded)
    }
    fun showPreviewTab(kind: String) {
        if(kind!=previewKind && fileLink!=null)closePreview()
        previewKind = kind
    }
    fun showArtifactList(kind: String) { closePreview(); previewKind = kind }
    internal var fileLinkIssue by mutableStateOf<FileLinkIssue?>(null);private set
    private var fileLink:FilePreviewLink?=null
    private var downloadingLink:FilePreviewLink?=null
    private var linkPoll:Job?=null
    private var linkTimeout:Job?=null

    // Tool results and nested previews also call openLink. Only an explicit
    // tap in an assistant reply can request direct access to that link.
    fun openLink(link:String)=openFileLink(link,fromAssistant=false)
    internal fun openAssistantLink(link:String)=openFileLink(link,fromAssistant=true)
    private fun openFileLink(link:String,fromAssistant:Boolean) {
        if(link.startsWith("https://",true)||link.startsWith("http://",true)){openBrowser(link,expand=true);return}
        val thread=selected?:return
        val inProgress = fileLink ?: downloadingLink
        if (previewLoading && inProgress?.link == link && inProgress.fromAssistant == fromAssistant && inProgress.matches(thread)) return
        closePreview()
        previewKind="file"
        val target=FilePreviewLink(thread,link,fromAssistant)
        fileLink=target
        resolveFileLink(target,if(fromAssistant&&supportsFileDirectOpen)"open" else "check")
    }

    internal fun retryFileLink(){
        val target=fileLink?:return
        if(connected&&!previewLoading&&target.requestId==null&&target.matches(selected))openFileLink(target.link,target.fromAssistant)
    }

    internal fun requestFileApproval(){
        val target=fileLink?:return
        if(connected&&!previewLoading&&fileLinkIssue?.code=="approval_required"&&target.matches(selected))
            resolveFileLink(target,"request")
    }

    internal fun draftFileRedelivery(){
        val target=fileLink?:return
        if(!target.matches(selected)||fileLinkIssue?.canRedeliver!=true||busy||pendingOperation!=null||chatSendAccess==ChatSendAccess.READ_ONLY)return
        // The filename and URL can contain arbitrary Markdown or instructions.
        val text="请保留原件，将刚才链接指向的文件复制到当前工作目录，并重新提供副本的链接。"
        if(!draft.endsWith(text))draft=if(draft.isEmpty())text else draft+"\n\n"+text
        closePreview()
        notice="已加入草稿，核对后再发送。"
    }

    private fun showFileIssue(issue:FileLinkIssue){
        previewLoading=false
        previewExpanded=true
        fileLinkIssue=issue
    }

    private fun cancelFileRequest(target:FilePreviewLink,id:String){
        if(connected)request("file.resolve",target.args("cancel",id)){_,_->}
    }

    private fun stopFilePolling(cancel:Boolean){
        linkPoll?.cancel();linkPoll=null
        linkTimeout?.cancel();linkTimeout=null
        fileLink?.let{target->
            val id=target.requestId
            target.requestId=null
            if(cancel&&id!=null)cancelFileRequest(target,id)
        }
    }

    private fun interruptFileLink(){
        val target=fileLink?:return
        if(!previewLoading&&target.requestId==null&&fileLinkIssue?.code!="approval_required")return
        stopFilePolling(cancel=false)
        showFileIssue(target.issue("unavailable","电脑连接已中断，重新连接后请重试。"))
    }

    private fun resolveFileLink(target:FilePreviewLink,access:String){
        if(fileLink!==target||!target.matches(selected))return
        if(access!="poll"){previewLoading=true;fileLinkIssue=null}
        if(!connected){interruptFileLink();return}
        if(!supportsFileLinks){
            request("thread.read",target.threadArgs()){data,_->
                if(fileLink!==target||!target.matches(selected)||!previewLoading)return@request
                val artifact=target.legacyArtifact(data)
                if(artifact!=null)preview(artifact)
                else showFileIssue(target.issue("unsupported",DIRECT_OPEN_UPDATE_HINT))
            }
            return
        }
        val channel=connection
        val previousId=target.requestId
        request("file.resolve",target.args(access,previousId)){result,problem->
            val issue=result?.optJSONObject("issue")
            val pending=issue?.optString("code")=="pending"
            val id=(issue?.opt("requestId") as? String)?.takeIf{it.isNotBlank()}
            // A delayed request acknowledgement can arrive after the user closed
            // the preview. Cancel it only on the original computer and channel.
            if(fileLink!==target||!target.matches(selected)||channel!==connection||
                (access=="poll"&&target.requestId!=previousId)||(!previewLoading&&access!="poll")){
                if(channel===connection&&access=="request"&&pending&&id!=null&&fileLink?.requestId!=id)cancelFileRequest(target,id)
                return@request
            }
            if(problem!=null||result==null){
                stopFilePolling(cancel=true)
                val message=when{
                    supportsFileDirectOpen->"暂时无法打开文件，请检查电脑连接后重试。"
                    !supportsFileApproval->"请检查文件是否还在原处。跨目录预览需要更新电脑连接器到 0.9.36 或以上版本。"
                    else->"暂时无法确认文件访问权限，请检查电脑连接后重试。"
                }
                showFileIssue(target.issue("unavailable",message))
                return@request
            }
            // A direct open is one request. Never take over, poll or cancel a
            // pending approval if a connector returns the legacy reply shape.
            if(access=="open"&&(pending||issue?.optString("code")=="approval_required")){
                showFileIssue(target.issue("unavailable","电脑未能直接打开这份文件，请重新连接后重试。"))
                return@request
            }
            if(pending&&id!=null&&(previousId==null||previousId==id)){
                target.requestId=id
                showFileIssue(target.issue(issue))
                if(linkTimeout==null)linkTimeout=scope.launch{
                    delay(120_000)
                    if(fileLink===target&&target.requestId==id){
                        stopFilePolling(cancel=true)
                        showFileIssue(target.issue("expired","等待电脑确认已超过 2 分钟，请重新尝试。"))
                    }
                }
                linkPoll=scope.launch{delay(2_000);resolveFileLink(target,"poll")}
                return@request
            }
            stopFilePolling(cancel=pending)
            val artifact=result.optJSONObject("artifact")
            when{
                pending->showFileIssue(target.issue("unavailable","电脑返回的确认请求无效，请重新尝试。"))
                issue!=null->showFileIssue(target.issue(issue))
                artifact!=null->startPreview(artifact, target)
                else->showFileIssue(target.issue("unavailable","电脑未返回文件，请重试或更新电脑连接器。"))
            }
        }
    }
    fun closePreview() {
        stopFilePolling(cancel=true)
        fileLink=null;fileLinkIssue=null;downloadingLink=null
        previewJob?.cancel();previewJob=null;previewFile?.delete();previewFile=null
        previewKind=null;previewUrl="";previewExpanded=false;previewArtifact=null;previewError=null;previewLoading=false
    }
    fun preview(artifact: JSONObject) = startPreview(artifact, null)
    private fun startPreview(artifact: JSONObject, resolved: FilePreviewLink?) {
        val threadId=selected?.optString("id")?:if(artifact.has("workspaceArgs"))"__workspace__"else return
        if (previewLoading && previewArtifact === artifact) return
        closePreview();previewArtifact=artifact
        val isHtml=artifact.optString("mime").startsWith("text/html")||artifact.optString("name").substringAfterLast('.').lowercase() in listOf("html","htm")
        previewKind=if(artifact.documentMime().startsWith("image/"))"image"else"file"
        if(artifact.documentMime()=="application/pdf" || officeExtension(artifact.optString("name"))!=null ||
            artifact.needsViewer() || artifact.optLong("size")>50L*1024*1024)previewExpanded=true
        if(artifact.needsViewer())return
        previewLoading=true
        downloadingLink=resolved
        val originals = imageOriginals
        val image = previewKind == "image" && !artifact.has("workspaceArgs")
        previewJob = scope.launch {
            var file: File? = null
            try {
                if(isHtml){
                    require(supportsHtmlPreview){"请将电脑连接器更新到 0.9.9.2 或更高版本后预览 HTML"}
                    val result=if(artifact.has("workspaceArgs"))rpc("preview.workspace.open",JSONObject(artifact.getJSONObject("workspaceArgs").toString()))
                        else rpc("preview.file.open",JSONObject().put("threadId",threadId).put("artifactId",artifact.getString("id")))
                    if(previewArtifact===artifact){previewUrl=result.getString("url");previewKind="browser";previewExpanded=true;previewRevision++}
                    return@launch
                }
                require(artifact.getLong("size") in 0..50L*1024*1024) { "超过 50 MB，保存到手机后可用其他应用打开。" }
                val temp = File.createTempFile("pocket-preview-", ".tmp", context.cacheDir)
                file = temp
                withContext(Dispatchers.IO) {
                    if (image) writeImageFile(threadId, artifact, temp, originals, resolved != null, ::chunk)
                    else temp.outputStream().use { output -> streamArtifact(threadId, artifact, output) }
                }
                if (image) check(originals === imageOriginals && selected?.optString("id") == threadId) { "连接已变化，请重新打开图片" }
                previewFile = temp
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if(isActive && previewArtifact === artifact)previewError = e.message ?: "预览读取失败" }
            finally {
                if (previewFile !== file) file?.delete()
                if (isActive && previewArtifact === artifact) {
                    downloadingLink = null
                    previewLoading = false
                }
            }
        }
    }
    fun previewProjectFile(args:JSONObject,path:String){
        val computer=computerGeneration
        scope.launch{try{
            val input=JSONObject(args.toString()).put("path",path);val result=rpc("workspace.read",JSONObject(input.toString()).put("offset",0))
            if(computer!=computerGeneration)return@launch
            val ext=path.substringAfterLast('.').lowercase()
            val mime=viewerType(path)?:when(ext){"html","htm"->"text/html";"pdf"->"application/pdf";"png","jpg","jpeg","gif","webp","bmp"->"image/"+if(ext=="jpg")"jpeg"else ext;else->"text/plain"}
            preview(JSONObject().put("name",result.getString("name")).put("size",result.getLong("size")).put("mime",mime).put("fingerprint",result.getString("fingerprint")).put("workspaceArgs",input))
        }catch(e:CancellationException){throw e}catch(e:Exception){error=e.message}}
    }
    internal fun canRespond(request:JSONObject):Boolean {
        val data=snapshot?:return false
        val thread=selected?:return false
        val params=request.optJSONObject("params")
        val liveThread=data.optJSONObject("thread")?:return false
        val activeTurn=liveThread.turnIdOrNull("activeTurnId")
        val requestTurn=params?.turnIdOrNull("turnId")
        return connected && snapshotFresh && !loadingThread && !loadingHistory && !busy && pendingOperation==null && chatSyncIssue==null &&
            data.optBoolean("live",true) && data.optJSONObject("history")?.optBoolean("hasLater")!=true &&
            !liveThread.optBoolean("runtimeInvalidated") && threadIdentity(liveThread)==threadIdentity(thread) && request.turnIdOrNull("id")!=null &&
            (activeTurn==null || requestTurn==null || activeTurn==requestTurn) &&
            (!request.has("requestVersion") || (request.opt("requestVersion") as? String)?.isNotBlank()==true) &&
            (params?.turnIdOrNull("threadId")?:thread.optString("id"))==thread.optString("id") &&
            pendingThreadRequests(data.optJSONArray("requests")).singleOrNull{it.optString("id")==request.optString("id")}===request
    }
    fun respondApproval(request:JSONObject,decision:Any,response:JSONObject?=null) {
        val thread=selected?:return
        if(!canRespond(request)){error="请求已变化，请刷新对话后核对。";return}
        if(request.optString("method") in listOf("item/commandExecution/requestApproval","item/fileChange/requestApproval") &&
            approvalDecisions(request).none{it==decision || (it is JSONObject && decision is JSONObject && it.toString()==decision.toString())}){
            error="电脑没有提供此授权选项，请刷新对话后核对。";return
        }
        val args=JSONObject().put("threadId",thread.getString("id")).put("hostId",thread.optString("hostId","local")).put("requestId",request.get("id")).put("decision",decision)
        // Echo the exact live request version. Older connectors publish only the original ID.
        if(request.has("requestVersion"))args.put("requestVersion",request.getString("requestVersion"))
        response?.let{args.put("response",it)};mutate("approval.respond",args)
    }
    fun approve(request: JSONObject, decision: Any, answers: JSONObject? = null) {
        respondApproval(request,decision,answers?.let{JSONObject().put("answers",it)})
    }
    fun forget() {
        profile?.optString("hostId")?.let{removeComputer(it)}
    }
    private fun forgetAll() {
        account=null;supportsFiles=false;receiveFileLimit(null)
        sendReceipt=null;progressByThread=emptyMap();listVerified=false;ownerRefusal=null
        pairingRequest?.cancel();pairingRequest=null
        computerGeneration++;resetChatSearch();supportsConversationSearch=false;supportsHtmlPreview=false;resetHistoryRequest();supportsReceipts=false;supportsTurnSettings=false;pendingCompletion=null;pendingStatus=""
        scope.cancel();scope=CoroutineScope(SupervisorJob()+Dispatchers.Main);busy=false
        stop(); settingsByThread=emptyMap();threadBackStack.clear(); closeMessage(); profile = null; snapshot = null; selected = null; completedChats=emptySet(); steerOnly=emptySet(); threads = emptyList(); projects = emptyList(); models = emptyList(); drafts = DraftBook(); pendingOperation = null; outgoing=emptyMap();outgoingFiles=emptyMap();referenceDrafts=emptyMap();pairing = false; status = "尚未连接电脑"; saved = JSONObject()
        computers=emptyList();computerStates=JSONObject();pendingScannedPair=null;persist()
    }
    private suspend fun verifyImage(threadId: String, artifactId: String, size: Long) {
        val result = readFile(threadId, artifactId, null)
        check(result.opt("verified") == true && result.optLong("total", -1L) == size) { "图片已变化或访问权限已失效，请刷新后重试" }
    }
    private suspend fun chunk(threadId: String, artifactId: String, offset: Long) = readFile(threadId, artifactId, offset)
    private suspend fun readFile(threadId: String, artifactId: String, offset: Long?): JSONObject = suspendCancellableCoroutine { continuation ->
        val originals = imageOriginals
        val loader = messageImages
        handler.post {
            if (!continuation.isActive) return@post
            if (loader !== messageImages || originals !== imageOriginals || (offset == null && originals == null)) {
                continuation.resumeWith(Result.failure(IllegalStateException("连接已变化，请重试")))
                return@post
            }
            val args = JSONObject().put("threadId", threadId).put("artifactId", artifactId)
            if (offset == null) args.put("verifyOnly", true)
            else {
                args.put("offset", offset)
                if (supportsLargeChunks) args.put("maxBytes", 512 * 1024)
            }
            request("file.read", args) { r, e ->
            if (continuation.isActive) { if (e != null) continuation.resumeWith(Result.failure(IllegalStateException(e))) else continuation.resumeWith(Result.success(r ?: JSONObject())) }
            }
        }
    }
    // Both preview and export consume exactly the file selected on this computer.
    // Reject incomplete transfers before exposing a public Downloads entry.
    private suspend fun streamArtifact(
        threadId: String, artifact: JSONObject, output: java.io.OutputStream, progress: suspend (Long)->Unit = {}
    ) {
        readFileParts(artifact.getLong("size"), output, progress) { offset ->
            if(artifact.has("workspaceArgs")) {
                rpc("workspace.read",JSONObject(artifact.getJSONObject("workspaceArgs").toString())
                    .put("offset",offset).put("fingerprint",artifact.optString("fingerprint")))
            } else chunk(threadId,artifact.getString("id"),offset)
        }
    }

    fun download(artifact: JSONObject, onFailure:(String)->Unit = {}, onSaved:(android.net.Uri)->Unit = {}) {
        val threadId=selected?.optString("id")?:if(artifact.has("workspaceArgs"))"__workspace__"else return
        if(downloadStatus!=null)return
        val cached = previewFile?.takeIf { previewArtifact===artifact && !previewLoading }
        val resolver = context.contentResolver
        downloadStatus="正在准备 ${artifact.optString("name")}"
        error=null
        scope.launch {
            var pending: android.net.Uri?=null
            try {
                val size=artifact.getLong("size")
                require(size in 0..100L*1024*1024){"文件超过 100 MB 下载上限，请在电脑上查看"}
                val target=withContext(Dispatchers.IO) {
                    val values=ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME,artifact.getString("name"))
                        put(MediaStore.Downloads.MIME_TYPE,artifact.documentMime())
                        put(MediaStore.Downloads.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS+"/CodexPocket")
                        put(MediaStore.Downloads.IS_PENDING,1)
                    }
                    val uri=resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values)?:error("无法创建下载文件")
                    pending=uri
                    resolver.openOutputStream(uri)?.use { output ->
                        if(cached!=null) {
                            val copied=cached.inputStream().use { it.copyTo(output) }
                            require(copied==size){"文件已变化，请重新预览"}
                        } else streamArtifact(threadId,artifact,output){offset->
                            withContext(Dispatchers.Main){downloadStatus="已下载 ${offset/1024} / ${size/1024} KB"}
                        }
                    } ?: error("无法打开下载文件")
                    ensureActive()
                    check(resolver.update(uri,ContentValues().apply{put(MediaStore.Downloads.IS_PENDING,0)},null,null)==1){"手机未确认保存结果"}
                    pending=null
                    uri
                }
                notice="已保存到 下载 / CodexPocket"
                onSaved(target)
            } catch(e:CancellationException){throw e}
            catch(e:Exception){
                val message="未能完成文件操作，${e.message ?: "请重试"}"
                error=message
                onFailure(message)
            }
            finally {
                pending?.let { uri -> runCatching { resolver.delete(uri,null,null) } }
                downloadStatus=null
            }
        }
    }
}
