package com.gooseassist.ui

import android.content.Context
import android.graphics.*
import android.text.TextPaint
import android.text.TextUtils
import com.gooseassist.R

internal data class StoryPoster(val type:CardType,val title:String,val subtitle:String,
    val stats:List<Pair<String,String>>,val section:String,val rows:List<Pair<String,String>>,
    val foot:String,val months:List<Int> = emptyList()):SharePoster {
    override val name get()=type.label
    override fun render(context:Context):Bitmap {
        val img=Bitmap.createBitmap(1080,1440,Bitmap.Config.ARGB_8888)
        val c=Canvas(img)
        val p=TextPaint(Paint.ANTI_ALIAS_FLAG)
        val ink=when(type) {
            CardType.ROLE -> 0xff473057.toInt()
            CardType.YEAR -> 0xff163452.toInt()
            CardType.MATCH -> 0xff173f33.toInt()
            CardType.STATS -> 0xff185052.toInt()
            CardType.MULTI -> 0xff163b3b.toInt()
        }
        val gold=0xffffce63.toInt()
        val cream=0xfffff7e6.toInt()
        val tint=Color.argb(23,Color.red(ink),Color.green(ink),Color.blue(ink))
        fun label(str:String,x:Int,y:Int,px:Int,color:Int=ink,width:Int=990-x,bold:Boolean=true) {
            p.typeface=if(bold)Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            p.textSize=px.toFloat()
            p.color=color
            val line=TextUtils.ellipsize(str,p,width.toFloat(),TextUtils.TruncateAt.END)
            c.drawText(line.toString(),x.toFloat(),y.toFloat(),p)
        }
        fun rect(x:Int,y:Int,w:Int,h:Int,r:Int,color:Int) {
            p.color=color
            c.drawRoundRect(x.toFloat(),y.toFloat(),(x+w).toFloat(),(y+h).toFloat(),r.toFloat(),r.toFloat(),p)
        }
        c.drawColor(ink)
        rect(40,322,1000,1078,52,cream)
        label("GOOSEASSIST    /    $name",94,110,34,gold)
        label(title,88,214,if(title.length>9)60 else 72,Color.WHITE,656)
        label(subtitle,94,279,34,cream,660,false)
        context.getDrawable(R.drawable.review_note)?.mutate()?.apply {
            setBounds(744,42,1002,304);draw(c)
        }
        rect(80,365,920,173,30,Color.WHITE)
        stats.forEachIndexed { i,(key,v) ->
            val x=120+i*306
            label(key,x,429,31,ink,238,false)
            label(v,x,499,52,ink,245)
            if(i<2)rect(x+229,398,3,104,1,tint)
        }
        val annual=months.size==12
        if(annual) {
            val max=months.max().coerceAtLeast(1)
            label("每月对局",96,613,40)
            months.forEachIndexed { i,count ->
                val x=106+i*74
                val h=(count.toLong()*138/max).toInt().coerceAtLeast(4)
                rect(x,821-h,46,h,10,if(count==max)gold else if(count>0)ink else tint)
                if(count>0)label(count.toString(),x,806-h,26,ink,64)
                label((i+1).toString(),x+3,858,27,ink,54,false)
            }
        }
        val top=if(annual)934 else 638
        rect(92,top-38,12,45,6,gold)
        label(section,128,top,45)
        val step=if(annual)85 else if(rows.size>4)107 else 131
        val timeline=type==CardType.MATCH || type==CardType.ROLE
        val solo=timeline && rows.size==1
        if(solo) {
            val (time,action)=rows.single()
            rect(92,709,896,445,48,ink)
            rect(142,766,390,89,44,gold)
            label(time,184,826,43,ink,325)
            label(action,145,1002,if(action.length<=9)87 else 55,cream,790)
            rect(149,1070,178,9,4,gold)
            rect(345,1070,63,9,4,gold)
            label(if(type==CardType.ROLE) "技能记录   /   01" else "本局记录   /   01",635,1090,33,cream,310)
        }
        if(timeline && rows.size>1)rect(119,top+83,5,step*(rows.size-1),2,tint)
        if(!solo) rows.forEachIndexed { i,(a,b) ->
            val y=top+step*i+if(annual)75 else 98
            if(timeline) {
                rect(106,y-31,32,32,16,if(i==0)gold else ink)
                label(a,170,y,35,ink,310,false)
                label(b,490,y,39,ink,480)
            } else {
                rect(92,y-54,884,if(annual)73 else 94,22,if(i==0)gold else tint)
                label("0${i+1}",121,y,32)
                label(a,222,y,39,ink,458)
                label(b,748,y,40,ink,216)
            }
        }
        label(foot,98,1265,33,ink,880,false)
        rect(92,1304,892,3,1,tint)
        label("GooseAssist",92,1367,42)
        label("鹅鸭杀手游  /  我的对局档案",576,1364,30,ink,424,false)
        return img
    }
}
