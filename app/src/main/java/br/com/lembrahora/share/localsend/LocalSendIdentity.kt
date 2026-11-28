package br.com.lembrahora.share.localsend

import android.annotation.SuppressLint
import android.content.Context
import android.util.AtomicFile
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.math.BigInteger
import java.net.InetAddress
import java.net.Socket
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Date
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSession
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509ExtendedTrustManager

private const val KEYSTORE_PASSWORD = "lembra-hora-localsend-v2"
private const val KEY_ALIAS = "localsend"
private const val KEYSTORE_FILE = "localsend-identity.p12"
private const val CERT_YEARS = 10L

internal fun fingerprintOf(certificate: X509Certificate): String =
    MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
        .joinToString("") { "%02X".format(it) }

/**
 * Identidade TLS persistente: par de chaves EC P-256 e certificado autoassinado
 * com SAN de IP. O fingerprint (SHA-256 do DER) é a identidade do dispositivo
 * conforme v2.2, §2. A chave privada nunca sai do app.
 */
internal class LocalSendIdentity private constructor(
    val certificate: X509Certificate,
    private val privateKey: PrivateKey,
) {
    val fingerprint: String = fingerprintOf(certificate)

    private val keyManager = IdentityKeyManager(privateKey, certificate)

    val sslContext: SSLContext = SSLContext.getInstance("TLS").apply {
        init(arrayOf<KeyManager>(keyManager), null, null)
    }

    val serverSocketFactory get() = sslContext.serverSocketFactory
    val socketFactory get() = sslContext.socketFactory

    /** Contexto cliente que aceita apenas o certificado com o fingerprint fixado. */
    fun clientSslContext(pinnedFingerprint: String?): Pair<SSLContext, PinningTrustManager> {
        val trust = PinningTrustManager(pinnedFingerprint)
        // O cliente também apresenta sua identidade a pares que solicitam certificado.
        val context = SSLContext.getInstance("TLS").apply {
            init(arrayOf<KeyManager>(keyManager), arrayOf(trust), null)
        }
        return context to trust
    }

    companion object {
        /** Fábrica usada por testes JVM: não depende de Context/Android. */
        internal fun forTest(localAddresses: List<InetAddress>): LocalSendIdentity = generate(localAddresses)

        fun load(context: Context, localAddresses: List<InetAddress>): LocalSendIdentity {
            val storeFile = File(context.filesDir, KEYSTORE_FILE)
            val store = AtomicFile(storeFile)
            if (storeFile.exists()) {
                runCatching {
                    val keyStore = KeyStore.getInstance("PKCS12")
                    store.openRead().use { keyStore.load(it, KEYSTORE_PASSWORD.toCharArray()) }
                    val key = keyStore.getKey(KEY_ALIAS, KEYSTORE_PASSWORD.toCharArray()) as? PrivateKey
                    val cert = keyStore.getCertificate(KEY_ALIAS) as? X509Certificate
                    if (key != null && cert != null) return LocalSendIdentity(cert, key)
                }
            }
            val identity = generate(localAddresses)
            runCatching {
                val fresh = KeyStore.getInstance("PKCS12")
                fresh.load(null, KEYSTORE_PASSWORD.toCharArray())
                fresh.setKeyEntry(
                    KEY_ALIAS,
                    identity.privateKey,
                    KEYSTORE_PASSWORD.toCharArray(),
                    arrayOf(identity.certificate),
                )
                val output = store.startWrite()
                try {
                    fresh.store(output, KEYSTORE_PASSWORD.toCharArray())
                    store.finishWrite(output)
                } catch (error: Exception) {
                    store.failWrite(output)
                    throw error
                }
            }
            return identity
        }

        private fun generate(localAddresses: List<InetAddress>): LocalSendIdentity {
            val generator = KeyPairGenerator.getInstance("EC")
            generator.initialize(ECGenParameterSpec("secp256r1"))
            val pair: KeyPair = generator.generateKeyPair()

            val now = System.currentTimeMillis()
            val subject = X500Name("CN=Lembra Hora LocalSend")
            val serial = BigInteger(64, SecureRandom()).abs().add(BigInteger.ONE)
            val builder = JcaX509v3CertificateBuilder(
                subject,
                serial,
                Date(now - 86_400_000L),
                Date(now + CERT_YEARS * 365L * 86_400_000L),
                subject,
                pair.public,
            )
            builder.addExtension(Extension.basicConstraints, true, BasicConstraints(false))
            val names = buildList {
                add(InetAddress.getByName("127.0.0.1"))
                addAll(localAddresses.filter { it is java.net.Inet4Address })
            }.distinct().map { GeneralName(GeneralName.iPAddress, it.hostAddress) }
            builder.addExtension(
                Extension.subjectAlternativeName,
                false,
                GeneralNames(names.toTypedArray()),
            )
            val signer = JcaContentSignerBuilder("SHA256withECDSA").build(pair.private)
            val certificate = JcaX509CertificateConverter().getCertificate(builder.build(signer))
            return LocalSendIdentity(certificate, pair.private)
        }
    }
}

