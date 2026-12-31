package com.gooseassist.meeting

import kotlin.math.roundToInt

/**
 * Resolution/aspect independent meeting design space.
 *
 * The meeting UI is authored on a 1280-wide design canvas. OcrLine boxes produced from a
 * 1280-wide state bitmap are already in this space: x in 0..designWidth and y in 0..designHeight.
 * Do **not** turn y into a fraction of screen height: on a 20:9 phone designHeight is 576 while
 * prompts/cards stay at the same design-pixel y as on a 16:10 tablet (designHeight 800).
 *
 * Top-anchored elements use fixed reference design pixels (16:10 was 800 tall). Bottom-anchored
 * elements (task bar, input row) use [bottomAnchorY]. Screen-centred overlays use [centerY].
 */
data class UiDesignSpace(
    val frameWidth: Int,
    val frameHeight: Int,
    /** Width of the OCR/state coordinate system; OcrLine boxes are assumed to use this width. */
    val designWidth: Int = REFERENCE_DESIGN_WIDTH.toInt(),
) {
    init {
        require(frameWidth > 0 && frameHeight > 0) { "frame size must be positive" }
        require(designWidth > 0) { "design width must be positive" }
    }

    /** frame pixels -> design units. */
    val scale: Float = designWidth.toFloat() / frameWidth

    /** Actual available height in design units (20:9 phone = 576, 16:10 tablet = 800). */
    val designHeight: Float = frameHeight * scale

    fun frameX(designX: Float): Int = (designX / scale).roundToInt()
    fun frameY(designY: Float): Int = (designY / scale).roundToInt()
    fun designX(frameX: Float): Float = frameX * scale
    fun designY(frameY: Float): Float = frameY * scale

    /** Convert a 16:10 reference design-y (in an 800-tall canvas) to current design pixels. */
    fun topAnchoredY(referenceFraction: Float): Float = referenceFraction * REFERENCE_DESIGN_HEIGHT

    /** Bottom-anchored elements: e.g. task-title top edge is ~52 design px above screen bottom. */
    fun bottomAnchorY(marginDesignPx: Float): Float = designHeight - marginDesignPx

    /** Screen-centred overlays (e.g. opening block / result animation). */
    fun centerY(offsetDesignPx: Float = 0f): Float = designHeight / 2f + offsetDesignPx

    /**
     * The report opening is a vertically centred overlay: on 16:10 its title centre is 163 design
     * px; on 20:9 the whole block moves up by (576-800)/2 = -112 design px. Use this only as a
     * sanity/fallback anchor - the parser locates the actual title and anchors to it.
     */
    fun openingTranslationY(): Float = (designHeight - REFERENCE_DESIGN_HEIGHT) / 2f

    fun openingTitleFallbackCenterY(): Float =
        REFERENCE_OPENING_TITLE_CENTER_Y + openingTranslationY()

    companion object {
        const val REFERENCE_DESIGN_WIDTH = 1280
        const val REFERENCE_DESIGN_HEIGHT = 800f
        /** Centre y of the report title on the 16:10 reference frame (state coords 1280x800). */
        const val REFERENCE_OPENING_TITLE_CENTER_Y = 163f

        fun fromFrameWidth(frameWidth: Int, frameHeight: Int, designWidth: Int = REFERENCE_DESIGN_WIDTH) =
            UiDesignSpace(frameWidth, frameHeight, designWidth)

        /** Design space for a bitmap whose pixel size is [bitmapWidth] x [bitmapHeight]. */
        fun fromBitmapSize(bitmapWidth: Int, bitmapHeight: Int, stateWidth: Int = REFERENCE_DESIGN_WIDTH) =
            UiDesignSpace(bitmapWidth, bitmapHeight, stateWidth)
    }
}
