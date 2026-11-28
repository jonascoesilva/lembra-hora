package br.com.lembrahora.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID
import kotlinx.serialization.Serializable

@Serializable
enum class SoundType { APP, SYSTEM, CUSTOM }

@Entity(
    tableName = "reminders",
    indices = [Index(value = ["uuid"], unique = true)]
)
data class Reminder(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uuid: String = UUID.randomUUID().toString(),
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
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
    val revision: Long = 1L,
    val syncedRevision: Long = 0L
)
