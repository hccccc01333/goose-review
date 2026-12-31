package com.gooseassist.hud

import com.gooseassist.assist.TimerSnapshot
import com.gooseassist.detect.Phase
import com.gooseassist.util.TimeFmt

/** HUD 元素的屏幕坐标包围盒（像素） */
data class HudBox(val left: Float, val top: Float, val right: Float, val bottom: Float)

/** 预警级别：决定横幅与标记的配色 */
enum class HudLevel { INFO, WARN, DANGER }
data class HudMapPoint(val x: Float, val y: Float, val number: Int? = null)
data class HudMapLink(val from: HudMapPoint, val to: HudMapPoint)

/**
 * 直接绘制在游戏画面上的自制元素（全屏透明图层，Canvas 渲染）。
 * 坐标一律是屏幕像素；来源由 HudMapper 从识别坐标系换算。
 */
sealed class HudElement {
    /** 角色技能冷却：规则给出的开局/会后倒计时，或画面读到的实测 CD。 */
    data class CooldownLine(val label: String, val remaining: String, val ready: Boolean, val uncertain: Boolean = false)
    data class CooldownBoard(val lines: List<CooldownLine>) : HudElement()
    data class SpeakerCard(val lines:List<String>,val until:Long):HudElement()
    data class TaskProgress(val text:String,val detail:String):HudElement()
    data class RoleClue(val card:com.gooseassist.assist.RoleClueCard):HudElement()
    data class TrackingPreview(val presentation: com.gooseassist.assist.TrackingPresentation) : HudElement()
    /** Coordinates refer to the full captured display; the view compensates its window inset. */
    data class MeetingRoleTag(val number: Int, val label: String, val x: Float, val y: Float,
                              val badgeWidth: Float, val expiresAt: Long) : HudElement()
    data class CompanionHints(val lines: List<String>, val pointToMap: Boolean = false) : HudElement()
    data class ScanPreview(val caption: String, val current: List<HudMapPoint>, val previous: List<HudMapPoint>,
                           val links: List<HudMapLink>, val change: String) : HudElement()
    /** 锚定在玩家名牌旁的身份标签 */
    data class PlayerTag(
        val number: String,
        val name: String,
        val colorName: String?,
        val box: HudBox,
    ) : HudElement()

    /** 锚定在地图上的红点标记（探测员扫描） */
    data class MapMarker(
        val label: String,
        val x: Float,
        val y: Float,
        val level: HudLevel,
    ) : HudElement()

    /** 顶部居中的自制提醒横幅（自动过期） */
    data class Banner(
        val text: String,
        val level: HudLevel,
        val untilElapsedMs: Long,
    ) : HudElement()

    /** 角落徽章：CD / 会议发言人等 */
    data class Badge(val text: String, val corner: Corner) : HudElement()

    /** 顶部回合计时条：运行中按锚点实时计算，等待/会议显示冻结值。 */
    data class TimerBar(
        val anchorElapsed: Long,
        val frozenElapsedMs: Long,
        val running: Boolean,
        val waiting: Boolean,
        val round: Int = 1,
    ) : HudElement() {
        fun label(now: Long): String = when {
            waiting -> "等待进入对局"
            running -> "第${round}轮 " + TimeFmt.mmss((now - anchorElapsed).coerceAtLeast(0L))
            frozenElapsedMs >= 0L -> "会前行动 " + TimeFmt.mmss(frozenElapsedMs)
            else -> "会议中"
        }

        companion object {
            fun from(timer: TimerSnapshot): TimerBar? {
                if (!timer.serviceRunning) return null
                return when (timer.phase) {
                    Phase.ROUND -> TimerBar(timer.roundAnchorElapsed, timer.frozenElapsedMs,
                        timer.timerRunning, !timer.timerRunning, timer.meetingCount + 1)
                    Phase.MEETING -> TimerBar(timer.roundAnchorElapsed, timer.actionAtBellMs ?: -1L,
                        running = false, waiting = false, round = timer.meetingCount)
                    Phase.IDLE, Phase.ENDED -> null
                }
            }
        }
    }

