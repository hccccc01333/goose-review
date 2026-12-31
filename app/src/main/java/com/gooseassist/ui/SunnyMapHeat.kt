package com.gooseassist.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gooseassist.assist.GameMaps
import com.gooseassist.assist.RoutePoint
import com.gooseassist.assist.ServiceLocator
import kotlinx.coroutines.*
import kotlin.math.abs
import kotlin.math.sqrt

internal class SunnyHeat {
    // Use equal time slices rather than raw frame counts to reduce capture-rate bias.
    val layers = List(3) { mutableMapOf<Pair<Int,Int>, Int>() }
    var matched = 0
    fun add(points: List<RoutePoint>, mapId: String, facts: SunnyGameFacts?) {
        val route = points.filter { it.mapId == mapId && it.x in 0f..1f && it.y in 0f..1f &&
            it.wallClock > 0 && it.wallClock <= (facts?.death?.time ?: Long.MAX_VALUE) }
        if (route.isEmpty()) return
        matched++
        fun mark(p: RoutePoint, layer: Int) {
            val key = (p.x*64).toInt().coerceAtMost(63) to (p.y*48).toInt().coerceAtMost(47)
            val cells = layers[layer]
            cells[key] = (cells[key] ?: 0) + 1
        }
        route.distinctBy { it.wallClock / 500 }.forEach { mark(it, 0) }
        fun locate(moment: SunnyMoment, layer: Int) {
            val near = route.asSequence().filter { it.round == moment.round }
                .minByOrNull { abs(it.wallClock - moment.time) } ?: return
            if (abs(near.wallClock - moment.time) <= 1000) mark(near, layer)
        }
        facts?.encounters?.forEach { locate(it, 1) }
        facts?.death?.let { locate(it, 2) }
    }
}

@Composable
internal fun MapHeat(name: String, games: List<SunnyRow>, facts: Map<Long, SunnyGameFacts>) {
    val map = GameMaps.all.singleOrNull { it.name == name } ?: return ChartNote("地图未确认，暂不绘制热力图")
    if (games.any { it.row.game.id !in facts }) return ChartNote("正在读取本期记录…")
    val assets = LocalContext.current.assets
    var layer by remember(map.id) { mutableIntStateOf(0) }
    val data by produceState<Pair<androidx.compose.ui.graphics.ImageBitmap?, SunnyHeat>?>(null, map.id, games, facts) {
        value = null
        value = withContext(Dispatchers.IO) {
            val heat = SunnyHeat()
            for (sr in games) {
                ensureActive()
                val id = sr.row.game.id
                val route = runCatching { ServiceLocator.routeArchiveStore.load(id) }.getOrNull() ?: continue
                if (route.mapId == map.id) heat.add(route.points, map.id, facts[id])
            }
            val image = runCatching {
                assets.open(map.referenceAsset).use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
            }.getOrNull()
            image to heat
        }
    }
    Row(Modifier.padding(vertical = 9.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        listOf("活动", "相遇", "出局").forEachIndexed { i, label ->
            Text(label, fontSize = 12.sp, color = if (layer == i) Color.White else Sunny.Ink,
                modifier = Modifier.clip(RoundedCornerShape(18.dp)).background(if (layer == i) Sunny.Ink else Sunny.Bg)
                    .clickable { layer = i }.padding(horizontal = 14.dp, vertical = 7.dp))
        }
    }
    val (image, heat) = data ?: return ChartNote("正在按地图汇总路线…")
    if (image == null || heat.matched == 0) return ChartNote("暂无可定位的路线")
    val cells = heat.layers[layer]
    val peak = cells.values.maxOrNull() ?: 1
    Box(Modifier.fillMaxWidth().aspectRatio(image.width.toFloat()/image.height).clip(RoundedCornerShape(14.dp)).background(Sunny.Ink)) {
        Image(image, name, Modifier.fillMaxSize(), alpha = .78f)
        Canvas(Modifier.fillMaxSize()) {
            cells.forEach { (cell, count) ->
                val radius = size.minDimension * .05f
                val center = Offset((cell.first+.5f)/64*size.width, (cell.second+.5f)/48*size.height)
                val strength = sqrt(count.toFloat()/peak)
                val tint = if (strength > .7f) Sunny.Coral else Sunny.Lemon
                drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = .4f + .6f*strength),tint.copy(alpha = 0f)), center,radius), radius,center)
            }
        }
    }
    ChartNote(when {
        cells.isEmpty() -> "暂无能与同轮路线对齐的记录"
        layer == 0 -> "${heat.matched} 局有路线 · 每半秒取一点 · 黄到红表示活动更密集"
        else -> "定位到 ${cells.values.sum()} 条记录 · 仅匹配同轮前后 1 秒内的本人位置"
    })
}
