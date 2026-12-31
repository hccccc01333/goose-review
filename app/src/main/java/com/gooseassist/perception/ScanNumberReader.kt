package com.gooseassist.perception

import android.content.Context
import android.graphics.BitmapFactory
import com.gooseassist.roleintel.ScanSpot
import org.json.JSONObject
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import kotlin.math.*

/** Digit shape and original white frame must agree; color can only reject an identity.
 * Resource reconstructions are not real awakened-game validation. Output stays a candidate. */
class ScanNumberReader(private val context: Context,private val decision: ((JSONObject)->Unit)?=null,nativeGlyphs: Boolean=true,
    private val cropComponents: Boolean=true,precomputeGeometry: Boolean=true): AutoCloseable {
    private data class Seed(val x: Double,val y: Double,val scale: Double)
    private val settings=JSONObject(context.assets.open("vision/scan_numbers/templates.json").bufferedReader().use {it.readText()})
    private val threshold=settings.getDouble("scoreThreshold")
    private val distanceRatio=settings.getDouble("distanceRatioThreshold")
    private val lastDigitThreshold=settings.getDouble("lastDigitScoreThreshold")
    private fun separated(best: Double,next: Double)=best.isFinite() && next.isFinite() &&
        (1-best).coerceAtLeast(0.0)<=distanceRatio*(1-next).coerceAtLeast(0.0) && best>next
    private fun pixels(file: String): IntArray {
        val image=context.assets.open("vision/scan_numbers/$file").use {BitmapFactory.decodeStream(it)}
        return try {IntArray(image.width*image.height).also {image.getPixels(it,0,image.width,0,0,image.width,image.height)}}finally {image.recycle()}
    }
    private val used=(0 until 36).flatMap {y->(0 until 32).filter {x->hypot(x-15.5,y-18.0)<12}.map {x->x to y}}
    private val rightIndices=used.indices.filter {used[it].first>=16}
    private val matcher=settings.getJSONArray("templates").let {list->(0 until list.length()).flatMap {i->
        val row=list.getJSONObject(i);val rgba=pixels(row.getString("file"))
        (-2..2).flatMap {sy->(-2..2).map {sx->
            val face=FloatArray(used.size);val alpha=FloatArray(used.size)
            used.forEachIndexed {index,(x,y)->
                val px=x+sx*.5;val py=y+sy*.5;val ix=floor(px).toInt();val iy=floor(py).toInt()
                for(dy in 0..1)for(dx in 0..1) {
                    val weight=(if(dx==0)1-(px-ix) else px-ix)*(if(dy==0)1-(py-iy) else py-iy)
                    val pixel=rgba[(iy+dy)*32+ix+dx];val a=(pixel ushr 24)/255.0
                    alpha[index]+=(a*weight).toFloat();face[index]+=((pixel and 255)*a*weight).toFloat()
                }
            }
            ScanGlyphTemplate(row.getInt("number"),face,alpha,face.sumOf {it.toDouble()*it},
                face.indices.sumOf {face[it].toDouble()*alpha[it]},alpha.sumOf {it.toDouble()*it},
                rightIndices.sumOf {face[it].toDouble()*face[it]},rightIndices.sumOf {face[it].toDouble()*alpha[it]},
                rightIndices.sumOf {alpha[it].toDouble()*alpha[it]})
        }}
    }}.let {ScanGlyphMatcher(it,rightIndices,nativeGlyphs)}
    var lastProfile=ScanNumberProfile();private set
    private val frame=pixels("frame.png")
    private val mask=Mat();private val labels=Mat();private val stats=Mat();private val centers=Mat()
    private val rgb=Mat();private val hsv=Mat()
    private val patch=Mat();private val small=Mat();private val warp=Mat(2,3,CvType.CV_64FC1)
    private val angles=(0 until 48).map {cos(it*Math.PI/24) to sin(it*Math.PI/24)}
    private val circleGrid=if(precomputeGeometry)ScanCircleGrid() else null

    private fun refine(gray: ByteArray,width: Int,height: Int,x: Double,y: Double,scale: Double): ScanCircleFit {
        circleGrid?.let {return it.fit(gray,width,height,x,y,scale)}
        fun sample(px: Double,py: Double): Double {
            val fx=px.coerceIn(0.0,width-1.001);val fy=py.coerceIn(0.0,height-1.001)
            val ix=fx.toInt();val iy=fy.toInt();val dx=fx-ix;val dy=fy-iy
            return (gray[iy*width+ix].toInt() and 255)*(1-dx)*(1-dy)+(gray[iy*width+ix+1].toInt() and 255)*dx*(1-dy)+
                (gray[(iy+1)*width+ix].toInt() and 255)*(1-dx)*dy+(gray[(iy+1)*width+ix+1].toInt() and 255)*dx*dy
        }
        var best=ScanCircleFit(x,y,scale,Double.NEGATIVE_INFINITY)
        for(oy in -3..3)for(ox in -3..3)for(step in -6..6) {
            val cx=x+ox*.5;val cy=y+oy*.5;val s=scale*(1+step*.02)
            var contrast=0.0
            for((cosine,sine) in angles) {
                fun radial(radius: Double)=sample(cx+cosine*s*radius,cy+sine*s*radius)
                contrast+=radial(27.5)-.5*radial(23.0)-.5*radial(32.0)
            }
            contrast/=angles.size
            if(contrast>best.contrast)best=ScanCircleFit(cx,cy,s,contrast)
        }
        return best
    }

    fun read(rgba: Mat,gray: Mat,bounds: ScanSearchBounds): List<ScanSpot> {
        val started=System.nanoTime();var frameNanos=0L;var refineNanos=0L;var matchNanos=0L
        var componentPixels=0L
        var refined=0;var classified=0
        val seeds=mutableListOf<Seed>()
        fun addSeeds(color: Boolean) {
            // Empty exterior pixels cannot connect foreground components. Cropping
            // their bounding box preserves every region; restore offsets below.
            val extent=if(cropComponents)Imgproc.boundingRect(mask) else Rect(0,0,mask.cols(),mask.rows())
            if(extent.width==0 || extent.height==0)return
            componentPixels+=extent.width.toLong()*extent.height
            val active=mask.submat(extent)
            val n=try {Imgproc.connectedComponentsWithStats(active,labels,stats,centers)}finally {active.release()}
            val boxes=IntArray(n*5);stats.get(0,0,boxes)
            for(i in 1 until n) {
                val k=i*5;val w=boxes[k+2];val h=boxes[k+3]
                if(w !in 14..70 || h !in 14..70 || w.toDouble()/h !in .88..1.12 || boxes[k+4]<30)continue
                val scale=(w+h)/if(color)108.0 else 116.0
                seeds+=Seed(boxes[k]+extent.x+bounds.left+w/2.0+(if(color)scale else 0.0),
                    boxes[k+1]+extent.y+bounds.top+h/2.0-(if(color)1.5*scale else 0.0),scale)
            }
        }
        val field=rgba.submat(Rect(bounds.left,bounds.top,bounds.width,bounds.height))
        try {
            Core.inRange(field,Scalar(175.0,175.0,175.0,0.0),Scalar(255.0,255.0,255.0,255.0),mask);addSeeds(false)
            Imgproc.cvtColor(field,rgb,Imgproc.COLOR_RGBA2RGB);Imgproc.cvtColor(rgb,hsv,Imgproc.COLOR_RGB2HSV)
            // A white frame can touch a white map wall. Propose its isolated colored
            // interior as well; hue buckets are geometry only, never seat labels.
            for(hue in 0 until 180 step 15) {
                Core.inRange(hsv,Scalar(hue.toDouble(),50.0,40.0),Scalar((hue+14).toDouble(),255.0,255.0),mask);addSeeds(true)
            }
            Core.inRange(hsv,Scalar(0.0,0.0,20.0),Scalar(180.0,45.0,210.0),mask);addSeeds(true)
        }finally {field.release()}
        val seedNanos=System.nanoTime()-started
        val grayPixels=lazy {ByteArray(gray.cols()*gray.rows()).also {gray.get(0,0,it)}}
        val results=mutableListOf<ScanSpot>()
        for(seed in seeds) {
            var scale=seed.scale
            var left=seed.x-32*scale;var top=seed.y-36*scale
            if(left<0 || top<0 || left+64*scale>=rgba.cols() || top+72*scale>=rgba.rows())continue
            var cx=(left+32*scale).toFloat();var cy=(top+36*scale).toFloat()
            if(results.any {hypot((it.x-cx).toDouble(),(it.y-cy).toDouble())<scale*58*.55})continue
            fun frameLuminance(): DoubleArray {
                val frameStarted=System.nanoTime()
                warp.put(0,0,1/scale,0.0,-left/scale,0.0,1/scale,-top/scale)
                Imgproc.warpAffine(rgba,patch,warp,Size(64.0,72.0),Imgproc.INTER_LINEAR)
                val large=ByteArray(64*72*4);patch.get(0,0,large)
                val sums=DoubleArray(4);val counts=IntArray(4)
                for(index in frame.indices)if((frame[index] ushr 24)>220) {
                    val at=index*4;val quadrant=(if(index%64<32)0 else 1)+(if(index/64<36)0 else 2)
                    sums[quadrant]+=.299*(large[at].toInt() and 255)+.587*(large[at+1].toInt() and 255)+.114*(large[at+2].toInt() and 255)
                    counts[quadrant]++
                }
                return DoubleArray(4) {sums[it]/counts[it]}.also {frameNanos+=System.nanoTime()-frameStarted}
            }
            val initialLuminance=frameLuminance().average()
            if(initialLuminance<175) {
                decision?.invoke(JSONObject().put("stage","coarse_frame").put("x",cx).put("y",cy).put("luminance",initialLuminance));continue
            }
            val refineStarted=System.nanoTime()
            val circle=refine(grayPixels.value,gray.cols(),gray.rows(),seed.x,seed.y,scale)
            refineNanos+=System.nanoTime()-refineStarted;refined++
            if(circle.contrast<30) {decision?.invoke(JSONObject().put("stage","contrast").put("x",cx).put("y",cy).put("contrast",circle.contrast));continue}
            scale=circle.scale;cx=circle.x.toFloat();cy=circle.y.toFloat();left=circle.x-32*scale;top=circle.y-36*scale
            val luminance=frameLuminance()
            if(luminance.average()<190 || luminance.min()<170) {
                decision?.invoke(JSONObject().put("stage","refined_frame").put("x",cx).put("y",cy).put("luminance",luminance.average()).put("minimum",luminance.min()));continue
            }
            Imgproc.resize(patch,small,Size(32.0,36.0),0.0,0.0,Imgproc.INTER_AREA)
            val bytes=ByteArray(32*36*4);small.get(0,0,bytes)
            val background=(0 until 16).map {angle->
                val a=angle*Math.PI/8;val x=(15.5+cos(a)*10.5).roundToInt();val y=(18+sin(a)*10.5).roundToInt()
                val at=(y*32+x)*4;intArrayOf(bytes[at].toInt() and 255,bytes[at+1].toInt() and 255,bytes[at+2].toInt() and 255)
            }
            val colored=background.filterNot {it.all {channel->channel>225} || it.all {channel->channel<40}}
            val samples=colored.takeIf {it.size>=5} ?: background
            val color=IntArray(3) {channel->samples.map {it[channel]}.sorted()[samples.size/2]}
            val bg=.299*color[0]+.587*color[1]+.114*color[2]
            val observed=DoubleArray(used.size) {index->val (x,y)=used[index]
                val at=(y*32+x)*4;.299*(bytes[at].toInt() and 255)+.587*(bytes[at+1].toInt() and 255)+.114*(bytes[at+2].toInt() and 255)-bg
            }
            val observedNorm=observed.sumOf {it*it}
            if(observedNorm<1000)continue
            val matchStarted=System.nanoTime()
            val scores=matcher.scores(observed,bg)
            matchNanos+=System.nanoTime()-matchStarted;classified++
            val ordered=(0..19).sortedByDescending {scores[it]};val best=ordered[0]
            decision?.invoke(JSONObject().put("stage","digit").put("x",cx).put("y",cy).put("number",best)
                .put("score",scores[best]).put("margin",scores[best]-scores[ordered[1]])
                .put("rgb",org.json.JSONArray(color.toList())))
            if(best !in 1..15 || scores[best]<threshold)continue
            if(best<10) {
                if(!separated(scores[best],scores[ordered[1]]))continue
            } else {
                // The shared leading "1" must not dilute uncertainty in the final digit.
                // Compare the right half against ALL final digits, including illegal seats 16..19.
                val rightStarted=System.nanoTime()
                val rightScores=matcher.scores(observed,bg,true)
                matchNanos+=System.nanoTime()-rightStarted
                val ranked=(10..19).sortedByDescending {rightScores[it]}
                decision?.invoke(JSONObject().put("stage","last_digit").put("x",cx).put("y",cy).put("number",ranked[0])
                    .put("score",rightScores[ranked[0]]).put("margin",rightScores[ranked[0]]-rightScores[ranked[1]]))
                if(ranked[0]!=best || rightScores[best]<lastDigitThreshold || !separated(rightScores[best],rightScores[ranked[1]]))continue
            }
            val hsv=FloatArray(3);android.graphics.Color.RGBToHSV(color[0],color[1],color[2],hsv)
            if(!FixedBadgePalette.agrees(best,hsv[0],hsv[1],hsv[2]))continue
            results+=ScanSpot(cx,cy,scores[best].toFloat().coerceIn(0f,1f),best)
        }
        // Two separated occurrences of the same seat are ambiguous, never pick a winner.
        val duplicate=results.groupingBy {it.number}.eachCount().filterValues {it>1}.keys
        lastProfile=ScanNumberProfile(seedNanos/1e6,frameNanos/1e6,refineNanos/1e6,matchNanos/1e6,seeds.size,refined,classified,
            componentPixels,14L*bounds.width*bounds.height)
        return results.filter {it.number !in duplicate}
    }

    override fun close() {matcher.close();listOf(mask,labels,stats,centers,rgb,hsv,patch,small,warp).forEach {it.release()}}
}

data class ScanNumberProfile(val seedMs: Double=0.0,val frameMs: Double=0.0,val refineMs: Double=0.0,val matchMs: Double=0.0,
    val seeds: Int=0,val refinements: Int=0,val classifications: Int=0,val componentPixels: Long=0,val fullComponentPixels: Long=0) {
    fun json()=JSONObject().put("seedMs",seedMs).put("frameMs",frameMs).put("refineMs",refineMs).put("matchMs",matchMs)
        .put("seedCount",seeds).put("refinementCount",refinements).put("classificationCount",classifications)
        .put("componentPixels",componentPixels).put("fullComponentPixels",fullComponentPixels)
}
