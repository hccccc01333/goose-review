package com.gooseassist.assist

import com.gooseassist.roleintel.IntelKind
import com.gooseassist.roleintel.RoleIntel

/** Presentation only: original events and player statements remain unchanged. */
object PlayerFacingText {
    fun event(event: RoundEvent): String {
        EncounterNote.parse(event.note)?.let { return "遇到 ${it.players.joinToString("、")} · ${it.area}" }
        CombatNote.parse(event.note)?.let { return "${it.kind} · ${it.subject} · ${it.area}" }
        RoleIntel.read(event.note)?.let { return skill(it) }
        return SpatialEvidence.text(event.note)
    }
    fun skill(i: RoleIntel): String {
            if(i.origin in setOf(com.gooseassist.roleintel.IntelOrigin.MANUAL,com.gooseassist.roleintel.IntelOrigin.VOICE))
                return listOfNotNull(i.target?.let {"${it}号"},i.result,i.area).joinToString(" · ")
            if(i.origin==com.gooseassist.roleintel.IntelOrigin.VISION_MODEL)
                return "待核对 · "+listOfNotNull(i.target?.let {"${it}号"},i.result).joinToString(" · ")
            val number = i.target?.let { "${it}号" }.orEmpty()
            return when {
                i.roleId == "tracker" && i.effect?.key == "mark" -> "开始跟踪 $number"
                i.trackerGap != null -> "$number · 暂时看不到跟踪箭头"
                i.bearing != null -> "$number · 跟踪方向已记录"
                i.roleId == "medium" && i.dead != null -> "通灵结果 · ${i.dead}人已死亡"
                i.localScan != null -> "探测画面已保存"
                i.engineer?.range != null -> "工程师红圈已保存"
                i.kind == IntelKind.BODY_CHECK -> "${number.ifBlank {"号码未知"}} · ${i.result.substringBefore('；')}"
                i.kind == IntelKind.CHECK -> "已查验 $number"
                i.effect != null -> "${i.effect.label} $number"
                else -> i.result.substringBefore('；')
            }
    }
    fun source(origin: com.gooseassist.roleintel.IntelOrigin) = when(origin) {
        com.gooseassist.roleintel.IntelOrigin.SCREEN -> "自动记录"
        com.gooseassist.roleintel.IntelOrigin.MANUAL -> "手动补记"
        com.gooseassist.roleintel.IntelOrigin.VOICE -> "玩家发言"
        com.gooseassist.roleintel.IntelOrigin.VISION_MODEL -> "图片识别，需核对"
        com.gooseassist.roleintel.IntelOrigin.DERIVED -> "根据记录推测"
    }
}
