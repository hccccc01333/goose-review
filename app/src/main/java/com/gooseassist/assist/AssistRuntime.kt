package com.gooseassist.assist

import android.graphics.Bitmap
import android.os.SystemClock
import com.gooseassist.capture.BaseFrame
import com.gooseassist.detect.Phase
import com.gooseassist.detect.PlayerPlate
import com.gooseassist.detect.PlayerTrack
import com.gooseassist.detect.RoleDetection
import com.gooseassist.detect.CompanionAlert
import com.gooseassist.detect.DeathWindow
import com.gooseassist.detect.BodyCheck
import com.gooseassist.detect.DetectiveCheck
import com.gooseassist.detect.GooseKill
import com.gooseassist.detect.IdentityCandidate
import com.gooseassist.detect.MapDot
import com.gooseassist.detect.MediumReading
import com.gooseassist.detect.AutoReport
import com.gooseassist.detect.SabotagePoint
import com.gooseassist.detect.TrackPoint
import com.gooseassist.detect.VentUse
import com.gooseassist.detect.WallSight
import com.gooseassist.detect.WitnessedKill
import com.gooseassist.detect.ScanAnalysis
import com.gooseassist.detect.ScanSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * 计时快照：悬浮窗与主界面共享。
 * roundAnchorElapsed 为 SystemClock.elapsedRealtime() 锚点。
 */
data class TimerSnapshot(
    val phase: Phase,
    val roundAnchorElapsed: Long,
    val frozenElapsedMs: Long,
    val meetingCount: Int,
    val serviceRunning: Boolean,
    val timerRunning: Boolean = false,
    // Elapsed realtime of the accepted game start. Meetings never reset this clock.
    val gameAnchorElapsed: Long? = null,
    // Display only. The meeting event clock must retain its own zero origin.
    val actionAtBellMs: Long? = null,
) {
    fun gameTimeText(nowElapsed: Long): String? {
        if (!serviceRunning || (phase != Phase.ROUND && phase != Phase.MEETING)) return null
        val start = gameAnchorElapsed?.takeIf { it >= 0L } ?: return null
        return com.gooseassist.util.TimeFmt.mmss((nowElapsed - start).coerceAtLeast(0L))
    }
}

enum class EventType {
    GAME_START,      // 开局
    MEETING_START,   // 会议开始
    MEETING_END,     // 会议结束（新回合开始）
    BODY_FOUND,      // 发现尸体（时间戳证据）
    GAME_END,        // 游戏结束
    MANUAL_NOTE,     // 手动备注
    OBSERVE,         // 自动观察：时间 + 区域 + 路过的人/编号
    SPEECH,          // 自动记录：谁发言了多久
    TRANSCRIPT,      // 自动转写：会议发言内容
}

data class RoundEvent(
    val id: Long,
    val type: EventType,
    /** 会议序号：回合中为 meetingCount+1，会议中为 meetingCount */
    val roundIndex: Int,
    /** 本回合内相对时间戳（毫秒） */
    val offsetMs: Long,
    val wallClock: Long,
    val note: String,
    /** Stable across process memory, Room insertion and replay. Null for legacy records. */
    val sourceEventId: String? = null,
)

/**
 * 进程内共享运行时（后续持久化到 Room 后保留作为内存镜像）。
 */
