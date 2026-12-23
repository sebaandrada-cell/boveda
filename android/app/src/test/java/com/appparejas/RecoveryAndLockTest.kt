package com.appparejas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryAndLockTest {
    @Test fun recoveryCode() {
        assertEquals(RecoveryStep.CREATE, RecoveryCode.next(onServer = false, pendingOpens = false))
        // La app se cerró antes de confirmar: se enseña el mismo código, no uno nuevo.
        assertEquals(RecoveryStep.SHOW_PENDING, RecoveryCode.next(onServer = true, pendingOpens = true))
        // Ya confirmado, o el código pendiente es de otra cuenta.
        assertEquals(RecoveryStep.NOTHING, RecoveryCode.next(onServer = true, pendingOpens = false))
    }

    @Test fun relock() {
        assertFalse(Relock.needed(null, 1_000_000, picking = false))
        assertFalse(Relock.needed(0, 29_999, picking = false))
        assertTrue(Relock.needed(0, 30_000, picking = false))
        assertFalse(Relock.needed(0, 299_999, picking = true))
        assertTrue(Relock.needed(0, 300_000, picking = true))
    }

    @Test fun onlyARejectionClosesTheSession() {
        assertTrue(Session.rejected(401))
        for (http in listOf(429, 500, 502, 503)) assertFalse(Session.rejected(http))
    }
}
