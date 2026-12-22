package com.mintwise.expense.agent

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mintwise.expense.data.AppDatabase
import com.mintwise.expense.data.ExpenseRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end exercise of the OpenAI-compatible agent tool-calling loop against
 * a real in-memory Room database and a scripted QwenClient.
 */
@RunWith(AndroidJUnit4::class)
class ExpenseAgentInstrumentedTest {

    private lateinit var db: AppDatabase
    private lateinit var repo: ExpenseRepository

    @Before
    fun setUp() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = ExpenseRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun blankApiKey_returnsSettingsPrompt_andSkipsApiCall() = runBlocking {
        var calls = 0
        val agent = ExpenseAgent(
            repo,
            client = object : QwenClient() {
                override suspend fun chatCompletions(
                    apiKey: String,
                    model: String,
                    maxTokens: Int,
                    system: String,
                    tools: JsonArray,
                    messages: JsonArray,
                    baseUrl: String,
                ): JsonObject {
                    calls++
                    return stopMessage("should not be called")
                }
            },
        )

        val reply = agent.converse(apiKey = "", userInput = "log $5 coffee")

        assertEquals(0, calls)
        assertTrue(
            reply.reply.contains("Settings", ignoreCase = true) ||
                reply.reply.contains("key", ignoreCase = true),
        )
        assertTrue(reply.actions.isEmpty())
    }

    @Test
    fun toolCallRecordTransaction_persistsRowAndFeedsOpenAiToolRoleBack() = runBlocking {
        val client = ScriptedClient(
            listOf(
                toolCall(
                    name = "record_transaction",
                    argumentsJson = """{"amount":38.0,"kind":"expense","category":"Food","description":"sushi"}""",
                    id = "call_1",
                ),
                stopMessage("Logged 38 on Food."),
            ),
        )
        val agent = ExpenseAgent(repo, client = client)

        val reply = agent.converse(apiKey = "sk-qwen-test", userInput = "38 on sushi")

        assertEquals("Logged 38 on Food.", reply.reply)
        assertEquals(1, reply.actions.size)
        assertEquals("record_transaction", reply.actions[0].tool)

        // Verify OpenAI message transformation on turn 2:
        // [user, assistant(tool_calls), tool(tool_call_id)]
        assertEquals(2, client.recordedMessages.size)
        val secondTurn = client.recordedMessages[1]
        assertEquals(3, secondTurn.size)
        val assistantMsg = secondTurn[1].jsonObject
        assertEquals("assistant", assistantMsg["role"]!!.jsonPrimitive.content)
        assertTrue(assistantMsg["tool_calls"]!!.jsonArray.isNotEmpty())
        val toolMsg = secondTurn[2].jsonObject
        assertEquals("tool", toolMsg["role"]!!.jsonPrimitive.content)
        assertEquals("call_1", toolMsg["tool_call_id"]!!.jsonPrimitive.content)

        // Row landed in the DB.
        val recent = repo.recentTransactions(limit = 5)
        assertEquals(1, recent.size)
        assertEquals(38.0, recent[0].amount, 0.0001)
        assertEquals("Food", recent[0].category)
        assertEquals("expense", recent[0].kind)
    }

    @Test
    fun compoundInput_recordsBothTransactionsInOneTurn() = runBlocking {
        val client = ScriptedClient(
            listOf(
                toolCallMulti(
                    listOf(
                        "record_transaction" to """{"amount":5.0,"kind":"expense","category":"Food","description":"coffee"}""",
                        "record_transaction" to """{"amount":12.0,"kind":"expense","category":"Food","description":"lunch"}""",
                    ),
                ),
                stopMessage("Logged 5 and 12 on Food."),
            ),
        )
        val agent = ExpenseAgent(repo, client = client)

        val reply = agent.converse("sk-qwen-test", "5 coffee and 12 lunch")

        assertEquals(2, reply.actions.size)
        val rows = repo.recentTransactions(limit = 10)
        assertEquals(2, rows.size)
        assertEquals(17.0, rows.sumOf { it.amount }, 0.0001)
    }

    @Test
    fun unknownTool_returnsErrorMessageButLoopContinues() = runBlocking {
        val client = ScriptedClient(
            listOf(
                toolCall("nonexistent_tool", """{"x":1}"""),
                stopMessage("Done."),
            ),
        )
        val agent = ExpenseAgent(repo, client = client)

        val reply = agent.converse("sk-qwen-test", "do something weird")

        assertEquals(1, reply.actions.size)
        assertTrue(reply.actions[0].result.toString().contains("error"))
        assertTrue(repo.recentTransactions(limit = 5).isEmpty())
    }

