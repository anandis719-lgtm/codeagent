package com.v.agent.domain.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

enum class ApiKind { OPENAI_COMPATIBLE, ANTHROPIC, GEMINI }

@Serializable
data class ApiProfile(
    val id: String,
    val displayName: String,
    val kind: ApiKind,
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val streaming: Boolean = true,
    val systemPrompt: String = "You are a careful Android/Kotlin coding agent. Use tools when available.",
)

data class ChatMessage(
    val id: Long = 0,
    val sessionId: String,
    val role: Role,
    val content: String,
    val toolCalls: List<ToolCall> = emptyList(),
    val toolResults: List<ToolResult> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
) {
    enum class Role { USER, ASSISTANT, SYSTEM, TOOL }
}

@Serializable
data class ToolCall(
    val id: String,
    val name: String,
    val arguments: JsonElement,
)

@Serializable
data class ToolResult(
    val toolCallId: String,
    val name: String,
    val content: String,
    val isError: Boolean = false,
)

@Serializable
data class McpTool(
    val name: String,
    val description: String = "",
    val inputSchema: JsonElement,
)

@Serializable
data class McpResource(
    val uri: String,
    val name: String = "",
    val description: String = "",
    val mimeType: String = "",
)

@Serializable
data class ConnectorSpec(
    val id: String,
    val label: String,
    val type: Type,
    val target: String,
    val enabled: Boolean = true,
) {
    enum class Type { INTENT_ACTION, URL_SCHEME, FILE_PICKER, WEBHOOK }
}

sealed class AgentEvent {
    data class Delta(val text: String) : AgentEvent()
    data class ToolUse(val call: ToolCall) : AgentEvent()
    data class Done(val message: ChatMessage) : AgentEvent()
    data class Error(val message: String) : AgentEvent()
}

data class CommandRequest(
    val command: String,
    val workdir: String? = null,
    val sessionId: String,
)
