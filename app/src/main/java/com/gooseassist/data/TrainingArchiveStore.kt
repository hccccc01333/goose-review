package com.gooseassist.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 训练数据存档：每局结束后把时间轴、各玩家发言转写、结算身份、
 * LLM 复盘分析打包成本地 JSON，供之后训练"识别谎言"的模型使用。
 */
object TrainingArchiveStore {

    fun save(
        context: Context,
        gameId: Long,
        timeline: String,
        speeches: Map<String, List<String>>,
        revealedRoles: Map<String, String>,
        review: String,
    ): File? = runCatching {
        val dir = UserDataFiles(context.filesDir).archives.apply { mkdirs() }
        val json = JSONObject()
            .put("gameId", gameId)
            .put("savedAt", System.currentTimeMillis())
            .put("revealedRoles", JSONObject().apply { revealedRoles.forEach { (k, v) -> put(k, v) } })
            .put("speeches", JSONObject().apply {
                speeches.forEach { (player, lines) ->
                    put(player, JSONArray().apply { lines.forEach { put(it) } })
                }
            })
            .put("timeline", timeline)
            .put("review", review)
        File(dir, "game_$gameId.json").apply { writeText(json.toString()) }
    }.getOrNull()

    fun list(context: Context): List<File> =
        UserDataFiles.locations(UserDataFiles(context.filesDir).archives)
            .flatMap { it.listFiles().orEmpty().toList() }
            .filter { it.isFile && it.extension == "json" }.distinctBy { it.name }
}
