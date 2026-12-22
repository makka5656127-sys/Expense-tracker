package com.mintwise.expense

import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.mintwise.expense.ui.BottomBar
import com.mintwise.expense.ui.BudgetScreen
import com.mintwise.expense.ui.DashboardScreen
import com.mintwise.expense.ui.ExpenseViewModel
import com.mintwise.expense.ui.SettingsScreen
import com.mintwise.expense.ui.TransactionsScreen
import com.mintwise.expense.ui.theme.MintwiseTheme
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val app = MintwiseApp.get()
            val darkTheme by app.settings.darkThemeFlow.collectAsState(initial = false)
            val language by app.settings.languageFlow.collectAsState(initial = "ru")
            val baseContext = LocalContext.current
            val localizedConfig = remember(language) {
                Configuration(baseContext.resources.configuration).apply {
                    setLocale(Locale(language))
                }
            }
            remember(language) {
                @Suppress("DEPRECATION")
                baseContext.resources.updateConfiguration(
                    localizedConfig,
                    baseContext.resources.displayMetrics,
                )
                true
            }
            CompositionLocalProvider(
                LocalConfiguration provides localizedConfig,
            ) {
                MintwiseTheme(darkTheme = darkTheme) {
                    Surface(modifier = Modifier.fillMaxSize(), color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                        AppRoot()
                    }
                }
            }
        }
    }
}

@Composable
private fun AppRoot() {
    val app = MintwiseApp.get()
    val viewModel: ExpenseViewModel = viewModel(factory = ExpenseViewModel.Factory(app))
    val nav = rememberNavController()

    Scaffold(
        bottomBar = { BottomBar(navController = nav) },
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            NavHost(
                navController = nav,
                startDestination = "dashboard",
                enterTransition = { EnterTransition.None },
                exitTransition = { ExitTransition.None },
                popEnterTransition = { EnterTransition.None },
                popExitTransition = { ExitTransition.None },
            ) {
                composable("dashboard") { DashboardScreen(viewModel) }
                composable("budget") { BudgetScreen(viewModel) }
                composable("ledger") { TransactionsScreen(viewModel) }
                composable("settings") { SettingsScreen(viewModel) }
            }
        }
    }
}
