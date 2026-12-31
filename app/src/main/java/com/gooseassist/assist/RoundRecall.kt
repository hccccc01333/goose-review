package com.gooseassist.assist

/** The total is shared across rounds. Reserve space for future high-value primary images. */
internal class RecallBudget {
    private val saved = mutableMapOf<Pair<Long,Long>,EvidenceImage>()
    private var bytes = 0
    private var round = 1
    fun begin(index:Int) {round=index.coerceIn(1,8)}
    val usage get() = "回忆图 ${saved.size}/160 张 · ${bytes*10/1048576/10.0}/20 MB"
    fun store(frame:RecallFrame, kind:RecallKind, primary:Boolean, write:()->EvidenceImage?):EvidenceImage? {
        val key=frame.at to frame.sequence
        saved[key]?.let { return it }
        val important=kind in setOf(RecallKind.MARK,RecallKind.SKILL,RecallKind.COOLDOWN,RecallKind.MANUAL,RecallKind.BODY)
        val cap=when {
            important && primary -> minOf(160,112+12*(round-1))
            important -> minOf(136,96+10*(round-1))
            // Keep 32 slots for skill evidence. Unlock additional ordinary
            // photo capacity each round, even after a crowded opening.
            primary -> minOf(128,80+12*(round-1))
            else -> minOf(96,56+8*(round-1))
        }
        // Leave at least 10 MiB for important evidence even after all rounds unlock.
        val byteCap=if(important) cap*128*1024 else minOf(cap*128*1024,(7+minOf(round-1,3))*1024*1024)
        if(saved.size>=cap || bytes+frame.jpeg.size>byteCap)return null
        val image=write() ?: return null
        saved[key]=image
        bytes+=frame.jpeg.size
        return image
    }
}

