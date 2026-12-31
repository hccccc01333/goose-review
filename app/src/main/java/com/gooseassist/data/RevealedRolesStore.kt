package com.gooseassist.data

import android.content.Context
import android.content.SharedPreferences
import com.gooseassist.assist.AssistRuntime
import org.json.JSONObject

/** 赛后揭示的身份对照表，持久化到本地，进程重启不丢 */
object RevealedRolesStore {

    private const val PREF = "revealed_roles"
    private const val KEY = "map"
    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        AssistRuntime.revealedRoles.value = load()
    }

    fun save(map: Map<String, String>) {
        if (!::prefs.isInitialized) return
        prefs.edit().putString(KEY, JSONObject(map).toString()).apply()
        AssistRuntime.revealedRoles.value = map
    }

    private fun load(): Map<String, String> {
        if (!::prefs.isInitialized) return emptyMap()
        val raw = prefs.getString(KEY, null) ?: return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            obj.keys().asSequence().associateWith { obj.optString(it) }
        }.getOrDefault(emptyMap())
    }
}
