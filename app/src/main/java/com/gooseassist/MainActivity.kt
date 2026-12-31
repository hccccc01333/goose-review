package com.gooseassist

import android.os.Bundle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.material3.Typography
import androidx.compose.material3.Shapes
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.lightColorScheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.gooseassist.ui.AgentScreen
import com.gooseassist.ui.AppleHomeScreen
import com.gooseassist.ui.AppleMeScreen
import com.gooseassist.ui.AppleRail
import com.gooseassist.ui.AppleTabBar
import com.gooseassist.ui.LlmSettingsScreen
import com.gooseassist.ui.MotionEmphasizedAccelerate
import com.gooseassist.ui.MotionEmphasizedDecelerate
import com.gooseassist.ui.RouteLibraryScreen
import com.gooseassist.ui.SingleGameHubScreen
import com.gooseassist.ui.MapKnowledgeScreen
import com.gooseassist.ui.MeetingWorkspaceScreen
import com.gooseassist.ui.PlayerArchiveScreen
import com.gooseassist.ui.RoleIntelScreen
import com.gooseassist.ui.RecordPage
import com.gooseassist.ui.EngineerSetupScreen
import com.gooseassist.ui.SkillManualScreen
import com.gooseassist.ui.RoleDetailScreen

private sealed interface Screen : java.io.Serializable {
    data object Home : Screen
    data object Routes : Screen
    data object DeepStats : Screen
    data object SingleGames : Screen
    data object Roles : Screen
    data object Me : Screen
    data object Agent : Screen
    data object LlmSettings : Screen
    data object MapKnowledge : Screen
    data object EngineerSetup : Screen
    data object RoleFeatures : Screen
    data object SkillManual : Screen
    data class RoleManual(val roleId: String) : Screen
    data class MatchReview(val gameId: Long): Screen
    data class ReviewDeep(val gameId: Long): Screen
    data class DataDetail(val kind: String, val period: Int = 0) : Screen
}

private fun Screen.title(): String = when (this) {
    Screen.Home -> "复盘"
    Screen.Routes -> "数据"
    Screen.DeepStats -> "更多分析"
    Screen.SingleGames -> "战绩"
    Screen.Roles -> "角色"
    Screen.Me -> "我的"
    Screen.Agent -> "AI 问答"
    Screen.LlmSettings -> "AI 设置"
    Screen.MapKnowledge -> "地图资料"
    Screen.EngineerSetup -> "工程师红圈记录"
    Screen.RoleFeatures -> "角色功能"
    Screen.SkillManual -> "技能手册"
    is Screen.RoleManual -> "角色详情"
    is Screen.MatchReview -> "单局复盘"
    is Screen.ReviewDeep -> "深度复盘"
    is Screen.DataDetail -> when (this.kind) {
        "votes" -> "投票分析"
        "roles" -> "身份轨迹"
        "maps" -> "地图足迹"
        "encounters" -> "相遇记录"
        else -> "周期报告"
    }
}

