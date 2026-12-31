package com.gooseassist.data.repo

import com.gooseassist.assist.EventType
import com.gooseassist.assist.RoundEvent
import com.gooseassist.data.db.EventEntity

/** A Flow may still expose the previous game's rows while its new query starts. Never relabel them. */
fun projectGameHistory(gameId: Long, stored: List<EventEntity>, live: List<RoundEvent> = emptyList()): List<RoundEvent> {
    val saved = stored.filter { it.gameId == gameId }.mapNotNull { row ->
        EventType.entries.firstOrNull { it.name == row.type }?.let { type ->
            RoundEvent(row.id, type, row.roundIndex, row.offsetMs, row.wallClock, row.note, row.sourceEventId)
        }
    }
    if (live.isEmpty()) return saved
    val sourceIds = saved.mapNotNullTo(mutableSetOf()) { it.sourceEventId }
    val legacy = saved.filter { it.sourceEventId == null }.mapTo(mutableSetOf(), ::legacyKey)
    val occupiedIds = saved.mapTo(mutableSetOf()) { it.id }
    var nextTemporaryId = -1L
    return buildList {
        // In particular, keep distinct v1 database rows even when every evidence field is identical.
        addAll(saved)
        live.forEach { event ->
            val source = event.sourceEventId
            val unseen = if (source != null) sourceIds.add(source) else legacy.add(legacyKey(event))
            if (unseen) {
                // This is a UI projection only. Room IDs and temporary runtime counters share no namespace.
                var id = if (event.id > 0) -event.id else event.id.takeIf { it < 0 } ?: -1L
                while (!occupiedIds.add(id)) id = nextTemporaryId--
                add(event.copy(id = id))
            }
        }
    }
}

private fun legacyKey(event: RoundEvent): List<Any> =
    listOf(event.type, event.roundIndex, event.offsetMs, event.wallClock, event.note)
