package com.gooseassist.perception

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.gooseassist.capture.OcrEngine
import com.gooseassist.capture.OcrLine
import com.gooseassist.meeting.UiDesignSpace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class PublicVoteVisionResult(val reading: PublicVoteReading?, val reason: String,
    val seats: Map<Int, Int> = emptyMap(), val iconScores: Map<Int, Double> = emptyMap(),
    val texts: List<String> = emptyList(), val notes: List<String> = emptyList())

/** Actual mobile announcement layout. Only printed xN beside a verified vote icon enters a seat's count. */
object PublicVoteVision {
    private var glyphs: MeetingCardGlyphs? = null
    private var icon: FloatArray? = null

    suspend fun read(
        context: Context,
        bitmap: Bitmap,
        state: List<OcrLine>,
        stateWidth: Int = 1280,
        space: UiDesignSpace? = null,
    ): PublicVoteVisionResult {
        if (stateWidth <= 0 || bitmap.width < 400 || bitmap.height < 250) return PublicVoteVisionResult(null, "invalid_frame")
        val design = space ?: UiDesignSpace.fromBitmapSize(bitmap.width, bitmap.height, stateWidth)
        val headerLines = state.filter { MeetingVisionGeometry.isAnnouncementHeader(design, it) }.sortedBy { it.left }
        if (headerLines.none { "公布阶段" in it.text.replace(" ", "") }) return PublicVoteVisionResult(null, "not_announcement")
        if (state.any { it.text.contains("重置") || it.text.trim() == "确认" }) return PublicVoteVisionResult(null, "selection_menu")
        val headerTexts = headerLines.map { it.text } + headerLines.joinToString("") { it.text }
        val abstain = headerTexts.mapNotNull(PublicVoteText::abstain).distinct().singleOrNull()
        val font = glyphs ?: MeetingCardGlyphs(context).also { glyphs = it }
        val reference = icon ?: context.assets.open("vision/meeting_vote_icon.json").bufferedReader().use { reader ->
            val j = JSONObject(reader.readText()); require(j.getInt("width") == 32 && j.getInt("height") == 40)
            val a = j.getJSONArray("pixels"); require(a.length() == 1280)
            FloatArray(1280) { a.getDouble(it).toFloat() }.also { icon = it }
        }
        fun MeetingVisionBox.rect() = Rect(left, top, right, bottom)
        val seats = mutableMapOf<Int, Int>(); val scores = mutableMapOf<Int, Double>(); val candidates = mutableListOf<Int>()
        val notes = mutableListOf<String>()
        for (i in 0..14) {
            val crops = MeetingVisionGeometry.cardCrops(design, i)
            font.number(bitmap, crops.seat.rect())?.let { seats[i] = it }
            val score = iconScore(bitmap, crops.voteIcon.rect(), reference)
            scores[i] = score
            if (score >= .72) candidates += i
        }
        notes += "seats=$seats candidates=$candidates"
        val ordered = com.gooseassist.meeting.OrderedBoard.verified(seats)
        if (seats.size < 3 || (!ordered && seats.values.distinct().size != seats.size))
            return PublicVoteVisionResult(null, "board_geometry_unverified", seats, scores, notes = notes)
        val votes = mutableListOf<Pair<Int, Int>>(); val raw = mutableListOf<String>()
        headerTexts.firstOrNull { PublicVoteText.abstain(it) == abstain && abstain != null }?.let { raw += it.take(160) }
        if (candidates.isNotEmpty()) {
            val sheet = Bitmap.createBitmap(512, 128 * candidates.size, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(sheet); canvas.drawColor(Color.WHITE); val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                candidates.forEachIndexed { row, i ->
                    val crops = MeetingVisionGeometry.cardCrops(design, i)
                    canvas.drawBitmap(bitmap, crops.seat.rect(), Rect(8, row * 128 + 12, 140, row * 128 + 116), paint)
                    // The printed "xN" starts immediately at the vote portrait's right edge.
                    canvas.drawBitmap(bitmap, crops.voteCount.rect(), Rect(200, row * 128 + 12, 500, row * 128 + 116), paint)
                }
                // The official font is small and stylized; the Chinese OCR model reads both the
                // printed seat and xN more reliably than the Latin per-element confidence path.
                val lines = withContext(Dispatchers.IO) { OcrEngine.recognizeWithBoxes(sheet) }
                candidates.forEachIndexed { row, i ->
                    val cell = lines.filter { (it.top + it.bottom) / 2 in row * 128 until (row + 1) * 128 }
                    val numberLines = cell.filter { it.right < 180 }
                    val direct=seats[i]
                    val number = if(ordered && (direct==null || direct==i+1)) i+1
                        else BadgeNumberEvidence.resolve(numberLines.map { it.text },direct)
                    if(number==null || (ordered && number!=i+1)) {
                        notes += "i=$i no-number texts=${cell.map { it.text }}"
                        return@forEachIndexed
                    }
                    val counts = cell.filter { it.left >= 180 }.sortedBy { it.left }
                    // The full-frame recognizer sometimes sees a clean X5 that is missed
                    // on the sheet. Accept only the small printed counter beside the icon.
                    val box=MeetingVisionGeometry.cardCrops(design,i).voteCount
                    val printed = state.filter {
                        val x=design.frameX((it.left+it.right)/2f)
                        val y=design.frameY((it.top+it.bottom)/2f)
                        x in box.left..box.right && y in box.top..box.bottom
                    }
                    val count = PublicVoteText.agreedCount(scores.getValue(i),ordered,
                        counts.map { it.text } + counts.joinToString("") { it.text },printed.map {it.text}) ?: run {
                        notes += "i=$i number=$number no-count texts=${cell.map { it.text }}"
                        return@forEachIndexed
                    }
                    notes += "i=$i number=$number count=$count texts=${cell.map { it.text }}"
                    votes += number to count; raw += "${number}号:x$count"
                }
            } finally { sheet.recycle() }
        }
        val unique = votes.groupBy { it.first }.filterValues { it.size == 1 }.mapValues { it.value.single().second }
        val reading = if (unique.isEmpty() && abstain == null) null else PublicVoteReading(unique, abstain, raw.take(16))
        return PublicVoteVisionResult(reading, if (reading == null) "no_positive_counts" else "announcement",
            seats, scores, raw, notes)
    }

