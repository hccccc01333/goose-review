package com.gooseassist.perception

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream

/**
 * One mini-map frame collected during an action round, in the only form the post-meeting batch
 * solve needs: pixels plus capture-time labels. No pose, confidence or accept/reject decision is
 * stored here — weak frames stay observations of the round, not gaps.
 */
data class BufferedMinimapFrame(
    val at: Long,
    val jpeg: ByteArray,
    /** Room label read at capture time, when OCR had one; a hint for the solver, never a result. */
    val room: String?,
    /** Map identity known at capture time; the first frames of a round may predate selection. */
    val mapId: String?,
    /** True when the green self marker was present, so the solver can weight this frame. */
    val markerFound: Boolean
)

/**
 * Compression seam. Production uses [BitmapFrameEncoder]; JVM unit tests inject a fake because
 * android.graphics.Bitmap cannot be encoded off-device.
 */
interface FrameEncoder {
    fun encode(bitmap: Bitmap): ByteArray?
}

/**
 * Default encoder: normalize the crop to 300x310 — the size the existing SIFT pipeline resizes
 * every mini-map crop to — then JPEG-compress it at [quality]. A capture that is already 300x310
 * (the fast pipeline's ROI on a 2560x1600 screen) is compressed without an extra bitmap copy.
 * The source bitmap is never modified and never retained; only the returned bytes escape.
 */
