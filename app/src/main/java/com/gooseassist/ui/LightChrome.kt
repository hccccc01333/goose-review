package com.gooseassist.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.DayOfWeek
import java.time.LocalDate

private val paper = Color(0xFFFFFFFF)
private val hairline = Color(0xFFDCE6E0)
private val ink = Color(0xFF162A24)
private val mutedInk = Color(0xFF52665F)
private val warm = Color(0xFF12614C)

internal enum class LineGlyph { RECORD, HOME, STATS, GRID, TOOLS, ME, AI, MAP, ENGINEER, SETTINGS, LOCK, INFO, BOOK, ARROW }

internal data class AppNavItem(val label: String, val glyph: LineGlyph)

internal val appNavItems = listOf(
    AppNavItem("复盘", LineGlyph.HOME),
    AppNavItem("战绩", LineGlyph.RECORD),
    AppNavItem("角色", LineGlyph.GRID),
    AppNavItem("数据", LineGlyph.STATS),
    AppNavItem("我的", LineGlyph.ME),
)

/** 统一的可点击行触感：轻微按下缩放 + 默认 ripple。 */
@Composable
internal fun Modifier.pressFeedback(onClick: () -> Unit, ripple: Boolean = true): Modifier {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) .985f else 1f,
        animationSpec = spring(dampingRatio = .72f, stiffness = 700f),
        label = "pressScale",
    )
    val defaultIndication = LocalIndication.current
    val indication = if (ripple) defaultIndication else null
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }.clickable(
        interactionSource = interactionSource,
        indication = indication,
        onClick = onClick,
    )
}

/** 轻触反馈：与 Seal / Material 3 应用中一致的轻微 CLOCK_TICK 触感。 */
@Composable
internal fun rememberSlightHaptic(): () -> Unit {
    val view = LocalView.current
    return remember(view) {
        { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
    }
}

/** 数字读数进入时的短促滚动，后缀（如 %）保持不动。非数字文本原样显示。 */
@Composable
internal fun AnimatedCountText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Ellipsis,
) {
    val match = remember(text) { Regex("^(\\d+)(.*)$").find(text) }
    val target = match?.groupValues?.get(1)?.toIntOrNull()
    val suffix = match?.groupValues?.get(2).orEmpty()
    if (target == null) {
        Text(text, style = style, color = color, modifier = modifier, maxLines = maxLines, overflow = overflow)
        return
    }
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { started = true }
    val value by animateIntAsState(
        targetValue = if (started) target else 0,
        animationSpec = tween(durationMillis = 680, easing = MotionEmphasizedDecelerate),
        label = "countText",
    )
    Text("$value$suffix", style = style, color = color, modifier = modifier, maxLines = maxLines, overflow = overflow)
}

@Composable
internal fun GooseMark(
    size: Dp,
    modifier: Modifier = Modifier,
    tint: Color = ink,
    accent: Color = warm,
) {
    Canvas(modifier.size(size)) {
        val s = this.size.minDimension
        val strokeWidth = (s * .07f).coerceIn(1.1.dp.toPx(), 2.dp.toPx())
        val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
        // head
        drawCircle(tint, radius = s * .115f, center = Offset(s * .38f, s * .27f), style = stroke)
        drawCircle(tint, radius = s * .022f, center = Offset(s * .41f, s * .235f))
        // beak
        val beak = Path().apply {
            moveTo(s * .48f, s * .225f)
            lineTo(s * .68f, s * .285f)
            lineTo(s * .48f, s * .35f)
            close()
        }
        drawPath(beak, accent)
        // neck
        val neck = Path().apply {
            moveTo(s * .31f, s * .38f)
            cubicTo(s * .27f, s * .50f, s * .36f, s * .55f, s * .33f, s * .67f)
        }
        drawPath(neck, tint, style = stroke)
        // body
        drawOval(
            tint,
            topLeft = Offset(s * .16f, s * .60f),
            size = Size(s * .68f, s * .27f),
            style = stroke,
        )
        // wing
        val wing = Path().apply {
            moveTo(s * .40f, s * .70f)
            cubicTo(s * .50f, s * .63f, s * .60f, s * .67f, s * .70f, s * .72f)
        }
        drawPath(wing, tint, style = stroke)
    }
}

