package com.appparejas

import android.net.Uri
import android.util.Base64
import android.graphics.BitmapFactory
import java.io.File
import androidx.core.content.FileProvider
import androidx.compose.foundation.Image
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.clickable
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.appparejas.Api
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CancellationException

/**
 * Ui.kt — Compose screens for the main flow and a minimal state-based ViewModel.
 * Aquí viven el estado de la app (AppState), el enrutado entre pantallas (AppRoot) y el campo
 * de fecha de nacimiento. Las pantallas están en Onboarding.kt, Groups.kt, AccountScreens.kt
 * y VaultScreens.kt.
 */

class AppState(val store: TokenStore, private val ctx: android.content.Context) {
    val api = Api(store = store)
    /** Texto de strings.xml en el idioma del teléfono. */
    private fun s(id: Int, vararg args: Any): String = ctx.getString(id, *args)
    // App-wide scope: survives screen changes.
    // Crucial: operations that change screens (create/enter group) change currentVaultId,
    // which unmounts the current screen; if launched from rememberCoroutineScope, they
    // would be cancelled halfway. That's why we use this stable scope.
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    var loggedIn by mutableStateOf(store.access != null)   // restored from encrypted storage
    var unlocked by mutableStateOf(store.access == null)   // biometric gate: only when reopening with session
    var vaults by mutableStateOf<List<Api.VaultSummary>>(emptyList())   // user groups
    var currentVaultId by mutableStateOf<String?>(null)                 // selected group (null = list)
    var inviteCode by mutableStateOf<String?>(null)                     // current group code
    var vault by mutableStateOf<Api.Vault?>(null)
    var items by mutableStateOf<List<Api.Item>>(emptyList())
    var alerts by mutableStateOf<List<String>>(emptyList())   // screenshot capture warnings
    var members by mutableStateOf<List<Api.Member>>(emptyList())   // nombres visibles del grupo
    var myName by mutableStateOf<String?>(null)
    var error by mutableStateOf<String?>(null)
    var info by mutableStateOf<String?>(null)                 // aviso neutro (código reenviado, contraseña cambiada)

    var myUserId: String? = null                           // user id (to know who started deletion)
    var waitingForKey by mutableStateOf(false)             // joined, but nobody shared the group key yet
    // Integrantes del grupo abierto que esperan la clave. Nunca se les da sola: alguien la aprueba a mano,
    // porque un servidor comprometido (o un código adivinado) podría colar un miembro falso.
    var pendingMembers by mutableStateOf<List<String>>(emptyList())
    /** Integrantes cuya clave pública no es la que este teléfono recordaba: no se les sella nada. */
    var keyChanged by mutableStateOf<List<String>>(emptyList())
        private set
    /** Quién tiene la clave del grupo abierto. Ver [KeyHolders]. */
    var keyHolders by mutableStateOf(KeyHolders.OTHERS)
        private set
    private var dek: ByteArray? = null                      // current group DEK (E2EE; never persisted)
    private var dekVersion = 0                              // versión de [dek]; cambia cuando alguien sale y se rota
    // DEK de versiones anteriores (para fotos viejas), sacadas de la cadena de claves. Solo en RAM.
    private val olderKeys = HashMap<Int, ByteArray>()
    var events by mutableStateOf<List<Api.Event>>(emptyList())   // quién salió o a quién sacaron
    // Memory cache for decrypted photos (key = item id). Only in RAM, never to disk;
    // cleared when changing group or logging out. Avoids re-downloading and re-decrypting while scrolling.
    private val plainCache = object : android.util.LruCache<String, ByteArray>(32 shl 20) {
        override fun sizeOf(key: String, value: ByteArray) = value.size
    }
    // Lo mismo para la cuadrícula: las fotos ya abiertas en pequeño.
    private val thumbs = object : android.util.LruCache<String, android.graphics.Bitmap>(24 shl 20) {
        override fun sizeOf(key: String, value: android.graphics.Bitmap) = value.allocationByteCount
    }
    private fun forgetPhotos() { plainCache.evictAll(); thumbs.evictAll() }

    // E2EE Recovery
    var recoveryPhraseToShow by mutableStateOf<String?>(null)   // shown ONCE after creating the account
    var needsRecovery by mutableStateOf(false)                  // new device: enter the phrase
    private var cachedWrappedPrivateKey: String? = null

    // Términos de uso: sin aceptarlos no se llega a los grupos, así que no se puede subir ni ver nada.
    var termsOk by mutableStateOf(Terms.accepted(store.terms))
    suspend fun acceptTerms() {
        error = null
        try { api.acceptTerms(Terms.VERSION) }
        catch (e: Exception) {
            if (store.access == null) sessionClosed() else error = networkMessage(ctx, e)
            return
        }
        store.terms = Terms.VERSION; termsOk = true
    }

    suspend fun refresh() {
        if (!loggedIn || needsRecovery) return
        try {
            if (!identityChecked) syncIdentity()
            if (needsRecovery) return
            vaults = api.listVaults()
            val id = currentVaultId
            noteNews(id)
            if (id == null || vaults.none { it.id == id }) {
                currentVaultId = null; dek = null; vault = null; waitingForKey = false; pendingMembers = emptyList(); keyChanged = emptyList()
                return
            }
            val r = api.vault(id)
            r.me?.let { myUserId = it }
            vault = r.vault; items = r.items; alerts = r.alerts; members = r.memberNames; myName = r.myName; events = r.events
            if (vault?.status == "destroyed") { currentVaultId = null; vault = null; dek = null; waitingForKey = false; return }
            syncKeys()
            waitingForKey = dek == null
        } catch (e: Exception) { if (store.access == null) sessionClosed() /* si no, se reintenta luego */ }
    }

    // Avisos sin contenido (ver News.kt).
    var newsOn by mutableStateOf(store.newsOn)
        private set
    var newsSeen by mutableStateOf(store.newsSeen)         // lo último visto en cada grupo, para marcar los que tienen algo nuevo
        private set
    private var newsReady = false                          // la llave y la tarea, comprobadas desde que se abrió la app

