package com.gooseassist.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gooseassist.data.llm.LlmClient
import com.gooseassist.data.llm.LlmConfig
import com.gooseassist.data.llm.LlmSettings
import kotlinx.coroutines.launch

/** LLM 接口设置：用户自填 OpenAI 兼容 endpoint/key/model，默认关闭 */
@Composable
fun LlmSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val initial by LlmSettings.config.collectAsStateWithLifecycle()
    var endpoint by remember { mutableStateOf(initial.endpoint) }
    var apiKey by remember { mutableStateOf(initial.apiKey) }
    var showKey by remember { mutableStateOf(false) }
    var model by remember { mutableStateOf(initial.model) }
    var agentModel by remember { mutableStateOf(initial.agentModel) }
    var enabled by remember { mutableStateOf(initial.enabled) }
    var vlmEnabled by remember { mutableStateOf(initial.vlmEnabled) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf("") }

    Box(Modifier.fillMaxSize().background(Apple.Background), contentAlignment = Alignment.TopCenter) {
        BoxWithConstraints(Modifier.widthIn(max = 760.dp).fillMaxSize()) {
            val pad = if (maxWidth >= 600.dp) 28.dp else 18.dp
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = pad, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item {
                    AppleCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.height(32.dp).clip(RoundedCornerShape(9.dp)).background(Apple.BlueTint).padding(horizontal = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("本机保存", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Apple.Blue)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text("隐私边界", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Apple.Label)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Agent 只发送问题与本局结构化记录（路线、事件），不发送画面与音频。" +
                                "开启「自动视觉识别」后，会每 3 秒把缩放压缩后的游戏画面发到你填写的接口，" +
                                "用于识别区域/任务/名牌/阶段；本地 OCR 仍是主链路。接口地址与密钥只保存在本机。",
                            fontSize = 13.sp,
                            color = Apple.Secondary,
                            lineHeight = 18.sp,
                        )
                    }
                }

                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ApplePillButton(
                            text = "填入 OpenCodeGo 配置",
                            onClick = {
                                endpoint = "https://opencode.ai/zen/go/v1"
                                model = "hy4-flash"
                                agentModel = "deepseek-v4.1-flash"
                            },
                        )
                        ApplePillButton(
                            text = "获取 API Key",
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse("https://opencode.ai/auth")),
                                    )
                                }.onFailure {
                                    Toast.makeText(context, "无法打开浏览器", Toast.LENGTH_SHORT).show()
                                }
                            },
                        )
                    }
                }

                item {
                    Text(
                        "套餐用户请到 opencode.ai/auth 生成 API Key 并粘贴到下面；本机 ZCode 登录态不是 API Key。",
                        fontSize = 12.sp,
                        color = Apple.Secondary,
                        lineHeight = 17.sp,
                    )
                }

                item {
                    AppleCard {
                        AppleFormField(
                            label = "接口地址（OpenAI 兼容）",
                            value = endpoint,
                            onChange = { endpoint = it },
                            placeholder = "https://opencode.ai/zen/go/v1",
                        )
                        Spacer(Modifier.height(14.dp))
                        AppleFormField(
                            label = "API Key",
                            value = apiKey,
                            onChange = { apiKey = it },
                            placeholder = "粘贴你的 API Key",
                            password = true,
                            showText = showKey,
                            onToggleVisibility = { showKey = !showKey },
                        )
                        Spacer(Modifier.height(14.dp))
                        AppleFormField(
                            label = "视觉/文本模型（VLM）",
                            value = model,
                            onChange = { model = it },
                            placeholder = "hy4-flash",
                            supporting = "每 3 秒的自动视觉识别和会议总结使用这个模型",
                        )
                        Spacer(Modifier.height(14.dp))
                        AppleFormField(
                            label = "Agent 模型（工具调用）",
                            value = agentModel,
                            onChange = { agentModel = it },
                            placeholder = "deepseek-v4.1-flash",
                            supporting = "必须支持 OpenAI tools/tool_calls；回答本局问题时使用",
                        )
                    }
                }

                item {
                    AppleCard(padding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
                        AppleSwitchRow(
                            title = "启用云端 LLM 分析",
                            subtitle = "允许 Agent 使用上面的接口",
                            checked = enabled,
                            onChange = { enabled = it },
                        )
                        androidx.compose.material3.HorizontalDivider(color = Apple.Separator, thickness = 0.5.dp)
                        AppleSwitchRow(
                            title = "自动视觉识别（上传画面）",
                            subtitle = "每 3 秒发送一帧到上面的接口",
                            checked = vlmEnabled,
                            onChange = { vlmEnabled = it },
                        )
                    }
                }

                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Surface(
                            onClick = {
                                LlmSettings.save(
                                    LlmConfig(
                                        endpoint = endpoint.trim(),
                                        apiKey = apiKey.trim(),
                                        model = model.trim(),
                                        enabled = enabled,
                                        vlmEnabled = vlmEnabled,
                                        agentModel = agentModel.trim(),
                                    ),
                                )
                                Toast.makeText(context, "已保存（仅本机）", Toast.LENGTH_SHORT).show()
                            },
                            shape = RoundedCornerShape(14.dp),
                            color = Apple.Blue,
                            contentColor = Color.White,
                            modifier = Modifier.weight(1f).height(48.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text("保存", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Surface(
                            onClick = {
                                testing = true
                                testResult = "连接中…"
                                scope.launch {
                                    val cfg = LlmConfig(
                                        endpoint = endpoint.trim(),
                                        apiKey = apiKey.trim(),
                                        model = model.trim(),
                                        enabled = enabled,
                                        vlmEnabled = vlmEnabled,
                                        agentModel = agentModel.trim(),
                                    )
                                    val result = runCatching {
                                        LlmClient.chat(cfg, "你是测试助手", "只回复两个字：正常")
                                    }
                                    testResult = result.getOrElse { "失败：${it.message}" }
                                    testing = false
                                }
                            },
                            enabled = !testing && apiKey.isNotBlank(),
                            shape = RoundedCornerShape(14.dp),
                            color = Apple.BlueTint,
                            contentColor = Apple.Blue,
                            modifier = Modifier.weight(1f).height(48.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    if (testing) "测试中…" else "测试连接",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }

                if (testResult.isNotBlank()) {
                    item {
                        AppleCard {
                            Text(testResult, fontSize = 13.sp, color = Apple.Label, lineHeight = 19.sp)
                        }
                    }
                }
                item { Spacer(Modifier.height(8.dp)) }
            }
        }
    }
}

