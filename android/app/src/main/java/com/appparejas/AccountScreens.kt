package com.appparejas

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.launch

/**
 * AccountScreens.kt — Pantallas de cuenta de un solo paso: verificar el correo, contraseña nueva,
 * desbloqueo, fecha de nacimiento tras entrar con Google y código de recuperación.
 * Todas usan FormScreen (Design.kt): título arriba, contenido en medio, botón principal abajo.
 */

@Composable
fun VerifyScreen(state: AppState) {
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    FormScreen(
        title = stringResource(R.string.verify_title),
        body = stringResource(R.string.verify_body, state.pendingVerifyEmail ?: ""),
        onBack = { state.cancelVerify() },
        actions = {
            PrimaryButton(stringResource(R.string.btn_verify), enabled = code.length >= 4) { scope.launch { state.verifyEmail(code) } }
            TextButton(onClick = { scope.launch { state.resendVerify() } }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(stringResource(R.string.resend_code), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            }
        }
    ) {
        Text(stringResource(R.string.verify_spam_hint), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        CodeField(code) { code = it }
        state.info?.let { InfoText(it) }
        state.error?.let { ErrorText(it) }
    }
}

@Composable
fun PasswordResetScreen(state: AppState) {
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var newPw by remember { mutableStateOf("") }
    FormScreen(
        title = stringResource(R.string.reset_title),
        body = stringResource(R.string.reset_body, state.pendingPasswordResetEmail ?: ""),
        onBack = { state.pendingPasswordResetEmail = null; state.error = null },
        actions = {
            PrimaryButton(stringResource(R.string.btn_change_password), enabled = code.length >= 4 && newPw.length >= 8) {
                scope.launch { state.confirmPasswordReset(code, newPw) }
            }
        }
    ) {
        Text(stringResource(R.string.verify_spam_hint), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        CodeField(code) { code = it }
        PasswordField(newPw, { newPw = it }, newPassword = true, helper = stringResource(R.string.password_min),
            label = stringResource(R.string.field_new_password))
        state.error?.let { ErrorText(it) }
    }
}

@Composable
fun BiometricGateScreen(state: AppState) {
    val activity = LocalContext.current as? FragmentActivity
    val ask = { activity?.let { Biometric.prompt(it) { ok -> if (ok) state.unlocked = true } }; Unit }
    LaunchedEffect(Unit) { ask() }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp, vertical = 16.dp)) {
        Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            VaultLogo(doorSize = 96.dp)
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.unlock_title, stringResource(R.string.app_name)), fontSize = 28.sp, lineHeight = 34.sp,
                fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
            Text(stringResource(R.string.unlock_body), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp,
                lineHeight = 22.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 10.dp, start = 12.dp, end = 12.dp))
        }
        PrimaryButton(stringResource(R.string.btn_unlock)) { ask() }
        Spacer(Modifier.height(12.dp))
    }
}

