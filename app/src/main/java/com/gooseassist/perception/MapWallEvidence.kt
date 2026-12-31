package com.gooseassist.perception

import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import kotlin.math.*

/** Bright, low-saturation map outlines separate geometry from the composited
 * game scene. Dark maps retain the existing grayscale route fallback. */
object MapWallEvidence {
    fun extract(hsv: Mat): Mat = Mat().also {walls->
        Core.inRange(hsv,Scalar(0.0,0.0,180.0),Scalar(179.0,65.0,255.0),walls)
        Imgproc.GaussianBlur(walls,walls,Size(3.0,3.0),.8)
    }

    /** Wall shapes can repeat across rooms. Check the observed colored map fill
     * against the proposed room layout, excluding icons, whites and the backdrop. */
    fun colorAgrees(hsv: Mat,reference: ByteArray,referenceMask: ByteArray,width: Int,height: Int,
        marker: Point,position: Point): Boolean {
        val current=ByteArray((hsv.total()*hsv.channels()).toInt());hsv.get(0,0,current)
        var compared=0;var agreeing=0
        for(y in 40 until 275 step 8)for(x in 35 until 270 step 8) {
            if(hypot(x-150.0,y-155.0)>118 || hypot(x-marker.x,y-marker.y)<42)continue
            val q=(y*hsv.cols()+x)*3
            if((current[q+1].toInt() and 255)<45 || (current[q+2].toInt() and 255)<45)continue
            val rx=(position.x+x-marker.x).roundToInt();val ry=(position.y+y-marker.y).roundToInt()
            if(rx !in 0 until width || ry !in 0 until height || referenceMask[ry*width+rx].toInt()==0)continue
            val r=(ry*width+rx)*3
            if((reference[r+1].toInt() and 255)<45 || (reference[r+2].toInt() and 255)<40)continue
            val difference=abs((current[q].toInt() and 255)-(reference[r].toInt() and 255))
            compared++;if(min(difference,180-difference)<=12)agreeing++
        }
        return compared>=24 && agreeing.toDouble()/compared>=.65
    }
}
