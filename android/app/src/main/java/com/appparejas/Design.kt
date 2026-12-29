package com.appparejas

import kotlinx.coroutines.launch

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

/** Piezas visuales reutilizables del rediseño 0.16.0 (sin lógica de negocio). */

@Composable
fun GroupCard(name: String, subtitle: String, news: String? = null, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(onClick = onClick, shape = RoundedCornerShape(24.dp), color = cs.surface,
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(cs.surfaceVariant),
                contentAlignment = Alignment.Center) {
                Text(name.trim().take(1).uppercase().ifEmpty { "G" }, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(name, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text(subtitle, fontSize = 13.5.sp, color = cs.onSurfaceVariant)
            }
            if (news != null) Text(news, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = cs.primary,
                modifier = Modifier.padding(horizontal = 10.dp))
            Text("›", fontSize = 24.sp, color = cs.onSurfaceVariant)
        }
    }
}

/** Una franja de estado, redondeada, con acción opcional. */
@Composable
fun StatusStrip(text: String, container: Color, content: Color,
                actionLabel: String? = null, modifier: Modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                onAction: (() -> Unit)? = null) {
    Surface(color = container, shape = RoundedCornerShape(18.dp), modifier = modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, top = 2.dp, bottom = 2.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, color = content, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f).padding(vertical = 10.dp))
            if (actionLabel != null && onAction != null) {
                TextButton(onClick = onAction) { Text(actionLabel, color = content, fontWeight = FontWeight.Bold) }
            }
        }
    }
}

/** Pantalla de espera de la clave del grupo (entrar sin que nadie te la haya pasado todavía). */
@Composable
fun WaitingForKey(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val warm = Color(0xFFF2C265)
    val nudge = stringResource(R.string.waiting_key_nudge)
    val chooser = stringResource(R.string.ask_someone_title)
    Column(modifier.fillMaxWidth().padding(horizontal = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(92.dp).clip(CircleShape).background(Color(0xFF2D2612)), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(40.dp), color = warm, strokeWidth = 3.dp)
        }
        Spacer(Modifier.height(18.dp))
        Text(stringResource(R.string.waiting_key_title), fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.waiting_key_body), fontSize = 15.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        Spacer(Modifier.height(20.dp))
        FilledTonalButton(onClick = {
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "text/plain"; putExtra(android.content.Intent.EXTRA_TEXT, nudge)
            }
            ctx.startActivity(android.content.Intent.createChooser(send, chooser))
        }, shape = RoundedCornerShape(18.dp), modifier = Modifier.height(50.dp)) {
            Text(stringResource(R.string.waiting_key_ask), fontWeight = FontWeight.Bold)
        }
    }
}

/** Hoja inferior para invitar: QR, enlace y código (o el motivo por el que no hay código). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InviteSheet(state: AppState) {
    val cs = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = { state.inviteCode = null; state.inviteError = null },
        containerColor = cs.surface, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.invite_sheet_title), fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
            val code = state.inviteCode
            if (code != null) {
                val link = InviteKey.link(code)
                Text(stringResource(if (link != null) R.string.invite_sheet_body else R.string.invite_sheet_body_short) + " " +
                    inviteExpiry(LocalContext.current, state.inviteExpiresAt), color = cs.onSurfaceVariant, fontSize = 14.5.sp, lineHeight = 21.sp)
                if (link != null) QrCode(link, Modifier.align(Alignment.CenterHorizontally))
                InviteActions(code, state.inviteExpiresAt)
                InviteCodeBox(code, cs.background)
                // Anular: el código deja de valer al momento (por si se mandó a quien no era).
                TextButton(onClick = { state.appScope.launch { state.revokeInvite() } }) {
                    Text(stringResource(R.string.invite_revoke), color = cs.error, fontWeight = FontWeight.SemiBold)
                }
                Text(stringResource(R.string.invite_revoke_hint), color = cs.onSurfaceVariant, fontSize = 13.sp, lineHeight = 18.sp)
            } else {
                state.inviteError?.let { Text(it, color = cs.error, fontSize = 15.sp) }
            }
        }
    }
}

/**
 * Borde de los campos de texto. El `outline` del tema (#33404A) da 1,79:1 sobre el fondo y
 * WCAG pide 3:1 para componentes de interfaz; este da 3,47:1.
 */
val FieldBorder = Color(0xFF5C6B76)

@Composable
fun fieldColors() = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = FieldBorder)

@Composable
fun outlinedBorder() = BorderStroke(1.5.dp, FieldBorder)

/**
 * Logotipo: la bóveda neón del icono de la app (`logo_boveda.png`, con esquinas transparentes).
 * [doorSize] es el ancho de la bóveda dentro del dibujo; el dibujo completo mide 1,3 veces más.
 */
@Composable
fun VaultLogo(doorSize: Dp, modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(R.drawable.logo_boveda),
        contentDescription = null,   // decorativo: el nombre de la app va escrito al lado
        modifier = modifier.size(doorSize * 1.3f)
    )
}

