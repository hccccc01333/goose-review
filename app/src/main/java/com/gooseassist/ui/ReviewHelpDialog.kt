package com.gooseassist.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.gooseassist.BuildConfig

internal enum class ReviewHelp { Guide, Privacy, Feedback }

@Composable
internal fun FirstReviewGuide(onExit: () -> Unit): Boolean {
    val context = LocalContext.current
    val settings = remember { context.getSharedPreferences("review_welcome", Context.MODE_PRIVATE) }
    var pending by remember { mutableStateOf(!settings.getBoolean("guide_v2", false)) }
    if (pending) {
        Box(Modifier.fillMaxSize().background(Sunny.Bg))
        ReviewHelpDialog(ReviewHelp.Guide, onClose = onExit, enter = {
            settings.edit().putBoolean("guide_v2", true).apply()
            pending = false
        })
    }
    return pending
}

private val BodyInk = Color(0xFF46526B)

@Composable
internal fun ReviewHelpDialog(initial: ReviewHelp, onClose: () -> Unit, enter: (() -> Unit)? = null) {
    var page by rememberSaveable(initial) { mutableStateOf(initial) }
    val nested = page != initial
    val back: () -> Unit = { if (nested) page = initial else onClose() }
    // Cap the window itself: some Android 15 tablets include the gesture inset in dialog height.
    val maxHeight = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * .86f).dp
    Dialog(onDismissRequest = back, properties = DialogProperties(
        usePlatformDefaultWidth = false, dismissOnClickOutside = enter == null
    )) {
        Surface(Modifier.padding(horizontal = 14.dp).widthIn(max = 532.dp).heightIn(max = maxHeight).fillMaxWidth().imePadding(),
            shape = RoundedCornerShape(26.dp), color = Sunny.Card) {
            key(page) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val guide = page == ReviewHelp.Guide
                    val first = guide && enter != null
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("对局手记", color = Sunny.Blue, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f))
                        Text(BuildConfig.VERSION_NAME, fontFamily = Sunny.Grotesk, color = BodyInk,
                            fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    Text(when(page) {
                        ReviewHelp.Guide -> if (first) "开始你的第一局复盘" else "使用指南"
                        ReviewHelp.Privacy -> "隐私与数据"
                        ReviewHelp.Feedback -> "问题反馈"
                    }, fontSize = 24.sp, lineHeight = 32.sp, color = Sunny.Ink, fontWeight = FontWeight.Black)
                    when(page) {
                        ReviewHelp.Guide -> {
                            Note("01", "开局前，点「启动记录」", "先征得参与者同意。每局单独授权，建议只共享游戏窗口。切回横屏游戏后自动识别。")
                            Note("02", "结算时，稍等名单出现", "名单稳定后自动保存。提前退局时，在通知栏或首页点「结束记录」。每次最多记录 90 分钟。")
                            Note("03", "赛后，在「战绩」里回看", "点时间线看关键画面，点号码修正身份。已有录像或截图也可以直接导入，无需共享屏幕。")
                            Tip("非官方社区版，默认使用本地文字识别，不提供精确路线或语音转写。请只处理有权使用的画面，赛后核对。")
                            OutlinedButton(onClick = { page = ReviewHelp.Privacy }, modifier = Modifier.fillMaxWidth()) {
                                Text("隐私与数据", color = Sunny.Blue)
                            }
                        }
                        ReviewHelp.Privacy -> {
                            Note("01", "屏幕共享和通知", "只在你启动记录并确认系统授权后读取画面。共享全屏可能截到聊天和通知，建议只选游戏窗口。通知用于查看状态和结束记录，拒绝后仍可从首页停止。")
                            Note("02", "会保存什么", "在本机识别并保存关键截图、游戏昵称、号码、身份、位置、技能与会议事件。不会录制整段视频。导入只读取你选择的文件，保留访问引用供回看，原件移动后可能打不开。")
                            if(com.gooseassist.BuildConfig.HAS_SPEECH && com.gooseassist.BuildConfig.HAS_VISION) Note("03", "会议转写可选", "默认只从画面识别轮麦。请征得参与者同意后再开启转写并授权录音。会议期间可选择游戏内音或麦克风，后者会收到环境音。语音在本机处理，保存转写文字，不保存原始录音。可随时关闭，结束本局后自动关闭。")
                            else Note("03", "声音", "本构建不请求录音权限，会议仅识别画面文字。")
                            Note("04", "存储与清除", "本应用没有联网权限。记录保存在应用专属空间，跨版本更新时保留。要清除全部本机记录，可在系统应用设置中清除本应用数据，此操作无法撤销，不影响你导入的外部原件。")
                            Note("05", "分享和反馈", "反馈只包含预览文字。复制后文字进入系统剪贴板，分享时由你选择接收方。另行分享复盘卡片时，请先遮挡他人信息。请勿在公开反馈中附带私人信息。")
                        }
                        ReviewHelp.Feedback -> FeedbackForm()
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        if (first) TextButton(onClick = onClose, modifier = Modifier.weight(1f)) {
                            Text("暂不使用", color = BodyInk)
                        }
                        Button(onClick = if (first) requireNotNull(enter) else back,
                            modifier = Modifier.weight(1.6f).heightIn(min = 48.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Sunny.Blue, contentColor = Color.White)) {
                            Text(if (first) "进入复盘" else if (nested) "返回指南" else "关闭", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Note(index: String, title: String, body: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(34.dp).background(Sunny.BlueSoft, RoundedCornerShape(11.dp)),
            contentAlignment = Alignment.Center) {
            Text(index, fontFamily = Sunny.Grotesk, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Sunny.Blue)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontSize = 16.sp, lineHeight = 22.sp, color = Sunny.Ink, fontWeight = FontWeight.Bold)
            Text(body, fontSize = 14.sp, lineHeight = 21.sp, color = BodyInk)
        }
    }
}

@Composable
private fun Tip(body: String) {
    Text(body, fontSize = 14.sp, lineHeight = 21.sp, color = BodyInk,
        modifier = Modifier.fillMaxWidth().background(Sunny.Bg, RoundedCornerShape(14.dp)).padding(14.dp))
}

@Composable
private fun FeedbackForm() {
    val context = LocalContext.current
    var description by rememberSaveable { mutableStateOf("") }
    var device by rememberSaveable { mutableStateOf(false) }
    val preview = feedbackText(BuildConfig.VERSION_NAME, description,
        if (device) "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}" else null)
    Text("请写下操作步骤、实际结果和期望结果。不要填写昵称、账号或他人发言。", color = BodyInk,
        fontSize = 14.sp, lineHeight = 21.sp)
    OutlinedTextField(value = description, onValueChange = { if (it.length <= 500) description = it },
        modifier = Modifier.fillMaxWidth(), label = { Text("遇到了什么问题？") },
        placeholder = { Text("比如，结算后打开战绩，找不到刚才那局。") },
        supportingText = { Text("${description.length} / 500") }, minLines = 3, maxLines = 5)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = device, onCheckedChange = { device = it })
        Text("附上设备型号和 Android 版本", color = Sunny.Ink, fontSize = 14.sp)
    }
    Text("发送前预览", fontWeight = FontWeight.Bold, color = Sunny.Ink)
    Tip(preview)
    Text("只分享上面的文字。请先去掉玩家昵称、账号及其他私人信息。", fontSize = 13.sp,
        lineHeight = 19.sp, color = BodyInk)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(onClick = {
            context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("问题反馈", preview))
            Toast.makeText(context, "已复制，尚未发送", Toast.LENGTH_SHORT).show()
        }, enabled = description.isNotBlank(), modifier = Modifier.weight(1f)) { Text("复制反馈") }
        Button(onClick = {
            val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, preview) }
            runCatching { context.startActivity(Intent.createChooser(send, "分享反馈")) }
                .onFailure { Toast.makeText(context, "无法分享，请复制反馈", Toast.LENGTH_SHORT).show() }
        }, enabled = description.isNotBlank(), modifier = Modifier.weight(1f)) { Text("分享文字") }
    }
}