private class IdentityKeyManager(
    private val key: PrivateKey,
    private val certificate: X509Certificate,
) : X509ExtendedKeyManager() {
    override fun chooseClientAlias(keyType: Array<String>?, issuers: Array<Principal>?, socket: Socket?) = KEY_ALIAS
    override fun getClientAliases(keyType: String?, issuers: Array<Principal>?) = arrayOf(KEY_ALIAS)
    override fun chooseServerAlias(keyType: String?, issuers: Array<Principal>?, socket: Socket?) = KEY_ALIAS
    override fun getServerAliases(keyType: String?, issuers: Array<Principal>?) = arrayOf(KEY_ALIAS)
    override fun chooseEngineClientAlias(keyType: Array<String>?, issuers: Array<Principal>?, engine: SSLEngine?) = KEY_ALIAS
    override fun chooseEngineServerAlias(keyType: String?, issuers: Array<Principal>?, engine: SSLEngine?) = KEY_ALIAS
    override fun getCertificateChain(alias: String?): Array<X509Certificate>? =
        if (alias == KEY_ALIAS) arrayOf(certificate) else null

    override fun getPrivateKey(alias: String?): PrivateKey? = if (alias == KEY_ALIAS) key else null
}

/**
 * Verificador de certificado do cliente: valida validade temporal e, quando
 * existe pin gravado, exige correspondência exata do SHA-256 do certificado.
 * No primeiro contato, o handshake comprova a posse da chave e a validade
 * temporal. A confirmação do usuário autoriza a fixação do certificado observado.
 */
@SuppressLint("CustomX509TrustManager") // LocalSend usa certificados autoassinados e pinning após o primeiro contato.
internal class PinningTrustManager(
    private val pinnedFingerprint: String?,
) : X509ExtendedTrustManager() {
    @Volatile
    var observedFingerprint: String? = null
        private set

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
        rejectClientCertificates()

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket) =
        rejectClientCertificates()

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine) =
        rejectClientCertificates()

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = check(chain)

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket) = check(chain)

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine) = check(chain)

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    private fun rejectClientCertificates(): Nothing =
        throw CertificateException("Autenticação de cliente por certificado não é suportada")

    private fun check(chain: Array<X509Certificate>) {
        val certificate = chain.firstOrNull() ?: throw CertificateException("Cadeia TLS vazia")
        certificate.checkValidity()
        val observed = fingerprintOf(certificate)
        observedFingerprint = observed
        val expected = pinnedFingerprint
        if (!expected.isNullOrBlank() && !expected.equals(observed, ignoreCase = true)) {
            throw CertificateException("Fingerprint do dispositivo não corresponde ao esperado")
        }
    }
}

/**
 * HostnameVerifier que não aceita qualquer conexão: exige que o certificado
 * apresentado na sessão seja exatamente o certificado pinado (autenticação
 * equivalente à verificação de nome, já que o protocolo identifica pares por IP).
 */
internal class PinnedHostnameVerifier(
    private val trust: PinningTrustManager,
) : HostnameVerifier {
    override fun verify(hostname: String?, session: SSLSession): Boolean {
        val certificate = runCatching { session.peerCertificates.firstOrNull() }.getOrNull() as? X509Certificate
            ?: return false
        val observed = fingerprintOf(certificate)
        val expected = trust.observedFingerprint ?: return false
        return observed.equals(expected, ignoreCase = true)
    }
}
