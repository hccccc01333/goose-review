package com.gooseassist.harness.tools

import com.gooseassist.harness.session.AgentSessionProvider
import com.gooseassist.roleintel.*
import org.json.JSONArray
import org.json.JSONObject

class QueryScanComparisonTool(private val session: AgentSessionProvider): GameTool {
    override val spec=ToolSpec("query_scan_comparison","列出探测员按轮/可见扫描段和玩家标记使用保存的快照；选择2—6个snapshotEventIds比较区域图样、匿名候选位移或相同号码标签。evidenceCards将候选原图事件ID与附近扫描CD按时刻关联，仅供证据回看。匿名点不认人，缺帧/点消失不判死亡，端点差不是走过的路线。",
        JSONObject().put("type","object").put("additionalProperties",false).put("properties",JSONObject()
            .put("round",JSONObject().put("type","integer").put("minimum",1))
            .put("allRounds",JSONObject().put("type","boolean"))
            .put("throughMs",JSONObject().put("type","integer").put("minimum",0))
            .put("windowId",JSONObject().put("type","string"))
            .put("snapshotEventIds",JSONObject().put("type","array").put("items",JSONObject().put("type","string"))
                .put("description","从snapshots中的稳定snapshotId选择2—6个；也兼容eventId，优先snapshotId避免内存记录落库后的ID变化")
                .put("minItems",2).put("maxItems",6).put("uniqueItems",true))).put("required",JSONArray()))
    override suspend fun execute(arguments: JSONObject): ToolResult {
        fun invalid(message: String)=ToolResult(spec.name,false,message,JSONObject().put("error","invalid_arguments").put("detail",message).toString(),error="invalid_arguments")
        if(arguments.keys().asSequence().any {it !in setOf("round","allRounds","throughMs","windowId","snapshotEventIds")})return invalid("不支持的参数")
        if(arguments.has("allRounds") && arguments.opt("allRounds") !is Boolean)return invalid("allRounds必须是布尔值")
        val all=arguments.optBoolean("allRounds")
        if(all && (arguments.has("round") || arguments.has("throughMs") || arguments.has("snapshotEventIds")))return invalid("整局只列快照；对比需选择同一轮")
        fun whole(key: String)=(arguments.opt(key) as? Number)?.let {runCatching {it.toString().toBigDecimal().longValueExact()}.getOrNull()}
        val requested=if(arguments.has("round"))whole("round")?.takeIf {it in 1..Int.MAX_VALUE.toLong()}?.toInt() ?: return invalid("轮次需为正整数") else null
        val through=if(arguments.has("throughMs"))whole("throughMs")?.takeIf {it>=0} ?: return invalid("截止时间需为非负整数") else Long.MAX_VALUE
        if(arguments.has("windowId") && (arguments.opt("windowId") !is String || arguments.getString("windowId").isBlank()))return invalid("扫描段ID需为非空字符串")
        val window=arguments.optString("windowId").takeIf {it.isNotBlank()}
        val ids=if(arguments.has("snapshotEventIds")) {
            val array=arguments.optJSONArray("snapshotEventIds") ?: return invalid("快照ID需为数组")
            if(array.length() !in 2..6 || (0 until array.length()).any {array.opt(it) !is String || array.getString(it).isBlank()})return invalid("请选择2—6个不同快照ID")
            (0 until array.length()).map {array.getString(it)}.also {if(it.distinct().size!=it.size)return invalid("快照ID重复")}
        }else null
        val events=session.events(null)
        val entries=RoleIntelAnalysis.entries(events)
        val allSamples=ScanComparison.samples(events)
        val selected=ids?.map {id->allSamples.singleOrNull {it.event.id==id || it.snapshotId==id} ?: return invalid("快照不在本局有效扫描记录中：$id")}
        val round=if(all)null else requested ?: selected?.map {it.event.round}?.distinct()?.singleOrNull() ?: session.context().latestRound
        val samples=allSamples.filter {(all || it.event.round==round && it.event.offsetMs<=through) && (window==null || it.windowId==window)}
        if(selected!=null && selected.any {s->samples.none {it.event.id==s.event.id}})return invalid("所选快照超出轮次、扫描段或截止时间")
        val comparisons=if(selected==null)emptyList() else runCatching {ScanComparison.compare(selected)}.getOrElse {return invalid(it.message ?: "无法比较所选快照")}
        val visibleUses=samples.mapNotNull {ScanComparison.declaredUse(it,entries,through)}.toSet()
        val scoped=entries.filter {all || it.event.round==round && it.event.offsetMs<=through}
            .filter {it.intel.roleId in setOf("detector","awaken_detector") && it.intel.scanCapture!=null &&
                (window==null || it.intel.scanCapture!!.windowId==window || it.intel.scanCapture.stage==ScanCaptureStage.USE_DECLARED && it.intel.scanCapture.useId in visibleUses)}
        val groups=samples.groupBy {it.event.round to it.windowId}
        val cardEntries=entries.filter {all || it.event.round==round && it.event.offsetMs<=through}
        val cards=ScanEvidenceCards.build(samples,cardEntries)
        val choices=cards.map {it.choice}
        val shown=samples.takeLast(100)
        fun summary(s: ScanSample)=JSONObject().put("eventId",s.event.id).put("snapshotId",s.snapshotId).put("round",s.event.round).put("offsetMs",s.event.offsetMs)
            .put("windowId",s.windowId).put("useId",ScanComparison.declaredUse(s,entries,through)).put("useEvidence",if(ScanComparison.declaredUse(s,entries,through)==null)"NOT_CONFIRMED" else "PLAYER_DECLARATION")
            .put("markerStyle",s.snapshot.markerStyle.name).put("clearPatternCount",s.snapshot.points.size).put("overlapGroupCount",s.snapshot.overlaps.size)
            .put("origin",s.intel.origin.name).put("hasEvidenceImage",s.intel.image!=null).put("legacyUngrouped",s.capture==null)
        val payload=JSONObject().put("tool",spec.name).put("round",round ?: JSONObject.NULL).put("snapshotCount",samples.size)
            .put("visibleWindowCount",groups.size).put("actualSkillUseCount",JSONObject.NULL)
            .put("playerDeclaredUseCount",scoped.filter {it.intel.origin==IntelOrigin.MANUAL && it.intel.scanCapture!!.stage==ScanCaptureStage.USE_DECLARED}.mapNotNull {it.intel.scanCapture!!.useId}.distinct().size)
            .put("returnedSnapshotCount",shown.size).put("truncated",shown.size<samples.size)
            .put("snapshots",JSONArray(shown.map(::summary)))
            .put("expansionCandidates",JSONArray(choices.takeLast(100).map {it.json()}))
            .put("evidenceCardCount",cards.size).put("evidenceCardsTruncated",cards.size>100)
            .put("evidenceCards",JSONArray(cards.takeLast(100).map {it.json()}))
            .put("selectedSnapshots",JSONArray(selected.orEmpty().sortedBy {it.event.offsetMs}.map(::summary)))
            .put("comparisons",JSONArray(comparisons.map {it.json()}))
            .put("windowStatusRecords",JSONArray(scoped.filter {it.intel.scanCapture!!.stage!=ScanCaptureStage.SNAPSHOT}.takeLast(100).map {
                it.intel.scanCapture!!.json().put("eventId",it.event.id).put("round",it.event.round).put("origin",it.intel.origin.name)
            }))
            .put("limits","windowId是可见反馈分段，不等于成功使用次数。useId是玩家标记，实际施放时刻未知；缺帧后不沿用旧关联，旧记录未伪造使用ID。区域0是未读到该清晰图样，不是0名玩家；重叠点人数未知。匿名对应是多对多候选，最近者不是身份，号码标签也需核对原图。跨轮重置不算移动，任何两点间都没有补画未观测路线。超过100条按轮/扫描段查询或用query_role_intel向前分页。")
        val candidateFacts = choices.takeLast(6).map { choice ->
            val candidate = choice.candidate
            Fact(if (candidate == null) "第${choice.round}轮：本段保存${choice.sampleCount}张，尚未取得稳定展开画面，不报告完整人数"
                else "第${choice.round}轮 ${com.gooseassist.util.TimeFmt.mmss(candidate.event.offsetMs)}：${candidate.snapshot.points.size}个清晰图样；" +
                    candidate.intel.counts.entries.joinToString("、") { "${it.key}${it.value}" } + "。完整人数与匿名点身份未知", FactSource.INFERRED)
        }
        return ToolResult(spec.name,true,"${samples.size}张扫描快照，${groups.size}段可见反馈，${comparisons.size}组对比",payload.toString(),candidateFacts + comparisons.map {
            Fact("第${it.before.event.round}轮 ${it.before.event.offsetMs}至${it.after.event.offsetMs}ms：比较${it.beforePoints.size}和${it.afterPoints.size}个清晰图样；保留重叠与身份歧义",FactSource.INFERRED)
        },samples.isEmpty())
    }
}
