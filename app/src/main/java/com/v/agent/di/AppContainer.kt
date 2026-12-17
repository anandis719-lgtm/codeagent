package com.v.agent.di

import android.content.Context
import androidx.room.Room
import com.v.agent.data.api.LlmClient
import com.v.agent.data.api.AgentEngine
import com.v.agent.data.api.ProfileStore
import com.v.agent.data.connector.ConnectorManager
import com.v.agent.data.db.ChatDatabase
import com.v.agent.data.mcp.McpClient
import com.v.agent.data.termux.TermuxBridge

class AppContainer(private val context: Context) {
    val profileStore by lazy { ProfileStore(context).also { it.seedDefaults() } }
    val llm by lazy { LlmClient(profileStore) }
    val mcp by lazy { McpClient() }
    val termux by lazy { TermuxBridge(context) }
    val connectors by lazy { ConnectorManager(context).also { it.seedDefaults() } }
    val engine by lazy { AgentEngine(llm, mcp, termux, connectors) }
    val db by lazy { Room.databaseBuilder(context, ChatDatabase::class.java, "agent_chat.db").build() }
}