/** Main-thread owner. No bitmap read, compression or disk access here. */
class RoundRecall(
    private val enabled:()->Boolean = { AssistRuntime.realTimeRecordEnabled.value },
    private val persist:(RecallFrame,Int,Long)->EvidenceImage? = { frame, round, anchor ->
        ServiceLocator.evidenceStore.recall(frame,round,anchor)
    },
    private val emit:(RecallCard)->Unit
) {
    private var window:RecallWindow?=null
    private var normal=true
    private var round=0
    private var validFrom=0L
    private var budget=RecallBudget()
    val usage get()=budget.usage
    private val pending=mutableListOf<RecallPick>()
    private var glimpse:RecallFrame?=null
    private val pictured=mutableSetOf<Int>()
    private var briefCount=0
    private var pairCount=0
    private val unbound=mutableListOf<Pair<RecallCard,Set<Int>>>()
    // Raw plate frames arrive more frequently than the sampled recall JPEGs.
    // Keep references only, at most one pending and one supported photo per seat.
    private data class Opening(val photo:EvidenceImage,val badge:com.gooseassist.perception.FastBadge,val seq:Long)
    private val opening=mutableMapOf<Int,Opening>()
    private val supported=mutableMapOf<Pair<Int,Int>,EvidenceImage>()
    private var selfNumber:Int?=null

    fun observeOpening(at:Long,seq:Long,badges:List<com.gooseassist.perception.FastBadge>,image:EvidenceImage?) {
        if(window==null || !enabled() || selfNumber!=null || at<validFrom)return
        for((n,reads) in badges.groupBy {it.number}) {
            if(n !in 1..15 || (round to n) in supported)continue
            val plate=reads.singleOrNull()?.takeIf {
                !it.redName && !it.encounterOnly && it.paletteConfirmed && it.confidence>=.9f
            }
            if(plate==null) { opening.remove(n);continue }
            val old=opening[n]
            if(old!=null && seq>old.seq && at-old.photo.sourceAt in 80..550 &&
                kotlin.math.hypot(plate.x-old.badge.x,plate.y-old.badge.y)<.18f) {
                supported[round to n]=old.photo
                opening.remove(n)
            } else if(image!=null && image.round==round && image.sourceAt==at &&
                (old==null || at-old.photo.sourceAt>550))opening[n]=Opening(image,plate,seq)
        }
    }
    private var lastCrowd:Pair<Long,Set<Int>>?=null
    var storageBlocked=false
        private set

    fun begin(index:Int,anchor:Long) {
        if(index==1) {
            supported.clear()
            budget=RecallBudget()
            unbound.clear()
            selfNumber=null
        }
        opening.clear()
        budget.begin(index)
        pictured.clear()
        briefCount=0
        pairCount=0
        glimpse=null
        normal=true
        round=index
        validFrom=anchor
        lastCrowd=null
        pending.clear()
        window=RecallWindow(anchor)
    }

    /** Called with a verified seat only. A single unbound plate may have been our own. */
    fun bindSelf(seat:Int, recover:(EvidenceImage,Int)->Unit) {
        if(seat !in 1..15 || !enabled())return
        if(selfNumber==seat && unbound.isEmpty() && supported.isEmpty())return
        if(selfNumber==null)saveGlimpse(emptySet(),null)
        // Commit any pre-binding group while it still belongs to the unbound queue.
        val buffer=window
        if (buffer!=null && selfNumber==null) {
            val groups=pending.filter { it.kind==RecallKind.CROWD }
            pending.removeAll(groups.toSet())
            for(pick in groups)save(buffer.completeGroup(pick,Long.MAX_VALUE),null)
        }
        selfNumber=seat
        val rows=unbound.toList()
        unbound.clear()
        val seen=mutableSetOf<Pair<Int,Int>>()
        for((key,photo) in supported) if(key.second!=seat && seen.add(key))recover(photo,key.second)
        supported.clear()
        opening.clear()
        for((card,stable) in rows) {
            val peers=stable-seat
            if(card.kind==RecallKind.SIGHTING && card.seats.size==1 && seat !in card.seats)
                emit(card)
            for(n in peers) if(seen.add(card.primary.round to n)) recover(card.primary,n)
        }
    }

    // Unbound singletons are available to the current meeting for visual review
    // only. Never write them as a confirmed encounter before self is verified.
    fun provisional():List<RoundEvent> = if(selfNumber!=null || !enabled()) emptyList() else
        supported.filterKeys {it.first==round}.map { (key,ref) ->
            val card=RecallCard(RecallKind.SIGHTING,ref,listOf(ref),setOf(key.second),emptySet(),null,null,setOf(key.second))
            RoundEvent(-1L,EventType.OBSERVE,round,ref.offsetMs,0,card.note(null))
        } + unbound.mapNotNull { (card,_) ->
            if(card.primary.round!=round || card.kind!=RecallKind.SIGHTING || card.seats.size!=1)null
            else RoundEvent(-1L,EventType.OBSERVE,round,card.primary.offsetMs,0,card.note(null))
        }

    private fun saveGlimpse(current:Set<Int>,own:Int?) {
        val previous=glimpse ?: return
        glimpse=null
        if(briefCount>=6 || previous.seats.none { it!=own && it !in pictured && it !in current })return
        if(save(RecallPick(RecallKind.SIGHTING,previous,listOf(previous),emptySet(),specialView=!normal),own))
            briefCount++
    }

    fun interrupt(at:Long) {
        opening.clear()
        if(!enabled())supported.clear() else supported.entries.removeAll { it.value.sourceAt>=at }
        glimpse=null
        val old=window ?: return
        if(enabled()) {
            flush(at,true)
            unbound.removeAll { it.first.primary.sourceAt>=at }
        } else unbound.clear()
        validFrom=maxOf(validFrom,at)
        pending.clear()
        lastCrowd=null
        window=RecallWindow(old.anchor)
    }

    fun clear() {
        opening.clear()
        supported.clear()
        glimpse=null
        pending.clear()
        unbound.clear()
        window=null
    }

    fun frame(frame:RecallFrame,self:Int?,normalView:Boolean=true) {
        if(frame.at<validFrom || !enabled())return
        if(normal!=normalView) {
            interrupt(frame.at)
            normal=normalView
        }
        val buffer=window ?: return
        val own=selfNumber ?: self
        val picks=buffer.append(frame,own)
        // A passing silhouette may exist in just one image. Only preserve a
        // candidate photo. Never backfill a sighting or imply a confirmed seat.
        val previous=glimpse
        if(previous!=null && (frame.at<=previous.at || frame.sequence<=previous.sequence))return
        if(previous!=null && frame.at-previous.at<=700)saveGlimpse(frame.seats,own)
        glimpse=frame.takeIf { (own!=null || normal) && it.seats.count { n->n!=own } in 1..2 && it.marks.isEmpty() }
        flush(frame.at,false)
        for(pick in picks) {
            if(pick.kind==RecallKind.MARK || pick.kind==RecallKind.COOLDOWN) {
                pending.removeAll {
                    it.kind==RecallKind.SKILL || pick.kind==RecallKind.MARK && it.kind==RecallKind.COOLDOWN
                }
                reserve(pick)
                pending+=pick
            } else if (pick.kind==RecallKind.CROWD) {
                if(own!=null && pick.primary.seats.count {it!=own}==2) {
                    if(pairCount<8 && save(pick.copy(specialView=!normalView),own))pairCount++
                } else pending+=pick.copy(specialView=!normalView)
            } else save(pick.copy(specialView=!normalView),selfNumber ?: self)
        }
    }

    private fun reserve(pick:RecallPick):EvidenceImage? {
        val anchor=window?.anchor ?: return null
        return budget.store(pick.primary,pick.kind,true) { persist(pick.primary,round,anchor) }
    }

    fun trigger(kind:RecallKind,at:Long):Boolean {
        storageBlocked=false
        if(!enabled())return false
        val pick=window?.recent(kind,at) ?: return false
        if(kind==RecallKind.SKILL) {
            if(pending.none { it.kind==RecallKind.MARK || it.kind==RecallKind.COOLDOWN }) {
                reserve(pick)
                pending+=pick
            }
            return true
        }
        return save(pick,selfNumber).also { storageBlocked=!it }
    }

    fun finish(at:Long,meeting:Boolean) {
        if(meeting && glimpse?.let { at-it.at in 0..700 }==true)saveGlimpse(emptySet(),selfNumber)
        glimpse=null
        flush(at,true)
        if(meeting)trigger(RecallKind.MEETING,at)
        pending.clear()
        window=null
        opening.clear()
        if(!meeting){ unbound.clear();supported.clear() }
    }

    private fun flush(at:Long,all:Boolean) {
        val buffer=window ?: return
        val ready=pending.filter { all || at-it.primary.at >= (if(it.kind==RecallKind.CROWD) 500L else 5000L) }
        pending.removeAll(ready.toSet())
        for(pick in ready) if(pick.primary.at<=at) {
            val completed=if(pick.kind==RecallKind.CROWD) buffer.completeGroup(pick,at)
                else buffer.withAfter(pick,at)
            save(completed,selfNumber)
        }
    }

    private fun save(pick:RecallPick,self:Int?):Boolean {
        val anchor=window?.anchor ?: return false
        if(!enabled())return false
        if(pick.kind==RecallKind.CROWD) {
            val last=lastCrowd
            if(last!=null && last.second==pick.primary.seats && pick.primary.at-last.first<8000 &&
                (self!=null || unbound.any { it.first.primary.round==round && it.first.seats==pick.primary.seats &&
                    it.second.containsAll(pick.confirmedSeats) }))return false
        }
        val primary=reserve(pick) ?: return false
        if(pick.kind==RecallKind.CROWD)lastCrowd=pick.primary.at to pick.primary.seats
        val retained=pick.frames.mapNotNull { frame ->
            val image=budget.store(frame,pick.kind,false) { persist(frame,round,anchor) }
            image?.let { frame to it }
        }
        // Only claim seats in images actually accepted by the writer.
        val shown=pick.primary.photoSeats
        val nearby=retained.flatMap { it.first.photoSeats }.toSet()-shown
        val card=RecallCard(pick.kind,primary,retained.map { it.second },shown,nearby,pick.target,pick.seconds,
            pick.confirmedSeats,retained.associate { it.second.sourceAt to it.first.photoSeats },pick.specialView || !normal)
        pictured.addAll(pick.primary.seats)
        if(self==null && pick.kind in setOf(RecallKind.SIGHTING,RecallKind.CROWD)) {
            unbound+=card to if(card.specialView) emptySet() else pick.confirmedSeats
            if(pick.kind==RecallKind.SIGHTING && card.seats.size==1)return true
        }
        emit(card)
        return true
    }
}
