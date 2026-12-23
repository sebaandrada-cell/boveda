package com.appparejas

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class KeyRotationTest {
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    // Mismo formato que Crypto.unwrapPrevKey (iv|tag|ct), con java.util.Base64 para correr en JVM.
    private fun unwrap(dek: ByteArray, b64: String): ByteArray {
        val buf = Base64.getDecoder().decode(b64)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(dek, "AES"), GCMParameterSpec(128, buf.copyOfRange(0, 12)))
        return c.doFinal(buf.copyOfRange(28, buf.size) + buf.copyOfRange(12, 28))
    }

    // Vector de docs/E2EE-SPEC.md (generado con backend/reference/clientcrypto.mjs, IV de ceros).
    private val dek1 = hex("00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff")
    private val dek0 = hex("ffeeddccbbaa99887766554433221100ffeeddccbbaa99887766554433221100")
    private val link1 = "AAAAAAAAAAAAAAAAhQMHwLJqsZ49NxOD2yiIbjQc72Jjt3qJ5jDcei/a4qnt3TEJPOC9UUfFEu+h2qLJ"

    @Test fun walksBackOneVersionWithTheSpecVector() {
        val k = KeyRotation.walk(0, 1, dek1, mapOf(1 to link1), ::unwrap)
        assertArrayEquals(dek0, k)
    }

    @Test fun currentVersionNeedsNoChain() {
        assertArrayEquals(dek1, KeyRotation.walk(1, 1, dek1, emptyMap(), ::unwrap))
    }

    @Test fun missingLinkOrFutureVersionGivesNull() {
        assertNull(KeyRotation.walk(0, 2, dek1, mapOf(1 to link1), ::unwrap))   // falta el eslabón 2
        assertNull(KeyRotation.walk(3, 1, dek1, emptyMap(), ::unwrap))
    }

    @Test fun wrongKeyFailsInsteadOfGivingGarbage() {
        assertThrows(Exception::class.java) { KeyRotation.walk(0, 1, dek0, mapOf(1 to link1), ::unwrap) }
    }

    private fun m(id: String, hasKey: Boolean, pub: String? = "pk-$id") = Api.MemberKey(id, pub, hasKey)

    @Test fun rotatesForExactlyThoseWhoHadTheKey() {
        val r = KeyRotation.recipients("me", listOf(m("me", true), m("ana", true), m("nuevo", false)))
        assertEquals(listOf("me", "ana"), r!!.map { it.userId })
    }

    @Test fun cannotRotateWithoutTheKeyOrAPublicKey() {
        assertNull(KeyRotation.recipients("me", listOf(m("me", false), m("ana", true))))
        assertNull(KeyRotation.recipients("me", listOf(m("me", true), m("ana", true, pub = null))))
        assertNull(KeyRotation.recipients(null, listOf(m("me", true))))
    }

    @Test fun parsesEventsAndItemKeyVersion() {
        val o = JSONObject("""{"items":[{"id":"i","status":"shared","uploader":"a","mime":"image/jpeg",
            "confirmedByMe":true,"confirmations":2,"deleteAt":null,"deletedBy":null,"keyVersion":3}],
            "events":[{"kind":"removed","by":"a","userId":"b","name":"Beto","at":1000}]}""")
        assertEquals(3, VaultParser.items(o).single().keyVersion)
        val e = VaultParser.events(o).single()
        assertEquals("removed", e.kind); assertEquals("Beto", e.name)
        assertEquals(0, VaultParser.items(JSONObject("""{"items":[{"id":"i","status":"shared","uploader":"a",
            "mime":"image/jpeg","confirmedByMe":true,"confirmations":2,"deleteAt":null,"deletedBy":null}]}""")).single().keyVersion)
    }

    @Test fun showsOnlyTheLatestEventOfTheLastDay() {
        val day = 24L * 60 * 60 * 1000
        val old = Api.Event("left", "x", "x", "X", 0.0)
        val recent = Api.Event("removed", "a", "b", "B", (2 * day).toDouble())
        assertEquals(recent, GroupEvents.latest(listOf(old, recent), 2 * day + 1000))
        assertNull(GroupEvents.latest(listOf(old), 2 * day))
        assertNull(GroupEvents.latest(emptyList(), 0))
    }

    @Test fun showsWhoJoinedToEveryoneElse() {
        val o = JSONObject("""{"events":[],"joins":[{"kind":"joined","by":"b","userId":"b","name":null,"at":1000}]}""")
        val joins = VaultParser.events(o, "joins")
        assertEquals("b", GroupEvents.latest(joins, 2000, "a")?.userId)
        assertNull(GroupEvents.latest(joins, 2000, "b"))
        assertEquals(emptyList<Api.Event>(), VaultParser.events(JSONObject("{}"), "joins"))
    }

    @Test fun explainsWhyAPhotoWasNotUploaded() {
        assertEquals(UploadResult.OK, Upload.result(200, ""))
        assertEquals(UploadResult.KEY_CHANGED, Upload.result(409, """{"error":"stale_key"}"""))
        assertEquals(UploadResult.GROUP_FULL, Upload.result(409, """{"error":"vault_items_limit"}"""))
        assertEquals(UploadResult.TOO_BIG, Upload.result(413, ""))
        assertEquals(UploadResult.TOO_MANY, Upload.result(429, ""))
        assertEquals(UploadResult.FAILED, Upload.result(500, ""))
    }
}
