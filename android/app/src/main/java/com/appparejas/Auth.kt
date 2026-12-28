package com.appparejas

import android.util.Log
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.credentials.CreatePasswordRequest
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Auth.kt — Helpers de Sign in with Google y desbloqueo biométrico.
 *
 * Google: usa Credential Manager + Google ID. El idToken que devuelve lleva como `aud`
 * el WEB_CLIENT_ID (server client id), que es lo que valida el backend (GOOGLE_CLIENT_ID).
 * Apple en Android se ofrece por web (OAuth) si hace falta; en iOS es nativo.
 */
object GoogleSignInHelper {
    // Web client ID (Google Cloud Console). Define el `aud` del idToken; debe coincidir
    // con GOOGLE_CLIENT_ID en el backend.
    private const val WEB_CLIENT_ID =
        "842349905527-4m2jtvlp7vredf9id5caj0uc82tni8e4.apps.googleusercontent.com"

    // onResult(idToken, error): si idToken es null, error explica por qué en un texto para la
    // persona (sin cuenta de Google en el teléfono, fallo del servicio…). error == null significa
    // que canceló ella misma: no hay nada que mostrar. El detalle técnico va al final, corto,
    // para poder diagnosticar un fallo de configuración (p. ej. cliente OAuth) desde una captura.
    fun signIn(activity: FragmentActivity, onResult: (String?, String?) -> Unit) {
        val opt = GetGoogleIdOption.Builder()
            .setServerClientId(WEB_CLIENT_ID)
            .setFilterByAuthorizedAccounts(false)   // permite elegir cualquier cuenta
            .setAutoSelectEnabled(false)
            .build()
        val req = GetCredentialRequest.Builder().addCredentialOption(opt).build()
        val cm = CredentialManager.create(activity)
        CoroutineScope(Dispatchers.Main).launch {
            try {
                val res = cm.getCredential(activity, req)
                val cred = res.credential
                if (cred.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    onResult(GoogleIdTokenCredential.createFrom(cred.data).idToken, null)
                } else {
                    onResult(null, failure(activity, "Unexpected credential type: ${cred.type}"))
                }
            } catch (e: GetCredentialCancellationException) {
                onResult(null, null)
            } catch (e: NoCredentialException) {
                Log.e("GoogleSignIn", "sin credencial", e)
                onResult(null, activity.getString(R.string.google_no_account))
            } catch (e: Exception) {
                Log.e("GoogleSignIn", "fallo getCredential", e)
                onResult(null, failure(activity, e.javaClass.simpleName + (e.message?.let { ": $it" } ?: "")))
            }
        }
    }
}

private fun failure(activity: FragmentActivity, detail: String): String =
    activity.getString(R.string.google_failed) + " " + activity.getString(R.string.google_detail, detail.take(160))

/** Guarda el código de recuperación en el gestor de contraseñas del teléfono (Google, 1Password, Bitwarden…). */
object RecoverySaver {
    enum class Result { SAVED, CANCELLED, FAILED }
    /** [name] es el usuario con el que queda guardado: lleva la fecha, para no pisar el de otra cuenta ni uno anterior. */
    suspend fun save(activity: FragmentActivity, name: String, code: String): Result = try {
        CredentialManager.create(activity).createCredential(activity, CreatePasswordRequest(name, code))
        Result.SAVED
    } catch (e: CreateCredentialCancellationException) { Result.CANCELLED
    } catch (e: CreateCredentialException) {
        Log.e("RecoverySaver", "no se guardó: ${e.type}")   // sin gestor de contraseñas, o uno que no admite apps
        Result.FAILED
    }
}

/** Desbloqueo biométrico (Face/huella). Llama onResult(true) si autentica o si el equipo no tiene biometría. */
object Biometric {
    fun available(activity: FragmentActivity): Boolean {
        val can = BiometricManager.from(activity)
            .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
        return can == BiometricManager.BIOMETRIC_SUCCESS
    }
    fun prompt(activity: FragmentActivity, onResult: (Boolean) -> Unit) {
        if (!available(activity)) { onResult(true); return }   // sin biometría → no bloquear
        val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { onResult(true) }
                override fun onAuthenticationError(code: Int, msg: CharSequence) { onResult(false) }
            })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(activity.getString(R.string.unlock_title, activity.getString(R.string.app_name)))
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            .build()
        prompt.authenticate(info)
    }
}
