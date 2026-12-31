package com.gooseassist.assist

import android.content.Context
import com.gooseassist.data.roles.SkillInfo
import com.gooseassist.detect.VisibleCooldown
import org.json.JSONObject

/**
 * 角色冷却规则：开局 → 第一次会议，是一次独立窗口；每次会议结束后，又是新的窗口。
 * skills.json 的“开局CD / 会议后CD / 循环CD”分别读取，不能拿一个值套全场。
 * 所有数值都保留来源置信度；未知/条件触发不生成倒计时。
 */
enum class CooldownKind { SECONDS, NONE, CONDITIONAL, UNKNOWN }
enum class CooldownConfidence { OFFICIAL, REFERENCE, CONFLICT, UNKNOWN }

/** 当前版本的 CD 数据仍有冲突；暂停浮窗提醒，避免把未确认数值当成事实。 */
object RoleCooldownFeature {
    const val HUD_ENABLED = false
}

data class CooldownSpec(
    val kind: CooldownKind,
    val minSeconds: Int? = null,
    val maxSeconds: Int? = null,
    val confidence: CooldownConfidence = CooldownConfidence.REFERENCE,
    val note: String = "",
) {
    val seconds: Int? get() = maxSeconds ?: minSeconds
}

data class RoleCooldownRule(
    val roleId: String,
    val ability: String,
    val label: String,
    val initial: CooldownSpec?,
    val afterMeeting: CooldownSpec?,
    val loop: CooldownSpec?,
    val observedTags: Set<String>,
    val special: String = "",
)

data class CooldownLineState(
    val rule: RoleCooldownRule,
    val remainingMs: Long?,
    val ready: Boolean,
    val source: String,
)

object RoleCooldownRuleBook {
    private val seconds = Regex("(\\d+)\\s*(?:[~～\\-–—]\\s*(\\d+))?\\s*秒")

    fun rules(roleId: String?): List<RoleCooldownRule> {
        if (roleId == null) return emptyList()
        if (ServiceLocator.roleCooldownCatalogReady) {
            return ServiceLocator.roleCooldownCatalog.rules.filter { it.roleId == roleId }
        }
        val skill = roleId?.let { ServiceLocator.skillManual.byId(it) } ?: return emptyList()
        return fromSkill(skill)
    }

    internal fun fromSkill(skill: SkillInfo): List<RoleCooldownRule> {
        val skillName = skill.attrs.firstOrNull { it.first == "技能名称" }?.second?.trim().orEmpty().ifBlank { "主技能" }
        data class Slots(var initial: CooldownSpec? = null, var after: CooldownSpec? = null, var loop: CooldownSpec? = null)
        val slots = LinkedHashMap<String, Slots>()

        for ((rawKey, rawValue) in skill.attrs) {
            val key = rawKey.trim()
            if (key.startsWith("来源·") || key.startsWith("适用说明·") || key.startsWith("截图待核对·")) continue
            val officialUpdate = key.startsWith("官方更新·")
            val k = key.removePrefix("官方更新·")
            if (!k.contains("CD") && !k.contains("冷却")) continue
            if (k.contains("/") || k.contains("增长") || k.contains("所需") || k.contains("次数") || k.contains("解锁") || k.contains("持续")) continue

            var ability = k.removePrefix("开局").removePrefix("会议后").removePrefix("会后").removePrefix("初始").removePrefix("循环")
                .removeSuffix("CD").removeSuffix("冷却").trim()
            if (ability.isEmpty()) ability = skillName
            val value = rawValue.trim()
            val target = slots.getOrPut(ability) { Slots() }

            // "初始10秒（参考）/循环30秒（参考）"：同一个键里给出两个阶段。
            if (value.contains("初始") && value.contains("循环") && value.contains("/")) {
                val initialPart = value.substringBefore("/")
                val loopPart = value.substringAfter("/")
                target.initial = parseValue(initialPart, officialUpdate = false)
                target.loop = parseValue(loopPart, officialUpdate = false)
                continue
            }

            val spec = parseValue(value, officialUpdate)
            if (officialUpdate) target.loop = spec
            else when {
                k.startsWith("开局") || k.startsWith("初始") -> target.initial = spec
                k.startsWith("会议后") || k.startsWith("会后") -> target.after = spec
                else -> target.loop = spec
            }
        }

        return slots.map { (ability, s) ->
            val label = when {
                ability.contains("刀") -> "击倒"
                ability.startsWith("基础") -> ability.removePrefix("基础")
                ability == skillName || ability == "主技能" -> skillName
                ability.endsWith("CD") -> ability.removeSuffix("CD")
                else -> ability
            }.ifBlank { skillName }
            RoleCooldownRule(skill.id, ability, label, s.initial, s.after, s.loop, observedTags(ability, skillName))
        }.filter { it.initial != null || it.afterMeeting != null || it.loop != null }
    }

