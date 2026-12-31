package com.gooseassist.detect

/** The displayed value, converted to milliseconds; this is not a claim about observation latency. */
data class CooldownReading(val remainingMs: Long) {
    init {require(remainingMs in 0..180000)}
    val ceilingSeconds get()=((remainingMs+999)/1000).toInt()
    val text get()=java.math.BigDecimal.valueOf(remainingMs,3).stripTrailingZeros().toPlainString()
    companion object {
        fun parse(text: String): CooldownReading? {
            val raw=text.trim().removeSuffix("秒").trim()
            if(!raw.matches(Regex("(?:0|[1-9]\\d{0,2})(?:\\.\\d{1,3})?")))return null
            return runCatching {CooldownReading(raw.toBigDecimal().movePointRight(3).longValueExact())}.getOrNull()
        }
    }
}
