package com.gooseassist.assist

import com.gooseassist.capture.OcrLine
import kotlin.math.abs

/** The victory lineup has no seat badges. Never use horizontal order as a seat number. */
internal object WinnerShowcase {
    fun matches(lines:List<String>):Boolean {
        if(SettlementWinner.banner(lines)==null || SettlementPage.hasRoster(lines))return false
        return lines.any {line->
            val s=line.replace(" ","")
            "点击任意处关闭" in s || "抵达半数" in s || "所有鸭子出局" in s || "所有鹅出局" in s
        }
    }

    fun pairs(boxes:List<OcrLine>,width:Int,roles:Set<String>):Map<String,String> {
        if(width<=0 || !matches(boxes.map {it.text}))return emptyMap()
        val scale=1280f/width
        fun x(b:OcrLine)=(b.left+b.right)*scale/2
        fun y(b:OcrLine)=(b.top+b.bottom)*scale/2
        val found=boxes.mapNotNull {role->
            val raw=role.text.replace(" ","")
            // The emblem immediately before a role can be merged into the OCR word.
            val job=if(raw !in roles && raw.startsWith("令") && (role.right-role.left)*scale>=76f)
                raw.drop(1) else raw
            if(job !in roles || y(role) !in 110f..440f)return@mapNotNull null
            val name=boxes.singleOrNull {n->
                y(n)-y(role) in 19f..52f && abs(x(n)-x(role))<=42 && n.text.trim().length in 1..24 &&
                    n.text.trim() !in roles && "获胜" !in n.text && "关闭" !in n.text
            } ?: return@mapNotNull null
            name.text.trim().replace('丟','丢') to job
        }
        return found.filter {p->found.count {it.first==p.first}==1}.toMap()
    }
}
