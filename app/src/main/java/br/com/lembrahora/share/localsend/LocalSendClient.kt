package br.com.lembrahora.share.localsend

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.net.URL
import java.net.URLEncoder
import javax.net.ssl.HttpsURLConnection

internal data class HttpResult(
    val code: Int,
    val body: String,
    val fingerprint: String?,
    val receipt: UploadReceipt? = null,
)

private class PeerConnection(
    val connection: HttpsURLConnection,
    val trust: PinningTrustManager,
)

internal class LocalSendClient(
    private val identity: LocalSendIdentity,
    private val pins: PinLookup,
) {
    suspend fun register(peer: DiscoveredPeer, info: PeerInfo): HttpResult = withContext(Dispatchers.IO) {
        request(peer, "/api/localsend/v2/register", "POST", LocalSendJson.encode(info), "application/json")
    }

    suspend fun info(peer: DiscoveredPeer): HttpResult = withContext(Dispatchers.IO) {
        request(peer, "/api/localsend/v2/info", "GET", null, null)
    }

    suspend fun prepareUpload(
        peer: DiscoveredPeer,
        request: PrepareUploadRequest,
        pin: String? = null,
    ): HttpResult = withContext(Dispatchers.IO) {
        val path = if (pin.isNullOrBlank()) "/api/localsend/v2/prepare-upload" else
            "/api/localsend/v2/prepare-upload?pin=${encodeQuery(pin)}"
        request(peer, path, "POST", LocalSendJson.encode(request), "application/json", readTimeout = 65_000)
    }

    suspend fun upload(
        peer: DiscoveredPeer,
        sessionId: String,
        fileId: String,
        token: String,
        file: File,
        fileType: String,
        waitForReceipt: Boolean = false,
    ): HttpResult = withContext(Dispatchers.IO) {
        val path = "/api/localsend/v2/upload?sessionId=${encodeQuery(sessionId)}" +
            "&fileId=${encodeQuery(fileId)}&token=${encodeQuery(token)}"
        requestFile(peer, path, file, fileType, waitForReceipt)
    }

    suspend fun cancel(peer: DiscoveredPeer, sessionId: String): HttpResult = withContext(Dispatchers.IO) {
        request(peer, "/api/localsend/v2/cancel?sessionId=${encodeQuery(sessionId)}", "POST", null, null)
    }

    private fun encodeQuery(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun request(
        peer: DiscoveredPeer,
        path: String,
        method: String,
        body: String?,
        contentType: String?,
        readTimeout: Int = 30_000,
    ): HttpResult {
        val bytes = body?.toByteArray()
        val target = open(peer, path, method, contentType, bytes?.size?.toLong(), readTimeout)
        try {
            bytes?.let { target.connection.outputStream.use { output -> output.write(it) } }
            return readResult(target)
        } finally {
            target.connection.disconnect()
        }
    }

    private fun requestFile(
        peer: DiscoveredPeer,
        path: String,
        file: File,
        fileType: String,
        waitForReceipt: Boolean,
    ): HttpResult {
        val target = open(
            peer, path, "POST", fileType, file.length(),
            readTimeout = if (waitForReceipt) 70_000 else 30_000,
            waitForReceipt = waitForReceipt,
        )
        try {
            target.connection.outputStream.use { output -> FileInputStream(file).use { it.copyTo(output, 64 * 1024) } }
            return readResult(target)
        } finally {
            target.connection.disconnect()
        }
    }

    private fun open(
        peer: DiscoveredPeer,
        path: String,
        method: String,
        contentType: String?,
        contentLength: Long?,
        readTimeout: Int = 30_000,
        waitForReceipt: Boolean = false,
    ): PeerConnection {
        if (!peer.protocol.equals("https", ignoreCase = true)) {
            throw IllegalArgumentException("Este aplicativo somente transfere por HTTPS")
        }
        val host = if (peer.host.contains(":")) "[${peer.host}]" else peer.host
        val connection = URL("https://$host:${peer.port}$path").openConnection() as HttpsURLConnection
        val pinned = pins.get(peer.host)
        val (context, trust) = identity.clientSslContext(pinned)
        connection.sslSocketFactory = context.socketFactory
        connection.hostnameVerifier = PinnedHostnameVerifier(trust)
        connection.connectTimeout = 2_000
        connection.readTimeout = readTimeout
        connection.instanceFollowRedirects = false
        connection.requestMethod = method
        connection.doInput = true
        connection.doOutput = contentLength != null
        contentType?.let { connection.setRequestProperty("Content-Type", it) }
        connection.setRequestProperty("Accept", "application/json")
        if (waitForReceipt) connection.setRequestProperty(IMPORT_RECEIPT_HEADER, "1")
        contentLength?.let { connection.setFixedLengthStreamingMode(it) }
        return PeerConnection(connection, trust)
    }

    private fun readResult(target: PeerConnection): HttpResult {
        val connection = target.connection
        val code = connection.responseCode
        LocalSendDiagnostics.httpResponsesReceived.incrementAndGet()
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val text = stream?.bufferedReader()?.use { reader ->
            val limit = 128 * 1024
            val buffer = CharArray(4 * 1024)
            buildString {
                while (true) {
                    val read = reader.read(buffer)
                    if (read < 0) break
                    if (length + read > limit) throw IOException("Resposta LocalSend acima do limite.")
                    append(buffer, 0, read)
                }
            }
        }.orEmpty()
        val receipt = UploadReceipt.entries.firstOrNull { it.name == connection.getHeaderField(IMPORT_RECEIPT_HEADER) }
        return HttpResult(code, text, target.trust.observedFingerprint, receipt)
    }
}
