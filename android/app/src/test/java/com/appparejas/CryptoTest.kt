package com.appparejas

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * CryptoTest — valida el cifrado de fotos contra los vectores de docs/E2EE-SPEC.md.
 * Es un test JVM puro (no usa android.util.Base64 ni el Keystore): cubre la parte
 * determinista e interoperable. Sealed-box y recuperación se validan en el backend de
 * referencia (`npm test`) y en tests instrumentados.
 */
class CryptoTest {

    private fun hex(s: String): ByteArray =
        s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    // Vector de foto del spec: descifrar debe dar "foto-demo".
    @Test fun decryptPhotoVector() {
        val dek = hex("00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff")
        val blob = hex("000000000000000000000000a6595d1c67f64219a7b1455721d62452ad9d46c1f579866cfe")
        assertEquals("foto-demo", String(Crypto.decryptPhoto(dek, blob)))
    }

    // Roundtrip: cifrar y descifrar con la misma DEK.
    @Test fun photoRoundtrip() {
        val dek = Crypto.newDEK()
        val original = "una foto íntima de prueba".toByteArray()
        val blob = Crypto.encryptPhoto(dek, original)
        assert(blob.size > 28)                     // iv(12) | tag(16) | ct
        assertArrayEquals(original, Crypto.decryptPhoto(dek, blob))
    }
}
