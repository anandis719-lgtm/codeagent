package com.v.agent.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.v.agent.domain.model.ApiKind

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: SettingsViewModel = viewModel(), onBack: () -> Unit) {
    val profiles by vm.profiles.collectAsState()
    val activeId by vm.activeId.collectAsState()
    val mcpUrl by vm.mcpUrl.collectAsState()
    val tools by vm.mcpTools.collectAsState()
    val msg by vm.message.collectAsState()

    Scaffold(topBar = { TopAppBar(title = { Text("Settings") }, navigationIcon = { TextButton(onClick = onBack) { Text("Back") } }) }) { pad ->
        LazyColumn(Modifier.padding(pad).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Text("API Profiles", style = MaterialTheme.typography.titleLarge) }
            items(profiles, key = { it.id }) { p ->
                ProfileCard(
                    profile = p,
                    active = p.id == activeId,
                    onActivate = { vm.setActive(p.id) },
                    onSave = { vm.upsert(it) },
                    onDelete = { vm.delete(p.id) },
                )
            }
            item {
                Button(onClick = { vm.addBlank() }) { Text("Add profile") }
            }
            item {
                Text("MCP Server (HTTP/SSE base URL)", style = MaterialTheme.typography.titleMedium)
                TextField(value = mcpUrl, onValueChange = { vm.setMcpUrl(it) }, label = { Text("http://host:port") }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.loadMcpTools() }) { Text("Discover tools") }
                    Text(msg, modifier = Modifier.weight(1f))
                }
                tools.forEach { Text("• ${it}") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProfileCard(
    profile: com.v.agent.domain.model.ApiProfile,
    active: Boolean,
    onActivate: () -> Unit,
    onSave: (com.v.agent.domain.model.ApiProfile) -> Unit,
    onDelete: () -> Unit,
) {
    var name by remember(profile.id) { mutableStateOf(profile.displayName) }
    var kind by remember(profile.id) { mutableStateOf(profile.kind) }
    var base by remember(profile.id) { mutableStateOf(profile.baseUrl) }
    var key by remember(profile.id) { mutableStateOf(profile.apiKey) }
    var model by remember(profile.id) { mutableStateOf(profile.model) }
    var streaming by remember(profile.id) { mutableStateOf(profile.streaming) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(profile.displayName, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (active) AssistChip(onClick = {}, label = { Text("Active") })
                else Button(onClick = onActivate) { Text("Use") }
            }
            TextField(name, { name = it }, label = { Text("Name") }, modifier = Modifier.fillMaxWidth())
            var expanded by remember { mutableStateOf(false) }
            ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
                TextField(
                    kind.name,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Type") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                    modifier = Modifier.menuAnchor().fillMaxWidth(),
                )
                ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    ApiKind.entries.forEach {
                        DropdownMenuItem(text = { Text(it.name) }, onClick = { kind = it; expanded = false })
                    }
                }
            }
            TextField(base, { base = it }, label = { Text("Base URL") }, modifier = Modifier.fillMaxWidth())
            TextField(key, { key = it }, label = { Text("API Key") }, modifier = Modifier.fillMaxWidth())
            TextField(model, { model = it }, label = { Text("Model") }, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(streaming, { streaming = it })
                Text("Streaming")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onSave(profile.copy(displayName = name, kind = kind, baseUrl = base, apiKey = key, model = model, streaming = streaming)) }) { Text("Save") }
                OutlinedButton(onClick = onDelete) { Text("Delete") }
            }
        }
    }
}
