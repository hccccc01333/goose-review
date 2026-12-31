package com.gooseassist.harness.tools

import com.gooseassist.assist.MeetingRecord
import com.gooseassist.assist.MeetingMarkRecord
import com.gooseassist.assist.PublicVoteRecord
import com.gooseassist.assist.RoundEvidenceWindow
import com.gooseassist.assist.RoundEvidenceBriefBuilder
import com.gooseassist.harness.session.AgentSessionProvider
import org.json.JSONArray
import org.json.JSONObject

class QueryMeetingBriefTool(private val session: AgentSessionProvider): GameTool {
    override val spec=ToolSpec("query_meeting_brief","按轮汇总路线采样、号码目击、出刀/尸体、关键技能、最后CD、公布画面票数和玩家修订的公开结果，生成可追溯的本地会议摘要。各类独立限量，CD不挤掉目击；自动票数不确认最终放逐，不判断隐藏身份、死亡或说谎。",
        JSONObject().put("type","object").put("additionalProperties",false).put("properties",JSONObject()
            .put("round",JSONObject().put("type","integer").put("minimum",1))
            .put("throughMs",JSONObject().put("type","integer").put("minimum",0).put("description","行动时间回看截止；排除已知在后续会议产生的记录，未指定则包括已有会议发言")))
            .put("required",JSONArray()))
    override suspend fun execute(arguments: JSONObject): ToolResult {
        fun invalid(message: String)=ToolResult(spec.name,false,message,JSONObject().put("error","invalid_arguments").toString(),error="invalid_arguments")
        if(arguments.keys().asSequence().any {it !in setOf("round","throughMs")})return invalid("不支持的参数")
        fun whole(k: String)=(arguments.opt(k) as? Number)?.let {runCatching {it.toString().toBigDecimal().longValueExact()}.getOrNull()}
        val context=session.context()
        val round=if(arguments.has("round"))whole("round")?.takeIf {it in 1..Int.MAX_VALUE.toLong()}?.toInt() ?: return invalid("round需为正整数") else context.latestRound
        val through=if(arguments.has("throughMs"))whole("throughMs")?.takeIf {it>=0} ?: return invalid("throughMs需为非负整数") else Long.MAX_VALUE
        if(round==null)return ToolResult(spec.name,true,"没有可查询的轮次",JSONObject().put("empty",true).put("availableRounds",JSONArray(context.rounds)).toString(),empty=true)
        val history=session.events(null).filter {it.gameId==context.gameId && it.round in 1..round}
        val events=history.filter {it.round==round}
        val brief=RoundEvidenceBriefBuilder.build(context.gameId,round,events,session.route(round),through)
        val visible=RoundEvidenceWindow(events,context.gameId,round).through(through)
        val meetings=MeetingRecord.history(visible)
        val publicVotes=PublicVoteRecord.history(visible)
        val latestManual=meetings.lastOrNull()
        val observedCounts=PublicVoteRecord.latestCounts(publicVotes)
        val effectiveCounts=latestManual?.record?.voteCounts ?: observedCounts.mapValues { (n, entry) -> entry.record.voteCounts.getValue(n) }
        val observedAbstain=publicVotes.lastOrNull {it.record.abstainCount!=null}
        val effectiveAbstain=if(latestManual!=null)latestManual.record.abstainCount else observedAbstain?.record?.abstainCount
        val marks=context.gameId?.let { id ->
            MeetingMarkRecord.latest(history.filter {it.round<round}+visible,id).values.sortedBy {it.record.number}
        }.orEmpty()
        val payload=brief.json().put("tool",spec.name).put("availableRounds",JSONArray(context.rounds))
            .put("meetingRecordCount",meetings.size)
            .put("publicVoteObservationCount",publicVotes.size)
            .put("publicVoteObservations",JSONArray(publicVotes.map {it.queryJson()}))
            .put("effectivePublicVoteCounts",JSONObject(effectiveCounts.mapKeys {it.key.toString()}))
            .put("effectivePublicVoteSource",if(latestManual!=null)"PLAYER_CLAIM" else "OBSERVED")
            .put("effectiveAbstainCount",effectiveAbstain ?: JSONObject.NULL)
            .put("effectiveAbstainEvidenceId",if(effectiveAbstain==null)JSONObject.NULL else latestManual?.event?.id ?: observedAbstain!!.event.id)
            .put("effectivePublicVoteEvidence",JSONArray().apply { effectiveCounts.keys.sorted().forEach { n ->
                put(JSONObject().put("player",n).put("eventId",latestManual?.event?.id ?: observedCounts.getValue(n).event.id))
            } })
            .put("activePlayerMarkCount",marks.count {it.record.label!=null})
            .put("playerMarks",JSONArray().apply { marks.forEach {(event,record)->
                put(record.json().put("eventId",event.id).put("round",event.round).put("offsetMs",event.offsetMs)
                    .put("active",record.label!=null).put("evidenceSource","PLAYER_CLAIM"))
            } })
            .put("meetingRecords",JSONArray().apply { meetings.forEach {(event,record)->
                put(record.json().put("eventId",event.id).put("round",event.round).put("offsetMs",event.offsetMs)
                    .put("recordedAtWallClock",event.wallClock))
            } })
            .put("meetingLimits","meetingRecords是玩家录入/修订的公开结果，优先于同轮自动票数；publicVoteObservations是公布画面的正面读数，OBSERVED，只覆盖明确读到的字段。未读到不等于0，弃票数不是某号玩家票数，自动票数不确认最终放逐。每个有效票数字段保留来源事件，不推断谁投了谁、隐藏身份或存活。")
        return ToolResult(spec.name,true,"第${round}轮会议摘要：${brief.counts["recordedPlayerCount"]}个号码有目击记录，${brief.counts["skillEvidenceCount"]}项关键技能证据，${meetings.size}条公开结果",payload.toString(),
            brief.sections.flatMap {it.lines.take(5)}.map {Fact(it.text,it.source)},brief.empty)
    }
}
