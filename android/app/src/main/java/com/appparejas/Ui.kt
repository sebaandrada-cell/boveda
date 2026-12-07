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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
    private var dek: ByteArray? = null                      // current group DEK (E2EE; never persisted)
    // Memory cache for decrypted photos (key = item id). Only in RAM, never to disk;
    // cleared when changing group or logging out. Avoids re-downloading and re-decrypting while scrolling.
    private val plainCache = HashMap<String, ByteArray>()

    // E2EE Recovery
    var recoveryPhraseToShow by mutableStateOf<String?>(null)   // shown ONCE after creating the account
    var needsRecovery by mutableStateOf(false)                  // new device: enter the phrase
    private var cachedWrappedPrivateKey: String? = null

    suspend fun refresh() {
        if (!loggedIn || needsRecovery) return
        try {
            vaults = api.listVaults()
            val id = currentVaultId
            if (id == null || vaults.none { it.id == id }) {
                currentVaultId = null; dek = null; vault = null; waitingForKey = false; pendingMembers = emptyList()
                return
            }
            val r = api.vault(id)
            r.me?.let { myUserId = it }
            vault = r.vault; items = r.items; alerts = r.alerts; members = r.memberNames; myName = r.myName
            if (vault?.status == "destroyed") { currentVaultId = null; vault = null; dek = null; waitingForKey = false; return }
            syncKeys()
            waitingForKey = dek == null
        } catch (e: Exception) { /* retry later */ }
    }

    suspend fun createGroup(name: String) {
        try {
            val (vid, code) = api.createVault(name)
            currentVaultId = vid
            val newDek = Crypto.newDEK()
            myUserId?.let { api.postVaultKey(vid, it, Crypto.seal(newDek, Crypto.myPublicKeyB64(store))) }
            dek = newDek
            inviteCode = fullInviteCode(vid, code, newDek)
            refresh()
        } catch (e: Exception) { error = s(R.string.err_create_group, networkMessage(ctx, e)) }
    }

    /** Código para compartir: el corto + el secreto que abre la clave del grupo. Sube la clave envuelta si falta. */
    private suspend fun fullInviteCode(vid: String, id: String, d: ByteArray?): String {
        if (d == null) return id                         // sin clave todavía: código corto de siempre
        val secret = InviteKey.secretFor(d, id)
        runCatching { api.postInviteKey(vid, id, InviteKey.wrap(d, secret, id)) }
        return InviteKey.fullCode(id, secret)
    }

    suspend fun joinGroup(raw: String) {
        error = null
        val parsed = InviteKey.parse(raw)
        if (parsed == null) { error = s(R.string.join_err_incomplete); return }
        val (http, blob) = try { api.getInviteKey(parsed.id) } catch (e: Exception) { Pair(-1, null) }
        when (val plan = InviteKey.plan(raw, http, blob)) {
            JoinPlan.BadFormat -> error = s(R.string.join_err_incomplete)
            JoinPlan.UnknownCode -> error = s(R.string.join_err_unknown)
            JoinPlan.WrongSecret -> error = s(R.string.join_err_secret)
            JoinPlan.Network -> error = s(R.string.join_err_network)
            is JoinPlan.Legacy -> accept(plan.id, null)
            is JoinPlan.WithKey -> accept(plan.id, plan.dek)
        }
    }

    private suspend fun accept(id: String, key: ByteArray?) {
        try {
            val vid = api.accept(id) ?: run { error = s(R.string.join_err_rejected); return }
            currentVaultId = vid; dek = key
            val me = myUserId ?: api.myUserId
            if (key != null && me != null) {
                // Con la clave en mano me la guardo yo mismo: nadie más tiene que abrir la app.
                runCatching { api.postVaultKey(vid, me, Crypto.seal(key, Crypto.myPublicKeyB64(store))) }
            }
            refresh()
        } catch (e: Exception) { error = s(R.string.join_err_rejected) }
    }
    suspend fun enterGroup(id: String) { currentVaultId = id; dek = null; plainCache.clear(); inviteCode = null; inviteError = null; refresh() }
    fun leaveToGroups() { currentVaultId = null; dek = null; plainCache.clear(); inviteCode = null; inviteError = null; vault = null }
    var inviteError by mutableStateOf<String?>(null)
    suspend fun showInviteCode() {
        val vid = currentVaultId ?: return
        val (code, http) = api.getVaultInviteResult(vid)
        inviteCode = code?.let { fullInviteCode(vid, it, dek) }
        inviteError = (Invite.error(http) ?: if (code == null) InviteError.NETWORK else null)?.let { s(it.res()) }
    }

    // Email verification: after registration, backend sends a code by email that must be
    // confirmed before issuing tokens. pendingVerifyEmail != null → code screen.
    var pendingVerifyEmail by mutableStateOf<String?>(null)
    var pendingPasswordResetEmail by mutableStateOf<String?>(null)

    // Verification code to show on screen when backend couldn't send the email.
    var verifyDevCode by mutableStateOf<String?>(null)

    suspend fun saveName(n: String) {
        val c = Names.clean(n); if (c.isEmpty()) return
        runCatching { api.setName(c) }.onSuccess { myName = c }; refresh()
    }

    suspend fun register(email: String, password: String, birthDate: String, name: String = "") {
        val pub = Crypto.myPublicKeyB64(store)
        val dc: String?
        try {
            // La clave privada no se sube envuelta con la contraseña: solo con la frase de recuperación.
            dc = api.register(email, password, birthDate, pub, Names.clean(name))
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
        verifyDevCode = dc          // if email failed, show code on screen
        pendingVerifyEmail = email
    }

    suspend fun verifyEmail(code: String) {
        val email = pendingVerifyEmail ?: return
        if (api.verify(email, code.trim())) {
            pendingVerifyEmail = null; verifyDevCode = null; error = null; info = null
            myUserId = api.myUserId; loggedIn = store.access != null; unlocked = true
            syncIdentity(); refresh()
        } else {
            info = null; error = s(R.string.err_code_invalid)
        }
    }
    suspend fun resendVerify() {
        pendingVerifyEmail?.let { verifyDevCode = api.resend(it); error = null; info = s(R.string.code_resent) }
    }
    fun cancelVerify() { pendingVerifyEmail = null; verifyDevCode = null; error = null; info = null }

    suspend fun deleteAccount() {
        runCatching { api.deleteAccount() }
        store.clear()
        dek = null; loggedIn = false; unlocked = true; myUserId = null
        vaults = emptyList(); currentVaultId = null; inviteCode = null; vault = null; items = emptyList()
        error = null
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
            "ok" -> { myUserId = api.myUserId; loggedIn = store.access != null; unlocked = true; pendingSso = null; ssoNeedsBirthdate = false; syncIdentity(); refresh() }
            "birthdate" -> { pendingSso = provider to idToken; ssoNeedsBirthdate = true }
            else -> {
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
                    verifyDevCode = api.resend(email); pendingVerifyEmail = email
                    s(R.string.login_err_unverified)
                }
                body.contains("invalid_credentials") -> s(R.string.login_err_credentials)
                else -> s(R.string.login_err_generic, if (body.isBlank()) s(R.string.net_generic) else s(R.string.google_detail, body.take(160)))
            }
            return
        }
        // La contraseña no abre ninguna clave. Si este móvil no tiene la clave privada de la cuenta,
        // syncIdentity lo detecta y pide la frase de recuperación.
        myUserId = api.myUserId; loggedIn = store.access != null
        syncIdentity(); refresh()
    }

    var resetDevCode by mutableStateOf<String?>(null)

    suspend fun requestPasswordReset(email: String) {
        pendingPasswordResetEmail = email
        resetDevCode = api.passwordResetRequest(email)
        error = null; info = null
    }

    suspend fun confirmPasswordReset(code: String, newPw: String) {
        val email = pendingPasswordResetEmail ?: return
        if (api.passwordResetConfirm(email, code, newPw)) {
            pendingPasswordResetEmail = null; resetDevCode = null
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

    private suspend fun syncIdentity() {
        val rec = runCatching { api.getRecovery() }.getOrNull() ?: return
        cachedWrappedPrivateKey = rec.wrappedPrivateKey
        val myPub = Crypto.myPublicKeyB64(store)
        if (rec.publicKey != null && rec.publicKey != myPub) { needsRecovery = true; return }
        if (rec.wrappedPrivateKey == null) {
            val secret = Crypto.newRecoverySecret()
            api.postRecovery(Crypto.wrapPrivateKey(store, secret))
            recoveryPhraseToShow = Base64.encodeToString(secret, Base64.NO_WRAP)
        }
    }

    suspend fun restore(phraseBase64: String) {
        val secret = runCatching { Base64.decode(phraseBase64, Base64.NO_WRAP) }.getOrNull()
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
        if (dek == null) {
            api.getMyWrappedDek(vid)?.let { dek = try { Crypto.open(it, store) } catch (e: Exception) { null } }
        }
        if (dek == null) { pendingMembers = emptyList(); return }
        val members = runCatching { api.getMembers(vid) }.getOrNull() ?: return
        pendingMembers = KeyShare.recipients(myUserId, members.map { KeyCandidate(it.userId, it.hasKey, it.publicKey != null) })
    }

    /** Da la clave del grupo a UN integrante, solo cuando alguien del grupo lo aprueba a mano. */
    suspend fun grantKey(userId: String) {
        val vid = currentVaultId ?: return
        val d = dek ?: return
        val m = runCatching { api.getMembers(vid) }.getOrNull()?.firstOrNull { it.userId == userId && !it.hasKey } ?: return
        val pub = m.publicKey ?: return
        runCatching { api.postVaultKey(vid, userId, Crypto.seal(d, pub)) }
            .onFailure { error = s(R.string.key_grant_failed) }
        refresh()
    }

    suspend fun upload(jpeg: ByteArray) {
        val d = dek ?: run { error = s(R.string.waiting_key_short); return }
        api.upload(currentVaultId, Crypto.encryptPhoto(d, jpeg)); refresh()
    }
    suspend fun confirm(id: String) { runCatching { api.confirm(currentVaultId, id) }; refresh() }
    suspend fun destroy(graceSeconds: Int) { runCatching { api.destroy(currentVaultId, graceSeconds) }; refresh() }
    suspend fun cancelDestroy() { runCatching { api.cancelDestroy(currentVaultId) }; refresh() }

    suspend fun content(id: String): ByteArray? {
        plainCache[id]?.let { return it }
        val d = dek ?: return null
        val blob = api.content(currentVaultId, id) ?: return null
        val plain = runCatching { Crypto.decryptPhoto(d, blob) }.getOrNull()
        if (plain != null) plainCache[id] = plain
        return plain
    }

    suspend fun logout() {
        api.logout(); dek = null; plainCache.clear(); loggedIn = false; unlocked = true; vaults = emptyList(); currentVaultId = null; inviteCode = null; vault = null; items = emptyList()
        needsRecovery = false; error = null; info = null   // salir desde «Recupera el acceso» no debe dejar la cuenta atascada
    }
}

@Composable
fun AppRoot() {
    val context = LocalContext.current
    val state = remember { AppState(TokenStore(context), context.applicationContext) }
    LaunchedEffect(state.loggedIn) { state.refresh() }

    when {
        !state.loggedIn && state.ssoNeedsBirthdate -> SsoBirthdateScreen(state)
        !state.loggedIn && state.pendingVerifyEmail != null -> VerifyScreen(state)
        !state.loggedIn && state.pendingPasswordResetEmail != null -> PasswordResetScreen(state)
        !state.loggedIn -> OnboardingScreen(state)
        !state.unlocked -> BiometricGateScreen(state)
        state.needsRecovery -> RestoreScreen(state)
        state.recoveryPhraseToShow != null -> RecoveryPhraseScreen(state, state.recoveryPhraseToShow!!)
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
        (state.vault?.memberCount ?: 0) < 2 -> InviteScreen(state)
        else -> VaultScreen(state)
    }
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