class BitmapFrameEncoder(private val quality: Int = 60) : FrameEncoder {
    override fun encode(bitmap: Bitmap): ByteArray? {
        val scaled = if (bitmap.width == CROP_WIDTH && bitmap.height == CROP_HEIGHT) bitmap
            else Bitmap.createScaledBitmap(bitmap, CROP_WIDTH, CROP_HEIGHT, true)
        try {
            val out = ByteArrayOutputStream(TYPICAL_JPEG_BYTES)
            return if (scaled.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(1, 100), out)) out.toByteArray() else null
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    companion object {
        /** Shared with FastMinimapTracker/MapIdentityReader: Mat 300 columns x 310 rows. */
        const val CROP_WIDTH = 300
        const val CROP_HEIGHT = 310
        /** Allocation hint only; actual size accounting always uses the encoded bytes. */
        private const val TYPICAL_JPEG_BYTES = 16 * 1024
    }
}

/**
 * In-round mini-map collector. Action play only appends frames here; the whole-round solve runs
 * after the bell from [drain], so this class never localizes, scores or filters weak frames.
 * No disk IO and no Bitmap retention: every offer synchronously encodes and keeps only JPEG bytes.
 *
 * Memory is bounded twice, because frame size and frame count fail independently: [capacityBytes]
 * caps the exact JPEG payload, [capacityFrames] caps the count, and [minIntervalMs] caps the
 * sampling rate. Both caps evict the oldest frames, so a full buffer always holds the newest
 * evidence. Timestamps come from elapsedRealtime and must strictly increase; a repeated or
 * backwards timestamp is dropped and counted, never silently reordered.
 */
class MinimapRoundBuffer(
    private val capacityBytes: Int = DEFAULT_CAPACITY_BYTES,
    private val capacityFrames: Int = DEFAULT_CAPACITY_FRAMES,
    private val minIntervalMs: Long = DEFAULT_MIN_INTERVAL_MS,
    private val encoder: FrameEncoder
) {
    private val frames = ArrayDeque<BufferedMinimapFrame>()
    private var storedBytes = 0
    private var lastAcceptedAt = Long.MIN_VALUE
    private var intervalDrops = 0
    private var orderingDrops = 0
    private var capacityDrops = 0
    private var failedEncodes = 0

    init {
        require(capacityBytes > 0) { "capacityBytes must be positive" }
        require(capacityFrames > 0) { "capacityFrames must be positive" }
        require(minIntervalMs >= 0) { "minIntervalMs must not be negative" }
    }

    /**
     * Encodes and appends one frame when [at] is strictly after the last accepted frame and at
     * least [minIntervalMs] later. Encoding runs on the caller thread under the buffer lock, so
     * call it from the capture worker, not from the image-available callback. [bitmap] is used
     * only for the duration of this call.
     *
     * Returns true only when the frame is in the buffer after capacity eviction. A failed or
     * empty encode, a throttled timestamp and a frame larger than the whole byte budget all
     * return false and are counted; only an accepted frame advances the sampling anchor.
     */
    @Synchronized
    fun offer(bitmap: Bitmap, at: Long, room: String?, mapId: String?, markerFound: Boolean): Boolean {
        if (lastAcceptedAt != Long.MIN_VALUE) {
            if (at <= lastAcceptedAt) {intervalDrops++;orderingDrops++;return false}
            if (at - lastAcceptedAt < minIntervalMs) {intervalDrops++;return false}
        }
        val jpeg = try {
            encoder.encode(bitmap)
        } catch (ignored: Throwable) {
            // A broken encoder must not break the capture loop; the next frame is retried.
            failedEncodes++
            return false
        }
        if (jpeg == null || jpeg.isEmpty()) {failedEncodes++;return false}
        if (jpeg.size > capacityBytes) {capacityDrops++;return false}
        frames.addLast(BufferedMinimapFrame(at, jpeg, room, mapId, markerFound))
        storedBytes += jpeg.size
        lastAcceptedAt = at
        // Evict whole frames, oldest first, until both the count and the byte payload fit.
        while (frames.size > capacityFrames || storedBytes > capacityBytes) {
            storedBytes -= frames.removeFirst().jpeg.size
            capacityDrops++
        }
        return true
    }

    /**
     * Takes every buffered frame, oldest first, and empties the buffer. The caller owns the
     * returned frames and is responsible for the background solve. The timestamp anchor survives
     * this call, so a stale frame captured before a meeting cannot slip into the next round.
     */
    @Synchronized
    fun drain(): List<BufferedMinimapFrame> {
        if (frames.isEmpty()) return emptyList()
        val drained = ArrayList<BufferedMinimapFrame>(frames.size)
        while (frames.isNotEmpty()) drained += frames.removeFirst()
        storedBytes = 0
        return drained
    }

    /** Already encoded at source capture time, independently of scene-preview delivery. */
    @Synchronized fun offerEncoded(frame: BufferedMinimapFrame): Boolean {
        if(lastAcceptedAt!=Long.MIN_VALUE) {
            if(frame.at<=lastAcceptedAt) {intervalDrops++;orderingDrops++;return false}
            if(frame.at-lastAcceptedAt<minIntervalMs) {intervalDrops++;return false}
        }
        if(frame.jpeg.isEmpty()) {failedEncodes++;return false}
        if(frame.jpeg.size>capacityBytes) {capacityDrops++;return false}
        frames.addLast(frame);storedBytes+=frame.jpeg.size;lastAcceptedAt=frame.at
        while(frames.size>capacityFrames || storedBytes>capacityBytes) {
            storedBytes-=frames.removeFirst().jpeg.size;capacityDrops++
        }
        return true
    }

    /** Excludes meeting images captured before its phase transition reached the consumer. */
    @Synchronized fun drainWindow(anchor: Long,endExclusive: Long): List<BufferedMinimapFrame> {
        val result=frames.filter {it.at in anchor until endExclusive}
        frames.removeAll {it.at in anchor until endExclusive}
        storedBytes=frames.sumOf {it.jpeg.size}
        return result
    }

    /** Drops buffered frames (e.g. an aborted game) without resetting the diagnostic counters. */
    @Synchronized
    fun clear() {
        frames.clear()
        storedBytes = 0
    }

    @get:Synchronized val size: Int get() = frames.size
    @get:Synchronized val bytes: Int get() = storedBytes
    @get:Synchronized val droppedByInterval: Int get() = intervalDrops
    /** Subset of [droppedByInterval]: timestamps that repeated or moved backwards. */
    @get:Synchronized val droppedOutOfOrder: Int get() = orderingDrops
    @get:Synchronized val droppedByCapacity: Int get() = capacityDrops
    @get:Synchronized val encodeFailures: Int get() = failedEncodes

    /** One-line diagnostic summary; cheap enough for a periodic debug log. */
    @Synchronized
    fun stats(): String =
        "frames=$size bytes=$bytes capacity=$capacityFrames/$capacityBytes " +
            "throttled=$droppedByInterval outOfOrder=$droppedOutOfOrder " +
            "evicted=$droppedByCapacity encodeFailed=$encodeFailures"

    companion object {
        /** 12 MB of JPEG payload; at a typical 8..14 KB per frame that is ~850..1500 frames. */
        const val DEFAULT_CAPACITY_BYTES = 12 * 1024 * 1024
        /** 1200 frames: a whole 10-minute round at 2 Hz, or the newest ~6 minutes at 3.3 Hz. */
        const val DEFAULT_CAPACITY_FRAMES = 1200
        /** 300 ms = 3.3 samples/s: enough to see room transitions, cheap to JPEG-encode. */
        const val DEFAULT_MIN_INTERVAL_MS = 300L
    }
}
