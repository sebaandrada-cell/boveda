package com.appparejas

import org.junit.Assert.*
import org.junit.Test

class KeyShareTest {
    private fun c(id: String, hasKey: Boolean, pub: Boolean = true) = KeyCandidate(id, hasKey, pub)

    @Test fun sharesWithMembersMissingKey() {
        val r = KeyShare.recipients("me", listOf(c("me", true), c("ana", false), c("beto", true)))
        assertEquals(listOf("ana"), r)
    }

    @Test fun neverSharesWithMyself() {
        assertTrue(KeyShare.recipients("me", listOf(c("me", false))).isEmpty())
    }

    @Test fun skipsMembersWithoutPublicKey() {
        assertTrue(KeyShare.recipients("me", listOf(c("ana", false, pub = false))).isEmpty())
    }

    @Test fun nameOfMemberOrPosition() {
        val ms = listOf(Api.Member("me", "Seba"), Api.Member("ana", null))
        assertEquals("Seba", Names.of(ms, "me"))
        assertEquals("Member 2", Names.of(ms, "ana"))
        assertEquals("Member 3", Names.of(ms, "nuevo"))   // todavía no sale en la lista de nombres
    }
}
