package com.gooseassist.perception

import java.text.Normalizer

/** A badge crop must contain a complete seat number, not a digit found inside arbitrary text. */
object BadgeNumberEvidence {
    fun resolve(cropTexts: List<String>,direct: Int?=null): Int? {
        val numbers=cropTexts.mapNotNull {raw ->
            val normalized=Normalizer.normalize(raw,Normalizer.Form.NFKC).trim().removeSuffix("号").trim()
            // OCR often keeps a card border / parenthesis around the printed seat number, but
            // arbitrary nickname text must not become a number merely because it ends in a digit.
            val trimmed=normalized.replace(Regex("^[\\s()\\[\\]{}:：,，.。|]+|[\\s()\\[\\]{}:：,，.。|]+$"), "")
            val repaired=buildString {
                trimmed.forEach { c ->
                    when(c) {
                        in '0'..'9' -> append(c)
                        'O','o','D','Q','〇','○','口' -> append('0')
                        '日','B' -> append('8')
                        'I','l','|' -> append('1')
                        'S','s' -> append('5')
                        'G' -> append('6')
                        'g','q' -> append('9')
                        else -> append(c)
                    }
                }
            }
            repaired.takeIf {it.all {c->c in '0'..'9'} && it.matches(Regex("0?[1-9]|1[0-5]"))}?.toIntOrNull()
        }.toMutableSet()
        direct?.takeIf {it in 1..15}?.let {numbers+=it}
        return numbers.singleOrNull()
    }
}
