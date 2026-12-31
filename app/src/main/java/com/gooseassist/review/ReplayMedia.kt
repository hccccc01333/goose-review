package com.gooseassist.review

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import java.io.File

internal class ReplayMedia(private val app:Context, val uri:Uri) : java.io.Closeable {
    // The isolated tablet checks use run-as samples. Only the app's own private test folder is allowed.
    private val file=if(com.gooseassist.BuildConfig.DEBUG && uri.scheme=="file") {
        File(requireNotNull(uri.path)).canonicalFile.also {
            require(it.parentFile==File(app.filesDir,"review-check").canonicalFile)
        }
    } else null
    init { require(file!=null || uri.scheme=="content") }
    private fun stream()=file?.inputStream() ?: requireNotNull(app.contentResolver.openInputStream(uri))
    private var reader:MediaMetadataRetriever?=null
    fun video():Boolean = file?.extension?.let {it=="mp4"} ?: (app.contentResolver.getType(uri)?.startsWith("video/")==true)
    fun duration():Long {
        val r=MediaMetadataRetriever()
        reader=r
        if(file!=null)r.setDataSource(file.path) else r.setDataSource(app,uri)
        require(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)=="yes") {"录像没有可读取的画面"}
        return r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
    }
    fun frame(at:Long,width:Int=1920):Bitmap? {
        val r=reader
        if(r==null) {
            val opts=BitmapFactory.Options().apply {inJustDecodeBounds=true}
            stream().use { BitmapFactory.decodeStream(it,null,opts) }
            require(opts.outWidth in 1..24000 && opts.outHeight in 1..24000) {"无法解析截图，请选择原始 JPG 或 PNG 图片"}
            opts.inJustDecodeBounds=false
            opts.inSampleSize=imageSampleSize(opts.outWidth,opts.outHeight)
            opts.inPreferredConfig=Bitmap.Config.ARGB_8888
            return stream().use {BitmapFactory.decodeStream(it,null,opts)}
        }
        return if(Build.VERSION.SDK_INT>=27)
            r.getScaledFrameAtTime(at*1000,MediaMetadataRetriever.OPTION_CLOSEST,width,width)
        else r.getFrameAtTime(at*1000,MediaMetadataRetriever.OPTION_CLOSEST)
    }
    override fun close() {runCatching {reader?.release()}}
}
internal fun loadMark(context:Context,timeline:ReplayTimeline,mark:ClipMark):Bitmap? {
    val source=timeline.sources.getOrNull(mark.frame) ?: return null
    if(timeline.recorded) {
        if(source.startsWith("engine:")) {
            val path=source.removePrefix("engine:")
            if(!com.gooseassist.assist.EvidenceImage.safePath(path))return null
            return com.gooseassist.assist.ServiceLocator.evidenceStore.load(
                com.gooseassist.assist.EvidenceImage(path,mark.round,mark.at,0L),2560)
        }
        if(source.startsWith("settlement:")) {
            val id=source.removePrefix("settlement:").toLongOrNull()?.takeIf {it>0} ?: return null
            return com.gooseassist.assist.SettlementPage.read(context,id)
        }
        val name=source.removePrefix("review-shot:")
        if(!source.startsWith("review-shot:") || !safeShotName(name))return null
        return BitmapFactory.decodeFile(File(context.filesDir,"review-shots/$name").path)
    }
    return ReplayMedia(context,Uri.parse(source)).use {media->
        if(timeline.length>0)media.duration()
        media.frame(mark.at)
    }
}
