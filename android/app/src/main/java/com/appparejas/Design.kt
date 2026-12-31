package com.appparejas

import kotlinx.coroutines.launch

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.semantics.Role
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

/**
 * Piezas visuales compartidas (sin lógica de negocio). El estilo, desde la 0.29.0: sin cajas, líneas finas, un solo botón
 * relleno por pantalla y el verde solo para la acción principal y lo nuevo.
 */

/** Línea fina entre filas: separa sin meter cada cosa en su caja. */
val Hairline = Color(0xFF232A2F)

@Composable
fun GroupCard(name: String, subtitle: String, news: String? = null, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        HorizontalDivider(color = Hairline)
        Row(Modifier.heightIn(min = 72.dp).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(name, fontSize = 18.sp, lineHeight = 24.sp)
                Text(subtitle, fontSize = 14.sp, lineHeight = 20.sp, color = cs.onSurfaceVariant)
            }
            if (news != null) Text(news, fontSize = 14.sp, color = cs.primary, modifier = Modifier.padding(start = 12.dp))
        }
    }
}

/**
 * Una línea de estado, con acción opcional. [tone] es el color del punto y de la acción; sin él es una nota y va en gris.
 * Lo que borra o ha fallado lleva además el texto en ese color.
 */
@Composable
fun StatusStrip(text: String, tone: Color? = null,
                actionLabel: String? = null, modifier: Modifier = Modifier.padding(horizontal = 16.dp),
                onAction: (() -> Unit)? = null) {
    val cs = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().heightIn(min = if (actionLabel != null) 48.dp else 36.dp), verticalAlignment = Alignment.CenterVertically) {
        if (tone != null) {
            Box(Modifier.size(6.dp).background(tone, CircleShape))
            Spacer(Modifier.width(10.dp))
        }
        Text(text, color = when (tone) { null -> cs.onSurfaceVariant; cs.error -> cs.error; else -> cs.onSurface },
            fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.weight(1f).padding(vertical = 6.dp))
        if (actionLabel != null && onAction != null) {
            TextButton(onClick = onAction, contentPadding = PaddingValues(start = 12.dp)) { Text(actionLabel, color = tone ?: cs.primary, fontWeight = FontWeight.Medium) }
        }
    }
}

