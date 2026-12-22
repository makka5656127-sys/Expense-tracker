package com.mintwise.expense.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.mintwise.expense.MintwiseApp
import com.mintwise.expense.agent.AgentAction
import com.mintwise.expense.agent.ExpenseAgent
import com.mintwise.expense.agent.QwenClient
import com.mintwise.expense.data.AgentLogEntity
import com.mintwise.expense.data.AppCurrency
import com.mintwise.expense.data.AppDatabase
import com.mintwise.expense.data.BillEntity
import com.mintwise.expense.data.BudgetEntity
import com.mintwise.expense.data.ExpenseRepository
import com.mintwise.expense.data.FundEntity
import com.mintwise.expense.data.GoalEntity
import com.mintwise.expense.data.MonthSummary
import com.mintwise.expense.data.PendingNotificationTx
import com.mintwise.expense.data.SettingsStore
import com.mintwise.expense.data.TransactionEntity
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class ArchiveMode { DAY, MONTH, YEAR }

data class DashboardState(
    val month: String,
    val summary: MonthSummary,
    val budgets: List<BudgetEntity>,
    val spent: Map<String, Double>,
    val transactions: List<TransactionEntity>,
    val funds: List<FundEntity>,
    val log: List<AgentLogEntity>,
    val goals: List<GoalEntity>,
    val bills: List<BillEntity>,
    val hasToken: Boolean,
    val currency: AppCurrency = AppCurrency.RUB,
    val rubPerUnit: Double = 1.0,
)

data class OracleState(
    val pending: Boolean = false,
    val lastReply: String? = null,
    val lastActions: List<AgentAction> = emptyList(),
    val lastError: String? = null,
)

private data class MoneySnapshot(
    val budgets: List<BudgetEntity>,
    val transactions: List<TransactionEntity>,
    val spent: Map<String, Double>,
    val income: Double,
    val expense: Double,
)

private data class ExtrasSnapshot(
    val funds: List<FundEntity>,
    val log: List<AgentLogEntity>,
    val goals: List<GoalEntity>,
    val bills: List<BillEntity>,
)

