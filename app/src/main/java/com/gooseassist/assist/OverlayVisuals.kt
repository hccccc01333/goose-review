package com.gooseassist.assist

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.widget.ImageButton

/** Shared, opaque surfaces keep game motion from competing with overlay text. */
internal object OverlayVisuals {
    const val surface = 0xFF142541.toInt()
    const val raised = 0xFF263E63.toInt()
    const val ink = 0xFFFBFCFF.toInt()
    const val muted = 0xFFC3D2EB.toInt()
    const val accent = 0xFF9EC8FF.toInt()
    const val line = 0xFF456393.toInt()

    fun shape(context: Context, color: Int, radius: Float = 12f, border: Boolean = false) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius * context.resources.displayMetrics.density
        if (border) setStroke(context.resources.displayMetrics.density.toInt().coerceAtLeast(1), line)
    }

    fun touch(context: Context, color: Int = raised, radius: Float = 12f): RippleDrawable =
        RippleDrawable(ColorStateList.valueOf(0x24FFFFFF), shape(context, color, radius), shape(context, -1, radius))

    fun iconButton(context: Context, label: String, glyph: Glyph, action: () -> Unit) = ImageButton(context).apply {
        contentDescription = label
        setImageDrawable(Mark(glyph))
        background = touch(context, surface)
        val inset = (14 * resources.displayMetrics.density).toInt()
        setPadding(inset, inset, inset, inset)
        setOnClickListener { action() }
    }

    enum class Glyph(val path:String?=null) {
        CLOSE, SETTINGS, MARK,
        SPARK("M12 2L15 9L22 12L15 15L12 22L9 15L2 12L9 9Z"),
        ROUTE("M7 17L10 10M14 9L17 6M7 19a2.5 2.5 0 1 1 -5 0a2.5 2.5 0 1 1 5 0M14 8a2.5 2.5 0 1 1 -5 0a2.5 2.5 0 1 1 5 0M22 4a2.5 2.5 0 1 1 -5 0a2.5 2.5 0 1 1 5 0"),
        PEOPLE("M12 8a3.5 3.5 0 1 1 -7 0a3.5 3.5 0 1 1 7 0M2 20Q2 14 8.5 14T15 20ZM16 5Q22 8 16 11M17 14Q22 15 22 20H19"),
        FLAG("M5 21V4Q9 2 13 4T21 4V14Q17 16 13 14T5 14"),
        NOTES("M5 4H19V21H5ZM9 2V6M15 2V6M9 11H15M9 16H13"),
        LOCATION("M12 22Q4 14 4 10a8 8 0 1 1 16 0Q20 14 12 22ZM15 10a3 3 0 1 1 -6 0a3 3 0 1 1 6 0"),
        CLOCK("M21 12a9 9 0 1 1 -18 0a9 9 0 1 1 18 0M12 7V12L16 15")
    }

    class Mark(private val glyph: Glyph) : Drawable() {
        private val symbol = glyph.path?.let { androidx.core.graphics.PathParser.createPathFromPathData(it) }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if(glyph==Glyph.SPARK)0xffded2ff.toInt() else if(symbol!=null) 0xFF355A9A.toInt() else ink; style = Paint.Style.STROKE; strokeWidth = 1.8f
            strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        override fun draw(canvas: Canvas) {
            canvas.save()
            canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
            canvas.scale(bounds.width() / 24f, bounds.height() / 24f)
            when (glyph) {
                Glyph.CLOSE -> { canvas.drawLine(6f, 6f, 18f, 18f, paint); canvas.drawLine(18f, 6f, 6f, 18f, paint) }
                Glyph.SETTINGS -> {
                    for (y in listOf(6f, 12f, 18f)) canvas.drawLine(4f, y, 20f, y, paint)
                    for ((x, y) in listOf(9f to 6f, 15f to 12f, 9f to 18f)) {
                        paint.style = Paint.Style.FILL; paint.color = surface; canvas.drawCircle(x, y, 2.7f, paint)
                        paint.style = Paint.Style.STROKE; paint.color = ink; canvas.drawCircle(x, y, 2.2f, paint)
                    }
                }
                Glyph.MARK -> {
                    canvas.drawCircle(12f, 12f, 7f, paint)
                    canvas.drawLine(12f, 2f, 12f, 5f, paint); canvas.drawLine(12f, 19f, 12f, 22f, paint)
                    canvas.drawLine(2f, 12f, 5f, 12f, paint); canvas.drawLine(19f, 12f, 22f, 12f, paint)
                    paint.style = Paint.Style.FILL; canvas.drawCircle(12f, 12f, 2f, paint); paint.style = Paint.Style.STROKE
                }
                else -> symbol?.let {canvas.drawPath(it,paint)}
            }
            canvas.restore()
        }
        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
        @Suppress("DEPRECATION") override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
