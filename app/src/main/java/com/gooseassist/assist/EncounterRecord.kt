package com.gooseassist.assist

import com.gooseassist.detect.PlayerPlate

data class EncounterPlayer(
    val number: String? = null,
    val color: String? = null,
    val name: String? = null,
) {
    private val normalizedNumber: String? get() = number?.trim()?.removeSuffix("号")

    val id: String = when {
        normalizedNumber != null -> "number:$normalizedNumber"
        name != null -> "name:$name"
        else -> "color:${color.orEmpty()}"
    }

    val label: String = listOfNotNull(
        normalizedNumber?.let { "${it}号" },
        color?.takeIf { it.isNotBlank() },
        name?.takeIf { it.isNotBlank() },
    ).joinToString("·")
}

enum class EncounterEventKind(val label: String, val prefix: String) {
    MET("相遇", "【相遇】"),
    ARRIVED("中途来了", "【中途来了】"),
    LEFT("走了", "【走了】"),
}

data class EncounterNote(
    val kind: EncounterEventKind,
    val players: List<String>,
    val area: String,
) {
    companion object {
        fun format(kind: EncounterEventKind, players: Collection<String>, area: String?): String =
            "${kind.prefix}${players.sorted().joinToString("、")} · ${area?.ifBlank { "未知区域" } ?: "未知区域"}"

        fun parse(note: String): EncounterNote? {
            val kind = EncounterEventKind.entries.firstOrNull { note.startsWith(it.prefix) } ?: return null
            val body = SpatialEvidence.text(note).removePrefix(kind.prefix).trim()
            val parts = body.split(" · ", limit = 2)
            val players = parts.firstOrNull().orEmpty()
                .split('、')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            val area = parts.getOrNull(1)?.trim()?.ifBlank { "未知区域" } ?: "未知区域"
            return EncounterNote(kind, players, area)
        }
    }
}

object EncounterPlayerResolver {

    /** 当前帧优先用空间配对成功的名牌；未配对编号/名字再单独保留，避免同一人重复。 */
    fun resolve(
        numbers: List<String>,
        names: List<String>,
        plates: List<PlayerPlate>,
    ): Set<String> = resolveDetailed(numbers, names, plates).mapTo(mutableSetOf()) { it.label }

    fun resolveDetailed(
        numbers: List<String>,
        names: List<String>,
        plates: List<PlayerPlate>,
        numberColors: Map<Int, String> = emptyMap(),
    ): Set<EncounterPlayer> {
        val candidates = mutableListOf<EncounterPlayer>()
        val validPlates = plates.filter { it.number.isNotBlank() }
        val plateByNumber = validPlates.associateBy { it.number.trim().removeSuffix("号") }
        val matchedNames = validPlates.mapTo(mutableSetOf()) { it.name.trim() }

        validPlates.forEach { plate ->
            val number = plate.number.trim().removeSuffix("号").toIntOrNull()
            val color = plate.color?.takeIf { it.isNotBlank() } ?: number?.let { numberColors[it] }
            candidates += EncounterPlayer(
                number = number?.let { "${it}号" },
                color = color,
                name = plate.name.trim().takeIf { it.isNotEmpty() },
            )
        }
        val unpairedNumbers = numbers.map { it.trim().removeSuffix("号") }
            .filter { it.isNotEmpty() && it !in plateByNumber }
        val unpairedNames = names.map { it.trim() }
            .filter { it.isNotEmpty() && it !in matchedNames }
        if (unpairedNumbers.size == 1 && unpairedNames.size == 1) {
            val number = unpairedNumbers.first().toIntOrNull()
            candidates += EncounterPlayer(
                number = number?.let { "${it}号" } ?: unpairedNumbers.first(),
                color = number?.let { numberColors[it] },
                name = unpairedNames.first(),
            )
        } else {
            unpairedNumbers.forEach { raw ->
                val number = raw.toIntOrNull()
                candidates += EncounterPlayer(
                    number = number?.let { "${it}号" } ?: raw,
                    color = number?.let { numberColors[it] },
                )
            }
            unpairedNames.forEach { candidates += EncounterPlayer(name = it) }
        }

        val byId = linkedMapOf<String, EncounterPlayer>()
        candidates.forEach { candidate ->
            val previous = byId[candidate.id]
            if (previous == null || candidate.fields() > previous.fields()) byId[candidate.id] = candidate
        }
        return byId.values.toSet()
    }

    private fun EncounterPlayer.fields(): Int = listOfNotNull(number, color, name).size
}
