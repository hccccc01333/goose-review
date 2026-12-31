package com.gooseassist.data.roles

import org.json.JSONObject

/** Changes have parameter semantics and sources. Reuse/charge/digestion values never seed round-start timers. */
object RoleRuleChanges {
    fun attributes(json:String,roleId:String):List<Pair<String,String>> {
        val root=JSONObject(json);val rows=root.getJSONArray("changes")
        return (0 until rows.length()).map {rows.getJSONObject(it)}.filter {it.getString("roleId")==roleId}.flatMap {r->
            val official=r.getString("verification")=="OFFICIAL"
            listOf((if(official)"官方更新·" else "截图待核对·")+r.getString("parameter") to r.getString("change"),
                "适用说明·${r.getString("parameter")}" to r.getString("scope"),
                "来源·${r.getString("parameter")}" to r.getString("source"))
        }
    }
}
