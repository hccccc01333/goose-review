package com.gooseassist.game.goose

import com.gooseassist.detect.Phase
import com.gooseassist.harness.events.GameEvent
import com.gooseassist.harness.events.GameEventKind
import com.gooseassist.roleintel.*
import com.gooseassist.util.TimeFmt

data class CompanionCue(val key: String, val text: String, val action: String? = null)
data class CompanionScan(val current: ScanSample, val previous: ScanSample?)
data class CompanionPresentation(val cues: List<CompanionCue> = emptyList(), val scan: CompanionScan? = null)

/** Event-driven, local companion. Nothing polls a model or requires a query to reveal its result.
 * The round anchor is a monotonic session lease, independent of asynchronous Room game creation.
 */
class GooseCompanion {
    private var anchor = Long.MIN_VALUE
    private var round = 0
    private var role: String? = null
    private var phase = Phase.IDLE
    private var revision = 0
    private val scanEntries = mutableListOf<IntelEntry>()
    private var scan: CompanionScan? = null
    private var scanDisplayStartedAt: Long? = null
    private var engineerAlert: EngineerEvidence? = null
    private var engineerSavedAt = Long.MIN_VALUE

    @Synchronized fun synchronize(nextAnchor: Long, nextRound: Int, nextPhase: Phase, nextRole: String?) {
        if (anchor != nextAnchor || round != nextRound || role != nextRole || phase != nextPhase) {
            scanEntries.clear(); scan = null; scanDisplayStartedAt = null
            engineerAlert = null; engineerSavedAt = Long.MIN_VALUE
        }
        anchor = nextAnchor; round = nextRound; role = nextRole; phase = nextPhase
    }

    @Synchronized fun observe(intel: RoleIntel, sourceAt: Long) {
        if (phase != Phase.ROUND || role == null || intel.roleId != role || sourceAt < anchor) return
        val at = sourceAt - anchor
        intel.engineer?.let { evidence ->
            when (evidence.stage) {
                EngineerStage.ALERT_OBSERVED -> { engineerAlert = evidence; engineerSavedAt = Long.MIN_VALUE }
                EngineerStage.RANGE_CANDIDATE -> { engineerAlert = null; engineerSavedAt = sourceAt }
                EngineerStage.CLOSED -> engineerAlert = null
            }
        }
        if (role !in setOf("detector", "awaken_detector") || intel.kind != IntelKind.SCAN) return
        val event = GameEvent("companion-${++revision}", anchor, GameEventKind.MANUAL_NOTE, round, at, at, intel.note())
        scanEntries += IntelEntry(event, intel)
        if (scanEntries.size > 160) scanEntries.removeAt(0)
        val samples = scanEntries.filter { it.intel.localScan != null }.map { ScanSample(it.event, it.intel) }
        // A lone maximum, an interrupted reveal or a partial first frame does not become an automatic result.
        val supported = ScanWindowSelection.choose(samples, scanEntries)
            .filter { it.status == "STABLE_PEAK_CANDIDATE" && it.candidate != null }
            .sortedBy { it.candidate!!.event.offsetMs }
        val current = supported.lastOrNull()?.candidate ?: return
        if (current.snapshotId == scan?.current?.snapshotId) return
        val previous = supported.dropLast(1).lastOrNull()?.candidate
        scan = CompanionScan(current, previous)
        scanDisplayStartedAt = null
    }

    @Synchronized fun presentation(now: Long, mapOpen: Boolean): CompanionPresentation {
        if (phase != Phase.ROUND) return CompanionPresentation()
        val cues = buildList {
            if (role == null && now - anchor >= 1500) add(CompanionCue("role", "本局角色尚未确认 · 角色提醒暂未启用"))
            engineerAlert?.let {
                add(CompanionCue(it.episodeId, if (mapOpen) "正在识别地图红圈" else "紧急任务 · 请手动打开地图", if (mapOpen) null else "map"))
            }
            if (engineerSavedAt != Long.MIN_VALUE && now >= engineerSavedAt && now - engineerSavedAt <= 5000)
                add(CompanionCue("engineer-saved", "工程师红圈已保存 · 本轮可回看"))
        }
        // Capture time is not display time: a player can keep the game's map open for a long time.
        // The lease starts only on the first eligible presentation, and never restarts for this candidate.
        val preview = scan?.takeIf { !mapOpen }?.takeIf {
            val started = scanDisplayStartedAt ?: now.also { scanDisplayStartedAt = it }
            now >= started && now - started <= 12000
        }
        return CompanionPresentation(cues, preview)
    }

    companion object {
        fun scanCaption(scan: CompanionScan): String {
            val a = scan.previous
            val b = scan.current
            return if (a == null) "${TimeFmt.mmss(b.event.offsetMs)} · ${b.snapshot.points.size}个清晰图样"
            else "${TimeFmt.mmss(a.event.offsetMs)} → ${TimeFmt.mmss(b.event.offsetMs)} · 候选变化"
        }
    }
}
