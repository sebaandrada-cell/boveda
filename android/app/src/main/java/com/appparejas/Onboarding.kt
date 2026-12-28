package com.appparejas

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.launch

/**
 * Onboarding.kt — Entrada a la app: bienvenida, crear cuenta e iniciar sesión.
 *
 * Tres pasos en una sola pantalla. Google va primero (un toque); el correo es la segunda opción.
 * Los elementos de desarrollador (prueba de conexión, URL del servidor) solo salen en debug.
 */
private enum class Step { WELCOME, REGISTER, LOGIN }

private val ButtonShape = RoundedCornerShape(20.dp)

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun OnboardingScreen(state: AppState) {
    // Al salir con éxito se confirma el formulario para que el gestor de contraseñas
    // (Chrome, Google, 1Password…) ofrezca guardar la cuenta.
    val ctx = LocalContext.current
    DisposableEffect(Unit) {
        onDispose { runCatching { ctx.getSystemService(android.view.autofill.AutofillManager::class.java)?.commit() } }
    }
    LaunchedEffect(Unit) { if (!state.connChecked) state.testConnection() }

    var step by remember { mutableStateOf(Step.WELCOME) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val goTo = { next: Step -> state.error = null; state.info = null; step = next }
    BackHandler(enabled = step != Step.WELCOME) { goTo(Step.WELCOME) }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp, vertical = 16.dp)) {
        ConnectionNotice(state)
        state.info?.let { InfoText(it) }
        when (step) {
            Step.WELCOME -> WelcomeStep(state, onEmail = { goTo(Step.REGISTER) }, onLogin = { goTo(Step.LOGIN) })
            Step.REGISTER -> RegisterStep(state, email, { email = it }, password, { password = it },
                onBack = { goTo(Step.WELCOME) }, onLogin = { goTo(Step.LOGIN) })
            Step.LOGIN -> LoginStep(state, email, { email = it }, password, { password = it },
                onBack = { goTo(Step.WELCOME) }, onRegister = { goTo(Step.REGISTER) })
        }
    }
}

/** En debug: el estado completo de la conexión. En release: solo si falla, con un texto comprensible. */
@Composable
private fun ConnectionNotice(state: AppState) {
    val info = state.connInfo ?: return
    val ok = info.startsWith("✓")
    if (!BuildConfig.DEBUG && (ok || !state.connChecked)) return
    Text(
        if (BuildConfig.DEBUG) info else stringResource(R.string.conn_failed),
        color = if (ok) androidx.compose.ui.graphics.Color(0xFF7BD389) else MaterialTheme.colorScheme.error,
        fontSize = 13.sp, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
    )
}

