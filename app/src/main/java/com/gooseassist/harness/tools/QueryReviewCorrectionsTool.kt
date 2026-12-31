package com.gooseassist.harness.tools

import com.gooseassist.harness.session.AgentSessionProvider
import com.gooseassist.review.*
import org.json.JSONArray
import org.json.JSONObject

/** Paths and source images are local-only; Agent sees bounded claims and immutable source references. */
fun reviewAssertion(c: ReviewCorrection)=JSONObject().put("id",c.id).put("revisionOf",c.revisionOf ?: JSONObject.NULL)
    .put("sourceKey",c.source.sourceKey).put("sourceDigest",c.source.sourceDigest).put("gameId",c.source.gameId)
    .put("domain",c.source.domain.name).put("round",c.source.round).put("offsetMs",c.source.offsetMs)
    .put("originalSummary",c.source.title()).put("expected",c.expected.json()).put("action",c.action.name)
    .put("finding",c.finding.name).put("reason",c.reason).put("basis",c.basis.name).put("authoredAt",c.authoredAt)
    .put("source","PLAYER_CLAIM").put("retrospective",true).put("hasImageReference",c.source.image!=null)

private fun reviewFact(c: ReviewCorrection)=Fact(buildString {
    append("第${c.source.round}轮 ${c.source.offsetMs}ms · 原识别：${c.source.title()}；")
    if(c.action==ReviewAction.RETRACT)append("已撤销该人工修正") else {
        append("人工复核：${c.finding.label}")
        c.expected.number?.let {append("，修正为${it}号")}
        c.expected.position?.let {append("，坐标${it.x},${it.y}（${it.mapId}）")}
        c.expected.skillResult?.let {append("，结果：$it")}
    }
    append("；${c.reason}；${c.basis.label}（事后记录）")
},FactSource.PLAYER_CLAIM)

class QueryReviewCorrectionsTool(private val session: AgentSessionProvider): GameTool {
    override val spec=ToolSpec("query_review_corrections","查询本局玩家纠错、原识别摘要与修订历史。保留PLAYER_CLAIM来源；人工修正不改写原始事件、路线或技能状态。通过sourceKey在本地纠错页查证。",
        JSONObject().put("type","object").put("additionalProperties",false).put("properties",JSONObject()
            .put("round",JSONObject().put("type","integer").put("minimum",1))
            .put("sourceKey",JSONObject().put("type","string").put("description","精确查询某条源记录，包含旧版本与撤销"))
            .put("limit",JSONObject().put("type","integer").put("minimum",1).put("maximum",100))
            .put("beforeRevisionId",JSONObject().put("type","string").put("description","用nextBeforeRevisionId向前翻页，保持其他参数不变"))))
    override suspend fun execute(arguments: JSONObject): ToolResult {
        fun invalid(s: String)=ToolResult(spec.name,false,s,JSONObject().put("error",s).toString(),error="invalid_arguments")
        if(arguments.keys().asSequence().any {it !in setOf("round","sourceKey","limit","beforeRevisionId")})return invalid("存在不支持的参数")
        fun integer(k: String,min: Long,max: Long): Long? {
            val value=arguments.opt(k) as? Number ?: return null
            val d=value.toDouble();return value.toLong().takeIf {d.isFinite() && d==it.toDouble() && it in min..max}
        }
        val round=if(arguments.has("round"))integer("round",1,Int.MAX_VALUE.toLong())?.toInt() ?: return invalid("round必须为正整数") else null
        val limit=if(arguments.has("limit"))integer("limit",1,100)?.toInt() ?: return invalid("limit必须为1—100") else 50
        val key=if(arguments.has("sourceKey"))(arguments.opt("sourceKey") as? String)?.takeIf {it.isNotBlank()} ?: return invalid("sourceKey不能为空") else null
        val before=if(arguments.has("beforeRevisionId"))(arguments.opt("beforeRevisionId") as? String)?.takeIf {it.isNotBlank()} ?: return invalid("beforeRevisionId不能为空") else null
        val context=session.context();val ledger=session.reviewCorrections()
        val all=ledger.revisions.filter {it.source.gameId==context.gameId && (round==null || it.source.round==round) && (key==null || it.source.sourceKey==key)}
        val end=before?.let {id->all.indexOfFirst {it.id==id}} ?: all.size
        if(end<0)return invalid("分页起点不在当前筛选结果内")
        val start=maxOf(0,end-limit);val shown=all.subList(start,end)
        val payload=JSONObject().put("tool",spec.name).put("revisionCount",all.size).put("returnedCount",shown.size)
            .put("integrityErrors",JSONArray(ledger.errors)).put("history",JSONArray(shown.map(::reviewAssertion)))
            .put("activeRevisionIds",JSONArray(shown.filter {c->ledger.heads[c.source.sourceKey]?.id==c.id && c.action==ReviewAction.CORRECT}.map {it.id}))
            .put("truncated",start>0).put("nextBeforeRevisionId",if(start>0)shown.first().id else JSONObject.NULL)
            .put("limits","这是赛中/赛后人工复核，不是事件发生当时已知的事实；authoredAt与来源offsetMs不同。误报修正不得继续作为正面证据；存在争议应同时说明原识别和人工意见。原始自动记录没有被覆盖。")
        return ToolResult(spec.name,ledger.writable,"${all.size}个纠错版本",payload.toString(),facts=shown.map(::reviewFact),empty=all.isEmpty(),error=if(ledger.writable)null else "review_integrity_error")
    }
}

