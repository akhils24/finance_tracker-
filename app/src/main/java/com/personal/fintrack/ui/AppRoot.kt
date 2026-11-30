package com.personal.fintrack.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBox
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.personal.fintrack.ui.accounts.AccountsScreen
import com.personal.fintrack.ui.accounts.EditAccountScreen
import com.personal.fintrack.ui.categories.CategoriesScreen
import com.personal.fintrack.ui.dashboard.DashboardScreen
import com.personal.fintrack.ui.settings.SettingsScreen
import com.personal.fintrack.ui.transactions.EditTransactionScreen
import com.personal.fintrack.ui.transactions.TransactionsScreen

private enum class Tab(val route: String, val label: String, val icon: ImageVector) {
    HOME("home", "Home", Icons.Filled.Home),
    TXNS("txns", "Transactions", Icons.AutoMirrored.Filled.List),
    ACCOUNTS("accounts", "Accounts", Icons.Filled.AccountBox),
    SETTINGS("settings", "Settings", Icons.Filled.Settings),
}

@Composable
fun AppRoot() {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val showBar = Tab.entries.any { it.route == route }

    fun editTxn(id: Long) = nav.navigate("txn?id=$id")
    fun editAccount(id: Long) = nav.navigate("account?id=$id")

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            if (showBar) {
                NavigationBar {
                    Tab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = route == tab.route,
                            onClick = {
                                nav.navigate(tab.route) {
                                    popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(tab.icon, contentDescription = null) },
                            label = { Text(tab.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(nav, startDestination = Tab.HOME.route, modifier = Modifier.padding(bottom = padding.calculateBottomPadding())) {
            composable(Tab.HOME.route) {
                DashboardScreen(
                    onAdd = { editTxn(0) },
                    onOpenTxn = ::editTxn,
                    onSeeAll = { nav.navigate(Tab.TXNS.route) { launchSingleTop = true } },
                )
            }
            composable(Tab.TXNS.route) { TransactionsScreen(onOpenTxn = ::editTxn, onAdd = { editTxn(0) }) }
            composable(Tab.ACCOUNTS.route) { AccountsScreen(onEdit = ::editAccount) }
            composable(Tab.SETTINGS.route) { SettingsScreen(onCategories = { nav.navigate("categories") }) }
            composable(
                "txn?id={id}",
                arguments = listOf(navArgument("id") { type = NavType.LongType; defaultValue = 0L }),
            ) { entry ->
                EditTransactionScreen(id = entry.arguments?.getLong("id") ?: 0L, onDone = { nav.popBackStack() })
            }
            composable(
                "account?id={id}",
                arguments = listOf(navArgument("id") { type = NavType.LongType; defaultValue = 0L }),
            ) { entry ->
                EditAccountScreen(id = entry.arguments?.getLong("id") ?: 0L, onDone = { nav.popBackStack() })
            }
            composable("categories") { CategoriesScreen(onBack = { nav.popBackStack() }) }
        }
    }
}