    private suspend fun noteNews(open: String?) {
        if (NewsAlerts.visible) {   // una subida sigue con la app en segundo plano: eso no es haberlo visto
            val seen = News.seen(newsSeen, vaults, open)
            if (seen != newsSeen) { newsSeen = seen; store.newsSeen = seen }
            val latest = vaults.maxOfOrNull { it.latestAt } ?: 0L
            if (latest > store.newsTold) store.newsTold = latest
        }
        if (newsOn && !newsReady) newsReady = runCatching { startNews() }.isSuccess
    }
    private suspend fun startNews() {
        val now = System.currentTimeMillis()
        if (News.renew(store.newsToken, store.newsTokenSince, now)) {
            store.newsToken = api.newsToken(store.newsToken); store.newsTokenSince = now
        }
        NewsAlerts.schedule(ctx)
    }
    /** Activa los avisos en este móvil. Android ya tiene que haber dado permiso. */
    suspend fun enableNews() {
        error = null
        if (runCatching { startNews() }.isFailure) { error = s(R.string.news_failed); return }
        store.newsOn = true; newsOn = true; newsReady = true
    }
    suspend fun disableNews() {
        val token = store.newsToken
        forgetNews()
        if (token != null) quiet { api.newsOff(token) }
    }
    private fun forgetNews() { store.newsOn = false; store.newsToken = null; newsOn = false; newsReady = false; NewsAlerts.cancel(ctx) }

