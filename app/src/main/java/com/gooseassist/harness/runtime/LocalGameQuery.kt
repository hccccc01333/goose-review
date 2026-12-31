package com.gooseassist.harness.runtime

import com.gooseassist.harness.session.AgentSessionContext
import com.gooseassist.harness.tools.ToolRegistry
import com.gooseassist.harness.trace.AgentTraceSink
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

/** Game packs supply descriptors; the harness executes them without a model. */
data class LocalGameQuery(val id: String, val title: String, val tool: String, val arguments: String = "{}") {
    fun argumentsFor(context: AgentSessionContext): JSONObject = JSONObject(arguments).apply {
        if (!has("round")) context.latestRound?.let { put("round", it) }
    }
    fun roundFor(context: AgentSessionContext): Int? =
        (argumentsFor(context).opt("round") as? Number)?.toInt()?.takeIf { it > 0 }
}

object LocalGameQueryRunner {
    suspend fun run(query: LocalGameQuery, context: AgentSessionContext, tools: ToolRegistry,
                    trace: AgentTraceSink): AgentAnswer {
        val started = System.nanoTime()
        val traceId = trace.start(query.title, context, "local")
        val tool = requireNotNull(tools.get(query.tool)) { "此游戏尚未提供这个工具。" }
        currentCoroutineContext().ensureActive()
        val args = query.argumentsFor(context)
        val result = tool.execute(args)
        currentCoroutineContext().ensureActive()
        trace.record(traceId, "tool", JSONObject().put("name", query.tool).put("ok", result.ok)
            .put("empty", result.empty).put("facts", result.facts.size))
        val facts = result.facts.take(24)
        val answer = AgentAnswer(
            text = buildString {
                append(result.summary)
                facts.forEach { append("\n\n${it.source.label} · ${it.statement}") }
                if (result.facts.size > facts.size) append("\n\n这里显示前24条，请在对应记录中查看完整证据。")
                if (result.empty) append("\n\n没有查到记录，不代表事件没有发生。")
            }, grounded = result.ok && !result.empty, refused = false,
            evidence = listOf(AgentEvidence(result.toolName, result.summary, result.facts.size, result.empty, result.ok)),
            steps = 1, latencyMs = (System.nanoTime() - started) / 1_000_000,
            traceId = traceId, model = "local", error = result.error,
        )
        trace.finish(traceId, answer)
        return answer
    }
}
