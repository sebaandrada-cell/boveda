package com.appparejas

import org.junit.Assert.*
import org.junit.Test

class InviteKeyTest {
    // Vector de docs/E2EE-SPEC.md: secreto 00..09, id AB12CD34.
    @Test fun joinProofMatchesTheSpecVector() {
        val proof = InviteKey.joinProof(ByteArray(10) { it.toByte() }, "AB12CD34")
        assertEquals("7OKrEk9IBO0u5LQ3kWHoc9Ct8EHBvzwI+nLXzgdAhck=", proof)
        assertEquals("+FEDYakW/boCyEum45LE/0ZuExsoUUIOnwMTm0xqPO4=", InviteKey.joinHash(proof))
    }

    private val dek = ByteArray(32) { (it * 7 + 3).toByte() }
    private val otherDek = ByteArray(32) { (it * 5 + 1).toByte() }

    @Test fun normalizeUppercasesAndStripsSeparators() {
        assertEquals("AB12CD34", InviteKey.normalize(" ab12-cd34 \n"))
    }

    @Test fun normalizeFixesLookAlikes() {
        assertEquals("0011", InviteKey.normalize("OoIl"))
    }

    @Test fun legacyShortCodeHasNoSecret() {
        val p = InviteKey.parse("ab12 cd34")!!
        assertEquals("AB12CD34", p.id)
        assertNull(p.secret)
    }

    @Test fun garbageIsRejected() {
        assertNull(InviteKey.parse(""))
        assertNull(InviteKey.parse("AB12"))
        assertNull(InviteKey.parse("AB12CD34EF"))
        assertNull(InviteKey.parse("AB12CD34" + "!".repeat(16)))
    }

    @Test fun secretIsDeterministicPerDekAndId() {
        val a = InviteKey.secretFor(dek, "AB12CD34")
        assertEquals(10, a.size)
        assertArrayEquals(a, InviteKey.secretFor(dek, "AB12CD34"))
        assertFalse(a.contentEquals(InviteKey.secretFor(dek, "AB12CD35")))
        assertFalse(a.contentEquals(InviteKey.secretFor(otherDek, "AB12CD34")))
    }

    @Test fun fullCodeIs24CharsAndParsesBack() {
        val s = InviteKey.secretFor(dek, "AB12CD34")
        val code = InviteKey.fullCode("AB12CD34", s)
        assertEquals(24, code.length)
        assertTrue(code.startsWith("AB12CD34"))
        val p = InviteKey.parse(code)!!
        assertEquals("AB12CD34", p.id)
        assertArrayEquals(s, p.secret)
    }

    @Test fun parseToleratesSpacesAndLowercaseInFullCode() {
        val s = InviteKey.secretFor(dek, "AB12CD34")
        val code = InviteKey.fullCode("AB12CD34", s)
        val typed = code.lowercase().chunked(4).joinToString(" ")
        assertArrayEquals(s, InviteKey.parse(typed)!!.secret)
    }

    @Test fun wrapThenUnwrapGivesTheDek() {
        val s = InviteKey.secretFor(dek, "AB12CD34")
        val w = InviteKey.wrap(dek, s, "AB12CD34")
        assertArrayEquals(dek, InviteKey.unwrap(w, s, "AB12CD34"))
    }

    @Test fun wrongSecretOrIdOrTamperingGivesNull() {
        val s = InviteKey.secretFor(dek, "AB12CD34")
        val w = InviteKey.wrap(dek, s, "AB12CD34")
        val badSecret = s.copyOf().also { it[0] = (it[0] + 1).toByte() }
        assertNull(InviteKey.unwrap(w, badSecret, "AB12CD34"))
        assertNull(InviteKey.unwrap(w, s, "FFFFFFFF"))
        val raw = java.util.Base64.getDecoder().decode(w)
        raw[raw.size - 1] = (raw[raw.size - 1] + 1).toByte()
        assertNull(InviteKey.unwrap(java.util.Base64.getEncoder().encodeToString(raw), s, "AB12CD34"))
        assertNull(InviteKey.unwrap("not base64 !!", s, "AB12CD34"))
    }