/** 文字标记。优先加载官方资源，加载中/缺失时退回自绘标识。 */
@Composable
internal fun RoleLabelBadge(
    id: String,
    size: Dp,
    modifier: Modifier = Modifier,
    framed: Boolean = true,
    elevated: Boolean = false,
) {
    val art = CareerArt(id)
    val shape = RoundedCornerShape(size * .30f)
    val container = if (framed) {
        Modifier
            .then(if (elevated) Modifier.shadow(2.dp, shape, clip = false) else Modifier)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(Color.White, Color(0xFFFFF8F1))), shape)
            .border(1.dp, hairline, shape)
    } else {
        Modifier
    }
    Box(
        modifier = modifier.size(size).then(container),
        contentAlignment = Alignment.Center,
    ) {
        if (art != null) {
            Image(
                art,
                contentDescription = null,
                modifier = Modifier.fillMaxSize().padding(if (framed) size * .11f else 0.dp),
            )
        } else {
            GooseMark(size * .76f)
        }
    }
}

/** 角色文字标记，优先 hero 场景图，其次角色头像，最后退回文字标记。 */
@Composable
internal fun RoleArtImage(
    id: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    fallbackId: String = "goose",
    settle: Boolean = false,
) {
    val hero = CareerArt(id, true)
    val icon = if (id != null) CareerArt(id, false) else null
    val art = hero ?: icon
    if (art != null) {
        val imageModifier = if (settle) {
            var entered by remember(id) { mutableStateOf(false) }
            LaunchedEffect(id) { entered = true }
            val scale by animateFloatAsState(
                targetValue = if (entered) 1f else 1.07f,
                animationSpec = tween(durationMillis = 950, easing = MotionEmphasizedDecelerate),
                label = "artSettle",
            )
            modifier.graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
        } else {
            modifier
        }
        Image(art, contentDescription = null, modifier = imageModifier, contentScale = contentScale)
    } else {
        Box(modifier.background(Color(0xFFF7F6F3)), contentAlignment = Alignment.Center) {
            RoleLabelBadge(fallbackId, 52.dp)
        }
    }
}

