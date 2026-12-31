package com.gooseassist.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gooseassist.BuildConfig
import com.gooseassist.review.*
import java.io.File
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first

@Composable internal fun ReviewImportHome(tab:(Int)->Unit,me:()->Unit,game:(Long)->Unit) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val status by ImportJob.state.collectAsState()
    var choose by remember {mutableStateOf(false)}
    val record by RecordControl.state.collectAsState()
    var explain by remember {mutableStateOf(false)}
    var stop by remember {mutableStateOf(false)}
    val capture=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { response->
        val consent=response.data
        if(response.resultCode==android.app.Activity.RESULT_OK && consent!=null)
            RecordControl.start(context,consent)
        else android.widget.Toast.makeText(context,"已取消，未启动记录",android.widget.Toast.LENGTH_SHORT).show()
    }
    fun requestScreen() {
        try {
            val manager=context.getSystemService(android.media.projection.MediaProjectionManager::class.java)
            capture.launch(manager.createScreenCaptureIntent())
        } catch(_:Exception){RecordControl.state.value=RecordStatus(message="当前系统无法启动屏幕共享。")}
    }
    val notifications=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){requestScreen()}

    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { selection->
        if(selection.isNotEmpty()) {
            runCatching {
                val files=selection.distinct()
                require(files.size<=20)
                files.forEach {
                    require(it.scheme=="content")
                    context.contentResolver.takePersistableUriPermission(it,Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                ImportJob.start(context,files)
            }.onFailure {ImportJob.state.value=ImportStatus(error="请从本机文件选择至多 20 张截图或一段录像，允许保留只读访问。")}
        }
    }
    LaunchedEffect(status.completed) {
        status.completed?.let { ImportJob.state.value=ImportStatus(); game(it) }
    }
    val line=when(record.stage) {
        RecordStage.STARTING->"正在启动，请稍候。"
        RecordStage.ACTIVE->"可切换到游戏。结算后自动保存，提前退出可手动结束。"
        RecordStage.SAVING->"正在整理本局，请稍候。"
        else->""
    }
    NotebookHome(record.busy,"复盘手记",line,{
        when(record.stage) {
            RecordStage.IDLE->if(status.progress.isEmpty())explain=true
            RecordStage.ACTIVE->stop=true
            else->Unit
        }
    },tab,me,game,{if(!record.busy && status.progress.isEmpty())choose=true},record.stage)
    if(explain)AlertDialog(onDismissRequest={explain=false},title={Text("启动本局记录")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Text("授权后切换到横屏游戏。系统支持时，请只共享游戏窗口。共享整个屏幕时，其他应用和通知也可能被读取或出现在截图里。")
            Text("本机识别并保存关键截图，不显示局内提示。默认不录音。仅在已取得许可的场景使用，赛后回看。每次记录一局，最多 90 分钟。")
            Text("结算名单稳定后自动结束。提前退出时，点首页或通知栏的「结束记录」。")
        }
    },confirmButton={Button(onClick={
        explain=false
        if(android.os.Build.VERSION.SDK_INT>=33 &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
            notifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        else requestScreen()
    }){Text("继续授权")}},dismissButton={TextButton(onClick={explain=false}){Text("取消")}})
    LaunchedEffect(record.stage){if(!record.busy)stop=false}
    if(stop && record.stage==RecordStage.ACTIVE)AlertDialog(onDismissRequest={stop=false},
        title={Text("结束本局记录？")},text={Text("停止共享并保存已经识别到的内容。没有结算页也可以保存。")},
        confirmButton={Button(onClick={stop=false;RecordControl.stop(context)}){Text("结束并保存")}},
        dismissButton={TextButton(onClick={stop=false}){Text("继续记录")}})
    if(!record.busy && (record.message!=null || record.result!=null)) {
        val id=record.result
        fun dismiss(){RecordControl.state.compareAndSet(record,RecordStatus())}
        AlertDialog(onDismissRequest={dismiss()},title={Text(if(id!=null)"本局已保存" else "未生成复盘")},
            text={Text(record.message ?: "已停止共享。可以查看时间线、核对截图和标注身份。")},
            confirmButton={Button(onClick={dismiss();if(id!=null)game(id)}){Text(if(id!=null)"查看复盘" else "知道了")}},
            dismissButton={if(id!=null)TextButton(onClick={dismiss()}){Text("稍后查看")}})
    }
    if(choose) {
        val samples=remember {
            if(BuildConfig.DEBUG)File(context.filesDir,"review-check").listFiles()?.filter {it.extension in listOf("jpg","png","mp4")}?.sortedBy {it.name}.orEmpty() else emptyList()
        }
        AlertDialog(onDismissRequest={choose=false},title={Text("导入一局")},text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(9.dp)) {
                Text("选择已有的横屏原片，或按时间顺序选同一局的截图。仅在本机分析，不采集屏幕和声音。",fontSize=15.sp)
                Text("保留原文件才能回看。录像按时间抽帧，短暂事件可能遗漏。只导入有权使用的素材。",fontSize=13.sp,color=Sunny.Muted)
                Button(onClick={choose=false;picker.launch(arrayOf("video/*"))},modifier=Modifier.fillMaxWidth()) {Text("选择录像")}
                OutlinedButton(onClick={choose=false;picker.launch(arrayOf("image/*"))},modifier=Modifier.fillMaxWidth()) {Text("选择截图 · 最多 20 张")}
                if(samples.isNotEmpty())TextButton(onClick={
                    choose=false
                    scope.launch {
                        val db=com.gooseassist.data.db.AppDatabase.get(context)
                        val repo=com.gooseassist.assist.ServiceLocator.gameRepository
                        val folder=File(context.filesDir,"review-check").canonicalFile
                        var total=0
                        for(g in repo.games().first().filterNot {it.sample}) {
                            val raw=db.gameDao().source(g.id) ?: continue
                            val source=ReplayTimeline.read(raw).sources
                            if(source.isNotEmpty() && source.all { value->
                                val uri=Uri.parse(value)
                                uri.scheme=="file" && File(uri.path.orEmpty()).canonicalFile.parentFile==folder
                            }) {
                                repo.setKind(g.id,com.gooseassist.data.repo.GameKind.UNCONFIRMED)
                                total++
                            }
                        }
                        android.widget.Toast.makeText(context,"已将 $total 局验证样本移出统计，原数据保留",android.widget.Toast.LENGTH_SHORT).show()
                    }
                }) {Text("验证样本不计入战绩")}
                samples.firstOrNull {it.name=="01-photo.jpg"}?.let {file->
                    TextButton(onClick={choose=false;ImportJob.start(context,listOf(Uri.fromFile(file)),true)}){Text("本机验证 · 记录流程")}
                }
                for(f in samples)TextButton(onClick={choose=false;ImportJob.start(context,listOf(Uri.fromFile(f)))}) {
                    Text("本机验证 · "+f.nameWithoutExtension)
                }
            }
        },confirmButton={TextButton(onClick={choose=false}) {Text("返回")}})
    }
    if(status.progress.isNotEmpty())AlertDialog(onDismissRequest={},title={Text("本地分析")},text={
        Column(verticalArrangement=Arrangement.spacedBy(14.dp)) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(status.progress)
            Text("请保持应用在前台，完成后自动打开本局。",color=Sunny.Muted,fontSize=13.sp)
        }
    },confirmButton={if(!status.progress.startsWith("正在整理"))TextButton(onClick={ImportJob.cancel()}){Text("取消分析")}})
    status.error?.let {message->
        AlertDialog(onDismissRequest={ImportJob.state.value=ImportStatus()},title={Text("导入未完成")},text={Text(message)},
            confirmButton={TextButton(onClick={ImportJob.state.value=ImportStatus()}) {Text("知道了")}})
    }
}
