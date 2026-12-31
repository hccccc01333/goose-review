package com.gooseassist.perception

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.gooseassist.roleintel.EngineerCircle
import org.opencv.android.Utils
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import kotlin.math.*

/** A source-image candidate reader for the public Template_DestroyDuck; not the detector glow reader. */
class EngineerRangeReader(context: Context): AutoCloseable {
    private val rgba=Mat();private val gray=Mat();private val chroma=Mat();private val proposals=Mat()
    private val alpha: Double
    init {
        val image=context.assets.open("vision/engineer/fill.png").use {BitmapFactory.decodeStream(it)}
        // Actual public sprite opacity, multiplied by the red UI tint opacity in MapUI.
        alpha=(image.getPixel(image.width/2,image.height/2) and 255)/255.0*.498
        image.recycle()
    }
    fun read(bitmap: Bitmap): List<EngineerCircle> {
        val scaled=if(bitmap.width>800)Bitmap.createScaledBitmap(bitmap,800,(bitmap.height*800.0/bitmap.width).roundToInt(),true) else bitmap
        val width=scaled.width;val height=scaled.height
        val pixels=IntArray(width*height)
        try {Utils.bitmapToMat(scaled,rgba);scaled.getPixels(pixels,0,width,0,0,width,height)}finally {if(scaled!==bitmap)scaled.recycle()}
        // Room labels and walls can break the grayscale rim. Red excess preserves the tinted circle
        // over textured rooms while suppressing white map text; the original rim/blend checks follow.
        val red=ByteArray(pixels.size) {i->
            val p=pixels[i];(((p ushr 16) and 255)-maxOf((p ushr 8) and 255,p and 255)).coerceAtLeast(0).toByte()
        }
        chroma.create(height,width,CvType.CV_8UC1);chroma.put(0,0,red)
        Imgproc.cvtColor(rgba,gray,Imgproc.COLOR_RGBA2GRAY)
        val candidates=mutableListOf<DoubleArray>()
        for(input in listOf(chroma,gray)) {
            Imgproc.HoughCircles(input,proposals,Imgproc.HOUGH_GRADIENT_ALT,1.5,24.0,300.0,.9,
                (width*.0175).roundToInt().coerceAtLeast(12),(width*.115).roundToInt())
            if(proposals.cols()>256)return emptyList()
            for(i in 0 until proposals.cols())candidates+=proposals.get(0,i)
        }
        val result=mutableListOf<EngineerCircle>()
        fun pixel(x: Double,y: Double)=pixels[y.roundToInt().coerceIn(0,height-1)*width+x.roundToInt().coerceIn(0,width-1)]
        fun channel(p: Int,c: Int)=(p ushr (16-c*8)) and 255
        fun brightness(p: Int)=(channel(p,0)+channel(p,1)+channel(p,2))/3.0
        for(values in candidates) {
            var best=0.0;var bestSize=0.0;var bestX=values[0];var bestY=values[1]
            // Hough's 1.5px centre quantisation can move rim samples onto labels/walls.
            // Refine within one Hough cell instead of relaxing the rim/blend thresholds.
            for(ox in listOf(0.0,-1.5,1.5))for(oy in listOf(0.0,-1.5,1.5))for(factor in listOf(.96,1.0,1.04,1.08)) {
                val cx=values[0]+ox;val cy=values[1]+oy
                val size=values[2]*2*factor
                if(cx-size*.54<0 || cy-size*.54<0 || cx+size*.54>=width || cy+size*.54>=height)continue
                var edges=0;var blends=0;var tintedRays=0
                for(i in 0 until 24) {
                    val angle=i*PI/12;val dx=cos(angle)*size;val dy=sin(angle)*size
                    val inside=pixel(cx+dx*.40,cy+dy*.40);val rim=pixel(cx+dx*.477,cy+dy*.477);val outside=pixel(cx+dx*.53,cy+dy*.53)
                    if(brightness(rim)+8<maxOf(brightness(inside),brightness(outside)))edges++
                    var error=0.0
                    for(c in 0..2)error+=abs(channel(inside,c)-(channel(outside,c)*(1-alpha)+(if(c==0)255 else 0)*alpha))
                    if(error/3<28)blends++
                    // The public fill is translucent: red is at least 255*alpha and the other
                    // channels at most 255*(1-alpha). A green/blue room need not look red-dominant.
                    // Several interior samples plus a stronger rim tolerate labels across the ring.
                    val tinted=listOf(.15,.25,.35,.40).count {r->
                        val p=pixel(cx+dx*r,cy+dy*r);val red=channel(p,0);val other=maxOf(channel(p,1),channel(p,2))
                        red>=255*alpha-12 && red<245 && other>=10 && other<=255*(1-alpha)+12
                    }
                    if(tinted>=2)tintedRays++
                }
                if(edges<20 || blends<18 && (edges<22 || tintedRays<20 || blends<8))continue
                val quality=minOf(edges/24.0,maxOf(blends,tintedRays)/24.0)
                if(quality>best) {best=quality;bestSize=size;bestX=cx;bestY=cy}
            }
            if(bestSize==0.0)continue
            val sx=bitmap.width.toFloat()/width;val sy=bitmap.height.toFloat()/height
            val circle=EngineerCircle((bestX*sx).toFloat(),(bestY*sy).toFloat(),(bestSize*maxOf(sx,sy)/2).toFloat(),best.toFloat())
            if(circle.x-circle.radius<0 || circle.y-circle.radius<0 || circle.x+circle.radius>=bitmap.width || circle.y+circle.radius>=bitmap.height)continue
            if(result.none {hypot(it.x-circle.x,it.y-circle.y)<maxOf(it.radius,circle.radius)})result+=circle
        }
        return if(result.size>15)emptyList() else result.sortedWith(compareBy<EngineerCircle> {it.x}.thenBy {it.y})
    }
    override fun close() {listOf(rgba,gray,chroma,proposals).forEach {it.release()}}
}
