package com.gooseassist.perception

import android.content.Context
import android.graphics.Bitmap
import org.opencv.android.Utils
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import org.opencv.objdetect.HOGDescriptor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

data class CorpseCandidate(val x: Float,val y: Float,val confidence: Float,val ground: ScreenGround=ScreenGround(x,y,false,8f),
    val colorNumber: Int=0,val colorProbability: Float=0f,val colorHue: Float=0f,val colorSaturation: Float=0f,
    val colorValue: Float=0f,val colorPixels: Int=0,val colorRegion: Int=0)

/** Visible corpse-pose detector with a full-shape and a partial-view head. */
class CorpseDetector(context: Context): AutoCloseable {
    private val config=context.assets.open("vision/corpse_identity.json").bufferedReader().use {org.json.JSONObject(it.readText())}
    private val threshold=config.getDouble("threshold").toFloat()
    private val model=loadModel(context.assets.open("vision/corpse_identity.bin").use {it.readBytes()})
    private val colorModel=loadColorModel(context.assets.open("vision/corpse_color.bin").use {it.readBytes()})
    private val hog=HOGDescriptor(Size(24.0,24.0),Size(12.0,12.0),Size(6.0,6.0),Size(6.0,6.0),9,1,-1.0,0,.2,false,64,false)
    private val raw=Mat();private val rgb=Mat();private val hsv=Mat();private val red=Mat();private val red2=Mat()
    private val crop48=Mat();private val cropGray48=Mat();private val cropGray24=Mat()
    private val hsv48=Mat();private val red48=Mat();private val red48b=Mat();private val red48Copy=Mat()
    private val ringNear=Mat();private val ringInner=Mat();private val ring=Mat()
    private val values=MatOfFloat();private val hierarchy=Mat();private val hierarchy48=Mat()
    private val kernel=Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE,Size(3.0,3.0))
    fun detect(bitmap: Bitmap): List<CorpseCandidate> {
        if(FullMapOcclusion.isOpen(bitmap))return emptyList()
        Utils.bitmapToMat(bitmap,raw);Imgproc.cvtColor(raw,rgb,Imgproc.COLOR_RGBA2RGB)
        Imgproc.cvtColor(rgb,hsv,Imgproc.COLOR_RGB2HSV)
        Core.inRange(hsv,Scalar(0.0,150.0,75.0),Scalar(12.0,255.0,255.0),red)
        Core.inRange(hsv,Scalar(170.0,150.0,75.0),Scalar(180.0,255.0,255.0),red2);Core.bitwise_or(red,red2,red)
        val contours=ArrayList<MatOfPoint>();val output=mutableListOf<CorpseCandidate>()
        try {
            Imgproc.findContours(red,contours,hierarchy,Imgproc.RETR_EXTERNAL,Imgproc.CHAIN_APPROX_SIMPLE)
            val features=FloatArray(model.nHog+model.nColor)
            val colorFeatures=FloatArray(25)
            for(c in contours) {
                val b=Imgproc.boundingRect(c)
                if(b.width !in 12..40 || b.height !in 9..35 || b.x !in 90..740 || b.y !in 120..489 ||
                    b.x>565 && b.y>330 || Imgproc.contourArea(c)<=65)continue
                val left=(b.x-6).coerceAtLeast(0);val top=(b.y-11).coerceAtLeast(0)
                val right=(b.x+b.width+6).coerceAtMost(800);val bottom=(b.y+b.height+4).coerceAtMost(500)
                val crop=rgb.submat(Rect(left,top,right-left,bottom-top))
                try {Imgproc.resize(crop,crop48,Size(48.0,48.0),0.0,0.0,Imgproc.INTER_LINEAR)}finally {crop.release()}
                Imgproc.cvtColor(crop48,cropGray48,Imgproc.COLOR_RGB2GRAY)
                Imgproc.resize(cropGray48,cropGray24,Size(24.0,24.0))
                hog.compute(cropGray24,values);val hf=values.toArray()
                if(hf.size!=model.nHog)continue
                System.arraycopy(hf,0,features,0,model.nHog)
                colorFeatures(crop48,colorFeatures)
                val colorStats=colorStats()
                System.arraycopy(colorFeatures,0,features,model.nHog,colorFeatures.size)
                var full=model.biasFull;var partial=model.biasPartial
                for(i in features.indices) {
                    val z=(features[i]-model.mean[i])/model.scale[i]
                    full+=z*model.weightsFull[i];partial+=z*model.weightsPartial[i]
                }
                val probability=(1/(1+exp(-max(full,partial).toDouble()))).toFloat()
                if(probability<threshold)continue
                val structure=ByteArray(48*48*3);hsv48.get(0,0,structure)
                if(!CorpseStructure.hasVisibleBone(structure))continue
                val (number,colorProbability)=colorHead(colorFeatures)
                output+=CorpseCandidate((b.x+b.width/2f)/800,(b.y+b.height/2f)/500,probability,
                    ScreenGround((b.x+b.width/2f)/800,(b.y+b.height+2f)/500,false,6f),number,colorProbability,
                    colorStats[0],colorStats[1],colorStats[2],colorStats[3].toInt(),colorStats[4].toInt())
            }
        }finally {contours.forEach {it.release()}}
        return output
    }

    /** 25 colour-ring features shared by the detector and the number verification head. */
    private fun colorFeatures(crop48: Mat,out: FloatArray) {
        Imgproc.cvtColor(crop48,hsv48,Imgproc.COLOR_RGB2HSV)
        Core.inRange(hsv48,Scalar(0.0,150.0,75.0),Scalar(12.0,255.0,255.0),red48)
        Core.inRange(hsv48,Scalar(170.0,150.0,75.0),Scalar(180.0,255.0,255.0),red48b)
        Core.bitwise_or(red48,red48b,red48)
        Imgproc.dilate(red48,ringNear,kernel,Point(-1.0,-1.0),2)
        Imgproc.dilate(red48,ringInner,kernel,Point(-1.0,-1.0),1)
        Core.subtract(ringNear,ringInner,ring)
        val hsvBytes=ByteArray(48*48*3);hsv48.get(0,0,hsvBytes)
        val ringBytes=ByteArray(48*48);ring.get(0,0,ringBytes)
        val hueHist=FloatArray(18);val valueHist=FloatArray(3)
        var ringCount=0;var chromaCount=0;var lowCount=0
        for(i in 0 until 48*48) {
            if(ringBytes[i].toInt()==0)continue
            val h=hsvBytes[i*3].toInt() and 255;val s=hsvBytes[i*3+1].toInt() and 255;val v=hsvBytes[i*3+2].toInt() and 255
            if((h<12 || h>170) && s>150 && v>75)continue
            ringCount++
            if(s>=80 && v>=40) {chromaCount++;hueHist[min(17,h/10)]+=1f}
            else if(s<80) {lowCount++;valueHist[if(v<60) 0 else if(v<160) 1 else 2]+=1f}
        }
        if(chromaCount>0)for(i in hueHist.indices)hueHist[i]/=chromaCount
        if(lowCount>0)for(i in valueHist.indices)valueHist[i]/=lowCount
        System.arraycopy(hueHist,0,out,0,18)
        System.arraycopy(valueHist,0,out,18,3)
        out[21]=if(ringCount>0)chromaCount.toFloat()/ringCount else 0f
        red48.copyTo(red48Copy)
        val cs=ArrayList<MatOfPoint>()
        try {
            Imgproc.findContours(red48Copy,cs,hierarchy48,Imgproc.RETR_EXTERNAL,Imgproc.CHAIN_APPROX_SIMPLE)
            var best:MatOfPoint?=null;var bestArea=0.0
            for(contour in cs) {val area=Imgproc.contourArea(contour);if(area>bestArea) {bestArea=area;best=contour}}
            if(best!=null) {
                val bb=Imgproc.boundingRect(best)
                out[22]=(bestArea/max(1.0,bb.width.toDouble()*bb.height)).toFloat()
                out[23]=min(bb.width,bb.height).toFloat()/max(1,max(bb.width,bb.height))
                out[24]=(bestArea/(48.0*48.0)).toFloat()
            } else {out[22]=0f;out[23]=0f;out[24]=0f}
        }finally {cs.forEach {it.release()}}
    }

    /** Median hue/saturation/value of the outer feather above the red cut surface. */
    private fun colorStats(): FloatArray {
        val redBytes=ByteArray(48*48);red48.get(0,0,redBytes)
        var minY=48;var maxY=-1
        for(i in redBytes.indices)if(redBytes[i].toInt()!=0) {
            val y=i/48;if(y<minY)minY=y;if(y>maxY)maxY=y
        }
        if(maxY<0)return floatArrayOf(0f,0f,0f,0f)
        val limit=max(3,minY+((maxY-minY)*.45f).toInt())
        val hsvBytes=ByteArray(48*48*3);hsv48.get(0,0,hsvBytes)
        val ringBytes=ByteArray(48*48);ring.get(0,0,ringBytes)
        val hs=IntArray(48*48);val ss=IntArray(48*48);val vs=IntArray(48*48);var count=0
        for(i in 0 until 48*48) {
            if(ringBytes[i].toInt()==0)continue
            if(i/48>=limit)continue
            val h=hsvBytes[i*3].toInt() and 255;val s=hsvBytes[i*3+1].toInt() and 255;val v=hsvBytes[i*3+2].toInt() and 255
            if((h<12 || h>170) && s>150 && v>75)continue
            if(s<70 || v<30)continue
            hs[count]=h;ss[count]=s;vs[count]=v;count++
        }
        if(count<6)return wholeColorStats(hsvBytes)
        fun median(a: IntArray): Float {
            val sorted=a.copyOf(count);sorted.sort()
            return if(count%2==1)sorted[count/2].toFloat() else (sorted[count/2-1]+sorted[count/2])/2f
        }
        return floatArrayOf(median(hs)*2f,median(ss)/255f,median(vs)/255f,count.toFloat(),1f)
    }

    /** Whole-crop fallback for a corpse clipped by the screen edge; family only. */
    private fun wholeColorStats(hsvBytes: ByteArray): FloatArray {
        val hs=IntArray(48*48);val ss=IntArray(48*48);val vs=IntArray(48*48);var count=0
        for(i in 0 until 48*48) {
            val h=hsvBytes[i*3].toInt() and 255;val s=hsvBytes[i*3+1].toInt() and 255;val v=hsvBytes[i*3+2].toInt() and 255
            if((h<12 || h>170) && s>150 && v>75)continue
            if(s<70 || v<30)continue
            hs[count]=h;ss[count]=s;vs[count]=v;count++
        }
        if(count<20)return floatArrayOf(0f,0f,0f,0f,0f)
        fun median(a: IntArray): Float {
            val sorted=a.copyOf(count);sorted.sort()
            return if(count%2==1)sorted[count/2].toFloat() else (sorted[count/2-1]+sorted[count/2])/2f
        }
        return floatArrayOf(median(hs)*2f,median(ss)/255f,median(vs)/255f,count.toFloat(),2f)
    }

    /** Top outer-feather colour class. Number 1..15; 0 means no usable colour. */
    private fun colorHead(features: FloatArray): Pair<Int,Float> {
        val z=FloatArray(colorModel.nFeatures) {(features[it]-colorModel.mean[it])/colorModel.scale[it]}
        val logits=FloatArray(colorModel.nClasses)
        var best=0;var maximum=Float.NEGATIVE_INFINITY
        for(c in 0 until colorModel.nClasses) {
            var score=colorModel.bias[c];val offset=c*colorModel.nFeatures
            for(i in z.indices)score+=z[i]*colorModel.weights[offset+i]
            logits[c]=score;if(score>maximum) {maximum=score;best=c}
        }
        var sum=0.0
        for(value in logits)sum+=exp((value-maximum).toDouble())
        val probability=(1.0/sum).toFloat()
        return (best+1) to probability
    }

    private class LinearModel(val nHog: Int,val nColor: Int,val mean: FloatArray,val scale: FloatArray,
        val biasFull: Float,val weightsFull: FloatArray,val biasPartial: Float,val weightsPartial: FloatArray)
    private class ColorModel(val nFeatures: Int,val nClasses: Int,val mean: FloatArray,val scale: FloatArray,
        val weights: FloatArray,val bias: FloatArray)

    private fun loadModel(bytes: ByteArray): LinearModel {
        val buffer=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic=ByteArray(4);buffer.get(magic)
        require(String(magic,Charsets.US_ASCII)=="GCV3") {"unsupported corpse model"}
        val nHog=buffer.getInt();val nColor=buffer.getInt();val n=nHog+nColor
        val mean=FloatArray(n){buffer.getFloat()};val scale=FloatArray(n){buffer.getFloat()}
        val biasFull=buffer.getFloat();val weightsFull=FloatArray(n){buffer.getFloat()}
        val biasPartial=buffer.getFloat();val weightsPartial=FloatArray(n){buffer.getFloat()}
        require(!buffer.hasRemaining()) {"corpse model size"}
        return LinearModel(nHog,nColor,mean,scale,biasFull,weightsFull,biasPartial,weightsPartial)
    }
    private fun loadColorModel(bytes: ByteArray): ColorModel {
        val buffer=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic=ByteArray(4);buffer.get(magic)
        require(String(magic,Charsets.US_ASCII)=="GCC1") {"unsupported corpse colour model"}
        val nFeatures=buffer.getInt();val nClasses=buffer.getInt()
        val mean=FloatArray(nFeatures){buffer.getFloat()};val scale=FloatArray(nFeatures){buffer.getFloat()}
        val weights=FloatArray(nFeatures*nClasses){buffer.getFloat()}
        val bias=FloatArray(nClasses){buffer.getFloat()}
        require(!buffer.hasRemaining()) {"corpse colour model size"}
        return ColorModel(nFeatures,nClasses,mean,scale,weights,bias)
    }

    override fun close() {
        listOf(raw,rgb,hsv,red,red2,crop48,cropGray48,cropGray24,hsv48,red48,red48b,red48Copy,
            ringNear,ringInner,ring,values,hierarchy,hierarchy48,kernel).forEach {it.release()}
    }
}
