package com.gooseassist.detect

/**
 * 灰度帧（纯 Kotlin，供模板匹配使用），像素为 0..255 亮度。
 */
class GrayFrame(val width: Int, val height: Int, val pixels: ByteArray) {
    fun at(x: Int, y: Int): Int = pixels[y * width + x].toInt() and 0xFF
}
