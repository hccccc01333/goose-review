package com.gooseassist.meeting

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import com.gooseassist.capture.OcrLine
import com.gooseassist.perception.MeetingCardGlyphs

/**
 * Android adapter for the pure-pixel meeting-board classifier.
 *
 * Seat numbers are resolved from (1) card headers in the supplied state OCR and (2) the existing
 * MeetingCardGlyphs number reader as an optional fallback. No game API, big model or network call is
 * used. Trigger type is deliberately not produced here: the caller must retain pre-meeting evidence
 * for 拉铃 vs 报告尸体.
 */
object MeetingBoardVision {
    @Volatile
    private var glyphs: MeetingCardGlyphs? = null

    @Volatile
    private var glyphsAttempted = false

    fun read(
        context: Context,
        bitmap: Bitmap,
        state: List<OcrLine>,
        stateWidth: Int = 1280,
    ): MeetingBoardReading {
        if (bitmap.isRecycled) {
            return MeetingBoardReading(
                scene = MeetingBoardScene.UNKNOWN,
                reject = MeetingBoardReject.INVALID_FRAME,
                reason = "bitmap_recycled",
                notes = listOf("empty result: bitmap_recycled; fields are unknown, not zero"),
            )
        }
        val frame = BitmapPixelFrame(bitmap)
        val space = UiDesignSpace.fromBitmapSize(bitmap.width, bitmap.height, stateWidth)
        val hints = MeetingBoardHints.fromOcrLines(state, bitmap.width, bitmap.height, stateWidth)
        val reader = numberGlyphs(context)
        val provider = reader?.let { glyphsReader ->
            MeetingSeatNumberProvider { _, _, x, y ->
                // x/y are 1280-wide design pixels; card header crops use design offsets too.
                val seat = Rect(
                    space.frameX(x - 5.12f),
                    space.frameY(y - 0.8f),
                    space.frameX(x + 17.92f),
                    space.frameY(y + 20f),
                )
                runCatching {
                    synchronized(glyphsReader) { glyphsReader.number(bitmap, seat) }
                }.getOrNull()
            }
        }
        return MeetingBoardClassifier.classify(frame, hints, provider)
    }

    private fun numberGlyphs(context: Context): MeetingCardGlyphs? {
        if (glyphsAttempted) return glyphs
        synchronized(this) {
            if (!glyphsAttempted) {
                glyphs = runCatching { MeetingCardGlyphs(context.applicationContext) }.getOrNull()
                glyphsAttempted = true
            }
            return glyphs
        }
    }

    private class BitmapPixelFrame(private val bitmap: Bitmap) : MeetingPixelFrame {
        override val width: Int get() = bitmap.width
        override val height: Int get() = bitmap.height

        override fun argb(x: Int, y: Int): Int = bitmap.getPixel(x, y)
    }
}
