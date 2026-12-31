package com.gooseassist.perception

import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import kotlin.math.*

data class DirectMapPosition(val point: Point,val score: Double,val margin: Double)

/** Dense observed wall/room evidence, also usable when a corridor has too few keypoints. */
class LocalMapMatcher(reference: Mat,sizes: List<Int> = listOf(140,160),private val markerRadius: Int=28,
    private val structural: Boolean=false): AutoCloseable {
    private val padded=Mat()
    private val masks=sizes.associateWith {Mat(it,it,CvType.CV_8UC1)}
    private val scores=Mat();private val valid=Mat();private val invalid=Mat()
    private val outlineKernel=Imgproc.getStructuringElement(Imgproc.MORPH_RECT,Size(9.0,9.0))
    private val viewport=Mat()
    init {Core.copyMakeBorder(reference,padded,200,200,200,200,Core.BORDER_CONSTANT,Scalar(0.0))}
    fun locate(gray: Mat,marker: Point,expected: Point,radius: Int): DirectMapPosition? {
        // A dimmed, nearly plain corridor can leave too little wall evidence in
        // 140 pixels. Expand the observed window before trying global features;
        // retain the same correlation and uniqueness requirements.
        for(size in masks.keys)locateWindow(gray,marker,expected,radius,size)?.let {return it}
        return null
    }
    private fun locateWindow(gray: Mat,marker: Point,expected: Point,radius: Int,size: Int): DirectMapPosition? {
        val x=marker.x.roundToInt()-size/2;val y=marker.y.roundToInt()-size/2
        if(x<0 || y<0 || x+size>gray.cols() || y+size>gray.rows())return null
        val ox=(expected.x-marker.x+x).roundToInt()-radius;val oy=(expected.y-marker.y+y).roundToInt()-radius
        val side=size+2*radius
        if(ox+200<0 || oy+200<0 || ox+200+side>padded.cols() || oy+200+side>padded.rows())return null
        val query=gray.submat(Rect(x,y,size,size));val region=padded.submat(Rect(ox+200,oy+200,side,side))
        try {
            val mask=masks.getValue(size)
            if(structural) {
                // Compare observed outlines and their immediate surroundings;
                // reference-only labels and the transparent game backdrop cannot
                // explain this viewport. Repeated straight walls still fail the
                // unchanged second-best uniqueness check below.
                Imgproc.threshold(query,mask,32.0,255.0,Imgproc.THRESH_BINARY)
                Imgproc.dilate(mask,mask,outlineKernel)
                viewport.create(size,size,CvType.CV_8UC1);viewport.setTo(Scalar(0.0))
                Imgproc.circle(viewport,Point(150.0-x,155.0-y),120,Scalar(255.0),-1)
                Core.bitwise_and(mask,viewport,mask)
            } else mask.setTo(Scalar(255.0))
            Imgproc.circle(mask,Point(marker.x-x,marker.y-y),markerRadius,Scalar(0.0),-1)
            if(structural && Core.countNonZero(mask)<200)return null
            Imgproc.matchTemplate(region,query,scores,Imgproc.TM_CCOEFF_NORMED,mask)
            Core.inRange(scores,Scalar(-1.001),Scalar(1.001),valid);Core.bitwise_not(valid,invalid);scores.setTo(Scalar(-1.0),invalid)
            val best=Core.minMaxLoc(scores);if(best.maxVal<.88)return null
            Imgproc.circle(scores,best.maxLoc,10,Scalar(-1.0),-1)
            val second=Core.minMaxLoc(scores).maxVal;val margin=best.maxVal-second
            if(margin<.05)return null
            return DirectMapPosition(Point(ox+best.maxLoc.x+marker.x-x,oy+best.maxLoc.y+marker.y-y),best.maxVal,margin)
        } finally {query.release();region.release()}
    }
    override fun close() {(listOf(padded,scores,valid,invalid,outlineKernel,viewport)+masks.values).forEach {it.release()}}
}
