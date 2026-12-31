package com.gooseassist.assist

import android.graphics.*
import com.gooseassist.capture.OcrEngine
import com.gooseassist.capture.OcrLine
import com.gooseassist.meeting.MeetingTriggerDetector

/** Extra passes only for full-width red transitions and confirmed victory screens. */
internal object TransitionLabels {
    suspend fun banner(frame:Bitmap,lines:List<OcrLine>):List<OcrLine> {
        if(frame.width!=1280 || frame.height<440)return lines
        val cy=frame.height/2
        fun red(x:Int,y:Int):Boolean {
            val pixel=frame.getPixel(x,y)
            return Color.red(pixel)>90 && Color.red(pixel)>Color.green(pixel)+65
        }
        if(listOf(380,640,900,1120).count {red(it,cy-128) && red(it,cy+128)}<3 ||
            MeetingTriggerDetector.detect(lines,1280,frame.height)!=null)return lines
        // ML Kit conflates the outlined letters during the red report transition.
        // Require both red bands, loading footer and a large central title.
        if(lines.any {"加载中" in it.text && it.top>cy+140}) {
            val title=lines.singleOrNull {
                it.text=="台现登舍者" && it.right-it.left in 272..365 &&
                it.bottom-it.top in 49..90 && (it.left+it.right)/2 in 470..590 &&
                kotlin.math.abs((it.top+it.bottom)/2-cy)<24
            }
            if(title!=null)return lines+title.copy(text="发现受害者")
        }
        val extra=read(frame,Rect(265,cy-62,1015,cy+62),false)
        val match=MeetingTriggerDetector.detect(extra,1280,frame.height) ?: return lines
        return lines+extra.filter {it.text==match.text}
    }

    suspend fun lineup(frame:Bitmap,lines:List<OcrLine>,roles:Set<String>):List<OcrLine> {
        if(frame.width!=1280 || frame.height<440)return lines
        val extra=read(frame,Rect(300,90,1270,minOf(frame.height,440)),true)
        val existing=WinnerShowcase.pairs(lines,1280,roles)
        val additions=extra.filter {it.text in roles}.filter {role->
            val pair=WinnerShowcase.pairs(lines.filterNot {it.text in roles}+role,1280,roles)
            pair.keys.singleOrNull()?.let {it !in existing}==true
        }
        return lines+additions
    }

    private suspend fun read(frame:Bitmap,area:Rect,red:Boolean):List<OcrLine> {
        val bitmap=Bitmap.createBitmap(area.width()*2,area.height()*2,Bitmap.Config.ARGB_8888)
        try {
            val channel=if(red)floatArrayOf(-3f,0f,0f,0f,510f) else floatArrayOf(0f,-3f,0f,0f,630f)
            val paint=Paint(Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter=ColorMatrixColorFilter(channel+channel+channel+floatArrayOf(0f,0f,0f,1f,0f))
            }
            Canvas(bitmap).drawBitmap(frame,area,Rect(0,0,bitmap.width,bitmap.height),paint)
            return OcrEngine.recognizeWithBoxes(bitmap).map {
                OcrLine(it.text.replace(" ",""),area.left+it.left/2,area.top+it.top/2,
                    area.left+it.right/2,area.top+it.bottom/2)
            }
        } finally {bitmap.recycle()}
    }
}