    private fun parseValue(raw: String, officialUpdate: Boolean): CooldownSpec {
        val value = raw.trim()
        val official = officialUpdate || value.contains("官方")
        val reference = value.contains("参考") || value.contains("推算") || value.contains("攻略") || value.contains("先锋") || value.contains("活动")
        val unknown = value.contains("未确认") || value.contains("未核实") || value.contains("未公开") || value.contains("尚无") || value.contains("未知")
        val conditional = value.contains("条件") || value.contains("触发") || value.contains("非普通") || value.contains("公式") || value.contains("×") || value.contains("人数") || value.contains("生存")
        if (unknown) return CooldownSpec(CooldownKind.UNKNOWN, confidence = CooldownConfidence.UNKNOWN, note = value)
        if (conditional) return CooldownSpec(CooldownKind.CONDITIONAL, confidence = if (official) CooldownConfidence.OFFICIAL else CooldownConfidence.REFERENCE, note = value)
        if (value.startsWith("无") || value.contains("无普通")) return CooldownSpec(CooldownKind.NONE, confidence = if (official) CooldownConfidence.OFFICIAL else CooldownConfidence.REFERENCE, note = value)

        val effective = if (officialUpdate && value.contains("→")) value.substringAfterLast("→") else value
        val matches = seconds.findAll(effective).toList()
        if (matches.isEmpty()) return CooldownSpec(CooldownKind.UNKNOWN, confidence = CooldownConfidence.UNKNOWN, note = value)
        val m = matches.first()
        val low = m.groupValues[1].toIntOrNull()
        val high = m.groupValues.getOrNull(2)?.toIntOrNull()
        val min = low ?: high
        val max = high ?: low
        if (min == null || max == null) return CooldownSpec(CooldownKind.UNKNOWN, confidence = CooldownConfidence.UNKNOWN, note = value)
        val conflict = value.contains("/") && seconds.findAll(value).map { it.groupValues[1] }.distinct().count() > 1
        val confidence = when {
            official -> CooldownConfidence.OFFICIAL
            conflict -> CooldownConfidence.CONFLICT
            reference -> CooldownConfidence.REFERENCE
            else -> CooldownConfidence.REFERENCE
        }
        return CooldownSpec(CooldownKind.SECONDS, min.coerceAtLeast(0), max.coerceAtLeast(0), confidence, value)
    }

    internal fun observedTags(ability: String, skillName: String): Set<String> = buildSet {
        if (skillName.isNotBlank()) add(skillName)
        when {
            ability.contains("刀") -> add("击倒")
            ability.contains("吞噬") -> add("吞噬")
            ability.contains("隐身") -> add("隐身")
            ability.contains("变形") -> add("变形")
            ability.contains("炸弹") || ability.contains("放弹") || ability.contains("爆炸") -> {
                add("炸弹"); add("放置"); add("爆炸")
            }
            ability.contains("瞄准") -> add("瞄准")
            ability.contains("狙击") -> add("狙击")
            ability.contains("穿墙") || ability.contains("管道") -> {
                add("钻洞"); add("传送"); add("管道")
            }
            ability.contains("下蛋") || ability.contains("孵化") -> add("孵化")
            ability.contains("诅咒") -> add("诅咒")
            ability.contains("通灵") -> add("通灵")
            ability.contains("查验") -> add("查验")
            ability.contains("验尸") -> add("验尸")
            ability.contains("扫描") -> { add("扫描"); add("深度扫描") }
            ability.contains("观察") || ability.contains("观鸟") -> add("观鸟")
            ability.contains("主动") -> add(skillName)
        }
    }
}

class RoleCooldownCatalog(context: Context) {
    val version: String
    val updated: String
    val rules: List<RoleCooldownRule>

    init {
        val root = runCatching { JSONObject(context.assets.open("role_cd_final.json").bufferedReader().use { it.readText() }) }.getOrElse { JSONObject() }
        version = root.optString("version")
        updated = root.optString("updated")
        val arr = root.optJSONArray("rules") ?: org.json.JSONArray()
        rules = (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val tentative = buildSet {
                val a = o.optJSONArray("tentative")
                if (a != null) repeat(a.length()) { add(a.optString(it)) }
            }
            val tags = buildSet {
                val a = o.optJSONArray("tags")
                if (a != null) repeat(a.length()) { add(a.optString(it)) }
            }.ifEmpty { RoleCooldownRuleBook.observedTags(o.optString("ability"), o.optString("label")) }
            RoleCooldownRule(
                roleId = o.optString("role"),
                ability = o.optString("ability"),
                label = o.optString("label"),
                initial = spec(o, "initial", "initial_state", tentative),
                afterMeeting = spec(o, "after", "after_state", tentative),
                loop = spec(o, "loop", "loop_state", tentative),
                observedTags = tags,
                special = o.optString("special"),
            )
        }
    }