/** Términos de uso. Sale al entrar por primera vez, a quien ya tenía cuenta y cada vez que cambian. */
@Composable
fun TermsScreen(state: AppState) {
    val scope = rememberCoroutineScope()
    val links = LocalUriHandler.current
    var busy by remember { mutableStateOf(false) }
    val termsUrl = BuildConfig.BASE_URL + stringResource(R.string.terms_path)
    val privacyUrl = BuildConfig.BASE_URL + stringResource(R.string.privacy_path)
    FormScreen(
        title = stringResource(R.string.terms_title),
        body = stringResource(R.string.terms_body),
        logo = true,
        actions = {
            state.error?.let { ErrorText(it) }
            Text(stringResource(R.string.terms_agree_note), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp,
                lineHeight = 18.sp, modifier = Modifier.padding(bottom = 10.dp))
            PrimaryButton(stringResource(R.string.terms_accept), enabled = !busy) {
                scope.launch { busy = true; try { state.acceptTerms() } finally { busy = false } }
            }
            TextButton(onClick = { state.appScope.launch { state.logout() } }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(stringResource(R.string.terms_decline), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            }
        }
    ) {
        listOf(R.string.terms_rule_age, R.string.terms_rule_minors, R.string.terms_rule_consent, R.string.terms_rule_abuse,
            R.string.terms_rule_report).forEach {
            Text("•  " + stringResource(it), fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.padding(vertical = 5.dp))
        }
        TextButton(onClick = { runCatching { links.openUri(termsUrl) } }, modifier = Modifier.padding(top = 8.dp)) {
            Text(stringResource(R.string.terms_read), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        }
        TextButton(onClick = { runCatching { links.openUri(privacyUrl) } }) {
            Text(stringResource(R.string.privacy_read), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        }
    }
}

@Composable
fun SsoBirthdateScreen(state: AppState) {
    val scope = rememberCoroutineScope()
    var birth by remember { mutableStateOf("") }
    val birthIso = isoFromDigits(birth)
    FormScreen(
        title = stringResource(R.string.sso_birth_title),
        body = stringResource(R.string.sso_birth_body),
        onBack = { state.cancelSso() },
        actions = {
            PrimaryButton(stringResource(R.string.continue_btn), enabled = birthIso != null) {
                birthIso?.let { scope.launch { state.completeSso(it) } }
            }
        }
    ) {
        BirthDateField(birth, { birth = it }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
        state.error?.let { ErrorText(it) }
    }
}

@Composable
fun RestoreScreen(state: AppState) {
    val scope = rememberCoroutineScope()
    var phrase by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    FormScreen(
        title = stringResource(R.string.restore_title),
        body = stringResource(R.string.restore_body),
        logo = true,
        actions = {
            PrimaryButton(stringResource(R.string.btn_restore), enabled = phrase.isNotBlank()) { scope.launch { state.restore(phrase.trim()) } }
            // Sin el código no se puede seguir: al menos se puede salir y entrar con otra cuenta.
            TextButton(onClick = { state.appScope.launch { state.logout() } }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(stringResource(R.string.logout), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            }
            // Quien perdió el código puede empezar de cero con el mismo correo.
            TextButton(onClick = { confirmDelete = true }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(stringResource(R.string.restore_no_code), color = MaterialTheme.colorScheme.error, fontSize = 15.sp)
            }
        }
    ) {
        OutlinedTextField(phrase, { phrase = it }, label = { Text(stringResource(R.string.field_recovery_code)) },
            colors = fieldColors(), modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
        state.error?.let { ErrorText(it) }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(stringResource(R.string.delete_title)) },
        text = { Text(stringResource(R.string.restore_no_code_text) + "\n\n" + stringResource(R.string.delete_text)) },
        confirmButton = {
            TextButton(onClick = { confirmDelete = false; state.appScope.launch { state.deleteAccount() } }) {
                Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } }
    )
}

/** El código de recuperación, recién creado o sin guardar todavía. */
@Composable
fun RecoveryPhraseScreen(state: AppState, phrase: String) {
    val ctx = LocalContext.current
    val activity = ctx as? FragmentActivity
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val copied = stringResource(R.string.code_copied)
    val saved = stringResource(R.string.recovery_manager_saved)
    val entry = stringResource(R.string.recovery_manager_name)
    FormScreen(
        title = stringResource(R.string.recovery_title),
        body = stringResource(R.string.recovery_body),
        logo = true,
        actions = {
            PrimaryButton(stringResource(R.string.recovery_manager), enabled = !busy && activity != null) {
                state.appScope.launch {
                    busy = true; failed = false
                    val name = entry + " " + java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.ROOT).format(java.util.Date())
                    try {
                        when (RecoverySaver.save(activity!!, name, phrase)) {
                            RecoverySaver.Result.SAVED -> {
                                android.widget.Toast.makeText(ctx, saved, android.widget.Toast.LENGTH_LONG).show()
                                state.recoverySaved()
                            }
                            RecoverySaver.Result.CANCELLED -> {}
                            RecoverySaver.Result.FAILED -> failed = true
                        }
                    } finally { busy = false }
                }
            }
            TextButton(onClick = { state.recoverySaved() }, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp)) {
                Text(stringResource(R.string.recovery_written), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            }
            TextButton(onClick = { state.snoozeRecovery() }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(stringResource(R.string.recovery_later), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
            }
        }
    ) {
        MonoBox(RecoveryText.display(phrase), Modifier.padding(top = 8.dp))
        FilledTonalButton(onClick = { copySecret(ctx, copied, phrase) }, shape = PillShape,
            modifier = Modifier.padding(top = 10.dp).align(Alignment.CenterHorizontally)) {
            Text(stringResource(R.string.copy_code), fontWeight = FontWeight.Bold)
        }
        if (failed) ErrorText(stringResource(R.string.recovery_manager_failed))
    }
}
