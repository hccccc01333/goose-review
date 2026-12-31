package com.gooseassist.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun Detective(size: Int) {
    RoleLabelBadge("goose", size.dp, framed = false)
}

@Composable
internal fun CaseRail(selected: Int, archiveEnabled: Boolean, go: (Int) -> Unit) {
    val entries = listOf(
        "首页" to Icons.Default.Home,
    "分析中心" to Icons.Default.DateRange,
        "单局分析" to Icons.Default.Search,
        "AI 问答" to Icons.Default.Face,
        "AI 设置" to Icons.Default.Settings,
    )
    Surface(
        modifier = Modifier.width(168.dp).fillMaxHeight(),
        color = Color(0xFFFBF9F5),
        contentColor = Color(GooseArt.INK),
    ) {
        Column(
            Modifier.fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical))
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Detective(26)
                Text(
                    "GooseAssist",
                    color = Color(GooseArt.INK),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
            entries.forEachIndexed { i, (title, icon) ->
                if (i == 3) {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = Color(GooseArt.LINE),
                    )
                }
                val active = selected == i
                val ink = if (active) Color(GooseArt.INK) else Color(GooseArt.INK).copy(alpha = .78f)
                Surface(
                    onClick = { go(i) },
                    shape = RoundedCornerShape(14.dp),
                    color = if (active) Color(0xFFFAE8DC) else Color.Transparent,
                    contentColor = ink,
                ) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            icon,
                            null,
                            tint = if (active) Color(GooseArt.GOLD) else Color(GooseArt.MUTED),
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            title,
                            color = ink,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun CaseCover(
    title: String,
    subtitle: String,
    artId: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        contentColor = Color(GooseArt.INK),
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 4.dp,
    ) {
        BoxWithConstraints {
            val compact = maxWidth < 520.dp
            if (artId == null) {
                CaseCoverCopy(title, subtitle, Modifier.fillMaxWidth(), content)
            } else if (compact) {
                Column {
                    Box(Modifier.fillMaxWidth().height(160.dp)) {
                        RoleArtImage(artId, Modifier.matchParentSize(), settle = true)
                    }
                    CaseCoverCopy(title, subtitle, Modifier.fillMaxWidth(), content)
                }
            } else {
                Row(Modifier.height(IntrinsicSize.Min)) {
                    CaseCoverCopy(title, subtitle, Modifier.weight(1f), content)
                    RoleArtImage(artId, Modifier.width(232.dp).fillMaxHeight(), settle = true)
                }
            }
        }
    }
}

@Composable
private fun CaseCoverCopy(
    title: String,
    subtitle: String,
    modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier.padding(horizontal = 22.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.headlineMedium.copy(fontSize = 32.sp, lineHeight = 40.sp),
            color = Color(GooseArt.INK),
        )
        Text(
            subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        content()
    }
}
