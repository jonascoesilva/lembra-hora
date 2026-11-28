package br.com.lembrahora.share.localsend

import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.Closeable
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.NetworkInterface.getByName
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Descoberta principal do LocalSend v2.2 (§3.1): anúncios UDP multicast para
 * 224.0.0.167:53317 e resposta por POST /register no anunciante. O fallback
 * HTTP unicast (§3.2) varre apenas a sub-rede detectada, com limites e
 * cancelamento imediato.
 */
internal class LocalSendDiscovery(
    private val identity: LocalSendIdentity,
    private val networkInfo: NetworkInfoProvider,
    private val client: LocalSendClient,
    private val alias: String,
    private val serverPort: () -> Int,
    private val onPeer: (DiscoveredPeer) -> Unit,
    private val onError: (String) -> Unit,
    private val multicastGroup: String = MULTICAST_GROUP,
    private val udpPort: Int = DEFAULT_PORT,
) : Closeable {
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, error ->
            val message = error.message ?: "erro desconhecido"
            LocalSendDiagnostics.fail("Descoberta: $message")
            onError(message)
        }
    )
    private val started = AtomicBoolean(false)
    private var socket: MulticastSocket? = null
    private var receiveJob: Job? = null
    private var announceJob: Job? = null
    private var subnetJob: Job? = null
    private val announcementResponses = Semaphore(8)

    private val group: InetAddress = InetAddress.getByName(multicastGroup)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        val network = networkInfo.current()
        if (network == null) {
            LocalSendDiagnostics.fail("Nenhuma interface de rede local ativa")
            onError("Nenhuma interface de rede local ativa")
            return
        }
        networkInfo.acquireMulticastLock()
        try {
            val datagram = MulticastSocket(null)
            socket = datagram
            datagram.reuseAddress = true
            datagram.bind(InetSocketAddress(udpPort))
            val ni: NetworkInterface? = runCatching { getByName(network.interfaceName) }.getOrNull()
            if (ni != null) runCatching {
                datagram.networkInterface = ni
                datagram.joinGroup(InetSocketAddress(group, udpPort), ni)
            }.onFailure {
                datagram.joinGroup(group)
            } else datagram.joinGroup(group)
            datagram.timeToLive = 1
            // Loopback ligado como na implementação oficial; o próprio dispositivo
            // é descartado pelo fingerprint (§2).
            datagram.loopbackMode = true
            networkInfo.bindToActiveNetwork(datagram)
            LocalSendDiagnostics.udpSocketState = "aberto em $udpPort"
            receiveJob = scope.launch { receiveLoop(datagram) }
            announceJob = scope.launch { announceLoop(datagram) }
        } catch (failure: Exception) {
            runCatching { socket?.close() }
            socket = null
            networkInfo.releaseMulticastLock()
            LocalSendDiagnostics.udpSocketState = "falha: ${failure.message}"
            LocalSendDiagnostics.fail("Socket multicast: ${failure.message}")
            onError(failure.message ?: "Falha ao abrir socket multicast")
        }
    }

    /** Rajada inicial e repetição periódica dos anúncios. */
    private suspend fun announceLoop(datagram: MulticastSocket) {
        for (delayMs in listOf(100L, 500L, 2_000L)) {
            if (!currentCoroutineContext().isActive) return
            delay(delayMs)
            sendAnnouncement(datagram)
        }
        while (currentCoroutineContext().isActive) {
            delay(10_000L)
            sendAnnouncement(datagram)
        }
    }

    private fun sendAnnouncement(datagram: MulticastSocket) {
        val message = Announcement(
            alias = alias,
            version = LOCAL_SEND_VERSION,
            deviceModel = android.os.Build.MODEL,
            deviceType = "mobile",
            fingerprint = identity.fingerprint,
            port = serverPort(),
            protocol = "https",
            download = false,
            announce = true,
        )
        val payload = LocalSendJson.encode(message).toByteArray()
        val packet = DatagramPacket(payload, payload.size, group, udpPort)
        runCatching {
            datagram.send(packet)
            LocalSendDiagnostics.announcementsSent.incrementAndGet()
        }.onFailure {
            LocalSendDiagnostics.fail("Envio de anúncio: ${it.message}")
        }
    }

    private suspend fun receiveLoop(datagram: MulticastSocket) {
        val buffer = ByteArray(65_536)
        while (currentCoroutineContext().isActive && !datagram.isClosed) {
            val packet = DatagramPacket(buffer, buffer.size)
            if (runCatching { datagram.receive(packet) }.isFailure) {
                if (!datagram.isClosed) LocalSendDiagnostics.fail("Recebimento multicast (pacote descartado)")
                continue
            }
            LocalSendDiagnostics.announcementsReceived.incrementAndGet()
            val announcement = runCatching {
                LocalSendJson.decode<Announcement>(packet.data.copyOfRange(packet.offset, packet.offset + packet.length).decodeToString())
            }.getOrNull() ?: continue
            if (announcement.fingerprint.equals(identity.fingerprint, ignoreCase = true)) continue
            if (announcement.port !in 1..65535) continue
            val source = packet.address.hostAddress ?: continue
            val peer = DiscoveredPeer(
                fingerprint = announcement.fingerprint,
                alias = announcement.alias,
                host = source,
                port = announcement.port,
                protocol = announcement.protocol.ifBlank { "https" },
                deviceModel = announcement.deviceModel,
                deviceType = announcement.deviceType,
                download = announcement.download,
                lastSeenMillis = System.currentTimeMillis(),
                viaMulticast = true,
            )
            onPeer(peer)
            // A implementação oficial responde ao anúncio por HTTP /register:
            // isso torna o anunciante ciente deste dispositivo sem depender de mDNS.
            if (announcement.announce && announcementResponses.tryAcquire()) {
                scope.launch { answerAnnouncement(peer, source) }
                    .invokeOnCompletion { announcementResponses.release() }
            }
        }
    }

    private suspend fun answerAnnouncement(peer: DiscoveredPeer, source: String) {
        val responder = peer.copy(host = source, port = peer.port)
        runCatching { client.register(responder, ourInfo()) }
            .onFailure { LocalSendDiagnostics.fail("Resposta /register: ${it.message}") }
    }

    private fun ourInfo() = PeerInfo(
        alias = alias,
        version = LOCAL_SEND_VERSION,
        deviceModel = android.os.Build.MODEL,
        deviceType = "mobile",
        fingerprint = identity.fingerprint,
        port = serverPort(),
        protocol = "https",
        download = false,
    )

    /** Fallback §3.2: somente a sub-rede detectada, concorrência e teto limitados. */
    fun probeSubnet(): Job {
        subnetJob?.cancel()
        subnetJob = scope.launch {
            val network = networkInfo.current() ?: return@launch
            val hosts = network.hostsToProbe()
            val semaphore = Semaphore(12)
            coroutineScope {
                hosts.map { host ->
                    async {
                        semaphore.withPermit {
                            if (!currentCoroutineContext().isActive) return@withPermit
                            val hostAddress = host.hostAddress ?: return@withPermit
                            val candidate = DiscoveredPeer(
                                fingerprint = "",
                                alias = "",
                                host = hostAddress,
                                port = DEFAULT_PORT,
                                protocol = "https",
                                deviceModel = null,
                                deviceType = null,
                                download = false,
                                viaMulticast = false,
                            )
                            val result = runCatching { client.register(candidate, ourInfo()) }.getOrNull()
                                ?: return@withPermit
                            if (result.code != 200) return@withPermit
                            val response = runCatching {
                                LocalSendJson.decode<RegisterResponse>(result.body)
                            }.getOrNull() ?: return@withPermit
                            val fingerprint = result.fingerprint?.takeIf { it.isNotBlank() }
                                ?: response.fingerprint.ifBlank { hostAddress }
                            if (fingerprint.equals(identity.fingerprint, ignoreCase = true)) return@withPermit
                            onPeer(
                                DiscoveredPeer(
                                    fingerprint = fingerprint,
                                    alias = response.alias,
                                    host = hostAddress,
                                    port = candidate.port,
                                    protocol = candidate.protocol,
                                    deviceModel = response.deviceModel,
                                    deviceType = response.deviceType,
                                    download = response.download,
                                    lastSeenMillis = System.currentTimeMillis(),
                                    viaMulticast = false,
                                )
                            )
                        }
                    }
                }
            }
        }
        return subnetJob!!
    }

    fun cancelSubnetScan() {
        subnetJob?.cancel()
        subnetJob = null
    }

    override fun close() {
        started.set(false)
        cancelSubnetScan()
        announceJob?.cancel()
        receiveJob?.cancel()
        runCatching { socket?.leaveGroup(group) }
        runCatching { socket?.close() }
        socket = null
        LocalSendDiagnostics.udpSocketState = "fechado"
        networkInfo.releaseMulticastLock()
        scope.cancel()
    }
}
