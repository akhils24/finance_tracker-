package com.personal.fintrack.ui.dashboard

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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.personal.fintrack.container
import com.personal.fintrack.data.Repository
import com.personal.fintrack.data.model.PotWithBalance
import com.personal.fintrack.domain.DashboardData
import com.personal.fintrack.domain.PotStatus
import com.personal.fintrack.ui.components.balanceDisplay
import com.personal.fintrack.ui.components.potStateText
import com.personal.fintrack.domain.Summaries
import com.personal.fintrack.ui.components.ColorDot
import com.personal.fintrack.ui.components.Donut
import com.personal.fintrack.ui.components.EmptyState
import com.personal.fintrack.ui.components.IconBadge
import com.personal.fintrack.ui.components.LegendRow
import com.personal.fintrack.ui.components.SectionCard
import com.personal.fintrack.ui.components.ShareBar
import com.personal.fintrack.ui.components.TxnListItem
import com.personal.fintrack.ui.components.accountTypeIcon
import com.personal.fintrack.ui.theme.LocalMoneyColors
import com.personal.fintrack.util.Money
import com.personal.fintrack.util.Period
import com.personal.fintrack.util.PeriodType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.ZoneOffset

class DashboardViewModel(repo: Repository) : ViewModel() {
    val period = MutableStateFlow(Period.of(PeriodType.MONTH))

