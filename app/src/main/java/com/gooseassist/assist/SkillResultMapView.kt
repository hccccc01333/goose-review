package com.gooseassist.assist

import android.content.Context
import android.graphics.*
import android.view.View
import com.gooseassist.roleintel.RoleIntel
import kotlin.math.*

/** Actual detected geometry on its independently fitted map, without screenshot/debug overlays. */
class SkillResultMapView(context: Context) : View(context) {
    private var intel: RoleIntel? = null
    private var map: Bitmap? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    fun setResult(result: RoleIntel?, bitmap: Bitmap?) { intel = result; map = bitmap; invalidate() }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bitmap = map ?: return
        val i = intel ?: return
        val fit = i.engineer?.range?.mapFit ?: i.localScan?.mapFit ?: return
        val scale = min(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
        val left = (width - bitmap.width * scale) / 2f
        val top = (height - bitmap.height * scale) / 2f
        paint.style = Paint.Style.FILL; paint.alpha = 255
        canvas.drawBitmap(bitmap, null, RectF(left, top, left + bitmap.width * scale, top + bitmap.height * scale), paint)
        fun project(x: Float, y: Float) = PointF(
            left + ((fit.a * x + fit.b * y + fit.tx) / fit.width * bitmap.width * scale).toFloat(),
            top + ((fit.c * x + fit.d * y + fit.ty) / fit.height * bitmap.height * scale).toFloat())
        canvas.save(); canvas.clipRect(left, top, left + bitmap.width * scale, top + bitmap.height * scale)
        i.engineer?.range?.circles?.forEach { circle ->
            path.reset()
            for (step in 0..64) {
                val angle = step * 2 * PI / 64
                val p = project(circle.x + circle.radius * cos(angle).toFloat(), circle.y + circle.radius * sin(angle).toFloat())
                if (step == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            }
            path.close(); paint.style = Paint.Style.FILL; paint.color = 0x44FF5050; canvas.drawPath(path, paint)
            paint.style = Paint.Style.STROKE; paint.strokeWidth = 3 * resources.displayMetrics.density
            paint.color = 0xFFFF7777.toInt(); canvas.drawPath(path, paint)
        }
        i.localScan?.points?.forEach { spot ->
            val p = project(spot.x, spot.y); paint.style = Paint.Style.FILL; paint.color = 0xFFFF7777.toInt()
            canvas.drawCircle(p.x, p.y, 6 * resources.displayMetrics.density, paint)
            spot.number?.let { number ->
                paint.color = Color.WHITE; paint.textSize = 15 * resources.displayMetrics.scaledDensity
                canvas.drawText("${number}号", p.x + 9 * resources.displayMetrics.density, p.y, paint)
            }
        }
        canvas.restore()
    }
}
