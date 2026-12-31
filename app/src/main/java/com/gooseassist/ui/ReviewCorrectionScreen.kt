package com.gooseassist.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gooseassist.assist.*
import com.gooseassist.detect.Phase
import com.gooseassist.review.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

/** Manual review is deliberately separate from automatic observations and live skill/CD state. */
@Composable
fun ReviewCorrectionScreen(gameId: Long,onBack: ()->Unit) {
    val repo=ServiceLocator.gameRepository;val store=ServiceLocator.reviewCorrections;val context=LocalContext.current
    val rows by remember(repo,gameId) {repo.eventsOf(gameId)}.collectAsStateWithLifecycle(initialValue=emptyList())
    val timer by AssistRuntime.timer.collectAsStateWithLifecycle();val liveId by repo.currentGameId.collectAsStateWithLifecycle()
    val liveEvents by AssistRuntime.events.collectAsStateWithLifecycle();val change by store.changes.collectAsStateWithLifecycle()
    var loadError by remember(gameId) {mutableStateOf<String?>(null)}
    var archive by remember(gameId,timer.phase) {mutableStateOf<StoredRoute?>(null)}
    LaunchedEffect(gameId,timer.phase) {
        loadError=null
        archive=withContext(Dispatchers.IO) {runCatching {ServiceLocator.routeArchiveStore.load(gameId)}}
            .onFailure {loadError="路线读取失败：${it.message}。可先复核事件，返回后重试路线。"}.getOrNull()
    }
    var ledger by remember(gameId) {mutableStateOf<ReviewLedger?>(null)}
    LaunchedEffect(gameId,change) {ledger=withContext(Dispatchers.IO) {store.read(gameId)}}
    var saving by remember(gameId) {mutableStateOf(false)}
    var exporting by remember(gameId) {mutableStateOf(false)}
    var notice by remember {mutableStateOf<String?>(null)};val scope=rememberCoroutineScope()
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) {uri->
        if(uri!=null)scope.launch {
            exporting=true
            try {
            runCatching {withContext(Dispatchers.IO) {
                val current=store.read(gameId);val output=context.contentResolver.openOutputStream(uri) ?: error("无法打开导出文件")
                output.use {ReviewRegressionExport.write(it,current,context.filesDir,com.gooseassist.BuildConfig.VERSION_NAME)}
            }}.onSuccess {notice="已导出${it.getInt("activeSamples")}个有效修正、${it.getInt("evidenceFiles")}份保存证据；未训练模型"}
                .onFailure {notice="导出未完成：${it.message}。请勿把不完整文件用于回归。"}
            } finally {exporting=false}
        }
    }
    BackHandler(onBack=onBack)
    if(timer.phase==Phase.ROUND) {
        Column(Modifier.fillMaxSize().padding(20.dp)) {GooseScreenHeader("识别纠错","进入会议或赛后再复核，避免地图覆盖游戏",onBack)}
        return
    }
    val raw=remember(rows,liveEvents,liveId,gameId,timer.serviceRunning) {
        com.gooseassist.data.repo.projectGameHistory(gameId,rows,
            if(gameId==liveId && timer.serviceRunning)liveEvents else emptyList())
    }
    val routes=if(gameId==liveId)AssistRuntime.continuousRoute.allPoints().ifEmpty {archive?.points.orEmpty()} else archive?.points.orEmpty()
    val events=remember(raw,gameId,routes) {raw.mapNotNull {event->ReviewSource.event(gameId,event,
        GameMaps.forRound(routes.filter {it.round==event.roundIndex})?.id)}}
    val rounds=(events.map {it.round}+routes.map {it.round}).distinct().sorted()
    var pickedRound by remember(gameId) {mutableStateOf<Int?>(null)};val round=pickedRound?.takeIf {it in rounds} ?: rounds.lastOrNull() ?: 1
    var domain by remember(gameId) {mutableStateOf(ReviewDomain.ENCOUNTER)}
    val points=remember(routes,round) {routes.filter {it.round==round}.sortedBy {it.offsetMs}}
    val sources=remember(events,round,domain) {events.filter {it.round==round && it.domain==domain}.sortedBy {it.offsetMs}}
    var index by remember(gameId,round,domain) {mutableIntStateOf(0)}
    val count=if(domain==ReviewDomain.ROUTE)points.size else sources.size
    val chosenIndex=index.coerceIn(0,maxOf(0,count-1))
    val source=if(domain==ReviewDomain.ROUTE)points.getOrNull(chosenIndex)?.let {p->ReviewSource.route(gameId,p,p.mapId)} else sources.getOrNull(chosenIndex)
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        item {GooseScreenHeader("识别纠错","第${gameId}局 · 原识别保留，人工修正另存版本",onBack)}
        item {Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            rounds.forEach {r->FilterChip(round==r,{pickedRound=r},label={Text("第${r}轮")})}
        }}
        item {Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            ReviewDomain.entries.forEach {d->FilterChip(domain==d,{domain=d},label={Text(d.label)})}
        }}
        item {
            TextButton(onClick={export.launch("goose-review-game-$gameId.zip")},enabled=!exporting && !saving && ledger?.writable==true && ledger!!.revisions.isNotEmpty(),
                modifier=Modifier.heightIn(min=48.dp)) {Text(if(exporting)"正在导出…" else "导出纠错与证据样本")}
            Text("导出含本机保存的相关截图和完整原记录。没有证据、未核对的标签与可评估样本分开；不会自动上传或训练。",style=MaterialTheme.typography.bodySmall)
        }
        ledger?.errors?.forEach {error->item {Text(error,color=MaterialTheme.colorScheme.error)}}
        notice?.let {item {Text(it)}}
        loadError?.let {item {Text(it,color=MaterialTheme.colorScheme.error)}}
        if(ledger==null)item {Text("正在读取纠错账本…")}
        if(source==null)item {Text("本轮没有这类可复核记录。")}
        else {
            item {
                Text("记录 ${chosenIndex+1}/$count · 第${source.round}轮 ${scanTimeLabel(source.offsetMs)}",style=MaterialTheme.typography.titleMedium)
                Slider(chosenIndex.toFloat(),{index=it.toInt()},valueRange=0f..maxOf(1,count-1).toFloat(),enabled=count>1,
                    modifier=Modifier.heightIn(min=48.dp).semantics {contentDescription="选择要纠错的原始记录"})
                Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick={index=chosenIndex-1},enabled=chosenIndex>0) {Text("上一条")}
                    OutlinedButton(onClick={index=chosenIndex+1},enabled=chosenIndex<count-1) {Text("下一条")}
                }
                Text("原识别：${source.title()}")
                Text("原记录指纹 ${source.sourceDigest.take(16)}",style=MaterialTheme.typography.bodySmall)
                if(domain==ReviewDomain.ROUTE)points.getOrNull(chosenIndex+1)?.let {next->
                    Text("下一定位点：${scanTimeLabel(next.offsetMs)} · 间隔${next.offsetMs-source.offsetMs}ms${if(next.segment!=points[chosenIndex].segment)" · 原记录分段，未连接" else ""}",style=MaterialTheme.typography.bodySmall)
                }
            }
            if(ledger!=null)item(key=source.sourceKey) {
                ReviewCorrectionEditor(source,ledger!!,points,archive?.projectionScale,saving=saving,onSave={c,head->
                    if(!saving) {saving=true;scope.launch {try {runCatching {withContext(Dispatchers.IO) {store.append(c,head)}}
                        .onSuccess {notice=if(c.action==ReviewAction.RETRACT)"已另存撤销版本，原记录和历史仍保留" else "已保存人工复核；原识别及自动提醒状态保持原记录"}
                        .onFailure {notice="保存失败：${it.message}"}} finally {saving=false}}}
                })
            }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun ReviewCorrectionEditor(source: ReviewSource,ledger: ReviewLedger,points: List<RoutePoint>,scale: ProjectionScale?,saving: Boolean=false,onSave: (ReviewCorrection,String?)->Unit) {
    val head=ledger.heads[source.sourceKey];val active=head?.takeIf {it.action==ReviewAction.CORRECT}
    val context=LocalContext.current
    var finding by remember(source.sourceKey,head?.id) {mutableStateOf(active?.finding ?: if(source.domain==ReviewDomain.ROUTE)ReviewFinding.WRONG_POSITION else ReviewFinding.WRONG_NUMBER)}
    var number by remember(source.sourceKey,head?.id) {mutableStateOf(active?.expected?.number?.toString().orEmpty())}
    var position by remember(source.sourceKey,head?.id) {mutableStateOf(active?.expected?.position)}
    var result by remember(source.sourceKey,head?.id) {mutableStateOf(active?.expected?.skillResult.orEmpty())}
    var reason by remember(source.sourceKey,head?.id) {mutableStateOf("")}
    var checked by remember(source.sourceKey,head?.id) {mutableStateOf(false)}
    var opened by remember(source.sourceKey) {mutableStateOf(false)};var evidence by remember(source.sourceKey) {mutableStateOf<RoundEvent?>(null)}
    var error by remember(source.sourceKey) {mutableStateOf<String?>(null)}
    var imageReady by remember(source.sourceKey) {mutableStateOf(false)}
    LaunchedEffect(source.sourceKey) {imageReady=withContext(Dispatchers.IO) {
        source.image?.let {ServiceLocator.evidenceStore.load(it)}?.let {it.recycle();true} ?: false
    }}
    val originalPoint=remember(source.sourceKey,points,scale) {
        val j=JSONObject(source.originalJson)
        if(source.domain==ReviewDomain.ROUTE)j.getDouble("x").toFloat() to j.getDouble("y").toFloat()
        else {
            val e=RoundEvent(1,EventType.OBSERVE,source.round,source.offsetMs,j.optLong("wallClock"),j.optString("note"))
            RouteMarkers.project(listOf(e),points,scale).markers.firstOrNull()?.let {it.x to it.y}
                ?: CombatMarkers.project(listOf(e),points,scale).firstOrNull()?.let {it.x to it.y}
        }
    }
    Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
        TextButton(onClick={
            val original=JSONObject(source.originalJson)
            evidence=RoundEvent(1,EventType.OBSERVE,source.round,source.offsetMs,original.optLong("wallClock"),
                SpatialEvidence.attach(original.optString("note",source.title()),SpatialEvidence(null,null,image=source.image)))
            opened=true
        },enabled=imageReady) {Text(if(imageReady)"查看这条原始证据" else "本条没有可读取的保存截图")}
        active?.let {Text("当前人工修正：${it.finding.label} · ${it.basis.label}",style=MaterialTheme.typography.titleSmall)}
        Text("修正哪一项",style=MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            ReviewFinding.entries.filter {when(it) {
                ReviewFinding.WRONG_NUMBER->source.domain!=ReviewDomain.ROUTE
                ReviewFinding.PATH_GAP->source.domain==ReviewDomain.ROUTE
                ReviewFinding.SKILL_RESULT->source.domain==ReviewDomain.SKILL
                else->true
            }}.forEach {f->FilterChip(finding==f,{finding=f},label={Text(f.label)})}
        }
        if(finding==ReviewFinding.WRONG_NUMBER)OutlinedTextField(number,{number=it.take(2)},label={Text("修正为几号（1—15）")},singleLine=true,modifier=Modifier.fillMaxWidth())
        if(finding==ReviewFinding.WRONG_POSITION) {
            if(GameMaps.find(source.mapId)!=null) {
                Text("点击地图标注人工修正点。圆点为原投影，叉形为人工标注；附近3秒原路线分段保留。",style=MaterialTheme.typography.bodySmall)
                ReviewPositionPicker(source.mapId!!,originalPoint,position?.let {it.x to it.y},points.filter {it.round==source.round && it.mapId==source.mapId && abs(it.offsetMs-source.offsetMs)<=3000}) {(x,y)->position=ReviewPosition(x,y,source.mapId)}
                position?.let {Text("人工坐标：${"%.4f".format(it.x)}, ${"%.4f".format(it.y)} · ${it.mapId}")}
            }else Text("地图参考待核对，不能用本机飞船地图替代。请用「其他问题」记录，待地图校准后标注。",style=MaterialTheme.typography.bodySmall)
        }
        if(finding==ReviewFinding.SKILL_RESULT)OutlinedTextField(result,{result=it.take(1000)},label={Text("实际看到的技能结果")},modifier=Modifier.fillMaxWidth())
        if(finding==ReviewFinding.PATH_GAP)Text("请写明正常步行还是地道移动，以及断点前后区域。这里只标记失败位置，不能凭空补出中间路线。",style=MaterialTheme.typography.bodySmall)
        OutlinedTextField(reason,{reason=it.take(1000)},label={Text("修正理由 / 原图中可核对的细节")},modifier=Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable(enabled=imageReady && opened) {checked=!checked},verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
            Checkbox(checked,onCheckedChange={checked=it},enabled=imageReady && opened)
            Text("我已对照本条保存的证据核对",Modifier.weight(1f))
        }
        Text(if(checked)"依据：玩家核对截图，仍保留人工来源。" else "依据：本人回忆，待证据核对。不会当作已核验的训练标签。",style=MaterialTheme.typography.bodySmall)
        error?.let {Text(it,color=MaterialTheme.colorScheme.error)}
        Button(onClick={runCatching {
            val expected=when(finding) {
                ReviewFinding.WRONG_NUMBER->ReviewExpected(number=number.toIntOrNull() ?: error("请输入1—15的号码"))
                ReviewFinding.WRONG_POSITION->ReviewExpected(position=position ?: error("请先在已确认地图上标注修正点"))
                ReviewFinding.SKILL_RESULT->ReviewExpected(skillResult=result)
                else->ReviewExpected()
            }
            ReviewCorrection(UUID.randomUUID().toString(),source,head?.id,ReviewAction.CORRECT,finding,expected,reason,
                if(checked)ReviewBasis.EVIDENCE_CHECKED else ReviewBasis.MEMORY,System.currentTimeMillis())
        }.onSuccess {onSave(it,head?.id);error=null}.onFailure {error=it.message ?: "请检查修正内容"}},enabled=ledger.writable && !saving && reason.isNotBlank(),modifier=Modifier.heightIn(min=48.dp)) {Text(if(saving)"正在保存…" else "保存人工修正")}
        if(active!=null)OutlinedButton(onClick={onSave(ReviewCorrection(UUID.randomUUID().toString(),source,head.id,ReviewAction.RETRACT,active.finding,ReviewExpected(),
            "撤销当前人工修正，保留原识别和全部修订历史",ReviewBasis.MEMORY,System.currentTimeMillis()),head.id)},enabled=ledger.writable && !saving,modifier=Modifier.heightIn(min=48.dp)) {Text("撤销当前修正（保留历史）")}
        val history=ledger.revisions.filter {it.source.sourceKey==source.sourceKey}.asReversed()
        if(history.isNotEmpty()) {
            Text("修订历史 · ${history.size}个版本",style=MaterialTheme.typography.titleSmall)
            history.take(20).forEach {c->Text("${if(c.action==ReviewAction.RETRACT)"撤销" else c.finding.label} · ${c.expected.number?.let {"${it}号 · "}.orEmpty()}${c.expected.skillResult.orEmpty()}${c.expected.position?.let {"坐标 ${it.x},${it.y} · "}.orEmpty()}${c.reason}\n${c.basis.label} · ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(c.authoredAt))} · ${c.id.take(8)}",style=MaterialTheme.typography.bodySmall)}
            if(history.size>20)Text("页面显示最近20个版本，完整历史随样本导出。",style=MaterialTheme.typography.bodySmall)
        }
    }
    evidence?.let {EvidenceDialog(it) {evidence=null}}
}