    // Recuperar la sesión al cambiar de móvil (ver Restore.kt).
    /** Recién instalada, mientras se mira si el móvil trae una llave: aún no se enseña la entrada. */
    var restoring by mutableStateOf(store.access == null && !store.restoreChecked)
        private set
    private val restoreLock = Mutex()   // crear y borrar la llave, nunca a la vez
    suspend fun restoreSession() {
        if (!restoring) return
        try {
            withTimeoutOrNull(RestoreTiming.WAIT_MS) {
                val signed = RestoreKey.sign(ctx, api.restoreOptions())
                if (signed != null) api.restoreSession(signed)
                store.restoreChecked = true
            }
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            // La llave ya no vale: se entra como siempre. Sin conexión no se sabe, y se mira otra vez al volver a abrir.
            RestoreKey.failed("no se recuperó", e)
            if (e is Api.HttpError && e.code == 401) { store.restoreChecked = true; restoreLock.withLock { RestoreKey.forget(ctx) } }
        }
        if (store.access != null) {
            // Sin pedir el bloqueo de pantalla: aquí no hay fotos ni clave, y lo siguiente es escribir el código de recuperación.
            termsOk = Terms.accepted(store.terms); myUserId = api.myUserId; unlocked = true; loggedIn = true
        }
        restoring = false
    }
    /** Con la sesión abierta, deja una llave al día para el próximo móvil. Si falla, se reintenta al volver a abrir la app. */
    suspend fun keepRestoreKey() {
        if (!RestoreKey.supported) return
        // Los servicios de Google a veces fallan recién encendido el móvil: se insiste un poco y, si no, al volver a abrir la app.
        for (wait in RestoreTiming.RETRY_MS) {
            delay(wait)
            if (!loggedIn || !RestoreTiming.renew(store.restoreId, store.restoreSince, System.currentTimeMillis())) return
            makeRestoreKey()
        }
    }
    private suspend fun makeRestoreKey() {
        store.restoreChecked = true
        restoreLock.withLock {
            try {
                val made = RestoreKey.create(ctx, api.newRestoreOptions()) ?: return@withLock
                val id = api.saveRestoreKey(made, store.restoreId)
                store.restoreId = id; store.restoreSince = System.currentTimeMillis()
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { RestoreKey.failed("no se creó", e) }
            if (!loggedIn) { store.restoreId = null; RestoreKey.forget(ctx) }   // se cerró la sesión entretanto
        }
    }

    /** El servidor ya no acepta la sesión (caducó o se cambió la contraseña): volver a la entrada. */
    private fun sessionClosed() {
        if (!loggedIn) return
        resetSession()
        error = s(R.string.session_closed)
    }

    /** Olvida en memoria todo lo de la cuenta que estaba abierta. */
    private fun resetSession() {
        dropSending()
        termsOk = Terms.accepted(store.terms); blocked = null
        joinCode = ""; recoverySnoozed = false
        forgetKeys(); forgetPhotos(); loggedIn = false; unlocked = true; myUserId = null
        vaults = emptyList(); currentVaultId = null; inviteCode = null; vault = null; items = emptyList()
        newsSeen = emptyMap(); newsReady = false; NewsAlerts.clear(ctx)
        store.restoreChecked = true; appScope.launch { restoreLock.withLock { if (!loggedIn) RestoreKey.forget(ctx) } }
        needsRecovery = false; recoveryPhraseToShow = null; cachedWrappedPrivateKey = null; identityChecked = false
        error = null; info = null
    }

    // Bloqueo al volver de segundo plano (ver Relock).
    var pickingPhoto = false                               // en la cámara o la galería, para subir una foto
    private var leftAt: Long? = null
    fun onBackground() { leftAt = android.os.SystemClock.elapsedRealtime() }
    fun onForeground() {
        if (loggedIn && Relock.needed(leftAt, android.os.SystemClock.elapsedRealtime(), pickingPhoto)) unlocked = false
        leftAt = null
        if (recoverySnoozed) recoverySnoozed = RecoverySnooze.active(store.recoverySnoozedUntil, System.currentTimeMillis())
    }

    suspend fun createGroup(name: String) {
        try {
            val (vid, _) = api.createVault(name)
            val newDek = Crypto.newDEK()
            try {
                // Con la sesión ya iniciada al abrir la app, myUserId no se sabe hasta entrar en un grupo.
                val me = myUserId ?: checkNotNull(api.vault(vid).me)
                myUserId = me
                api.postVaultKey(vid, me, Crypto.seal(newDek, Crypto.myPublicKeyB64(store)), 0)
            } catch (e: Exception) {
                // Sin la clave guardada, las fotos del grupo se perderían al cerrarlo: no se deja a medias.
                runCatching { api.leaveVault(vid, true) }
                throw e
            }
            dek = newDek; dekVersion = 0; olderKeys.clear()
            currentVaultId = vid
            refresh()
        } catch (e: Exception) { error = s(R.string.err_create_group, networkMessage(ctx, e)) }
    }

    /** Código para compartir: el corto + el secreto que abre la clave del grupo. Sube la clave envuelta si falta. */
    private suspend fun fullInviteCode(vid: String, id: String, d: ByteArray?): String {
        if (d == null) return id                         // sin clave todavía: código corto de siempre
        val secret = InviteKey.secretFor(d, id)
        runCatching { api.postInviteKey(vid, id, InviteKey.wrap(d, secret, id), dekVersion, InviteKey.joinHash(InviteKey.joinProof(secret, id))) }
        return InviteKey.fullCode(id, secret)
    }

    /** Lo escrito en «Código de invitación». Si no se puede entrar se queda ahí, para corregirlo o reintentar. */
    var joinCode by mutableStateOf("")
    var joining by mutableStateOf(false)
        private set
    suspend fun join() {
        if (joining) return
        joining = true
        try { joinGroup(InviteKey.find(joinCode) ?: joinCode) } finally { joining = false }
        if (currentVaultId != null) joinCode = ""
    }

    /** Entrar con un enlace, ya confirmado por la persona. */
    suspend fun joinFromLink(code: String) { leaveToGroups(); joinCode = code; join() }

    private suspend fun joinGroup(raw: String) {
        error = null
        val parsed = InviteKey.parse(raw)
        if (parsed == null) { error = s(R.string.join_err_incomplete); return }
        val (http, blob) = try { api.getInviteKey(parsed.id) } catch (e: Exception) { Pair(-1, null) }
        when (val plan = InviteKey.plan(raw, http, blob)) {
            JoinPlan.BadFormat -> error = s(R.string.join_err_incomplete)
            JoinPlan.UnknownCode -> error = s(R.string.join_err_unknown)
            JoinPlan.WrongSecret -> error = s(R.string.join_err_secret)
            JoinPlan.Network -> error = s(R.string.join_err_network)
            is JoinPlan.Legacy -> accept(plan.id, null, null)
            is JoinPlan.WithKey -> accept(plan.id, plan.dek, parsed.secret?.let { InviteKey.joinProof(it, plan.id) })
        }
    }

    private suspend fun accept(id: String, key: ByteArray?, proof: String?) {
        try {
            val vid = api.accept(id, proof) ?: run { error = s(R.string.join_err_rejected); return }
            currentVaultId = vid; dek = key; olderKeys.clear()
            val me = myUserId ?: api.myUserId
            if (key != null && me != null) {
                // Con la clave en mano me la guardo yo mismo: nadie más tiene que abrir la app.
                val version = runCatching { api.getMyKey(vid)?.keyVersion }.getOrNull() ?: 0
                dekVersion = version
                runCatching { api.postVaultKey(vid, me, Crypto.seal(key, Crypto.myPublicKeyB64(store)), version) }
                    .onFailure { dek = null }   // la clave cambió entretanto: la pido de nuevo
            }
            refresh()
        } catch (e: Exception) { error = s(if (e is Api.HttpError) R.string.join_err_rejected else R.string.join_err_network) }
    }
    suspend fun enterGroup(id: String) { currentVaultId = id; forgetKeys(); forgetPhotos(); inviteCode = null; inviteError = null; events = emptyList(); refresh() }
    fun leaveToGroups() { currentVaultId = null; forgetKeys(); forgetPhotos(); inviteCode = null; inviteError = null; vault = null }
    private fun forgetKeys() { dek = null; dekVersion = 0; olderKeys.clear(); keyChanged = emptyList(); keyHolders = KeyHolders.OTHERS }
    var inviteError by mutableStateOf<String?>(null)
    var inviteExpiresAt: Long? = null                       // cuándo caduca el último código pedido
        private set
    suspend fun showInviteCode() { inviteCode = fetchInviteCode() }

    /** El código completo del grupo abierto. Si no se puede, null y el motivo en [inviteError]. */
    suspend fun fetchInviteCode(): String? {
        val vid = currentVaultId ?: return null
        val r = api.getVaultInviteResult(vid)
        inviteError = (Invite.error(r.http) ?: if (r.code == null) InviteError.NETWORK else null)?.let { s(it.res()) }
        inviteExpiresAt = r.expiresAt
        return r.code?.let { fullInviteCode(vid, it, dek) }
    }

    /** Anula el código de invitación (deja de valer al momento) y enseña uno nuevo. */
    /** Anulado el código y a la espera del nuevo: la hoja sigue abierta. */
    var renewingInvite by mutableStateOf(false)
        private set
    suspend fun revokeInvite() {
        if (renewingInvite) return
        renewingInvite = true
        try { replaceInvite() } finally { renewingInvite = false }
    }
    private suspend fun replaceInvite() {
        val vid = currentVaultId ?: return
        if (runCatching { api.revokeInvite(vid) }.isFailure) { inviteError = s(R.string.invite_revoke_failed); return }
        inviteCode = null
        refresh()   // cambia la clave del grupo antes de pedir el código nuevo: el anterior la llevaba
        if (currentVaultId != vid) return
        showInviteCode()
        notice = s(R.string.invite_revoked)
    }

    /** Saca a otro integrante. Después este móvil rota la clave del grupo (ver syncKeys). */
    suspend fun removeMember(userId: String) {
        val vid = currentVaultId ?: return
        runCatching { api.removeMember(vid, userId) }
            .onSuccess { inviteCode = null; notice = s(R.string.member_removed) }
            .onFailure { error = s(R.string.member_remove_failed) }
        refresh()
    }

    /** Denuncia una foto o a un integrante. Devuelve true si llegó. */
    suspend fun report(itemId: String?, userId: String, reason: ReportReason, details: String): Boolean {
        val vid = currentVaultId ?: return false
        val sent = runCatching { api.report(vid, itemId, userId, reason, details.trim()) }.isSuccess
        if (sent) notice = s(R.string.report_sent)
        return sent
    }

    /** Bloquea a un integrante. Como al sacarlo, después este móvil rota la clave del grupo. */
    suspend fun blockMember(userId: String) {
        val vid = currentVaultId ?: return
        runCatching { api.blockMember(vid, userId) }
            .onSuccess { inviteCode = null; notice = s(R.string.block_done) }
            .onFailure { error = s(R.string.block_failed) }
        refresh()
    }

    var blocked by mutableStateOf<List<Api.Member>?>(null)   // lista abierta de personas bloqueadas (null = cerrada)
    suspend fun showBlocked() {
        runCatching { api.listBlocks() }.onSuccess { error = null; blocked = it }
            .onFailure { error = s(R.string.blocked_failed) }
    }
    suspend fun unblock(userId: String) {
        runCatching { api.unblock(userId) }.onSuccess { blocked = blocked?.filter { it.userId != userId } }
            .onFailure { blocked = null; error = s(R.string.blocked_failed) }
    }

    /** Salir de este grupo, borrando o dejando mis fotos. Si eras la última persona, el grupo se borra. */
    suspend fun leaveGroup(deletePhotos: Boolean) {
        val vid = currentVaultId ?: return
        if (runCatching { api.leaveVault(vid, deletePhotos) }.isFailure) { error = s(R.string.leave_failed); return }
        if (sending?.group == vid) dropSending()
        leaveToGroups()
        refresh()
    }

    // Email verification: after registration, backend sends a code by email that must be
    // confirmed before issuing tokens. pendingVerifyEmail != null → code screen.
    var pendingVerifyEmail by mutableStateOf<String?>(null)
    var pendingPasswordResetEmail by mutableStateOf<String?>(null)

    suspend fun saveName(n: String) {
        val c = Names.clean(n); if (c.isEmpty()) return
        runCatching { api.setName(c) }.onSuccess { myName = c }; refresh()
    }

    suspend fun register(email: String, password: String, birthDate: String, name: String = "") {
        val pub = Crypto.myPublicKeyB64(store)
        try {
            // La clave privada no se sube envuelta con la contraseña: solo con la frase de recuperación.
            api.register(email, password, birthDate, pub, Names.clean(name))
        } catch (e: Exception) {
            val m = e.message ?: ""
            error = when {
                m.contains("email_taken") -> s(R.string.reg_err_email_taken)
                m.contains("weak_password") -> s(R.string.reg_err_weak)
                m.contains("underage") -> s(R.string.reg_err_underage)
                m.contains("birth_date") -> s(R.string.reg_err_birth)
                m.contains("email_send_failed") -> s(R.string.reg_err_email_send)
                else -> s(R.string.reg_err_generic, networkMessage(ctx, e))
            }
            return
        }
        error = null; info = null
        pendingVerifyEmail = email
    }

    suspend fun verifyEmail(code: String) {
        val email = pendingVerifyEmail ?: return
        if (api.verify(email, code.trim())) {
            pendingVerifyEmail = null; error = null; info = null
            myUserId = api.myUserId; unlocked = true; loggedIn = store.access != null
            // Lo que falta (la clave de la cuenta y el código de recuperación) lo hace refresh() desde AppRoot: esta
            // pantalla se cierra al cambiar loggedIn y cancelaría lo que se lanzara aquí.
        } else {
            info = null; error = s(R.string.err_code_invalid)
        }
    }
    suspend fun resendVerify() {
        pendingVerifyEmail?.let { api.resend(it); error = null; info = s(R.string.code_resent) }
    }
    fun cancelVerify() { pendingVerifyEmail = null; error = null; info = null }

    suspend fun deleteAccount() {
        if (runCatching { api.deleteAccount() }.isFailure) { error = s(R.string.delete_failed); return }
        forgetNews(); store.clear(); store.pendingRecovery = null
        resetSession()
    }

    // Connection diagnosis.
    var connInfo by mutableStateOf<String?>(null)
    var connChecked by mutableStateOf(false)

    suspend fun testConnection() {
        connInfo = "Testing connection…"
        val server = api.healthCheck()
        if (server == null) { connInfo = "✓ Connection OK with server (v${BuildConfig.VERSION_NAME})."; connChecked = true; return }
        val pub = api.healthCheckUrl("https://www.gstatic.com/generate_204")
        connInfo = if (pub == null)
            "✗ Internet OK, but backend fails: $server"
        else
            "✗ No internet connection: $pub"
        connChecked = true
    }

    // SSO (Google/Apple).
    var ssoNeedsBirthdate by mutableStateOf(false)
    private var pendingSso: Pair<String, String>? = null   // (provider, idToken)

    suspend fun ssoLogin(provider: String, idToken: String, birthDate: String? = null) {
        val pub = Crypto.myPublicKeyB64(store)
        when (api.sso(provider, idToken, pub, birthDate)) {
            "ok" -> { myUserId = api.myUserId; unlocked = true; pendingSso = null; ssoNeedsBirthdate = false; loggedIn = store.access != null }
            "birthdate" -> { pendingSso = provider to idToken; ssoNeedsBirthdate = true }
            else -> if (api.lastSsoError?.contains("account_suspended") == true) error = s(R.string.account_suspended) else {
                val name = provider.replaceFirstChar { it.uppercase() }
                error = s(R.string.sso_failed, name) + (api.lastSsoError?.takeIf { it.isNotBlank() }?.let { " " + s(R.string.google_detail, it.take(160)) } ?: "")
            }
        }
    }
    suspend fun completeSso(birthDate: String) {
        pendingSso?.let { ssoLogin(it.first, it.second, birthDate) }
    }
    /** Volver atrás desde la pantalla de fecha de nacimiento sin terminar de entrar. */
    fun cancelSso() { pendingSso = null; ssoNeedsBirthdate = false; error = null }

    suspend fun login(email: String, password: String) {
        info = null
        val r = api.login(email, password)
        if (!r.ok) {
            val body = r.errorBody ?: ""
            error = when {
                body.contains("email_not_verified") -> {
                    api.resend(email); pendingVerifyEmail = email
                    s(R.string.login_err_unverified)
                }
                body.contains("invalid_credentials") -> s(R.string.login_err_credentials)
                body.contains("account_suspended") -> s(R.string.account_suspended)
                else -> s(R.string.login_err_generic, if (body.isBlank()) s(R.string.net_generic) else s(R.string.google_detail, body.take(160)))
            }
            return
        }
        // La contraseña no abre ninguna clave. Si este móvil no tiene la clave privada de la cuenta,
        // syncIdentity (desde refresh, en AppRoot) lo detecta y pide la frase de recuperación.
        myUserId = api.myUserId; loggedIn = store.access != null
    }

    suspend fun requestPasswordReset(email: String) {
        pendingPasswordResetEmail = email
        api.passwordResetRequest(email)
        error = null; info = null
    }

    suspend fun confirmPasswordReset(code: String, newPw: String) {
        val email = pendingPasswordResetEmail ?: return
        if (api.passwordResetConfirm(email, code, newPw)) {
            pendingPasswordResetEmail = null
            error = null; info = s(R.string.password_changed)
        } else {
            error = s(R.string.err_reset_code)
        }
    }

    // Periodo de gracia: persistente (antes era un estado local del diálogo que se reseteaba).
    var graceEnabled by mutableStateOf(store.grace.enabled)
    fun setGrace(v: Boolean) { graceEnabled = v; store.grace.enabled = v }
    // Aviso visible tras borrar (antes no había ningún feedback).
    var notice by mutableStateOf<String?>(null)

    suspend fun deleteItem(id: String) {
        val g = Grace.seconds(graceEnabled)
        val ok = runCatching { api.deleteItem(currentVaultId, id, g) }.isSuccess
        notice = when { !ok -> s(R.string.photo_delete_failed)
            g > 0 -> s(R.string.photo_delete_grace, g)
            else -> s(R.string.photo_deleted) }
        refresh()
    }
    /** Borra todas las fotos pero conserva el grupo. */
    suspend fun clearAll() {
        val g = Grace.seconds(graceEnabled)
        val ok = runCatching { api.clear(currentVaultId, g) }.isSuccess
        notice = when { !ok -> s(R.string.photos_delete_failed)
            g > 0 -> s(R.string.photos_delete_grace, g)
            else -> s(R.string.photos_deleted) }
        refresh()
    }
    suspend fun undoDeletes() { runCatching { api.cancelClear(currentVaultId) }; notice = s(R.string.deletion_cancelled); refresh() }

    // false hasta que syncIdentity termina bien. Mientras tanto, cada refresh() lo reintenta.
    var identityChecked by mutableStateOf(false)
        private set
    private val identityLock = Mutex()   // dos a la vez crearían dos códigos y solo valdría uno

    /**
     * Comprueba la clave de este teléfono con la de la cuenta, al entrar y al abrir la app: si se cerró a
     * medias, vuelve a pedir o a enseñar el código de recuperación.
     */
    private suspend fun syncIdentity() { identityLock.withLock {
        if (!loggedIn || identityChecked) return
        val rec = runCatching { api.getRecovery() }.getOrNull() ?: return
        cachedWrappedPrivateKey = rec.wrappedPrivateKey
        val myPub = Crypto.myPublicKeyB64(store)
        if (rec.publicKey != null && rec.publicKey != myPub) { needsRecovery = true; identityChecked = true; return }
        val pending = store.pendingRecovery?.let { runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull() }
        val opens = pending != null && rec.wrappedPrivateKey != null && Crypto.opensRecovery(rec.wrappedPrivateKey, pending)
        when (RecoveryCode.next(rec.wrappedPrivateKey != null, opens)) {
            RecoveryStep.CREATE -> if (!createRecoveryCode()) return   // se reintenta en el próximo refresh
            RecoveryStep.SHOW_PENDING -> {
                recoverySnoozed = RecoverySnooze.active(store.recoverySnoozedUntil, System.currentTimeMillis())
                recoveryPhraseToShow = RecoveryText.encode(pending!!)
            }
            RecoveryStep.NOTHING -> {}
        }
        identityChecked = true
    } }

    /** Crea un código, lo guarda en el teléfono y sube la copia. Solo se enseña si el servidor la aceptó. */
    private suspend fun createRecoveryCode(): Boolean {
        val secret = Crypto.newRecoverySecret()
        store.pendingRecovery = Base64.encodeToString(secret, Base64.NO_WRAP)
        val wrapped = Crypto.wrapPrivateKey(store, secret)
        if (runCatching { api.postRecovery(wrapped) }.isFailure) return false
        cachedWrappedPrivateKey = wrapped
        showRecoveryCode()
        recoveryPhraseToShow = RecoveryText.encode(secret)
        return true
    }

    /** Código nuevo para quien perdió el suyo y aún tiene este teléfono. El anterior deja de valer. */
    suspend fun renewRecoveryCode() {
        error = null
        if (!createRecoveryCode()) error = s(R.string.recovery_new_failed)
    }

    /** La persona confirma que guardó el código: se borra del teléfono. */
    fun recoverySaved() { store.pendingRecovery = null; showRecoveryCode(); recoveryPhraseToShow = null }

    /** Aplazado con «Recordármelo mañana»: el código sigue en el teléfono y los grupos avisan de que falta. */
    var recoverySnoozed by mutableStateOf(false)
        private set
    fun snoozeRecovery() { store.recoverySnoozedUntil = System.currentTimeMillis() + RecoverySnooze.MS; recoverySnoozed = true }
    fun showRecoveryCode() { store.recoverySnoozedUntil = 0L; recoverySnoozed = false }

    suspend fun restore(code: String) {
        val secret = RecoveryText.decode(code)
            ?: run { error = s(R.string.err_recovery_invalid); return }
        if (cachedWrappedPrivateKey == null) cachedWrappedPrivateKey = runCatching { api.getRecovery().wrappedPrivateKey }.getOrNull()
        val wrapped = cachedWrappedPrivateKey ?: run { error = s(R.string.err_recovery_missing); return }
        try {
            Crypto.restorePrivateKey(store, wrapped, secret)
            needsRecovery = false; error = null
            refresh()
        } catch (e: Exception) { error = s(R.string.err_recovery_mismatch) }
    }

    private suspend fun syncKeys() {
        val vid = currentVaultId ?: run { dek = null; return }
        val v = vault ?: run { dek = null; return }
        if (v.status == "destroyed") { dek = null; return }
        // Alguien salió y se rotó la clave: la que tengo en memoria ya no es la vigente.
        if (dek != null && v.keyVersion != dekVersion) forgetKeys()
        if (dek == null) {
            api.getMyKey(vid)?.let { k ->
                k.wrappedDek?.let { w -> dek = try { Crypto.open(w, store) } catch (e: Exception) { null } }
                dekVersion = k.keyVersion
            }
        }
        if (dek == null) {
            pendingMembers = emptyList(); keyChanged = emptyList()
            keyHolders = KeyHolders.of(myUserId, runCatching { api.getMembers(vid) }.getOrNull() ?: emptyList())
            return
        }
        var members = runCatching { api.getMembers(vid) }.getOrNull() ?: return
        checkPins(members)
        // Tengo la clave en memoria pero el servidor no guarda mi copia (falló al crear el grupo o al entrar): la
        // subo ahora. Sin ella, al cerrar el grupo perdería sus fotos.
        val mine = members.firstOrNull { it.userId == myUserId }
        if (mine != null && !mine.hasKey)
            runCatching { api.postVaultKey(vid, mine.userId, Crypto.seal(dek!!, Crypto.myPublicKeyB64(store)), dekVersion) }
        // Alguien salió: rotar antes de nada, para que lo nuevo no se cifre con una clave que esa persona tiene.
        if (v.rekeyNeeded) { rotateKey(); members = runCatching { api.getMembers(vid) }.getOrNull() ?: return; checkPins(members) }
        pendingMembers = KeyShare.recipients(myUserId, members.map { KeyCandidate(it.userId, it.hasKey, it.publicKey != null) })
            .filter { it !in keyChanged }
        keyHolders = KeyHolders.of(myUserId, members)
    }

    /**
     * Compara las claves públicas que da el servidor con las que este teléfono recordaba, y recuerda las nuevas.
     * Devuelve a quién le ha cambiado; a esas personas no se les sella nada.
     */
    private fun checkPins(members: List<Api.MemberKey>): List<String> {
        val pins = store.keyPins
        val changed = KeyPins.changed(pins, members, myUserId)
        val learnt = KeyPins.learn(pins, members, myUserId)
        if (learnt.size != pins.size) store.keyPins = learnt
        keyChanged = changed
        return changed
    }

    /** Da la clave del grupo a UN integrante, solo cuando alguien del grupo lo aprueba a mano. */
    suspend fun grantKey(userId: String) {
        val vid = currentVaultId ?: return
        val d = dek ?: return
        val all = runCatching { api.getMembers(vid) }.getOrNull() ?: return
        val m = all.firstOrNull { it.userId == userId && !it.hasKey } ?: return
        val pub = m.publicKey ?: return
        if (userId in checkPins(all)) { error = s(R.string.key_grant_failed); return }
        runCatching { api.postVaultKey(vid, userId, Crypto.seal(d, pub), dekVersion) }
            .onFailure { error = s(R.string.key_grant_failed) }
        refresh()
    }

    /**
     * Genera una DEK nueva, la sella para quien tenía la anterior y sube la anterior cifrada con la nueva.
     * Si otro móvil rotó antes (409), olvida la clave y la vuelve a pedir en el siguiente refresh.
     */
    private suspend fun rotateKey(): Boolean {
        val vid = currentVaultId ?: return false
        val old = dek ?: return false
        val members = runCatching { api.getMembers(vid) }.getOrNull() ?: return false
        val to = KeyRotation.recipients(myUserId, members) ?: return false
        // Con la clave de alguien cambiada no se rota: la clave nueva acabaría sellada para quien no debe.
        if (checkPins(members).any { id -> to.any { it.userId == id } }) return false
        val fresh = Crypto.newDEK()
        val myPub = Crypto.myPublicKeyB64(store)
        val keys = runCatching { to.map { it.userId to Crypto.seal(fresh, if (it.userId == myUserId) myPub else it.publicKey!!) } }
            .getOrNull() ?: return false
        val code = runCatching { api.rotateKey(vid, dekVersion, keys, Crypto.wrapPrevKey(fresh, old)) }.getOrDefault(-1)
        if (code == 200) {
            olderKeys[dekVersion] = old
            dek = fresh; dekVersion += 1
            vault = vault?.copy(keyVersion = dekVersion, rekeyNeeded = false)
            inviteCode = null   // el servidor anuló el código: su blob llevaba la clave anterior
            return true
        }
        if (code == 409) forgetKeys()
        return false
    }

    /** DEK de una versión: la vigente, una ya calculada o bajando por la cadena de claves. */
    private suspend fun keyFor(version: Int): ByteArray? {
        val d = dek ?: return null
        if (version == dekVersion) return d
        olderKeys[version]?.let { return it }
        val chain = runCatching { api.getKeyChain(currentVaultId) }.getOrNull() ?: return null
        val k = runCatching { KeyRotation.walk(version, dekVersion, d, chain) { key, w -> Crypto.unwrapPrevKey(key, w) } }
            .getOrNull() ?: return null
        olderKeys[version] = k
        return k
    }

    /** Fotos que se están subiendo o que se han quedado sin subir. La subida sigue aunque se cambie de pantalla. */
    var sending by mutableStateOf<Sending<Uri>?>(null)
        private set
    private var uploadJob: Job? = null

    /** Sube fotos de la cámara o la galería al grupo abierto. Si quedaban otras sin subir en él, van delante. */
    fun send(photos: List<Uri>) {
        val vid = currentVaultId ?: return
        if (photos.isEmpty() || sending?.running == true) return
        if (sending?.group != vid) dropSending()
        sending = sending?.resume(photos) ?: Sending(vid, photos.distinct())
        startUploads(vid)
    }
    fun retryUploads() {
        val s = sending?.takeIf { !it.running } ?: return
        sending = s.resume()
        startUploads(s.group)
    }
    fun cancelUploads() {
        val s = sending ?: return
        s.left.drop(1).forEach(::discard)
        sending = s.cancel()
    }
    private fun dropSending() { uploadJob?.cancel(); sending?.left?.forEach(::discard); sending = null }

    private fun startUploads(vid: String) {
        error = null
        uploadJob = appScope.launch {
            var key: Pair<ByteArray, Int>? = null
            var last = UploadResult.OK
            while (true) {
                val photo = sending?.takeIf { it.running }?.left?.first() ?: break
                key = groupKey(vid) ?: key          // fuera del grupo se sigue con la que había al salir
                val jpeg = withContext(Dispatchers.IO) { runCatching { readPhoto(photo) }.getOrNull() }
                last = if (jpeg == null) UploadResult.UNREADABLE else put(vid, jpeg, key)
                if (last == UploadResult.KEY_CHANGED && currentVaultId == vid && jpeg != null) {
                    forgetKeys(); key = groupKey(vid)
                    last = put(vid, jpeg, key)
                }
                sending = sending?.after(last)
                if (sending?.stopped == null) discard(photo)
                if (currentVaultId == vid) refresh()
            }
            val end = sending?.takeIf { it.left.isEmpty() } ?: return@launch
            sending = null
            if (end.total == 1 && end.skipped == 1) error = s(if (last == UploadResult.TOO_BIG) R.string.upload_too_big else R.string.photo_err_process)
            else if (end.skipped > 0) error = ctx.resources.getQuantityString(R.plurals.upload_skipped, end.skipped, end.skipped)
            else if (end.sent > 1) notice = ctx.resources.getQuantityString(R.plurals.upload_done, end.sent, end.sent)
        }
    }

    private fun readPhoto(photo: Uri): ByteArray? =
        ctx.contentResolver.openInputStream(photo)?.use { it.readBytes() }?.let { ImageUtil.normalizeJpeg(it) }

    /** La clave vigente del grupo abierto y su versión. Si alguien salió, antes la rota. */
    private suspend fun groupKey(vid: String): Pair<ByteArray, Int>? {
        if (currentVaultId != vid) return null
        if (dek == null || (vault?.rekeyNeeded == true && !rotateKey())) refresh()
        return if (currentVaultId == vid) dek?.let { it to dekVersion } else null
    }

    /** Cifra y sube una foto con su miniatura. */
    private suspend fun put(vid: String, jpeg: ByteArray, key: Pair<ByteArray, Int>?): UploadResult {
        val (d, version) = key ?: return UploadResult.KEY_CHANGED
        val (code, body) = quiet { api.upload(vid, withContext(Dispatchers.Default) { Crypto.encryptPhoto(d, jpeg) }, version) } ?: return UploadResult.FAILED
        val r = Upload.result(code, body)
        // Si la miniatura no llega, la cuadrícula usa la foto entera: no es un fallo que enseñar.
        if (r == UploadResult.OK) quiet {
            withContext(Dispatchers.Default) { ImageUtil.thumbnail(jpeg)?.let { Crypto.encryptPhoto(d, it) } }
                ?.let { api.uploadThumb(vid, org.json.JSONObject(body).getString("itemId"), it, version) }
        }
        return r
    }

    /** Las fotos de la cámara pasan por un archivo temporal, sin cifrar: se borra en cuanto no hace falta. */
    private val cameraDir = File(ctx.cacheDir, "camera")
    private fun discard(photo: Uri) {
        if (photo.authority == "${ctx.packageName}.fileprovider") photo.lastPathSegment?.let { File(cameraDir, it).delete() }
    }
    init {   // los que dejó la app si el sistema la cerró a media subida
        cameraDir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 600_000L }?.forEach { it.delete() }
    }

