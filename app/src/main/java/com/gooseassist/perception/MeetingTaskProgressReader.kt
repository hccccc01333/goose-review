package com.gooseassist.perception

import android.graphics.Bitmap
import com.gooseassist.capture.OcrLine
import com.gooseassist.assist.*
import com.gooseassist.meeting.UiDesignSpace
import org.opencv.android.Utils
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import kotlin.math.*

/** Meeting-only caller supplies a fresh OCR anchor. Supports green goose and orange duck bars. */
object MeetingTaskProgressReader {
    private const val REFERENCE_WIDTH = 1280f
    private const val TITLE_BOTTOM_MARGIN = 52f
    private const val TITLE_TOP_TOLERANCE = 24f

    /**
     * The task progress label is bottom-anchored: its top edge is ~52 reference-design px
     * above the bottom. OcrLine y values are width-scaled design pixels, so compare against
     * [UiDesignSpace.bottomAnchorY], never a fraction of the frame height.
     */
    internal fun titleLine(space: UiDesignSpace, lines: List<OcrLine>): OcrLine? {
        val ref = space.designWidth / REFERENCE_WIDTH
        val anchoredTop = space.bottomAnchorY(TITLE_BOTTOM_MARGIN * ref)
        return lines.singleOrNull {
            it.text.replace(" ", "").startsWith("总任务进度") &&
                it.left < space.designWidth * .4f &&
                abs(it.top - anchoredTop) <= TITLE_TOP_TOLERANCE * ref
        }
    }

    // A one-task sliver can join the title OCR box. The five-character label
    // normally spans ~90 design pixels; never crop past the start of the fill.
    internal fun barLeft(space: UiDesignSpace, title: OcrLine): Int {
        val ref = space.designWidth / REFERENCE_WIDTH
        return space.frameX(minOf(title.right - 2f * ref, title.left + 88f * ref)).coerceAtLeast(0)
    }

    fun read(bitmap:Bitmap,lines:List<OcrLine>,space:UiDesignSpace?=null):TaskProgressSample? {
        val design=space ?: UiDesignSpace.fromBitmapSize(bitmap.width,bitmap.height,1280)
        val title=titleLine(design,lines) ?: return null
        val titleTop=design.frameY(title.top.toFloat())
        val titleBottom=design.frameY(title.bottom.toFloat())
        val titleCenterY=(titleTop+titleBottom)/2.0
        // Digits touching the title can be unrelated OCR or chart annotations.
        // Do not override the measured bar with them.
        val lineHeight=(titleBottom-titleTop).coerceAtLeast(4)
        val left=barLeft(design,title);val right=minOf(bitmap.width,design.frameX(design.designWidth*.48f))
        val top=(titleTop-lineHeight*.6).toInt().coerceAtLeast(0);val bottom=(titleBottom+lineHeight*.6).toInt().coerceAtMost(bitmap.height)
        if(right<=left || bottom<=top)return null
        val crop=Bitmap.createBitmap(bitmap,left,top,right-left,bottom-top)
        val rgba=Mat();val rgb=Mat();val hsv=Mat();val green=Mat();val orange=Mat();val mask=Mat();val labels=Mat();val stats=Mat();val centers=Mat()
        try {
            Utils.bitmapToMat(crop,rgba);Imgproc.cvtColor(rgba,rgb,Imgproc.COLOR_RGBA2RGB);Imgproc.cvtColor(rgb,hsv,Imgproc.COLOR_RGB2HSV)
            // Dark meeting overlays dim the fill to V≈60; the black track stays unsaturated.
            Core.inRange(hsv,Scalar(35.0,50.0,40.0),Scalar(90.0,255.0,255.0),green)
            Core.inRange(hsv,Scalar(10.0,90.0,50.0),Scalar(35.0,255.0,255.0),orange);Core.bitwise_or(green,orange,mask)
            val n=Imgproc.connectedComponentsWithStats(mask,labels,stats,centers);val boxes=IntArray(n*5);stats.get(0,0,boxes)
            val candidates=(1 until n).mapNotNull {i->
                val j=i*5;val x=boxes[j];val y=boxes[j+1];val w=boxes[j+2];val h=boxes[j+3];val area=boxes[j+4]
                if(w<2 || h<lineHeight*.8 || h>lineHeight*2.4 || area.toDouble()/(w*h)<.82 || x>lineHeight*2 ||
                    abs(top+y+h/2.0-titleCenterY)>lineHeight*.6)null else intArrayOf(x,y,w,h)
            }
            val box=candidates.singleOrNull()
            if(candidates.size>1)return null
            if(box!=null) {
                val (x,y,w,h)=box
                val row=ByteArray(rgb.cols()*3)
                val ends=listOf(.25,.50,.75).mapNotNull {fraction->
                    rgb.get(y+(h*fraction).toInt(),0,row)
                    fun dark(col:Int)=(0..2).all { (row[3*col+it].toInt() and 255)<15 }
                    // Require visible unused black channel followed by its outer edge.
                    val start=x+w+2
                    if(start+3>=rgb.cols() || !dark(start))null else
                        (start until rgb.cols()-2).firstOrNull { !dark(it) && !dark(it+1) && !dark(it+2) }
                }
                val end=ends.sorted().takeIf {it.size>=2 && it.last()-it.first()<=3}?.get(1)
                // Right inset matches the gap between the label and panel edge.
                val track=end?.let {it-x-(.55*h).roundToInt()}
                val count=TaskCountReference.estimate(w,h,track) ?: return null
                return TaskProgressSample(count,w,h)
            }
            // Only a uniform black fill region establishes an empty bar; failed colour detection alone does not.
            // An oversized title with no measurable colour may still hide a small fill.
            if (title.right - title.left > 100f * design.designWidth / REFERENCE_WIDTH) return null
            val bytes=ByteArray((rgb.total()*3).toInt());rgb.get(0,0,bytes)
            val dark=(bytes.indices step 3).count {i->maxOf(bytes[i].toInt() and 255,bytes[i+1].toInt() and 255,bytes[i+2].toInt() and 255)<55}
            val centerY=titleCenterY-top
            val count=emptyBarCount(null,dark.toDouble()/(bytes.size/3),boxes,lineHeight,centerY)
            return count?.let {TaskProgressSample(it,0,lineHeight)}
        } finally {crop.recycle();listOf(rgba,rgb,hsv,green,orange,mask,labels,stats,centers).forEach {it.release()}}
    }

    // A fill fragment near the track origin may be too small to estimate,
    // but it still prevents a confident empty-track reading.
    internal fun emptyBarCount(exact:TaskCountEstimate?,darkFraction:Double,boxes:IntArray,
                               lineHeight:Int,centerY:Double):TaskCountEstimate? {
        if(darkFraction<=.95)return null
        if(exact!=null)return exact
        for(j in 5 until boxes.size step 5) {
            val x=boxes[j];val y=boxes[j+1];val w=boxes[j+2];val h=boxes[j+3];val area=boxes[j+4]
            if(x<=lineHeight*2 && w>=2 && h>=2 && area>=4 &&
                abs(y+h/2.0-centerY)<=lineHeight*.6)return null
        }
        return TaskCountEstimate(0,0,false)
    }
}
