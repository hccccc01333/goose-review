package com.gooseassist.perception

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.gooseassist.roleintel.BirdwatchControlGate
import com.gooseassist.roleintel.VisionMode
import org.opencv.android.Utils
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import kotlin.math.*

data class BirdwatchControlReading(val mode: VisionMode,val word: String,val captionScore: Double,val margin: Double,
    val iconScore: Double,val redSupport: Double,val redLeak: Double,val normalLensSupport: Double)

/** Public SDF word shapes anchor a same-frame icon check. Cooldown digits never stand in for state. */
class BirdwatchControlReader(context: Context): AutoCloseable {
    private data class Word(val text: String,val image: Mat)
    private data class Caption(val text: String,val score: Double,val x: Int,val y: Int,val width: Int)
    private data class Icon(val key: String,val size: Int,val image: Mat,val mask: Mat,val cross: BooleanArray,val opaque: BooleanArray,val lens: BooleanArray)
    private data class IconMatch(val model: Icon,val score: Double,val x: Int,val y: Int)
    private val words=mutableListOf<Word>()
    private val icons=mutableListOf<Icon>()
    private var anchor: Caption?=null
    private var anchorSize=0
    private var anchorAt=Long.MIN_VALUE
    var lastStatus="not_read";private set
    var lastCaptionScore=0.0;private set
    var lastIconScore=0.0;private set
    init {
        for((file,text) in listOf("observe-sdf.png" to "观察","cancel-sdf.png" to "取消")) {
            val b=context.assets.open("vision/view_mode/$file").use {BitmapFactory.decodeStream(it)}
            val pixels=IntArray(b.width*b.height);b.getPixels(pixels,0,b.width,0,0,b.width,b.height)
            for(threshold in listOf(.42,.46,.50,.54)) {
                val values=ByteArray(pixels.size) {i->(((pixels[i] and 255)/255.0-threshold)*12+.5).coerceIn(0.0,1.0).times(255).roundToInt().toByte()}
                val base=Mat(b.height,b.width,CvType.CV_8UC1);base.put(0,0,values)
                for(h in 8..15) {val image=Mat();Imgproc.resize(base,image,Size((b.width*h.toDouble()/b.height).roundToInt().toDouble(),h.toDouble()),0.0,0.0,Imgproc.INTER_AREA);words+=Word(text,image)}
                base.release()
            }
            b.recycle()
        }
        val source=mutableMapOf<String,Bitmap>()
        for(key in listOf("birdwatch_on","birdwatch_off"))source[key]=context.assets.open("vision/view_mode/$key.png").use {BitmapFactory.decodeStream(it)}
        try {for(size in 40..100 step 4) {
            val normal=Bitmap.createScaledBitmap(source.getValue("birdwatch_on"),size,size,true)
            val np=IntArray(size*size);normal.getPixels(np,0,size,0,0,size,size);normal.recycle()
            val lens=BooleanArray(np.size) {i->val x=i%size;val y=i/size;val dx=x/size.toDouble()-.5;val dy=y/size.toDouble()-.5
                val p=np[i];val sum=(p shr 16 and 255)+(p shr 8 and 255)+(p and 255)
                p ushr 24>180 && sum<255 && dx*dx+dy*dy<.34*.34 &&
                    !(x>=size*.28 && x<size*.72 && y>=size*.20 && y<size*.75)}
            val crossImage=Bitmap.createScaledBitmap(source.getValue("birdwatch_off"),size,size,true)
            val cp=IntArray(size*size);crossImage.getPixels(cp,0,size,0,0,size,size);crossImage.recycle()
            val cross=BooleanArray(cp.size) {red(cp[it])};val opaque=BooleanArray(cp.size) {cp[it] ushr 24>180}
            for(key in source.keys) {
                val image=Bitmap.createScaledBitmap(source.getValue(key),size,size,true)
                val pixels=IntArray(size*size);image.getPixels(pixels,0,size,0,0,size,size)
                val rgba=Mat();val rgb=Mat();Utils.bitmapToMat(image,rgba);image.recycle();Imgproc.cvtColor(rgba,rgb,Imgproc.COLOR_RGBA2RGB);rgba.release()
                val mask=ByteArray(size*size) {i->val x=i%size;val y=i/size
                    if(pixels[i] ushr 24>180 && y>=floor(size*.16) && y<floor(size*.84) && x>=floor(size*.15) && x<floor(size*.85) &&
                        !(y>=floor(size*.20) && y<floor(size*.75) && x>=floor(size*.28) && x<floor(size*.72)))255.toByte() else 0}
                val m=Mat(size,size,CvType.CV_8UC1);m.put(0,0,mask);icons+=Icon(key,size,rgb,m,cross,opaque,lens)
            }
        }}finally {source.values.forEach {it.recycle()}}
    }
    fun read(bitmap: Bitmap, at: Long=android.os.SystemClock.elapsedRealtime()): BirdwatchControlReading? {
        lastStatus="no_caption";lastCaptionScore=0.0;lastIconScore=0.0
        if(bitmap.width!=800 || bitmap.height!=500)return null
        if(anchorAt==Long.MIN_VALUE || at-anchorAt !in 0..2000) {anchor=null;anchorSize=0}
        val pixels=IntArray(210*170);bitmap.getPixels(pixels,0,210,500,300,210,170)
        val bytes=ByteArray(pixels.size) {i->val p=pixels[i];val r=p shr 16 and 255;val g=p shr 8 and 255;val b=p and 255
            if(minOf(r,g,b)>135 && maxOf(r,g,b)-minOf(r,g,b)<80)255.toByte() else 0}
        val binary=Mat(170,210,CvType.CV_8UC1);binary.put(0,0,bytes)
        val dilated=Mat();val hierarchy=Mat();val kernel=Mat.ones(1,3,CvType.CV_8UC1);val contours=mutableListOf<MatOfPoint>()
        try {
            Imgproc.dilate(binary,dilated,kernel);Imgproc.findContours(dilated,contours,hierarchy,Imgproc.RETR_EXTERNAL,Imgproc.CHAIN_APPROX_SIMPLE)
            val regions=contours.map {Imgproc.boundingRect(it)}.filter {it.width in 10..45 && it.height in 6..21}.map {
                val x=max(0,it.x-3);val y=max(0,it.y-3);Rect(x,y,min(210,it.x+it.width+3)-x,min(170,it.y+it.height+3)-y)
            }
            val cached=anchor?.let {a->
                val x=(a.x-500-4).coerceIn(0,209);val y=(a.y-300-4).coerceIn(0,169)
                Rect(x,y,min(210-x,a.width+8),min(170-y,24))
            }
            var captions=findWords(binary,cached?.let {listOf(it)} ?: regions)
            if(cached!=null && captions.values.maxOfOrNull {it.score}?.let {it>=.62}!=true)captions=findWords(binary,regions)
            if(captions.values.maxOfOrNull {it.score}?.let {it>=.62}!=true)captions=findWords(binary,listOf(Rect(0,0,210,170)))
            val best=captions.values.maxByOrNull {it.score} ?: return null
            val margin=best.score-(captions.values.filter {it.text!=best.text}.maxOfOrNull {it.score} ?: 0.0)
            lastCaptionScore=best.score
            if(best.score<.62 || margin<.12) {lastStatus="caption_ambiguous";return null}
            val key=if(best.text=="取消")"birdwatch_off" else "birdwatch_on"
            val rgba=Mat();val rgb=Mat();val result=Mat();var found: IconMatch?=null
            try {
                Utils.bitmapToMat(bitmap,rgba);Imgproc.cvtColor(rgba,rgb,Imgproc.COLOR_RGBA2RGB)
                fun search(models: List<Icon>) {for(model in models) {
                    val left=(best.x+best.width/2.0-model.size/2.0).roundToInt()-8
                    val top=(best.y-model.size*.8).roundToInt()-8
                    if(left<0 || top<0 || left+model.size+16>800 || top+model.size+16>500)continue
                    val roi=rgb.submat(Rect(left,top,model.size+16,model.size+16))
                    try {Imgproc.matchTemplate(roi,model.image,result,Imgproc.TM_CCORR_NORMED,model.mask)}finally {roi.release()}
                    val mm=Core.minMaxLoc(result)
                    if(mm.maxVal.isFinite() && mm.maxVal>(found?.score ?: -1.0))found=IconMatch(model,mm.maxVal,left+mm.maxLoc.x.roundToInt(),top+mm.maxLoc.y.roundToInt())
                }}
                val candidates=icons.filter {it.key==key}
                search(if(anchorSize>0)candidates.filter {abs(it.size-anchorSize)<=8} else candidates)
                if(anchorSize>0 && (found?.score ?: 0.0)<.80)search(candidates)
            } finally {rgba.release();rgb.release();result.release()}
            val match=found ?: return null
            lastIconScore=match.score
            val actual=IntArray(match.model.size*match.model.size);bitmap.getPixels(actual,0,match.model.size,match.x,match.y,match.model.size,match.model.size)
            var expected=0;var supported=0;var redCount=0;var leaked=0;var lensCount=0;var lensDark=0
            for(i in actual.indices) {
                if(match.model.cross[i]) {expected++;if(red(actual[i]))supported++}
                if(match.model.opaque[i] && red(actual[i])) {redCount++;if(!match.model.cross[i])leaked++}
                if(match.model.lens[i]) {
                    lensCount++;val p=actual[i]
                    if((p shr 16 and 255)+(p shr 8 and 255)+(p and 255)<435)lensDark++
                }
            }
            val support=if(expected>0)supported.toDouble()/expected else 0.0
            val leak=if(redCount>0)leaked.toDouble()/redCount else 0.0
            val lensSupport=if(lensCount>0)lensDark.toDouble()/lensCount else 0.0
            val mode=BirdwatchControlGate.mode(best.text,best.score,margin,match.score,support,leak,lensSupport)
            lastStatus=if(mode==null && best.text=="观察" && lensSupport<.60)"binocular_lens_unverified" else if(mode==null)"caption_icon_disagree" else "caption_and_control"
            if(mode!=null) {anchor=best;anchorSize=match.model.size;anchorAt=at}
            return mode?.let {BirdwatchControlReading(it,best.text,best.score,margin,match.score,support,leak,lensSupport)}
        } finally {binary.release();dilated.release();hierarchy.release();kernel.release();contours.forEach {it.release()}}
    }
    private fun findWords(binary: Mat,regions: List<Rect>): Map<String,Caption> {
        val scores=mutableMapOf<String,Caption>();val result=Mat()
        try {for(box in regions) {
            val roi=binary.submat(box)
            try {for(word in words) {
                if(word.image.cols()>roi.cols() || word.image.rows()>roi.rows())continue
                Imgproc.matchTemplate(roi,word.image,result,Imgproc.TM_CCOEFF_NORMED);val mm=Core.minMaxLoc(result)
                if(mm.maxVal.isFinite() && mm.maxVal>(scores[word.text]?.score ?: -1.0))scores[word.text]=Caption(word.text,mm.maxVal,
                    500+box.x+mm.maxLoc.x.roundToInt(),300+box.y+mm.maxLoc.y.roundToInt(),word.image.cols())
            }}finally {roi.release()}
        }}finally {result.release()}
        return scores
    }
    override fun close() {words.forEach {it.image.release()};icons.forEach {it.image.release();it.mask.release()}}
    companion object {
        private fun red(p: Int): Boolean {val r=p shr 16 and 255;val g=p shr 8 and 255;val b=p and 255;return r>80 && g<r*.45 && b<r*.45}
    }
}
