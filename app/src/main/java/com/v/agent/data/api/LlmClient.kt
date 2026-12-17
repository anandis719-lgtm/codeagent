package com.v.agent.data.api

import com.v.agent.domain.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.util.UUID
import java.util.concurrent.TimeUnit

private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = true }
private val MEDIA_JSON = "application/json; charset=utf-8".toMediaType()

/**
 * Multi-provider LLM client. Handles OpenAI-compatible (OpenAI / OpenRouter / Groq / Ollama),
 * Anthropic Messages API and Gemini generateContent. Streaming uses SSE via callbackFlow so
 * deltas are emitted from the OkHttp callback thread safely into a single flow collector.
 */
class LlmClient(private val profileStore: ProfileStore) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    fun stream(
        messages: List<ChatMessage>,
        tools: List<McpTool>,
        profileOverride: ApiProfile? = null,
    ): Flow<AgentEvent> {
        val profile = profileOverride ?: profileStore.activeProfile()
        if (profile == null) {
            return callbackFlow {
                trySend(AgentEvent.Error("No API profile configured"))
                close()
                awaitClose {}
            }
        }
        val base = when (profile.kind) {
            ApiKind.OPENAI_COMPATIBLE -> streamOpenAi(profile, messages, tools)
            ApiKind.ANTHROPIC -> streamAnthropic(profile, messages, tools)
            ApiKind.GEMINI -> streamGemini(profile, messages, tools)
        }
        return base.catch { e -> emit(AgentEvent.Error(e.message ?: "Unknown error")) }
    }

    /* ---------------- OpenAI-compatible ---------------- */
    private fun streamOpenAi(
        p: ApiProfile, messages: List<ChatMessage>, tools: List<McpTool>
    ): Flow<AgentEvent> = callbackFlow {
        val oaiMessages = buildList {
            add(OaiMessage("system", p.systemPrompt))
            messages.forEach { m ->
                when (m.role) {
                    ChatMessage.Role.TOOL -> m.toolResults.forEach {
                        add(OaiMessage("tool", it.content, toolCallId = it.toolCallId))
                    }
                    ChatMessage.Role.SYSTEM -> Unit
                    else -> add(
                        OaiMessage(
                            role = if (m.role == ChatMessage.Role.ASSISTANT) "assistant" else "user",
                            content = m.content,
                            toolCalls = m.toolCalls.map {
                                OaiToolCall(it.id, function = OaiToolCallFunction(it.name, JSON.encodeToString(it.arguments)))
                            }.ifEmpty { null },
                        )
                    )
                }
            }
        }
        val req = OaiRequest(
            model = p.model,
            messages = oaiMessages,
            stream = p.streaming,
            tools = tools.map { OaiTool(function = OaiFunction(it.name, it.description, it.inputSchema)) }.ifEmpty { null },
        )
        val request = Request.Builder()
            .url(p.baseUrl.trimEnd('/') + "/chat/completions")
            .header("Authorization", "Bearer ${p.apiKey}")
            .post(JSON.encodeToString(req).toRequestBody(MEDIA_JSON))
            .build()

        val fullText = StringBuilder()
        val callIds = mutableMapOf<Int, String>()
        val callNames = mutableMapOf<Int, StringBuilder>()
        val callArgs = mutableMapOf<Int, StringBuilder>()

        fun consume(data: String) {
            if (data.isBlank() || data == "[DONE]") return
            val chunk = JSON.decodeFromString<OaiChunk>(data)
            val choice = chunk.choices?.firstOrNull() ?: return
            choice.delta?.content?.let { delta ->
                fullText.append(delta)
                trySend(AgentEvent.Delta(delta))
            }
            choice.delta?.toolCalls?.forEach { tc ->
                val i = tc.index
                tc.id?.let { callIds[i] = it }
                tc.function?.name?.let { callNames.getOrPut(i) { StringBuilder() }.append(it) }
                tc.function?.arguments?.let { callArgs.getOrPut(i) { StringBuilder() }.append(it) }
            }
        }

        fun finish() {
            callIds.forEach { (i, id) ->
                val name = callNames[i]?.toString().orEmpty()
                if (name.isNotBlank()) {
                    val argStr = callArgs[i]?.toString().orEmpty()
                    val args = runCatching { JSON.parseToJsonElement(argStr) }.getOrElse { JsonObject(emptyMap()) }
                    trySend(AgentEvent.ToolUse(ToolCall(id, name, args)))
                }
            }
            trySend(AgentEvent.Done(ChatMessage(role = ChatMessage.Role.ASSISTANT, content = fullText.toString(), sessionId = "")))
            close()
        }

        var sseSource: EventSource? = null
        if (p.streaming) {
            sseSource = sse(request, onData = { consume(it) }, onEnd = { finish() }, onError = {
                trySend(AgentEvent.Error(it)); close()
            })
        } else {
            withContext(Dispatchers.IO) {
                client.newCall(request).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        trySend(AgentEvent.Error("HTTP ${resp.code}: ${body.take(500)}")); close(); return@use
                    }
                    val root = JSON.parseToJsonElement(body).jsonObject
                    val msg = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("message")?.jsonObject
                    val content = msg?.get("content")?.jsonPrimitive?.content.orEmpty()
                    if (content.isNotBlank()) trySend(AgentEvent.Delta(content))
                    msg?.get("tool_calls")?.jsonArray?.forEach { el ->
                        val o = el.jsonObject
                        val fn = o["function"]?.jsonObject
                        val name = fn?.get("name")?.jsonPrimitive?.content.orEmpty()
                        val raw = fn?.get("arguments")?.jsonPrimitive?.content.orEmpty().orEmpty()
                        val args = runCatching { JSON.parseToJsonElement(raw) }.getOrElse { JsonObject(emptyMap()) }
                        trySend(AgentEvent.ToolUse(ToolCall(o["id"]?.jsonPrimitive?.content ?: UUID.randomUUID().toString(), name.orEmpty(), args)))
                    }
                }
            }
            finish()
        }
        awaitClose { sseSource?.cancel() }
    }

    /* ---------------- Anthropic Messages API ---------------- */
    private fun streamAnthropic(
        p: ApiProfile, messages: List<ChatMessage>, tools: List<McpTool>
    ): Flow<AgentEvent> = callbackFlow {
        val msgs = buildList {
            messages.filter { it.role != ChatMessage.Role.SYSTEM }.forEach { m ->
                val content = when (m.role) {
                    ChatMessage.Role.TOOL -> m.toolResults.map {
                        AnthropicContent("tool_result", toolUseId = it.toolCallId, content = it.content)
                    }
                    ChatMessage.Role.ASSISTANT -> buildList {
                        if (m.content.isNotBlank()) add(AnthropicContent("text", text = m.content))
                        m.toolCalls.forEach { add(AnthropicContent("tool_use", id = it.id, name = it.name, input = it.arguments)) }
                    }
                    else -> listOf(AnthropicContent("text", text = m.content))
                }
                add(AnthropicMessage(if (m.role == ChatMessage.Role.ASSISTANT) "assistant" else "user", content))
            }
        }
        val req = AnthropicRequest(
            model = p.model, messages = msgs, system = p.systemPrompt, stream = p.streaming,
            tools = tools.map { AnthropicTool(it.name, it.description, it.inputSchema) }.ifEmpty { null },
        )
        val request = Request.Builder()
            .url(p.baseUrl.trimEnd('/') + "/messages")
            .header("x-api-key", p.apiKey)
            .header("anthropic-version", "2023-06-01")
            .post(JSON.encodeToString(req).toRequestBody(MEDIA_JSON))
            .build()

        val fullText = StringBuilder()
        val toolBlocks = mutableMapOf<Int, Pair<String, String>>() // index -> (id, name)
        val toolArgs = mutableMapOf<Int, StringBuilder>()

        fun consume(data: String) {
            val root = JSON.parseToJsonElement(data).jsonObject
            when (root["type"]?.jsonPrimitive?.content) {
                "content_block_start" -> {
                    val block = root["content_block"]?.jsonObject ?: return
                    if (block["type"]?.jsonPrimitive?.content == "tool_use") {
                        val idx = root["index"]?.jsonPrimitive?.int ?: 0
                        toolBlocks[idx] = (block["id"]?.jsonPrimitive?.content.orEmpty() to block["name"]?.jsonPrimitive?.content.orEmpty())
                    }
                }
                "content_block_delta" -> {
                    val d = root["delta"]?.jsonObject ?: return
                    when (d["type"]?.jsonPrimitive?.content) {
                        "text_delta" -> {
                            val t = d["text"]?.jsonPrimitive?.content.orEmpty()
                            fullText.append(t); trySend(AgentEvent.Delta(t))
                        }
                        "input_json_delta" -> {
                            val idx = root["index"]?.jsonPrimitive?.int ?: 0
                            toolArgs.getOrPut(idx) { StringBuilder() }.append(d["partial_json"]?.jsonPrimitive?.content.orEmpty())
                        }
                    }
                }
                "message_stop" -> Unit // final ToolUse + Done are emitted by onEnd
            }
        }

        var sseSource: EventSource? = null
        if (p.streaming) {
            sseSource = sse(request, onData = { consume(it) }, onEnd = {
                toolBlocks.forEach { (idx, pair) ->
                    val raw = toolArgs[idx]?.toString().orEmpty()
                    val args = runCatching { JSON.parseToJsonElement(raw) }.getOrElse { JsonObject(emptyMap()) }
                    trySend(AgentEvent.ToolUse(ToolCall(pair.first, pair.second, args)))
                }
                trySend(AgentEvent.Done(ChatMessage(role = ChatMessage.Role.ASSISTANT, content = fullText.toString(), sessionId = "")))
                close()
            }, onError = { trySend(AgentEvent.Error(it)); close() })
        } else {
            withContext(Dispatchers.IO) {
                client.newCall(request).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) { trySend(AgentEvent.Error("HTTP ${resp.code}: ${body.take(500)}")); close(); return@use }
                    val root = JSON.parseToJsonElement(body).jsonObject
                    root["content"]?.jsonArray?.forEach { el ->
                        val o = el.jsonObject
                        when (o["type"]?.jsonPrimitive?.content) {
                            "text" -> { val t = o["text"]?.jsonPrimitive?.content.orEmpty(); fullText.append(t); trySend(AgentEvent.Delta(t)) }
                            "tool_use" -> trySend(AgentEvent.ToolUse(ToolCall(o["id"]?.jsonPrimitive?.content.orEmpty(), o["name"]?.jsonPrimitive?.content.orEmpty(), o["input"] ?: JsonObject(emptyMap()))))
                        }
                    }
                }
            }
            trySend(AgentEvent.Done(ChatMessage(role = ChatMessage.Role.ASSISTANT, content = fullText.toString(), sessionId = "")))
            close()
        }
        awaitClose { sseSource?.cancel() }
    }

    /* ---------------- Gemini generateContent ---------------- */
    private fun streamGemini(
        p: ApiProfile, messages: List<ChatMessage>, tools: List<McpTool>
    ): Flow<AgentEvent> = callbackFlow {
        val contents = messages.map { m ->
            GeminiContent(
                role = if (m.role == ChatMessage.Role.ASSISTANT) "model" else "user",
                parts = buildList {
                    if (m.content.isNotBlank()) add(GeminiPart(text = m.content))
                    m.toolResults.forEach { r ->
                        add(GeminiPart(functionResponse = GeminiFunctionResponse(r.name, JsonObject(mapOf("output" to JsonPrimitive(r.content))))))
                    }
                },
            )
        }
        val req = GeminiRequest(
            contents = contents,
            tools = tools.map { GeminiTool(listOf(GeminiFunctionDecl(it.name, it.description, it.inputSchema))) }.ifEmpty { null },
        )
        val url = p.baseUrl.trimEnd('/') + "/models/${p.model}:generateContent?key=${p.apiKey}"
        val request = Request.Builder().url(url).post(JSON.encodeToString(req).toRequestBody(MEDIA_JSON)).build()
        val fullText = StringBuilder()
        withContext(Dispatchers.IO) {
            client.newCall(request).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) { trySend(AgentEvent.Error("HTTP ${resp.code}: ${body.take(500)}")); close(); return@use }
                val root = JSON.parseToJsonElement(body).jsonObject
                val parts = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
                    ?.get("content")?.jsonObject?.get("parts")?.jsonArray.orEmpty()
                parts.forEach { part ->
                    val o = part.jsonObject
                    o["text"]?.jsonPrimitive?.content?.let { t -> fullText.append(t); trySend(AgentEvent.Delta(t)) }
                    o["functionCall"]?.jsonObject?.let { fc ->
                        trySend(AgentEvent.ToolUse(ToolCall(UUID.randomUUID().toString(), fc["name"]?.jsonPrimitive?.content.orEmpty(), fc["args"] ?: JsonObject(emptyMap()))))
                    }
                }
            }
        }
        trySend(AgentEvent.Done(ChatMessage(role = ChatMessage.Role.ASSISTANT, content = fullText.toString(), sessionId = "")))
        close()
        awaitClose { }
    }

    /** Shared SSE driver: parses `data:` lines, calls onData for each, onEnd/onError once. */
    private fun sse(
        request: Request,
        onData: (String) -> Unit,
        onEnd: () -> Unit,
        onError: (String) -> Unit,
    ): EventSource {
        var ended = false
        val listener = object : EventSourceListenerCompat() {
            override fun onEvent(es: EventSource, id: String?, type: String?, data: String) { onData(data) }
            override fun onFailure(es: EventSource, t: Throwable?, r: Response?) {
                if (ended) return
                ended = true
                val detail = r?.let { "HTTP ${it.code}: ${it.body?.string()?.take(300).orEmpty()}" } ?: t?.message ?: "stream failed"
                onError(detail)
            }
            override fun onClosed(es: EventSource) {
                if (ended) return
                ended = true
                onEnd()
            }
        }
        return EventSources.createFactory(client).newEventSource(request, listener)
    }
}

abstract class EventSourceListenerCompat : EventSourceListener() {
    override fun onOpen(es: EventSource, r: Response) {}
    override fun onEvent(es: EventSource, id: String?, type: String?, data: String) {}
    override fun onClosed(es: EventSource) {}
    override fun onFailure(es: EventSource, t: Throwable?, r: Response?) {}
}
