package com.gooseassist.data.roles

import android.content.Context
import org.json.JSONObject

/** 角色技能机制条目：属性按手册顺序保存，便于逐条展示 */
data class SkillInfo(
    val id: String,
    val name: String,
    val faction: String,
    val attrs: List<Pair<String, String>>,
)

/** 国服手游角色技能机制手册（skills.json） */
class SkillManual(context: Context) {

    val version: String
    val note: String
    val skills: List<SkillInfo>
    val fundamentals: List<Pair<String, String>>
    val counters: List<Pair<String, String>>
    /** 其他专题分区：终局时刻、判定表、移动、地图、会议、板子、腐化、32字段标准、缺口 */
    val sections: Map<String, List<Pair<String, String>>>

    init {
        val root = runCatching {
            JSONObject(context.assets.open("skills.json").bufferedReader().use { it.readText() })
        }.getOrNull()
        version = root?.optString("version") ?: "未知版本"
        note = root?.optString("note") ?: ""
        val changes=runCatching {context.assets.open("role_rule_changes.json").bufferedReader().use {it.readText()}}.getOrNull()
        skills = root?.optJSONArray("roles")?.let { arr ->
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val attrsObj = o.optJSONObject("attrs")
                val attrs = mutableListOf<Pair<String, String>>()
                attrsObj?.let { a ->
                    val keys = a.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        attrs.add(k to a.optString(k))
                    }
                }
                // Keep source and parameter meaning next to changed figures in both the manual and Agent rules.
                changes?.let {attrs.addAll(0,RoleRuleChanges.attributes(it,o.getString("id")))}
                SkillInfo(
                    id = o.getString("id"),
                    name = o.getString("name"),
                    faction = o.getString("faction"),
                    attrs = attrs,
                )
            }
        } ?: emptyList()

        fun parsePairs(arrayName: String): List<Pair<String, String>> {
            val arr = root?.optJSONArray(arrayName) ?: return emptyList()
            return (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val keys = o.keys()
                // 对象形如 {"参数":"普通击倒CD","数值":"20秒"}：
                // 第一键的值是标签，第二键的值是内容
                val k1 = if (keys.hasNext()) keys.next() else ""
                val label = if (k1.isNotBlank()) o.optString(k1) else ""
                val value = if (keys.hasNext()) o.optString(keys.next()) else ""
                label to value
            }
        }
        fundamentals = parsePairs("fundamentals")
        counters = parsePairs("counters")
        sections = listOf(
            "endings", "judgments", "movement", "maps", "meeting",
            "modes", "corruption", "schema", "missing",
        ).associateWith { parsePairs(it) }
    }

    fun byId(id: String?): SkillInfo? = skills.firstOrNull { it.id == id }

    fun byFaction(faction: String): List<SkillInfo> = skills.filter { it.faction == faction }
}
