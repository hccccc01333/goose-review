package com.gooseassist.assist

import android.content.Context
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.gooseassist.detect.Phase
import com.gooseassist.data.llm.LlmSettings
import com.gooseassist.game.goose.GooseTools
import com.gooseassist.harness.runtime.*
import com.gooseassist.harness.session.*
import com.gooseassist.harness.trace.FileAgentTraceSink
import kotlinx.coroutines.*
import java.io.File

/** Optional controls for opening visual game features. Actual play assistance belongs to the passive HUD. */
class AiQuickAskPanel(private val context: Context,private val onClose:()->Unit,private val onSettings:()->Unit={},
    private val onRoute:()->Unit={},private val onManualNote:()->Unit={},private val onEvidence:(RoundEvent)->Unit={},
    private val onFeature:(String)->Unit={}) {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val guard=PanelResultGuard()
    private var key:List<Any?>?=null
    private lateinit var status:TextView
    private lateinit var body:LinearLayout
    private var board:MeetingBoard?=null
    private lateinit var toolsView:LinearLayout
    private lateinit var toolsScroll:ScrollView
    internal fun albumFor(event:RoundEvent)=board?.albumFor(event).orEmpty()
    private var selectMemory:((Int?)->Unit)?=null
    private fun toggleTools(show:Boolean,seat:Int?=null) {
        board?.visibility=if(show)View.GONE else View.VISIBLE
        toolsView.visibility=if(show || board==null)View.VISIBLE else View.GONE
        if(show) {
            selectMemory?.invoke(seat)
            toolsScroll.scrollTo(0,0)
        }
    }
    private var busy=false
    private var memorySeat:Int?=null
    private var memoryJob:Job?=null
    private var memoryGame:Long?=null
    private var meetingScope:PanelResultScope?=null
    private fun dp(n:Int)=(n*context.resources.displayMetrics.density).toInt()
    private fun label(s:String,size:Float=14f)=TextView(context).apply {text=s;textSize=size;setTextColor(OverlayVisuals.ink)}
    private fun action(s:String,click:()->Unit)=label(s).apply {
        minimumHeight=dp(48);gravity=Gravity.CENTER_VERTICAL;setPadding(dp(12),dp(8),dp(12),dp(8));background=OverlayVisuals.touch(context)
        setOnClickListener {click()};layoutParams=LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=dp(6)}
    }
    private fun paperAction(title:String,click:()->Unit)=action(title,click).apply {
        setTextColor(OverlayVisuals.surface)
        paint.isFakeBoldText=true
        background=android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x28486C35),
            OverlayVisuals.shape(context,0xFFFFF9EC.toInt(),10f),null)
    }
    private fun currentScope():PanelResultScope {
        val t=AssistRuntime.timer.value
        return PanelResultScope(ServiceLocator.gameRepository.currentGameId.value,t.phase,t.meetingCount,t.serviceRunning,
            AssistRuntime.currentRoleId.value,AssistRuntime.selfNumber.value)
    }
    fun build(maxHeight:Int,meeting:Boolean=false,compact:Boolean=false):LinearLayout {
        val host=LinearLayout(context).apply {orientation=LinearLayout.VERTICAL}
        toolsView=buildTools(maxHeight,meeting)
        if(meeting) {
            val overview=MeetingBoard(context,compact,scope,{toggleTools(true,it)},onEvidence,onClose)
            board=overview
            host.addView(overview,LinearLayout.LayoutParams(-1,-2))
        }
        host.addView(toolsView,LinearLayout.LayoutParams(-1,-2))
        toggleTools(meeting && !AssistRuntime.realTimeRecordEnabled.value)
        refresh()
        return host
    }
    private fun buildTools(maxHeight:Int,meeting:Boolean):LinearLayout=object:LinearLayout(context) {
        override fun onMeasure(w:Int,h:Int) {super.onMeasure(w,View.MeasureSpec.makeMeasureSpec(minOf(maxHeight,dp(420)),View.MeasureSpec.AT_MOST))}
    }.apply {
        orientation=LinearLayout.VERTICAL;background=OverlayVisuals.shape(context,OverlayVisuals.surface,20f,true)
        addView(LinearLayout(context).apply {
            gravity=Gravity.CENTER_VERTICAL;setPadding(dp(14),dp(4),dp(4),0)
            addView(android.widget.ImageView(context).apply {
                setImageResource(com.gooseassist.R.drawable.review_note)
            },LinearLayout.LayoutParams(dp(36),dp(36)).apply {rightMargin=dp(6)})
            addView(label(if(meeting)"‹ 会议总览" else "本局助手",17f).apply {
                setTypeface(typeface,android.graphics.Typeface.BOLD)
                if(meeting) {
                    minimumHeight=dp(44);gravity=Gravity.CENTER_VERTICAL
                    setOnClickListener {if(AssistRuntime.realTimeRecordEnabled.value)toggleTools(false) else onClose()}
                }
            },LinearLayout.LayoutParams(0,-2,1f))
            addView(OverlayVisuals.iconButton(context,"辅助设置",OverlayVisuals.Glyph.SETTINGS) {onSettings()},LinearLayout.LayoutParams(dp(48),dp(48)))
            addView(OverlayVisuals.iconButton(context,"收起局内面板",OverlayVisuals.Glyph.CLOSE) {onClose()},LinearLayout.LayoutParams(dp(48),dp(48)))
        })
        status=label("",12f).apply {setTextColor(OverlayVisuals.muted);setPadding(dp(14),0,dp(14),dp(10))};addView(status)
        body=LinearLayout(context).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(4),dp(12),dp(8))}
        toolsScroll=ScrollView(context).apply {addView(body)}
        addView(toolsScroll,LinearLayout.LayoutParams(-1,0,1f))
    }
    fun close() {guard.clear();scope.cancel()}
    fun refresh() {
        if(!::body.isInitialized)return
        board?.tick()
        val t=AssistRuntime.timer.value
        val s=currentScope()
        if(guard.invalidateIfChanged(s)) {scope.coroutineContext.cancelChildren();busy=false;key=null}
        val now=SystemClock.elapsedRealtime()
        val overview=GooseSessionOverview.build(t,AssistRuntime.captureActive.value,AssistRuntime.realTimeRecordEnabled.value,AssistRuntime.events.value,now)
        status.text=listOfNotNull(overview.round?.let {
            if(t.phase==Phase.MEETING)"第${it}轮会议 · 会前行动 ${overview.timeText}" else "第${it}轮 · ${overview.timeText}"
        }, t.gameTimeText(now)?.let { "整局 $it" },
            ServiceLocator.rolesRepository.byId(AssistRuntime.currentRoleId.value)?.name,
            AssistRuntime.selfNumber.value?.let {"我：${it}号"}).joinToString(" · ").ifBlank {"等待进入游戏"}
        val role=s.roleId
        val active=t.serviceRunning && t.phase in setOf(Phase.ROUND,Phase.MEETING)
        val meeting=t.phase==Phase.MEETING
        val round=if(meeting)t.meetingCount else t.meetingCount+1
        val featured=if(active)roleShortcut(role) else null
        val lastPicture=if(meeting) AssistRuntime.events.value.lastOrNull {
            it.type==EventType.MEETING_START || it.note.startsWith("【回忆】") || it.note.startsWith("【技能情报") || it.note.startsWith("【相遇】")
        }?.id else null
        val known=if(meeting)AssistRuntime.playerPlates.value.values.mapNotNull { it.number.toIntOrNull() }.toSet() else emptySet()
        val next=listOf(s,LlmSettings.isReady,AssistRuntime.realTimeRecordEnabled.value,lastPicture,known,
            if(meeting)AssistRuntime.sightings.value else null,if(meeting)AssistRuntime.provisionalPhotos.value else null,
            if(meeting)AssistRuntime.events.value.count {it.type!=EventType.SPEECH && it.type!=EventType.TRANSCRIPT} else null,if(meeting)AssistRuntime.projectionScale.value else null)
        if(!meeting)meetingScope=null
        else if(meetingScope!=s){meetingScope=s;memorySeat=null;board?.reset()}
        if(key==next) {
            refreshSpeech?.invoke()
            updateResult(featured,role,round)
            return
        }
        key=next;refreshSpeech=null;selectMemory=null;body.removeAllViews()
        if(meeting && !AssistRuntime.realTimeRecordEnabled.value)toggleTools(true)
        resultText=null
        lastEvents=null
        if(active && AssistRuntime.realTimeRecordEnabled.value) {
            memoryJob?.cancel()
            val game=ServiceLocator.gameRepository.currentGameId.value
            if(game!=memoryGame) { memorySeat=null;memoryGame=game }
            val memory=LinearLayout(context).apply { orientation=LinearLayout.VERTICAL }
            body.addView(memory)
            fun loadMemory() {
                memoryJob?.cancel()
                val events=if(meeting) AssistRuntime.events.value+AssistRuntime.provisionalPhotos.value
                    else AssistRuntime.events.value
                val sightings=AssistRuntime.sightings.value
                val viewer=AssistRuntime.selfNumber.value?.toIntOrNull()
                memoryJob=scope.launch {
                    val scale=AssistRuntime.projectionScale.value
                    val (index,model)=withContext(Dispatchers.Default) {
                        val points=AssistRuntime.continuousRoute.snapshot(round)
                        val memory=SeatMemory.live(round,viewer,events,sightings,points,scale,known)
                        if(meeting)memory.withSceneLinks(round) to MeetingOverlayModel.from(memory,round,viewer,events)
                        else memory to null
                    }
                    if(key==next && currentScope()==s && AssistRuntime.realTimeRecordEnabled.value) {
                        showMemory(memory,index,viewer,meeting)
                        if(model!=null)board?.update(model,viewer)
                    }
                }
            }
            if(meeting) loadMemory()
            else memory.addView(paperAction("按号码回看本局截图") { loadMemory() })
            if(meeting) {
                val self=AssistRuntime.selfNumber.value?.toIntOrNull()
                val cards=AssistRuntime.events.value.recallForSeat(self).asReversed().filter { it.roundIndex==round }
                    .mapNotNull { event -> RecallCard.read(event.note)?.let { event to it } }
                    .sortedBy { it.second.kind.ordinal }
                if(cards.isNotEmpty()) {
                    body.addView(label("本轮回忆 · 点开核对画面",13f).apply {
                        setTextColor(OverlayVisuals.accent); setPadding(dp(4),0,0,dp(6))
                    })
                    val list=LinearLayout(context).apply { orientation=LinearLayout.VERTICAL }
                    body.addView(list)
                    fun render(all:Boolean) {
                        list.removeAllViews()
                        val visible=if(all)cards else cards.distinctBy { it.second.kind }.take(3)
                        for((event,card) in visible) {
                            val time=com.gooseassist.util.TimeFmt.mmss(event.offsetMs)
                            list.addView(paperAction("$time  ${card.title(self)}  ·  ${card.frames.size} 张\n${card.detail(self)}") {
                                onEvidence(event)
                            })
                        }
                        if(all || visible.size<cards.size) {
                            list.addView(action(if(all)"收起回忆" else "全部回忆 · ${cards.size} 条") { render(!all) })
                        }
                    }
                    render(false)
                }
            } else body.addView(label("长按悬浮球，保留近 15 秒关键帧",13f).apply {
                setTextColor(OverlayVisuals.accent);setPadding(dp(4),0,0,dp(8))
            })
        }
        featured?.let {feature->
            body.addView(LinearLayout(context).apply {
                orientation=LinearLayout.HORIZONTAL
                gravity=Gravity.CENTER_VERTICAL
                setPadding(dp(12),dp(10),dp(12),dp(10))
                background=OverlayVisuals.touch(context,0xFFFFDB89.toInt(),14f)
                setOnClickListener {onFeature(feature.id)}
                addView(LinearLayout(context).apply {
                    orientation=LinearLayout.VERTICAL
                    addView(label(feature.title,16f).apply {paint.isFakeBoldText=true;setTextColor(OverlayVisuals.surface)})
                    resultText=label(feature.hint,13f).apply {setTextColor(0xFF42482C.toInt());setPadding(0,dp(3),0,0)}
                    addView(resultText)
                },LinearLayout.LayoutParams(0,-2,1f))
                addView(label("›",24f).apply {setTextColor(OverlayVisuals.surface)})
            },LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=dp(6)})
            updateResult(featured,role,round)
        }
        body.addView(label(if(meeting)"会议回看" else "本轮记录",13f).apply {paint.isFakeBoldText=true;setTextColor(OverlayVisuals.accent);setPadding(dp(4),dp(4),0,dp(8))})
        val entries=buildList {
            if(meeting)add("route" to "路线回放")
            add("encounter" to "相遇记录")
            if(meeting)add("brief" to "会议回顾")
            add("body" to "尸体记录")
            if(featured?.id!="kill")add("kill" to "出刀记录")
            add("marks" to "会议标注")
        }
        entries.chunked(2).forEach {pair->body.addView(LinearLayout(context).apply {
            pair.forEachIndexed {index,(id,title)->addView(paperAction(title) {
                if(id=="route")onRoute() else onFeature(id)
            }.apply {
                if(context.resources.configuration.fontScale<=1.35f && context.resources.configuration.screenWidthDp>=340) {
                    val glyph=when(id) {
                        "route"->OverlayVisuals.Glyph.ROUTE
                        "encounter"->OverlayVisuals.Glyph.PEOPLE
                        "marks"->OverlayVisuals.Glyph.FLAG
                        "brief"->OverlayVisuals.Glyph.NOTES
                        "body"->OverlayVisuals.Glyph.LOCATION
                        else->OverlayVisuals.Glyph.CLOCK
                    }
                    setCompoundDrawablesRelative(OverlayVisuals.Mark(glyph).apply {setBounds(0,0,dp(20),dp(20))},null,null,null)
                    compoundDrawablePadding=dp(8)
                } else gravity=Gravity.CENTER
                isEnabled=active && (id!="route" || t.phase==Phase.MEETING)
                alpha=if(isEnabled)1f else .68f
            },LinearLayout.LayoutParams(0,-2,1f).apply {bottomMargin=dp(8);if(index==0)rightMargin=dp(8)})}
        })}
        body.addView(action(if(featured==null)"技能记录  ›" else "全部技能记录  ›") {showSkills(active)}.apply { isEnabled=active })
        if(!active)body.addView(label("进入对局后，这里的功能即可使用",12f).apply {setTextColor(OverlayVisuals.muted);setPadding(dp(4),dp(8),dp(4),dp(4))})
        if(LlmSettings.isReady && active)body.addView(action("AI 帮我整理") {showAi()})
    }
    private var resultText:TextView?=null
    private var lastEvents:List<RoundEvent>?=null
    private var resultJob:Job?=null
    // A new utterance should not tear down the encounter list while the user is reading.
    private var refreshSpeech:(()->Unit)?=null
    private fun addSpeech(container:LinearLayout,focusBox:LinearLayout,index:SpeakerIndex) {
        val round=index.round
        val game=ServiceLocator.gameRepository.currentGameId.value
        val box=LinearLayout(context).apply { orientation=LinearLayout.VERTICAL }
        container.addView(box)
        var prior:List<RoundEvent>?=null
        var lastStatus:String?=null
        var lastSeat:Int?=null
        var log=MeetingSpeechLog(emptyList(),emptyList())
        val roleNames by lazy(LazyThreadSafetyMode.NONE) {ServiceLocator.rolesRepository.all().map {it.name}}
        var expanded=false
        fun update(force:Boolean) {
            val current=AssistRuntime.events.value
            val status=if(AssistRuntime.transcriptEnabled.value)AssistRuntime.transcriptStatus.value
                else "转写未开 · 辅助首页可开启"
            val now=SystemClock.elapsedRealtime()
            val seat=AssistRuntime.speakerTurn.value?.takeIf {
                it.active(game,round,now) && AssistRuntime.ocrEnabled.value && AssistRuntime.captureActive.value
            }?.seat
            if(!force && current===prior && status==lastStatus && seat==lastSeat)return
            if(current!==prior)log=MeetingSpeechLog.read(round,current)
            if(seat!=lastSeat || current!==prior) {
                lastSeat=seat
                focusBox.removeAllViews()
                val focus=index.get(round,seat)
                if(focus!=null) {
                    val title="${focus.seat}号轮麦  ·  本轮记忆"
                    focusBox.addView(label(title,15f).apply {
                        setTextColor(OverlayVisuals.accent)
                        paint.isFakeBoldText=true
                        setPadding(dp(6),dp(6),0,dp(4))
                    })
                    fun detail(text:String,event:RoundEvent?=null) {
                        if(event==null)focusBox.addView(label(text,14f).apply {
                            setPadding(dp(6),dp(3),dp(6),dp(3))
                        }) else focusBox.addView(paperAction("$text  ›") {onEvidence(event)}.apply {
                            minimumHeight=dp(40)
                            setPadding(dp(6),dp(4),dp(6),dp(4))
                        })
                    }
                    for(row in focus.skills.take(2))
                        detail(com.gooseassist.util.TimeFmt.mmss(row.at)+"  "+row.label,row.open)
                    if(focus.meetings.isEmpty())detail("本轮暂无目击")
                    for(scene in focus.meetings.take(3))detail(focus.describe(scene),scene.photo)
                    val quotes=log.bySeat[focus.seat].orEmpty()
                    if(quotes.isNotEmpty()) {
                        val tags=SpeakerStatements.highlights(focus.seat,quotes,roleNames)
                        if(tags.isNotEmpty())detail(tags.takeLast(4).joinToString("  ·  "))
                        detail("本轮转写  "+quotes.last())
                    }
                    focusBox.addView(label("本轮总览",12f).apply {
                        setTextColor(OverlayVisuals.muted)
                        setPadding(dp(6),dp(9),0,dp(3))
                    })
                }
            }
            prior=current
            lastStatus=status
            box.removeAllViews()
            val header="发言  ${log.phrases.size} 段  ·  $status"
            box.addView(action(header+if(log.phrases.size>1) (if(expanded)"  收起" else "  展开") else "") {
                if(log.phrases.size>1) {expanded=!expanded;update(true)}
            }.apply {
                isClickable=log.phrases.size>1
                setTextColor(OverlayVisuals.accent)
                textSize=13f
                setPadding(dp(6),dp(3),dp(6),dp(3))
                minimumHeight=dp(36)
            })
            if(log.order.isNotEmpty())box.addView(label("轮麦  "+log.sequence,13f).apply {
                setTextColor(OverlayVisuals.muted);setPadding(dp(6),0,0,dp(5))
            })
            for(line in if(expanded)log.phrases else log.phrases.takeLast(1)) {
                box.addView(label(line,14f).apply {setPadding(dp(6),dp(2),dp(6),dp(6))})
            }
        }
        refreshSpeech={update(false)}
        update(true)
    }

    private fun glance(container:LinearLayout,summary:MeetingGlance,self:Int?,all:Boolean,expand:()->Unit) {
        fun title(text:String) {
            container.addView(label(text,13f).apply {
                setTextColor(OverlayVisuals.accent)
                paint.isFakeBoldText=true
                setPadding(dp(5),dp(5),0,dp(4))
            })
        }
        fun line(at:Long,text:String,photo:RoundEvent?) {
            val time=com.gooseassist.util.TimeFmt.mmss(at)
            val view=LinearLayout(context).apply {
                gravity=Gravity.CENTER_VERTICAL
                minimumHeight=dp(36)
                setPadding(dp(6),dp(5),dp(5),dp(5))
                if(photo!=null) {
                    background=OverlayVisuals.touch(context)
                    setOnClickListener { onEvidence(photo) }
                    contentDescription="$time  $text，查看原图"
                }
            }
            view.addView(label(time,12f).apply {setTextColor(OverlayVisuals.muted)},LinearLayout.LayoutParams(dp(46),-2))
            view.addView(label(text,14f).apply {paint.isFakeBoldText=true},LinearLayout.LayoutParams(0,-2,1f))
            if(photo!=null)view.addView(label("›",18f))
            container.addView(view,LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=dp(2)})
        }
        val focus=LinearLayout(context).apply {orientation=LinearLayout.VERTICAL}
        container.addView(focus)
        val actions=summary.actions
        val scenes=summary.scenes
        if(actions.isNotEmpty()) {
            title("技能与结果")
            for(row in if(all)actions else actions.take(2))line(row.at,row.label,row.open)
        } else title("本轮暂无已确认的技能记录")
        title("相遇  ·  本人位置 / 同画面号码"+if(self==null)"（可能含本人）" else "")
        for(row in if(all)scenes else scenes.take(4))line(row.at,row.label,row.photo)
        if(scenes.isEmpty())container.addView(label("本轮没有可核对的号码",13f))
        if(actions.size>2 || scenes.size>4)container.addView(action(
            if(all)"收起" else "全部相遇 ${scenes.size} 条  ·  技能 ${actions.size} 条  ›",expand))
        addSpeech(container,focus,summary.speakers)
    }

    private fun showMemory(container:LinearLayout,index:SeatMemory,self:Int?,meeting:Boolean) {
        container.removeAllViews()
        if(!meeting || index.glance==null)container.addView(label(index.summary+if(self==null) " · 本人号待确认" else "",13f).apply {
            setTextColor(OverlayVisuals.accent);setPadding(dp(4),dp(6),0,dp(6))
        })
        val details=LinearLayout(context).apply { orientation=LinearLayout.VERTICAL }
        val buttons=LinearLayout(context)
        val scroll=android.widget.HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled=true
            addView(buttons)
        }
        fun render(n:Int?,limit:Int=8) {
            memorySeat=n
            for(i in 0 until buttons.childCount) {
                val tab=buttons.getChildAt(i)
                tab.background=OverlayVisuals.touch(context,if(tab.tag==n)0xff365fd5.toInt() else OverlayVisuals.raised)
            }
            details.removeAllViews()
            refreshSpeech=null
            if(n==null && meeting && index.glance!=null) {
                val all=limit==Int.MAX_VALUE
                glance(details,index.glance,self,all) { render(null,if(all)15 else Int.MAX_VALUE) }
                return
            }
            val rows=when(n) {
                null,-5 -> index.overview.map { it.row }
                -1 -> index.closing
                -2 -> index.skills
                -3 -> index.candidates.map { it.row }
                -4 -> index.groups
                else -> index.players[n].orEmpty()
            }
            val title=when(n) {
                null -> if(meeting) "本轮目击" else "本轮记忆总览"
                -5 -> "每位玩家最后目击"
                -1 -> "会前最后 15 秒"
                -2 -> "本轮技能与出刀"
                -3 -> "仅截图候选 · 未确认目击"
                -4 -> "同框回看 · 按画面时间倒序"
                else -> "${n}号 · 本局记录"
            }
            details.addView(label("$title · ${rows.size} 条",13f).apply {
                setTextColor(OverlayVisuals.accent);setPadding(dp(4),0,0,dp(6))
            })
            if((n==null || n == -5) && index.candidates.isNotEmpty()) {
                val numbers=index.candidates.joinToString("、") { "${it.seat}号" }
                details.addView(action("仅截图候选  $numbers"+(if(self==null)" · 可能含本人" else "")+"  ›") {render(-3,15)})
            }
            if((n==null || n == -5) && index.unseen.isNotEmpty()) {
                details.addView(label("已知号码中本轮未跟踪到 "+index.unseen.joinToString("、"),12f).apply {
                    setPadding(dp(4),0,0,dp(6))
                })
            }
            for((i,row) in rows.take(limit).withIndex()) {
                val event=row.open
                if(n==null || n == -5 || n == -3) {
                    val seat=if(n==null || n == -5)index.overview[i].seat else index.candidates[i].seat
                    details.addView(LinearLayout(context).apply {
                        gravity=Gravity.CENTER_VERTICAL
                        val time=index.bell?.takeIf {it>=row.at}?.let { "会前${(it-row.at+999)/1000}秒" }
                            ?: com.gooseassist.util.TimeFmt.mmss(row.at)
                        val text=time+"  "+if(n==null || n == -5)row.label.substringAfter(" · ") else row.label
                        addView(action("${seat}号") { render(seat) },LinearLayout.LayoutParams(dp(66),-2))
                        addView(if(event!=null) paperAction("$text  ›") { onEvidence(event) }
                            else action(text) { render(seat) },LinearLayout.LayoutParams(0,-2,1f))
                    })
                } else if(event!=null) details.addView(paperAction(row.text+"  ›") { onEvidence(event) })
                else details.addView(label(row.text,13f).apply {setPadding(dp(4),dp(6),0,dp(6))})
            }
            if(rows.isEmpty())details.addView(label("暂无可核对的记录",13f))
            if(rows.size>limit) details.addView(action("查看其余 ${rows.size-limit} 条") {render(n,limit+12)})
            if(n!=null) details.addView(action("返回总览") { render(null,15) })
        }
        fun tab(text:String,seat:Int?)=buttons.addView(action(text) { render(seat,if(seat==null)15 else 8) }.apply {tag=seat},
            LinearLayout.LayoutParams(-2,-2))
        tab("总览",null)
        if(meeting && index.glance!=null)tab("按人",-5)
        if(meeting)tab("最后 15 秒",-1)
        if(index.groups.isNotEmpty())tab("同框 ${index.groups.size}",-4)
        tab("技能",-2)
        if(index.candidates.isNotEmpty())tab("候选 ${index.candidates.size}",-3)
        for(n in index.players.keys)tab("${n}号",n)
        if(meeting && index.glance!=null)container.addView(details)
        container.addView(label("点号码看本局 · 点 › 看原图",12f))
        container.addView(scroll)
        if(!meeting || index.glance==null)container.addView(details)
        selectMemory={seat->render(seat,15)}
        render(memorySeat?.takeIf { it in index.players || it == -4 && index.groups.isNotEmpty() ||
            it == -3 && index.candidates.isNotEmpty() || it == -2 || meeting && (it == -1 || it == -5) },15)
        if(meeting && AssistRuntime.photoUsage.value.isNotBlank())
            container.addView(label(AssistRuntime.photoUsage.value,12f).apply { setTextColor(OverlayVisuals.muted) })
    }

    private fun updateResult(feature:RoleShortcut?,role:String?,round:Int) {
        val target=resultText ?: return
        if(feature==null)return
        val events=AssistRuntime.events.value
        if(events===lastEvents)return
        lastEvents=events
        resultJob?.cancel()
        resultJob=scope.launch {
            val recent=withContext(Dispatchers.Default) {
                val current=events.asReversed().asSequence().take(160).filter {it.roundIndex==round}.toList()
                val row=PreparedRecords.build(current).lastOrNull {feature.accepts(it,role)}
                row?.let {com.gooseassist.util.TimeFmt.mmss(it.event.offsetMs)+"  ·  "+it.title.removePrefix(feature.title+" · ")}
            }
            if(resultText===target)target.text=recent ?: feature.hint
        }
    }
    private fun showSkills(active:Boolean) {
        body.removeAllViews()
        listOf("tracker" to "跟踪方位","scan" to "探测记录","engineer" to "工程师红圈",
            "detective" to "侦探查验","medium" to "通灵结果","mortician" to "验尸结果","skills" to "其他技能").forEach {(id,title)->
            body.addView(paperAction(title) {onFeature(id)}.apply {isEnabled=active;alpha=if(active)1f else .45f})
        }
        body.addView(action("返回") {key=null;refresh()})
    }
    private fun showAi() {
        body.removeAllViews()
        listOf("整理这一轮的发言要点","这一轮有什么需要留意？").forEach {q->body.addView(action(q) {ask(q)})}
        body.addView(action("返回") {key=null;refresh()})
    }
    private fun ask(question:String) {
        if(busy)return
        val request=guard.begin(currentScope());busy=true;body.removeAllViews()
        val answerView=label("正在整理…");body.addView(answerView)
        body.addView(action("返回") {guard.clear();scope.coroutineContext.cancelChildren();busy=false;key=null;refresh()})
        scope.launch {
            try {
                val provider=withContext(Dispatchers.IO) {SessionSnapshot.capture(GooseAgentSessionProvider())}
                val runtime=AgentRuntime(OpenAiToolCallingModel {LlmSettings.config.value},GooseTools.create(provider),FileAgentTraceSink(File(context.filesDir,"agent_traces")))
                val answer=runtime.ask(question,provider.context(),isCurrent={guard.isCurrent(request,currentScope())})
                if(guard.isCurrent(request,currentScope()))answerView.text=answer.text
            } catch(c:CancellationException) {throw c}
            catch(e:Exception) {if(guard.isCurrent(request,currentScope()))answerView.text="暂时无法整理，请稍后再试"}
            finally {busy=false}
        }
    }
}
