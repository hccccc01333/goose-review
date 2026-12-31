package com.gooseassist.detect

import com.gooseassist.capture.OcrLine
import kotlin.math.abs

enum class CooldownChannel { KILL, SABOTAGE, MEETING, ABILITY }
data class VisibleCooldown(val slot: Int, val label: String, val endsAt: Long, val observedAt: Long, val samples: Int,
    val seconds: Int = 0, val cycle: Int = 1, val channel: CooldownChannel = CooldownChannel.ABILITY, val descending: Boolean = false,
    val remainingMs: Long=seconds*1000L)

/** Bind countdown digits to the nearest skill button in a cropped action bar. No role-specific invented CDs. */
class VisibleCooldownTracker {
    private val skillLabels = setOf("击倒", "扫描", "感染", "吞噬", "隐身", "查验", "验尸", "跟踪", "破坏", "变形",
        "出窍", "复仇", "开枪", "狙击", "爆炸", "炸弹", "放置", "传送", "钻洞", "伪装", "窥视", "观鸟",
        "通灵", "祈祷", "腐化", "净化", "孵化", "冲刺", "附身", "吃尸体", "吃掉", "吞食", "拉铃", "技能",
        "深度扫描", "深度探测", "调查", "观察", "瞄准", "刺杀", "搬运", "沉默", "标记", "八卦", "隐藏", "出梦", "入梦", "种葫芦")
    private val values = mutableMapOf<Int, VisibleCooldown>()
    private val notified = mutableSetOf<Int>()
    private val slots = mutableMapOf<String, Int>()
    private data class Increase(val remainingMs: Long, val at: Long)
    private val pendingIncrease = mutableMapOf<Int, Increase>()
    private var lastInputAt = Long.MIN_VALUE
    private var present = emptySet<String>()
    @Synchronized fun update(lines: List<OcrLine>, width: Int, now: Long): List<VisibleCooldown> {
        if (width <= 0 || now <= lastInputAt) return snapshot()
        lastInputAt = now
        val unique = lines.distinct()
        // Duplicate labels cannot bind one number safely; multiple vertically stacked skills can share x.
        val labels = unique.filter { it.text.trim() in skillLabels }
            .groupBy { it.text.trim() }.values.filter { it.size == 1 }.map { it.single() }
        present = labels.map { it.text.trim() }.toSet()
        val unreadable = mutableSetOf<String>()
        val matches = unique.mapNotNull { digit ->
            val raw = digit.text.trim().removeSuffix("秒")
            if (raw.none { it.isDigit() } && !raw.matches(Regex("[Iil|Oo〇]+"))) return@mapNotNull null
            val reading = CooldownReading.parse(raw)
            val cx = (digit.left + digit.right) / 2f
            val h = (digit.bottom - digit.top).coerceAtLeast(1)
            val label = labels.filter { abs((it.left + it.right) / 2f - cx) < maxOf(h * 3, width / 9).toFloat() &&
                it.top - digit.bottom in -h..h * 4 }
                .minByOrNull { abs((it.left + it.right) / 2f - cx) + abs(it.top - digit.bottom) } ?: return@mapNotNull null
            if (reading == null) { unreadable += label.text.trim(); return@mapNotNull null }
            label.text.trim() to reading.remainingMs
        }.groupBy({ it.first }, { it.second })
        present = present - unreadable
        matches.filterValues { it.size != 1 }.keys.forEach { present = present - it }
        values.entries.forEach { if (it.value.label !in present) {
            it.setValue(it.value.copy(samples = 0)); pendingIncrease.remove(it.key)
        } }
        matches.filter { it.value.size == 1 && it.key !in unreadable }.forEach { (label, readings) ->
            val remainingMs = readings.single()
            val seconds = CooldownReading(remainingMs).ceilingSeconds
            val slot = slots.getOrPut(label) { slots.size }
            val previous = values[slot]
            val deadline = now + remainingMs
            val tolerance=if(remainingMs%1000!=0L && previous?.remainingMs?.rem(1000)!=0L)200 else 1200
            if (previous != null && remainingMs > previous.remainingMs) {
                val pending = pendingIncrease[slot]
                if (pending != null && now - pending.at in 1..1500 && remainingMs <= pending.remainingMs &&
                    abs(pending.at + pending.remainingMs - deadline) <= tolerance) {
                    values[slot] = VisibleCooldown(slot, label, minOf(deadline, pending.at + pending.remainingMs), now, 2,
                        seconds, previous.cycle + 1, channel(label), remainingMs < pending.remainingMs,remainingMs)
                    pendingIncrease.remove(slot); notified.remove(slot)
                } else {
                    pendingIncrease[slot] = Increase(remainingMs, now)
                    values[slot] = previous.copy(samples = 0)
                }
                return@forEach
            }
            pendingIncrease.remove(slot)
            // A gap or rounding disagreement is not evidence of another use. Only an observed
            // increase starts another cycle; role/round boundaries are reset by the owner.
            val sameCycle = previous != null && remainingMs <= previous.remainingMs
            val consistentTime = sameCycle && abs(previous!!.endsAt - deadline) <= tolerance
            val consecutive = consistentTime && previous!!.samples > 0 && now - previous.observedAt <= 1500
            // Keep a stable deadline across integer rounding jitter. A zero reading still needs two frames.
            // The first fractional read refines an earlier whole-second estimate. Never let
            // an older, earlier integer deadline announce ready while the screen still shows 0.x.
            val finerRead=remainingMs%1000!=0L && previous?.remainingMs?.rem(1000)==0L
            val end = if (finerRead)deadline else if (consistentTime && remainingMs > 0) minOf(previous!!.endsAt, deadline) else deadline
            values[slot] = VisibleCooldown(slot, label, end, now, if (consecutive) previous!!.samples + 1 else 1,
                seconds, if (previous == null) 1 else if (sameCycle) previous.cycle else previous.cycle + 1, channel(label),
                consistentTime && (previous!!.descending || remainingMs < previous.remainingMs),remainingMs)
            if (!sameCycle) notified.remove(slot)
        }
        return snapshot()
    }
    @Synchronized fun snapshot(): List<VisibleCooldown> = values.values.sortedBy { it.slot }
    @Synchronized fun fresh(cd: VisibleCooldown, now: Long): Boolean = cd.label in present &&
        now >= lastInputAt && now - lastInputAt <= 1500 && now >= cd.observedAt && now - cd.observedAt <= 1500 && cd.samples >= 2
    @Synchronized fun wasNotified(cd: VisibleCooldown): Boolean = cd.slot in notified
    @Synchronized fun ready(now: Long): List<String> = values.values.filter {
        fresh(it, now) && (it.remainingMs == 0L || it.descending && it.remainingMs <= 2000) && now >= it.endsAt && notified.add(it.slot)
    }.map { it.label }
    @Synchronized fun reset() { values.clear(); notified.clear(); slots.clear(); pendingIncrease.clear(); present = emptySet(); lastInputAt = Long.MIN_VALUE }
    companion object {
        fun channel(label: String) = when (label) {
            "击倒", "开枪", "狙击" -> CooldownChannel.KILL
            "破坏" -> CooldownChannel.SABOTAGE
            "拉铃" -> CooldownChannel.MEETING
            else -> CooldownChannel.ABILITY
        }
    }
}
