package com.gooseassist.assist

import android.content.Context
import java.io.File

/**
 * 本人游戏昵称的持久化。
 *
 * OCR 第一次从大厅档案区读出自名后写入本地；之后不要求每次进游戏都重新识别。
 * 旧版本只把昵称放在 AssistRuntime 内存里，App 重启后就会丢。
 */
object SelfIdentityStore {
    private const val PREFS = "self_identity"
    private const val NAME_KEY = "self_name"
    private const val SCAN_KEY = "legacy_scan_v1"

    fun load(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(NAME_KEY, null)
            ?.trim()
            ?.takeIf { it.length in 2..32 }

    fun save(context: Context, name: String?) {
        val clean = name?.trim()?.takeIf { it.length in 2..32 } ?: return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(NAME_KEY, clean).apply()
    }

    /**
     * 旧版本把画面自名写在 debug_sessions 的屏幕帧里。升级后补读一次，
     * 这样没有重新开一局也能恢复本人昵称。
     */
    fun recoverFromDebugSessionsOnce(context: Context): String? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(SCAN_KEY, false)) return load(context)
        val root = File(context.filesDir, "debug_sessions")
        var found: String? = null
        runCatching {
            root.listFiles()?.sortedByDescending { it.lastModified() }?.forEach { session ->
                if (found != null) return@forEach
                val frames = File(session, "frames.jsonl")
                if (!frames.isFile) return@forEach
                runCatching {
                    frames.useLines { lines ->
                        for (line in lines) {
                            if (!line.contains("\"selfName\"")) continue
                            val name = runCatching { org.json.JSONObject(line).optString("selfName") }
                                .getOrNull()
                                ?.trim()
                                ?.takeIf { it.length in 2..32 && it != "null" }
                            if (name != null) {
                                found = name
                                break
                            }
                        }
                    }
                }
            }
        }
        prefs.edit().putBoolean(SCAN_KEY, true).apply()
        found?.let { save(context, it) }
        return found
    }
}
