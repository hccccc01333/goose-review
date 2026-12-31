package com.gooseassist.assist

/** Coordinates in the usable window, after system bars and cutouts. */
internal data class MeetingLayout(val left:Int, val bottom:Int, val width:Int, val compact:Boolean) {
    companion object {
        fun fit(w:Int,h:Int,font:Float):MeetingLayout {
            val compact=h<570 || w<860 || font>1.25f
            val margin=minOf(12,w/8)
            val width=if(w<h) minOf(500,w-2*margin)
                else minOf(if(compact)410 else 552,(w*0.49f).toInt().coerceAtLeast(310),w-2*margin)
            val x=if(w<h)(w-width)/2 else minOf((w*.074f).toInt(),(w*.56f).toInt()-width)
            return MeetingLayout(x.coerceIn(margin,w-width-margin), (h*.085f).toInt(),width,compact)
        }
    }
}

internal data class AlbumEntry(val event:RoundEvent,val ref:EvidenceImage,val caption:String)
internal data class MeetingOverlayModel(
    val skills:List<MemoryRow>,val scenes:List<MeetingScene>,val album:List<AlbumEntry>
) {
    companion object {
        // Called on a worker. The viewer retains the source event and its original frame set.
        fun from(memory:SeatMemory,round:Int,self:Int?,events:List<RoundEvent>):MeetingOverlayModel {
            val glance=memory.glance
            val skills=glance?.actions ?: memory.skills.filter { it.round==round }
            val scenes=glance?.scenes.orEmpty()
            val photos=linkedMapOf<String,AlbumEntry>()
            fun add(e:RoundEvent?,caption:String) {
                if(e==null || e.roundIndex!=round)return
                val ref=EvidenceCaption.image(e) ?: return
                if(!EvidenceImage.safePath(ref.path) || ref.offsetMs>(memory.bell ?: Long.MAX_VALUE))return
                photos.putIfAbsent(ref.path,AlbumEntry(e,ref,caption))
            }
            for(scene in scenes)add(scene.photo,scene.label)
            for(row in skills+memory.groups)add(row.open,row.label)
            val own=SelfLifePolicy.ownObservations(events,SelfLifeResolver.resolveRoundEvents(events,self))
            for(event in own.filter {it.roundIndex==round && it.note.startsWith("【回忆】")}.recallForSeat(self)) {
                val card=RecallCard.read(event.note)?.forViewer(self) ?: continue
                add(event,card.title(self)+" · "+card.detail(self))
            }
            for(row in memory.players.values.flatten())if(row.round==round && row.open!=null) {
                val ref=EvidenceCaption.image(row.open) ?: continue
                add(row.open,if(ref.offsetMs==row.at)row.label else "邻近画面 · 请核对原图")
            }
            return MeetingOverlayModel(skills,scenes,photos.values.sortedByDescending {it.ref.offsetMs})
        }
    }
}

internal fun MeetingScene.locationLabel():String = listOfNotNull(
    if(special)"特殊视野" else area ?: "位置待核",
    if(candidate)"候选" else if(recovered)"补记" else null
).joinToString(" · ")

/** A peer in an exact frame can be tapped even without an independent track.
 * Keep those rows local to the overlay. They must never upgrade OCR candidates. */
internal fun SeatMemory.withSceneLinks(round:Int):SeatMemory {
    val scenes=glance?.scenes ?: return this
    val linked=players.toMutableMap()
    for(scene in scenes)for(n in scene.seats) {
        val existing=linked[n].orEmpty()
        val picture=scene.photo?.let(EvidenceCaption::image)
        if(existing.any { row ->
            row.round==round && row.at==scene.at &&
                (picture==null || row.open?.let(EvidenceCaption::image)?.path==picture.path)
        })continue
        val label=if(scene.candidate)"截图候选" else "同框记录"
        val item=MemoryRow(round,scene.at,"$label · "+scene.label,scene.photo)
        linked[n]=existing+item
    }
    return copy(players=linked.toSortedMap().mapValues { (_,rows)->
        rows.sortedWith(compareByDescending<MemoryRow>{it.round}.thenByDescending {it.at})
    })
}
