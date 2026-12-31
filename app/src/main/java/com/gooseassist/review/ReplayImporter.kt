package com.gooseassist.review

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.room.withTransaction
import com.gooseassist.assist.*
import com.gooseassist.capture.OcrEngine
import com.gooseassist.data.db.*
import com.gooseassist.detect.OwnRoleReader
import com.gooseassist.detect.Phase
import com.gooseassist.detect.RoleDetector
import com.gooseassist.perception.*
import com.gooseassist.roleintel.SkillResultReader
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

internal data class ImportStatus(val progress:String="", val completed:Long?=null,val error:String?=null)
internal object ImportJob {
    private val scope=CoroutineScope(Dispatchers.Default+SupervisorJob())
    val state=MutableStateFlow(ImportStatus())
    private var active:Job?=null
    fun start(context:Context,uris:List<Uri>,probe:Boolean=false) {
        if(active?.isActive==true || RecordControl.state.value.busy)return
        state.value=ImportStatus("正在准备原片")
        val app=context.applicationContext
        active=scope.launch {
            try {
                val importer=ReplayImporter(app)
                val id=if(probe && com.gooseassist.BuildConfig.DEBUG) {
                    val uri=uris.single()
                    require(uri.scheme=="file" && uri.lastPathSegment=="01-photo.jpg")
                    ReplayMedia(app,uri).use {media->
                        val b=requireNotNull(media.frame(0))
                        try {
                            for(i in 0..2) {
                                state.value=ImportStatus("验证记录流程  ${i+1} / 3")
                                check(importer.recordFrame(b,i*1000L)==(i==2))
                            }
                        } finally {b.recycle()}
                    }
                    requireNotNull(importer.finishRecording(sample=true))
                } else importer.run(uris) { state.value=ImportStatus(it) }
                state.value=ImportStatus(completed=id)
            } catch(_:CancellationException) { state.value=ImportStatus() }
            catch(e:Exception) {
                val reason=when(e) {
                    is SecurityException->"无法读取原片，请用系统文件选择器重新选择"
                    is IllegalArgumentException->e.message?.takeIf {it.any {c->c in '一'..'龥'}} ?: "文件格式或时长不受支持"
                    else->"分析失败，请检查原片是否在本机且可正常打开"
                }
                android.util.Log.w("ReplayImport","Import failed: "+e.javaClass.simpleName+" "+e.stackTrace.take(3).joinToString())
                state.value=ImportStatus(error=reason)
            }
        }
    }
    fun cancel() {active?.cancel()}
}

internal class ReplayImporter(private val app:Context) {
    private val roles=ServiceLocator.rolesRepository.all().associate { it.name to it.id }
    private val names=roles.entries.associate {it.value to it.key}
    private val scenes=if (com.gooseassist.BuildConfig.HAS_VISION) FastSceneModel(app) else null
    private val roster=SettlementRoster(0,roles)
    private val marks=mutableListOf<ClipMark>()
    private val grids=mutableListOf<IdentityGrid.Grid>()
    private val own=mutableListOf<String>()
    private val winners=mutableListOf<String>()
    private val maps=mutableListOf<String>()
    private var round=1
    private var meeting=false
    private var sampled=0
    private var duration=0L
    private var lastSeats=emptyList<Int>()
    private var lastRoom:String?=null
    private var lastSight=-20000L
    private var count=0
    private val badge=lazy {FastBadgeDetector(app)}
    private var lastGrid=-20000L
    private val countPattern=Regex("""(?:经典[-·—一]?|模式[:：]?)(1[0-5]|[5-9])人|(1[0-5]|[5-9])人轮抽""")

