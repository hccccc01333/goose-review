package com.gooseassist.data.roles

import android.content.Context
import org.json.JSONObject

/** Verified UI vocabulary stays separate from hand-authored mechanic/CD knowledge. */
class RoleUiReference(context: Context) {
    private val root = runCatching { JSONObject(context.assets.open("role_ui_reference.json").bufferedReader().use { it.readText() }) }.getOrNull()
    val version: String = root?.optString("clientVersion") ?: "未核对"
    fun attributes(roleId: String): Map<String, String> {
        val profiles=root?.optJSONArray("profiles") ?: return emptyMap()
        val row=(0 until profiles.length()).map {profiles.getJSONObject(it)}.singleOrNull {it.optString("roleId")==roleId} ?: return emptyMap()
        val buttons=row.optJSONArray("buttons") ?: return emptyMap()
        val names=(0 until buttons.length()).map {buttons.getJSONObject(it).optString("name")}.filter {it.isNotBlank()}.distinct()
        return mapOf("安装包角色名称" to row.optString("clientName"), "安装包技能名称" to row.optString("mainSkillName"),
            "安装包按钮文案" to names.joinToString(" / "), "界面词表来源" to "当前安装包 $version，非本局状态；服务器规则仍以游戏显示为准")
    }
}