object AssistRuntime {
    @Volatile var gameplayHudProof: com.gooseassist.perception.GameplayHudProof? = null
    fun hasGameplayHud(at: Long): Boolean {
        val current = timer.value
        return current.phase == Phase.ROUND && !mapOpen.value && primaryUiVisibility.value.accepts(at) &&
            gameplayHudProof?.accepts(ServiceLocator.gameRepository.currentGameId.value,
                current.roundAnchorElapsed, currentRoleId.value, at) == true
    }
    val sightings = MutableStateFlow<List<SeatSighting>>(emptyList())
    val continuousRoute = ContinuousRoute()
    val projectionScale = MutableStateFlow<ProjectionScale?>(null)
    val routeMapBitmap = MutableStateFlow<Bitmap?>(null)
    val routeMapId = MutableStateFlow(GameMaps.UNKNOWN)
    /**
     * Whole-round route solved after the bell from buffered mini-map frames. [anchorElapsed]
     * is the round's timer anchor, so solved points share the same offset clock as live ones.
     */
    data class BatchRouteView(val round: Int, val anchorElapsed: Long, val gameId: Long?,
        val track: com.gooseassist.perception.SolvedTrack, val summary: String)
    val batchRouteView = MutableStateFlow<BatchRouteView?>(null)
    val batchRouteStatus = MutableStateFlow("")
    val fastScene = MutableStateFlow("INITIALIZING")
    val fastStatus = MutableStateFlow("快速通道准备中")
    val fastLatencyMs = MutableStateFlow(0L)
    val debugStreaming = MutableStateFlow(false)
    val debugBridgeStatus = MutableStateFlow("测试通道未启动")
    val selfNumber = MutableStateFlow<String?>(null)
    val selfName = MutableStateFlow<String?>(null)
    val selectedRouteRound = MutableStateFlow<Int?>(null)
    val trackingPresentation = MutableStateFlow<TrackingPresentation?>(null)
    val routeInspectorOpen = MutableStateFlow(false)
    val mapAnchors = MutableStateFlow<Map<String, Pair<Float, Float>>>(emptyMap())
    val savedMapBitmap = MutableStateFlow<Bitmap?>(null)
    val cooldownText = MutableStateFlow("等待读取技能 CD")
    val recognitionLatencyMs = MutableStateFlow(0L)


    val timer = MutableStateFlow(TimerSnapshot(Phase.IDLE, 0L, 0L, 0, serviceRunning = false))
    val events = MutableStateFlow<List<RoundEvent>>(emptyList())
    val captureActive = MutableStateFlow(false)

    /** 实时记录：回合内自动记录相遇/中途来了/走了，会议开始时交给 LLM 总结 */
    val realTimeRecordEnabled = MutableStateFlow(true)
    val roundBriefing = MutableStateFlow("")
    val provisionalPhotos = MutableStateFlow<List<RoundEvent>>(emptyList())
    val photoUsage = MutableStateFlow("")
    /** 游戏画面 HUD：把自制提醒直接画在游戏界面上 */
    val hudEnabled = MutableStateFlow(false)

    /** 最新基准分辨率帧（供模板编辑器显示与采集） */
    val lastFrameBitmap = MutableStateFlow<Bitmap?>(null)

    /** 用户按悬浮窗「截图」冻结的画面：编辑器优先显示，识别测试对它评分 */
    val frozenFrame = MutableStateFlow<BaseFrame?>(null)

    /** 识别测试模式：开启后逐帧发布各模板得分 */
    val testMode = MutableStateFlow(false)
    val testScores = MutableStateFlow<Map<String, Double>>(emptyMap())

    /** 后台 OCR 从游戏画面识别出的疑似玩家名（供角色记录/记本一键填入） */
    val ocrNames = MutableStateFlow<List<String>>(emptyList())
    /** OCR 识别到的玩家编号，如「3号」 */
    val ocrNumbers = MutableStateFlow<List<String>>(emptyList())
    /** OCR 全部文本行（调试用） */
    val ocrLines = MutableStateFlow<List<String>>(emptyList())
    val ocrEnabled = MutableStateFlow(true)

