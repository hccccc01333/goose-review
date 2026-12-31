package com.gooseassist.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gooseassist.R

@Composable
fun EngineerSetupScreen(onBack: () -> Unit) {
    val guide = stringResource(R.string.engineer_map_guide)
    val steps = listOf(
        "留意开图提醒" to "开启画面采集和浮窗提示。识别到工程师身份后，遇到紧急任务时，浮窗会提醒你开图。",
        "手动打开地图" to "让红圈完整显示，看到「工程师红圈已保存」就可以关图。画面被遮挡或停留太短时可能漏记。",
        "按轮回看" to "在「工程师红圈」里选择轮次和记录，查看红圈范围。地图定位失败时，无法标出准确位置。",
    )
    Box(Modifier.fillMaxSize().background(Apple.Background), contentAlignment = Alignment.TopCenter) {
        BoxWithConstraints(Modifier.widthIn(max = 760.dp).fillMaxSize()) {
            val pad = if (maxWidth >= 600.dp) 28.dp else 18.dp
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(horizontal = pad, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                AppleCard {
                    Text("什么时候记", fontSize = 13.sp, color = Apple.Secondary, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(4.dp))
                    Text(guide, fontSize = 14.sp, color = Apple.Label, lineHeight = 20.sp)
                }
                steps.forEachIndexed { index, (title, body) ->
                    AppleCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.width(32.dp).height(32.dp).clip(CircleShape)
                                    .background(Apple.BlueTint),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "${index + 1}",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Apple.Blue,
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Apple.Label)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(body, fontSize = 14.sp, color = Apple.Label, lineHeight = 20.sp)
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}
