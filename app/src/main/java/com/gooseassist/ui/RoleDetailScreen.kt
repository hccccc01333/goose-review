package com.gooseassist.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gooseassist.analysis.RoleInsight
import com.gooseassist.assist.AssistRuntime
import com.gooseassist.assist.EventType
import com.gooseassist.assist.ServiceLocator
import com.gooseassist.detect.Phase
import com.gooseassist.util.roundElapsedAt
import kotlinx.coroutines.launch

/** 三级页面：角色详情，从技能手册下钻 */
@Composable
fun RoleDetailScreen(roleId: String, onBack: () -> Unit) {
    val role = ServiceLocator.rolesRepository.byId(roleId)
    val skill = ServiceLocator.skillManual.byId(roleId)
    val repo = ServiceLocator.gameRepository
    val gameId by repo.currentGameId.collectAsStateWithLifecycle()
    val events = if (gameId != null) {
        repo.eventsOf(gameId!!).collectAsStateWithLifecycle(initialValue = emptyList()).value
    } else emptyList()
    val scope = rememberCoroutineScope()
    val position = skill?.attrs?.firstOrNull { it.first == "角色定位" }?.second

    Box(Modifier.fillMaxSize().background(Apple.Background), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.widthIn(max = 860.dp).fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (role == null) {
                item {
                    AppleCard {
                        Text("找不到该角色", fontSize = 15.sp, color = Apple.Secondary)
                    }
                }
                return@LazyColumn
            }

            item {
                Surface(
                    shape = RoundedCornerShape(26.dp),
                    color = Color(0xFF0B1E38),
                    shadowElevation = 2.dp,
                    border = androidx.compose.foundation.BorderStroke(0.5.dp, Color.White.copy(alpha = .10f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Box(Modifier.fillMaxWidth().heightIn(min = 140.dp)) {
                        RoleArtImage(
                            id = role.id,
                            modifier = Modifier.matchParentSize(),
                            contentScale = ContentScale.Crop,
                            settle = true,
                        )
                        Box(
                            Modifier.matchParentSize().background(
                                Brush.horizontalGradient(
                                    listOf(Color(0xB30A1B34), Color(0x800A1B34), Color(0x1A0A1B34)),
                                ),
                            ),
                        )
                        Column(Modifier.padding(18.dp)) {
                            Surface(shape = RoundedCornerShape(50.dp), color = Color.White.copy(alpha = .16f)) {
                                Text(
                                    factionLabel(role.faction),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                            Text(
                                role.name,
                                fontSize = 28.sp,
                                lineHeight = 32.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                letterSpacing = (-0.7).sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!position.isNullOrBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(position, fontSize = 13.sp, color = Color.White.copy(alpha = .84f))
                            }
                        }
                    }
                }
            }

            item {
                AppleCard {
                    Text("角色提示", fontSize = 13.sp, color = Apple.Secondary, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(5.dp))
                    Text(role.tips, fontSize = 14.sp, color = Apple.Label, lineHeight = 20.sp)
                }
            }

            // 角色专属工具（在对局中可直接记录）
            if (gameId != null && role.assists.isNotEmpty()) {
                item {
                    RoleAssistCard(
                        role = role,
                        events = events,
                        onRecord = { label, detail ->
                            val snapshot = AssistRuntime.timer.value
                            val offset = snapshot.roundElapsedAt(SystemClock.elapsedRealtime())
                            val roundIndex = if (snapshot.phase == Phase.MEETING) {
                                snapshot.meetingCount
                            } else snapshot.meetingCount + 1
                            scope.launch {
                                repo.addEvent(
                                    gameId!!,
                                    EventType.MANUAL_NOTE.name,
                                    roundIndex,
                                    offset,
                                    System.currentTimeMillis(),
                                    "【${role.name}·$label】$detail",
                                )
                            }
                        },
                    )
                }
            }

            val insights = RoleInsight.analyze(role.id, role.name, events, skill?.attrs ?: emptyList())
            if (insights.isNotEmpty()) {
                item { AppleSectionHeader("专属分析") }
                items(insights) { insight ->
                    AppleCard {
                        Text(insight, fontSize = 13.sp, color = Apple.Label, lineHeight = 19.sp)
                    }
                }
            }

            if (skill != null) {
                val attrs = skill.attrs.filter { it.second.isNotBlank() }
                if (attrs.isNotEmpty()) {
                    item { AppleSectionHeader("完整机制") }
                    item {
                        AppleCard {
                            attrs.forEachIndexed { index, (key, value) ->
                                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                                    Text(
                                        key,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = Apple.Secondary,
                                        modifier = Modifier.width(96.dp),
                                    )
                                    Text(
                                        value,
                                        fontSize = 13.sp,
                                        color = Apple.Label,
                                        lineHeight = 18.sp,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (index < attrs.lastIndex) {
                                    androidx.compose.material3.HorizontalDivider(
                                        color = Apple.Separator,
                                        thickness = 0.5.dp,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
