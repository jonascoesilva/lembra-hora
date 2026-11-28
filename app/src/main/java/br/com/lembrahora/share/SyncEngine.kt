package br.com.lembrahora.share

import br.com.lembrahora.data.Reminder
import br.com.lembrahora.data.ReminderTombstone

internal data class SyncSideSummary(
    val title: String,
    val timeMillis: Long,
    val enabled: Boolean,
    val updatedAt: Long,
    val revision: Long,
    val deleted: Boolean
)

internal data class SyncConflict(
    val uuid: String,
    val initiator: SyncSideSummary,
    val responder: SyncSideSummary,
    val defaultChoice: ConflictChoice = ConflictChoice.KEEP_LATEST
)

internal data class SyncPlan(
    val sendFromInitiatorToResponder: List<String>,
    val sendFromResponderToInitiator: List<String>,
    val tombstonesFromInitiatorToResponder: List<String>,
    val tombstonesFromResponderToInitiator: List<String>,
    val alignedRevisions: Map<String, Long>,
    val conflicts: List<SyncConflict>
) {
    val totalChangesCount: Int
        get() = sendFromInitiatorToResponder.size +
            sendFromResponderToInitiator.size +
            tombstonesFromInitiatorToResponder.size +
            tombstonesFromResponderToInitiator.size +
            conflicts.size
}

internal data class ResolvedSyncPlan(
    val sendFromInitiatorToResponder: List<String>,
    val sendFromResponderToInitiator: List<String>,
    val tombstonesFromInitiatorToResponder: List<String>,
    val tombstonesFromResponderToInitiator: List<String>,
    val alignedRevisions: Map<String, Long>,
    val resolvedConflictCount: Int
)

internal object SyncEngine {
    fun buildSyncHello(
        sessionId: String,
        deviceName: String,
        reminders: List<Reminder>,
        tombstones: List<ReminderTombstone>,
        knownAudioSha256: List<String>
    ): WireMessage.SyncHello = WireMessage.SyncHello(
        sessionId = sessionId,
        deviceName = deviceName.take(80).ifBlank { "Android" },
        items = reminders.map(TransferCodec::toWireSyncItem),
        tombstones = tombstones.map(TransferCodec::toWireTombstone),
        knownAudioSha256 = knownAudioSha256
    )

    fun computePlan(
        initiator: WireMessage.SyncHello,
        responder: WireMessage.SyncHello
    ): SyncPlan {
        val iItems = initiator.items.associateBy { it.uuid }
        val rItems = responder.items.associateBy { it.uuid }
        val iTombs = initiator.tombstones.associateBy { it.uuid }
        val rTombs = responder.tombstones.associateBy { it.uuid }
        val allUuids = (iItems.keys + rItems.keys + iTombs.keys + rTombs.keys).sorted()

        val sendItoR = mutableListOf<String>()
        val sendRtoI = mutableListOf<String>()
        val tombItoR = mutableListOf<String>()
        val tombRtoI = mutableListOf<String>()
        val aligned = mutableMapOf<String, Long>()
        val conflicts = mutableListOf<SyncConflict>()

        for (uuid in allUuids) {
            val iItem = iItems[uuid]
            val rItem = rItems[uuid]
            val iTomb = iTombs[uuid]
            val rTomb = rTombs[uuid]

            when {
                iItem != null && rItem != null -> {
                    val maxRev = maxOf(iItem.revision, rItem.revision)
                    if (iItem.contentHash == rItem.contentHash) {
                        aligned[uuid] = maxRev
                    } else {
                        val iDirty = iItem.revision > iItem.syncedRevision
                        val rDirty = rItem.revision > rItem.syncedRevision
                        val bothSyncedBefore = iItem.syncedRevision > 0L && rItem.syncedRevision > 0L
                        val concurrentIndependent =
                            (bothSyncedBefore && iDirty && rDirty) ||
                                (!bothSyncedBefore && iItem.revision == rItem.revision)
                        if (concurrentIndependent) {
                            conflicts += SyncConflict(
                                uuid = uuid,
                                initiator = iItem.toSummary(),
                                responder = rItem.toSummary()
                            )
                        } else if (iItem.revision > rItem.revision ||
                            (iItem.revision == rItem.revision && iItem.updatedAt >= rItem.updatedAt)
                        ) {
                            sendItoR += uuid
                            aligned[uuid] = maxRev
                        } else {
                            sendRtoI += uuid
                            aligned[uuid] = maxRev
                        }
                    }
                }
                iItem != null && rTomb != null -> {
                    val iEditedAfterSync = iItem.syncedRevision > 0L && iItem.revision > iItem.syncedRevision
                    val rDeletedAfterSync = iItem.syncedRevision > 0L && rTomb.revision > iItem.syncedRevision
                    if (iEditedAfterSync && rDeletedAfterSync) {
                        conflicts += SyncConflict(
                            uuid = uuid,
                            initiator = iItem.toSummary(),
                            responder = rTomb.toSummary()
                        )
                    } else if (rTomb.revision > iItem.revision ||
                        (rTomb.revision == iItem.revision && rTomb.updatedAt >= iItem.updatedAt)
                    ) {
                        tombRtoI += uuid
                    } else {
                        sendItoR += uuid
                        aligned[uuid] = maxOf(iItem.revision, rTomb.revision)
                    }
                }
                rItem != null && iTomb != null -> {
                    val rEditedAfterSync = rItem.syncedRevision > 0L && rItem.revision > rItem.syncedRevision
                    val iDeletedAfterSync = rItem.syncedRevision > 0L && iTomb.revision > rItem.syncedRevision
                    if (rEditedAfterSync && iDeletedAfterSync) {
                        conflicts += SyncConflict(
                            uuid = uuid,
                            initiator = iTomb.toSummary(),
                            responder = rItem.toSummary()
                        )
                    } else if (iTomb.revision > rItem.revision ||
                        (iTomb.revision == rItem.revision && iTomb.updatedAt >= rItem.updatedAt)
                    ) {
                        tombItoR += uuid
                    } else {
                        sendRtoI += uuid
                        aligned[uuid] = maxOf(rItem.revision, iTomb.revision)
                    }
                }
                iItem != null -> {
                    sendItoR += uuid
                    aligned[uuid] = iItem.revision
                }
                rItem != null -> {
                    sendRtoI += uuid
                    aligned[uuid] = rItem.revision
                }
                // Both have tombstones -> already deleted on both sides
            }
        }

        return SyncPlan(
            sendFromInitiatorToResponder = sendItoR,
            sendFromResponderToInitiator = sendRtoI,
            tombstonesFromInitiatorToResponder = tombItoR,
            tombstonesFromResponderToInitiator = tombRtoI,
            alignedRevisions = aligned,
            conflicts = conflicts
        )
    }