/** Pantalla de espera de la clave del grupo (entrar sin que nadie te la haya pasado todavía). */
@Composable
fun WaitingForKey(modifier: Modifier = Modifier, lost: Boolean = false) {
    val ctx = LocalContext.current
    val warm = Color(0xFFF2C265)
    val nudge = stringResource(R.string.waiting_key_nudge)
    val chooser = stringResource(R.string.ask_someone_title)
    Column(modifier.fillMaxWidth().padding(horizontal = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        if (!lost) {
            CircularProgressIndicator(Modifier.size(36.dp), color = warm, strokeWidth = 2.dp)
            Spacer(Modifier.height(18.dp))
        }
        Text(stringResource(if (lost) R.string.lost_key_title else R.string.waiting_key_title), fontSize = 26.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        Text(stringResource(if (lost) R.string.lost_key_body else R.string.waiting_key_body), fontSize = 15.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        Spacer(Modifier.height(20.dp))
        FilledTonalButton(onClick = {
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "text/plain"; putExtra(android.content.Intent.EXTRA_TEXT, nudge)
            }
            ctx.startActivity(android.content.Intent.createChooser(send, chooser))
        }, shape = PillShape, modifier = Modifier.height(52.dp)) {
            Text(stringResource(R.string.waiting_key_ask), fontWeight = FontWeight.Medium)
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
        containerColor = cs.background, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.invite_sheet_title), fontSize = 24.sp, fontWeight = FontWeight.Medium)
            val code = state.inviteCode
            if (code != null) {
                val link = InviteKey.link(code)
                Text(stringResource(if (link != null) R.string.invite_sheet_body else R.string.invite_sheet_body_short) + " " +
                    inviteExpiry(LocalContext.current, state.inviteExpiresAt), color = cs.onSurfaceVariant, fontSize = 14.5.sp, lineHeight = 21.sp)
                if (link != null) QrCode(link, Modifier.align(Alignment.CenterHorizontally))
                InviteCodeBox(code)
                InviteActions(code, state.inviteExpiresAt)
                // Anular: el código deja de valer al momento (por si se mandó a quien no era).
                TextButton(onClick = { state.appScope.launch { state.revokeInvite() } }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(stringResource(R.string.invite_revoke), color = cs.error, fontWeight = FontWeight.Medium)
                }
                Text(stringResource(R.string.invite_revoke_hint), color = cs.onSurfaceVariant, fontSize = 13.sp, lineHeight = 18.sp,
                    textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            } else {
                if (state.renewingInvite) CircularProgressIndicator(Modifier.size(28.dp).align(Alignment.CenterHorizontally), strokeWidth = 2.dp)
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

/**
 * La bóveda del icono, en una línea. Es decorativa: el nombre de la app va escrito al lado.
 */
@Composable
fun VaultMark(size: Dp, modifier: Modifier = Modifier) {
    Icon(painterResource(R.drawable.ic_vault), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = modifier.size(size))
}

/** Mensaje de error de un formulario. El lector de pantalla lo anuncia al aparecer. */
@Composable
fun ErrorText(text: String, modifier: Modifier = Modifier) {
    Text(text, color = MaterialTheme.colorScheme.error, fontSize = 14.sp,
        modifier = modifier.fillMaxWidth().padding(vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
}

/** Forma de los botones de acción, la misma que en la bienvenida y en los grupos. */
val PillShape = RoundedCornerShape(10.dp)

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
            if (onBack != null) BackArrow(onBack)
            else Spacer(Modifier.height(32.dp))
            if (logo) VaultMark(40.dp, Modifier.padding(bottom = 14.dp))
            Text(title, fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Medium)
            if (body != null) Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp, lineHeight = 22.sp,
                modifier = Modifier.padding(top = 6.dp, bottom = 10.dp))
            content()
        }
        actions()
    }
}

/** La flecha de volver, alineada con el texto de debajo. */
@Composable
fun BackArrow(onBack: () -> Unit) {
    IconButton(onClick = onBack, modifier = Modifier.offset(x = (-12).dp)) {
        Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back), tint = MaterialTheme.colorScheme.onSurface)
    }
}

/** Opción secundaria: solo texto, tan ancha como el botón principal al que acompaña. */
@Composable
fun QuietButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, color: Color = MaterialTheme.colorScheme.onSurface, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, shape = PillShape, colors = ButtonDefaults.textButtonColors(contentColor = color),
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text(text, fontWeight = FontWeight.Normal, fontSize = 16.sp, textAlign = TextAlign.Center)
    }
}

/** Botón principal de una pantalla: uno solo, ancho completo. */
@Composable
fun PrimaryButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, shape = PillShape, modifier = Modifier.fillMaxWidth().height(52.dp)) {
        Text(text, fontWeight = FontWeight.Medium, fontSize = 16.sp)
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
    Text(text, color = color, fontFamily = FontFamily.Monospace, fontSize = 18.sp, lineHeight = 28.sp,
        textAlign = TextAlign.Center, modifier = modifier.fillMaxWidth().padding(vertical = 16.dp))
}

/** El código de invitación, grande y partido en grupos de cuatro para poder dictarlo. */
@Composable
fun InviteCodeBox(code: String) {
    val long = code.length > 8
    Text(Invite.display(code), fontSize = if (long) 20.sp else 30.sp, lineHeight = if (long) 30.sp else 38.sp, letterSpacing = 1.sp,
        fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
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
        modifier = modifier.size(216.dp).clip(RoundedCornerShape(6.dp)))
}

/** Botones Enviar / Copiar de la invitación. */
@Composable
fun InviteActions(code: String, expiresAt: Long?) {
    val ctx = LocalContext.current
    val copied = stringResource(R.string.code_copied)
    Column(Modifier.fillMaxWidth()) {
        QuietButton(stringResource(R.string.copy_code), color = MaterialTheme.colorScheme.primary) { copySecret(ctx, copied, code) }
        Spacer(Modifier.height(8.dp))
        PrimaryButton(stringResource(R.string.invite_send_short)) { shareInvite(ctx, code, expiresAt) }
    }
}

/** Una acción que borra: fila de texto en el color de error, nunca un botón relleno. Siempre pregunta antes. */
@Composable
fun DangerButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Text(text, color = MaterialTheme.colorScheme.error, fontSize = 16.sp, lineHeight = 22.sp,
        modifier = modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 52.dp).padding(vertical = 15.dp))
}