    /** 名牌自动绑定：编号 →（名字，圆点颜色），会议里可直接说「14号紫色」 */
    val playerPlates = MutableStateFlow<Map<String, PlayerPlate>>(emptyMap())
    /** User-confirmed meeting-card annotations, never revealed roles or model conclusions. */
    val meetingMarks = MutableStateFlow<Map<Int, com.gooseassist.perception.MeetingMark>>(emptyMap())
    /** 大地图模式：打开地图时暂停普通遭遇日志，只更新轨迹 HUD。 */
    val mapOpen = MutableStateFlow(false)
    /** 当前对局玩家轨迹（房间级 + 屏幕观测）。 */
    val playerTracks = MutableStateFlow<List<PlayerTrack>>(emptyList())

    /** 自动视觉识别是否已连通（悬浮窗状态提示） */
    val vlmActive = MutableStateFlow(false)

    /** 探测员：扫描快照与最近一次对比分析 */
    val detectorScans = MutableStateFlow<List<ScanSnapshot>>(emptyList())
    val detectorAnalysis = MutableStateFlow<ScanAnalysis?>(null)
    /** 匿名红点轨迹（D 编号 → 位置序列）与身份推测、会议矛盾点 */
    val dotPaths = MutableStateFlow<Map<String, List<MapDot>>>(emptyMap())
    val identityCandidates = MutableStateFlow<Map<String, List<IdentityCandidate>>>(emptyMap())
    val claimIssues = MutableStateFlow<List<String>>(emptyList())
    val companionAlerts = MutableStateFlow<List<CompanionAlert>>(emptyList())
    val deathWindows = MutableStateFlow<List<DeathWindow>>(emptyList())
    /** 累积到阈值的身份：匿名点 → 可能的玩家 */
    val confirmedIdentities = MutableStateFlow<Map<String, List<IdentityCandidate>>>(emptyMap())

    /** 通灵人数 / 验尸身份 / 侦探查验结果 */
    val mediumReadings = MutableStateFlow<List<MediumReading>>(emptyList())
    val bodyChecks = MutableStateFlow<List<BodyCheck>>(emptyList())
    val detectiveChecks = MutableStateFlow<List<DetectiveCheck>>(emptyList())

    /** 跟踪方位 / 破坏红圈 / 管道 / 自动报告 */
    val trackPoints = MutableStateFlow<List<TrackPoint>>(emptyList())
    val sabotages = MutableStateFlow<List<SabotagePoint>>(emptyList())
    val vents = MutableStateFlow<List<VentUse>>(emptyList())
    val autoReports = MutableStateFlow<List<AutoReport>>(emptyList())
    val canadianSuspect = MutableStateFlow<String?>(null)

    /** 带刀好人的目击 / 出刀 / 误伤核对 */
    val witnessedKills = MutableStateFlow<List<WitnessedKill>>(emptyList())
    val gooseKills = MutableStateFlow<List<GooseKill>>(emptyList())
    val sheriffMisfires = MutableStateFlow<List<String>>(emptyList())

    /** 法医额外票 / 士兵击倒次数 / 观鸟者穿墙目击 */
    val coronerExtraVote = MutableStateFlow(false)
    val soldierStatus = MutableStateFlow("任务 0 · 可用击倒 0（每 3 个任务 +1）")
    val wallSights = MutableStateFlow<List<WallSight>>(emptyList())

    /** 角色牌自动识别：默认开启，识别到后自动写入当前对局 */
    val autoRoleEnabled = MutableStateFlow(true)
    val detectedRole = MutableStateFlow<RoleDetection?>(null)

    /** 实时声音记录：按静音切分发言段，自动记下时长与疑似发言人 */
    /** 当前角色（自动识别或用户确认后写入，供技能自动检测使用） */
    val currentRoleId = MutableStateFlow<String?>(null)

    val audioMonitorEnabled = MutableStateFlow(true)
    /** 会议发言自动转文字（与声纹采样互斥） */
    val transcriptEnabled = MutableStateFlow(false)
    val transcriptStatus = MutableStateFlow("语音转写未开启")

