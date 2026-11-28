package br.com.lembrahora.share

import br.com.lembrahora.data.Reminder
import br.com.lembrahora.data.ReminderTombstone
import br.com.lembrahora.data.SoundType
import java.security.MessageDigest
import java.util.UUID
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class WireReminder(
    val uuid: String,
    val title: String,
    val note: String = "",
    val timeMillis: Long,
    val repeatDaysMask: Int = 0,
    val soundType: SoundType = SoundType.APP,
    val soundUri: String = "",
    val audioSha256: String = "",
    val audioName: String = "",
    val vibrate: Boolean = true,
    val snoozeMinutes: Int = 10,
    val volumeRising: Boolean = false,
    val enabled: Boolean = true,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val revision: Long = 1L
)

@Serializable
internal data class WireTombstone(
    val uuid: String,
    val title: String = "",
    val revision: Long,
    val updatedAt: Long,
    val deletedAt: Long
)

@Serializable
internal data class WireAudioAttachment(
    val payloadId: Long,
    val sha256: String,
    val fileName: String,
    val sizeBytes: Long
)

@Serializable
internal data class WireSyncItem(
    val uuid: String,
    val title: String,
    val timeMillis: Long,
    val enabled: Boolean,
    val revision: Long,
    val syncedRevision: Long,
    val updatedAt: Long,
    val contentHash: String,
    val audioSha256: String = ""
)

@Serializable
internal enum class ConflictChoice {
    KEEP_LATEST,
    KEEP_INITIATOR,
    KEEP_RESPONDER
}

@Serializable
internal sealed interface WireMessage {
    @Serializable
    @SerialName("send_offer")
    data class SendOffer(
        val protocolVersion: Int = 1,
        val transferId: String,
        val deviceName: String,
        val reminders: List<WireReminder>,
        val audioFiles: List<WireAudioAttachment> = emptyList()
    ) : WireMessage

    @Serializable
    @SerialName("send_ack")
    data class SendAck(
        val transferId: String,
        val accepted: Boolean,
        val importedCount: Int = 0,
        val reason: String? = null
    ) : WireMessage

    @Serializable
    @SerialName("sync_hello")
    data class SyncHello(
        val protocolVersion: Int = 1,
        val sessionId: String,
        val deviceName: String,
        val items: List<WireSyncItem>,
        val tombstones: List<WireTombstone>,
        val knownAudioSha256: List<String> = emptyList()
    ) : WireMessage

    @Serializable
    @SerialName("sync_execute")
    data class SyncExecute(
        val sessionId: String,
        val resolutions: Map<String, ConflictChoice> = emptyMap()
    ) : WireMessage

    @Serializable
    @SerialName("sync_data")
    data class SyncData(
        val sessionId: String,
        val reminders: List<WireReminder>,
        val tombstones: List<WireTombstone>,
        val audioFiles: List<WireAudioAttachment> = emptyList(),
        val alignedRevisions: Map<String, Long> = emptyMap()
    ) : WireMessage

    @Serializable
    @SerialName("sync_ack")
    data class SyncAck(
        val sessionId: String,
        val appliedCount: Int,
        val deletedCount: Int,
        val audioCount: Int,
        val success: Boolean = true,
        val error: String? = null
    ) : WireMessage

    @Serializable
    @SerialName("cancel")
    data class Cancel(
        val reason: String = ""
    ) : WireMessage
}

