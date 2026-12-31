package com.gooseassist.harness.runtime

import com.gooseassist.data.llm.LlmClient
import com.gooseassist.data.llm.LlmConfig
import com.gooseassist.data.llm.LlmToolTurn
import org.json.JSONArray

/** Runtime 只依赖这个接口，测试可注入假模型。 */
interface ToolCallingModel {
    val name: String
    suspend fun complete(messages: JSONArray, toolsJson: JSONArray): LlmToolTurn
}

class OpenAiToolCallingModel(private val config: () -> LlmConfig) : ToolCallingModel {
    override val name: String get() = config().agentModel

    override suspend fun complete(messages: JSONArray, toolsJson: JSONArray): LlmToolTurn {
        val current = config()
        return LlmClient.chatWithTools(current.copy(model = current.agentModel), messages, toolsJson)
    }
}
