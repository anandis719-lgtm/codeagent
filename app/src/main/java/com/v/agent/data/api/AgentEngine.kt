package com.v.agent.data.api

import com.v.agent.data.mcp.McpClient
import com.v.agent.data.connector.ConnectorManager
import com.v.agent.data.termux.CommandSafety
import com.v.agent.data.termux.TermuxBridge
import com.v.agent.domain.model.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Core agent loop: sends conversation + MCP tools to the LLM, executes tool calls
 * (MCP tools or Termux commands) and feeds outputs back until the model finishes.
 */
class AgentEngine(
    private val llm: LlmClient,
    private val mcp: McpClient,
    private val termux: TermuxBridge,
    private val connectors: ConnectorManager,
) {
    suspend fun run(
        sessionId: String,
        history: List<ChatMessage>,
        onToolRequest: suspend (ToolCall) -> Boolean,
        onDelta: (String) -> Unit,
    ): ChatMessage {
        var working = history
        repeat(MAX_TURNS) {
            val tools = runCatching { mcp.listTools() }.getOrDefault(emptyList())
                .plus(termux.toolDefinitions())
                .plus(connectors.toolDefinitions())
            var assistantText = ""
            var calls = listOf<ToolCall>()
            llm.stream(working, tools).collect { event ->
                when (event) {
                    is AgentEvent.Delta -> { assistantText += event.text; onDelta(event.text) }
                    is AgentEvent.ToolUse -> calls = calls + event.call
                    is AgentEvent.Error -> throw RuntimeException(event.message)
                    is AgentEvent.Done -> {}
                }
            }
            if (calls.isEmpty()) {
                return ChatMessage(sessionId = sessionId, role = ChatMessage.Role.ASSISTANT, content = assistantText)
            }
            val assistantMsg = ChatMessage(sessionId = sessionId, role = ChatMessage.Role.ASSISTANT, content = assistantText, toolCalls = calls)
            val results = mutableListOf<ToolResult>()
            calls.forEach { call ->
                val approved = onToolRequest(call)
                val output = if (!approved) "User denied the tool call." else execute(call)
                results += ToolResult(call.id, call.name, output, isError = output.startsWith("ERROR"))
            }
            working = working + assistantMsg + ChatMessage(
                sessionId = sessionId, role = ChatMessage.Role.TOOL, content = "", toolResults = results
            )
        }
        return ChatMessage(sessionId = sessionId, role = ChatMessage.Role.ASSISTANT, content = "Stopped: max tool turns reached.")
    }

    private suspend fun execute(call: ToolCall): String {
        return when (call.name) {
            TermuxBridge.TOOL_NAME -> {
                val cmd = (call.arguments as? JsonObject)?.get("command")?.jsonPrimitive?.content.orEmpty()
                val workdir = (call.arguments as? JsonObject)?.get("workdir")?.jsonPrimitive?.content
                when (val verdict = CommandSafety.check(cmd)) {
                    is CommandSafety.Verdict.Blocked -> "ERROR: blocked command — ${verdict.reason}"
                    is CommandSafety.Verdict.Allowed -> termux.awaitCommand(cmd, workdir)
                }
            }
            else -> {
                if (connectors.resolveToolName(call.name) != null) connectors.callFromAgent(call.name, call.arguments)
                else mcp.callTool(call.name, call.arguments)
            }
        }
    }

    private companion object { const val MAX_TURNS = 8 }
}
