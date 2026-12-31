package com.gooseassist.assist

import android.content.Context
import org.json.JSONObject
import java.io.File

/** 从鹅鸭杀本机文件导入的账号标识与游戏版本；不包含对局战绩。 */
data class GgdLocalProfile(
    val accountId: String? = null,
    val gameVersion: String? = null,
)

/**
 * App 自己读不到鹅鸭杀的 Android/data（Android 11+ 限制，开了所有文件访问也不行）。
 * 因此由电脑侧 ADB 脚本读取鹅鸭杀外部文件，把结果写到
 * /sdcard/Android/data/com.gooseassist/files/ggd_profile.json，App 只读这个文件。
 *
 * 只保存账号编号与游戏版本，不碰头像缓存与语音日志，也不修改游戏目录。
 */
object GgdLocalDataStore {
    private const val PREFS = "ggd_local_profile"
    private const val ACCOUNT_KEY = "account_id"
    private const val VERSION_KEY = "game_version"
    private const val IMPORT_FILE = "ggd_profile.json"
    private val ACCOUNT_REGEX = Regex("\\d{6,}")

    fun load(context: Context): GgdLocalProfile {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return GgdLocalProfile(
            accountId = prefs.getString(ACCOUNT_KEY, null)?.takeIf { it.isNotBlank() },
            gameVersion = prefs.getString(VERSION_KEY, null)?.takeIf { it.isNotBlank() },
        )
    }

    /** 读取电脑侧 ADB 脚本写入的导入文件；没有文件或解析失败时保留上次结果。 */
    fun syncFromComputer(context: Context): GgdLocalProfile {
        val file = context.getExternalFilesDir(null)?.let { File(it, IMPORT_FILE) }
        val imported = runCatching {
            file?.takeIf { it.isFile }?.readText()?.let(::parse)
        }.getOrNull() ?: return load(context)
        val current = load(context)
        val merged = GgdLocalProfile(
            accountId = imported.accountId ?: current.accountId,
            gameVersion = imported.gameVersion ?: current.gameVersion,
        )
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().apply {
            merged.accountId?.let { putString(ACCOUNT_KEY, it) }
            merged.gameVersion?.let { putString(VERSION_KEY, it) }
        }.apply()
        return merged
    }

    internal fun parse(text: String): GgdLocalProfile? {
        return runCatching {
            val json = JSONObject(text.trim { it.isWhitespace() || it == '\uFEFF' })
            val accountId = json.optString("accountId")
                .trim()
                .takeIf { ACCOUNT_REGEX.matches(it) }
            val gameVersion = json.optString("gameVersion")
                .trim()
                .takeIf { it.isNotBlank() && it.length <= 64 }
            if (accountId == null && gameVersion == null) null
            else GgdLocalProfile(accountId = accountId, gameVersion = gameVersion)
        }.getOrNull()
    }
}
