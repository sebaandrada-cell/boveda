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
    @Test fun apkIsDownloadedByHand() {
        assertEquals(R.string.update_available, UpdateStage.DOWNLOAD.textRes())
        assertEquals(R.string.update_download, UpdateStage.DOWNLOAD.actionRes())
    }
    @Test fun comparesVersionsByNumber() {
        assertEquals(true, AppVersion.newer("0.28.1", "0.28.0"))
        assertEquals(true, AppVersion.newer("0.100.0", "0.28.0"))
        assertEquals(true, AppVersion.newer("1.0.0", "0.28.9"))
        assertEquals(false, AppVersion.newer("0.28.0", "0.28.0"))
        assertEquals(false, AppVersion.newer("0.25.0", "0.28.0"))
        for (raro in listOf(null, "", "0.29", "v0.29.0", "0.29.x")) assertEquals(false, AppVersion.newer(raro, "0.28.0"))
    }
}