@OptIn(ExperimentalCoroutinesApi::class)
class ExpenseViewModel(
    private val app: MintwiseApp,
) : ViewModel() {

    private val repo: ExpenseRepository = app.repository
    private val agent: ExpenseAgent = app.agent
    private val settings: SettingsStore = app.settings
    private val db: AppDatabase = AppDatabase.get(app)

    private val _month = MutableStateFlow(ExpenseRepository.currentMonth())
    val month: StateFlow<String> = _month.asStateFlow()

    private val _archiveMode = MutableStateFlow(ArchiveMode.MONTH)
    val archiveMode: StateFlow<ArchiveMode> = _archiveMode.asStateFlow()

    private val _selectedDate = MutableStateFlow(ExpenseRepository.today())
    val selectedDate: StateFlow<String> = _selectedDate.asStateFlow()

    private val _selectedYear = MutableStateFlow(ExpenseRepository.currentMonth().take(4))
    val selectedYear: StateFlow<String> = _selectedYear.asStateFlow()

    private val _oracle = MutableStateFlow(OracleState())
    val oracle: StateFlow<OracleState> = _oracle.asStateFlow()

    val apiKey: StateFlow<String> = settings.apiKeyFlow
        .map { it.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    val baseUrl: StateFlow<String> = settings.baseUrlFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, QwenClient.DEFAULT_BASE_URL)

    val modelId: StateFlow<String> = settings.modelFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, QwenClient.DEFAULT_MODEL)


    val currency: StateFlow<AppCurrency> = settings.currencyFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppCurrency.RUB)

    val usdRate: StateFlow<Double> = settings.usdRateFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppCurrency.USD.defaultRubPerUnit)

    val eurRate: StateFlow<Double> = settings.eurRateFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppCurrency.EUR.defaultRubPerUnit)

    val darkTheme: StateFlow<Boolean> = settings.darkThemeFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val language: StateFlow<String> = settings.languageFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, "ru")

    val autoCaptureEnabled: StateFlow<Boolean> = settings.autoCaptureEnabledFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val allowedPackages: StateFlow<Set<String>> = settings.allowedPackagesFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    val pendingReviews: StateFlow<List<PendingNotificationTx>> = settings.pendingReviewsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val notifLogs: StateFlow<List<String>> = settings.notifLogsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val lastSeenApp: StateFlow<String> = settings.lastSeenAppFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    val archiveTransactions: StateFlow<List<TransactionEntity>> = combine(
        _archiveMode,
        _selectedDate,
        _month,
        _selectedYear,
    ) { mode, date, month, year ->
        Triple(mode, when (mode) {
            ArchiveMode.DAY -> date
            ArchiveMode.MONTH -> month
            ArchiveMode.YEAR -> year
        }, month)
    }.flatMapLatest { (mode, key, _) ->
        when (mode) {
            ArchiveMode.DAY -> db.transactionDao().observeForDate(key, 100)
            ArchiveMode.MONTH -> db.transactionDao().observeForMonth(key, 100)
            ArchiveMode.YEAR -> db.transactionDao().observeForYear(key, 200)
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val dashboard: StateFlow<DashboardState?> = _month.flatMapLatest { m ->
        val moneyFlow = combine(
            db.budgetDao().observeForMonth(m),
            db.transactionDao().observeForMonth(m, 50),
            db.transactionDao().observeCategoryTotals(m),
            db.transactionDao().observeIncome(m),
            db.transactionDao().observeExpense(m),
        ) { budgets, txs, totals, income, expense ->
            MoneySnapshot(
                budgets = budgets,
                transactions = txs,
                spent = totals.associate { it.category to it.total },
                income = income,
                expense = expense,
            )
        }
        val extrasFlow = combine(
            db.fundDao().observeAll(),
            db.agentLogDao().observeRecent(8),
            db.goalDao().observeAll(),
            db.billDao().observeUpcoming(),
        ) { funds, log, goals, bills ->
            ExtrasSnapshot(funds, log, goals, bills)
        }
        val displayCurrencyFlow = combine(settings.currencyFlow, settings.usdRateFlow, settings.eurRateFlow) { curr, usd, eur -> val rate = when (curr) { AppCurrency.RUB -> 1.0; AppCurrency.USD -> usd; AppCurrency.EUR -> eur }; curr to rate }
        combine(moneyFlow, extrasFlow, settings.apiKeyFlow, displayCurrencyFlow) { money, extras, key , disp->
            DashboardState(
                month = m,
                summary = MonthSummary(
                    month = m,
                    income = money.income,
                    expense = money.expense,
                    net = money.income - money.expense,
                    budgeted = money.budgets.sumOf { it.amount },
                ),
                budgets = money.budgets,
                spent = money.spent,
                transactions = money.transactions,
                funds = extras.funds,
                log = extras.log,
                goals = extras.goals,
                bills = extras.bills,
                hasToken = !key.isNullOrBlank(),
                currency = disp.first,
                rubPerUnit = disp.second,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun setMonth(m: String) { _month.value = m }

    fun setLanguage(lang: String) {
        viewModelScope.launch { settings.setLanguage(lang) }
    }

    fun setArchiveMode(mode: ArchiveMode) {
        _archiveMode.value = mode
    }

    fun clearCurrentMonth() {
        val target = _month.value
        viewModelScope.launch(Dispatchers.IO) {
            repo.clearMonth(target)
        }
    }

    fun stepPeriod(delta: Int) {
        val cal = Calendar.getInstance()
        when (_archiveMode.value) {
            ArchiveMode.DAY -> {
                val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
                runCatching { fmt.parse(_selectedDate.value) }.getOrNull()?.let { cal.time = it }
                cal.add(Calendar.DAY_OF_MONTH, delta)
                _selectedDate.value = fmt.format(cal.time)
            }
            ArchiveMode.MONTH -> {
                val fmt = SimpleDateFormat("yyyy-MM", Locale.US)
                runCatching { fmt.parse(_month.value) }.getOrNull()?.let { cal.time = it }
                cal.add(Calendar.MONTH, delta)
                _month.value = fmt.format(cal.time)
            }
            ArchiveMode.YEAR -> {
                val yr = _selectedYear.value.toIntOrNull() ?: cal.get(Calendar.YEAR)
                _selectedYear.value = (yr + delta).toString()
            }
        }
    }

    fun ask(input: String) {
        val trimmed = input.trim()
        if (trimmed.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            _oracle.value = OracleState(pending = true)
            try {
                val result = agent.converse(
                    apiKey = apiKey.value,
                    userInput = trimmed,
                    baseUrl = baseUrl.value,
                    model = modelId.value,
                )
                _oracle.value = OracleState(
                    pending = false,
                    lastReply = result.reply,
                    lastActions = result.actions,
                )
            } catch (e: Exception) {
                _oracle.value = OracleState(
                    pending = false,
                    lastError = friendlyError(e.message),
                )
            }
        }
    }

    fun setApiKey(value: String) {
        viewModelScope.launch { settings.setApiKey(value) }
    }

    fun clearApiKey() {
        viewModelScope.launch { settings.clearApiKey() }
    }

    fun setEndpointConfig(url: String, model: String) {
        viewModelScope.launch {
            settings.setBaseUrl(url)
            settings.setModel(model)
        }
    }

    fun resetEndpointDefaults() {
        viewModelScope.launch { settings.resetEndpointDefaults() }
    }

    fun setCurrency(c: AppCurrency) {
        viewModelScope.launch { settings.setCurrency(c) }
    }

    fun setDarkTheme(enabled: Boolean) {
        viewModelScope.launch { settings.setDarkTheme(enabled) }
    }

    fun setAutoCaptureEnabled(enabled: Boolean) {
        viewModelScope.launch { settings.setAutoCaptureEnabled(enabled) }
    }

    fun toggleAllowedPackage(pkg: String) {
        viewModelScope.launch { settings.toggleAllowedPackage(pkg) }
    }

    fun clearNotifLogs() {
        viewModelScope.launch { settings.clearNotifLogs() }
    }

    fun approvePendingReview(item: PendingNotificationTx) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.recordTransaction(
                amount = item.amount,
                kind = if (item.kind == "income") "income" else "expense",
                category = item.category,
                description = item.description,
                occurredOn = item.occurredOn,
                rawInput = item.rawText,
            )
            settings.removePendingReview(item.id)
        }
    }

    fun dismissPendingReview(id: String) {
        viewModelScope.launch { settings.removePendingReview(id) }
    }

    fun setBudgetManual(category: String, amount: Double, note: String?) {
        viewModelScope.launch { repo.setBudget(category, amount, note = note) }
    }

    fun deleteBudget(id: Long) {
        viewModelScope.launch { repo.deleteBudget(id) }
    }

    fun deleteGoal(id: Long) {
        viewModelScope.launch { repo.deleteGoal(id) }
    }

    fun markBillPaid(id: Long) {
        viewModelScope.launch { repo.markBillPaid(id) }
    }

    fun deleteBill(id: Long) {
        viewModelScope.launch { repo.deleteBill(id) }
    }

    private fun friendlyError(raw: String?): String {
        val msg = raw.orEmpty()
        return when {
            "429" in msg -> "Hit Qwen's rate limit. Wait a moment and try again."
            "401" in msg || "403" in msg ->
                "Qwen rejected the API key. Check Settings."
            "404" in msg ->
                "Endpoint or model not found. Verify Base URL and Model ID in Settings."
            "500" in msg || "502" in msg || "503" in msg || "504" in msg ->
                "Qwen API is temporarily unavailable. Try again shortly."
            msg.isBlank() -> "Agent could not be reached."
            else -> msg
        }
    }

    class Factory(private val app: MintwiseApp) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            ExpenseViewModel(app) as T
    }
}
