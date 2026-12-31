package com.gooseassist.data.llm

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.util.Base64
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.UUID

/** OpenAI 兼容接口配置：默认关闭，由用户自行填写 endpoint/key/model */
data class LlmConfig(
    val endpoint: String = "https://opencode.ai/zen/go/v1",
    val apiKey: String = "",
    /** 视觉/普通文本模型：VLM 与会议总结使用 */
    val model: String = "hy4-flash",
    val enabled: Boolean = false,
    /** 自动视觉识别：开启后定时把游戏画面发给上面的接口（用户明确选择才开启） */
    val vlmEnabled: Boolean = false,
    /** Agent 工具调用模型：需要稳定支持 tools/tool_calls */
    val agentModel: String = "deepseek-v4.1-flash",
)

/** 模型请求的一次工具调用；arguments 是原始的 JSON 字符串。 */
data class LlmToolCall(val id: String, val name: String, val arguments: String)

/** 一轮工具调用：content 可能为空，toolCalls 非空。 */
data class LlmToolTurn(
    val content: String,
    val toolCalls: List<LlmToolCall>,
    val finishReason: String?,
)

object LlmSettings {
    private const val PREF = "llm_settings"
    private lateinit var prefs: SharedPreferences
    lateinit var config: MutableStateFlow<LlmConfig>
        private set

    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        // hy4-flash-free 已从 OpenCode Go 下线；旧配置自动迁移到仍可用的多模态模型。
        val savedModel = prefs.getString("model", "").orEmpty()
        val model = if (savedModel.isBlank() || savedModel == "hy4-flash-free") "hy4-flash" else savedModel
        if (model != savedModel) prefs.edit().putString("model", model).apply()
        val savedAgentModel = prefs.getString("agentModel", "").orEmpty()
        val agentModel = if (savedAgentModel.isBlank() || savedAgentModel == "hy4-flash-free") {
            "deepseek-v4.1-flash"
        } else {
            savedAgentModel
        }
        if (agentModel != savedAgentModel) prefs.edit().putString("agentModel", agentModel).apply()
        config = MutableStateFlow(
            LlmConfig(
                endpoint = prefs.getString("endpoint", "https://opencode.ai/zen/go/v1").orEmpty(),
                apiKey = prefs.getString("key", "").orEmpty(),
                model = model,
                enabled = prefs.getBoolean("enabled", false),
                vlmEnabled = prefs.getBoolean("vlmEnabled", false),
                agentModel = agentModel,
            ),
        )
    }

    fun save(newConfig: LlmConfig) {
        prefs.edit()
            .putString("endpoint", newConfig.endpoint)
            .putString("key", newConfig.apiKey)
            .putString("model", newConfig.model)
            .putString("agentModel", newConfig.agentModel)
            .putBoolean("enabled", newConfig.enabled)
            .putBoolean("vlmEnabled", newConfig.vlmEnabled)
            .apply()
        config.value = newConfig
    }

    val isReady: Boolean
        get() = config.value.enabled && config.value.apiKey.isNotBlank() && config.value.endpoint.isNotBlank()
}

/** 极简 OpenAI 兼容 chat/completions 客户端，不引入 OkHttp 依赖 */
object LlmClient {

    /** OpenCode Go 网关要求每次请求带会话标识，否则 400 MissingSessionID */
    private val sessionId: String = UUID.randomUUID().toString()

    suspend fun chat(config: LlmConfig, system: String, user: String): String = withContext(Dispatchers.IO) {
        post(
            config,
            JSONArray()
                .put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content", user)),
        )
    }

    /** 自动视觉识别：缩放压缩后的 JPEG 以 data URL 发给多模态模型 */
    suspend fun vision(config: LlmConfig, system: String, user: String, bitmap: Bitmap): String =
        withContext(Dispatchers.IO) {
            val small = if (bitmap.width > 640) {
                val scale = 640f / bitmap.width
                Bitmap.createScaledBitmap(
                    bitmap,
                    640,
                    (bitmap.height * scale).toInt().coerceAtLeast(1),
                    true,
                )
            } else bitmap
            val bytes = try {
                ByteArrayOutputStream().use { stream ->
                    small.compress(Bitmap.CompressFormat.JPEG, 60, stream)
                    stream.toByteArray()
                }
            } finally { if (small !== bitmap) small.recycle() }
            val dataUrl = "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
            val userContent = JSONArray()
                .put(JSONObject().put("type", "text").put("text", user))
                .put(
                    JSONObject().put("type", "image_url")
                        .put("image_url", JSONObject().put("url", dataUrl)),
                )
            post(
                config,
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", system))
                    .put(JSONObject().put("role", "user").put("content", userContent)),
            )
        }

