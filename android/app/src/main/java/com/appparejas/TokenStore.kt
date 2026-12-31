package com.appparejas

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONObject

/**
 * TokenStore — Almacenamiento seguro de tokens con EncryptedSharedPreferences.
 * Los valores se cifran con una clave del Android Keystore (respaldada por hardware si existe).
 * Nunca guardar tokens en SharedPreferences en claro.
 */
class TokenStore(context: Context) {
    private val prefs: SharedPreferences = run {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "parejas_secure_prefs",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    var access: String?
        get() = prefs.getString("access", null)
        set(v) = prefs.edit().apply { if (v == null) remove("access") else putString("access", v) }.apply()

    var refresh: String?
        get() = prefs.getString("refresh", null)
        set(v) = prefs.edit().apply { if (v == null) remove("refresh") else putString("refresh", v) }.apply()

    // Clave privada X25519 (E2EE). Persiste cifrada y NO se borra en logout, para poder
    // reabrir las DEK existentes si el mismo usuario vuelve a iniciar sesión en el dispositivo.
    var x25519Priv: String?
        get() = prefs.getString("x25519_priv", null)
        set(v) = prefs.edit().apply { if (v == null) remove("x25519_priv") else putString("x25519_priv", v) }.apply()

    // Código de recuperación aún sin confirmar («Lo guardé»). Se guarda, cifrado, hasta que la persona lo
    // confirma: si la app se cierra antes, se vuelve a enseñar. Después se borra del teléfono.
    // commit() y no apply(): tiene que estar en disco antes de subir la copia al servidor.
    var pendingRecovery: String?
        get() = prefs.getString("pending_recovery", null)
        set(v) { prefs.edit().apply { if (v == null) remove("pending_recovery") else putString("pending_recovery", v) }.commit() }

    /** Hasta cuándo no se vuelve a enseñar el código pendiente (0 = no se aplazó). Ver [RecoverySnooze]. */
    var recoverySnoozedUntil: Long
        get() = prefs.getLong("recovery_snoozed_until", 0L)
        set(v) = prefs.edit().putLong("recovery_snoozed_until", v).apply()

    /** Versión de los términos que aceptó quien tiene la sesión abierta. Se olvida al cerrarla (ver [clear]). */
    var terms: String?
        get() = prefs.getString("terms", null)
        set(v) = prefs.edit().apply { if (v == null) remove("terms") else putString("terms", v) }.apply()

    val grace = GraceSetting({ k, d -> prefs.getBoolean(k, d) }, { k, v -> prefs.edit().putBoolean(k, v).apply() })

    // Avisos (ver News.kt). [newsOn] es lo que eligió la persona y sobrevive a una sesión caducada; lo demás es de la sesión.
    var newsOn: Boolean
        get() = prefs.getBoolean("news_on", false)
        set(v) = prefs.edit().putBoolean("news_on", v).apply()
    var newsToken: String?
        get() = prefs.getString("news_token", null)
        set(v) = prefs.edit().apply { if (v == null) remove("news_token") else putString("news_token", v) }.apply()
    var newsTokenSince: Long
        get() = prefs.getLong("news_token_since", 0L)
        set(v) = prefs.edit().putLong("news_token_since", v).apply()
    var newsTold: Long
        get() = prefs.getLong("news_told", 0L)
        set(v) = prefs.edit().putLong("news_told", v).apply()
    /** Lo último visto en cada grupo: id del grupo → hora del servidor. */
    var newsSeen: Map<String, Long>
        get() = runCatching { JSONObject(prefs.getString("news_seen", null) ?: "{}").let { o -> o.keys().asSequence().associateWith { o.getLong(it) } } }.getOrDefault(emptyMap())
        set(v) = prefs.edit().putString("news_seen", JSONObject(v).toString()).apply()

    // Recuperar la sesión en un móvil nuevo (ver Restore.kt). [restoreId]: la llave que este móvil dio de alta.
    var restoreId: String?
        get() = prefs.getString("restore_id", null)
        set(v) = prefs.edit().apply { if (v == null) remove("restore_id") else putString("restore_id", v) }.apply()
    var restoreSince: Long
        get() = prefs.getLong("restore_since", 0L)
        set(v) = prefs.edit().putLong("restore_since", v).apply()
    /** Ya se miró si este móvil traía una llave. Solo se mira una vez, recién instalada la app: cerrar sesión no la reabre. */
    var restoreChecked: Boolean
        get() = prefs.getBoolean("restore_checked", false)
        set(v) = prefs.edit().putBoolean("restore_checked", v).apply()

    /** Clave pública recordada de cada integrante: id de la cuenta → clave. No se borra al cerrar sesión. Ver [KeyPins]. */
    var keyPins: Map<String, String>
        get() = runCatching { JSONObject(prefs.getString("key_pins", null) ?: "{}").let { o -> o.keys().asSequence().associateWith { o.getString(it) } } }.getOrDefault(emptyMap())
        set(v) { prefs.edit().putString("key_pins", JSONObject(v).toString()).commit() }

    /** Borra solo los tokens de sesión; conserva la clave privada X25519. */
    fun clear() { prefs.edit().remove("restore_id").remove("restore_since").remove("news_token").remove("news_told").remove("news_seen").remove("access").remove("refresh").remove("terms").remove("recovery_snoozed_until").apply() }
}
