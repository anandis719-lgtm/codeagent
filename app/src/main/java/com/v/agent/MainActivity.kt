package com.v.agent

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.v.agent.ui.chat.ChatScreen
import com.v.agent.ui.settings.SettingsScreen

class MainActivity : ComponentActivity() {
    private var pendingFileCallback: ((String) -> Unit)? = null

    private val filePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
            pendingFileCallback?.invoke(text)
        }
    }

    fun pickFile(callback: (String) -> Unit) {
        pendingFileCallback = callback
        filePicker.launch(arrayOf("*/*"))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.data?.let { uri ->
            if (uri.scheme == "codeagent") {
                val q = uri.getQueryParameter("q") ?: ""
                Toast.makeText(this, "CodeAgent link: $q", Toast.LENGTH_SHORT).show()
            }
        }
        setContent {
            val dark = isSystemInDarkTheme()
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                val nav = rememberNavController()
                NavHost(nav, startDestination = "chat") {
                    composable("chat") { ChatScreen(onOpenSettings = { nav.navigate("settings") }) }
                    composable("settings") { SettingsScreen(onBack = { nav.popBackStack() }) }
                }
            }
        }
    }
}