    private fun iconScore(bitmap: Bitmap, area: Rect, reference: FloatArray): Double {
        val shift = (bitmap.width / 1280f).roundToInt().coerceAtLeast(1)
        val mean = reference.average(); val refNorm = reference.sumOf { (it - mean) * (it - mean) }
        var best = 0.0
        // Read once per card instead of crossing JNI for every offset and template pixel.
        val left=(area.left-shift).coerceAtLeast(0)
        val top=(area.top-shift).coerceAtLeast(0)
        val w=minOf(bitmap.width,area.right+shift)-left
        val h=minOf(bitmap.height,area.bottom+shift)-top
        if(w<=0 || h<=0)return 0.0
        val pixels=IntArray(w*h)
        bitmap.getPixels(pixels,0,w,left,top,w,h)
        val gray = DoubleArray(reference.size)
        for (dy in -shift..shift) for (dx in -shift..shift) {
            for (i in reference.indices) {
                val x = (area.left + dx + (i % 32 + .5f) / 32 * area.width()).toInt().coerceIn(0, bitmap.width - 1)
                val y = (area.top + dy + (i / 32 + .5f) / 40 * area.height()).toInt().coerceIn(0, bitmap.height - 1)
                val c = pixels[(y-top)*w+x-left]; gray[i] = .299 * Color.red(c) + .587 * Color.green(c) + .114 * Color.blue(c)
            }
            var sum = 0.0; var squared = 0.0; var dot = 0.0
            for (i in gray.indices) {
                val x = i % 32; val y = i / 32
                var value = 0.0
                for (oy in -1..1) for (ox in -1..1)
                    value += gray[(y + oy).coerceIn(0, 39) * 32 + (x + ox).coerceIn(0, 31)] *
                        (if (ox == 0) 2 else 1) * (if (oy == 0) 2 else 1) / 16
                sum += value; squared += value * value; dot += value * (reference[i] - mean)
            }
            val norm = squared - sum * sum / reference.size
            if (norm > 100 && refNorm > 100) best = maxOf(best, dot / sqrt(norm * refNorm))
        }
        return best
    }
}
