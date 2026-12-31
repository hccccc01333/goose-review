package com.gooseassist.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal data class RankRow(
    val label: String,
    val value: String,
    val unit: String? = null,
    val note: String? = null,
)

/**
 * 榜单式排行：名次 + 名称 + 大数字，不使用横向进度条。
 * 第一名用强调色浅底卡片，其余用同色系更淡的卡片，保持“手账卡”而非仪表盘的观感。
 */
@Composable
internal fun CareerRanking(
    rows: List<RankRow>,
    modifier: Modifier = Modifier,
    colors: List<Long> = listOf(
        GooseArt.TEAL, GooseArt.GOLD, GooseArt.VIOLET, GooseArt.ROSE,
        GooseArt.SKY, GooseArt.MINT, GooseArt.AMBER,
    ),
    icon: (String, Int) -> (@Composable () -> Unit)? = { _, _ -> null },
) {
    if (rows.isEmpty()) return
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEachIndexed { index, row ->
            val accent = Color(colors[index % colors.size])
            val top = index == 0
            val slot = icon(row.label, index)
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = accent.copy(alpha = if (top) .16f else .065f),
                border = BorderStroke(1.dp, accent.copy(alpha = if (top) .34f else .18f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(
                        horizontal = 12.dp,
                        vertical = if (top) 12.dp else 9.dp,
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        "%02d".format(index + 1),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Black,
                        color = accent,
                        letterSpacing = .4.sp,
                        modifier = Modifier.width(20.dp),
                    )
                    if (slot != null) {
                        Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) { slot() }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            row.label,
                            fontSize = if (top) 16.sp else 15.sp,
                            fontWeight = if (top) FontWeight.Bold else FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!row.note.isNullOrBlank()) {
                            Text(
                                row.note,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            row.value,
                            fontSize = if (top) 24.sp else 21.sp,
                            lineHeight = 26.sp,
                            fontWeight = FontWeight.Black,
                            color = if (top) accent else MaterialTheme.colorScheme.onSurface,
                        )
                        if (!row.unit.isNullOrBlank()) {
                            Spacer(Modifier.width(2.dp))
                            Text(
                                row.unit,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(bottom = 3.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
