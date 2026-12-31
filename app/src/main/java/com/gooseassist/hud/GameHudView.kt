package com.gooseassist.hud

import android.content.Context
import android.graphics.Canvas
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import com.gooseassist.util.TimeFmt

/**
 * 游戏画面 HUD：全屏透明图层上的自制提醒。
 * 玩家标签锚定在名牌旁、红点标记锚定在地图坐标、横幅置顶自动过期、徽章挂角落。
 */
class GameHudView(context: Context) : View(context) {

    private var elements: List<HudElement> = emptyList()
    private val trackingMap by lazy {com.gooseassist.assist.RouteMapView(context).apply {showRoute=false;compact=true}}
    private var renderedTracking: com.gooseassist.assist.TrackingPresentation?=null
    private var clueImage:com.gooseassist.assist.EvidenceImage?=null
    private var cluePhoto:com.gooseassist.assist.EvidencePhotoView?=null

    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val trailPath = Path()
    private val mapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val scanMap by lazy { context.assets.open("vision/mother_goose_display.png").use { BitmapFactory.decodeStream(it) } }
    // Same independently registered clean-map transform as RouteMapView; the two image sizes differ.
    private val cleanToReference = Matrix().apply { setValues(floatArrayOf(.961619826f,.0027885f,46.922702f,
        -.0027885f,.961619826f,13.20921f,0f,0f,1f)) }

    fun submit(next: List<HudElement>) {
        if(next.none {it is HudElement.RoleClue && it.card.image!=null}) {
            cluePhoto?.release();cluePhoto=null;clueImage=null
        }
        elements = next
        postInvalidate()
        // 横幅过期与计时条走秒都需要持续重绘
        if (next.any { it is HudElement.Banner || it is HudElement.TimerBar || it is HudElement.PlayerTrail || it is HudElement.PlayerBadge }) {
            postInvalidateDelayed(250)
        }
    }

    override fun onDetachedFromWindow() {
        cluePhoto?.release();cluePhoto=null;clueImage=null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val density = resources.displayMetrics.density
        val dp = { v: Float -> v * density }
        textPaint.textSize = dp(12f)
        ringPaint.strokeWidth = dp(3f)
        val now = SystemClock.elapsedRealtime()

        elements.forEach { element ->
            when (element) {
                is HudElement.CooldownBoard -> drawCooldownBoard(canvas,element,dp)
                is HudElement.SpeakerCard -> if(now<element.until) drawSpeaker(canvas,element,dp)
                is HudElement.TaskProgress -> drawTaskProgress(canvas,element,dp)
                is HudElement.RoleClue -> drawRoleClue(canvas,element.card,dp)
                is HudElement.TrackingPreview -> drawTracking(canvas,element.presentation,dp)
                is HudElement.MeetingRoleTag -> if (now < element.expiresAt) drawMeetingRoleTag(canvas, element, dp)
                is HudElement.CompanionHints -> drawCompanionHints(canvas, element, dp)
                is HudElement.ScanPreview -> drawScanPreview(canvas, element, dp)
                is HudElement.PlayerTag -> drawPlayerTag(canvas, element, dp)
                is HudElement.MapMarker -> drawMarker(canvas, element, dp, now)
                is HudElement.Badge -> drawBadge(canvas, element, dp)
                is HudElement.Banner -> if (element.untilElapsedMs > now) drawBanner(canvas, element, dp)
                is HudElement.TimerBar -> drawTimerBar(canvas, element, dp, now)
                is HudElement.PlayerTrail -> drawPlayerTrail(canvas, element, dp)
                is HudElement.PlayerBadge -> drawPlayerBadge(canvas, element, dp)
            }
        }
        if (elements.any {
            it is HudElement.TimerBar || it is HudElement.PlayerTrail || it is HudElement.PlayerBadge ||
                (it is HudElement.SpeakerCard && now<it.until) || (it is HudElement.Banner && it.untilElapsedMs > now)
        }) {
            postInvalidateDelayed(250)
        }
        if (elements.any { it is HudElement.MeetingRoleTag && now < it.expiresAt }) postInvalidateDelayed(50)
    }

