package com.gooseassist.assist
import com.gooseassist.review.RecordControl
import com.gooseassist.review.RecordStatus
import com.gooseassist.review.RecordStage
import com.gooseassist.review.MAX_RECORD_MS
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Job
import com.gooseassist.data.UserDataFiles

import kotlinx.coroutines.ensureActive



import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Display
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.gooseassist.MainActivity
import com.gooseassist.R
import com.gooseassist.assist.EventType
import com.gooseassist.capture.BaseFrame
import com.gooseassist.capture.OcrEngine
import com.gooseassist.capture.OcrLine
import com.gooseassist.capture.PlateColor
import com.gooseassist.capture.FastPlayerDetector
import com.gooseassist.capture.RedDotDetector
import com.gooseassist.capture.ScreenClassifier
import com.gooseassist.capture.ScreenKind
import com.gooseassist.meeting.MeetingTranscription
import com.gooseassist.game.goose.GooseAdapter
import com.gooseassist.capture.toBaseFrame
import com.gooseassist.capture.toRgbaBitmap
import com.gooseassist.perception.toFastFrame
import com.gooseassist.perception.sceneFeatures
import com.gooseassist.perception.copyActionControls
import com.gooseassist.detect.CooldownTracker
import com.gooseassist.detect.AutoReport
import com.gooseassist.detect.AvengerTracker
import com.gooseassist.detect.BirdwatcherTracker
import com.gooseassist.detect.BodyCheck
import com.gooseassist.detect.CoronerTracker
import com.gooseassist.detect.BodyCheckTracker
import com.gooseassist.detect.CanadianTracker
import com.gooseassist.detect.CheckResult
import com.gooseassist.detect.EngineerTracker
import com.gooseassist.detect.GooseKill
import com.gooseassist.detect.ClaimChecker
import com.gooseassist.detect.ClaimEvidence
import com.gooseassist.detect.CompanionTracker
import com.gooseassist.detect.DetectiveCheck
import com.gooseassist.detect.DetectiveTracker
import com.gooseassist.detect.DeathWindowAnalyzer
import com.gooseassist.detect.DetectorScanTracker
import com.gooseassist.detect.DotTrajectoryTracker
import com.gooseassist.detect.Encounter
import com.gooseassist.detect.GameDetector
import com.gooseassist.detect.IdentityBeliefTracker
import com.gooseassist.detect.IdentityCorrelator
import com.gooseassist.detect.MapDot
import com.gooseassist.detect.MediumReading
import com.gooseassist.detect.MediumTracker
import com.gooseassist.detect.SabotagePoint
import com.gooseassist.detect.ScanCooldownTracker
import com.gooseassist.detect.SheriffTracker
import com.gooseassist.detect.SoldierTracker
import com.gooseassist.detect.VigilanteTracker
import com.gooseassist.detect.WallSight
import com.gooseassist.detect.WitnessedKill
import com.gooseassist.detect.TrackPoint
import com.gooseassist.detect.TrackedPlayerTracker
import com.gooseassist.detect.VentUse
import com.gooseassist.detect.GameStateMachine
import com.gooseassist.detect.OcrStateDetector
import com.gooseassist.detect.Phase
import com.gooseassist.detect.PlateBox
import com.gooseassist.detect.PlatePairer
import com.gooseassist.detect.PlayerPlate
import com.gooseassist.detect.PlayerPlateTracker
import com.gooseassist.detect.PlayerObservation
import com.gooseassist.detect.PlayerTrackTracker
import com.gooseassist.detect.MapOpenDetector
import com.gooseassist.detect.RoleDetector
import com.gooseassist.detect.RoundStartGate
import com.gooseassist.detect.Signal
import com.gooseassist.detect.SkillAutoDetector
import com.gooseassist.detect.TaskTracker
import com.gooseassist.data.TrainingArchiveStore
import com.gooseassist.data.RevealedRolesStore
import com.gooseassist.data.MotherGooseMap
import com.gooseassist.data.llm.LlmClient

import com.gooseassist.hud.HudElement
import com.gooseassist.data.llm.LlmSettings
import com.gooseassist.data.llm.VlmAnalyzer
import com.gooseassist.data.llm.VlmScene
import com.gooseassist.util.TimeFmt
import com.gooseassist.util.roundElapsedAt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * 2.2.0 原版自动识别和本地记录。仅在停止后提供复盘，无悬浮窗或游戏内绘制。
 *
 * 启动流程：Activity 先取得 MediaProjection 用户授权，再以
 * resultCode + data 启动本服务；服务 startForeground 后创建 MediaProjection，
 * 并启动 VirtualDisplay 低频采样循环做模板匹配。
 */
