package com.gooseassist.perception

import android.content.Context
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp

data class ScenePrediction(val label: String, val confidence: Float)

/** 135 KiB linear softmax image model; no network and no OCR in this inference path. */
class FastSceneModel(context: Context) {
    private val config = JSONObject(context.assets.open("vision/scene_model.json").bufferedReader().use { it.readText() })
    val width = config.getInt("width")
    val height = config.getInt("height")
    private val labels = config.getJSONArray("labels").let { a -> List(a.length()) { a.getString(it) } }
    private val floats = ByteBuffer.wrap(context.assets.open("vision/scene_model.bin").use { it.readBytes() })
        .order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
    private val biases = FloatArray(labels.size).also { floats.get(it) }
    private val weights = FloatArray(labels.size * width * height * 3).also { floats.get(it) }

    fun predict(rgb: FloatArray): ScenePrediction {
        require(rgb.size == width * height * 3)
        val scores = FloatArray(labels.size)
        var best = 0
        for (c in labels.indices) {
            var score = biases[c]
            val offset = c * rgb.size
            for (i in rgb.indices) score += rgb[i] * weights[offset + i]
            scores[c] = score
            if (score > scores[best]) best = c
        }
        var sum = 0.0
        for (score in scores) sum += exp((score - scores[best]).toDouble())
        return ScenePrediction(labels[best], (1.0 / sum).toFloat())
    }
}