    private fun drawTaskProgress(canvas:Canvas,element:HudElement.TaskProgress,dp:(Float)->Float) {
        textPaint.textSize=12f*resources.displayMetrics.scaledDensity;textPaint.textAlign=Paint.Align.LEFT
        val w=minOf(width*.4f,dp(400f));val left=width*.07f;val row=maxOf(dp(20f),textPaint.fontSpacing+dp(4f))
        val top=height*.83f;val lines=listOf(element.text,element.detail)
        pillPaint.color=0xA0203A2D.toInt();canvas.drawRoundRect(left,top,left+w,top+row*2+dp(12f),dp(7f),dp(7f),pillPaint)
        lines.forEachIndexed {i,s->
            val text=s.take(textPaint.breakText(s,true,w-dp(14f),null));val y=top+dp(6f)-textPaint.fontMetrics.top+row*i
            textPaint.style=Paint.Style.STROKE;textPaint.strokeWidth=dp(2.5f);textPaint.color=0xE0101A17.toInt();canvas.drawText(text,left+dp(7f),y,textPaint)
            textPaint.style=Paint.Style.FILL;textPaint.color=Color.WHITE;canvas.drawText(text,left+dp(7f),y,textPaint)
        }
    }

    private fun drawSpeaker(canvas:Canvas,card:HudElement.SpeakerCard,dp:(Float)->Float) {
        // Right of the task strip, below the roll-call prompt. Never cover the timer or the player list.
        if(card.lines.isEmpty())return
        val w=minOf(width*.46f,dp(400f))
        val x=width*.51f
        val pad=dp(7f)
        textPaint.textSize=minOf(12f*resources.displayMetrics.scaledDensity,height*.038f)
        textPaint.textAlign=Paint.Align.LEFT
        textPaint.style=Paint.Style.FILL
        val row=textPaint.fontSpacing+dp(4f)
        val bottom=height-dp(6f)
        val top=bottom-row*card.lines.size-dp(8f)
        pillPaint.color=0xE0203A2D.toInt()
        canvas.drawRoundRect(x,top,x+w,bottom,dp(8f),dp(8f),pillPaint)
        card.lines.forEachIndexed {i,line->
            textPaint.isFakeBoldText=i==0
            textPaint.color=if(i==0)0xFFFFE49F.toInt() else Color.WHITE
            canvas.drawText(fitted(line,w-2*pad),x+pad,top+dp(5f)-textPaint.ascent()+i*row,textPaint)
        }
        textPaint.isFakeBoldText=false
        textPaint.textSize=dp(12f)
    }

