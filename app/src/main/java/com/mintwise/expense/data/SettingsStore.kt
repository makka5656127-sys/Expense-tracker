package com.mintwise.expense.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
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

    val currencyFlow: Flow<AppCurrency> = context.dataStore.data.map {
        AppCurrency.fromCode(it[CURRENCY_KEY])
    }

    val usdRateFlow: Flow<Double> = context.dataStore.data.map {
        it[USD_RATE_KEY]?.takeIf { r -> r > 0.0 } ?: AppCurrency.USD.defaultRubPerUnit
    }

    val eurRateFlow: Flow<Double> = context.dataStore.data.map {
        it[EUR_RATE_KEY]?.takeIf { r -> r > 0.0 } ?: AppCurrency.EUR.defaultRubPerUnit
    }

    val darkThemeFlow: Flow<Boolean> = context.dataStore.data.map {
        it[DARK_THEME_KEY] ?: false
    }

    val languageFlow: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[LANGUAGE_KEY]?.takeIf { it == "en" || it == "ru" } ?: "ru"
    }

    suspend fun setLanguage(lang: String) {
        val normalized = if (lang == "en") "en" else "ru"
        context.dataStore.edit { it[LANGUAGE_KEY] = normalized }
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

    suspend fun setCurrency(currency: AppCurrency) {
        context.dataStore.edit { it[CURRENCY_KEY] = currency.code }
    }

    suspend fun setCurrencyRate(currency: AppCurrency, rubPerUnit: Double) {
        if (rubPerUnit <= 0.0) return
        context.dataStore.edit {
            when (currency) {
                AppCurrency.USD -> it[USD_RATE_KEY] = rubPerUnit
                AppCurrency.EUR -> it[EUR_RATE_KEY] = rubPerUnit
                AppCurrency.RUB -> Unit
            }
        }
    }

    suspend fun setDarkTheme(enabled: Boolean) {
        context.dataStore.edit { it[DARK_THEME_KEY] = enabled }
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
        private val CURRENCY_KEY = stringPreferencesKey("app_currency")
        private val USD_RATE_KEY = doublePreferencesKey("usd_rate_rub")
        private val EUR_RATE_KEY = doublePreferencesKey("eur_rate_rub")
        private val DARK_THEME_KEY = booleanPreferencesKey("dark_theme")
        private val LANGUAGE_KEY = stringPreferencesKey("app_language")
    }
}

enum class AppCurrency(
    val code: String,
    val symbol: String,
    val defaultRubPerUnit: Double,
) {
    RUB("RUB", "₽", 1.0),
    USD("USD", "$", 90.0),
    EUR("EUR", "€", 98.0);

    companion object {
        fun fromCode(code: String?): AppCurrency =
            entries.firstOrNull { it.code.equals(code?.trim(), ignoreCase = true) } ?: RUB
    }
}