class ReviewEngineService : Service() {
    @Volatile private var sessionId:Long?=null
    private var error:String?=null
    private var textRecorder:com.gooseassist.review.ReplayImporter?=null
    private var textWorker:Job?=null
    private fun startTextRecorder() {
        val recorder=com.gooseassist.review.ReplayImporter(applicationContext)
        textRecorder=recorder
        textWorker=scope.launch {
            try {
                while(projection != null) {
                    delay(com.gooseassist.review.FRAME_GAP_MS)
                    val frame=fullFrames.awaitNew() ?: continue
                    if(!AssistRuntime.primaryUiVisibility.value.accepts(frame.atMs)) continue
                    val complete=withContext(NonCancellable) {recorder.recordFrame(frame.bitmap,frame.atMs)}
                    if(complete) { withContext(Dispatchers.Main) { stopSelf() }; break }
                }
            } catch(cancel:kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch(failure:Exception) {
                android.util.Log.w("ReviewEngine","OCR failed: "+failure.javaClass.simpleName)
                withContext(Dispatchers.Main) { error="文字识别中断，请重试";stopSelf() }
            }
        }
    }
    private var startWrite:Job?=null
    private val clock=Handler(Looper.getMainLooper())
    private val stopAfterResult=Runnable { stopSelf() }
    private val settlementGate=com.gooseassist.review.SettlementGate()
    private var finishing=false
    private fun requestClose(wait:Long) {
        if(finishing)return
        finishing=true
        clock.postDelayed(stopAfterResult,wait)
    }
    private val archiveScope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private fun watchLock() {
        if(getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked)stopSelf()
        else clock.postDelayed({watchLock()},1000)
    }

    private val machine = GameStateMachine()
    private val ocrState = OcrStateDetector()
    private val mainCityExit = com.gooseassist.detect.MainCityExit()
    /** Last refreshed full-frame OCR lines, used once when the public settlement screen appears. */
    @Volatile private var lastStateLines: List<String> = emptyList()
    @Volatile private var selfDeadAt: Long = Long.MIN_VALUE
    private val recordingLifeGate=RecordingLifeGate()
    private val seatEvidence=com.gooseassist.perception.SeatEvidence()
    private fun confirmSeat(game:Long,seat:Int) {
        if(currentGameId!=game || seat !in 1..15 || !AssistRuntime.realTimeRecordEnabled.value)return
        val prefs=getSharedPreferences("confirmed_game_seats",MODE_PRIVATE)
        if(prefs.getInt(game.toString(),0)!=seat)prefs.edit().putInt(game.toString(),seat).apply()
        if(selfVerified) AssistRuntime.provisionalPhotos.value=emptyList()
        if(selfVerified) recall.bindSelf(seat) { ref,number ->
            // Only repeated reads on a saved, normal-view frame are eligible for recovery.
            val spatial=SpatialEvidence(null,null,offsetMs=ref.offsetMs,image=ref,recovered=true,mapId=GameMaps.UNKNOWN)
            val sighting=SeatSighting(ref.round,ref.offsetMs,number,spatial)
            val journal=reviewJournal ?: return@bindSelf
            if(journal.recover(sighting)) {
                AssistRuntime.sightings.value=journal.snapshot()
                val note=EncounterNote.format(EncounterEventKind.MET,listOf("${number}号"),"画面补记，位置未确认")
                logEvent(EventType.OBSERVE,SpatialEvidence.attach(note,spatial),ref.offsetMs,
                    System.currentTimeMillis()-(SystemClock.elapsedRealtime()-ref.sourceAt),ref.round,notify=false)
            }
        }
    }
    private val followedView=com.gooseassist.perception.FollowedView()
    private var appliedLifeEvents: List<RoundEvent>?=null
    private var appliedLifeSeat: String?=null
    @Volatile private var selfVerified = false
    @Volatile private var pendingSelfName: String? = null
    @Volatile private var pendingSelfNameCount = 0
    @Volatile private var roleJustDetected = false
    /** 最近一次看到单人训练线索（elapsedRealtime）；用于开局时确定本局模式。 */
    @Volatile private var lastTrainingEvidenceAt = Long.MIN_VALUE
    @Volatile private var trainingMarkedGameId: Long? = null
    private val trainingEvidenceWindowMs = 30_000L
    private val repo get() = ServiceLocator.gameRepository
    /** 与仓库共用同一个当前对局引用，避免服务与界面各记一份 */
    private var winnerReader:SettlementWinner?=null
    private var justEndedId:Long?=null
    private var justEndedAt=0L

    private var lastMeetingSpeaker:Int?=null
    private val speakerTurns=com.gooseassist.meeting.SpeakerTurns()
    private data class MeetingIndex(val game:Long,val self:Int?,val speakers:SpeakerIndex,
        val last:RoundEvent?,val photos:List<RoundEvent>,val sights:List<SeatSighting>)
    private var speakerIndex:MeetingIndex?=null
    private var speakerCard:HudElement.SpeakerCard?=null
    private var displayedTurn:com.gooseassist.meeting.SpeakerTurn?=null
    // Meeting photos and late skill results can arrive after the bell. Ignore speech-only changes.
    private var indexJob:kotlinx.coroutines.Job?=null
    private fun refreshSpeakerIndex(game:Long,announce:Boolean=false) {
        if(currentGameId!=game || machine.phase!=Phase.MEETING ||
            !AssistRuntime.realTimeRecordEnabled.value || indexJob?.isActive==true)return
        val round=machine.meetingCount
        val self=AssistRuntime.selfNumber.value?.toIntOrNull()
        val events=AssistRuntime.events.value
        val last=events.lastOrNull {it.roundIndex==round && it.type!=EventType.SPEECH && it.type!=EventType.TRANSCRIPT}
        val photos=AssistRuntime.provisionalPhotos.value
        val sights=AssistRuntime.sightings.value
        val index=speakerIndex
        if(index!=null && index.game==game && index.self==self && index.speakers.round==round &&
            index.last===last && index.photos===photos && index.sights===sights)return
        val scale=AssistRuntime.projectionScale.value
        indexJob=scope.launch {
            val points=AssistRuntime.continuousRoute.snapshot(round)
            val memory=SeatMemory.live(round,self,events+photos,sights.filter {it.round==round},points,scale,emptySet()).glance
                ?: return@launch
            withContext(Dispatchers.Main.immediate) {
                if(currentGameId==game && machine.meetingCount==round && machine.phase==Phase.MEETING &&
                    AssistRuntime.selfNumber.value?.toIntOrNull()==self && AssistRuntime.realTimeRecordEnabled.value) {
                    speakerIndex=MeetingIndex(game,self,memory.speakers,last,photos,sights)
                    displayedTurn=null

                    refreshDerivedRecords()
                }
            }
        }
    }
    private fun resetSpeaker() {
        lastMeetingSpeaker=null
        speakerTurns.reset()
        indexJob?.cancel()
        indexJob=null
        speakerIndex=null
        speakerCard=null
        displayedTurn=null
        AssistRuntime.speakerTurn.value=null
        AssistRuntime.currentSpeaker.value=null
    }
    @Volatile private var savedPageId:Long?=null
    @Volatile private var savedShowcaseId:Long?=null
    private var rosterReader:SettlementRoster?=null
    private fun roster(id:Long)=rosterReader ?: SettlementRoster(id,
        ServiceLocator.rolesRepository.all().associate {it.name to it.id}).also { rosterReader=it }

    /**
     * 记录一次单人训练证据。若当前正在一局里，同步把该局升级为训练；
     * 若还在大厅（IDLE），只保留证据，等 GAME_START 时使用。
     */
    private fun noteTrainingEvidence(at: Long) {
        if (lastTrainingEvidenceAt == Long.MIN_VALUE || at >= lastTrainingEvidenceAt) {
            lastTrainingEvidenceAt = at
        }
        if (machine.phase != Phase.ROUND && machine.phase != Phase.MEETING) return
        val gameId = currentGameId ?: return
        if (trainingMarkedGameId == gameId) return
        trainingMarkedGameId = gameId
        scope.launch { runCatching { repo.setTraining(gameId, true) } }
    }

    private fun readWinner(at:Long,sequence:Long,lines:List<String>,boxes:List<OcrLine>,width:Int) {
        if(at<lastSignalAt || lines.isEmpty())return
        val active=machine.phase==Phase.ROUND || machine.phase==Phase.MEETING
        val game=if(active) currentGameId else justEndedId?.takeIf { at-justEndedAt in 0..60000 }
        if(game==null)return
        if(AssistRuntime.realTimeRecordEnabled.value && WinnerShowcase.matches(lines)) {
            val reader=roster(game)
            reader.hint(AssistRuntime.selfNumber.value?.toIntOrNull(),AssistRuntime.selfName.value)
            val rows=reader.observeShowcase(sequence,width,boxes)
            if(rows.isNotEmpty() && savedPageId!=game) {
                val old=LocalRoster.read(this,game).orEmpty()
                val linked=old.map {prior->
                    val match=rows.singleOrNull {it.seat==prior.seat && it.nickname==prior.nickname}
                    if(match!=null && prior.role==null && prior.roleId==null)
                        prior.copy(role=match.role,roleId=match.roleId)
                    else prior
                }
                val extra=rows.filter {p->old.none {it.seat==p.seat}}
                if(extra.isNotEmpty() || linked!=old)LocalRoster.save(this,game,(linked+extra).sortedBy {it.seat})
            }
        }
        // 身份名单与获胜方解耦：横幅漏读时仍先尝试三列结算名单。
        if(AssistRuntime.realTimeRecordEnabled.value && SettlementPage.hasRoster(lines)) {
            val reader=roster(game)
            reader.hint(AssistRuntime.selfNumber.value?.toIntOrNull(),AssistRuntime.selfName.value)
            reader.observe(sequence,width,boxes)?.let { rows->
                if(rows.isNotEmpty())LocalRoster.save(this,game,reader.completeGrid(rows))
                // 训练档案仍沿用「昵称→角色」揭示表；以结算名单为来源同步，避免全局表长期为空。
                val pairs=rows.mapNotNull {row->
                    val name=row.nickname?.takeIf {it.isNotBlank()} ?: return@mapNotNull null
                    val role=row.role?.takeIf {it.isNotBlank()} ?: return@mapNotNull null
                    name to role
                }
                if(pairs.isNotEmpty()) {
                    val existing=AssistRuntime.revealedRoles.value
                    val merged=pairs.filter {existing[it.first]!=it.second}.associate {it.first to it.second}
                    if(merged.isNotEmpty())RevealedRolesStore.save(existing+merged)
                }
            }
        }
        if(SettlementWinner.banner(lines)==null)return
        val reader=winnerReader ?: SettlementWinner(ServiceLocator.rolesRepository.all().map { it.name }.toSet())
            .also { winnerReader=it }
        val winner=reader.observe(sequence,at,lines) ?: return
        getSharedPreferences("public_settlements",MODE_PRIVATE).edit().putString(game.toString(),winner).apply()
        if(active)applySignal(Signal.GAME_END,at)
    }

    private val currentGameId get() = repo.currentGameId.value
    private val meetingMarks = com.gooseassist.perception.MeetingMarks()
    private val publicVoteTracker = com.gooseassist.perception.PublicVoteTracker()
    private var latestMarkedBadges: com.gooseassist.perception.FastBadgeResult? = null
    private var markedBadgeLease: com.gooseassist.perception.OwnIdentityLease? = null
    private val meetingMarkHud = com.gooseassist.hud.MeetingMarkHudTracker()
    private val roleVisualJournal = com.gooseassist.roleintel.RoleVisualJournal()
    private val cameraSubject = com.gooseassist.perception.CameraSubjectTracker()
    private var trackingJob: kotlinx.coroutines.Job? = null
    private var lastTrackingUpdate = Long.MIN_VALUE
    private var screenW = 0
    private var screenH = 0
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    @Volatile private var imageReader: ImageReader? = null
    private var captureListener: ImageReader.OnImageAvailableListener? = null
    private var captureThread: HandlerThread? = null

    @Volatile
    private var latestFullBitmap: Bitmap? = null
    private var fullCopyWorker: com.gooseassist.capture.FullFrameCopyWorker?=null

    private var detector: GameDetector? = null
    private var detectorStoreVersion = Int.MIN_VALUE
    private var captureLoopStarted = false

    private var lastDetectedRoleId: String? = null
    private var lastAppliedRoleId: String? = null
    private var roleDetectStreak = 0
    private var lastLlmRoleAttempt = 0L

    private data class Observation(
        val area: String,
        val names: Set<String>,
        val numbers: Set<String>,
    )
    private var lastObservation: Observation? = null
    private var lastMapLines: List<String> = emptyList()
    private var lastObserveLogMs = 0L
    private var lastSkillLogMs = 0L
    private var lastTaskLogMs = 0L
    private val taskTracker = TaskTracker()
    private val cooldownTracker = CooldownTracker()
    private val plateTracker = PlayerPlateTracker()
    private var currentFramePlates: List<PlayerPlate> = emptyList()
    private data class TrackCandidate(
        val player: EncounterPlayer,
        val x: Float,
        val y: Float,
        val confidence: Float,
    )
    @Volatile private var currentTrackCandidates: List<TrackCandidate> = emptyList()
    private val mapOpenDetector = MapOpenDetector()
    private val playerTrackTracker = PlayerTrackTracker()
    private val numberColorHints = mutableMapOf<Int, String>()
    private val detectorScanTracker = DetectorScanTracker()
    private val dotTracker = DotTrajectoryTracker()
    private val companionTracker = CompanionTracker()
    private val identityBeliefTracker = IdentityBeliefTracker()
    private val scanCooldownTracker = ScanCooldownTracker()
    private val mediumTracker = MediumTracker()
    private val bodyCheckTracker = BodyCheckTracker()
    private val detectiveTracker = DetectiveTracker()
    private val trackTracker = TrackedPlayerTracker()
    private val engineerTracker = EngineerTracker()
    private val roleClueCache=RoleClueCache()
    private val mediumPanelJournal=com.gooseassist.roleintel.MediumPanelJournal()
    private val meetingTaskJournal=MeetingTaskJournal()
    @Volatile private var lastEngineerUrgentAt=Long.MIN_VALUE/2
    private val canadianTracker = CanadianTracker()
    private val avengerTracker = AvengerTracker()
    private val vigilanteTracker = VigilanteTracker()
    private val sheriffTracker = SheriffTracker()
    private val coronerTracker = CoronerTracker()
    private val soldierTracker = SoldierTracker()
    private val birdwatcherTracker = BirdwatcherTracker()
    private val roundRecorder = RealTimeRecorder()
    private var roundStartMs = 0L
    private val seenClaimIssues = mutableSetOf<String>()
    private var scanWindowUntilMs = 0L
    private var lastScanTriggerMs = 0L
    private var lastLocalDotMs = 0L
    private var lastVlmDotMs = 0L
    private var lastVlmMs = 0L
    private var vlmInFlight = false
    private var lastVlmArea: String? = null
    private var vlmPhase: String? = null
    private var vlmPhaseStreak = 0
    private val vlmSeenTasks = mutableSetOf<String>()
    private val autoAddedNames = mutableSetOf<String>()
    private val lastClaims = mutableSetOf<String>()
    private var lastScreenKind: ScreenKind? = null

    @Volatile private var roundAnchor = 0L
    private var frozenMs = 0L
    private var timerRunning = false
    private val roundStartGate = RoundStartGate()
    private val livePhase = com.gooseassist.detect.LivePhaseDetector()
    private val roomVisits = RoomVisitTracker()
    private var fastPipeline: com.gooseassist.perception.FastPerceptionPipeline? = null
    private var badgePipeline: com.gooseassist.perception.FastBadgePipeline?=null
    private val badgeResults=com.gooseassist.perception.OrderedResults<com.gooseassist.perception.FastBadgeResult>()
    private val badgeTracks=com.gooseassist.perception.FastBadgeTracks()
    private val routeLocations=RouteLocationTimeline()
    private var lastScaleWriteAt=0L
    private val trackerMapScales=mutableMapOf<String,ProjectionScale?>()
    private fun trackerScale(mapId: String?): ProjectionScale? {
        mapId ?: return null
        return AssistRuntime.projectionScale.value?.takeIf {it.valid && it.mapId==mapId}
            ?: trackerMapScales.getOrPut(mapId) {ServiceLocator.routeArchiveStore.mapScale(mapId)}
    }
    private val spatialRecorder=SpatialRecorder(routeLocations) {scale->
        AssistRuntime.projectionScale.value=scale
        val now=SystemClock.elapsedRealtime()
        if(now-lastScaleWriteAt>=2000) {routeFileWriter?.updateScale(scale);ServiceLocator.routeArchiveStore.saveMapScale(scale);lastScaleWriteAt=now}
    }
    private var combatPipeline: com.gooseassist.perception.CombatPipeline?=null
    private val combatResults=com.gooseassist.perception.OrderedResults<com.gooseassist.perception.CombatVisualResult>()
    private var localScanPipeline: com.gooseassist.perception.LocalScanPipeline?=null
    private val localScanResults=com.gooseassist.perception.OrderedResults<com.gooseassist.perception.LocalScanResult>()
    @Volatile private var lastLocalScanCandidateAt=0L
    private var lastLocalScanSavedAt=0L
    private val scanCaptureJournal=com.gooseassist.roleintel.ScanCaptureJournal()
    private var scanCaptureRound=0
    private var scanCaptureRole: String?=null
    private var scanCaptureBoundaryAt=0L
    private var engineerPipeline: com.gooseassist.perception.EngineerPipeline?=null
    private val engineerResults=com.gooseassist.perception.OrderedResults<com.gooseassist.perception.EngineerResult>()
    private val engineerJournal=com.gooseassist.roleintel.EngineerJournal()
    private var engineerRound=0
    private var engineerBoundaryAt=0L
    private var engineerReferenceCount=0
    private val combatEvidence=CombatEvidenceTracker()
    private var selfBindingDetector: com.gooseassist.perception.FastBadgeDetector?=null
    private val fastResults = com.gooseassist.perception.OrderedResults<com.gooseassist.perception.FastPerceptionResult>()
    private var lastFastHudAt=0L
    private var lastSignalAt=Long.MIN_VALUE
    private val fastSceneGate = com.gooseassist.perception.FastSceneGate(resumeProofMs=950,lobbyProofMs=550)
    @Volatile private var lastConfidentFastAt = 0L
    private val slowFrameScene by lazy { com.gooseassist.perception.FastSceneModel(this) }
    private val selfProfileReader=com.gooseassist.perception.SelfProfileReader()
    private var routeFileWriter: RouteFileWriter? = null
    private var routeWriterEnding=false
    /** Post-meeting batch solve over the frames buffered during the action round. */
    private var batchRoutePipeline: com.gooseassist.perception.BatchRoutePipeline? = null
    private val routeRecordingWindow=RouteRecordingWindow()
    private var reviewJournal: ReviewJournal?=null
    private val recall=RoundRecall { card ->
        val ref=card.primary
        val viewer=AssistRuntime.selfNumber.value?.toIntOrNull()?.takeIf { selfVerified }
        val visible=card.forViewer(viewer) ?: return@RoundRecall
        logEvent(EventType.OBSERVE,visible.note(viewer),ref.offsetMs,
            System.currentTimeMillis()-(SystemClock.elapsedRealtime()-ref.sourceAt),ref.round,notify=false)
    }
    private fun recallAllowed(at:Long):Boolean =
        machine.phase==Phase.ROUND && at>=roundAnchor && currentGameId!=null &&
            persistedIdentityEpoch==identityGameEpoch && AssistRuntime.realTimeRecordEnabled.value &&
            !AssistRuntime.mapOpen.value && selfDeadAt==Long.MIN_VALUE && !followedView.blocked(at) &&
            AssistRuntime.primaryUiVisibility.value.accepts(at) && AssistRuntime.visionPolicy.value.acceptsIdentities(at)

    private var lastReviewPublishAt=0L
    private fun finishReviewJournal() {
        recall.clear()
        AssistRuntime.provisionalPhotos.value=emptyList()
        AssistRuntime.photoUsage.value=""
        reviewJournal?.let {it.flush();AssistRuntime.sightings.value=it.snapshot();it.close()};reviewJournal=null
        ServiceLocator.evidenceStore.end()
    }
    private var lastPositionLogAt = 0L
    private var lastSpatialPoseAt=Long.MIN_VALUE
    private data class CapturedDebugFrame(val bitmap: Bitmap, val atMs: Long, val sequence: Long, val scene: FloatArray, val roleId: String?, val layout:com.gooseassist.perception.GameLayout)
    @Volatile private var latestCapturedDebugFrame: CapturedDebugFrame? = null
    private val fullFrames=com.gooseassist.perception.FreshFrameMailbox<CapturedDebugFrame> {it.sequence}
    private val visibleCooldowns = com.gooseassist.detect.VisibleCooldownTracker()
    private val roleCooldownEngine = RoleCooldownEngine()
    private var cooldownPipeline: com.gooseassist.perception.CooldownPipeline? = null
    private val cooldownResults = com.gooseassist.perception.OrderedResults<com.gooseassist.perception.CooldownFrameResult>()
    private val highlights = com.gooseassist.roleintel.CooldownHighlights()
    private val ventButtons = com.gooseassist.roleintel.VentButtonMemory()
    private val watchSightings = com.gooseassist.roleintel.WatchSightings()
    private val cooldownJournal = com.gooseassist.roleintel.CooldownJournal()
    private val cooldownEvidenceCycles = mutableMapOf<String, Int>()
    private var latestCooldownResult: com.gooseassist.perception.CooldownFrameResult? = null
    private var cooldownRoleId: String? = null
    private var cooldownBoundaryAt = 0L
    private val skillIntelDedupe = com.gooseassist.roleintel.IntelDeduplicator()
    @Volatile private var meetingAudio:MeetingTranscription?=null
    private var useMicrophone=false
    private val roleIntelNotices = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val ownRoleSession = com.gooseassist.detect.OwnRoleSession()
    @Volatile private var identityGameEpoch = Long.MIN_VALUE
    @Volatile private var persistedIdentityEpoch = Long.MIN_VALUE
    private val companion = com.gooseassist.game.goose.GooseCompanion()
    private var appliedVisionEpoch = -1L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val meetingArchiveExecutor: java.util.concurrent.ExecutorService =
        java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "meeting-archive").apply { isDaemon = true }
        }
    private val meetingRecorder by lazy {
        com.gooseassist.meeting.MeetingLiveRecorder(
            history = com.gooseassist.meeting.MeetingArchiveStore(UserDataFiles(filesDir).meetings),
            saveExecutor = meetingArchiveExecutor,
            onError = { failure -> android.util.Log.w("GooseMeeting", "会议记录失败（采集继续）", failure) },
            onConflict = { conflict -> android.util.Log.i("GooseMeeting", "会议字段冲突（未合并）: $conflict") },
        )
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        AssistRuntime.hudEnabled.value=false
        AssistRuntime.realTimeRecordEnabled.value=true
        AssistRuntime.debugStreaming.value=false
        scope.launch(Dispatchers.Main.immediate) {
            AssistRuntime.realTimeRecordEnabled.collect { enabled ->
                if (!enabled) recall.interrupt(SystemClock.elapsedRealtime())
            }
        }
        scope.launch(Dispatchers.Main.immediate) {
            AssistRuntime.events.combine(AssistRuntime.selfNumber) {_,_->Unit}.collect {syncRecordingLife()}
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TRANSCRIPT_ENABLE -> {
                if(!com.gooseassist.BuildConfig.HAS_SPEECH || !com.gooseassist.BuildConfig.HAS_VISION) return START_NOT_STICKY
                if (projection == null) { stopSelf(); return START_NOT_STICKY }
                runCatching {
                    check(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)==android.content.pm.PackageManager.PERMISSION_GRANTED)
                    useMicrophone=intent.getBooleanExtra("microphone",false)
                    AssistRuntime.transcriptEnabled.value=true
                    ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                            (if(useMicrophone) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0))
                    AssistRuntime.transcriptStatus.value="已开启 · 等待会议"
                    beginMeetingAudio()
                }.onFailure { stopTranscription(); AssistRuntime.transcriptStatus.value = "开启失败：${it.message}" }
                return START_NOT_STICKY
            }
            ACTION_TRANSCRIPT_DISABLE -> {
                if(projection==null){stopSelf();return START_NOT_STICKY}
                stopTranscription()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                if(projection!=null)return START_NOT_STICKY
                try {
                    val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Int.MIN_VALUE)
                    val data = intent.parcelableExtraCompat(EXTRA_DATA)
                    ServiceCompat.startForeground(
                        this,
                        NOTIFICATION_ID,
                        buildNotification(),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
                    )
                    if (com.gooseassist.BuildConfig.HAS_VISION) startFastPerception()
                    createProjection(resultCode, data)
                    check(projection!=null && virtualDisplay!=null)
                    RecordControl.state.value=RecordStatus(RecordStage.ACTIVE)
                    clock.postDelayed(stopAfterResult,MAX_RECORD_MS)
                    watchLock()
                    publishTimer()
                    if (com.gooseassist.BuildConfig.HAS_VISION) startCaptureLoop() else startTextRecorder()
                } catch(e:Exception) {
                    error="无法启动记录，请重新授权屏幕共享。"
                    android.util.Log.w("ReviewEngine","启动失败",e)
                    stopSelf()
                }
            }
            null -> {
                // 服务被系统重建但没有启动意图：直接停止
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        clock.removeCallbacksAndMessages(null)
        RecordControl.state.value=RecordStatus(RecordStage.SAVING)
        val closingId=currentGameId ?: sessionId ?: justEndedId
        if(machine.phase==Phase.ROUND || machine.phase==Phase.MEETING) {
            val now=SystemClock.elapsedRealtime()
            recall.finish(now,meeting=false)
            routeRecordingWindow.endRound(now)
            fastPipeline?.endRound(now)
            if(machine.phase==Phase.ROUND && currentGameId!=null)
                startBatchSolve(machine.meetingCount+1,now)
            currentGameId?.let { id ->
                val candidates=rosterReader?.meetingCandidates().orEmpty()
                if(candidates.isNotEmpty())LocalRoster.save(this,id,candidates)
            }
        }
        closeScanCapture(SystemClock.elapsedRealtime(),com.gooseassist.roleintel.ScanBoundary.CAPTURE_STOP)
        closeEngineer(SystemClock.elapsedRealtime(),com.gooseassist.roleintel.EngineerClose.CAPTURE_STOP)
        fastPipeline?.close(); fastPipeline = null
        badgePipeline?.close();badgePipeline=null;selfBindingDetector?.close();selfBindingDetector=null
        combatPipeline?.close();combatPipeline=null
        localScanPipeline?.close();localScanPipeline=null
        engineerPipeline?.close();engineerPipeline=null;engineerResults.close()
        cooldownPipeline?.close();cooldownPipeline=null;cooldownResults.close()
        fastResults.close();badgeResults.close();combatResults.close();localScanResults.close()
        routeFileWriter?.close(); routeFileWriter = null
        // Nothing here reads the screen. Finish the queued minimap crops off the main thread.
        batchRoutePipeline?.let { pending ->
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    kotlinx.coroutines.withTimeoutOrNull(180000L) {
                        while(pending.busy())delay(250)
                    }
                } finally {pending.close()}
            }
        }
        batchRoutePipeline=null
        finishReviewJournal()
        latestCapturedDebugFrame = null
        endMeetingAudio()
        resetSpeaker()
        AssistRuntime.transcriptEnabled.value = false
        AssistRuntime.transcriptStatus.value = "语音转写未开启"
        releaseCapture()
        projection?.stop()
        projection = null
        runCatching { meetingRecorder.finish(SystemClock.elapsedRealtime()) }
            .onFailure { failure -> android.util.Log.w("GooseMeeting", "关闭服务时会议收尾失败", failure) }
        meetingArchiveExecutor.shutdown()
        runCatching {
            if (!meetingArchiveExecutor.awaitTermination(1500L, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                android.util.Log.w("GooseMeeting", "等待会议终稿写入超时")
            }
        }.onFailure { failure -> android.util.Log.w("GooseMeeting", "等待会议终稿写入失败", failure) }
        scope.cancel()
        AssistRuntime.captureActive.value = false
        AssistRuntime.lastFrameBitmap.value = null
        AssistRuntime.testScores.value = emptyMap()
        AssistRuntime.ocrNames.value = emptyList()
        AssistRuntime.ocrLines.value = emptyList()
        AssistRuntime.playerPlates.value = emptyMap()
        AssistRuntime.vlmActive.value = false
        AssistRuntime.detectorScans.value = emptyList()
        AssistRuntime.detectorAnalysis.value = null
        AssistRuntime.dotPaths.value = emptyMap()
        AssistRuntime.identityCandidates.value = emptyMap()
        AssistRuntime.claimIssues.value = emptyList()
        detectorScanTracker.reset()
        dotTracker.reset()
        seenClaimIssues.clear()
        companionTracker.reset()
        identityBeliefTracker.reset()
        scanCooldownTracker.reset()
        mediumTracker.reset()
        bodyCheckTracker.reset()
        detectiveTracker.reset()
        trackTracker.reset()
        engineerTracker.reset()
        canadianTracker.reset()
        avengerTracker.reset()
        vigilanteTracker.reset()
        sheriffTracker.reset()
        coronerTracker.reset()
        soldierTracker.reset()
        birdwatcherTracker.reset()
        AssistRuntime.coronerExtraVote.value = false
        AssistRuntime.soldierStatus.value = "任务 0 · 可用击倒 0（每 3 个任务 +1）"
        AssistRuntime.wallSights.value = emptyList()
        AssistRuntime.witnessedKills.value = emptyList()
        AssistRuntime.gooseKills.value = emptyList()
        AssistRuntime.sheriffMisfires.value = emptyList()
        AssistRuntime.trackPoints.value = emptyList()
        AssistRuntime.sabotages.value = emptyList()
        AssistRuntime.vents.value = emptyList()
        AssistRuntime.autoReports.value = emptyList()
        AssistRuntime.canadianSuspect.value = null
        AssistRuntime.mediumReadings.value = emptyList()
        AssistRuntime.bodyChecks.value = emptyList()
        AssistRuntime.detectiveChecks.value = emptyList()
        AssistRuntime.companionAlerts.value = emptyList()
        AssistRuntime.deathWindows.value = emptyList()
        AssistRuntime.confirmedIdentities.value = emptyMap()
        AssistRuntime.scanCooldownEndsAt.value = null
        scanWindowUntilMs = 0L
        lastScanTriggerMs = 0L
        lastLocalDotMs = 0L
        lastVlmDotMs = 0L
        AssistRuntime.detectedRole.value = null
        AssistRuntime.currentRoleId.value = null
        ownRoleSession.reset(SystemClock.elapsedRealtime())
        playerTrackTracker.reset()
        currentTrackCandidates = emptyList()
        mapOpenDetector.reset()
        AssistRuntime.mapOpen.value = false
        AssistRuntime.playerTracks.value = emptyList()
        lastDetectedRoleId = null
        lastAppliedRoleId = null
        roleDetectStreak = 0
        AssistRuntime.timer.value =
            TimerSnapshot(Phase.IDLE, 0L, 0L, machine.meetingCount, serviceRunning = false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        CoroutineScope(Dispatchers.IO).launch {
            val status=try {
                startWrite?.join()
                archiveScope.coroutineContext[Job]?.children?.toList()?.forEach { it.join() }
                textWorker?.join()
                val id=textRecorder?.finishRecording() ?: closingId ?: sessionId
                if(id!=null) {
                    if(currentGameId==id)repo.finishGame(id)
                    if(com.gooseassist.BuildConfig.HAS_VISION)runCatching { IdentityRecovery.afterCapture(applicationContext,id) }
                    RecordStatus(result=id)
                } else RecordStatus(message=error ?: "未识别到开局，本次没有新增战绩。")
            } catch(e:Exception) {
                android.util.Log.e("ReviewEngine","归档失败",e)
                RecordStatus(message="复盘归档未完成，请检查存储空间和历史战绩。")
            } finally { archiveScope.cancel() }
            RecordControl.state.value=status
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ---- 截屏 ----

    private fun createProjection(resultCode: Int, data: Intent?) {
        if (resultCode != android.app.Activity.RESULT_OK || data == null) return
        if (projection != null) return
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val created = runCatching { mpm.getMediaProjection(resultCode, data) }.getOrNull() ?: return
        projection = created
        created.registerCallback(
            object : MediaProjection.Callback() {
                override fun onCapturedContentResize(width: Int, height: Int) {
                    if (projection === created) resizeCapture(width,height)
                }
                override fun onStop() {
                    // 用户从系统面板撤销投屏授权：整体收尾
                    stopSelf()
                }
            },
            Handler(Looper.getMainLooper()),
        )
        AssistRuntime.captureActive.value = true

        val size = screenSize()
        screenW = size.x
        screenH = size.y
        val metrics = resources.displayMetrics
        startImageReader(size.x, size.y)
        virtualDisplay = created.createVirtualDisplay(
            "gooseassist-capture",
            size.x,
            size.y,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            captureThread?.let { Handler(it.looper) },
        )
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (virtualDisplay == null) return
        // Also covers older systems without captured-content callbacks.
        val size=screenSize()
        if ((size.x>size.y)!=(screenW>screenH)) resizeCapture(size.x,size.y)
    }

    // Main thread. Keep the same projection, clock, sequence, listener and copy worker.
    private fun resizeCapture(width:Int,height:Int) {
        val display=virtualDisplay ?: return
        val old=imageReader ?: return
        val listener=captureListener ?: return
        val worker=fullCopyWorker ?: return
        val handler=Handler(captureThread?.looper ?: return)
        if (!com.gooseassist.capture.CaptureDimensions.changed(screenW,screenH,width,height))return
        val dpi=resources.displayMetrics.densityDpi
        val next=runCatching {ImageReader.newInstance(width,height,PixelFormat.RGBA_8888,4)}
            .onFailure {android.util.Log.w("GooseCapture","Reader resize failed",it)}.getOrNull() ?: return
        try {
            next.setOnImageAvailableListener(listener,handler)
            display.resize(width,height,dpi)
            display.surface=next.surface
        } catch(e:RuntimeException) {
            runCatching {display.resize(screenW,screenH,dpi);display.surface=old.surface}
            next.close()
            android.util.Log.w("GooseCapture","Keeping previous capture size",e)
            return
        }
        imageReader=next
        screenW=width;screenH=height
        old.setOnImageAvailableListener(null,null)
        // Drain the old listener first, then the full-frame copy owning its last Image.
        handler.post {worker.retire(old)}
        android.util.Log.i("GooseCapture","Resized capture to ${width}x$height")
    }

    private fun startImageReader(width: Int, height: Int) {
        val thread = HandlerThread("goose-capture").apply { start() }
        captureThread = thread
        // One full-copy worker can hold an Image while acquireLatestImage still
        // needs two free slots to discard stale buffers.
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 4)
        imageReader = reader
        val copier=com.gooseassist.capture.FullFrameCopyWorker {android.util.Log.w("GooseCapture","Full copy failed",it)}
        fullCopyWorker=copier
        val layouts=com.gooseassist.perception.GameLayoutTracker()
        var captureSequence = 0L
        var lastBitmapAt = 0L
        var lastFastAt = 0L
        var lastCooldownAt = 0L
        val listener=ImageReader.OnImageAvailableListener { r ->
                if (r !== imageReader) return@OnImageAvailableListener
                val image = r.acquireLatestImage() ?: return@OnImageAvailableListener
                val now = SystemClock.elapsedRealtime()
                val sourceAt=com.gooseassist.perception.FrameTimestamp.elapsedMs(image.timestamp,SystemClock.elapsedRealtimeNanos(),System.nanoTime())
                val sequence = ++captureSequence
                val sourceRoleId = AssistRuntime.currentRoleId.value
                val sourceGameEpoch=identityGameEpoch
                val sourceRouteAllowed=AssistRuntime.realTimeRecordEnabled.value && AssistRuntime.visionPolicy.value.acceptsRoute(sourceAt)
                var fullImageTransferred=false
                var featuresForFull: FloatArray?=null
                try {
                    val plane=image.planes[0]
                    val layout=runCatching {
                        layouts.update(image.width,image.height,plane.rowStride,plane.buffer.duplicate(),now)
                    }.getOrElse {
                        com.gooseassist.perception.GameLayout.baseline(com.gooseassist.perception.PixelBox(0,0,image.width,image.height))
                    }
                    val box=layout.content
                    if (com.gooseassist.BuildConfig.HAS_VISION && now-lastFastAt>=16 && box.w>box.h) {
                        lastFastAt=now
                        runCatching { image.toFastFrame(sourceAt,sequence,
                            AssistRuntime.timer.value.phase==Phase.ROUND && !AssistRuntime.mapOpen.value,layout) }
                            .onSuccess { frame ->
                                featuresForFull=frame.scene
                                frame.takePlayers()?.let {players->
                                    if(AssistRuntime.realTimeRecordEnabled.value && (AssistRuntime.visionPolicy.value.acceptsCombat(sourceAt) ||
                                        com.gooseassist.roleintel.ViewControlReader.supports(sourceRoleId)))combatPipeline?.offer(players,sourceAt,sequence,frame.scene,sourceRoleId)
                                    badgePipeline?.offer(com.gooseassist.perception.BadgeFrame(sourceAt,sequence,players,frame.scene)) ?: players.recycle()
                                }
                                fastPipeline?.offer(frame,sourceGameEpoch,sourceRouteAllowed) ?: frame.release()
                            }
                            .onFailure { android.util.Log.w("GooseFast","ROI copy failed",it) }
                    }
                    val sourceCooldownMapOpen=AssistRuntime.mapOpen.value
                    if (now - lastCooldownAt >= 250 && sourceRoleId != null &&
                        AssistRuntime.realTimeRecordEnabled.value && AssistRuntime.ocrEnabled.value &&
                        AssistRuntime.timer.value.phase == Phase.ROUND && com.gooseassist.perception.CooldownMapPolicy.canCapture(sourceRoleId,sourceCooldownMapOpen) &&
                        AssistRuntime.visionPolicy.value.mode == com.gooseassist.roleintel.VisionMode.NORMAL &&
                        AssistRuntime.primaryUiVisibility.value.accepts(sourceAt)) {
                        lastCooldownAt = now
                        runCatching {
                            val scene = featuresForFull ?: image.sceneFeatures(box)
                            val controls = image.copyActionControls(box)
                            val frame = com.gooseassist.perception.CooldownFrame(sourceAt, sequence,
                                AssistRuntime.timer.value.roundAnchorElapsed, sourceRoleId, scene, controls,sourceCooldownMapOpen)
                            cooldownPipeline?.offer(frame) ?: controls.recycle()
                        }.onFailure { android.util.Log.w("GooseCooldown", "Action ROI copy failed", it) }
                    }
                    val fullRequested=if(!copier.isBusy())fullFrames.consumeRequest() else false
                    val scanRequested=AssistRuntime.realTimeRecordEnabled.value && AssistRuntime.timer.value.phase==Phase.ROUND &&
                        AssistRuntime.primaryUiVisibility.value.accepts(sourceAt) &&
                        com.gooseassist.perception.LocalScanReader.supports(sourceRoleId) &&
                        now-lastBitmapAt>=com.gooseassist.perception.ScanCadence.captureInterval(now,lastLocalScanCandidateAt)
                    val engineerRequested=AssistRuntime.realTimeRecordEnabled.value && AssistRuntime.ocrEnabled.value &&
                        AssistRuntime.timer.value.phase==Phase.ROUND && sourceRoleId=="engineer" &&
                        AssistRuntime.visionPolicy.value.mode==com.gooseassist.roleintel.VisionMode.NORMAL &&
                        AssistRuntime.primaryUiVisibility.value.accepts(sourceAt) && now-lastBitmapAt>=
                        (if(AssistRuntime.mapOpen.value || now-lastEngineerUrgentAt in 0..3000)80L else 250L)
                    val sourceAnchor=AssistRuntime.timer.value.roundAnchorElapsed
                    val sourceMapOpen=AssistRuntime.mapOpen.value
                    if (!copier.isBusy() && (fullRequested || scanRequested || engineerRequested || AssistRuntime.debugStreaming.value && now-lastBitmapAt>=1000)) {
                        lastBitmapAt=now
                        val sourceFeatures=featuresForFull
                        fullImageTransferred=copier.offer(image) {ownedImage->
                            val raw=ownedImage.toRgbaBitmap()
                            val bitmap=if(box.w==raw.width && box.h==raw.height)raw else
                                Bitmap.createBitmap(raw,box.x,box.y,box.w,box.h).also {if(it!==raw)raw.recycle()}
                            latestFullBitmap=bitmap
                            val captured=CapturedDebugFrame(bitmap,sourceAt,sequence,sourceFeatures ?: ownedImage.sceneFeatures(box),sourceRoleId,layout)
                            latestCapturedDebugFrame=captured
                            fullFrames.publish(captured)
                            if(AssistRuntime.realTimeRecordEnabled.value && AssistRuntime.timer.value.phase==Phase.ROUND &&
                                AssistRuntime.primaryUiVisibility.value.accepts(sourceAt)) {
                                localScanPipeline?.offer(bitmap,sourceAt,sequence,sourceRoleId,sourceAnchor,sourceMapOpen)
                                if(AssistRuntime.ocrEnabled.value && AssistRuntime.visionPolicy.value.mode==com.gooseassist.roleintel.VisionMode.NORMAL)
                                    engineerPipeline?.offer(bitmap,sourceAt,sequence,sourceAnchor,sourceRoleId,sourceMapOpen,captured.scene)
                            }
                        }
                    }
                } finally { if(!fullImageTransferred)image.close() }
            }
        captureListener=listener
        reader.setOnImageAvailableListener(listener,Handler(thread.looper))
    }

    @Suppress("DEPRECATION")
    private fun screenSize(): android.graphics.Point {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            android.graphics.Point(bounds.width(), bounds.height())
        } else {
            @Suppress("DEPRECATION")
            val display: Display? = wm.defaultDisplay
            val point = android.graphics.Point()
            display?.getRealSize(point)
            point
        }
    }

    private fun releaseCapture() {
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.setOnImageAvailableListener(null,null)
        captureListener=null
        captureThread?.takeIf {it.isAlive && Thread.currentThread()!==it}?.let {thread->
            val drained=java.util.concurrent.CountDownLatch(1)
            if(Handler(thread.looper).post {drained.countDown()})drained.await(1000,java.util.concurrent.TimeUnit.MILLISECONDS)
        }
        fullCopyWorker?.close();fullCopyWorker=null
        imageReader?.close()
        imageReader = null
        captureThread?.quitSafely()
        captureThread = null
        latestFullBitmap = null
    }

    private fun startFastPerception() {
        if (fastPipeline!=null) return
        engineerPipeline=com.gooseassist.perception.EngineerPipeline(this,{engineerResults.publish(it)},{android.util.Log.w("GooseEngineer",it)})
        scope.launch(Dispatchers.Main.immediate) {
            AssistRuntime.currentRoleId.collect {
                val now=SystemClock.elapsedRealtime()
                closeScanCapture(now,com.gooseassist.roleintel.ScanBoundary.ROLE_CHANGE)
                resetScanCapture(machine.meetingCount+1,roundAnchor,it)
                scanCaptureBoundaryAt=now
                closeEngineer(now,com.gooseassist.roleintel.EngineerClose.ROLE_CHANGE)
                resetEngineer(machine.meetingCount+1,roundAnchor)
                engineerBoundaryAt=now
            }
        }
        scope.launch(Dispatchers.Main.immediate) {engineerResults.flow.collect {r->
            if(machine.phase!=Phase.ROUND || r.anchor!=roundAnchor || r.at<maxOf(roundAnchor,engineerBoundaryAt) ||
                r.roleId!=AssistRuntime.currentRoleId.value || r.roleId!="engineer" ||
                !AssistRuntime.realTimeRecordEnabled.value || !AssistRuntime.ocrEnabled.value ||
                !AssistRuntime.primaryUiVisibility.value.accepts(r.at) || !AssistRuntime.visionPolicy.value.acceptsCombat(r.at))return@collect
            if(r.alert==true || r.mapVisible)lastEngineerUrgentAt=SystemClock.elapsedRealtime()
            engineerJournal.observe(r.at,r.sequence,r.alert,r.range,confirmedAlert=r.status=="urgent_title").forEach {row->
                val notify=row.stage==com.gooseassist.roleintel.EngineerStage.ALERT_OBSERVED && AssistRuntime.hudEnabled.value && SystemClock.elapsedRealtime()-r.at<=1500
                recordEngineer(row.copy(reminderDelivered=notify),r.jpeg,r.at)
            }
        }}
        cooldownPipeline = com.gooseassist.perception.CooldownPipeline(this, { cooldownResults.publish(it) },
            { android.util.Log.w("GooseCooldown", it) })
        scope.launch(Dispatchers.Main.immediate) {
            cooldownResults.flow.collect { acceptCooldownResult(it) }
        }
        localScanPipeline=com.gooseassist.perception.LocalScanPipeline(this,{localScanResults.publish(it)},{android.util.Log.w("GooseScan",it)})
        scope.launch(Dispatchers.Main.immediate) {
            localScanResults.flow.collect {r->
                if(machine.phase!=Phase.ROUND || r.anchor!=roundAnchor || r.at<maxOf(roundAnchor,scanCaptureBoundaryAt) ||
                    r.roleId!=AssistRuntime.currentRoleId.value || r.roleId!=scanCaptureRole || currentGameId==null ||
                    !AssistRuntime.primaryUiVisibility.value.accepts(r.at) ||
                    !AssistRuntime.visionPolicy.value.acceptsCombat(r.at) || !AssistRuntime.realTimeRecordEnabled.value)return@collect
                val snapshot=r.read.snapshot
                if(snapshot!=null)lastLocalScanCandidateAt=r.at
                scanCaptureJournal.observe(r.at,r.sequence,r.mapOpen,snapshot,r.read.status).forEach {capture->
                    if(capture.stage!=com.gooseassist.roleintel.ScanCaptureStage.SNAPSHOT || capture.boundary!=null ||
                        com.gooseassist.perception.ScanCadence.shouldSave(r.at,lastLocalScanSavedAt)) {
                        recordScanCapture(capture,snapshot,r.jpeg,r.at)
                        if(capture.stage==com.gooseassist.roleintel.ScanCaptureStage.SNAPSHOT)lastLocalScanSavedAt=r.at
                    }
                }
            }
        }
        combatPipeline=com.gooseassist.perception.CombatPipeline(this,{combatResults.publish(it)},{android.util.Log.e("GooseCombat",it)})
        scope.launch(Dispatchers.Main.immediate) {
            combatResults.flow.collect {r->
                syncVisionPolicy()
                if(machine.phase!=Phase.ROUND || r.at<roundAnchor || AssistRuntime.mapOpen.value || !AssistRuntime.realTimeRecordEnabled.value ||
                    selfDeadAt!=Long.MIN_VALUE && r.at>=selfDeadAt)return@collect
                if(r.viewRoleId==AssistRuntime.currentRoleId.value && AssistRuntime.primaryUiVisibility.value.accepts(r.at)) {
                    val game=currentGameId
                    val role=r.viewRoleId
                    if(game!=null && role!=null)r.hudSourceAt?.takeIf {it>=roundAnchor}?.let {at ->
                        AssistRuntime.gameplayHudProof=com.gooseassist.perception.GameplayHudProof(game,roundAnchor,role,at)
                    }
                }
                if(r.viewRoleId==AssistRuntime.currentRoleId.value && r.at>=AssistRuntime.visionPolicy.value.since &&
                    AssistRuntime.primaryUiVisibility.value.accepts(r.at) && AssistRuntime.primaryUiVisibility.value.accepts(SystemClock.elapsedRealtime())) {
                    if(r.viewPending)AssistRuntime.setVisionMode(com.gooseassist.roleintel.VisionMode.UNKNOWN,r.at)
                    r.viewTransition?.takeIf {it.firstAt>=maxOf(roundAnchor,AssistRuntime.visionPolicy.value.since)}?.let {v->
                        val effect=if(v.roleId=="birdwatcher" && v.mode in setOf(
                            com.gooseassist.roleintel.VisionMode.BIRDWATCH,com.gooseassist.roleintel.VisionMode.NORMAL))
                            com.gooseassist.roleintel.SkillEffect("birdwatch","观察视野",
                                if(v.mode==com.gooseassist.roleintel.VisionMode.BIRDWATCH) com.gooseassist.roleintel.EffectStatus.APPLIED
                                else com.gooseassist.roleintel.EffectStatus.ENDED,com.gooseassist.roleintel.SkillScope.ROUND) else null
                        writeSkillIntel(com.gooseassist.roleintel.RoleIntel(v.roleId,com.gooseassist.roleintel.IntelKind.MODE,
                            "技能图标与按钮确认：${v.mode.label}",origin=com.gooseassist.roleintel.IntelOrigin.SCREEN,visionMode=v.mode,effect=effect),v.firstAt) {
                            ServiceLocator.evidenceStore.capture(r.evidenceJpeg,r.at,r.sequence)
                        }
                    }
                    syncVisionPolicy()
                }
                val viewDiagnostic=org.json.JSONObject().put("roleId",r.viewRoleId).put("icon",r.viewIcon).put("score",r.viewScore)
                    .put("reader",r.viewReader).put("reason",r.viewReason).put("captionScore",r.viewCaptionScore).put("redSupport",r.viewRedSupport)
                    .put("labels",org.json.JSONArray(r.viewLabels)).put("processingMs",r.viewMs).put("pending",r.viewPending)
                    .put("transition",r.viewTransition?.mode?.name).put("firstObservedAt",r.viewTransition?.firstAt)
                    .put("confirmedAt",r.viewTransition?.confirmedAt).put("currentMode",AssistRuntime.visionPolicy.value.mode.name)
                if(!AssistRuntime.visionPolicy.value.acceptsCombat(r.at)) {
                    return@collect
                }
                val area=routeLocations.near(r.at,machine.meetingCount+1)?.let {GameMaps.displayArea(it.mapId,it.x,it.y)} ?: "位置未确认"
                if(r.viewRoleId=="medium" && AssistRuntime.currentRoleId.value=="medium" && r.mediumAttempted && r.gameplayConfirmed &&
                    AssistRuntime.primaryUiVisibility.value.accepts(r.at) && AssistRuntime.primaryUiVisibility.value.accepts(SystemClock.elapsedRealtime())) {
                    mediumPanelJournal.observe(identityLease(),r.sequence,r.at,r.mediumFraction,r.mediumUseToken)?.let {
                        recordSkillIntel(it,r.at,r.sequence,r.evidenceJpeg)
                    }
                }
                val wall=System.currentTimeMillis()-(SystemClock.elapsedRealtime()-r.at)
                com.gooseassist.roleintel.RoleToastReader.read(r.viewRoleId?.takeIf {it==AssistRuntime.currentRoleId.value},r.text).forEach {
                    if(it.roleId=="tracker" && it.target!=null && AssistRuntime.primaryUiVisibility.value.accepts(r.at) &&
                        r.gameplayConfirmed) roleVisualJournal.mark(identityLease(),it.target,r.at)
                    recordSkillIntel(it,r.at,r.sequence,r.evidenceJpeg)
                }
                r.viewRoleId?.takeIf {it==AssistRuntime.currentRoleId.value && it in setOf("tracker","detective") &&
                    AssistRuntime.primaryUiVisibility.value.accepts(r.at) && AssistRuntime.primaryUiVisibility.value.accepts(SystemClock.elapsedRealtime())}?.let {role->
                    val center=if(r.observedSelf==AssistRuntime.selfNumber.value?.toIntOrNull() && r.ownBodyX!=null && r.ownBodyY!=null)
                        r.ownBodyX to r.ownBodyY else spatialRecorder.ownBodyCenter(r.at,machine.meetingCount+1,roundAnchor)
                    roleVisualJournal.observe(identityLease(),role,r.sequence,r.at,SystemClock.elapsedRealtime(),
                        r.trackingArrow.takeIf {r.gameplayConfirmed},r.detectiveMarks.takeIf {r.gameplayConfirmed}.orEmpty(),AssistRuntime.selfNumber.value?.toIntOrNull(),center?.first,center?.second,
                        routeLocations.near(r.at,machine.meetingCount+1,150),trackerScale(routeLocations.near(r.at,machine.meetingCount+1,150)?.mapId)).forEach {
                        recordSkillIntel(it,r.at,r.sequence,r.evidenceJpeg)
                    }
                }
                val notes=mutableListOf<CombatNote>()
                val evidence=mutableMapOf<CombatNote,SpatialEvidence>()
                r.target?.takeIf {combatEvidence.ownKill(r.at,it)}?.let {target->
                    val note=CombatNote("出刀","${target}号",area,"游戏击倒提示确认")
                    notes+=note;evidence[note]=spatialRecorder.ownKill(r.at,machine.meetingCount+1,roundAnchor,target)
                }
                combatEvidence.corpses(r.sequence,r.at,r.corpses.map {it.x to it.y}).forEach {
                    val candidate=r.corpses.minByOrNull {c->kotlin.math.hypot((c.x-it.first).toDouble(),(c.y-it.second).toDouble())} ?: return@forEach
                    val spatial=spatialRecorder.corpse(r.at,machine.meetingCount+1,roundAnchor,candidate.ground)
                        .copy(colorNumber=candidate.colorNumber,colorProbability=candidate.colorProbability,
                            colorHue=candidate.colorHue,colorSaturation=candidate.colorSaturation,
                            colorValue=candidate.colorValue,colorPixels=candidate.colorPixels,colorRegion=candidate.colorRegion)
                    val point=spatial.project(routeLocations.near(r.at,machine.meetingCount+1,150),AssistRuntime.projectionScale.value)
                    val note=CombatNote("尸体","可见尸体（编号未确认）",point?.displayArea ?: "尸体位置待确认","连续画面可见骨头与红色切面，目标位置来自尸体画面")
                    notes+=note;evidence[note]=spatial
                }
                val combatImage=if(notes.isNotEmpty())ServiceLocator.evidenceStore.capture(r.evidenceJpeg,r.at,r.sequence) else null
                for(note in notes) {
                    var human=note.format()
                    val spatial=evidence.getValue(note).copy(image=combatImage)
                    if(note.kind=="尸体") {
                        if (recallAllowed(r.at)) recall.trigger(RecallKind.BODY,r.at)
                        val replay=RoundEvent(-1,EventType.BODY_FOUND,machine.meetingCount+1,(r.at-roundAnchor).coerceAtLeast(0),wall,SpatialEvidence.attach(human,spatial))
                        val marker=CombatMarkers.project(AssistRuntime.events.value+replay,AssistRuntime.continuousRoute.snapshot(machine.meetingCount+1),AssistRuntime.projectionScale.value).firstOrNull {it.eventId== -1L}
                        if(marker?.confirmed==true)human=CombatNote("尸体","${marker.number}号尸体（已确认）",marker.area,"自己的出刀目标、倒地位置与羽色均匹配").format()
                        else if(marker?.colorMismatch==true)human=CombatNote("尸体","疑似尸体（羽色未匹配${marker.number}号）",marker.area,"出刀目标与倒地位置匹配，但外层羽色未通过核对").format()
                    }
                    logEvent(if(note.kind=="尸体")EventType.BODY_FOUND else EventType.OBSERVE,SpatialEvidence.attach(human,spatial),(r.at-roundAnchor).coerceAtLeast(0),wall)
                }
                if(notes.isNotEmpty())refreshDerivedRecords()
            }
        }
        badgePipeline=com.gooseassist.perception.FastBadgePipeline(this,{badgeResults.publish(it)},
            {android.util.Log.e("GooseBadge",it);AssistRuntime.fastStatus.value="号码牌识别错误"}) { frame ->
            if(recallAllowed(frame.at))recall.frame(frame,AssistRuntime.selfNumber.value?.toIntOrNull()?.takeIf { selfVerified },
                AssistRuntime.visionPolicy.value.mode==com.gooseassist.roleintel.VisionMode.NORMAL)
        }
        scope.launch(Dispatchers.Main.immediate) {
            badgeResults.flow.collect {result->
                syncVisionPolicy()
                val vision=AssistRuntime.visionPolicy.value
                if(machine.phase!=Phase.ROUND || result.frameAt<roundAnchor || AssistRuntime.mapOpen.value ||
                    !AssistRuntime.realTimeRecordEnabled.value || !vision.acceptsIdentities(result.frameAt) ||
                    selfDeadAt!=Long.MIN_VALUE && result.frameAt>=selfDeadAt)return@collect
                val wasFollowing=followedView.blocked(result.frameAt)
                val following=followedView.observeIdentity(result.frameAt,AssistRuntime.selfNumber.value?.toIntOrNull(),result.identityBadges)
                if(!following && !selfVerified) {
                    // Recovered double digits require multiple adjacent reads AND a nickname.
                    // Never feed a supplemental reading to camera-follow or camera-self inference.
                    val extra=result.badges.filter { it.encounterOnly && it.number in setOf(11,13) }
                    seatEvidence.add(result.frameAt,result.identityBadges+extra.map { it.copy(encounterOnly=false) }+
                        result.badges.filter {it.encounterOnly && it.number==9})
                }
                if(following!=wasFollowing) {
                    seatEvidence.clear()
                    recall.interrupt(result.frameAt)
                    badgeTracks.reset();cameraSubject.reset();playerTrackTracker.reset()
                    AssistRuntime.playerTracks.value=emptyList()
                }
                if(following)return@collect
                val ventCaption=result.ventCaption
                if(ventCaption!=null && AssistRuntime.currentRoleId.value=="engineer" &&
                    AssistRuntime.ocrEnabled.value && vision.acceptsCombat(result.frameAt) && recallAllowed(result.frameAt) &&
                    result.frameAt>=cooldownBoundaryAt) {
                    ventIntel(result.sequence,result.frameAt,listOf(ventCaption))?.let { intel ->
                        writeSkillIntel(intel,result.frameAt) { result.image }
                    }
                }
                val cameraNumber=cameraSubject.observe(identityLease(),result.sequence,result.frameAt,result.identityBadges,
                    AssistRuntime.primaryUiVisibility.value.accepts(result.frameAt) && vision.mode==com.gooseassist.roleintel.VisionMode.NORMAL,result.motion)
                // A centered body is not identity evidence. If the profile name is known, wait for
                // the name+seat plate binding instead of locking a wrong seat before the plate appears.
                if(SelfBindingRules.cameraGuessAllowed(AssistRuntime.selfName.value,AssistRuntime.selfNumber.value?.toIntOrNull())) {
                    cameraNumber?.let { number ->
                            AssistRuntime.selfNumber.value=number.toString()
                        }
                }
                val ownSeat=AssistRuntime.selfNumber.value?.toIntOrNull()
                val confirmedGame=currentGameId
                if(confirmedGame!=null && result.identityBadges.singleOrNull {it.number==ownSeat && it.confidence>=.985f && (it.ground?.visibleFeet==true || cameraNumber==ownSeat)}!=null &&
                    AssistRuntime.primaryUiVisibility.value.accepts(result.frameAt)) {
                    if (ownSeat!=null) confirmSeat(confirmedGame,ownSeat)
                    AssistRuntime.gameplayHudProof=com.gooseassist.perception.GameplayHudProof(confirmedGame,roundAnchor,AssistRuntime.currentRoleId.value,result.frameAt)
                }
                if (markedBadgeLease != identityLease()) meetingMarkHud.reset()
                latestMarkedBadges = result
                markedBadgeLease = identityLease()
                meetingMarkHud.observe(result.sequence, result.frameAt, result.badges, SystemClock.elapsedRealtime(),
                    AssistRuntime.selfNumber.value?.toIntOrNull())
                // A new plate updates its annotation immediately; never wait for map/OCR cadence.
                if (AssistRuntime.meetingMarks.value.isNotEmpty()) refreshDerivedRecords()
                val ownGeometry=result.identityBadges.singleOrNull {it.number==ownSeat}
                val geometry=if(ownGeometry!=null && result.badges.none {it.number==ownSeat})result.copy(badges=result.badges+ownGeometry) else result
                spatialRecorder.frame(geometry,AssistRuntime.selfNumber.value?.toIntOrNull(),machine.meetingCount+1,roundAnchor)
                if(!selfVerified && vision.mode==com.gooseassist.roleintel.VisionMode.NORMAL &&
                    recallAllowed(result.frameAt) && (AssistRuntime.fastScene.value=="GAME" || AssistRuntime.hasGameplayHud(result.frameAt)))
                    recall.observeOpening(result.frameAt,result.sequence,result.badges,result.image)
                val observations=badgeTracks.observe(result.sequence,result.frameAt,result.badges,AssistRuntime.selfNumber.value?.toIntOrNull())
                // Tracking consumes the authoritative seat; it must never write a cached seat back.
                val self=ownSeat
                if(self!=null && (selfDeadAt==Long.MIN_VALUE || result.frameAt<selfDeadAt)) {
                    if (vision.mode == com.gooseassist.roleintel.VisionMode.BIRDWATCH &&
                        AssistRuntime.currentRoleId.value == "birdwatcher") {
                        val fresh = watchSightings.fresh(roundAnchor, vision.epoch, self,
                            observations.filter { it.firstAtMs >= vision.since }.map { it.number }, result.frameAt)
                        for (seat in fresh) {
                            writeSkillIntel(com.gooseassist.roleintel.RoleIntel("birdwatcher",
                                com.gooseassist.roleintel.IntelKind.ACTION, "观察视野目击 · 距离未知", target=seat,
                                origin = com.gooseassist.roleintel.IntelOrigin.SCREEN), result.frameAt) { result.image }
                        }
                    }
                    reviewJournal?.observeFrame(machine.meetingCount+1,(result.frameAt-roundAnchor).coerceAtLeast(0),
                        observations.mapTo(mutableSetOf()) { it.number }) { number ->
                        spatialRecorder.encounter(result.frameAt,machine.meetingCount+1,roundAnchor,number).copy(perceptionMode=vision.mode.name)
                    }
                    if(result.frameAt-lastReviewPublishAt>=500) {lastReviewPublishAt=result.frameAt;AssistRuntime.sightings.value=reviewJournal?.snapshot().orEmpty()}
                }
                val wall=System.currentTimeMillis()-(SystemClock.elapsedRealtime()-result.frameAt)
                val encounterArea=if (!vision.geometry) null else routeLocations.near(result.frameAt,machine.meetingCount+1,1200)?.let {GameMaps.displayArea(it.mapId,it.x,it.y)}
                val players=observations.map {EncounterPlayer(it.number.toString(),com.gooseassist.perception.FixedBadgePalette.name(it.number))}.toSet()
                // Wait for a current-game self binding. Never guess self by white/seat 1.
                if(self!=null)roundRecorder.observe(wall,encounterArea ?: "位置未确认",players,verifiedArea=true).forEach {rawNote->
                    val parsed=EncounterNote.parse(rawNote)!!
                    val seat=parsed.players.singleOrNull()?.substringBefore('号')?.toIntOrNull()
                    val at=observations.firstOrNull {it.number==seat}?.firstAtMs?.coerceAtLeast(roundAnchor) ?: result.frameAt
                    val spatial=(seat?.let {spatialRecorder.encounter(at,machine.meetingCount+1,roundAnchor,it)} ?: SpatialEvidence(null,null))
                        .copy(perceptionMode=vision.mode.name)
                    val targetPoint=spatial.project(routeLocations.near(at,machine.meetingCount+1,150),AssistRuntime.projectionScale.value)
                    val specialArea=targetPoint?.displayArea ?: encounterArea
                    val plainNote=EncounterNote.format(parsed.kind,parsed.players,
                        if(vision.geometry)EncounterAreaResolver.resolve(targetPoint,spatial.target,encounterArea)
                        else specialArea ?: "特殊视野目标区域待确认")
                    val note=SpatialEvidence.attach(plainNote,spatial)
                    logEvent(EventType.OBSERVE,note,(at-roundAnchor).coerceAtLeast(0),System.currentTimeMillis()-(SystemClock.elapsedRealtime()-at))
                }
                val tracks=observations.map {o->
                    val spatial=spatialRecorder.encounter(o.atMs,machine.meetingCount+1,roundAnchor,o.number).copy(perceptionMode=vision.mode.name)
                    val targetArea=spatial.project(routeLocations.near(o.atMs,machine.meetingCount+1,150),AssistRuntime.projectionScale.value)?.displayArea
                    PlayerObservation(o.number.toString(),com.gooseassist.perception.FixedBadgePalette.name(o.number),
                        null,o.x,o.y,targetArea,o.atMs,.9f,false)}
                AssistRuntime.playerTracks.value=playerTrackTracker.update(tracks,result.frameAt)
            }
        }
        fastPipeline=com.gooseassist.perception.FastPerceptionPipeline(this,
            onResult={ fastResults.publish(it) },
            onError={ AssistRuntime.fastStatus.value="快速通道错误：$it";android.util.Log.e("GooseFast",it) })
        scope.launch(Dispatchers.Main.immediate) {
            fastResults.flow.collect { result ->
                if(result.gameEpoch!=identityGameEpoch)return@collect
                syncVisionPolicy()
                if(result.phaseEvidence)AssistRuntime.fastScene.value=result.scene.label
                val eventAgeMs=SystemClock.elapsedRealtime()-result.frameAt
                AssistRuntime.fastLatencyMs.value=eventAgeMs
                AssistRuntime.fastStatus.value=if(routeFileWriter?.failure!=null)"路线保存失败" else
                    "${result.scene.label} ${(result.scene.confidence*100).toInt()}% · ${eventAgeMs}ms"
                AssistRuntime.routeMapBitmap.value=result.mapBitmap
                AssistRuntime.routeMapId.value=result.mapId
                if (result.phaseEvidence && result.scene.confidence>=.9f) lastConfidentFastAt=result.frameAt
                val transition=if(result.phaseEvidence)fastSceneGate.update(machine.phase,result.scene,result.markerPresent,result.frameAt) else null
                if(transition!=null && transition.signal in setOf(Signal.MEETING_START,Signal.GAME_END,Signal.RESET)) {
                    // Save old-round evidence before a closing signal destroys its writer/window.
                    // Exclude the meeting/end frame itself by sealing at the original source boundary.
                    routeRecordingWindow.endRound(transition.atMs)
                    saveRouteSamples(result)
                    applySignal(transition.signal,transition.atMs)
                }else {
                    transition?.let {applySignal(it.signal,it.atMs)}
                    saveRouteSamples(result)
                }
                if(routeWriterEnding && !result.phaseEvidence && result.recoveryPendingFrames==0 && !result.recoveryBusy) {
                    routeFileWriter?.close();routeFileWriter=null;routeWriterEnding=false
                }
                val batchQueueState=batchRoutePipeline?.queueState()
                // Route persistence and phase evidence consume every completed result.
                // The timer view animates from its anchor; rebuilding HUD elements
                // on every map point adds unnecessary main-thread work.
                val hudAt=SystemClock.elapsedRealtime()
                if(hudAt-lastFastHudAt>=100) {lastFastHudAt=hudAt;refreshDerivedRecords()}
            }
        }
    }

    private fun saveRouteSamples(result: com.gooseassist.perception.FastPerceptionResult) {
        val mapSamples=(result.recovered+listOfNotNull(result.position?.let {com.gooseassist.perception.RecoveredMapPosition(result.frameAt,it)}))
            .distinctBy {it.at}.sortedBy {it.at}
        // Recovery inputs were gated by the recording/vision policy at capture time.
        // A newer mode must not erase valid pre-transition samples, or relabel ghost inputs.
        for(sample in mapSamples)if ((machine.phase in setOf(Phase.ROUND,Phase.MEETING) || machine.phase==Phase.ENDED && routeWriterEnding) && AssistRuntime.realTimeRecordEnabled.value) {
            val window=routeRecordingWindow.locate(result.gameEpoch,sample.at) ?: continue
            val writer=routeFileWriter ?: continue
            val wall=System.currentTimeMillis()-(SystemClock.elapsedRealtime()-sample.at)
            val p=sample.position
            if (followedView.blocked(sample.at) || selfDeadAt != Long.MIN_VALUE && sample.at >= selfDeadAt) continue
            if (MapAreaMasks.contains(p.mapId,p.x,p.y)==false) continue
            val point=AssistRuntime.continuousRoute.append(window.round,sample.at,
                sample.at-window.anchor,wall,p.x,p.y,p.confidence,p.source,p.relativeX,p.relativeY,p.motionEpoch,p.mapId)
            if (point!=null) {
                if(machine.phase==Phase.ROUND && point.round==machine.meetingCount+1 && point.capturedAt>=lastSpatialPoseAt) {
                    routeLocations.add(point);spatialRecorder.position(point);lastSpatialPoseAt=point.capturedAt
                }
                if (!writer.append(point)) AssistRuntime.fastStatus.value=if(writer.failure==null)"轨迹磁盘队列已满" else "路线保存失败"
                if (sample.at-lastPositionLogAt>=1000) {
                    lastPositionLogAt=sample.at
                    logEvent(EventType.OBSERVE,"【位置】${point.x},${point.y} · ${point.source}",point.offsetMs,point.wallClock,window.round)
                }
            }
        }
    }

    // ---- 识别循环 ----

    private fun startCaptureLoop() {
        if (captureLoopStarted) return
        captureLoopStarted = true
        var ocrTick = 0
        var cachedStateBoxes: List<OcrLine> = emptyList()
        var cachedControls: List<OcrLine> = emptyList()
        val cuckooProgress=com.gooseassist.roleintel.CuckooProgress()
        var lastStateScan = 0L
        var lastPlayersScan = 0L
        var stateSourceSequence = 0L
        var lastProcessedSequence=Long.MIN_VALUE
        scope.launch {
            while (projection != null) {
                // The independent badge/map workers own real-time work. Bound full
                // 4-Mpixel OCR copies even when the smaller OCR crops finish quickly.
                delay(if(badgePipeline!=null && AssistRuntime.selfNumber.value!=null)500L else SAMPLE_INTERVAL_MS)
                if(!AssistRuntime.ocrEnabled.value) {delay(250);continue}
                val captured = fullFrames.awaitNew() ?: continue
                val cycleStart = SystemClock.elapsedRealtime()
                if(captured.sequence==lastProcessedSequence)continue
                lastProcessedSequence=captured.sequence
                val full = captured.bitmap
                val capturedScene=slowFrameScene.predict(captured.scene)
                val phaseBefore = machine.phase.name
                val lastEventBefore = AssistRuntime.events.value.lastOrNull()?.id ?: 0
                // Recognition only needs RGB. GrayFrame is generated when the template editor asks for it.
                val baseBitmap=runCatching {scaleForOcr(full,BASE_WIDTH)}.getOrNull() ?: continue
                AssistRuntime.lastFrameBitmap.value = baseBitmap

                // 全帧 OCR 只用于开局/会议/结算状态锚点；玩家与地点一律走固定区域裁剪
                ocrTick++
                if (AssistRuntime.ocrEnabled.value && ocrTick % OCR_EVERY_N_FRAMES == 0) {
                    val scanInterval=when {
                        machine.phase==Phase.MEETING -> 600L
                        justEndedId!=null && captured.atMs-justEndedAt in 0..35000 -> if(savedPageId==justEndedId)900L else 450L
                        else -> 2000L
                    }
                    val refreshState = cycleStart - lastStateScan >= scanInterval
                    if (refreshState) {
                        val primary=runCatching { OcrEngine.recognizeWithBoxes(baseBitmap) }.getOrDefault(emptyList())
                        cachedStateBoxes=runCatching {TransitionLabels.banner(baseBitmap,primary)}.getOrDefault(primary)
                        lastStateScan = cycleStart
                        stateSourceSequence = captured.sequence
                    }
                    val stateBoxes = cachedStateBoxes
                    val stateLines = runCatching { stateBoxes.map { it.text } }
                        .onFailure { android.util.Log.w("GooseOCR", "状态识别失败：${it.message}") }
                        .getOrDefault(emptyList())
                    var pageId:Long?=null
                    val showcase=refreshState && WinnerShowcase.matches(stateLines)
                    if (refreshState) lastStateLines = stateLines
                    if (refreshState && TrainingModeDetector.hudTrainingMarker(stateBoxes, baseBitmap.width, baseBitmap.height)) {
                        noteTrainingEvidence(captured.atMs)
                    }
                    if (refreshState) withContext(Dispatchers.Main.immediate) {
                        fastSceneGate.observeRoleCard(machine.phase, captured.atMs, stateLines)
                        if(captured.atMs>=lastSignalAt && AssistRuntime.realTimeRecordEnabled.value &&
                            (showcase || (SettlementPage.unobstructed(stateLines) && SettlementPage.aligned(stateBoxes,baseBitmap.width)))) {
                            val id=if(machine.phase==Phase.ROUND || machine.phase==Phase.MEETING) currentGameId
                                else justEndedId?.takeIf {captured.atMs-justEndedAt in 0..60000}
                            if(id!=savedPageId && (!showcase || id!=savedShowcaseId))pageId=id
                        }
                    }
                    // Keep the captured frame leased until compression finishes, off the main thread.
                    pageId?.let {id->
                        withContext(Dispatchers.IO) {
                            runCatching {SettlementPage.save(this@ReviewEngineService,id,full,showcase)}
                                .onSuccess {
                                    if(showcase)savedShowcaseId=id else {
                                        savedPageId=id
                                        scope.launch(Dispatchers.IO) {
                                            if(com.gooseassist.BuildConfig.HAS_VISION)runCatching { IdentityRecovery.afterCapture(applicationContext,id) }
                                                .onFailure {android.util.Log.w("GooseIdentity","原图补读失败",it)}
                                        }
                                    }
                                }
                                .onFailure {android.util.Log.w("GooseSettlement","结算画面保存失败",it)}
                        }
                    }
                    // Both reads belong to the same capture. The roster counts each seat only once.
                    val resultBoxes=if(refreshState && AssistRuntime.realTimeRecordEnabled.value &&
                        SettlementPage.unobstructed(stateLines) && SettlementPage.aligned(stateBoxes,baseBitmap.width)) {
                        stateBoxes + runCatching {SettlementLabels.read(full,baseBitmap.width)}.getOrDefault(emptyList())
                    } else if(showcase && AssistRuntime.realTimeRecordEnabled.value) {
                        runCatching {TransitionLabels.lineup(baseBitmap,stateBoxes,
                            ServiceLocator.rolesRepository.all().map {it.name}.toSet())}.getOrDefault(stateBoxes)
                    } else stateBoxes
                    if (refreshState) withContext(Dispatchers.Main.immediate) {
                        readWinner(captured.atMs,captured.sequence,stateLines,resultBoxes,baseBitmap.width)
                        if(sessionId!=null && settlementGate.observe(captured.atMs,
                            savedPageId==sessionId && SettlementPage.unobstructed(stateLines) &&
                            SettlementPage.aligned(stateBoxes,baseBitmap.width))) {
                            if(machine.phase==Phase.ROUND || machine.phase==Phase.MEETING)
                                applySignal(Signal.GAME_END,captured.atMs)
                            requestClose(1000L)
                        }
                        if (captured.atMs >= lastSignalAt && machine.phase in setOf(Phase.ROUND,Phase.MEETING) &&
                            mainCityExit.update(captured.atMs,stateLines)) {
                            routeRecordingWindow.endRound(captured.atMs)
                            applySignal(Signal.RESET,captured.atMs)
                        }
                    }
                    if (refreshState && machine.phase in setOf(Phase.ROUND,Phase.MEETING)) {
                        val deathVisible=SelfDeathVision.matches(stateBoxes,baseBitmap.width,baseBitmap.height)
                        val game = currentGameId
                        val deadAnchor = roundAnchor
                        val deadRound = if(machine.phase==Phase.MEETING)machine.meetingCount else machine.meetingCount+1
                        if (game != null) withContext(Dispatchers.Main.immediate) {
                            if(currentGameId!=game || roundAnchor!=deadAnchor || captured.atMs<deadAnchor ||
                                machine.phase !in setOf(Phase.ROUND,Phase.MEETING))return@withContext
                            syncRecordingLife()
                            if(!recordingLifeGate.observeBanner(captured.atMs,deathVisible,SystemClock.elapsedRealtime()))return@withContext
                            applyRecordingBoundary()
                            val deathWall = System.currentTimeMillis()-(SystemClock.elapsedRealtime()-captured.atMs)
                            logEvent(EventType.MANUAL_NOTE,
                                SelfLifeRecord(SelfLifeState.DEAD,"画面识别：被击倒了 · 第${deadRound}轮").noteText(),
                                captured.atMs-deadAnchor,deathWall,deadRound,notify=false)
                        }
                    }
                    if (refreshState) {
                        val obs=if(machine.phase==Phase.MEETING)
                            com.gooseassist.meeting.MeetingOcrParser.parse(stateBoxes,baseBitmap.width,baseBitmap.height) else null
                        if(obs!=null) {
                            val roll=obs.phase==com.gooseassist.meeting.MeetingPhase.ROLL_CALL && !obs.occluded
                            val labels=if(roll && meetingAudio!=null)
                                runCatching {com.gooseassist.meeting.SpeakerTitle.read(baseBitmap,stateBoxes)}.getOrDefault(emptyList())
                                else emptyList()
                            withContext(Dispatchers.Main.immediate) {
                                val game=currentGameId ?: return@withContext
                                if(machine.phase!=Phase.MEETING || captured.atMs<lastSignalAt)return@withContext
                                val self=AssistRuntime.selfNumber.value?.toIntOrNull()
                                val visible=AssistRuntime.primaryUiVisibility.value.accepts(captured.atMs)
                                val turn=if(visible)speakerTurns.observe(game,machine.meetingCount,captured.atMs,obs,self)
                                    else {speakerTurns.reset();null}
                                val seat=turn?.seat
                                val now=SystemClock.elapsedRealtime()
                                val active=turn?.takeIf {it.active(game,machine.meetingCount,now)}
                                if(active!=null)refreshSpeakerIndex(game)
                                AssistRuntime.speakerTurn.value=active
                                AssistRuntime.currentSpeaker.value=active?.let {"${it.seat}号"}
                                if(seat!=null && seat!=lastMeetingSpeaker) {
                                    lastMeetingSpeaker=seat
                                    logEvent(EventType.SPEECH,"${seat}号 轮到发言（画面提示）",
                                        wallClockOverride=System.currentTimeMillis()-(now-captured.atMs),notify=false)
                                }
                                // A conflicting prompt cannot be repaired from a nickname on another frame.
                                val blocked=obs.selfSpeaking && (self==null || obs.currentSpeaker?.seat?.let {it!=self}==true)
                                meetingAudio?.timeline?.observe(captured.atMs,seat,
                                    roll && visible && !blocked && "conflicting_speakers" !in obs.notes,labels)
                                refreshDerivedRecords()
                            }
                        }
                    }

                    if(refreshState) withContext(Dispatchers.Main.immediate) {
                        if(machine.phase==Phase.IDLE && captured.atMs>=lastSignalAt && AssistRuntime.primaryUiVisibility.value.accepts(captured.atMs))
                            selfProfileReader.update(stateBoxes,baseBitmap.width,baseBitmap.height,captured.atMs)
                                ?.let { name ->
                                    AssistRuntime.selfName.value = name
                                    SelfIdentityStore.save(this@ReviewEngineService, name)
                                }
                    }
                    if (refreshState && AssistRuntime.selfName.value==null &&
                        ((capturedScene.label=="ROLE" && capturedScene.confidence>=.9f) || machine.phase==Phase.ROUND)) {
                        val candidate=stateBoxes.firstOrNull { line ->
                            val cx=(line.left+line.right)/2f/baseBitmap.width
                            val cy=(line.top+line.bottom)/2f/baseBitmap.height
                            cx in .40f..65f/100 && cy in .25f..42f/100 && EncounterVision.isLikelyNameText(line.text)
                        }?.text?.trim()?.takeIf {it.length in 2..16}
                        if(candidate==null) {pendingSelfName=null;pendingSelfNameCount=0}
                        else if(candidate==pendingSelfName) {
                            pendingSelfNameCount++
                            // Role card is already a dedicated profile screen; gameplay needs two
                            // frames so a random centered player name cannot become the profile.
                            val need=if(capturedScene.label=="ROLE" && capturedScene.confidence>=.9f)1 else 2
                            if(pendingSelfNameCount>=need) {
                                AssistRuntime.selfName.value=candidate
                                SelfIdentityStore.save(this@ReviewEngineService, candidate)
                                pendingSelfName=null;pendingSelfNameCount=0
                            }
                        } else {pendingSelfName=candidate;pendingSelfNameCount=1}
                    }
                    val stateFinishedAt = SystemClock.elapsedRealtime()
                    var meetingAnnotations: List<com.gooseassist.meeting.AnnotationChange> = emptyList()
                    var meetingVote: com.gooseassist.meeting.VoteObservation? = null
                    if (refreshState && machine.phase == Phase.MEETING) {
                        val source = com.gooseassist.perception.MeetingMarkScope(identityGameEpoch, currentGameId, machine.meetingCount)
                        val taskSample=runCatching {com.gooseassist.perception.MeetingTaskProgressReader.read(baseBitmap,stateBoxes)}
                            .onFailure {android.util.Log.w("GooseTasks","Task bar read failed",it)}.getOrNull()
                        val reading = com.gooseassist.perception.MeetingMarkVision.read(this@ReviewEngineService, full, stateBoxes,
                            ServiceLocator.rolesRepository.all().map { it.name }.toSet() + setOf("鹅", "鸭子", "中立", "单走", "带刀", "组1", "组2", "组3"))
                        // Reader is retained for development; real-frame validation is required before enabling ingestion.
                        val voteReading = if (AUTOMATIC_PUBLIC_VOTES) try {
                            com.gooseassist.perception.PublicVoteVision.read(this@ReviewEngineService, full, stateBoxes, baseBitmap.width)
                        } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                        catch (failure: Exception) {
                            android.util.Log.w("GooseVotes", "公布票数读取失败", failure)
                            com.gooseassist.perception.PublicVoteVisionResult(null, "reader_error")
                        } else com.gooseassist.perception.PublicVoteVisionResult(null, "disabled_pending_validation")
                        withContext(Dispatchers.Main.immediate) {
                            val current = com.gooseassist.perception.MeetingMarkScope(identityGameEpoch, currentGameId, machine.meetingCount)
                            if(source==current && machine.phase==Phase.MEETING && captured.atMs>=roundAnchor &&
                                AssistRuntime.realTimeRecordEnabled.value && AssistRuntime.primaryUiVisibility.value.accepts(captured.atMs)) {
                                current.gameId?.let {game->
                                    meetingTaskJournal.observe(game,current.meeting,captured.sequence,captured.atMs,taskSample)?.let {record->
                                        val offset=AssistRuntime.timer.value.frozenElapsedMs
                                        val photo=ServiceLocator.evidenceStore.captureMeeting(baseBitmap,captured.atMs,captured.sequence,current.meeting,offset)
                                        val note=record.copy(image=photo).note()
                                        logEvent(EventType.MANUAL_NOTE,if(photo==null)note else note + SpatialEvidence.attach("",SpatialEvidence(null,null,image=photo)),
                                            offset,roundOverride=current.meeting,notify=false)
                                    }
                                }
                            }
                            val changes = meetingMarks.observe(source, current, captured.sequence, captured.atMs,
                                machine.phase == Phase.MEETING && captured.atMs >= roundAnchor &&
                                    AssistRuntime.primaryUiVisibility.value.accepts(captured.atMs) && AssistRuntime.realTimeRecordEnabled.value, reading.cards)
                            AssistRuntime.meetingMarks.value = meetingMarks.snapshot()
                            meetingAnnotations = changes.map { change ->
                                com.gooseassist.meeting.AnnotationChange(
                                    targetSeat = change.number,
                                    beforeLabel = change.before,
                                    afterLabel = change.after,
                                    atMs = null,
                                    meetingIndex = current.meeting,
                                    evidence = com.gooseassist.meeting.Evidence(
                                        "meeting_mark_change",
                                        frameSeq = captured.sequence,
                                        text = "${change.before ?: "∅"}→${change.after ?: "∅"}",
                                    ),
                                )
                            }
                            changes.forEach { change ->
                                val offset = AssistRuntime.events.value.lastOrNull {
                                    it.type == EventType.MEETING_START && it.roundIndex == current.meeting
                                }?.offsetMs
                                logEvent(EventType.MANUAL_NOTE, MeetingMarkRecord(change.number, change.after).noteText(),
                                    offsetOverride = offset, notify = false)
                            }
                            val meetingOffset = AssistRuntime.events.value.lastOrNull {
                                it.type == EventType.MEETING_START && it.roundIndex == current.meeting
                            }?.offsetMs
                            publicVoteTracker.observe(source, current, captured.sequence, captured.atMs,
                                machine.phase == Phase.MEETING && captured.atMs >= roundAnchor && meetingOffset != null &&
                                    AssistRuntime.primaryUiVisibility.value.accepts(captured.atMs) && AssistRuntime.realTimeRecordEnabled.value,
                                voteReading.reading)?.let { votes ->
                                val confirmed=checkNotNull(publicVoteTracker.snapshot(current))
                                meetingVote=com.gooseassist.meeting.VoteObservation(
                                    abstainCount=confirmed.abstainCount,seatVotes=confirmed.voteCounts,
                                    rawTexts=votes.texts,coverage=com.gooseassist.meeting.Coverage.PARTIAL,
                                    evidence=votes.texts.map {text ->
                                        com.gooseassist.meeting.Evidence("public_vote_text",frameSeq=captured.sequence,text=text)
                                    })
                                val offset = checkNotNull(meetingOffset)
                                val image = ServiceLocator.evidenceStore.captureMeeting(full, captured.atMs, captured.sequence, current.meeting, offset)
                                val record = PublicVoteRecord(votes.voteCounts, votes.abstainCount, captured.atMs, captured.sequence, votes.texts, image)
                                logEvent(EventType.OBSERVE, record.noteText(), offsetOverride = offset, roundOverride = current.meeting,
                                    wallClockOverride = System.currentTimeMillis() - (SystemClock.elapsedRealtime() - captured.atMs), notify = false)
                            }
                        }
                    }
                    if (refreshState) {
                        val meetingCandidate = machine.phase == Phase.MEETING ||
                            com.gooseassist.meeting.looksLikeMeetingFrame(stateBoxes)
                        val gameId = currentGameId
                        if (gameId != null && machine.phase == Phase.ROUND && !meetingCandidate &&
                            AssistRuntime.realTimeRecordEnabled.value &&
                            AssistRuntime.primaryUiVisibility.value.accepts(captured.atMs) &&
                            stateBoxes.any { line -> '受' in line.text }
                        ) {
                            runCatching {
                                meetingRecorder.observePreMeeting(
                                    gameId = gameId,
                                    atMs = captured.atMs,
                                    frameSeq = captured.sequence,
                                    stateLines = stateBoxes,
                                    fullWidth = baseBitmap.width,
                                    fullHeight = baseBitmap.height,
                                )
                            }.onFailure { failure ->
                                android.util.Log.w("GooseMeeting", "会前触发检测失败（采集继续）", failure)
                            }
                        }
                        if (meetingCandidate && gameId != null) {
                            if(machine.phase==Phase.MEETING && !selfVerified && captured.atMs>=roundAnchor &&
                                AssistRuntime.realTimeRecordEnabled.value && AssistRuntime.primaryUiVisibility.value.accepts(captured.atMs)) {
                                val seat=com.gooseassist.perception.SeatEvidence.meetingSeat(stateBoxes,baseBitmap.width,
                                    AssistRuntime.selfName.value,ServiceLocator.rolesRepository.byId(AssistRuntime.currentRoleId.value)?.name)
                                if(seat!=null)withContext(Dispatchers.Main.immediate) {
                                    if(machine.phase==Phase.MEETING && gameId==currentGameId && !selfVerified &&
                                        captured.atMs>=roundAnchor && (AssistRuntime.selfNumber.value==null ||
                                            AssistRuntime.selfNumber.value==seat.toString())) {
                                        AssistRuntime.selfNumber.value=seat.toString()
                                        selfVerified=true
                                        confirmSeat(gameId,seat)
                                    }
                                }
                            }
                            val meetingIndex = if (machine.phase == Phase.MEETING) machine.meetingCount else machine.meetingCount + 1
                            if (meetingIndex in 1..99 && AssistRuntime.realTimeRecordEnabled.value &&
                                AssistRuntime.primaryUiVisibility.value.accepts(captured.atMs)
                            ) {
                                val boardProvider = com.gooseassist.meeting.BoardProvider {
                                    com.gooseassist.meeting.MeetingBoardVision.read(
                                        this@ReviewEngineService, full, stateBoxes, baseBitmap.width,
                                    )
                                }
                                runCatching {
                                    val cards=roster(gameId).meetingNames
                                    if(refreshState && machine.phase==Phase.MEETING && captured.atMs>=roundAnchor)
                                        cards.observe(captured.sequence,baseBitmap.width,stateBoxes)
                                    meetingRecorder.observe(
                                        verifiedCards = cards.verified(),
                                        exileCards = cards,
                                        gameId = gameId,
                                        meetingIndex = meetingIndex,
                                        atMs = captured.atMs,
                                        frameSeq = captured.sequence,
                                        stateLines = stateBoxes,
                                        fullWidth = baseBitmap.width,
                                        fullHeight = baseBitmap.height,
                                        selfSeat = AssistRuntime.selfNumber.value?.toIntOrNull(),
                                        selfName = AssistRuntime.selfName.value,
                                        annotations = meetingAnnotations,
                                        boardProvider = boardProvider,
                                        vote = meetingVote,
                                        confirmedVotesOnly = AUTOMATIC_PUBLIC_VOTES,
                                        meetingPhaseActive = machine.phase == Phase.MEETING,
                                        knownSeatNames = AssistRuntime.playerPlates.value.values
                                            .mapNotNull { plate ->
                                                val seat = plate.number.toIntOrNull()
                                                    ?.takeIf { it in 1..15 } ?: return@mapNotNull null
                                                val name = plate.name.trim()
                                                    .takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                                                seat to name
                                            }
                                            .toMap(),
                                    )
                                }.onFailure { failure ->
                                    android.util.Log.w("GooseMeeting", "会议观测接入失败（采集继续）", failure)
                                }
                            }
                        }
                    }
                    if (refreshState) readOwnRole(stateBoxes, baseBitmap.width, baseBitmap.height,
                        capturedScene.label, capturedScene.confidence, captured.atMs, captured.sequence,
                        AssistRuntime.mapOpen.value || MapOpenDetector().let { gate -> gate.update(stateLines); gate.isObscured },
                        EncounterVision.hasModal(stateBoxes))
                    val inPlay=machine.phase==Phase.ROUND
                    if(inPlay && refreshState && capturedScene.label=="GAME" && capturedScene.confidence>=.8f &&
                        !AssistRuntime.mapOpen.value && !EncounterVision.hasModal(stateBoxes) &&
                        !MapOpenDetector().let { it.update(stateLines);it.isObscured } &&
                        AssistRuntime.visionPolicy.value.acceptsCombat(captured.atMs)) {
                        val at=captured.atMs
                        val lease=identityLease()
                        val profile=AssistRuntime.selfName.value?.trim()
                        // Try before the player and room OCR jobs. Require a unique, exact
                        // nickname and two agreeing independent adjacent badge detections.
                        val early=if(!selfVerified && profile!=null && profile.length>=3)
                            seatEvidence.early(at,lease.roundAnchor,profile,stateBoxes,baseBitmap.width,baseBitmap.height)
                            else null
                        val vent=if(captured.roleId=="engineer")
                            com.gooseassist.roleintel.VentButtonMemory.hudLabels(stateBoxes,baseBitmap.width,baseBitmap.height)
                            else emptyList()
                        if(early!=null || vent.isNotEmpty()) withContext(Dispatchers.Main.immediate) {
                            if(lease.accepts(identityLease(),machine.phase,at) && !followedView.blocked(at) &&
                                AssistRuntime.primaryUiVisibility.value.accepts(at) && AssistRuntime.realTimeRecordEnabled.value &&
                                AssistRuntime.visionPolicy.value.acceptsCombat(at) && selfDeadAt==Long.MIN_VALUE &&
                                !AssistRuntime.mapOpen.value) {
                                if(early!=null && !selfVerified && AssistRuntime.selfName.value?.trim()==profile &&
                                    AssistRuntime.selfNumber.value.let {it==null || it==early.number.toString()}) {
                                    AssistRuntime.selfNumber.value=early.number.toString()
                                    selfVerified=true
                                    currentGameId?.let {confirmSeat(it,early.number)}
                                }
                                if(vent.isNotEmpty() && AssistRuntime.currentRoleId.value=="engineer" && at>=cooldownBoundaryAt)
                                    ventIntel(captured.sequence,at,vent)?.let {recordSkillIntel(it,at,captured.sequence,baseBitmap)}
                            }
                        }
                    }
                    val readPlayers=inPlay && (badgePipeline==null || (!selfVerified && cycleStart-lastPlayersScan >=
                        (if(captured.atMs-roundAnchor in 0..12000 && !AssistRuntime.selfName.value.isNullOrBlank()) 250L else 400L)) ||
                        cycleStart-lastPlayersScan>=4000L)
                    val playBitmap = if(readPlayers)runCatching { cropRegion(full, 0.26f, 0.30f, 0.90f, 0.82f) }.getOrNull() else null
                    // Keep full detail until identity is verified. Subsequent scans only
                    // supplement the independent high-frequency badge pipeline.
                    val playOcrBitmap=playBitmap?.let {scaleForOcr(it,if(selfVerified && badgePipeline!=null)1280 else 1600)}
                    if(readPlayers)lastPlayersScan=cycleStart
                    val playLines = playOcrBitmap?.let { bitmap ->
                        runCatching { OcrEngine.recognizeWithBoxes(bitmap) }
                            .onFailure { android.util.Log.w("GooseOCR", "玩家区识别失败：${it.message}") }
                            .getOrDefault(emptyList())
                    }.orEmpty()
                    val playersFinishedAt = SystemClock.elapsedRealtime()
                    val modalBlocked = com.gooseassist.perception.EncounterScreen.victimBanner(baseBitmap) || EncounterVision.hasModal(playLines) || stateLines.any { line ->
                        listOf("公告", "用户协议", "隐私政策", "正在加载", "确认退出").any { it in line }
                    }
                    val names = EncounterVision.names(playLines)
                    val numbers = EncounterVision.numbers(playLines)

                    // Read only the current-room label, not every room on the map or the CD HUD.
                    val phaseFallback=refreshState && SystemClock.elapsedRealtime()-lastConfidentFastAt>1500
                    val mapBitmap = if(inPlay || phaseFallback)runCatching { cropRegion(full, 0.81f, 0.185f, 0.96f, 0.23f) }.getOrNull() else null
                    lastMapLines = mapBitmap?.let { bitmap ->
                        val scaled = scaleForOcr(bitmap, 1400)
                        try { runCatching { OcrEngine.recognize(scaled) }
                            .onFailure { android.util.Log.w("GooseOCR", "地图识别失败：${it.message}") }
                            .getOrDefault(emptyList())
                        } finally {
                            if(scaled!==bitmap)scaled.recycle()
                            bitmap.recycle()
                        }
                    }.orEmpty()
                    lastMapLines.firstOrNull {RoomMapHints.candidates(it).isNotEmpty()}
                        ?.let {fastPipeline?.setRoomHint(it)}

                    val mapFinishedAt = SystemClock.elapsedRealtime()
                    val mapConfirmed = mapOpenDetector.update(
                        stateLines + lastMapLines + playLines.map { it.text },
                        visualHint = playLines.size >= 8,
                    )
                    val mapOpen = mapOpenDetector.isObscured
                    android.util.Log.d("GooseMap", "open=$mapOpen playLines=${playLines.size} tracks=${AssistRuntime.playerTracks.value.size}")
                    if (mapOpen != AssistRuntime.mapOpen.value) {
                        AssistRuntime.mapOpen.value = mapOpen
                    }

                    if (mapConfirmed) {
                        val anchors = stateBoxes.mapNotNull { line ->
                            val room = OBSERVE_AREAS.firstOrNull { it == line.text.trim().replace(" ", "") } ?: return@mapNotNull null
                            val x = (line.left + line.right) / 2f / baseBitmap.width
                            val y = (line.top + line.bottom) / 2f / baseBitmap.height
                            if (x in 0.12f..0.88f && y in 0.12f..0.90f) room to (x to y) else null
                        }.toMap()
                        if (anchors.size >= 3) {
                            AssistRuntime.mapAnchors.value = anchors
                            AssistRuntime.savedMapBitmap.value = baseBitmap
                        }
                    }
                    if (refreshState) {
                        cachedControls=if(phaseFallback) {
                            val actionImage=cropRegion(full,0.62f,0.50f,1f,0.98f)
                            try {runCatching {OcrEngine.recognizeWithBoxes(actionImage)}.getOrDefault(emptyList())}
                            finally {actionImage.recycle()}
                        } else emptyList()
                    }
                    val controlLines = cachedControls
                    if (refreshState && !mapOpen) {
                        if (phaseFallback && SystemClock.elapsedRealtime()-lastConfidentFastAt>1500) livePhase.update(machine.phase, stateLines, detectArea(emptyList()), controlLines.map { it.text })?.let { signal ->
                            withContext(Dispatchers.Main.immediate) { applySignal(signal) }
                        }
                    }
                    // Live cooldown observations use the independent action-ROI worker. The slow controls
                    // remain phase/role evidence only; cached OCR must not count as another fresh sample.
                    val controlsFinishedAt = SystemClock.elapsedRealtime()
                    if(refreshState && machine.phase==Phase.MEETING && captured.roleId=="mortician" &&
                        captured.roleId==AssistRuntime.currentRoleId.value && currentGameId!=null &&
                        AssistRuntime.realTimeRecordEnabled.value && AssistRuntime.primaryUiVisibility.value.accepts(captured.atMs)) {
                        com.gooseassist.roleintel.SkillResultReader.read("mortician",stateLines,null)
                            .filter {it.kind==com.gooseassist.roleintel.IntelKind.BODY_CHECK}
                            .forEach {recordSkillIntel(it,captured.atMs,captured.sequence,baseBitmap)}
                    }
                    if (refreshState && !modalBlocked && machine.phase == Phase.ROUND &&
                        captured.atMs >= roundAnchor && currentGameId != null &&
                        capturedScene.label == "GAME" && AssistRuntime.realTimeRecordEnabled.value && captured.roleId==AssistRuntime.currentRoleId.value) {
                        if(captured.roleId=="cuckoo" && !mapOpen && recallAllowed(captured.atMs)) {
                            currentGameId?.let { game ->
                                cuckooProgress.observe(game,captured.atMs,baseBitmap.width,stateBoxes)?.let {
                                    recordSkillIntel(it,captured.atMs,captured.sequence,baseBitmap)
                                }
                            }
                        }
                        com.gooseassist.roleintel.SkillResultReader.read(captured.roleId, stateLines, if (mapOpen) null else detectArea(emptyList()))
                            .forEach { recordSkillIntel(it, captured.atMs, captured.sequence, baseBitmap) }
                        val hasResult = stateLines.any { line -> listOf("查验结果", "验尸结果", "尸体身份", "幽灵数量", "扫描中", "探测中").any { it in line } }
                        if (hasResult) scheduleSkillVision(baseBitmap, captured.atMs, captured.sequence,captured.roleId)
                    }
                    // 名牌以实际数字为准；颜色只作为显示属性，不能反推编号
                    var playOcrWidth = 0
                    var playOcrHeight = 0
                    currentFramePlates = if (playOcrBitmap != null && !modalBlocked && !mapOpen && currentGameId != null && machine.phase == Phase.ROUND && captured.atMs>=roundAnchor && capturedScene.label=="GAME" && AssistRuntime.visionPolicy.value.acceptsIdentities(captured.atMs)) {
                        val ocrBitmap = playOcrBitmap
                        playOcrWidth = ocrBitmap.width
                        playOcrHeight = ocrBitmap.height
                        val paired = PlatePairer.pair(
                            playLines,
                            colorOf = { PlateColor.sample(ocrBitmap, it) },
                            isValidName = { EncounterVision.isLikelyNameText(it) },
                        )
                        val targeted = if(badgePipeline==null)recognizeNameplates(ocrBitmap,
                            PlatePairer.unmatchedNameLines(playLines,paired,EncounterVision::isLikelyNameText).take(2)) else emptyList()
                        val knownNumbers = (targeted + paired).mapTo(mutableSetOf()) { it.number.removeSuffix("号") }
                        val colorOnly = playLines.mapNotNull { line ->
                            val number = EncounterVision.numbers(listOf(line)).firstOrNull()?.removeSuffix("号")
                                ?: return@mapNotNull null
                            if (number in knownNumbers) return@mapNotNull null
                            val color = PlateColor.sampleRegion(
                                ocrBitmap,
                                (line.left - (line.right - line.left)).coerceAtLeast(0),
                                (line.top - (line.bottom - line.top)).coerceAtLeast(0),
                                line.right,
                                line.bottom,
                            ) ?: return@mapNotNull null
                            PlayerPlate(
                                number, "", color,
                                PlateBox(line.left, line.top, line.right, line.bottom),
                            )
                        }
                        PlatePairer.consistentNumbers(paired + colorOnly + targeted).map { plate ->
                            val nameBox=plate.nameBox
                            val red=if(nameBox!=null) {
                                val left=nameBox.left.coerceIn(0,ocrBitmap.width-1);val top=nameBox.top.coerceIn(0,ocrBitmap.height-1)
                                val width=(nameBox.right-left).coerceIn(1,ocrBitmap.width-left)
                                val height=(nameBox.bottom-top).coerceIn(1,ocrBitmap.height-top)
                                val pixels=IntArray(width*height);ocrBitmap.getPixels(pixels,0,width,left,top,width,height)
                                com.gooseassist.perception.NameInk.isRed(pixels)
                            } else false
                            plate.copy(redName=red)
                        }
                    } else {
                        emptyList()
                    }
                    if(currentFramePlates.isNotEmpty())withContext(Dispatchers.Main.immediate) {
                        if(machine.phase==Phase.ROUND && captured.atMs>=roundAnchor) currentGameId?.let {id->
                            val reader=roster(id)
                            reader.hint(AssistRuntime.selfNumber.value?.toIntOrNull(),AssistRuntime.selfName.value)
                            if(timerRunning && selfDeadAt==Long.MIN_VALUE && AssistRuntime.realTimeRecordEnabled.value)
                                currentFramePlates.forEach {reader.plate(it.number.toIntOrNull(),it.name,
                                    AssistRuntime.selfNumber.value?.toIntOrNull(),machine.meetingCount+1,captured.atMs-roundAnchor)}
                        }
                    }
                    currentTrackCandidates = if (playOcrWidth > 0 && playOcrHeight > 0) {
                        currentFramePlates.mapNotNull { plate ->
                            val box = plate.box ?: return@mapNotNull null
                            val cx = (box.left + box.right) / 2f / playOcrWidth
                            val cy = (box.top + box.bottom) / 2f / playOcrHeight
                            TrackCandidate(
                                player = EncounterPlayer(
                                    number = plate.number.takeIf { it.isNotBlank() },
                                    color = plate.color,
                                    name = plate.name.takeIf { it.isNotBlank() },
                                ),
                                x = 0.26f + cx * 0.64f,
                                y = 0.30f + cy * 0.52f,
                                confidence = if (plate.name.isNotBlank()) 0.9f else 0.7f,
                            )
                        }
                    } else {
                        emptyList()
                    }
                    val selfName=AssistRuntime.selfName.value
                    var ownBindingStatus=if(AssistRuntime.selfNumber.value!=null && selfVerified)"already_bound" else if(selfName==null)"waiting_profile" else "waiting_game_context"
                    var ownBindingNumbers=emptyList<Int>()
                    val bindingGameFrame = capturedScene.label=="GAME" && capturedScene.confidence>=.9f ||
                        com.gooseassist.perception.GameplayHudEvidence.matches(stateBoxes, baseBitmap.width, baseBitmap.height,
                            ServiceLocator.rolesRepository.byId(AssistRuntime.currentRoleId.value)?.name)
                    // Weak scene classification may trigger a search only. The nickname and
                    // two agreeing nearby badge frames are still required below.
                    val weakGameFrame=capturedScene.label=="GAME" &&
                        (refreshState && captured.layout.rimFound && capturedScene.confidence>=.8f ||
                            !selfVerified && capturedScene.confidence>=.55f && playOcrWidth>0)
                    // Name+seat is the authoritative binding. A provisional camera guess may be
                    // corrected once the player's own nickname plate becomes readable.
                    if(selfName!=null && SelfBindingRules.namePlateBindingAllowed(selfName,selfVerified) && machine.phase==Phase.ROUND && captured.atMs>=roundAnchor &&
                        (bindingGameFrame || weakGameFrame) &&
                        !modalBlocked && !mapOpen && (playOcrWidth>0 || refreshState) && AssistRuntime.visionPolicy.value.acceptsIdentities(captured.atMs)) {
                        val ownLine=playLines.takeIf {playOcrWidth>0}.orEmpty().filter {com.gooseassist.perception.OwnNameEvidence.matches(selfName,it.text)}.singleOrNull()
                        val stateOwnLine=if(refreshState)stateBoxes.filter {com.gooseassist.perception.OwnNameEvidence.matches(selfName,it.text)}.singleOrNull() else null
                        if(ownLine!=null || stateOwnLine!=null) {
                            ownBindingStatus="reading_badge"
                            val bindingLease = identityLease()
                            val normalizedLeft=if(ownLine!=null).26f+ownLine.left.toFloat()/playOcrWidth*.64f else stateOwnLine!!.left.toFloat()/baseBitmap.width
                            val normalizedY=if(ownLine!=null).30f+(ownLine.top+ownLine.bottom)/2f/playOcrHeight*.52f else (stateOwnLine!!.top+stateOwnLine.bottom)/2f/baseBitmap.height
                            val bindingImage=Bitmap.createScaledBitmap(full,800,500,true)
                            try {
                                val detector=selfBindingDetector ?: com.gooseassist.perception.FastBadgeDetector(this@ReviewEngineService).also {selfBindingDetector=it}
                                val modelBadges=detector.detect(bindingImage,checkDoubleDigits=true)
                                ownBindingNumbers=modelBadges.map {it.number}
                                val direct=com.gooseassist.perception.OwnBadgeBinding.match(modelBadges,normalizedLeft,normalizedY)
                                val nearby=seatEvidence.adjacent(captured.atMs,bindingLease.roundAnchor,normalizedLeft,normalizedY)
                                val merged=if(ownLine!=null && bindingGameFrame)
                                    seatEvidence.merged(captured.atMs,bindingLease.roundAnchor,selfName,ownLine.text,normalizedLeft,normalizedY)
                                    else null
                                val ownBadge=when {
                                    !bindingGameFrame && !captured.layout.rimFound &&
                                        (ownLine==null || nearby==null || direct?.number!=nearby.number) -> null
                                    merged!=null && (direct==null || direct.number==merged.number) &&
                                        (nearby==null || nearby.number==merged.number) -> merged
                                    direct!=null && nearby!=null && direct.number!=nearby.number -> null
                                    direct!=null && bindingGameFrame && !direct.encounterOnly -> direct
                                    direct!=null && direct.number==nearby?.number -> direct
                                    direct!=null && direct.encounterOnly && bindingGameFrame && ownLine!=null &&
                                        !followedView.blocked(captured.atMs) && seatEvidence.repeatedOwn(
                                            captured.atMs,bindingLease.roundAnchor,selfName,direct) -> direct
                                    modelBadges.any {kotlin.math.abs(it.y-normalizedY)<.025f && it.x in (normalizedLeft-.10f)..(normalizedLeft+.035f)} -> null
                                    else -> nearby
                                }
                                ownBindingStatus=if(ownBadge==null)"badge_absent_or_ambiguous" else "source_recheck"
                                if (ownBadge != null) withContext(Dispatchers.Main.immediate) {
                                    if (bindingLease.accepts(identityLease(), machine.phase, captured.atMs) &&
                                        !selfVerified && !followedView.blocked(captured.atMs) &&
                                        !AssistRuntime.mapOpen.value && AssistRuntime.primaryUiVisibility.value.accepts(captured.atMs) &&
                                        AssistRuntime.visionPolicy.value.acceptsIdentities(captured.atMs) && AssistRuntime.selfName.value == selfName) {
                                        val previous=AssistRuntime.selfNumber.value?.toIntOrNull()
                                        if(SelfBindingRules.correctedSeat(previous,ownBadge.number)!=null) {
                                            badgeTracks.reset();playerTrackTracker.reset();roundRecorder.reset()
                                            AssistRuntime.playerTracks.value=emptyList()
                                            logEvent(EventType.MANUAL_NOTE,"本人编号更正：$previous→${ownBadge.number}（昵称牌匹配）")
                                        }
                                        AssistRuntime.selfNumber.value = ownBadge.number.toString()
                                        selfVerified=true
                                        currentGameId?.let {confirmSeat(it,ownBadge.number)}
                                        ownBindingStatus="automatic_bound"
                                    }
                                }
                            }finally {if(bindingImage!==full)bindingImage.recycle()}
                        } else ownBindingStatus="own_nickname_not_matched"
                    }
                    if(badgePipeline==null) {
                        plateTracker.update(currentFramePlates)
                        AssistRuntime.playerPlates.value = plateTracker.confirmed()
                    }

                    AssistRuntime.ocrLines.value = stateLines + lastMapLines
                    AssistRuntime.ocrNames.value = names
                    AssistRuntime.ocrNumbers.value = numbers
                    android.util.Log.d(
                        "GooseOCR",
                        "状态=${stateLines.size} 玩家区=${playLines.size} 名字=$names 编号=$numbers " +
                            "地图=$lastMapLines 名牌=$currentFramePlates",
                    )

                    // 地图打开时只沿用 mini-map 区域，不把大地图房间标签当成当前房间
                    val area = if (modalBlocked || mapOpen) null else detectArea(emptyList())
                    if (!modalBlocked && !mapOpen) {
                        lastObservation = Observation(
                            area = area ?: "未知区域",
                            names = names.toSet(),
                            numbers = numbers.toSet(),
                        )
                    }
                    if (badgePipeline==null && !modalBlocked && !mapOpen && currentTrackCandidates.isNotEmpty() &&
                        (selfDeadAt==Long.MIN_VALUE || captured.atMs<selfDeadAt)) {
                        AssistRuntime.playerTracks.value = playerTrackTracker.update(
                            currentTrackCandidates.map { candidate ->
                                PlayerObservation(
                                    number = candidate.player.number,
                                    color = candidate.player.color,
                                    name = candidate.player.name,
                                    x = candidate.x,
                                    y = candidate.y,
                                    area = area,
                                    atMs = SystemClock.elapsedRealtime(),
                                    confidence = candidate.confidence,
                                )
                            },
                            SystemClock.elapsedRealtime(),
                        )
                    }

                    // 地图打开时暂停普通遭遇日志，只更新轨迹
                    if (!modalBlocked && !mapOpen && AssistRuntime.realTimeRecordEnabled.value && currentGameId != null &&
                        machine.phase == Phase.ROUND && captured.atMs>=roundAnchor && capturedScene.label=="GAME" && AssistRuntime.visionPolicy.value.acceptsIdentities(captured.atMs) &&
                        (selfDeadAt==Long.MIN_VALUE || captured.atMs<selfDeadAt)
                    ) {
                        val players = currentFramePlates.filter { !it.redName }.map {
                            EncounterPlayer(it.number, it.color, it.name.takeIf { name -> name.isNotBlank() })
                        }.toSet()
                        val capturedWall=System.currentTimeMillis()-(SystemClock.elapsedRealtime()-captured.atMs)
                        roomVisits.update(area)?.let { room -> logEvent(EventType.OBSERVE, RoundRoutes.PREFIX + room,
                            (captured.atMs-roundAnchor).coerceAtLeast(0),capturedWall) }
                        // A single inline number + nickname with a matching ring can
                        // recover a missed seat. Never use this to assign self or a path.
                        val bound = AssistRuntime.selfNumber.value?.toIntOrNull()
                        if (badgePipeline!=null && bound!=null && captured.layout.rimFound && playOcrBitmap!=null) {
                            val seats = currentFramePlates.mapNotNull {
                                com.gooseassist.perception.EncounterScreen.inlineSeat(playOcrBitmap,it,bound)
                            }.distinct()
                            if (seats.isNotEmpty()) withContext(Dispatchers.Main.immediate) {
                                if (machine.phase==Phase.ROUND && currentGameId!=null && captured.atMs>=roundAnchor && !followedView.blocked(captured.atMs) &&
                                    AssistRuntime.selfNumber.value==bound.toString() && selfDeadAt==Long.MIN_VALUE &&
                                    AssistRuntime.realTimeRecordEnabled.value && AssistRuntime.visionPolicy.value.acceptsIdentities(captured.atMs)) {
                                    val round=machine.meetingCount+1
                                    val offset=captured.atMs-roundAnchor
                                    for (seat in seats) {
                                        val player=EncounterPlayer(seat.toString(),com.gooseassist.perception.FixedBadgePalette.name(seat))
                                        val spatial=SpatialEvidence(null,null,perceptionMode=AssistRuntime.visionPolicy.value.mode.name)
                                        val near=routeLocations.near(captured.atMs,round,1200)?.let {GameMaps.displayArea(it.mapId,it.x,it.y)}
                                        roundRecorder.observe(capturedWall,area ?: near ?: "位置未确认",setOf(player),verifiedArea=true).forEach { note ->
                                            logEvent(EventType.OBSERVE,SpatialEvidence.attach(note,spatial),offset,capturedWall)
                                        }
                                        reviewJournal?.observe(SeatSighting(round,offset,seat,spatial))
                                    }
                                }
                            }
                        }
                        if(badgePipeline==null)roundRecorder.observe(capturedWall, area,
                            players.filter { it.number?.removeSuffix("号") != AssistRuntime.selfNumber.value }.toSet()).forEach { note ->
                            logEvent(EventType.OBSERVE, note = note,offsetOverride=(captured.atMs-roundAnchor).coerceAtLeast(0),wallClockOverride=capturedWall)
                        }
                    }


                    if(playOcrBitmap!==playBitmap)playOcrBitmap?.recycle()
                    playBitmap?.recycle()
                    AssistRuntime.recognitionLatencyMs.value = SystemClock.elapsedRealtime() - cycleStart
                }
                withContext(Dispatchers.Main.immediate) { refreshDerivedRecords() }
            }
        }
    }

    /** 快速链路：约 400ms 做颜色团块/绿圈/轨迹更新，不运行 OCR。 */
    private fun startFastTrackingLoop() {
        scope.launch {
            while (projection != null) {
                delay(400L)
                if(badgePipeline!=null || selfDeadAt!=Long.MIN_VALUE)continue
                val full = latestFullBitmap ?: continue
                if (AssistRuntime.mapOpen.value) {
                    refreshDerivedRecords()
                    continue
                }
                val frame = runCatching { FastPlayerDetector.detect(full) }.getOrNull() ?: continue
                val now = SystemClock.elapsedRealtime()
                val area = lastObservation?.area
                val ring = frame.rings.maxByOrNull { it.size }
                val knownColors = currentTrackCandidates.mapNotNull { it.player.color }.toSet()
                val playerBlobs = frame.blobs.filter { blob ->
                    blob.color != "绿" && (
                        blob.color in knownColors ||
                            ring != null && hypot((ring.x - blob.x).toDouble(), (ring.y - blob.y).toDouble()) < 0.14f
                        )
                }
                val selfBlob = ring?.let { marker ->
                    playerBlobs.minByOrNull { hypot((marker.x - it.x).toDouble(), (marker.y - it.y).toDouble()).toFloat() }
                }
                val observations = playerBlobs.map { blob ->
                    val match = currentTrackCandidates
                        .filter { it.player.color == blob.color }
                        .minByOrNull { hypot((it.x - blob.x).toDouble(), (it.y - blob.y).toDouble()).toFloat() }
                    val isSelf = selfBlob === blob &&
                        ring?.let { hypot((it.x - blob.x).toDouble(), (it.y - blob.y).toDouble()) < 0.14f } == true
                    PlayerObservation(
                        number = match?.player?.number,
                        color = blob.color,
                        name = match?.player?.name,
                        x = blob.x,
                        y = blob.y,
                        area = area,
                        atMs = now,
                        confidence = if (match != null) 0.85f else 0.55f,
                        isSelf = isSelf,
                    )
                }
                val tracks = playerTrackTracker.update(observations, now)
                AssistRuntime.playerTracks.value = tracks
                if (AssistRuntime.mapOpen.value) refreshDerivedRecords()
            }
        }
    }

    private fun endMeetingAudio() {
        meetingAudio?.stop()
        meetingAudio=null
        if(AssistRuntime.transcriptEnabled.value)AssistRuntime.transcriptStatus.value="已开启 · 等待会议"
    }

    private fun beginMeetingAudio() {
        if(machine.phase!=Phase.MEETING || !AssistRuntime.transcriptEnabled.value || meetingAudio!=null)return
        val id=currentGameId ?: return
        val screen=projection ?: return
        val round=machine.meetingCount
        val opening=AssistRuntime.events.value.lastOrNull {it.type==EventType.MEETING_START && it.roundIndex==round} ?: return
        val wallBase=System.currentTimeMillis()-SystemClock.elapsedRealtime()
        val repository=repo
        AssistRuntime.transcriptStatus.value="正在接收会议声音"
        lateinit var session:MeetingTranscription
        session=MeetingTranscription(applicationContext,screen,useMicrophone,
            {if(meetingAudio===session)AssistRuntime.transcriptStatus.value=it}) {phrase,text->
            val wall=wallBase+phrase.start
            val offset=opening.offsetMs+(wall-opening.wallClock).coerceAtLeast(0)
            val seat=com.gooseassist.meeting.SpeechCheck.seat(phrase.seat,text)
            val who=seat?.let {n->"${n}号"+(session.timeline.name(n)?.let {"·$it"} ?: "")}
            val note=(who ?: "待核对")+"："+text
            val source="meeting-asr-"+java.util.UUID.randomUUID()
            repository.addEvent(id,EventType.TRANSCRIPT.name,round,offset,wall,note,source)
            withContext(Dispatchers.Main.immediate) {
                if(currentGameId==id && projection!=null) {
                    val saved=AssistRuntime.logEvent(EventType.TRANSCRIPT,round,offset,wall,note,source)
                    ServiceLocator.eventBus.publish(GooseAdapter.toGameEvent(saved,id))
                }
            }
        }
        meetingAudio=session
        session.start()
    }

    private fun stopTranscription() {
        endMeetingAudio()
        AssistRuntime.transcriptEnabled.value = false
        AssistRuntime.transcriptStatus.value = "语音转写已停止"
        if (projection != null) runCatching { ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION) }
    }

    /** 结算画面身份牌 → 自动配对玩家与角色（训练样本来源） */
    /** 从 OCR 文本提取玩家编号：优先「N号」，其次头顶独立数字 */
    private fun extractPlayerNumbers(lines: List<String>): List<String> {
        val explicit = lines.flatMap { line ->
            PLAYER_NUMBER_REGEX.findAll(line).map { m -> "${m.groupValues[1]}号" }.toList()
        }
        val standalone = lines.flatMap { line ->
            if (NUMBER_NOISE.any { it in line }) return@flatMap emptyList()
            STANDALONE_NUMBER_REGEX.findAll(line).map { m -> "${m.groupValues[1]}号" }.toList()
        }
        return (explicit + standalone).distinct()
    }

    private fun ensureDetector() {
        val store = ServiceLocator.templateStore
        if (detector == null || detectorStoreVersion != store.version.value) {
            detector = GameDetector(store.detectTemplates())
            detectorStoreVersion = store.version.value
        }
    }

    private fun detectArea(lines: List<String>): String? {
        val allLines = lastMapLines
        return OBSERVE_AREAS
            .sortedByDescending { it.length }
            .firstOrNull { candidate -> allLines.any { candidate == it.trim().replace(" ", "") } }

    }

    private fun cropRegion(bitmap: Bitmap, left: Float, top: Float, right: Float, bottom: Float): Bitmap {
        val x = (bitmap.width * left.coerceIn(0f, 1f)).toInt().coerceIn(0, bitmap.width - 1)
        val y = (bitmap.height * top.coerceIn(0f, 1f)).toInt().coerceIn(0, bitmap.height - 1)
        val r = (bitmap.width * right.coerceIn(0f, 1f)).toInt().coerceIn(x + 1, bitmap.width)
        val b = (bitmap.height * bottom.coerceIn(0f, 1f)).toInt().coerceIn(y + 1, bitmap.height)
        return Bitmap.createBitmap(bitmap, x, y, r - x, b - y)
    }

    private fun scaleForOcr(bitmap: Bitmap, maxWidth: Int): Bitmap {
        if (bitmap.width <= maxWidth) return bitmap
        val height = (bitmap.height * maxWidth.toFloat() / bitmap.width).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, maxWidth, height, true)
    }

    private suspend fun recognizeNameplates(bitmap: Bitmap, lines: List<OcrLine>): List<PlayerPlate> {
        val plates = mutableListOf<PlayerPlate>()
        for (line in lines) {
            val rawName = EncounterVision.names(listOf(line)).firstOrNull() ?: continue
            val name = rawName
            val directNumber = EncounterVision.numbers(listOf(line)).firstOrNull()
                ?.removeSuffix("号")?.toIntOrNull()
            val leadingNumber = directNumber
            val safeLeft = line.left.coerceIn(0, bitmap.width - 1)
            val safeTop = line.top.coerceIn(0, bitmap.height - 1)
            val safeRight = line.right.coerceIn(safeLeft + 1, bitmap.width)
            val safeBottom = line.bottom.coerceIn(safeTop + 1, bitmap.height)
            val h = (safeBottom - safeTop).coerceAtLeast(1)
            val left = if (leadingNumber != null) {
                safeLeft
            } else {
                (safeLeft - h * 2.2f).toInt().coerceIn(0, bitmap.width - 1)
            }
            val right = if (leadingNumber != null) {
                (safeLeft + h * 1.4f).toInt().coerceIn(left + 1, bitmap.width)
            } else {
                (safeLeft + h * 0.4f).toInt().coerceIn(left + 1, bitmap.width)
            }
            val top = (safeTop - h * 0.8f).toInt().coerceIn(0, bitmap.height - 1)
            val bottom = (safeBottom + h * 0.8f).toInt().coerceIn(top + 1, bitmap.height)
            val numberColor = PlateColor.sampleRegion(
                bitmap,
                left + (right - left) / 4,
                top + (bottom - top) / 4,
                right - (right - left) / 4,
                bottom - (bottom - top) / 4,
            )
            val avatarColor = if (safeBottom < bitmap.height) {
                PlateColor.sampleRegion(
                    bitmap,
                    (safeLeft - h).coerceAtLeast(0),
                    safeBottom,
                    (safeRight + h * 2).toInt().coerceIn(safeLeft + 1, bitmap.width),
                    (safeBottom + h * 6).toInt().coerceIn(safeBottom + 1, bitmap.height),
                )
            } else {
                null
            }
            val color = numberColor ?: avatarColor
            val cropped = runCatching { Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top) }.getOrNull()
            val numberText = cropped?.let {
                val scaled = Bitmap.createScaledBitmap(it, it.width * 4, it.height * 4, true)
                try {runCatching { OcrEngine.recognize(scaled) }.getOrDefault(emptyList())}
                finally {scaled.recycle();if(it!==bitmap)it.recycle()}
            }.orEmpty()
            val number = com.gooseassist.perception.BadgeNumberEvidence.resolve(numberText,directNumber)
            android.util.Log.d(
                "GooseOCR",
                "名牌候选 name=$name direct=$directNumber lead=$leadingNumber color=$color ocr=$numberText box=$left,$top,$right,$bottom",
            )
            if (number != null) {
                if (color != null) numberColorHints[number] = color
                plates += PlayerPlate(
                    number.toString(), name, color,
                    PlateBox(safeLeft, safeTop, safeRight, safeBottom),
                    nameBox=PlateBox(safeLeft,safeTop,safeRight,safeBottom),
                )
            }
        }
        return plates.distinctBy { it.number }
    }

    private fun recordSkillIntel(intel: com.gooseassist.roleintel.RoleIntel, at: Long, sequence: Long, bitmap: Bitmap) {
        writeSkillIntel(intel,at) {
            val timer=AssistRuntime.timer.value
            if(timer.phase==Phase.MEETING && intel.roleId=="mortician" && intel.kind==com.gooseassist.roleintel.IntelKind.BODY_CHECK)
                ServiceLocator.evidenceStore.captureMeeting(bitmap,at,sequence,timer.meetingCount,timer.frozenElapsedMs)
            else ServiceLocator.evidenceStore.capture(bitmap,at,sequence)
        }
    }

    private fun recordSkillIntel(intel: com.gooseassist.roleintel.RoleIntel, at: Long, sequence: Long, bytes: ByteArray?) {
        writeSkillIntel(intel,at) { ServiceLocator.evidenceStore.capture(bytes,at,sequence) }
    }

    private fun writeSkillIntel(intel: com.gooseassist.roleintel.RoleIntel, at: Long, capture: () -> EvidenceImage?) {
        val game = currentGameId ?: return
        val meetingResult=machine.phase==Phase.MEETING && intel.roleId=="mortician" && intel.kind==com.gooseassist.roleintel.IntelKind.BODY_CHECK
        if (machine.phase != Phase.ROUND && !meetingResult || at < roundAnchor) return
        if(intel.origin == com.gooseassist.roleintel.IntelOrigin.SCREEN)intel.visionMode?.let { AssistRuntime.setVisionMode(it,at) }
        val round = if(meetingResult)machine.meetingCount else machine.meetingCount + 1
        if (!skillIntelDedupe.accept(game, round, at, intel)) return
        if (intel.origin==com.gooseassist.roleintel.IntelOrigin.SCREEN &&
            intel.kind in setOf(com.gooseassist.roleintel.IntelKind.MODE,com.gooseassist.roleintel.IntelKind.BODY_CHECK,
                com.gooseassist.roleintel.IntelKind.TRACK,com.gooseassist.roleintel.IntelKind.PROGRESS,
                com.gooseassist.roleintel.IntelKind.ACTION,com.gooseassist.roleintel.IntelKind.SCAN,
                com.gooseassist.roleintel.IntelKind.CHECK,com.gooseassist.roleintel.IntelKind.PASSIVE)) {
            scope.launch(Dispatchers.Main.immediate) {
                if(currentGameId==game && recallAllowed(at))recall.trigger(RecallKind.SKILL,at)
            }
        }
        if(intel.origin==com.gooseassist.roleintel.IntelOrigin.SCREEN && intel.roleId=="tracker" &&
            AssistRuntime.currentRoleId.value=="tracker" && intel.kind==com.gooseassist.roleintel.IntelKind.ACTION &&
            intel.effect?.key=="mark" &&
            intel.target!=null && AssistRuntime.primaryUiVisibility.value.accepts(at)) {
            roleVisualJournal.mark(identityLease(),intel.target,at)
            combatPipeline?.markTarget(intel.target,at,roundAnchor)
        }
        val image = capture()
        val offset=if(meetingResult)AssistRuntime.timer.value.frozenElapsedMs else (at-roundAnchor).coerceAtLeast(0)
        var enriched=intel
        if(intel.roleId=="mortician" && intel.effect?.key=="autopsy") {
            val pose=routeLocations.near(at,round,150)
            enriched=intel.copy(area=pose?.let {GameMaps.displayArea(it.mapId,it.x,it.y)})
        }
        enriched=AutopsyTargetLink.enrich(enriched,round,offset,AssistRuntime.events.value)
        val recorded = enriched.copy(image = image)
        val note = if (image == null) recorded.note() else SpatialEvidence.attach(recorded.note(), SpatialEvidence(null, null, image = image))
        logEvent(EventType.MANUAL_NOTE, note, offset,
            System.currentTimeMillis() - (SystemClock.elapsedRealtime() - at),roundOverride=round)
    }

    /** Optional slow path, isolated from route/badge capture; uses only the user's existing vision opt-in. */
    private fun scheduleSkillVision(bitmap: Bitmap, at: Long, sequence: Long, sourceRoleId: String?) {
        val config = LlmSettings.config.value
        val role = AssistRuntime.currentRoleId.value ?: return
        if(sourceRoleId!=role)return
        if (!config.enabled || !config.vlmEnabled || vlmInFlight || at - lastVlmMs < 8_000L) return
        val copy = bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return
        val game = currentGameId
        val anchor = roundAnchor
        vlmInFlight = true; lastVlmMs = at
        scope.launch {
            AssistRuntime.vlmActive.value = true
            try {
                val scene = kotlinx.coroutines.withTimeoutOrNull(18_000L) { VlmAnalyzer.analyze(config, copy) } ?: return@launch
                if (currentGameId != game || roundAnchor != anchor || machine.phase != Phase.ROUND || AssistRuntime.currentRoleId.value != role) return@launch
                com.gooseassist.roleintel.RoleSceneBridge.read(role, scene).forEach { recordSkillIntel(it, at, sequence, copy) }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { android.util.Log.w("RoleIntel", "技能视觉候选识别失败：${e.javaClass.simpleName}") }
            finally { copy.recycle(); vlmInFlight = false; AssistRuntime.vlmActive.value = false }
        }
    }

    // ---- 状态机应用 ----

    private fun clearMeetingSpeechState() {
        endMeetingAudio()
        resetSpeaker()
        AssistRuntime.meetingSummary.value = ""
        AssistRuntime.currentSpeaker.value = null
        AssistRuntime.meetingTurns.value = emptyList()
        AssistRuntime.chatSpeaker.value = null
    }

    /** Runs on the main result consumer, not inside the capture callback. */
    private fun syncVisionPolicy() {
        syncRecordingLife()
        val policy=AssistRuntime.visionPolicy.value
        if(appliedVisionEpoch==policy.epoch)return
        if(appliedVisionEpoch>=0) {
            recall.interrupt(policy.since)
            badgeTracks.reset();playerTrackTracker.reset();spatialRecorder.discardFrames()
            AssistRuntime.playerTracks.value=emptyList()
            AssistRuntime.continuousRoute.interrupt()
            roundRecorder.reset()
        }
        appliedVisionEpoch=policy.epoch
    }

    /** Only the Main consumer mutates the source-time gate and its in-memory route cutoff. */
    private fun syncRecordingLife() {
        val rows=AssistRuntime.events.value
        val seat=AssistRuntime.selfNumber.value
        if(rows===appliedLifeEvents && seat==appliedLifeSeat)return
        appliedLifeEvents=rows;appliedLifeSeat=seat
        val now=SystemClock.elapsedRealtime()
        recordingLifeGate.observeStatus(SelfLifeResolver.resolveRoundEvents(rows,seat?.toIntOrNull()),now,System.currentTimeMillis())
        applyRecordingBoundary()
    }

    private fun applyRecordingBoundary() {
        val next=recordingLifeGate.cutoffElapsed
        val previous=selfDeadAt.takeUnless {it==Long.MIN_VALUE}
        if(next==previous)return
        selfDeadAt=next ?: Long.MIN_VALUE
        seatEvidence.clear()
        recall.interrupt(next ?: SystemClock.elapsedRealtime())
        // A retracted earlier public result may expose a later independent death.
        // Reopen first so stopAt's conservative minimum can move to that true source.
        if(previous!=null)AssistRuntime.continuousRoute.resumeRecording()
        if(next!=null)AssistRuntime.continuousRoute.stopAt(next)
        badgeTracks.reset();playerTrackTracker.reset();roundRecorder.reset()
        AssistRuntime.playerTracks.value=emptyList()
    }

    /**
     * The bell just ended the action round: hand the buffered frames to the batch solve.
     * Nothing is localized here; the pipeline owns its own background thread and writes a
     * continuous route plus a metrics summary after the meeting has already started.
     * A failure or a disabled recording toggle only changes the status string.
     */
    private fun startBatchSolve(round: Int,endExclusive: Long) {
        val pipeline = fastPipeline ?: return
        // Always drain first: leaving a round's frames in the buffer would splice them into the
        // next round whose anchor differs, and their offsets would collapse to zero.
        val frames = runCatching { pipeline.drainBufferedFrames(roundAnchor,endExclusive) }.getOrDefault(emptyList())
            .filterNot { followedView.blocked(it.at) }
        if (!AssistRuntime.realTimeRecordEnabled.value) return
        if (frames.size < MIN_BATCH_FRAMES) {
            AssistRuntime.batchRouteStatus.value = "批量解算跳过 · 第${round}轮仅缓存${frames.size}帧"
            return
        }
        val engine = batchRoutePipeline ?: com.gooseassist.perception.BatchRoutePipeline(this).also { batchRoutePipeline = it }
        val outputDir = routeFileWriter?.file?.parentFile ?: UserDataFiles(filesDir).routes.apply { mkdirs() }
        val startedAt = roundAnchor
        // Captured at submit time: the solve finishes tens of seconds later, and by then the
        // repository may already point at another game.
        val gameId = currentGameId
        AssistRuntime.batchRouteStatus.value = "批量解算中 · 第${round}轮 ${frames.size}帧"
        val submitted = engine.submit(round, startedAt, gameId, frames, outputDir) { outcome ->
            if(!scope.coroutineContext[Job]!!.isActive)return@submit
            if (outcome == null) {
                AssistRuntime.batchRouteStatus.value = "批量解算失败 · 第${round}轮"
                return@submit
            }
            AssistRuntime.batchRouteView.value = AssistRuntime.BatchRouteView(round, startedAt, gameId, outcome.track, outcome.metrics.summary())
            AssistRuntime.batchRouteStatus.value = outcome.metrics.summary()
            android.util.Log.i("GooseBatch", outcome.metrics.toJson().put("status", outcome.track.status).toString())
        }
        if (!submitted) {
            val state=engine.queueState()
            AssistRuntime.batchRouteStatus.value = "第${round}轮批量路线未生成 · 后台队列已满或已关闭"
            android.util.Log.e("GooseBatch", "Round admission failed: game=$gameId round=$round frames=${frames.size} queue=$state")
            // Preserve the failure and source interval even in release builds, after status changes.
            // This is not a solved route; normal route points remain in their original archive.
            val admission=org.json.JSONObject().put("gameId",gameId).put("round",round)
                .put("anchor",startedAt).put("fromAt",frames.firstOrNull()?.at).put("toAt",frames.lastOrNull()?.at)
                .put("frames",frames.size).put("status",if(state.closed)"queue_closed" else "queue_capacity")
                .put("queuedJobs",state.jobs).put("queuedBytes",state.bytes).put("rejected",state.rejected).toString()
            scope.launch(Dispatchers.IO) {
                runCatching {java.io.File(outputDir,"batch_${gameId ?: "nogame"}_r${round}.admission.json").writeText(admission)}
                    .onFailure {android.util.Log.e("GooseBatch","Admission diagnostic write failed",it)}
            }
        } else {
            val queued=engine.queueState().jobs
            if(queued>1)AssistRuntime.batchRouteStatus.value="第${round}轮路线已排队 · 待处理${queued}轮"
        }
    }

    private fun applySignal(signal: Signal, capturedAt: Long = SystemClock.elapsedRealtime()) {
        if(capturedAt<lastSignalAt)return
        if(signal==Signal.GAME_START && sessionId!=null && (machine.phase==Phase.ENDED || machine.phase==Phase.IDLE)) {
            requestClose(0L)
            return
        }
        val leavingAction=machine.phase==Phase.ROUND && currentGameId!=null
        var actionAtBellMs: Long? = null
        val previousRound = if (machine.phase == Phase.MEETING) machine.meetingCount else machine.meetingCount + 1
        val accepted = machine.onSignal(signal)
        if (!accepted) return
        // Publish the stopped clock before settlement OCR, file I/O and recorder teardown.
        if (signal == Signal.RESET) {
            if(leavingAction) {
                recall.finish(capturedAt,meeting=false)
                fastPipeline?.endRound(capturedAt)
                startBatchSolve(previousRound,capturedAt)
            }
            timerRunning = false
            frozenMs = 0L
            roundAnchor = capturedAt
            publishTimer()
        }
        lastSignalAt=capturedAt
        if (signal == Signal.GAME_END || signal == Signal.RESET) {
            lastTrainingEvidenceAt = Long.MIN_VALUE
            trainingMarkedGameId = null
        }
        mainCityExit.reset()
        if(signal==Signal.GAME_START) {
            winnerReader=null
            rosterReader=null
            justEndedId=null
        } else if(signal==Signal.RESET || signal==Signal.GAME_END) {
            currentGameId?.let { id ->
                justEndedId=id
                justEndedAt=capturedAt
                if(AssistRuntime.realTimeRecordEnabled.value && LocalRoster.read(this,id).isNullOrEmpty()) {
                    val candidates=rosterReader?.meetingCandidates().orEmpty()
                    if(candidates.isNotEmpty())LocalRoster.save(this,id,candidates)
                }
            }
        }
        fastSceneGate.advanceTo(capturedAt)
        if(signal==Signal.MEETING_START || signal==Signal.GAME_END)followedView.endRound(capturedAt)

        val now = capturedAt
        runCatching {
            when (signal) {
                Signal.MEETING_START -> currentGameId?.let { game ->
                    meetingRecorder.noteMeetingStart(game, machine.meetingCount)
                }
                Signal.MEETING_END, Signal.GAME_START, Signal.GAME_END, Signal.RESET -> {
                    val record=meetingRecorder.snapshot()
                    val game=currentGameId
                    if(signal!=Signal.GAME_START && game!=null && record?.scope?.gameId==game &&
                        AssistRuntime.realTimeRecordEnabled.value) {
                        val reader=roster(game)
                        record.observedSeatNames.forEach { (seat,name)->reader.hint(seat,name) }
                    }
                    meetingRecorder.finish(now)
                }
            }
        }.onFailure { failure ->
            android.util.Log.w("GooseMeeting", "会议边界收尾失败（流程继续）", failure)
        }
        when (signal) {
            Signal.GAME_START -> {
                meetingMarks.reset(); publicVoteTracker.reset(); AssistRuntime.meetingMarks.value = emptyMap(); latestMarkedBadges = null; markedBadgeLease = null
                selfDeadAt = Long.MIN_VALUE; selfVerified = false
                followedView.reset();seatEvidence.clear()
                recordingLifeGate.reset();appliedLifeEvents=null;appliedLifeSeat=null
                pendingSelfName = null; pendingSelfNameCount = 0
                identityGameEpoch = now
                fastPipeline?.resetGame(now,now)
                routeRecordingWindow.beginGame(now);routeRecordingWindow.beginRound(1,now)
                persistedIdentityEpoch = Long.MIN_VALUE
                val assigned = ownRoleSession.begin(now)
                AssistRuntime.currentRoleId.value = assigned?.roleId
                AssistRuntime.detectedRole.value = assigned
                ServiceLocator.worldState.setRole(null)
                AssistRuntime.setVisionMode(com.gooseassist.roleintel.VisionMode.NORMAL,now)
                roleIntelNotices.clear()
                AssistRuntime.continuousRoute.clear()
                AssistRuntime.batchRouteView.value = null
                AssistRuntime.selfNumber.value=null
                badgeTracks.reset()
                cameraSubject.reset()
                trackingJob?.cancel();AssistRuntime.trackingPresentation.value=null;lastTrackingUpdate=Long.MIN_VALUE
                routeLocations.clear()
                spatialRecorder.reset();AssistRuntime.projectionScale.value=null;lastScaleWriteAt=0
                combatEvidence.reset()
                routeWriterEnding=false
                routeFileWriter?.close(); routeFileWriter=RouteFileWriter(this) {
                    android.util.Log.e("GooseRoute","Route persistence failed",it)
                }
                val startedRouteWriter=routeFileWriter!!
                finishReviewJournal();reviewJournal=ReviewJournal(startedRouteWriter.file);AssistRuntime.sightings.value=emptyList()
                ServiceLocator.evidenceStore.begin(startedRouteWriter.file.name.removePrefix("route_").removeSuffix(".jsonl"))
                recall.begin(1,now)
                lastPositionLogAt=0;lastSpatialPoseAt=Long.MIN_VALUE
                roundAnchor = now
                resetEngineer(1,now)
                resetScanCapture(1,now,AssistRuntime.currentRoleId.value)
                frozenMs = 0L
                timerRunning = true
                roundStartGate.cancel()
                roomVisits.reset()
                resetCooldowns(com.gooseassist.roleintel.CooldownStart.FIRST_ROUND, now)
                roleCooldownEngine.startFirstRound(AssistRuntime.currentRoleId.value, now)
                AssistRuntime.cooldownText.value = "等待读取技能 CD"
                lastAppliedRoleId = null
                roleDetectStreak = 0
                ocrState.reset()
                taskTracker.reset()
                cooldownTracker.reset()
                plateTracker.reset()
                currentFramePlates = emptyList()
                AssistRuntime.playerPlates.value = emptyMap()
                detectorScanTracker.reset()
                dotTracker.reset()
                AssistRuntime.detectorScans.value = emptyList()
                AssistRuntime.detectorAnalysis.value = null
                AssistRuntime.dotPaths.value = emptyMap()
                AssistRuntime.identityCandidates.value = emptyMap()
                AssistRuntime.claimIssues.value = emptyList()
                seenClaimIssues.clear()
                roundRecorder.reset()
                playerTrackTracker.reset()
                currentTrackCandidates = emptyList()
                mapOpenDetector.reset()
                AssistRuntime.mapOpen.value = false
                AssistRuntime.playerTracks.value = emptyList()
                roundStartMs = System.currentTimeMillis()
                companionTracker.reset()
                identityBeliefTracker.reset()
                scanCooldownTracker.reset()
                mediumTracker.reset()
                bodyCheckTracker.reset()
                detectiveTracker.reset()
                trackTracker.reset()
                engineerTracker.reset()
                canadianTracker.reset()
                avengerTracker.reset()
                vigilanteTracker.reset()
                sheriffTracker.reset()
                coronerTracker.reset()
                soldierTracker.reset()
                birdwatcherTracker.reset()
                AssistRuntime.coronerExtraVote.value = false
                AssistRuntime.soldierStatus.value = "任务 0 · 可用击倒 0（每 3 个任务 +1）"
                AssistRuntime.wallSights.value = emptyList()
                AssistRuntime.witnessedKills.value = emptyList()
                AssistRuntime.gooseKills.value = emptyList()
                AssistRuntime.sheriffMisfires.value = emptyList()
                AssistRuntime.trackPoints.value = emptyList()
                AssistRuntime.sabotages.value = emptyList()
                AssistRuntime.vents.value = emptyList()
                AssistRuntime.autoReports.value = emptyList()
                AssistRuntime.canadianSuspect.value = null
                AssistRuntime.mediumReadings.value = emptyList()
                AssistRuntime.bodyChecks.value = emptyList()
                AssistRuntime.detectiveChecks.value = emptyList()
                AssistRuntime.companionAlerts.value = emptyList()
                AssistRuntime.deathWindows.value = emptyList()
                AssistRuntime.confirmedIdentities.value = emptyMap()
                AssistRuntime.scanCooldownEndsAt.value = null
                scanWindowUntilMs = 0L
                lastScanTriggerMs = 0L
                lastLocalDotMs = 0L
                lastVlmDotMs = 0L
                lastVlmArea = null
                vlmPhase = null
                vlmPhaseStreak = 0
                vlmSeenTasks.clear()
                lastObservation = null
                lastMapLines = emptyList()
                autoAddedNames.clear()
                lastClaims.clear()
                lastScreenKind = null
                AssistRuntime.meetingSummary.value = ""
                AssistRuntime.currentSpeaker.value = null
                AssistRuntime.meetingTurns.value = emptyList()
                AssistRuntime.setVisionMode(com.gooseassist.roleintel.VisionMode.NORMAL,now)
                AssistRuntime.clearEvents()
                val startEvent = AssistRuntime.logEvent(EventType.GAME_START, 1, 0, System.currentTimeMillis(), "开局")
                AssistRuntime.selectedRouteRound.value = null
                AssistRuntime.mapAnchors.value = emptyMap()
                AssistRuntime.savedMapBitmap.value = null
                numberColorHints.clear()
                val trainingAtStart = lastTrainingEvidenceAt != Long.MIN_VALUE &&
                    (now - lastTrainingEvidenceAt) <= trainingEvidenceWindowMs
                lastTrainingEvidenceAt = Long.MIN_VALUE
                trainingMarkedGameId = null
                // 创建对局记录并写入开局事件（Room）
                startWrite=scope.launch(Dispatchers.Main.immediate+NonCancellable) {
                    runCatching {
                        val gameId = repo.startGame(training = trainingAtStart)
                        sessionId=gameId
                        if (trainingAtStart) trainingMarkedGameId = gameId
                        if (identityGameEpoch != now) return@launch
                        persistedIdentityEpoch = now
                        ServiceLocator.eventBus.publish(GooseAdapter.toGameEvent(startEvent, gameId))
                        ServiceLocator.worldState.setRole(AssistRuntime.currentRoleId.value)
                        AssistRuntime.currentRoleId.value?.let { repo.fillMyRole(gameId, it) }
                        ServiceLocator.routeArchiveStore.register(gameId,startedRouteWriter.file.name,System.currentTimeMillis(),mapId=GameMaps.UNKNOWN)
                        repo.addEvent(gameId, EventType.GAME_START.name, 1, 0, startEvent.wallClock, "开局", startEvent.sourceEventId)
                    }
                }
            }
            Signal.MEETING_START -> {
                recall.finish(now,meeting=true)
                AssistRuntime.provisionalPhotos.value=recall.provisional()
                AssistRuntime.photoUsage.value=recall.usage
                routeRecordingWindow.endRound(now)
                fastPipeline?.endRound(now)
                closeScanCapture(now,com.gooseassist.roleintel.ScanBoundary.MEETING)
                closeEngineer(now,com.gooseassist.roleintel.EngineerClose.MEETING)
                reviewJournal?.let {it.flush();AssistRuntime.sightings.value=it.snapshot()}
                AssistRuntime.projectionScale.value?.let {routeFileWriter?.updateScale(it)}
                routeFileWriter?.flush()
                roundStartGate.cancel()
                val finishedDuration = if (timerRunning) (now - roundAnchor).coerceAtLeast(0L) else 0L
                if (timerRunning) actionAtBellMs = finishedDuration
                frozenMs = 0L
                resetCooldowns(com.gooseassist.roleintel.CooldownStart.AFTER_MEETING, now)
                roleCooldownEngine.freeze()
                AssistRuntime.cooldownText.value = "会议中 · 散会后重新读取 CD"
                AssistRuntime.selectedRouteRound.value = machine.meetingCount
                timerRunning = false
                roundRecorder.reset()
                currentFramePlates = emptyList()
                resetSpeaker()
                logEvent(EventType.MEETING_START, note = "第 ${machine.meetingCount} 次会议", offsetOverride = finishedDuration)
                beginMeetingAudio()
                startBatchSolve(machine.meetingCount,now)
            }
            Signal.MEETING_END -> {
                AssistRuntime.provisionalPhotos.value=emptyList()
                recall.begin(machine.meetingCount+1,now)
                routeRecordingWindow.beginRound(machine.meetingCount+1,now)
                fastPipeline?.beginRound(machine.meetingCount+1,now)
                combatEvidence.reset()
                roundAnchor = now
                resetEngineer(machine.meetingCount+1,now)
                resetScanCapture(machine.meetingCount+1,now,AssistRuntime.currentRoleId.value)
                frozenMs = 0L
                timerRunning = true
                roundStartGate.cancel()
                roomVisits.reset()
                resetCooldowns(com.gooseassist.roleintel.CooldownStart.AFTER_MEETING, now)
                roleCooldownEngine.startAfterMeeting(AssistRuntime.currentRoleId.value, now)
                AssistRuntime.cooldownText.value = "等待读取技能 CD"
                roundRecorder.reset()
                currentFramePlates = emptyList()
                clearMeetingSpeechState()
                AssistRuntime.ocrNumbers.value = emptyList()
                AssistRuntime.setVisionMode(com.gooseassist.roleintel.VisionMode.NORMAL,now)
                AssistRuntime.selectedRouteRound.value = null
                logEvent(EventType.MEETING_END, note = "新回合开始", offsetOverride = 0)
            }
            Signal.GAME_END -> {
                recall.finish(now,meeting=false)
                routeRecordingWindow.endRound(now)
                fastPipeline?.endRound(now)
                closeScanCapture(now,com.gooseassist.roleintel.ScanBoundary.GAME_END)
                closeEngineer(now,com.gooseassist.roleintel.EngineerClose.GAME_END)
                resetCooldowns(com.gooseassist.roleintel.CooldownStart.FIRST_ROUND, now)
                roleCooldownEngine.clear()
                Handler(Looper.getMainLooper()).post { stopTranscription() }
                finishReviewJournal()
                routeFileWriter?.flush();routeWriterEnding=true
                clearMeetingSpeechState()
                roundRecorder.reset()
                currentFramePlates = emptyList()
                roundStartGate.cancel()
                if (timerRunning && AssistRuntime.timer.value.phase == Phase.ROUND) {
                    frozenMs = (now - roundAnchor).coerceAtLeast(0L)
                }
                timerRunning = false
                logEvent(EventType.GAME_END, note = "对局结束", roundOverride = previousRound)
                startBatchSolve(previousRound,now)
                val gameId = currentGameId
                if (gameId != null) archiveScope.launch { runCatching { repo.finishGame(gameId) } }
                // The winning banner usually precedes the roster. Keep collecting the original
                // settlement, then close on a stable roster or a bounded timeout.
                if(sessionId!=null)clock.postDelayed(stopAfterResult,35000L)
            }
            Signal.RESET -> {
                // Main-city return ends this recording, without inventing a victory/result event.
                val exitedGame=currentGameId
                if(exitedGame!=null)archiveScope.launch {runCatching {repo.finishGame(exitedGame)}}
                if(sessionId!=null)requestClose(400L)
                meetingMarks.reset(); publicVoteTracker.reset(); AssistRuntime.meetingMarks.value = emptyMap(); latestMarkedBadges = null; markedBadgeLease = null
                selfDeadAt = Long.MIN_VALUE; selfVerified = false
                followedView.reset();seatEvidence.clear()
                recordingLifeGate.reset();appliedLifeEvents=null;appliedLifeSeat=null
                pendingSelfName = null; pendingSelfNameCount = 0
                identityGameEpoch = now
                fastPipeline?.resetGame(now)
                routeRecordingWindow.reset()
                persistedIdentityEpoch = Long.MIN_VALUE
                ownRoleSession.reset(now)
                AssistRuntime.currentRoleId.value = null
                AssistRuntime.detectedRole.value = null
                ServiceLocator.worldState.setRole(null)
                closeScanCapture(now,com.gooseassist.roleintel.ScanBoundary.RESET)
                resetScanCapture(1,now,AssistRuntime.currentRoleId.value)
                closeEngineer(now,com.gooseassist.roleintel.EngineerClose.RESET)
                resetEngineer(1,now)
                resetCooldowns(com.gooseassist.roleintel.CooldownStart.FIRST_ROUND, now)
                roleCooldownEngine.clear()
                finishReviewJournal()
                routeFileWriter?.close();routeFileWriter=null;routeWriterEnding=false
                clearMeetingSpeechState()
                roundAnchor = now
                frozenMs = 0L
                timerRunning = false
                roundStartGate.cancel()
                AssistRuntime.setVisionMode(com.gooseassist.roleintel.VisionMode.NORMAL,now)
                taskTracker.reset()
                cooldownTracker.reset()
                plateTracker.reset()
                currentFramePlates = emptyList()
                AssistRuntime.playerPlates.value = emptyMap()
                detectorScanTracker.reset()
                dotTracker.reset()
                AssistRuntime.detectorScans.value = emptyList()
                AssistRuntime.detectorAnalysis.value = null
                AssistRuntime.dotPaths.value = emptyMap()
                AssistRuntime.identityCandidates.value = emptyMap()
                AssistRuntime.claimIssues.value = emptyList()
                seenClaimIssues.clear()
                roundRecorder.reset()
                playerTrackTracker.reset()
                currentTrackCandidates = emptyList()
                mapOpenDetector.reset()
                AssistRuntime.mapOpen.value = false
                AssistRuntime.playerTracks.value = emptyList()
                roundStartMs = System.currentTimeMillis()
                companionTracker.reset()
                identityBeliefTracker.reset()
                scanCooldownTracker.reset()
                mediumTracker.reset()
                bodyCheckTracker.reset()
                detectiveTracker.reset()
                trackTracker.reset()
                engineerTracker.reset()
                canadianTracker.reset()
                avengerTracker.reset()
                vigilanteTracker.reset()
                sheriffTracker.reset()
                coronerTracker.reset()
                soldierTracker.reset()
                birdwatcherTracker.reset()
                AssistRuntime.coronerExtraVote.value = false
                AssistRuntime.soldierStatus.value = "任务 0 · 可用击倒 0（每 3 个任务 +1）"
                AssistRuntime.wallSights.value = emptyList()
                AssistRuntime.witnessedKills.value = emptyList()
                AssistRuntime.gooseKills.value = emptyList()
                AssistRuntime.sheriffMisfires.value = emptyList()
                AssistRuntime.trackPoints.value = emptyList()
                AssistRuntime.sabotages.value = emptyList()
                AssistRuntime.vents.value = emptyList()
                AssistRuntime.autoReports.value = emptyList()
                AssistRuntime.canadianSuspect.value = null
                AssistRuntime.mediumReadings.value = emptyList()
                AssistRuntime.bodyChecks.value = emptyList()
                AssistRuntime.detectiveChecks.value = emptyList()
                AssistRuntime.companionAlerts.value = emptyList()
                AssistRuntime.deathWindows.value = emptyList()
                AssistRuntime.confirmedIdentities.value = emptyMap()
                AssistRuntime.scanCooldownEndsAt.value = null
                scanWindowUntilMs = 0L
                lastScanTriggerMs = 0L
                lastLocalDotMs = 0L
                lastVlmDotMs = 0L
                lastVlmArea = null
                vlmPhase = null
                vlmPhaseStreak = 0
                vlmSeenTasks.clear()
                lastObservation = null
                lastMapLines = emptyList()
            }
        }
        publishTimer(actionAtBellMs)
        // Show the accepted transition immediately, even if no more frames arrive.
        refreshDerivedRecords()
    }

    /** 会议开始：把本回合实时记录 + 发言转写交给 LLM 提炼成简报 */
    private fun summarizeRound() {
        if (!AssistRuntime.realTimeRecordEnabled.value) return
        val digest = roundRecorder.digest()
        val transcripts = AssistRuntime.events.value
            .filter { it.type == EventType.TRANSCRIPT && it.wallClock >= roundStartMs }
            .joinToString("\n") { SpatialEvidence.text(it.note) }
        roundRecorder.reset()
        roundStartMs = System.currentTimeMillis()
        if (digest == "本回合没有记录到任何相遇" && transcripts.isBlank()) return
        scope.launch {
            val summary = if (LlmSettings.isReady) {
                runCatching {
                    LlmClient.chat(
                        LlmSettings.config.value,
                        system = "你是《鹅鸭杀》对局复盘助手。根据回合记录和发言转写，用 3-5 条要点总结：" +
                            "见过哪些玩家、在哪里、谁中途来了或走了、聊了什么、有什么值得注意的点。只输出要点。",
                        user = "回合记录：\n$digest\n\n发言转写：\n${transcripts.ifBlank { "（无）" }}",
                    )
                }.getOrElse { digest }
            } else digest
            withContext(Dispatchers.Main.immediate) {
                AssistRuntime.roundBriefing.value = summary
                logEvent(EventType.MANUAL_NOTE, note = "【回合总结】$summary")
            }
        }
    }

    /** 结算后：LLM 结合身份找怀疑对象；整局发言按发言人归档成训练数据 */
    private fun launchReviewAndArchive(gameId: Long) {
        scope.launch {
            val timeline = AssistRuntime.events.value.joinToString("\n") { event ->
                "${TimeFmt.wallClock(event.wallClock)} ${SpatialEvidence.text(event.note)}"
            }
            val transcripts = AssistRuntime.events.value
                .filter { it.type == EventType.TRANSCRIPT }
                .joinToString("\n") { SpatialEvidence.text(it.note) }
            val revealed = AssistRuntime.revealedRoles.value.entries
                .joinToString("；") { "${it.key}=${it.value}" }
            var review = ""
            if (LlmSettings.isReady && timeline.isNotBlank()) {
                review = runCatching {
                    LlmClient.chat(
                        LlmSettings.config.value,
                        system = "你是《鹅鸭杀》复盘分析助手。根据时间轴、发言转写与结算身份，" +
                            "指出 2-4 个最值得怀疑的玩家及理由（引用时间点和矛盾之处）。",
                        user = "时间轴：\n$timeline\n\n发言转写：\n${transcripts.ifBlank { "（无）" }}" +
                            "\n\n结算身份：${revealed.ifBlank { "（未解析）" }}",
                    )
                }.getOrDefault("")
            }
            if (review.isNotBlank()) {
                withContext(Dispatchers.Main.immediate) {
                    logEvent(EventType.MANUAL_NOTE, note = "【复盘分析】$review")
                }
            }
            TrainingArchiveStore.save(
                this@ReviewEngineService,
                gameId,
                timeline,
                speechesByPlayer(transcripts),
                AssistRuntime.revealedRoles.value,
                review,
            )
        }
    }

    /** 「发言人：内容」的转写按发言人归组 */
    private fun speechesByPlayer(transcripts: String): Map<String, List<String>> =
        transcripts.split("\n").filter { it.isNotBlank() }.groupBy(
            keySelector = { it.substringBefore("：").trim().ifBlank { "未知" } },
            valueTransform = { it.substringAfter("：").trim() },
        )

    /** 从观察日志里取出「在某区域看到谁」的主视角目击，用于身份推测 */
    private fun collectEncounters(): List<Encounter> {
        val areaRegex = Regex("区域：([^ ·]+)")
        val namesRegex = Regex("看到：([^\\n]+)")
        return AssistRuntime.events.value.mapNotNull { event ->
            val area = areaRegex.find(event.note)?.groupValues?.get(1) ?: return@mapNotNull null
            val names = namesRegex.find(event.note)?.groupValues?.get(1)
                ?.split("、")?.map { it.trim() }?.filter { it.isNotBlank() }.orEmpty()
            names.map { Encounter(it, area, event.wallClock) }
        }.flatten()
    }

    /** 把视觉模型读到的场景并入本地链路；阶段需连续两次一致才推状态机 */
    private suspend fun applyVlmScene(scene: VlmScene) {
        // 对局内才处理技能/任务/红点类结果；大厅与攻略图里的相似字样一律忽略
        val inRound = machine.phase == Phase.ROUND
        scene.area?.takeIf { it != lastVlmArea }?.let { area ->
            lastVlmArea = area
            logEvent(EventType.OBSERVE, note = "【视觉】区域：$area")
        }
        scene.tasks.forEach { task ->
            if (inRound && vlmSeenTasks.add(task)) {
                logEvent(EventType.MANUAL_NOTE, note = "【视觉】任务：$task")
            }
        }
        if (inRound && scene.plates.isNotEmpty()) {
            plateTracker.update(scene.plates).forEach { plate ->
                AssistRuntime.playerPlates.value = plateTracker.confirmed()
                val color = plate.color?.let { "（$it）" }.orEmpty()
                logEvent(EventType.OBSERVE, note = "【视觉名牌】${plate.number}号 ${plate.name}$color")
            }
        }
        // 探测员：红点是匿名位置点，按区域计数比对，不指认身份
        if (scene.probeDots.isNotEmpty() && inRound &&
            AssistRuntime.currentRoleId.value in setOf("detector", "awaken_detector")
        ) {
            val snapshot = DetectorScanTracker.fromCounts(System.currentTimeMillis(), scene.probeDots)
            val analysis = detectorScanTracker.record(snapshot)
            AssistRuntime.detectorScans.value = detectorScanTracker.history()
            AssistRuntime.detectorAnalysis.value = analysis
            val dots = snapshot.counts.entries.joinToString("、") { "${it.key}${it.value}" }
            logEvent(EventType.MANUAL_NOTE, note = "【探测员·扫描快照】${snapshot.total} 个红点 · $dots")
            analysis?.let { a ->
                a.suspicious.forEach { logEvent(EventType.MANUAL_NOTE, note = "【探测员·可疑消失】$it") }
                a.flows.take(3).forEach { logEvent(EventType.MANUAL_NOTE, note = "【探测员·流动】$it") }
            }
            val snapshots = detectorScanTracker.history()
            val windows = DeathWindowAnalyzer.build(
                snapshots.getOrNull(snapshots.size - 2),
                snapshots.last(),
                collectEncounters(),
            )
            AssistRuntime.deathWindows.value = windows.takeLast(5)
            windows.takeLast(2).forEach { w ->
                val seen = w.witnesses.joinToString("、").ifBlank { "无人" }
                logEvent(
                    EventType.MANUAL_NOTE,
                    note = "【探测员·死亡窗口】${w.area} ${TimeFmt.wallClock(w.fromMs)}~${TimeFmt.wallClock(w.toMs)} 少 ${w.dropped} 人；期间见过：$seen",
                )
            }
        }
        // 有坐标时做点级轨迹匹配；再用主视角目击给匿名点打身份推测（只是推测）
        if (scene.probePoints.isNotEmpty() && inRound &&
            AssistRuntime.currentRoleId.value in setOf("detector", "awaken_detector")
        ) {
            val atMs = System.currentTimeMillis()
            lastVlmDotMs = atMs
            val dots = scene.probePoints.map { MapDot("", it.x, it.y, it.area, atMs) }
            val moves = dotTracker.update(dots)
            AssistRuntime.dotPaths.value = dotTracker.paths()
            moves.take(3).forEach { logEvent(EventType.MANUAL_NOTE, note = "【探测员·轨迹】$it") }

            companionTracker.update(dots).forEach { alert ->
                val key = "${alert.goneId}-${alert.partnerId}-${alert.area}"
                if (AssistRuntime.companionAlerts.value.none {
                        "${it.goneId}-${it.partnerId}-${it.area}" == key
                    }
                ) {
                    AssistRuntime.companionAlerts.value =
                        (AssistRuntime.companionAlerts.value + alert).takeLast(6)
                    logEvent(
                        EventType.MANUAL_NOTE,
                        note = "【探测员·同行可疑】${alert.goneId} 消失，同行者 ${alert.partnerId}（${alert.area}）",
                    )
                }
            }

            val candidates = IdentityCorrelator.correlate(dotTracker.paths(), collectEncounters())
            AssistRuntime.identityCandidates.value = candidates
            val confirmed = identityBeliefTracker.update(candidates)
            AssistRuntime.confirmedIdentities.value = confirmed
            confirmed.values.flatMap { it }.take(2).forEach { c ->
                logEvent(
                    EventType.MANUAL_NOTE,
                    note = "【探测员·身份累积】${c.dotId} 疑似 ${c.name}（${(c.confidence * 100).toInt()}%）",
                )
            }
        }
        // 三个角色的专属技能结果：通灵人数 / 验尸身份 / 侦探查验
        val roleNow = AssistRuntime.currentRoleId.value
        val resultAtMs = System.currentTimeMillis()
        val resultAtElapsed = SystemClock.elapsedRealtime()
        scene.mediumReading?.let { reading ->
            if (inRound && roleNow == "medium") {
                val change = mediumTracker.record(
                    MediumReading(reading.alive, reading.dead, resultAtMs),
                )
                AssistRuntime.mediumReadings.value = mediumTracker.history()
                change?.let {
                    // Structured evidence, not a generated summary. The first reading is the baseline.
                    val result = it.fromDead?.let { from -> "阵亡 $from→${it.toDead}（存活 ${reading.alive}）" }
                        ?: "首次读数：阵亡 ${it.toDead}（存活 ${reading.alive}）"
                    writeSkillIntel(com.gooseassist.roleintel.RoleIntel("medium",
                        com.gooseassist.roleintel.IntelKind.COUNT, result,
                        dead = it.toDead, alive = reading.alive,
                        origin = com.gooseassist.roleintel.IntelOrigin.SCREEN), resultAtElapsed) { null }
                }
            }
        }
        scene.bodyChecks.forEach { body ->
            if (inRound && roleNow == "mortician" &&
                bodyCheckTracker.record(BodyCheck(body.area, body.role, resultAtMs))
            ) {
                AssistRuntime.bodyChecks.value = bodyCheckTracker.history()
                writeSkillIntel(com.gooseassist.roleintel.RoleIntel("mortician",
                    com.gooseassist.roleintel.IntelKind.BODY_CHECK, body.role, area = body.area,
                    origin = com.gooseassist.roleintel.IntelOrigin.SCREEN), resultAtElapsed) { null }
                bodyCheckTracker.link(AssistRuntime.deathWindows.value).takeLast(1).forEach { link ->
                    logEvent(EventType.MANUAL_NOTE, note = "【殡仪员·关联】$link")
                }
            }
        }
        scene.detectiveChecks.forEach { check ->
            if (inRound && roleNow == "detective" &&
                detectiveTracker.record(DetectiveCheck(check.target, check.result, resultAtMs))
            ) {
                AssistRuntime.detectiveChecks.value = detectiveTracker.history()
                val label = if (check.result == CheckResult.RED) "红刀" else "白刀"
                logEvent(EventType.MANUAL_NOTE, note = "【侦探·查验】${check.target} $label")
            }
        }
        detectiveTracker.conflicts().forEach { conflict ->
            if (seenClaimIssues.add("侦探冲突:$conflict")) {
                logEvent(EventType.MANUAL_NOTE, note = "【侦探·复核】$conflict")
            }
        }

        // 跟踪者 / 工程师 / 加拿大鹅的专属技能结果
        scene.tracks.forEach { track ->
            if (inRound && roleNow == "tracker" &&
                trackTracker.record(TrackPoint(track.target, track.area, resultAtMs))
            ) {
                AssistRuntime.trackPoints.value = trackTracker.history()
                logEvent(EventType.MANUAL_NOTE, note = "【跟踪者】${track.target} 出现在 ${track.area}")
                trackTracker.path(track.target).takeLast(4).let { path ->
                    if (path.size >= 2) {
                        logEvent(EventType.MANUAL_NOTE, note = "【跟踪者·走向】${track.target}：${path.joinToString(" → ")}")
                    }
                }
            }
        }
        scene.sabotages.forEach { area ->
            if (inRound && roleNow in setOf("engineer", "awaken_detector") &&
                engineerTracker.recordSabotage(SabotagePoint(area, resultAtMs))
            ) {
                AssistRuntime.sabotages.value = engineerTracker.sabotages()
                logEvent(EventType.MANUAL_NOTE, note = "【工程师·红圈】$area")
            }
        }
        scene.vents.forEach { area ->
            if (inRound && roleNow == "engineer" && engineerTracker.recordVent(VentUse(area, resultAtMs))) {
                AssistRuntime.vents.value = engineerTracker.vents()
                logEvent(EventType.MANUAL_NOTE, note = "【工程师·管道】$area")
                engineerTracker.ventRoutes().takeLast(1).forEach { route ->
                    logEvent(EventType.MANUAL_NOTE, note = "【工程师·穿越路线】$route")
                }
            }
        }
        scene.report?.let { reporter ->
            if (roleNow == "canadian" && canadianTracker.recordReport(reporter, resultAtMs)) {
                AssistRuntime.autoReports.value = canadianTracker.history()
                val suspect = canadianTracker.primeSuspect()
                AssistRuntime.canadianSuspect.value = suspect
                logEvent(EventType.MANUAL_NOTE, note = "【加拿大鹅·自动报告】报告人 $reporter${suspect?.let { "，首要怀疑：$it" }.orEmpty()}")
            }
        }

        // 复仇者 / 正义使者 / 警长：带刀好人的专属规则核对
        scene.witnesses.forEach { witness ->
            if (inRound && roleNow == "avenger" &&
                avengerTracker.recordWitness(WitnessedKill(witness.killer, witness.area, resultAtMs))
            ) {
                AssistRuntime.witnessedKills.value = avengerTracker.history()
                logEvent(
                    EventType.MANUAL_NOTE,
                    note = "【复仇者·目击】${witness.killer} 在 ${witness.area} 出刀，30 秒内可反击",
                )
            }
        }
        scene.kills.forEach { kill ->
            if (!inRound) return@forEach
            val dedupeKey = "出刀:$roleNow:${kill.target}:${kill.area}"
            if (!seenClaimIssues.add(dedupeKey)) return@forEach
            when (roleNow) {
                "avenger" -> {
                    val inWindow = avengerTracker.unlockedAt(resultAtMs)
                    logEvent(
                        EventType.MANUAL_NOTE,
                        note = if (inWindow) "【复仇者·反击窗口内出刀】${kill.target} · ${kill.area}"
                        else "【复仇者·注意】${kill.target} 的出刀不在目击后的窗口内",
                    )
                }
                "vigilante" -> {
                    val error = vigilanteTracker.record(GooseKill(kill.target, kill.area, resultAtMs))
                    AssistRuntime.gooseKills.value = vigilanteTracker.history()
                    logEvent(
                        EventType.MANUAL_NOTE,
                        note = error?.let { "【正义使者·提醒】$it" }
                            ?: "【正义使者·开枪】${kill.target} · ${kill.area}（本局已用）",
                    )
                }
                "sheriff" -> if (sheriffTracker.record(GooseKill(kill.target, kill.area, resultAtMs))) {
                    AssistRuntime.gooseKills.value = sheriffTracker.history()
                    logEvent(
                        EventType.MANUAL_NOTE,
                        note = "【警长·击倒】${kill.target} · ${kill.area}（误伤鹅会一起出局）",
                    )
                }
            }
        }
        scene.identities.forEach { identity ->
            if (roleNow == "sheriff") {
                sheriffTracker.reveal(identity.name, identity.role)
                val misfires = sheriffTracker.misfires()
                AssistRuntime.sheriffMisfires.value = misfires
                misfires.takeLast(1).forEach {
                    logEvent(EventType.MANUAL_NOTE, note = "【警长·赛后核对】$it")
                }
            }
        }

        // 法医 / 士兵 / 观鸟者的专属规则
        if (roleNow == "coroner") {
            scene.report?.let { reporter ->
                if (coronerTracker.recordReport(reporter, resultAtMs)) {
                    AssistRuntime.coronerExtraVote.value = true
                    logEvent(EventType.MANUAL_NOTE, note = "【法医】你报告了尸体，本次会议有额外投票权")
                }
            }
        }
        if (inRound && roleNow == "soldier") {
            scene.taskDone.forEach { task ->
                val unlocked = soldierTracker.recordTaskDone()
                AssistRuntime.soldierStatus.value = soldierTracker.status()
                if (unlocked > 0) {
                    logEvent(EventType.MANUAL_NOTE, note = "【士兵】任务 $task 完成，解锁一次击倒（每 3 个任务 +1）")
                }
            }
            scene.kills.forEach { kill ->
                if (soldierTracker.consumeKill()) {
                    AssistRuntime.soldierStatus.value = soldierTracker.status()
                    logEvent(EventType.MANUAL_NOTE, note = "【士兵·击倒】${kill.target} · ${kill.area}（已消耗一次机会）")
                } else {
                    logEvent(EventType.MANUAL_NOTE, note = "【士兵·提醒】当前没有可用击倒次数，先做任务")
                }
            }
        }
        if (inRound && roleNow == "birdwatcher") {
            scene.wallSights.forEach { sight ->
                if (birdwatcherTracker.recordSight(WallSight(sight.target, sight.area, resultAtMs))) {
                    AssistRuntime.wallSights.value = birdwatcherTracker.history()
                    logEvent(EventType.MANUAL_NOTE, note = "【观鸟者·穿墙】${sight.target} 在 ${sight.area}")
                }
            }
        }

        val phase = scene.phase
        val ocrLines = AssistRuntime.ocrLines.value
        val phaseConfirmed = when (phase) {
            "meeting" -> ocrState.looksLikeMeeting(ocrLines)
            "result" -> ocrState.looksLikeResult(ocrLines)
            "role" -> ocrState.looksLikeRoleCard(ocrLines)
            "matching" -> ocrState.looksLikeMatchSuccess(ocrLines)
            else -> true
        }
        // OCR 开启时，VLM 只负责提供候选，阶段必须由本地文字证据确认
        if (AssistRuntime.ocrEnabled.value && !phaseConfirmed) {
            vlmPhase = null
            vlmPhaseStreak = 0
            return
        }
        if (phase == vlmPhase) vlmPhaseStreak++ else {
            vlmPhase = phase
            vlmPhaseStreak = 1
        }
        if (vlmPhaseStreak < 2) return
        when (phase) {
            "meeting" -> applySignal(Signal.MEETING_START)
            "result" -> applySignal(Signal.GAME_END)
            "role", "matching" -> applySignal(Signal.GAME_START)
            else -> Unit
        }
    }

    /** 事件写入内存镜像 + 当前对局的数据库记录 */
    private fun logEvent(type: EventType, note: String, offsetOverride: Long? = null, wallClockOverride: Long? = null,
                         roundOverride: Int? = null, notify: Boolean = true, finishWriteAfterStop: Boolean = false) {
        val snapshot = AssistRuntime.timer.value
        val offset = offsetOverride ?: snapshot.roundElapsedAt(SystemClock.elapsedRealtime())
        val roundIndex = roundOverride ?: if (machine.phase == Phase.MEETING) machine.meetingCount else machine.meetingCount + 1
        val wallClock = wallClockOverride ?: System.currentTimeMillis()
        val event = AssistRuntime.logEvent(type, roundIndex, offset, wallClock, note)
        val gameId = currentGameId
        ServiceLocator.eventBus.publish(GooseAdapter.toGameEvent(event, gameId))
        synchronizeCompanion()
        if (machine.phase == Phase.ROUND && roundIndex == machine.meetingCount + 1) {
            com.gooseassist.roleintel.RoleIntel.read(note)?.let { companion.observe(it, roundAnchor + offset) }
        }
        if (gameId != null) {
            val write: suspend ()->Unit = {runCatching { repo.addEvent(gameId, type.name, roundIndex, offset, wallClock, note, event.sourceEventId) }
                .onFailure {android.util.Log.e("GooseJournal","Event persistence failed",it)};Unit}
            archiveScope.launch { write() }
        }
        if (type == EventType.MEETING_START) {
            val sourceEvents=AssistRuntime.events.value
            val sourcePoints=AssistRuntime.continuousRoute.snapshot(roundIndex)
            if(gameId!=null)refreshSpeakerIndex(gameId,announce=true)
            scope.launch {
                val brief=withContext(Dispatchers.Default) {RoundEvidenceBriefBuilder.build(gameId,roundIndex,sourceEvents.map {GooseAdapter.toGameEvent(it,gameId)},sourcePoints,offset)}
                if(currentGameId==gameId && machine.meetingCount==roundIndex && machine.phase==Phase.MEETING) {
                    AssistRuntime.roundBriefing.value=brief.text()
                    if(!brief.empty)logEvent(EventType.MANUAL_NOTE,"【会议证据摘要】${brief.text()}",offset,wallClock,roundIndex,notify=false)
                }
            }
        }
    }

    private fun publishTimer(actionAtBellMs: Long? = null) {
        val snapshot = TimerSnapshot(
            phase = machine.phase,
            roundAnchorElapsed = roundAnchor,
            frozenElapsedMs = frozenMs,
            meetingCount = machine.meetingCount,
            serviceRunning = true,
            timerRunning = timerRunning,
            gameAnchorElapsed = identityGameEpoch.takeIf { it >= 0 && (machine.phase == Phase.ROUND || machine.phase == Phase.MEETING) },
            actionAtBellMs = actionAtBellMs,
        )
        AssistRuntime.timer.value = snapshot
    }

    private fun ventIntel(sequence:Long,at:Long,labels:List<String>):com.gooseassist.roleintel.RoleIntel? {
        val text=ventButtons.observe(sequence,at,labels) ?: return null
        return com.gooseassist.roleintel.RoleIntel("engineer",com.gooseassist.roleintel.IntelKind.ACTION,text,
            origin=com.gooseassist.roleintel.IntelOrigin.SCREEN,
            effect=com.gooseassist.roleintel.SkillEffect("vent","地道",
                if(ventButtons.inVent) com.gooseassist.roleintel.EffectStatus.APPLIED else com.gooseassist.roleintel.EffectStatus.ENDED,
                com.gooseassist.roleintel.SkillScope.ROUND))
    }

    @Synchronized private fun acceptCooldownResult(r: com.gooseassist.perception.CooldownFrameResult) {
        if (machine.phase != Phase.ROUND || r.anchor != roundAnchor || r.at < maxOf(roundAnchor, cooldownBoundaryAt) ||
            r.roleId != AssistRuntime.currentRoleId.value || !AssistRuntime.primaryUiVisibility.value.accepts(r.at) ||
            !com.gooseassist.perception.CooldownMapPolicy.acceptsSource(r.roleId,r.mapOpen,AssistRuntime.mapOpen.value) ||
            !AssistRuntime.realTimeRecordEnabled.value || !AssistRuntime.ocrEnabled.value ||
            !AssistRuntime.visionPolicy.value.acceptsCombat(r.at)) return
        if (cooldownRoleId != r.roleId) {
            if (cooldownRoleId != null) resetCooldowns(com.gooseassist.roleintel.CooldownStart.ROLE_CHANGE, r.at)
            cooldownRoleId = r.roleId
            roleCooldownEngine.onRoleChanged(r.roleId, r.at, roundAnchor, machine.meetingCount > 0)
        }
        // Vent captions have their own ordered two-frame gate. A more recent
        // numeric-only button must not invalidate an in-flight exit caption.
        if (r.roleId=="engineer" && r.acceptedScene && !r.mapOpen && selfDeadAt==Long.MIN_VALUE &&
            r.lines.any {com.gooseassist.roleintel.VentButtonMemory.caption(it.text)!=null}) {
            ventIntel(r.sequence,r.at,r.lines.map { it.text })?.let { recordSkillIntel(it,r.at,r.sequence,r.jpeg) }
        }
        if(r.readingMethod=="VENT_CAPTION") {
            return
        }
        // OCR and local template jobs complete independently. Late text must never
        // rewind a newer live button or advance a previous round's state.
        if (latestCooldownResult?.let { it.anchor==r.anchor && it.roleId==r.roleId &&
                (it.at>=r.at || it.sequence>=r.sequence) } == true) return
        latestCooldownResult = r
        val values = visibleCooldowns.update(if (r.acceptedScene) r.lines else emptyList(), r.width, r.at)
        roleCooldownEngine.observe(r.roleId, values, r.at)
        cooldownJournal.observed(values, r.sequence, r.at,r.mapOpen,r.readingMethod)
        refreshDerivedRecords()
    }

    private fun resetEngineer(round: Int,anchor: Long) {
        engineerRound=round;engineerBoundaryAt=anchor;engineerJournal.reset(round,anchor)
    }
    private fun resetScanCapture(round: Int,anchor: Long,role: String?) {
        scanCaptureRound=round;scanCaptureRole=role;scanCaptureBoundaryAt=anchor
        scanCaptureJournal.reset(round,anchor);lastLocalScanSavedAt=0;lastLocalScanCandidateAt=0
    }
    private fun recordScanCapture(capture: com.gooseassist.roleintel.ScanCapture,snapshot: com.gooseassist.roleintel.LocalScanSnapshot?,bytes: ByteArray?,at: Long) {
        val role=scanCaptureRole?.takeIf {it in setOf("detector","awaken_detector")} ?: return
        if(currentGameId==null || scanCaptureRound<=0)return
        val image=if(capture.stage!=com.gooseassist.roleintel.ScanCaptureStage.SNAPSHOT)null else ServiceLocator.evidenceStore.capture(bytes,at,capture.sourceSequence ?: 0)
        val sameReference=snapshot.takeIf {AssistRuntime.routeMapId.value==GameMaps.SHIP}
        // 扫描配准目前只有飞船参考：非飞船/选图未完成时跳过快照，不能让 intel() 对 null 解引用。
        if(capture.stage==com.gooseassist.roleintel.ScanCaptureStage.SNAPSHOT && sameReference==null)return
        val intel=capture.intel(role,sameReference) {x,y->ShipRooms.area(x,y)}.copy(image=image)
        val note=if(image==null)intel.note() else SpatialEvidence.attach(intel.note(),SpatialEvidence(null,null,image=image))
        logEvent(EventType.MANUAL_NOTE,note,capture.observedOffsetMs,System.currentTimeMillis()-(SystemClock.elapsedRealtime()-at),
            roundOverride=scanCaptureRound,notify=false,finishWriteAfterStop=capture.boundary==com.gooseassist.roleintel.ScanBoundary.CAPTURE_STOP)
    }
    private fun closeScanCapture(at: Long,boundary: com.gooseassist.roleintel.ScanBoundary) {
        scanCaptureJournal.close(at,boundary)?.let {recordScanCapture(it,null,null,at)}
    }
    private fun recordEngineer(row: com.gooseassist.roleintel.EngineerEvidence,bytes: ByteArray?,sourceAt: Long,finishWriteAfterStop: Boolean=false) {
        if(currentGameId==null || engineerRound<=0)return
        val image=if(bytes==null)null else ServiceLocator.evidenceStore.capture(bytes,sourceAt,row.sourceSequence)
        val intel=row.intel().copy(image=image)
        val note=if(image==null)intel.note() else SpatialEvidence.attach(intel.note(),SpatialEvidence(null,null,image=image))
        logEvent(EventType.MANUAL_NOTE,note,row.observedOffsetMs,
            System.currentTimeMillis()-(SystemClock.elapsedRealtime()-sourceAt),roundOverride=engineerRound,notify=false,finishWriteAfterStop=finishWriteAfterStop)
    }
    private fun closeEngineer(at: Long,reason: com.gooseassist.roleintel.EngineerClose) {
        engineerJournal.close(at,reason)?.let {recordEngineer(it,null,at,reason==com.gooseassist.roleintel.EngineerClose.CAPTURE_STOP)}
    }
    @Synchronized private fun resetCooldowns(reason: com.gooseassist.roleintel.CooldownStart, at: Long) {
        highlights.reset(); ventButtons.reset()
        visibleCooldowns.reset(); cooldownJournal.reset(reason); cooldownEvidenceCycles.clear()
        latestCooldownResult = null; cooldownRoleId = null; cooldownBoundaryAt = at
        AssistRuntime.cooldownText.value = "等待读取技能 CD"
    }

    @Synchronized private fun updateCooldownHud(now: Long) {
        if (machine.phase != Phase.ROUND) return
        val roleId = AssistRuntime.currentRoleId.value ?: return
        if (roleId != cooldownRoleId) return
        val visible = AssistRuntime.realTimeRecordEnabled.value && AssistRuntime.ocrEnabled.value &&
            AssistRuntime.primaryUiVisibility.value.accepts(now) && latestCooldownResult?.let {source->
                com.gooseassist.perception.CooldownMapPolicy.accepts(roleId,source.mapOpen,AssistRuntime.mapOpen.value,source.verifiedMapScan)}==true &&
            (AssistRuntime.fastScene.value == "GAME" || AssistRuntime.hasGameplayHud(now) ||
                latestCooldownResult?.let { it.readingMethod=="BUTTON_DIGITS" && now-it.at in 0..850 } == true) &&
            AssistRuntime.visionPolicy.value.mode == com.gooseassist.roleintel.VisionMode.NORMAL
        // A HUD refresh must not advance the source watermark past in-flight camera frames.
        if (!visible) {
            AssistRuntime.cooldownText.value = "等待读取技能 CD"
            return
        }
        // Own CD remains evidence for skill analysis. The game already shows it; do not duplicate
        // it as a competing banner. Other-player rule timers need separately confirmed rules.
        AssistRuntime.cooldownText.value = visibleCooldowns.snapshot().joinToString(" · ") { cd ->
            when {
                !visibleCooldowns.fresh(cd, now) -> "${cd.label} · 待确认"
                cd.remainingMs == 0L -> "${cd.label} · CD读数0秒"
                now >= cd.endsAt && cd.descending && cd.remainingMs <= 2000 -> "${cd.label} · 计时结束（推算）"
                now >= cd.endsAt -> "${cd.label} · 待确认"
                else -> {
                    val remaining=(cd.endsAt-now).coerceAtLeast(0)
                    val text=if(remaining<1000)com.gooseassist.detect.CooldownReading((remaining+99)/100*100).text else ((remaining+999)/1000).toString()
                    "${cd.label} ${text}s"
                }
            }
        }.ifBlank { "等待读取技能 CD" }
        if (!AssistRuntime.realTimeRecordEnabled.value || currentGameId == null) return
        val source = latestCooldownResult
        val image by lazy { source?.jpeg?.let { ServiceLocator.evidenceStore.capture(it, source.at, source.sequence) } }
        cooldownJournal.changed(visibleCooldowns, now, roundAnchor).forEach { reading ->
            if (!highlights.accept(reading)) return@forEach
            val firstInCycle = cooldownEvidenceCycles[reading.label] != reading.cycle
            if(roleId=="medium" && firstInCycle && reading.start==com.gooseassist.roleintel.CooldownStart.OBSERVED_RESTART &&
                reading.status==com.gooseassist.roleintel.CooldownStatus.COUNTDOWN)
                combatPipeline?.markMediumUse(roundAnchor,roundAnchor+reading.observedOffsetMs,reading.cycle.toLong())
            val needsImage = firstInCycle && reading.status == com.gooseassist.roleintel.CooldownStatus.COUNTDOWN ||
                reading.status in setOf(com.gooseassist.roleintel.CooldownStatus.ZERO_OBSERVED, com.gooseassist.roleintel.CooldownStatus.END_ESTIMATED)
            writeSkillIntel(reading.intel(roleId), now) {
                if (needsImage && source?.sequence == reading.sourceSequence) image else null
            }
            if (firstInCycle && needsImage) {
                cooldownEvidenceCycles[reading.label] = reading.cycle
                if (recallAllowed(now)) recall.trigger(RecallKind.SKILL,now)
            }
        }
    }

    private fun updateTrackingPresentation(now: Long) {
        if(AssistRuntime.currentRoleId.value!="tracker") {
            trackingJob?.cancel();AssistRuntime.trackingPresentation.value=null;return
        }
        val game=currentGameId ?: return
        if(machine.phase!=Phase.ROUND || !AssistRuntime.captureActive.value || !AssistRuntime.realTimeRecordEnabled.value ||
            trackingJob?.isActive==true || lastTrackingUpdate!=Long.MIN_VALUE && now-lastTrackingUpdate<1000)return
        lastTrackingUpdate=now
        val anchor=roundAnchor
        val round=machine.meetingCount+1
        val rows=AssistRuntime.events.value.toList()
        val points=AssistRuntime.continuousRoute.snapshot(round).toList()
        val sightings=AssistRuntime.sightings.value.toList()
        val scale=trackerScale(GameMaps.forRound(points)?.id ?: AssistRuntime.routeMapId.value)
        trackingJob=scope.launch(Dispatchers.Main.immediate) {
            val presentation=withContext(Dispatchers.Default) {
                val frame=TrackingFrame.build(round,rows,points,scale=scale,knownMapId=AssistRuntime.routeMapId.value)
                if(frame.target==null)return@withContext null
                val bitmap=GameMapBitmaps.load(this@ReviewEngineService,frame.mapId)
                val job=kotlinx.coroutines.currentCoroutineContext()
                val inference=ServiceLocator.navigationMaps.graph(frame.mapId)?.let {graph->
                    TrackerInferenceBuilder.build(graph,round,rows,points,sightings,scale,frame.throughMs,frame.target,check={job.ensureActive()},includeHistoryCorridor=false)
                }
                TrackingPresentation(game,frame,bitmap,inference)
            }
            if(currentGameId==game && roundAnchor==anchor && machine.phase==Phase.ROUND && AssistRuntime.currentRoleId.value=="tracker") {
                AssistRuntime.trackingPresentation.value=presentation
                refreshDerivedRecords()
            }
        }
    }

    private fun refreshDerivedRecords() {
        val now = SystemClock.elapsedRealtime()
        updateCooldownHud(now)
        updateTrackingPresentation(now)
    }

    private fun identityLease() = com.gooseassist.perception.OwnIdentityLease(identityGameEpoch, roundAnchor, currentGameId)

    private suspend fun readOwnRole(lines: List<OcrLine>, width: Int, height: Int, scene: String,
                            confidence: Float, at: Long, sequence: Long, mapOpen: Boolean, modalBlocked: Boolean) = withContext(Dispatchers.Main.immediate) {
        val lease = identityLease()
        val knownRoles = ServiceLocator.rolesRepository.all().map { it.name to it.id }
        val visible = AssistRuntime.primaryUiVisibility.value.accepts(at)
        val afterAnchor = at >= roundAnchor
        val found = com.gooseassist.detect.OwnRoleReader.read(lines, width, height, knownRoles,
            scene, confidence, machine.phase, mapOpen, modalBlocked, visible && afterAnchor)
            ?: if (scene == "ROLE" && confidence >= .9f && visible) RoleDetector.detect(lines.map { it.text }, knownRoles) else null
        found?.takeIf { it.confidence >= .95 }?.let { role ->
            if (scene == "ROLE") ownRoleSession.assignmentCard(role, at)
            if (!lease.accepts(identityLease(), machine.phase, at) || !AssistRuntime.primaryUiVisibility.value.accepts(at)) return@let
            AssistRuntime.detectedRole.value = role
            if (AssistRuntime.currentRoleId.value != role.roleId) AssistRuntime.setVisionMode(com.gooseassist.roleintel.VisionMode.NORMAL, at)
            AssistRuntime.currentRoleId.value = role.roleId
            ServiceLocator.worldState.setRole(role.roleId)
            if (persistedIdentityEpoch == lease.gameEpoch) lease.gameId?.let { game -> scope.launch(Dispatchers.Main.immediate) {
                if (identityGameEpoch == lease.gameEpoch && persistedIdentityEpoch == lease.gameEpoch && currentGameId == game)
                    repo.fillMyRole(game, role.roleId)
            } }
        }
    }

    private fun synchronizeCompanion() {
        val round = if (machine.phase == Phase.MEETING) machine.meetingCount else machine.meetingCount + 1
        companion.synchronize(roundAnchor, round, machine.phase, AssistRuntime.currentRoleId.value)
    }

    // ---- 通知 ----

    private fun createNotificationChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "对局记录", NotificationManager.IMPORTANCE_LOW)
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification() = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_assist_mark)
        .setContentTitle("对局手记 · 正在记录屏幕")
        .setContentText(if(AssistRuntime.transcriptEnabled.value)"会议转写已开启，点击返回复盘应用" else "本地保存对局，点击返回复盘应用")
        .setOnlyAlertOnce(true)
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        .addAction(0,"结束记录",PendingIntent.getService(this,2,stopIntent(this),PendingIntent.FLAG_IMMUTABLE))
        .setOngoing(true)
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        .build()

    companion object {
        private const val CHANNEL_ID = "review_record"
        private const val NOTIFICATION_ID = 2920

        /** A round with fewer buffered frames has no trajectory worth solving. */
        private const val MIN_BATCH_FRAMES = 20

        /** 采样间隔与基准宽度：识别精度/性能折衷，后续放到设置页 */
        private const val SAMPLE_INTERVAL_MS = 16L
        private const val BASE_WIDTH = 1280
        // 每次慢速识别请求一张新帧；实时阶段与定位由独立快速通道处理。
        private const val OCR_EVERY_N_FRAMES = 1
        /** 视觉模型自动调用间隔：兼顾识别及时性与接口额度 */
        private const val VLM_INTERVAL_MS = 3_000L
        private val OBSERVE_AREAS = com.gooseassist.data.GameAreas.ALL
        private val PLAYER_NUMBER_REGEX = Regex("(\\d{1,2})\\s*号")
        /** 玩家头顶编号通常被 OCR 成独立的「2」「13」，不是「2号」 */
        private val STANDALONE_NUMBER_REGEX = Regex("(?:^|\\s)(\\d{1,2})(?=\\s|$)")
        private val NUMBER_NOISE = listOf("人场", "人数", "秒", "CD", "任务", "进度", "阶段", "分钟", "%", "/", "第 ")
        /** 会议界面直接写明：「7发言中，8请准备」 */
        private val SPEAKER_ORDER_REGEX = Regex("(\\d{1,2})\\s*发言中[，,]?\\s*(\\d{1,2})\\s*请准备")
        /** 公屏自报身份：「安全总监太奶：我是4号位」 */
        private val IDENTITY_CLAIM_REGEX = Regex("^([^：:]{1,10})[：:]\\s*我是\\s*(\\d{1,2})\\s*号位")

        /** Enabled after real announcement frames (8号 x1, 弃票x4) were read on device; low-confidence fields stay unknown. */
        private const val AUTOMATIC_PUBLIC_VOTES = true
        const val ACTION_START = "com.gooseassist.smartreview.action.START"
        const val ACTION_STOP = "com.gooseassist.smartreview.action.STOP"
        const val ACTION_TRANSCRIPT_ENABLE = "com.gooseassist.smartreview.action.TRANSCRIPT_ENABLE"
        const val ACTION_TRANSCRIPT_DISABLE = "com.gooseassist.smartreview.action.TRANSCRIPT_DISABLE"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_DATA = "data"

        fun startIntent(context: Context, resultCode: Int, data: Intent): Intent =
            Intent(context, ReviewEngineService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_DATA, data)

        fun stopIntent(context: Context): Intent =
            Intent(context, ReviewEngineService::class.java).setAction(ACTION_STOP)
    }
}

@Suppress("DEPRECATION")
private fun Intent.parcelableExtraCompat(name: String): Intent? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getParcelableExtra(name, Intent::class.java)
    } else {
        getParcelableExtra(name) as? Intent
    }
