package com.gooseassist.roleintel

/** Narrow, literal feedback patterns. Synthetic coverage only until a captured toast
 * is reviewed. A button, ability description, countdown or nearby player cannot match. */
internal object TargetFeedback {
    private data class Rule(val role:String,val key:String,val label:String,val message:Regex,
                            val status:EffectStatus=EffectStatus.APPLIED)
    private const val N="(1[0-5]|[1-9])号"
    private val rules=listOf(
        Rule("poisoner","poison","投毒",Regex("你对${N}投毒成功|你已向${N}投毒")),
        Rule("mime","mirror","镜像控制",Regex("你已对${N}使用镜像控制")),
        Rule("mime","mirror","镜像控制",Regex("你对${N}的镜像控制已结束"),EffectStatus.ENDED),
        Rule("superpower","possession","附身",Regex("你已附身${N}|你成功附身了${N}")),
        Rule("superpower","possession","附身",Regex("你已解除对${N}的附身"),EffectStatus.ENDED),
        Rule("awaken_tracker","mark","跟踪标记",Regex("你跟踪了${N}|你已标记${N}")),
        Rule("silent","silence","静语",Regex("你已静语${N}|你使${N}静语了")),
        Rule("clown","balloon","气球",Regex("你已给${N}绑上气球")),
        Rule("jinji","red_packet","发红包",Regex("你向${N}发放了红包|你已向${N}发放红包")),
        Rule("scapegoat","mark","标记",Regex("你已标记${N}")),
        Rule("pelican","swallow","吞噬",Regex("你释放了${N}"),EffectStatus.RELEASED),
        Rule("lover","partner","恋人关系",Regex("你的恋人是${N}")),
    ).groupBy {it.role}
    private val paired=Regex("你已将${N}和${N}连为恋人")
    private val partners=Regex("""(1[0-5]|[1-9])号、(1[0-5]|[1-9])号已连为恋人""")
    fun targets(intel:RoleIntel):Set<Int> {
        intel.target?.let { return setOf(it) }
        if(intel.roleId!="cupid" || intel.kind!=IntelKind.ACTION)return emptySet()
        val match=partners.matchEntire(intel.result) ?: return emptySet()
        return match.groupValues.drop(1).map { it.toInt() }.toSet().takeIf {it.size==2}.orEmpty()
    }
    fun supports(role:String)=role in rules || role=="cupid"

    fun read(role:String,raw:String):RoleIntel? {
        val text=raw.replace(" ","").trimEnd('！','!','。')
        if(role=="cupid") {
            val match=paired.matchEntire(text) ?: return null
            val a=match.groupValues[1].toInt()
            val b=match.groupValues[2].toInt()
            if(a==b)return null
            // This event belongs to both seats. Do not choose a primary target.
            return RoleIntel(role,IntelKind.ACTION,"${a}号、${b}号已连为恋人",origin=IntelOrigin.SCREEN)
        }
        for(rule in rules[role].orEmpty()) {
            val match=rule.message.matchEntire(text) ?: continue
            val n=match.groupValues.drop(1).first { it.isNotBlank() }.toInt()
            return RoleIntel(role,IntelKind.ACTION,text,n,origin=IntelOrigin.SCREEN,
                effect=SkillEffect(rule.key,rule.label,rule.status))
        }
        return null
    }
}