    /** 地图上的玩家房间轨迹；points 为整屏像素坐标。 */
    data class PlayerTrail(
        val points: List<Pair<Float, Float>>,
        val colorName: String?,
        val number: String?,
        val name: String?,
        val isSelf: Boolean = false,
    ) : HudElement()

    /** 地图上的颜色号码牌。 */
    data class PlayerBadge(
        val number: String?,
        val colorName: String?,
        val x: Float,
        val y: Float,
        val isSelf: Boolean = false,
    ) : HudElement()

    enum class Corner { TOP_LEFT, TOP_RIGHT }
}

/** 坐标系换算：识别基准图 → 屏幕像素；地图归一化 0~1000 → 屏幕像素 */
object HudMapper {

    /**
     * OCR 在 BASE_WIDTH 基准图上输出坐标，等比换算到屏幕。
     * @param scale 屏幕宽 / 基准宽
     */
    fun scaleBox(
        left: Int, top: Int, right: Int, bottom: Int,
        scale: Float, maxW: Float, maxH: Float,
    ): HudBox = HudBox(
        (left * scale).coerceIn(0f, maxW),
        (top * scale).coerceIn(0f, maxH),
        (right * scale).coerceIn(0f, maxW),
        (bottom * scale).coerceIn(0f, maxH),
    )

    /**
     * VLM 红点 / 本地红点的 0~1000 归一化坐标，映射到估算的地图矩形内。
     * 地图矩形按截图布局估算：x 12%~88%、y 12%~85%（与 RedDotDetector 检测区一致）。
     */
    fun mapPoint(x: Float, y: Float, maxW: Float, maxH: Float): Pair<Float, Float> {
        val nx = (x / 1000f).coerceIn(0f, 1f)
        val ny = (y / 1000f).coerceIn(0f, 1f)
        val px = (0.12f + 0.76f * nx) * maxW
        val py = (0.12f + 0.73f * ny) * maxH
        return px to py
    }
}

/** 横幅等瞬态元素的汇总与过期管理（线程安全，OCR/VLM 线程都会写入） */
object HudBus {

    data class BannerEntry(val text: String, val level: HudLevel, val untilElapsedMs: Long)

    private val banners = mutableListOf<BannerEntry>()

    fun addBanner(text: String, level: HudLevel, nowElapsedMs: Long, durationMs: Long = 4_000L) {
        if (text.isBlank()) return
        synchronized(banners) {
            // 同文本未过期不重复弹
            if (banners.any { it.text == text && it.untilElapsedMs > nowElapsedMs }) return
            banners += BannerEntry(text, level, nowElapsedMs + durationMs)
            if (banners.size > 3) banners.removeAt(0)
        }
    }

    fun activeBanners(nowElapsedMs: Long): List<BannerEntry> = synchronized(banners) {
        banners.removeAll { it.untilElapsedMs <= nowElapsedMs }
        banners.toList()
    }

    fun clear() {
        synchronized(banners) { banners.clear() }
        synchronized(transient) { transient.clear() }
    }

    /** 瞬态元素（HUD 演示等）：带过期时间，由每帧合成时合并，避免被整表覆盖 */
    private val transient = mutableListOf<Pair<HudElement, Long>>()

    fun addTransient(elements: List<HudElement>, nowElapsedMs: Long, durationMs: Long = 8_000L) {
        synchronized(transient) {
            elements.forEach { transient += it to (nowElapsedMs + durationMs) }
            transient.removeAll { it.second <= nowElapsedMs }
            if (transient.size > 12) transient.subList(0, transient.size - 12).clear()
        }
    }

    fun activeTransient(nowElapsedMs: Long): List<HudElement> = synchronized(transient) {
        transient.removeAll { it.second <= nowElapsedMs }
        transient.map { it.first }
    }
}
