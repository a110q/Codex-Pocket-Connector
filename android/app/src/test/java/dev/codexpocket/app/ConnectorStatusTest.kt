package dev.codexpocket.app

import org.junit.Assert.*
import org.junit.Test

class ConnectorStatusTest {
    @Test fun oldMissingAndMalformedVersionsAreDifferentFromKnownOlderConnectors() {
        for (value in listOf(null,"","not a version","0.9.30\nunsafe","1."+"3".repeat(100)+".0")) {
            val unknown=ConnectorRelease.from(value,88,"0.9.30")
            assertEquals("未报告版本",unknown.display)
            assertFalse(unknown.older);assertNotNull(unknown.reminder)
        }
        assertTrue(ConnectorRelease.from("0.9.29.1",89,"0.9.30").older)
        assertTrue(ConnectorRelease.from("0.9.29",null,"0.9.29.1").older)
        assertNull(ConnectorRelease.from("0.9.30.0",90,"0.9.30").reminder)
        assertNull(ConnectorRelease.from("0.9.30.10",null,"0.9.30.2").reminder)
        assertEquals("0.9.30",ConnectorRelease.from("0.9.30",-1,"0.9.30").display)
    }
}
