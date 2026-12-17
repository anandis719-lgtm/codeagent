package com.v.agent.data.mcp

import com.v.agent.domain.model.McpResource
import com.v.agent.domain.model.McpTool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.net.URL
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Minimal MCP (Model Context Protocol) client over HTTP + SSE using JSON-RPC 2.0.
 *
 * Implements the SSE transport handshake: connects to <base>/sse, reads the server's
 * `endpoint` event (which carries a session-scoped message URL), then POSTs method calls
 * to that URL and correlates responses by JSON-RPC `id`.
 *
 * Supports: initialize, tools/list, resources/list, tools/call.
 */
class McpClient {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .build()
    private val mediaJson = "application/json; charset=utf-8".toMediaType()

    @Volatile private var endpoint: String = ""

    fun configure(baseUrl: String) { endpoint = baseUrl.trimEnd('/') }

    private data class Session(
        val source: EventSource,
        val messageUrl: String,
    )

    /** Open one SSE session, wait for the endpoint event, then POST [method] and await its response. */
    private fun rpc(method: String, params: JsonObject): JsonObject {
        if (endpoint.isBlank()) throw McpException("MCP server URL is empty")

        val id = UUID.randomUUID().toString()
        val latch = CountDownLatch(1)
        var response: JsonObject? = null
        var failure: String? = null
        var messageUrl: String? = null
        val endpointLatch = CountDownLatch(1)

        val listener = object : EventSourceListener() {
            override fun onOpen(es: EventSource, r: Response) {}
            override fun onEvent(es: EventSource, id: String?, type: String?, data: String) {
                runCatching {
                    val obj = json.parseToJsonElement(data).jsonObject
                    // Server announces the POST endpoint as event: endpoint
                    if (type == "endpoint" || obj.containsKey("endpoint")) {
                        val raw = obj["endpoint"]?.jsonPrimitive?.content ?: data
                        messageUrl = resolve(endpoint, raw.trim())
                        endpointLatch.countDown()
                        return@runCatching
                    }
                    if (obj["id"]?.jsonPrimitive?.content == id) {
                        response = obj
                        latch.countDown()
                    }
                }.onFailure { failure = it.message; endpointLatch.countDown(); latch.countDown() }
            }
            override fun onClosed(es: EventSource) {
                endpointLatch.countDown(); latch.countDown()
            }
            override fun onFailure(es: EventSource, t: Throwable?, r: Response?) {
                failure = r?.let { "HTTP ${it.code}: ${it.body?.string()?.take(300).orEmpty()}" }
                    ?: t?.message ?: "SSE connection failed"
                endpointLatch.countDown(); latch.countDown()
            }
        }

        val source = EventSources.createFactory(http).newEventSource(
            Request.Builder().url("$endpoint/sse").header("Accept", "text/event-stream").build(),
            listener,
        )
        try {
            if (!endpointLatch.await(20, TimeUnit.SECONDS)) throw McpException("MCP endpoint event timed out")
            failure?.let { throw McpException(it) }
            val target = messageUrl ?: "$endpoint/message"

            val payload = json.encodeToString(
                JsonObject(
                    mapOf(
                        "jsonrpc" to JsonPrimitive("2.0"),
                        "id" to JsonPrimitive(id),
                        "method" to JsonPrimitive(method),
                        "params" to params,
                    )
                )
            )
            http.newCall(
                Request.Builder().url(target).post(payload.toRequestBody(mediaJson)).build()
            ).execute().use { resp ->
                // Some servers return the result directly in the POST body instead of over SSE.
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw McpException("MCP $method HTTP ${resp.code}: ${body.take(300)}")
                if (body.isNotBlank()) {
                    runCatching { json.parseToJsonElement(body).jsonObject }
                        .getOrNull()?.let {
                            if (it["id"]?.jsonPrimitive?.content == id) {
                                response = it
                                latch.countDown()
                            }
                        }
                }
            }
            if (!latch.await(30, TimeUnit.SECONDS)) throw McpException("MCP $method response timed out")
            failure?.let { throw McpException(it) }
            return response ?: throw McpException("MCP $method returned no response")
        } finally {
            source.cancel()
        }
    }

    private fun resolve(base: String, ref: String): String = when {
        ref.startsWith("http://") || ref.startsWith("https://") -> ref
        ref.startsWith("/") -> try {
            val u = URL(base); "${u.protocol}://${u.authority}$ref"
        } catch (_: Exception) { "$base$ref" }
        else -> "$base/$ref"
    }

    suspend fun initialize() = withContext(Dispatchers.IO) {
        val result = rpc(
            "initialize",
            JsonObject(
                mapOf(
                    "protocolVersion" to JsonPrimitive("2024-11-05"),
                    "capabilities" to JsonObject(emptyMap()),
                    "clientInfo" to JsonObject(
                        mapOf("name" to JsonPrimitive("CodeAgent"), "version" to JsonPrimitive("1.0.0"))
                    ),
                )
            ),
        )
        if (result["error"] != null) throw McpException("MCP init failed: $result")
        result
    }

    suspend fun listTools(): List<McpTool> = withContext(Dispatchers.IO) {
        initialize()
        val result = rpc("tools/list", JsonObject(emptyMap()))
        val arr = result["result"]?.jsonObject?.get("tools")?.jsonArray ?: JsonArray(emptyList())
        arr.map {
            val o = it.jsonObject
            McpTool(
                name = o["name"]?.jsonPrimitive?.content.orEmpty(),
                description = o["description"]?.jsonPrimitive?.content.orEmpty(),
                inputSchema = o["inputSchema"] ?: JsonObject(emptyMap()),
            )
        }
    }

    suspend fun listResources(): List<McpResource> = withContext(Dispatchers.IO) {
        initialize()
        val result = rpc("resources/list", JsonObject(emptyMap()))
        val arr = result["result"]?.jsonObject?.get("resources")?.jsonArray ?: JsonArray(emptyList())
        arr.map {
            val o = it.jsonObject
            McpResource(
                uri = o["uri"]?.jsonPrimitive?.content.orEmpty(),
                name = o["name"]?.jsonPrimitive?.content.orEmpty(),
                description = o["description"]?.jsonPrimitive?.content.orEmpty(),
                mimeType = o["mimeType"]?.jsonPrimitive?.content.orEmpty(),
            )
        }
    }

    suspend fun callTool(name: String, arguments: JsonElement): String = withContext(Dispatchers.IO) {
        initialize()
        val result = rpc(
            "tools/call",
            JsonObject(mapOf("name" to JsonPrimitive(name), "arguments" to arguments)),
        )
        if (result["error"] != null) return@withContext "ERROR: ${result["error"]}"
        val content = result["result"]?.jsonObject?.get("content")?.jsonArray
            ?: return@withContext result["result"]?.toString().orEmpty()
        content.joinToString("\n") { item ->
            val o = item.jsonObject
            when (o["type"]?.jsonPrimitive?.content) {
                "text" -> o["text"]?.jsonPrimitive?.content.orEmpty()
                else -> o.toString()
            }
        }
    }
}

class McpException(msg: String) : RuntimeException(msg)
