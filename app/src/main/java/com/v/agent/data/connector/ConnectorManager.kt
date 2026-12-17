package com.v.agent.data.connector

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.ActivityResultLauncher
import com.v.agent.domain.model.ConnectorSpec
import com.v.agent.domain.model.McpTool
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID

/** Modular connector layer: Intents, custom URL schemes, file picker and webhooks. */
class ConnectorManager(private val context: Context) {
    private val store = mutableListOf<ConnectorSpec>()
    private val http = OkHttpClient()

    fun list(): List<ConnectorSpec> = store.toList()
    fun add(spec: ConnectorSpec) { store.add(spec) }
    fun remove(id: String) { store.removeAll { it.id == id } }

    fun seedDefaults() {
        if (store.isNotEmpty()) return
        store += ConnectorSpec(UUID.randomUUID().toString(), "Open URL in browser", ConnectorSpec.Type.INTENT_ACTION, "android.intent.action.VIEW")
        store += ConnectorSpec(UUID.randomUUID().toString(), "Share text", ConnectorSpec.Type.INTENT_ACTION, "android.intent.action.SEND")
        store += ConnectorSpec(UUID.randomUUID().toString(), "CodeAgent deep link", ConnectorSpec.Type.URL_SCHEME, "codeagent://run")
        store += ConnectorSpec(UUID.randomUUID().toString(), "Pick file", ConnectorSpec.Type.FILE_PICKER, "*/*")
        store += ConnectorSpec(UUID.randomUUID().toString(), "Example webhook", ConnectorSpec.Type.WEBHOOK, "https://example.com/hook")
    }

    fun openIntent(spec: ConnectorSpec, payload: String) {
        val intent = Intent(spec.target).apply {
            when (spec.target) {
                Intent.ACTION_VIEW -> { data = Uri.parse(payload); addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                Intent.ACTION_SEND -> { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, payload) }
                else -> putExtra(Intent.EXTRA_TEXT, payload)
            }
        }
        context.startActivity(Intent.createChooser(intent, spec.label).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun openScheme(spec: ConnectorSpec, extra: String) {
        val uri = Uri.parse(spec.target).buildUpon().appendQueryParameter("q", extra).build()
        context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun launchFilePicker(launcher: ActivityResultLauncher<Array<String>>) {
        launcher.launch(arrayOf("*/*"))
    }

    suspend fun fireWebhook(spec: ConnectorSpec, payload: String): String = withContext(Dispatchers.IO) {
        val body = payload.toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = Request.Builder().url(spec.target).post(body).build()
        http.newCall(request).execute().use { resp ->
            "HTTP ${resp.code}: ${resp.body?.string()?.take(500).orEmpty()}"
        }
    }

    /** Called by the agent when the LLM requests a connector by name. */
    /** Expose each enabled connector to the LLM as an MCP-shaped tool. */
    fun toolDefinitions(): List<McpTool> = store.filter { it.enabled }.map { spec ->
        McpTool(
            name = "connector_" + spec.id,
            description = "Connector '${spec.label}' (${spec.type}): ${spec.target}",
            inputSchema = JsonObject(
                mapOf(
                    "type" to kotlinx.serialization.json.JsonPrimitive("object"),
                    "properties" to JsonObject(
                        mapOf("payload" to JsonObject(mapOf("type" to kotlinx.serialization.json.JsonPrimitive("string"))))
                    ),
                )
            ),
        )
    }

    fun resolveToolName(toolName: String): String? =
        if (toolName.startsWith("connector_")) toolName.removePrefix("connector_") else null

    suspend fun callFromAgent(toolName: String, arguments: JsonElement): String {
        val id = resolveToolName(toolName) ?: return "ERROR: not a connector tool"
        val spec = store.firstOrNull { it.id == id } ?: return "ERROR: unknown connector $id"
        val payload = (arguments as? JsonObject)?.get("payload")?.jsonPrimitive?.content.orEmpty()
        return when (spec.type) {
            ConnectorSpec.Type.WEBHOOK -> fireWebhook(spec, payload)
            ConnectorSpec.Type.URL_SCHEME -> { openScheme(spec, payload); "opened ${spec.target}" }
            ConnectorSpec.Type.INTENT_ACTION -> { openIntent(spec, payload); "launched ${spec.target}" }
            ConnectorSpec.Type.FILE_PICKER -> "File picker must be launched from the UI (connectors panel)."
        }
    }

    suspend fun executeTool(name: String, arguments: Map<String, String>): String {
        val spec = store.firstOrNull { it.id == name || it.label.equals(name, ignoreCase = true) }
            ?: return "ERROR: unknown connector $name"
        if (!spec.enabled) return "ERROR: connector disabled"
        val payload = arguments["payload"].orEmpty()
        return when (spec.type) {
            ConnectorSpec.Type.WEBHOOK -> fireWebhook(spec, payload)
            ConnectorSpec.Type.URL_SCHEME -> { openScheme(spec, payload); "opened ${spec.target}" }
            ConnectorSpec.Type.INTENT_ACTION -> { openIntent(spec, payload); "launched ${spec.target}" }
            ConnectorSpec.Type.FILE_PICKER -> "file picker must be launched from UI"
        }
    }
}
