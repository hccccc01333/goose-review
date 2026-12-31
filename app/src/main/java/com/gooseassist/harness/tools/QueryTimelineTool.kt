package com.gooseassist.harness.tools

import com.gooseassist.assist.EncounterEventKind
import com.gooseassist.assist.EncounterNote
import com.gooseassist.harness.events.GameEvent
import com.gooseassist.harness.events.GameEventKind
import com.gooseassist.harness.session.AgentSessionProvider
import com.gooseassist.util.TimeFmt
import org.json.JSONArray
import org.json.JSONObject

/** 查询某一回合的结构化事件：开会、发现尸体、相遇、技能记录等。 */
class QueryTimelineTool(private val session: AgentSessionProvider) : GameTool {

    override val spec = ToolSpec(
        name = "query_timeline",
        description = "查询某一回合的事件时间轴：会议、尸体、相遇、发言与技能记录。用于回答“这一轮发生了什么”“我什么时候遇到谁”。",
        parameters = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put("kind", JSONObject().put("type", "string").put("enum", JSONArray(listOf("encounter", "body", "kill")))
                        .put("description", "只查看相遇、尸体或本人出刀；不填则查看全部事件。"))
                    .put(
                        "round",
                        JSONObject()
                            .put("type", "integer")
                            .put("description", "回合序号，从 1 开始。不填则查询最近一回合。"),
                    )
                    .put(
                        "limit",
                        JSONObject()
                            .put("type", "integer")
                            .put("description", "最多返回多少条，默认 60，最大 120。"),
                    ),
            )
            .put("required", JSONArray()),
    )

    override suspend fun execute(arguments: JSONObject): ToolResult {
        val context = session.context()
        val requested = arguments.optInt("round", 0).takeIf { it > 0 }
        val round = requested ?: context.latestRound
            ?: return emptyResult("本局还没有可查询的回合", context.rounds)
        val kind = if (arguments.has("kind")) arguments.opt("kind") as? String else null
        if (arguments.has("kind") && kind !in setOf("encounter", "body", "kill")) return ToolResult(spec.name, false,
            "记录类型无效", JSONObject().put("error", "invalid_kind").toString(), error = "invalid_kind")
        val roundEvents = session.events(round)
            .filter { it.note.isNotBlank() || it.kind != GameEventKind.OBSERVATION }
            // 原始坐标点由 query_route 负责，避免时间轴被高频位置事件淹没。
            .filterNot { it.note.startsWith("【位置】") }
            .sortedWith(compareBy<GameEvent> { it.offsetMs }.thenBy { it.id })
        val all = roundEvents.filter { event -> when (kind) {
            "encounter" -> event.kind == GameEventKind.ENCOUNTER
            "body" -> event.kind == GameEventKind.BODY_FOUND
            "kill" -> event.note.startsWith("【出刀】")
            else -> true
        } }
        if (all.isEmpty()) {
            val label = when (kind) { "encounter" -> "相遇"; "body" -> "尸体"; "kill" -> "本人出刀"; else -> "时间轴" }
            return emptyResult("第 $round 轮暂无已保存的${label}记录", context.rounds)
        }
        val limit = arguments.optInt("limit", 60).coerceIn(1, 120)
        val shown = all.take(limit)
        val encounters = all.mapNotNull { event ->
            val note = EncounterNote.parse(event.note) ?: return@mapNotNull null
            if (note.kind == EncounterEventKind.MET) event to note else null
        }
        val resolvedEncounters = encounters.map { (event, note) ->
            val player = note.players.singleOrNull()
            EncounterView(
                event = event,
                note = note,
                resolved = player?.let { resolveUncertainArea(event, it, note.area, roundEvents) },
            )
        }
        val payload = JSONObject()
            .put("tool", spec.name)
            .put("empty", false)
            .put("round", round)
            .put("kind", kind ?: "all")
            .put("availableRounds", JSONArray(context.rounds))
            .put("total", all.size)
            .put("returned", shown.size)
            .put("truncated", all.size > shown.size)
            .put("source", "local_events")
            .put("encounterCount", encounters.size)
            .put(
                "encounters",
                JSONArray().apply {
                    resolvedEncounters.forEach { view ->
                        put(
                            JSONObject()
                                .put("at", TimeFmt.mmss(view.event.offsetMs))
                                .put("players", JSONArray(view.note.players))
                                .put("area", view.note.area)
                                .put("resolvedArea", view.resolved?.area ?: JSONObject.NULL)
                                .put(
                                    "resolvedBy",
                                    view.resolved?.let {
                                        "${evidenceLabel(it.evidence)} ${TimeFmt.mmss(it.evidence.offsetMs)}"
                                    } ?: JSONObject.NULL,
                                )
                                .put(
                                    "resolution",
                                    if (view.resolved != null) "inferred_from_later_evidence" else JSONObject.NULL,
                                ),
                        )
                    }
                },
            )
            .put(
                "events",
                JSONArray().apply {
                    shown.forEach { event ->
                        put(
                            JSONObject()
                                .put("at", TimeFmt.mmss(event.offsetMs))
                                .put("type", event.kind.label)
                                .put("note", event.note),
                        )
                    }
                },
            )
            .put(
                "note",
                "事件来自本机识别与记录，只代表本机可见信息。encounterCount 是确定性计数，回答数量时直接引用它。" +
                    "resolvedArea 是根据后续出刀/尸体证据的推断，原始 area 不改写。",
            )
        val endMs = all.last().offsetMs
        val summary = buildString {
            append("第 $round 回合：${all.size} 条记录（${TimeFmt.mmss(all.first().offsetMs)}–${TimeFmt.mmss(endMs)}）")
            if (encounters.isNotEmpty()) append("，${encounters.size} 次相遇")
        }
        return ToolResult(
            toolName = spec.name,
            ok = true,
            summary = summary,
            contentJson = payload.toString(),
            facts = buildList {
                if (encounters.isNotEmpty()) {
                    add(Fact("第 $round 回合共记录到 ${encounters.size} 次相遇", FactSource.OBSERVED))
                }
                resolvedEncounters.forEach { view ->
                    val resolved = view.resolved ?: return@forEach
                    val player = view.note.players.singleOrNull() ?: return@forEach
                    add(
                        Fact(
                            "${TimeFmt.mmss(view.event.offsetMs)} $player 相遇位置待确认；" +
                                "${TimeFmt.mmss(resolved.evidence.offsetMs)} ${evidenceLabel(resolved.evidence)}" +
                                "显示在 ${resolved.area}（推断）",
                            FactSource.INFERRED,
                        ),
                    )
                }
                addAll(
                    shown.take(20).map {
                        Fact(
                            statement = "${TimeFmt.mmss(it.offsetMs)} ${it.kind.label} ${it.note.substringBefore('\n')}",
                            source = it.source,
                        )
                    },
                )
            },
            empty = false,
        )
    }

    private data class ResolvedArea(val area: String, val evidence: GameEvent)

    private data class EncounterView(
        val event: GameEvent,
        val note: EncounterNote,
        val resolved: ResolvedArea?,
    )

    /**
     * 只在后续有明确出刀/尸体证据时补全待确认区域，并标记为 inferred；
     * 不修改原始事件，避免把推断写成观察事实。
     */
    private fun resolveUncertainArea(
        encounter: GameEvent,
        player: String,
        rawArea: String,
        all: List<GameEvent>,
    ): ResolvedArea? {
        if (rawArea != "目标位置待确认" && rawArea != "未知区域") return null
        val number = player.substringBefore('·').trim()
        if (!number.endsWith("号")) return null
        return all.asSequence()
            .filter { it.offsetMs > encounter.offsetMs && it.offsetMs - encounter.offsetMs <= 30_000 }
            .sortedBy { it.offsetMs }
            .mapNotNull { event ->
                val text = event.note.substringBefore('\n')
                val prefix = when {
                    text.startsWith("【出刀】") -> "【出刀】"
                    text.startsWith("【尸体】") -> "【尸体】"
                    else -> return@mapNotNull null
                }
                val rest = text.removePrefix(prefix)
                if (!rest.startsWith(number)) return@mapNotNull null
                val next = rest.getOrNull(number.length)
                if (next != null && next !in " ·尸（:") return@mapNotNull null
                val area = text.split(" · ").getOrNull(1)?.trim()
                    ?.takeIf { it.isNotEmpty() && it != "未知区域" }
                    ?: return@mapNotNull null
                ResolvedArea(area, event)
            }
            .firstOrNull()
    }

    private fun evidenceLabel(event: GameEvent): String {
        val text = event.note.substringBefore('\n')
        if (!text.startsWith("【")) return event.kind.label
        return text.substringAfter("【").substringBefore("】").ifBlank { event.kind.label }
    }

    private fun emptyResult(reason: String, rounds: List<Int>) = ToolResult(
        toolName = spec.name,
        ok = true,
        summary = reason,
        contentJson = JSONObject()
            .put("tool", spec.name)
            .put("empty", true)
            .put("reason", reason)
            .put("availableRounds", JSONArray(rounds))
            .toString(),
        empty = true,
    )
}
