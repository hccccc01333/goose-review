package com.gooseassist.assist

import android.content.Context
import android.graphics.*
import com.gooseassist.capture.OcrEngine

/** Secondary pass on a saved page only. Never decodes 66 assets on the capture thread. */
internal object CatalogSettlementReader {
    private const val width=336
    private const val height=118
    @Volatile private var cached:RoleBadgeCatalog?=null

    @Synchronized fun catalog(context:Context):RoleBadgeCatalog {
        cached?.let {return it}
        val names=ServiceLocator.rolesRepository.all().associate {it.id to it.name}
        require(names.isNotEmpty())
        val icons=mutableMapOf<String,IntArray>()
        val words=mutableMapOf<String,IntArray>()
        val icon=Bitmap.createBitmap(46,46,Bitmap.Config.ARGB_8888)
        val text=Bitmap.createBitmap(120,32,Bitmap.Config.ARGB_8888)
        try {
            val drawIcon=Canvas(icon)
            val drawText=Canvas(text)
            val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                color=Color.WHITE
                textAlign=Paint.Align.CENTER
            }
            for((id,name) in names) {
                val source=runCatching { context.assets.open("recognition/$id.png").use {BitmapFactory.decodeStream(it)} }.getOrNull()
                if(source!=null)
                try {
                    drawIcon.drawColor(Color.rgb(125,125,125))
                    drawIcon.drawBitmap(source,null,Rect(0,0,46,46),paint)
                    icons[id]=gray(icon,46,46)
                } finally {source.recycle()}
                drawText.drawColor(Color.BLACK)
                paint.textSize=if(name.length>=5)23f else 25f
                drawText.drawText(name,60f,16f-(paint.ascent()+paint.descent())/2,paint)
                words[id]=gray(text,120,32)
            }
        } finally {icon.recycle();text.recycle()}
        return RoleBadgeCatalog(names,icons,words).also {cached=it}
    }

    fun gray(frame:Bitmap,w:Int,h:Int):IntArray {
        val pixels=IntArray(w*h)
        frame.getPixels(pixels,0,w,0,0,w,h)
        for(i in pixels.indices) {
            val c=pixels[i]
            pixels[i]=((c shr 16 and 255)*77+(c shr 8 and 255)*150+(c and 255)*29) shr 8
        }
        return pixels
    }

    private suspend fun captions(frame:Bitmap,shift:Int,seats:List<Int>):Map<Int,List<String>> {
        if(seats.isEmpty())return emptyMap()
        val lines=(seats.size+2)/3
        val sheet=Bitmap.createBitmap(width*3,height*lines*2,Bitmap.Config.ARGB_8888)
        try {
            val canvas=Canvas(sheet)
            canvas.drawColor(Color.BLACK)
            val normal=Paint(Paint.FILTER_BITMAP_FLAG)
            val sharp=Paint(Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter=ColorMatrixColorFilter(floatArrayOf(
                    2.1f,0f,0f,0f,-92f,0f,2.1f,0f,0f,-92f,0f,0f,2.1f,0f,-92f,0f,0f,0f,1f,0f))
            }
            for((i,seat) in seats.withIndex()) {
                val x=1062+491*((seat-1)%3)+shift
                val y=239+162*((seat-1)/3)
                val left=(i%3)*width
                val top=(i/3)*height
                val dst=Rect(left+14,top+13,left+width-14,top+height-13)
                canvas.drawBitmap(frame,Rect(x+44,y+2,x+166,y+43),dst,normal)
                dst.offset(0,lines*height)
                canvas.drawBitmap(frame,Rect(x+46,y+4,x+169,y+40),dst,sharp)
            }
            val boxes=OcrEngine.recognizeWithBoxes(sheet)
            val slots=boxes.filter {
                it.left>=0 && it.top>=0 && it.right<=sheet.width && it.bottom<=sheet.height &&
                    it.left/width==(it.right-1)/width && it.top/height==(it.bottom-1)/height
            }.groupBy {it.left/width+3*(it.top/height)}
            return seats.mapIndexed {i,seat->
                seat to listOf(i,i+3*lines).mapNotNull {slot->
                    slots[slot]?.sortedBy {it.left}?.joinToString("") {it.text}
                }
            }.toMap()
        } finally {sheet.recycle()}
    }

    suspend fun complete(context:Context,frame:Bitmap,pixels:IntArray,grid:IdentityGrid.Grid):IdentityGrid.Grid {
        val missing=(1..grid.count).filter {it !in grid.roles && 1062+491*((it-1)%3)+grid.shift+169<=frame.width}
        if(missing.isEmpty())return grid
        val model=catalog(context)
        val labels=captions(frame,grid.shift,missing)
        val result=grid.roles.toMutableMap()
        for(seat in missing) {
            val x=1062+491*((seat-1)%3)+grid.shift
            val y=239+162*((seat-1)/3)
            val reading=model.inspect(pixels,x,y)
            model.decide(reading,labels[seat].orEmpty())?.let {result[seat]=it}
        }
        return grid.copy(roles=result)
    }
}
