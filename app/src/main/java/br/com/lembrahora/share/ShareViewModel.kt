package br.com.lembrahora.share

import android.app.Application
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import br.com.lembrahora.share.localsend.DiscoveredPeer
import br.com.lembrahora.share.localsend.HttpResult
import br.com.lembrahora.share.localsend.LocalSendClient
import br.com.lembrahora.share.localsend.LocalSendDiagnostics
import br.com.lembrahora.share.localsend.LocalSendDiscovery
import br.com.lembrahora.share.localsend.LocalSendFile
import br.com.lembrahora.share.localsend.LocalSendIdentity
import br.com.lembrahora.share.localsend.LocalSendJson
import br.com.lembrahora.share.localsend.LocalSendServer
import br.com.lembrahora.share.localsend.LocalSendServerEvents
import br.com.lembrahora.share.localsend.NetworkInfoProvider
import br.com.lembrahora.share.localsend.OutgoingTransferFile
import br.com.lembrahora.share.localsend.PeerInfo
import br.com.lembrahora.share.localsend.PinStore
import br.com.lembrahora.share.localsend.PrepareDecision
import br.com.lembrahora.share.localsend.PrepareUploadRequest
import br.com.lembrahora.share.localsend.PrepareUploadResponse
import br.com.lembrahora.share.localsend.REMINDER_FILE_NAME
import br.com.lembrahora.share.localsend.ReminderFile
import br.com.lembrahora.share.localsend.ReminderTransferFormat
import br.com.lembrahora.share.localsend.TransferAudio
import br.com.lembrahora.share.localsend.UploadReceipt
import br.com.lembrahora.data.Reminder
import br.com.lembrahora.data.db.ReminderDatabase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID

internal enum class ShareMode { SEND, RECEIVE, SYNC }

internal enum class SharePhase {
    IDLE, STARTING, SEARCHING, DEVICES_FOUND, NO_DEVICES_FOUND,
    AWAITING_CONFIRMATION, TRANSFERRING, COMPLETED, FAILED,
}

internal data class IncomingRequestUi(
    val sessionId: String,
    val sender: String,
    val fileCount: Int,
    val totalBytes: Long,
)

internal data class IncomingSummaryUi(
    val sender: String,
    val reminders: List<Reminder>,
    val audioCount: Int,
    val isSync: Boolean,
)

internal data class ShareUiState(
    val mode: ShareMode = ShareMode.RECEIVE,
    val phase: SharePhase = SharePhase.IDLE,
    val serverRunning: Boolean = false,
    val statusMessage: String = "",
    val errorMessage: String? = null,
    val localDeviceName: String = Build.MODEL,
    val fingerprint: String = "",
    val devices: List<DiscoveredPeer> = emptyList(),
    val selectedDevice: DiscoveredPeer? = null,
    val selectedReminderIds: Set<Long> = emptySet(),
    val incomingRequest: IncomingRequestUi? = null,
    val incomingSummary: IncomingSummaryUi? = null,
    val importSessionId: String? = null,
    val sendSuccessCount: Int? = null,
    val pendingFirstContact: DiscoveredPeer? = null,
    val resultMessage: String? = null,
    val diagnostics: LocalSendDiagnostics.Snapshot = LocalSendDiagnostics.snapshot(),
    val diagnosticsExpanded: Boolean = false,
    val permissions: List<Pair<String, Boolean>> = emptyList(),
)

private data class PendingSync(
    val sessionId: String,
    val host: String,
    val result: CompletableDeferred<SyncApplyResult> = CompletableDeferred(),
)

private data class SentEnvelope(val reminderCount: Int, val receipt: UploadReceipt?)

class ShareViewModel(app: Application) : AndroidViewModel(app) {
    private val app: Application = getApplication()
    private val networkInfo = NetworkInfoProvider(app)
    private val identity by lazy {
        LocalSendIdentity.load(app, listOfNotNull(networkInfo.current()?.address))
    }
    private val pins = PinStore(app)
    private val client by lazy { LocalSendClient(identity, pins) }
    private val transferCache by lazy {
        File(app.cacheDir, "localsend").apply { deleteRecursively() }
    }

    val reminders = ReminderDatabase.get(app).reminderDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _uiState = MutableStateFlow(ShareUiState())
    internal val uiState: StateFlow<ShareUiState> = _uiState.asStateFlow()