    private fun spec(o: JSONObject, valueKey: String, stateKey: String, tentative: Set<String>): CooldownSpec {
        val state = o.optString(stateKey, "unknown")
        val value = if (o.has(valueKey) && !o.isNull(valueKey)) o.optInt(valueKey) else null
        val confidence = if (valueKey in tentative) CooldownConfidence.REFERENCE else CooldownConfidence.OFFICIAL
        return when (state) {
            "cd" -> if (value != null) CooldownSpec(CooldownKind.SECONDS, value, value, confidence) else CooldownSpec(CooldownKind.UNKNOWN, confidence = CooldownConfidence.UNKNOWN)
            "ready" -> CooldownSpec(CooldownKind.SECONDS, 0, 0, confidence)
            "none" -> CooldownSpec(CooldownKind.NONE, confidence = confidence)
            "unknown" -> CooldownSpec(CooldownKind.UNKNOWN, confidence = CooldownConfidence.UNKNOWN)
            "locked" -> CooldownSpec(CooldownKind.CONDITIONAL, confidence = confidence, note = "未解锁")
            "dynamic" -> CooldownSpec(CooldownKind.CONDITIONAL, confidence = confidence, note = "动态")
            "preserve" -> CooldownSpec(CooldownKind.CONDITIONAL, confidence = confidence, note = "会后保留剩余CD")
            else -> CooldownSpec(CooldownKind.UNKNOWN, confidence = CooldownConfidence.UNKNOWN)
        }
    }
}

/** 只负责规则时钟；画面读数到达时覆盖规则推算，会议中冻结，会议结束后用“会议后CD”重开。 */
class RoleCooldownEngine(private val provider: (String?) -> List<RoleCooldownRule> = { RoleCooldownRuleBook.rules(it) }) {
    private data class Entry(val rule: RoleCooldownRule, var deadline: Long?, var notified: Boolean, var source: String)
    private var roleId: String? = null
    private var meeting = false
    private val entries = LinkedHashMap<String, Entry>()

    @Synchronized fun startFirstRound(role: String?, at: Long) = rebuild(role, at, afterMeeting = false, notifyReady = true)
    @Synchronized fun startAfterMeeting(role: String?, at: Long) = rebuild(role, at, afterMeeting = true, notifyReady = false)
    @Synchronized fun freeze() { meeting = true }
    @Synchronized fun clear() { roleId = null; meeting = false; entries.clear() }

    @Synchronized fun onRoleChanged(role: String?, now: Long, boundaryAt: Long, afterMeeting: Boolean) {
        if (role == roleId) return
        rebuild(role, boundaryAt, afterMeeting, notifyReady = true, now = now)
    }

    private fun rebuild(role: String?, at: Long, afterMeeting: Boolean, notifyReady: Boolean, now: Long = at) {
        roleId = role
        meeting = false
        entries.clear()
        if (role == null) return
        provider(role).forEach { rule ->
            val spec = if (afterMeeting) rule.afterMeeting else rule.initial
            val deadline = if (spec?.kind == CooldownKind.SECONDS) at + (spec.seconds ?: 0) * 1000L else null
            if (deadline == null) return@forEach
            val alreadyOver = deadline <= now
            entries[rule.ability] = Entry(
                rule = rule,
                deadline = deadline,
                notified = alreadyOver,
                source = (if (afterMeeting) "规则·会议后" else "规则·开局") +
                    if (spec?.confidence == CooldownConfidence.OFFICIAL) "" else "（暂定）",
            )
        }
    }

    @Synchronized fun observe(role: String?, visible: List<VisibleCooldown>, at: Long) {
        if (role == null || role != roleId) return
        visible.forEach { cd ->
            val rule = provider(role).firstOrNull { r -> cd.label in r.observedTags } ?: return@forEach
            val entry = entries[rule.ability] ?: Entry(rule, null, false, "画面读数").also { entries[rule.ability] = it }
            entry.deadline = at + cd.remainingMs.coerceAtLeast(0)
            entry.source = "画面读数"
            entry.notified = false
        }
    }

    @Synchronized fun takeReady(now: Long): List<CooldownLineState> {
        if (meeting) return emptyList()
        return entries.values.mapNotNull { e ->
            val deadline = e.deadline ?: return@mapNotNull null
            if (now < deadline || e.notified) null else {
                e.notified = true
                CooldownLineState(e.rule, 0, true, e.source)
            }
        }
    }

    @Synchronized fun snapshot(now: Long): List<CooldownLineState> {
        if (meeting) return emptyList()
        return entries.values.mapNotNull { e ->
            val deadline = e.deadline ?: return@mapNotNull null
            val remaining = (deadline - now).coerceAtLeast(0)
            CooldownLineState(e.rule, remaining, remaining == 0L, e.source)
        }.sortedBy { it.rule.ability }
    }
}
