package com.gooseassist.review

import com.gooseassist.assist.*
import com.gooseassist.harness.events.GameEvent
import com.gooseassist.roleintel.RoleIntel
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

enum class ReviewDomain(val label: String) { ENCOUNTER("相遇号码"), COMBAT("尸体与出刀"), ROUTE("本人路线"), SKILL("技能事件") }
enum class ReviewFinding(val label: String) {
    WRONG_NUMBER("号码错误"), WRONG_POSITION("位置错误"), FALSE_POSITIVE("误报"),
    PATH_GAP("路线断点"), SKILL_RESULT("技能结果错误"), OTHER("其他问题")
}
enum class ReviewBasis(val label: String) { EVIDENCE_CHECKED("已核对保存的证据"), MEMORY("依据本人回忆，待核对") }
enum class ReviewAction { CORRECT, RETRACT }

/** Canonical JSON makes references independent of Room IDs, map ordering and whitespace. */
object ReviewJson {
    fun canonical(value: Any?): String = when(value) {
        null,JSONObject.NULL->"null"
        is JSONObject->value.keys().asSequence().toList().sorted().joinToString(",","{","}") {JSONObject.quote(it)+":"+canonical(value.get(it))}
        is JSONArray->(0 until value.length()).joinToString(",","[","]") {canonical(value.get(it))}
        is String->JSONObject.quote(value)
        is Boolean->value.toString()
        is Number->java.math.BigDecimal(value.toString()).stripTrailingZeros().toPlainString()
        else->error("Unsupported review JSON value")
    }
    fun digest(value: Any?)=MessageDigest.getInstance("SHA-256").digest(canonical(value).toByteArray(Charsets.UTF_8))
        .joinToString("") {"%02x".format(it.toInt() and 255)}
}

data class ReviewPosition(val x: Float,val y: Float,val mapId: String,val floor: String?=null) {
    init {require(x.isFinite() && y.isFinite() && x in 0f..1f && y in 0f..1f);require(mapId.isNotBlank() && mapId.length<=100);require(floor==null || floor.isNotBlank() && floor.length<=80)}
    fun json()=JSONObject().put("x",x).put("y",y).put("mapId",mapId).put("floor",floor ?: JSONObject.NULL)
    companion object {
        fun read(j: JSONObject)=ReviewPosition(j.getDouble("x").toFloat(),j.getDouble("y").toFloat(),j.getString("mapId"),j.optString("floor").takeIf {it.isNotBlank() && it!="null"})
    }
}

data class ReviewExpected(val number: Int?=null,val position: ReviewPosition?=null,val skillResult: String?=null) {
    init {require(number==null || number in 1..15);require(skillResult==null || skillResult.isNotBlank() && skillResult.length<=1000)}
    val empty get()=number==null && position==null && skillResult==null
    fun json()=JSONObject().put("number",number ?: JSONObject.NULL).put("position",position?.json() ?: JSONObject.NULL).put("skillResult",skillResult ?: JSONObject.NULL)
    companion object {fun read(j: JSONObject)=ReviewExpected(if(j.isNull("number"))null else j.getInt("number"),j.optJSONObject("position")?.let(ReviewPosition::read),j.optString("skillResult").takeIf {it.isNotBlank() && it!="null"})}
}

/** Frozen original, not an editable replacement for the source journal. No ID assigned to missing evidence. */
data class ReviewSource(val gameId: Long,val domain: ReviewDomain,val round: Int,val offsetMs: Long,
    val originalJson: String,val image: EvidenceImage?,val mapId: String?) {
    init {
        require(gameId>0 && round>0 && offsetMs>=0 && originalJson.length in 2..131072)
        require(mapId==null || mapId.isNotBlank() && mapId.length<=100)
        require(image==null || EvidenceImage.safePath(image.path) && image.round==round)
        val j=JSONObject(originalJson);require(j.getInt("round")==round && j.getLong("offsetMs")==offsetMs)
    }
    val sourceDigest: String get()=ReviewJson.digest(JSONObject(originalJson))
    val sourceKey: String get()="$gameId:${domain.name}:$sourceDigest"
    fun json(includeLocalImage: Boolean=true)=JSONObject().put("gameId",gameId).put("domain",domain.name).put("round",round).put("offsetMs",offsetMs)
        .put("sourceKey",sourceKey).put("sourceDigest",sourceDigest).put("original",JSONObject(originalJson))
        .put("image",if(includeLocalImage)image?.json() ?: JSONObject.NULL else JSONObject.NULL)
        .put("hasImageReference",image!=null).put("mapId",mapId ?: JSONObject.NULL)
    fun title(): String {
        val j=JSONObject(originalJson)
        return if(domain==ReviewDomain.ROUTE)"本人定位 ${j.optString("source")} · 分段${j.optInt("segment")}" else SpatialEvidence.text(j.optString("note")).substringBefore("\n@role-intel:").take(180)
    }
    companion object {
        fun event(gameId: Long,event: RoundEvent,mapId: String?): ReviewSource? {
            if(event.roundIndex<=0 || event.offsetMs<0)return null
            val intel=RoleIntel.read(event.note)
            val domain=when {intel!=null->ReviewDomain.SKILL;EncounterNote.parse(event.note)!=null->ReviewDomain.ENCOUNTER;CombatNote.parse(event.note)!=null->ReviewDomain.COMBAT;else->return null}
            val original=JSONObject().put("kind","EVENT").put("type",event.type.name).put("round",event.roundIndex).put("offsetMs",event.offsetMs)
                .put("wallClock",event.wallClock).put("note",event.note)
            val spatial=SpatialEvidence.read(event.note)
            val reference=intel?.bearing?.ray?.mapId ?: spatial?.mapId ?: mapId
            return ReviewSource(gameId,domain,event.roundIndex,event.offsetMs,original.toString(),intel?.image ?: spatial?.image,reference)
        }
        fun route(gameId: Long,p: RoutePoint,mapId: String): ReviewSource {
            require(mapId==p.mapId) {"Route correction must retain the point's map reference"}
            val original=JSONObject().put("kind","ROUTE_POINT").put("round",p.round).put("offsetMs",p.offsetMs).put("wallClock",p.wallClock)
                .put("capturedAt",p.capturedAt).put("x",p.x).put("y",p.y).put("confidence",p.confidence).put("source",p.source)
                .put("segment",p.segment).put("motionEpoch",p.motionEpoch).put("mapId",mapId)
            return ReviewSource(gameId,ReviewDomain.ROUTE,p.round,p.offsetMs,original.toString(),null,mapId)
        }
        fun read(j: JSONObject): ReviewSource {
            val source=ReviewSource(j.getLong("gameId"),ReviewDomain.valueOf(j.getString("domain")),j.getInt("round"),j.getLong("offsetMs"),
                j.getJSONObject("original").toString(),EvidenceImage.read(j.optJSONObject("image")),j.optString("mapId").takeIf {it.isNotBlank() && it!="null"})
            require(j.getString("sourceDigest")==source.sourceDigest && j.getString("sourceKey")==source.sourceKey) {"Original fingerprint mismatch"}
            return source
        }

        /** Rebuilds the same frozen fingerprint used by the correction page for an already adapted event. */
        fun fromGameEvent(event: GameEvent, mapId: String? = null): ReviewSource? {
            val gameId=event.gameId ?: return null
            val type=event.data["eventType"]?.let {name->EventType.entries.firstOrNull {it.name==name}} ?: return null
            return event(gameId,RoundEvent(0,type,event.round,event.offsetMs,event.wallClock,event.note),mapId)
        }
    }
}