@Composable
internal fun ReviewPositionPicker(mapId: String,original: Pair<Float,Float>?,expected: Pair<Float,Float>?,nearby: List<RoutePoint>,onPoint: (Pair<Float,Float>)->Unit) {
    val context=LocalContext.current
    var loaded by remember(mapId) {mutableStateOf<Pair<String,android.graphics.Bitmap?>?>(null)}
    LaunchedEffect(mapId) {
        loaded=withContext(Dispatchers.IO) {mapId to runCatching {GameMapBitmaps.load(context,mapId)}.getOrNull()}
    }
    val bitmap=loaded?.takeIf {it.first==mapId}?.second
    if(bitmap==null) {Text(if(loaded==null || loaded?.first!=mapId)"正在加载地图…" else "地图暂时无法读取，返回后重试。",style=MaterialTheme.typography.bodySmall);return}
    val raw=MaterialTheme.colorScheme.primary;val edited=MaterialTheme.colorScheme.tertiary
    Canvas(Modifier.widthIn(max=680.dp).fillMaxWidth().aspectRatio(bitmap.width.toFloat()/bitmap.height)
        .semantics {contentDescription="人工修正位置地图：点击设置叉形修正点，原位置为圆点"}
        .pointerInput(onPoint) {detectTapGestures {onPoint((it.x/size.width).coerceIn(0f,1f) to (it.y/size.height).coerceIn(0f,1f))}}) {
        drawImage(bitmap.asImageBitmap(),dstSize=IntSize(size.width.roundToInt(),size.height.roundToInt()))
        fun at(p: Pair<Float,Float>)=Offset(p.first*size.width,p.second*size.height)
        nearby.zipWithNext().filter {(a,b)->a.segment==b.segment && a.round==b.round && a.mapId==mapId && b.mapId==mapId}.forEach {(a,b)->drawLine(raw.copy(alpha=.5f),at(a.x to a.y),at(b.x to b.y),2.dp.toPx())}
        original?.let {drawCircle(raw,8.dp.toPx(),at(it),style=Stroke(3.dp.toPx()))}
        expected?.let {val c=at(it);val d=9.dp.toPx();drawLine(edited,c-Offset(d,d),c+Offset(d,d),4.dp.toPx());drawLine(edited,c+Offset(-d,d),c+Offset(d,-d),4.dp.toPx())}
    }
}
