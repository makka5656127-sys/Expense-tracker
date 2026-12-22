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
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

private val Context.dataStore by preferencesDataStore(name = "mintwise_settings")

data class PendingNotificationTx(
    val id: String,
    val appName: String,
    val packageName: String,
    val amount: Double,
    val kind: String,
    val category: String,
    val description: String,
    val occurredOn: String,
    val rawText: String,
    val reason: String,
)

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

    val autoCaptureEnabledFlow: Flow<Boolean> = context.dataStore.data.map {
        it[AUTO_CAPTURE_KEY] ?: false
    }

    val allowedPackagesFlow: Flow<Set<String>> = context.dataStore.data.map {
        it[ALLOWED_PACKAGES_KEY] ?: emptySet()
    }

    val pendingReviewsFlow: Flow<List<PendingNotificationTx>> = context.dataStore.data.map { prefs ->
        parsePendingReviews(prefs[PENDING_REVIEWS_KEY])
    }

    val notifLogsFlow: Flow<List<String>> = context.dataStore.data.map { prefs ->
        prefs[NOTIF_LOGS_KEY]?.split("\n")?.filter { it.isNotBlank() } ?: emptyList()
    }

    val lastSeenAppFlow: Flow<String> = context.dataStore.data.map { it[LAST_SEEN_APP_KEY].orEmpty() }

    suspend fun setLastSeenApp(value: String) {
        context.dataStore.edit { it[LAST_SEEN_APP_KEY] = value }
    }

    suspend fun addNotifLog(entry: String) {
        val cleaned = entry.replace("\n", " ").trim()
        if (cleaned.isEmpty()) return
        context.dataStore.edit { prefs ->
            val current = prefs[NOTIF_LOGS_KEY]
                ?.split("\n")
                ?.filter { it.isNotBlank() }
                ?: emptyList()
            val updated = (listOf(cleaned) + current).take(15)
            prefs[NOTIF_LOGS_KEY] = updated.joinToString("\n")
        }
    }

    suspend fun clearNotifLogs() {
        context.dataStore.edit { it.remove(NOTIF_LOGS_KEY) }
    }

    suspend fun setAutoCaptureEnabled(enabled: Boolean) {
        context.dataStore.edit { it[AUTO_CAPTURE_KEY] = enabled }
    }

    suspend fun toggleAllowedPackage(pkg: String) {
        context.dataStore.edit { prefs ->
            val cur = prefs[ALLOWED_PACKAGES_KEY] ?: emptySet()
            prefs[ALLOWED_PACKAGES_KEY] = if (pkg in cur) cur - pkg else cur + pkg
        }
    }

    suspend fun isDuplicateAndMark(fingerprint: String): Boolean {
        var isDuplicate = false
        context.dataStore.edit { prefs ->
            val existing = prefs[PROCESSED_HASHES_KEY]
                ?.split('\n')
                ?.filter { it.isNotEmpty() }
                ?.toMutableList()
                ?: mutableListOf()
            if (fingerprint in existing) {
                isDuplicate = true
            } else {
                existing.add(fingerprint)
                val trimmed = if (existing.size > 150) existing.takeLast(150) else existing
                prefs[PROCESSED_HASHES_KEY] = trimmed.joinToString("\n")
            }
        }
        return isDuplicate
    }

    suspend fun addPendingReview(item: PendingNotificationTx) {
        context.dataStore.edit { prefs ->
            val current = parsePendingReviews(prefs[PENDING_REVIEWS_KEY])
            val updated = (listOf(item) + current).take(30)
            prefs[PENDING_REVIEWS_KEY] = serializePendingReviews(updated)
        }
    }

    suspend fun removePendingReview(id: String) {
        context.dataStore.edit { prefs ->
            val current = parsePendingReviews(prefs[PENDING_REVIEWS_KEY])
            val updated = current.filterNot { it.id == id }
            prefs[PENDING_REVIEWS_KEY] = serializePendingReviews(updated)
        }
    }

    private fun parsePendingReviews(raw: String?): List<PendingNotificationTx> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = Json.parseToJsonElement(raw).jsonArray
            array.mapNotNull { el ->
                val obj = el.jsonObject
                val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                PendingNotificationTx(
                    id = id,
                    appName = obj["appName"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    packageName = obj["packageName"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    amount = obj["amount"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                    kind = obj["kind"]?.jsonPrimitive?.contentOrNull ?: "expense",
                    category = obj["category"]?.jsonPrimitive?.contentOrNull ?: "Misc",
                    description = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    occurredOn = obj["occurredOn"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    rawText = obj["rawText"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    reason = obj["reason"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun serializePendingReviews(items: List<PendingNotificationTx>): String {
        val array: JsonArray = buildJsonArray {
            items.forEach { item ->
                add(
                    buildJsonObject {
                        put("id", item.id)
                        put("appName", item.appName)
                        put("packageName", item.packageName)
                        put("amount", item.amount)
                        put("kind", item.kind)
                        put("category", item.category)
                        put("description", item.description)
                        put("occurredOn", item.occurredOn)
                        put("rawText", item.rawText)
                        put("reason", item.reason)
                    }
                )
            }
        }
        return array.toString()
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
        private val AUTO_CAPTURE_KEY = booleanPreferencesKey("auto_capture_enabled")
        private val ALLOWED_PACKAGES_KEY = stringSetPreferencesKey("allowed_notification_packages")
        private val PROCESSED_HASHES_KEY = stringPreferencesKey("processed_notification_hashes")
        private val PENDING_REVIEWS_KEY = stringPreferencesKey("pending_review_txs")
        private val NOTIF_LOGS_KEY = stringPreferencesKey("notif_diag_logs")
        private val LAST_SEEN_APP_KEY = stringPreferencesKey("last_seen_notif_app")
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
