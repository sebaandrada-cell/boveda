package com.appparejas

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Invitación que lleva la clave del grupo.
 *
 * Código completo = id (8, lo ve el servidor) + secreto (16 caracteres Crockford = 80 bits, NUNCA sale del móvil).
 * El que invita envuelve la clave del grupo con el secreto y sube el resultado; quien se une lo abre con el
 * secreto del código y ya tiene la clave sin que nadie más abra la app. El servidor solo ve el id y un blob cifrado.
 *
 * El secreto se deriva de la clave del grupo (HMAC), así que cualquier miembro reproduce el mismo código.
 * Sin dependencias de Android para poder probarlo en JVM.
 */
object InviteKey {
    const val ID_LEN = 8
    private const val SECRET_BYTES = 10                       // 80 bits -> 16 caracteres base32
    private const val SECRET_CHARS = 16
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"   // Crockford: sin I, L, O, U
    private const val PAGE = "https://sebaandrada-cell.github.io/boveda-web/i/#"
    private val rng = SecureRandom()

    class Parsed(val id: String, val secret: ByteArray?)

    /** Mayúsculas, sin espacios ni guiones, y los parecidos de Crockford (O→0, I/L→1). */
    fun normalize(raw: String): String = raw.uppercase()
        .filter { !it.isWhitespace() && it != '-' }
        .map { when (it) { 'O' -> '0'; 'I', 'L' -> '1'; else -> it } }
        .joinToString("")

    // Seis grupos de cuatro, juntos o separados por un espacio o un guion. El «lookahead» deja que las coincidencias
    // se solapen: unas palabras de cuatro letras justo delante no tapan el código.
    private val FULL = Regex("(?<![0-9A-Za-z])(?=((?:[0-9A-Za-z]{4}[\\s-]?){5}[0-9A-Za-z]{4})(?![0-9A-Za-z]))")

    /** El código completo que haya dentro de un texto: el mensaje entero, el enlace o el código suelto. */
    fun find(raw: String): String? = FULL.findAll(raw).map { normalize(it.groupValues[1]) }
        .firstOrNull { c -> c.take(ID_LEN).all { it in '0'..'9' || it in 'A'..'F' } && parse(c)?.secret != null }

    /**
     * Enlace de invitación, o null si el código es corto (no lleva clave). El código va detrás de #, así que el
     * navegador no lo envía: ni GitHub, que aloja la página, ni el servidor de Bóveda lo reciben.
     */
    fun link(code: String): String? {
        if (parse(code)?.secret == null) return null
        val c = normalize(code)
        return PAGE + c.take(ID_LEN) + "-" + c.drop(ID_LEN)
    }

    /** 8 caracteres = código corto de siempre (sin clave). 24 = id + secreto. Otra cosa = inválido. */
    fun parse(raw: String): Parsed? {
        val n = normalize(raw)
        if (n.any { it !in ALPHABET }) return null
        return when (n.length) {
            ID_LEN -> Parsed(n, null)
            ID_LEN + SECRET_CHARS -> {
                val secret = decode(n.substring(ID_LEN), SECRET_BYTES) ?: return null
                Parsed(n.substring(0, ID_LEN), secret)
            }
            else -> null
        }
    }

    /**
     * Qué hacer al unirse, dado lo que escribió la persona y lo que contestó el servidor al preguntar por el
     * código (http = -1 sin red; blob = clave envuelta de la invitación, null si el código es viejo).
     */
    fun plan(raw: String, http: Int, blob: String?): JoinPlan {
        val p = parse(raw) ?: return JoinPlan.BadFormat
        if (http == 404) return JoinPlan.UnknownCode
        if (http !in 200..299) return JoinPlan.Network
        val secret = p.secret
        if (secret == null || blob == null) return JoinPlan.Legacy(p.id)
        val dek = unwrap(blob, secret, p.id) ?: return JoinPlan.WrongSecret
        return JoinPlan.WithKey(p.id, dek)
    }

