package com.gooseassist.perception

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.content.Context
import com.gooseassist.capture.OcrEngine
import com.gooseassist.capture.OcrLine
import com.gooseassist.meeting.UiDesignSpace
import kotlin.math.roundToInt

data class MeetingMarkReading(val cards: List<MeetingCardMark>, val reason: String, val texts: List<String> = emptyList())

/** Pure-JVM geometry result (frame pixels), kept free of Android Rect for host-side tests. */
internal data class MeetingVisionBox(val left: Int, val top: Int, val right: Int, val bottom: Int)

internal data class MeetingCardCrops(
    val seat: MeetingVisionBox,
    val label: MeetingVisionBox,
    val voteIcon: MeetingVisionBox,
    val voteCount: MeetingVisionBox,
)

/**
 * Meeting UI geometry authored on the 1280x800 reference design. All y values are
 * width-scaled design pixels, NOT fractions of the current frame height. The card grid is
 * top-anchored and therefore keeps the same row positions on 16:10, 16:9, 20:9 or 21:9.
 */
internal object MeetingVisionGeometry {
    private const val REFERENCE_WIDTH = 1280f
    private const val REFERENCE_HEIGHT = 800f
    private const val GRID_X0 = 96f
    private const val GRID_DX = 209.92f
    private const val GRID_Y0 = 56f
    private const val GRID_DY = 90.4f
    private const val SEAT_DX0 = -5.12f
    private const val SEAT_DX1 = 17.92f
    private const val SEAT_DY0 = -0.8f
    private const val SEAT_DY1 = 20f
    private const val LABEL_DX0 = 102.4f
    private const val LABEL_DX1 = 198.4f
    private const val LABEL_DY0 = 52.8f
    private const val LABEL_DY1 = 82.4f
    private const val ICON_DX0 = 70.4f
    private const val ICON_DX1 = 104.96f
    private const val ICON_DY0 = 28.8f
    private const val ICON_DY1 = 76f
    private const val COUNT_DX0 = 102.4f
    private const val COUNT_DX1 = 185.6f
    private const val COUNT_DY0 = 40f
    private const val COUNT_DY1 = 84f
    private const val TITLE_MAX_TOP = 64f
    private const val VOTE_HEADER_TOP = 12f
    private const val VOTE_HEADER_BOTTOM = 52f

    private fun referenceScale(space: UiDesignSpace): Float = space.designWidth / REFERENCE_WIDTH

    private fun frameBox(space: UiDesignSpace, left: Float, top: Float, right: Float, bottom: Float): MeetingVisionBox {
        val ref = referenceScale(space)
        return MeetingVisionBox(
            space.frameX(left * ref),
            space.frameY(top * ref),
            space.frameX(right * ref),
            space.frameY(bottom * ref),
        )
    }

    fun cardCrops(space: UiDesignSpace, slot: Int): MeetingCardCrops {
        require(slot in 0..14) { "slot must be 0..14" }
        val x = GRID_X0 + (slot % 3) * GRID_DX
        val y = GRID_Y0 + (slot / 3) * GRID_DY
        return MeetingCardCrops(
            seat = frameBox(space, x + SEAT_DX0, y + SEAT_DY0, x + SEAT_DX1, y + SEAT_DY1),
            label = frameBox(space, x + LABEL_DX0, y + LABEL_DY0, x + LABEL_DX1, y + LABEL_DY1),
            voteIcon = frameBox(space, x + ICON_DX0, y + ICON_DY0, x + ICON_DX1, y + ICON_DY1),
            voteCount = frameBox(space, x + COUNT_DX0, y + COUNT_DY0, x + COUNT_DX1, y + COUNT_DY1),
        )
    }

    fun isMeetingHeaderTitle(space: UiDesignSpace, line: OcrLine): Boolean {
        val ref = referenceScale(space)
        return line.top < TITLE_MAX_TOP * ref && line.left < .24f * space.designWidth
    }

