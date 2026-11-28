package br.com.lembrahora.share.localsend

import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

internal sealed interface PrepareDecision {
    data class Accepted(
        val tokens: Map<String, String>,
        val sessionId: String = UUID.randomUUID().toString(),
    ) : PrepareDecision
    data object Rejected : PrepareDecision
    data object Busy : PrepareDecision
    data object PinRequired : PrepareDecision
}

internal interface LocalSendServerEvents {
    fun onRegister(info: PeerInfo, sourceHost: String)
    suspend fun onPrepareUpload(
        info: PeerInfo,
        files: List<LocalSendFile>,
        sourceHost: String,
        pin: String?,
    ): PrepareDecision

    fun onUploadComplete(
        sessionId: String,
        files: Map<String, File>,
        info: PeerInfo?,
        sourceHost: String,
    ): Deferred<UploadReceipt>?
    fun onCancel(sessionId: String)
}

private data class UploadSession(
    val id: String,
    val host: String,
    val info: PeerInfo,
    val expected: Map<String, Pair<LocalSendFile, String>>,
    val directory: File,
    val createdAt: Long = System.currentTimeMillis(),
    val received: MutableMap<String, File> = mutableMapOf(),
)

private data class HttpRequest(
    val method: String,
    val path: String,
    val parameters: Map<String, String>,
    val headers: Map<String, String>,
) {
    val wantsReceipt: Boolean get() = headers[IMPORT_RECEIPT_HEADER.lowercase()] == "1"
}

private class InvalidBody(val oversized: Boolean = false) : IOException()

private const val MAX_METADATA_BYTES = 128L * 1024

private class HttpResponse(
    val code: Int,
    val reason: String,
    val body: ByteArray,
    val contentType: String = "application/json; charset=utf-8",
    val receipt: UploadReceipt? = null,
) {
    companion object {
        fun json(code: Int, reason: String, text: String) = HttpResponse(code, reason, text.toByteArray())
        fun empty(code: Int, reason: String) = HttpResponse(code, reason, ByteArray(0), "text/plain")
    }
}

/**
 * Servidor HTTPS do LocalSend Protocol v2.2 (§4 e §6). Implementa apenas os
 * endpoints oficiais, com sessão por transferência, tokens por arquivo,
 * verificação de SHA-256, expiração e limites de tamanho. Escuta em todas as
 * interfaces locais, mas aceita somente clientes em endereços LAN.
 */
