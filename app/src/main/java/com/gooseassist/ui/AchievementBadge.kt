package com.gooseassist.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp

internal data class BadgePalette(
    val glow: Color,
    val rimLight: Color,
    val rimDark: Color,
    val discCenter: Color,
    val discEdge: Color,
    val ribbonLight: Color,
    val ribbonDark: Color,
    val ribbonText: Color,
    val sparkle: Color,
    val emblemGlow: Color,
)

internal data class AchievementBadgeData(
    val title: String,
    val level: Int,
    val levelLabel: String,
    val progressText: String,
    val progressFraction: Float,
    val description: String,
    val artId: String,
    val palette: BadgePalette,
)

private val copperPalette = BadgePalette(
    glow = Color(0xFFF1B98E),
    rimLight = Color(0xFFF6DCBE),
    rimDark = Color(0xFFAE6A3F),
    discCenter = Color(0xFF3D291D),
    discEdge = Color(0xFF1A110B),
    ribbonLight = Color(0xFFF1D4B2),
    ribbonDark = Color(0xFFBE8753),
    ribbonText = Color(0xFF2B1A10),
    sparkle = Color(0xFFFFE9C9),
    emblemGlow = Color(0xFF6E4A2C),
)

private val forestPalette = BadgePalette(
    glow = Color(0xFFB7D4BE),
    rimLight = Color(0xFFEFE3C3),
    rimDark = Color(0xFF9D8650),
    discCenter = Color(0xFF263B2E),
    discEdge = Color(0xFF0E1E15),
    ribbonLight = Color(0xFFE7DDBB),
    ribbonDark = Color(0xFFB39D69),
    ribbonText = Color(0xFF242417),
    sparkle = Color(0xFFF5E7BF),
    emblemGlow = Color(0xFF45604F),
)

private val rosePalette = BadgePalette(
    glow = Color(0xFFF0C5B8),
    rimLight = Color(0xFFF5DED1),
    rimDark = Color(0xFFBB7668),
    discCenter = Color(0xFF3A262B),
    discEdge = Color(0xFF1C1014),
    ribbonLight = Color(0xFFF2D9CD),
    ribbonDark = Color(0xFFCC9080),
    ribbonText = Color(0xFF331E23),
    sparkle = Color(0xFFFFE2D8),
    emblemGlow = Color(0xFF6E4146),
)

internal fun buildAchievementBadges(
    personal: CareerStats,
    favorite: RoleTally?,
): List<AchievementBadgeData> = listOf(
    badgeOf(
        title = "对局收藏家",
        count = personal.total,
        tiers = intArrayOf(1, 10, 30, 60, 100, 200),
        unit = "局",
        artId = "goose",
        palette = copperPalette,
        description = "累计完成的已结束对局。",
    ),
    badgeOf(
        title = "本命角色",
        count = favorite?.count ?: 0,
        tiers = intArrayOf(1, 5, 15, 30, 50, 100),
        unit = "局",
        artId = favorite?.roleId ?: "goose",
        palette = rosePalette,
        description = "同一角色的累计出场次数。",
    ),
    badgeOf(
        title = "活跃玩家",
        count = personal.activeDays,
        tiers = intArrayOf(1, 7, 15, 30, 60, 100, 200),
        unit = "天",
        artId = "detective",
        palette = forestPalette,
        description = "有对局记录的天数。",
    ),
)

private fun badgeOf(
    title: String,
    count: Int,
    tiers: IntArray,
    unit: String,
    artId: String,
    palette: BadgePalette,
    description: String,
): AchievementBadgeData {
    val level = tiers.count { count >= it }
    val next = tiers.getOrNull(level)
    val fraction = when {
        level >= tiers.size -> 1f
        else -> (count.toFloat() / next!!).coerceIn(0f, 1f)
    }
    val progress = when {
        level >= tiers.size -> "$count $unit · 已满级"
        else -> "$count / ${next} $unit"
    }
    return AchievementBadgeData(
        title = title,
        level = level,
        levelLabel = if (level > 0) "LV.$level" else "未解锁",
        progressText = progress,
        progressFraction = fraction,
        description = description,
        artId = artId,
        palette = palette,
    )
}

