package com.gooseassist.detect

import com.gooseassist.capture.OcrLine

/** Read the local HUD's framed profession label, not a role name elsewhere on screen.
 * Role assignment cards keep their separate ROLE-scene path in the service.
 */
object OwnRoleReader {
    fun read(lines: List<OcrLine>,width: Int,height: Int,roles: List<Pair<String,String>>,
        scene: String,sceneConfidence: Float,phase: Phase,mapObscured: Boolean,modalBlocked: Boolean,sourceAllowed: Boolean): RoleDetection? {
        if(width<=0 || height<=0 || width.toDouble()/height !in 1.2..2.5 || scene!="GAME" ||
            !sceneConfidence.isFinite() || sceneConfidence<.6f || phase!=Phase.ROUND || mapObscured || modalBlocked || !sourceAllowed)return null
        val valid=lines.filter {it.left>=0 && it.top>=0 && it.right>it.left && it.bottom>it.top && it.right<=width && it.bottom<=height}
        // Training selection and role manuals can contain exact names and duties. Their UI is not the in-round HUD.
        val excluded=listOf("角色详情","角色介绍","角色辅助","技能机制","技能情报","历史对局","开始训练","应用角色","已选择作为","图鉴","复盘")
        if(valid.any {line->line.top<height*.5f && excluded.any {it in line.text}})return null
        val duty=valid.filter {line->
            val x=(line.left+line.right)/2f/width;val y=(line.top+line.bottom)/2f/height
            x in .04f.. .28f && y in .06f.. .17f &&
                line.text.replace(" ","").matches(Regex("^[\\d,，_·|丨]*职[责責贵貴][:：].+"))
        }.singleOrNull()
        val candidates=valid.filter {line->
            val x=(line.left+line.right)/2f/width;val y=(line.top+line.bottom)/2f/height
            // 右侧身份框：不依赖左侧职责行是否被 OCR 到。职责面板为空时，它仍然是身份的唯一可靠来源。
            x in .20f.. .66f && y in .04f.. .22f && line.left>=width*.16f && line.right<=width*.72f &&
                line.bottom-line.top<=height*.085f && !line.text.replace(" ","").matches(dutyRegex)
        }.mapNotNull {line->
            val raw=line.text.trim(' ','_','|','丨','-','—',',','，','·','•')
            // Recorded profession-caption OCR, only inside the verified own HUD slot.
            // Do not apply these substitutions to nicknames, menus or player claims.
            val noIcon=raw.replace(Regex("^[^\\u4e00-\\u9fa5]+"),"").trim()
            val text=when(noIcon) {
                "侦採" -> if ((line.left+line.right)/2f/width in .29f.. .36f &&
                    (line.top+line.bottom)/2f/width in .063f.. .095f) "侦探" else return@mapNotNull null
                "採測员", "採測員", "採测员", "探測员", "探測員" -> "探测员"; else -> noIcon }
            // The real spatial duty is supplied as context; text order in a task list is irrelevant.
            val detected=RoleDetector.detect(listOfNotNull(duty?.text,text),roles) ?: return@mapNotNull null
            // Location inside the HUD role box is itself strong evidence: an exact role name is
            // accepted even when the left duty panel was not OCR'd (normal matches can be empty there).
            val located=detected.copy(
                confidence=if(detected.confidence>=0.90) maxOf(detected.confidence,0.96) else detected.confidence,
                matchedLine=line.text,
                reason=if(duty==null)"行动画面右侧身份框" else detected.reason,
            )
            located.takeIf {it.confidence>=0.95}
        }.distinctBy {it.roleId}
        return candidates.singleOrNull()
    }

    private val dutyRegex=Regex("^[\\d,，_·|丨]*职[责責贵貴][:：].+")
}