    suspend fun confirm(id: String) { runCatching { api.confirm(currentVaultId, id) }; refresh() }
    suspend fun destroy(graceSeconds: Int) { runCatching { api.destroy(currentVaultId, graceSeconds) }; refresh() }
    suspend fun cancelDestroy() { runCatching { api.cancelDestroy(currentVaultId) }; refresh() }

    /** null si falla (sin conexión, por ejemplo), en vez de cerrar la app. */
    private suspend fun <T> quiet(call: suspend () -> T): T? =
        try { call() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }

    /** Descarga y descifra la foto entera. */
    suspend fun content(id: String): ByteArray? {
        plainCache[id]?.let { return it }
        val vid = currentVaultId
        val d = keyFor(items.firstOrNull { it.id == id }?.keyVersion ?: dekVersion) ?: return null
        val plain = decrypted(d, quiet { api.content(vid, id) }) ?: return null
        if (vid == currentVaultId) plainCache.put(id, plain)
        return plain
    }
    private suspend fun decrypted(key: ByteArray, blob: ByteArray?): ByteArray? =
        if (blob == null) null else withContext(Dispatchers.Default) { runCatching { Crypto.decryptPhoto(key, blob) }.getOrNull() }

    fun cachedThumb(id: String): android.graphics.Bitmap? = thumbs[id]
    private val loadingThumbs = Semaphore(4)   // no abrir muchas a la vez: las fotos sin miniatura pesan