class MainActivity : ComponentActivity() {
    override fun onStart() {
        super.onStart()
        com.gooseassist.assist.AssistRuntime.markPrimaryUiVisible(true)
    }
    override fun onStop() {
        com.gooseassist.assist.AssistRuntime.markPrimaryUiVisible(false)
        super.onStop()
    }
    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if(BuildConfig.DEBUG && !com.gooseassist.assist.AssistRuntime.captureActive.value) {
            when(intent.getStringExtra("ui_preview_orientation")) {
                "landscape" -> requestedOrientation=android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                "portrait" -> requestedOrientation=android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
        }
        androidx.core.view.WindowCompat.getInsetsController(window,window.decorView).apply {
            isAppearanceLightStatusBars=true;isAppearanceLightNavigationBars=true
        }
        setContent {
            // 这一版视觉固定为浅色；仅在 debug 预览开关下保留旧深色主题验证入口。
            val dark=BuildConfig.DEBUG && intent.getBooleanExtra("ui_preview_dark",false)
            val colors=if(dark)GooseDarkColors else GooseColors
            val density=androidx.compose.ui.platform.LocalDensity.current
            val fontScale=if(BuildConfig.DEBUG && intent.hasExtra("ui_preview_font_scale"))intent.getFloatExtra("ui_preview_font_scale",density.fontScale).coerceIn(.8f,2f) else density.fontScale
            androidx.compose.runtime.SideEffect {
                androidx.core.view.WindowCompat.getInsetsController(window,window.decorView).apply {
                    isAppearanceLightStatusBars=!dark;isAppearanceLightNavigationBars=!dark
                }
            }
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density,fontScale)) {
            MaterialTheme(colorScheme = colors, typography = GooseTypography, shapes = Shapes(
                small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(26.dp))) {
                if (com.gooseassist.ui.FirstReviewGuide(onExit = { finish() })) return@MaterialTheme
                val pages=androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                val notebook=com.gooseassist.ui.rememberNotebook()
                androidx.compose.runtime.CompositionLocalProvider(com.gooseassist.ui.LocalNotebook provides notebook) {
                val stack = rememberSaveable(saver = androidx.compose.runtime.saveable.listSaver<androidx.compose.runtime.snapshots.SnapshotStateList<Screen>,Screen>(
                    save={it.toList()},restore={saved->mutableStateListOf<Screen>().apply {addAll(saved)}}
                )) {
                    mutableStateListOf<Screen>(Screen.Home).apply {
                        if (BuildConfig.DEBUG && intent.getBooleanExtra(EXTRA_OPEN_ENCOUNTERS, false)) {
                            add(Screen.Routes)
                        }

                        intent.getLongExtra(EXTRA_ROUTE_GAME_ID,-1).takeIf {BuildConfig.DEBUG && it>0}?.let {
                            add(Screen.SingleGames);add(Screen.MatchReview(it))
                        }
                    }
                }
                val recording by com.gooseassist.review.RecordControl.state.collectAsStateWithLifecycle()
                val current = if(recording.busy)Screen.Home else stack.last()
                fun navigate(screen: Screen) {
                    if (!recording.busy && screen != current) stack.add(screen)
                }
                fun back() {
                    if (stack.size > 1) stack.removeAt(stack.lastIndex)
                }
                fun selectPrimary(index: Int) {
                    if(recording.busy && index!=0) {
                        android.widget.Toast.makeText(this@MainActivity,"请先结束记录，再查看复盘",android.widget.Toast.LENGTH_SHORT).show()
                        return
                    }
                    val destination = when (index) {
                        1 -> Screen.SingleGames
                        2 -> Screen.Roles
                        3 -> Screen.Routes
                        4 -> Screen.Me
                        else -> Screen.Home
                    }
                    stack.clear()
                    stack.add(destination)
                }
                fun activePrimary(screen: Screen): Int = when (screen) {
                    Screen.Home -> 0
                    Screen.SingleGames, Screen.EngineerSetup, is Screen.MatchReview, is Screen.ReviewDeep -> 1
                    Screen.Roles -> 2
                    Screen.Routes, Screen.DeepStats, is Screen.DataDetail -> 3
                    Screen.Agent, Screen.MapKnowledge, Screen.RoleFeatures -> 0
                    Screen.SkillManual, is Screen.RoleManual -> 2
                    Screen.Me, Screen.LlmSettings -> 4
                }
                val rootTabs = setOf(Screen.Home, Screen.SingleGames, Screen.Routes, Screen.Roles, Screen.Me)

                BackHandler(enabled = stack.size > 1) { back() }

                // Debug viewport is local to this activity. Never change the device display settings.
                val preview = BuildConfig.DEBUG &&
                    !com.gooseassist.assist.AssistRuntime.captureActive.collectAsStateWithLifecycle().value
                val viewport=if(preview) Modifier.widthIn(max=intent.getIntExtra("ui_preview_width",4096).coerceIn(240,4096).dp)
                    .heightIn(max=intent.getIntExtra("ui_preview_height",4096).coerceIn(240,4096).dp) else Modifier
                val sunnyChrome = current is Screen.MatchReview
                Box(Modifier.fillMaxSize()) {
                BoxWithConstraints(viewport.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
                val shortWindow=maxHeight<480.dp
                val wideRail = maxWidth >= 960.dp && maxHeight >= 620.dp && fontScale<=1.5f
                val compactRail = !wideRail && current in rootTabs && maxWidth >= 560.dp && (maxHeight < 480.dp || maxWidth >= 840.dp)
                val rail = wideRail || compactRail
                Row(Modifier.fillMaxSize()) {
                    if (rail) AppleRail(activePrimary(current), compact = compactRail, onSelect = { selectPrimary(it) })
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = colors.background,
                    topBar = {
                        if(sunnyChrome) {
                            // 单局复盘使用设计稿自己的顶部栏（返回 / 分享）
                        } else if(current !in rootTabs && shortWindow) {
                            Row(Modifier.fillMaxWidth().statusBarsPadding().heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically) {
                                IconButton(onClick={back()}) {Icon(Icons.AutoMirrored.Filled.ArrowBack,"返回上一级")}
                                Text(current.title(),style=MaterialTheme.typography.titleMedium,maxLines=1)
                            }
                        } else if (current !in rootTabs) TopAppBar(
                            title = {
                                Text(
                                    current.title(),
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                )
                            },
                            navigationIcon = {
                                if (stack.size > 1) {
                                    IconButton(onClick = { back() }) {
                                        Icon(
                                            Icons.AutoMirrored.Filled.ArrowBack,
                                            contentDescription = "返回上一级",
                                        )
                                    }
                                }
                            },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = Color.Transparent,
                                titleContentColor = colors.onBackground,
                            ),
                        )
                    },
                    bottomBar = {
                        if (!rail && current in rootTabs) {
                            AppleTabBar(activePrimary(current), onSelect = { selectPrimary(it) })
                        }
                    },
                ) { padding ->
                    Box(Modifier.fillMaxSize().padding(padding).imePadding(), contentAlignment = Alignment.TopCenter) {
                      Surface(
                        modifier = Modifier.widthIn(max = when(current) { Screen.Agent -> 840.dp; Screen.LlmSettings -> 760.dp; else -> 1200.dp }).fillMaxSize(),
                        color = colors.background,
                        contentColor = colors.onBackground,
                      ) {
                        androidx.compose.runtime.CompositionLocalProvider(com.gooseassist.ui.LocalPageTitleInBar provides (current !in rootTabs)) {
                        AnimatedContent(
                            targetState = current,
                            modifier = Modifier.fillMaxSize(),
                            transitionSpec = {
                                (
                                    fadeIn(tween(320, easing = MotionEmphasizedDecelerate)) +
                                        slideInHorizontally(
                                            animationSpec = tween(320, easing = MotionEmphasizedDecelerate),
                                        ) { it / 14 }
                                    ).togetherWith(
                                    fadeOut(tween(160, easing = MotionEmphasizedAccelerate)) +
                                        slideOutHorizontally(
                                            animationSpec = tween(160, easing = MotionEmphasizedAccelerate),
                                        ) { -it / 14 },
                                )
                            },
                            label = "screenTransition",
                        ) { screen ->
                        pages.SaveableStateProvider(screen.toString()) {
                        when (screen) {
                            Screen.Home -> AppleHomeScreen(
                                onOpenMe = { selectPrimary(4) },
                                onOpenTab = ::selectPrimary,
                                onGame = { navigate(Screen.MatchReview(it)) },
                            )
                            Screen.Routes -> com.gooseassist.ui.SunnyDataScreen(
                                onOpenGame = { navigate(Screen.MatchReview(it)) },
                                onMore = { selectPrimary(1) },
                                onOpenDetail = { kind, period -> navigate(Screen.DataDetail(kind, period)) },
                            )
                            Screen.DeepStats -> com.gooseassist.ui.CareerHubScreen(
                                onOpenGame = { navigate(Screen.MatchReview(it)) },
                                onOpenMaps = { navigate(Screen.MapKnowledge) },
                                roleBook = false,
                            )
                            Screen.SingleGames -> com.gooseassist.ui.SunnyCareerScreen(
                                onOpenGame = { navigate(Screen.MatchReview(it)) },
                                onOpenRoles = { selectPrimary(2) },
                                onOpenRole = { navigate(Screen.RoleManual(it)) },
                                onOpenData = { selectPrimary(3) },
                            )
                            Screen.Roles -> com.gooseassist.ui.SunnyRolesScreen(
                                onOpenRole = { navigate(Screen.RoleManual(it)) },
                            )
                            Screen.Me -> com.gooseassist.ui.SunnyMeScreen(
                                onOpenAiSettings = { navigate(Screen.LlmSettings) },
                                onOpenAgent = { navigate(Screen.Agent) },
                                onOpenSkillManual = { navigate(Screen.SkillManual) },
                                onOpenMapKnowledge = { navigate(Screen.MapKnowledge) },
                                onOpenRoleFeatures = { navigate(Screen.RoleFeatures) },
                            )
                            is Screen.MatchReview -> com.gooseassist.ui.SunnyReviewScreen(
                                gameId = screen.gameId,
                                onBack = { back() },
                                onOpenDeep = { navigate(Screen.ReviewDeep(it)) },
                            )
                            is Screen.ReviewDeep -> com.gooseassist.ui.SunnyReviewDeepScreen(gameId = screen.gameId, onBack = { back() })
                            is Screen.DataDetail -> com.gooseassist.ui.SunnyDataDetailScreen(
                                kind = screen.kind, period = screen.period, onBack = { back() },
                                onOpenGame = { navigate(Screen.MatchReview(it)) },
                            )
                            Screen.EngineerSetup -> com.gooseassist.ui.SunnyEngineerSetupScreen(onBack={back()})
                            Screen.RoleFeatures -> com.gooseassist.ui.SunnyRoleFeaturesScreen(
                                onOpenEngineer = { navigate(Screen.EngineerSetup) },
                            )
                            Screen.SkillManual -> com.gooseassist.ui.SunnySkillManualScreen(onBack = { back() }, onOpenRole = { navigate(Screen.RoleManual(it)) })
                            is Screen.RoleManual -> com.gooseassist.ui.SunnyRoleDetailScreen(screen.roleId, onBack = { back() })
                            Screen.MapKnowledge -> com.gooseassist.ui.SunnyMapKnowledgeScreen(onBack = { back() })
                            Screen.Agent -> com.gooseassist.ui.SunnyAgentScreen(
                                onBack = { back() },
                                onOpenAiSettings = { navigate(Screen.LlmSettings) },
                            )
                            Screen.LlmSettings -> com.gooseassist.ui.SunnyLlmSettingsScreen(onBack = { back() })
                        }
                        }
                        }
                        }
                        }
                        }
                      }
                    }
                }
                }
            }
            }
        }
    }

    }

    companion object {
        const val EXTRA_OPEN_ENCOUNTERS = "com.gooseassist.extra.OPEN_ENCOUNTERS"
        const val EXTRA_OPEN_AGENT = "com.gooseassist.extra.OPEN_AGENT"
        const val EXTRA_OPEN_ROLE_INTEL = "com.gooseassist.extra.OPEN_ROLE_INTEL"
        const val EXTRA_ROUTE_GAME_ID = "com.gooseassist.extra.ROUTE_GAME_ID"
    }
}

