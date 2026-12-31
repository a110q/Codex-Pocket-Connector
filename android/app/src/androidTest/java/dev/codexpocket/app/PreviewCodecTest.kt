package dev.codexpocket.app

import android.util.Base64
import java.io.ByteArrayOutputStream
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.zip.GZIPOutputStream
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PreviewCodecTest {
    private fun chunk(bytes:ByteArray,zipped:Boolean):JSONObject {
        val wire=if(zipped)ByteArrayOutputStream().also{out->GZIPOutputStream(out).use{it.write(bytes)}}.toByteArray()else bytes
        return JSONObject().put("data",Base64.encodeToString(wire,Base64.NO_WRAP)).apply{if(zipped)put("encoding","gzip")}
    }
    @Test fun compressedAndLegacyChunksPreserveAllBytes(){
        val bytes=ByteArray(192*1024){(it%256).toByte()}
        for(zipped in listOf(true,false))assertArrayEquals(bytes,decodePreviewChunk(chunk(bytes,zipped)))
    }
    @Test fun largerChunksAreBoundedAndRequireNegotiation(){
        val bytes=ByteArray(512*1024){(it%251).toByte()}
        for(zipped in listOf(true,false)) {
            val data=chunk(bytes,zipped)
            assertArrayEquals(bytes,decodePreviewChunk(data, true))
            try { decodePreviewChunk(data);fail("Unexpected large chunk") } catch (_:IllegalStateException) {}
            try { decodePreviewChunk(chunk(bytes+1.toByte(),zipped), true);fail("Oversized chunk") } catch (_:IllegalStateException) {}
        }
    }
    @Test fun decompressionRejectsOversizedAndUnsupportedChunks(){
        for(json in listOf(chunk(ByteArray(192*1024+1),true),chunk(byteArrayOf(1),false).put("encoding","unsupported"))){
            try{decodePreviewChunk(json);fail("Invalid preview chunk accepted")}catch(_:IllegalStateException){}
        }
    }

    @Test fun proxyCombinesOnlyNegotiatedReadsAndPreservesBufferedUploadBytes() = runBlocking {
        val reply = "HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nOK".toByteArray()
        suspend fun exchange(request: String, supported: Boolean, combined: Boolean, body: String = "") {
            val calls = CopyOnWriteArrayList<String>()
            val out = ByteArrayOutputStream()
            val requestDone = CompletableDeferred<Unit>()
            val proxy = PreviewProxy { action, args ->
                calls.add(action)
                when (action) {
                    "preview.open" -> JSONObject().put("previewId", "fixture").put("httpFirstRead", supported)
                    "preview.connect" -> {
                        val response = if (args.has("initialRequest")) {
                            out.write(Base64.decode(args.getString("initialRequest"), Base64.DEFAULT))
                            chunk(reply, false).put("done", true)
                        } else JSONObject()
                        response.put("socketId", "fixture")
                    }
                    "preview.write" -> {
                        out.write(Base64.decode(args.getString("data"), Base64.DEFAULT))
                        if (out.toString("ISO-8859-1").endsWith("\r\n\r\n" + body)) requestDone.complete(Unit)
                        JSONObject()
                    }
                    "preview.read" -> {
                        withTimeout(3000) { requestDone.await() }
                        chunk(reply, false).put("done", true)
                    }
                    else -> JSONObject()
                }
            }
            try {
                val port = proxy.start("http://localhost:8000/")
                Socket("127.0.0.1", port).use { socket ->
                    socket.soTimeout = 5000
                    socket.getOutputStream().write((request + body).toByteArray())
                    assertArrayEquals(reply, socket.getInputStream().readBytes())
                }
                val text = out.toString("ISO-8859-1")
                assertTrue(text.startsWith(request.substringBefore(' ') + " /a?b=1 HTTP/1.1\r\n"))
                assertTrue(text.endsWith("\r\n\r\n" + body))
                assertFalse(text.contains("Proxy-"))
                assertEquals(1, calls.count { it == "preview.connect" })
                assertEquals(!combined, "preview.write" in calls)
                assertEquals(!combined, "preview.read" in calls)
            } finally { proxy.close() }
        }
        val headers = " http://localhost:8000/a?b=1 HTTP/1.1\r\nHost: localhost:8000\r\nProxy-Connection: keep-alive\r\n"
        exchange("GET$headers\r\n", true, true)
        exchange("GET$headers\r\n", false, false)
        exchange("GET${headers}Upgrade: websocket\r\nConnection: Upgrade\r\n\r\n", true, false)
        exchange("POST${headers}Content-Length: 4\r\n\r\n", true, false, "data")
    }
}
