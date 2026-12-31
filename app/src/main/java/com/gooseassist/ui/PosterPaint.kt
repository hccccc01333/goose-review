package com.gooseassist.ui

import android.content.Context
import android.graphics.*
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import kotlin.math.*

/**
 * Canvas 分享卡绘制底座。色板、圆角、角色立绘裁切和鹅鸭杀手账纹理都在这里，
 * 四类卡片因此和应用内页面保持同一套视觉语言。
 */
internal class PosterPaint(val context:Context,val width:Int,val height:Int) {
    val bitmap:Bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
    val canvas=Canvas(bitmap)
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val assets=mutableMapOf<String,Bitmap?>()
    private val ink=GooseArt.INK.toInt()
    private val cream=GooseArt.CREAM.toInt()
    private val gold=GooseArt.GOLD.toInt()

    fun col(value:Long,alpha:Int=255):Int=(value.toInt() and 0x00FFFFFF) or (alpha.coerceIn(0,255) shl 24)
    fun col(value:Int,alpha:Int=255):Int=(value and 0x00FFFFFF) or (alpha.coerceIn(0,255) shl 24)
    fun alpha(color:Int,a:Int):Int=(color and 0x00FFFFFF) or (a.coerceIn(0,255) shl 24)
    fun red(color:Int)=Color.red(color);fun green(color:Int)=Color.green(color);fun blue(color:Int)=Color.blue(color)

