package com.gooseassist.review

import android.content.Intent
import android.content.Context
import androidx.core.content.ContextCompat
import com.gooseassist.assist.ReviewEngineService
import kotlinx.coroutines.flow.MutableStateFlow

internal enum class RecordStage { IDLE, STARTING, ACTIVE, SAVING }
internal data class RecordStatus(val stage:RecordStage=RecordStage.IDLE,val result:Long?=null,val message:String?=null) {
    val busy get()=stage!=RecordStage.IDLE
}
internal object RecordControl {
    val state=MutableStateFlow(RecordStatus())
    fun start(context:Context,consent:Intent) {
        if(state.value.busy || ImportJob.state.value.progress.isNotEmpty())return
        state.value=RecordStatus(RecordStage.STARTING)
        try {
            ContextCompat.startForegroundService(context,ReviewEngineService.startIntent(context,android.app.Activity.RESULT_OK,consent))
        } catch(_:Exception){state.value=RecordStatus(message="无法启动，请返回首页重新授权。")}
    }
    fun stop(context:Context) {
        if(state.value.stage==RecordStage.ACTIVE)
            context.startService(ReviewEngineService.stopIntent(context))
    }

}