/** Mensaje de error de un formulario. El lector de pantalla lo anuncia al aparecer. */
@Composable
fun ErrorText(text: String, modifier: Modifier = Modifier) {
    Text(text, color = MaterialTheme.colorScheme.error, fontSize = 14.sp,
        modifier = modifier.fillMaxWidth().padding(vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
}

/** Forma de los botones de acción, la misma que en la bienvenida y en los grupos. */
val PillShape = RoundedCornerShape(20.dp)

/**
 * Armazón de las pantallas de un solo paso (verificar correo, contraseña nueva, recuperación…):
 * título grande arriba, contenido que se desplaza y botones fijos abajo, al alcance del pulgar.
 * Es la misma estructura que «Crear cuenta». Con [onBack] sale la flecha de volver, y el botón
 * Atrás del teléfono hace lo mismo.
 */
@Composable
fun FormScreen(
    title: String, body: String? = null, onBack: (() -> Unit)? = null, logo: Boolean = false,
    actions: @Composable ColumnScope.() -> Unit, content: @Composable ColumnScope.() -> Unit,
) {
    if (onBack != null) BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp, vertical = 16.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            if (onBack != null) TextButton(onClick = onBack) { Text("←  " + stringResource(R.string.back), fontSize = 15.sp) }
            else Spacer(Modifier.height(32.dp))
            if (logo) VaultLogo(doorSize = 52.dp, modifier = Modifier.padding(bottom = 8.dp))
            Text(title, fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.ExtraBold)
            if (body != null) Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp, lineHeight = 22.sp,
                modifier = Modifier.padding(top = 6.dp, bottom = 10.dp))
            content()
        }
        actions()
    }
}

/** Botón principal de una pantalla: uno solo, ancho completo. */
@Composable
fun PrimaryButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, shape = PillShape, modifier = Modifier.fillMaxWidth().height(54.dp)) {
        Text(text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
    }
}

/** Aviso neutro de un formulario (código reenviado, contraseña cambiada). Se anuncia al aparecer. */
@Composable
fun InfoText(text: String, modifier: Modifier = Modifier) {
    Text(text, color = MaterialTheme.colorScheme.primary, fontSize = 14.sp,
        modifier = modifier.fillMaxWidth().padding(vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
}

/** Campo para el código de 6 cifras que llega por correo. */
@Composable
fun CodeField(value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value, { onChange(it.filter { c -> c.isDigit() }.take(6)) },
        label = { Text(stringResource(R.string.field_code)) }, singleLine = true, colors = fieldColors(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
}

/** Caja para un texto que hay que leer o copiar tal cual (código de recuperación, código de prueba). */
@Composable
fun MonoBox(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurface) {
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, modifier = modifier.fillMaxWidth()) {
        Text(text, color = color, fontFamily = FontFamily.Monospace, fontSize = 17.sp, lineHeight = 26.sp,
            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.padding(18.dp))
    }
}

/** El código de invitación, grande y partido en grupos de cuatro para poder dictarlo. */
@Composable
fun InviteCodeBox(code: String, container: Color) {
    val long = code.length > 8
    Surface(shape = RoundedCornerShape(22.dp), color = container, modifier = Modifier.fillMaxWidth()) {
        Text(Invite.display(code), fontSize = if (long) 26.sp else 38.sp, lineHeight = if (long) 36.sp else 44.sp,
            fontWeight = FontWeight.ExtraBold, fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center,
            modifier = Modifier.padding(vertical = 16.dp))
    }
}

/** Abre el menú de compartir de Android con la invitación. */
fun shareInvite(ctx: android.content.Context, code: String, expiresAt: Long?) {
    val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
        type = "text/plain"; putExtra(android.content.Intent.EXTRA_TEXT, inviteMessage(ctx, code, expiresAt))
    }
    ctx.startActivity(android.content.Intent.createChooser(send, ctx.getString(R.string.share_code_title)))
}

/** Copia un código que da acceso a algo: Android 13+ no lo enseña en el aviso de «copiado». */
fun copySecret(ctx: android.content.Context, label: String, text: String) {
    val clip = android.content.ClipData.newPlainText(label, text)
    clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    ctx.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(clip)
    android.widget.Toast.makeText(ctx, label, android.widget.Toast.LENGTH_SHORT).show()
}

/** QR negro sobre blanco, con su margen: así lo leen bien las cámaras aunque la app sea oscura. */
@Composable
fun QrCode(text: String, modifier: Modifier = Modifier) {
    val image = remember(text) {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 4))
        val px = IntArray(m.width * m.height) { if (m.get(it % m.width, it / m.width)) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
        android.graphics.Bitmap.createBitmap(px, m.width, m.height, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    Image(image, contentDescription = stringResource(R.string.invite_qr_desc), filterQuality = FilterQuality.None,
        modifier = modifier.size(216.dp).clip(RoundedCornerShape(12.dp)))
}

/** Botones Enviar / Copiar de la invitación. */
@Composable
fun InviteActions(code: String, expiresAt: Long?) {
    val ctx = LocalContext.current
    val copied = stringResource(R.string.code_copied)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(onClick = { shareInvite(ctx, code, expiresAt) }, shape = PillShape, modifier = Modifier.weight(1f).height(56.dp)) {
            Text(stringResource(R.string.invite_send_short), fontWeight = FontWeight.ExtraBold)
        }
        FilledTonalButton(onClick = { copySecret(ctx, copied, code) }, shape = PillShape, modifier = Modifier.weight(1f).height(56.dp)) {
            Text(stringResource(R.string.copy_code), fontWeight = FontWeight.Bold)
        }
    }
}

/** Botón de una acción que borra: borde y texto en el color de error, nunca relleno. */
@Composable
fun DangerButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val err = MaterialTheme.colorScheme.error
    OutlinedButton(onClick = onClick, shape = PillShape, border = BorderStroke(1.5.dp, err),
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp)) {
        Text(text, color = err, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}
