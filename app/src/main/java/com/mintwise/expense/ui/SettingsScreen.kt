package com.mintwise.expense.ui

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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.mintwise.expense.agent.QwenClient
import com.mintwise.expense.ui.theme.Expense
import com.mintwise.expense.ui.theme.Income
import com.mintwise.expense.ui.theme.TextSecondary

@Composable
fun SettingsScreen(viewModel: ExpenseViewModel) {
    val savedKey by viewModel.apiKey.collectAsState()
    val savedBaseUrl by viewModel.baseUrl.collectAsState()
    val savedModelId by viewModel.modelId.collectAsState()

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
        Text("Settings", style = MaterialTheme.typography.displayMedium)

        Card(
            modifier = Modifier.fillMaxWidth(),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Qwen API Key", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Paste your Alibaba Cloud Model Studio API key. Sent as " +
                        "Authorization: Bearer to the configured OpenAI-compatible endpoint. " +
                        "Stored locally in app-private DataStore (unencrypted) — suitable " +
                        "for personal test builds only.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                )
                OutlinedTextField(
                    value = keyDraft,
                    onValueChange = { keyDraft = it; keySaved = false },
                    label = { Text("API Key") },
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
                    ) { Text("Save") }
                    OutlinedButton(
                        onClick = {
                            viewModel.clearApiKey()
                            keyDraft = ""
                            keySaved = false
                        },
                    ) { Text("Clear") }
                }
                if (keySaved) {
                    Text("Saved.", color = Income, style = MaterialTheme.typography.bodySmall)
                }
                if (savedKey.isNotBlank()) {
                    Text(
                        "Active key: ${savedKey.take(8)}… (${savedKey.length} chars)",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                    )
                } else {
                    Text(
                        "No API key set — the agent stays silent until you add one.",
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
                Text("Endpoint & Model", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Regional Alibaba Cloud Model Studio OpenAI-compatible Base URL. " +
                        "The client appends /chat/completions automatically if omitted.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                )
                OutlinedTextField(
                    value = baseUrlDraft,
                    onValueChange = { baseUrlDraft = it; configSaved = false },
                    label = { Text("Base URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = modelDraft,
                    onValueChange = { modelDraft = it; configSaved = false },
                    label = { Text("Model ID") },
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
                    ) { Text("Save") }
                    OutlinedButton(
                        onClick = {
                            viewModel.resetEndpointDefaults()
                            baseUrlDraft = QwenClient.DEFAULT_BASE_URL
                            modelDraft = QwenClient.DEFAULT_MODEL
                            configSaved = false
                        },
                    ) { Text("Reset defaults") }
                }
                if (configSaved) {
                    Text("Endpoint settings saved.", color = Income, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("About", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Agentic records expenses, income, budgets, goals, and bills via an " +
                        "LLM agent (Alibaba Qwen / OpenAI-compatible API) that calls tools " +
                        "to mutate a local SQLite database. All data lives on this device.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    "Model: $savedModelId  ·  Endpoint: $savedBaseUrl",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                )
            }
        }
    }
}