@Composable
internal fun AchievementShowcase(
    badges: List<AchievementBadgeData>,
    modifier: Modifier = Modifier,
) {
    if (badges.isEmpty()) return
    var selected by rememberSaveable { mutableIntStateOf(0) }
    val selectedBadge = badges[selected.coerceIn(0, badges.lastIndex)]
    val progress by animateFloatAsState(
        targetValue = selectedBadge.progressFraction,
        animationSpec = tween(durationMillis = 480, easing = MotionEmphasizedDecelerate),
        label = "badgeProgress",
    )
    SoftCard(modifier = modifier, contentPadding = PaddingValues(16.dp)) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                .background(Brush.verticalGradient(listOf(Color(0xFFFFF8F1), Color(0xFFFFFDFB))))
                .padding(vertical = 10.dp),
        ) {
            val badgeSize = when {
                maxWidth >= 620.dp -> 124.dp
                maxWidth >= 440.dp -> 108.dp
                else -> 88.dp
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.Top,
            ) {
                badges.forEachIndexed { index, badge ->
                    AchievementBadge(
                        data = badge,
                        selected = index == selected,
                        onClick = { selected = index },
                        modifier = Modifier.weight(1f),
                        badgeSize = badgeSize,
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                selectedBadge.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                selectedBadge.levelLabel,
                style = MaterialTheme.typography.labelMedium,
                color = Color(GooseArt.GOLD),
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            selectedBadge.description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxWidth().height(4.dp),
            color = Color(GooseArt.GOLD),
            trackColor = Color(GooseArt.GOLD).copy(alpha = .15f),
        )
        Spacer(Modifier.height(5.dp))
        Text(
            selectedBadge.progressText,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun AchievementBadge(
    data: AchievementBadgeData,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badgeSize: Dp = 100.dp,
) {
    val haptic = rememberSlightHaptic()
    val scale by animateFloatAsState(
        targetValue = if (selected) 1.045f else 1f,
        animationSpec = spring(dampingRatio = .64f, stiffness = 480f),
        label = "badgeScale",
    )
    Column(
        modifier = modifier.pressFeedback(onClick = {
            haptic()
            onClick()
        }, ripple = false).graphicsLayer {
            scaleX = scale
            scaleY = scale
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(badgeSize), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val s = size.minDimension
                val c = Offset(size.width / 2f, size.height / 2f)
                val rim = s * .40f
                val disc = s * .335f
                val p = data.palette
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(p.glow.copy(alpha = if (selected) .72f else .46f), Color.Transparent),
                        center = c,
                        radius = s * .52f,
                    ),
                    radius = s * .52f,
                    center = c,
                )
                drawCircle(
                    brush = Brush.linearGradient(
                        listOf(p.rimLight, p.rimDark),
                        start = Offset(c.x - rim, c.y - rim),
                        end = Offset(c.x + rim, c.y + rim),
                    ),
                    radius = rim,
                    center = c,
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(p.discCenter, p.discEdge),
                        center = Offset(c.x - s * .06f, c.y - s * .08f),
                        radius = disc * 1.55f,
                    ),
                    radius = disc,
                    center = c,
                )
                drawCircle(
                    color = p.rimLight.copy(alpha = if (selected) .9f else .6f),
                    radius = rim,
                    center = c,
                    style = Stroke(width = if (selected) 1.8.dp.toPx() else 1.dp.toPx()),
                )
                drawArc(
                    color = Color.White.copy(alpha = .38f),
                    startAngle = 205f,
                    sweepAngle = 66f,
                    useCenter = false,
                    topLeft = Offset(c.x - rim * .86f, c.y - rim * .86f),
                    size = androidx.compose.ui.geometry.Size(rim * 1.72f, rim * 1.72f),
                    style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round),
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(p.emblemGlow.copy(alpha = .55f), Color.Transparent),
                        center = c,
                        radius = s * .25f,
                    ),
                    radius = s * .25f,
                    center = c,
                )
                drawCircle(p.sparkle, s * .011f, Offset(c.x + s * .25f, c.y - s * .27f))
                drawCircle(p.sparkle.copy(alpha = .8f), s * .007f, Offset(c.x + s * .33f, c.y + s * .10f))
                val star = Path().apply {
                    moveTo(c.x - s * .27f, c.y - s * .13f)
                    lineTo(c.x - s * .245f, c.y - s * .075f)
                    lineTo(c.x - s * .19f, c.y - s * .05f)
                    lineTo(c.x - s * .245f, c.y - s * .025f)
                    lineTo(c.x - s * .27f, c.y + s * .03f)
                    lineTo(c.x - s * .295f, c.y - s * .025f)
                    lineTo(c.x - s * .35f, c.y - s * .05f)
                    lineTo(c.x - s * .295f, c.y - s * .075f)
                    close()
                }
                drawPath(star, p.sparkle.copy(alpha = .9f))
            }
            val art = CareerArt(data.artId)
            if (art != null) {
                Image(
                    art,
                    contentDescription = null,
                    modifier = Modifier.size(badgeSize * .54f).clip(CircleShape),
                    contentScale = ContentScale.Fit,
                )
            } else {
                GlyphIcon(
                    LineGlyph.STATS,
                    tint = data.palette.rimLight,
                    modifier = Modifier.size(34.dp),
                    accent = data.palette.sparkle,
                )
            }
            Box(
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp)
                    .height(badgeSize * .19f).clip(RoundedCornerShape(6.dp))
                    .background(Brush.horizontalGradient(listOf(data.palette.ribbonLight, data.palette.ribbonDark)))
                    .border(1.dp, Color.White.copy(alpha = .45f), RoundedCornerShape(6.dp))
                    .padding(horizontal = badgeSize * .09f),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    data.levelLabel,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = if (badgeSize >= 112.dp) 10.5.sp else 9.5.sp,
                        letterSpacing = .7.sp,
                    ),
                    color = data.palette.ribbonText,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            data.title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            data.progressText,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}
