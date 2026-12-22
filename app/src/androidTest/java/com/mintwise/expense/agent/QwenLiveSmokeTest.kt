package com.mintwise.expense.agent

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mintwise.expense.data.AppDatabase
import com.mintwise.expense.data.ExpenseRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Live smoke test against the real Alibaba Cloud Model Studio Qwen API.
 * Skipped (via JUnit Assume) unless `QWEN_API_KEY` is provided as an
 * instrumentation argument or environment variable.
 */
@RunWith(AndroidJUnit4::class)
class QwenLiveSmokeTest {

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

    private fun argOrEnv(name: String): String {
        val args = InstrumentationRegistry.getArguments()
        return args.getString(name).orEmpty()
            .ifBlank { System.getenv(name).orEmpty() }
    }

    @Test
    fun realAgentRecordsAnExpense() = runBlocking {
        val apiKey = argOrEnv("QWEN_API_KEY")
        assumeTrue("QWEN_API_KEY not set — skipping live smoke", apiKey.isNotBlank())

        val baseUrl = argOrEnv("QWEN_BASE_URL").ifBlank { QwenClient.DEFAULT_BASE_URL }
        val model = argOrEnv("QWEN_MODEL_ID").ifBlank { QwenClient.DEFAULT_MODEL }

        val agent = ExpenseAgent(repo)
        val reply = agent.converse(
            apiKey = apiKey,
            userInput = "log a 7 dollar coffee from this morning",
            baseUrl = baseUrl,
            model = model,
        )

        assertFalse("agent produced no actions: ${reply.reply}", reply.actions.isEmpty())
        val rows = repo.recentTransactions(limit = 5)
        assertTrue("no transaction persisted, actions=${reply.actions}", rows.isNotEmpty())
        assertTrue(
            "expected an expense around 7, got ${rows.map { it.amount }}",
            rows.any { it.kind == "expense" && it.amount in 5.0..15.0 },
        )
    }
}
