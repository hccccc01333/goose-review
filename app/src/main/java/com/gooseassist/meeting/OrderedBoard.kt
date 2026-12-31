package com.gooseassist.meeting

/** Only the full public grid has a fixed order. Opening cards have a different layout. */
internal object OrderedBoard {
    fun verified(seats:Map<Int,Int>):Boolean {
        val aligned=seats.filter { (slot,seat)-> slot in 0..14 && slot+1==seat }
        return aligned.size>=5 && aligned.size==seats.size &&
            aligned.keys.map {it%3}.distinct().size==3
    }
}
