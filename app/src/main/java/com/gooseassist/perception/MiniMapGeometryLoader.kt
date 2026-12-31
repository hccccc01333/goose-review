package com.gooseassist.perception

import android.content.Context
import android.graphics.BitmapFactory
import com.gooseassist.assist.GameMap
import com.gooseassist.assist.GameMaps
import com.gooseassist.roleintel.WalkGrid

/**
 * Loads the static geometry the batch route solve needs for one map: packaged walk cells,
 * the registered reference size and the map's room table. Every map uses this same loader;
 * there is no per-map model and nothing here is trained from recorded frames.
 *
 * Building a [MiniMapGeometry] for the ship costs one walk decode plus the node buckets
 * (tens of milliseconds), so the last map is cached for the following rounds of a game.
 */
object MiniMapGeometryLoader {
    private var cachedId: String? = null
    private var cached: MiniMapGeometry? = null

    @Synchronized fun load(context: Context, mapId: String): MiniMapGeometry? {
        if (mapId == cachedId) return cached
        val profile = GameMaps.find(mapId) ?: return null
        val bytes = runCatching {
            context.assets.open("vision/navigation/$mapId.walk").use { it.readBytes() }
        }.getOrNull() ?: return null
        val grid = runCatching { WalkGrid.read(mapId, bytes) }.getOrNull() ?: return null
        val size = referenceSize(context, profile) ?: return null
        val geometry = MiniMapGeometry(mapId, size[0], size[1], grid) { x, y -> GameMaps.area(mapId, x, y) }
        cachedId = mapId
        cached = geometry
        return geometry
    }

    @Synchronized fun clear() {
        cachedId = null
        cached = null
    }

    /** Decoded size of the packaged reference, matching the normalized route coordinates. */
    private fun referenceSize(context: Context, profile: GameMap): IntArray? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { context.assets.open(profile.referenceAsset).use { BitmapFactory.decodeStream(it, null, options) } }
        return if (options.outWidth in 300..8192 && options.outHeight in 300..8192)
            intArrayOf(options.outWidth, options.outHeight) else null
    }
}
