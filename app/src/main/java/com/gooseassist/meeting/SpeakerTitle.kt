package com.gooseassist.meeting

import android.graphics.*
import com.gooseassist.capture.OcrEngine
import com.gooseassist.capture.OcrLine

/** The active name is centered just right of the combined badge+name title. */
internal object SpeakerTitle {
    suspend fun read(frame:Bitmap,lines:List<OcrLine>):List<OcrLine> {
        if(frame.width!=1280 || frame.height<440)return emptyList()
        val row=lines.filter {(it.top+it.bottom)/2 in 90..133 && it.right in 933..1110 && it.left>735}
        val box=row.maxByOrNull {it.right}
        val right=box?.right ?: 1015
        val left=if(box==null)855 else maxOf(box.left,1872-right-3)
        if(right-left !in 14..330)return emptyList()
        val crop=Rect(left-2,95,right+5,130)
        val enlarged=Bitmap.createBitmap(crop.width()*4,crop.height()*4,Bitmap.Config.ARGB_8888)
        try {
            Canvas(enlarged).drawBitmap(frame,crop,Rect(0,0,enlarged.width,enlarged.height),Paint(Paint.FILTER_BITMAP_FLAG))
            val result=OcrEngine.recognizeWithBoxes(enlarged).maxByOrNull {it.right-it.left}
            val text=result?.text?.trim()?.takeIf {it.length in 2..22}
                ?: box?.takeIf {(it.left+it.right)/2>=930}?.text ?: return emptyList()
            val full=box?.text?.trim()?.replace(Regex("""^(?:[(（][@A-Za-z0-9①-⑮][)）]?|[@A-Za-z0-9一-龥][)）])\s*"""),"")
            return listOfNotNull(text.trimStart(')','）','|').trim(),full)
                .distinctBy {it.lowercase()}.filter {candidate->
                    // Centered CJK title, about 16 design pixels per glyph. Reject collapsed
                    // repeated glyphs only where a complete right edge was observed.
                    if(box==null || candidate.length<4 || !candidate.all {it in '一'..'龥'})true
                    else kotlin.math.abs((box.right-936)*2-candidate.length*16)<=14
                }.map {OcrLine(it,left,95,right,130)}
        } finally {enlarged.recycle()}
    }
}
