package com.appparejas

import org.junit.Assert.*
import org.junit.Test

class StatusTest {
    @Test fun nothingToShow() {
        assertEquals(StatusKind.NONE, Status.pick(screenshot = false, deleting = 0, notice = null, needsName = false))
    }

    @Test fun deletionCountdownWinsBecauseItHasAnUndo() {
        assertEquals(StatusKind.DELETING, Status.pick(screenshot = true, deleting = 2, notice = "x", needsName = true))
    }

    @Test fun screenshotBeforeNoticeAndNameHint() {
        assertEquals(StatusKind.SCREENSHOT, Status.pick(screenshot = true, deleting = 0, notice = "x", needsName = true))
    }

    @Test fun noticeBeforeNameHint() {
        assertEquals(StatusKind.NOTICE, Status.pick(screenshot = false, deleting = 0, notice = "Photos deleted", needsName = true))
    }

    @Test fun nameHintLast() {
        assertEquals(StatusKind.NAME_HINT, Status.pick(screenshot = false, deleting = 0, notice = null, needsName = true))
    }

    @Test fun inviteSheetShowsForCodeOrError() {
        assertFalse(Invite.sheetVisible(null, null))
        assertTrue(Invite.sheetVisible("AB12CD34", null))
        assertTrue(Invite.sheetVisible(null, "The group is full, so there is no code to share."))
    }

    @Test fun codeIsGroupedInFours() {
        assertEquals("AB12 CD34", Invite.grouped("AB12CD34"))
        assertEquals("AB12", Invite.grouped("AB12"))
    }
}
