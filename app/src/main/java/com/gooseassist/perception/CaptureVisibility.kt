package com.gooseassist.perception

/** Primary app review images must never re-enter gameplay perception as fresh observations. */
data class CaptureVisibility(val primaryUiVisible: Boolean=false,val changedAt: Long=0) {
    fun accepts(at: Long)=!primaryUiVisible && at>changedAt
    fun transition(visible: Boolean,at: Long)=
        if(at<changedAt || visible==primaryUiVisible)this else CaptureVisibility(visible,at)
}
