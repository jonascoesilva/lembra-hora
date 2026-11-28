package br.com.lembrahora.util

import br.com.lembrahora.data.Reminder
import br.com.lembrahora.data.SoundType
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class ReminderDto(
    val id: Long,
    val title: String,
    val note: String,
    val timeMillis: Long,
    val repeatDaysMask: Int,
    val soundType: String,
    val soundUri: String,
    val vibrate: Boolean,
    val snoozeMinutes: Int,
    val volumeRising: Boolean,
    val enabled: Boolean,
    val createdAt: Long,
    val uuid: String = "",
    val revision: Long = 1L,
    val updatedAt: Long = 0L,
    val audioSha256: String = "",
    val audioName: String = ""
)

@Serializable
data class ThemeDto(
    val mode: String = "SYSTEM",
    val accent: Int = 0,
    val amoled: Boolean = false,
    val dynamic: Boolean = true,
    val customColor: Int? = null
)

@Serializable
data class BackupDto(
    val version: Int,
    val reminders: List<ReminderDto>,
    val theme: ThemeDto
)

object ReminderJson {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(reminders: List<Reminder>, theme: ThemeDto): String =
        json.encodeToString(BackupDto(1, reminders.map {
            ReminderDto(
                id = it.id,
                title = it.title,
                note = it.note,
                timeMillis = it.timeMillis,
                repeatDaysMask = it.repeatDaysMask,
                soundType = it.soundType.name,
                soundUri = it.soundUri,
                vibrate = it.vibrate,
                snoozeMinutes = it.snoozeMinutes,
                volumeRising = it.volumeRising,
                enabled = it.enabled,
                createdAt = it.createdAt,
                uuid = it.uuid,
                revision = it.revision,
                updatedAt = it.updatedAt,
                audioSha256 = it.audioSha256,
                audioName = it.audioName
            )
        }, theme))

    fun decode(text: String): BackupDto = json.decodeFromString<BackupDto>(text)

    fun toReminder(dto: ReminderDto): Reminder = Reminder(
        uuid = dto.uuid.ifBlank { UUID.randomUUID().toString() },
        title = dto.title,
        note = dto.note,
        timeMillis = dto.timeMillis,
        repeatDaysMask = dto.repeatDaysMask,
        soundType = runCatching { SoundType.valueOf(dto.soundType) }.getOrDefault(SoundType.APP),
        soundUri = dto.soundUri,
        audioSha256 = dto.audioSha256,
        audioName = dto.audioName,
        vibrate = dto.vibrate,
        snoozeMinutes = dto.snoozeMinutes,
        volumeRising = dto.volumeRising,
        enabled = dto.enabled,
        createdAt = dto.createdAt,
        updatedAt = if (dto.updatedAt > 0L) dto.updatedAt else dto.createdAt,
        revision = maxOf(1L, dto.revision)
    )
}
