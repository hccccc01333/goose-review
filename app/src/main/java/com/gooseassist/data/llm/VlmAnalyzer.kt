package com.gooseassist.data.llm

import android.graphics.Bitmap

/** 自动视觉识别：把游戏画面发给多模态模型，按固定行格式解析场景 */
object VlmAnalyzer {

    private const val SYSTEM =
        "你是《鹅鸭杀》手游画面识别助手。只输出下列行格式的文本，不要解释、不要代码块、不要输出没有的信息。"

    private val USER = """
识别这张游戏截图，按以下格式逐行输出：
区域: <小地图上或画面里的地点名，没有就省略这行>
任务: <任务面板里的任务名，每条一行；没有就省略>
名牌: <头顶编号> <玩家名字> <圆点颜色>，每个玩家一行；没有就省略
红点: <探测员扫描展开的地图上，按房间统计匿名红点，格式「区域 数量」，每条一行；没开扫描就省略>
红点坐标: <每个红点单独一行，格式「区域 x y」，x/y 是地图 0~1000 归一化坐标（左到右、上到下）；没有就省略>
通灵: <通灵者技能给出的「存活 N 死亡 M」，没有就省略>
验尸: <殡仪员验尸结果的「区域 身份名」，如「食堂 警长」；没有就省略>
查验: <侦探查验结果的「编号 红刀/白刀」，如「14 红刀」；没有就省略>
跟踪: <跟踪者箭头目标的「编号 区域」，如「14 食堂」；没有就省略>
红圈: <工程师看到的破坏红圈区域名，如「电机室」；没有就省略>
管道: <工程师进出通风口的区域名，如「食堂」；没有就省略>
报告: <自动报告/会议发起人的编号，如「14」；没有就省略>
目击: <亲眼看到某人击倒他人时，格式「凶手编号 区域」，如「14 食堂」；没有就省略>
击倒: <自己出刀的目标与区域，格式「目标编号 区域」，如「12 武器房」；没有就省略>
身份: <赛后揭示的玩家身份，格式「编号 阵营/角色」，如「12 鹅」；没有就省略>
任务完成: <画面提示任务已完成的名称，如「钓鱼」；没有就省略>
穿墙: <观鸟者透过墙看到的玩家，格式「编号 区域」，如「14 食堂」；没有就省略>
阶段: round / meeting / result / role / matching 之一
例子：
区域: 街道
任务: 钓鱼
名牌: 14 迪士尼在逃 紫
红点: 食堂 3
红点: 通讯间 1
阶段: round
""".trimIndent()

    suspend fun analyze(config: LlmConfig, bitmap: Bitmap): VlmScene? {
        val text = LlmClient.vision(config, SYSTEM, USER, bitmap)
        val scene = VlmSceneParser.parse(text)
        return scene.takeIf {
            it.area != null || it.tasks.isNotEmpty() || it.plates.isNotEmpty() ||
                it.phase != null || it.probeDots.isNotEmpty() || it.probePoints.isNotEmpty() ||
                it.mediumReading != null || it.bodyChecks.isNotEmpty() || it.detectiveChecks.isNotEmpty() ||
                it.tracks.isNotEmpty() || it.sabotages.isNotEmpty() || it.vents.isNotEmpty() ||
                it.report != null || it.witnesses.isNotEmpty() || it.kills.isNotEmpty() ||
                it.identities.isNotEmpty() || it.taskDone.isNotEmpty() || it.wallSights.isNotEmpty()
        }
    }
}
