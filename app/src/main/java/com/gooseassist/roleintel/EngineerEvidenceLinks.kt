package com.gooseassist.roleintel

import com.gooseassist.assist.*
import com.gooseassist.harness.events.GameEvent
import kotlin.math.abs

/** Joins only separately projected target positions. A same-room label is insufficient. */
object EngineerEvidenceLinks {
    fun findings(events: List<GameEvent>,round: Int,throughMs: Long=Long.MAX_VALUE): List<IntelFinding> {
        val current=events.filter {it.round==round && it.offsetMs<=throughMs}
        val ranges=RoleIntelAnalysis.entries(current).filter {it.intel.roleId=="engineer" && it.intel.kind==IntelKind.SABOTAGE && it.intel.engineer?.range?.mapFit!=null}
        return ranges.flatMap {row->
            val engineer=row.intel.engineer!!;val range=engineer.range!!
            val time=engineer.alertObservedOffsetMs ?: engineer.observedOffsetMs
            current.mapNotNull {event->
                val encounter=EncounterNote.parse(event.note) ?: return@mapNotNull null
                if(encounter.kind==EncounterEventKind.LEFT || encounter.players.size!=1 || abs(event.offsetMs-time)>3000)return@mapNotNull null
                val player=Regex("^(1[0-5]|[1-9])号(?:·|$)").find(encounter.players.single())?.groupValues?.get(1)?.toInt() ?: return@mapNotNull null
                val spatial=SpatialEvidence.read(event.note) ?: return@mapNotNull null
                val point=spatial.project(null,null) ?: return@mapNotNull null
                if(point.mapId!=range.mapFit?.mapId)return@mapNotNull null
                if(range.contains(point.x,point.y)!=true)return@mapNotNull null
                IntelFinding("工程师范围候选与${player}号目击重叠",
                    "${if(engineer.alertObservedOffsetMs==null)"红圈观察" else "紧急提示观察"}前后3秒，该号码的独立投影位置中心落入红圈候选；目标投影误差约${point.errorPixels.toInt()}参考像素${if(point.approximate)"，位置为近似值" else ""}。范围是区域提示，真实破坏时刻未知，不能据此断定发动破坏者。",
                    listOf(row.event.id,event.id),setOf(player))
            }
        }
    }
}