    private var server: LocalSendServer? = null
    private var networkJob: Job? = null
    private var operationJob: Job? = null
    private var discovery: LocalSendDiscovery? = null
    private var diagnosticsJob: Job? = null
    private var noDevicesJob: Job? = null
    private var expiryJob: Job? = null

    private val incomingDecision = mutableMapOf<String, CompletableDeferred<Boolean>>()
    private val importDecision = mutableMapOf<String, CompletableDeferred<Boolean>>()
    private val firstContactDecision = mutableMapOf<String, CompletableDeferred<Boolean>>()
    private var activeSessionId: String? = null
    private var activePeer: DiscoveredPeer? = null
    private var incomingSessionId: String? = null
    private var pendingSync: PendingSync? = null
    private var opened = false

    private val handler = CoroutineExceptionHandler { _, error ->
        LocalSendDiagnostics.fail("Falha na comunicação (${error.javaClass.simpleName}).")
        fail("Falha na comunicação com o dispositivo.")
    }

    private val serverEvents = object : LocalSendServerEvents {
        override fun onRegister(info: PeerInfo, sourceHost: String) {
            if (info.fingerprint.equals(identity.fingerprint, ignoreCase = true)) return
            onPeerDiscovered(
                DiscoveredPeer(
                    fingerprint = info.fingerprint,
                    alias = info.alias,
                    host = sourceHost,
                    port = info.port,
                    protocol = info.protocol,
                    deviceModel = info.deviceModel,
                    deviceType = info.deviceType,
                    download = info.download,
                    viaMulticast = false,
                )
            )
        }

        override suspend fun onPrepareUpload(
            info: PeerInfo,
            files: List<LocalSendFile>,
            sourceHost: String,
            pin: String?,
        ): PrepareDecision = withContext(Dispatchers.Main.immediate) {
            if (files.none { it.fileName == REMINDER_FILE_NAME }) return@withContext PrepareDecision.Rejected
            if (incomingSessionId != null || importDecision.isNotEmpty()) return@withContext PrepareDecision.Busy
            val sync = pendingSync
            if (sync != null && sync.host != sourceHost) return@withContext PrepareDecision.Busy
            val sessionId = UUID.randomUUID().toString()
            val tokens = files.associate { it.id to UUID.randomUUID().toString() }
            incomingSessionId = sessionId
            val deferred = CompletableDeferred<Boolean>()
            incomingDecision[sessionId] = deferred
            _uiState.update {
                it.copy(
                    phase = SharePhase.AWAITING_CONFIRMATION,
                    incomingRequest = IncomingRequestUi(
                        sessionId = sessionId,
                        sender = info.alias.ifBlank { "Dispositivo na rede" },
                        fileCount = files.size,
                        totalBytes = files.sumOf { file -> file.size },
                    ),
                    statusMessage = "Solicitação recebida de ${info.alias}",
                    errorMessage = null,
                )
            }
            val accepted = try {
                withTimeoutOrNull(60_000L) { deferred.await() } == true
            } finally {
                incomingDecision.remove(sessionId)
            }
            if (accepted) {
                _uiState.update {
                    it.copy(
                        incomingRequest = null,
                        phase = SharePhase.TRANSFERRING,
                        statusMessage = "Recebendo arquivos de ${info.alias}…",
                    )
                }
                PrepareDecision.Accepted(tokens, sessionId)
            } else {
                incomingSessionId = null
                _uiState.update {
                    it.copy(
                        incomingRequest = null,
                        phase = if (it.selectedDevice != null || it.devices.isNotEmpty()) SharePhase.DEVICES_FOUND else SharePhase.SEARCHING,
                        statusMessage = "Solicitação recusada.",
                    )
                }
                PrepareDecision.Rejected
            }
        }

        override fun onUploadComplete(
            sessionId: String,
            files: Map<String, File>,
            info: PeerInfo?,
            sourceHost: String,
        ): Deferred<UploadReceipt> {
            return viewModelScope.async {
                try {
                    if (!opened) return@async UploadReceipt.DECLINED
                    processIncoming(sessionId, files, info, sourceHost)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    LocalSendDiagnostics.fail("Falha ao processar o arquivo recebido (${error.javaClass.simpleName}).")
                    fail("Falha ao processar o arquivo recebido.")
                    UploadReceipt.FAILED
                } finally {
                    if (incomingSessionId == sessionId) incomingSessionId = null
                    withContext(NonCancellable + Dispatchers.IO) {
                        files.values.firstOrNull()?.parentFile?.deleteRecursively()
                    }
                }
            }
        }

        override fun onCancel(sessionId: String) {
            viewModelScope.launch {
                incomingDecision[sessionId]?.complete(false)
                importDecision[sessionId]?.complete(false)
                if (incomingSessionId == sessionId) {
                    incomingSessionId = null
                    fail("A transferência recebida foi encerrada.")
                }
            }
        }
    }

