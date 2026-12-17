package com.v.agent.data.termux

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.v.agent.domain.model.McpTool
import kotlinx.coroutines.*
import kotlinx.serialization.json.JsonObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Sends commands to Termux via com.termux.RUN_COMMAND and captures stdout/stderr/exit code
 * through a BroadcastReceiver + PendingIntent, feeding them back into the agent loop.
 */
class TermuxBridge(private val context: Context) {
    companion object {
        const val TOOL_NAME = "run_termux_command"
        const val ACTION_RESULT = "com.v.agent.TERMUX_RESULT"
        // Termux fills the PendingIntent with these fully-qualified result keys.
        const val EXTRA_STDOUT = "com.termux.RUN_COMMAND_RESULT_STDOUT_OVERALL"
        const val EXTRA_STDERR = "com.termux.RUN_COMMAND_RESULT_STDERR_OVERALL"
        const val EXTRA_EXIT = "com.termux.RUN_COMMAND_RESULT_EXIT_CODE"
        const val EXTRA_TOKEN = "token"
    }

    private val pending = ConcurrentHashMap<String, CompletableDeferred<String>>()

    fun toolDefinitions(): List<McpTool> = listOf(
        McpTool(
            name = TOOL_NAME,
            description = "Run a shell command in Termux. Returns stdout, stderr and exit code. Destructive commands are blocked by the safety filter.",
            inputSchema = JsonObject(
                mapOf(
                    "type" to kotlinx.serialization.json.JsonPrimitive("object"),
                    "properties" to JsonObject(
                        mapOf(
                            "command" to JsonObject(mapOf("type" to kotlinx.serialization.json.JsonPrimitive("string"))),
                            "workdir" to JsonObject(mapOf("type" to kotlinx.serialization.json.JsonPrimitive("string"))),
                        )
                    ),
                    "required" to kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("command"))),
                )
            ),
        )
    )

    fun registerToken(token: String): CompletableDeferred<String> =
        pending.getOrPut(token) { CompletableDeferred() }

    fun deliverResult(token: String, stdout: String, stderr: String, exitCode: Int) {
        val out = buildString {
            append("exitCode=$exitCode\n")
            if (stdout.isNotBlank()) append("stdout:\n$stdout\n")
            if (stderr.isNotBlank()) append("stderr:\n$stderr")
        }
        pending.remove(token)?.complete(out)
    }

    suspend fun awaitCommand(command: String, workdir: String? = null): String = withContext(Dispatchers.IO) {
        val token = UUID.randomUUID().toString()
        val deferred = registerToken(token)

        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE else PendingIntent.FLAG_UPDATE_CURRENT
        val resultIntent = Intent(context, TermuxResultReceiver::class.java).apply {
            action = ACTION_RESULT
            putExtra(EXTRA_TOKEN, token)
        }
        val pi = PendingIntent.getBroadcast(context, token.hashCode(), resultIntent, flags)

        val intent = Intent().apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            action = "com.termux.RUN_COMMAND"
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/sh")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-c", command))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", workdir ?: "/data/data/com.termux/files/home")
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
            putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", pi)
        }
        try {
            context.startService(intent)
        } catch (e: Exception) {
            return@withContext "ERROR: cannot start Termux RUN_COMMAND service — ${e.message}. Ensure Termux is installed and allow-external-apps=true is set in ~/.termux/termux.properties."
        }
        withTimeout(120_000) { deferred.await() }
    }
}