@Composable
internal fun GlyphIcon(
    glyph: LineGlyph,
    tint: Color,
    modifier: Modifier = Modifier,
    accent: Color = warm,
) {
    Canvas(modifier) {
        val s = size.minDimension
        val sw = (s * .09f).coerceIn(1.2.dp.toPx(), 2.2.dp.toPx())
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (glyph) {
            LineGlyph.HOME -> {
                val roof = Path().apply {
                    moveTo(s * .14f, s * .49f)
                    lineTo(s * .5f, s * .17f)
                    lineTo(s * .86f, s * .49f)
                }
                drawPath(roof, tint, style = stroke)
                val body = Path().apply {
                    moveTo(s * .24f, s * .45f)
                    lineTo(s * .24f, s * .84f)
                    lineTo(s * .76f, s * .84f)
                    lineTo(s * .76f, s * .45f)
                }
                drawPath(body, tint, style = stroke)
                val door = Path().apply {
                    moveTo(s * .43f, s * .84f)
                    lineTo(s * .43f, s * .61f)
                    lineTo(s * .57f, s * .61f)
                    lineTo(s * .57f, s * .84f)
                }
                drawPath(door, tint, style = stroke)
            }
            LineGlyph.RECORD -> {
                drawCircle(tint, radius = s * .33f, center = Offset(s * .5f, s * .5f), style = stroke)
                drawCircle(tint, radius = s * .12f, center = Offset(s * .5f, s * .5f))
            }
            LineGlyph.STATS -> {
                drawLine(tint, Offset(s * .27f, s * .78f), Offset(s * .27f, s * .48f), sw, StrokeCap.Round)
                drawLine(tint, Offset(s * .5f, s * .78f), Offset(s * .5f, s * .28f), sw, StrokeCap.Round)
                drawLine(tint, Offset(s * .73f, s * .78f), Offset(s * .73f, s * .40f), sw, StrokeCap.Round)
            }
            LineGlyph.GRID -> {
                val r = CornerRadius(s * .07f, s * .07f)
                listOf(
                    Offset(s * .16f, s * .16f),
                    Offset(s * .54f, s * .16f),
                    Offset(s * .16f, s * .54f),
                    Offset(s * .54f, s * .54f),
                ).forEach { topLeft ->
                    drawRoundRect(tint, topLeft, Size(s * .30f, s * .30f), r, style = stroke)
                }
            }
            LineGlyph.TOOLS -> {
                drawCircle(tint, radius = s * .33f, center = Offset(s * .5f, s * .5f), style = stroke)
                val needle = Path().apply {
                    moveTo(s * .5f, s * .18f)
                    lineTo(s * .62f, s * .5f)
                    lineTo(s * .5f, s * .82f)
                    lineTo(s * .38f, s * .5f)
                    close()
                }
                drawPath(needle, tint.copy(alpha = .9f))
            }
            LineGlyph.ME -> {
                drawCircle(tint, radius = s * .16f, center = Offset(s * .5f, s * .33f), style = stroke)
                val shoulders = Path().apply {
                    moveTo(s * .18f, s * .82f)
                    cubicTo(s * .22f, s * .60f, s * .78f, s * .60f, s * .82f, s * .82f)
                }
                drawPath(shoulders, tint, style = stroke)
            }
            LineGlyph.AI -> {
                val star = Path().apply {
                    moveTo(s * .5f, s * .10f)
                    quadraticBezierTo(s * .57f, s * .43f, s * .90f, s * .5f)
                    quadraticBezierTo(s * .57f, s * .57f, s * .5f, s * .90f)
                    quadraticBezierTo(s * .43f, s * .57f, s * .10f, s * .5f)
                    quadraticBezierTo(s * .43f, s * .43f, s * .5f, s * .10f)
                    close()
                }
                drawPath(star, tint)
                drawCircle(accent, radius = s * .055f, center = Offset(s * .78f, s * .22f))
            }
            LineGlyph.MAP -> {
                drawCircle(tint, radius = s * .225f, center = Offset(s * .5f, s * .38f), style = stroke)
                val pin = Path().apply {
                    moveTo(s * .32f, s * .54f)
                    lineTo(s * .5f, s * .92f)
                    lineTo(s * .68f, s * .54f)
                }
                drawPath(pin, tint, style = stroke)
                drawCircle(tint, radius = s * .07f, center = Offset(s * .5f, s * .38f))
            }
            LineGlyph.ENGINEER -> {
                drawCircle(tint, radius = s * .31f, center = Offset(s * .5f, s * .5f), style = stroke)
                drawCircle(tint, radius = s * .11f, center = Offset(s * .5f, s * .5f), style = stroke)
                drawCircle(tint, radius = s * .045f, center = Offset(s * .5f, s * .5f))
            }
            LineGlyph.SETTINGS -> {
                listOf(.27f, .5f, .73f).forEachIndexed { index, y ->
                    drawLine(tint, Offset(s * .17f, s * y), Offset(s * .83f, s * y), sw, StrokeCap.Round)
                    val knob = when (index) { 0 -> .37f; 1 -> .64f; else -> .46f }
                    drawCircle(tint, radius = s * .055f, center = Offset(s * knob, s * y))
                }
            }
            LineGlyph.LOCK -> {
                drawRoundRect(
                    tint,
                    Offset(s * .22f, s * .45f),
                    Size(s * .56f, s * .41f),
                    CornerRadius(s * .09f, s * .09f),
                    style = stroke,
                )
                drawArc(
                    tint,
                    startAngle = 180f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(s * .32f, s * .13f),
                    size = Size(s * .36f, s * .38f),
                    style = stroke,
                )
                drawCircle(tint, radius = s * .045f, center = Offset(s * .5f, s * .64f))
            }
            LineGlyph.INFO -> {
                drawCircle(tint, radius = s * .34f, center = Offset(s * .5f, s * .5f), style = stroke)
                drawLine(tint, Offset(s * .5f, s * .46f), Offset(s * .5f, s * .68f), sw, StrokeCap.Round)
                drawCircle(tint, radius = s * .038f, center = Offset(s * .5f, s * .33f))
            }
            LineGlyph.BOOK -> {
                val left = Path().apply {
                    moveTo(s * .50f, s * .28f)
                    cubicTo(s * .38f, s * .21f, s * .26f, s * .21f, s * .17f, s * .24f)
                    lineTo(s * .17f, s * .74f)
                    cubicTo(s * .27f, s * .70f, s * .39f, s * .72f, s * .50f, s * .80f)
                }
                val right = Path().apply {
                    moveTo(s * .50f, s * .28f)
                    cubicTo(s * .62f, s * .21f, s * .74f, s * .21f, s * .83f, s * .24f)
                    lineTo(s * .83f, s * .74f)
                    cubicTo(s * .73f, s * .70f, s * .61f, s * .72f, s * .50f, s * .80f)
                }
                drawPath(left, tint, style = stroke)
                drawPath(right, tint, style = stroke)
                drawLine(tint, Offset(s * .50f, s * .28f), Offset(s * .50f, s * .80f), sw, StrokeCap.Round)
            }
            LineGlyph.ARROW -> {
                drawLine(tint, Offset(s * .16f, s * .5f), Offset(s * .82f, s * .5f), sw, StrokeCap.Round)
                val head = Path().apply {
                    moveTo(s * .60f, s * .28f)
                    lineTo(s * .82f, s * .5f)
                    lineTo(s * .60f, s * .72f)
                }
                drawPath(head, tint, style = stroke)
            }
        }
    }
}

