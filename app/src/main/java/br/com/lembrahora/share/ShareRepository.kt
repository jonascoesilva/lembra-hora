package br.com.lembrahora.share

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import br.com.lembrahora.alarm.AlarmScheduler
import br.com.lembrahora.data.Reminder
import br.com.lembrahora.data.ReminderTombstone
import br.com.lembrahora.data.SoundType
import br.com.lembrahora.data.db.ReminderDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

internal data class SyncApplyResult(
    val appliedCount: Int,
    val deletedCount: Int
)

class ShareRepository(private val context: Context) {
    private val database = ReminderDatabase.get(context)
    private val dao = database.reminderDao()
    private val scheduler = AlarmScheduler(context)

    suspend fun getAllReminders(): List<Reminder> = withContext(Dispatchers.IO) { dao.getAll() }

    suspend fun getAllTombstones(): List<ReminderTombstone> = withContext(Dispatchers.IO) { dao.getAllTombstones() }

    suspend fun import(reminders: List<Reminder>, replace: Boolean) = withContext(NonCancellable + Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val toCancel = mutableListOf<Reminder>()
        val toSchedule = mutableListOf<Reminder>()
        database.withTransaction {
            if (replace) {
                toCancel += dao.getAll()
                dao.deleteAll()
                dao.deleteAllTombstones()
            }
            reminders.forEach { incoming ->
                dao.deleteTombstone(incoming.uuid)
                val existing = if (replace) null else dao.getByUuid(incoming.uuid)
                val shouldEnable = incoming.enabled && (incoming.repeatDaysMask != 0 || incoming.timeMillis > now)
                if (existing != null) {
                    toCancel += existing
                    val updated = incoming.copy(
                        id = existing.id,
                        enabled = shouldEnable,
                        revision = maxOf(existing.revision, incoming.revision),
                        syncedRevision = incoming.revision
                    )
                    dao.update(updated)
                    if (updated.enabled) toSchedule += updated
                } else {
                    val safe = incoming.copy(
                        id = 0,
                        enabled = shouldEnable,
                        syncedRevision = incoming.revision
                    )
                    val id = dao.insert(safe)
                    val saved = safe.copy(id = id)
                    if (saved.enabled) toSchedule += saved
                }
            }
        }
        toCancel.forEach(scheduler::cancel)
        toSchedule.forEach(scheduler::schedule)
    }

    internal suspend fun applySyncData(
        incomingReminders: List<WireReminder>,
        incomingTombstones: List<WireTombstone>,
        alignedRevisions: Map<String, Long>,
        audioUriBySha256: Map<String, String>
    ): SyncApplyResult = withContext(NonCancellable + Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val toCancel = mutableListOf<Reminder>()
        val toSchedule = mutableListOf<Reminder>()
        var appliedCount = 0
        var deletedCount = 0

        database.withTransaction {
            for (wire in incomingReminders) {
                dao.deleteTombstone(wire.uuid)
                val existing = dao.getByUuid(wire.uuid)
                val targetRevision = alignedRevisions[wire.uuid] ?: wire.revision
                val converted = TransferCodec.toReminder(
                    wire = wire,
                    audioUriResolver = { sha ->
                        audioUriBySha256[sha] ?: AudioStorage.findCachedFile(context, sha)?.let { Uri.fromFile(it.file).toString() }
                    },
                    syncedRevision = targetRevision
                )
                val shouldEnable = converted.enabled && (converted.repeatDaysMask != 0 || converted.timeMillis > now)
                if (existing != null) {
                    toCancel += existing
                    val updated = converted.copy(
                        id = existing.id,
                        enabled = shouldEnable,
                        revision = targetRevision,
                        syncedRevision = targetRevision
                    )
                    dao.update(updated)
                    if (updated.enabled) toSchedule += updated
                } else {
                    val inserted = converted.copy(
                        id = 0L,
                        enabled = shouldEnable,
                        revision = targetRevision,
                        syncedRevision = targetRevision
                    )
                    val newId = dao.insert(inserted)
                    val saved = inserted.copy(id = newId)
                    if (saved.enabled) toSchedule += saved
                }
                appliedCount++
            }

            for (tombstone in incomingTombstones) {
                val existing = dao.getByUuid(tombstone.uuid)
                if (existing != null) {
                    toCancel += existing
                    dao.deleteByUuid(tombstone.uuid)
                    deletedCount++
                }
                dao.upsertTombstone(
                    ReminderTombstone(
                        uuid = tombstone.uuid,
                        title = tombstone.title,
                        revision = tombstone.revision,
                        updatedAt = tombstone.updatedAt,
                        deletedAt = tombstone.deletedAt,
                        syncedRevision = tombstone.revision
                    )
                )
            }

            // Mark aligned items that were sent or matched cleanly as synced.
            alignedRevisions.forEach { (uuid, rev) ->
                val item = dao.getByUuid(uuid)
                if (item != null && (item.revision != rev || item.syncedRevision != rev)) {
                    dao.update(item.copy(revision = rev, syncedRevision = rev))
                }
            }
        }

        toCancel.forEach(scheduler::cancel)
        toSchedule.forEach(scheduler::schedule)
        SyncApplyResult(appliedCount = appliedCount, deletedCount = deletedCount)
    }

