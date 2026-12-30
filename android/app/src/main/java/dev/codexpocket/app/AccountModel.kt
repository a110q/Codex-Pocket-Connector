package dev.codexpocket.app

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Debug
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.json.JSONArray
import java.security.MessageDigest

data class AccountAuthorization(
    val userId:String,val token:String,val hostId:String?,val relay:String,val pin:String,
    val hostIds:Set<String> = setOfNotNull(hostId),val maxFileMB:Int?=null,val uploadRevision:Long?=null
)
class AccountException(val status:Int,message:String,val phoneRecovery:JSONObject?=null):Exception(message)

class AccountApi(val defaults:JSONObject) {
    private val client=PocketConnection.httpClient(defaults.getString("pin"))
    fun post(path:String,body:JSONObject=JSONObject(),token:String?=null):JSONObject {
        require(path.startsWith("/api/account/")||path.startsWith("/api/admin/"))
        val request=Request.Builder().url(defaults.getString("relay").trimEnd('/')+path)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .apply{token?.takeIf{it.isNotBlank()}?.let{header("Authorization","Bearer $it")}}.build()
        client.newCall(request).execute().use { response->
            val json=JSONObject(response.body?.string()?:"{}")
            if(!response.isSuccessful){
                val message=json.optString("error","请求失败 ${response.code}")
                throw AccountException(response.code,if(message=="Internal server error")"服务暂时无法完成操作，请稍后重试"else message,json.optJSONObject("phoneRecovery"))
            }
            return json
        }
    }
    companion object {
        fun bundled(context:Context)=JSONObject(context.assets.open("server.json").bufferedReader().use{it.readText()})
        fun defaults(context:Context):JSONObject {
            val state=SecureStore(context,"pocket-service.enc").load()
            if(!state.has("selected"))return bundled(context)
            return state.optJSONObject("selected")?.takeIf{
                it.optString("relay").isNotBlank() && it.optString("pin").isNotBlank()
            } ?: throw LocalStateUnavailable(IllegalStateException())
        }
        fun same(a:JSONObject,b:JSONObject)=a.getString("relay").trimEnd('/')==b.getString("relay").trimEnd('/')&&a.getString("pin")==b.getString("pin")
        fun suffix(context:Context,defaults:JSONObject=defaults(context))=if(same(defaults,bundled(context)))"" else "-"+MessageDigest.getInstance("SHA-256").digest((defaults.getString("relay").trimEnd('/')+"|"+defaults.getString("pin")).toByteArray()).joinToString(""){"%02x".format(it)}.take(24)
        fun workspaceFile(context:Context,server:JSONObject=defaults(context)):String {
            val serviceSuffix=suffix(context,server)
            return if(serviceSuffix.isEmpty())"pocket-state.enc" else "pocket-state$serviceSuffix-pairing.enc"
        }
        fun select(context:Context,server:JSONObject){SecureStore(context,"pocket-service.enc").save(JSONObject().put("selected",JSONObject().put("relay",server.getString("relay").trimEnd('/')).put("pin",server.getString("pin")).put("signingSha256",bundled(context).optString("signingSha256"))))}
    }
}

