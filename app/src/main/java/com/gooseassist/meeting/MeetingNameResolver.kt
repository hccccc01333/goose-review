package com.gooseassist.meeting

import java.text.Normalizer

/**
 * Pure seat-name accumulator used only to resolve a name-only exile result to a seat.
 *
 * Matching is exact after NFKC + trim + whitespace removal + lowercase. There is deliberately no
 * fuzzy matching and no use of votes, roles, chat, voice or annotations. Any observed ambiguity
 * (one name at multiple seats, or multiple names for one seat) keeps the result unresolved.
 */
class MeetingNameResolver {
    data class Resolution(val seat: Int, val source: String)

    private val rawBySeat = linkedMapOf<Int, String>()
    private val namesBySeat = mutableMapOf<Int, MutableSet<String>>()
    private val seatsByName = mutableMapOf<String, MutableSet<Int>>()

    private val cardNames = mutableMapOf<Int,String>()

    fun observeCards(verified:Map<Int,String>) {
        cardNames.clear()
        cardNames.putAll(verified)
    }

    fun observe(seatNames: Map<Int, String>) {
        seatNames.toSortedMap().forEach { (seat, rawName) ->
            if (seat !in 1..15) return@forEach
            if(rawName.trim() in com.gooseassist.data.GameAreas.ALL && rawName!=cardNames[seat])return@forEach
            val normalized = normalizeSeatName(rawName) ?: return@forEach
            if (seat !in rawBySeat) rawBySeat[seat] = rawName.trim()
            namesBySeat.getOrPut(seat) { linkedSetOf() }.add(normalized)
            seatsByName.getOrPut(normalized) { linkedSetOf() }.add(seat)
        }
    }

    /**
     * Resolve only when the accumulated observations are unambiguous. The current frame is used
     * to label the evidence source, not to override an already observed conflict.
     */
    fun resolve(rawName: String, currentSeatNames: Map<Int, String> = emptyMap()): Resolution? {
        val normalized = normalizeSeatName(rawName) ?: return null
        // Accept a prefixed spelling only with an independent exact, repeated card read.
        val verified=cardNames.filterValues { normalizeSeatName(it)==normalized }
        if(verified.isNotEmpty()) {
            val seat=verified.keys.singleOrNull() ?: return null
            val prefixes=MeetingCardNames.badgeArtifacts+listOf("0","o","0$seat","(0$seat",seat.toString(),listOf("","一","二","三","四","五","六","七","八","九","十","十一","十二","十三","十四","十五")[seat])
            if(seatsByName[normalized].orEmpty().any { it!=seat } ||
                currentSeatNames.any { (other,value)-> other!=seat && normalizeSeatName(value)==normalized })return null
            if(namesBySeat[seat].orEmpty().all { n -> n==normalized || prefixes.any { n==it+normalized } }) {
                rawBySeat[seat]=verified.getValue(seat)
                return Resolution(seat,"repeated_seat_card")
            }
        }
        val seats = seatsByName[normalized].orEmpty()
        if (seats.size != 1) return null
        val seat = seats.single()
        if (namesBySeat[seat]?.size != 1) return null
        val currentSeats = currentSeatNames.entries
            .filter { (otherSeat, name) ->
                otherSeat in 1..15 && normalizeSeatName(name) == normalized
            }
            .map { it.key }
            .toSet()
        if (currentSeats.size > 1) return null
        val source = if (currentSeats.singleOrNull() == seat) "current_seat_names" else "observed_seat_names"
        return Resolution(seat, source)
    }

    /** First raw name observed per seat, for audit in the persisted record. */
    fun currentNames(): Map<Int, String> = rawBySeat.toSortedMap()

    fun reset() {
        cardNames.clear()
        rawBySeat.clear()
        namesBySeat.clear()
        seatsByName.clear()
    }
}

internal fun normalizeSeatName(raw: String): String? =
    Normalizer.normalize(raw, Normalizer.Form.NFKC)
        .trim()
        .replace(Regex("\\s+"), "")
        .lowercase()
        .takeIf { it.isNotEmpty() }