/** Apple 风格：系统分组灰背景、纯白卡片、系统蓝强调色、中性文字。 */
internal val GooseColors = lightColorScheme(
    primary = Color(0xFF425CA4),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE3EBFF),
    onPrimaryContainer = Color(0xFF19264D),
    secondary = Color(0xFF5E6172),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFAFAFC),
    onSecondaryContainer = Color(0xFF11111B),
    background = Color(0xFFFAFAFC),
    onBackground = Color(0xFF11111B),
    surface = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFFAFAFC),
    surfaceContainerLow = Color(0xFFFFFFFF),
    onSurface = Color(0xFF11111B),
    surfaceVariant = Color(0xFFFAFAFC),
    onSurfaceVariant = Color(0xFF5E6172),
    error = Color(0xFFFF3B30),
    outline = Color(0xFFC7C7CC),
    outlineVariant = Color(0xFFE9E9F0),
)

internal val GooseDarkColors = androidx.compose.material3.darkColorScheme(
    primary = Color(0xFFB2DEC3), onPrimary = Color(0xFF123A29),
    primaryContainer = Color(0xFF214936), onPrimaryContainer = Color(0xFFD4EDDD),
    secondary = Color(0xFFB9CCC0), onSecondary = Color(0xFF263C30),
    secondaryContainer = Color(0xFF304B3C), onSecondaryContainer = Color(0xFFD4E7D9),
    background = Color(0xFF111D17), onBackground = Color(0xFFE3EBE5),
    surface = Color(0xFF17261E), onSurface = Color(0xFFE3EBE5),
    surfaceVariant = Color(0xFF263A2E), onSurfaceVariant = Color(0xFFB8C9BC),
    outline = Color(0xFF819A87), outlineVariant = Color(0xFF354B3D),
    error = Color(0xFFFFB4AB),
)

internal val GooseTypography = Typography(
    headlineMedium = TextStyle(fontSize = 34.sp, lineHeight = 40.sp, fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, letterSpacing = (-0.8).sp),
    headlineSmall = TextStyle(fontSize = 28.sp, lineHeight = 34.sp, fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold),
    titleLarge = TextStyle(fontSize = 21.sp, lineHeight = 29.sp, fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 22.sp, fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 25.sp, fontFamily = FontFamily.SansSerif),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 22.sp, fontFamily = FontFamily.SansSerif),
    bodySmall = TextStyle(fontSize = 12.5.sp, lineHeight = 19.sp, fontFamily = FontFamily.SansSerif),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 13.sp, lineHeight = 19.sp, fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, letterSpacing = 0.sp),
    labelSmall = TextStyle(fontSize = 12.sp, lineHeight = 18.sp, fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, letterSpacing = 0.sp),
)