    private fun drawCooldownBoard(canvas:Canvas, board:HudElement.CooldownBoard, dp:(Float)->Float) {
        val lines=board.lines.take(4)
        if(lines.isEmpty()) return
        textPaint.textSize=dp(11f); textPaint.textAlign=Paint.Align.LEFT; textPaint.isFakeBoldText=true
        val row=maxOf(dp(17f),textPaint.fontSpacing+dp(2f))
        val maxText=lines.maxOf{textPaint.measureText(it.label+" "+it.remaining)}
        val w=minOf(width*.34f,maxText+dp(18f))
        val left=dp(10f); val top=dp(48f)
        pillPaint.color=0xE6203A2D.toInt()
        canvas.drawRoundRect(left,top,left+w,top+row*lines.size+dp(8f),dp(8f),dp(8f),pillPaint)
        lines.forEachIndexed { i,line ->
            textPaint.color=when { line.ready -> 0xFFE4EF92.toInt(); line.uncertain -> 0xFFB8D8C8.toInt(); else -> Color.WHITE }
            val text=line.label+" "+line.remaining
            val y=top+dp(4f)-textPaint.fontMetrics.top+row*i
            canvas.drawText(text.take(textPaint.breakText(text,true,w-dp(16f),null)),left+dp(8f),y,textPaint)
        }
        textPaint.isFakeBoldText=false; textPaint.textSize=dp(12f)
    }
    private fun drawRoleClue(canvas:Canvas,card:com.gooseassist.assist.RoleClueCard,dp:(Float)->Float) {
        val w=minOf(width*.26f,dp(280f));val left=width*.56f;val top=dp(10f)
        val lines=(listOf(card.title)+card.lines.flatMap {it.split('\n')}).take(8)
        textPaint.textSize=12f*resources.displayMetrics.scaledDensity;textPaint.textAlign=Paint.Align.LEFT
        val metrics=textPaint.fontMetrics;val row=maxOf(dp(20f),metrics.bottom-metrics.top+dp(4f));val picture=if(card.image!=null)w*.625f else 0f
        pillPaint.color=0xA0203A2D.toInt();canvas.drawRoundRect(left,top,left+w,top+row*lines.size+dp(12f)+picture,dp(7f),dp(7f),pillPaint)
        lines.forEachIndexed {i,s->
            val text=s.take(textPaint.breakText(s,true,w-dp(14f),null));val y=top+dp(6f)-metrics.top+row*i
            textPaint.style=Paint.Style.STROKE;textPaint.strokeWidth=dp(2.5f);textPaint.color=0xE0101A17.toInt();canvas.drawText(text,left+dp(7f),y,textPaint)
            textPaint.style=Paint.Style.FILL;textPaint.color=Color.WHITE;canvas.drawText(text,left+dp(7f),y,textPaint)
        }
        if(card.image!=null) {
            if(clueImage!=card.image) {cluePhoto?.release();clueImage=card.image;cluePhoto=com.gooseassist.assist.EvidencePhotoView(context,card.image) {postInvalidate()}}
            cluePhoto?.let {view->view.layout(0,0,w.toInt(),picture.toInt());canvas.save();canvas.translate(left,top+row*lines.size+dp(8f));view.draw(canvas);canvas.restore()}
        }
    }
    private fun drawTracking(canvas: Canvas,value: com.gooseassist.assist.TrackingPresentation,dp:(Float)->Float) {
        val w=minOf(width*.23f,dp(220f));val h=w*.72f
        val left=width*.52f;val top=dp(10f);val titleHeight=dp(25f)
        pillPaint.color=0xEE203A2D.toInt()
        canvas.drawRoundRect(left,top,left+w,top+h+titleHeight,dp(8f),dp(8f),pillPaint)
        textPaint.textSize=dp(11f);textPaint.color=0xFFF8F6EE.toInt()
        val caption="跟踪 ${value.frame.target}号 · "+if(value.frame.interrupted)"方向暂不可见" else TimeFmt.mmss(value.frame.lastOffsetMs ?: 0)
        canvas.drawText(caption,left+dp(8f),top+dp(17f),textPaint)
        trackingMap.layout(0,0,w.toInt(),h.toInt())
        if(renderedTracking!==value) {
            renderedTracking=value
            trackingMap.setRoute(value.frame.round,value.map,value.frame.points,emptyList(),bearings=value.frame.rays,mapId=value.frame.mapId)
            trackingMap.setInference(value.inference)
        }
        canvas.save();canvas.translate(left,top+titleHeight);canvas.clipRect(0f,0f,w,h);trackingMap.draw(canvas);canvas.restore()
    }

