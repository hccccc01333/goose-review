package com.gooseassist.harness.tools

import com.gooseassist.harness.session.AgentSessionProvider
import com.gooseassist.roleintel.*
import org.json.JSONArray
import org.json.JSONObject

class QueryEngineerEventsTool(private val session: AgentSessionProvider): GameTool {
    override val spec=ToolSpec("query_engineer_events","查询工程师本轮/历轮紧急提示、开地图提醒、每次红圈候选及未观察到范围的记录。分别返回提示观察时间、红圈观察时间和未知的实际破坏时刻，保留独立地图/楼层/范围及证据ID；与独立目标位置目击核对，不指认破坏者。",
        JSONObject().put("type","object").put("additionalProperties",false).put("properties",JSONObject()
            .put("round",JSONObject().put("type","integer").put("minimum",1))
            .put("allRounds",JSONObject().put("type","boolean"))
            .put("episodeId",JSONObject().put("type","string"))
            .put("throughMs",JSONObject().put("type","integer").put("minimum",0)))
            .put("required",JSONArray()))
    override suspend fun execute(arguments: JSONObject): ToolResult {
        fun invalid()=ToolResult(spec.name,false,"参数无效，请用单轮与可选截止时间，或allRounds查询整局",JSONObject().put("error","invalid_arguments").toString(),error="invalid_arguments")
        if(arguments.keys().asSequence().any {it !in setOf("round","allRounds","throughMs","episodeId")} ||
            arguments.has("allRounds") && arguments.opt("allRounds") !is Boolean ||
            arguments.has("episodeId") && (arguments.opt("episodeId") !is String || arguments.getString("episodeId").isBlank()))return invalid()
        val all=arguments.optBoolean("allRounds")
        if(all && (arguments.has("round") || arguments.has("throughMs")))return invalid()
        val requested=if(arguments.has("round"))whole(arguments,"round")?.takeIf {it in 1..Int.MAX_VALUE.toLong()}?.toInt() ?: return invalid() else null
        val round=if(all)null else requested ?: session.context().latestRound
        val through=if(arguments.has("throughMs"))whole(arguments,"throughMs")?.takeIf {it>=0} ?: return invalid() else Long.MAX_VALUE
        val episode=arguments.optString("episodeId").takeIf {it.isNotBlank()}
        val events=session.events(null).filter {all || it.round==round && it.offsetMs<=through}
        val rows=RoleIntelAnalysis.entries(events).filter {it.intel.roleId=="engineer" && it.intel.kind==IntelKind.SABOTAGE && it.intel.engineer!=null &&
            (episode==null || it.intel.engineer!!.episodeId==episode)}
        val groups=rows.groupBy {it.event.round to it.intel.engineer!!.episodeId}
        val shown=groups.entries.toList().takeLast(20)
        val historyIds=rows.takeLast(100).map {it.event.id}.toSet()
        val returnedRows=shown.sumOf {(_,values)->values.count {it.event.id in historyIds}}
        fun json(row: IntelEntry)=row.intel.engineer!!.json().put("eventId",row.event.id).put("recordedOffsetMs",row.event.offsetMs)
            .put("origin",row.intel.origin.name).put("hasEvidenceImage",row.intel.image!=null)
        val ids=rows.map {it.event.id}.toSet()
        val links=events.map {it.round}.distinct().flatMap {r->EngineerEvidenceLinks.findings(events,r,through)}.filter {it.evidenceIds.any {id->id in ids}}
        val payload=JSONObject().put("tool",spec.name).put("empty",groups.isEmpty()).put("round",round ?: JSONObject.NULL)
            .put("episodeCount",groups.size).put("recordCount",rows.size).put("returnedEpisodeCount",shown.size)
            .put("returnedRecordCount",returnedRows).put("truncated",shown.size<groups.size || returnedRows<rows.size)
            .put("episodes",JSONArray(shown.map {(key,values)->
                val details=values.filter {it.event.id in historyIds}
                JSONObject().put("round",key.first).put("episodeId",key.second).put("recordCount",values.size)
                    .put("recordsTruncated",details.size<values.size).put("records",JSONArray(details.map(::json)))
                    .put("alert",values.firstOrNull {it.intel.engineer!!.stage==EngineerStage.ALERT_OBSERVED}?.let(::json))
                    .put("latestState",json(values.last()))
                    .put("rangeObservationCount",values.count {it.intel.engineer!!.stage==EngineerStage.RANGE_CANDIDATE})
            }))
            .put("linkCount",links.size).put("linksTruncated",links.size>100).put("links",JSONArray(links.takeLast(100).map {f->
                JSONObject().put("title",f.title).put("detail",f.detail).put("evidenceIds",JSONArray(f.evidenceIds)).put("players",JSONArray(f.players.sorted())).put("source","INFERRED")
            }))
            .put("limits","eventOffsetMs未知。previousClearOffsetMs只表示上一次未见提示的画面，不是破坏实际发生时间的严格下界。红圈与最近可见提示的关联待核对，可能漏过其他触发。rangeWasObserved=false表示没有采到合格范围，不证明游戏没有显示范围。红圈是候选区域，号码目击为独立目标位置，重叠不等于发动破坏。地图配准失败时地图/楼层未知，只保留截图坐标，绝不使用观察者位置补齐。最多返回最近20次事件及合计100条观察明细，截断时缩小到轮次/episodeId；原始记录可用query_role_intel分页。")
        return ToolResult(spec.name,true,"${groups.size}次工程师事件记录，${links.size}条待核对关联",payload.toString(),shown.map {(key,values)->
            Fact("第${key.first}轮 ${key.second}：${values.last().intel.result}",FactSource.INFERRED)
        },groups.isEmpty())
    }
    private fun whole(j: JSONObject,key: String): Long?=(j.opt(key) as? Number)?.let {runCatching {it.toString().toBigDecimal().longValueExact()}.getOrNull()}
}
