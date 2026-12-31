package com.gooseassist.perception

import android.graphics.Bitmap
import android.graphics.Color
import com.gooseassist.detect.PlayerPlate
import kotlin.math.*

/** The victim banner contains a genuine badge but no live player. It precedes
 * MEETING and can still be classified as GAME or LOADING. */
object EncounterScreen {
    fun victimBanner(image: Bitmap): Boolean {
        fun stripe(y: Double): Boolean {
            var hits = 0
            for (i in 0..8) {
                val c = image.getPixel((image.width * (.34 + .075*i)).toInt(), (y * image.height).toInt())
                val red = c shr 16 and 255
                val other = max(c shr 8 and 255, c and 255)
                if (red >= 95 && red - other >= 75) hits++
            }
            return hits >= 7
        }
        if (stripe(.25) && stripe(.73)) return true
        // Teal iris wipe after the banner can briefly reveal the old scene.
        fun teal(x: Double,y: Double): Boolean {
            val c=image.getPixel((x*image.width).toInt(),(y*image.height).toInt())
            val r=c shr 16 and 255
            val g=c shr 8 and 255
            val b=c and 255
            return g>65 && r<g*.62 && b in (g*.70).toInt()..g
        }
        return listOf(.10,.45,.70).all {teal(.10,it) && teal(.90,it)}
    }

    /** Inline OCR gives a digit and a nickname in one box. Check the badge
     * interior around that digit, not the colour of the neighbouring sprite. */
    fun inlineSeat(image: Bitmap, plate: PlayerPlate, self: Int): Int? {
        val seat = plate.number.toIntOrNull() ?: return null
        val box = plate.nameBox ?: return null
        if (seat !in 1..15 || seat == self || plate.redName || plate.name.length < 2 || box != plate.box) return null
        val h = box.bottom - box.top
        if (h < 8 || box.right-box.left < 3*h) return null
        val hsv = FloatArray(3)
        var matches = 0
        for (i in 0..15) {
            val angle = i * PI / 8
            val x = (box.left + h * (.93 + .64*cos(angle))).toInt()
            val y = (box.top + h * (.30 + .64*sin(angle))).toInt()
            if (x !in 0 until image.width || y !in 0 until image.height) return null
            Color.colorToHSV(image.getPixel(x,y),hsv)
            if (hsv[2] > .14f && FixedBadgePalette.agrees(seat,hsv[0],hsv[1],hsv[2])) matches++
        }
        return seat.takeIf { matches >= 11 }
    }
}
