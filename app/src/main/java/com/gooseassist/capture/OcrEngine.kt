package com.gooseassist.capture

import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 中文 OCR：从截屏帧里抓文字，并筛出疑似玩家名。
 * 模型由 ML Kit 随 APK 提供，识别在后台线程执行。
 */
object OcrEngine {

    private val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())

    /** 返回识别出的文本行（按画面从上到下） */
    suspend fun recognize(bitmap: Bitmap): List<String> =
        recognizeWithBoxes(bitmap).map { it.text }

    /** 带坐标版本：玩家名牌的编号在左、名字在右，用坐标把它们配对 */
    suspend fun recognizeWithBoxes(bitmap: Bitmap): List<OcrLine> = withContext(Dispatchers.IO) {
        val image = InputImage.fromBitmap(bitmap, 0)
        val result = Tasks.await(recognizer.process(image))
        result.textBlocks.flatMap { block ->
            block.lines.mapNotNull { line ->
                val text = line.text.trim()
                val box = line.boundingBox ?: return@mapNotNull null
                if (text.isBlank()) null
                else OcrLine(text, box.left, box.top, box.right, box.bottom)
            }
        }
    }

    /** 常见的界面文字，不是玩家名 */
    private val blockedPhrases = listOf(
        "会议", "讨论", "投票", "跳过", "弃票", "放逐", "开局", "结束", "时间",
        "玩家", "身份", "任务", "报告", "尸体", "发现", "确定", "取消", "返回",
        "设置", "公告", "版本", "队伍", "准备", "开始", "等待", "房间", "人数",
        "击杀", "击倒", "中立", "鹅方", "鸭方", "存活", "出局", "胜利", "失败", "平局",
        "继续", "完成", "系统", "网络", "信号", "记住", "禁止", "允许", "所有",
        "本轮", "回合", "第 ", "秒", "分钟", "本局", "退出", "关闭", "提示",
        "名字", "输入", "记录", "最近", "当前", "目标", "详情", "删除", "收起",
        // 公告/弹窗里的常见文案，不是玩家名
        "名单", "监管", "推广", "净网", "行动", "官方", "后台", "数据", "声明",
        "处罚", "恶意", "破坏", "环境", "行为", "进一步", "通过", "未成年人",
        "期)", "使用", "说明", "辅助", "模板", "计时", "悬浮", "游戏", "本局",
    )

    /** 从文本行中筛出疑似玩家名：拆分「编号+昵称」这类混排行，短、非纯数字、不带界面短语 */
    fun filterNames(lines: List<String>): List<String> = lines.asSequence()
        .flatMap { line ->
            val parts = line.split(Regex("[\\s·|，,、:：]+")).filter { it.isNotBlank() }
            if (parts.size > 1) parts.asSequence() else sequenceOf(line)
        }
        // 会议名单格式统一：行首常有序号/项目符号，去掉后再取名字
        .map { it.replace(Regex("^[\\s\\d.、)）·|]+"), "").trim('|', '-', '—', '[', ']', '【', '】', '《', '》', '。', '.', '…') }
        .filter { it.length in 1..8 }
        .filter { line -> line.any { it.isLetter() || isCjk(it) } }
        .filter { line -> !line.all { it.isDigit() } }
        .filter { line -> line.none { it == '<' || it == '>' } }
        .filter { line -> blockedPhrases.none { phrase -> line.contains(phrase) } }
        .distinct()
        .take(24)
        .toList()

    private fun isCjk(c: Char): Boolean = c.code in 0x4E00..0x9FFF || c.code in 0x3400..0x4DBF
}