    private fun drawMeetingRoleTag(canvas: Canvas, tag: HudElement.MeetingRoleTag, dp: (Float) -> Float) {
        val metrics = android.util.DisplayMetrics()
        @Suppress("DEPRECATION")
        (context.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.getRealMetrics(metrics)
        val origin = IntArray(2); getLocationOnScreen(origin)
        val centerX = tag.x * metrics.widthPixels - origin[0]
        val centerY = tag.y * metrics.heightPixels - origin[1]
        textPaint.textSize = 12f * resources.displayMetrics.scaledDensity
        textPaint.isFakeBoldText = true
        val text = fitted("标注·${tag.label}", minOf(dp(150f), width * .24f) - dp(20f))
        val w = textPaint.measureText(text) + dp(16f)
        val h = textPaint.fontSpacing + dp(8f)
        val radius = tag.badgeWidth * metrics.widthPixels / 2
        // Above and beside the circle, keeping the game's nickname and body unobscured.
        var left = centerX + radius + dp(4f)
        if (left + w > width - dp(6f)) left = centerX - radius - dp(4f) - w
        left = left.coerceIn(dp(6f), (width - w - dp(6f)).coerceAtLeast(dp(6f)))
        val top = (centerY - radius - h - dp(2f)).coerceIn(dp(6f), (height - h - dp(6f)).coerceAtLeast(dp(6f)))
        pillPaint.color = 0xF5203A2D.toInt()
        canvas.drawRoundRect(left, top, left + w, top + h, dp(6f), dp(6f), pillPaint)
        textPaint.color = 0xFFE4EF92.toInt()
        canvas.drawText(text, left + dp(8f), top + (h - textPaint.ascent() - textPaint.descent()) / 2, textPaint)
        textPaint.isFakeBoldText = false; textPaint.textSize = dp(12f)
    }

    private fun fitted(text: String, maxWidth: Float): String {
        if (textPaint.measureText(text) <= maxWidth) return text
        val count = textPaint.breakText(text, true, (maxWidth - textPaint.measureText("…")).coerceAtLeast(0f), null)
        return text.take(count) + "…"
    }

    private fun drawCompanionHints(canvas: Canvas, hints: HudElement.CompanionHints, dp: (Float) -> Float) {
        textPaint.textSize = 13f * resources.displayMetrics.scaledDensity
        val gap = dp(10f)
        val lineHeight = textPaint.fontSpacing + dp(10f)
        val maxWidth = minOf(width * .48f, dp(340f))
        val top = maxOf(dp(70f), height * .24f)
        hints.lines.take(2).forEachIndexed { i, line ->
            val text = fitted(line, maxWidth - dp(if (hints.pointToMap) 44f else 24f))
            val w = textPaint.measureText(text) + dp(if (hints.pointToMap) 44f else 24f)
            val left = width - w - dp(12f)
            val y = top + i * (lineHeight + gap)
            pillPaint.color = 0xF0203A2D.toInt()
            canvas.drawRoundRect(left, y, left + w, y + lineHeight, dp(8f), dp(8f), pillPaint)
            textPaint.color = 0xFFF8F6EE.toInt()
            canvas.drawText(text, left + dp(12f), y + (lineHeight - textPaint.ascent() - textPaint.descent()) / 2, textPaint)
            if (hints.pointToMap && i == 0) {
                val x = left + w - dp(14f); val center = y + lineHeight / 2
                trailPaint.color = 0xFFE4EF92.toInt(); trailPaint.strokeWidth = dp(2f)
                trailPath.reset(); trailPath.moveTo(x - dp(8f), center + dp(5f)); trailPath.lineTo(x + dp(3f), center - dp(6f))
                trailPath.moveTo(x - dp(4f), center - dp(6f)); trailPath.lineTo(x + dp(3f), center - dp(6f)); trailPath.lineTo(x + dp(3f), center + dp(1f))
                canvas.drawPath(trailPath, trailPaint)
            }
        }
        textPaint.textSize = dp(12f)
    }

    private fun drawScanPreview(canvas: Canvas, preview: HudElement.ScanPreview, dp: (Float) -> Float) {
        if (width <= height) return
        val w = minOf(width * .28f, dp(250f))
        val left = dp(12f); val top = maxOf(dp(76f), height * .19f)
        textPaint.textSize = 12f * resources.displayMetrics.scaledDensity
        val lineHeight = textPaint.fontSpacing + dp(4f)
        val mapH = minOf((w - dp(16f)) * 1090f / 1540f, height * .32f)
        val h = mapH + lineHeight * 3 + dp(28f)
        pillPaint.color = 0xF0203A2D.toInt()
        canvas.drawRoundRect(left, top, left + w, top + h, dp(10f), dp(10f), pillPaint)
        textPaint.color = 0xFFF8F6EE.toInt()
        canvas.drawText(fitted(preview.caption, w - dp(20f)), left + dp(10f), top + dp(10f) - textPaint.ascent(), textPaint)
        val scale = minOf((w - dp(16f)) / 1540f, mapH / 1090f)
        val mapLeft = left + (w - 1540f * scale) / 2
        val mapTop = top + lineHeight + dp(10f)
        canvas.save()
        canvas.translate(mapLeft, mapTop); canvas.scale(scale, scale)
        canvas.drawBitmap(scanMap, cleanToReference, mapPaint)
        canvas.restore()
        fun px(point: HudMapPoint) = mapLeft + point.x * 1540f * scale
        fun py(point: HudMapPoint) = mapTop + point.y * 1090f * scale
        trailPaint.strokeWidth = dp(1.5f); trailPaint.color = 0xFFE4EF92.toInt(); trailPaint.alpha = 255
        preview.links.forEach { link ->
            val x1 = px(link.from); val y1 = py(link.from); val x2 = px(link.to); val y2 = py(link.to)
            canvas.drawLine(x1, y1, x2, y2, trailPaint)
            val angle = kotlin.math.atan2(y2 - y1, x2 - x1)
            for (turn in listOf(-.5f, .5f)) canvas.drawLine(x2, y2, x2 - dp(5f) * kotlin.math.cos(angle + turn), y2 - dp(5f) * kotlin.math.sin(angle + turn), trailPaint)
        }
        ringPaint.strokeWidth = dp(1.5f); ringPaint.color = 0xFFF8F6EE.toInt()
        preview.previous.forEach { canvas.drawCircle(px(it), py(it), dp(4f), ringPaint) }
        dotPaint.color = 0xFFFF6868.toInt()
        preview.current.forEach { point ->
            canvas.drawCircle(px(point), py(point), dp(3.5f), dotPaint)
            point.number?.let { n -> textPaint.color = 0xFFF8F6EE.toInt(); canvas.drawText(n.toString(), px(point) + dp(5f), py(point), textPaint) }
        }
        textPaint.color = 0xFFF8F6EE.toInt()
        val footer = mapTop + mapH + dp(8f) - textPaint.ascent()
        canvas.drawText(fitted(preview.change, w - dp(20f)), left + dp(10f), footer, textPaint)
        textPaint.color = 0xFFD5DFC9.toInt()
        canvas.drawText(fitted(if (preview.previous.isEmpty()) "已识别红点 · 可能有遗漏" else "空心上次 · 实心本次", w - dp(20f)), left + dp(10f), footer + lineHeight, textPaint)
        textPaint.textSize = dp(12f)
    }

    private fun levelColor(level: HudLevel): Int = when (level) {
        HudLevel.INFO -> 0xFF3A8F6B.toInt()
        HudLevel.WARN -> 0xFFB97F1F.toInt()
        HudLevel.DANGER -> 0xFFB03030.toInt()
    }

    private fun playerColor(name: String?): Int = when (name) {
        "红" -> 0xFFE04B4B.toInt(); "橙" -> 0xFFE8913C.toInt(); "黄" -> 0xFFE8C63C.toInt()
        "绿" -> 0xFF4BC26B.toInt(); "青" -> 0xFF4BC2B2.toInt(); "蓝" -> 0xFF4B7BE0.toInt()
        "紫" -> 0xFF9B5FE0.toInt(); "粉" -> 0xFFE05FA8.toInt(); "白" -> 0xFFE8E8E8.toInt()
        else -> 0xFFCCCCCC.toInt()
    }

    private fun drawPlayerTag(canvas: Canvas, tag: HudElement.PlayerTag, dp: (Float) -> Float) {
        val text = "${tag.number}号 ${tag.name}"
        val textW = textPaint.measureText(text)
        val padH = dp(6f)
        val padV = dp(3f)
        val w = textW + padH * 2
        val h = textPaint.textSize + padV * 2
        // 锚定在名牌框左上方，避免挡住玩家本体
        val left = tag.box.left
        val top = (tag.box.top - h - dp(2f)).coerceAtLeast(dp(40f))
        pillPaint.color = 0xD91C2B25.toInt()
        canvas.drawRoundRect(RectF(left, top, left + w, top + h), dp(8f), dp(8f), pillPaint)
        dotPaint.color = playerColor(tag.colorName)
        canvas.drawCircle(left + padH + dp(4f), top + h / 2, dp(4f), dotPaint)
        textPaint.color = Color.WHITE
        canvas.drawText(text, left + padH + dp(12f), top + h - padV - dp(2f), textPaint)
    }

    private fun drawMarker(canvas: Canvas, marker: HudElement.MapMarker, dp: (Float) -> Float, now: Long) {
        val pulse = 1f + 0.15f * ((now / 300L) % 2)
        val r = dp(10f) * pulse
        ringPaint.color = levelColor(marker.level)
        dotPaint.color = levelColor(marker.level)
        canvas.drawCircle(marker.x, marker.y, r, ringPaint)
        canvas.drawCircle(marker.x, marker.y, dp(4f), dotPaint)
        if (marker.label.isNotBlank()) {
            textPaint.color = levelColor(marker.level)
            canvas.drawText(marker.label, marker.x + r + dp(4f), marker.y + dp(4f), textPaint)
        }
    }

    private fun drawBadge(canvas: Canvas, badge: HudElement.Badge, dp: (Float) -> Float) {
        val text = badge.text
        val textW = textPaint.measureText(text)
        val padH = dp(8f)
        val padV = dp(4f)
        val w = textW + padH * 2
        val h = textPaint.textSize + padV * 2
        val left = when (badge.corner) {
            HudElement.Corner.TOP_LEFT -> dp(12f)
            HudElement.Corner.TOP_RIGHT -> width - w - dp(12f)
        }
        val top = if(badge.corner==HudElement.Corner.TOP_RIGHT)maxOf(dp(48f),height*.24f) else dp(48f)
        pillPaint.color = 0xE61C2B25.toInt()
        canvas.drawRoundRect(RectF(left, top, left + w, top + h), dp(10f), dp(10f), pillPaint)
        textPaint.color = 0xFFB8D8C8.toInt()
        canvas.drawText(text, left + padH, top + h - padV - dp(2f), textPaint)
    }

    private fun drawTimerBar(canvas: Canvas, timer: HudElement.TimerBar, dp: (Float) -> Float, now: Long) {
        val text = timer.label(now)
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.style = Paint.Style.FILL
        textPaint.textSize = dp(15f)
        val textW = textPaint.measureText(text)
        val padH = dp(14f)
        val padV = dp(6f)
        val w = textW + padH * 2
        val h = textPaint.textSize + padV * 2
        val rightEdge = when {
            elements.any { it is HudElement.TrackingPreview } -> width * .52f
            elements.any { it is HudElement.RoleClue } -> width * .56f
            else -> width.toFloat()
        }
        val left = minOf((width - w) / 2, rightEdge - dp(4f) - w).coerceAtLeast(0f)
        val top = dp(10f)
        pillPaint.color = when {
            timer.waiting -> 0xE6777777.toInt()
            timer.running -> 0xE61E9E72.toInt()
            else -> 0xE6C48600.toInt()
        }
        canvas.drawRoundRect(RectF(left, top, left + w, top + h), dp(12f), dp(12f), pillPaint)
        textPaint.color = Color.WHITE
        canvas.drawText(text, left + padH, top + h - padV - dp(2f), textPaint)
        textPaint.textSize = dp(12f)
    }

    private fun drawPlayerTrail(canvas: Canvas, trail: HudElement.PlayerTrail, dp: (Float) -> Float) {
        if (trail.points.size < 2) return
        trailPath.reset()
        trailPath.moveTo(trail.points.first().first, trail.points.first().second)
        trail.points.drop(1).forEach { trailPath.lineTo(it.first, it.second) }
        trailPaint.color = if (trail.isSelf) 0xFF35B879.toInt() else playerColor(trail.colorName)
        trailPaint.alpha = 190
        trailPaint.strokeWidth = dp(3f)
        canvas.drawPath(trailPath, trailPaint)
    }

    private fun drawPlayerBadge(canvas: Canvas, badge: HudElement.PlayerBadge, dp: (Float) -> Float) {
        val radius = dp(13f)
        dotPaint.color = if (badge.isSelf) 0xFF35B879.toInt() else playerColor(badge.colorName)
        canvas.drawCircle(badge.x, badge.y, radius, dotPaint)
        ringPaint.color = 0xFF1C2B25.toInt()
        ringPaint.strokeWidth = dp(2f)
        canvas.drawCircle(badge.x, badge.y, radius, ringPaint)
        val text = badge.number?.removeSuffix("号") ?: if (badge.isSelf) "我" else "?"
        textPaint.textSize = dp(12f)
        textPaint.color = if (badge.colorName == "白" && !badge.isSelf) 0xFF1C2B25.toInt() else Color.WHITE
        val textW = textPaint.measureText(text)
        val baseline = badge.y - (textPaint.ascent() + textPaint.descent()) / 2
        canvas.drawText(text, badge.x - textW / 2, baseline, textPaint)
        textPaint.textSize = dp(12f)
    }

    private fun drawBanner(canvas: Canvas, banner: HudElement.Banner, dp: (Float) -> Float) {
        val text = banner.text.take(40)
        textPaint.textSize = dp(14f)
        val textW = textPaint.measureText(text)
        val padH = dp(12f)
        val padV = dp(6f)
        val w = textW + padH * 2
        val h = textPaint.textSize + padV * 2
        val left = (width - w) / 2
        val top = dp(44f)
        pillPaint.color = levelColor(banner.level)
        canvas.drawRoundRect(RectF(left, top, left + w, top + h), dp(12f), dp(12f), pillPaint)
        textPaint.color = Color.WHITE
        canvas.drawText(text, left + padH, top + h - padV - dp(2f), textPaint)
        textPaint.textSize = dp(12f)
    }
}