    fun secretFor(dek: ByteArray, id: String): ByteArray =
        hmac(dek, "AppParejas-invite-secret-v1|$id".toByteArray()).copyOfRange(0, SECRET_BYTES)

    fun fullCode(id: String, secret: ByteArray): String = id + encode(secret)

    /** iv(12) | ct | tag(16), en Base64. El id entra en la clave: un blob no sirve con otro código. */
    fun wrap(dek: ByteArray, secret: ByteArray, id: String): String {
        val iv = ByteArray(12).also { rng.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(wrapKey(secret, id), "AES"), GCMParameterSpec(128, iv))
        return Base64.getEncoder().encodeToString(iv + c.doFinal(dek))
    }

    /** La clave del grupo, o null si el secreto/id no corresponden o el blob está dañado. */
    fun unwrap(wrappedB64: String, secret: ByteArray, id: String): ByteArray? = try {
        val buf = Base64.getDecoder().decode(wrappedB64)
        if (buf.size < 12 + 16) null else {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(wrapKey(secret, id), "AES"), GCMParameterSpec(128, buf.copyOfRange(0, 12)))
            c.doFinal(buf, 12, buf.size - 12).takeIf { it.size == 32 }
        }
    } catch (e: Exception) { null }

    /**
     * Prueba de que se tiene el código completo, en Base64. Quien invita sube su SHA-256 ([joinHash]) y quien entra
     * manda la prueba: el servidor comprueba que coinciden sin llegar a conocer el secreto.
     */
    fun joinProof(secret: ByteArray, id: String): String {
        val prk = hmac("AppParejas-invite-join-v1".toByteArray(), secret)          // HKDF extract
        return Base64.getEncoder().encodeToString(hmac(prk, id.toByteArray() + byteArrayOf(1)))
    }
    fun joinHash(proofB64: String): String =
        Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(Base64.getDecoder().decode(proofB64)))

    private fun wrapKey(secret: ByteArray, id: String): ByteArray {
        val prk = hmac("AppParejas-invite-wrap-v1".toByteArray(), secret)          // HKDF extract
        return hmac(prk, id.toByteArray() + byteArrayOf(1))                        // HKDF expand T(1), 32 bytes
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256"); mac.init(SecretKeySpec(key, "HmacSHA256")); return mac.doFinal(data)
    }

    internal fun encode(b: ByteArray): String {
        val sb = StringBuilder(); var acc = 0; var bits = 0
        for (x in b) {
            acc = (acc shl 8) or (x.toInt() and 0xFF); bits += 8
            while (bits >= 5) { sb.append(ALPHABET[(acc shr (bits - 5)) and 31]); bits -= 5 }
            acc = acc and ((1 shl bits) - 1)
        }
        if (bits > 0) sb.append(ALPHABET[(acc shl (5 - bits)) and 31])
        return sb.toString()
    }

    /** null si hay un carácter de otro alfabeto, no salen [size] bytes o sobran bits que no son cero. */
    internal fun decode(s: String, size: Int): ByteArray? {
        val out = ByteArray(size); var acc = 0; var bits = 0; var i = 0
        for (ch in s) {
            val v = ALPHABET.indexOf(ch); if (v < 0) return null
            acc = (acc shl 5) or v; bits += 5
            if (bits >= 8) { if (i >= size) return null; out[i++] = ((acc shr (bits - 8)) and 0xFF).toByte(); bits -= 8; acc = acc and ((1 shl bits) - 1) }
        }
        return if (i == size && acc == 0) out else null
    }
}

sealed class JoinPlan {
    object BadFormat : JoinPlan()
    object UnknownCode : JoinPlan()
    object WrongSecret : JoinPlan()
    object Network : JoinPlan()
    class Legacy(val id: String) : JoinPlan()
    class WithKey(val id: String, val dek: ByteArray) : JoinPlan()
}
