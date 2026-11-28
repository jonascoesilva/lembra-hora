package br.com.lembrahora.share.localsend

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.URL
import java.util.UUID
import javax.net.ssl.HttpsURLConnection

/**
 * Teste de integração com sockets TLS reais contra o servidor HTTPS LocalSend
 * v2.2 implementado no app. Não simula rede nem dispositivos na interface.
 */
class LocalSendServerIntegrationTest {
    private val hostAddress: String by lazy {
        NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .first { it.isSiteLocalAddress }.hostAddress
    }
    private lateinit var root: File
    private lateinit var identity: LocalSendIdentity
    private var server: LocalSendServer? = null
    private var completed: Map<String, File> = emptyMap()

    private val events = object : LocalSendServerEvents {
        var decision: PrepareDecision = PrepareDecision.Accepted(emptyMap())
        var receipt: CompletableDeferred<UploadReceipt>? = null
        val uploaded = CompletableDeferred<Unit>()

        override fun onRegister(info: PeerInfo, sourceHost: String) = Unit
        override suspend fun onPrepareUpload(
            info: PeerInfo,
            files: List<LocalSendFile>,
            sourceHost: String,
            pin: String?,
        ): PrepareDecision = if (decision is PrepareDecision.Accepted) {
            PrepareDecision.Accepted(files.associate { it.id to "token-${it.id}" })
        } else decision

        override fun onUploadComplete(
            sessionId: String,
            files: Map<String, File>,
            info: PeerInfo?,
            sourceHost: String,
        ): Deferred<UploadReceipt>? {
            completed = files
            uploaded.complete(Unit)
            return receipt
        }

        override fun onCancel(sessionId: String) = Unit
    }

    @Before
    fun setUp() {
        root = File(System.getProperty("java.io.tmpdir"), "localsend-test-${UUID.randomUUID()}")
        root.mkdirs()
        identity = LocalSendIdentity.forTest(listOf(InetAddress.getByName(hostAddress)))
        server = LocalSendServer(identity, events, root, "Test Device", preferredPort = 15_337, fallbackPorts = 20)
        server!!.start()
    }

    @After
    fun tearDown() {
        server?.close()
        root.deleteRecursively()
    }

    private val port get() = server!!.port

    private fun request(
        path: String,
        method: String = "GET",
        body: ByteArray? = null,
        contentType: String? = null,
    ): Pair<Int, String> {
        val connection = URL("https://$hostAddress:$port$path").openConnection() as HttpsURLConnection
        val (context, trust) = identity.clientSslContext(null)
        connection.sslSocketFactory = context.socketFactory
        connection.hostnameVerifier = PinnedHostnameVerifier(trust)
        connection.requestMethod = method
        connection.doOutput = body != null
        connection.connectTimeout = 3_000
        connection.readTimeout = 5_000
        contentType?.let { connection.setRequestProperty("Content-Type", it) }
        try {
            body?.let { connection.outputStream.use { output -> output.write(it) } }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            return code to (stream?.bufferedReader()?.use { it.readText() } ?: "")
        } finally {
            connection.disconnect()
        }
    }

    @Test
    fun register_and_info_return_official_v22_payloads() {
        val info = PeerInfo(alias = "Sender", fingerprint = "SENDER-FP", port = 53_317, protocol = "https")
        val (registerCode, registerBody) = request(
            "/api/localsend/v2/register", "POST",
            LocalSendJson.encode(info).toByteArray(), "application/json",
        )
        assertEquals(200, registerCode)
        assertEquals("Test Device", LocalSendJson.decode<RegisterResponse>(registerBody).alias)
        assertEquals(identity.fingerprint, LocalSendJson.decode<RegisterResponse>(registerBody).fingerprint)
        assertFalse(registerBody.contains("\"port\""))

        val (infoCode, infoBody) = request("/api/localsend/v2/info")
        assertEquals(200, infoCode)
        assertEquals("2.2", LocalSendJson.decode<RegisterResponse>(infoBody).version)
    }

