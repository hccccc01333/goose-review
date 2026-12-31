package com.gooseassist.perception

import android.content.Context
import android.graphics.Bitmap
import org.opencv.android.Utils
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

data class FastBadge(val number: Int,val color: String,val x: Float,val y: Float,val width: Float,
    val confidence: Float,val redName: Boolean,val ground: ScreenGround?=null,val paletteConfirmed: Boolean=true,val encounterOnly:Boolean=false)

/** Colored and neutral badge interiors + a trained digit-shape model, independent of nickname OCR. */
class FastBadgeDetector(context: Context): AutoCloseable {
    var lastProfile=emptyMap<String,Double>();private set
    private val weights=context.assets.open("vision/badge_identity.bin").use {it.readBytes()}
        .let {bytes->ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().let {buffer->FloatArray(buffer.remaining()).also {buffer.get(it)}}}
    private val raw=Mat();private val labels=Mat();private val stats=Mat();private val centroids=Mat()
    private val rgb=Mat();private val hsv=Mat();private val green=Mat()
    private val tiny=Mat();private val tinyGray=Mat()
    private val config=context.assets.open("vision/badge_identity.json").bufferedReader().use {org.json.JSONObject(it.readText())}
    val threshold=config.getDouble("threshold").toFloat()
    private val nativeHog=if(config.optString("featureType")=="opencv_hog")org.opencv.objdetect.HOGDescriptor(
        Size(24.0,24.0),Size(12.0,12.0),Size(6.0,6.0),Size(6.0,6.0),9,1,-1.0,0,.2,false,64,false) else null
    private val descriptor=MatOfFloat()
    private val grounding=ScreenGrounding()
    private fun features(): FloatArray {
        nativeHog?.let {it.compute(tinyGray,descriptor);return descriptor.toArray()}
        val pixels=ByteArray(576);tinyGray.get(0,0,pixels);return BadgeHog.compute(pixels)
    }
    init {require(weights.size==16*(BadgeHog.FEATURES+1))}
    private val inkPixels by lazy { IntArray(800*500) }
    @Synchronized fun detect(bitmap: Bitmap,checkPalette: Boolean=true,includeEncounterDigits:Boolean=false,
                             checkDoubleDigits:Boolean=false): List<FastBadge> {
        if(EncounterScreen.victimBanner(bitmap) || FullMapOcclusion.isOpen(bitmap))return emptyList()
        val profileStart=System.nanoTime()
        Utils.bitmapToMat(bitmap,raw);Imgproc.cvtColor(raw,rgb,Imgproc.COLOR_RGBA2RGB)
        Imgproc.cvtColor(rgb,hsv,Imgproc.COLOR_RGB2HSV)
        val proposals=mutableListOf<Pair<Rect,Int?>>()
        val field=hsv.submat(Rect(80,100,720,390))
        try {
            // Bulk component statistics avoid hundreds of per-contour JNI calls.
            // Chroma, white, and dark interiors all propose geometry; digit shape
            // still establishes the seat and the fixed palette cross-checks it.
            for((low,high) in listOf(
                Scalar(0.0,45.0,60.0) to Scalar(180.0,255.0,255.0),
                Scalar(0.0,0.0,120.0) to Scalar(180.0,65.0,255.0),
                Scalar(0.0,0.0,25.0) to Scalar(180.0,100.0,115.0))) {
                Core.inRange(field,low,high,green)
                val count=Imgproc.connectedComponentsWithStats(green,labels,stats,centroids)
                val boxes=IntArray(count*5);stats.get(0,0,boxes)
                for(i in 1 until count) {
                    val at=i*5;val x=boxes[at]+80;val y=boxes[at+1]+100
                    val w=boxes[at+2];val h=boxes[at+3];val area=boxes[at+4]
                    if(w in 14..38 && h in 14..38 && w.toDouble()/h in .78..1.28 &&
                        area>55 && area.toDouble()/(w*h)>.32)
                        proposals+=Rect(x-1,y-1,w+2,h+2) to null
                }
            }
        }finally {field.release()}
        val colorEnd=System.nanoTime()
        val centers=mutableListOf<Point>();val output=mutableListOf<FastBadge>()
        for((box,hint) in proposals.sortedByDescending {it.first.width}) {
            val w=box.width;val h=box.height
            if(box.x !in 91..749 || box.y !in 111..444 || box.x>550 && box.y>330)continue
            val cx=box.x+w/2.0;val cy=box.y+h/2.0
            if(centers.any {hypot(cx-it.x,cy-it.y)<w*.6})continue
            val radius=max(w,h)/2.0+2
            val x0=max(0,(cx-radius).toInt());val y0=max(0,(cy-radius).toInt())
            val x1=min(bitmap.width,(cx+radius).toInt());val y1=min(bitmap.height,(cy+radius).toInt())
            val pw=x1-x0;val ph=y1-y0
            val inner=raw.submat(Rect(x0+(pw*.22).toInt(),y0+(ph*.18).toInt(),
                (pw*.78).toInt()-(pw*.22).toInt(),(ph*.82).toInt()-(ph*.18).toInt()))
            try {Imgproc.resize(inner,tiny,Size(24.0,24.0));Imgproc.cvtColor(tiny,tinyGray,Imgproc.COLOR_RGBA2GRAY)}finally {inner.release()}
            val features=features()
            val scores=DoubleArray(16) {n->
                var score=weights[n].toDouble();val offset=16+n*BadgeHog.FEATURES
                for(i in features.indices)score+=features[i]*weights[offset+i]
                score
            }
            val model=scores.indices.maxBy {scores[it]}
            val maximum=scores[model];val probability=(1/scores.sumOf {exp(it-maximum)}).toFloat()
            val darkDigit=includeEncounterDigits && w in 24..32 && h in 24..32 &&
                DarkBadgeDigit.nine(IntArray(225).also { bitmap.getPixels(it,0,15,cx.toInt()-7,cy.toInt()-7,15,15) })
            if(!darkDigit && (model==0 || probability<threshold))continue
            val colors=mutableListOf<Int>()
            for(radiusPart in listOf(.30,.37))for(i in 0 until 24) {
                val a=i*Math.PI/12
                colors+=bitmap.getPixel((x0+pw/2+cos(a)*pw*radiusPart).toInt().coerceIn(0,bitmap.width-1),
                    (y0+ph/2+sin(a)*ph*radiusPart).toInt().coerceIn(0,bitmap.height-1))
            }
            fun median(shift: Int)=colors.map {it shr shift and 255}.sorted()[colors.size/2]
            val hsv=FloatArray(3);android.graphics.Color.RGBToHSV(median(16),median(8),median(0),hsv)
            val recovered=darkDigit && (model!=9 || probability<threshold) &&
                hsv[2]>.14f && FixedBadgePalette.agrees(9,hsv[0],hsv[1],hsv[2])
            if(!recovered && (model==0 || probability<threshold))continue
            val best=if(recovered)9 else model
            if(hint!=null && best!=hint)continue
            val paletteConfirmed=FixedBadgePalette.agrees(best,hsv[0],hsv[1],hsv[2])
            // Basement candles can score as orange 7. A dim prop without any
            // bright digit ink must not be promoted to a player badge.
            if(best==7 && hsv[2]<.32f) {
                val center=IntArray(225)
                bitmap.getPixels(center,0,15,cx.toInt()-7,cy.toInt()-7,15,15)
                if(center.count { minOf(it shr 16 and 255,it shr 8 and 255,it and 255)>150 }<4)continue
            }
            if(checkPalette && !paletteConfirmed)continue
            centers+=Point(cx,cy)
            val nameLeft=min(bitmap.width-1,box.x+box.width+1);val nameRight=min(bitmap.width,nameLeft+110)
            val nameHeight=min(bitmap.height-box.y,h)
            val ink=IntArray((nameRight-nameLeft)*nameHeight)
            bitmap.getPixels(ink,0,nameRight-nameLeft,nameLeft,box.y,nameRight-nameLeft,nameHeight)
            output+=FastBadge(best,if(paletteConfirmed)FixedBadgePalette.name(best) else "未知",(cx/bitmap.width).toFloat(),(cy/bitmap.height).toFloat(),
                w.toFloat()/bitmap.width,if(recovered)0f else probability,NameInk.isRed(ink),paletteConfirmed=paletteConfirmed,encounterOnly=recovered)
        }
        if (checkDoubleDigits && bitmap.width==800 && bitmap.height==500) {
            bitmap.getPixels(inkPixels,0,800,0,0,800,500)
            for (plate in DoubleDigitInk.find(inkPixels)) {
                val x=plate.x/800f
                val y=plate.y/500f
                // Keep model conflicts unresolved. A saturated pink double digit
                // can miss the palette cut even when the shape model got 13.
                val nearby=output.filter { abs(it.x-x)<.019f && abs(it.y-y)<.03f }
                if (nearby.any { it.number!=plate.seat } || nearby.size>1) continue
                val old=nearby.singleOrNull()
                if (old!=null) {
                    if (!old.paletteConfirmed) output[output.indexOf(old)]=old.copy(paletteConfirmed=true)
                } else if (output.none { it.number==plate.seat }) {
                    output+=FastBadge(plate.seat,FixedBadgePalette.name(plate.seat),x,y,28/800f,
                        .85f,false,encounterOnly=true)
                }
            }
        }
        lastProfile=mapOf("proposalMs" to (colorEnd-profileStart)/1e6,
            "classifyMs" to (System.nanoTime()-colorEnd)/1e6,"proposals" to proposals.size.toDouble())
        // The tracker resolves self identity and ambiguous same-number occurrences.
        return grounding.locate(bitmap,output)
    }
    @Synchronized override fun close() {grounding.close();listOf(raw,labels,stats,centroids,tiny,tinyGray,rgb,hsv,green,descriptor).forEach {it.release()}}
}