@Composable
private fun AppleFormField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    supporting: String? = null,
    password: Boolean = false,
    showText: Boolean = true,
    onToggleVisibility: (() -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, fontSize = 12.sp, color = Apple.Secondary, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(6.dp))
        Surface(shape = RoundedCornerShape(14.dp), color = Apple.Fill, modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) {
                        Text(placeholder, fontSize = 15.sp, color = Apple.Tertiary)
                    }
                    BasicTextField(
                        value = value,
                        onValueChange = onChange,
                        singleLine = true,
                        textStyle = TextStyle(color = Apple.Label, fontSize = 15.sp),
                        cursorBrush = SolidColor(Apple.Blue),
                        visualTransformation = if (password && !showText) PasswordVisualTransformation() else VisualTransformation.None,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (onToggleVisibility != null) {
                    Text(
                        if (showText) "隐藏" else "显示",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = Apple.Blue,
                        modifier = Modifier.clickable { onToggleVisibility() },
                    )
                }
            }
        }
        if (!supporting.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(supporting, fontSize = 11.sp, color = Apple.Secondary, lineHeight = 15.sp)
        }
    }
}

@Composable
private fun AppleSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, color = Apple.Label, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, fontSize = 12.sp, color = Apple.Secondary)
        }
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = Apple.Green,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = Color(0xFFE5E5EA),
                uncheckedBorderColor = Color(0xFFD1D1D6),
            ),
        )
    }
}
