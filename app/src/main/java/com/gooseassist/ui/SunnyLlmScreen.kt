package com.gooseassist.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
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

@Composable
internal fun SunnyLlmSettingsScreen(onBack: () -> Unit) {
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

    SunnyBackdrop {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth >= 760.dp
                LazyColumn(
                    modifier = Modifier.widthIn(max = if (wide) 760.dp else 480.dp).fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = if (wide) 30.dp else 24.dp, vertical = if (wide) 14.dp else 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item {
                        Column {
                            Text("CLUB AI", fontSize = 12.sp, fontWeight = FontWeight.Black, letterSpacing = .6.sp, fontFamily = Sunny.Grotesk, color = Sunny.Ink)
                            Text("AI 设置", fontSize = 44.sp, lineHeight = 48.sp, fontWeight = FontWeight.Black, letterSpacing = (-1.5).sp, color = Sunny.Ink, modifier = Modifier.padding(top = 3.dp))
                            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                Text("本机保存", fontSize = 8.5.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Blue, modifier = Modifier.clip(RoundedCornerShape(50)).background(Sunny.BlueSoft).padding(horizontal = 9.dp, vertical = 4.dp))
                                Text("接口地址与密钥只保存在本机", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted)
                            }
                        }
                    }
                    item {
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Sunny.Card).padding(14.dp)) {
                            Text("隐私边界", fontSize = 13.sp, fontWeight = FontWeight.Black, color = Sunny.Ink)
                            Text(
                                "Agent 只发送问题与本局结构化记录（路线、事件），不发送画面与音频。开启「自动视觉识别」后，会每 3 秒把缩放压缩后的游戏画面发到你填写的接口，用于识别区域/任务/名牌/阶段；本地 OCR 仍是主链路。接口地址与密钥只保存在本机。",
                                fontSize = 9.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, color = Sunny.Muted, modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SunnySmallButton("填入 OpenCodeGo 配置") {
                                endpoint = "https://opencode.ai/zen/go/v1"
                                model = "hy4-flash"
                                agentModel = "deepseek-v4.1-flash"
                            }
                            SunnySmallButton("获取 API Key") {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://opencode.ai/auth")))
                                }.onFailure { Toast.makeText(context, "无法打开浏览器", Toast.LENGTH_SHORT).show() }
                            }
                        }
                    }
                    item {
                        Text("套餐用户请到 opencode.ai/auth 生成 API Key 并粘贴到下面；本机 ZCode 登录态不是 API Key。", fontSize = 8.5.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted)
                    }
                    item {
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Sunny.Card).padding(14.dp)) {
                            SunnyField("接口地址（OpenAI 兼容）", endpoint, { endpoint = it }, "https://opencode.ai/zen/go/v1")
                            Spacer(Modifier.height(11.dp))
                            SunnyField("API Key", apiKey, { apiKey = it }, "粘贴你的 API Key", password = true, showText = showKey, onToggle = { showKey = !showKey })
                            Spacer(Modifier.height(11.dp))
                            SunnyField("视觉/文本模型（VLM）", model, { model = it }, "hy4-flash", supporting = "每 3 秒的自动视觉识别和会议总结使用这个模型")
                            Spacer(Modifier.height(11.dp))
                            SunnyField("Agent 模型（工具调用）", agentModel, { agentModel = it }, "deepseek-v4.1-flash", supporting = "必须支持 OpenAI tools/tool_calls；回答本局问题时使用")
                        }
                    }
                    item {
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Sunny.Card).padding(horizontal = 14.dp, vertical = 4.dp)) {
                            SunnySwitchRow("启用云端 LLM 分析", "允许 Agent 使用上面的接口", enabled) { enabled = it }
                            HorizontalDivider(color = Sunny.Line, thickness = .5.dp)
                            SunnySwitchRow("自动视觉识别（上传画面）", "每 3 秒发送一帧到上面的接口", vlmEnabled) { vlmEnabled = it }
                        }
                    }
                    item {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Surface(
                                onClick = {
                                    LlmSettings.save(LlmConfig(endpoint = endpoint.trim(), apiKey = apiKey.trim(), model = model.trim(), enabled = enabled, vlmEnabled = vlmEnabled, agentModel = agentModel.trim()))
                                    Toast.makeText(context, "已保存（仅本机）", Toast.LENGTH_SHORT).show()
                                },
                                shape = RoundedCornerShape(18.dp), color = Sunny.Ink, contentColor = Color.White, modifier = Modifier.weight(1f).height(48.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) { Text("保存", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold) }
                            }
                            Surface(
                                onClick = {
                                    testing = true
                                    testResult = "连接中…"
                                    scope.launch {
                                        val cfg = LlmConfig(endpoint = endpoint.trim(), apiKey = apiKey.trim(), model = model.trim(), enabled = enabled, vlmEnabled = vlmEnabled, agentModel = agentModel.trim())
                                        val result = runCatching { LlmClient.chat(cfg, "你是测试助手", "只回复两个字：正常") }
                                        testResult = result.getOrElse { "失败：${it.message}" }
                                        testing = false
                                    }
                                },
                                enabled = !testing && apiKey.isNotBlank(),
                                shape = RoundedCornerShape(18.dp), color = Sunny.BlueSoft, contentColor = Sunny.Blue, modifier = Modifier.weight(1f).height(48.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) { Text(if (testing) "测试中…" else "测试连接", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold) }
                            }
                        }
                    }
                    if (testResult.isNotBlank()) {
                        item {
                            Text(testResult, fontSize = 9.5.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, color = Sunny.Ink, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Sunny.Card).padding(14.dp))
                        }
                    }
                    item { Spacer(Modifier.height(10.dp)) }
                }
            }
        }
    }
}

@Composable
private fun SunnySmallButton(label: String, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(19.dp), color = Sunny.Card, shadowElevation = 2.dp) {
        Text(label, fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Blue, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
    }
}

@Composable
private fun SunnyField(
    label: String, value: String, onChange: (String) -> Unit, placeholder: String,
    supporting: String? = null, password: Boolean = false, showText: Boolean = true, onToggle: (() -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, fontSize = 8.5.sp, fontWeight = FontWeight.Bold, color = Sunny.Muted)
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(15.dp)).background(Sunny.Bg).padding(horizontal = 11.dp), contentAlignment = Alignment.CenterStart) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Text(placeholder, fontSize = 12.sp, color = Color(0xFF98A2B6))
                    BasicTextField(
                        value = value, onValueChange = onChange, singleLine = true,
                        textStyle = TextStyle(color = Sunny.Ink, fontSize = 12.sp), cursorBrush = SolidColor(Sunny.Blue),
                        visualTransformation = if (password && !showText) PasswordVisualTransformation() else VisualTransformation.None,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (onToggle != null) Text(if (showText) "隐藏" else "显示", fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Blue, modifier = Modifier.clickable { onToggle() })
            }
        }
        if (!supporting.isNullOrBlank()) Text(supporting, fontSize = 8.sp, lineHeight = 11.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 3.dp))
    }
}

@Composable
private fun SunnySwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Ink)
            Text(subtitle, fontSize = 8.5.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 2.dp))
        }
        Switch(checked = checked, onCheckedChange = onChange, colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White, checkedTrackColor = Sunny.Blue,
            uncheckedThumbColor = Color.White, uncheckedTrackColor = Color(0xFFE4EAF7), uncheckedBorderColor = Color(0xFFD0D8E8),
        ))
    }
}
