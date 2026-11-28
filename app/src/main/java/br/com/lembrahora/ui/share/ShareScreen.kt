package br.com.lembrahora.ui.share

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Laptop
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import br.com.lembrahora.data.Reminder
import br.com.lembrahora.share.ShareMode
import br.com.lembrahora.share.SharePhase
import br.com.lembrahora.share.ShareViewModel
import br.com.lembrahora.share.localsend.DiscoveredPeer
import br.com.lembrahora.ui.theme.Panel

/** Tela de compartilhamento baseada no LocalSend Protocol v2.2. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShareScreen(initialReminderIds: Set<Long>, onDismiss: () -> Unit) {
    val vm: ShareViewModel = viewModel()
    val state by vm.uiState.collectAsState()
    val reminders by vm.reminders.collectAsState()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, vm, initialReminderIds) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> vm.onSheetOpened(initialReminderIds)
                Lifecycle.Event.ON_STOP -> vm.onSheetDismissed()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            vm.onSheetDismissed()
        }
    }

    ModalBottomSheet(
        onDismissRequest = {
            vm.onSheetDismissed()
            onDismiss()
        },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    "Compartilhar",
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = {
                    vm.onSheetDismissed()
                    onDismiss()
                }) {
                    Icon(Icons.Rounded.Close, contentDescription = "Fechar")
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    Icons.Rounded.Smartphone,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    state.localDeviceName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModeChip("Enviar", Icons.AutoMirrored.Rounded.Send, state.mode == ShareMode.SEND) { vm.selectMode(ShareMode.SEND) }
                ModeChip("Receber", Icons.Rounded.Smartphone, state.mode == ShareMode.RECEIVE) { vm.selectMode(ShareMode.RECEIVE) }
                ModeChip("Sincronizar", Icons.Rounded.Sync, state.mode == ShareMode.SYNC) { vm.selectMode(ShareMode.SYNC) }
            }

            StatusLine(state.phase, state.statusMessage, state.errorMessage)

            state.pendingFirstContact?.let { peer ->
                Panel {
                    Text("Novo dispositivo", style = MaterialTheme.typography.titleMedium)
                    Text("Conectar a ${peer.alias.ifBlank { peer.host }}?")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { vm.confirmFirstContact(false) }) { Text("Cancelar") }
                        Button(onClick = { vm.confirmFirstContact(true) }) { Text("Conectar") }
                    }
                }
            }

            state.incomingRequest?.let { request ->
                Panel {
                    Text("Solicitação de ${request.sender}", style = MaterialTheme.typography.titleMedium)
                    Text("${request.fileCount} arquivo(s) • ${formatBytes(request.totalBytes)}")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = vm::rejectIncomingRequest) { Text("Recusar") }
                        Button(onClick = vm::acceptIncomingRequest) { Text("Aceitar") }
                    }
                }
            }

            state.incomingSummary?.let { summary ->
                Panel {
                    Text("Recebido de ${summary.sender}", style = MaterialTheme.typography.titleMedium)
                    Text("${summary.reminders.size} lembrete(s)" + if (summary.audioCount > 0) " • ${summary.audioCount} áudio(s)" else "")
                    Text(
                        summary.reminders.take(3).joinToString(", ") { reminder -> reminder.title },
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { vm.confirmImport(false) }) { Text("Não importar") }
                        Button(onClick = { vm.confirmImport(true) }) { Text("Importar") }
                    }
                }
            }

            when (state.mode) {
                ShareMode.RECEIVE -> ReceiveContent(state.phase, state.serverRunning)
                ShareMode.SEND, ShareMode.SYNC -> {
                    val selected = reminders.filter { reminder -> reminder.id in state.selectedReminderIds }
                    if (state.mode == ShareMode.SEND) SelectedReminders(selected)
                    DeviceList(
                        devices = state.devices,
                        selected = state.selectedDevice,
                        onSelect = vm::selectDevice,
                    )
                    if (state.phase == SharePhase.NO_DEVICES_FOUND) {
                        OutlinedButton(onClick = vm::restartDiscovery, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp))
                            Spacer(Modifier.size(8.dp))
                            Text("Tentar novamente")
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.phase == SharePhase.TRANSFERRING) {
                            OutlinedButton(onClick = vm::cancelActiveOperation) { Text("Cancelar") }
                        }
                        Button(
                            onClick = if (state.mode == ShareMode.SEND) vm::sendSelected else vm::startSync,
                            enabled = state.selectedDevice != null &&
                                state.phase !in setOf(SharePhase.TRANSFERRING, SharePhase.AWAITING_CONFIRMATION),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(if (state.mode == ShareMode.SEND) Icons.AutoMirrored.Rounded.Send else Icons.Rounded.Sync, null)
                            Spacer(Modifier.size(8.dp))
                            Text(if (state.mode == ShareMode.SEND) "Enviar" else "Sincronizar")
                        }
                    }
                }
            }

            state.resultMessage?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }

            DiagnosticsSection(state, vm::toggleDiagnostics)
        }
    }
}

@Composable
private fun ModeChip(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = { Icon(icon, null, Modifier.size(16.dp)) },
    )
}

@Composable
private fun StatusLine(phase: SharePhase, message: String, error: String?) {
    val busy = phase in setOf(
        SharePhase.STARTING, SharePhase.SEARCHING, SharePhase.TRANSFERRING, SharePhase.AWAITING_CONFIRMATION,
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(
            error ?: message,
            style = MaterialTheme.typography.bodyMedium,
            color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ReceiveContent(phase: SharePhase, serverRunning: Boolean) {
    Panel {
        Text(
            when {
                serverRunning -> "Disponível para receber"
                phase == SharePhase.STARTING -> "Preparando recebimento…"
                else -> "Recebimento indisponível"
            },
            style = MaterialTheme.typography.titleMedium,
        )
        if (serverRunning) {
            Text(
                if (phase == SharePhase.AWAITING_CONFIRMATION) "Aguardando sua confirmação."
                else "Outros dispositivos podem enviar lembretes para este aparelho.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SelectedReminders(reminders: List<Reminder>) {
    Panel {
        Text("Lembretes selecionados: ${reminders.size}", style = MaterialTheme.typography.titleSmall)
        reminders.take(4).forEach {
            Text("• ${it.title}", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (reminders.size > 4) Text("+ ${reminders.size - 4}", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun DeviceList(devices: List<DiscoveredPeer>, selected: DiscoveredPeer?, onSelect: (DiscoveredPeer) -> Unit) {
    Text("Dispositivos na rede", style = MaterialTheme.typography.titleSmall)
    if (devices.isEmpty()) {
        Text(
            "Procurando dispositivos…",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.height(200.dp)) {
        items(devices, key = { it.key }) { device ->
            val isSelected = selected?.key == device.key
            Card(
                onClick = { onSelect(device) },
                colors = CardDefaults.cardColors(
                    containerColor = if (isSelected) MaterialTheme.colorScheme.secondaryContainer
                    else MaterialTheme.colorScheme.surfaceContainerHigh,
                ),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        if (device.deviceType == "desktop") Icons.Rounded.Laptop else Icons.Rounded.Smartphone,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Column(Modifier.weight(1f)) {
                        Text(device.alias.ifBlank { "Dispositivo" }, fontWeight = FontWeight.Medium, maxLines = 1)
                        Text(
                            listOfNotNull(device.deviceModel, device.deviceType).joinToString(" • "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticsSection(state: br.com.lembrahora.share.ShareUiState, onToggle: () -> Unit) {
    val d = state.diagnostics
    TextButtonRow(onToggle, state.diagnosticsExpanded)
    AnimatedVisibility(state.diagnosticsExpanded) {
        Panel {
            DiagnosticLine("Interface", d.interfaceName)
            DiagnosticLine("Endereço local", d.address)
            DiagnosticLine("Sub-rede", d.subnet)
            DiagnosticLine("Servidor HTTPS", d.serverState)
            DiagnosticLine("Porta", d.port.toString())
            DiagnosticLine("Socket UDP", d.udpState)
            DiagnosticLine("MulticastLock", d.multicastLock)
            DiagnosticLine("Anúncios enviados", d.announcementsSent.toString())
            DiagnosticLine("Anúncios recebidos", d.announcementsReceived.toString())
            DiagnosticLine("Respostas HTTP", d.httpResponses.toString())
            DiagnosticLine("Requisições atendidas", d.httpServed.toString())
            DiagnosticLine("Último erro", d.lastError ?: "—")
            state.permissions.forEach { (name, granted) -> DiagnosticLine(name, if (granted) "declarada" else "ausente") }
        }
    }
}

@Composable
private fun TextButtonRow(onClick: () -> Unit, expanded: Boolean) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Text(if (expanded) "Ocultar diagnóstico" else "Diagnóstico avançado")
        Spacer(Modifier.size(8.dp))
        Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null)
    }
}

@Composable
private fun DiagnosticLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> "${bytes / (1024 * 1024)} MB"
}
