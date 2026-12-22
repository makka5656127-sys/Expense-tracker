package com.mintwise.expense.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mintwise.expense.R
import java.util.Locale

@Composable
fun localizedCategory(category: String): String = when (category.trim().lowercase(Locale.ROOT)) {
    "food" -> stringResource(R.string.category_food)
    "transport" -> stringResource(R.string.category_transport)
    "entertainment" -> stringResource(R.string.category_entertainment)
    "bills" -> stringResource(R.string.category_bills)
    "shopping" -> stringResource(R.string.category_shopping)
    "utilities" -> stringResource(R.string.category_utilities)
    "health" -> stringResource(R.string.category_health)
    "travel" -> stringResource(R.string.category_travel)
    "subscriptions" -> stringResource(R.string.category_subscriptions)
    "income" -> stringResource(R.string.category_income)
    "misc" -> stringResource(R.string.category_misc)
    else -> category
}
