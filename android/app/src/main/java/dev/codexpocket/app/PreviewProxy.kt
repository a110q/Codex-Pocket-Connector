package dev.codexpocket.app

import android.util.Base64
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

private const val LEGACY_CHUNK = 192 * 1024
private const val LARGE_CHUNK = 512 * 1024

internal fun decodePreviewChunk(result: JSONObject, large: Boolean = false): ByteArray {
    val limit = if (large) LARGE_CHUNK else LEGACY_CHUNK
    val encoded = result.getString("data")
    check(encoded.length <= (limit + 2) / 3 * 4) { "网页数据过大" }
    val data = Base64.decode(encoded, Base64.DEFAULT)
    check(data.size <= limit) { "网页数据过大" }
    if (result.optString("encoding").isBlank()) return data
    check(result.optString("encoding") == "gzip") { "不支持的网页传输编码" }
    return GZIPInputStream(data.inputStream()).use { input ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            check(out.size() + n <= limit) { "网页数据解压后过大" }
            out.write(buffer, 0, n)
        }
        out.toByteArray()
    }
}

/** Loopback HTTP proxy used only by the preview WebView. Website TCP streams
 * pass through the existing authenticated, encrypted phone/desktop channel. */
class PreviewProxy(private val rpc: suspend (String, JSONObject) -> JSONObject) {
    val receivedBytes = AtomicLong(0)
    val failure = AtomicReference<String?>(null)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val clients = ConcurrentHashMap.newKeySet<Socket>()
    private var server: ServerSocket? = null
    private var previewId: String? = null
    private var httpFirstRead = false
    suspend fun start(url: String): Int {
        val session = rpc("preview.open", JSONObject().put("url", url))
        previewId = session.getString("previewId")
        httpFirstRead = session.optBoolean("httpFirstRead")
        val listener = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")); server = listener
        scope.launch {
            while (isActive && !listener.isClosed) {
                val socket = try { listener.accept() } catch (_: Exception) { break }
                if (clients.size >= 16) { socket.close(); continue }
                clients.add(socket)
                launch { handle(socket) }
            }
        }
        return listener.localPort
    }
    private fun args() = JSONObject().put("previewId", previewId)
    private suspend fun handle(client: Socket) = coroutineScope {
        var socketId: String? = null
        var established = false
        var forwarding = false
        try {
            client.soTimeout = 120_000
            val input = client.getInputStream().buffered(); val output = client.getOutputStream()
            val bytes = ByteArrayOutputStream()
            var tail = 0
            while (bytes.size() < 65536) {
                val b = input.read(); check(b >= 0) { "浏览器连接已结束" }; bytes.write(b)
                tail = (tail shl 8) or b
                if (tail == 0x0d0a0d0a) break
            }
            check(bytes.size() < 65536) { "网页请求头过大" }
            val header = bytes.toString(Charsets.ISO_8859_1.name()); val lines = header.split("\r\n")
            val first = lines.first().split(' '); check(first.size == 3)
            val connect = first[0] == "CONNECT"
            val uri = URI(if (connect) "https://${first[1]}" else first[1])
            check(uri.scheme in listOf("http", "https") && uri.host != null && uri.userInfo == null)
            forwarding = true
            val destination = args().put("host", uri.host.removePrefix("[").removeSuffix("]"))
                .put("port", if (uri.port > 0) uri.port else if (uri.scheme == "https") 443 else 80)
            val upgrade = lines.any { it.startsWith("Upgrade:", true) }
            val request = if (connect) null else {
                val path = uri.rawPath.orEmpty().ifBlank { "/" } + (uri.rawQuery?.let { "?$it" } ?: "")
                val headers = lines.drop(1).filter { it.isNotEmpty() && !it.startsWith("Proxy-", true) && (upgrade || !it.startsWith("Connection:", true)) }
                val rewritten = "${first[0]} $path ${first[2]}\r\n" + headers.joinToString("\r\n") + (if (!upgrade) "\r\nConnection: close" else "") + "\r\n\r\n"
                rewritten.toByteArray(Charsets.ISO_8859_1)
            }
            val combined = httpFirstRead && uri.scheme == "http" && first[0] in listOf("GET", "HEAD") &&
                !upgrade && request != null && request.size < 65536 &&
                lines.none { it.startsWith("Content-Length:", true) || it.startsWith("Transfer-Encoding:", true) || it.startsWith("Expect:", true) }
            if (combined) {
                destination.put("initialRequest", Base64.encodeToString(requireNotNull(request), Base64.NO_WRAP))
                    .put("encoding", "gzip").put("maxBytes", LARGE_CHUNK)
            }
            val target = rpc("preview.connect", destination)
            val id = target.getString("socketId")
            socketId = id
            suspend fun write(data: ByteArray) { rpc("preview.write", args().put("socketId", id).put("data", Base64.encodeToString(data, Base64.NO_WRAP))) }
            if (connect) {
                output.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray())
                output.flush()
            } else if (!combined) write(requireNotNull(request))
            established = true
            val writer = launch(Dispatchers.IO) {
                try {
                    val buffer = ByteArray(96 * 1024)
                    while (isActive) { val n = input.read(buffer); if (n < 0) break; write(buffer.copyOf(n)) }
                } catch (_: Exception) { }
            }
            try {
                var firstChunk = if (combined) target else null
                while (isActive) {
                    val result = firstChunk ?: rpc("preview.read", args().put("socketId", id).put("encoding", "gzip").apply {
                        if (combined) put("maxBytes", LARGE_CHUNK)
                    })
                    firstChunk = null
                    val data = decodePreviewChunk(result, combined)
                    if (data.isNotEmpty()) { output.write(data); output.flush(); receivedBytes.addAndGet(data.size.toLong()) }
                    if (result.optBoolean("done")) { socketId = null; break }
                }
            } finally { client.close(); writer.cancel() }
        } catch (e: Exception) {
            if(forwarding && e !is CancellationException) failure.set(e.message ?: "网页转发失败")
            if (!established) runCatching { client.getOutputStream().write("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()) }
        } finally {
            socketId?.let { runCatching { rpc("preview.disconnect", args().put("socketId", it)) } }
            clients.remove(client); runCatching { client.close() }
        }
    }
    fun close() {
        runCatching { server?.close() }; clients.forEach { runCatching { it.close() } }; clients.clear()
        previewId?.let { id -> scope.launch(NonCancellable) { runCatching { rpc("preview.close", JSONObject().put("previewId", id)) } } }
        scope.cancel()
    }
}