    /** La foto en pequeño para la cuadrícula. Las subidas con una app anterior no tienen miniatura: se reduce la entera. */
    suspend fun thumb(item: Api.Item): android.graphics.Bitmap? = loadingThumbs.withPermit {
        thumbs[item.id] ?: run {
            val vid = currentVaultId
            val d = keyFor(item.keyVersion)
            suspend fun open(blob: ByteArray?) = decrypted(d!!, blob)?.let { withContext(Dispatchers.Default) { ImageUtil.decode(it, Thumb.SIDE) } }
            val bmp = if (d == null) null
                else (if (item.hasThumb) open(quiet { api.thumb(vid, item.id) }) else null) ?: open(quiet { api.content(vid, item.id) })
            if (bmp != null && vid == currentVaultId) thumbs.put(item.id, bmp)
            bmp
        }
    }

    suspend fun logout() {
        InviteLink.pending = null
        api.logout()
        forgetNews()
        resetSession()   // salir desde «Recupera el acceso» no debe dejar la cuenta atascada
    }
}

@Composable
fun AppRoot() {
    val context = LocalContext.current
    val state = remember { AppState(TokenStore(context), context.applicationContext) }
    LaunchedEffect(Unit) { state.restoreSession() }
    LaunchedEffect(state.loggedIn) { state.keepRestoreKey() }
    LaunchedEffect(state.loggedIn) { state.refresh() }   // al abrir la app y al entrar; aquí nadie lo cancela
    DisposableEffect(Unit) {
        val lifecycle = (context as? FragmentActivity)?.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> state.onBackground()
                Lifecycle.Event.ON_START -> state.onForeground()
                else -> {}
            }
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }

    when {
        state.restoring -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        !state.loggedIn && state.ssoNeedsBirthdate -> SsoBirthdateScreen(state)
        !state.loggedIn && state.pendingVerifyEmail != null -> VerifyScreen(state)
        !state.loggedIn && state.pendingPasswordResetEmail != null -> PasswordResetScreen(state)
        !state.loggedIn -> OnboardingScreen(state)
        !state.unlocked -> BiometricGateScreen(state)
        !state.termsOk -> TermsScreen(state)
        state.needsRecovery -> RestoreScreen(state)
        state.recoveryPhraseToShow != null && !state.recoverySnoozed -> RecoveryPhraseScreen(state, state.recoveryPhraseToShow!!)
        state.currentVaultId == null -> GroupsScreen(state)
        state.vault == null -> Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            CircularProgressIndicator()
            state.error?.let { ErrorText(it, Modifier.padding(top = 12.dp)) }
            TextButton(onClick = { state.error = null; state.leaveToGroups() }, modifier = Modifier.padding(top = 8.dp)) {
                Text(stringResource(R.string.back_to_groups))
            }
        }
        state.vault?.status == "pending_destroy" -> PendingDestroyScreen(state)
        else -> VaultScreen(state)
    }

    // Un enlace abierto no mete a nadie en un grupo: se pregunta, y solo cuando la cuenta está lista (sesión abierta,
    // desbloqueada, términos aceptados y la clave de la cuenta comprobada).
    val invite = InviteLink.pending
    if (invite != null && state.loggedIn && state.unlocked && state.termsOk && state.identityChecked && !state.needsRecovery &&
        (state.recoveryPhraseToShow == null || state.recoverySnoozed)) AlertDialog(
        onDismissRequest = { InviteLink.pending = null },
        title = { Text(stringResource(R.string.link_join_title)) },
        text = { Text(stringResource(R.string.link_join_text)) },
        confirmButton = {
            TextButton(onClick = { InviteLink.pending = null; state.appScope.launch { state.joinFromLink(invite) } }) {
                Text(stringResource(R.string.link_join_confirm))
            }
        },
        dismissButton = { TextButton(onClick = { InviteLink.pending = null }) { Text(stringResource(R.string.link_join_later)) } }
    )
}

