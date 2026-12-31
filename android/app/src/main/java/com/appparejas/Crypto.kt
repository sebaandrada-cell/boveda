package com.appparejas

import android.util.Base64
import org.bouncycastle.math.ec.rfc7748.X25519
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Crypto.kt — Cripto de cliente E2EE. Implementa EXACTAMENTE docs/E2EE-SPEC.md, interoperable
 * con el servidor de referencia (Node) y con iOS (CryptoKit).
 *   - X25519 (BouncyCastle, low-level rfc7748) para el acuerdo de claves.
 *   - HKDF-SHA256 (implementado con HMAC) para derivar la clave del sello.
 *   - AES-256-GCM (javax.crypto) para sellar la DEK y cifrar fotos.
 *
 * Formatos:
 *   sealed-box:  E(32) | iv(12) | tag(16) | ct
 *   foto:        iv(12) | tag(16) | ct
 */
object Crypto {
    private val rng = SecureRandom()
    private val INFO = "AppParejas-seal-v1".toByteArray()

    // --- Par de claves del usuario (privada persistida cifrada en TokenStore) ---
    fun ensureKeypair(store: TokenStore): ByteArray {           // devuelve la clave pública (32 bytes)
        store.x25519Priv?.let { privB64 ->
            val priv = Base64.decode(privB64, Base64.NO_WRAP)
            return publicFromPrivate(priv)
        }
        val priv = ByteArray(32).also { rng.nextBytes(it) }
        store.x25519Priv = Base64.encodeToString(priv, Base64.NO_WRAP)
        return publicFromPrivate(priv)
    }

    fun myPublicKeyB64(store: TokenStore): String =
        Base64.encodeToString(ensureKeypair(store), Base64.NO_WRAP)

    private fun privBytes(store: TokenStore): ByteArray =
        Base64.decode(store.x25519Priv!!, Base64.NO_WRAP)

    private fun publicFromPrivate(priv: ByteArray): ByteArray {
        val pub = ByteArray(32); X25519.scalarMultBase(priv, 0, pub, 0); return pub
    }

    fun newDEK(): ByteArray = ByteArray(32).also { rng.nextBytes(it) }

    // --- Sealed-box ---
    fun seal(dek: ByteArray, recipientPubB64: String): String {
        val r = Base64.decode(recipientPubB64, Base64.NO_WRAP)
        require(r.size == 32) { "clave pública mal formada" }
        val ephPriv = ByteArray(32).also { rng.nextBytes(it) }
        val e = publicFromPrivate(ephPriv)
        val shared = ByteArray(32); X25519.scalarMult(ephPriv, 0, r, 0, shared, 0)
        // Una clave pública de orden bajo da un secreto todo ceros, que cualquiera puede calcular.
        require(shared.any { it != 0.toByte() }) { "clave pública no válida" }
        val k = hkdf(shared, e + r, INFO, 32)
        val iv = ByteArray(12)                                  // ceros: K única por sello
        val ctTag = aesGcmEncrypt(k, iv, dek)                   // ct || tag
        val ct = ctTag.copyOfRange(0, ctTag.size - 16)
        val tag = ctTag.copyOfRange(ctTag.size - 16, ctTag.size)
        return Base64.encodeToString(e + iv + tag + ct, Base64.NO_WRAP)
    }

    fun open(sealedB64: String, store: TokenStore): ByteArray {
        val buf = Base64.decode(sealedB64, Base64.NO_WRAP)
        val e = buf.copyOfRange(0, 32)
        val tag = buf.copyOfRange(44, 60)
        val ct = buf.copyOfRange(60, buf.size)
        val priv = privBytes(store)
        val myPub = publicFromPrivate(priv)
        val shared = ByteArray(32); X25519.scalarMult(priv, 0, e, 0, shared, 0)
        val k = hkdf(shared, e + myPub, INFO, 32)
        return aesGcmDecrypt(k, ByteArray(12), ct + tag)
    }

