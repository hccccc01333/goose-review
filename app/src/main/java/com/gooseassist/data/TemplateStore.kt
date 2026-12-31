package com.gooseassist.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.gooseassist.capture.toGrayFrame
import com.gooseassist.detect.DetectKind
import com.gooseassist.detect.DetectTemplate
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 模板元数据。坐标为基准分辨率帧（宽 720）上的裁剪区域。
 */
data class TemplateMeta(
    val id: String,
    val kind: DetectKind,
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val threshold: Double,
    val createdAt: Long,
)

/**
 * 识别模板存储：PNG 文件 + templates.json 元数据。
 * version 自增用于通知检测器重新加载。
 */
class TemplateStore(context: Context) {

    private val dir = File(context.filesDir, "templates").apply { mkdirs() }
    private val pngDir = File(dir, "png").apply { mkdirs() }
    private val metaFile = File(dir, "templates.json")

    val version = MutableStateFlow(0)

    @Volatile
    private var cache: List<TemplateMeta> = loadMetas()

    fun all(): List<TemplateMeta> = cache

    fun detectTemplates(): List<DetectTemplate> = cache.mapNotNull { meta ->
        val png = File(pngDir, "${meta.id}.png")
        if (!png.exists()) return@mapNotNull null
        val bitmap = BitmapFactory.decodeFile(png.absolutePath) ?: return@mapNotNull null
        val gray = bitmap.toGrayFrame()
        bitmap.recycle()
        DetectTemplate(meta.id, meta.kind, meta.threshold, gray)
    }

    fun save(kind: DetectKind, source: Bitmap, x: Int, y: Int, w: Int, h: Int, threshold: Double): TemplateMeta {
        val crop = Bitmap.createBitmap(source, x, y, w, h)
        val id = "t${System.currentTimeMillis()}"
        File(pngDir, "$id.png").outputStream().use { out ->
            crop.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        crop.recycle()
        val meta = TemplateMeta(id, kind, x, y, w, h, threshold, System.currentTimeMillis())
        cache = cache + meta
        persist()
        version.value++
        return meta
    }

    fun delete(id: String) {
        File(pngDir, "$id.png").delete()
        cache = cache.filterNot { it.id == id }
        persist()
        version.value++
    }

    private fun persist() {
        val arr = JSONArray()
        cache.forEach { meta ->
            arr.put(
                JSONObject()
                    .put("id", meta.id)
                    .put("kind", meta.kind.name)
                    .put("x", meta.x)
                    .put("y", meta.y)
                    .put("w", meta.width)
                    .put("h", meta.height)
                    .put("threshold", meta.threshold)
                    .put("createdAt", meta.createdAt),
            )
        }
        metaFile.writeText(arr.toString())
    }

    private fun loadMetas(): List<TemplateMeta> = runCatching {
        if (!metaFile.exists()) return@runCatching emptyList()
        val arr = JSONArray(metaFile.readText())
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            TemplateMeta(
                id = o.getString("id"),
                kind = DetectKind.valueOf(o.getString("kind")),
                x = o.getInt("x"),
                y = o.getInt("y"),
                width = o.getInt("w"),
                height = o.getInt("h"),
                threshold = o.getDouble("threshold"),
                createdAt = o.getLong("createdAt"),
            )
        }
    }.getOrDefault(emptyList())
}
