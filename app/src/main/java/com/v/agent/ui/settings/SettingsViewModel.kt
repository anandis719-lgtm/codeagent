package com.v.agent.ui.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.v.agent.AgentApp
import com.v.agent.data.mcp.McpClient
import com.v.agent.domain.model.ApiKind
import com.v.agent.domain.model.ApiProfile
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.util.UUID

class SettingsViewModel(app: Application) : AndroidViewModel(app) {
    private val store = (app as AgentApp).container.profileStore
    private val mcp: McpClient = (app as AgentApp).container.mcp

    private val _profiles = MutableStateFlow<List<ApiProfile>>(emptyList())
    val profiles: StateFlow<List<ApiProfile>> = _profiles.asStateFlow()
    private val _activeId = MutableStateFlow<String>("")
    val activeId: StateFlow<String> = _activeId.asStateFlow()
    private val _mcpUrl = MutableStateFlow("")
    val mcpUrl: StateFlow<String> = _mcpUrl.asStateFlow()
    private val _mcpTools = MutableStateFlow<List<String>>(emptyList())
    val mcpTools: StateFlow<List<String>> = _mcpTools.asStateFlow()
    private val _message = MutableStateFlow("")
    val message: StateFlow<String> = _message.asStateFlow()

    init { refresh() }

    fun refresh() {
        _profiles.value = store.allProfiles()
        store.activeProfile()?.id?.let { _activeId.value = it }
    }

    fun setActive(id: String) { store.setActive(id); _activeId.value = id }

    fun upsert(profile: ApiProfile) { store.saveProfile(profile); refresh() }

    fun addBlank() {
        upsert(
            ApiProfile(
                id = UUID.randomUUID().toString(),
                displayName = "New profile",
                kind = ApiKind.OPENAI_COMPATIBLE,
                baseUrl = "https://api.openai.com/v1",
                apiKey = "",
                model = "gpt-4o-mini",
            )
        )
    }

    fun delete(id: String) { store.deleteProfile(id); refresh() }

    fun setMcpUrl(url: String) { _mcpUrl.value = url; mcp.configure(url) }

    fun loadMcpTools() = viewModelScope.launch {
        try {
            _mcpTools.value = mcp.listTools().map { "${it.name}: ${it.description.take(60)}" }
            _message.value = "MCP tools loaded: ${_mcpTools.value.size}"
        } catch (e: Exception) {
            _message.value = "MCP error: ${e.message}"
        }
    }
}
