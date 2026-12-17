package com.v.agent.ui.chat

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.v.agent.AgentApp
import com.v.agent.data.api.AgentEngine
import com.v.agent.domain.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class ChatViewModel(app: Application) : AndroidViewModel(app) {
    private val container = (app as AgentApp).container
    private val engine: AgentEngine = container.engine
    private val dao = container.db.chatDao()
    private val json = Json { ignoreUnknownKeys = true }

    val sessionId = java.util.UUID.randomUUID().toString()
    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()
    private val _streaming = MutableStateFlow("")
    val streaming: StateFlow<String> = _streaming.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _pendingTool = MutableStateFlow<ToolCall?>(null)
    val pendingTool: StateFlow<ToolCall?> = _pendingTool.asStateFlow()
    private var toolDecision = CompletableDeferred<Boolean>()

    init {
        viewModelScope.launch {
            dao.observe(sessionId).map { list ->
                list.map { e ->
                    ChatMessage(
                        id = e.id,
                        sessionId = e.sessionId,
                        role = ChatMessage.Role.valueOf(e.role),
                        content = e.content,
                        toolCalls = json.decodeFromString(e.toolCallsJson),
                        toolResults = json.decodeFromString(e.toolResultsJson),
                        createdAt = e.createdAt,
                    )
                }
            }.collect { _messages.value = it }
        }
    }

    fun send(text: String) {
        if (text.isBlank()) return
        viewModelScope.launch {
            _busy.value = true
            _streaming.value = ""
            val userMsg = ChatMessage(sessionId = sessionId, role = ChatMessage.Role.USER, content = text)
            persist(userMsg)
            try {
                val reply = engine.run(
                    sessionId = sessionId,
                    history = _messages.value,
                    onToolRequest = { call ->
                        toolDecision = CompletableDeferred()
                        _pendingTool.value = call
                        toolDecision.await()
                    },
                    onDelta = { delta -> _streaming.value += delta },
                )
                persist(reply)
            } catch (e: Exception) {
                persist(ChatMessage(sessionId = sessionId, role = ChatMessage.Role.ASSISTANT, content = "ERROR: ${e.message}"))
            } finally {
                _streaming.value = ""
                _busy.value = false
            }
        }
    }

    fun decideTool(approved: Boolean) {
        _pendingTool.value = null
        toolDecision.complete(approved)
    }

    private suspend fun persist(m: ChatMessage) {
        dao.insert(
            com.v.agent.data.db.ChatMessageEntity(
                id = System.currentTimeMillis() + (0..999).random().toLong(),
                sessionId = m.sessionId,
                role = m.role.name,
                content = m.content,
                toolCallsJson = json.encodeToString(m.toolCalls),
                toolResultsJson = json.encodeToString(m.toolResults),
                createdAt = m.createdAt,
            )
        )
    }

    fun clear() = viewModelScope.launch { dao.clear(sessionId) }
}