    @OptIn(ExperimentalCoroutinesApi::class)
    val data: StateFlow<DashboardData?> = period
        .flatMapLatest { p ->
            val prev = p.previous()
            combine(repo.rows(p.from, p.to), repo.rows(prev.from, prev.to), repo.accountsWithBalance()) { cur, old, accounts ->
                Summaries.build(p, cur, old, accounts)
            }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val pots: StateFlow<List<PotWithBalance>> =
        repo.potsWithBalance().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(onAdd: () -> Unit, onOpenTxn: (Long) -> Unit, onSeeAll: () -> Unit, onOpenPots: () -> Unit) {
    val repo = LocalContext.current.container.repo
    val vm: DashboardViewModel = viewModel { DashboardViewModel(repo) }
    val period by vm.period.collectAsStateWithLifecycle()
    val data by vm.data.collectAsStateWithLifecycle()
    val pots by vm.pots.collectAsStateWithLifecycle()
    var showRangePicker by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(title = {
                Column {
                    Text("FinTrack", style = MaterialTheme.typography.titleLarge)
                    Text(period.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            })
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onAdd) { Icon(Icons.Filled.Add, contentDescription = "Add transaction") }
        },
        contentWindowInsets = WindowInsets(0),
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(PeriodType.entries) { type ->
                        FilterChip(
                            selected = period.type == type,
                            onClick = {
                                if (type == PeriodType.CUSTOM) showRangePicker = true
                                else vm.period.value = Period.of(type)
                            },
                            label = { Text(type.label) },
                        )
                    }
                }
            }
            val d = data
            if (d == null) {
                item { Row(Modifier.fillMaxWidth().padding(48.dp), horizontalArrangement = Arrangement.Center) { CircularProgressIndicator() } }
            } else {
                item { SummaryCard(d) }
                item { AccountsCard(d) }
                if (d.byCategory.isEmpty()) {
                    item {
                        EmptyState(
                            "🧾", "No spends in this period",
                            "Tap + to add one, or load demo data from Settings to try the app.",
                        )
                    }
                } else {
                    item { CategoryCard(d) }
                    if (d.byApp.isNotEmpty()) item { AppsCard(d) }
                }
                if (pots.isNotEmpty()) item { PotsCard(pots, onOpenPots) }
                if (d.recent.isNotEmpty()) {
                    item {
                        SectionCard("Recent", action = { TextButton(onClick = onSeeAll) { Text("See all") } }) {
                            Column {
                                d.recent.forEach { row -> TxnListItem(row, onClick = { onOpenTxn(row.txn.id) }, showDate = true) }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showRangePicker) {
        val state = rememberDateRangePickerState(
            initialSelectedStartDateMillis = period.start.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(),
            initialSelectedEndDateMillis = period.endInclusive.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { showRangePicker = false },
            confirmButton = {
                TextButton(
                    enabled = state.selectedStartDateMillis != null && state.selectedEndDateMillis != null,
                    onClick = {
                        val s = Instant.ofEpochMilli(state.selectedStartDateMillis!!).atZone(ZoneOffset.UTC).toLocalDate()
                        val e = Instant.ofEpochMilli(state.selectedEndDateMillis!!).atZone(ZoneOffset.UTC).toLocalDate()
                        vm.period.value = Period.custom(s, e)
                        showRangePicker = false
                    },
                ) { Text("Apply") }
            },
            dismissButton = { TextButton(onClick = { showRangePicker = false }) { Text("Cancel") } },
        ) {
            DateRangePicker(state, modifier = Modifier.height(480.dp), title = { Text("Select dates", Modifier.padding(16.dp)) })
        }
    }
}

@Composable
private fun SummaryCard(d: DashboardData) {
    val money = LocalMoneyColors.current
    SectionCard("Spent") {
        Text(Money.format(d.spentPaise), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold)
        d.changePct?.let { pct ->
            val up = pct > 0
            Text(
                "${if (up) "▲" else "▼"} ${kotlin.math.abs(pct)}% vs previous period" +
                    if (d.potFundedPaise > 0 || d.prevPotFundedPaise > 0) " (excluding pot payments)" else "",
                style = MaterialTheme.typography.bodySmall,
                color = if (up) money.warning else money.income,
            )
        }
        if (d.potFundedPaise > 0) {
            Text(
                "Includes ${Money.format(d.potFundedPaise)} paid from pots — money you set aside earlier",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(12.dp))
        Row {
            Stat("Income", Money.format(d.incomePaise), Modifier.weight(1f), money.income)
            Stat("Net", (if (d.netPaise < 0) "−" else "+") + Money.format(kotlin.math.abs(d.netPaise)), Modifier.weight(1f),
                if (d.netPaise < 0) money.warning else money.income)
            Stat("Transactions", d.txnCount.toString(), Modifier.weight(1f))
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier, color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleSmall, color = color, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun AccountsCard(d: DashboardData) {
    val max = d.byAccount.maxOfOrNull { it.spentPaise }?.coerceAtLeast(1) ?: 1
    SectionCard("Spent by account") {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            d.byAccount.forEach { s ->
                val a = s.account.account
                val shown = balanceDisplay(s.account)
                val sub = when {
                    // Pot money is never presented as a balance you can use.
                    a.isReserved -> "🔒 Pot account · ${s.count} payments"
                    !a.openingBalanceSet -> "Balance not set · ${s.count} spends"
                    else -> "${shown.caption.replaceFirstChar { it.uppercase() }} ${shown.value} · ${s.count} spends"
                }
                ShareBar(
                    leading = { IconBadge(accountTypeIcon(a.type), a.color, 36.dp) },
                    label = a.name,
                    sub = sub,
                    amountPaise = s.spentPaise,
                    fraction = s.spentPaise.toFloat() / max,
                    color = a.color,
                )
            }
        }
    }
}

@Composable
private fun CategoryCard(d: DashboardData) {
    val total = d.byCategory.sumOf { it.amountPaise }
    SectionCard("Spent by category") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            Donut(d.byCategory, "Total", Money.compact(total))
        }
        Spacer(Modifier.height(16.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            d.byCategory.forEach { LegendRow(it, total) }
        }
    }
}

@Composable
private fun AppsCard(d: DashboardData) {
    val max = d.byApp.maxOf { it.amountPaise }.coerceAtLeast(1)
    SectionCard("Spent by payment app") {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            d.byApp.forEach { s ->
                ShareBar(
                    leading = { ColorDot(s.color, 12.dp) },
                    label = s.label,
                    sub = "${s.count} payments",
                    amountPaise = s.amountPaise,
                    fraction = s.amountPaise.toFloat() / max,
                    color = s.color,
                    modifier = Modifier,
                )
            }
        }
    }
}

@Composable
private fun PotsCard(pots: List<PotWithBalance>, onOpen: () -> Unit) {
    SectionCard("Pots", action = { TextButton(onClick = onOpen) { Text("Manage") } }) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            pots.forEach { p ->
                val progress = PotStatus.progress(p.pot, p.balancePaise)
                ShareBar(
                    leading = { IconBadge(p.pot.icon, p.pot.color, 36.dp) },
                    label = p.pot.name,
                    sub = "${Money.format(p.balancePaise)} of ${Money.format(progress.targetPaise)} · ${potStateText(progress.state)}",
                    amountPaise = p.balancePaise,
                    fraction = progress.fraction(p.balancePaise),
                    color = p.pot.color,
                )
            }
        }
    }
}
