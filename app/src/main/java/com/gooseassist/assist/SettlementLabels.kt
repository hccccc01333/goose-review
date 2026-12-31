package com.gooseassist.assist

import android.graphics.*
import com.gooseassist.capture.OcrEngine
import com.gooseassist.capture.OcrLine

/** Read the text area of all badges in a single OCR call, before full-screen downsampling. */
internal object SettlementLabels {
    private const val W=328
    private const val H=128
    private const val PAD=16
    suspend fun read(frame:Bitmap,baseWidth:Int):List<OcrLine> {
        val scale=frame.width/1280f
        if(frame.height<466*scale)return emptyList()
        val sheet=Bitmap.createBitmap(W*3,H*10,Bitmap.Config.ARGB_8888)
        try {
            val canvas=Canvas(sheet)
            canvas.drawColor(Color.BLACK)
            val ink=Paint(Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter=ColorMatrixColorFilter(floatArrayOf(
                    1.85f,0f,0f,0f,-85f,
                    0f,1.85f,0f,0f,-85f,
                    0f,0f,1.85f,0f,-85f,
                    0f,0f,0f,1f,0f))
            }
            for(row in 0..4)for(col in 0..2) {
                val x=548+246*col
                val y=116+81*row
                val src=Rect((x*scale).toInt(),(y*scale).toInt(),((x+74)*scale).toInt(),((y+25)*scale).toInt())
                val dst=Rect(col*W+PAD,row*H+PAD,(col+1)*W-PAD,(row+1)*H-PAD)
                canvas.drawBitmap(frame,src,dst,ink)
                // Keep a second, unfiltered crop for pale lettering and longer labels.
                val wider=Rect(((x-5)*scale).toInt(),src.top,((x+92)*scale).toInt(),src.bottom)
                dst.offset(0,H*5)
                canvas.drawBitmap(frame,wider,dst,Paint(Paint.FILTER_BITMAP_FLAG))
            }
            return OcrEngine.recognizeWithBoxes(sheet).mapNotNull {b->
                val col=b.left/W
                val row=b.top/H
                if(col !in 0..2 || row !in 0..9 || b.right>(col+1)*W || b.bottom>(row+1)*H)return@mapNotNull null
                val x=(548+246*col)*baseWidth/1280
                val y=(122+81*(row%5))*baseWidth/1280
                OcrLine(b.text.replace(" ",""),x,y,x+74*baseWidth/1280,y+16*baseWidth/1280)
            }
        } finally {sheet.recycle()}
    }
}
