package com.gooseassist.meeting

/** A screen prompt establishes the floor, never the voice identity of someone interrupting. */
internal data class SpeakerTurn(val game:Long,val round:Int,val seat:Int,val readAt:Long) {
    val expiresAt get()=readAt+3200
    fun active(id:Long?,index:Int,now:Long)=game==id && round==index && now in readAt until expiresAt
}

internal class SpeakerTurns {
    private var lastAt=Long.MIN_VALUE
    private var pending:SpeakerTurn?=null
    private var expected:SpeakerTurn?=null
    var turn:SpeakerTurn?=null
        private set

    fun reset() {lastAt=Long.MIN_VALUE;pending=null;expected=null;turn=null}

    /** Weak OCR needs another distinct frame. A changed or absent prompt clears the old card at once. */
    fun observe(game:Long,round:Int,at:Long,obs:FrameObservation,self:Int?):SpeakerTurn? {
        if(at<=lastAt)return null
        lastAt=at
        val current=obs.currentSpeaker
        val seat=if(obs.selfSpeaking)self else current?.seat
        val previous=pending
        val prepared=expected
        expected=null
        turn=null
        pending=null
        if(obs.occluded || "conflicting_speakers" in obs.notes || obs.phase!=MeetingPhase.ROLL_CALL || seat==null || seat !in 1..15 ||
            current!=null && current.seat!=seat || obs.nextSpeaker?.seat==seat)return null
        val sample=SpeakerTurn(game,round,seat,at)
        pending=sample
        val confidence=if(obs.selfSpeaking)obs.selfSpeakingEvidence?.confidence ?: 0f else current?.confidence ?: 0f
        // A previous "please prepare" only corroborates a NEW current-seat prompt.
        // It can never start or prolong a turn by itself.
        val confirmed=previous!=null && previous.seat==seat && previous.active(game,round,at)
        val matched=current!=null && !obs.selfSpeaking && confidence>=.80f &&
            prepared!=null && prepared.seat==seat && prepared.active(game,round,at)
        val clearCurrent=confidence>=.80f && !obs.selfSpeaking && current?.evidence?.text?.contains("发言中")==true
        if(confidence>=.86f || confirmed || matched || clearCurrent)turn=sample
        obs.nextSpeaker?.takeIf {it.seat in 1..15 && it.confidence>=.80f && confidence>=.80f}?.let {
            expected=SpeakerTurn(game,round,it.seat,at)
        }
        return turn
    }
}
