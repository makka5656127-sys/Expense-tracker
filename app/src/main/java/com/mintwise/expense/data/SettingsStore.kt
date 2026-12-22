package com.mintwise.expense.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mintwise.expense.agent.QwenClient
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "mintwise_settings")

/**
 * Persists the Qwen API configuration on-device using Jetpack DataStore.
 * Unencrypted — suitable only for personal test builds.
 */
class SettingsStore(private val context: Context) {

    val apiKeyFlow: Flow<String?> = context.dataStore.data.map { it[API_KEY] }

    val baseUrlFlow: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[BASE_URL_KEY]?.takeIf { it.isNotBlank() } ?: QwenClient.DEFAULT_BASE_URL
    }

    val modelFlow: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[MODEL_KEY]?.takeIf { it.isNotBlank() } ?: QwenClient.DEFAULT_MODEL
    }

    suspend fun setApiKey(apiKey: String) {
        context.dataStore.edit { prefs ->
            val trimmed = apiKey.trim()
            if (trimmed.isBlank()) prefs.remove(API_KEY) else prefs[API_KEY] = trimmed
        }
    }

    suspend fun clearApiKey() {
        context.dataStore.edit { it.remove(API_KEY) }
    }

    suspend fun setBaseUrl(baseUrl: String) {
        context.dataStore.edit { prefs ->
            val trimmed = baseUrl.trim()
            if (trimmed.isBlank()) prefs.remove(BASE_URL_KEY) else prefs[BASE_URL_KEY] = trimmed
        }
    }

    suspend fun setModel(modelId: String) {
        context.dataStore.edit { prefs ->
            val trimmed = modelId.trim()
            if (trimmed.isBlank()) prefs.remove(MODEL_KEY) else prefs[MODEL_KEY] = trimmed
        }
    }

    suspend fun resetEndpointDefaults() {
        context.dataStore.edit { prefs ->
            prefs.remove(BASE_URL_KEY)
            prefs.remove(MODEL_KEY)
        }
    }

    companion object {
        private val API_KEY = stringPreferencesKey("qwen_api_key")
        private val BASE_URL_KEY = stringPreferencesKey("qwen_base_url")
        private val MODEL_KEY = stringPreferencesKey("qwen_model_id")
    }
}
