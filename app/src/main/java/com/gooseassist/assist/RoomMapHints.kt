package com.gooseassist.assist

/** OCR room label → map candidates. Unique names short-circuit SIFT; shared names only shortlist. */
object RoomMapHints {
    private fun normalize(text: String) = text.trim()
        .replace(Regex("[\\s·|:：()（）\\[\\]【】,，.。]+"), "")
        .trim()

    fun candidates(roomText: String): Set<String> {
        val text = normalize(roomText)
        if (text.length < 2) return emptySet()
        return GameMaps.all.mapNotNull { map ->
            val names = if (map.id == GameMaps.SHIP) ShipRooms.names else MapRooms.verifiedNames(map.id)
            val hit = names.any { raw ->
                val name = normalize(raw)
                name.length >= 2 && (name == text || text.contains(name) || name.contains(text))
            }
            map.id.takeIf { hit }
        }.toSet()
    }

    fun preferred(roomText: String): String? = candidates(roomText).singleOrNull()
}
