package br.com.lembrahora.share.localsend

import java.util.concurrent.atomic.AtomicInteger

/** Contadores e último erro em memória. Nunca armazena tokens nem dados de lembretes. */
internal object LocalSendDiagnostics {
    val announcementsSent = AtomicInteger()
    val announcementsReceived = AtomicInteger()
    val httpResponsesReceived = AtomicInteger()
    val httpRequestsServed = AtomicInteger()

    @Volatile
    var serverState: String = "parado"

    @Volatile
    var udpSocketState: String = "fechado"

    @Volatile
    var multicastLockState: String = "não adquirido"

    @Volatile
    var activeInterface: String = "—"

    @Volatile
    var localAddress: String = "—"

    @Volatile
    var subnet: String = "—"

    @Volatile
    var port: Int = DEFAULT_PORT

    @Volatile
    var lastError: String? = null

    fun reset() {
        announcementsSent.set(0)
        announcementsReceived.set(0)
        httpResponsesReceived.set(0)
        httpRequestsServed.set(0)
        lastError = null
    }

    fun fail(message: String) {
        lastError = message.take(240)
    }

    data class Snapshot(
        val interfaceName: String,
        val address: String,
        val subnet: String,
        val serverState: String,
        val port: Int,
        val udpState: String,
        val multicastLock: String,
        val announcementsSent: Int,
        val announcementsReceived: Int,
        val httpResponses: Int,
        val httpServed: Int,
        val lastError: String?,
    )

    fun snapshot() = Snapshot(
        interfaceName = activeInterface,
        address = localAddress,
        subnet = subnet,
        serverState = serverState,
        port = port,
        udpState = udpSocketState,
        multicastLock = multicastLockState,
        announcementsSent = announcementsSent.get(),
        announcementsReceived = announcementsReceived.get(),
        httpResponses = httpResponsesReceived.get(),
        httpServed = httpRequestsServed.get(),
        lastError = lastError,
    )
}