    internal fun onOpened(initialReminderIds: Set<Long>) {
        if (opened) return
        opened = true
        _uiState.update {
            it.copy(
                selectedReminderIds = initialReminderIds,
                mode = if (initialReminderIds.isEmpty()) ShareMode.RECEIVE else ShareMode.SEND,
            )
        }
        start()
    }

    internal fun selectMode(mode: ShareMode) {
        if (_uiState.value.mode == mode) return
        if (_uiState.value.phase in setOf(SharePhase.AWAITING_CONFIRMATION, SharePhase.TRANSFERRING)) return
        _uiState.update {
            if (!it.serverRunning) it.copy(mode = mode) else it.copy(
                mode = mode,
                resultMessage = null,
                errorMessage = null,
                incomingSummary = null,
                phase = SharePhase.SEARCHING,
            )
        }
        noDevicesJob?.cancel()
        discovery?.cancelSubnetScan()
    }

    internal fun selectDevice(peer: DiscoveredPeer) {
        _uiState.update { it.copy(selectedDevice = peer, errorMessage = null) }
    }

    private fun start() {
        networkJob?.cancel()
        networkJob = viewModelScope.launch(handler) {
            stopNetwork()
            LocalSendDiagnostics.reset()
            _uiState.update { it.copy(phase = SharePhase.STARTING, errorMessage = null) }
            val network = networkInfo.refresh()
            if (network == null) {
                fail("Nenhuma rede Wi-Fi/Ethernet ativa foi encontrada.")
                return@launch
            }
            val filesRoot = withContext(Dispatchers.IO) { transferCache }
            val server = try {
                LocalSendServer(identity, serverEvents, filesRoot, Build.MODEL)
            } catch (error: Exception) {
                val message = "Falha ao iniciar o servidor HTTPS."
                LocalSendDiagnostics.fail("$message (${error.javaClass.simpleName})")
                fail(message)
                _uiState.update { it.copy(diagnostics = LocalSendDiagnostics.snapshot()) }
                return@launch
            }
            this@ShareViewModel.server = server
            val serverJob = server.start()

            val discovered = LocalSendDiscovery(
                identity = identity,
                networkInfo = networkInfo,
                client = client,
                alias = Build.MODEL,
                serverPort = { server.port },
                onPeer = ::onPeerDiscovered,
                onError = { message -> LocalSendDiagnostics.fail(message) },
            )
            this@ShareViewModel.discovery = discovered
            discovered.start()

            _uiState.update {
                it.copy(
                    phase = SharePhase.SEARCHING,
                    serverRunning = serverJob.isActive,
                    statusMessage = "Procurando dispositivos na rede local…",
                    fingerprint = identity.fingerprint,
                    permissions = networkInfo.permissionStatus(),
                    errorMessage = null,
                )
            }
            scheduleNoDevices()
            startDiagnostics()
            serverJob.join()
            if (this@ShareViewModel.server === server) {
                stopNetwork()
                val message = "O servidor HTTPS foi interrompido."
                LocalSendDiagnostics.fail(message)
                fail(message)
                _uiState.update { it.copy(diagnostics = LocalSendDiagnostics.snapshot()) }
            }
        }
    }

