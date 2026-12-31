package com.gooseassist.perception

import com.gooseassist.roleintel.ScanMapFit
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import kotlin.math.*

/** Immutable source patches validate each new screenshot. Never propagate from a guessed/shifted template. */
class ScanMapPatchCache: AutoCloseable {
    private data class Anchor(val rect: Rect,val image: Mat,val reference: Point)
    private var seed: ScanMapFit?=null
    private var sourceWidth=0;private var sourceHeight=0;private var uses=0
    private var anchors=emptyList<Anchor>()
    private val scores=Mat()

    fun locate(gray: Mat): ScanMapFit? {
        val fit=seed ?: return null
        if(gray.cols()!=sourceWidth || gray.rows()!=sourceHeight || uses>=15) {reset();return null}
        val matches=mutableListOf<ScanPatchMatch>()
        for(anchor in anchors) {
            val box=anchor.rect
            val region=gray.submat(Rect(box.x-6,box.y-6,box.width+12,box.height+12))
            try {Imgproc.matchTemplate(region,anchor.image,scores,Imgproc.TM_CCOEFF_NORMED)}finally {region.release()}
            val best=Core.minMaxLoc(scores);val score=best.maxVal
            val x=best.maxLoc.x.roundToInt();val y=best.maxLoc.y.roundToInt()
            if(!score.isFinite() || score<.92 || x !in 1 until scores.cols()-1 || y !in 1 until scores.rows()-1)continue
            fun offset(left: Double,center: Double,right: Double): Double {
                val denominator=left-2*center+right
                return if(abs(denominator)<1e-9)0.0 else (.5*(left-right)/denominator).coerceIn(-.5,.5)
            }
            val dx=x-6+offset(scores.get(y,x-1)[0],score,scores.get(y,x+1)[0])
            val dy=y-6+offset(scores.get(y-1,x)[0],score,scores.get(y+1,x)[0])
            // A straight edge has many equally good translations; do not let it vote.
            Imgproc.rectangle(scores,Rect((x-2).coerceAtLeast(0),(y-2).coerceAtLeast(0),
                min(5,scores.cols()-(x-2).coerceAtLeast(0)),min(5,scores.rows()-(y-2).coerceAtLeast(0))),Scalar(-1.0),Imgproc.FILLED)
            if(score-Core.minMaxLoc(scores).maxVal<.02)continue
            matches+=ScanPatchMatch(dx,dy,anchor.reference.x/fit.width,anchor.reference.y/fit.height,score.coerceAtMost(1.0))
        }
        val verified=ScanPatchConsensus.verify(matches,anchors.size,hypot(fit.a,fit.c))
        if(verified==null) {reset();return null}
        uses++
        return fit.copy(tx=fit.tx-fit.a*verified.shiftX-fit.b*verified.shiftY,
            ty=fit.ty-fit.c*verified.shiftX-fit.d*verified.shiftY,verification=verified)
    }

    fun remember(gray: Mat,fit: ScanMapFit,source: List<Point>,reference: List<Point>) {
        reset();require(fit.verification==null)
        val size=(80/hypot(fit.a,fit.c)).roundToInt().coerceIn(24,52)
        val mean=MatOfDouble();val deviation=MatOfDouble()
        val candidates=mutableListOf<Pair<Rect,Point>>()
        try {source.indices.forEach {i->
            val q=source[i];val x=(q.x-size/2.0).roundToInt();val y=(q.y-size/2.0).roundToInt()
            if(x<6 || y<6 || x+size+6>gray.cols() || y+size+6>gray.rows())return@forEach
            val patch=gray.submat(Rect(x,y,size,size))
            val distinctive=try {
                Core.meanStdDev(patch,mean,deviation)
                if(deviation.toArray().first()<20)false else {
                    val region=gray.submat(Rect(x-6,y-6,size+12,size+12))
                    try {Imgproc.matchTemplate(region,patch,scores,Imgproc.TM_CCOEFF_NORMED)}finally {region.release()}
                    val center=scores.get(6,6)[0]
                    Imgproc.rectangle(scores,Rect(4,4,5,5),Scalar(-1.0),Imgproc.FILLED)
                    center-Core.minMaxLoc(scores).maxVal>=.02
                }
            }finally {patch.release()}
            if(distinctive)candidates+=Rect(x,y,size,size) to reference[i]
        }}finally {mean.release();deviation.release()}
        if(candidates.size<5)return
        val selected=mutableListOf<Pair<Rect,Point>>()
        while(selected.size<12 && candidates.isNotEmpty()) {
            fun separation(p: Point)=selected.minOfOrNull {(_,other)->hypot((p.x-other.x)/fit.width,(p.y-other.y)/fit.height)} ?: 1.0
            val next=candidates.maxBy {separation(it.second)}
            if(selected.isNotEmpty() && separation(next.second)<.1)break
            selected+=next;candidates.remove(next)
        }
        if(selected.size<5)return
        anchors=selected.map {(box,p)->val region=gray.submat(box)
            try {Anchor(box,region.clone(),Point(p.x,p.y))}finally {region.release()}
        }
        seed=fit;sourceWidth=gray.cols();sourceHeight=gray.rows()
    }
    fun reset() {anchors.forEach {it.image.release()};anchors=emptyList();seed=null;uses=0;sourceWidth=0;sourceHeight=0}
    override fun close() {reset();scores.release()}
}