    private fun brush(color:Int,stroke:Float,style:Paint.Style):Paint {
        paint.color=color;paint.strokeWidth=stroke;paint.style=style;paint.shader=null;paint.pathEffect=null
        paint.typeface=Typeface.DEFAULT;paint.textAlign=Paint.Align.LEFT;paint.textSize=12f
        return paint
    }
    fun rect(x:Float,y:Float,w:Float,h:Float,color:Int) {
        canvas.drawRect(x,y,x+w,y+h,brush(color,0f,Paint.Style.FILL))
    }
    fun roundRect(x:Float,y:Float,w:Float,h:Float,r:Float,color:Int,stroke:Float=0f) {
        canvas.drawRoundRect(x,y,x+w,y+h,r,r,brush(color,stroke,if(stroke>0f)Paint.Style.STROKE else Paint.Style.FILL))
    }
    fun circle(cx:Float,cy:Float,r:Float,color:Int,stroke:Float=0f) {
        canvas.drawCircle(cx,cy,r,brush(color,stroke,if(stroke>0f)Paint.Style.STROKE else Paint.Style.FILL))
    }
    fun line(x1:Float,y1:Float,x2:Float,y2:Float,color:Int,stroke:Float=2f,cap:Paint.Cap=Paint.Cap.ROUND) {
        brush(color,stroke,Paint.Style.STROKE).strokeCap=cap
        canvas.drawLine(x1,y1,x2,y2,paint)
    }
    fun arc(left:Float,top:Float,right:Float,bottom:Float,start:Float,sweep:Float,color:Int,stroke:Float) {
        brush(color,stroke,Paint.Style.STROKE).strokeCap=Paint.Cap.ROUND
        canvas.drawArc(left,top,right,bottom,start,sweep,false,paint)
    }
    fun gradientRect(x:Float,y:Float,w:Float,h:Float,colors:IntArray,positions:FloatArray?=null,
        x0:Float=x,y0:Float=y,x1:Float=x+x,y1:Float=y+h) {
        val p=Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader=LinearGradient(x0,y0,x1,y1,colors,positions,Shader.TileMode.CLAMP)
        canvas.drawRect(x,y,x+w,y+h,p)
    }
    fun text(value:String,x:Float,y:Float,size:Float,color:Int,bold:Boolean=false,maxWidth:Float=width-x-48f,
        align:Paint.Align=Paint.Align.LEFT,mono:Boolean=false,family:String="sans-serif"):Float {
        val tp=TextPaint(Paint.ANTI_ALIAS_FLAG)
        tp.typeface=if(mono)Typeface.create("monospace",if(bold)Typeface.BOLD else Typeface.NORMAL)
            else Typeface.create(family,if(bold)Typeface.BOLD else Typeface.NORMAL)
        tp.textSize=size;tp.color=color;tp.textAlign=align
        val shown=if(maxWidth>0)TextUtils.ellipsize(value,tp,maxWidth,TextUtils.TruncateAt.END).toString() else value
        canvas.drawText(shown,x,y,tp)
        return tp.measureText(shown)
    }
    fun measure(value:String,size:Float,bold:Boolean=false):Float {
        val tp=TextPaint(Paint.ANTI_ALIAS_FLAG)
        tp.typeface=Typeface.create("sans-serif",if(bold)Typeface.BOLD else Typeface.NORMAL)
        tp.textSize=size
        return tp.measureText(value)
    }
    fun paragraph(value:String,x:Float,y:Float,maxWidth:Float,size:Float,color:Int,bold:Boolean=false,maxLines:Int=Int.MAX_VALUE):Int {
        val tp=TextPaint(Paint.ANTI_ALIAS_FLAG)
        tp.typeface=Typeface.create("sans-serif",if(bold)Typeface.BOLD else Typeface.NORMAL)
        tp.textSize=size;tp.color=color
        val layout=StaticLayout.Builder.obtain(value,0,value.length,tp,maxWidth.toInt().coerceAtLeast(1))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0f,1.0f).setMaxLines(maxLines)
            .setEllipsize(TextUtils.TruncateAt.END).build()
        canvas.save();canvas.translate(x,y);layout.draw(canvas);canvas.restore()
        return layout.height
    }
    private fun asset(path:String):Bitmap? {
        if(assets.containsKey(path))return assets[path]
        val loaded=runCatching {context.assets.open(path).use {BitmapFactory.decodeStream(it)}}.getOrNull()
        assets[path]=loaded
        return loaded
    }
    fun portrait(roleId:String?,cx:Float,cy:Float,r:Float,ringColor:Int?=null) {
        if(roleId!=null) {
            val b=assets.getOrPut("portrait:$roleId") { context.rolePortrait(roleId) }
            if(b!=null) {
                circle(cx,cy,r,col(GooseArt.PAPER))
                canvas.save()
                val clip=Path().apply {addCircle(cx,cy,r-2f,Path.Direction.CW)}
                canvas.clipPath(clip)
                val scale=maxOf(2*r/b.width,2*r/b.height)
                val w=b.width*scale;val h=b.height*scale
                val mat=Matrix()
                mat.setScale(scale,scale)
                mat.postTranslate(cx-w/2,cy-h/2)
                val p=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                canvas.drawBitmap(b,mat,p)
                canvas.restore()
                if(ringColor!=null)circle(cx,cy,r,ringColor,2.5f)
                return
            }
        }
        circle(cx,cy,r,col(GooseArt.VIOLET,180))
        text((roleId?.take(1)?.uppercase() ?: "?"),cx-10f,cy+12f,34f,col(GooseArt.CREAM),true,
            align=Paint.Align.CENTER)
    }
    /** 以中心裁切立绘，保持角色完整度；不透明底图。 */
    fun hero(roleId:String?,x:Float,y:Float,w:Float,h:Float,opacity:Int=255,align:Paint.Align=Paint.Align.LEFT):Boolean {
        if(roleId==null)return false
        val b=assets.getOrPut("header:$roleId") { context.rolePortrait(roleId, true) } ?: return false
        val scale=maxOf(w/b.width,h/b.height)
        val sw=(w/scale).coerceAtMost(b.width.toFloat());val sh=(h/scale).coerceAtMost(b.height.toFloat())
        val crop=if(align==Paint.Align.RIGHT) Rect((b.width-sw).toInt(),((b.height-sh)*.5f).toInt(),b.width,((b.height+sh)*.5f).toInt())
            else Rect(0,((b.height-sh)*.35f).toInt(),sw.toInt(),((b.height-sh)*.35f+sh).toInt())
        val dst=RectF(x,y,x+w,y+h)
        val p=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {alpha=opacity}
        canvas.save();canvas.clipRect(x,y,x+w,y+h);canvas.drawBitmap(b,crop,dst,p);canvas.restore()
        return true
    }
    fun close() { assets.values.filterNotNull().forEach {runCatching {it.recycle()}};assets.clear() }

    fun pageBackground(accent:Int=col(GooseArt.VIOLET),seed:Int=0) {
        canvas.drawColor(ink)
        gradientRect(0f,0f,width.toFloat(),height.toFloat(),intArrayOf(ink,col(GooseArt.NAVY),ink),floatArrayOf(0f,.42f,1f),
            0f,0f,width.toFloat(),height.toFloat())
        val cx=width*.78f+((seed%3)-1)*80f;val cy=300f
        val radial=Paint(Paint.ANTI_ALIAS_FLAG)
        radial.shader=RadialGradient(cx,cy,width*.7f,intArrayOf(col(accent,110),col(accent,0)),null,Shader.TileMode.CLAMP)
        canvas.drawRect(0f,0f,width.toFloat(),height.toFloat(),radial)
        val step=38f
        var x=width*.54f
        while(x<width) { var y=24f;while(y<height) {
            val fade=(1f-(x/width*.5f)).coerceIn(0f,1f)
            circle(x,y,2.1f,col(0xFFFFFFFF, (26*fade).toInt()));y+=step
        };x+=step }
        for(i in 0..3) {
            val path=Path();var y=0f
            while(y<=height) {
                val px=width*(.66f+i*.095f)+sin(y/height*5.5f+i*.9f)*width*.04f
                if(y==0f)path.moveTo(px,y) else path.lineTo(px,y);y+=16f
            }
            val p=Paint(Paint.ANTI_ALIAS_FLAG).apply {style=Paint.Style.STROKE;strokeWidth=2.2f;color=col(accent,40)}
            canvas.drawPath(path,p)
        }
        repeat(10) {i->
            val sx=width*(.48f+.055f*i);val sy=90f+((i*97+seed*53)%280)
            val r=5f+(i%3)*3f
            line(sx-r,sy,sx+r,sy,col(GooseArt.GOLD,190),2.2f)
            line(sx,sy-r,sx,sy+r,col(GooseArt.GOLD,190),2.2f)
        }
    }
    fun section(y:Float,number:String,title:String,caption:String,accent:Int):Float {
        line(58f,y-50f,1022f,y-50f,col(GooseArt.MUTED,64),2f)
        line(58f,y-50f,154f,y-50f,accent,5f)
        text(number,58f,y+4f,30f,accent,true,mono=true)
        text(title,144f,y+8f,46f,cream,true,860f)
        if(caption.isNotEmpty())text(caption,60f,y+52f,27f,col(GooseArt.MUTED),false,930f)
        return y+86f
    }
    fun pill(value:String,x:Float,y:Float,color:Int,textSize:Float=25f,filled:Boolean=false,alignRight:Boolean=false):Float {
        val padding=18f;val sw=measure(value,textSize,true);val w=sw+padding*2;val h=textSize+22f
        val left=if(alignRight)x-w else x
        roundRect(left,y,w,h,h/2,if(filled)color else col(color,36),if(filled)0f else 2f)
        // stroke color needs correct alpha; roundRect stroke takes color directly
        if(!filled)roundRect(left,y,w,h,h/2,col(color,120),2f)
        text(value,left+padding,y+h/2+textSize*.36f,textSize,if(filled)ink else color,true,maxWidth=sw+4f)
        return w
    }
    fun footer(note:String="仅含本人视角记录  /  已隐藏昵称") {
        line(58f,height-112f,1022f,height-112f,col(GooseArt.GOLD,100),2f)
        text("GOOSEASSIST",58f,height-52f,34f,gold,true,460f,mono=true)
        text(note,1022f,height-52f,25f,col(GooseArt.MUTED),false,560f,Paint.Align.RIGHT)
    }
}
