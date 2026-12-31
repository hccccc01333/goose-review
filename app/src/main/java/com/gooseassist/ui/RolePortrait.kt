package com.gooseassist.ui

import android.content.Context
import android.graphics.*
import com.gooseassist.assist.ServiceLocator

/** Original typographic labels, never used as visual recognition templates. */
internal fun Context.rolePortrait(id: String, hero: Boolean = false): Bitmap? {
    val role = ServiceLocator.rolesRepository.byId(id) ?: return null
    val (ink, paper) = when (role.faction) {
        "duck" -> 0xff9b3249.toInt() to 0xffffe2de.toInt()
        "neutral" -> 0xff573ea6.toInt() to 0xffeae3ff.toInt()
        else -> 0xff155d66.toInt() to 0xffcdf4e6.toInt()
    }
    val side = if (hero) 384 else 128
    val image = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(image)
    canvas.scale(side / 128f, side / 128f)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    if (hero) {
        canvas.drawColor(ink)
        p.color = paper
        p.alpha = 55
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.2f
        for (r in 16..110 step 12) canvas.drawCircle(94f, 66f, r.toFloat(), p)
        p.style = Paint.Style.FILL
        p.color = paper
        val path = Path().apply {
            moveTo(26f, 82f);lineTo(56f, 51f);lineTo(76f, 70f);lineTo(104f, 42f)
        }
        p.style = Paint.Style.STROKE
        p.strokeWidth = 3f
        p.strokeJoin = Paint.Join.ROUND
        canvas.drawPath(path, p)
        p.style = Paint.Style.FILL
        for ((x, y) in listOf(26f to 82f,56f to 51f,76f to 70f,104f to 42f)) {
            p.color = paper
            canvas.drawCircle(x, y, 6f, p)
            p.color = ink
            canvas.drawCircle(x, y, 2.5f, p)
        }
        return image
    }
    p.color = paper
    canvas.drawCircle(64f, 64f, 62f, p)
    val label = role.name.removePrefix("觉醒").take(2)
    p.color = ink
    p.typeface = Typeface.DEFAULT_BOLD
    p.textAlign = Paint.Align.CENTER
    p.textSize = if (label.length == 1) 70f else 48f
    canvas.drawText(label, 64f, 64f - (p.ascent() + p.descent()) / 2f, p)
    if (id.startsWith("awaken_")) canvas.drawRoundRect(44f,99f,84f,105f,3f,3f,p)
    return image
}