    /** 星界行者出窍模式：画面里看不到编号/皮肤，只用声纹认人 */
    val astralMode = MutableStateFlow(false)
    val visionPolicy = MutableStateFlow(com.gooseassist.roleintel.VisionPolicy())
    val primaryUiVisibility=MutableStateFlow(com.gooseassist.perception.CaptureVisibility())
    @Synchronized fun markPrimaryUiVisible(visible: Boolean) {
        primaryUiVisibility.value=primaryUiVisibility.value.transition(visible,SystemClock.elapsedRealtime())
    }
    @Synchronized fun setVisionMode(mode: com.gooseassist.roleintel.VisionMode, at: Long = SystemClock.elapsedRealtime()) {
        visionPolicy.value = visionPolicy.value.transition(mode, at)
        astralMode.value = visionPolicy.value.mode == com.gooseassist.roleintel.VisionMode.ASTRAL
    }
    /** 实时观察日志：区域/路过的人/编号变化即自动落库 */
    val observationEnabled = MutableStateFlow(true)
    /** 会议中自动把 OCR 抓到的玩家名加入记本 */
    val autoPlayersEnabled = MutableStateFlow(true)

    /** 会议发言轮次 */
    data class SpeechTurn(val speaker: String, val durationMs: Long, val offsetMs: Long)

    val meetingTurns = MutableStateFlow<List<SpeechTurn>>(emptyList())
    internal val speakerTurn = MutableStateFlow<com.gooseassist.meeting.SpeakerTurn?>(null)
    val currentSpeaker = MutableStateFlow<String?>(null)
    /** 会议公屏聊天里最后出现的发言人名（截图里格式为「名字：内容」） */
    val chatSpeaker = MutableStateFlow<String?>(null)
    /** 游戏直接给出的下一位发言人：界面文字「7发言中，8请准备」 */
    val nextSpeaker = MutableStateFlow<String?>(null)
    val meetingSummary = MutableStateFlow("")

    /** 赛后揭示的玩家身份：名字/编号 → 角色名，用于发言与身份对照 */
    val revealedRoles = MutableStateFlow<Map<String, String>>(emptyMap())

    /** 出刀冷却结束的 elapsedRealtime 锚点 */
    val cooldownEndsAt = MutableStateFlow<Long?>(null)
    /** 扫描技能冷却结束的 elapsedRealtime 锚点 */
    val scanCooldownEndsAt = MutableStateFlow<Long?>(null)

    fun startCooldown(seconds: Int) {
        cooldownEndsAt.value = SystemClock.elapsedRealtime() + seconds * 1000L
    }

    fun startScanCooldown(seconds: Int) {
        scanCooldownEndsAt.value = SystemClock.elapsedRealtime() + seconds * 1000L
    }

    /** 声纹档案：录音后按相似度归档，绑定 OCR 识别到的名字 */
    val voiceprints = MutableStateFlow<List<VoicePrint>>(emptyList())

    data class VoicePrint(
        val name: String,
        val feature: FloatArray,
        val createdAt: Long = System.currentTimeMillis(),
    )

    private var nextEventId = 1L

    @Synchronized fun logEvent(type: EventType, roundIndex: Int, offsetMs: Long, wallClock: Long, note: String = "",
        sourceEventId: String? = null): RoundEvent {
        if (sourceEventId != null) {
            require(sourceEventId.isNotBlank())
            events.value.firstOrNull { it.sourceEventId == sourceEventId }?.let { existing ->
                require(existing.type == type && existing.roundIndex == roundIndex && existing.offsetMs == offsetMs &&
                    existing.wallClock == wallClock && existing.note == note) { "事件来源 ID 已用于其他记录" }
                return existing
            }
        }
        val event = RoundEvent(nextEventId++, type, roundIndex, offsetMs, wallClock, note,
            sourceEventId = sourceEventId ?: java.util.UUID.randomUUID().toString())
        events.update { list -> list + event }
        return event
    }

    @Synchronized fun clearEvents() {
        events.value = emptyList()
    }
}
