package com.gooseassist.detect

/**
 * 名牌稳定性跟踪：编号连续两帧配对到同一个名字才确认，避免 OCR 抖动乱绑。
 * 颜色经常晚几帧才取到，拿到后补齐并再发一次事件。
 */
class PlayerPlateTracker {

    private data class Pending(val name: String,val count: Int)
    private val pending = mutableMapOf<String, Pending>()
    private val confirmed = mutableMapOf<String, PlayerPlate>()

    /** @return 本帧新增或补齐颜色的名牌 */
    @Synchronized fun update(plates: List<PlayerPlate>): List<PlayerPlate> {
        val seen = mutableSetOf<String>()
        val events = mutableListOf<PlayerPlate>()
        // Duplicate OCR detections within one frame must never count as two confirmations.
        val candidates=plates.filter {it.name.isNotBlank()}.groupBy {it.number}.values.mapNotNull {group ->
            group.takeIf {it.map {p->p.name}.distinct().size==1}?.maxByOrNull {if(it.color!=null)1 else 0}
        }
        for (plate in candidates) {
            seen += plate.number
            val before=pending[plate.number]
            val streak = if(before?.name==plate.name)before.count+1 else 1
            pending[plate.number] = Pending(plate.name,streak)
            val prev = confirmed[plate.number]
            when {
                prev == null && streak >= 2 -> {
                    confirmed[plate.number] = plate
                    events += plate
                }
                prev != null && prev.name!=plate.name && streak>=2 -> {
                    val updated=plate.copy(color=plate.color ?: prev.color)
                    confirmed[plate.number]=updated;events+=updated
                }
                prev != null && prev.name==plate.name && prev.color == null && plate.color != null -> {
                    val updated = prev.copy(color = plate.color)
                    confirmed[plate.number] = updated
                    events += updated
                }
            }
        }
        (pending.keys - seen).forEach { pending.remove(it) }
        return events
    }

    @Synchronized fun confirmed(): Map<String, PlayerPlate> = confirmed.toMap()

    @Synchronized fun reset() {
        pending.clear()
        confirmed.clear()
    }
}