/** Código de un enlace de invitación que se acaba de abrir. Solo en memoria: lleva la clave del grupo. */
object InviteLink {
    var pending by mutableStateOf<String?>(null)
}

class DateSlashTransformation : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val d = text.text.take(8)
        val out = buildString {
            for (i in d.indices) {
                append(d[i])
                if (i == 1 || i == 3) append('/')   // dd/mm/yyyy
            }
        }
        val mapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int = when {
                offset <= 1 -> offset
                offset <= 3 -> offset + 1
                offset <= 8 -> offset + 2
                else -> 10
            }
            override fun transformedToOriginal(offset: Int): Int = when {
                offset <= 2 -> offset
                offset <= 5 -> offset - 1
                offset <= 10 -> offset - 2
                else -> 8
            }
        }
        return TransformedText(AnnotatedString(out), mapping)
    }
}

fun isoFromDigits(digits: String): String? {
    if (digits.length != 8 || !digits.all { it.isDigit() }) return null
    val dd = digits.substring(0, 2).toInt()
    val mm = digits.substring(2, 4).toInt()
    val yyyy = digits.substring(4, 8).toInt()
    if (mm !in 1..12 || dd < 1 || yyyy < 1900) return null
    val daysInMonth = when (mm) {
        2 -> if (yyyy % 4 == 0 && (yyyy % 100 != 0 || yyyy % 400 == 0)) 29 else 28
        4, 6, 9, 11 -> 30
        else -> 31
    }
    if (dd > daysInMonth) return null
    return "%04d-%02d-%02d".format(yyyy, mm, dd)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BirthDateField(digits: String, onDigits: (String) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    // Campo de solo lectura: al tocarlo abre el calendario.
    Box(modifier) {
        OutlinedTextField(
            value = digits,
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.birth_label)) },
            colors = fieldColors(),
            placeholder = { Text(stringResource(R.string.birth_placeholder)) },
            trailingIcon = { Text("📅") },
            singleLine = true,
            visualTransformation = DateSlashTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        Box(Modifier.matchParentSize().clickable { open = true })
    }
    if (open) {
        val now = System.currentTimeMillis()
        val state = rememberDatePickerState(
            initialDisplayedMonthMillis = now - 30L * 365 * 86_400_000L,
            yearRange = 1900..java.util.Calendar.getInstance().get(java.util.Calendar.YEAR),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = Dates.isSelectable(utcTimeMillis, now)
            }
        )
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton(enabled = state.selectedDateMillis != null, onClick = {
                    state.selectedDateMillis?.let { onDigits(Dates.digitsFromUtcMillis(it)) }
                    open = false
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.cancel)) } }
        ) { DatePicker(state) }
    }
}

/** Marca un campo para el autofill del sistema (gestor de contraseñas por defecto). */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
fun Modifier.autofill(type: androidx.compose.ui.autofill.ContentType): Modifier =
    this.semantics { contentType = type }
