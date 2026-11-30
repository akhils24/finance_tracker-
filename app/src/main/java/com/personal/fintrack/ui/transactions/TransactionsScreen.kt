package com.personal.fintrack.ui.transactions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import com.personal.fintrack.data.model.Account
import com.personal.fintrack.data.model.Category
import com.personal.fintrack.data.model.TxnKind
import com.personal.fintrack.data.model.TxnRow
import com.personal.fintrack.domain.Summaries
import com.personal.fintrack.ui.components.EmptyState
import com.personal.fintrack.ui.components.TxnListItem
import com.personal.fintrack.util.Dates
import com.personal.fintrack.util.Money
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate

data class TxnFilter(
    val query: String = "",
    val accountId: Long? = null,
    val categoryId: Long? = null,
    val kind: TxnKind? = null,
)

data class DayGroup(val date: LocalDate, val rows: List<TxnRow>, val spentPaise: Long)

class TransactionsViewModel(repo: Repository) : ViewModel() {
    val filter = MutableStateFlow(TxnFilter())
    val accounts: StateFlow<List<Account>> = repo.allAccounts().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val categories: StateFlow<List<Category>> = repo.categories().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val groups: StateFlow<List<DayGroup>?> = combine(repo.allRows(), filter) { rows, f ->
        val q = f.query.trim().lowercase()
        rows.asSequence()
            .filter { f.accountId == null || it.txn.accountId == f.accountId || it.txn.counterAccountId == f.accountId }
            .filter { f.categoryId == null || it.txn.categoryId == f.categoryId }
            .filter { f.kind == null || it.txn.kind == f.kind }
            .filter {
                q.isEmpty() ||
                    it.txn.payeeName?.lowercase()?.contains(q) == true ||
                    it.txn.note?.lowercase()?.contains(q) == true ||
                    it.txn.payeeVpa?.lowercase()?.contains(q) == true ||
                    it.txn.tags.contains(q) ||
                    it.categoryName?.lowercase()?.contains(q) == true ||
                    Money.toInput(it.txn.amountPaise) == q
            }
            .groupBy { Dates.localDate(it.txn.timestamp) }
            .map { (date, list) -> DayGroup(date, list, list.sumOf(Summaries::spendDelta)) }
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionsScreen(onOpenTxn: (Long) -> Unit, onAdd: () -> Unit) {
    val repo = LocalContext.current.container.repo
    val vm: TransactionsViewModel = viewModel { TransactionsViewModel(repo) }
    val filter by vm.filter.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()

    Scaffold(
        topBar = { TopAppBar(title = { Text("Transactions") }) },
        floatingActionButton = {
            FloatingActionButton(onClick = onAdd) { Icon(Icons.Filled.Add, contentDescription = "Add transaction") }
        },
        contentWindowInsets = WindowInsets(0),
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 96.dp)) {
            item {
                OutlinedTextField(
                    value = filter.query,
                    onValueChange = { vm.filter.value = filter.copy(query = it) },
                    placeholder = { Text("Search payee, note, tag, amount") },
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                    trailingIcon = {
                        if (filter.query.isNotEmpty()) {
                            IconButton(onClick = { vm.filter.value = filter.copy(query = "") }) { Icon(Icons.Filled.Clear, "Clear") }
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
            }
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item {
                        MenuChip(
                            label = accounts.firstOrNull { it.id == filter.accountId }?.name ?: "Account",
                            active = filter.accountId != null,
                            options = listOf<Pair<String, Long?>>("All accounts" to null) + accounts.map { it.name to it.id },
                            onSelect = { vm.filter.value = filter.copy(accountId = it) },
                        )
                    }
                    item {
                        MenuChip(
                            label = categories.firstOrNull { it.id == filter.categoryId }?.let { "${it.icon} ${it.name}" } ?: "Category",
                            active = filter.categoryId != null,
                            options = listOf<Pair<String, Long?>>("All categories" to null) + categories.filter { !it.archived }.map { "${it.icon} ${it.name}" to it.id },
                            onSelect = { vm.filter.value = filter.copy(categoryId = it) },
                        )
                    }
                    item {
                        MenuChip(
                            label = filter.kind?.label ?: "Type",
                            active = filter.kind != null,
                            options = listOf<Pair<String, TxnKind?>>("All types" to null) + TxnKind.entries.map { it.label to it },
                            onSelect = { vm.filter.value = filter.copy(kind = it) },
                        )
                    }
                }
            }
            val g = groups
            when {
                g == null -> Unit
                g.isEmpty() -> item {
                    EmptyState(
                        "🔍",
                        if (filter == TxnFilter()) "No transactions yet" else "Nothing matches",
                        if (filter == TxnFilter()) "Tap + to add your first spend." else "Try a different search or filter.",
                    )
                }
                else -> g.forEach { group ->
                    item(key = "h-${group.date}") {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                Dates.dayHeader(group.date),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f),
                            )
                            if (group.spentPaise > 0) {
                                Text(
                                    "Spent ${Money.format(group.spentPaise)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                    items(group.rows, key = { it.txn.id }) { row ->
                        TxnListItem(row, onClick = { onOpenTxn(row.txn.id) })
                    }
                }
            }
        }
    }
}

@Composable
private fun <T> MenuChip(label: String, active: Boolean, options: List<Pair<String, T>>, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(selected = active, onClick = { open = true }, label = { Text("$label ▾") })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (text, value) ->
                DropdownMenuItem(text = { Text(text) }, onClick = { onSelect(value); open = false })
            }
        }
    }
}
