package com.gooseassist.perception

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import org.opencv.android.Utils
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import kotlin.math.*

/** Locate the retained ghost-result portrait below the role badge. Never read a skill-button CD as a ghost count. */
class MediumPanelReader(context:Context):AutoCloseable {
    private val digits=com.google.mlkit.vision.text.TextRecognition.getClient(com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS)
    private val chinese=com.google.mlkit.vision.text.TextRecognition.getClient(
        com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions.Builder().build())
    var lastText:List<String> = emptyList();private set
    private val templates=listOf("ghost1.png","ghost0.png").map {name->
        val image=context.assets.open("vision/medium/$name").use {BitmapFactory.decodeStream(it)}
        val rgba=Mat();val gray=Mat();Utils.bitmapToMat(image,rgba);image.recycle()
        Imgproc.cvtColor(rgba,gray,Imgproc.COLOR_RGBA2GRAY);rgba.release();gray
    }
    fun locate(bitmap:Bitmap):Rect? {
        val left=(bitmap.width*.26).toInt();val top=(bitmap.height*.13).toInt()
        val right=(bitmap.width*.40).toInt();val bottom=(bitmap.height*.52).toInt()
        val crop=Bitmap.createBitmap(bitmap,left,top,right-left,bottom-top)
        val rgba=Mat();val gray=Mat();val scaled=Mat();val result=Mat()
        try {
            Utils.bitmapToMat(crop,rgba);Imgproc.cvtColor(rgba,gray,Imgproc.COLOR_RGBA2GRAY)
            var best=.83;var found:Rect?=null
            for(template in templates)for(w in (bitmap.width*.032).toInt()..(bitmap.width*.068).toInt() step 2) {
                val h=(w*template.rows().toDouble()/template.cols()).roundToInt()
                if(w<8 || w>gray.cols() || h>gray.rows())continue
                Imgproc.resize(template,scaled,Size(w.toDouble(),h.toDouble()),0.0,0.0,Imgproc.INTER_AREA)
                Imgproc.matchTemplate(gray,scaled,result,Imgproc.TM_CCOEFF_NORMED)
                val match=Core.minMaxLoc(result)
                if(match.maxVal.isFinite() && match.maxVal>best) {
                    best=match.maxVal
                    val x=left+match.maxLoc.x.toInt();val y=top+match.maxLoc.y.toInt()
                    // Fraction is the line immediately below the portrait, within its framed card.
                    found=Rect((x+w*.10).toInt().coerceAtLeast(0),(y+h*1.07).toInt(),
                        (x+w*.90).toInt().coerceAtMost(bitmap.width),(y+h*1.31).toInt().coerceAtMost(bitmap.height))
                }
            }
            return found?.takeIf {it.width()>0 && it.height()>0}
        } finally {crop.recycle();listOf(rgba,gray,scaled,result).forEach {it.release()}}
    }
    fun numberBitmap(bitmap:Bitmap,box:Rect,scale:Int=6):Bitmap {
        // The fraction line is often clipped by the ghost portrait's rounded frame; add a small margin.
        val pad=(box.height()/6).coerceAtLeast(3)
        val left=(box.left-pad).coerceIn(0,bitmap.width-1)
        val top=(box.top-pad).coerceIn(0,bitmap.height-1)
        val right=(box.right+pad).coerceIn(left+1,bitmap.width)
        val bottom=(box.bottom+pad).coerceIn(top+1,bitmap.height)
        val crop=Bitmap.createBitmap(bitmap,left,top,right-left,bottom-top)
        return Bitmap.createScaledBitmap(crop,crop.width*scale,crop.height*scale,true).also {if(it!==crop)crop.recycle()}
    }
    private fun threshold(source:Bitmap):Bitmap {
        val width=source.width;val height=source.height
        val pixels=IntArray(width*height);source.getPixels(pixels,0,width,0,0,width,height)
        for(i in pixels.indices) {
            val c=pixels[i]
            val luma=(.299*Color.red(c)+.587*Color.green(c)+.114*Color.blue(c))
            // White result digits become black ink on a white sheet; blue/gray card remains background.
            pixels[i]=if(luma>150) Color.BLACK else Color.WHITE
        }
        return Bitmap.createBitmap(pixels,width,height,Bitmap.Config.ARGB_8888)
    }
    fun readFraction(bitmap:Bitmap,box:Rect):com.gooseassist.roleintel.MediumFraction? {
        val pixels = IntArray(box.width() * box.height())
        bitmap.getPixels(pixels, 0, box.width(), box.left, box.top, box.width(), box.height())
        MediumFractionGlyphs.read(pixels, box.width(), box.height())?.let { fraction ->
            lastText = emptyList()
            return fraction
        }
        val image=numberBitmap(bitmap,box,6)
        val binary=threshold(image)
        val texts=mutableListOf<String>()
        try {
            // Latin first; the Chinese model is only a fallback for the game's outlined fraction font.
            for((client,source) in listOf(digits to image,chinese to binary)) {
                val lines=com.google.android.gms.tasks.Tasks.await(client.process(com.google.mlkit.vision.common.InputImage.fromBitmap(source,0)))
                    .textBlocks.flatMap {it.lines}.map {it.text.trim()}.filter {it.isNotEmpty()}
                texts+=lines
                com.gooseassist.roleintel.MediumFractionReader.read(lines+listOf(lines.joinToString("")))?.let {
                    lastText=texts.toList()
                    return it
                }
            }
            lastText=texts.toList()
            return null
        } finally {image.recycle();binary.recycle()}
    }
    override fun close() {templates.forEach {it.release()};digits.close();chinese.close()}
}