    fun isAnnouncementHeader(space: UiDesignSpace, line: OcrLine): Boolean {
        val ref = referenceScale(space)
        val cy = (line.top + line.bottom) / 2f
        return line.left >= 0 && line.right <= .42f * space.designWidth &&
            cy in VOTE_HEADER_TOP * ref..VOTE_HEADER_BOTTOM * ref
    }
}

private fun MeetingVisionBox.asRect() = Rect(left, top, right, bottom)

/** Current mobile meeting-board adapter. Only card result slots enter OCR, never the mark-selection menu. */
object MeetingMarkVision {
    private var emptyReference: FloatArray? = null
    private var cardGlyphs: MeetingCardGlyphs? = null
    private val digits by lazy { com.google.mlkit.vision.text.TextRecognition.getClient(com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS) }
    suspend fun read(
        context: Context,
        bitmap: Bitmap,
        state: List<OcrLine>,
        labels: Set<String>,
        stateWidth: Int = 1280,
        space: UiDesignSpace? = null,
    ): MeetingMarkReading {
        val design = space ?: UiDesignSpace.fromBitmapSize(bitmap.width, bitmap.height, stateWidth)
        val title = state.any { MeetingVisionGeometry.isMeetingHeaderTitle(design, it) &&
            listOf("轮麦阶段", "投票阶段", "讨论阶段", "自由发言", "公布阶段").any { word -> word in it.text.replace(" ", "") } }
        if (!title) return MeetingMarkReading(emptyList(), "not_meeting_board")
        if (state.any { it.text.contains("重置") || it.text.trim(' ', ',', '，', '|') == "确认" } || purplePanel(bitmap, design))
            return MeetingMarkReading(emptyList(), "selection_menu")
        val sheet = Bitmap.createBitmap(480, 144 * 15, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet); canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val occupied = mutableSetOf<Int>(); val emptyButtons = mutableSetOf<Int>()
        val glyphs = cardGlyphs ?: MeetingCardGlyphs(context).also { cardGlyphs = it }
        val numberShapes = mutableMapOf<Int,Int>(); val labelShapes = mutableMapOf<Int,String>()
        try {
            for (i in 0..14) {
                val crops = MeetingVisionGeometry.cardCrops(design, i)
                val seat = crops.seat.asRect()
                if (!hasDigitInk(bitmap, seat)) continue
                glyphs.number(bitmap,seat)?.let { numberShapes[i] = it }
                occupied += i
                canvas.drawBitmap(bitmap, seat, Rect(8, i * 144 + 10, 120, i * 144 + 132), paint)
                val result = crops.label.asRect()
                glyphs.label(bitmap,result)?.let { labelShapes[i] = it }
                canvas.drawBitmap(bitmap, result, Rect(144, i * 144 + 14, 472, i * 144 + 130), paint)
                // The yellow target button is explicit empty state; a dark/blurred/missing slot is not.
                if (emptyTarget(context, bitmap, result)) emptyButtons += i
            }
            if (occupied.size < 3) return MeetingMarkReading(emptyList(), "board_geometry_unverified")
            val lines = OcrEngine.recognizeWithBoxes(sheet)
            val latin = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.google.android.gms.tasks.Tasks.await(digits.process(com.google.mlkit.vision.common.InputImage.fromBitmap(sheet,0)))
                    .textBlocks.flatMap { it.lines }.flatMap { it.elements }.filter { it.confidence >= .90f }.mapNotNull { e ->
                        val b = e.boundingBox ?: return@mapNotNull null
                        OcrLine(e.text,b.left,b.top,b.right,b.bottom)
                    }
            }
            val cards = occupied.mapNotNull { i ->
                val cell = lines.filter { (it.top + it.bottom) / 2 in i * 144 until (i + 1) * 144 }
                val numberLines = latin.filter { it.right < 140 && (it.top + it.bottom) / 2 in i * 144 until (i + 1) * 144 }
                val n = BadgeNumberEvidence.resolve(numberLines.map { it.text.replace('I','1').replace('l','1') },numberShapes[i]) ?: return@mapNotNull null
                val found = (cell.filter { it.left > 135 }.map { clean(it.text) }.filter { it in labels } + listOfNotNull(labelShapes[i])).distinct().singleOrNull()
                when { found != null -> MeetingCardMark(n, found); i in emptyButtons -> MeetingCardMark(n, null); else -> null }
            }
            return MeetingMarkReading(cards, "board", lines.map { "${it.left},${it.top}:${it.text}" } + latin.map { "digit ${it.left},${it.top}:${it.text}" } +
                listOf("numberShapes=$numberShapes", "labelShapes=$labelShapes"))
        } finally { sheet.recycle() }
    }

    private fun clean(s: String) = s.replace(Regex("[\\s|,，。:：]"), "").let { if(it=="鸭")"鸭子" else it }
    private fun hasDigitInk(b: Bitmap, r: Rect): Boolean {
        var bright = 0; var dark = 0
        for (y in r.top until r.bottom step 2) for (x in r.left until r.right step 2) {
            val c = b.getPixel(x, y); val max = maxOf(Color.red(c), Color.green(c), Color.blue(c)); val min = minOf(Color.red(c), Color.green(c), Color.blue(c))
            if (min > 55 && max - min < 65) bright++
            if (max < 80) dark++
        }
        return bright >= 8 && dark >= 8
    }
    private fun purplePanel(b: Bitmap, space: UiDesignSpace): Boolean {
        var purple = 0; var all = 0
        val top = space.frameY(space.designHeight * .30f)
        val bottom = space.frameY(space.designHeight * .68f)
        val left = space.frameX(space.designWidth * .25f)
        val right = space.frameX(space.designWidth * .75f)
        for (y in top until bottom step 8)
            for (x in left until right step 8) {
                val c = b.getPixel(x, y); all++
                if (Color.blue(c) > 100 && Color.red(c) > 65 && Color.blue(c) > Color.green(c) * 1.10) purple++
            }
        return all > 0 && purple.toFloat() / all > .30f
    }
    private fun emptyTarget(context: Context, b: Bitmap, r: Rect): Boolean {
        var yellow = 0; var white = 0; var all = 0
        // Rightmost square, rather than the whole label area.
        val left = r.right - (b.width * .028f).toInt()
        for (y in r.top until r.bottom step 2) for (x in left until r.right step 2) {
            val c = b.getPixel(x,y); all++
            if (Color.red(c) > 175 && Color.green(c) > 115 && Color.blue(c) < 90) yellow++
            if (minOf(Color.red(c),Color.green(c),Color.blue(c)) > 190) white++
        }
        if (all == 0 || yellow.toFloat()/all <= .23f || white.toFloat()/all <= .04f) return false
        val reference = emptyReference ?: context.assets.open("vision/meeting_empty_mark.bin").use { input ->
            val floats = java.nio.ByteBuffer.wrap(input.readBytes()).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            FloatArray(floats.remaining()).also { floats.get(it); emptyReference = it }
        }
        val shift = (b.width / 1280f).roundToInt().coerceAtLeast(1)
        for (dy in -shift..shift) for (dx in -shift..shift) {
            val values = FloatArray(1024) { i ->
                val c = b.getPixel((left + dx + ((i % 32 + .5f) / 32 * (r.right - left)).toInt()).coerceIn(0,b.width-1),
                    (r.top + dy + ((i / 32 + .5f) / 32 * r.height()).toInt()).coerceIn(0,b.height-1))
                .299f * Color.red(c) + .587f * Color.green(c) + .114f * Color.blue(c)
            }
            val mean = values.average().toFloat(); var dot = 0.0; var norm = 0.0
            values.indices.forEach { i -> val v = values[i] - mean; dot += v * reference[i]; norm += v * v }
            if (norm > 1 && dot / kotlin.math.sqrt(norm) > .88) return true
        }
        return false
    }
}
