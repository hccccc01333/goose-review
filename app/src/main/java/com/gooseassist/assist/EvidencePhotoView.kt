package com.gooseassist.assist

import android.content.Context
import android.graphics.*
import android.view.*
import android.widget.*
import kotlinx.coroutines.*
import kotlin.math.*

/** Source image, never an AI reconstruction. Pinch zoom keeps small badges inspectable. */
class EvidencePhotoView(context: Context,private val image: EvidenceImage?,private val onImageReady:()->Unit={}): View(context) {
    internal var onPage:((Int)->Unit)?=null
    private var swipeX=0f
    private var swipeY=0f
    private var swipeEligible=false
    private var bitmap: Bitmap?=null;private var message=if(image==null)"没有保存这张图片" else "正在打开图片…"
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val jobs=CoroutineScope(SupervisorJob()+Dispatchers.Main)
    private var zoom=1f;private var px=0f;private var py=0f;private var lastX=0f;private var lastY=0f
    private val density=resources.displayMetrics.density
    private val scaler=ScaleGestureDetector(context,object: ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {zoom=(zoom*detector.scaleFactor).coerceIn(1f,5f);invalidate();return true}
    })
    private val gestures=GestureDetector(context,object: GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent)=true
        override fun onDoubleTap(e: MotionEvent): Boolean {zoom=1f;px=0f;py=0f;invalidate();return true}
    })
    init {setBackgroundColor(0xFF101A17.toInt());contentDescription="原始画面，双指缩放，单指移动，双击还原";isClickable=true
        if(image!=null)jobs.launch {
            var result=withContext(Dispatchers.IO) {ServiceLocator.evidenceStore.load(image)}
            if(result==null) {delay(200);result=withContext(Dispatchers.IO) {ServiceLocator.evidenceStore.load(image)}}
            bitmap=result;message="这张图片暂时无法读取";invalidate();onImageReady()
        }
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas);val b=bitmap
        if(b==null) {
            val text=android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply {color=Color.WHITE;textSize=14*density}
            val layout=android.text.StaticLayout.Builder.obtain(message,0,message.length,text,(width-32*density).toInt().coerceAtLeast(1))
                .setAlignment(android.text.Layout.Alignment.ALIGN_CENTER).build()
            canvas.save();canvas.translate(16*density,(height-layout.height)/2f);layout.draw(canvas);canvas.restore();return
        }
        val s=min(width.toFloat()/b.width,height.toFloat()/b.height)*zoom
        canvas.drawBitmap(b,null,RectF((width-b.width*s)/2+px,(height-b.height*s)/2+py,(width+b.width*s)/2+px,(height+b.height*s)/2+py),paint)
    }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        scaler.onTouchEvent(e);gestures.onTouchEvent(e)
        when(e.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN->swipeEligible=false
            MotionEvent.ACTION_DOWN->{swipeX=e.x;swipeY=e.y;swipeEligible=zoom==1f;lastX=e.x;lastY=e.y;parent?.requestDisallowInterceptTouchEvent(true)}
            MotionEvent.ACTION_MOVE->{if(!scaler.isInProgress && e.pointerCount==1 && zoom>1) {px+=(e.x-lastX);py+=(e.y-lastY);invalidate()};lastX=e.x;lastY=e.y}
            MotionEvent.ACTION_UP->{
                parent?.requestDisallowInterceptTouchEvent(false)
                val dx=e.x-swipeX
                if(onPage!=null && swipeEligible && zoom==1f && abs(dx)>max(44*density,abs(e.y-swipeY)*1.5f))
                    onPage?.invoke(if(dx<0)1 else -1)
                else performClick()
            }
            MotionEvent.ACTION_CANCEL->parent?.requestDisallowInterceptTouchEvent(false)
        };return true
    }
    override fun performClick(): Boolean {super.performClick();return true}
    fun release() {jobs.cancel();bitmap?.recycle();bitmap=null}
    override fun onDetachedFromWindow() {release();super.onDetachedFromWindow()}
}

object EvidenceCaption {
    fun image(event: RoundEvent): EvidenceImage? = (PublicVoteRecord.read(event.note)?.image?.takeIf { event.type == EventType.OBSERVE }
        ?: RecallCard.read(event.note)?.primary ?: SpatialEvidence.read(event.note)?.image ?: com.gooseassist.roleintel.RoleIntel.read(event.note)?.image)
        ?.takeIf { it.round == event.roundIndex }
    fun title(event: RoundEvent): String {
        RecallCard.read(event.note)?.let { return it.title(null)+" · 画面待核" }
        val c=CombatNote.parse(event.note);val n=EncounterNote.parse(event.note)
        return "${ReviewInsights.moment(event.roundIndex,event.offsetMs)} · "+(if(event.note.startsWith("【任务进度】"))"总任务进度" else if(PublicVoteRecord.read(event.note)!=null)"投票画面" else c?.let {"${it.kind} · ${it.subject}"} ?: n?.players?.joinToString("、") ?: "游戏画面")
    }
    fun source(event: RoundEvent): String {
        RecallCard.read(event.note)?.let { return event.note.substringBefore('\n').removePrefix("【回忆】") }
        val spatial=SpatialEvidence.read(event.note)
        val ref=image(event) ?: return "此记录没有留存画面"
        if(PublicVoteRecord.read(event.note)!=null)return "投票公布画面 · 双指可放大查看号码和票数"
        val prefix=if(kotlin.math.abs(ref.offsetMs-event.offsetMs)>350)"邻近画面（非当时截图）" else "游戏画面"
        return "$prefix：${ReviewInsights.moment(ref.round,ref.offsetMs)} · ${if(spatial?.recovered==true)"从保存画面补回 · " else ""}${if(spatial!=null && spatial.perceptionMode!="NORMAL")"特殊视野，位置待核对 · " else ""}双指可放大查看"
    }
    fun positionTime(event: RoundEvent): String?=SpatialEvidence.read(event.note)?.takeIf {it.recovered || kotlin.math.abs((it.offsetMs ?: event.offsetMs)-event.offsetMs)>150}
        ?.let {"位置依据画面：${ReviewInsights.moment(event.roundIndex,it.offsetMs ?: event.offsetMs)}${if(it.recovered)"（留存恢复）" else ""}"}
}
