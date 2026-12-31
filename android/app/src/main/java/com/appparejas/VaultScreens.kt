package com.appparejas

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * VaultScreens.kt — Dentro de un grupo: la cuadrícula de fotos (con la invitación arriba
 * mientras no hay nadie más), el visor a pantalla completa, los ajustes y la cuenta atrás del borrado del grupo.
 */

/** Flecha: vuelve a la lista de grupos. */
@Composable
private fun GroupsBack(state: AppState) {
    IconButton(onClick = { state.leaveToGroups() }) {
        Icon(painterResource(R.drawable.ic_back), stringResource(R.string.groups_back), tint = MaterialTheme.colorScheme.onSurface)
    }
}

/** Mientras no hay nadie más en el grupo: cómo invitar. Las fotos se pueden ir guardando igual. */
@Composable
private fun SoloCard(state: AppState) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    var busy by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp)) {
            Text(stringResource(R.string.solo_title), fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Medium)
            Text(stringResource(R.string.solo_body), color = cs.onSurfaceVariant, fontSize = 15.sp, lineHeight = 22.sp,
                modifier = Modifier.padding(top = 6.dp, bottom = 16.dp))
            PrimaryButton(stringResource(R.string.invite_send), enabled = !busy) {
                state.appScope.launch {
                    busy = true
                    try { state.fetchInviteCode()?.let { shareInvite(ctx, it, state.inviteExpiresAt) } } finally { busy = false }
                }
            }
            QuietButton(stringResource(R.string.solo_show_code), Modifier.padding(top = 4.dp)) { state.appScope.launch { state.showInviteCode() } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultScreen(state: AppState) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var showSettings by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<String?>(null) }   // la foto abierta en el visor
    var menu by remember { mutableStateOf(false) }
    // Las fotos salen tapadas. Destaparlas todas pide confirmación y dura lo que esta pantalla: al volver a
    // los grupos o bloquearse la app se tapan otra vez.
    var uncovered by remember { mutableStateOf(false) }
    var confirmingUncover by remember { mutableStateOf(false) }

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

    val sending = state.sending
    val uploading = sending?.running == true
    val view = LocalView.current
    DisposableEffect(uploading) { view.keepScreenOn = uploading; onDispose { view.keepScreenOn = false } }

    var cameraFile by remember { mutableStateOf<File?>(null) }
    var cameraUri by remember { mutableStateOf<Uri?>(null) }
    val takePhoto = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { ok: Boolean ->
        state.pickingPhoto = false
        val uri = cameraUri; val file = cameraFile
        if (ok && uri != null) state.send(listOf(uri))
        else file?.let { runCatching { it.delete() } }
        cameraUri = null; cameraFile = null
    }

    val pickPhoto = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(Upload.PICK_MAX)
    ) { photos: List<Uri> -> state.pickingPhoto = false; state.send(photos) }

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
    // Con una foto abierta, lo de debajo no existe para los lectores de pantalla.
    Scaffold(if (viewing != null) Modifier.clearAndSetSemantics {} else Modifier, containerColor = cs.background, topBar = {
        TopAppBar(
            colors = TopAppBarDefaults.topAppBarColors(containerColor = cs.background),
            title = {
                Column {
                    Text(state.vault?.name ?: stringResource(R.string.group_default_name), fontWeight = FontWeight.Medium,
                        fontSize = 19.sp, lineHeight = 24.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (solo) Text(stringResource(R.string.solo_subtitle), fontSize = 12.5.sp, color = cs.onSurfaceVariant, maxLines = 1)
                    else if (state.members.isNotEmpty()) Text(Names.header(state.members, state.myUserId, you, memberLabel),
                        fontSize = 12.5.sp, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            },
            navigationIcon = { GroupsBack(state) },
            actions = {
                // El ojo destapa o tapa todas. Solo cuenta lo que ya se puede ver: las nuevas se abren una a una.
                if (!state.waitingForKey && state.items.any { Labels.kind(it.status, it.confirmedByMe, it.deleteAt) == TileKind.PHOTO })
                    IconButton(onClick = { if (uncovered) uncovered = false else confirmingUncover = true }) {
                        Icon(painterResource(if (uncovered) R.drawable.ic_eye_off else R.drawable.ic_eye),
                            stringResource(if (uncovered) R.string.photos_cover else R.string.photos_uncover), tint = cs.onSurface)
                    }
                Box {
                    val more = stringResource(R.string.menu_more)
                    IconButton(onClick = { menu = true }, modifier = Modifier.semantics { contentDescription = more }) {
                        Text("⋮", fontSize = 24.sp, color = cs.onSurface)
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        if (!solo) DropdownMenuItem(text = { Text(stringResource(R.string.invite)) },
                            onClick = { menu = false; scope.launch { state.showInviteCode() } })
                        DropdownMenuItem(text = { Text(stringResource(R.string.settings)) }, onClick = { menu = false; showSettings = true })
                    }
                }
            })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            when (Status.pick(state.alerts.isNotEmpty(), deleting.size, state.notice, needsName)) {
                StatusKind.DELETING -> StatusStrip(
                    pluralStringResource(R.plurals.status_deleting, deleting.size, deleting.size,
                        Labels.remaining(deleting.minOf { it.deleteAt!! }, now)),
                    cs.error, stringResource(R.string.undo)) { scope.launch { state.undoDeletes() } }
                StatusKind.SCREENSHOT -> StatusStrip(stringResource(R.string.status_screenshot), cs.tertiary)
                StatusKind.NOTICE -> StatusStrip(state.notice ?: "", cs.primary)
                StatusKind.NAME_HINT -> StatusStrip(stringResource(R.string.status_name_hint), null,
                    stringResource(R.string.add)) { showSettings = true }
                StatusKind.NONE -> {}
            }
            state.error?.let { ErrorText(it, Modifier.padding(horizontal = 16.dp)) }
            if (sending != null && sending.running && (sending.total > 1 || sending.group != state.currentVaultId))
                StatusStrip(stringResource(R.string.upload_progress, sending.position, sending.total), cs.primary,
                    if (sending.left.size > 1) stringResource(R.string.cancel) else null) { state.cancelUploads() }
            sending?.stopped?.takeIf { sending.group == state.currentVaultId }?.let { why ->
                StatusStrip(pluralStringResource(R.plurals.upload_left, sending.left.size, sending.left.size) + " " + stringResource(why.res()),
                    cs.error, stringResource(R.string.upload_retry)) { state.retryUploads() }
            }
            // Quién entró, salió o fue sacado (últimas 24 h). Lo ve todo el grupo.
            GroupEvents.latest(state.events, now, state.myUserId)?.let { e ->
                val gone = e.name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.member_someone)
                val text = if (e.kind == "removed") {
                    val by = if (e.by == state.myUserId) you else Names.of(state.members, e.by, memberLabel)
                    stringResource(R.string.event_removed, by, gone)
                } else if (e.kind == "joined") {
                    stringResource(R.string.event_joined, e.name?.takeIf { it.isNotBlank() } ?: Names.of(state.members, e.userId, memberLabel))
                } else stringResource(R.string.event_left, gone)
                StatusStrip(text)
            }
            // La clave pública de alguien no es la que este teléfono recordaba: no recibe la clave del grupo.
            state.keyChanged.forEach { uid ->
                StatusStrip(stringResource(R.string.key_changed, Names.of(state.members, uid, memberLabel)), cs.error)
            }
            // Quien se unió y espera la clave: se aprueba a mano, nunca se le da sola.
            state.pendingMembers.forEach { uid ->
                StatusStrip(stringResource(R.string.key_request, Names.of(state.members, uid, memberLabel)),
                    cs.primary, stringResource(R.string.key_grant)) {
                    scope.launch { state.grantKey(uid) }
                }
            }
            if (state.waitingForKey) {
                WaitingForKey(Modifier.weight(1f), lost = state.keyHolders == KeyHolders.NOBODY)
            } else {
                val zone = remember { ZoneId.systemDefault() }
                val today = Timeline.day(now, zone)
                val days = remember(state.items) { Timeline.days(state.items, zone) }
                val grid = rememberLazyGridState()
                // Al llegar una foto se ve si ya se estaba arriba del todo o si es propia; si no, no se mueve lo que se mira.
                val newest = days.firstOrNull()?.items?.firstOrNull()
                val shownNewest = remember { arrayOfNulls<String>(1) }
                SideEffect {
                    if (newest?.id != shownNewest[0]) {
                        val arrived = shownNewest[0] != null
                        shownNewest[0] = newest?.id
                        if (arrived && (!grid.canScrollBackward || newest?.uploader == state.myUserId)) grid.requestScrollToItem(0)
                    }
                }
                Box(Modifier.weight(1f)) {
                    if (state.items.isEmpty() && !solo) Text(stringResource(R.string.vault_empty), color = cs.onSurfaceVariant, fontSize = 15.sp,
                        textAlign = TextAlign.Center, modifier = Modifier.align(Alignment.Center).padding(32.dp))
                    LazyVerticalGrid(PhotoColumns, state = grid, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (solo) item(span = { GridItemSpan(maxLineSpan) }) { SoloCard(state) }
                        if (solo && state.items.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                            Text(stringResource(R.string.solo_empty), color = cs.onSurfaceVariant, fontSize = 15.sp, lineHeight = 22.sp,
                                modifier = Modifier.padding(vertical = 16.dp))
                        }
                        days.forEach { day ->
                            if (day.date != null) item(key = "dia " + day.date, span = { GridItemSpan(maxLineSpan) }) {
                                Text(dayLabel(context, day.date, today), fontSize = 14.sp, fontWeight = FontWeight.Medium, color = cs.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 14.dp, bottom = 4.dp).semantics { heading() })
                            }
                            items(day.items, key = { it.id }) { item ->
                                Tile(state, item, state.vault?.memberCount ?: 0, now, covered = !uncovered) { viewing = item.id }
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { state.error = null; launchCamera() }, enabled = !uploading && !state.waitingForKey,
                    shape = PillShape, modifier = Modifier.weight(1f).height(52.dp)) {
                    if (uploading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp, color = cs.onPrimary)
                    else Text(stringResource(R.string.take_photo), fontWeight = FontWeight.Medium, fontSize = 16.sp)
                }
                TextButton(
                    onClick = { state.error = null; state.pickingPhoto = true; pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    enabled = !uploading && !state.waitingForKey, shape = PillShape,
                    colors = ButtonDefaults.textButtonColors(contentColor = cs.onSurface), modifier = Modifier.height(52.dp).widthIn(min = 100.dp)) {
                    Text(stringResource(R.string.gallery), fontWeight = FontWeight.Medium, fontSize = 16.sp)
                }
            }
        }
    }

    if (state.renewingInvite || Invite.sheetVisible(state.inviteCode, state.inviteError)) InviteSheet(state)
    if (showSettings) SettingsSheet(state) { showSettings = false }
    viewing?.let { ViewerDialog(state, it, allUncovered = uncovered) { viewing = null } }
    if (confirmingUncover) AlertDialog(
        onDismissRequest = { confirmingUncover = false },
        title = { Text(stringResource(R.string.photos_show_title)) },
        text = { Text(stringResource(R.string.photos_show_text)) },
        confirmButton = { TextButton(onClick = { uncovered = true; confirmingUncover = false }) { Text(stringResource(R.string.photos_show_all)) } },
        dismissButton = { TextButton(onClick = { confirmingUncover = false }) { Text(stringResource(R.string.cancel)) } }
    )
}

/** Tres columnas en un teléfono y más en un plegable abierto, una tableta o en apaisado, sin que las fotos crezcan sin fin. */
private object PhotoColumns : GridCells {
    override fun Density.calculateCrossAxisCellSizes(availableSize: Int, spacing: Int): List<Int> {
        val n = maxOf(3, (availableSize + spacing) / (140.dp.roundToPx() + spacing))
        val free = availableSize - spacing * (n - 1)
        return List(n) { free / n + if (it < free % n) 1 else 0 }
    }
}

/** Quién subió la foto, para enseñarlo: «Tú», su nombre o, si ya no está en el grupo, «Alguien». */
@Composable
private fun uploaderName(state: AppState, userId: String): String {
    if (userId == state.myUserId) return stringResource(R.string.tile_you)
    if (state.members.none { it.userId == userId }) return stringResource(R.string.member_someone)
    val template = stringResource(R.string.member_n, 0)
    return Names.of(state.members, userId) { n -> template.replace("0", n.toString()) }
}

/** La foto en pequeño, para la cuadrícula. */
@Composable
private fun PhotoThumb(state: AppState, item: Api.Item, modifier: Modifier = Modifier) {
    var bmp by remember(item.id) { mutableStateOf(state.cachedThumb(item.id)) }
    LaunchedEffect(item.id) {
        if (bmp != null) return@LaunchedEffect
        delay(100)   // al pasar deprisa por la cuadrícula no se pide lo que no llega a verse
        var wait = 2000L
        while (true) {
            bmp = state.thumb(item)
            if (bmp != null || wait > 60_000) break
            delay(wait); wait *= 2   // sin conexión, o demasiadas peticiones seguidas
        }
    }
    val b = bmp
    if (b != null) Image(b.asImageBitmap(), contentDescription = null, modifier = modifier, contentScale = ContentScale.Crop)
    else Box(modifier, contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(22.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Un cuadro del grupo. Tapado dice de quién es la foto y a qué hora llegó; las que aún no se han abierto, que son nuevas. */
@Composable
fun Tile(state: AppState, item: Api.Item, members: Int, now: Long, covered: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val kind = Labels.kind(item.status, item.confirmedByMe, item.deleteAt)
    val who = uploaderName(state, item.uploader)
    val time = item.createdAt?.let { timeLabel(ctx, it) }
    val detail = when (kind) {
        TileKind.PHOTO -> time ?: stringResource(R.string.tile_covered)
        TileKind.DELETING -> stringResource(R.string.tile_deleting, Labels.remaining(item.deleteAt ?: 0.0, now))
        TileKind.WAITING -> stringResource(R.string.tile_waiting, item.confirmations, members)
        TileKind.TAP -> stringResource(R.string.tile_new) + (time?.let { ", $it" } ?: "")
    }
    val shown = kind == TileKind.PHOTO && !covered
    val description = when {
        kind == TileKind.TAP -> stringResource(R.string.tile_desc_new)
        shown -> stringResource(R.string.viewer_photo_desc)
        else -> stringResource(R.string.tile_covered)
    } + ". " + who + (if (kind == TileKind.TAP || kind == TileKind.PHOTO) time?.let { ", $it" } ?: "" else ", $detail")
    // El color va en el texto, no en el cuadro: verde lo nuevo, rojo lo que se está borrando.
    val (nameColor, detailColor) = when (kind) {
        TileKind.TAP -> cs.primary to cs.primary
        TileKind.DELETING -> cs.onSurface to cs.error
        else -> cs.onSurface to cs.onSurfaceVariant
    }
    Surface(onClick = onClick, shape = RoundedCornerShape(6.dp), color = cs.surfaceVariant,
        modifier = Modifier.fillMaxWidth().aspectRatio(1f).semantics { contentDescription = description }) {
        Box(Modifier.fillMaxSize().clearAndSetSemantics { }) {
            if (shown) PhotoThumb(state, item, Modifier.fillMaxSize())
            else Column(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
                Text(who, fontSize = 14.sp, lineHeight = 18.sp, color = nameColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(detail, fontSize = 12.5.sp, lineHeight = 17.sp, color = detailColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * Las fotos a pantalla completa, empezando por [startId]; deslizando se pasa a la siguiente, en el orden del grupo.
 * Cada foto tapada pide su «Ver foto»; hasta entonces ni se descarga ni se descifra. Con
 * [allUncovered] se pasan sin tapar, menos las nuevas: «Ver foto» es también lo que las acepta.
 */
@Composable
fun ViewerDialog(state: AppState, startId: String, allUncovered: Boolean, onClose: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val photos = remember(state.items) { Timeline.sorted(state.items) }
    val opened = remember { mutableStateListOf<String>() }
    val pager = rememberPagerState(photos.indexOfFirst { it.id == startId }.coerceAtLeast(0)) { photos.size }
    var zoomed by remember { mutableStateOf(false) }
    var reporting by remember { mutableStateOf<Api.Item?>(null) }
    LaunchedEffect(photos.isEmpty()) { if (photos.isEmpty()) onClose() }
    val current = photos.getOrNull(pager.currentPage.coerceAtMost(photos.lastIndex)) ?: return
    fun covered(item: Api.Item) = item.id !in opened && !(allUncovered && item.status == "shared")

    // Encima de la pantalla y no en una ventana aparte: esa se cerraba al abrir un plegable. Las capturas las bloquea MainActivity.
    BackHandler(onBack = onClose)
    run {
        Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {}) {
            HorizontalPager(pager, Modifier.fillMaxSize(), key = { photos.getOrNull(it)?.id ?: it }, userScrollEnabled = !zoomed) { page ->
                photos.getOrNull(page)?.let { item ->
                    if (covered(item)) Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically)) {
                        Text(stringResource(R.string.viewer_covered), fontSize = 16.sp, lineHeight = 23.sp, color = Color.White, textAlign = TextAlign.Center)
                        Button(onClick = { opened += item.id }, shape = PillShape, contentPadding = PaddingValues(horizontal = 32.dp), modifier = Modifier.height(48.dp)) {
                            Text(stringResource(R.string.viewer_show), fontWeight = FontWeight.Medium)
                        }
                    } else ViewerPhoto(state, item) { zoomed = it }
                }
            }
            Row(Modifier.fillMaxWidth().align(Alignment.TopCenter).background(Color(0xB3000000))
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).padding(start = 8.dp, end = 20.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.close), tint = Color.White) }
                Spacer(Modifier.weight(1f))
                if (photos.size > 1) Text(stringResource(R.string.viewer_position, photos.indexOf(current) + 1, photos.size),
                    fontSize = 14.sp, color = Color(0xFFCCCCCC))
            }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xB3000000))
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 6.dp)) {
                val zone = ZoneId.systemDefault()
                val at = current.createdAt?.let { dayLabel(ctx, Timeline.day(it, zone), LocalDate.now(zone)) + ", " + timeLabel(ctx, it) }
                Text(listOfNotNull(uploaderName(state, current.uploader), at).joinToString(" · "), fontSize = 15.sp, lineHeight = 21.sp, color = Color.White)
                if (!covered(current)) Text(stringResource(R.string.viewer_hint), fontSize = 13.sp, lineHeight = 19.sp, color = Color(0xFFCCCCCC))
                HorizontalDivider(Modifier.padding(top = 10.dp), color = Color(0xFF3A3F42))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (current.uploader != state.myUserId) TextButton(onClick = { reporting = current }, contentPadding = PaddingValues(end = 16.dp)) {
                        Text(stringResource(R.string.report), color = Color(0xFFCCCCCC), fontWeight = FontWeight.Normal, fontSize = 16.sp)
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { state.appScope.launch { state.deleteItem(current.id) }; onClose() }, contentPadding = PaddingValues(start = 16.dp)) {
                        Text(stringResource(R.string.viewer_delete), color = cs.error, fontWeight = FontWeight.Normal, fontSize = 16.sp)
                    }
                }
            }
            reporting?.let { item ->
                ReportDialog(state, item.id, item.uploader, uploaderName(state, item.uploader)) { sent -> reporting = null; if (sent) onClose() }
            }
        }
    }
}

/** Una foto destapada, con zoom (pellizco), arrastre y doble toque. Si aún era nueva, primero la acepta. */
@Composable
private fun ViewerPhoto(state: AppState, item: Api.Item, onZoomed: (Boolean) -> Unit) {
    val cs = MaterialTheme.colorScheme
    var bitmap by remember(item.id) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var error by remember(item.id) { mutableStateOf<String?>(null) }
    val errDecode = stringResource(R.string.viewer_err_decode)
    val errContent = stringResource(R.string.viewer_err_content)
    val accepted = item.status == "shared"
    LaunchedEffect(item.id, accepted) {
        if (bitmap != null) return@LaunchedEffect
        if (!accepted) {
            state.appScope.launch { state.confirm(item.id) }.join()   // al aceptarla cambia su estado y esto vuelve a empezar
            if (state.items.none { it.id == item.id && it.status == "shared" }) error = errContent
            return@LaunchedEffect
        }
        error = null
        val bytes = state.content(item.id)
        if (bytes == null) { error = errContent; return@LaunchedEffect }
        bitmap = withContext(Dispatchers.Default) { runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull() }
        if (bitmap == null) error = errDecode
    }

    var scale by remember { mutableStateOf(1f) }
    var offX by remember { mutableStateOf(0f) }
    var offY by remember { mutableStateOf(0f) }
    fun zoomTo(s: Float, x: Float, y: Float) { scale = s; offX = x; offY = y; onZoomed(s > Zoom.MIN) }
    DisposableEffect(Unit) { onDispose { if (scale > Zoom.MIN) onZoomed(false) } }   // si la foto desaparece ampliada
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val bmp = bitmap
        if (bmp != null) Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = stringResource(R.string.viewer_photo_desc),
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
                .pointerInput(Unit) { detectTapGestures(onDoubleTap = { zoomTo(Zoom.doubleTap(scale), 0f, 0f) }) }
                .pointerInput(Unit) {
                    // Un dedo sobre la foto sin ampliar es para pasar a otra: ese gesto se deja a la lista.
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val e = awaitPointerEvent()
                            if (scale > Zoom.MIN || e.changes.count { it.pressed } > 1) {
                                val s = Zoom.scale(scale, e.calculateZoom())
                                val pan = e.calculatePan()
                                zoomTo(s, Zoom.pan(offX + pan.x, s, size.width.toFloat()), Zoom.pan(offY + pan.y, s, size.height.toFloat()))
                                e.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        } while (e.changes.any { it.pressed })
                    }
                }
                .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offX, translationY = offY)
        )
        else if (error != null) Text(error!!, color = cs.error, fontSize = 15.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(24.dp))
        else Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(Modifier.padding(16.dp), color = Color.White)
            Text(stringResource(R.string.viewer_decrypting), fontSize = 13.sp, color = Color(0xFFCCCCCC))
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
    Text(text, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant,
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
    ModalBottomSheet(onDismissRequest = onClose, containerColor = cs.background,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 32.dp).verticalScroll(rememberScrollState())) {
            Text(stringResource(R.string.settings), fontSize = 24.sp, fontWeight = FontWeight.Medium)

            OutlinedTextField(nameInput, { nameInput = it.take(Names.MAX) },
                label = { Text(stringResource(R.string.settings_name_label)) }, singleLine = true, colors = fieldColors(),
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp))
            val cleaned = Names.clean(nameInput)
            if (cleaned.isNotEmpty() && cleaned != state.myName) {
                TextButton(onClick = { scope.launch { state.saveName(nameInput) } }, shape = PillShape,
                    modifier = Modifier.padding(top = 4.dp).heightIn(min = 48.dp)) { Text(stringResource(R.string.save_name), fontWeight = FontWeight.Medium) }
            }

            Row(Modifier.fillMaxWidth().padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.settings_grace), fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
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
                        TextButton(onClick = { reportingMember = m }) { Text(stringResource(R.string.report), fontWeight = FontWeight.Medium) }
                        TextButton(onClick = { blocking = m }) { Text(stringResource(R.string.block), color = cs.error, fontWeight = FontWeight.Medium) }
                        TextButton(onClick = { removing = m }) { Text(stringResource(R.string.member_remove), color = cs.error, fontWeight = FontWeight.Medium) }
                    }
                }
            }

            HorizontalDivider(Modifier.padding(top = 22.dp), color = Hairline)
            SectionTitle(stringResource(R.string.settings_delete_title))
            DangerButton(stringResource(R.string.settings_leave)) { deleteMine = true; confirmingLeave = true }
            HorizontalDivider(color = Hairline)
            DangerButton(stringResource(R.string.settings_clear)) { confirmingClear = true }
            HorizontalDivider(color = Hairline)
            DangerButton(stringResource(R.string.settings_destroy)) { confirmingGroup = true }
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
                if (state.keyHolders == KeyHolders.ONLY_ME) Text(stringResource(R.string.leave_only_key), color = cs.error, modifier = Modifier.padding(top = 12.dp))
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
                fontSize = if (remaining > 0) 72.sp else 34.sp, fontWeight = FontWeight.Medium, color = cs.error)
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
