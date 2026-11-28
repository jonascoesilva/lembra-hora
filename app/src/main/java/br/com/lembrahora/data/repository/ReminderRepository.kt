package br.com.lembrahora.data.repository

import android.content.Context
import android.net.Uri
import br.com.lembrahora.alarm.AlarmScheduler
import br.com.lembrahora.data.Reminder
import br.com.lembrahora.data.ReminderTombstone
import br.com.lembrahora.data.SoundType
import br.com.lembrahora.data.dao.ReminderDao
import br.com.lembrahora.share.AudioStorage
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ReminderRepository(
    private val dao: ReminderDao,
    private val context: Context
) {
    val reminders = dao.observeAll()
    private val scheduler = AlarmScheduler(context)

    suspend fun save(reminder: Reminder): Long {
        val now = System.currentTimeMillis()
        val normalizedUuid = reminder.uuid.ifBlank { UUID.randomUUID().toString() }
        val existing = if (reminder.id != 0L) dao.getById(reminder.id) else dao.getByUuid(normalizedUuid)
        val sameSound = existing == null || (
            existing.soundType == reminder.soundType && existing.soundUri == reminder.soundUri
        )
        val previousHash = reminder.audioSha256.takeIf { sameSound }.orEmpty()
        val previousName = reminder.audioName.takeIf { sameSound }.orEmpty()
        val resolvedSound = if (reminder.soundType == SoundType.CUSTOM && reminder.soundUri.isNotBlank()) {
            withContext(Dispatchers.IO) {
                AudioStorage.ensureLocalAudio(
                    context = context,
                    soundUri = reminder.soundUri,
                    existingSha256 = previousHash,
                    existingName = previousName
                )
            }
        } else null

        val base = reminder.copy(
            uuid = normalizedUuid,
            soundUri = when {
                reminder.soundType != SoundType.CUSTOM -> reminder.soundUri
                resolvedSound != null -> Uri.fromFile(resolvedSound.file).toString()
                else -> reminder.soundUri
            },
            audioSha256 = if (reminder.soundType == SoundType.CUSTOM) resolvedSound?.sha256 ?: previousHash else "",
            audioName = if (reminder.soundType == SoundType.CUSTOM) resolvedSound?.fileName ?: previousName else ""
        )

        val tombstone = dao.getTombstone(base.uuid)
        if (tombstone != null) dao.deleteTombstone(base.uuid)

        val nextRevision = maxOf(
            existing?.revision ?: 0L,
            tombstone?.revision ?: 0L,
            base.revision - 1L
        ) + 1L

        val toPersist = base.copy(
            id = existing?.id ?: base.id,
            revision = if (existing == null && tombstone == null && base.id == 0L) maxOf(1L, base.revision) else nextRevision,
            updatedAt = now,
            syncedRevision = existing?.syncedRevision ?: base.syncedRevision
        )

        val id = if (toPersist.id == 0L) dao.insert(toPersist) else {
            dao.update(toPersist)
            toPersist.id
        }
        val saved = toPersist.copy(id = id)
        if (saved.enabled) scheduler.schedule(saved) else scheduler.cancel(saved)
        return id
    }

    suspend fun setEnabled(reminder: Reminder, enabled: Boolean) {
        val updated = reminder.copy(
            enabled = enabled,
            revision = reminder.revision + 1L,
            updatedAt = System.currentTimeMillis()
        )
        dao.update(updated)
        if (enabled) scheduler.schedule(updated) else scheduler.cancel(updated)
    }

    suspend fun delete(reminder: Reminder) {
        scheduler.cancel(reminder)
        val now = System.currentTimeMillis()
        dao.upsertTombstone(
            ReminderTombstone(
                uuid = reminder.uuid.ifBlank { UUID.randomUUID().toString() },
                title = reminder.title,
                revision = reminder.revision + 1L,
                updatedAt = now,
                deletedAt = now,
                syncedRevision = reminder.syncedRevision
            )
        )
        dao.delete(reminder)
    }

    suspend fun restoreDeleted(reminder: Reminder) {
        val now = System.currentTimeMillis()
        val tombstone = dao.getTombstone(reminder.uuid)
        if (tombstone != null) dao.deleteTombstone(reminder.uuid)
        val restored = reminder.copy(
            id = 0,
            revision = maxOf(reminder.revision, tombstone?.revision ?: 0L) + 1L,
            updatedAt = now
        )
        val id = dao.insert(restored)
        val saved = restored.copy(id = id)
        if (saved.enabled) scheduler.schedule(saved)
    }

    suspend fun getEnabled() = dao.getEnabled()
}
