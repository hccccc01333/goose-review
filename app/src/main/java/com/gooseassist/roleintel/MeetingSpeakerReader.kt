package com.gooseassist.roleintel

/** Only an explicit current-speaker label assigns a seat. Names/nearby badges are not attribution. */
object MeetingSpeakerReader {
    fun read(lines: List<String>): Int? = lines.mapNotNull { line ->
        Regex("(?<![0-9])(1[0-5]|[1-9])号?(?:玩家)?(?:正在)?发言中").find(line.replace(" ", ""))
            ?.groupValues?.get(1)?.toIntOrNull()
    }.distinct().singleOrNull()
}
