package com.appparejas

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/**
 * VaultScreens.kt — Dentro de un grupo: la cuadrícula de fotos (con la invitación arriba
 * mientras no hay nadie más), el visor a pantalla completa, los ajustes y la cuenta atrás del borrado del grupo.
 */

/** «‹ Grupos»: vuelve a la lista de grupos. */
@Composable
private fun GroupsBack(state: AppState) {
    TextButton(onClick = { state.leaveToGroups() }) { Text("‹ " + stringResource(R.string.groups_back), fontSize = 15.sp) }
}

/** Mientras no hay nadie más en el grupo: cómo invitar. Las fotos se pueden ir guardando igual. */
@Composable
private fun SoloCard(state: AppState) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    var busy by remember { mutableStateOf(false) }
    Surface(shape = RoundedCornerShape(24.dp), color = cs.surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp)) {
            Text(stringResource(R.string.solo_title), fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.ExtraBold)
            Text(stringResource(R.string.solo_body), color = cs.onSurfaceVariant, fontSize = 15.sp, lineHeight = 22.sp,
                modifier = Modifier.padding(top = 6.dp, bottom = 16.dp))
            PrimaryButton(stringResource(R.string.invite_send), enabled = !busy) {
                state.appScope.launch {
                    busy = true
                    try { state.fetchInviteCode()?.let { shareInvite(ctx, it, state.inviteExpiresAt) } } finally { busy = false }
                }
            }
            TextButton(onClick = { state.appScope.launch { state.showInviteCode() } }, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp)) {
                Text(stringResource(R.string.solo_show_code), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultScreen(state: AppState) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var showSettings by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<Api.Item?>(null) }
    var uploading by remember { mutableStateOf(false) }
    // Las fotos salen tapadas. Destaparlas todas pide confirmación y dura lo que esta pantalla: al volver a
    // los grupos o bloquearse la app se tapan otra vez.
    var uncovered by remember { mutableStateOf(false) }
    var confirmingUncover by remember { mutableStateOf(false) }
    val photoError = stringResource(R.string.photo_err_process)

    LaunchedEffect(Unit) {
        while (true) {
            state.refresh()
            delay(3000)
        }
    }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    LaunchedEffect(state.notice) { if (state.notice != null) { delay(5000); state.notice = null } }
    BackHandler { state.leaveToGroups() }

    // appScope: si la app se bloquea al volver de la cámara, la subida no se corta.
    fun uploadFromUri(uri: Uri, tempFile: File? = null) = state.appScope.launch {
        uploading = true
        try {
            val raw = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            if (raw != null) state.upload(ImageUtil.normalizeJpeg(raw))
        } catch (e: Exception) {
            state.error = photoError
        } finally {
            uploading = false
            tempFile?.let { runCatching { it.delete() } }
        }
    }

    var cameraFile by remember { mutableStateOf<File?>(null) }
    var cameraUri by remember { mutableStateOf<Uri?>(null) }
    val takePhoto = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { ok: Boolean ->
        state.pickingPhoto = false
        val uri = cameraUri; val file = cameraFile
        if (ok && uri != null) uploadFromUri(uri, file)
        else file?.let { runCatching { it.delete() } }
        cameraUri = null; cameraFile = null
    }

    val pickPhoto = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? -> state.pickingPhoto = false; if (uri != null) uploadFromUri(uri) }

    fun launchCamera() {
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        val file = File(dir, "cap_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        cameraFile = file; cameraUri = uri
        state.pickingPhoto = true
        takePhoto.launch(uri)
    }

    val cs = MaterialTheme.colorScheme
    val deleting = state.items.filter { it.deleteAt != null && it.deletedBy == state.myUserId }
    // Con el grupo ya cargado y la clave en mano. Sin clave se ve «Esperando la clave».
    val solo = (state.vault?.memberCount ?: 0) < 2 && !state.waitingForKey
    val needsName = state.members.isNotEmpty() && state.myName.isNullOrBlank()
    val you = stringResource(R.string.member_you)
    val memberTemplate = stringResource(R.string.member_n, 0)   // «Member 0»: solo para saber dónde va el número
    val memberLabel: (Int) -> String = { n -> memberTemplate.replace("0", n.toString()) }
    Scaffold(containerColor = cs.background, topBar = {
        TopAppBar(
            colors = TopAppBarDefaults.topAppBarColors(containerColor = cs.background),
            title = {
                Column {
                    Text(state.vault?.name ?: stringResource(R.string.group_default_name), fontWeight = FontWeight.ExtraBold,
                        fontSize = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (solo) Text(stringResource(R.string.solo_subtitle), fontSize = 12.5.sp, color = cs.onSurfaceVariant, maxLines = 1)
                    else if (state.members.isNotEmpty()) Text(Names.header(state.members, state.myUserId, you, memberLabel),
                        fontSize = 12.5.sp, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            },
            navigationIcon = { GroupsBack(state) },
            actions = {
                if (!solo) FilledTonalButton(onClick = { scope.launch { state.showInviteCode() } }, shape = RoundedCornerShape(16.dp)) {
                    Text(stringResource(R.string.invite), fontWeight = FontWeight.Bold)
                }
                TextButton(onClick = { showSettings = true }) { Text(stringResource(R.string.settings)) }
            })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            when (Status.pick(state.alerts.isNotEmpty(), deleting.size, state.notice, needsName)) {
                StatusKind.DELETING -> StatusStrip(
                    pluralStringResource(R.plurals.status_deleting, deleting.size, deleting.size,
                        Labels.remaining(deleting.minOf { it.deleteAt!! }, now)),
                    cs.errorContainer, cs.error, stringResource(R.string.undo)) { scope.launch { state.undoDeletes() } }
                StatusKind.SCREENSHOT -> StatusStrip(stringResource(R.string.status_screenshot), Color(0xFF2D2612), cs.tertiary)
                StatusKind.NOTICE -> StatusStrip(state.notice ?: "", cs.primaryContainer, cs.onPrimaryContainer)
                StatusKind.NAME_HINT -> StatusStrip(stringResource(R.string.status_name_hint), cs.surfaceVariant, cs.onSurface,
                    stringResource(R.string.add)) { showSettings = true }
                StatusKind.NONE -> {}
            }
            state.error?.let { ErrorText(it, Modifier.padding(horizontal = 16.dp)) }
            // Quién entró, salió o fue sacado (últimas 24 h). Lo ve todo el grupo.
            GroupEvents.latest(state.events, now, state.myUserId)?.let { e ->
                val gone = e.name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.member_someone)
                val text = if (e.kind == "removed") {
                    val by = if (e.by == state.myUserId) you else Names.of(state.members, e.by, memberLabel)
                    stringResource(R.string.event_removed, by, gone)
                } else if (e.kind == "joined") {
                    stringResource(R.string.event_joined, e.name?.takeIf { it.isNotBlank() } ?: Names.of(state.members, e.userId, memberLabel))
                } else stringResource(R.string.event_left, gone)
                StatusStrip(text, cs.surfaceVariant, cs.onSurface)
            }
            // Quien se unió y espera la clave: se aprueba a mano, nunca se le da sola.
            state.pendingMembers.forEach { uid ->
                StatusStrip(stringResource(R.string.key_request, Names.of(state.members, uid, memberLabel)),
                    cs.primaryContainer, cs.onPrimaryContainer, stringResource(R.string.key_grant)) {
                    scope.launch { state.grantKey(uid) }
                }
            }
            if (state.waitingForKey) {
                WaitingForKey(Modifier.weight(1f))
            } else {
                if (state.items.any { Labels.kind(it.status, it.confirmedByMe, it.deleteAt) == TileKind.PHOTO }) StatusStrip(
                    stringResource(if (uncovered) R.string.photos_shown else R.string.photos_covered), cs.surfaceVariant, cs.onSurface,
                    stringResource(if (uncovered) R.string.photos_cover else R.string.photos_show_all)) {
                    if (uncovered) uncovered = false else confirmingUncover = true
                }
                Box(Modifier.weight(1f)) {
                    if (state.items.isEmpty() && !solo) Text(stringResource(R.string.vault_empty), color = cs.onSurfaceVariant, fontSize = 15.sp,
                        textAlign = TextAlign.Center, modifier = Modifier.align(Alignment.Center).padding(32.dp))
                    LazyVerticalGrid(GridCells.Fixed(3), contentPadding = PaddingValues(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (solo) item(span = { GridItemSpan(maxLineSpan) }) { SoloCard(state) }
                        if (solo && state.items.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                            Text(stringResource(R.string.solo_empty), color = cs.onSurfaceVariant, fontSize = 15.sp, lineHeight = 22.sp,
                                textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp))
                        }
                        items(state.items) { item ->
                            Tile(state, item, state.vault?.memberCount ?: 0, now, covered = !uncovered) {
                                if (item.status == "shared") viewing = item
                                else scope.launch {
                                    // «Toca para ver»: tocar confirma y abre la foto (los servidores anteriores esperan a todo el grupo).
                                    state.confirm(item.id)
                                    state.items.firstOrNull { it.id == item.id && it.status == "shared" }?.let { viewing = it }
                                }
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { state.error = null; launchCamera() }, enabled = !uploading && !state.waitingForKey,
                    shape = RoundedCornerShape(22.dp), modifier = Modifier.weight(1f).height(58.dp)) {
                    if (uploading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp, color = cs.onPrimary)
                    else Text(stringResource(R.string.take_photo), fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                }
                FilledTonalButton(
                    onClick = { state.error = null; state.pickingPhoto = true; pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    enabled = !uploading && !state.waitingForKey, shape = RoundedCornerShape(22.dp), modifier = Modifier.height(58.dp)) {
                    Text(stringResource(R.string.gallery), fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    if (Invite.sheetVisible(state.inviteCode, state.inviteError)) InviteSheet(state)
    if (showSettings) SettingsSheet(state) { showSettings = false }
    viewing?.let { ViewerDialog(state, it, startCovered = !uncovered) { viewing = null } }
    if (confirmingUncover) AlertDialog(
        onDismissRequest = { confirmingUncover = false },
        title = { Text(stringResource(R.string.photos_show_title)) },
        text = { Text(stringResource(R.string.photos_show_text)) },
        confirmButton = { TextButton(onClick = { uncovered = true; confirmingUncover = false }) { Text(stringResource(R.string.photos_show_all)) } },
        dismissButton = { TextButton(onClick = { confirmingUncover = false }) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
fun DecryptedPhoto(state: AppState, item: Api.Item, modifier: Modifier = Modifier,
                   contentScale: ContentScale = ContentScale.Crop) {
    var bytes by remember(item.id) { mutableStateOf<ByteArray?>(null) }
    LaunchedEffect(item.id) { bytes = state.content(item.id) }
    val bmp = remember(bytes) { bytes?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() } }
    if (bmp != null) {
        Image(bitmap = bmp.asImageBitmap(), contentDescription = stringResource(R.string.viewer_photo_desc),
            modifier = modifier, contentScale = contentScale)
    } else {
        Box(modifier, contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(22.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun Tile(state: AppState, item: Api.Item, members: Int, now: Long, covered: Boolean, onClick: () -> Unit) {
    val label = when (Labels.kind(item.status, item.confirmedByMe, item.deleteAt)) {
        TileKind.PHOTO -> if (covered) stringResource(R.string.tile_covered) else null
        TileKind.DELETING -> stringResource(R.string.tile_deleting, Labels.remaining(item.deleteAt ?: 0.0, now))
        TileKind.WAITING -> stringResource(R.string.tile_waiting, item.confirmations, members)
        TileKind.TAP -> stringResource(R.string.tile_tap)
    }
    val cs = MaterialTheme.colorScheme
    val deleting = item.deleteAt != null
    val bg = when { label == null -> cs.surface; deleting -> cs.errorContainer; else -> cs.surfaceVariant }
    Surface(onClick = onClick, shape = RoundedCornerShape(18.dp), color = bg,
        modifier = Modifier.fillMaxWidth().aspectRatio(1f)) {
        if (label == null) {
            DecryptedPhoto(state, item, Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp)))
        } else {
            Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(label, textAlign = TextAlign.Center, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    color = if (deleting) cs.error else cs.onSurface)
            }
        }
    }
}

/**
 * Foto a pantalla completa con zoom (pellizco), arrastre y doble toque. Ventana sin capturas. Con [startCovered]
 * hay que pulsar «Ver foto» para enseñarla; hasta entonces ni se descarga ni se descifra.
 */
@Composable
fun ViewerDialog(state: AppState, item: Api.Item, startCovered: Boolean, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    var bitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val errDecode = stringResource(R.string.viewer_err_decode)
    val errContent = stringResource(R.string.viewer_err_content)

    var covered by remember(item.id) { mutableStateOf(startCovered) }

    LaunchedEffect(item.id, covered) {
        if (covered) return@LaunchedEffect
        val bytes = state.content(item.id)
        if (bytes != null) {
            bitmap = try { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) } catch (e: Exception) { null }
            if (bitmap == null) error = errDecode
        } else {
            error = errContent
        }
    }

    var scale by remember { mutableStateOf(1f) }
    var reporting by remember { mutableStateOf(false) }
    var offX by remember { mutableStateOf(0f) }
    var offY by remember { mutableStateOf(0f) }
    var boxW by remember { mutableStateOf(1f) }
    var boxH by remember { mutableStateOf(1f) }
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(
            usePlatformDefaultWidth = false,
            securePolicy = androidx.compose.ui.window.SecureFlagPolicy.SecureOn)
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            val bmp = bitmap
            if (covered) {
                Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    Text(stringResource(R.string.viewer_covered), fontSize = 16.sp, lineHeight = 23.sp, color = Color.White, textAlign = TextAlign.Center)
                    Button(onClick = { covered = false }, shape = RoundedCornerShape(18.dp)) {
                        Text(stringResource(R.string.viewer_show), fontWeight = FontWeight.Bold)
                    }
                }
            } else if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = stringResource(R.string.viewer_photo_desc),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                        .onSizeChanged { boxW = it.width.toFloat(); boxH = it.height.toFloat() }
                        .pointerInput(Unit) {
                            detectTapGestures(onDoubleTap = {
                                scale = Zoom.doubleTap(scale); offX = 0f; offY = 0f
                            })
                        }
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                scale = Zoom.scale(scale, zoom)
                                offX = Zoom.pan(offX + pan.x, scale, boxW)
                                offY = Zoom.pan(offY + pan.y, scale, boxH)
                            }
                        }
                        .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offX, translationY = offY)
                )
            } else if (error != null) {
                Text(error!!, color = cs.error, fontSize = 15.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center).padding(24.dp))
            } else {
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(Modifier.padding(16.dp), color = Color.White)
                    Text(stringResource(R.string.viewer_decrypting), fontSize = 13.sp, color = Color(0xFFCCCCCC))
                }
            }
            Row(Modifier.fillMaxWidth().align(Alignment.TopCenter).background(Color(0xB3000000))
                .safeDrawingPadding().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onClose) { Text(stringResource(R.string.close), color = Color.White, fontWeight = FontWeight.SemiBold) }
                Spacer(Modifier.weight(1f))
                if (item.uploader != state.myUserId) TextButton(onClick = { reporting = true }) {
                    Text(stringResource(R.string.report), color = Color.White, fontWeight = FontWeight.SemiBold)
                }
                TextButton(onClick = { scope.launch { state.deleteItem(item.id); onClose() } }) {
                    Text(stringResource(R.string.viewer_delete), color = cs.error, fontWeight = FontWeight.SemiBold)
                }
            }
            if (!covered) Text(stringResource(R.string.viewer_hint), fontSize = 12.5.sp, color = Color(0xFFCCCCCC), textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0x80000000)).padding(12.dp))
            if (reporting) {
                val memberTemplate = stringResource(R.string.member_n, 0)
                val inGroup = state.members.any { it.userId == item.uploader }
                val who = if (inGroup) Names.of(state.members, item.uploader) { n -> memberTemplate.replace("0", n.toString()) }
                          else stringResource(R.string.member_someone)
                ReportDialog(state, item.id, item.uploader, who) { sent -> reporting = false; if (sent) onClose() }
            }
        }
    }
}

/**
 * Denunciar una foto ([itemId]) o a una persona, con la opción de bloquearla a la vez. Avisa de que la foto no
 * viaja: el servidor no puede abrirla y mandarla por otro lado sería peor.
 */
@Composable
fun ReportDialog(state: AppState, itemId: String?, userId: String, who: String, onClose: (sent: Boolean) -> Unit) {
    val cs = MaterialTheme.colorScheme
    var reason by remember { mutableStateOf<ReportReason?>(null) }
    var details by remember { mutableStateOf("") }
    // Si ya no está en el grupo (queda una foto suya) solo se puede denunciar.
    val present = state.members.any { it.userId == userId }
    var block by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!busy) onClose(false) },
        title = { Text(if (itemId != null) stringResource(R.string.report_photo_title) else stringResource(R.string.report_person_title, who)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.report_text), fontSize = 14.sp, lineHeight = 20.sp)
                ReportReason.entries.forEach { r ->
                    Row(Modifier.fillMaxWidth().selectable(selected = reason == r, role = Role.RadioButton) { reason = r }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = reason == r, onClick = null)
                        Text(stringResource(r.res()), fontSize = 15.sp, modifier = Modifier.padding(start = 12.dp))
                    }
                }
                if (reason == ReportReason.MINOR) Text(stringResource(R.string.report_minor_note), color = cs.error, fontSize = 14.sp,
                    lineHeight = 20.sp, modifier = Modifier.padding(vertical = 6.dp))
                OutlinedTextField(details, { details = it.take(Report.MAX_DETAILS) }, label = { Text(stringResource(R.string.report_details)) },
                    minLines = 2, maxLines = 4, colors = fieldColors(), modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                if (present) Row(Modifier.fillMaxWidth().padding(top = 12.dp)
                    .toggleable(value = block, role = Role.Checkbox, onValueChange = { block = it }), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(block, onCheckedChange = null)
                    Text(stringResource(R.string.report_also_block, who), fontSize = 15.sp, modifier = Modifier.padding(start = 12.dp))
                }
                if (block) Text(stringResource(R.string.block_text, who), fontSize = 13.5.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 6.dp))
                if (failed) ErrorText(stringResource(R.string.report_failed))
            }
        },
        confirmButton = {
            TextButton(enabled = reason != null && !busy, onClick = {
                val r = reason
                if (r != null) state.appScope.launch {
                    busy = true; failed = false
                    val sent = state.report(itemId, userId, r, details)
                    if (sent && block) state.blockMember(userId)   // primero la denuncia: después ya no está en el grupo
                    busy = false
                    if (sent) onClose(true) else failed = true
                }
            }) { Text(stringResource(R.string.report_send)) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { onClose(false) }) { Text(stringResource(R.string.cancel)) } }
    )
}

