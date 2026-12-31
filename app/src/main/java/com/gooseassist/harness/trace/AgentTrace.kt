package com.gooseassist.harness.trace

import com.gooseassist.harness.runtime.AgentAnswer
import com.gooseassist.harness.session.AgentSessionContext
import java.io.File
import org.json.JSONObject

/** Agent 执行轨迹：每次提问一份本地 JSONL，便于复盘 Agent 为什么这样回答。 */
interface AgentTraceSink {
    fun start(question: String, context: AgentSessionContext, model: String): String
    fun record(traceId: String, event: String, payload: JSONObject = JSONObject())
    fun finish(traceId: String, answer: AgentAnswer)
}

object NoopAgentTraceSink : AgentTraceSink {
    override fun start(question: String, context: AgentSessionContext, model: String): String = "trace_disabled"
    override fun record(traceId: String, event: String, payload: JSONObject) = Unit
    override fun finish(traceId: String, answer: AgentAnswer) = Unit
}

class FileAgentTraceSink(private val directory: File) : AgentTraceSink {

    override fun start(question: String, context: AgentSessionContext, model: String): String {
        val traceId = "trace_${System.currentTimeMillis()}_${(100..999).random()}"
        write(
            traceId,
            "start",
            JSONObject()
                .put("question", question)
                .put("model", model)
                .put("gameId", context.gameId ?: JSONObject.NULL)
                .put("phase", context.phase)
                .put("rounds", context.rounds.joinToString(","))
                .put("latestRound", context.latestRound ?: JSONObject.NULL)
                .put("roleId", context.roleId ?: JSONObject.NULL)
                .put("eventCount", context.eventCount)
                .put("worldRevision", context.worldRevision ?: JSONObject.NULL)
                .put("routePointCount", context.routePointCount)
                .put("source", context.source),
        )
        return traceId
    }

    override fun record(traceId: String, event: String, payload: JSONObject) {
        write(traceId, event, payload)
    }

    override fun finish(traceId: String, answer: AgentAnswer) {
        write(
            traceId,
            "answer",
            JSONObject()
                .put("text", answer.text)
                .put("grounded", answer.grounded)
                .put("refused", answer.refused)
                .put("steps", answer.steps)
                .put("latencyMs", answer.latencyMs)
                .put("evidence", answer.evidence.size)
                .put("error", answer.error ?: ""),
        )
    }

    @Synchronized
    private fun write(traceId: String, event: String, data: JSONObject) {
        runCatching {
            directory.mkdirs()
            val line = JSONObject()
                .put("ts", System.currentTimeMillis())
                .put("traceId", traceId)
                .put("event", event)
                .put("data", data)
            File(directory, "$traceId.jsonl").appendText(line.toString() + "\n")
        }
    }
}
