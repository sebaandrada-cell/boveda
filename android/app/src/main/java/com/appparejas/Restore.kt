package com.appparejas

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CreateRestoreCredentialRequest
import androidx.credentials.CreateRestoreCredentialResponse
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetRestoreCredentialOption
import androidx.credentials.RestoreCredential
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialUnknownException
import androidx.credentials.exceptions.NoCredentialException
import androidx.credentials.exceptions.restorecredential.E2eeUnavailableException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Restore.kt — Llave para recuperar la sesión al cambiar de móvil. La guardan los servicios de Google Play, que la
 * pasan al móvil nuevo al configurarlo. Abre la sesión y nada más: NUNCA lleva la clave de las fotos ni el código de
 * recuperación, que en el móvil nuevo se siguen pidiendo.
 */
object RestoreKey {
    // Antes de Android 9 o sin servicios de Google no la hay: se entra como siempre.
    val supported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

    /** Crea la llave con lo que pide el servidor. Sustituye a la que hubiera en el móvil. Devuelve la respuesta para el servidor. */
    suspend fun create(ctx: Context, options: String): String? {
        if (!supported) return null
        val cm = CredentialManager.create(ctx)
        val r = try { cm.createCredential(ctx, CreateRestoreCredentialRequest(options)) }
            // Sin bloqueo de pantalla o sin copia de seguridad cifrada, Google no la sube: pasa solo de móvil a móvil.
            catch (e: E2eeUnavailableException) { cm.createCredential(ctx, CreateRestoreCredentialRequest(options, false)) }
        return (r as? CreateRestoreCredentialResponse)?.responseJson
    }

    /** Firma el reto del servidor con la llave que trajo el móvil nuevo. null = no hay ninguna. */
    suspend fun sign(ctx: Context, options: String): String? {
        if (!supported) return null
        val cm = CredentialManager.create(ctx)
        val ask = GetCredentialRequest(listOf(GetRestoreCredentialOption(options)))
        return try {
            val r = try { cm.getCredential(ctx, ask) }
                catch (e: GetCredentialUnknownException) { delay(2000); cm.getCredential(ctx, ask) }   // recién encendido el móvil
            (r.credential as? RestoreCredential)?.authenticationResponseJson
        } catch (e: NoCredentialException) { null }
    }

    /** Al registro del móvil, solo la clase de fallo: ni la llave ni la cuenta. */
    fun failed(what: String, e: Exception) {
        val type = when (e) {
            is CreateCredentialException -> e.type
            is GetCredentialException -> e.type
            is ClearCredentialException -> e.type
            is Api.HttpError -> "HTTP ${e.code}"
            else -> e.javaClass.simpleName
        }
        Log.w("RestoreKey", "$what: $type")
    }

    /** La borra del móvil y de la copia de Google. */
    suspend fun forget(ctx: Context) {
        if (!supported) return
        try { CredentialManager.create(ctx).clearCredentialState(ClearCredentialStateRequest(ClearCredentialStateRequest.TYPE_CLEAR_RESTORE_CREDENTIAL)) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { failed("no se borró", e) }   // el servidor ya no la acepta
    }
}
