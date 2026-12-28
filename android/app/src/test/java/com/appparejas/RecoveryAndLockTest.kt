package com.appparejas

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    @Test fun recoveryTextVectors() {   // los mismos que en docs/E2EE-SPEC.md y en iOS
        val seq = ByteArray(16) { it.toByte() }
        assertEquals("000G-40R4-0M30-E209-185G-R38E-1W", RecoveryText.encode(seq))
        assertEquals("ZZZZ-ZZZZ-ZZZZ-ZZZZ-ZZZZ-ZZZZ-ZW", RecoveryText.encode(ByteArray(16) { -1 }))
        assertEquals("000G-40R4-0M30-E209\n185G-R38E-1W", RecoveryText.display(RecoveryText.encode(seq)))
        for (typed in listOf("000G-40R4-0M30-E209-185G-R38E-1W", " 000g40r40m30e209185gr38e1w\n", "OOOG 4OR4 OM3O E2O9 l85G R38E iW",
            "AAECAwQFBgcICQoLDA0ODw==", "AAECAwQFBgcICQoLDA0ODw", " AAECAwQFBgcICQoLDA0ODw== ")) assertArrayEquals(typed, seq, RecoveryText.decode(typed))
        for (bad in listOf("", "000G-40R4", "000G-40R4-0M30-E209-185G-R38E-1X", "000G-40R4-0M30-E209-185G-R38E-1U", "AAECAwQFBgcICQoLDA0O"))
            assertNull(bad, RecoveryText.decode(bad))
    }

    @Test fun recoverySnooze() {
        assertFalse(RecoverySnooze.active(0, 1_000))
        assertTrue(RecoverySnooze.active(1_000 + RecoverySnooze.MS, 1_000))
        assertFalse(RecoverySnooze.active(1_000, 1_000))
        assertFalse(RecoverySnooze.active(1_000 + RecoverySnooze.MS, 0))   // reloj atrasado: se vuelve a enseñar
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
