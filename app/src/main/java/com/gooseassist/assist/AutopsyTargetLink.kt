package com.gooseassist.assist

import com.gooseassist.roleintel.*

/** Link only a unique unresolved, visible autopsy action from this round. Never infer a corpse location from the observer. */
object AutopsyTargetLink {
    fun enrich(result:RoleIntel,round:Int,offset:Long,events:List<RoundEvent>):RoleIntel {
        if(result.roleId!="mortician" || result.kind!=IntelKind.BODY_CHECK || result.origin!=IntelOrigin.SCREEN || result.target!=null)return result
        val prior=events.filter {it.roundIndex==round && it.offsetMs<=offset}.mapNotNull {RoleIntel.read(it.note)}
            .filter {it.roleId=="mortician" && it.origin==IntelOrigin.SCREEN}
        val used=prior.filter {it.kind==IntelKind.BODY_CHECK}.mapNotNull {it.target}.toSet()
        val pending=prior.filter {it.kind==IntelKind.ACTION && it.effect?.key=="autopsy"}.mapNotNull {it.target}.filter {it !in used}.distinct()
        return if(pending.size==1)result.copy(target=pending.single()) else result
    }
}