    private fun onPeerDiscovered(peer: DiscoveredPeer) {
        _uiState.update { current ->
            val existing = current.devices.firstOrNull { it.key == peer.key }
            val updated = if (existing != null) existing.updatedFrom(peer) else peer
            val devices = (current.devices.filterNot { it.key == peer.key } + updated)
                .sortedBy { it.alias.lowercase() }
            val visible = devices.filter { System.currentTimeMillis() - it.lastSeenMillis < 60_000L }
            val selected = current.selectedDevice?.takeIf { it.key in visible.map { device -> device.key } }
            val discovering = current.phase in setOf(
                SharePhase.SEARCHING, SharePhase.NO_DEVICES_FOUND, SharePhase.DEVICES_FOUND,
            )
            current.copy(
                devices = visible,
                selectedDevice = selected ?: if (current.mode != ShareMode.RECEIVE) visible.firstOrNull() else null,
                phase = if (discovering) SharePhase.DEVICES_FOUND else current.phase,
                statusMessage = if (discovering) "Dispositivos encontrados: ${visible.size}" else current.statusMessage,
            )
        }
        noDevicesJob?.cancel()
    }

    private fun scheduleNoDevices() {
        noDevicesJob?.cancel()
        noDevicesJob = viewModelScope.launch(handler) {
            delay(6_000L)
            if (_uiState.value.devices.isEmpty()) {
                _uiState.update {
                    if (it.phase == SharePhase.SEARCHING) it.copy(statusMessage = "Buscando também na sub-rede local…") else it
                }
                discovery?.probeSubnet()
            }
            delay(14_000L)
            if (_uiState.value.devices.isEmpty()) {
                discovery?.cancelSubnetScan()
                _uiState.update {
                    if (it.phase != SharePhase.SEARCHING) it else it.copy(
                        phase = SharePhase.NO_DEVICES_FOUND,
                        statusMessage = "Nenhum dispositivo encontrado nesta rede.",
                    )
                }
            }
        }
        expiryJob?.cancel()
        expiryJob = viewModelScope.launch {
            while (isActive) {
                delay(5_000L)
                val now = System.currentTimeMillis()
                _uiState.update { state ->
                    val devices = state.devices.filter { now - it.lastSeenMillis < 60_000L }
                    if (devices.size == state.devices.size) state else state.copy(
                        devices = devices,
                        selectedDevice = state.selectedDevice?.takeIf { it.key in devices.map { d -> d.key } },
                        phase = if (devices.isEmpty() && state.phase == SharePhase.DEVICES_FOUND) {
                            SharePhase.NO_DEVICES_FOUND
                        } else state.phase,
                    )
                }
            }
        }
    }

    private fun startDiagnostics() {
        diagnosticsJob?.cancel()
        diagnosticsJob = viewModelScope.launch {
            while (isActive) {
                _uiState.update { it.copy(diagnostics = LocalSendDiagnostics.snapshot()) }
                delay(1_000L)
            }
        }
    }

    internal fun restartDiscovery() {
        _uiState.update { it.copy(devices = emptyList(), selectedDevice = null, errorMessage = null) }
        start()
    }

    internal fun toggleDiagnostics() {
        _uiState.update { it.copy(diagnosticsExpanded = !it.diagnosticsExpanded) }
    }

    internal fun confirmFirstContact(accepted: Boolean) {
        val peer = _uiState.value.pendingFirstContact ?: return
        firstContactDecision.remove(peer.key)?.complete(accepted)
        _uiState.update { it.copy(pendingFirstContact = null) }
    }

    internal fun acceptIncomingRequest() {
        val id = _uiState.value.incomingRequest?.sessionId ?: return
        incomingDecision[id]?.complete(true)
    }

    internal fun rejectIncomingRequest() {
        val id = _uiState.value.incomingRequest?.sessionId ?: return
        incomingDecision[id]?.complete(false)
    }

    internal fun confirmImport(accepted: Boolean) {
        val id = _uiState.value.importSessionId ?: return
        importDecision[id]?.complete(accepted)
        _uiState.update { it.copy(importSessionId = null) }
    }

