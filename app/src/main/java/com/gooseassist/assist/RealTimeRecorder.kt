package com.gooseassist.assist

import com.gooseassist.util.TimeFmt

data class EncounterEntry(val atMs: Long, val area: String, val players: Set<String>)

/** Seeing somebody proves an encounter, not who moved towards whom. */
class RealTimeRecorder {
    private val entries = mutableListOf<EncounterEntry>()
    private val active = mutableMapOf<String, EncounterPlayer>()
    private val lastSeen = mutableMapOf<String, Long>()
    private val lastLogged = mutableMapOf<String, Long>()
    private var area: String? = null
    private var candidateArea: String? = null
    private var areaFrames = 0
    val emittedTimes = mutableMapOf<String, Long>()

    @Synchronized fun observe(atMs: Long, area: String?, players: Set<EncounterPlayer>,verifiedArea: Boolean=false): List<String> {
        emittedTimes.clear()
        val nextArea = area?.takeIf { it.isNotBlank() && it != "未知区域" } ?: this.area ?: "未知区域"
        if (this.area == null) this.area = nextArea
        if (nextArea != this.area) {
            if (candidateArea == nextArea) areaFrames++ else { candidateArea = nextArea; areaFrames = 1 }
            if (!verifiedArea && areaFrames < 2) return emptyList() // Legacy OCR requires stability; map evidence is source-timed.
            this.area = nextArea
            // A room label change does not mean the person left the conversation.
        }
        candidateArea = null; areaFrames = 0
        val room = this.area ?: "未知区域"
        val result = mutableListOf<String>()
        players.forEach { raw ->
            // Missing color/name must not turn a known number into a new person.
            // Equal nicknames do not establish equal players. Only enrich a unique name-only observation.
            val previous = active[raw.id] ?: if(!raw.number.isNullOrBlank() && raw.name!=null &&
                players.count {it.name==raw.name}==1) {
                active.values.filter {it.name==raw.name}.singleOrNull()?.takeIf {it.number.isNullOrBlank()}
            } else null
            if (previous != null && previous.id != raw.id) {
                active.remove(previous.id); lastSeen.remove(previous.id)
                lastLogged[raw.id] = lastLogged.remove(previous.id) ?: atMs
            }
            val player = raw.copy(color = raw.color ?: previous?.color, name = raw.name ?: previous?.name)
            val isNew = previous == null && atMs - (lastLogged[player.id] ?: Long.MIN_VALUE / 2) > 3000
            active[player.id] = player; lastSeen[player.id] = maxOf(atMs,lastSeen[player.id] ?: atMs)
            if (isNew) {
                val note = EncounterNote.format(EncounterEventKind.MET, setOf(player.label), room)
                result += note; emittedTimes[note] = atMs; lastLogged[player.id] = atMs
                entries += EncounterEntry(atMs, room, setOf(player.label))
            }
        }
        active.keys.toList().forEach { id ->
            if (atMs - (lastSeen[id] ?: atMs) >= 8000) {
                // Disappearance does not establish another player's movement direction.
                active.remove(id); lastSeen.remove(id)
            }
        }
        return result
    }
    @Synchronized fun digest(): String = entries.joinToString("\n") {
        "${TimeFmt.wallClock(it.atMs)} ${it.area}：${it.players.sorted().joinToString("、") }"
    }.ifBlank { "本回合没有记录到任何相遇" }
    @Synchronized fun entryCount(): Int = entries.size
    @Synchronized fun reset() {
        entries.clear(); active.clear(); lastSeen.clear(); lastLogged.clear(); emittedTimes.clear()
        area = null; candidateArea = null; areaFrames = 0
    }
}
