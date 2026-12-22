package com.mintwise.expense.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.mintwise.expense.R
import com.mintwise.expense.agent.ExpenseNotificationListener
import com.mintwise.expense.agent.QwenClient
import com.mintwise.expense.data.AppCurrency
import com.mintwise.expense.ui.theme.Expense
import com.mintwise.expense.ui.theme.Income
import com.mintwise.expense.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(viewModel: ExpenseViewModel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val activeCurrency by viewModel.currency.collectAsState()
    val darkTheme by viewModel.darkTheme.collectAsState()
    val activeLanguage by viewModel.language.collectAsState()
    val autoCapture by viewModel.autoCaptureEnabled.collectAsState()
    val allowedPackages by viewModel.allowedPackages.collectAsState()
    val pendingReviews by viewModel.pendingReviews.collectAsState()
    val notifLogs by viewModel.notifLogs.collectAsState()
    val lastSeenApp by viewModel.lastSeenApp.collectAsState()
    val isRu = activeLanguage == "ru"
    val savedKey by viewModel.apiKey.collectAsState()
    val savedBaseUrl by viewModel.baseUrl.collectAsState()
    val savedModelId by viewModel.modelId.collectAsState()

    var hasNotifAccess by remember {
        mutableStateOf(ExpenseNotificationListener.isAccessEnabled(context))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasNotifAccess = ExpenseNotificationListener.isAccessEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var installedApps by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    LaunchedEffect(Unit) {
        installedApps = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(intent, 0)
                .mapNotNull { ri ->
                    val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                    if (pkg == context.packageName) return@mapNotNull null
                    val label = ri.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() } ?: pkg
                    label to pkg
                }
                .distinctBy { it.second }
                .sortedBy { it.first.lowercase() }
        }
    }

    var appSearch by remember { mutableStateOf("") }
    var showAppPicker by remember { mutableStateOf(false) }

    var keyDraft by remember { mutableStateOf("") }
    var baseUrlDraft by remember { mutableStateOf(QwenClient.DEFAULT_BASE_URL) }
    var modelDraft by remember { mutableStateOf(QwenClient.DEFAULT_MODEL) }
    var revealed by remember { mutableStateOf(false) }
    var keySaved by remember { mutableStateOf(false) }
    var configSaved by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()

    LaunchedEffect(savedKey) {
        if (keyDraft.isEmpty()) keyDraft = savedKey
    }
    LaunchedEffect(savedBaseUrl) {
        baseUrlDraft = savedBaseUrl
    }
    LaunchedEffect(savedModelId) {
        modelDraft = savedModelId
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.displayMedium)

        Card(
            modifier = Modifier.fillMaxWidth(),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (isRu) "Автоучёт из уведомлений" else "Notification Auto-Capture",
                    style = MaterialTheme.typography.headlineSmall,
                )
                if (hasNotifAccess) {
                    Text(
                        if (isRu) "Доступ к уведомлениям выдан" else "Notification access granted",
                        color = Income,
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    Text(
                        if (isRu) {
                            "Доступ к уведомлениям отключён. Включите его, чтобы автоматически учитывать операции из банков и приложений."
                        } else {
                            "Notification access is disabled. Enable it to automatically track transactions from your apps."
                        },
                        color = Expense,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                    Text(
                        if (hasNotifAccess) {
                            if (isRu) "Открыть настройки доступа" else "Open access settings"
                        } else {
                            if (isRu) "Выдать доступ к уведомлениям" else "Grant notification access"
                        },
                    )
                }
                    OutlinedButton(
                        onClick = { ExpenseNotificationListener.requestRebindService(context) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (isRu) "Переподключить сервис" else "Reconnect service")
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        if (isRu) "Автоматический учёт расходов" else "Auto-capture expenses",
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = autoCapture,
                        onCheckedChange = { viewModel.setAutoCaptureEnabled(it) },
                    )
                }
                OutlinedTextField(
                    value = appSearch,
                    onValueChange = { appSearch = it },
                    label = { Text(if (isRu) "Поиск приложения" else "Search app") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(
                    onClick = { showAppPicker = !showAppPicker },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    val count = allowedPackages.size
                    Text(
                        if (isRu) {
                            if (showAppPicker) "Скрыть список (выбрано: $count)" else "Выбрано приложений: $count"
                        } else {
                            if (showAppPicker) "Hide app list (selected: $count)" else "Selected apps: $count"
                        },
                    )
                }
                if (appSearch.isNotBlank() || showAppPicker) {
                    val query = appSearch.trim().lowercase()
                    val filteredAll = installedApps
                        .filter { (label, pkg) ->
                            query.isEmpty() || label.lowercase().contains(query) || pkg.lowercase().contains(query)
                        }
                        .sortedWith(
                            compareByDescending<Pair<String, String>> { it.second in allowedPackages }
                                .thenBy { it.first.lowercase() },
                        )
                    val filteredApps = if (query.isEmpty()) filteredAll.take(25) else filteredAll
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        filteredApps.forEach { (label, pkg) ->
                            val checked = pkg in allowedPackages
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { viewModel.toggleAllowedPackage(pkg) },
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(label, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        pkg,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondary,
                                    )
                                }
                            }
                        }
                    }
                }
                HorizontalDivider()
                Text(
                    if (isRu) "Последние события уведомлений" else "Recent notification events",
                    style = MaterialTheme.typography.labelLarge,
                )
                if (notifLogs.isEmpty()) {
                    Text(
                        "Пока ни одного уведомления от выбранных приложений не получено",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        notifLogs.forEach { entry ->
                            Text(
                                entry,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                            )
                        }
                    }
                    OutlinedButton(onClick = { viewModel.clearNotifLogs() }) {
                        Text(if (isRu) "Очистить лог" else "Clear log")
                    }
                }
                if (lastSeenApp.isNotBlank()) {
                    Text(
                        "Последнее полученное приложение: $lastSeenApp",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                    )
                }
            }
        }

        if (pendingReviews.isNotEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        if (isRu) "На ручной проверке" else "Pending Review",
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    pendingReviews.forEachIndexed { index, item ->
                        if (index > 0) HorizontalDivider()
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                item.appName,
                                style = MaterialTheme.typography.labelLarge,
                                color = TextSecondary,
                            )
                            Text(
                                item.description,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(
                                "%.2f".format(item.amount) + " ₽",
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (item.kind == "income") Income else Expense,
                            )
                            if (item.reason.isNotBlank()) {
                                Text(
                                    item.reason,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { viewModel.approvePendingReview(item) }) {
                                    Text(if (isRu) "Записать" else "Approve")
                                }
                                OutlinedButton(onClick = { viewModel.dismissPendingReview(item.id) }) {
                                    Text(if (isRu) "Пропустить" else "Dismiss")
                                }
                            }
                        }
                    }
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Валюта / Currency", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Выберите валюту отображения. Графики и суммы пересчитываются автоматически.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val currencies = listOf(
                        AppCurrency.RUB to "₽ RUB",
                        AppCurrency.EUR to "€ EUR",
                        AppCurrency.USD to "$ USD",
                    )
                    currencies.forEach { (curr, label) ->
                        if (activeCurrency == curr) {
                            Button(onClick = { viewModel.setCurrency(curr) }) {
                                Text(label)
                            }
                        } else {
                            OutlinedButton(onClick = { viewModel.setCurrency(curr) }) {
                                Text(label)
                            }
                        }
                    }
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Тема оформления / Theme", style = MaterialTheme.typography.headlineSmall)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text("Тёмная тема", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            if (darkTheme) "Включена (тёмный режим)" else "Выключена (светлый режим)",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                    }
                    Switch(
                        checked = darkTheme,
                        onCheckedChange = { viewModel.setDarkTheme(it) },
                    )
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Язык / Language", style = MaterialTheme.typography.headlineSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (activeLanguage == "ru") {
                        Button(onClick = { viewModel.setLanguage("ru") }) {
                            Text("Русский")
                        }
                    } else {
                        OutlinedButton(onClick = { viewModel.setLanguage("ru") }) {
                            Text("Русский")
                        }
                    }
                    if (activeLanguage == "en") {
                        Button(onClick = { viewModel.setLanguage("en") }) {
                            Text("English")
                        }
                    } else {
                        OutlinedButton(onClick = { viewModel.setLanguage("en") }) {
                            Text("English")
                        }
                    }
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.settings_api_key_title), style = MaterialTheme.typography.headlineSmall)
                Text(
                    stringResource(R.string.settings_api_key_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                )
                OutlinedTextField(
                    value = keyDraft,
                    onValueChange = { keyDraft = it; keySaved = false },
                    label = { Text(stringResource(R.string.settings_api_key_label)) },
                    singleLine = true,
                    visualTransformation = if (revealed) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { revealed = !revealed }) {
                            Icon(
                                if (revealed) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = null,
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            viewModel.setApiKey(keyDraft)
                            keySaved = true
                        },
                        enabled = keyDraft.isNotBlank(),
                    ) { Text(stringResource(R.string.action_save)) }
                    OutlinedButton(
                        onClick = {
                            viewModel.clearApiKey()
                            keyDraft = ""
                            keySaved = false
                        },
                    ) { Text(stringResource(R.string.action_clear)) }
                }
                if (keySaved) {
                    Text(stringResource(R.string.settings_saved), color = Income, style = MaterialTheme.typography.bodySmall)
                }
                if (savedKey.isNotBlank()) {
                    Text(
                        stringResource(R.string.settings_active_key, savedKey.take(8), savedKey.length),
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                    )
                } else {
                    Text(
                        stringResource(R.string.settings_no_api_key),
                        color = Expense,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.settings_endpoint_title), style = MaterialTheme.typography.headlineSmall)
                Text(
                    stringResource(R.string.settings_endpoint_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                )
                OutlinedTextField(
                    value = baseUrlDraft,
                    onValueChange = { baseUrlDraft = it; configSaved = false },
                    label = { Text(stringResource(R.string.settings_base_url_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = modelDraft,
                    onValueChange = { modelDraft = it; configSaved = false },
                    label = { Text(stringResource(R.string.settings_model_id_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            viewModel.setEndpointConfig(baseUrlDraft, modelDraft)
                            configSaved = true
                        },
                        enabled = baseUrlDraft.isNotBlank() && modelDraft.isNotBlank(),
                    ) { Text(stringResource(R.string.action_save)) }
                    OutlinedButton(
                        onClick = {
                            viewModel.resetEndpointDefaults()
                            baseUrlDraft = QwenClient.DEFAULT_BASE_URL
                            modelDraft = QwenClient.DEFAULT_MODEL
                            configSaved = false
                        },
                    ) { Text(stringResource(R.string.action_reset_defaults)) }
                }
                if (configSaved) {
                    Text(stringResource(R.string.settings_endpoint_saved), color = Income, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.settings_about_title), style = MaterialTheme.typography.headlineSmall)
                Text(
                    stringResource(R.string.settings_about_desc),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    stringResource(R.string.settings_about_meta, savedModelId, savedBaseUrl),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                )
            }
        }
    }
}