@Composable
internal fun AppRail(selected: Int, onSelect: (Int) -> Unit) {
    val haptic = rememberSlightHaptic()
    Box(
        modifier = Modifier.width(88.dp).fillMaxHeight().background(paper).drawBehind {
            drawLine(hairline, Offset(size.width, 0f), Offset(size.width, size.height), 1.dp.toPx())
        },
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical))
                .verticalScroll(rememberScrollState())
                .padding(vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            RoleLabelBadge("goose", 34.dp, elevated = true)
            Spacer(Modifier.height(22.dp))
            appNavItems.forEachIndexed { index, item ->
                val active = selected == index
                val iconTint by animateColorAsState(if (active) ink else mutedInk, tween(180), label = "railIcon")
                val labelColor by animateColorAsState(if (active) ink else mutedInk, tween(180), label = "railLabel")
                val indicatorHeight by animateDpAsState(
                    targetValue = if (active) 18.dp else 4.dp,
                    animationSpec = spring(dampingRatio = .7f, stiffness = 650f),
                    label = "railIndicator",
                )
                val indicatorAlpha by animateFloatAsState(if (active) 1f else 0f, tween(180), label = "railAlpha")
                Box(
                    modifier = Modifier.fillMaxWidth().height(62.dp).pressFeedback(onClick = {
                        haptic()
                        onSelect(index)
                    }),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.align(Alignment.CenterStart).width(2.dp).height(indicatorHeight)
                            .graphicsLayer { alpha = indicatorAlpha }
                            .clip(RoundedCornerShape(1.dp)).background(warm),
                    )
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        GlyphIcon(
                            item.glyph,
                            tint = iconTint,
                            modifier = Modifier.size(21.dp),
                            accent = warm,
                        )
                        Text(
                            item.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.SansSerif,
                            color = labelColor,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun AppBottomBar(selected: Int, onSelect: (Int) -> Unit) {
    val haptic = rememberSlightHaptic()
    Surface(
        modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
        shape = RoundedCornerShape(30.dp),
        color = paper,
        contentColor = ink,
        border = BorderStroke(1.dp, hairline),
        shadowElevation = 10.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            appNavItems.forEachIndexed { index, item ->
                val active = selected == index
                val circleColor by animateColorAsState(
                    if (active) warm else Color.Transparent,
                    tween(200),
                    label = "navCircle",
                )
                val iconTint by animateColorAsState(
                    if (active) Color.White else mutedInk,
                    tween(200),
                    label = "navIcon",
                )
                val labelColor by animateColorAsState(if (active) ink else mutedInk, tween(200), label = "navLabel")
                val circleScale by animateFloatAsState(
                    if (active) 1f else .86f,
                    spring(dampingRatio = .6f, stiffness = 650f),
                    label = "navScale",
                )
                Surface(
                    onClick = {
                        haptic()
                        onSelect(index)
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(22.dp),
                    color = Color.Transparent,
                    contentColor = labelColor,
                ) {
                    Column(
                        modifier = Modifier.padding(vertical = 5.dp, horizontal = 2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Box(
                            modifier = Modifier.size(32.dp).clip(CircleShape)
                                .graphicsLayer { scaleX = circleScale; scaleY = circleScale }
                                .background(circleColor),
                            contentAlignment = Alignment.Center,
                        ) {
                            GlyphIcon(
                                item.glyph,
                                tint = iconTint,
                                modifier = Modifier.size(18.dp),
                                accent = if (active) Color.White else warm,
                            )
                        }
                        Text(
                            item.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = labelColor,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun PageHeadline(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RoleLabelBadge("goose", 22.dp, elevated = true)
            Text(
                "GooseAssist",
                style = MaterialTheme.typography.titleSmall.copy(
                    fontFamily = FontFamily.Serif,
                    fontStyle = FontStyle.Italic,
                    fontSize = 17.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Normal,
                    letterSpacing = .2.sp,
                ),
                color = ink,
            )
            Spacer(Modifier.weight(1f))
            trailing()
        }
        Text(
            title,
            style = MaterialTheme.typography.headlineMedium.copy(fontSize = 44.sp, lineHeight = 52.sp),
            color = ink,
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Box(Modifier.padding(top = 2.dp).width(26.dp).height(1.5.dp).background(warm))
    }
}

@Composable
internal fun SegmentedPills(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (options.isEmpty()) return
    val haptic = rememberSlightHaptic()
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = Color(0xFFF7F6F3),
        contentColor = ink,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(3.dp)) {
            val itemWidth = maxWidth / options.size.toFloat()
            val indicatorOffset by animateDpAsState(
                targetValue = itemWidth * selected.coerceIn(0, options.lastIndex).toFloat(),
                animationSpec = spring(dampingRatio = .82f, stiffness = 620f),
                label = "segmentIndicator",
            )
            Box(
                Modifier.offset(x = indicatorOffset).width(itemWidth).height(40.dp)
                    .shadow(2.dp, RoundedCornerShape(13.dp))
                    .clip(RoundedCornerShape(13.dp))
                    .background(Brush.verticalGradient(listOf(Color.White, Color(0xFFFFF9F3))))
                    .border(1.dp, hairline, RoundedCornerShape(13.dp)),
            )
            Row(Modifier.fillMaxWidth()) {
                options.forEachIndexed { index, label ->
                    val active = index == selected
                    val labelColor by animateColorAsState(
                        targetValue = if (active) warm else mutedInk,
                        animationSpec = tween(180),
                        label = "segmentLabel",
                    )
                    Box(
                        modifier = Modifier.weight(1f).height(40.dp).clickable {
                            haptic()
                            onSelect(index)
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            color = labelColor,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SoftCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(20.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)
    val border = BorderStroke(1.dp, hairline)
    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = paper,
            contentColor = ink,
            border = border,
            shadowElevation = 2.dp,
        ) {
            Column(Modifier.fillMaxWidth().padding(contentPadding), content = content)
        }
    } else {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = paper,
            contentColor = ink,
            border = border,
            shadowElevation = 2.dp,
        ) {
            Column(Modifier.fillMaxWidth().padding(contentPadding), content = content)
        }
    }
}

@Composable
internal fun SectionHeading(
    title: String,
    eyebrow: String? = null,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (!eyebrow.isNullOrBlank() && eyebrow.any {it.code>127}) {
                Text(
                    eyebrow.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = mutedInk,
                    letterSpacing = 1.2.sp,
                )
            }
            Text(title, style = MaterialTheme.typography.titleLarge, color = ink)
        }
        trailing()
    }
}

@Composable
internal fun ScheduleRow(
    time: String,
    title: String,
    subtitle: String? = null,
    accent: Color = warm,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            time,
            modifier = Modifier.width(48.dp).padding(top = 13.dp),
            style = MaterialTheme.typography.labelMedium,
            color = mutedInk,
            fontFamily = FontFamily.SansSerif,
            maxLines = 1,
        )
        val content: @Composable () -> Unit = {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                Box(Modifier.width(3.dp).fillMaxHeight().background(accent))
                Column(
                    modifier = Modifier.weight(1f).padding(horizontal = 13.dp, vertical = 11.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        val shape = RoundedCornerShape(14.dp)
        if (onClick != null) {
            Surface(
                onClick = onClick,
                modifier = Modifier.weight(1f),
                shape = shape,
                color = paper,
                contentColor = ink,
                border = BorderStroke(1.dp, hairline),
            ) {
                content()
            }
        } else {
            Surface(
                modifier = Modifier.weight(1f),
                shape = shape,
                color = paper,
                contentColor = ink,
                border = BorderStroke(1.dp, hairline),
            ) {
                content()
            }
        }
    }
}

@Composable
internal fun LedgerRow(
    dateLabel: String,
    title: String,
    subtitle: String? = null,
    accent: Color = warm,
    roleId: String? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier.fillMaxWidth().pressFeedback(onClick).padding(vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            dateLabel,
            modifier = Modifier.widthIn(min = 54.dp),
            style = MaterialTheme.typography.titleLarge.copy(fontSize = 19.sp, lineHeight = 24.sp),
            color = ink,
            maxLines = 1,
        )
        if (roleId != null) {
            RoleLabelBadge(roleId, 34.dp)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (roleId == null) {
            Box(Modifier.size(5.dp).clip(CircleShape).background(accent))
        }
        GlyphIcon(LineGlyph.ARROW, tint = mutedInk, modifier = Modifier.size(16.dp))
    }
}

@Composable
internal fun IndexRow(
    index: String,
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier.fillMaxWidth().pressFeedback(onClick).padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            index,
            modifier = Modifier.widthIn(min = 28.dp),
            style = MaterialTheme.typography.titleLarge.copy(
                fontFamily = FontFamily.Serif,
                fontStyle = FontStyle.Italic,
                fontSize = 17.sp,
                lineHeight = 22.sp,
            ),
            color = warm,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = ink)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        GlyphIcon(LineGlyph.ARROW, tint = mutedInk, modifier = Modifier.size(16.dp))
    }
}

@Composable
internal fun ToolRow(
    glyph: LineGlyph,
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier.fillMaxWidth().pressFeedback(onClick).padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        GlyphIcon(glyph, tint = ink, modifier = Modifier.size(22.dp), accent = warm)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = ink)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        GlyphIcon(LineGlyph.ARROW, tint = mutedInk, modifier = Modifier.size(16.dp))
    }
}

internal data class EditorialMetric(
    val label: String,
    val value: String,
    val valueColor: Color = ink,
)

@Composable
internal fun StatStrip(metrics: List<EditorialMetric>, modifier: Modifier = Modifier) {
    if (metrics.isEmpty()) return
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = paper,
        contentColor = ink,
        border = BorderStroke(1.dp, hairline),
    ) {
        Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            metrics.forEachIndexed { index, metric ->
                if (index > 0) {
                    Box(Modifier.width(1.dp).height(38.dp).background(hairline))
                }
                Column(
                    modifier = Modifier.weight(1f).padding(horizontal = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(metric.label, style = MaterialTheme.typography.labelSmall, color = mutedInk, maxLines = 1)
                    AnimatedCountText(
                        text = metric.value,
                        style = MaterialTheme.typography.titleLarge.copy(fontSize = 26.sp, lineHeight = 32.sp),
                        color = metric.valueColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
internal fun WeekStrip(
    today: LocalDate,
    markedDates: Set<LocalDate>,
    modifier: Modifier = Modifier,
    selectedDate: LocalDate? = null,
    onSelectDate: ((LocalDate) -> Unit)? = null,
) {
    val dates = remember(today) { (6 downTo 0).map { today.minusDays(it.toLong()) } }
    val haptic = rememberSlightHaptic()
    val highlighted = selectedDate ?: today
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = paper,
        contentColor = ink,
        border = BorderStroke(1.dp, hairline),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            dates.forEach { date ->
                val active = date == highlighted
                val isToday = date == today
                val marked = date in markedDates
                val circleColor by animateColorAsState(
                    targetValue = if (active) warm else Color.Transparent,
                    animationSpec = tween(180),
                    label = "weekCircle",
                )
                val dayColor by animateColorAsState(
                    targetValue = when {
                        active -> Color.White
                        isToday && selectedDate != null -> warm
                        else -> ink
                    },
                    animationSpec = tween(180),
                    label = "weekDay",
                )
                val weekdayColor by animateColorAsState(
                    targetValue = if (active || (isToday && selectedDate != null)) warm else mutedInk,
                    animationSpec = tween(180),
                    label = "weekWeekday",
                )
                val dotColor by animateColorAsState(
                    targetValue = if (marked) warm else Color.Transparent,
                    animationSpec = tween(180),
                    label = "weekDot",
                )
                val clickModifier = if (onSelectDate != null) {
                    Modifier.pressFeedback(onClick = {
                        haptic()
                        onSelectDate(date)
                    })
                } else {
                    Modifier
                }
                Column(
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).then(clickModifier).padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        weekdayShort(date.dayOfWeek),
                        style = MaterialTheme.typography.labelSmall,
                        color = weekdayColor,
                    )
                    Box(
                        modifier = Modifier.size(34.dp)
                            .then(if (active) Modifier.shadow(4.dp, CircleShape) else Modifier)
                            .clip(CircleShape)
                            .background(circleColor)
                            .then(
                                if (isToday && !active) {
                                    Modifier.border(1.dp, warm.copy(alpha = .45f), CircleShape)
                                } else {
                                    Modifier
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            date.dayOfMonth.toString(),
                            style = MaterialTheme.typography.titleLarge.copy(fontSize = 19.sp, lineHeight = 24.sp),
                            color = dayColor,
                        )
                    }
                    Box(Modifier.size(4.dp).clip(CircleShape).background(dotColor))
                }
            }
        }
    }
}

@Composable
internal fun FeatureCard(
    title: String,
    subtitle: String,
    glyph: LineGlyph,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    artId: String? = null,
) {
    val haptic = rememberSlightHaptic()
    val shape = RoundedCornerShape(26.dp)
    Surface(
        onClick = {
            haptic()
            onClick()
        },
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = Color.Transparent,
        contentColor = ink,
        border = BorderStroke(1.dp, warm.copy(alpha = .18f)),
        shadowElevation = 5.dp,
    ) {
        Box(
            modifier = Modifier.fillMaxWidth()
                .background(Brush.linearGradient(listOf(Color(0xFFFFEEDF), Color(0xFFFFF8F2), Color.White))),
        ) {
            Canvas(Modifier.matchParentSize()) {
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(Color(0x33E8A476), Color.Transparent),
                        center = Offset(size.width * .84f, size.height * .18f),
                        radius = size.width * .55f,
                    ),
                    radius = size.width * .55f,
                    center = Offset(size.width * .84f, size.height * .18f),
                )
            }
            Box(
                Modifier.matchParentSize().background(
                    Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = .26f), Color.Transparent),
                        startY = 0f,
                        endY = 90f,
                    ),
                ),
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(
                    Modifier.size(68.dp).shadow(4.dp, RoundedCornerShape(20.dp))
                        .clip(RoundedCornerShape(20.dp)).background(Color.White)
                        .border(1.dp, warm.copy(alpha = .22f), RoundedCornerShape(20.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (artId != null) {
                        RoleLabelBadge(artId, 60.dp, framed = false)
                    } else {
                        GlyphIcon(glyph, tint = ink, modifier = Modifier.size(30.dp), accent = warm)
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.headlineSmall.copy(fontSize = 27.sp, lineHeight = 33.sp),
                        color = ink,
                    )
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Box(
                    modifier = Modifier.size(38.dp).shadow(3.dp, CircleShape)
                        .clip(CircleShape)
                        .background(Brush.verticalGradient(listOf(Color(0xFFD77E53), Color(0xFFBD6038)))),
                    contentAlignment = Alignment.Center,
                ) {
                    GlyphIcon(LineGlyph.ARROW, tint = Color.White, modifier = Modifier.size(18.dp), accent = Color.White)
                }
            }
        }
    }
}

private fun weekdayShort(day: DayOfWeek): String = when (day) {
    DayOfWeek.MONDAY -> "一"
    DayOfWeek.TUESDAY -> "二"
    DayOfWeek.WEDNESDAY -> "三"
    DayOfWeek.THURSDAY -> "四"
    DayOfWeek.FRIDAY -> "五"
    DayOfWeek.SATURDAY -> "六"
    DayOfWeek.SUNDAY -> "日"
}
