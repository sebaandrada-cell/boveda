package com.appparejas

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Groups.kt — Lista de grupos. La lista ocupa el centro y se desplaza; las acciones (unirse con
 * código, crear grupo) quedan fijas abajo, al alcance del pulgar. Cerrar sesión y eliminar la
 * cuenta viven en el menú de arriba, lejos del botón principal.
 */
private val ActionShape = RoundedCornerShape(20.dp)
private val InputShape = RoundedCornerShape(18.dp)

@Composable
fun GroupsScreen(state: AppState) {
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    var newName by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmNewCode by remember { mutableStateOf(false) }
    val links = LocalUriHandler.current
    val termsUrl = BuildConfig.BASE_URL + stringResource(R.string.terms_path)
    LaunchedEffect(Unit) { while (true) { state.refresh(); delay(5000) } }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp)) {
        GroupsTopBar(onLogout = { scope.launch { state.logout() } }, onNewCode = { confirmNewCode = true },
            onBlocked = { state.appScope.launch { state.showBlocked() } },
            onTerms = { runCatching { links.openUri(termsUrl) } }, onDelete = { confirmDelete = true })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 12.dp)) {
            if (state.recoveryPhraseToShow != null) StatusStrip(stringResource(R.string.recovery_pending), cs.primaryContainer,
                cs.onPrimaryContainer, stringResource(R.string.recovery_pending_show), Modifier.padding(bottom = 10.dp)) { state.showRecoveryCode() }
            Text(stringResource(R.string.groups_title), fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.ExtraBold)
            Text(stringResource(R.string.groups_subtitle), color = cs.onSurfaceVariant, fontSize = 15.sp,
                modifier = Modifier.padding(top = 6.dp, bottom = 18.dp))
            if (state.vaults.isEmpty()) {
                Text(stringResource(R.string.groups_empty), color = cs.onSurfaceVariant, fontSize = 15.sp,
                    modifier = Modifier.padding(vertical = 8.dp))
            }
            state.vaults.forEach { v ->
                GroupCard(v.name ?: stringResource(R.string.group_default_name),
                    stringResource(R.string.group_members, v.memberCount, v.maxMembers)) {
                    state.appScope.launch { state.enterGroup(v.id) }
                }
            }
        }
        state.error?.let { ErrorText(it) }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // Lo escrito se queda como está (cambiarlo a cada tecla pierde letras al escribir deprisa), salvo que ya haya un código dentro.
            OutlinedTextField(state.joinCode, { if (it != state.joinCode) state.error = null; state.joinCode = InviteKey.find(it) ?: it }, label = { Text(stringResource(R.string.invite_code)) },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                singleLine = true, shape = InputShape, colors = fieldColors(), modifier = Modifier.weight(1f))
            FilledTonalButton(
                onClick = { state.appScope.launch { state.join() } },
                enabled = state.joinCode.isNotBlank() && !state.joining, shape = InputShape, modifier = Modifier.height(56.dp)
            ) { Text(stringResource(R.string.join), fontWeight = FontWeight.Bold) }
        }
        Spacer(Modifier.height(12.dp))
        if (creating) {
            OutlinedTextField(newName, { newName = it }, label = { Text(stringResource(R.string.group_name_label)) },
                singleLine = true, shape = InputShape, colors = fieldColors(), modifier = Modifier.fillMaxWidth())
            Button(
                onClick = { val n = newName; newName = ""; creating = false; state.appScope.launch { state.createGroup(n) } },
                enabled = newName.isNotBlank(), shape = ActionShape,
                modifier = Modifier.fillMaxWidth().height(54.dp).padding(top = 8.dp)
            ) { Text(stringResource(R.string.create_group), fontWeight = FontWeight.Bold, fontSize = 16.sp) }
        } else {
            Button(onClick = { creating = true }, shape = ActionShape, modifier = Modifier.fillMaxWidth().height(54.dp)) {
                Text(stringResource(R.string.new_group), fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
        }
        Spacer(Modifier.height(20.dp))
    }

    state.blocked?.let { list ->
        AlertDialog(
            onDismissRequest = { state.blocked = null },
            title = { Text(stringResource(R.string.blocked_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(if (list.isEmpty()) R.string.blocked_empty else R.string.blocked_text))
                    list.forEach { p ->
                        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(p.name ?: stringResource(R.string.member_someone), modifier = Modifier.weight(1f))
                            TextButton(onClick = { state.appScope.launch { state.unblock(p.userId) } }) { Text(stringResource(R.string.unblock)) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { state.blocked = null }) { Text(stringResource(R.string.close)) } }
        )
    }
    if (confirmNewCode) AlertDialog(
        onDismissRequest = { confirmNewCode = false },
        title = { Text(stringResource(R.string.recovery_new)) },
        text = { Text(stringResource(R.string.recovery_new_text)) },
        confirmButton = {
            TextButton(onClick = { confirmNewCode = false; state.appScope.launch { state.renewRecoveryCode() } }) {
                Text(stringResource(R.string.continue_btn))
            }
        },
        dismissButton = { TextButton(onClick = { confirmNewCode = false }) { Text(stringResource(R.string.cancel)) } }
    )
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(stringResource(R.string.delete_title)) },
        text = { Text(stringResource(R.string.delete_text)) },
        confirmButton = {
            TextButton(onClick = { confirmDelete = false; state.appScope.launch { state.deleteAccount() } }) {
                Text(stringResource(R.string.delete), color = cs.error)
            }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
private fun GroupsTopBar(onLogout: () -> Unit, onNewCode: () -> Unit, onBlocked: () -> Unit, onTerms: () -> Unit, onDelete: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    val more = stringResource(R.string.menu_more)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        VaultLogo(doorSize = 26.dp)
        Text(stringResource(R.string.app_name), fontSize = 19.sp, fontWeight = FontWeight.ExtraBold)
        Spacer(Modifier.weight(1f))
        Box {
            IconButton(onClick = { open = true }, modifier = Modifier.semantics { contentDescription = more }) {
                Text("⋮", fontSize = 24.sp, color = cs.onSurfaceVariant)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.recovery_new)) }, onClick = { open = false; onNewCode() })
                DropdownMenuItem(text = { Text(stringResource(R.string.blocked_title)) }, onClick = { open = false; onBlocked() })
                DropdownMenuItem(text = { Text(stringResource(R.string.terms_title)) }, onClick = { open = false; onTerms() })
                DropdownMenuItem(text = { Text(stringResource(R.string.logout)) }, onClick = { open = false; onLogout() })
                DropdownMenuItem(text = { Text(stringResource(R.string.delete_account), color = cs.error) },
                    onClick = { open = false; onDelete() })
            }
        }
    }
}
