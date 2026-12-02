package com.personal.fintrack.ui.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.personal.fintrack.container
import com.personal.fintrack.data.Repository
import com.personal.fintrack.data.model.Category
import com.personal.fintrack.domain.MonthPlan
import com.personal.fintrack.domain.SafeToSpend
import com.personal.fintrack.ui.components.SectionCard
import com.personal.fintrack.ui.theme.LocalMoneyColors
import com.personal.fintrack.util.Money
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.YearMonth
import java.time.format.DateTimeFormatter

class PlanViewModel(private val repo: Repository) : ViewModel() {
    val month = MutableStateFlow(YearMonth.now())

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<PlanState?> = month
        .flatMapLatest { planState(repo, it) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setLimit(category: Category, paise: Long?) = viewModelScope.launch { repo.setCategoryLimit(category.id, paise) }
}

private val monthFmt = DateTimeFormatter.ofPattern("MMMM yyyy")
private val dayFmt = DateTimeFormatter.ofPattern("d MMM")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlanScreen() {
    val repo = LocalContext.current.container.repo
    val vm: PlanViewModel = viewModel { PlanViewModel(repo) }
    val month by vm.month.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<Category?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Plan") },
                actions = {
                    IconButton(onClick = { vm.month.value = month.minusMonths(1) }) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous month")
                    }
                    Text(month.format(monthFmt), style = MaterialTheme.typography.titleSmall)
                    IconButton(onClick = { vm.month.value = month.plusMonths(1) }) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next month")
                    }
                },
            )
        },
        contentWindowInsets = WindowInsets(0),
    ) { padding ->
        val s = state
        if (s == null || s.plan.month != month) {
            Row(Modifier.fillMaxWidth().padding(48.dp), horizontalArrangement = Arrangement.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { PlanCard(s.plan) }
            s.safe?.let { safe -> item { SafeToSpendCard(safe, s.plan) } }
            item {
                SectionCard("Category limits") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val p = s.plan
                        if (p.hasLimits) {
                            Line("Monthly limit (all categories)", Money.format(p.limitsTotalPaise), bold = true)
                            Line("Spent", Money.format(p.spentPaise))
                            if (p.noLimitSpentPaise > 0) {
                                Note("${Money.format(p.noLimitSpentPaise)} of it is in categories without a limit")
                            }
                        } else {
                            Note("Tap a category to give it a monthly limit. Your monthly limit is the total of these.")
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        s.allBudgets.forEach { b -> CategoryBudgetRow(b, onClick = { editing = b.category }) }
                    }
                }
            }
        }
    }

    editing?.let { c ->
        LimitDialog(
            category = c,
            averagePaise = state?.averages?.get(c.id),
            onDismiss = { editing = null },
            onSave = { vm.setLimit(c, it); editing = null },
        )
    }
}

@Composable
private fun PlanCard(p: MonthPlan) {
    val money = LocalMoneyColors.current
    SectionCard("${p.month.format(monthFmt)} plan") {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (p.incomePaise == 0L) {
                Note(
                    "No income for ${p.month.format(monthFmt)} yet. Salary that arrives in the last days of " +
                        "${p.month.minusMonths(1).format(DateTimeFormatter.ofPattern("MMMM"))} counts here.",
                )
            }
            Line(
                "Income" + (p.salaryDate?.let { " (salary on ${it.format(dayFmt)})" } ?: ""),
                Money.format(p.incomePaise), color = money.income,
            )
            Line("− Set aside for pots", Money.format(p.potsPlannedPaise))
            if (p.potsPlannedPaise > 0 || p.potsMovedPaise > 0) {
                Note(
                    when {
                        p.potsMovedPaise == 0L -> "Not moved to SBI / slice yet"
                        p.potsMovedPaise == p.potsPlannedPaise -> "Moved ${Money.format(p.potsMovedPaise)} ✅"
                        else -> "Moved ${Money.format(p.potsMovedPaise)} so far — pots add up to ${Money.format(p.potsPlannedPaise)}"
                    },
                )
            }
            if (p.billsPaise > 0) Line("− Bills & subscriptions", Money.format(p.billsPaise))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Line("= Available to spend", Money.format(p.availablePaise), bold = true)
            if (p.hasLimits) {
                Line("Your category limits", Money.format(p.limitsTotalPaise))
                val u = p.unplannedPaise
                if (u >= 0) Line("→ Unplanned / savings", Money.format(u), color = money.income)
                else Line("→ Limits are more than you have by", Money.format(-u), color = MaterialTheme.colorScheme.error)
            }
            if (p.potFundedPaise > 0) {
                Note("${Money.format(p.potFundedPaise)} was paid from pots this month — not counted against limits.")
            }
        }
    }
}

@Composable
private fun SafeToSpendCard(s: SafeToSpend, p: MonthPlan) {
    val money = LocalMoneyColors.current
    SectionCard("Safe to spend this month") {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!s.ready) {
                Note("Set the balance of ${s.missingBalances.joinToString()} (Money tab) to see this.")
                return@Column
            }
            Line("HDFC + cash (not pot accounts)", Money.format(s.spendablePaise))
            if (s.creditOwedPaise > 0) Line("− Owed on cards & credit", Money.format(s.creditOwedPaise))
            if (s.nextMonthHeldPaise > 0) Line("− Next month's salary (already in)", Money.format(s.nextMonthHeldPaise))
            if (s.potTransferPendingPaise > 0) Line("− Still to move to pots", Money.format(s.potTransferPendingPaise))
            if (s.billsDuePaise > 0) Line("− Bills still due", Money.format(s.billsDuePaise))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Line(
                "= Safe to spend", Money.format(s.totalPaise), bold = true,
                color = if (s.totalPaise < 0) MaterialTheme.colorScheme.error else money.income,
            )
            if (s.totalPaise > 0) Note("About ${Money.format(s.perDayPaise)} a day for the next ${s.daysLeft} days")
            val left = p.leftPaise
            if (left != null && left > s.totalPaise) {
                Note("⚠️ Your limits say ${Money.format(left)} is left, but your bank money only covers ${Money.format(s.totalPaise.coerceAtLeast(0))}.")
            }
        }
    }
}

@Composable
internal fun Line(label: String, value: String, bold: Boolean = false, color: Color = Color.Unspecified) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), fontWeight = if (bold) FontWeight.SemiBold else null)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = if (bold) FontWeight.Bold else FontWeight.SemiBold, color = color)
    }
}

@Composable
internal fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(2.dp))
}