    suspend fun run(uris:List<Uri>,progress:(String)->Unit):Long {
        require(uris.size in 1..20) {"一次可选一段录像或同一局的 1 至 20 张截图"}
        try {
            for((index,uri) in uris.withIndex())ReplayMedia(app,uri).use { media->
                val video=media.video()
                require(!video || uris.size==1) {"请单独选择一段录像，或只选同一局的截图"}
                val times=if(video) {
                    duration=media.duration()
                    sampleTimes(duration)
                }else listOf(0L)
                val before=sampled
                for((j,at) in times.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    progress(if(video)"识别录像  ${j+1} / ${times.size}" else "识别截图  ${index+1} / ${uris.size}")
                    val bitmap=media.frame(at) ?: continue
                    try {
                        require(bitmap.width>=420 && bitmap.height>=230 && bitmap.width.toDouble()/bitmap.height in 1.12..2.85) {
                            "请使用完整的横屏游戏画面，避免竖屏黑边或裁切"
                        }
                        analyze(bitmap,at,index)
                    } finally {bitmap.recycle()}
                }
                require(sampled>before) {"未能读取画面，请检查文件格式"}
            }
        } finally { if(badge.isInitialized())badge.value.close() }
        currentCoroutineContext().ensureActive()
        progress("正在整理身份和时间线")
        return withContext(NonCancellable+Dispatchers.IO) { store(uris) }
    }

    private val gate=SettlementGate()
    private val shots=mutableListOf<Uri>()
    private var savedBytes=0L
    private var recording=false
    private var firstAccepted=-1L
    private var aligned=false

    // Called serially, once per fresh projected frame. No partial match is
    // exposed to Room or to the UI while the screen is shared.
    suspend fun recordFrame(b:Bitmap,elapsed:Long):Boolean {
        if(b.width<420 || b.height<230 || b.width.toDouble()/b.height !in 1.12..2.85)return false
        val lines=OcrEngine.recognizeWithBoxes(b)
        if(!gameplayText(lines.map {it.text.replace(" ","")}))return gate.observe(elapsed,false)
        recording=true
        if(firstAccepted<0)firstAccepted=elapsed
        val at=elapsed-firstAccepted
        duration=at.coerceAtLeast(1)
        val before=marks.size
        aligned=false
        analyze(b,at,shots.size,lines)
        if(marks.size>before) {
            val important=marks.subList(before,marks.size).any {it.kind in setOf("身份","结算","技能","会议")}
            val uri=saveShot(b,important)
            if(uri==null) {
                for(i in before until marks.size)marks[i]=marks[i].copy(frame=-1)
            } else shots.add(uri)
        }
        return gate.observe(at,aligned)
    }

    private fun saveShot(b:Bitmap,priority:Boolean):Uri? {
        val dir=java.io.File(app.filesDir,"review-shots")
        if(!canKeepShot(savedBytes,app.filesDir.usableSpace,priority))return null
        return try {
            if(!dir.isDirectory && !dir.mkdirs())return null
            val file=java.io.File(dir,java.util.UUID.randomUUID().toString()+".jpg")
            if(!file.createNewFile())return null
            file.outputStream().buffered().use {out->if(!b.compress(Bitmap.CompressFormat.JPEG,if(priority)94 else 83,out))return null}
            savedBytes+=file.length()
            Uri.parse("review-shot:"+file.name)
        } catch(_:java.io.IOException) {null}
    }

    suspend fun finishRecording(sample:Boolean=false):Long? {
        if(badge.isInitialized())badge.value.close()
        if(!recording || marks.isEmpty())return null
        return withContext(Dispatchers.IO) {store(shots,sample)}
    }

    private fun predict(b:Bitmap):ScenePrediction {
        if (scenes == null) return ScenePrediction("UNKNOWN",0f)
        val rgb=FloatArray(48*30*3)
        var i=0
        for(y in 0..29)for(x in 0..47) {
            val c=b.getPixel(x*b.width/48,y*b.height/30)
            rgb[i++]=(c shr 16 and 255)/255f
            rgb[i++]=(c shr 8 and 255)/255f
            rgb[i++]=(c and 255)/255f
        }
        return scenes.predict(rgb)
    }

