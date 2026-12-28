package dev.codexpocket.app

import org.junit.Assert.assertEquals
import org.junit.Test

class UploadLimitTest {
    @Test fun legacyComputerHonorsReductionButDoesNotPromiseLargerFiles() {
        assertEquals(50, effectiveFileLimit(null, null, null, null))
        assertEquals(50, effectiveFileLimit(null, null, 100, 2))
        assertEquals(3, effectiveFileLimit(null, null, 3, 3))
        assertEquals(201, effectiveFileLimit(201, null, null, null))
        assertEquals(50, effectiveFileLimit(0, null, null, null))
        assertEquals(50, effectiveFileLimit(50, null, 100, 1))
    }

    @Test fun onlineChangesWinOverStaleReadsButOnlyComputerCanRaiseTheLimit() {
        assertEquals(100, effectiveFileLimit(100, 1, 50, 0))
        assertEquals(1, effectiveFileLimit(1, 2, 100, 1))
        assertEquals(1, effectiveFileLimit(1, 2, 200, 3))
        assertEquals(5, effectiveFileLimit(100, 4, 5, 5))
        assertEquals(200, effectiveFileLimit(200, 6, 200, 6))
        assertEquals(209715200L, uploadBytes(200))
        assertEquals(512, effectiveFileLimit(512, 8, 50, 7))
        assertEquals(2048, effectiveFileLimit(4096, 7, 2048, 8))
        assertEquals(4294967296L, uploadBytes(4096))
        assertEquals(2251799812636672L, uploadBytes(Int.MAX_VALUE))
    }
}
