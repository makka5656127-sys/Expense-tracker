package com.mintwise.expense.agent

import com.mintwise.expense.data.ExpenseRepository
import com.mintwise.expense.data.AppCurrency
import com.mintwise.expense.data.SettingsStore
import com.mintwise.expense.data.PendingNotificationTx
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.contentOrNull

data class AgentReply(val reply: String, val actions: List<AgentAction>)

data class AgentAction(val tool: String, val input: JsonObject, val result: JsonObject)

/**
 * MINTwise — the Qwen tool-calling loop. Receives free-form user input, calls
 * the expense tools as needed, returns a short reply and the list of
 * actions taken (so the UI can show "recorded expense 38 · Food" etc).
 */
class ExpenseAgent(
    private val repo: ExpenseRepository,
    private val client: QwenClient = QwenClient(),
    private val model: String = QwenClient.DEFAULT_MODEL,
    private val settings: SettingsStore? = null,
) {

    suspend fun converse(
        apiKey: String,
        userInput: String,
        baseUrl: String = QwenClient.DEFAULT_BASE_URL,
        model: String = this.model,
    ): AgentReply {
        if (apiKey.isBlank()) {
            return AgentReply(
                reply = "Set your Qwen API key in Settings to wake the Oracle.",
                actions = emptyList(),
            )
        }

        val today = ExpenseRepository.today()
        val summary = repo.monthSummary()
        val budgets = repo.budgetsFor()
        val activeCurrency = settings?.currencyFlow?.first() ?: AppCurrency.RUB
        // Compact context — every char is input tokens.
        val ctx = "Today $today. MTD income/expense ${"%.0f".format(summary.income)}/" +
            "${"%.0f".format(summary.expense)}. Budgets ${budgets.size}." + " Currency ${activeCurrency.code}."

        val messages = mutableListOf<JsonObject>(
            userMessage("[$ctx]\n\n$userInput")
        )
        val actions = mutableListOf<AgentAction>()

        repeat(MAX_TURNS) {
            val response = client.chatCompletions(
                apiKey = apiKey,
                model = model,
                maxTokens = QwenClient.DEFAULT_MAX_TOKENS,
                system = SYSTEM_PROMPT,
                tools = TOOLS,
                messages = JsonArray(messages),
                baseUrl = baseUrl,
            )

            val choice = response["choices"]?.jsonArray?.firstOrNull()?.jsonObject
            val message = choice?.get("message")?.jsonObject
            val toolCalls = message?.get("tool_calls")?.jsonArray

            if (!toolCalls.isNullOrEmpty()) {
                messages.add(assistantToolCallsMessage(message["content"], toolCalls))
                for (call in toolCalls) {
                    val obj = call.jsonObject
                    val id = obj["id"]?.asString() ?: continue
                    val fn = obj["function"]?.jsonObject ?: continue
                    val name = fn["name"]?.asString() ?: continue
                    val argsRaw = fn["arguments"]?.asString().orEmpty()
                    val input = if (argsRaw.isBlank()) {
                        JsonObject(emptyMap())
                    } else {
                       try { QwenClient.jsonCodec.parseToJsonElement(argsRaw).jsonObject } catch (e: Exception) { val err = buildJsonObject { put("error", "invalid JSON arguments: ${e.message}") }; actions.add(AgentAction(name, JsonObject(emptyMap()), err)); messages.add(toolResultMessage(id, err.toString())); continue }
                    }
                    val result = executeTool(name, input)
                    actions.add(AgentAction(name, input, result))
                    messages.add(toolResultMessage(id, result.toString()))
                }
                return@repeat
            }

            // No tool calls — pull assistant text and return.
            val text = message?.get("content")?.asString()
                ?.trim()
                ?.ifEmpty { "Done." }
                ?: "Done."

            val actionsJson = if (actions.isEmpty()) null
                else buildJsonArray { actions.forEach { a ->
                    add(buildJsonObject {
                        put("tool", a.tool)
                        put("input", a.input)
                        put("result", a.result)
                    })
                } }.toString()
            repo.logAgent(userInput, text, actionsJson)
            return AgentReply(text, actions)
        }

        return AgentReply("The Oracle got stuck in a loop. Try rephrasing.", actions)
    }

    suspend fun processNotification(
        apiKey: String,
        baseUrl: String,
        model: String,
        appName: String,
        packageName: String,
        title: String,
        body: String,
        occurredOn: String,
        occurredTime: String,
    ): String {
        if (apiKey.isBlank()) return "skipped_no_key"

        val systemPrompt = """
            You are a financial notification parser. Analyze the notification and return ONLY a single valid JSON object with NO markdown, NO code fences, and NO extra text:
            {"action":"expense|income|refund|transfer_self|ignore","amount":123.45,"currency":"RUB|USD|EUR","merchant":"...","category":"Food|Transport|Entertainment|Bills|Shopping|Utilities|Health|Travel|Subscriptions|Income|Misc","description":"...","confidence":"high|low","reason":"..."}
            Rules:
            - Transfers between user's own accounts or cards -> "transfer_self" (NOT an expense!).
            - Refund, cancelled purchase, or cashback -> "refund".
            - Ads, balance updates, OTP/verification codes, reminders -> "ignore".
            - If the operation is ambiguous (unclear amount, type, or recipient) -> "confidence":"low".
            - Always output strictly valid JSON.
        """.trimIndent()

        val rawInput = "$appName: $title — $body"
        val userText = "App: $appName ($packageName)\nDate: $occurredOn $occurredTime\nTitle: $title\nBody: $body"

        val response = client.chatCompletions(
            apiKey = apiKey,
            model = model,
            maxTokens = QwenClient.DEFAULT_MAX_TOKENS,
            system = systemPrompt,
            tools = JsonArray(emptyList()),
            messages = JsonArray(listOf(userMessage(userText))),
            baseUrl = baseUrl,
        )

        val content = response["choices"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("message")?.jsonObject
            ?.get("content")?.asString()
            ?.trim()
            .orEmpty()

        val cleaned = content
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start == -1 || end <= start) {
            repo.logAgent(rawInput, "Notification parse failed: no JSON", null)
            return "ignore"
        }

        val jsonObj = try {
            QwenClient.jsonCodec.parseToJsonElement(cleaned.substring(start, end + 1)).jsonObject
        } catch (e: Exception) {
            repo.logAgent(rawInput, "Notification parse failed: ${e.message}", null)
            return "ignore"
        }

        val action = jsonObj["action"]?.asString()?.trim()?.lowercase() ?: "ignore"
        val rawAmount = jsonObj["amount"]?.jsonPrimitive?.doubleOrNull ?: 0.0
        val currency = jsonObj["currency"]?.asString()?.trim()?.uppercase() ?: "RUB"
        val merchant = jsonObj["merchant"]?.asString()?.trim().orEmpty()
        val category = jsonObj["category"]?.asString()?.trim()?.ifEmpty { "Misc" } ?: "Misc"
        val description = jsonObj["description"]?.asString()?.trim().orEmpty()
        val confidence = jsonObj["confidence"]?.asString()?.trim()?.lowercase() ?: "low"
        val reason = jsonObj["reason"]?.asString()?.trim().orEmpty()

        val rate = when (currency) {
            "USD" -> settings?.usdRateFlow?.first() ?: AppCurrency.USD.defaultRubPerUnit
            "EUR" -> settings?.eurRateFlow?.first() ?: AppCurrency.EUR.defaultRubPerUnit
            else -> 1.0
        }
        val amountInRub = rawAmount * rate
        val desc = description.ifEmpty { merchant.ifEmpty { title.ifEmpty { appName } } }

        if (action == "ignore" || action == "transfer_self") {
            repo.logAgent(rawInput, "Skipped notification ($action): $reason", null)
            return action
        }

        if (confidence == "low" || amountInRub <= 0.0) {
            val reviewKind = if (action == "income" || action == "refund") "income" else "expense"
            settings?.addPendingReview(
                PendingNotificationTx(
                    id = UUID.randomUUID().toString(),
                    appName = appName,
                    packageName = packageName,
                    amount = if (amountInRub > 0.0) amountInRub else 0.0,
                    kind = reviewKind,
                    category = category,
                    description = if (action == "refund") "[Возврат] $desc" else desc,
                    occurredOn = occurredOn,
                    rawText = rawInput,
                    reason = reason.ifEmpty { "Low confidence or invalid amount" },
                )
            )
            repo.logAgent(rawInput, "Queued notification for review: $reason", null)
            return "queued_review"
        }

        if (action == "refund") {
            repo.recordTransaction(
                amount = amountInRub,
                kind = "income",
                category = category,
                description = "[Возврат] $desc",
                occurredOn = occurredOn,
                rawInput = rawInput,
            )
            repo.logAgent(rawInput, "Auto-recorded refund: $amountInRub RUB ($category)", null)
            return "recorded_refund"
        }

        if (action == "expense" || action == "income") {
            repo.recordTransaction(
                amount = amountInRub,
                kind = action,
                category = category,
                description = desc,
                occurredOn = occurredOn,
                rawInput = rawInput,
            )
            repo.logAgent(rawInput, "Auto-recorded $action: $amountInRub RUB ($category)", null)
            return "recorded_$action"
        }

        repo.logAgent(rawInput, "Skipped notification (unknown action: $action)", null)
        return "ignore"
    }

    private suspend fun executeTool(name: String, input: JsonObject): JsonObject = when (name) {
        "record_transaction" -> {
            val amount = input["amount"]?.jsonPrimitive?.doubleOrNull ?: 0.0
            val kind = input["kind"]?.asString() ?: "expense"
            val category = input["category"]?.asString() ?: "Misc"
            val description = input["description"]?.asString() ?: ""
            val occurredOn = input["occurred_on"]?.asString()
            val id = repo.recordTransaction(
                amount = amount,
                kind = kind,
                category = category,
                description = description,
                occurredOn = occurredOn,
            )
            buildJsonObject {
                put("ok", true)
                put("transaction_id", id)
                put("category", category)
                put("amount", amount)
            }
        }
        "set_budget" -> {
            val category = input["category"]?.asString() ?: "Misc"
            val amount = input["amount"]?.jsonPrimitive?.doubleOrNull ?: 0.0
            val month = input["month"]?.asString()
            val note = input["note"]?.asString()
            repo.setBudget(category, amount, month, note)
            buildJsonObject {
                put("ok", true)
                put("category", category)
                put("amount", amount)
            }
        }
        "list_transactions" -> {
           val date = input["date"]?.asString()?.takeIf { it.isNotBlank() }
            val month = input["month"]?.asString()?.takeIf { it.isNotBlank() }
            val year = input["year"]?.asString()?.takeIf { it.isNotBlank() }
            val limit = input["limit"]?.jsonPrimitive?.intOrNull ?: 30
            val rows = when {
                date != null -> repo.transactionsForDate(date, limit)
                year != null -> repo.transactionsForYear(year, limit)
                else -> repo.recentTransactions(month = month, limit = limit)
            }
            val period = date ?: year ?: month ?: ExpenseRepository.currentMonth()
            buildJsonObject {
                put("period", period)
                put("found", rows.isNotEmpty())
                put("transactions", buildJsonArray {
                    rows.forEach { tx ->
                        add(buildJsonObject {
                            put("date", tx.occurredOn)
                            put("amount", tx.amount)
                            put("kind", tx.kind)
                            put("category", tx.category)
                            put("description", tx.description)
                        })
                    }
                })
            }
        }
        "get_summary" -> {
            val date = input["date"]?.asString()?.takeIf { it.isNotBlank() }
            val month = input["month"]?.asString()?.takeIf { it.isNotBlank() }
            val year = input["year"]?.asString()?.takeIf { it.isNotBlank() }
            val sum = when {
                date != null -> repo.dateSummary(date)
                year != null -> repo.yearSummary(year)
                else -> repo.monthSummary(month)
            }
            val budgetsList = if (date == null && year == null) repo.budgetsFor(month) else emptyList()
            val totals = if (date == null && year == null) repo.categoryTotals(month) else emptyMap()
            buildJsonObject {
                put("summary", buildJsonObject {
                    put("month", sum.month)
                    put("income", sum.income)
                    put("expense", sum.expense)
                    put("net", sum.net)
                    put("budgeted", sum.budgeted)
                })
                put("budgets", buildJsonArray {
                    budgetsList.forEach { b ->
                        add(buildJsonObject {
                            put("category", b.category)
                            put("amount", b.amount)
                            put("note", b.note ?: "")
                        })
                    }
                })
                put("spent_per_category", buildJsonObject {
                    totals.forEach { (cat, total) -> put(cat, total) }
                })
            }
        }
        "set_goal" -> {
            val nm = input["name"]?.asString() ?: "Goal"
            val target = input["target_amount"]?.jsonPrimitive?.doubleOrNull ?: 0.0
            val saved = input["saved_amount"]?.jsonPrimitive?.doubleOrNull
            val deadline = input["deadline"]?.asString()
            val note = input["note"]?.asString()
            val id = repo.upsertGoal(nm, target, saved, deadline, note)
            buildJsonObject {
                put("ok", true); put("goal_id", id); put("name", nm); put("target", target)
            }
        }
        "add_goal_progress" -> {
            val nm = input["name"]?.asString() ?: ""
            val delta = input["amount"]?.jsonPrimitive?.doubleOrNull ?: 0.0
            if (nm.isNotBlank()) repo.addGoalProgress(nm, delta)
            buildJsonObject {
                put("ok", nm.isNotBlank()); put("name", nm); put("delta", delta)
            }
        }
        "list_goals" -> {
            val goals = repo.goals()
            buildJsonObject {
                put("goals", buildJsonArray {
                    goals.forEach { g ->
                        add(buildJsonObject {
                            put("name", g.name)
                            put("target", g.targetAmount)
                            put("saved", g.savedAmount)
                            put("deadline", g.deadline ?: "")
                        })
                    }
                })
            }
        }
        "add_bill" -> {
            val nm = input["name"]?.asString() ?: "Bill"
            val amount = input["amount"]?.jsonPrimitive?.doubleOrNull ?: 0.0
            val dueOn = input["due_on"]?.asString() ?: ExpenseRepository.today()
            val recurring = input["recurring"]?.jsonPrimitive?.contentOrNull
                ?.equals("true", ignoreCase = true) ?: false
            val id = repo.addBill(nm, amount, dueOn, recurring)
            buildJsonObject {
                put("ok", true); put("bill_id", id); put("name", nm)
                put("amount", amount); put("due_on", dueOn)
            }
        }
        "list_bills" -> {
            val bills = repo.upcomingBills(20)
            buildJsonObject {
                put("bills", buildJsonArray {
                    bills.forEach { b ->
                        add(buildJsonObject {
                            put("name", b.name)
                            put("amount", b.amount)
                            put("due_on", b.dueOn)
                            put("recurring", b.recurring)
                        })
                    }
                })
            }
        }
        "set_currency" -> {
            val raw = input["currency"]?.asString() ?: "RUB"
            val target = AppCurrency.fromCode(raw)
            val customRate = input["rub_per_unit"]?.jsonPrimitive?.doubleOrNull
            settings?.setCurrency(target)
            if (customRate != null && customRate > 0.0 && target != AppCurrency.RUB) {
                settings?.setCurrencyRate(target, customRate)
            }
            val appliedRate = when (target) {
                AppCurrency.RUB -> 1.0
                AppCurrency.USD -> customRate?.takeIf { it > 0.0 } ?: settings?.usdRateFlow?.first() ?: target.defaultRubPerUnit
                AppCurrency.EUR -> customRate?.takeIf { it > 0.0 } ?: settings?.eurRateFlow?.first() ?: target.defaultRubPerUnit
            }
            buildJsonObject {
                put("ok", true)
                put("currency", target.code)
                put("symbol", target.symbol)
                put("rub_per_unit", appliedRate)
            }
        }
        else -> buildJsonObject { put("error", "unknown tool $name") }
    }

    companion object {
        private const val MAX_TURNS = 3

        private val SYSTEM_PROMPT = """
            You are Agentic, a financial assistant. Call tools to record or read
            data, then reply in ONE sentence.

            Rules:
            - ALWAYS call a tool — never just acknowledge.
            - One tool call per transaction; compound input means multiple calls.
            - Categories: Food, Transport, Entertainment, Bills, Shopping,
              Utilities, Health, Travel, Subscriptions, Income, Misc.
            - For questions, call get_summary or list_transactions first.
            - For questions about a specific day, month, or year, pass date (YYYY-MM-DD), month (YYYY-MM), or year (YYYY) to list_transactions or get_summary; if found is false, tell the user clearly no transactions were recorded for that period.
            - To convert or switch the displayed chart and app currency (RUB, EUR, USD), call set_currency.
            - No emojis. No praise. Be brief.
            - Reply in the language of the user's message (in Russian if the user writes in Russian).
            - Always keep category keys in English, tool names unchanged, and dates in YYYY-MM-DD format.
        """.trimIndent()

        private val TOOLS: JsonArray = buildJsonArray {
            add(toolDefinition(
                name = "record_transaction",
                description = "Record one expense or income. Call once per item.",
                parameters = buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        put("amount", buildJsonObject {
                            put("type", "number")
                            put("description", "Positive absolute amount.")
                        })
                        put("kind", buildJsonObject {
                            put("type", "string")
                            put("enum", buildJsonArray { add("expense"); add("income") })
                        })
                        put("category", buildJsonObject {
                            put("type", "string")
                            put("description", "Category name (Food, Bills, etc).")
                        })
                        put("description", buildJsonObject {
                            put("type", "string")
                            put("description", "Short human-readable description.")
                        })
                        put("occurred_on", buildJsonObject {
                            put("type", "string")
                            put("description", "ISO date YYYY-MM-DD. Omit for today.")
                        })
                    })
                    put("required", buildJsonArray {
                        add("amount"); add("kind"); add("category"); add("description")
                    })
                },
            ))
            add(toolDefinition(
                name = "set_budget",
                description = "Create or update a monthly budget allocation for a category.",
                parameters = buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        put("category", buildJsonObject { put("type", "string") })
                        put("amount", buildJsonObject { put("type", "number") })
                        put("month", buildJsonObject {
                            put("type", "string")
                            put("description", "YYYY-MM. Omit for current month.")
                        })
                        put("note", buildJsonObject { put("type", "string") })
                    })
                    put("required", buildJsonArray { add("category"); add("amount") })
                },
            ))
            add(toolDefinition(
                name = "list_transactions",
                description = "Return recent transactions for inspection.",
                parameters = buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        put("month", buildJsonObject { put("type", "string") })
                        put("date", buildJsonObject {
                            put("type", "string")
                            put("description", "ISO date YYYY-MM-DD")
                        })
                        put("year", buildJsonObject {
                            put("type", "string")
                            put("description", "Year YYYY")
                        })
                        put("limit", buildJsonObject { put("type", "integer") })
                    })
                },
            ))
            add(toolDefinition(
                name = "get_summary",
                description = "Totals (income, expense, net, per-category) + budgets for a month.",
                parameters = buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        put("month", buildJsonObject { put("type", "string") })
                        put("date", buildJsonObject {
                            put("type", "string")
                            put("description", "ISO date YYYY-MM-DD")
                        })
                        put("year", buildJsonObject {
                            put("type", "string")
                            put("description", "Year YYYY")
                        })
                    })
                },
            ))
            add(toolDefinition(
                name = "set_goal",
                description = "Create or update a savings goal (e.g. Europe Trip, Emergency Fund).",
                parameters = buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        put("name", buildJsonObject { put("type", "string") })
                        put("target_amount", buildJsonObject { put("type", "number") })
                        put("saved_amount", buildJsonObject {
                            put("type", "number")
                            put("description", "Already-saved amount. Optional.")
                        })
                        put("deadline", buildJsonObject {
                            put("type", "string")
                            put("description", "ISO date or month, optional.")
                        })
                        put("note", buildJsonObject { put("type", "string") })
                    })
                    put("required", buildJsonArray { add("name"); add("target_amount") })
                },
            ))
            add(toolDefinition(
                name = "add_goal_progress",
                description = "Add to the saved amount of an existing goal.",
                parameters = buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        put("name", buildJsonObject { put("type", "string") })
                        put("amount", buildJsonObject { put("type", "number") })
                    })
                    put("required", buildJsonArray { add("name"); add("amount") })
                },
            ))
            add(toolDefinition(
                name = "list_goals",
                description = "List all savings goals with target and saved amount.",
                parameters = buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject { })
                },
            ))
            add(toolDefinition(
                name = "add_bill",
                description = "Add a recurring or one-off upcoming bill with a due date.",
                parameters = buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        put("name", buildJsonObject { put("type", "string") })
                        put("amount", buildJsonObject { put("type", "number") })
                        put("due_on", buildJsonObject {
                            put("type", "string")
                            put("description", "ISO date YYYY-MM-DD.")
                        })
                        put("recurring", buildJsonObject {
                            put("type", "string")
                            put("description", "\"true\" if monthly recurring, else \"false\".")
                        })
                    })
                    put("required", buildJsonArray { add("name"); add("amount"); add("due_on") })
                },
            ))
            add(toolDefinition(
                name = "list_bills",
                description = "List upcoming unpaid bills sorted by due date.",
                parameters = buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject { })
                },
            ))
            add(toolDefinition(
                name = "set_currency",
                description = "Switch and automatically convert all displayed charts, totals, budgets and transactions to RUB, EUR, or USD.",
                parameters = buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        put("currency", buildJsonObject {
                            put("type", "string")
                            put("enum", buildJsonArray { add("RUB"); add("EUR"); add("USD") })
                        })
                        put("rub_per_unit", buildJsonObject {
                            put("type", "number")
                            put("description", "Optional custom exchange rate in RUB per 1 unit of target currency.")
                        })
                    })
                    put("required", buildJsonArray { add("currency") })
                },
            ))
        }
    }
}