    internal fun sendSelected() {
        if (operationJob?.isActive == true) return
        val peer = _uiState.value.selectedDevice ?: return
        val ids = _uiState.value.selectedReminderIds
        if (ids.isEmpty()) return
        operationJob = viewModelScope.launch(handler) {
            val reminders = withContext(Dispatchers.IO) {
                ShareRepository(app).getAllReminders().filter { it.id in ids }
            }
            if (reminders.isEmpty()) {
                fail("Nenhum lembrete selecionado para enviar.")
                return@launch
            }
            if (!ensureTrust(peer)) return@launch
            _uiState.update {
                it.copy(phase = SharePhase.TRANSFERRING, statusMessage = "Preparando lembretes…", errorMessage = null, resultMessage = null)
            }
            val sent = sendEnvelope(
                peer,
                WireMessage.SendOffer(
                    transferId = UUID.randomUUID().toString(),
                    deviceName = Build.MODEL,
                    reminders = reminders.map(TransferCodec::toWireReminder),
                ),
                reminders,
            ) ?: return@launch
            val status = when (sent.receipt) {
                UploadReceipt.IMPORTED -> "${sent.reminderCount} lembrete(s) importado(s) no destinatário."
                UploadReceipt.DECLINED -> {
                    fail("O destinatário recusou a importação.")
                    return@launch
                }
                null -> "Arquivo enviado. A confirmação de importação está disponível no destinatário."
                else -> {
                    fail("O destinatário não confirmou a importação.")
                    return@launch
                }
            }
            _uiState.update {
                it.copy(
                    phase = SharePhase.COMPLETED,
                    statusMessage = status,
                    resultMessage = status,
                    sendSuccessCount = sent.reminderCount.takeIf { sent.receipt == UploadReceipt.IMPORTED },
                )
            }
        }
    }

    internal fun startSync() {
        if (operationJob?.isActive == true) return
        val peer = _uiState.value.selectedDevice ?: return
        operationJob = viewModelScope.launch(handler) {
            if (!ensureTrust(peer)) return@launch
            val sync = PendingSync(UUID.randomUUID().toString(), peer.host)
            pendingSync = sync
            _uiState.update {
                it.copy(phase = SharePhase.TRANSFERRING, statusMessage = "Comparando alterações…", errorMessage = null, resultMessage = null)
            }
            try {
                val repository = ShareRepository(app)
                val reminders = repository.getAllReminders()
                val tombstones = repository.getAllTombstones()
                val known = withContext(Dispatchers.IO) { AudioStorage.knownAudioSha256(app) }
                val hello = SyncEngine.buildSyncHello(sync.sessionId, Build.MODEL, reminders, tombstones, known)
                sendEnvelope(peer, hello, reminders) ?: return@launch
                _uiState.update {
                    if (it.incomingRequest != null || incomingSessionId != null) it
                    else it.copy(statusMessage = "Aguardando resposta de ${peer.alias}…")
                }
                val result = withTimeoutOrNull(120_000L) { sync.result.await() }
                if (result == null) fail("O outro dispositivo não concluiu a sincronização.")
                else showSyncResult(result)
            } finally {
                if (pendingSync === sync) pendingSync = null
            }
        }
    }

    private suspend fun ensureTrust(peer: DiscoveredPeer): Boolean {
        if (pins.get(peer.host) != null) return true
        val deferred = CompletableDeferred<Boolean>()
        firstContactDecision[peer.key] = deferred
        _uiState.update {
            it.copy(
                pendingFirstContact = peer,
                phase = SharePhase.AWAITING_CONFIRMATION,
                statusMessage = "Primeira conexão com ${peer.alias}. Confirme para continuar.",
            )
        }
        val accepted = runCatching { withTimeout(60_000L) { deferred.await() } }.getOrDefault(false)
        firstContactDecision.remove(peer.key)
        if (!accepted) {
            _uiState.update { it.copy(statusMessage = "Conexão cancelada.", phase = SharePhase.DEVICES_FOUND) }
        }
        return accepted
    }

