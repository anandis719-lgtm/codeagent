package com.v.agent.data.api

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.v.agent.domain.model.ApiKind
import com.v.agent.domain.model.ApiProfile
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

class ProfileStore(context: Context) {
    private val masterKey = MasterKey.Builder(context)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()

    private val prefs: SharedPreferences = EncryptedSharedPreferences.create(
        context,
        "agent_profiles_enc",
        masterKey,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )
    private val json = Json { ignoreUnknownKeys = true }

    fun allProfiles(): List<ApiProfile> = prefs.all.values
        .filterIsInstance<String>()
        .mapNotNull { runCatching { json.decodeFromString<ApiProfile>(it) }.getOrNull() }

    fun saveProfile(profile: ApiProfile) {
        prefs.edit().putString(profile.id, json.encodeToString(profile)).apply()
    }

    fun deleteProfile(id: String) { prefs.edit().remove(id).apply() }

    fun activeProfile(): ApiProfile? {
        val id = prefs.getString("active_id", null) ?: return allProfiles().firstOrNull()
        return allProfiles().firstOrNull { it.id == id } ?: allProfiles().firstOrNull()
    }

    fun setActive(id: String) { prefs.edit().putString("active_id", id).apply() }

    fun seedDefaults() {
        if (allProfiles().isNotEmpty()) return
        saveProfile(
            ApiProfile(
                id = UUID.randomUUID().toString(),
                displayName = "OpenAI",
                kind = ApiKind.OPENAI_COMPATIBLE,
                baseUrl = "https://api.openai.com/v1",
                apiKey = "",
                model = "gpt-4o-mini",
            )
        )
        saveProfile(
            ApiProfile(
                id = UUID.randomUUID().toString(),
                displayName = "Ollama (local)",
                kind = ApiKind.OPENAI_COMPATIBLE,
                baseUrl = "http://10.0.2.2:11434/v1",
                apiKey = "ollama",
                model = "llama3.1",
                streaming = true,
            )
        )
    }
}
