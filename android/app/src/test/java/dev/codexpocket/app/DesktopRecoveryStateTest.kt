package dev.codexpocket.app

import org.junit.Assert.*
import org.junit.Test

class DesktopRecoveryStateTest {
    private val changing="Codex 安装位置已变化，正在重新连接。请勿重复发送。"
    private val missing="未找到更新后的 Codex，请在电脑连接器中检查安装位置。"

    @Test fun followsTheConnectorReasonWithoutStartingANewRelayConnection(){
        for(disconnected in listOf(false,true)){
            val locating=desktopWaitingState("installation-changed",missing,disconnected)
            val unavailable=desktopWaitingState("installation-missing","",disconnected)
            assertEquals(ConnectionState.DESKTOP_RELOCATING,locating)
            assertEquals(ConnectionState.DESKTOP_MISSING,unavailable)
            for(state in listOf(locating,unavailable)){
                assertTrue(state.waitingForCodex)
                assertFalse(state.ready)
                assertFalse(state.retry)
                val guide=connectionRecoveryGuide(state,false)
                assertEquals(ConnectionRecoveryAction.DESKTOP,guide.action)
                assertTrue(guide.title.contains("电脑在线"))
                assertTrue(guide.explanation.contains("草稿"))
            }
            assertTrue(connectionRecoveryGuide(locating,true).explanation.contains("请勿重复发送"))
            assertTrue(connectionRecoveryGuide(unavailable,true).explanation.contains("保存并重新连接"))
        }
    }
    @Test fun unclassifiedDisconnectIsNotAnInstallationFailure(){
        assertEquals(ConnectionState.DESKTOP_RELOCATING,desktopWaitingState("",changing))
        assertEquals(ConnectionState.DESKTOP_MISSING,desktopWaitingState("","Codex: $missing"))
        assertEquals(ConnectionState.DESKTOP_DISCONNECTED,desktopWaitingState("","连接中断",true))
        assertEquals(ConnectionState.DESKTOP_UNAVAILABLE,desktopWaitingState("",""))
        assertEquals(ConnectionState.DESKTOP_UNAVAILABLE,desktopWaitingState("unknown",changing))
        assertFalse(ConnectionState.COMPUTER_OFFLINE.waitingForCodex)
        assertFalse(ConnectionState.READY.waitingForCodex)
    }
}
