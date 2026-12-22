package dev.codexpocket.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class ConnectionLogTest {
    private val log = ConnectionLog(File("unused.log"))

    @Test fun sendRefusalsOnlyIncludeKnownDiagnosticLabels() {
        val code = "DESKTOP_OWNER_UNAVAILABLE"
        assertEquals("chat.send.rejected reason=queue-unsupported platform=win32",
            log.rejectedSend(code, "queue-unsupported", "win32"))
        assertEquals("chat.send.rejected reason=thread-changed platform=darwin",
            log.rejectedSend(code, "thread-changed", "darwin"))
        assertEquals("chat.send.rejected reason=owner-unavailable",
            log.rejectedSend(code, "thread-changed\n用户消息", "win32 /private/path"))
        assertEquals("chat.send.rejected", log.rejectedSend("未知错误", "queue-unavailable", "win32"))
    }
}