/** This test setup has the user's fixed-color option enabled. Names are display metadata only. */
object FixedBadgePalette {
    private val names=listOf("未知","白","蓝","绿","粉","红","黄","橙","棕","黑","紫","浅绿","浅蓝","玫红","灰","米黄")
    fun name(number: Int)=names.getOrElse(number) {"未知"}
    /** Coarse family check for edge-clipped corpses where only the whole crop is usable. */
    fun agreesCorpseFamily(number: Int,h: Float,s: Float,v: Float): Boolean {
        val warm=(h<60f || h>340f) && s>.25f
        val blue=h in 180f..260f && s>.25f
        val green=h in 70f..170f && s>.25f
        val purple=h in 260f..340f && s>.20f
        return when(number) {
            5,6,7,8,15->warm
            2,12->blue
            3,11->green
            4,10,13->purple
            1,14->s<.25f
            9->s<.45f && v<.45f
            else->false
        }
    }
    fun agrees(number: Int,h: Float,s: Float,v: Float): Boolean=when(number) {
        1->s<.20f && v>.25f
        2->h in 195f..235f && s>.30f
        3->h in 140f..185f && s>.35f
        4->h in 285f..340f && s in .18f..70f/100
        5->(h<15 || h>345) && s>.45f
        6->h in 32f..65f && s>.30f
        7->h in 15f..32f && s>.50f
        8->h in 0f..35f && s in .15f..50f/100 && v in .30f..85f/100
        9->s<.4f && v<.40f
        10->h in 250f..290f && s>.4f
        11->h in 75f..135f && s>.45f
        12->h in 180f..205f && s>.2f
        13->h in 300f..345f && s>.6f
        14->s<.18f && v in .30f..85f/100
        15->h in 20f..55f && s in .12f..45f/100 && v>.75f
        else->false
    }
    /** Colour-family check for the dim, shaded outer feather of a corpse. h is 0..360 degrees. */
    fun agreesCorpse(number: Int,h: Float,s: Float,v: Float): Boolean=when(number) {
        1->s<.20f && v>.25f
        2->h in 190f..260f && s>.25f
        3->h in 130f..190f && s>.25f
        4->h in 280f..345f && s>.12f
        5->(h<15f || h>345f) && s>.25f
        6->(h<60f || h>340f) && v>=.55f && s>.25f
        7->(h<60f || h>340f) && v<.55f && s>.30f
        8->(h<60f || h>340f) && s in .12f..55f/100 && v in .25f..85f/100
        9->s<.45f && v<.42f
        10->h in 245f..295f && s>.25f
        11->h in 70f..140f && s>.30f
        12->h in 175f..215f && s>.15f
        13->h in 300f..350f && s>.45f
        14->s<.20f && v in .25f..85f/100
        15->(h<60f || h>340f) && v>=.55f && s<.40f
        else->false
    }
}
