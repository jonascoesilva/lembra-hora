package br.com.lembrahora.share.localsend

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import kotlin.io.path.createTempDirectory
import java.util.concurrent.TimeUnit

/**
 * Interoperabilidade no sentido Kotlin -> LocalSend oficial: a CLI oficial
 * recebe automaticamente (via PTY) um arquivo enviado por LocalSendClient.
 * Ignorado se a CLI/script não estiverem disponíveis.
 */
class LocalSendClientInteropTest {
    @Test
    fun kotlin_client_sends_file_to_official_cli() = runBlocking {
        val cli = officialCliForTest()
        val host: String = NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .first { it.isSiteLocalAddress }.hostAddress
            ?: error("Nenhum endereço LAN disponível para teste")
        val port = 15_420
        val root = createTempDirectory("localsend-client-interop-").toFile()
        val destination = File(root, "received").apply { mkdirs() }
        val config = File(root, "config").apply { mkdirs() }

        val driver = File(root, "localsend_receiver.py")
        checkNotNull(javaClass.getResourceAsStream("/localsend_receiver.py")).use { input ->
            driver.outputStream().use { input.copyTo(it) }
        }
        val receiver = ProcessBuilder(
            "python3", driver.absolutePath, cli.absolutePath, destination.absolutePath, port.toString(), config.absolutePath,
        ).redirectErrorStream(true).redirectOutput(File(root, "cli.log")).start()

        val identity = LocalSendIdentity.forTest(listOf(InetAddress.getByName(host)))
        try {
            val payload = File(root, "de-lembra-hora.txt").apply { writeText("kotlin-para-localsend") }
            val client = LocalSendClient(identity, object : PinLookup {
                override fun get(host: String): String? = null
            })
            val peer = DiscoveredPeer(
                fingerprint = "",
                alias = "CLI Oficial",
                host = host,
                port = port,
                protocol = "https",
                deviceModel = "Linux",
                deviceType = "desktop",
                download = false,
            )
            var ready = false
            repeat(40) {
                if (ready) return@repeat
                ready = runCatching { client.info(peer).code == 200 }.getOrDefault(false)
                if (!ready) Thread.sleep(250)
            }
            assertTrue("Servidor da CLI oficial não iniciou", ready)
            val metadata = LocalSendFile(
                id = "lembra-hora",
                fileName = "de-lembra-hora.txt",
                size = payload.length(),
                fileType = "text/plain",
                sha256 = ReminderTransferFormat.sha256(payload),
            )
            val prepared = client.prepareUpload(
                peer,
                PrepareUploadRequest(info = PeerInfo(alias = "Lembra Hora", fingerprint = identity.fingerprint), files = mapOf(metadata.id to metadata)),
            )
            assertEquals(200, prepared.code)
            val response = LocalSendJson.decode<PrepareUploadResponse>(prepared.body)
            val token = response.files.getValue(metadata.id)
            val uploaded = client.upload(peer, response.sessionId, metadata.id, token, payload, metadata.fileType)
            assertEquals(200, uploaded.code)

            val received = File(destination, "de-lembra-hora.txt")
            var arrived = false
            repeat(40) {
                if (received.exists()) arrived = true else Thread.sleep(250)
            }
            assertTrue("Arquivo não chegou à CLI oficial", arrived)
            assertEquals("kotlin-para-localsend", received.readText())
        } finally {
            receiver.destroy()
            if (!receiver.waitFor(3, TimeUnit.SECONDS)) receiver.destroyForcibly()
            root.deleteRecursively()
        }
    }
}
