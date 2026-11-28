package br.com.lembrahora.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "deleted_reminders")
data class ReminderTombstone(
    @PrimaryKey val uuid: String,
    val title: String,
    val revision: Long,
    val updatedAt: Long,
    val deletedAt: Long,
    val syncedRevision: Long = 0L
)
