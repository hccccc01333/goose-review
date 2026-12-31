package com.gooseassist.perception

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.gooseassist.roleintel.ViewControlReader
import com.gooseassist.roleintel.ViewIconMatch
import org.opencv.android.Utils
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import kotlin.math.*

/** Original client icons, color/edge proposals and small local template searches.
 * The generic circular rim is excluded from matching. No icon implies no state observation. */
class ViewIconDetector(context: Context): AutoCloseable {
    private data class Model(val name: String,val colorBox: Rect,val images: Map<Int,Mat>,val grays: Map<Int,Mat>)
    private data class Proposal(val box: Rect,val gray: Boolean)
    private val raw=Mat();private val rgb=Mat();private val hsv=Mat();private val gray=Mat()
    private val mask=Mat();private val work=Mat();private val result=Mat();private val hierarchy=Mat();private val edges=Mat()
    private val kernel=Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE,Size(7.0,7.0))
    private val models=listOf("astral","birdwatch_on","birdwatch_off").map { name ->
        val bitmap=context.assets.open("vision/view_mode/$name.png").use {BitmapFactory.decodeStream(it)}
        val rgba=Mat();val source=Mat();Utils.bitmapToMat(bitmap,rgba);bitmap.recycle()
        Imgproc.cvtColor(rgba,source,Imgproc.COLOR_RGBA2RGB);rgba.release()
        val images=mutableMapOf<Int,Mat>();val grays=mutableMapOf<Int,Mat>()
        for(size in 40..128 step 4) {
            val resized=Mat();Imgproc.resize(source,resized,Size(size.toDouble(),size.toDouble()),0.0,0.0,Imgproc.INTER_AREA)
            val a=(size*.22).roundToInt();val b=(size*.78).roundToInt();val inner=resized.submat(Rect(a,a,b-a,b-a))
            images[size]=inner.clone();val g=Mat();Imgproc.cvtColor(inner,g,Imgproc.COLOR_RGB2GRAY);grays[size]=g
            inner.release();resized.release()
        }
        source.release()
        Model(name,when(name) {"astral"->Rect(56,50,238,244);"birdwatch_on"->Rect(56,56,278,235);else->Rect(56,56,278,234)},images,grays)
    }

    var peakScore: Double=0.0;private set
    var lastCandidates: List<ViewIconMatch> = emptyList();private set
    fun find(bitmap: Bitmap,roleId: String?): ViewIconMatch? {
        peakScore=0.0;lastCandidates=emptyList()
        if(!ViewControlReader.supports(roleId) || bitmap.width!=800 || bitmap.height!=500)return null
        Utils.bitmapToMat(bitmap,raw);val crop=raw.submat(Rect(490,260,305,220))
        try {Imgproc.cvtColor(crop,rgb,Imgproc.COLOR_RGBA2RGB)} finally {crop.release()}
        Imgproc.cvtColor(rgb,hsv,Imgproc.COLOR_RGB2HSV);Imgproc.cvtColor(rgb,gray,Imgproc.COLOR_RGB2GRAY)
        if(roleId=="astral")Core.inRange(hsv,Scalar(75.0,60.0,35.0),Scalar(125.0,255.0,255.0),mask)
        else Core.inRange(hsv,Scalar(0.0,80.0,35.0),Scalar(42.0,255.0,255.0),mask)
        Imgproc.morphologyEx(mask,work,Imgproc.MORPH_CLOSE,kernel)
        val proposals=mutableListOf<Proposal>()
        fun collect(input: Mat,circles: Boolean) {
            val contours=ArrayList<MatOfPoint>()
            try {
                Imgproc.findContours(input,contours,hierarchy,Imgproc.RETR_EXTERNAL,Imgproc.CHAIN_APPROX_SIMPLE)
                for(c in contours) {
                    val b=Imgproc.boundingRect(c);val area=Imgproc.contourArea(c)
                    if(area<80 || b.width !in 20..128 || b.height !in 20..128 || b.width.toDouble()/b.height !in .5..2.0)continue
                    if(circles) {
                        if(b.width !in 28..120 || abs(b.width-b.height)>max(b.width,b.height)*.18)continue
                        val points=MatOfPoint2f(*c.toArray());val length=try {Imgproc.arcLength(points,true)}finally{points.release()}
                        if(length<=0 || 4*PI*area/(length*length)<.65)continue
                    }
                    proposals+=Proposal(b,circles)
                }
            } finally {contours.forEach {it.release()}}
        }
        collect(work,false)
        Imgproc.Canny(gray,edges,50.0,120.0)
        // Gray/disabled controls have interrupted rim edges. Close them before measuring circularity.
        Imgproc.morphologyEx(edges,work,Imgproc.MORPH_CLOSE,kernel);collect(work,true)
        val scores=mutableMapOf<String,ViewIconMatch>()
        for(p in proposals.take(12))for(model in models.filter {(it.name=="astral")== (roleId=="astral")}) {
            // The gray rim proposal is slightly outside the colored interior.
            val bounds=if(p.gray)Rect(35,35,280,280) else model.colorBox
            val estimated=max(p.box.width.toDouble()/bounds.width,p.box.height.toDouble()/bounds.height)*350
            for(size in 40..128 step 4) {
                if(abs(size-estimated)>12)continue
                val x=p.box.x-bounds.x*size/350.0;val y=p.box.y-bounds.y*size/350.0
                val a=(size*.22).roundToInt();val b=(size*.78).roundToInt()
                val left=(x+a-8).roundToInt().coerceAtLeast(0);val top=(y+a-8).roundToInt().coerceAtLeast(0)
                val right=(x+b+8).roundToInt().coerceAtMost(rgb.cols());val bottom=(y+b+8).roundToInt().coerceAtMost(rgb.rows())
                val template=(if(p.gray)model.grays else model.images).getValue(size)
                if(right-left<template.cols() || bottom-top<template.rows())continue
                val view=(if(p.gray)gray else rgb).submat(Rect(left,top,right-left,bottom-top))
                try {Imgproc.matchTemplate(view,template,result,Imgproc.TM_CCOEFF_NORMED)}finally{view.release()}
                val mm=Core.minMaxLoc(result);val score=mm.maxVal
                if(!score.isFinite())continue
                peakScore=max(peakScore,score)
                val match=ViewIconMatch(model.name,score,1.0,490+left+mm.maxLoc.x.roundToInt()-a,260+top+mm.maxLoc.y.roundToInt()-a,size,p.gray)
                if(score>(scores[model.name]?.score ?: -1.0))scores[model.name]=match
            }
        }
        lastCandidates=scores.values.sortedByDescending {it.score}
        val best=lastCandidates.firstOrNull() ?: return null
        val other=scores.values.filter {it.key!=best.key}.maxOfOrNull {it.score} ?: 0.0
        return best.copy(margin=best.score-other).takeIf {it.reliable}
    }
    override fun close() {
        models.forEach {m->m.images.values.forEach {it.release()};m.grays.values.forEach {it.release()}}
        listOf(raw,rgb,hsv,gray,mask,work,result,hierarchy,edges,kernel).forEach {it.release()}
    }
    companion object {
        /** Only the caption immediately below this matched control; exclude unrelated task-window text. */
        fun captionBitmap(bitmap: Bitmap,matched: ViewIconMatch): Bitmap {
            val left=(matched.left-8).coerceIn(0,bitmap.width-1)
            val top=(matched.top+(matched.size*.62).toInt()).coerceIn(0,bitmap.height-1)
            val right=(matched.left+matched.size+8).coerceIn(left+1,bitmap.width)
            val bottom=(matched.top+(matched.size*1.30).toInt()).coerceIn(top+1,bitmap.height)
            val crop=Bitmap.createBitmap(bitmap,left,top,right-left,bottom-top)
            return try {Bitmap.createScaledBitmap(crop,crop.width*3,crop.height*3,true)}finally {crop.recycle()}
        }
    }
}
