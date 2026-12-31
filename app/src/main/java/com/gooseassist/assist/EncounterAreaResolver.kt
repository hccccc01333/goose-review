package com.gooseassist.assist

import com.gooseassist.perception.ScreenGround

/**
 * 相遇区域判定：
 * 1. 目标地图投影可用 → 用投影区域；
 * 2. 投影不可用但观察者所在区域已知 → 观察者区域（同屏相遇，标为推断）；
 * 3. 连观察者区域也不知道 → 目标位置待确认。
 * 不做全屏猜测，也不把本人位置直接当成目标位置。
 */
object EncounterAreaResolver {
    fun resolve(
        targetPoint: MapEvidencePoint?,
        targetGround: ScreenGround?,
        observerArea: String?,
    ): String {
        val projected = targetPoint?.area?.takeIf { it != "区域未确认" }
        if (projected != null) return projected
        val area = observerArea?.trim()?.takeIf {
            it.isNotEmpty() && it != "未知区域" && it != "位置未确认"
        }
        return if (area != null) "$area（同区域，推断）" else "目标位置待确认"
    }
}
