package com.gooseassist.perception

/** Local buttons bypass slow OCR. Periodically recheck passive roles in case
 * the HUD changes. Never reuse text or digits from a different screenshot. */
internal class CooldownDispatch {
    private var role=""
    private var anchor=-1L
    private var lastProbe=Long.MIN_VALUE/2

    private var lastButton=""
    private var lastFast=Long.MIN_VALUE/2

    // Publish a changed local reading without waiting for OCR. Repeated values
    // leave opportunities to read secondary controls that have no template.
    fun preferLocal(id:String,start:Long,at:Long,local:CooldownUiRead):Boolean {
        resetIfChanged(id,start)
        if(id=="detector" || local.digitsRead==0 || local.ambiguousLabels.isNotEmpty()) {
            lastButton=""
            return false
        }
        val button=local.lines.joinToString("|"){it.text}
        if(button==lastButton && at-lastFast<800)return false
        lastButton=button
        lastFast=at
        return true
    }

    private fun resetIfChanged(id:String,start:Long) {
        if(role==id && anchor==start)return
        role=id
        anchor=start
        lastProbe=Long.MIN_VALUE/2
        lastButton=""
        lastFast=Long.MIN_VALUE/2
    }

    fun needsText(id:String, start:Long, at:Long, localDigits:Int):Boolean {
        resetIfChanged(id,start)
        if (id!="canadian" && id!="gravy" && id!="goose") return true
        if (localDigits>0) return false
        if (at-lastProbe<2500) return false
        lastProbe=at
        return true
    }
}

/** Alternate the full controls with the vent area only when full OCR is slow.
 * Decide at dequeue time, so replaced requests cannot starve the full scan. */
internal class VentScanCadence {
    private var anchor=-1L
    private var narrow=false
    fun take(role:String,round:Long):Boolean {
        if(role!="engineer" || round!=anchor) narrow=false
        anchor=round
        val use=narrow
        narrow=false
        return use
    }
    fun measured(role:String,cropped:Boolean,ms:Double) {
        narrow=role=="engineer" && !cropped && ms>500
    }
}