/** Título pequeño de un bloque de los ajustes. */
@Composable
private fun SectionTitle(text: String) {
    Text(text, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 22.dp, bottom = 8.dp))
}

/**
 * Ajustes del grupo, en una hoja inferior como «Invitar». Arriba lo de todos los días (nombre,
 * tiempo para deshacer); abajo y separado, lo que borra.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(state: AppState, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    var nameInput by remember { mutableStateOf(state.myName ?: "") }
    var confirmingGroup by remember { mutableStateOf(false) }
    var confirmingClear by remember { mutableStateOf(false) }
    var confirmingLeave by remember { mutableStateOf(false) }
    var deleteMine by remember { mutableStateOf(true) }   // al salir, borrar las fotos que subí
    var removing by remember { mutableStateOf<Api.Member?>(null) }
    var blocking by remember { mutableStateOf<Api.Member?>(null) }
    var reportingMember by remember { mutableStateOf<Api.Member?>(null) }
    val memberTemplate = stringResource(R.string.member_n, 0)
    val memberLabel: (Int) -> String = { n -> memberTemplate.replace("0", n.toString()) }
    ModalBottomSheet(onDismissRequest = onClose, containerColor = cs.surface,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 32.dp).verticalScroll(rememberScrollState())) {
            Text(stringResource(R.string.settings), fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)

            OutlinedTextField(nameInput, { nameInput = it.take(Names.MAX) },
                label = { Text(stringResource(R.string.settings_name_label)) }, singleLine = true, colors = fieldColors(),
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp))
            val cleaned = Names.clean(nameInput)
            if (cleaned.isNotEmpty() && cleaned != state.myName) {
                FilledTonalButton(onClick = { scope.launch { state.saveName(nameInput) } }, shape = PillShape,
                    modifier = Modifier.padding(top = 8.dp)) { Text(stringResource(R.string.save_name), fontWeight = FontWeight.Bold) }
            }

            Row(Modifier.fillMaxWidth().padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.settings_grace), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Switch(state.graceEnabled, { state.setGrace(it) })
            }
            Text(stringResource(if (state.graceEnabled) R.string.settings_grace_on else R.string.settings_grace_off),
                color = cs.onSurfaceVariant, fontSize = 13.5.sp, lineHeight = 19.sp)

            SectionTitle(stringResource(R.string.settings_privacy_title))
            listOf(R.string.settings_e2ee, R.string.settings_screenshots, R.string.settings_unilateral).forEach {
                Text("•  " + stringResource(it), color = cs.onSurfaceVariant, fontSize = 13.5.sp, lineHeight = 19.sp,
                    modifier = Modifier.padding(vertical = 2.dp))
            }

            // Integrantes: cualquiera puede sacar o bloquear a otro (se ve en el grupo) y denunciarlo (no se ve).
            val others = state.members.filter { it.userId != state.myUserId }
            if (others.isNotEmpty()) {
                SectionTitle(stringResource(R.string.settings_members_title))
                others.forEach { m ->
                    Text(Names.of(state.members, m.userId, memberLabel), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp))
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(Modifier.fillMaxWidth()) {
                        TextButton(onClick = { reportingMember = m }) { Text(stringResource(R.string.report), fontWeight = FontWeight.SemiBold) }
                        TextButton(onClick = { blocking = m }) { Text(stringResource(R.string.block), color = cs.error, fontWeight = FontWeight.SemiBold) }
                        TextButton(onClick = { removing = m }) { Text(stringResource(R.string.member_remove), color = cs.error, fontWeight = FontWeight.SemiBold) }
                    }
                }
            }

            HorizontalDivider(Modifier.padding(top = 22.dp), color = cs.outline)
            SectionTitle(stringResource(R.string.settings_delete_title))
            DangerButton(stringResource(R.string.settings_leave), Modifier.padding(bottom = 10.dp)) { deleteMine = true; confirmingLeave = true }
            DangerButton(stringResource(R.string.settings_clear)) { confirmingClear = true }
            DangerButton(stringResource(R.string.settings_destroy), Modifier.padding(top = 10.dp)) { confirmingGroup = true }
        }
    }
    reportingMember?.let { m ->
        ReportDialog(state, null, m.userId, Names.of(state.members, m.userId, memberLabel)) { sent -> reportingMember = null; if (sent) onClose() }
    }
    blocking?.let { m ->
        val who = Names.of(state.members, m.userId, memberLabel)
        AlertDialog(
            onDismissRequest = { blocking = null },
            confirmButton = {
                TextButton(onClick = { blocking = null; state.appScope.launch { state.blockMember(m.userId) } }) {
                    Text(stringResource(R.string.block), color = cs.error)
                }
            },
            dismissButton = { TextButton(onClick = { blocking = null }) { Text(stringResource(R.string.cancel)) } },
            title = { Text(stringResource(R.string.block_title, who)) },
            text = { Text(stringResource(R.string.block_text, who)) }
        )
    }
    removing?.let { m ->
        val who = Names.of(state.members, m.userId, memberLabel)
        AlertDialog(
            onDismissRequest = { removing = null },
            confirmButton = {
                TextButton(onClick = { removing = null; state.appScope.launch { state.removeMember(m.userId) } }) {
                    Text(stringResource(R.string.member_remove), color = cs.error)
                }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.cancel)) } },
            title = { Text(stringResource(R.string.member_remove_title, who)) },
            text = { Text(stringResource(R.string.member_remove_text, who)) }
        )
    }
    if (confirmingLeave) AlertDialog(
        onDismissRequest = { confirmingLeave = false },
        confirmButton = {
            TextButton(onClick = { confirmingLeave = false; onClose(); state.appScope.launch { state.leaveGroup(deleteMine) } }) {
                Text(stringResource(R.string.leave_confirm), color = cs.error)
            }
        },
        dismissButton = { TextButton(onClick = { confirmingLeave = false }) { Text(stringResource(R.string.cancel)) } },
        title = { Text(stringResource(R.string.leave_title)) },
        text = {
            Column {
                Text(stringResource(R.string.leave_text))
                Row(
                    Modifier.fillMaxWidth().padding(top = 12.dp)
                        .toggleable(value = deleteMine, role = Role.Checkbox, onValueChange = { deleteMine = it }),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(deleteMine, onCheckedChange = null)
                    Text(stringResource(R.string.leave_delete_mine), modifier = Modifier.padding(start = 12.dp))
                }
                Text(stringResource(if (deleteMine) R.string.leave_delete_on else R.string.leave_delete_off),
                    fontSize = 13.5.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 8.dp))
            }
        }
    )
    if (confirmingClear) AlertDialog(
        onDismissRequest = { confirmingClear = false },
        confirmButton = {
            TextButton(onClick = { confirmingClear = false; scope.launch { state.clearAll(); onClose() } }) {
                Text(stringResource(R.string.clear_confirm), color = cs.error)
            }
        },
        dismissButton = { TextButton(onClick = { confirmingClear = false }) { Text(stringResource(R.string.cancel)) } },
        title = { Text(stringResource(R.string.clear_title)) },
        text = { Text(stringResource(R.string.clear_text)) }
    )
    if (confirmingGroup) AlertDialog(
        onDismissRequest = { confirmingGroup = false },
        confirmButton = {
            TextButton(onClick = {
                confirmingGroup = false
                scope.launch { state.destroy(Grace.seconds(state.graceEnabled)); onClose() }
            }) { Text(stringResource(R.string.destroy_confirm), color = cs.error) }
        },
        dismissButton = { TextButton(onClick = { confirmingGroup = false }) { Text(stringResource(R.string.cancel)) } },
        title = { Text(stringResource(R.string.destroy_title)) },
        text = { Text(stringResource(R.string.destroy_text)) }
    )
}

/** Cuenta atrás del borrado del grupo. Solo quien lo pidió puede cancelarlo. */
@Composable
fun PendingDestroyScreen(state: AppState) {
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    var remaining by remember { mutableStateOf(0) }
    val mine = state.vault?.destroyedBy == state.myUserId

    LaunchedEffect(state.vault?.destroyAt) {
        while (true) {
            val at = state.vault?.destroyAt
            remaining = if (at != null)
                maxOf(0, ((at / 1000) - System.currentTimeMillis() / 1000).toInt()) else 0
            if (remaining <= 0) { state.refresh(); break }
            delay(1000)
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp, vertical = 16.dp)) {
        Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            Text(if (remaining > 0) "$remaining" else stringResource(R.string.destroy_deleting),
                fontSize = if (remaining > 0) 72.sp else 34.sp, fontWeight = FontWeight.ExtraBold, color = cs.error)
            Text(stringResource(if (mine) R.string.destroy_mine else R.string.destroy_theirs),
                color = cs.onSurfaceVariant, fontSize = 15.sp, lineHeight = 22.sp, textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 16.dp, start = 12.dp, end = 12.dp))
        }
        if (mine) {
            PrimaryButton(stringResource(R.string.destroy_cancel)) { scope.launch { state.cancelDestroy() } }
            Spacer(Modifier.height(12.dp))
        }
    }
}
