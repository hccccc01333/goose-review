package com.gooseassist.harness.tools

import com.gooseassist.assist.*
import com.gooseassist.harness.session.AgentSessionProvider
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

class QueryTrackerRouteTool(private val session: AgentSessionProvider,
    private val loadGraph: (String)->com.gooseassist.roleintel.WalkGraph? = {ServiceLocator.navigationMaps.graph(it)}): GameTool {
    override val spec=ToolSpec("query_tracker_route","结合已绑定号码的跟踪方位、实际步行格网、目标目击和假设速度上限，反推可能经过的范围。保留分支；示例不是已确认真实路线。默认最近一次标记。",
        JSONObject().put("type","object").put("additionalProperties",false).put("properties",JSONObject()
            .put("round",JSONObject().put("type","integer").put("minimum",1))
            .put("player",JSONObject().put("type","integer").put("minimum",1).put("maximum",15))
            .put("fromMs",JSONObject().put("type","integer").put("minimum",0))
            .put("throughMs",JSONObject().put("type","integer").put("minimum",0))
            .put("maxSpeedWorld",JSONObject().put("type","number").put("exclusiveMinimum",0).put("maximum",100).put("description","普通步行速度上限假设，客户端世界单位/秒；默认8，未核验本房间速度"))))
    override suspend fun execute(arguments: JSONObject): ToolResult {
        fun invalid()=ToolResult(spec.name,false,"请提供有效轮次、号码、时间范围和速度上限","{}",error="invalid_arguments")
        if(arguments.keys().asSequence().any {it !in setOf("round","player","fromMs","throughMs","maxSpeedWorld")})return invalid()
        for(key in listOf("round","player","fromMs","throughMs"))if(arguments.has(key)) {
            val number=arguments.opt(key) as? Number ?: return invalid()
            val value=number.toDouble()
            if(!value.isFinite() || value!=number.toLong().toDouble() || number.toLong()<0 ||
                key=="round" && number.toLong() !in 1..Int.MAX_VALUE.toLong() || key=="player" && number.toLong() !in 1..15)return invalid()
        }
        if(arguments.has("maxSpeedWorld") && arguments.opt("maxSpeedWorld") !is Number)return invalid()
        val round=arguments.optInt("round",0).takeIf {it>0} ?: session.context().latestRound
        val speed=arguments.optDouble("maxSpeedWorld",TrackerInferenceBuilder.DEFAULT_SPEED.toDouble()).toFloat()
        val from=arguments.optLong("fromMs",0);val through=arguments.optLong("throughMs",Long.MAX_VALUE)
        val player=if(arguments.has("player"))arguments.optInt("player",0) else null
        if(round==null || speed<=0 || speed>100 || !speed.isFinite() || from<0 || through<from || player!=null && player !in 1..15)
            return invalid()
        val sessionEvents=session.events(round)
        val events=sessionEvents.mapIndexed {i,e->RoundEvent(e.id.substringAfterLast(':').toLongOrNull() ?: -(i+1L),EventType.OBSERVE,e.round,e.offsetMs,e.wallClock,e.note)}
        val eventIds=events.zip(sessionEvents).associate {(local,event)->"event:${local.id}" to event.id}
        val points=session.route(round)
        val navigation=session.navigationEvidence()
        val map=GameMaps.forRound(points)?.id
        val inference=withContext(Dispatchers.Default) {
            val job=currentCoroutineContext()
            map?.let(loadGraph)?.let {graph->
                TrackerInferenceBuilder.build(graph,round,events,points,navigation.sightings,navigation.scale,throughMs=through,target=player,maxSpeed=speed,fromMs=from,check={job.ensureActive()})
            }
        }
        if(inference==null)return ToolResult(spec.name,true,"缺少同轮地图定位、已确认标记或按目标颜色核对的方位",JSONObject().put("status","INSUFFICIENT_EVIDENCE").toString(),empty=true)
        val r=inference.result;val graph=inference.graph
        val shown=r.frames.takeLast(100)
        val payload=JSONObject().put("status",r.status).put("source","INFERRED").put("player",inference.target).put("round",round)
            .put("mapId",map).put("throughMs",inference.throughMs).put("markMs",inference.markMs).put("maxSpeedWorldAssumption",speed)
            .put("halfAngleDegreesAssumption",15).put("originErrorWorldAssumption",.5).put("gridStepWorld",graph.cellSize)
            .put("evidenceCount",r.inputCount).put("gapCount",inference.gapCount).put("corridorCellCount",r.corridor.cardinality())
            .put("conflictAtMs",r.conflictAtMs).put("sampleCount",r.frames.size).put("returnedSampleCount",shown.size)
            .put("sampleSummaryTruncated",r.frames.size>shown.size).put("frames",JSONArray().apply {shown.forEach {f->
                val areas=linkedSetOf<String>();var node=f.possible.nextSetBit(0)
                while(node>=0) {areas+=GameMaps.area(graph.grid.mapId,graph.referenceX[node],graph.referenceY[node]) ?: "区域未确认";node=f.possible.nextSetBit(node+1)}
                put(JSONObject().put("offsetMs",f.offsetMs).put("candidateCells",f.possible.cardinality()).put("hasTargetSighting",f.hasSighting)
                    .put("possibleAreas",JSONArray(areas)).put("sourceKeys",JSONArray(f.sourceIds))
                    .put("evidenceIds",JSONArray(f.sourceIds.mapNotNull {eventIds[it]})))
            }})
            .put("limits","离散静态步行模型，速度与角度容差是假设，非概率。动态门、通风口、传送及其他特殊移动未建模。不相容时不生成强行穿墙的路线；遮挡期间只能推断可达范围，不能补造观测。后续目击可反向收窄早期候选；多格/分支保持不确定，单格也不证明连续真实路线唯一。")
        return ToolResult(spec.name,true,inference.caption,payload.toString(),listOf(Fact(inference.caption,FactSource.INFERRED)),empty=r.frames.isEmpty())
    }
}
