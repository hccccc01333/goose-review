package com.gooseassist.capture

import android.graphics.Bitmap
import android.media.Image
import com.gooseassist.detect.GrayFrame
import kotlin.math.roundToInt

/** 基准分辨率帧：显示用位图 + 识别用灰度图 */
class BaseFrame(val bitmap: Bitmap, val gray: GrayFrame)

/**
 * MediaProjection RGBA_8888 Image -> Bitmap。
 * 处理 rowStride > width*4 的对齐填充。
 */
fun Image.toRgbaBitmap(): Bitmap {
    val plane = planes[0]
    val buffer = plane.buffer
    buffer.rewind()
    val pixelStride = plane.pixelStride
    val rowStride = plane.rowStride
    val rowPadding = rowStride - pixelStride * width
    return if (rowPadding == 0) {
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { it.copyPixelsFromBuffer(buffer) }
    } else {
        val wide = Bitmap.createBitmap(rowStride / pixelStride, height, Bitmap.Config.ARGB_8888)
        wide.copyPixelsFromBuffer(buffer)
        Bitmap.createBitmap(wide, 0, 0, width, height).also {if(it!==wide)wide.recycle()}
    }
}

/** 缩放到基准宽度并生成灰度帧 */
fun Bitmap.toBaseFrame(baseWidth: Int): BaseFrame {
    val scale = baseWidth.toFloat() / width
    val w = baseWidth
    val h = (height * scale).roundToInt().coerceAtLeast(1)
    val scaled = Bitmap.createScaledBitmap(this, w, h, true)
    return BaseFrame(scaled, scaled.toGrayFrame())
}

/** Bitmap -> 灰度帧（不缩放） */
fun Bitmap.toGrayFrame(): GrayFrame {
    val w = width
    val h = height
    val px = IntArray(w * h)
    getPixels(px, 0, w, 0, 0, w, h)
    val bytes = ByteArray(w * h)
    var i = 0
    while (i < px.size) {
        val p = px[i]
        val r = (p shr 16) and 0xFF
        val g = (p shr 8) and 0xFF
        val b = p and 0xFF
        bytes[i] = ((r * 299 + g * 587 + b * 114) / 1000).toByte()
        i++
    }
    return GrayFrame(w, h, bytes)
}
