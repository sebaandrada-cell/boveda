package com.appparejas

import org.junit.Assert.*
import org.junit.Test

class InviteTest {
    @Test fun okHasNoError() { assertNull(Invite.error(200)) }

    @Test fun fullGroup() { assertEquals(InviteError.FULL, Invite.error(409)) }

    @Test fun expiredSession() { assertEquals(InviteError.SESSION, Invite.error(401)) }

    @Test fun missingGroup() { assertEquals(InviteError.NOT_FOUND, Invite.error(404)) }

    @Test fun networkFailureAndServerErrors() {
        assertEquals(InviteError.NETWORK, Invite.error(-1))
        assertEquals(InviteError.NETWORK, Invite.error(500))
    }
}
