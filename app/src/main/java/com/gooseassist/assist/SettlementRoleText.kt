package com.gooseassist.assist

import kotlin.math.min

/**
 * Matches a settlement OCR label line to a known role. Exact role-name or legacy-name hits win;
 * otherwise a single close edit-distance hit is accepted so OCR slips such as 导形/是形 → 异形
 * still resolve without guessing between multiple roles.
 */
internal object SettlementRoleText {
    private val legacy = mapOf(
        "鸭" to "鸭子",
        "爆炸王" to "炸弹王",
        "觉醒爆炸王" to "觉醒炸弹王",
    )

    private val noise = Regex("""[\s\u3000·•,，。.:：;；!！?？|/\\()（）\[\]【】<>《》"'“”‘’_\-—]+""")

    fun match(text: String, roleNames: Collection<String>): String? {
        val roles = roleNames.filter { it.length >= 2 }.distinct()
        if (roles.isEmpty()) return null
        val compact = text.replace(noise, "")
        if (compact.length < 2) return legacy[compact]?.takeIf { it in roles }
        val exact = roles.filter { it in compact }
        if (exact.isNotEmpty()) {
            val longest = exact.maxOf { it.length }
            val top = exact.filter { it.length == longest }
            return top.singleOrNull()
        }
        val aliases = legacy.entries.filter { (alias, target) ->
            alias.length >= 2 && alias in compact && target in roles
        }
        if (aliases.isNotEmpty()) {
            val longest = aliases.maxOf { it.key.length }
            val top = aliases.filter { it.key.length == longest }
            return top.singleOrNull()?.value
        }
        var best: String? = null
        var bestDistance = Int.MAX_VALUE
        var ties = 0
        for (role in roles) {
            val distance = distance(role, compact)
            val limit = if (role.length >= 5) 2 else 1
            if (distance <= limit) {
                if (distance < bestDistance) {
                    best = role
                    bestDistance = distance
                    ties = 1
                } else if (distance == bestDistance) {
                    ties++
                }
            }
        }
        return if (ties == 1) best else null
    }

    private fun distance(role: String, text: String): Int {
        val low = role.length
        val high = min(text.length, role.length + 1)
        var best = if (text.length in low..high) levenshtein(role, text) else Int.MAX_VALUE
        for (length in low..high) {
            for (start in 0..(text.length - length)) {
                val d = levenshtein(role, text.substring(start, start + length))
                if (d < best) best = d
                if (best == 0) return 0
            }
        }
        return best
    }

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val current = IntArray(b.length + 1)
            current[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + cost)
            }
            previous = current
        }
        return previous[b.length]
    }
}
