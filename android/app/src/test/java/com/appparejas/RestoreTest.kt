package com.appparejas

import org.junit.Assert.*
import org.junit.Test

class RestoreTest {
    private val day = 24L * 60 * 60 * 1000

    @Test fun laLlaveSeCreaAlEntrarYSeCambiaCadaMes() {
        assertTrue("aún no hay", RestoreTiming.renew(null, 0, 100 * day))
        assertFalse(RestoreTiming.renew("k", 99 * day, 100 * day))
        assertTrue(RestoreTiming.renew("k", 60 * day, 100 * day))
        assertTrue("reloj atrasado", RestoreTiming.renew("k", 101 * day, 100 * day))
    }
}
