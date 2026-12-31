package com.gooseassist.data

import android.content.Context
import android.content.SharedPreferences
import com.gooseassist.analysis.SpeechStyleModel
import org.json.JSONObject

/** 说话风格模型持久化：只存词频与类别计数，不存原始录音和姓名 */
object SpeechStyleStore {
    private const val PREF = "speech_style"
    private const val KEY = "model"
    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
    }

    fun save(model: SpeechStyleModel) {
        if (!::prefs.isInitialized) return
        prefs.edit().putString(KEY, model.toJson().toString()).apply()
    }

    fun load(): SpeechStyleModel {
        if (!::prefs.isInitialized) return SpeechStyleModel()
        val raw = prefs.getString(KEY, null) ?: return SpeechStyleModel()
        return runCatching {
            val o = JSONObject(raw)
            val model = SpeechStyleModel()
            fun readCounts(obj: JSONObject?): MutableMap<String, MutableMap<String, Int>> {
                val out = linkedMapOf<String, MutableMap<String, Int>>()
                obj?.keys()?.forEach { faction ->
                    val inner = obj.getJSONObject(faction)
                    val map = linkedMapOf<String, Int>()
                    inner.keys().forEach { token -> map[token] = inner.getInt(token) }
                    out[faction] = map
                }
                return out
            }
            fun readInts(obj: JSONObject?): MutableMap<String, Int> {
                val out = linkedMapOf<String, Int>()
                obj?.keys()?.forEach { out[it] = obj.getInt(it) }
                return out
            }
            model.wordCounts.putAll(readCounts(o.optJSONObject("words")))
            model.docCounts.putAll(readInts(o.optJSONObject("docs")))
            model.tokenTotals.putAll(readInts(o.optJSONObject("totals")))
            model
        }.getOrDefault(SpeechStyleModel())
    }

    private fun SpeechStyleModel.toJson(): JSONObject {
        val words = JSONObject()
        wordCounts.forEach { (faction, map) ->
            val inner = JSONObject()
            map.forEach { (token, count) -> inner.put(token, count) }
            words.put(faction, inner)
        }
        val docs = JSONObject()
        docCounts.forEach { (k, v) -> docs.put(k, v) }
        val totals = JSONObject()
        tokenTotals.forEach { (k, v) -> totals.put(k, v) }
        return JSONObject().put("words", words).put("docs", docs).put("totals", totals)
    }
}