    private suspend fun sendEnvelope(
        peer: DiscoveredPeer,
        message: WireMessage,
        reminders: List<Reminder>,
        knownAudio: Set<String> = emptySet(),
    ): SentEnvelope? {
        val repository = ShareRepository(app)
        val (wireReminders, audioFiles) = repository.prepareAudioForReminders(reminders, knownAudio)
        val envelope = ReminderFile(
            sender = Build.MODEL,
            message = when (message) {
                is WireMessage.SendOffer -> message.copy(reminders = wireReminders)
                is WireMessage.SyncData -> message.copy(reminders = wireReminders)
                else -> message
            },
            syncReminders = if (message is WireMessage.SyncHello) wireReminders else emptyList(),
            syncTombstones = if (message is WireMessage.SyncHello) message.tombstones else emptyList(),
            audioFiles = audioFiles.map { audio ->
                TransferAudio(
                    fileId = "audio-${audio.sha256.take(16)}",
                    fileName = audio.fileName,
                    sha256 = audio.sha256,
                    sizeBytes = audio.file.length(),
                )
            },
        )
        val jsonBytes = ReminderTransferFormat.encode(envelope)
        val jsonFile = withContext(Dispatchers.IO) {
            val directory = File(transferCache, "outgoing").apply { mkdirs() }
            File.createTempFile("lembra-hora-", ".json", directory).apply {
                try {
                    writeBytes(jsonBytes)
                } catch (error: Exception) {
                    delete()
                    throw error
                }
            }
        }
        val files = buildList {
            add(
                OutgoingTransferFile(
                    id = "reminders-${UUID.randomUUID()}",
                    file = jsonFile,
                    metadata = LocalSendFile(
                        id = "reminders-json",
                        fileName = REMINDER_FILE_NAME,
                        size = jsonBytes.size.toLong(),
                        fileType = "application/json",
                        sha256 = ReminderTransferFormat.sha256(jsonBytes),
                    ),
                )
            )
            audioFiles.forEach { audio ->
                add(
                    OutgoingTransferFile(
                        id = "audio-${audio.sha256.take(16)}",
                        file = audio.file,
                        metadata = LocalSendFile(
                            id = "audio-${audio.sha256.take(16)}",
                            fileName = audio.fileName,
                            size = audio.file.length(),
                            fileType = "audio/*",
                            sha256 = audio.sha256,
                        ),
                    )
                )
            }
        }
        try {
            return transferFiles(peer, files, waitForReceipt = message !is WireMessage.SyncHello)
                ?.let { SentEnvelope(wireReminders.size, it.receipt) }
        } finally {
            jsonFile.delete()
        }
    }

    private suspend fun transferFiles(
        peer: DiscoveredPeer,
        files: List<OutgoingTransferFile>,
        waitForReceipt: Boolean,
    ): HttpResult? {
        val prepare = client.prepareUpload(
            peer,
            PrepareUploadRequest(info = localInfo(), files = files.associate { it.metadata.id to it.metadata }),
        )
        if (prepare.code == 204) {
            fail("O destinatário encerrou a transferência sem solicitar os arquivos.")
            return null
        }
        if (prepare.code != 200) {
            fail("Preparação recusada pelo destinatário (HTTP ${prepare.code}).")
            return null
        }
        // Fingerprint lido do TLS, não do anúncio UDP: grava após confirmação.
        prepare.fingerprint?.let { pins.put(peer.host, it, peer.alias) }
        val response = runCatching { LocalSendJson.decode<PrepareUploadResponse>(prepare.body) }.getOrNull()
            ?: run { fail("Resposta de preparação inválida."); return null }
        activeSessionId = response.sessionId
        activePeer = peer
        val semaphore = Semaphore(4)
        try {
            val uploads = coroutineScope {
                files.map { outgoing ->
                    async {
                        semaphore.withPermit {
                            val token = response.files[outgoing.metadata.id] ?: return@withPermit null
                            client.upload(
                                peer = peer,
                                sessionId = response.sessionId,
                                fileId = outgoing.metadata.id,
                                token = token,
                                file = outgoing.file,
                                fileType = outgoing.metadata.fileType,
                                waitForReceipt = waitForReceipt,
                            )
                        }
                    }
                }.awaitAll()
            }
            if (uploads.any { it?.code != 200 }) {
                runCatching { client.cancel(peer, response.sessionId) }
                fail("O destinatário não aceitou todos os arquivos.")
                return null
            }
            return uploads.firstOrNull { it?.receipt != null } ?: uploads.first()
        } finally {
            if (activeSessionId == response.sessionId) {
                activeSessionId = null
                activePeer = null
            }
        }
    }

    private fun localInfo() = PeerInfo(
        alias = Build.MODEL,
        deviceModel = Build.MODEL,
        deviceType = "mobile",
        fingerprint = identity.fingerprint,
        port = server?.port ?: 53317,
        protocol = "https",
        download = false,
    )

