package com.gooseassist.roleintel

import com.gooseassist.data.llm.VlmScene

/** Network vision is a candidate source, never silently promoted to a confirmed skill result. */
object RoleSceneBridge {
    fun read(role: String, scene: VlmScene): List<RoleIntel> = buildList {
        fun addSafely(make: () -> RoleIntel) { runCatching(make).getOrNull()?.let { add(it) } }
        if (role == "detective") scene.detectiveChecks.forEach { c ->
            val n = c.target.removeSuffix("号").toIntOrNull()?.takeIf { it in 1..15 } ?: return@forEach
            addSafely { RoleIntel(role, IntelKind.CHECK, if (c.result.name == "RED") "红刀" else "白刀", n, origin = IntelOrigin.VISION_MODEL) }
        }
        if (role == "medium") scene.mediumReading?.let { c ->
            addSafely { RoleIntel(role, IntelKind.COUNT, "视觉候选：存活 ${c.alive} / 阵亡 ${c.dead}", dead = c.dead, alive = c.alive, origin = IntelOrigin.VISION_MODEL) }
        }
        if (role == "mortician") scene.bodyChecks.forEach { c ->
            addSafely { RoleIntel(role, IntelKind.BODY_CHECK, c.role, area = c.area, origin = IntelOrigin.VISION_MODEL) }
        }
        if (role in setOf("detector", "awaken_detector") && (scene.probeDots.isNotEmpty() || scene.probePoints.isNotEmpty()))
            addSafely { RoleIntel(role, IntelKind.SCAN, "视觉模型扫描候选；请核对原图", counts = scene.probeDots, origin = IntelOrigin.VISION_MODEL,
                dots = scene.probePoints.map { it.x / 1000f to it.y / 1000f }) }
        if (role == "engineer") scene.sabotages.forEach { a ->
            addSafely { RoleIntel(role, IntelKind.SABOTAGE, "破坏提示范围候选，非玩家精确位置", area = a, origin = IntelOrigin.VISION_MODEL) }
        }
        if (role == "tracker") scene.tracks.forEach { c ->
            addSafely { RoleIntel(role, IntelKind.TRACK, "目标方位/区域候选，非完整路线", c.target.removeSuffix("号").toIntOrNull()?.takeIf { it in 1..15 }, c.area, origin = IntelOrigin.VISION_MODEL) }
        }
        if (role == "birdwatcher") scene.wallSights.forEach { c ->
            addSafely { RoleIntel(role, IntelKind.MODE, "特殊视野目击候选", c.target.removeSuffix("号").toIntOrNull()?.takeIf { it in 1..15 }, c.area, origin = IntelOrigin.VISION_MODEL) }
        }
    }
}
