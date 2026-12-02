package com.personal.fintrack.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.AccountBox
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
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
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.personal.fintrack.data.model.TxnKind
import com.personal.fintrack.ui.accounts.EditAccountScreen
import com.personal.fintrack.ui.accounts.MoneyScreen
import com.personal.fintrack.ui.accounts.MoneyTab
import com.personal.fintrack.ui.capture.CaptureSetupScreen
import com.personal.fintrack.ui.categories.CategoriesScreen
import com.personal.fintrack.ui.review.ReviewScreen
import com.personal.fintrack.ui.dashboard.DashboardScreen
import com.personal.fintrack.ui.people.PersonScreen
import com.personal.fintrack.ui.plan.PlanScreen
import com.personal.fintrack.ui.pots.EditPotScreen
import com.personal.fintrack.ui.settings.SettingsScreen
import com.personal.fintrack.ui.transactions.EditTransactionScreen
import com.personal.fintrack.ui.transactions.TransactionsScreen
import com.personal.fintrack.ui.transactions.TxnPrefill

/** [pattern] is the registered route (with optional args); [route] is what we navigate to. */
private enum class Tab(val route: String, val pattern: String, val label: String, val icon: ImageVector) {
    HOME("home", "home", "Home", Icons.Filled.Home),
    TXNS("txns", "txns", "Transactions", Icons.AutoMirrored.Filled.List),
    PLAN("plan", "plan", "Plan", Icons.Filled.DateRange),
    MONEY("money", "money?tab={tab}", "Money", Icons.Filled.AccountBox),
    SETTINGS("settings", "settings", "Settings", Icons.Filled.Settings),
}

private fun NavHostController.goToTab(route: String) = navigate(route) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

@Composable
fun AppRoot() {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val showBar = Tab.entries.any { it.pattern == route }

    fun editTxn(id: Long) = nav.navigate("txn?id=$id")
    fun editAccount(id: Long) = nav.navigate("account?id=$id")
    fun editPot(id: Long) = nav.navigate("pot?id=$id")
    fun openPerson(id: Long) = nav.navigate("person/$id")

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            if (showBar) {
                NavigationBar {
                    Tab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = route == tab.pattern,
                            onClick = { nav.goToTab(tab.route) },
                            icon = { Icon(tab.icon, contentDescription = null) },
                            label = { Text(tab.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(nav, startDestination = Tab.HOME.pattern, modifier = Modifier.padding(bottom = padding.calculateBottomPadding())) {
            composable(Tab.HOME.pattern) {
                DashboardScreen(
                    onAdd = { editTxn(0) },
                    onOpenTxn = ::editTxn,
                    onSeeAll = { nav.goToTab(Tab.TXNS.route) },
                    onOpenPots = { nav.navigate("money?tab=${MoneyTab.POTS.name}") { launchSingleTop = true } },
                    onOpenReview = { nav.navigate("review") },
                    onOpenCapture = { nav.navigate("capture") },
                    onOpenPlan = { nav.goToTab(Tab.PLAN.route) },
                )
            }
            composable(Tab.PLAN.pattern) { PlanScreen() }
            composable(Tab.TXNS.pattern) { TransactionsScreen(onOpenTxn = ::editTxn, onAdd = { editTxn(0) }) }
            composable(
                Tab.MONEY.pattern,
                arguments = listOf(navArgument("tab") { type = NavType.StringType; defaultValue = MoneyTab.ACCOUNTS.name }),
            ) { entry ->
                val tab = runCatching { MoneyTab.valueOf(entry.arguments?.getString("tab").orEmpty()) }.getOrDefault(MoneyTab.ACCOUNTS)
                MoneyScreen(tab, onEditAccount = ::editAccount, onEditPot = ::editPot, onOpenPerson = ::openPerson)
            }
            composable(Tab.SETTINGS.pattern) {
                SettingsScreen(
                    onCategories = { nav.navigate("categories") },
                    onCapture = { nav.navigate("capture") },
                    onReview = { nav.navigate("review") },
                )
            }
            composable("review") { ReviewScreen(onBack = { nav.popBackStack() }, onEdit = ::editTxn) }
            composable("capture") { CaptureSetupScreen(onBack = { nav.popBackStack() }, onReview = { nav.navigate("review") }) }
            composable(
                "txn?id={id}&kind={kind}&person={person}&amount={amount}",
                arguments = listOf(
                    navArgument("id") { type = NavType.LongType; defaultValue = 0L },
                    navArgument("kind") { type = NavType.StringType; defaultValue = "" },
                    navArgument("person") { type = NavType.LongType; defaultValue = 0L },
                    navArgument("amount") { type = NavType.LongType; defaultValue = 0L },
                ),
            ) { entry ->
                val args = entry.arguments
                val prefill = TxnPrefill(
                    kind = runCatching { TxnKind.valueOf(args?.getString("kind").orEmpty()) }.getOrNull(),
                    personId = args?.getLong("person")?.takeIf { it > 0 },
                    amountPaise = args?.getLong("amount")?.takeIf { it > 0 },
                )
                EditTransactionScreen(id = args?.getLong("id") ?: 0L, prefill = prefill, onDone = { nav.popBackStack() })
            }
            composable(
                "account?id={id}",
                arguments = listOf(navArgument("id") { type = NavType.LongType; defaultValue = 0L }),
            ) { entry ->
                EditAccountScreen(id = entry.arguments?.getLong("id") ?: 0L, onDone = { nav.popBackStack() })
            }
            composable(
                "pot?id={id}",
                arguments = listOf(navArgument("id") { type = NavType.LongType; defaultValue = 0L }),
            ) { entry ->
                EditPotScreen(id = entry.arguments?.getLong("id") ?: 0L, onDone = { nav.popBackStack() })
            }
            composable(
                "person/{id}",
                arguments = listOf(navArgument("id") { type = NavType.LongType }),
            ) { entry ->
                PersonScreen(
                    id = entry.arguments?.getLong("id") ?: 0L,
                    onBack = { nav.popBackStack() },
                    onOpenTxn = ::editTxn,
                    onRecordRepayment = { kind, personId, amount ->
                        nav.navigate("txn?id=0&kind=${kind.name}&person=$personId&amount=$amount")
                    },
                )
            }
            composable("categories") { CategoriesScreen(onBack = { nav.popBackStack() }) }
        }
    }
}
