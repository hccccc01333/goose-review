package com.gooseassist.perception

import android.graphics.Bitmap
import org.opencv.android.Utils
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import kotlin.math.*

/** Top-centre red circular indicator. It requests a fast scan; it is not a role/kill result. */
object EmergencyIconReader {
    fun visible(bitmap:Bitmap):Boolean {
        val left=(bitmap.width*.42).toInt();val top=0;val w=(bitmap.width*.16).toInt();val h=(bitmap.height*.15).toInt()
        val crop=Bitmap.createBitmap(bitmap,left,top,w,h)
        val rgba=Mat();val rgb=Mat();val hsv=Mat();val red=Mat();val high=Mat();val hierarchy=Mat();val contours=mutableListOf<MatOfPoint>()
        return try {
            Utils.bitmapToMat(crop,rgba);Imgproc.cvtColor(rgba,rgb,Imgproc.COLOR_RGBA2RGB);Imgproc.cvtColor(rgb,hsv,Imgproc.COLOR_RGB2HSV)
            Core.inRange(hsv,Scalar(0.0,120.0,90.0),Scalar(10.0,255.0,255.0),red)
            Core.inRange(hsv,Scalar(170.0,120.0,90.0),Scalar(180.0,255.0,255.0),high);Core.bitwise_or(red,high,red)
            Imgproc.findContours(red,contours,hierarchy,Imgproc.RETR_EXTERNAL,Imgproc.CHAIN_APPROX_SIMPLE)
            contours.any {c->
                val b=Imgproc.boundingRect(c);val area=Imgproc.contourArea(c)
                val f=MatOfPoint2f(*c.toArray());val perimeter=try {Imgproc.arcLength(f,true)} finally {f.release()}
                b.width in (bitmap.width*.02).toInt()..(bitmap.width*.075).toInt() && b.height>0 &&
                    b.width.toDouble()/b.height in .75..1.33 && perimeter>0 && 4*PI*area/(perimeter*perimeter)>.70
            }
        } finally {crop.recycle();contours.forEach {it.release()};listOf(rgba,rgb,hsv,red,high,hierarchy).forEach {it.release()}}
    }
}
