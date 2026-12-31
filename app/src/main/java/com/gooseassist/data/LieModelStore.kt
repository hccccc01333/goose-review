package com.gooseassist.data

import android.content.Context
import android.content.SharedPreferences
import com.gooseassist.analysis.LieModel
import org.json.JSONArray
import org.json.JSONObject

/** 本地训练出的怀疑度权重，存本机，不上传 */
object LieModelStore {
    private const val PREF = "lie_model"
    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
    }

    fun load(): LieModel {
        if (!::prefs.isInitialized) return LieModel()
        val raw = prefs.getString("weights", null) ?: return LieModel()
        return runCatching {
            val o = JSONObject(raw)
            val arr = o.getJSONArray("w")
            LieModel(
                weights = FloatArray(arr.length()) { arr.getDouble(it).toFloat() },
                bias = o.optDouble("b", 0.0).toFloat(),
            )
        }.getOrDefault(LieModel())
    }

    fun save(model: LieModel) {
        if (!::prefs.isInitialized) return
        val arr = JSONArray()
        model.weights.forEach { arr.put(it.toDouble()) }
        prefs.edit()
            .putString("weights", JSONObject().put("w", arr).put("b", model.bias.toDouble()).toString())
            .apply()
    }
}
