package com.mintwise.expense.agent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

open class QwenClient(
    private val httpClient: OkHttpClient = defaultClient,
    private val json: Json = jsonCodec,
    private val defaultBaseUrl: String = DEFAULT_BASE_URL,
) {
    open suspend fun chatCompletions(
        apiKey: String,
        model: String = DEFAULT_MODEL,
        maxTokens: Int = DEFAULT_MAX_TOKENS,
        system: String = "",
        tools: JsonArray = JsonArray(emptyList()),
        messages: JsonArray,
        baseUrl: String = defaultBaseUrl,
    ): JsonObject = withContext(Dispatchers.IO) {
        val trimmedKey = apiKey.trim()
        require(trimmedKey.isNotBlank()) { "Qwen API key must not be blank." }

        val resolvedModel = model.trim().ifBlank { DEFAULT_MODEL }
        val endpointUrl = resolveChatCompletionsUrl(baseUrl.ifBlank { defaultBaseUrl })

        val fullMessages = buildJsonArray {
            if (system.isNotBlank()) {
                add(systemMessage(system))
            }
            messages.forEach { add(it) }
        }

        val body = buildJsonObject {
            put("model", resolvedModel)
            put("max_tokens", maxTokens)
            put("messages", fullMessages)
            if (tools.isNotEmpty()) {
                put("tools", tools)
            }
        }
        val bodyJson = json.encodeToString(JsonObject.serializer(), body)

        var lastIoError: IOException? = null
        for (attempt in 0 until MAX_ATTEMPTS) {
            val request = Request.Builder()
                .url(endpointUrl)
                .addHeader("Authorization", "Bearer $trimmedKey")
                .addHeader("Content-Type", "application/json")
                .post(bodyJson.toRequestBody(JSON_MEDIA))
                .build()

            val result = try {
                httpClient.newCall(request).execute().use { resp ->
                    Triple(resp.code, resp.body?.string().orEmpty(), resp.header("Retry-After"))
                }
            } catch (e: IOException) {
                lastIoError = e
                val lastAttempt = attempt == MAX_ATTEMPTS - 1
                if (!lastAttempt) {
                    delay(backoffMs(attempt, retryAfterHeader = null))
                    continue
                }
                throw IOException("Qwen API network error: ${e.message ?: e::class.java.simpleName}", e)
            }

            val (code, responseBody, retryAfterHeader) = result

            if (code in 200..299) {
                return@withContext try {
                    json.parseToJsonElement(responseBody).jsonObject
                } catch (e: Exception) {
                    throw IOException("Qwen API returned invalid JSON: ${responseBody.take(200)}", e)
                }
            }

            val transient = code == 429 || code in 500..599
            val lastAttempt = attempt == MAX_ATTEMPTS - 1
            if (transient && !lastAttempt) {
                delay(backoffMs(attempt, retryAfterHeader))
                continue
            }

            val msg = extractErrorMessage(responseBody) ?: responseBody.take(200)
            throw IOException("Qwen API $code: $msg")
        }

        throw IOException(
            "Qwen API: exhausted $MAX_ATTEMPTS attempts",
            lastIoError,
        )
    }

    private fun backoffMs(attempt: Int, retryAfterHeader: String?): Long {
        val headerSeconds = retryAfterHeader?.trim()?.toLongOrNull()
        if (headerSeconds != null && headerSeconds >= 0L) {
            return (headerSeconds * 1000L).coerceAtMost(MAX_RETRY_AFTER_MS)
        }
        return (INITIAL_BACKOFF_MS * (1L shl attempt)).coerceAtMost(MAX_RETRY_AFTER_MS)
    }

    private fun extractErrorMessage(body: String): String? = runCatching {
        val root = json.parseToJsonElement(body).jsonObject
        val nested = root["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
        nested ?: root["message"]?.jsonPrimitive?.contentOrNull
    }.getOrNull()

    companion object {
        const val DEFAULT_BASE_URL = "https://dashscope-intl.aliyuncs.com/compatible-mode/v1"
        const val CHAT_COMPLETIONS_PATH = "/chat/completions"
        const val DEFAULT_MODEL = "qwen3.8-flash"
        const val DEFAULT_MAX_TOKENS = 512

        private const val MAX_ATTEMPTS = 3
        private const val INITIAL_BACKOFF_MS = 1_000L
        private const val MAX_RETRY_AFTER_MS = 30_000L

        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        val defaultClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()

        val jsonCodec: Json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun resolveChatCompletionsUrl(rawBaseUrl: String): String {
            val trimmed = rawBaseUrl.trim().trimEnd('/')
            require(trimmed.startsWith("https://") || trimmed.startsWith("http://")) {
                "Base URL must start with https:// or http://"
            }
            return if (trimmed.endsWith(CHAT_COMPLETIONS_PATH)) {
                trimmed
            } else {
                trimmed + CHAT_COMPLETIONS_PATH
            }
        }
    }
}

internal fun toolDefinition(
    name: String,
    description: String,
    parameters: JsonObject,
): JsonObject = buildJsonObject {
    put("type", "function")
    put(
        "function",
        buildJsonObject {
            put("name", name)
            put("description", description)
            put("parameters", parameters)
        },
    )
}

internal fun systemMessage(text: String): JsonObject = buildJsonObject {
    put("role", "system")
    put("content", text)
}

internal fun userMessage(text: String): JsonObject = buildJsonObject {
    put("role", "user")
    put("content", text)
}

internal fun assistantToolCallsMessage(
    content: JsonElement?,
    toolCalls: JsonArray,
): JsonObject = buildJsonObject {
    put("role", "assistant")
    put("content", content ?: JsonNull)
    put("tool_calls", toolCalls)
}

internal fun toolResultMessage(
    toolCallId: String,
    content: String,
): JsonObject = buildJsonObject {
    put("role", "tool")
    put("tool_call_id", toolCallId)
    put("content", content)
}

internal fun JsonElement.asString(): String? = (this as? JsonPrimitive)?.contentOrNull
