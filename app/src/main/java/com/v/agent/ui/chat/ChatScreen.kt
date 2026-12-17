package com.v.agent.ui.chat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.v.agent.domain.model.ChatMessage
import com.v.agent.ui.components.MessageList
import com.v.agent.ui.components.ToolApprovalDialog
import kotlinx.serialization.json.Json

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(vm: ChatViewModel = viewModel(), onOpenSettings: () -> Unit) {
    var input by remember { mutableStateOf("") }
    val messages by vm.messages.collectAsState()
    val streaming by vm.streaming.collectAsState()
    val busy by vm.busy.collectAsState()
    val pendingTool by vm.pendingTool.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("CodeAgent") },
                actions = { TextButton(onClick = onOpenSettings) { Text("Settings") } },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            MessageList(messages, streaming, Modifier.weight(1f))
            Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.weight(1f),
                    label = { Text("Message") },
                    enabled = !busy,
                )
                Button(onClick = { vm.send(input); input = "" }, enabled = !busy && input.isNotBlank()) {
                    Text("Send")
                }
            }
        }
    }

    pendingTool?.let { call ->
        ToolApprovalDialog(
            callName = call.name,
            arguments = runCatching { Json.encodeToString(call.arguments) }.getOrDefault(call.arguments.toString()),
            onAllow = { vm.decideTool(true) },
            onDeny = { vm.decideTool(false) },
        )
    }
}
