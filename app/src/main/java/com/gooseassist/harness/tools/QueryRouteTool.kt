package com.gooseassist.harness.tools

import com.gooseassist.harness.events.GameEventKind
import com.gooseassist.harness.session.AgentSessionProvider
import com.gooseassist.util.TimeFmt
import org.json.JSONArray
import org.json.JSONObject

/** Query sampled route evidence, never fill an unobserved interval with invented dwell. */
class QueryRouteTool(private val session: AgentSessionProvider) : GameTool {
    override val spec=ToolSpec("query_route",
        "查询本机某轮的区域采样起止、采样跨度和定位分段；真实进入/离开与停留时长未知。完整计数独立于明细分页，空档不归入任何房间。",
        JSONObject().put("type","object").put("additionalProperties",false).put("properties",JSONObject()
            .put("round",integer(1).put("description","轮次，默认最近一轮"))
            .put("throughMs",integer(0).put("description","轮内采样截止毫秒；不读取之后的路线点"))
            .put("segmentOffset",integer(0).put("description","明细分页起点，默认0；沿用相同round和throughMs"))
            .put("limit",integer(1).put("maximum",100).put("description","每页1—100段，默认60")))
            .put("required",JSONArray()))
    override suspend fun execute(arguments: JSONObject): ToolResult {
        fun invalid(message: String)=ToolResult(spec.name,false,message,JSONObject().put("error","invalid_arguments").put("detail",message).toString(),error="invalid_arguments")
        if(arguments.keys().asSequence().any {it !in setOf("round","throughMs","segmentOffset","limit")})return invalid("不支持的参数")
        fun whole(key: String)=(arguments.opt(key) as? Number)?.let {runCatching {it.toString().toBigDecimal().longValueExact()}.getOrNull()}
        val context=session.context()
        val round=if(arguments.has("round"))whole("round")?.takeIf {it in 1..Int.MAX_VALUE.toLong()}?.toInt() ?: return invalid("round需为正整数") else context.latestRound
        val through=if(arguments.has("throughMs"))whole("throughMs")?.takeIf {it>=0} ?: return invalid("throughMs需为非负整数") else Long.MAX_VALUE
        val offset=if(arguments.has("segmentOffset"))whole("segmentOffset")?.takeIf {it in 0..Int.MAX_VALUE.toLong()}?.toInt() ?: return invalid("segmentOffset需为非负整数") else 0
        val limit=if(arguments.has("limit"))whole("limit")?.takeIf {it in 1..100}?.toInt() ?: return invalid("limit需为1—100整数") else 60
        if(round==null)return ToolResult(spec.name,true,"本局还没有可查询的回合",JSONObject().put("tool",spec.name).put("empty",true).put("availableRounds",JSONArray(context.rounds)).toString(),empty=true)
        val meeting=session.events(round).filter {it.gameId==context.gameId && it.round==round && it.kind==GameEventKind.MEETING_START && it.offsetMs>=0}.minOfOrNull {it.offsetMs}
        val end=minOf(through,meeting ?: Long.MAX_VALUE)
        val points=session.route(round).filter {it.round==round && it.offsetMs<=end}
        val analysis=RouteSummarizer.analyze(points);val all=analysis.segments
        if(offset>all.size)return invalid("分页起点超出当前范围，请保持轮次和截止时间或从0重新查询")
        val shown=all.drop(offset).take(limit)
        val rooms=all.map {it.room}.filter {it!="区域未确认"}.distinct()
        fun json(s: RouteSegment,index: Int)=JSONObject().put("segmentIndex",index).put("room",s.room)
            .put("start",TimeFmt.mmss(s.startMs)).put("end",TimeFmt.mmss(s.endMs))
            .put("startMs",s.startMs).put("endMs",s.endMs).put("sampledSpanMs",s.durationMs)
            .put("points",s.points).put("continuityGroup",s.continuityGroup).put("breakBefore",JSONArray(s.breakBefore.sorted()))
            .put("actualEntryMs",JSONObject.NULL).put("actualExitMs",JSONObject.NULL).put("actualDwellMs",JSONObject.NULL)
        val longest=all.withIndex().filter {it.value.durationMs>0}.maxByOrNull {it.value.durationMs}
        val payload=JSONObject().put("tool",spec.name).put("round",round).put("empty",all.isEmpty())
            .put("mapIds",JSONArray(points.map {it.mapId}.distinct()))
            .put("unlabeledSegmentCount",all.count {it.room=="区域未确认"})
            .put("availableRounds",JSONArray(context.rounds)).put("throughMs",if(through==Long.MAX_VALUE)JSONObject.NULL else through)
            .put("actionEndMs",meeting?.takeIf {it<=through} ?: JSONObject.NULL)
            .put("rawPointCount",analysis.rawPointCount).put("pointCount",analysis.usablePointCount)
            .put("rejectedPointCount",analysis.rejectedPointCount).put("duplicatePointCount",analysis.duplicatePointCount)
            .put("segmentCount",all.size).put("returnedSegmentCount",shown.size).put("segmentOffset",offset)
            .put("truncated",shown.size<all.size).put("hasMore",offset+shown.size<all.size)
            .put("nextSegmentOffset",if(offset+shown.size<all.size)offset+shown.size else JSONObject.NULL)
            .put("distinctRooms",JSONArray(rooms)).put("gapCount",analysis.breaks.size)
            .put("segments",JSONArray(shown.mapIndexed {i,s->json(s,offset+i)}))
            .put("longestSampleSpan",longest?.let {json(it.value,it.index)} ?: JSONObject.NULL)
            .put("longestDwell",JSONObject.NULL).put("actualDwellMs",JSONObject.NULL)
            .put("roomSampleTotals",JSONArray(all.groupBy {it.room}.map {(room,rows)->JSONObject().put("room",room)
                .put("sampledSpanMs",rows.sumOf {it.durationMs}).put("segments",rows.size).put("points",rows.sumOf {it.points}).put("actualDwellMs",JSONObject.NULL)}))
            .put("gapDetailsTruncated",analysis.breaks.size>100)
            .put("gaps",JSONArray(analysis.breaks.take(100).map {gap->JSONObject().put("fromMs",gap.fromMs).put("toMs",gap.toMs)
                .put("intervalBetweenSamplesMs",if(gap.fromRound==gap.toRound && gap.toMs>=gap.fromMs)gap.toMs-gap.fromMs else JSONObject.NULL)
                .put("reasons",JSONArray(gap.reasons.sorted()))}))
            .put("source","local_route_samples")
            .put("note","start/end是采样边界，不是实际进出时刻；sampledSpanMs和roomSampleTotals只描述同房间且连续受支持的采样跨度，不等于确定停留。单点跨度0不代表停留0秒。分段、运动参考变化、超过300ms、无效/歧义点或时钟异常都会断开；不把地道/失定位间隔归到前后房间。longestDwell与actualDwellMs未知。segmentCount、distinctRooms、最长采样及区域合计覆盖完整筛选范围，不随分页变化；分页需沿用轮次与截止时间。")
        val summary=if(all.isEmpty())"第 $round 回合没有可靠的路线采样" else "第 $round 回合有${all.size}段采样、${rooms.size}个已核定区域、${analysis.breaks.size}处分段；未核定房间与真实停留时长保持未知"
        return ToolResult(spec.name,true,summary,payload.toString(),shown.map {s->
            Fact("第${round}轮 ${s.room} · 采样 ${sampleClock(s.startMs)}—${sampleClock(s.endMs)}（实际进出与停留未知）",FactSource.OBSERVED)
        },all.isEmpty())
    }
    private fun sampleClock(ms: Long) = TimeFmt.mmss(ms) + "." + (ms % 1000).toString().padStart(3, '0')
    private fun integer(min: Long)=JSONObject().put("type","integer").put("minimum",min)
}
