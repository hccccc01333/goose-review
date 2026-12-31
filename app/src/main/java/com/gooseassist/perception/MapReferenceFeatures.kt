package com.gooseassist.perception

import android.content.Context
import com.gooseassist.assist.GameMap
import org.opencv.core.*
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** SIFT descriptors of static packaged references, prepared before installation.
 * Capture pixels are still freshly measured. No player positions are cached. */
data class MapReferenceFeatures(val keys: Array<KeyPoint>,val descriptors: Mat,val width: Int,val height: Int) {
    companion object {
        fun load(context: Context,profile: GameMap,assetName:String="${profile.id}.sift"): MapReferenceFeatures {
            val bytes=context.assets.open("vision/maps/$assetName").use {it.readBytes()}
            val b=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(ByteArray(4).also {b.get(it)}.contentEquals(byteArrayOf(71,77,65,49)))
            val count=b.int;val columns=b.int;val width=b.int;val height=b.int
            require(count in 10..10000 && columns==128 && width in 300..4096 && height in 300..4096 && bytes.size==20+count*(2+columns)*4)
            val keys=Array(count) {KeyPoint(b.float,b.float,1f)}
            require(keys.all {it.pt.x in 0.0..width.toDouble() && it.pt.y in 0.0..height.toDouble()})
            val values=FloatArray(count*columns).also {b.asFloatBuffer().get(it)}
            require(values.all {it.isFinite()})
            val descriptors=Mat(count,columns,CvType.CV_32F);descriptors.put(0,0,values)
            return MapReferenceFeatures(keys,descriptors,width,height)
        }
    }
}
