package com.gooseassist.ui

import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gooseassist.assist.AssistRuntime
import com.gooseassist.assist.ServiceLocator
import com.gooseassist.detect.DetectKind
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun TemplateEditorScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val captureActive by AssistRuntime.captureActive.collectAsStateWithLifecycle()
    val liveFrame by AssistRuntime.lastFrameBitmap.collectAsStateWithLifecycle()
    val frozenFrame by AssistRuntime.frozenFrame.collectAsStateWithLifecycle()
    val displayFrame = frozenFrame?.bitmap ?: liveFrame
    val testMode by AssistRuntime.testMode.collectAsStateWithLifecycle()
    val testScores by AssistRuntime.testScores.collectAsStateWithLifecycle()
    val store = ServiceLocator.templateStore
    val storeVersion by store.version.collectAsStateWithLifecycle()
    val templates = remember(storeVersion) { store.all() }

    var selectedKind by remember { mutableStateOf(DetectKind.MEETING) }
    var threshold by remember { mutableStateOf(0.8f) }
    var selStart by remember { mutableStateOf<Offset?>(null) }
    var selEnd by remember { mutableStateOf<Offset?>(null) }
    var viewSize by remember { mutableStateOf(IntSize.Zero) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GooseScreenHeader("模板管理", "截屏识别与校准", onBack)
            }
        }

        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("如何制作模板", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "1. 在主页「开始辅助」并切到游戏，停在要识别的画面（如会议界面）；" +
                            "2. 按悬浮窗上的「截图」按钮冻结当前画面；3. 回到这里在画面上拖动框选一个稳定、" +
                            "有辨识度的区域（避免含动画/血条），标注类型后保存。建议每类做 1~2 个模板，短边不少于 30px。",
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )
                }
            }
        }

        val currentFrame = displayFrame
        if (currentFrame == null) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Text(
                        "尚未获得截屏帧：请先在主页「开始辅助」并完成截屏授权，然后按悬浮窗「截图」冻结游戏画面。",
                        modifier = Modifier.padding(14.dp),
                        fontSize = 13.sp,
                    )
                }
            }
        } else {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("当前画面（${currentFrame.width}×${currentFrame.height}）", fontSize = 14.sp, modifier = Modifier.weight(1f))
                    if (frozenFrame != null) {
                        Text(
                            "已冻结",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(onClick = { AssistRuntime.frozenFrame.value = null }) {
                            Text("解除", fontSize = 12.sp)
                        }
                    }
                }
            }
            item {
                val bmp = currentFrame
                Box(
                    modifier = Modifier
                        // 预览不占满宽度：保证下方控件在本屏可达，且列表仍可从预览外滚动
                        .fillMaxWidth(0.42f)
                        .aspectRatio(bmp.width.toFloat() / bmp.height)
                        .onSizeChanged { viewSize = it }
                        .pointerInput(bmp) {
                            detectDragGestures(
                                onDragStart = { selStart = it; selEnd = it },
                                onDrag = { change, _ -> selEnd = change.position },
                                onDragEnd = { },
                            )
                        },
                ) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val s = selStart
                        val e = selEnd
                        if (s != null && e != null) {
                            drawRect(
                                color = Color(0xFFFFD54F),
                                topLeft = Offset(min(s.x, e.x), min(s.y, e.y)),
                                size = Size(abs(e.x - s.x), abs(e.y - s.y)),
                                style = Stroke(width = 2.dp.toPx()),
                            )
                        }
                    }
                }
            }
            item {
                val bmp = currentFrame
                val scale = if (viewSize.width > 0) bmp.width.toFloat() / viewSize.width else 1f
                val rectValid = selStart != null && selEnd != null &&
                    abs(selEnd!!.x - selStart!!.x) > 8 && abs(selEnd!!.y - selStart!!.y) > 8

                Text("模板类型", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        DetectKind.GAME_START to "开局画面",
                        DetectKind.MEETING to "会议界面",
                        DetectKind.GAME_END to "结算画面",
                    ).forEach { (kind, label) ->
                        if (kind == selectedKind) {
                            Button(onClick = { selectedKind = kind }) { Text(label) }
                        } else {
                            OutlinedButton(onClick = { selectedKind = kind }) { Text(label) }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("匹配阈值：%.2f（越高越严格）".format(threshold), fontSize = 13.sp)
                Slider(
                    value = threshold,
                    onValueChange = { threshold = it },
                    valueRange = 0.5f..0.95f,
                )
                Button(
                    onClick = {
                        val s = selStart
                        val e = selEnd
                        if (s == null || e == null || !rectValid) return@Button
                        val x = (min(s.x, e.x) * scale).roundToInt().coerceIn(0, bmp.width - 8)
                        val y = (min(s.y, e.y) * scale).roundToInt().coerceIn(0, bmp.height - 8)
                        val w = (abs(e.x - s.x) * scale).roundToInt().coerceIn(8, bmp.width - x)
                        val h = (abs(e.y - s.y) * scale).roundToInt().coerceIn(8, bmp.height - y)
                        store.save(selectedKind, bmp, x, y, w, h, threshold.toDouble())
                        selStart = null
                        selEnd = null
                        Toast.makeText(context, "模板已保存（${kindLabel(selectedKind)} ${w}×${h}）", Toast.LENGTH_SHORT).show()
                    },
                    enabled = rectValid,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("保存${kindLabel(selectedKind)}模板")
                }
            }
        }

        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("识别测试", fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Switch(checked = testMode, onCheckedChange = { AssistRuntime.testMode.value = it })
            }
            Text(
                "开启后对当前画面实时匹配，观察得分是否稳定高于阈值（画面没变时得分高、切到别的界面得分低即正确）。",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (templates.isEmpty()) {
            item { Text("还没有模板", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
            items(templates) { meta ->
                val score = testScores[meta.id]
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${kindLabel(meta.kind)} · ${meta.width}×${meta.height}", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text(
                                "阈值 %.2f".format(meta.threshold),
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        score?.let {
                            Text(
                                "得分 %.3f".format(it),
                                fontSize = 14.sp,
                                color = if (it >= meta.threshold) Color(0xFF2E7D32) else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.align(Alignment.CenterVertically),
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        OutlinedButton(onClick = { store.delete(meta.id) }) { Text("删除") }
                    }
                }
            }
        }
    }
}

private fun kindLabel(kind: DetectKind): String = when (kind) {
    DetectKind.GAME_START -> "开局"
    DetectKind.MEETING -> "会议"
    DetectKind.GAME_END -> "结算"
}