class AccountModel(private val context:Context,val api:AccountApi=AccountApi(AccountApi.defaults(context)),private val onAccess:(AccountAuthorization?)->Unit={}) {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main)
    private val store=SecureStore(context,"pocket-account${AccountApi.suffix(context,api.defaults)}.enc")
    private var saved=store.load()
    private var generation=0
    private var polling:Job?=null
    private val refreshLock=Mutex()
    private val uploadLock=Mutex()
    internal var uploadSettings by mutableStateOf<UploadSettings?>(null);private set
    private var foreground=false
    private var granted:AccountAuthorization?=null
    private var integrityFingerprint:String?=null
    private var integrityReportedAt=0L
    private var token by mutableStateOf((saved.opt("token") as? String)?.takeIf{it.isNotBlank()})
    // Opening the app must not create or overwrite an account file.
    private val deviceId by lazy {
        (saved.opt("deviceId") as? String)?.takeIf{it.isNotBlank()} ?: Encoding.secret().also{
            try { store.save(JSONObject(saved.toString()).put("deviceId",it)) }
            catch(_:Exception){error("无法保存手机标识，请检查手机存储空间后重试。")}
            saved.put("deviceId",it)
        }
    }
    var user by mutableStateOf(saved.optJSONObject("user"));private set
    var needsLogin by mutableStateOf(token==null&&saved.optBoolean("needsLogin"));private set
    var lastUsername by mutableStateOf((user?.opt("username") as? String) ?: (saved.opt("lastUsername") as? String).orEmpty());private set
    var verified by mutableStateOf(false);private set
    var busy by mutableStateOf(false);private set
    var error by mutableStateOf<String?>(null)
    var notice by mutableStateOf<String?>(null)
    var phoneRecovery by mutableStateOf<JSONObject?>(null);private set
    var recoveryInbox by mutableStateOf<List<JSONObject>>(emptyList());private set
    var users by mutableStateOf<List<JSONObject>>(emptyList());private set
    var usersVerified by mutableStateOf(false);private set
    var usersLimited by mutableStateOf(false);private set
    var recoverySupported by mutableStateOf(false);private set
    var deletedUsers by mutableStateOf<List<JSONObject>>(emptyList());private set
    var deletedUsersVerified by mutableStateOf(false);private set
    var deletedError by mutableStateOf<String?>(null);private set
    private var viewingDeleted=false
    var events by mutableStateOf<List<JSONObject>>(emptyList());private set
    var pending by mutableIntStateOf(0);private set
    var alerts by mutableIntStateOf(0);private set
    var hostId:String?=null;private set
    var hosts by mutableStateOf<List<JSONObject>>(emptyList());private set
    val loggedIn get()=token!=null
    val canUse get()=loggedIn&&verified&&user?.optString("accessState")=="active"
    val isAdmin get()=canUse&&user?.optString("role")=="admin"
    // A foreground /me check may have started before another administrator saved.
    private fun acceptUploadSettings(next:UploadSettings){
        val previous=uploadSettings
        if(previous==null||next.revision>previous.revision)uploadSettings=next
    }
    internal suspend fun adminUploadSettings(change:UploadSettings?=null):UploadSettings {
        check(isAdmin){"需要管理员权限"}
        val current=checkNotNull(token)
        val epoch=generation
        val owner=user?.getString("id")
        fun verifySession(){
            if(epoch!=generation||current!=token||owner!=user?.optString("id")||!isAdmin)
                throw AccountException(403,"账号已变更，请重新打开设置。")
        }
        suspend fun request(body:JSONObject):UploadSettings {
            verifySession()
            val result=withContext(Dispatchers.IO){api.post("/api/admin/upload-settings",body,current)}
            verifySession()
            return UploadSettings.parse(result)?:throw AccountException(502,"服务未返回有效的文件上传上限。")
        }
        check(uploadLock.tryLock()){"正在处理文件上传设置"}
        try {
            val conflict=AccountException(409,"上传上限已更改，请重新读取。")
            val saved=change?.let{
                require(it.maxFileMB>0&&it.revision>=0)
                if(it.revision!=uploadSettings?.revision)throw conflict
                val result=request(JSONObject().put("maxFileMB",it.maxFileMB).put("revision",it.revision))
                if(result.maxFileMB!=it.maxFileMB||result.revision<=it.revision)throw conflict
                result
            }
            // Never treat the write receipt alone as proof of the current limit.
            val confirmed=request(JSONObject())
            if(saved!=null&&saved!=confirmed)throw conflict
            acceptUploadSettings(confirmed)
            if(uploadSettings!=confirmed)throw conflict
            grant()
            return confirmed
        } finally { uploadLock.unlock() }
    }
    suspend fun saveContacts(body:JSONObject):JSONObject {
        check(isAdmin){"需要管理员权限"}
        val current=token?:throw IllegalStateException("请先登录")
        return withContext(Dispatchers.IO){api.post("/api/admin/contacts",body,current).getJSONObject("contacts")}
    }
    private fun persist(){
        (user?.opt("username") as? String)?.takeIf{it.isNotBlank()}?.let{lastUsername=it}
        val state=JSONObject(saved.toString()).put("token",token?:JSONObject.NULL).put("user",user?:JSONObject.NULL)
            .put("needsLogin",needsLogin).put("lastUsername",lastUsername.ifBlank{null})
        if(state.toString()==saved.toString())return
        try{
            store.save(state)
            saved=state
        }catch(_:Exception){error="账号状态保存失败，请检查手机存储空间后重试。"}
    }
    private fun grant(){
        val next=if(canUse)AccountAuthorization(user!!.getString("id"),token!!,hostId,api.defaults.getString("relay"),api.defaults.getString("pin"),
            hosts.map{it.getString("id")}.toSet(),uploadSettings?.maxFileMB,uploadSettings?.revision)else null
        if(next!=granted){granted=next;onAccess(next)}
    }
    fun close(){generation++;stop();scope.cancel()}
    fun start(){
        foreground=true
        usersVerified=false
        scheduleChecks(checkNow=true)
    }
    private fun scheduleChecks(checkNow:Boolean){
        polling?.cancel()
        polling=null
        if(!foreground || !loggedIn)return
        polling=scope.launch{
            if(checkNow && !busy)refreshNow()
            while(isActive && foreground && loggedIn){
                delay(if(canUse)15000L else 5000L)
                if(!busy && foreground && loggedIn)refreshNow()
            }
        }
    }
    fun stop(){foreground=false;polling?.cancel();polling=null;verified=false;usersVerified=false;deletedUsersVerified=false;grant()}
    fun refresh(){if(!busy)scope.launch{busy=true;try{refreshNow()}finally{busy=false}}}
    fun viewDeleted(show:Boolean){viewingDeleted=show;if(show){deletedUsersVerified=false;refresh()}}
    private var listClock:Long?=null
    internal val serverNow get()=listClock?.let{it+android.os.SystemClock.elapsedRealtime()}?:System.currentTimeMillis()
    private data class UserList(val users:List<JSONObject>,val limited:Boolean,val recovery:Boolean,val clock:Long?)
    private fun loadUsers(current:String,path:String="/api/admin/users"):UserList {
        val users=linkedMapOf<String,JSONObject>()
        var offset=0
        var recovery=false
        var clock:Long?=null
        while(true){
            val page=api.post(path,JSONObject().put("offset",offset).put("limit",100),current)
            if(offset==0){
                recovery=page.optString("accountRecovery")=="recycle-v1"
                clock=page.optLong("serverTime").takeIf{it>0}?.minus(android.os.SystemClock.elapsedRealtime())
            }
            check(page.has("users")){"服务未返回账号列表，请刷新重试"}
            val items=page.optJSONArray("users").objects()
            items.forEach{users[it.getString("id")]=it}
            if(!page.has("nextOffset"))return UserList(users.values.toList(),items.size>=500,recovery,clock)
            if(page.isNull("nextOffset"))return UserList(users.values.toList(),false,recovery,clock)
            val next=page.getInt("nextOffset")
            check(items.isNotEmpty()&&next>offset){"账号列表未加载完整，请刷新重试"}
            offset=next
        }
    }
    private suspend fun refreshNow()=refreshLock.withLock {
        val current=token?:return@withLock;val epoch=generation
        val result=try {
            val response=withContext(Dispatchers.IO){api.post("/api/account/me",token=current)}
            val identity=response.getJSONObject("user")
            val id=identity.getString("id")
            check(id.isNotBlank()&&identity.getString("accessState").isNotBlank())
            check(user?.optString("id").isNullOrBlank()||user?.optString("id")==id)
            response
        }catch(e:CancellationException){throw e}
        catch(e:Exception){
            if(epoch!=generation)return@withLock
            if(e is AccountException && e.status==401)clearSession(expired=true)
            else {
                verified=false;usersVerified=false;deletedUsersVerified=false
                error=if(e is AccountException)e.message else "暂时无法验证账号，已保留登录信息。请检查网络后重试。"
                grant()
            }
            return@withLock
        }
        try {
            if(epoch!=generation)return@withLock
            UploadSettings.parse(result,"uploadRevision")?.let(::acceptUploadSettings)
            user=result.getJSONObject("user");hostId=result.optJSONObject("host")?.optString("id");hosts=if(result.has("hosts"))result.optJSONArray("hosts").objects()else listOfNotNull(result.optJSONObject("host"));verified=true;error=null;persist();grant()
            if(isAdmin){
                val lists=withContext(Dispatchers.IO){loadUsers(current) to api.post("/api/admin/events",token=current)}
                if(epoch!=generation)return@withLock
                listClock=lists.first.clock
                users=lists.first.users;usersLimited=lists.first.limited;recoverySupported=lists.first.recovery;usersVerified=true;events=lists.second.optJSONArray("events").objects();pending=lists.second.optInt("pending");alerts=lists.second.optInt("alerts")
                recoveryInbox=lists.second.optJSONArray("phoneRecoveries").objects()
                pending+=recoveryInbox.size
                if(viewingDeleted){
                    deletedUsersVerified=false;deletedError=null
                    if(!recoverySupported){deletedError="当前中继尚不支持恢复账号，请先更新中继服务。"}
                    else try{
                        val removed=withContext(Dispatchers.IO){loadUsers(current,"/api/admin/users/deleted")}
                        if(epoch!=generation)return@withLock
                        deletedUsers=removed.users;deletedUsersVerified=true
                    }catch(e:CancellationException){throw e}catch(e:Exception){
                        if(epoch!=generation)return@withLock
                        deletedError=e.message?:"无法读取已删除账号，请刷新重试"
                    }
                }
                AccountNotifications.show(context,events,recoveryInbox)
                AccountNotifications.schedule(context)
            }
            reportIntegrity()
        } catch(e:CancellationException){throw e}
        catch(e:Exception){
            if(epoch!=generation)return@withLock
            usersVerified=false;deletedUsersVerified=false
            error=if(isAdmin)"管理数据加载失败，请刷新重试。" else "账号信息不完整，请刷新重试。"
        }
    }
    fun clearRecovery(){phoneRecovery=null;notice=null;error=null}
    fun login(username:String,password:String)=authenticate(username,password,null)
    fun requestRecovery(username:String,password:String,method:String)=authenticate(username,password,method)
    private fun authenticate(username:String,password:String,method:String?){
        if(busy)return;busy=true;usersVerified=false;error=null;notice=null;val epoch=++generation
        scope.launch{try{
            val body=JSONObject().put("username",username.trim()).put("password",password).put("client","android").put("deviceId",deviceId).put("deviceName","${Build.MANUFACTURER} ${Build.MODEL}")
            val path=if(method==null)"/api/account/login" else "/api/account/phone-recovery/request"
            if(method!=null)body.put("method",method)
            val result=withContext(Dispatchers.IO){api.post(path,body)}
            if(epoch!=generation)return@launch
            if(method!=null){phoneRecovery=result.getJSONObject("phoneRecovery");return@launch}
            val loggedUser=result.getJSONObject("user")
            phoneRecovery=null;uploadSettings=null;token=result.getString("token");user=loggedUser;needsLogin=false;integrityFingerprint=null;persist();refreshNow()
            // The activity can start while logged out. Use the newly verified
            // account's interval without making a second immediate request.
            if(epoch==generation)scheduleChecks(checkNow=false)
        }catch(e:Exception){
            if(epoch!=generation)return@launch
            if(e is AccountException && e.status==409 && e.phoneRecovery!=null){
                phoneRecovery=e.phoneRecovery
            }else{
                if(e is AccountException && e.status in listOf(401,403,409))phoneRecovery=null
                error=if(e is AccountException && e.status==409 && method==null)
                    "换机、重装或清除应用数据后需要重新验证。当前服务不支持在线恢复，请联系管理员移除旧手机后再登录。"
                else e.message?:"登录失败，请稍后重试"
            }
        }finally{if(epoch==generation)busy=false}}
    }
    fun cancelRecovery(){
        val id=phoneRecovery?.optJSONObject("request")?.optString("id")?:return
        if(busy)return;busy=true;error=null;val epoch=generation
        scope.launch{try{
            withContext(Dispatchers.IO){api.post("/api/account/phone-recovery/cancel",JSONObject().put("deviceId",deviceId).put("id",id))}
            if(epoch==generation){phoneRecovery=null;notice="申请已撤回，原手机绑定不变。"}
        }catch(e:Exception){if(epoch==generation)error=e.message?:"未能撤回，请重新登录查看结果"}finally{if(epoch==generation)busy=false}}
    }
    fun reviewRecovery(id:String,accept:Boolean,code:String,done:()->Unit){
        if(!isAdmin||!usersVerified)return
        val body=JSONObject().put("id",id).put("accept",accept)
        if(accept)body.put("code",code)
        operation("/api/admin/phone-recovery/decision",body){
            recoveryInbox=recoveryInbox.filterNot{it.optString("id")==id}
            notice=if(accept)"已恢复绑定。请用户在申请手机上登录，重新扫码配对电脑。" else "已拒绝申请，原手机绑定不变。"
            done()
        }
    }
    fun register(username:String,password:String,displayName:String,reason:String){
        if(busy)return
        notice=null
        accountRegistrationError(username,password,displayName,reason)?.let{error=it;return}
        busy=true;error=null;val epoch=generation
        scope.launch{try{withContext(Dispatchers.IO){api.post("/api/account/register",JSONObject().put("username",username.trim()).put("password",password).put("displayName",displayName.trim()).put("reason",reason.trim()))};if(epoch==generation)notice="申请已提交，请登录查看审批进度"}catch(e:Exception){if(epoch==generation)error=e.message?:"申请失败"}finally{if(epoch==generation)busy=false}}
    }
    private suspend fun reportIntegrity(){
        if(BuildConfig.DEBUG)return
        val current=token?:return
        try{
            val report=AppIntegrity.report(context,api.defaults.optString("signingSha256"));val fingerprint=report.toString();val now=System.currentTimeMillis()
            if(fingerprint==integrityFingerprint&&now-integrityReportedAt<86400000)return
            withContext(Dispatchers.IO){api.post("/api/account/security/report",report,current)}
            if(current==token){integrityFingerprint=fingerprint;integrityReportedAt=now}
        }catch(e:CancellationException){throw e}catch(_:Exception){/* Retry after a verified check; delivery has not been confirmed. */}
    }
    private fun operation(path:String,body:JSONObject,done:()->Unit={}){
        val current=token?:return;if(busy)return;busy=true;error=null;val epoch=generation
        scope.launch{try{withContext(Dispatchers.IO){api.post(path,body,current)};if(epoch==generation){done();refreshNow()}}catch(e:Exception){if(epoch==generation)error=e.message?:"操作失败"}finally{if(epoch==generation)busy=false}}
    }
    fun apply(reason:String)=operation("/api/account/apply",JSONObject().put("reason",reason))
    fun extendAccount(target:JSONObject,days:Int,onSaved:()->Unit){
        val current=token?:return
        if(!isAdmin||!usersVerified||busy||days !in 1..3650)return
        val id=target.getString("id")
        val previous=target.optLong("expiresAt")
        val row=users.firstOrNull{it.optString("id")==id}
        if(previous<=0||row?.optString("role")!="user"||row.optLong("expiresAt")!=previous||
            row.optString("accessState") !in listOf("active","expired")){
            error="账号状态或有效期已变动，请返回列表重新核对。";return
        }
        val epoch=generation
        val body=JSONObject().put("userId",id).put("days",days).put("expectedExpiresAt",previous)
        busy=true;error=null;notice=null
        scope.launch{
            try{
                val updated=withContext(Dispatchers.IO){api.post("/api/admin/users/extend",body,current).getJSONObject("user")}
                if(epoch!=generation)return@launch
                val expires=updated.getLong("expiresAt")
                check(updated.getString("id")==id && expires>previous && updated.getString("accessState")=="active")
                users=users.map{if(it.optString("id")==id)JSONObject(it.toString()).put("expiresAt",expires).put("accessState","active")else it}
                notice="已延期 ${days} 天，有效期至 ${accountDate(expires)}"
                onSaved()
                refreshNow()
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                if(epoch!=generation)return@launch
                error=when{
                    e is AccountException && e.status==404 && e.message=="管理接口不存在" -> "当前中继尚不支持账号延期，请更新中继服务。"
                    e is AccountException -> e.message
                    else -> "暂时无法确认延期结果，请返回列表刷新后核对。"
                }
            }finally{if(epoch==generation)busy=false}
        }
    }
    fun decision(id:String,action:String,days:Int=30,note:String="")=operation("/api/admin/users/decision",JSONObject().put("userId",id).put("action",action).put("days",days).put("note",note))
    fun create(username:String,password:String,displayName:String,days:Int)=operation("/api/admin/users/create",JSONObject().put("username",username).put("password",password).put("displayName",displayName).put("days",days))
    fun removePhone(id:String)=operation("/api/admin/devices/remove",JSONObject().put("userId",id).put("device","phone")){notice="已解除手机绑定，用户可以在新手机重新登录"}
    fun removeComputer(id:String,hostId:String){
        if(hostId.isBlank()){error="请选择要移除的电脑";return}
        operation("/api/admin/devices/remove",JSONObject().put("userId",id).put("device","computer").put("hostId",hostId)){notice="已移除所选电脑"}
    }
    fun computerLimit(id:String,limit:Int)=operation("/api/admin/users/computers",JSONObject().put("userId",id).put("limit",limit))
    fun deleteAccount(id:String,username:String)=operation("/api/admin/users/delete",JSONObject().put("userId",id).put("confirmUsername",username)){users=users.filterNot{it.optString("id")==id};notice="账号 $username 已删除";deletedUsersVerified=false}
    fun restoreAccount(id:String,newPassword:String?=null,days:Int=30,onRestored:()->Unit={}){
        val body=JSONObject().put("recoveryId",id)
        if(newPassword!=null)body.put("password",newPassword).put("days",days)
        operation("/api/admin/users/restore",body){notice="账号已恢复，请重新登录并配对设备";onRestored()}
    }
    fun resetPassword(id:String,password:String,onSaved:()->Unit={})=operation("/api/admin/password/reset",JSONObject().put("userId",id).put("password",password),onSaved)
    fun acknowledge(id:String)=operation("/api/admin/events/ack",JSONObject().put("id",id))
    fun changePassword(old:String,next:String,onSaved:()->Unit={})=operation("/api/account/password",JSONObject().put("currentPassword",old).put("password",next)){notice="登录密码已修改，其他设备需要重新登录";onSaved()}
    private fun clearSession(expired:Boolean){
        needsLogin=expired
        if(!expired)lastUsername=""
        uploadSettings=null
        phoneRecovery=null;recoveryInbox=emptyList()
        val current=token;generation++;token=null;user=null;verified=false;usersVerified=false;deletedUsersVerified=false;recoverySupported=false;viewingDeleted=false;deletedUsers=emptyList();deletedError=null;error=null;notice=null;users=emptyList();events=emptyList();pending=0;alerts=0;hostId=null;hosts=emptyList();listClock=null
        persist();grant();AccountNotifications.cancel(context);busy=false
        if(!expired&&current!=null)scope.launch{try{withContext(Dispatchers.IO){api.post("/api/account/logout",token=current)}}catch(_:Exception){}}
    }
    fun logout()=clearSession(expired=false)
}

object AppIntegrity {
    fun report(context:Context,expected:String):JSONObject {
        val info=context.packageManager.getPackageInfo(context.packageName,PackageManager.GET_SIGNING_CERTIFICATES)
        val signatures=info.signingInfo?.apkContentsSigners.orEmpty()
        val certificate=signatures.firstOrNull()?.let{MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).joinToString(""){byte->"%02x".format(byte)}}.orEmpty()
        val signals=JSONArray()
        if(expected.isNotBlank()&&certificate!=expected)signals.put("signature_mismatch")
        if(context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE!=0)signals.put("debuggable_release")
        if(Debug.isDebuggerConnected()||Debug.waitingForDebugger())signals.put("debugger_attached")
        return JSONObject().put("certificate",certificate).put("signals",signals).put("version",BuildConfig.VERSION_NAME)
    }
}