data class ReviewCorrection(val id: String,val source: ReviewSource,val revisionOf: String?,val action: ReviewAction,
    val finding: ReviewFinding,val expected: ReviewExpected,val reason: String,val basis: ReviewBasis,val authoredAt: Long) {
    init {
        require(id.matches(Regex("[a-f0-9-]{36}")) && (revisionOf==null || revisionOf.matches(Regex("[a-f0-9-]{36}"))))
        require(reason.isNotBlank() && reason.length<=1000 && authoredAt>0)
        require(action!=ReviewAction.RETRACT || expected.empty)
        require(action!=ReviewAction.CORRECT || finding in setOf(ReviewFinding.FALSE_POSITIVE,ReviewFinding.PATH_GAP,ReviewFinding.OTHER) || !expected.empty)
        require(action!=ReviewAction.CORRECT || when(finding) {
            ReviewFinding.WRONG_NUMBER->expected.number!=null && source.domain!=ReviewDomain.ROUTE
            ReviewFinding.WRONG_POSITION->expected.position!=null
            ReviewFinding.SKILL_RESULT->source.domain==ReviewDomain.SKILL && expected.skillResult!=null
            ReviewFinding.FALSE_POSITIVE->expected.empty
            else->true
        })
        require(finding!=ReviewFinding.PATH_GAP || source.domain==ReviewDomain.ROUTE)
        require(expected.skillResult==null || source.domain==ReviewDomain.SKILL)
        require(expected.position==null || source.mapId==expected.position.mapId) {"Correction cannot silently change map reference"}
    }
    fun json(includeLocalImage: Boolean=true)=JSONObject().put("v",1).put("id",id).put("source",source.json(includeLocalImage)).put("revisionOf",revisionOf ?: JSONObject.NULL)
        .put("action",action.name).put("finding",finding.name).put("expected",expected.json()).put("reason",reason).put("basis",basis.name)
        .put("authoredAt",authoredAt).put("actor","LOCAL_PLAYER").put("evidenceSource","PLAYER_CLAIM")
    companion object {fun read(j: JSONObject): ReviewCorrection {
        require(j.getInt("v")==1 && j.getString("actor")=="LOCAL_PLAYER" && j.getString("evidenceSource")=="PLAYER_CLAIM")
        return ReviewCorrection(j.getString("id"),ReviewSource.read(j.getJSONObject("source")),j.optString("revisionOf").takeIf {it.isNotBlank() && it!="null"},
            ReviewAction.valueOf(j.getString("action")),ReviewFinding.valueOf(j.getString("finding")),ReviewExpected.read(j.getJSONObject("expected")),j.getString("reason"),ReviewBasis.valueOf(j.getString("basis")),j.getLong("authoredAt"))
    }}
}

data class ReviewLedger(val revisions: List<ReviewCorrection>,val errors: List<String> = emptyList()) {
    val heads get()=revisions.groupBy {it.source.sourceKey}.mapValues {it.value.last()}
    val active get()=heads.values.filter {it.action==ReviewAction.CORRECT}
    val writable get()=errors.isEmpty()
    /** Frozen into query snapshots so a saved/retracted correction cannot be mixed with an older read. */
    val revision: String get()=ReviewJson.digest(JSONObject()
        .put("revisions",JSONArray(revisions.map {c->JSONObject().put("id",c.id).put("sourceKey",c.source.sourceKey)
            .put("revisionOf",c.revisionOf ?: JSONObject.NULL).put("action",c.action.name)
            .put("finding",c.finding.name).put("expected",c.expected.json()).put("reason",c.reason)
            .put("basis",c.basis.name).put("authoredAt",c.authoredAt)}))
        .put("errors",JSONArray(errors)))
}