    /**
     * Agent 工具调用：OpenAI 兼容 tools/tool_calls 协议。
     * messages 需要由调用方维护完整的 assistant(tool_calls) / tool 往返。
     */
    suspend fun chatWithTools(
        config: LlmConfig,
        messages: JSONArray,
        tools: JSONArray,
        temperature: Double = 0.2,
    ): LlmToolTurn = withContext(Dispatchers.IO) {
        val extra = JSONObject()
            .put("tools", tools)
            .put("tool_choice", "auto")
        parseToolTurn(postRaw(config, messages, extra, temperature, readTimeoutMs = 60_000))
    }

    internal fun parseToolTurn(root: JSONObject): LlmToolTurn {
        val choices = root.optJSONArray("choices")
        if (choices == null || choices.length() == 0) {
            throw IllegalStateException("接口未返回内容：${root.optString("error", root.toString().take(200))}")
        }
        val choice = choices.optJSONObject(0) ?: throw IllegalStateException("接口返回缺少 choice")
        val message = choice.optJSONObject("message") ?: JSONObject()
        val content = message.optString("content").ifBlank {
            when (val reasoning = message.opt("reasoning")) {
                is String -> reasoning
                is JSONObject -> reasoning.optString("text")
                else -> message.optString("reasoning_content")
            }
        }
        val toolCalls = message.optJSONArray("tool_calls")?.let { calls ->
            (0 until calls.length()).mapNotNull { index ->
                val item = calls.optJSONObject(index) ?: return@mapNotNull null
                val function = item.optJSONObject("function") ?: return@mapNotNull null
                val name = function.optString("name")
                if (name.isBlank()) return@mapNotNull null
                LlmToolCall(
                    id = item.optString("id").ifBlank { "call_$index" },
                    name = name,
                    arguments = function.optString("arguments").ifBlank { "{}" },
                )
            }
        }.orEmpty()
        return LlmToolTurn(
            content = content,
            toolCalls = toolCalls,
            finishReason = choice.optString("finish_reason").ifBlank { null },
        )
    }

    private suspend fun post(config: LlmConfig, messages: JSONArray): String {
        val root = postRaw(config, messages)
        val choices = root.optJSONArray("choices")
        if (choices == null || choices.length() == 0) {
            throw IllegalStateException("接口未返回内容：${root.optString("error", root.toString().take(200))}")
        }
        val message = choices.getJSONObject(0).getJSONObject("message")
        // reasoning 模型可能把回答放在 reasoning 字段，content 为空
        val content = message.optString("content").ifBlank {
            when (val reasoning = message.opt("reasoning")) {
                is String -> reasoning
                is JSONObject -> reasoning.optString("text")
                else -> message.optString("reasoning_content")
            }
        }
        return content.ifBlank { throw IllegalStateException("返回内容为空") }
    }

    private suspend fun postRaw(
        config: LlmConfig,
        messages: JSONArray,
        extra: JSONObject? = null,
        temperature: Double = 0.4,
        readTimeoutMs: Int = 30_000,
    ): JSONObject = suspendCancellableCoroutine { continuation ->
        val url = URL(config.endpoint.trimEnd('/') + "/chat/completions")
        val connection = url.openConnection() as HttpURLConnection
        continuation.invokeOnCancellation { connection.disconnect() }
        try {
            if (!continuation.isActive) return@suspendCancellableCoroutine
            connection.requestMethod = "POST"
            connection.connectTimeout = 20_000
            connection.readTimeout = readTimeoutMs
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Authorization", "Bearer ${config.apiKey}")
            connection.setRequestProperty("x-opencode-session", sessionId)
            connection.doOutput = true

            val body = JSONObject()
                .put("model", config.model)
                .put("messages", messages)
                .put("temperature", temperature)
            extra?.keys()?.forEach { key -> body.put(key, extra.get(key)) }

            connection.outputStream.use { it.write(body.toString().toByteArray(StandardCharsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("接口返回 HTTP $code：${response.take(300)}")
            }
            continuation.resume(JSONObject(response))
        } catch (error: Exception) {
            continuation.resumeWithException(error)
        } finally {
            connection.disconnect()
        }
    }
}