    private suspend fun analyze(b:Bitmap,at:Long,index:Int,read:List<com.gooseassist.capture.OcrLine>?=null) {
        val before=marks.size
        sampled++
        val predicted=predict(b)
        val boxes=read ?: OcrEngine.recognizeWithBoxes(b)
        val text=boxes.map {it.text.replace(" ","")}
        val combined=text.joinToString(" ")
        val scene=if(scenes==null && hasActionHud(text) && !meetingScreen(text) && !SettlementPage.matches(text))
            ScenePrediction("GAME",1f) else predicted
        fun mark(k:String,s:String,seats:List<Int> = emptyList(),type:String="MANUAL_NOTE",detail:String=s) {
            marks+=ClipMark(at,index,round,k,s,seats,type,detail)
        }
        val seatsCount=countPattern.find(combined)?.groupValues?.drop(1)?.firstNotNullOfOrNull {it.toIntOrNull()}
        if(seatsCount!=null)count=seatsCount
        val winner=SettlementWinner.banner(text)?.takeIf {it in roles || it in listOf("鹅","鸭","鸭子","鹅阵营","鸭阵营")}
        if(winner!=null && SettlementWinner.hasContext(text)) {
            if(winners.isEmpty())mark("结算","${winner}获胜")
            winners.add(winner)
        }
        val resultPage=SettlementPage.unobstructed(text) || ("对局奖励" in combined && seatsCount!=null)
        aligned=resultPage && SettlementPage.aligned(boxes,b.width)
        if(resultPage) {
            // Re-read a still at alternate text scales. Keep the same source frame
            // and use the roster's alignment and majority rules across reads.
            val sequence=sampled.toLong()*3
            roster.observe(sequence,b.width,boxes)
            if((duration==0L || recording && grids.isEmpty()) && b.width>=1280) {
                for((pass,width) in listOf(1920,1600).withIndex()) {
                    if(width==b.width)continue
                    val rows=roster.imported()
                    if(rows.isNotEmpty() && rows.all {it.roleId!=null})break
                    val scaled=Bitmap.createScaledBitmap(b,width,b.height*width/b.width,true)
                    try {
                        roster.observe(sequence+pass+1,width,OcrEngine.recognizeWithBoxes(scaled))
                    } finally { if(scaled!==b)scaled.recycle() }
                }
            }
        }
        var gridFound=false
        if((resultPage || duration==0L || (!recording && at>=duration-6000)) && grids.size<4 &&
            (duration==0L || at-lastGrid>=1500)) {
            val grid=IdentityRecovery.scan(app,b)
            if(grid!=null) {
                grids.add(grid)
                gridFound=true
                lastGrid=at
                count=grid.count
                mark("结算","结算名单 · 识别到 ${grid.roles.size} 个身份")
            }
        }
        val isMeeting=meetingScreen(text) ||
            (scene.label=="MEETING" && scene.confidence>.9f && text.any {"投票" in it || "发言" in it})
        val rolePage=text.any {it.contains("你的角色") || it.contains("你的身份") || it.contains("你是")} ||
            (text.any {it.contains("阵营")} && (seatsCount!=null || scene.label=="ROLE" || text.any {"获胜条件" in it}))
        val hud=hasActionHud(text)
        val action=hud || scene.label=="GAME" && scene.confidence>=.60f
        when {
            resultPage || gridFound -> {
                if(marks.size==before && marks.none {it.text=="结算名单"})mark("结算","结算名单")
            }
            winner!=null || SettlementPage.matches(text)->Unit
            isMeeting -> {
                if(!meeting) {
                    mark("会议","会议开始 · 以首个可见画面为准",type="MEETING_START")
                    meeting=true
                }
            }
            else -> {
                if(meeting && hud && !chapelScreen(combined) && text.none {"投票" in it || "讨论" in it}) {
                    mark("会议","返回行动阶段",type="MEETING_END")
                    meeting=false
                    lastRoom=null
                    lastSeats=emptyList()
                    round++
                }
                val declared=if(rolePage || scene.label=="ROLE" && scene.confidence>.9f)
                    RoleDetector.detect(text,roles.toList())?.takeIf {it.confidence>=.89} else null
                val identified=declared ?: OwnRoleReader.read(boxes,b.width,b.height,roles.toList(),scene.label,
                    scene.confidence,Phase.ROUND,false,EncounterVision.hasModal(boxes),true)
                if(identified!=null) {
                    if(identified.roleId !in own)mark("身份","本人 · ${identified.name}")
                    own.add(identified.roleId)
                }
                if(action && !meeting && !rolePage && !EncounterVision.hasModal(boxes)) {
                    val room=boxes.filter {
                        (it.left+it.right)/2f/b.width in .81f.. .96f &&
                            (it.top+it.bottom)/2f/b.width in .105f.. .15f
                    }.map {it.text.replace(" ","")}.distinct()
                        .singleOrNull {it in com.gooseassist.data.GameAreas.ALL}
                    val entered=room!=null && lastRoom!=room
                    if(entered && room!=null) {
                        lastRoom=room
                        mark("地点",room)
                        GameMaps.find(RoomMapHints.preferred(room))?.name?.let {maps.add(it)}
                    }
                    val people=if (com.gooseassist.BuildConfig.HAS_VISION) readBadges(b)
                        else visibleNumbers(boxes,b.width,b.height)
                    if(people.isNotEmpty() && (duration==0L || entered || lastSeats!=people || at-lastSight>=15000)) {
                        val desc=people.map {"${it}号"}
                        mark("同场",listOfNotNull(room,desc.joinToString("、")).joinToString(" · "),people,"OBSERVE",EncounterNote.format(EncounterEventKind.MET,desc,room))
                        lastSight=at
                    }
                    lastSeats=people
                    for(skill in SkillResultReader.read(confident(own),text,room)) {
                        if(marks.takeLast(6).none {it.detail==skill.note() && at-it.at<12000})
                            mark("技能",listOfNotNull(skill.target?.let {"${it}号"},skill.result).joinToString(" · "),
                                listOfNotNull(skill.target),detail=skill.note())
                    }
                }
            }
        }
        val map=listOf("老妈鹅飞船","鹅教堂","地下室","丛林神殿","古代沙漠","马拉德庄园","暮色港湾").firstOrNull {it in combined}
            ?: if(chapelScreen(combined))"鹅教堂" else null
        if(map!=null) {
            if(map !in maps)mark("地图",map)
            maps+=map
        }
        if(marks.size==before && (duration==0L || sampled==1 || at-(marks.lastOrNull()?.at ?: 0)>=30000))
            mark("画面",if(duration==0L)"截图 ${index+1}" else if(recording)"对局画面" else "录像采样")
    }