    private suspend fun processIncoming(
        sessionId: String,
        files: Map<String, File>,
        info: PeerInfo?,
        sourceHost: String,
    ): UploadReceipt {
        val jsonFile = files.values.firstOrNull { it.name == REMINDER_FILE_NAME }
            ?: throw IllegalArgumentException("arquivo $REMINDER_FILE_NAME ausente")
        val envelope = withContext(Dispatchers.IO) {
            require(jsonFile.length() in 1L..TransferCodec.MAX_BYTES.toLong()) { "Tamanho inválido." }
            ReminderTransferFormat.decode(jsonFile.readBytes())
        }
        val response = pendingSync
        if (response != null) {
            val message = envelope.message
            require(message is WireMessage.SyncData && response.sessionId == message.sessionId &&
                response.host == sourceHost && info?.fingerprint?.equals(pins.get(sourceHost), ignoreCase = true) == true
            ) { "O arquivo não corresponde à resposta de sincronização esperada." }
        } else {
            require(envelope.message !is WireMessage.SyncData) { "Não há sincronização aguardando essa resposta." }
        }
        return when (val message = envelope.message) {
            is WireMessage.SendOffer -> {
                val reminders = message.reminders.map { wire ->
                    TransferCodec.toReminder(wire, audioUriResolver = { null })
                }
                val deferred = CompletableDeferred<Boolean>()
                importDecision[sessionId] = deferred
                _uiState.update {
                    it.copy(
                        incomingRequest = null,
                        incomingSummary = IncomingSummaryUi(
                            sender = envelope.sender,
                            reminders = reminders,
                            audioCount = envelope.audioFiles.size,
                            isSync = false,
                        ),
                        importSessionId = sessionId,
                        phase = SharePhase.AWAITING_CONFIRMATION,
                        statusMessage = "${envelope.sender} enviou ${reminders.size} lembrete(s). Confirme a importação.",
                    )
                }
                val accepted = runCatching { withTimeout(60_000L) { deferred.await() } }.getOrDefault(false)
                importDecision.remove(sessionId)
                _uiState.update { it.copy(importSessionId = null) }
                if (accepted) {
                    val audioMap = withContext(Dispatchers.IO) { verifyAudio(files.values, envelope.audioFiles) }
                    val imported = message.reminders.map { wire ->
                        TransferCodec.toReminder(wire, audioUriResolver = audioMap::get)
                    }
                    ShareRepository(app).import(imported, replace = false)
                    _uiState.update {
                        it.copy(
                            phase = SharePhase.COMPLETED,
                            incomingSummary = null,
                            statusMessage = "${reminders.size} lembrete(s) importado(s).",
                            resultMessage = "${reminders.size} lembrete(s) importado(s).",
                        )
                    }
                    UploadReceipt.IMPORTED
                } else {
                    _uiState.update {
                        it.copy(phase = SharePhase.DEVICES_FOUND, incomingSummary = null, statusMessage = "Importação cancelada.")
                    }
                    UploadReceipt.DECLINED
                }
            }

            is WireMessage.SyncHello -> {
                val peer = syncReplyPeer(sourceHost, info)
                val audioMap = withContext(Dispatchers.IO) { verifyAudio(files.values, envelope.audioFiles) }
                val result = applySync(envelope.syncReminders, envelope.syncTombstones, audioMap)
                _uiState.update {
                    it.copy(statusMessage = "Respondendo a ${peer.alias}…", phase = SharePhase.TRANSFERRING)
                }
                val repository = ShareRepository(app)
                val reply = WireMessage.SyncData(
                    sessionId = message.sessionId,
                    reminders = emptyList(),
                    tombstones = repository.getAllTombstones().map(TransferCodec::toWireTombstone),
                )
                val sent = sendEnvelope(peer, reply, repository.getAllReminders(), message.knownAudioSha256.toSet())
                if (sent?.receipt == UploadReceipt.SYNC_APPLIED) {
                    showSyncResult(result)
                    UploadReceipt.SYNC_APPLIED
                } else {
                    if (sent != null) fail("O iniciador não confirmou a aplicação da resposta.")
                    UploadReceipt.FAILED
                }
            }

            is WireMessage.SyncData -> {
                checkNotNull(response)
                val audioMap = withContext(Dispatchers.IO) { verifyAudio(files.values, envelope.audioFiles) }
                val result = applySync(message.reminders, message.tombstones, audioMap)
                response.result.complete(result)
                UploadReceipt.SYNC_APPLIED
            }

            else -> throw IllegalArgumentException("tipo de mensagem inesperado")
        }
    }

    private suspend fun applySync(
        reminders: List<WireReminder>,
        tombstones: List<WireTombstone>,
        audioMap: Map<String, String>,
    ): SyncApplyResult = ShareRepository(app).mergeRemoteChanges(reminders, tombstones, audioMap)

