package dev.codexpocket.app

// This is the running peer's encrypted hello, not the latest release on the server.
// Both 0.9.29 and 0.9.29.1 omit these fields. Never assign a version by guessing.
internal data class ConnectorRelease private constructor(val version:String?, val build:Int?, val older:Boolean) {
    val display get() = version?.let { it + (build?.let { n -> "（$n）" } ?: "") } ?: "未报告版本"
    val reminder get() = when {
        version == null -> "电脑未报告版本，请检查连接器更新"
        older -> "电脑连接器 $version 低于手机版本，建议更新"
        else -> null
    }
    companion object {
        fun from(version:String?, build:Int?, phoneVersion:String):ConnectorRelease {
            val comparison = try { version?.let { UpdateVersion.compare(it,phoneVersion) } }
                catch (_:IllegalArgumentException) { null }
            if(comparison == null) return ConnectorRelease(null,null,false)
            return ConnectorRelease(version,build?.takeIf { it > 0 },comparison < 0)
        }
    }
}

internal enum class ChatSendAccess(val label:String) {
    DIRECT("本对话可发送"),
    VERIFY("发送时由电脑确认，可能排队"),
    REFUSED("上次未发送，请先核对电脑上的原对话"),
    READ_ONLY("本对话暂不可发送，可保留草稿")
}
