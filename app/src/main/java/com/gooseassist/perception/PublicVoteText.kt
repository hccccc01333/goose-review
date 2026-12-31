package com.gooseassist.perception

import java.text.Normalizer

object PublicVoteText {
    private fun clean(text: String) = Normalizer.normalize(text, Normalizer.Form.NFKC).replace(Regex("\\s+"), "")
    private val counter = Regex("^[xX×]([0-9]|[1-9][0-9])$")
    private val header = Regex("^公布阶段[^0-9xX×]{0,3}0?[xX×]([0-9]|[1-9][0-9])弃票$")
    // The game's white-on-dark counter is often read as Xl / xI rather than x1.
    private fun repairCount(text: String) = buildString {
        clean(text).forEach { c ->
            when(c) {
                'I','l','|' -> append('1')
                'O','o' -> append('0')
                'S','s' -> append('5')
                'B' -> append('8')
                else -> append(c)
            }
        }
    }
    fun count(text: String): Int? = counter.matchEntire(repairCount(text))?.groupValues?.get(1)?.toIntOrNull()
    fun agreedCount(iconScore:Double,ordered:Boolean,sheet:List<String>,printed:List<String>):Int? {
        if(iconScore<.72 || (iconScore<.92 && !ordered))return null
        return (sheet+printed).mapNotNull(::count).distinct().singleOrNull()?.takeIf {it>0}
    }
    fun abstain(text: String): Int? = header.matchEntire(clean(text).replace("奔票","弃票").replace("棄票","弃票"))?.groupValues?.get(1)?.toIntOrNull()
}