internal object TransferCodec {
    const val MAX_REMINDERS = 500
    const val MAX_BYTES = 1024 * 1024
    private const val MAX_TIME_MILLIS = 4_133_980_800_000L
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        classDiscriminator = "kind"
    }

    fun encodeMessage(message: WireMessage): ByteArray {
        val bytes = json.encodeToString<WireMessage>(message).encodeToByteArray()
        require(bytes.size <= MAX_BYTES) { "Payload exceeds maximum JSON size" }
        return bytes
    }

    fun decodeMessage(bytes: ByteArray): WireMessage {
        require(bytes.size in 1..MAX_BYTES) { "Invalid payload size" }
        val message = json.decodeFromString<WireMessage>(bytes.decodeToString(throwOnInvalidSequence = true))
        validateMessage(message)
        return message
    }

    fun toWireReminder(reminder: Reminder): WireReminder = WireReminder(
        uuid = reminder.uuid,
        title = reminder.title.take(40),
        note = reminder.note.take(200),
        timeMillis = reminder.timeMillis,
        repeatDaysMask = reminder.repeatDaysMask,
        soundType = reminder.soundType,
        soundUri = if (reminder.soundType == SoundType.SYSTEM) reminder.soundUri.take(300) else "",
        audioSha256 = if (reminder.soundType == SoundType.CUSTOM) reminder.audioSha256 else "",
        audioName = if (reminder.soundType == SoundType.CUSTOM) reminder.audioName.take(80) else "",
        vibrate = reminder.vibrate,
        snoozeMinutes = reminder.snoozeMinutes,
        volumeRising = reminder.volumeRising,
        enabled = reminder.enabled,
        createdAt = reminder.createdAt,
        updatedAt = reminder.updatedAt,
        revision = reminder.revision
    )

    fun toWireTombstone(tombstone: ReminderTombstone): WireTombstone = WireTombstone(
        uuid = tombstone.uuid,
        title = tombstone.title.take(40),
        revision = tombstone.revision,
        updatedAt = tombstone.updatedAt,
        deletedAt = tombstone.deletedAt
    )

    fun toWireSyncItem(reminder: Reminder): WireSyncItem = WireSyncItem(
        uuid = reminder.uuid,
        title = reminder.title.take(40),
        timeMillis = reminder.timeMillis,
        enabled = reminder.enabled,
        revision = reminder.revision,
        syncedRevision = reminder.syncedRevision,
        updatedAt = reminder.updatedAt,
        contentHash = contentHash(reminder),
        audioSha256 = if (reminder.soundType == SoundType.CUSTOM) reminder.audioSha256 else ""
    )

    fun toReminder(
        wire: WireReminder,
        audioUriResolver: (sha256: String) -> String?,
        syncedRevision: Long = wire.revision
    ): Reminder {
        val resolvedAudioUri = if (wire.soundType == SoundType.CUSTOM && wire.audioSha256.isNotBlank()) {
            audioUriResolver(wire.audioSha256)
        } else null
        val effectiveSoundType = when {
            wire.soundType == SoundType.CUSTOM && resolvedAudioUri != null -> SoundType.CUSTOM
            wire.soundType == SoundType.CUSTOM -> SoundType.APP
            wire.soundType == SoundType.SYSTEM -> SoundType.APP
            else -> SoundType.APP
        }
        return Reminder(
            uuid = wire.uuid,
            title = wire.title.trim(),
            note = wire.note,
            timeMillis = wire.timeMillis,
            repeatDaysMask = wire.repeatDaysMask,
            soundType = effectiveSoundType,
            soundUri = resolvedAudioUri.orEmpty(),
            audioSha256 = if (effectiveSoundType == SoundType.CUSTOM) wire.audioSha256 else "",
            audioName = if (effectiveSoundType == SoundType.CUSTOM) wire.audioName else "",
            vibrate = wire.vibrate,
            snoozeMinutes = wire.snoozeMinutes,
            volumeRising = wire.volumeRising,
            enabled = wire.enabled,
            createdAt = if (wire.createdAt > 0L) wire.createdAt else System.currentTimeMillis(),
            updatedAt = if (wire.updatedAt > 0L) wire.updatedAt else System.currentTimeMillis(),
            revision = maxOf(1L, wire.revision),
            syncedRevision = syncedRevision
        )
    }

    fun contentHash(reminder: Reminder): String {
        val canonical = buildString {
            append(reminder.title.trim()).append('|')
            append(reminder.note).append('|')
            append(reminder.timeMillis).append('|')
            append(reminder.repeatDaysMask).append('|')
            append(reminder.soundType.name).append('|')
            append(
                when (reminder.soundType) {
                    SoundType.CUSTOM -> reminder.audioSha256
                    SoundType.SYSTEM -> reminder.soundUri
                    SoundType.APP -> ""
                }
            ).append('|')
            append(reminder.vibrate).append('|')
            append(reminder.snoozeMinutes).append('|')
            append(reminder.volumeRising).append('|')
            append(reminder.enabled)
        }
        return MessageDigest.getInstance("SHA-256")
            .digest(canonical.encodeToByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    fun validateMessage(message: WireMessage) {
        when (message) {
            is WireMessage.SendOffer -> {
                require(message.protocolVersion == 1)
                require(message.transferId.isNotBlank() && message.transferId.length <= 64)
                require(message.deviceName.isNotBlank() && message.deviceName.length <= 80)
                require(message.reminders.size in 1..MAX_REMINDERS)
                message.reminders.forEach(::validateReminder)
                validateAttachments(message.audioFiles)
            }
            is WireMessage.SendAck -> {
                require(message.transferId.isNotBlank() && message.transferId.length <= 64)
                require(message.importedCount in 0..MAX_REMINDERS)
            }
            is WireMessage.SyncHello -> {
                require(message.protocolVersion == 1)
                require(message.sessionId.isNotBlank() && message.sessionId.length <= 64)
                require(message.deviceName.isNotBlank() && message.deviceName.length <= 80)
                require(message.items.size <= MAX_REMINDERS)
                require(message.tombstones.size <= MAX_REMINDERS)
                require(message.knownAudioSha256.size <= MAX_REMINDERS)
                message.items.forEach(::validateSyncItem)
                message.tombstones.forEach(::validateTombstone)
                message.knownAudioSha256.forEach { require(AudioStorage.isValidSha256(it)) }
            }
            is WireMessage.SyncExecute -> {
                require(message.sessionId.isNotBlank() && message.sessionId.length <= 64)
                require(message.resolutions.size <= MAX_REMINDERS)
                message.resolutions.keys.forEach(::requireValidUuid)
            }
            is WireMessage.SyncData -> {
                require(message.sessionId.isNotBlank() && message.sessionId.length <= 64)
                require(message.reminders.size <= MAX_REMINDERS)
                require(message.tombstones.size <= MAX_REMINDERS)
                message.reminders.forEach(::validateReminder)
                message.tombstones.forEach(::validateTombstone)
                validateAttachments(message.audioFiles)
                message.alignedRevisions.forEach { (uuid, rev) ->
                    requireValidUuid(uuid)
                    require(rev >= 1L)
                }
            }
            is WireMessage.SyncAck -> {
                require(message.sessionId.isNotBlank() && message.sessionId.length <= 64)
                require(message.appliedCount in 0..MAX_REMINDERS)
                require(message.deletedCount in 0..MAX_REMINDERS)
                require(message.audioCount in 0..MAX_REMINDERS)
            }
            is WireMessage.Cancel -> {
                require(message.reason.length <= 200)
            }
        }
    }

    private fun validateReminder(reminder: WireReminder) {
        requireValidUuid(reminder.uuid)
        require(reminder.title.trim().length in 1..40)
        require(reminder.note.length <= 200)
        require(reminder.repeatDaysMask in 0..127)
        require(reminder.snoozeMinutes in 0..60)
        require(reminder.timeMillis in 0L..MAX_TIME_MILLIS)
        require(reminder.revision >= 1L)
        if (reminder.audioSha256.isNotEmpty()) {
            require(AudioStorage.isValidSha256(reminder.audioSha256))
        }
        require(reminder.audioName.length <= 100)
    }

    private fun validateSyncItem(item: WireSyncItem) {
        requireValidUuid(item.uuid)
        require(item.title.trim().length in 1..40)
        require(item.timeMillis in 0L..MAX_TIME_MILLIS)
        require(item.revision >= 1L)
        require(item.syncedRevision >= 0L)
        require(AudioStorage.isValidSha256(item.contentHash))
        if (item.audioSha256.isNotEmpty()) {
            require(AudioStorage.isValidSha256(item.audioSha256))
        }
    }

    private fun validateTombstone(tombstone: WireTombstone) {
        requireValidUuid(tombstone.uuid)
        require(tombstone.title.length <= 40)
        require(tombstone.revision >= 1L)
        require(tombstone.deletedAt >= 0L)
    }

    private fun validateAttachments(attachments: List<WireAudioAttachment>) {
        require(attachments.size <= MAX_REMINDERS)
        attachments.forEach { attachment ->
            require(attachment.payloadId != 0L)
            require(AudioStorage.isValidSha256(attachment.sha256))
            require(attachment.fileName.isNotBlank() && attachment.fileName.length <= 100)
            require(attachment.sizeBytes in 1L..AudioStorage.MAX_AUDIO_BYTES)
        }
    }

    private fun requireValidUuid(value: String) {
        require(value.isNotBlank() && value.length <= 64)
        UUID.fromString(value)
    }
}
