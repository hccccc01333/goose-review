package com.gooseassist.assist

import com.gooseassist.capture.OcrLine
import com.gooseassist.detect.OwnRoleReader
import com.gooseassist.detect.Phase
import org.json.JSONObject
import java.io.File

/** Re-read distinct in-round HUD samples only when both recorded streams
 * identify the exact same capture and the game interval is unambiguous. */
internal object OwnRoleArchive {
    fun read(dir:File,start:Long,end:Long,roles:List<Pair<String,String>>):String? {
        val evidence=mutableMapOf<Long,JSONObject>()
        val votes=mutableMapOf<Long,String>()
        val combat=File(dir,"combat.jsonl")
        val frames=File(dir,"frames.jsonl")
        if(!combat.isFile || !frames.isFile)return null
        frames.forEachLine {line->
            if("stateOcr" !in line)return@forEachLine
            val f=runCatching {JSONObject(line)}.getOrNull() ?: return@forEachLine
            val seq=f.optLong("captureSequence",-1)
            if(seq>=0 && f.optLong("wallClock") in start..end &&
                f.optString("phaseBefore")=="ROUND" && f.optString("phaseAfter")=="ROUND" &&
                f.optBoolean("recordingEnabled") && f.optBoolean("stateOcrRefreshed") &&
                f.optLong("stateOcrSourceSequence",-2)==seq && !f.optBoolean("modalBlocked") &&
                !f.optBoolean("mapObscured"))evidence[seq]=f
        }
        if(evidence.size<3)return null
        combat.forEachLine {line->
            if("own_role" !in line)return@forEachLine
            val e=runCatching {JSONObject(line)}.getOrNull() ?: return@forEachLine
            val seq=e.optLong("captureSequence",-1)
            val f=evidence[seq] ?: return@forEachLine
            if(e.optString("kind")!="own_role" || e.optString("phase")!="ROUND" ||
                e.optLong("capturedAt",-1)!=f.optLong("captureElapsedMs",-2))return@forEachLine
            val rows=f.optJSONArray("stateOcr") ?: return@forEachLine
            val lines=(0 until rows.length()).mapNotNull {i->
                val entry=rows.optJSONObject(i) ?: return@mapNotNull null
                val box=entry.optJSONArray("box") ?: return@mapNotNull null
                OcrLine(entry.optString("text"),box.optInt(0),box.optInt(1),box.optInt(2),box.optInt(3))
            }
            val found=OwnRoleReader.read(lines,e.optInt("ocrWidth"),e.optInt("ocrHeight"),roles,
                e.optString("scene"),e.optDouble("sceneConfidence").toFloat(),Phase.ROUND,
                e.optBoolean("mapObscured"),e.optBoolean("modalBlocked"),
                e.optBoolean("sourceAllowed") && e.optBoolean("afterRoundAnchor"))
            if(found!=null && found.confidence>=.95)votes[seq]=found.roleId
        }
        return votes.values.distinct().singleOrNull()?.takeIf {votes.size>=3}
    }
}
