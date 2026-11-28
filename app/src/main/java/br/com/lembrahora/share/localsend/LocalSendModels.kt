package br.com.lembrahora.share.localsend

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Versão do protocolo implementada, conforme localsend/protocol v2.2. */
internal const val LOCAL_SEND_VERSION = "2.2"
internal const val DEFAULT_PORT = 53317
internal const val MULTICAST_GROUP = "224.0.0.167"
internal const val IMPORT_RECEIPT_HEADER = "X-Lembra-Hora-Receipt"

internal enum class UploadReceipt { IMPORTED, SYNC_APPLIED, DECLINED, FAILED }

/** Identidade trocada em announce/register/info/prepare-upload (v2.2, §2 e §3). */
@Serializable
internal data class PeerInfo(
    val alias: String,
    val version: String = LOCAL_SEND_VERSION,
    val deviceModel: String? = null,
    val deviceType: String? = "mobile",
    val fingerprint: String,
    val port: Int = DEFAULT_PORT,
    val protocol: String = "https",
    val download: Boolean = false,
)

/** Anúncio UDP: mesmos campos de [PeerInfo] com `announce` (v2.2, §3.1). */
@Serializable
internal data class Announcement(
    val alias: String,
    val version: String = LOCAL_SEND_VERSION,
    val deviceModel: String? = null,
    val deviceType: String? = "mobile",
    val fingerprint: String,
    val port: Int = DEFAULT_PORT,
    val protocol: String = "https",
    val download: Boolean = false,
    val announce: Boolean = true,
) {
    fun asPeerInfo() = PeerInfo(
        alias = alias,
        version = version,
        deviceModel = deviceModel,
        deviceType = deviceType,
        fingerprint = fingerprint,
        port = port,
        protocol = protocol,
        download = download,
    )
}

@Serializable
internal data class FileTimeMetadata(
    val modified: String? = null,
    val accessed: String? = null,
)

/** Metadados de arquivo de `/prepare-upload` (v2.2, §4.1). */
@Serializable
internal data class LocalSendFile(
    val id: String,
    val fileName: String,
    val size: Long,
    val fileType: String = "application/octet-stream",
    val sha256: String? = null,
    val preview: String? = null,
    val metadata: FileTimeMetadata? = null,
)

@Serializable
internal data class PrepareUploadRequest(
    val info: PeerInfo,
    val files: Map<String, LocalSendFile>,
)

@Serializable
internal data class PrepareUploadResponse(
    val sessionId: String,
    val files: Map<String, String>,
)

/** Resultado de `/register` (v2.2, §3.2): não contém port/protocol. */
@Serializable
internal data class RegisterResponse(
    val alias: String,
    val version: String = LOCAL_SEND_VERSION,
    val deviceModel: String? = null,
    val deviceType: String? = null,
    val fingerprint: String = "",
    val download: Boolean = false,
) {
    fun asPeerInfo(port: Int, protocol: String) = PeerInfo(
        alias = alias,
        version = version,
        deviceModel = deviceModel,
        deviceType = deviceType,
        fingerprint = fingerprint,
        port = port,
        protocol = protocol,
        download = download,
    )
}

/** Dispositivo visto pela UI. O endereço é sempre o do pacote IP recebido. */
internal data class DiscoveredPeer(
    val fingerprint: String,
    val alias: String,
    val host: String,
    val port: Int,
    val protocol: String,
    val deviceModel: String?,
    val deviceType: String?,
    val download: Boolean,
    val lastSeenMillis: Long = System.currentTimeMillis(),
    val viaMulticast: Boolean = true,
) {
    val key: String get() = fingerprint.ifBlank { host }

    fun updatedFrom(other: DiscoveredPeer) = copy(
        alias = other.alias.ifBlank { alias },
        host = other.host,
        port = other.port,
        protocol = other.protocol,
        deviceModel = other.deviceModel ?: deviceModel,
        deviceType = other.deviceType ?: deviceType,
        download = other.download || download,
        lastSeenMillis = other.lastSeenMillis,
        viaMulticast = other.viaMulticast || viaMulticast,
    )
}

@OptIn(ExperimentalSerializationApi::class)
internal object LocalSendJson {
    val plain = Json {
        ignoreUnknownKeys = true
        // A especificação exige todos os campos no announce/register, inclusive
        // valores default como "protocol", "version" e "download".
        encodeDefaults = true
        explicitNulls = false
    }
    val pretty = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    inline fun <reified T> encode(value: T): String = plain.encodeToString(value)
    inline fun <reified T> decode(text: String): T = plain.decodeFromString<T>(text)
}
