package br.com.lembrahora.share.localsend

import kotlinx.coroutines.Deferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Assume.assumeTrue
import kotlin.io.path.createTempDirectory
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Interoperabilidade real: a CLI oficial do LocalSend (compilada do repo
 * localsend/localsend) envia um arquivo para o servidor HTTPS implementado no
 * Lembra Hora, usando apenas endpoints v2.2.
 *
 * Se a CLI não estiver disponível, o teste é ignorado explicitamente.
 */
class LocalSendCliInteropTest {
    @Test
    fun official_cli_sends_file_to_kotlin_server() {
        val cli = officialCliForTest()
        val host = NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .first { it.isSiteLocalAddress }.hostAddress

        val root = createTempDirectory("localsend-cli-interop-").toFile()
        val destination = File(root, "received").apply { mkdirs() }
        val config = File(root, "config").apply { mkdirs() }
        val payload = File(root, "interop.txt").apply { writeText("interop-ok") }

        val latch = CountDownLatch(1)
        val receivedText = AtomicReference("")
        val identity = LocalSendIdentity.forTest(listOf(java.net.InetAddress.getByName(host)))
        val events = object : LocalSendServerEvents {
            override fun onRegister(info: PeerInfo, sourceHost: String) = Unit
            override suspend fun onPrepareUpload(
                info: PeerInfo, files: List<LocalSendFile>, sourceHost: String, pin: String?,
            ): PrepareDecision = PrepareDecision.Accepted(files.associate { it.id to "token-${it.id}" })

            override fun onUploadComplete(
                sessionId: String, files: Map<String, File>, info: PeerInfo?, sourceHost: String,
            ): Deferred<UploadReceipt>? {
                receivedText.set(files.values.firstOrNull()?.readText().orEmpty())
                latch.countDown()
                return null
            }

            override fun onCancel(sessionId: String) = Unit
        }
        val server = LocalSendServer(
            identity = identity,
            events = events,
            filesRoot = File(root, "server"),
            alias = "Lembra Hora Teste",
            preferredPort = 53_317,
        )
        server.start()
        try {
            val builder = ProcessBuilder(
                cli.absolutePath,
                "--alias", "CLI Oficial",
                "--port", "15319",
                "--destination", destination.absolutePath,
                "send", "--to", host, payload.absolutePath,
            ).directory(root)
            builder.environment()["XDG_CONFIG_HOME"] = config.absolutePath
            builder.environment()["NO_COLOR"] = "1"
            builder.environment()["TERM"] = "dumb"
            val log = File(root, "cli.log")
            val running = builder.redirectErrorStream(true).redirectOutput(log).start()
            try {
                assertTrue("A CLI excedeu o tempo de transferência.", running.waitFor(60, TimeUnit.SECONDS))
                assertEquals(log.readText().take(4000), 0, running.exitValue())
            } finally {
                if (running.isAlive) running.destroyForcibly()
            }
            val output = log.readText().take(4000)
            assertTrue("Nenhum arquivo chegou ao servidor Kotlin: $output", latch.await(10, TimeUnit.SECONDS))
            assertEquals("interop-ok", receivedText.get())
        } finally {
            server.close()
            root.deleteRecursively()
        }
    }
}


internal fun officialCliForTest(): File {
    val path = System.getenv("LOCALSEND_CLI")
    assumeTrue("Defina LOCALSEND_CLI para executar os testes de interoperabilidade.", !path.isNullOrBlank())
    return File(checkNotNull(path)).absoluteFile.also {
        assertTrue("LOCALSEND_CLI precisa apontar para um executável.", it.isFile && it.canExecute())
    }
}