    // --- Foto ---
    fun encryptPhoto(dek: ByteArray, data: ByteArray): ByteArray {
        val iv = ByteArray(12).also { rng.nextBytes(it) }
        val ctTag = aesGcmEncrypt(dek, iv, data)
        val ct = ctTag.copyOfRange(0, ctTag.size - 16)
        val tag = ctTag.copyOfRange(ctTag.size - 16, ctTag.size)
        return iv + tag + ct
    }

    fun decryptPhoto(dek: ByteArray, blob: ByteArray): ByteArray {
        val iv = blob.copyOfRange(0, 12)
        val tag = blob.copyOfRange(12, 28)
        val ct = blob.copyOfRange(28, blob.size)
        return aesGcmDecrypt(dek, iv, ct + tag)
    }

    // --- Cadena de claves: la DEK anterior cifrada con la nueva (mismo formato que una foto) ---
    fun wrapPrevKey(newDek: ByteArray, prevDek: ByteArray): String =
        Base64.encodeToString(encryptPhoto(newDek, prevDek), Base64.NO_WRAP)
    fun unwrapPrevKey(dek: ByteArray, wrappedPrevB64: String): ByteArray =
        decryptPhoto(dek, Base64.decode(wrappedPrevB64, Base64.NO_WRAP))

    // --- Recuperación (clave privada envuelta con la frase) ---
    private val RECOVERY_SALT = "AppParejas-recovery-v1".toByteArray()

    /** 16 bytes; se enseñan en base32 de Crockford (ver [RecoveryText] y E2EE-SPEC.md). */
    fun newRecoverySecret(): ByteArray = ByteArray(16).also { rng.nextBytes(it) }

    private fun recoveryKey(secret: ByteArray) = hkdf(secret, RECOVERY_SALT, ByteArray(0), 32)

    /** Envuelve la clave privada actual con el secreto → Base64 (iv|tag|ct). */
    fun wrapPrivateKey(store: TokenStore, secret: ByteArray): String {
        val priv = privBytes(store)
        val iv = ByteArray(12).also { rng.nextBytes(it) }
        val ctTag = aesGcmEncrypt(recoveryKey(secret), iv, priv)
        val ct = ctTag.copyOfRange(0, ctTag.size - 16)
        val tag = ctTag.copyOfRange(ctTag.size - 16, ctTag.size)
        return Base64.encodeToString(iv + tag + ct, Base64.NO_WRAP)
    }

    /** Restaura la clave privada desde su versión envuelta + secreto y la guarda en el store. */
    fun restorePrivateKey(store: TokenStore, wrappedB64: String, secret: ByteArray) {
        store.x25519Priv = Base64.encodeToString(unwrapPrivateKey(wrappedB64, secret), Base64.NO_WRAP)
    }

    /** true si [secret] abre la copia de recuperación [wrappedB64]. */
    fun opensRecovery(wrappedB64: String, secret: ByteArray): Boolean =
        runCatching { unwrapPrivateKey(wrappedB64, secret) }.isSuccess

    private fun unwrapPrivateKey(wrappedB64: String, secret: ByteArray): ByteArray {
        val buf = Base64.decode(wrappedB64, Base64.NO_WRAP)
        val iv = buf.copyOfRange(0, 12)
        val tag = buf.copyOfRange(12, 28)
        val ct = buf.copyOfRange(28, buf.size)
        val priv = aesGcmDecrypt(recoveryKey(secret), iv, ct + tag)   // lanza si la frase es incorrecta
        require(priv.size == 32) { "clave privada inválida" }
        return priv
    }

    // --- Primitivas ---
    private fun aesGcmEncrypt(key: ByteArray, iv: ByteArray, plaintext: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        return c.doFinal(plaintext)                             // ct || tag
    }
    private fun aesGcmDecrypt(key: ByteArray, iv: ByteArray, ctTag: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        return c.doFinal(ctTag)
    }
    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256")); return mac.doFinal(data)
    }
    /** HKDF-SHA256. Para len<=32 alcanza un bloque de expansión. */
    private fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, len: Int): ByteArray {
        val prk = hmacSha256(salt, ikm)                        // extract
        val t = hmacSha256(prk, info + byteArrayOf(1))         // expand T(1)
        return t.copyOfRange(0, len)
    }
}