/** Add known player disputes to every game-data tool result, including queries using the old or corrected number. */
class ReviewAwareTool(private val delegate: GameTool,private val session: AgentSessionProvider): GameTool {
    override val spec get()=delegate.spec
    override suspend fun execute(arguments: JSONObject): ToolResult {
        val result=delegate.execute(arguments);if(!result.ok)return result
        val context=session.context();val ledger=session.reviewCorrections()
        val payload=runCatching {JSONObject(result.contentJson)}.getOrNull() ?: return result
        val round=if(!payload.isNull("round"))payload.optInt("round").takeIf {it>0} else null
        val through=if(!payload.isNull("throughMs"))payload.optLong("throughMs",Long.MAX_VALUE) else arguments.optLong("throughMs",Long.MAX_VALUE)
        val relevant=ledger.active.filter {it.source.gameId==context.gameId && (round==null || it.source.round==round && it.source.offsetMs<=through)}
        if(relevant.isEmpty() && ledger.errors.isEmpty())return result
        val relevantKeys=relevant.map {it.source.sourceKey}.toSet()
        val index=if(relevant.isEmpty())null else CorrectionIndex.build(ledger,session.events(null))
        val suppressed=index?.byEventId?.filterValues {it.suppressed && it.sourceKey in relevantKeys}?.keys?.sorted().orEmpty()
        payload.put("reviewAssertions",JSONArray(relevant.takeLast(100).map(::reviewAssertion))).put("reviewAssertionCount",relevant.size)
            .put("reviewAssertionsTruncated",relevant.size>100).put("reviewIntegrityErrors",JSONArray(ledger.errors))
            .put("reviewRevision",ledger.revision).put("reviewSuppressedEvidenceIds",JSONArray(suppressed))
            .put("reviewSuppressedEvidenceCount",suppressed.size)
            .put("reviewPolicy","人工复核是事后PLAYER_CLAIM；原工具字段仍为原识别结果。不得把已标误报的原记录继续作为正面证据，发生冲突需说明并通过query_review_corrections查证。它不代表原时间点已经知道这些修正。")
        // Facts are also rendered directly by local queries. Do not keep showing
        // disputed observations as confirmed positives outside the model loop.
        return result.copy(contentJson=payload.toString(),
            ok=ledger.writable,
            empty=if(relevant.isNotEmpty())false else result.empty,
            error=if(ledger.writable)result.error else "review_integrity_error",
            summary=if(!ledger.writable)"纠错账本校验失败，请在识别纠错页核对后重试。"
                else "原识别统计：${result.summary}；有${relevant.size}条人工复核，请结合修正核对",
            facts=if(ledger.writable)relevant.takeLast(100).map(::reviewFact) else emptyList())
    }
}