@Composable
private fun ColumnScope.WelcomeStep(state: AppState, onEmail: () -> Unit, onLogin: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        VaultLogo(doorSize = 120.dp)
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.app_name), fontSize = 36.sp, fontWeight = FontWeight.ExtraBold)
        Text(stringResource(R.string.welcome_tagline), color = cs.onSurfaceVariant, fontSize = 16.sp, lineHeight = 24.sp,
            textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp, start = 12.dp, end = 12.dp))
    }
    if (InviteLink.pending != null) InfoText(stringResource(R.string.link_welcome))
    state.error?.let { ErrorText(it) }
    GoogleButton(state)
    OutlinedButton(onClick = onEmail, shape = ButtonShape, border = outlinedBorder(),
        modifier = Modifier.fillMaxWidth().height(54.dp)) {
        Text(stringResource(R.string.create_with_email), fontWeight = FontWeight.Bold, fontSize = 16.sp)
    }
    TextButton(onClick = onLogin, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp)) {
        Text(stringResource(R.string.have_account), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    }
    Text(stringResource(R.string.adults_only), color = cs.onSurfaceVariant, fontSize = 12.sp,
        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
    if (BuildConfig.DEBUG) DebugFooter(state)
}

@Composable
private fun GoogleButton(state: AppState) {
    val scope = rememberCoroutineScope()
    val activity = LocalContext.current as? FragmentActivity
    var busy by remember { mutableStateOf(false) }
    Button(
        onClick = {
            val act = activity ?: return@Button
            busy = true; state.error = null
            GoogleSignInHelper.signIn(act) { token, err ->
                busy = false
                if (token != null) scope.launch { state.ssoLogin("google", token) }
                else if (err != null) state.error = err   // err == null: la persona canceló, sin mensaje
            }
        },
        enabled = !busy && activity != null, shape = ButtonShape,
        modifier = Modifier.fillMaxWidth().height(54.dp)
    ) { Text(stringResource(R.string.continue_google), fontWeight = FontWeight.Bold, fontSize = 16.sp) }
    Spacer(Modifier.height(12.dp))
}

/** Solo debug: probar el servidor y ver qué URL y versión lleva este build. */
@Composable
private fun ColumnScope.DebugFooter(state: AppState) {
    val scope = rememberCoroutineScope()
    TextButton(onClick = { scope.launch { state.testConnection() } }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
        Text("Test server connection")
    }
    Text("v${BuildConfig.VERSION_NAME}  ·  ${BuildConfig.BASE_URL}", color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun ColumnScope.RegisterStep(
    state: AppState, email: String, onEmail: (String) -> Unit, password: String, onPassword: (String) -> Unit,
    onBack: () -> Unit, onLogin: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var birth by remember { mutableStateOf("") }
    val birthIso = isoFromDigits(birth)
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        BackRow(onBack)
        Text(stringResource(R.string.create_account_title), fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
        Text(stringResource(R.string.create_account_hint), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp,
            modifier = Modifier.padding(top = 6.dp, bottom = 10.dp))
        OutlinedTextField(name, { name = it.take(Names.MAX) }, label = { Text(stringResource(R.string.field_name)) },
            singleLine = true, colors = fieldColors(), modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
        EmailField(email, onEmail)
        PasswordField(password, onPassword, newPassword = true, helper = stringResource(R.string.password_min))
        BirthDateField(birth, { birth = it }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
        Text(stringResource(R.string.adults_hint), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
            modifier = Modifier.padding(start = 16.dp, top = 4.dp))
        state.error?.let { ErrorText(it) }
    }
    Button(
        onClick = { scope.launch { state.register(email, password, birthIso!!, name) } },
        enabled = email.isNotBlank() && password.length >= 8 && birthIso != null && name.isNotBlank(),
        shape = ButtonShape, modifier = Modifier.fillMaxWidth().height(54.dp)
    ) { Text(stringResource(R.string.btn_create), fontWeight = FontWeight.Bold, fontSize = 16.sp) }
    TextButton(onClick = onLogin, modifier = Modifier.align(Alignment.CenterHorizontally)) {
        Text(stringResource(R.string.have_account), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    }
}

@Composable
private fun ColumnScope.LoginStep(
    state: AppState, email: String, onEmail: (String) -> Unit, password: String, onPassword: (String) -> Unit,
    onBack: () -> Unit, onRegister: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val needEmail = stringResource(R.string.enter_email_recover)
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        BackRow(onBack)
        Text(stringResource(R.string.login_title), fontSize = 30.sp, fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.padding(bottom = 10.dp))
        EmailField(email, onEmail)
        PasswordField(password, onPassword, newPassword = false, helper = null)
        TextButton(onClick = { scope.launch { if (email.isNotBlank()) state.requestPasswordReset(email) else state.error = needEmail } }) {
            Text(stringResource(R.string.forgot_password), fontSize = 15.sp)
        }
        state.error?.let { ErrorText(it) }
    }
    Button(
        onClick = { scope.launch { state.login(email, password) } },
        enabled = email.isNotBlank() && password.isNotBlank(),
        shape = ButtonShape, modifier = Modifier.fillMaxWidth().height(54.dp)
    ) { Text(stringResource(R.string.btn_login), fontWeight = FontWeight.Bold, fontSize = 16.sp) }
    TextButton(onClick = onRegister, modifier = Modifier.align(Alignment.CenterHorizontally)) {
        Text(stringResource(R.string.need_account), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    }
}

@Composable
private fun BackRow(onBack: () -> Unit) {
    TextButton(onClick = onBack) { Text("←  " + stringResource(R.string.back), fontSize = 15.sp) }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun EmailField(value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, label = { Text(stringResource(R.string.field_email)) }, singleLine = true,
        colors = fieldColors(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp).autofill(ContentType.EmailAddress))
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun PasswordField(value: String, onChange: (String) -> Unit, newPassword: Boolean, helper: String?,
                  label: String = stringResource(R.string.field_password)) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value, onChange, label = { Text(label) }, singleLine = true,
        colors = fieldColors(),
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = {
            TextButton(onClick = { visible = !visible }) {
                Text(stringResource(if (visible) R.string.hide else R.string.show), fontSize = 14.sp)
            }
        },
        supportingText = helper?.let { { Text(it) } },
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
            .autofill(if (newPassword) ContentType.NewPassword else ContentType.Password)
    )
}
