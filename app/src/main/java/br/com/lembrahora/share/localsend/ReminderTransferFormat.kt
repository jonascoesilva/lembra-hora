package br.com.lembrahora.share.localsend

import br.com.lembrahora.share.AudioStorage
import br.com.lembrahora.share.TransferCodec
import br.com.lembrahora.share.WireMessage
import br.com.lembrahora.share.WireReminder
import br.com.lembrahora.share.WireTombstone
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

internal const val REMINDER_FORMAT = "lembra-hora"
internal const val REMINDER_FORMAT_VERSION = 1
internal const val REMINDER_FILE_NAME = "lembra-hora.json"

/** Arquivo de áudio transferido junto com os lembretes (identificado por SHA-256). */
@Serializable
internal data class TransferAudio(
    val fileId: String,
    val fileName: String,
    val sha256: String,
    val sizeBytes: Long,
    val fileType: String = "audio/*",
)

/**
 * Formato versionado transportado como arquivo pelo LocalSend.
 * A mensagem interna reusa os tipos já validados pelo aplicativo; o transporte
 * (LocalSend v2.2) não é modificado para acomodar campos proprietários.
 */
@Serializable
internal data class ReminderFile(
    val format: String = REMINDER_FORMAT,
    val formatVersion: Int = REMINDER_FORMAT_VERSION,
    val sender: String,
    val sentAt: Long = System.currentTimeMillis(),
    val message: WireMessage,
    val audioFiles: List<TransferAudio> = emptyList(),
    /** Carga útil da sincronização: transportada como arquivo, não altera o protocolo. */
    val syncReminders: List<WireReminder> = emptyList(),
    val syncTombstones: List<WireTombstone> = emptyList(),
)

internal data class OutgoingTransferFile(
    val id: String,
    val file: File,
    val metadata: LocalSendFile,
)

internal object ReminderTransferFormat {
    internal val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        classDiscriminator = "kind"
    }

    fun encode(envelope: ReminderFile): ByteArray =
        json.encodeToString(envelope).toByteArray(Charsets.UTF_8)

    fun decode(bytes: ByteArray): ReminderFile {
        require(bytes.size in 1..TransferCodec.MAX_BYTES) { "Tamanho inválido do arquivo de lembretes" }
        val text = bytes.decodeToString(throwOnInvalidSequence = true)
        val envelope = json.decodeFromString<ReminderFile>(text)
        require(envelope.format == REMINDER_FORMAT) { "Formato desconhecido" }
        require(envelope.formatVersion == REMINDER_FORMAT_VERSION) { "Versão de formato incompatível" }
        require(envelope.sender.isNotBlank() && envelope.sender.length <= 80) { "Remetente inválido" }
        require(envelope.audioFiles.size <= TransferCodec.MAX_REMINDERS) { "Muitos arquivos de áudio" }
        require(envelope.syncReminders.size <= TransferCodec.MAX_REMINDERS) { "Muitos lembretes" }
        require(envelope.syncTombstones.size <= TransferCodec.MAX_REMINDERS) { "Muitas exclusões" }
        envelope.audioFiles.forEach { audio ->
            require(AudioStorage.isValidSha256(audio.sha256)) { "SHA-256 de áudio inválido" }
            require(audio.sizeBytes in 1..AudioStorage.MAX_AUDIO_BYTES) { "Tamanho de áudio inválido" }
        }
        TransferCodec.validateMessage(envelope.message)
        if (envelope.message is WireMessage.SyncHello) {
            TransferCodec.validateMessage(
                WireMessage.SyncData(envelope.message.sessionId, envelope.syncReminders, envelope.syncTombstones),
            )
        }
        return envelope
    }

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun sha256(file: File): String =
        MessageDigest.getInstance("SHA-256").let { digest ->
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }
}