    /**
     * Mesclagem incremental e idempotente usada pela camada de sincronização.
     * UUIDs estáveis evitam duplicatas; revisões e tombstones resolvem conflitos
     * e excluições. Nada é apagado além dos UUIDs explicitamente excluídos.
     */
    internal suspend fun mergeRemoteChanges(
        incomingReminders: List<WireReminder>,
        incomingTombstones: List<WireTombstone>,
        audioUriBySha256: Map<String, String>,
    ): SyncApplyResult = withContext(NonCancellable + Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val toCancel = mutableListOf<Reminder>()
        val toSchedule = mutableListOf<Reminder>()
        var appliedCount = 0
        var deletedCount = 0

        database.withTransaction {
            for (wire in incomingReminders) {
                val existing = dao.getByUuid(wire.uuid)
                val incomingRevision = maxOf(1L, wire.revision)
                val deleted = dao.getTombstone(wire.uuid)
                if (deleted != null && deleted.revision >= incomingRevision) continue
                if (existing != null && existing.revision > incomingRevision) continue
                if (existing != null && existing.revision == incomingRevision && existing.updatedAt > wire.updatedAt) continue
                dao.deleteTombstone(wire.uuid)
                val converted = TransferCodec.toReminder(
                    wire = wire,
                    audioUriResolver = { sha ->
                        audioUriBySha256[sha] ?: AudioStorage.findCachedFile(context, sha)?.let { Uri.fromFile(it.file).toString() }
                    },
                    syncedRevision = maxOf(existing?.syncedRevision ?: 0L, incomingRevision),
                )
                val shouldEnable = converted.enabled && (converted.repeatDaysMask != 0 || converted.timeMillis > now)
                if (existing != null) {
                    val sameRevision = existing.revision == incomingRevision && existing.updatedAt == wire.updatedAt
                    val recoveredAudio = existing.soundType != SoundType.CUSTOM && converted.soundType == SoundType.CUSTOM
                    // Peers may use a local fallback for an expired alarm or a sound they lack.
                    // A reply carrying the same revision must preserve the local reminder's content.
                    val updated = if (sameRevision) existing.copy(
                        syncedRevision = converted.syncedRevision,
                        soundType = if (recoveredAudio) converted.soundType else existing.soundType,
                        soundUri = if (recoveredAudio) converted.soundUri else existing.soundUri,
                        audioSha256 = if (recoveredAudio) converted.audioSha256 else existing.audioSha256,
                        audioName = if (recoveredAudio) converted.audioName else existing.audioName,
                    ) else converted.copy(
                        id = existing.id,
                        enabled = shouldEnable,
                        createdAt = if (wire.createdAt > 0) converted.createdAt else existing.createdAt,
                        updatedAt = if (wire.updatedAt > 0) converted.updatedAt else existing.updatedAt,
                    )
                    if (updated == existing) continue
                    if (updated.copy(syncedRevision = existing.syncedRevision) == existing) {
                        dao.update(updated)
                        continue
                    }
                    toCancel += existing
                    dao.update(updated)
                    if (updated.enabled) toSchedule += updated
                } else {
                    val inserted = converted.copy(
                        id = 0L,
                        enabled = shouldEnable,
                        revision = incomingRevision,
                        syncedRevision = incomingRevision,
                    )
                    val id = dao.insert(inserted)
                    if (inserted.enabled) toSchedule += inserted.copy(id = id)
                }
                appliedCount++
            }

            for (tombstone in incomingTombstones) {
                val previous = dao.getTombstone(tombstone.uuid)
                val existing = dao.getByUuid(tombstone.uuid)
                val revision = maxOf(1L, tombstone.revision)
                if (existing != null && existing.revision > revision) continue
                if (previous != null && (previous.revision > revision ||
                        (previous.revision == revision && previous.updatedAt >= tombstone.updatedAt))
                ) continue
                if (existing != null) {
                    toCancel += existing
                    dao.deleteByUuid(tombstone.uuid)
                    deletedCount++
                }
                dao.upsertTombstone(
                    ReminderTombstone(
                        uuid = tombstone.uuid,
                        title = tombstone.title,
                        revision = revision,
                        updatedAt = tombstone.updatedAt,
                        deletedAt = tombstone.deletedAt,
                        syncedRevision = revision,
                    )
                )
            }
        }

        toCancel.forEach(scheduler::cancel)
        toSchedule.forEach(scheduler::schedule)
        SyncApplyResult(appliedCount = appliedCount, deletedCount = deletedCount)
    }

    internal suspend fun prepareAudioForReminders(
        reminders: List<Reminder>,
        skipSha256: Set<String> = emptySet()
    ): Pair<List<WireReminder>, List<CachedAudio>> = withContext(Dispatchers.IO) {
        val audioBySha = linkedMapOf<String, CachedAudio>()
        val wireReminders = reminders.map { reminder ->
            if (reminder.soundType == SoundType.CUSTOM && reminder.soundUri.isNotBlank()) {
                val cached = AudioStorage.ensureLocalAudio(
                    context = context,
                    soundUri = reminder.soundUri,
                    existingSha256 = reminder.audioSha256,
                    existingName = reminder.audioName
                )
                if (cached != null) {
                    if (cached.sha256 !in skipSha256) {
                        audioBySha[cached.sha256] = cached
                    }
                    TransferCodec.toWireReminder(
                        reminder.copy(
                            audioSha256 = cached.sha256,
                            audioName = cached.fileName
                        )
                    )
                } else {
                    TransferCodec.toWireReminder(
                        reminder.copy(soundType = SoundType.APP, soundUri = "", audioSha256 = "", audioName = "")
                    )
                }
            } else {
                TransferCodec.toWireReminder(reminder)
            }
        }
        wireReminders to audioBySha.values.toList()
    }
}