    private fun showSyncResult(result: SyncApplyResult) {
        val status = "Sincronizado: ${result.appliedCount} alteração(ões), ${result.deletedCount} exclusão(ões)."
        _uiState.update { it.copy(phase = SharePhase.COMPLETED, statusMessage = status, resultMessage = status) }
    }

    private suspend fun syncReplyPeer(sourceHost: String, info: PeerInfo?): DiscoveredPeer {
        require(info != null && info.port in 1..65535) { "Endereço de resposta inválido." }
        val peer = DiscoveredPeer(
            fingerprint = info.fingerprint,
            alias = info.alias,
            host = sourceHost,
            port = info.port,
            protocol = info.protocol,
            deviceModel = info.deviceModel,
            deviceType = info.deviceType,
            download = false,
        )
        val remote = client.info(peer)
        val fingerprint = remote.fingerprint
        require(remote.code == 200 && fingerprint != null &&
            fingerprint.equals(peer.fingerprint, ignoreCase = true)) {
            "O certificado HTTPS do iniciador não corresponde à identidade informada."
        }
        // A solicitação já foi aceita pelo usuário. Grave somente a identidade observada via TLS.
        pins.put(peer.host, fingerprint, peer.alias)
        return peer
    }

    private fun verifyAudio(
        files: Collection<File>,
        expected: List<TransferAudio>,
    ): Map<String, String> {
        val byName = files.associateBy { it.name }
        return expected.associate { audio ->
            val file = byName[audio.fileName] ?: throw IllegalArgumentException("áudio ausente: ${audio.fileName}")
            if (file.length() != audio.sizeBytes) throw IllegalArgumentException("tamanho de áudio inválido")
            val hash = ReminderTransferFormat.sha256(file)
            if (!hash.equals(audio.sha256, ignoreCase = true)) throw IllegalArgumentException("SHA-256 de áudio inválido")
            val stored = AudioStorage.storeVerifiedIncoming(app, file, audio.sha256, audio.sizeBytes, audio.fileName)
                ?: throw IllegalArgumentException("falha ao armazenar áudio")
            audio.sha256 to Uri.fromFile(stored.file).toString()
        }
    }

    internal fun cancelActiveOperation() {
        val session = activeSessionId
        val peer = activePeer
        operationJob?.cancel()
        activeSessionId = null
        activePeer = null
        pendingSync?.result?.cancel()
        pendingSync = null
        incomingDecision.values.forEach { it.complete(false) }
        importDecision.values.forEach { it.complete(false) }
        incomingDecision.clear()
        importDecision.clear()
        discovery?.cancelSubnetScan()
        viewModelScope.launch(handler) {
            if (session != null && peer != null) runCatching { client.cancel(peer, session) }
        }
        _uiState.update {
            it.copy(
                phase = SharePhase.DEVICES_FOUND,
                statusMessage = "Operação cancelada.",
                incomingRequest = null,
                incomingSummary = null,
                pendingFirstContact = null,
                errorMessage = null,
            )
        }
    }

    internal fun onSheetOpened(ids: Set<Long>) = onOpened(ids)

    internal fun onSheetDismissed() {
        networkJob?.cancel()
        networkJob = null
        operationJob?.cancel()
        operationJob = null
        stopNetwork()
        opened = false
        _uiState.update { it.copy(phase = SharePhase.IDLE) }
    }

    override fun onCleared() {
        onSheetDismissed()
        super.onCleared()
    }

    private fun stopNetwork() {
        discovery?.close()
        discovery = null
        server?.close()
        server = null
        diagnosticsJob?.cancel()
        noDevicesJob?.cancel()
        expiryJob?.cancel()
        activeSessionId = null
        activePeer = null
        incomingSessionId = null
        pendingSync?.result?.cancel()
        pendingSync = null
        incomingDecision.values.forEach { it.complete(false) }
        importDecision.values.forEach { it.complete(false) }
        _uiState.update { it.copy(serverRunning = false, incomingRequest = null, incomingSummary = null) }
    }

    private fun fail(message: String) {
        _uiState.update {
            it.copy(
                phase = SharePhase.FAILED,
                errorMessage = message,
                statusMessage = message,
                resultMessage = null,
                incomingRequest = null,
                incomingSummary = null,
            )
        }
    }
}
