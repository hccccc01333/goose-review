package com.gooseassist.perception

/** OCR can merge the badge/clover into the nickname. A different nickname suffix is never accepted. */
object OwnNameEvidence {
    fun matches(profile: String, text: String): Boolean {
        fun normalized(s: String) = s.filter { it.isLetterOrDigit() }.lowercase()
        val expected = normalized(profile); val found = normalized(text)
        if (expected == found) return expected.length >= 2
        if (expected.length < 3 || !found.endsWith(expected)) return false
        val prefix = found.removeSuffix(expected)
        // A clover immediately after two OCR badge digits is often decoded as 头 or 光.
        if (expected.length >= 4 && prefix.matches(Regex("[0-9oil]{2}[头光]"))) return true
        return prefix.length in 1..4 && prefix.all { it.isDigit() || it in "oil号" }
    }
}