    @Test fun twoWrapsDifferButBothOpen() {
        val s = InviteKey.secretFor(dek, "AB12CD34")
        val w1 = InviteKey.wrap(dek, s, "AB12CD34")
        val w2 = InviteKey.wrap(dek, s, "AB12CD34")
        assertNotEquals(w1, w2)
        assertArrayEquals(dek, InviteKey.unwrap(w2, s, "AB12CD34"))
    }

    @Test fun findsTheCodeInsideAnyText() {
        val code = fullFor(); val link = InviteKey.link(code)!!
        val spaced = code.chunked(4).joinToString(" ")
        for (text in listOf(code, code.lowercase(), spaced, link, "Te invito a mi grupo en Bóveda. Ábrelo desde tu Android: $link Caduca el 4 de enero.",
            "escribe este código: $spaced. Caduca pronto", "Para este caso usa esta: $spaced\nVale", "($code)")) assertEquals(text, code, InviteKey.find(text))
    }

    @Test fun findsNothingInOrdinaryTextOrPartialCodes() {
        for (text in listOf("", "hola", fullFor().dropLast(1), fullFor() + "A", "AB12CD34", "esta casa azul como otra cosa",
            "https://sebaandrada-cell.github.io/boveda-web/")) assertNull(text, InviteKey.find(text))
    }

    @Test fun linkKeepsTheCodeBehindTheHash() {
        val code = fullFor()
        assertEquals("https://sebaandrada-cell.github.io/boveda-web/i/#AB12CD34-" + code.drop(8), InviteKey.link(code))
        assertNull(InviteKey.link("AB12CD34"))   // código corto: sin clave no hay enlace
    }

    @Test fun displaySplitsLongCodeInTwoLines() {
        assertEquals("AB12 CD34", Invite.display("AB12CD34"))
        assertEquals("AB12 CD34 EFGH\nJKMN PQRS TVWX", Invite.display("AB12CD34EFGHJKMNPQRSTVWX"))
    }
    private fun fullFor(id: String = "AB12CD34") = InviteKey.fullCode(id, InviteKey.secretFor(dek, id))
    private fun blobFor(id: String = "AB12CD34") = InviteKey.wrap(dek, InviteKey.secretFor(dek, id), id)

    @Test fun joinBadFormatNeedsNoNetwork() {
        assertTrue(InviteKey.plan("AB12", 200, null) is JoinPlan.BadFormat)
        assertTrue(InviteKey.plan("", 200, null) is JoinPlan.BadFormat)
    }

    @Test fun joinUnknownCode() {
        assertTrue(InviteKey.plan(fullFor(), 404, null) is JoinPlan.UnknownCode)
    }

    @Test fun joinNetworkTrouble() {
        assertTrue(InviteKey.plan(fullFor(), 500, null) is JoinPlan.Network)
        assertTrue(InviteKey.plan(fullFor(), -1, null) is JoinPlan.Network)
    }

    @Test fun joinWithFullCodeGetsTheKey() {
        val p = InviteKey.plan(fullFor(), 200, blobFor()) as JoinPlan.WithKey
        assertEquals("AB12CD34", p.id)
        assertArrayEquals(dek, p.dek)
    }

    @Test fun joinWithWrongSecretDoesNotJoin() {
        val other = InviteKey.fullCode("AB12CD34", InviteKey.secretFor(otherDek, "AB12CD34"))
        assertTrue(InviteKey.plan(other, 200, blobFor()) is JoinPlan.WrongSecret)
    }

    @Test fun joinShortCodeIsLegacy() {
        val p = InviteKey.plan("ab12cd34", 200, blobFor()) as JoinPlan.Legacy
        assertEquals("AB12CD34", p.id)
    }

    @Test fun joinFullCodeButNoBlobFallsBackToLegacy() {
        assertTrue(InviteKey.plan(fullFor(), 200, null) is JoinPlan.Legacy)
    }
}
