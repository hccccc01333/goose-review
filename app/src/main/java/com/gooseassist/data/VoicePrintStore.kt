package com.gooseassist.data

import android.content.Context
import android.content.SharedPreferences
import com.gooseassist.assist.AssistRuntime
import org.json.JSONArray
import org.json.JSONObject

/** 声纹档案持久化：名字 + 12 维特征，进程重启不丢 */
object VoicePrintStore {

    private const val PREF = "voiceprints"
    private const val KEY = "profiles"
    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        AssistRuntime.voiceprints.value = load()
    }

    fun save(profiles: List<AssistRuntime.VoicePrint>) {
        if (!::prefs.isInitialized) return
        val arr = JSONArray()
        profiles.forEach { p ->
            val f = JSONArray()
            p.feature.forEach { f.put(it.toDouble()) }
            arr.put(
                JSONObject()
                    .put("name", p.name)
                    .put("feature", f)
                    .put("createdAt", p.createdAt),
            )
        }
        prefs.edit().putString(KEY, arr.toString()).apply()
        AssistRuntime.voiceprints.value = profiles
    }

    private fun load(): List<AssistRuntime.VoicePrint> {
        if (!::prefs.isInitialized) return emptyList()
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val f = o.getJSONArray("feature")
                val feature = FloatArray(f.length()) { f.getDouble(it).toFloat() }
                AssistRuntime.VoicePrint(
                    name = o.getString("name"),
                    feature = feature,
                    createdAt = o.optLong("createdAt"),
                )
            }
        }.getOrDefault(emptyList())
    }
}
