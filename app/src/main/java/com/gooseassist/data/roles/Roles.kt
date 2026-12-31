package com.gooseassist.data.roles

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** 角色快捷记录字段（旧版文本字段，保留兼容） */
data class RoleField(val key: String, val label: String)

/** 角色专属辅助：timestamp 时间点 / choice 选项 / counter 计数 / toggle 开关 /
 *  trackpoint 轨迹点 / cooldown 冷却 / summary 分析汇总 / voiceprint 声纹 */
data class RoleAssistConfig(
    val key: String,
    val label: String,
    val kind: String,
    val hint: String = "",
    val options: List<String> = emptyList(),
    val targetLabel: String? = null,
    val max: Int = 0,
    val seconds: Int = 0,
)

data class RoleInfo(
    val id: String,
    val name: String,
    /** goose / duck / neutral */
    val faction: String,
    val fields: List<RoleField>,
    val tips: String,
    /** 角色专属辅助动作（roles.json 的 assists） */
    val assists: List<RoleAssistConfig> = emptyList(),
)

/**
 * 角色库：从 assets/roles.json 加载，用户可自行增改文件扩充。
 */
class RolesRepository(context: Context) {

    private val roles: List<RoleInfo> = runCatching {
        parse(context.assets.open("roles.json").bufferedReader().use { it.readText() })
    }.getOrDefault(emptyList())

    fun all(): List<RoleInfo> = roles

    fun byId(id: String?): RoleInfo? = roles.firstOrNull { it.id == id }

    private fun parse(text: String): List<RoleInfo> {
        val arr = JSONArray(text)
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val fields = mutableListOf<RoleField>()
            o.optJSONArray("fields")?.let { fArr ->
                (0 until fArr.length()).forEach { j ->
                    val f = fArr.getJSONObject(j)
                    fields.add(RoleField(f.getString("key"), f.getString("label")))
                }
            }
            val assists = mutableListOf<RoleAssistConfig>()
            o.optJSONArray("assists")?.let { aArr ->
                (0 until aArr.length()).forEach { j ->
                    val a = aArr.getJSONObject(j)
                    val options = mutableListOf<String>()
                    a.optJSONArray("options")?.let { optArr ->
                        (0 until optArr.length()).forEach { k -> options.add(optArr.getString(k)) }
                    }
                    assists.add(
                        RoleAssistConfig(
                            key = a.getString("key"),
                            label = a.getString("label"),
                            kind = a.optString("kind", "timestamp"),
                            hint = a.optString("hint"),
                            options = options,
                            targetLabel = a.optString("targetLabel").takeIf { it.isNotBlank() },
                            max = a.optInt("max", 0),
                            seconds = a.optInt("seconds", 0),
                        ),
                    )
                }
            }
            RoleInfo(
                id = o.getString("id"),
                name = o.getString("name"),
                faction = o.getString("faction"),
                fields = fields,
                tips = o.optString("tips"),
                assists = assists,
            )
        }
    }
}
