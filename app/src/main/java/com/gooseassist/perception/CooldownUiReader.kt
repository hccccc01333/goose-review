package com.gooseassist.perception

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.gooseassist.capture.OcrLine
import org.json.JSONObject
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import kotlin.math.*

data class CooldownUiRead(val lines: List<OcrLine>, val digitsRead: Int, val ambiguousLabels: Set<String> = emptySet())

/** Caption shape anchors the skill; the actual public cooldown font reads digits independently.
 * Reviewed kill/sabotage/scan captions have template support. Other skills still use OCR.
 */
class CooldownUiReader(private val context: Context) : AutoCloseable {
    private data class Glyph(val number: Int, val holes: Int, val normalized: Mat)
    private data class Caption(val label: String, val bitmap: Mat)
    private val settings = JSONObject(context.assets.open("vision/cooldown_ui/templates.json").bufferedReader().use { it.readText() })
    private val labelThreshold = settings.getDouble("labelThreshold")
    private val digitThreshold = settings.getDouble("digitThreshold")
    private val digitMargin = settings.getDouble("digitMargin")
    private fun asset(name: String): Mat {
        val image = context.assets.open("vision/cooldown_ui/$name").use { BitmapFactory.decodeStream(it) }
        val rgba = Mat(); val gray = Mat()
        try { org.opencv.android.Utils.bitmapToMat(image, rgba); Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY); return gray }
        finally { rgba.release(); image.recycle() }
    }
    private val glyphs = settings.getJSONArray("digits").let { array -> (0 until array.length()).map { i ->
        val row = array.getJSONObject(i); val mask = asset(row.getString("file"))
        try { Glyph(row.getInt("digit"), holes(mask), normalize(mask)) } finally { mask.release() }
    } }
    private val captions = settings.getJSONArray("captions").let { array -> (0 until array.length()).map { i ->
        val row = array.getJSONObject(i); Caption(row.getString("label"), asset(row.getString("file")))
    } }

    // Binary caption descriptors measured in the 304-wide action ROI on 16:10 tablets.
    // Keep the search local: e.g. the report button must never count as a skill.
    private data class Slot(val caption: Caption, val role: String, val x: Int, val y: Int)
    private val tablet = org.json.JSONArray(context.assets.open("vision/cooldown_ui/tablet.json")
        .bufferedReader().use { it.readText() }).let { slots ->
        List(slots.length()) { i ->
            val item = slots.getJSONObject(i)
            val rows = item.getJSONArray("rows")
            val w = item.getInt("width")
            val bitmap = Mat(rows.length(), w, CvType.CV_8UC1)
            bitmap.put(0, 0, ByteArray(w * rows.length()) { j ->
                if (rows.getInt(j / w) and (1 shl (w - 1 - j % w)) != 0) (-1).toByte() else 0
            })
            Slot(Caption(item.getString("label"), bitmap), item.getString("role"), item.getInt("x"), item.getInt("y"))
        }
    }

    private fun holes(mask: Mat): Int {
        val contours = mutableListOf<MatOfPoint>(); val hierarchy = Mat(); val copy = mask.clone()
        return try {
            Imgproc.findContours(copy, contours, hierarchy, Imgproc.RETR_CCOMP, Imgproc.CHAIN_APPROX_SIMPLE)
            (0 until hierarchy.cols()).count { hierarchy.get(0, it)[3] >= 0 }
        } finally { contours.forEach { it.release() }; copy.release(); hierarchy.release() }
    }
    private fun normalize(mask: Mat): Mat {
        val output = Mat.zeros(48, 48, CvType.CV_32FC1)
        val width = (mask.cols() * 36.0 / mask.rows()).roundToInt().coerceIn(1, 44)
        val scaled = Mat(); val target = output.submat(6, 42, (48 - width) / 2, (48 - width) / 2 + width)
        try {
            Imgproc.resize(mask, scaled, Size(width.toDouble(), 36.0), 0.0, 0.0, Imgproc.INTER_AREA)
            scaled.convertTo(target, CvType.CV_32FC1, 1.0 / 255)
        } finally { scaled.release(); target.release() }
        return output
    }
    private fun digit(mask: Mat): Int? {
        val topology = holes(mask); val normalized = normalize(mask); val score = Mat()
        return try {
            val scores = glyphs.filter { it.holes == topology }.map { glyph ->
                Imgproc.matchTemplate(normalized, glyph.normalized, score, Imgproc.TM_CCOEFF_NORMED)
                glyph.number to score.get(0, 0)[0]
            }.groupBy({ it.first }, { it.second }).map { (number, values) -> number to values.max() }.sortedByDescending { it.second }
            val best = scores.firstOrNull() ?: return null
            if (best.second < digitThreshold || scores.getOrNull(1)?.let { best.second - it.second < digitMargin } == true) null else best.first
        } finally { normalized.release(); score.release() }
    }

    fun read(image: Bitmap, role: String? = null): CooldownUiRead = readAtWhiteFloor(image,176,role=role)
    fun readScanNormal(image: Bitmap): CooldownUiRead = readAtWhiteFloor(image,176,true)

    /** The map overlay dims this unchanged control. Never fall back to free OCR on map text. */
    fun readScanMap(image: Bitmap): Pair<CooldownUiRead,String> {
        val bright=readAtWhiteFloor(image,176,true)
        ScanCooldownConsensus.select(listOf(bright),image.width,image.height,1)?.let {return it to "SCAN_MAP_BRIGHT"}
        val dim=listOf(48,56,60,61,64).map {readAtWhiteFloor(image,it,true)}
        val supported=ScanCooldownConsensus.select(dim,image.width,image.height)
        return (supported ?: CooldownUiRead(emptyList(),0,setOf("扫描"))) to "SCAN_MAP_DIM_CONSENSUS"
    }

    internal fun readAtWhiteFloor(image: Bitmap,whiteFloor: Int,scanOnly: Boolean=false, role: String?=null): CooldownUiRead {
        require(whiteFloor in 1..255)
        val rgba = Mat(); val scaled = Mat(); val mask = Mat(); val result = mutableListOf<OcrLine>(); var read = 0
        val ambiguous = mutableSetOf<String>()
        try {
            org.opencv.android.Utils.bitmapToMat(image, rgba)
            val height = (image.height * 304.0 / image.width).roundToInt().coerceAtLeast(1)
            Imgproc.resize(rgba, scaled, Size(304.0, height.toDouble()), 0.0, 0.0, Imgproc.INTER_LINEAR)
            Core.inRange(scaled, Scalar(whiteFloor.toDouble(), whiteFloor.toDouble(), whiteFloor.toDouble(), 0.0), Scalar(255.0, 255.0, 255.0, 255.0), mask)
            val searchX=if(scanOnly)(mask.cols()*.24).toInt() else 0
            val searchY=if(scanOnly)(mask.rows()*.58).toInt() else 0
            val searchRight=if(scanOnly)(mask.cols()*.46).toInt() else mask.cols()
            val searchBottom=if(scanOnly)(mask.rows()*.82).toInt() else mask.rows()
            if(searchRight<=searchX || searchBottom<=searchY)return CooldownUiRead(emptyList(),0)
            val factor = image.width / 304.0
            fun line(text: String, box: Rect) = OcrLine(text, (box.x * factor).roundToInt(), (box.y * factor).roundToInt(),
                ((box.x + box.width) * factor).roundToInt(), ((box.y + box.height) * factor).roundToInt())
            val slots = tablet.filter { !scanOnly && role != null && height in 235..245 && (it.role.isEmpty() || it.role == role) }
            for (caption in slots.map { it.caption } + captions) {
                if (caption.label in ambiguous || result.any { it.text == caption.label }) continue
                val slot = slots.firstOrNull { it.caption === caption }
                val leftEdge = slot?.let { it.x - 6 } ?: searchX
                val topEdge = slot?.let { it.y - 6 } ?: searchY
                if(scanOnly && caption.label!="扫描")continue
                var best: Rect? = null; var peak = labelThreshold
                val candidates = mutableListOf<Rect>()
                val template = Mat(); val correlation = Mat()
                val search=mask.submat(topEdge,slot?.let { it.y+14 } ?: searchBottom,
                    leftEdge,slot?.let { it.x+caption.bitmap.cols()+6 } ?: searchRight)
                if (slot != null) peak = .69
                try { for (h in (if (slot == null) 6..10 else 7..7)) {
                    val w = (caption.bitmap.cols() * h.toDouble() / caption.bitmap.rows()).roundToInt().coerceAtLeast(1)
                    if (h > search.rows() || w > search.cols()) continue
                    Imgproc.resize(caption.bitmap, template, Size(w.toDouble(), h.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
                    Imgproc.matchTemplate(search, template, correlation, Imgproc.TM_CCOEFF_NORMED)
                    val found = Core.minMaxLoc(correlation)
                    if (found.maxVal > peak) { peak = found.maxVal; best = Rect(leftEdge+found.maxLoc.x.toInt(), topEdge+found.maxLoc.y.toInt(), w, h) }
                    if (found.maxVal >= (if (slot == null) labelThreshold else .69)) {
                        candidates += Rect(leftEdge+found.maxLoc.x.toInt(), topEdge+found.maxLoc.y.toInt(), w, h)
                        val left = (found.maxLoc.x.toInt() - w).coerceAtLeast(0)
                        val top = (found.maxLoc.y.toInt() - h).coerceAtLeast(0)
                        val right = (found.maxLoc.x.toInt() + w + 1).coerceAtMost(correlation.cols())
                        val bottom = (found.maxLoc.y.toInt() + h + 1).coerceAtMost(correlation.rows())
                        val suppress = correlation.submat(top, bottom, left, right)
                        try { suppress.setTo(Scalar(-1.0)) } finally { suppress.release() }
                        val second = Core.minMaxLoc(correlation)
                        if (second.maxVal >= labelThreshold) candidates += Rect(leftEdge+second.maxLoc.x.toInt(), topEdge+second.maxLoc.y.toInt(), w, h)
                    }
                } } finally { search.release();template.release(); correlation.release() }
                val label = best ?: continue
                if (candidates.any { candidate -> abs(candidate.x + candidate.width / 2.0 - label.x - label.width / 2.0) > label.width ||
                    abs(candidate.y + candidate.height / 2.0 - label.y - label.height / 2.0) > label.height * 2 }) {
                    ambiguous += caption.label
                    continue
                }
                result += line(caption.label, label)
                fun unclear() { ambiguous += caption.label; result.removeAll { it.text == caption.label } }
                val x = (label.x + label.width / 2.0 - label.height * 2.6).toInt().coerceAtLeast(0)
                val y = (label.y - label.height * 4.5).toInt().coerceAtLeast(0)
                val right = (label.x + label.width / 2.0 + label.height * 2.6).roundToInt().coerceAtMost(mask.cols())
                val bottom = (label.y - label.height * .5).roundToInt().coerceAtMost(mask.rows())
                if (right <= x || bottom <= y) continue
                val window = mask.submat(y, bottom, x, right)
                val labels = Mat(); val stats = Mat(); val centers = Mat()
                try {
                    val n = Imgproc.connectedComponentsWithStats(window, labels, stats, centers)
                    val components = (1 until n).map { index -> Rect(stats.get(index, 0)[0].toInt(), stats.get(index, 1)[0].toInt(),
                        stats.get(index, 2)[0].toInt(), stats.get(index, 3)[0].toInt()) to stats.get(index,4)[0].toInt() }
                    val boxes = components.map {it.first}
                        .filter { it.height >= label.height * 1.4 && it.height <= label.height * 3 &&
                            it.width >= 1 && it.width <= it.height * 1.15 }.sortedBy { it.x }
                    if (boxes.isEmpty()) continue
                    if (boxes.size > 3 || boxes.maxOf { it.height } > boxes.minOf { it.height } * 1.4) { unclear(); continue }
                    if (boxes.maxOf { it.y + it.height } - boxes.minOf { it.y + it.height } > label.height * .6) { unclear(); continue }
                    if (boxes.zipWithNext().any { (a, b) -> b.x - a.x - a.width > maxOf(a.height, b.height) * .85 }) { unclear(); continue }
                    val left = boxes.first().x; val edge = boxes.last().x + boxes.last().width
                    if (abs(x + (left + edge) / 2.0 - label.x - label.width / 2.0) > label.height * .5) { unclear(); continue }
                    val digits = boxes.map { box -> val glyph = window.submat(box); try { digit(glyph) } finally { glyph.release() } }
                    if (digits.any { it == null }) { unclear(); continue }
                    val baseline=boxes.maxOf {it.y+it.height}
                    val decimal=components.filter {(b,area)->b !in boxes && area>=3 && b.width<=label.height*.65 && b.height<=label.height*.65 &&
                        abs(b.y+b.height-baseline)<=maxOf(2.0,label.height*.4)}.mapNotNull {(dot,_)->
                        boxes.zipWithNext().indexOfFirst {(a,b)->dot.x>=a.x+a.width && dot.x+dot.width<=b.x}.takeIf {it>=0}?.let {it+1}
                    }
                    if(decimal.size>1) {unclear();continue}
                    val value=if(decimal.isEmpty())digits.joinToString("") else decimal.single().let {at->digits.take(at).joinToString("")+"."+digits.drop(at).joinToString("")}
                    val reading=com.gooseassist.detect.CooldownReading.parse(value)
                    if (reading == null) { unclear(); continue }
                    val top = boxes.minOf { it.y }; val end = boxes.maxOf { it.y + it.height }
                    result += line(reading.text, Rect(x + left, y + top, edge - left, end - top)); read++
                } finally { window.release(); labels.release(); stats.release(); centers.release() }
            }
            return CooldownUiRead(result, read, ambiguous)
        } finally { rgba.release(); scaled.release(); mask.release() }
    }
    override fun close() { glyphs.forEach { it.normalized.release() }; captions.forEach { it.bitmap.release() }; tablet.forEach { it.caption.bitmap.release() } }
}