    @Test
    fun malformedToolArguments_returnsErrorResultWithoutCrashing() = runBlocking {
        val client = ScriptedClient(
            listOf(
                toolCall("record_transaction", "{not-valid-json"),
                stopMessage("Could not parse arguments."),
            ),
        )
        val agent = ExpenseAgent(repo, client = client)

        val reply = agent.converse("sk-qwen-test", "log something broken")

        assertEquals(1, reply.actions.size)
        assertTrue(reply.actions[0].result.toString().contains("invalid JSON"))
        assertTrue(repo.recentTransactions(limit = 5).isEmpty())
    }

    @Test
    fun loopCap_returnsStuckMessage_whenModelKeepsCallingTools() = runBlocking {
        val client = object : QwenClient() {
            var calls = 0
            override suspend fun chatCompletions(
                apiKey: String,
                model: String,
                maxTokens: Int,
                system: String,
                tools: JsonArray,
                messages: JsonArray,
                baseUrl: String,
            ): JsonObject {
                calls++
                return toolCall("get_summary", "{}")
            }
        }
        val agent = ExpenseAgent(repo, client = client)

        val reply = agent.converse("sk-qwen-test", "what's my summary?")

        assertTrue(
            "expected stuck-in-loop reply, got: ${reply.reply}",
            reply.reply.contains("loop", ignoreCase = true),
        )
        assertEquals(3, client.calls)
    }

    @Test
    fun agentLog_isPersistedAfterEachConversation() = runBlocking {
        val client = ScriptedClient(listOf(stopMessage("hi back")))
        val agent = ExpenseAgent(repo, client = client)

        agent.converse("sk-qwen-test", "hello")

        val logs = db.agentLogDao().observeRecent(10).first()
        assertEquals(1, logs.size)
        assertEquals("hello", logs[0].userInput)
        assertEquals("hi back", logs[0].agentReply)
    }

    // --- helpers ---

    private class ScriptedClient(private val responses: List<JsonObject>) : QwenClient() {
        private var idx = 0
        val recordedMessages = mutableListOf<JsonArray>()

        override suspend fun chatCompletions(
            apiKey: String,
            model: String,
            maxTokens: Int,
            system: String,
            tools: JsonArray,
            messages: JsonArray,
            baseUrl: String,
        ): JsonObject {
            check(idx < responses.size) { "ScriptedClient ran out at call ${idx + 1}" }
            recordedMessages.add(JsonArray(messages.toList()))
            return responses[idx++]
        }
    }

    private fun stopMessage(text: String): JsonObject = buildJsonObject {
        put(
            "choices",
            buildJsonArray {
                add(
                    buildJsonObject {
                        put("index", 0)
                        put("finish_reason", "stop")
                        put(
                            "message",
                            buildJsonObject {
                                put("role", "assistant")
                                put("content", text)
                            },
                        )
                    },
                )
            },
        )
    }

    private fun toolCall(
        name: String,
        argumentsJson: String,
        id: String = "call_1",
    ): JsonObject = toolCallMulti(listOf(name to argumentsJson), listOf(id))

    private fun toolCallMulti(
        calls: List<Pair<String, String>>,
        ids: List<String> = calls.indices.map { "call_$it" },
    ): JsonObject = buildJsonObject {
        put(
            "choices",
            buildJsonArray {
                add(
                    buildJsonObject {
                        put("index", 0)
                        put("finish_reason", "tool_calls")
                        put(
                            "message",
                            buildJsonObject {
                                put("role", "assistant")
                                put("content", JsonNull)
                                put(
                                    "tool_calls",
                                    buildJsonArray {
                                        calls.forEachIndexed { i, (name, args) ->
                                            add(
                                                buildJsonObject {
                                                    put("id", ids[i])
                                                    put("type", "function")
                                                    put(
                                                        "function",
                                                        buildJsonObject {
                                                            put("name", name)
                                                            put("arguments", args)
                                                        },
                                                    )
                                                },
                                            )
                                        }
                                    },
                                )
                            },
                        )
                    },
                )
            },
        )
    }
}