internal class LocalSendServer(
    private val identity: LocalSendIdentity,
    private val events: LocalSendServerEvents,
    private val filesRoot: File,
    private val alias: String,
    preferredPort: Int = DEFAULT_PORT,
    fallbackPorts: Int = 8,
) : Closeable {
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, error ->
            LocalSendDiagnostics.fail("Servidor: ${error.message}")
        }
    )
    private val sessions = ConcurrentHashMap<String, UploadSession>()
    private val preparing = Mutex()
    private val connections = ConcurrentHashMap.newKeySet<SSLSocket>()
    private val connectionSlots = Semaphore(16)
    private val socket: SSLServerSocket
    val port: Int

    init {
        var bound: SSLServerSocket? = null
        var chosen = preferredPort
        for (candidate in preferredPort..(preferredPort + fallbackPorts)) {
            val server = identity.serverSocketFactory.createServerSocket() as SSLServerSocket
            val attempt = runCatching {
                server.reuseAddress = true
                server.soTimeout = 1_000
                server.bind(InetSocketAddress(candidate), 64)
                server
            }.onFailure { runCatching { server.close() } }
            if (attempt.isSuccess) {
                bound = attempt.getOrThrow()
                chosen = candidate
                break
            }
        }
        socket = bound ?: throw IllegalStateException("Nenhuma porta HTTPS disponível para o servidor LocalSend")
        port = chosen
        LocalSendDiagnostics.port = port
    }

    fun start(): Job = scope.launch {
        LocalSendDiagnostics.serverState = "ativo"
        while (isActive && !socket.isClosed) {
            val client = try {
                socket.accept() as SSLSocket
            } catch (_: SocketTimeoutException) {
                expireSessions()
                continue
            } catch (_: Exception) {
                break
            }
            if (!client.inetAddress.isLanPeerAddress() || !connectionSlots.tryAcquire()) {
                runCatching { client.close() }
                continue
            }
            connections.add(client)
            if (socket.isClosed) runCatching { client.close() }
            val deadline = scope.launch {
                delay(120_000)
                runCatching { client.close() }
            }
            launch { runCatching { handle(client) } }.invokeOnCompletion {
                deadline.cancel()
                connections.remove(client)
                runCatching { client.close() }
                connectionSlots.release()
            }
        }
        LocalSendDiagnostics.serverState = "parado"
    }

    private suspend fun handle(socket: SSLSocket) {
        socket.soTimeout = 30_000
        socket.use { client ->
            val input = BufferedInputStream(client.inputStream)
            val request = readRequest(input) ?: return@use
            LocalSendDiagnostics.httpRequestsServed.incrementAndGet()
            expireSessions()
            val sourceHost = client.inetAddress.hostAddress ?: return@use
            val output = client.outputStream
            val response = try {
                route(request, sourceHost, input, output)
            } catch (error: InvalidBody) {
                if (error.oversized) HttpResponse.empty(413, "Payload Too Large")
                else HttpResponse.empty(400, "Bad Request")
            }
            writeResponse(output, response)
        }
    }

    private suspend fun route(
        request: HttpRequest,
        sourceHost: String,
        input: InputStream,
        output: OutputStream,
    ): HttpResponse {
        return when {
        request.method == "POST" && request.path == "/api/localsend/v2/register" -> {
            val body = readMetadata(request, input, output)
            val info = runCatching { LocalSendJson.decode<PeerInfo>(body) }.getOrNull()
                ?: return HttpResponse.json(400, "Bad Request", "{\"error\":\"invalid body\"}")
            events.onRegister(info, sourceHost)
            HttpResponse.json(200, "OK", LocalSendJson.encode(localInfo()))
        }

        request.method == "GET" && request.path == "/api/localsend/v2/info" ->
            HttpResponse.json(200, "OK", LocalSendJson.encode(localInfo()))

        request.method == "POST" && request.path == "/api/localsend/v2/prepare-upload" ->
            prepare(request, sourceHost, readMetadata(request, input, output))

        request.method == "POST" && request.path == "/api/localsend/v2/upload" ->
            upload(request, sourceHost, input, output)

        request.method == "POST" && request.path == "/api/localsend/v2/cancel" -> {
            val sessionId = request.parameters["sessionId"]
            if (sessionId.isNullOrBlank()) HttpResponse.empty(400, "Bad Request")
            else {
                val session = sessions[sessionId]
                if (session != null) {
                    if (session.host != sourceHost) return HttpResponse.empty(403, "Forbidden")
                    if (sessions.remove(sessionId, session)) {
                        events.onCancel(sessionId)
                        session.directory.deleteRecursively()
                    }
                }
                HttpResponse.empty(200, "OK")
            }
        }

        else -> HttpResponse.empty(404, "Not Found")
        }
    }

    private fun localInfo() = RegisterResponse(
        alias = alias,
        version = LOCAL_SEND_VERSION,
        deviceModel = null,
        deviceType = "mobile",
        fingerprint = identity.fingerprint,
        download = false,
    )

    private suspend fun prepare(request: HttpRequest, sourceHost: String, body: String): HttpResponse {
        val payload = runCatching {
            LocalSendJson.decode<PrepareUploadRequest>(body)
        }.getOrNull() ?: return HttpResponse.json(400, "Bad Request", "{\"error\":\"invalid body\"}")

        if (payload.files.isEmpty() || payload.files.size > MAX_FILES) return HttpResponse.empty(400, "Bad Request")
        if (payload.files.any { (_, file) -> file.size !in 1..MAX_FILE_BYTES || safeFileName(file.fileName) == null }) {
            return HttpResponse.empty(400, "Bad Request")
        }
        val files = payload.files.values
        if (files.sumOf { it.size } > MAX_SESSION_BYTES) return HttpResponse.empty(413, "Payload Too Large")
        if (payload.files.any { (id, file) -> id.isBlank() || id != file.id } ||
            files.map { it.fileName }.toSet().size != files.size
        ) return HttpResponse.empty(400, "Bad Request")

        if (!preparing.tryLock()) return HttpResponse.empty(409, "Conflict")
        try {
            if (sessions.isNotEmpty()) return HttpResponse.empty(409, "Conflict")
            val decision = events.onPrepareUpload(payload.info, files.toList(), sourceHost, request.parameters["pin"])
            when (decision) {
                is PrepareDecision.Accepted -> Unit
                PrepareDecision.Rejected -> return HttpResponse.empty(403, "Forbidden")
                PrepareDecision.Busy -> return HttpResponse.empty(409, "Conflict")
                PrepareDecision.PinRequired -> return HttpResponse.empty(401, "Unauthorized")
            }
            val sessionId = decision.sessionId
            val directory = File(File(filesRoot, "incoming"), sessionId)
            if (socket.isClosed || !directory.mkdirs()) {
                events.onCancel(sessionId)
                return HttpResponse.empty(500, "Internal Server Error")
            }
            val expected = files.associate { file ->
                file.id to (file to (decision.tokens[file.id] ?: UUID.randomUUID().toString()))
            }
            val session = UploadSession(sessionId, sourceHost, payload.info, expected, directory)
            sessions[sessionId] = session
            if (socket.isClosed && sessions.remove(sessionId, session)) {
                directory.deleteRecursively()
                return HttpResponse.empty(409, "Conflict")
            }
            return HttpResponse.json(
                200, "OK",
                LocalSendJson.encode(PrepareUploadResponse(sessionId, expected.mapValues { it.value.second })),
            )
        } finally {
            preparing.unlock()
        }
    }

    private suspend fun upload(
        request: HttpRequest,
        sourceHost: String,
        input: InputStream,
        output: OutputStream,
    ): HttpResponse {
        val sessionId = request.parameters["sessionId"]
        val fileId = request.parameters["fileId"]
        val token = request.parameters["token"]
        if (sessionId.isNullOrBlank() || fileId.isNullOrBlank() || token.isNullOrBlank()) {
            return HttpResponse.empty(400, "Bad Request")
        }
        val session = sessions[sessionId] ?: return HttpResponse.empty(409, "Conflict")
        val (metadata, expectedToken) = session.expected[fileId] ?: return HttpResponse.empty(400, "Bad Request")
        if (session.host != sourceHost || token != expectedToken) return HttpResponse.empty(403, "Forbidden")
        val digest = MessageDigest.getInstance("SHA-256")
        val temp = runCatching { File.createTempFile(".upload-", ".part", session.directory) }.getOrElse {
            return HttpResponse.empty(500, "Internal Server Error")
        }
        val completed = try {
            val size = DigestOutputStream(temp.outputStream(), digest).use {
                copyBody(request, input, output, it, metadata.size)
            }
            if (size != metadata.size) return HttpResponse.empty(400, "Bad Request")
            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            if (!metadata.sha256.isNullOrBlank() && !metadata.sha256.equals(actualHash, ignoreCase = true)) {
                return HttpResponse.empty(422, "Unprocessable Entity")
            }
            synchronized(session) {
                if (sessions[sessionId] !== session) return HttpResponse.empty(409, "Conflict")
                if (fileId in session.received) return HttpResponse.empty(200, "OK")
                val target = File(session.directory, metadata.fileName)
                if (!temp.renameTo(target)) return HttpResponse.empty(500, "Internal Server Error")
                session.received[fileId] = target
                if (session.received.size == session.expected.size && sessions.remove(sessionId, session)) {
                    session.received.toMap()
                } else null
            }
        } finally {
            temp.delete()
        }
        if (completed != null) {
            val processed = events.onUploadComplete(session.id, completed, session.info, sourceHost)
            if (request.wantsReceipt && processed != null) {
                val receipt = withTimeoutOrNull(65_000) { processed.await() } ?: UploadReceipt.FAILED
                return HttpResponse(200, "OK", ByteArray(0), "text/plain", receipt)
            }
        }
        return HttpResponse.empty(200, "OK")
    }

    private fun expireSessions() {
        val now = System.currentTimeMillis()
        sessions.filter { now - it.value.createdAt > SESSION_LIFETIME_MS }.keys.forEach { id ->
            sessions.remove(id)?.let {
                events.onCancel(id)
                it.directory.deleteRecursively()
            }
        }
    }

    override fun close() {
        runCatching { socket.close() }
        connections.forEach { runCatching { it.close() } }
        sessions.forEach { (id, session) ->
            if (sessions.remove(id, session)) session.directory.deleteRecursively()
        }
        scope.cancel()
        LocalSendDiagnostics.serverState = "parado"
    }

    companion object {
        private const val MAX_FILES = 100
        private const val MAX_FILE_BYTES = 64L * 1024 * 1024
        private const val MAX_SESSION_BYTES = 256L * 1024 * 1024
        private const val SESSION_LIFETIME_MS = 120_000L

        private fun safeFileName(name: String): String? =
            if (name.isNotBlank() && name.length <= 200 && name != "." && name != ".." &&
                !name.contains('/') && !name.contains('\\') && !name.contains('\u0000')
            ) name else null

        /** Lê linhas byte a byte para não consumir bytes do corpo da requisição. */
        private fun readLine(input: InputStream): String? {
            val buffer = ByteArrayOutputStream()
            while (true) {
                val value = input.read()
                if (value < 0) return if (buffer.size() == 0) null else buffer.toString("UTF-8")
                if (value == '\n'.code) break
                if (value != '\r'.code) buffer.write(value)
                if (buffer.size() > 16 * 1024) return null
            }
            return buffer.toString("UTF-8")
        }

        private fun readRequest(input: InputStream): HttpRequest? {
            val line = readLine(input)?.trim() ?: return null
            val parts = line.split(Regex("\\s+"), limit = 3)
            if (parts.size != 3) return null
            val (path, query) = parts[1].split('?', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
            val headers = LinkedHashMap<String, String>()
            var headerBytes = line.length
            while (true) {
                val header = readLine(input) ?: return null
                if (header.isEmpty()) break
                headerBytes += header.length + 2
                val split = header.indexOf(':')
                if (headerBytes > 32 * 1024 || split <= 0) return null
                val name = header.take(split).lowercase()
                if (headers.put(name, header.drop(split + 1).trim()) != null &&
                    name in setOf("content-length", "transfer-encoding")
                ) return null
            }
            val parameters = LinkedHashMap<String, String>()
            query.split('&').forEach { pair ->
                val split = pair.indexOf('=')
                if (split > 0) {
                    runCatching {
                        parameters[URLDecoder.decode(pair.take(split), "UTF-8")] =
                            URLDecoder.decode(pair.drop(split + 1), "UTF-8")
                    }.getOrElse { return null }
                }
            }
            return HttpRequest(parts[0], path, parameters, headers)
        }

        private fun readMetadata(request: HttpRequest, input: InputStream, output: OutputStream): String {
            val body = ByteArrayOutputStream()
            copyBody(request, input, output, body, MAX_METADATA_BYTES)
            return body.toString("UTF-8")
        }

        private fun copyBody(
            request: HttpRequest,
            input: InputStream,
            response: OutputStream,
            target: OutputStream,
            limit: Long,
        ): Long {
            val encoding = request.headers["transfer-encoding"]
            val rawLength = request.headers["content-length"]
            val chunked = encoding.equals("chunked", ignoreCase = true)
            if (encoding != null && (!chunked || rawLength != null)) throw InvalidBody()
            val length = rawLength?.let { it.toLongOrNull() ?: throw InvalidBody() } ?: 0
            if (length < 0) throw InvalidBody()
            if (length > limit) throw InvalidBody(oversized = true)
            if (request.headers["expect"].equals("100-continue", ignoreCase = true)) {
                response.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.US_ASCII))
                response.flush()
            }

            val buffer = ByteArray(16 * 1024)
            fun copyExactly(size: Long) {
                var remaining = size
                while (remaining > 0) {
                    val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                    if (read < 0) throw InvalidBody()
                    target.write(buffer, 0, read)
                    remaining -= read
                }
            }

            if (!chunked) {
                copyExactly(length)
                return length
            }
            var total = 0L
            while (true) {
                val size = readLine(input)?.substringBefore(';')?.trim()?.toLongOrNull(16) ?: throw InvalidBody()
                if (size < 0) throw InvalidBody()
                if (size == 0L) {
                    var trailers = 0
                    while (true) {
                        val line = readLine(input) ?: throw InvalidBody()
                        if (line.isEmpty()) return total
                        trailers += line.length + 2
                        if (trailers > 32 * 1024) throw InvalidBody()
                    }
                }
                if (size > limit - total) throw InvalidBody(oversized = true)
                copyExactly(size)
                if (input.read() != '\r'.code || input.read() != '\n'.code) throw InvalidBody()
                total += size
            }
        }

        private fun writeResponse(output: OutputStream, response: HttpResponse) {
            val header = buildString {
                append("HTTP/1.1 ").append(response.code).append(' ').append(response.reason).append("\r\n")
                append("Content-Type: ").append(response.contentType).append("\r\n")
                append("Content-Length: ").append(response.body.size).append("\r\n")
                append("Cache-Control: no-store\r\n")
                response.receipt?.let { append(IMPORT_RECEIPT_HEADER).append(": ").append(it.name).append("\r\n") }
                append("Connection: close\r\n\r\n")
            }.toByteArray(Charsets.US_ASCII)
            output.write(header)
            output.write(response.body)
            output.flush()
        }
    }
}
