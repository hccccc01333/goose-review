package com.gooseassist.capture

internal object CaptureDimensions {
    fun changed(oldWidth:Int,oldHeight:Int,width:Int,height:Int):Boolean =
        width>0 && height>0 && (oldWidth!=width || oldHeight!=height)
}