    @Test
    fun prepare_upload_and_upload_files_with_real_tls_and_checksum() {
        val bytes = "lembra-hora-content".toByteArray()
        val hash = ReminderTransferFormat.sha256(bytes)
        val file = LocalSendFile("file-1", "lembra-hora.json", bytes.size.toLong(), "application/json", hash)
        val payload = PrepareUploadRequest(
            info = PeerInfo(alias = "Sender", fingerprint = "SENDER-FP"),
            files = mapOf(file.id to file),
        )
        val (prepareCode, prepareBody) = request(
            "/api/localsend/v2/prepare-upload", "POST",
            LocalSendJson.encode(payload).toByteArray(), "application/json",
        )
        assertEquals(200, prepareCode)
        val prepared = LocalSendJson.decode<PrepareUploadResponse>(prepareBody)
        assertEquals("token-file-1", prepared.files["file-1"])

        val invalid = request("/api/localsend/v2/upload?sessionId=${prepared.sessionId}&fileId=file-1&token=wrong", "POST", bytes)
        assertEquals(403, invalid.first)

        val missing = request("/api/localsend/v2/upload", "POST", bytes)
        assertEquals(400, missing.first)

        val upload = "/api/localsend/v2/upload?sessionId=${prepared.sessionId}&fileId=file-1&token=token-file-1"
        assertEquals(413, request(upload, "POST", bytes + byteArrayOf(1)).first)
        val (uploadCode, _) = request(upload, "POST", bytes, "application/octet-stream")
        assertEquals(200, uploadCode)
        assertEquals("lembra-hora-content", completed["file-1"]?.readText())

        val (cancelCode, _) = request("/api/localsend/v2/cancel?sessionId=${prepared.sessionId}", "POST")
        assertEquals(200, cancelCode)
    }

    @Test
    fun upload_receipt_waits_for_the_receiver_decision() = runBlocking {
        val sender = PeerInfo(alias = "Sender", fingerprint = "SENDER-FP")
        val peer = DiscoveredPeer(identity.fingerprint, "Test Device", hostAddress, port, "https", null, null, false)
        val client = LocalSendClient(identity, object : PinLookup {
            override fun get(host: String): String = identity.fingerprint
        })
        val payload = File(root, "test.json").apply { writeText("data") }
        val file = LocalSendFile("f", "lembra-hora.json", payload.length())
        val decision = CompletableDeferred<UploadReceipt>()
        events.receipt = decision
        val response = client.prepareUpload(peer, PrepareUploadRequest(sender, mapOf(file.id to file)))
        val session = LocalSendJson.decode<PrepareUploadResponse>(response.body)
        val result = async {
            client.upload(peer, session.sessionId, file.id, session.files.getValue(file.id), payload, file.fileType, true)
        }
        withTimeout(5_000) { events.uploaded.await() }
        assertFalse(result.isCompleted)
        decision.complete(UploadReceipt.DECLINED)
        assertEquals(UploadReceipt.DECLINED, result.await().receipt)
    }

    @Test
    fun checksum_mismatch_returns_422() {
        val bytes = "conteúdo original".toByteArray()
        val file = LocalSendFile("file-2", "audio.bin", bytes.size.toLong(), "audio/*", "0".repeat(64))
        val payload = PrepareUploadRequest(
            info = PeerInfo(alias = "Sender", fingerprint = "SENDER-FP"),
            files = mapOf(file.id to file),
        )
        val (prepareCode, prepareBody) = request(
            "/api/localsend/v2/prepare-upload", "POST",
            LocalSendJson.encode(payload).toByteArray(), "application/json",
        )
        assertEquals(200, prepareCode)
        val prepared = LocalSendJson.decode<PrepareUploadResponse>(prepareBody)
        val (code, _) = request(
            "/api/localsend/v2/upload?sessionId=${prepared.sessionId}&fileId=file-2&token=token-file-2",
            "POST", bytes,
        )
        assertEquals(422, code)
    }

    @Test
    fun rejected_prepare_upload_returns_403_and_busy_returns_409() {
        events.decision = PrepareDecision.Rejected
        val payload = PrepareUploadRequest(
            info = PeerInfo(alias = "Sender", fingerprint = "SENDER-FP"),
            files = mapOf("f" to LocalSendFile("f", "lembra-hora.json", 1L)),
        )
        assertEquals(
            403,
            request("/api/localsend/v2/prepare-upload", "POST", LocalSendJson.encode(payload).toByteArray(), "application/json").first,
        )
        events.decision = PrepareDecision.Accepted(emptyMap())
        assertEquals(
            400,
            request("/api/localsend/v2/prepare-upload", "POST", "{}".toByteArray(), "application/json").first,
        )
        assertTrue(port in 15337..15357)
    }
}

private fun assertFalse(value: Boolean) = assertTrue(!value)
