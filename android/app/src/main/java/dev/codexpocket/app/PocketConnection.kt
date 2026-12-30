package dev.codexpocket.app

import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

class PairingHttpException(val status:Int,message:String):Exception(message)

class PocketConnection(private val profile: JSONObject, private val onStatus: (ConnectionState) -> Unit, private val onEvent: (JSONObject) -> Unit, private val handshakeTimeoutMillis: Long = 20000, private val probeIntervalMillis:Long = 10000, private val probeTimeoutMillis:Long = 10000, private val onDiagnostic:(String)->Unit = {}) {
    private class Pending(val callback:(JSONObject?,String?)->Unit) { var timeout:ScheduledFuture<*>?=null }
    private val pending = ConcurrentHashMap<String, Pending>()
    private var socket: WebSocket? = null
    private val crypto = CryptoChannel(profile.getString("key"), profile.getString("hostId"))
    private val channel = UUID.randomUUID().toString()
    private val client = httpClient(profile.getString("pin"))
    private val timeouts = ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy=true }
    private val ended = AtomicBoolean(false)
    private var handshake: ScheduledFuture<*>? = null
    private var helloRetry:ScheduledFuture<*>?=null
    private var helloAttempts=0
    private val startedAt=System.nanoTime()
    private var probe:ScheduledFuture<*>?=null
    private var probeDeadline:ScheduledFuture<*>?=null
    private var probeRetry:ScheduledFuture<*>?=null
    private var probeId:String?=null
    private var welcome:JSONObject?=null
    private var waitingState:ConnectionState?=null
    private var waitingError=""
    private var supportsProbe=false
    @Volatile var ready = false; private set

    fun connect() {
        note("socket.connect mode=${if(isLanPairing(profile))"lan"else"cloud"}")
        onStatus(ConnectionState.CONNECTING)
        val url = profile.getString("relay").replaceFirst("https://", "wss://").trimEnd('/') + "/relay"
        val request = Request.Builder().url(url).header("Authorization", "Bearer ${profile.getString("mobileToken")}")
            .header("X-Pocket-Host", profile.getString("hostId")).header("X-Pocket-Role", "mobile")
            .apply { profile.optString("accountToken").takeIf { it.isNotBlank() }?.let { header("X-Pocket-Session",it) } }.build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { synchronized(this@PocketConnection){if(ended.get()){webSocket.cancel();return};note("socket.open");onStatus(ConnectionState.RELAY_CONNECTED);armHandshake();beginHello(webSocket)} }
            override fun onMessage(webSocket: WebSocket, text: String) {
                synchronized(this@PocketConnection){
                if (ended.get()) return
                try {
                    val frame = JSONObject(text)
                    if (frame.optString("type") == "status") {
                        waitingState=null;waitingError=""
                        if (frame.optBoolean("peerOnline")) {
                            note("peer.online")
                            // The initial hello is already in flight. A relay
                            // status must not restart its deadline or duplicate it.
                            if(welcome==null&&helloAttempts>0){onStatus(ConnectionState.CONNECTING_DESKTOP);return}
                            cancelProbe();welcome=null;supportsProbe=false
                            ready = false
                            onStatus(ConnectionState.CONNECTING_DESKTOP);armHandshake()
                            beginHello(webSocket)
                        } else { note("peer.offline");cancelHandshake();cancelHelloRetry();helloAttempts=0;cancelProbe();welcome=null;ready = false; onStatus(ConnectionState.COMPUTER_OFFLINE);failPending("电脑已离线；操作结果待确认，请恢复连接后检查") }
                        return
                    }
                    val payload = crypto.decrypt(frame)
                    if (payload.optString("channel") != channel) return
                    when (payload.optString("type")) {
                        "hello" -> {
                            note("hello.received ready=${payload.optBoolean("desktopReady")} attempts=$helloAttempts")
                            cancelHandshake();cancelHelloRetry();welcome=payload;supportsProbe=payload.optJSONObject("capabilities")?.optBoolean("connection.ping")==true
                            if(payload.optString("connectionError")=="clock-skew"){onEvent(payload);finish(ConnectionState.CLOCK_SKEW);return}
                            waitingState=null;waitingError=""
                            if(payload.optBoolean("desktopReady")){ready=true;onStatus(ConnectionState.READY)}
                            else markWaiting(payload)
                            onEvent(payload);scheduleProbe()
                        }
                        "pong" -> acceptProbe(payload)
                        "response" -> complete(payload.optString("id"),(payload.optJSONObject("result") ?: JSONObject()).put("_confirmed", true).put("_uncertain", payload.optBoolean("uncertain")), payload.optString("error").takeIf { it.isNotBlank() })
                        "event" -> {
                            val eventType = payload.optJSONObject("event")?.optString("type")
                            if (eventType == "file.upload.limit") {
                                // markReady replays this greeting when Codex recovers in place.
                                val limit = payload.getJSONObject("event")
                                welcome = welcome?.let { JSONObject(it.toString())
                                    .put("maxFileMB",limit.opt("maxFileMB"))
                                    .put("uploadRevision",limit.opt("uploadRevision")) }
                            }
                            if (eventType == "desktop.ready") { cancelHandshake();markReady();scheduleProbe() }
                            if (eventType == "desktop.disconnected") { markWaiting(payload.getJSONObject("event"),disconnected=true);scheduleProbe() }
                            if (eventType == "desktop.incompatible") finish(ConnectionState.INCOMPATIBLE)
                            onEvent(payload)
                        }
                    }
                } catch (e: Exception) { note("frame.invalid ${e.javaClass.simpleName}");finish(ConnectionState.INVALID_DATA) }
                }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { note("socket.failure ${t.javaClass.simpleName} http=${response?.code}");finish(when(response?.code){401->ConnectionState.AUTH_FAILED;403->ConnectionState.ACCESS_DENIED;else->ConnectionState.RECONNECTING}) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { note("socket.closed code=$code");finish(when(code){4000->ConnectionState.REPLACED;4001->ConnectionState.REVOKED;4003->ConnectionState.ACCESS_DENIED;else->ConnectionState.CLOSED}) }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, reason) }
        })
    }
    @Synchronized private fun armHandshake() {
        if(ended.get())return
        handshake?.cancel(false)
        handshake=timeouts.schedule({note("hello.timeout attempts=$helloAttempts");finish(ConnectionState.HANDSHAKE_TIMEOUT)},handshakeTimeoutMillis,TimeUnit.MILLISECONDS)
    }
    @Synchronized private fun cancelHandshake(){handshake?.cancel(false);handshake=null}
    @Synchronized private fun sendPayload(payload:JSONObject,target:WebSocket?=socket):Boolean = !ended.get()&&target?.send(crypto.encrypt(payload.put("channel",channel)))==true
    private fun note(event:String){try{onDiagnostic("${java.time.Instant.now()} +${(System.nanoTime()-startedAt)/1000000}ms $event")}catch(_:Exception){}}
    @Synchronized private fun cancelHelloRetry(){helloRetry?.cancel(false);helloRetry=null}
    @Synchronized private fun beginHello(target:WebSocket?=socket){
        cancelHelloRetry();helloAttempts=0;sendHello(target)
        if(ended.get())return
        val interval=(handshakeTimeoutMillis/4).coerceIn(100,3000)
        helloRetry=timeouts.scheduleWithFixedDelay({synchronized(this){if(!ended.get()&&welcome==null)sendHello()}},interval,interval,TimeUnit.MILLISECONDS)
    }
    private fun sendHello(target:WebSocket?=socket){helloAttempts++;note("hello.send attempt=$helloAttempts");if(!sendPayload(JSONObject().put("type","hello").put("sentAt",System.currentTimeMillis()),target))finish(ConnectionState.RECONNECTING)}
    @Synchronized private fun cancelProbe(){probe?.cancel(false);probe=null;probeDeadline?.cancel(false);probeDeadline=null;probeRetry?.cancel(false);probeRetry=null;probeId=null}
    @Synchronized private fun scheduleProbe(){
        if(ended.get())return
        // An outstanding end-to-end deadline must survive unrelated events.
        if(probeId!=null)return
        probe?.cancel(false);probe=null
        if(!supportsProbe&&ready)return
        probe=timeouts.schedule({
            synchronized(this){
                if(ended.get())return@synchronized
                if(supportsProbe){
                    val id=UUID.randomUUID().toString();probeId=id
                    note("ping.send")
                    probeDeadline=timeouts.schedule({note("pong.timeout");finish(ConnectionState.HEARTBEAT_TIMEOUT)},probeTimeoutMillis,TimeUnit.MILLISECONDS)
                    if(!sendPayload(JSONObject().put("type","ping").put("id",id)))finish(ConnectionState.RECONNECTING)
                    if(!ended.get()){
                        val interval=(probeTimeoutMillis/3).coerceIn(100,3000)
                        probeRetry=timeouts.scheduleWithFixedDelay({synchronized(this){if(!ended.get()&&probeId==id){note("ping.retry");if(!sendPayload(JSONObject().put("type","ping").put("id",id)))finish(ConnectionState.RECONNECTING)}}},interval,interval,TimeUnit.MILLISECONDS)
                    }
                }else{
                    // Older connectors do not announce recovery reliably.
                    welcome=null;armHandshake();beginHello()
                }
            }
        },if(supportsProbe)probeIntervalMillis else 5000,TimeUnit.MILLISECONDS)
    }
    @Synchronized private fun acceptProbe(payload:JSONObject){
        if(probeId==null||payload.optString("id")!=probeId)return
        note("pong.received ready=${payload.optBoolean("desktopReady")}")
        probeRetry?.cancel(false);probeRetry=null
        probeDeadline?.cancel(false);probeDeadline=null;probeId=null
        if(payload.optBoolean("desktopReady")){if(!ready)markReady()}
        else if(markWaiting(payload)){
            // A new installation problem can appear after an earlier failed
            // probe. Update the explanation without replaying a full greeting.
            onEvent(JSONObject().put("type","desktop.status").put("error",waitingError))
        }
        scheduleProbe()
    }
    private fun markWaiting(payload:JSONObject,disconnected:Boolean=false):Boolean{
        val error=payload.opt("error") as? String ?: ""
        val state=desktopWaitingState(payload.opt("desktopIssue") as? String ?: "",error,disconnected)
        val wasReady=ready
        ready=false
        val changed=waitingState!=state||waitingError!=error
        if(waitingState!=state){
            note("desktop.waiting state=${state.name}")
            onStatus(state)
        }
        waitingState=state;waitingError=error
        if(wasReady)failPending("电脑上的 Codex 已断开，操作结果待确认。请勿重复发送。")
        return changed
    }
    private fun markReady(){
        val changed=!ready;waitingState=null;waitingError="";ready=true;onStatus(ConnectionState.READY)
        if(changed)onEvent(JSONObject(welcome?.toString()?:"{}").put("type","hello").put("desktopReady",true).put("error","").apply{remove("desktopIssue")})
    }
    @Synchronized private fun complete(id:String,result:JSONObject?,error:String?){val request=pending.remove(id)?:return;request.timeout?.cancel(false);request.callback(result,error)}
    private fun failPending(message:String) {
        pending.keys.toList().forEach { id -> complete(id,null,message) }
    }
    @Synchronized private fun finish(state:ConnectionState) {
        if(!ended.compareAndSet(false,true))return
        note("connection.end state=${state.name}");ready=false;cancelHandshake();cancelHelloRetry();cancelProbe();socket?.cancel();timeouts.shutdownNow()
        client.dispatcher.cancelAll();client.connectionPool.evictAll()
        onStatus(state)
        failPending("连接中断；操作结果待确认，请刷新会话后检查")
    }
    @Synchronized fun request(action: String, args: JSONObject = JSONObject(), id: String = UUID.randomUUID().toString(), callback: (JSONObject?, String?) -> Unit) {
        if (!ready || ended.get()) { callback(null, "电脑尚未连接"); return }
        if(pending.containsKey(id)){callback(null,"相同操作正在等待结果");return}
        val request=Pending(callback);pending[id] = request
        val body = JSONObject().put("type", "request").put("channel", channel).put("id", id).put("action", action).put("args", args).put("sentAt", System.currentTimeMillis())
        request.timeout=timeouts.schedule({
            complete(id,null, "请求超时；请刷新查看操作结果，避免重复发送")
        }, 45, TimeUnit.SECONDS)
        if (!sendPayload(body)) complete(id,null, "发送失败")
    }
    @Synchronized fun close() {
        if(!ended.compareAndSet(false,true))return
        note("connection.pause");cancelHandshake();cancelHelloRetry();cancelProbe();socket?.cancel(); socket = null; ready = false
        failPending("连接已暂停；操作结果待确认，返回 App 后请刷新检查")
        client.dispatcher.cancelAll();client.connectionPool.evictAll();timeouts.shutdownNow()
    }

    companion object {
        fun isLanPairing(profile:JSONObject):Boolean {
            if(profile.optString("mode")!="lan")return false
            val uri=try{URI(profile.getString("relay"))}catch(_:Exception){return false}
            val parts=uri.host?.split('.')?:return false
            if(parts.size!=4||parts.any{!it.matches(Regex("0|[1-9][0-9]{0,2}"))||(it.toIntOrNull()?:256)>255})return false
            val a=parts[0].toInt();val b=parts[1].toInt()
            return uri.scheme=="https"&&uri.userInfo==null&&uri.query==null&&uri.fragment==null&&(uri.path.isNullOrBlank()||uri.path=="/")&&(a==10||(a==172&&b in 16..31)||(a==192&&b==168))
        }
        fun validatePairing(text: String): JSONObject {
            val raw = text.trim()
            val data = if (raw.startsWith("codexpocket://pair?data=")) String(Encoding.decode(raw.substringAfter("data=")), Charsets.UTF_8) else raw
            val json = JSONObject(data)
            require(json.getInt("v") == 1)
            val uri = URI(json.getString("relay"))
            require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null && uri.query==null && uri.fragment==null && (uri.path.isNullOrBlank() || uri.path == "/")) { "中继地址必须为 HTTPS" }
            require(json.getString("hostId").matches(Regex("[A-Za-z0-9_-]{16,64}")))
            require(json.getString("key").matches(Regex("[A-Za-z0-9_-]{43}")))
            require(json.getString("pairCode").matches(Regex("[A-Za-z0-9_-]{43}")))
            require(json.getString("pin").matches(Regex("[a-f0-9]{64}")))
            require(json.getLong("expiresAt") > System.currentTimeMillis()) { "配对码已过期，请在电脑上重新生成" }
            return json
        }
        fun httpClient(pin: String): OkHttpClient {
            require(pin.matches(Regex("[a-f0-9]{64}")))
            val trust = object : X509TrustManager {
                override fun getAcceptedIssuers() = arrayOf<X509Certificate>()
                override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) { throw java.security.cert.CertificateException("Not a server") }
                override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
                    if (chain.isEmpty()) throw java.security.cert.CertificateException("Missing certificate")
                    chain[0].checkValidity()
                    val actual = MessageDigest.getInstance("SHA-256").digest(chain[0].encoded)
                    if (!MessageDigest.isEqual(actual, pin.chunked(2).map { it.toInt(16).toByte() }.toByteArray())) throw java.security.cert.CertificateException("服务器证书与配对信息不一致")
                }
            }
            val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), SecureRandom()) }
            // Keep OkHttp's normal hostname verification; only this exact pinned certificate is trusted.
            return OkHttpClient.Builder().sslSocketFactory(ssl.socketFactory, trust).connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS).pingInterval(20, TimeUnit.SECONDS).build()
        }
        fun post(profile: JSONObject, path: String, body: JSONObject): JSONObject {
            val request = Request.Builder().url(profile.getString("relay").trimEnd('/') + path)
                .apply { profile.optString("accountToken").takeIf { it.isNotBlank() }?.let { header("Authorization","Bearer $it") } }
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
            httpClient(profile.getString("pin")).newCall(request).execute().use { response ->
                val result = JSONObject(response.body?.string() ?: "{}")
                if (!response.isSuccessful) throw PairingHttpException(response.code,result.optString("error", "请求失败 ${response.code}"))
                return result
            }
        }
    }
}
