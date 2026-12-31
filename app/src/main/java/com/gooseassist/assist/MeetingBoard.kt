package com.gooseassist.assist

import android.content.Context
import android.graphics.Typeface
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.*
import com.gooseassist.util.TimeFmt
import kotlinx.coroutines.*

/** A meeting has one default overview, a paged contact sheet and the existing detailed tools. */
internal class MeetingBoard(
    context:Context, private val compact:Boolean, private val scope:CoroutineScope,
    private val tools:(Int?)->Unit, private val open:(RoundEvent)->Unit, private val fold:()->Unit
):LinearLayout(context) {
    private val ink=0xff182437.toInt()
    private val gold=0xffffdb68.toInt()
    private val blue=0xff345feb.toInt()
    private val soft=0xffc1d3f3.toInt()
    private val white=0xffffffff.toInt()
    private val colors=intArrayOf(0xffffff,0x85c2ff,0x80dfb0,0xf9a7db,0xff8b8b,0xffce73,0xffab63,
        0xd7ac98,0xd3d8e4,0xbda1ff,0xa3ec78,0x9adfee,0xef80bc,0xf8e78b,0xb4c5e4)
    private var data:MeetingOverlayModel?=null
    private var self:Int?=null
    private var page=0
    private var gallery=false
    private var load:Job?=null
    private var clock:TextView?=null
    private var sceneIndex=0
    private fun d(n:Int)=(n*resources.displayMetrics.density+.5f).toInt()
    private fun grow()=LayoutParams(0,-2,1f)
    private fun row()=LinearLayout(context).apply { gravity=Gravity.CENTER_VERTICAL }
    private fun text(s:String,color:Int=white,size:Int=14,bold:Boolean=false)=TextView(context).apply {
        text=s;textSize=size.toFloat();setTextColor(color);includeFontPadding=false
        if(bold)typeface=Typeface.DEFAULT_BOLD
        gravity=Gravity.CENTER_VERTICAL
    }
    private fun button(s:String,color:Int,action:()->Unit)=text(s,color,14,true).apply {
        gravity=Gravity.CENTER;minimumHeight=d(44);minimumWidth=d(44)
        setPadding(d(4),0,d(4),0)
        background=OverlayVisuals.touch(context,0,9f)
        setOnClickListener {action()}
    }
    private fun exit(color:Int)=button("−",color,fold).apply {textSize=23f;contentDescription="收起会议浮窗"}
    init {orientation=VERTICAL;clipToOutline=true;render()}
    fun albumFor(event:RoundEvent):List<RoundEvent> {
        val entries=data?.album ?: return emptyList()
        if(entries.none {it.event==event})return emptyList()
        return entries.map {it.event}
    }
    fun update(model:MeetingOverlayModel,viewer:Int?) {
        data=model;self=viewer
        render()
    }
    fun tick() {
        val value=AssistRuntime.timer.value.gameTimeText(SystemClock.elapsedRealtime()).orEmpty()
        clock?.let {if(it.text.toString()!=value)it.text=value}
    }
    fun reset() { page=0;sceneIndex=0;gallery=false;data=null;self=null;render() }
    private fun render() {
        load?.cancel();clock=null;removeAllViews()
        if(gallery)album() else overview()
    }
    private fun overview() {
        background=OverlayVisuals.shape(context,0xfa142541.toInt(),18f,true)
        setPadding(d(9),0,d(5),d(3))
        val model=data
        val skill=model?.skills?.firstOrNull()
        val header=row()
        val round=AssistRuntime.timer.value.meetingCount
        if(!compact) {
            header.addView(text("第 ${round} 轮会议",white,16,true).apply {setPadding(d(6),0,d(9),0)})
            val role=ServiceLocator.rolesRepository.byId(AssistRuntime.currentRoleId.value)?.name.orEmpty()
            header.addView(text((self?.let {"${it}号"} ?: "本人待核 ")+role,soft,13),grow())
            clock=text("",soft,15,true).also {header.addView(it)}
            tick()
        } else {
            if(resources.configuration.fontScale<=1.3f) {
                clock=text("",soft,13,true).apply {setPadding(d(2),0,d(5),0)}
                header.addView(clock)
                tick()
            }
            header.addView(skillView(skill),grow())
        }
        header.addView(button("相册",0xffb0d2ff.toInt()){gallery=true;render()})
        header.addView(button("更多",soft){tools(null)})
        header.addView(exit(white))
        addView(header)
        if(!compact) addView(skillView(skill),LayoutParams(-1,-2).apply {rightMargin=d(5)})
        if(model==null)return
        if(self==null)addView(text("本人号码待核，记录可能含本人",soft,12))
        val scenes=model.scenes
        if(scenes.isEmpty()) {
            addView(button("暂无同场记录  ·  查看本轮详情 ›",soft){tools(null)})
            return
        }
        val count=if(compact)1 else 2
        if(sceneIndex>=scenes.size)sceneIndex=0
        val visible=scenes.drop(sceneIndex).take(count)
        visible.forEachIndexed { i,scene->
            if(i>0)addView(View(context).apply {setBackgroundColor(0x24ffffff)},LayoutParams(-1,1))
            val line=row()
            line.addView(text(TimeFmt.mmss(scene.at),soft,13,true).apply {setPadding(d(4),0,d(7),0)})
            val location=text(scene.locationLabel(),white,14,true).apply {maxWidth=d(if(compact)82 else 125)}
            line.addView(location)
            val seats=row()
            for(n in scene.seats) {
                val badge=text(n.toString(),ink,15,true).apply {
                    gravity=Gravity.CENTER
                    maxLines=1
                    setAutoSizeTextTypeUniformWithConfiguration(10,16,1,android.util.TypedValue.COMPLEX_UNIT_DIP)
                    background=OverlayVisuals.shape(context,(colors.getOrNull(n-1) ?: 0xeeeeee) or 0xff000000.toInt(),18f)
                }
                seats.addView(FrameLayout(context).apply {
                    addView(badge,FrameLayout.LayoutParams(d(29),d(29),Gravity.CENTER))
                    contentDescription="查看${n}号记录";setOnClickListener {tools(n)}
                },LayoutParams(d(44),d(44)))
            }
            val rail=HorizontalScrollView(context).apply {
                addView(seats);isHorizontalFadingEdgeEnabled=true;setFadingEdgeLength(d(9))
            }
            val separate=scene.seats.size>if(compact)3 else 6
            if(separate)line.addView(text("  同框 ${scene.seats.size} 人",soft,12),grow())
            else line.addView(rail,grow())
            scene.photo?.let {event->line.addView(button("原图",0xffa8ccff.toInt()){ open(event) })}
            if(i==visible.lastIndex && scenes.size>count) {
                line.addView(button("›",white){
                    sceneIndex=if(sceneIndex+count>=scenes.size)0 else sceneIndex+count
                    render()
                }.apply {textSize=23f;contentDescription="下一组目击"})
            }
            addView(line)
            if(separate)addView(rail,LayoutParams(-1,-2))
        }
    }
    private fun skillView(skill:MemoryRow?):TextView {
        val s=skill?.label ?: if(data==null)"正在整理…" else "本轮暂无已确认技能"
        return text(s,white,if(compact)13 else 15,true).apply {
            minimumHeight=d(44)
            maxLines=if(compact)2 else 3
            ellipsize=android.text.TextUtils.TruncateAt.END
            setPadding(d(9),d(5),d(9),d(5))
            background=OverlayVisuals.touch(context,if(skill!=null)blue else 0xff263e63.toInt(),11f)
            if(!compact && skill!=null)append("    "+TimeFmt.mmss(skill.at))
            setOnClickListener {
                if(layout?.let {it.lineCount>0 && it.getEllipsisCount(it.lineCount-1)>0}==true)tools(-2)
                else skill?.open?.let(open) ?: tools(-2)
            }
        }
    }
    private fun album() {
        background=OverlayVisuals.shape(context,0xfffff8de.toInt(),17f)
        setPadding(0,0,0,d(5))
        val photos=data?.album.orEmpty()
        val per=if(compact)2 else 3
        val pages=((photos.size+per-1)/per).coerceAtLeast(1)
        page=page.coerceIn(0,pages-1)
        val header=row().apply { setBackgroundColor(gold);setPadding(d(5),0,0,0) }
        header.addView(button("‹ 总览",ink){gallery=false;render()})
        header.addView(text("  本轮相册 · ${photos.size} 张",ink,14,true),grow())
        if(pages>1) {
            header.addView(button("‹",ink){page=(page+pages-1)%pages;render()}.apply {textSize=20f;contentDescription="上一页"})
            header.addView(text("${page+1}/$pages",ink,12))
            header.addView(button("›",ink){page=(page+1)%pages;render()}.apply {textSize=20f;contentDescription="下一页"})
        }
        header.addView(exit(ink));addView(header)
        if(photos.isEmpty()) {
            addView(text("本轮还没有可回看的画面",ink).apply {gravity=Gravity.CENTER;minimumHeight=d(60)})
            return
        }
        val strip=LinearLayout(context).apply {setPadding(d(4),d(7),d(4),0)}
        val visible=photos.drop(page*per).take(per)
        val items=visible.map { photo->
            val picture=ImageView(context).apply {
                scaleType=ImageView.ScaleType.CENTER_CROP
                background=OverlayVisuals.shape(context,0xff293955.toInt(),9f);clipToOutline=true
            }
            val card=LinearLayout(context).apply {
                orientation=VERTICAL;setPadding(d(4),0,d(4),0)
                addView(picture,LayoutParams(-1,d(if(compact)68 else 84)))
                addView(text(TimeFmt.mmss(photo.ref.offsetMs)+"  "+photo.caption,ink,13,true).apply {
                    maxLines=3;ellipsize=android.text.TextUtils.TruncateAt.END;setPadding(0,d(4),0,0)
                })
                contentDescription="查看原图 "+TimeFmt.mmss(photo.ref.offsetMs)+" "+photo.caption
                setOnClickListener {open(photo.event)}
            }
            strip.addView(card,grow())
            photo to picture
        }
        addView(strip)
        load=scope.launch {
            for((photo,view) in items) {
                val bitmap=withContext(Dispatchers.IO) {ServiceLocator.evidenceStore.load(photo.ref,400)}
                if(bitmap!=null)view.setImageBitmap(bitmap)
                else view.setImageResource(android.R.drawable.ic_menu_report_image)
            }
        }
    }
}