    // A 20:9 phone may have 20px plates at the usual 500px preview height.
    // Re-read the central action area near the digit model's training scale.
    // Each proposal still needs a digit AND its palette. Ignore spatial conflicts.
    private fun readBadges(frame:Bitmap):List<Int> {
        val preview=Bitmap.createBitmap(800,500,Bitmap.Config.ARGB_8888)
        val canvas=android.graphics.Canvas(preview)
        val paint=android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
        val hits=mutableListOf<BadgeHit>()
        try {
            for(height in badgeScales(frame.width,frame.height)) {
                val w=frame.width*height.toFloat()/frame.height
                val left=400f-w/2
                val top=250f-height/2f
                canvas.drawBitmap(frame,null,android.graphics.RectF(left,top,left+w,top+height),paint)
                for(d in badge.value.detect(preview,checkPalette=true,includeEncounterDigits=true,checkDoubleDigits=true)) {
                    if(!d.paletteConfirmed || d.number !in 1..15)continue
                    hits+=BadgeHit(d.number,(d.x*800-left)/w,(d.y*500-top)/height)
                }
            }
        } finally { preview.recycle() }
        return mergeBadges(hits)
    }

    private suspend fun store(uris:List<Uri>,sample:Boolean=false):Long {
        val db=AppDatabase.get(app)
        val gridCount=confident(grids.map {it.count})
        val auto=roster.imported()
        val size=gridCount ?: auto.size.takeIf {it>0} ?: count
        val role=confident(own)
        val winner=confident(winners)
        val end=System.currentTimeMillis()
        val start=end-duration
        val data=ReplayTimeline(uris.map {it.toString()},duration,marks,sampled,recording)
        return db.withTransaction {
            val id=db.gameDao().insert(GameEntity(startedAt=start,endedAt=end,myRole=role,playerCount=size,sample=sample))
            val rows=(1..size).map {n->
                val optical=auto.find {it.seat==n}
                val matched=confident(grids.mapNotNull {it.roles[n]})
                val read=matched ?: optical?.roleId
                ResultPlayer(id,n,optical?.nickname,read,names[read])
            }
            db.gameDao().saveSource(ReplaySource(id,data.encode()))
            for(m in marks)db.eventDao().insert(EventEntity(gameId=id,type=m.event,roundIndex=m.round,
                offsetMs=m.at,wallClock=start+m.at,note=m.detail))
            if(winner!=null)app.getSharedPreferences("public_settlements",0).edit().putString(id.toString(),winner).apply()
            confident(maps)?.let {app.getSharedPreferences("import_maps",0).edit().putString(id.toString(),it).apply()}
            LocalRoster.save(app,id,rows)
            id
        }
    }
}
