package com.mintwise.expense.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mintwise.expense.R
import com.mintwise.expense.data.AppCurrency
import com.mintwise.expense.ui.theme.Expense
import com.mintwise.expense.ui.theme.Income
import com.mintwise.expense.ui.theme.TextSecondary

@Composable
fun TransactionsScreen(viewModel: ExpenseViewModel) {
    val state by viewModel.dashboard.collectAsState()
    val archiveMode by viewModel.archiveMode.collectAsState()
    val selectedDate by viewModel.selectedDate.collectAsState()
    val selectedMonth by viewModel.month.collectAsState()
    val selectedYear by viewModel.selectedYear.collectAsState()
    val txs by viewModel.archiveTransactions.collectAsState()
    val lang by viewModel.language.collectAsState()
    val isRu = lang == "ru"

    var showResetDialog by remember { mutableStateOf(false) }

    val periodLabel = when (archiveMode) {
        ArchiveMode.DAY -> selectedDate
        ArchiveMode.MONTH -> selectedMonth
        ArchiveMode.YEAR -> selectedYear
    }

    val currency = state?.currency ?: AppCurrency.RUB
    val rubPerUnit = state?.rubPerUnit ?: 1.0

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = {
                Text(if (isRu) "Сбросить месяц?" else "Reset month?")
            },
            text = {
                Text(
                    if (isRu) {
                        "Все операции за $selectedMonth будут удалены без возможности восстановления."
                    } else {
                        "All transactions for $selectedMonth will be permanently deleted."
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.clearCurrentMonth()
                        showResetDialog = false
                    }
                ) {
                    Text(
                        if (isRu) "Сбросить" else "Reset",
                        color = Expense,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text(if (isRu) "Отмена" else "Cancel")
                }
            },
        )
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.ledger_title),
                    style = MaterialTheme.typography.displayMedium,
                )
                Text(
                    periodLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
            }
            FilledTonalIconButton(
                onClick = { showResetDialog = true },
                shape = CircleShape,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ),
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = if (isRu) "Сбросить месяц" else "Reset month",
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = archiveMode == ArchiveMode.DAY,
                onClick = { viewModel.setArchiveMode(ArchiveMode.DAY) },
                label = { Text(if (isRu) "День" else "Day") },
            )
            FilterChip(
                selected = archiveMode == ArchiveMode.MONTH,
                onClick = { viewModel.setArchiveMode(ArchiveMode.MONTH) },
                label = { Text(if (isRu) "Месяц" else "Month") },
            )
            FilterChip(
                selected = archiveMode == ArchiveMode.YEAR,
                onClick = { viewModel.setArchiveMode(ArchiveMode.YEAR) },
                label = { Text(if (isRu) "Год" else "Year") },
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { viewModel.stepPeriod(-1) }) {
                Icon(
                    imageVector = Icons.Default.KeyboardArrowLeft,
                    contentDescription = if (isRu) "Предыдущий период" else "Previous period",
                )
            }
            Text(
                periodLabel,
                style = MaterialTheme.typography.titleMedium,
            )
            IconButton(onClick = { viewModel.stepPeriod(1) }) {
                Icon(
                    imageVector = Icons.Default.KeyboardArrowRight,
                    contentDescription = if (isRu) "Следующий период" else "Next period",
                )
            }
        }

        if (txs.isEmpty()) {
            Text(
                stringResource(R.string.ledger_empty),
                color = TextSecondary,
                modifier = Modifier.padding(top = 24.dp),
            )
        } else {
            Card(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            ) {
                LazyColumn(
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(txs) { tx ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(tx.description, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "${tx.occurredOn} · ${localizedCategory(tx.category)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "${if (tx.kind == "income") "+" else "-"}${formatMoney(tx.amount, currency, rubPerUnit)}",
                                color = if (tx.kind == "income") Income else Expense,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    }
                }
            }
        }
    }
}
