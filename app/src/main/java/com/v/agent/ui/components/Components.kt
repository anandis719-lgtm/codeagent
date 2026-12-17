package com.v.agent.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.v.agent.domain.model.ChatMessage

@Composable
fun ChatBubble(msg: ChatMessage, modifier: Modifier = Modifier) {
    val isUser = msg.role == ChatMessage.Role.USER
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = if (isUser) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceVariant
            ),
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            Text(
                text = buildString {
                    append(msg.content)
                    if (msg.toolCalls.isNotEmpty()) append("\n\n[tool calls: ${msg.toolCalls.map { it.name }}]")
                    if (msg.toolResults.isNotEmpty()) {
                        append("\n\n[tool output]")
                        msg.toolResults.forEach { append("\n${it.name}: ${it.content.take(400)}") }
                    }
                },
                modifier = Modifier.padding(12.dp),
            )
        }
    }
}

@Composable
fun MessageList(messages: List<ChatMessage>, streaming: String, modifier: Modifier = Modifier) {
    val items = messages.toMutableList()
    if (streaming.isNotBlank()) {
        items += ChatMessage(sessionId = "", role = ChatMessage.Role.ASSISTANT, content = streaming + " ▍")
    }
    LazyColumn(modifier = modifier.fillMaxSize(), reverseLayout = false) {
        items(items, key = { it.id.toString() + it.createdAt }) { msg -> ChatBubble(msg) }
    }
}

@Composable
fun ToolApprovalDialog(callName: String, arguments: String, onAllow: () -> Unit, onDeny: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDeny,
        title = { Text("Allow tool call?") },
        text = { Text("$callName\n$arguments") },
        confirmButton = { TextButton(onClick = onAllow) { Text("Allow") } },
        dismissButton = { TextButton(onClick = onDeny) { Text("Deny") } },
    )
}
