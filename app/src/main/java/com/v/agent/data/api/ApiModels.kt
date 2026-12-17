package com.v.agent.data.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/* ---------- OpenAI-compatible wire models ---------- */
@Serializable
data class OaiRequest(
    val model: String,
    val messages: List<OaiMessage>,
    val stream: Boolean = false,
    val tools: List<OaiTool>? = null,
    @SerialName("tool_choice") val toolChoice: String? = null,
)

@Serializable
data class OaiMessage(
    val role: String,
    val content: String? = null,
    val name: String? = null,
    @SerialName("tool_calls") val toolCalls: List<OaiToolCall>? = null,
    @SerialName("tool_call_id") val toolCallId: String? = null,
)

@Serializable
data class OaiTool(
    val type: String = "function",
    val function: OaiFunction,
)

@Serializable
data class OaiFunction(
    val name: String,
    val description: String = "",
    val parameters: JsonElement,
)

@Serializable
data class OaiToolCall(
    val id: String,
    val type: String = "function",
    val function: OaiToolCallFunction,
)

@Serializable
data class OaiToolCallFunction(
    val name: String,
    val arguments: String,
)

@Serializable
data class OaiChunk(
    val id: String? = null,
    val choices: List<OaiChoice>? = null,
)

@Serializable
data class OaiChoice(
    val index: Int = 0,
    val delta: OaiDelta? = null,
    @SerialName("finish_reason") val finishReason: String? = null,
)

@Serializable
data class OaiDelta(
    val role: String? = null,
    val content: String? = null,
    @SerialName("tool_calls") val toolCalls: List<OaiDeltaToolCall>? = null,
)

@Serializable
data class OaiDeltaToolCall(
    val index: Int = 0,
    val id: String? = null,
    val function: OaiDeltaFunction? = null,
)

@Serializable
data class OaiDeltaFunction(
    val name: String? = null,
    val arguments: String? = null,
)

/* ---------- Anthropic wire models ---------- */
@Serializable
data class AnthropicRequest(
    val model: String,
    val messages: List<AnthropicMessage>,
    val system: String? = null,
    @SerialName("max_tokens") val maxTokens: Int = 4096,
    val stream: Boolean = false,
    val tools: List<AnthropicTool>? = null,
)

@Serializable
data class AnthropicMessage(
    val role: String,
    val content: List<AnthropicContent>,
)

@Serializable
data class AnthropicContent(
    val type: String,
    val text: String? = null,
    val id: String? = null,
    val name: String? = null,
    val input: JsonElement? = null,
    @SerialName("tool_use_id") val toolUseId: String? = null,
    val content: String? = null,
)

@Serializable
data class AnthropicTool(
    val name: String,
    val description: String = "",
    @SerialName("input_schema") val inputSchema: JsonElement,
)

/* ---------- Gemini wire models ---------- */
@Serializable
data class GeminiRequest(
    val contents: List<GeminiContent>,
    val tools: List<GeminiTool>? = null,
    @SerialName("generationConfig") val generationConfig: JsonObject = JsonObject(emptyMap()),
)

@Serializable
data class GeminiContent(
    val role: String = "user",
    val parts: List<GeminiPart>,
)

@Serializable
data class GeminiPart(
    val text: String? = null,
    @SerialName("functionCall") val functionCall: GeminiFunctionCall? = null,
    @SerialName("functionResponse") val functionResponse: GeminiFunctionResponse? = null,
)

@Serializable
data class GeminiFunctionCall(val name: String, val args: JsonElement)
@Serializable
data class GeminiFunctionResponse(val name: String, val response: JsonElement)

@Serializable
data class GeminiTool(@SerialName("functionDeclarations") val functionDeclarations: List<GeminiFunctionDecl>)

@Serializable
data class GeminiFunctionDecl(
    val name: String,
    val description: String = "",
    val parameters: JsonElement,
)
