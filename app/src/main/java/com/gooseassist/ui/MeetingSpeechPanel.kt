package com.gooseassist.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gooseassist.assist.AssistRuntime
import com.gooseassist.assist.ReviewEngineService
import com.gooseassist.harness.events.GameEvent
import com.gooseassist.harness.events.GameEventKind
import com.gooseassist.util.TimeFmt

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun MeetingSpeechControls() {
    if (!com.gooseassist.BuildConfig.HAS_SPEECH || !com.gooseassist.BuildConfig.HAS_VISION) return
    val context=LocalContext.current
    val enabled by AssistRuntime.transcriptEnabled.collectAsStateWithLifecycle()
    val status by AssistRuntime.transcriptStatus.collectAsStateWithLifecycle()
    var mic by androidx.compose.runtime.saveable.rememberSaveable {mutableStateOf(false)}
    fun request(on:Boolean) {
        val action=if(on)ReviewEngineService.ACTION_TRANSCRIPT_ENABLE else ReviewEngineService.ACTION_TRANSCRIPT_DISABLE
        runCatching {context.startService(Intent(context,ReviewEngineService::class.java).setAction(action).putExtra("microphone",mic))}
            .onFailure {AssistRuntime.transcriptStatus.value="无法启动转写，请检查权限"}
    }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if(it)request(true) else AssistRuntime.transcriptStatus.value="未授权录音，仍可记录轮麦顺序"
    }
    fun start(fromMic:Boolean) {
        mic=fromMic
        if(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)request(true)
        else permission.launch(Manifest.permission.RECORD_AUDIO)
    }
    Column(Modifier.fillMaxWidth().padding(vertical=8.dp)) {
        Text("本局发言记录",style=MaterialTheme.typography.titleMedium)
        Text(status,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.primary)
        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            if(enabled)OutlinedButton(onClick={request(false)}) {Text("关闭转写")}
            else {
                if(Build.VERSION.SDK_INT>=29)FilledTonalButton(onClick={start(false)}) {Text("游戏内音")}
                OutlinedButton(onClick={start(true)}) {Text("麦克风收外放")}
            }
        }
        Text("不开转写只记轮麦。开启后仅在本局会议中转写并保存文字，结束后自动关闭。游戏可能限制内录，麦克风会收到环境音，请先征得参与者同意。",style=MaterialTheme.typography.bodySmall)
    }
}

@Composable internal fun MeetingSpeechPanel(events:List<GameEvent>,names:Map<Int,String>) {
    val start=events.firstOrNull {it.kind==GameEventKind.MEETING_START}?.wallClock
    val speech=events.filter {it.kind==GameEventKind.TRANSCRIPT}.sortedBy {it.wallClock}
    if(speech.isEmpty())return
    Column(Modifier.fillMaxWidth().padding(vertical=10.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Text("发言内容 · ${speech.size} 段",style=MaterialTheme.typography.titleMedium)
        Text("按轮麦提示归属，混音或抢麦时可能有误。时间从会议开始计算。",style=MaterialTheme.typography.bodySmall)
        for(event in speech) {
            val n=event.data["statementSpeaker"]?.toIntOrNull()
            val title=event.note.substringBefore('：').substringAfter('·',"").takeIf {it.isNotBlank()}
            val who=if(n==null)"发言人待核对" else listOfNotNull("${n}号",names[n] ?: title?.let {"$it（画面识别）"}).joinToString("  ")
            val time=if(start!=null && event.wallClock>=start)TimeFmt.mmss(event.wallClock-start) else "时间待核对"
            Surface(shape=MaterialTheme.shapes.medium,color=if(n==null)MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(5.dp)) {
                    Text("$time   $who",style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)
                    Text(if(n!=null || event.note.startsWith("待核对："))event.note.substringAfter("：",event.note.substringAfter(':')) else event.note,
                        style=MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}
