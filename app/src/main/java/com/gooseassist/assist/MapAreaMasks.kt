package com.gooseassist.assist

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory

/**
 * Registered client walk cells for every packaged map. The ship's alpha silhouette is a
 * fallback only when walk geometry is unavailable; a room name is never a walkability mask.
 */
object MapAreaMasks {
    private var assets: android.content.res.AssetManager? = null
    private val cache = mutableMapOf<String, Bitmap?>()
    private val geometries=mutableMapOf<String,RouteGeometry?>()

    fun init(context: Context) { assets = context.applicationContext.assets }

    /** All packaged maps share their registered client walk geometry, including corridors. */
    @Synchronized fun geometry(mapId: String): RouteGeometry? {
        val manager=assets ?: return null
        return geometries.getOrPut(mapId) {
            runCatching {
                val profile=GameMaps.find(mapId) ?: return@getOrPut null
                val grid=manager.open("vision/navigation/$mapId.walk").use {
                    com.gooseassist.roleintel.WalkGrid.read(mapId,it.readBytes())
                }
                val options=BitmapFactory.Options().apply {inJustDecodeBounds=true}
                manager.open(profile.referenceAsset).use {BitmapFactory.decodeStream(it,null,options)}
                RouteGeometry(grid,options.outWidth,options.outHeight)
            }.getOrNull()
        }
    }

    fun contains(mapId: String, x: Float, y: Float): Boolean? {
        geometry(mapId)?.let {return it.fit(x,y)!=null}
        if (mapId != GameMaps.SHIP) return null
        val bitmap = cache.getOrPut(mapId) { load("vision/mother_goose_display.png") } ?: return null
        if (x !in 0f..1f || y !in 0f..1f) return false
        val cx = (x * bitmap.width).toInt().coerceIn(0, bitmap.width - 1)
        val cy = (y * bitmap.height).toInt().coerceIn(0, bitmap.height - 1)
        // A 5x5 tolerance keeps points on room borders / small registration offsets while
        // still rejecting the empty black area above the ship.
        for (dy in -2..2) for (dx in -2..2) {
            val px = cx + dx; val py = cy + dy
            if (px in 0 until bitmap.width && py in 0 until bitmap.height &&
                android.graphics.Color.alpha(bitmap.getPixel(px, py)) > 0) return true
        }
        return false
    }

    private fun load(asset: String): Bitmap? = assets?.let { manager ->
        runCatching { manager.open(asset).use { BitmapFactory.decodeStream(it) } }.getOrNull()
    }
}
