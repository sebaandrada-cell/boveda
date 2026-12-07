package com.appparejas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdatePromptTest {
    @Test fun nothingWhenUpToDate() {
        assertNull(UpdateStage.NONE.textRes())
        assertNull(UpdateStage.NONE.actionRes())
    }
    @Test fun offersUpdateWhenAvailable() {
        assertEquals(R.string.update_available, UpdateStage.AVAILABLE.textRes())
        assertEquals(R.string.update_action, UpdateStage.AVAILABLE.actionRes())
    }
    @Test fun downloadingHasNoAction() {
        assertEquals(R.string.update_downloading, UpdateStage.DOWNLOADING.textRes())
        assertNull(UpdateStage.DOWNLOADING.actionRes())
    }
    @Test fun readyAsksToRestart() {
        assertEquals(R.string.update_ready, UpdateStage.READY.textRes())
        assertEquals(R.string.update_restart, UpdateStage.READY.actionRes())
    }
}