    fun resolve(
        plan: SyncPlan,
        choices: Map<String, ConflictChoice>
    ): ResolvedSyncPlan {
        val sendItoR = plan.sendFromInitiatorToResponder.toMutableList()
        val sendRtoI = plan.sendFromResponderToInitiator.toMutableList()
        val tombItoR = plan.tombstonesFromInitiatorToResponder.toMutableList()
        val tombRtoI = plan.tombstonesFromResponderToInitiator.toMutableList()
        val aligned = plan.alignedRevisions.toMutableMap()

        for (conflict in plan.conflicts) {
            val choice = choices[conflict.uuid] ?: conflict.defaultChoice
            val initiatorWins = when (choice) {
                ConflictChoice.KEEP_INITIATOR -> true
                ConflictChoice.KEEP_RESPONDER -> false
                ConflictChoice.KEEP_LATEST -> {
                    conflict.initiator.updatedAt > conflict.responder.updatedAt ||
                        (conflict.initiator.updatedAt == conflict.responder.updatedAt &&
                            conflict.initiator.revision >= conflict.responder.revision)
                }
            }
            val nextRev = maxOf(conflict.initiator.revision, conflict.responder.revision) + 1L
            if (initiatorWins) {
                if (conflict.initiator.deleted) {
                    tombItoR += conflict.uuid
                } else {
                    sendItoR += conflict.uuid
                    aligned[conflict.uuid] = nextRev
                }
            } else {
                if (conflict.responder.deleted) {
                    tombRtoI += conflict.uuid
                } else {
                    sendRtoI += conflict.uuid
                    aligned[conflict.uuid] = nextRev
                }
            }
        }

        return ResolvedSyncPlan(
            sendFromInitiatorToResponder = sendItoR,
            sendFromResponderToInitiator = sendRtoI,
            tombstonesFromInitiatorToResponder = tombItoR,
            tombstonesFromResponderToInitiator = tombRtoI,
            alignedRevisions = aligned,
            resolvedConflictCount = plan.conflicts.size
        )
    }

    private fun WireSyncItem.toSummary() = SyncSideSummary(
        title = title,
        timeMillis = timeMillis,
        enabled = enabled,
        updatedAt = updatedAt,
        revision = revision,
        deleted = false
    )

    private fun WireTombstone.toSummary() = SyncSideSummary(
        title = title.ifBlank { "Lembrete excluído" },
        timeMillis = 0L,
        enabled = false,
        updatedAt = updatedAt,
        revision = revision,
        deleted = true
    )
}
