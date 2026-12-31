package com.gooseassist.perception

/** The OCR box may include the number and clover before the actual own nickname. */
object OwnBadgeBinding {
    fun match(badges: List<FastBadge>,nameLeft: Float,nameY: Float): FastBadge? = badges.filter {
        it.x in .34f..52f/100 && it.y in .26f..54f/100 &&
            it.x in (nameLeft-.10f)..(nameLeft+.035f) && kotlin.math.abs(it.y-nameY)<.020f
    }.singleOrNull()
}
