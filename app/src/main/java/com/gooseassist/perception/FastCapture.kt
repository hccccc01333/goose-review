package com.gooseassist.perception

import android.graphics.Bitmap
import android.media.Image
import java.nio.ByteBuffer

data class FastFrame(val capturedAt: Long, val sequence: Long, val scene: FloatArray, val minimap: Bitmap,
    val copyStartedAt: Long,val copyFinishedAt: Long,var players: Bitmap?=null) {
    fun release() { minimap.recycle();players?.recycle() }
    fun takePlayers(): Bitmap?=players.also {players=null}
}

/** Read only 1440 scene pixels and the minimap ROI; never copy the whole 4-Mpixel frame here. */
fun Image.toFastFrame(capturedAt: Long, sequence: Long,includePlayers: Boolean=false,
    layout:GameLayout=GameLayout.baseline(PixelBox(0,0,width,height))): FastFrame {
    val started=android.os.SystemClock.elapsedRealtime()
    val plane=planes[0]; val pixels=plane.buffer.duplicate(); val row=plane.rowStride;val step=plane.pixelStride
    val features=sceneFeatures(layout.content)
    val (left,top,roiWidth,roiHeight)=layout.minimap
    val bytes=ByteArray(roiWidth*roiHeight*4)
    require(step==4) { "Expected RGBA projection" }
    for (y in 0 until roiHeight) { pixels.position((top+y)*row+left*step);pixels.get(bytes,y*roiWidth*4,roiWidth*4) }
    val bitmap=Bitmap.createBitmap(roiWidth,roiHeight,Bitmap.Config.ARGB_8888)
    bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(bytes))
    val playerBitmap=if(includePlayers) {
        // Zero-copy Mat header over the live Image plane; native nearest-neighbor
        // sampling finishes before Image.close(). Bilinear sampling matches the
        // reviewed training/replay images instead of aliasing small badge digits.
        val source=org.opencv.core.Mat(height,width,org.opencv.core.CvType.CV_8UC4,
            plane.buffer.duplicate().apply {rewind()},row.toLong())
        val b=layout.content
        val active=source.submat(b.y,b.bottom,b.x,b.right)
        val sampled=org.opencv.core.Mat()
        try {
            org.opencv.imgproc.Imgproc.resize(active,sampled,org.opencv.core.Size(800.0,500.0),0.0,0.0,org.opencv.imgproc.Imgproc.INTER_LINEAR)
            Bitmap.createBitmap(800,500,Bitmap.Config.ARGB_8888).also {org.opencv.android.Utils.matToBitmap(sampled,it)}
        }finally {sampled.release();active.release();source.release()}
    } else null
    return FastFrame(capturedAt,sequence,features,bitmap,started,android.os.SystemClock.elapsedRealtime(),playerBitmap)
}


fun Image.sceneFeatures(content:PixelBox=PixelBox(0,0,width,height)): FloatArray {
    val width=content.w;val height=content.h
    val plane=planes[0];val pixels=plane.buffer.duplicate();val row=plane.rowStride;val step=plane.pixelStride
    require(step==4) { "Expected RGBA projection" }
    val features=FloatArray(48*30*3)
    // Bulk-read thirty rows instead of thousands of individual direct-buffer reads.
    val samples=ByteArray((47*width/48)*step+4)
    var index=0
    for (y in 0 until 30) {
        pixels.position((content.y+y*height/30)*row+content.x*step);pixels.get(samples)
        for (x in 0 until 48) {
            val offset=(x*width/48)*step
            features[index++]=(samples[offset].toInt() and 255)/255f
            features[index++]=(samples[offset+1].toInt() and 255)/255f
            features[index++]=(samples[offset+2].toInt() and 255)/255f
        }
    }
    return features
}

/** A bounded action-bar copy, independent of the slow full-frame OCR mailbox. */
fun Image.copyActionControls(content:PixelBox=PixelBox(0,0,width,height)): Bitmap {
    val plane = planes[0]
    require(plane.pixelStride == 4)
    val left=content.x+(content.w*.62).toInt()
    val top=content.y+content.h/2
    val right=content.right
    val bottom=(content.y+(content.h*.98).toInt()).coerceIn(top+1,content.bottom)
    val source = org.opencv.core.Mat(height, width, org.opencv.core.CvType.CV_8UC4,
        plane.buffer.duplicate().apply { rewind() }, plane.rowStride.toLong())
    val roi = source.submat(top, bottom, left, right)
    val sampled = org.opencv.core.Mat()
    try {
        val w = 640
        val h = (roi.rows().toDouble() * w / roi.cols()).toInt().coerceAtLeast(1)
        org.opencv.imgproc.Imgproc.resize(roi, sampled, org.opencv.core.Size(w.toDouble(), h.toDouble()), 0.0, 0.0,
            org.opencv.imgproc.Imgproc.INTER_LINEAR)
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { org.opencv.android.Utils.matToBitmap(sampled, it) }
    } finally { sampled.release(); roi.release(); source.release() }
}

/** Same action-bar geometry for frozen-screen regression; no game capture is started. */
fun Bitmap.actionControlsBitmap(): Bitmap {
    val left = (width * .62).toInt().coerceIn(0, width - 1)
    val top = (height * .50).toInt().coerceIn(0, height - 1)
    val bottom = (height * .98).toInt().coerceIn(top + 1, height)
    val crop = Bitmap.createBitmap(this, left, top, width - left, bottom - top)
    return try { Bitmap.createScaledBitmap(crop, 640, (crop.height * 640.0 / crop.width).toInt().coerceAtLeast(1), true) }
        finally { if (crop.width != 640) crop.recycle() }
}
