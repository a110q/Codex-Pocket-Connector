package dev.codexpocket.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class LocalStateUnavailable(cause: Exception) :
    Exception("暂时无法读取本机数据，请解锁手机后重试", cause)

class SecureStore(context: Context, filename: String = "pocket-state.enc") {
    private val file = AtomicFile(File(context.filesDir, filename))
    companion object { private val lock = Any() }
    private fun directoryEntries() = checkNotNull(file.baseFile.parentFile?.list())
    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("codex-pocket-state", null) as? SecretKey)?.let { return it }
        // All stores share one key. A temporarily unavailable key must never be replaced.
        check(create && !store.containsAlias("codex-pocket-state"))
        check(directoryEntries().none { it.endsWith(".enc") || it.endsWith(".enc.bak") || it.endsWith(".enc.new") })
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("codex-pocket-state", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    fun load(): JSONObject = synchronized(lock) {
        try {
            if (!file.baseFile.exists()) {
                val entries = directoryEntries()
                val name = file.baseFile.name
                // AtomicFile restores legacy .bak files in openRead().
                if (name !in entries && "$name.bak" !in entries) {
                    check("$name.new" !in entries)
                    return@synchronized JSONObject()
                }
            }
            val secret = key(create = false)
            val bytes = file.openRead().use { it.readBytes() }
            require(bytes.size > 12)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            JSONObject(String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8))
        } catch (error: Exception) {
            throw LocalStateUnavailable(error)
        }
    }
    fun save(value: JSONObject) = synchronized(lock) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
        val data = cipher.iv + cipher.doFinal(value.toString().toByteArray(Charsets.UTF_8))
        val stream = file.startWrite()
        try { stream.write(data); file.finishWrite(stream) }
        catch (error: Exception) { file.failWrite(stream); throw error }
    }
}
