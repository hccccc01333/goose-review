package com.gooseassist.assist

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory

/** Load on an IO worker. Shared, immutable bitmaps survive round changes. */
object GameMapBitmaps {
    private val cache=mutableMapOf<String,Bitmap>()
    private val displayCache=mutableMapOf<String,Bitmap>()
    @Synchronized fun load(context: Context,id: String?): Bitmap? {
        if(!com.gooseassist.BuildConfig.HAS_VISION)return null
        val map=GameMaps.find(id) ?: return null
        return cache.getOrPut(map.id) {context.assets.open(map.referenceAsset).use {BitmapFactory.decodeStream(it)}}
    }
    /** Display-only map. Keep the calibration reference untouched for all location algorithms. */
    @Synchronized fun loadDisplay(context: Context,id: String?): Bitmap? {
        val reference=load(context,id) ?: return null
        if(id!=GameMaps.SHIP)return reference
        return displayCache.getOrPut(id) {
            val clean=context.assets.open("vision/mother_goose_display.png").use {BitmapFactory.decodeStream(it)}
            Bitmap.createBitmap(reference.width,reference.height,Bitmap.Config.ARGB_8888).also { output ->
                val canvas=android.graphics.Canvas(output)
                canvas.drawColor(0xFF101A17.toInt())
                // The same measured display-to-reference transform as the production route view.
                canvas.concat(android.graphics.Matrix().apply {setValues(floatArrayOf(.961619826f,.0027885f,46.922702f,
                    -.0027885f,.961619826f,13.20921f,0f,0f,1f))})
                canvas.drawBitmap(clean,0f,0f,android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG))
                clean.recycle()
            }
        }
    }
}
