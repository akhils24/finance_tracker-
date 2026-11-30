package com.personal.fintrack.ui.transactions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.personal.fintrack.container
import com.personal.fintrack.data.Repository
import com.personal.fintrack.data.model.Account
import com.personal.fintrack.data.model.Category
import com.personal.fintrack.data.model.CategoryType
import com.personal.fintrack.data.model.PayApp
import com.personal.fintrack.data.model.Txn
import com.personal.fintrack.data.model.TxnKind
import com.personal.fintrack.ui.components.Dropdown
import com.personal.fintrack.util.Money
import com.personal.fintrack.util.Period
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Kinds offered in the editor for Phase 1. Lent/Borrowed get their own flow in Phase 4. */
private val EDITABLE_KINDS = listOf(TxnKind.SPEND, TxnKind.INCOME, TxnKind.TRANSFER, TxnKind.REFUND)

class EditTxnViewModel(private val repo: Repository, private val id: Long) : ViewModel() {
    val isNew = id == 0L
    var loaded by mutableStateOf(isNew)
        private set

    var kind by mutableStateOf(TxnKind.SPEND)
    var amount by mutableStateOf("")
    var accountId by mutableStateOf<Long?>(null)
    var toAccountId by mutableStateOf<Long?>(null)
    var categoryId by mutableStateOf<Long?>(null)
    var payee by mutableStateOf("")
    var payApp by mutableStateOf(PayApp.GPAY)
    var date by mutableStateOf(LocalDate.now())
    var time by mutableStateOf(LocalTime.now().withSecond(0).withNano(0))
    var note by mutableStateOf("")
    var tags by mutableStateOf("")
    var showErrors by mutableStateOf(false)

    private var original: Txn? = null
    private var categoryTouched = !isNew
    private var suggestJob: Job? = null

    val accounts: StateFlow<List<Account>> = repo.allAccounts()
        .map { list -> list.filter { !it.archived || it.id == accountId || it.id == toAccountId } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val categories: StateFlow<List<Category>> = repo.categories()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    init {
        if (!isNew) viewModelScope.launch {
            repo.getTxn(id)?.let { t ->
                original = t
                kind = t.kind
                amount = Money.toInput(t.amountPaise)
                accountId = t.accountId
                toAccountId = t.counterAccountId
                categoryId = t.categoryId
                payee = t.payeeName.orEmpty()
                payApp = t.payApp
                val dt = Instant.ofEpochMilli(t.timestamp).atZone(Period.zone).toLocalDateTime()
                date = dt.toLocalDate()
                time = dt.toLocalTime()
                note = t.note.orEmpty()
                tags = t.tags.split(",").filter { it.isNotBlank() }.joinToString(" ") { "#$it" }
            }
            loaded = true
        }
    }

    val amountPaise: Long? get() = Money.parse(amount)
    val amountError: Boolean get() = showErrors && amountPaise == null
    val accountError: Boolean get() = showErrors && accountId == null
    val toAccountError: Boolean
        get() = showErrors && kind == TxnKind.TRANSFER && (toAccountId == null || toAccountId == accountId)

    fun pickCategory(id: Long?) {
        categoryId = id
        categoryTouched = true
    }

    fun changeKind(k: TxnKind) {
        if (k == kind) return
        kind = k
        // Category lists differ between income and expense kinds.
        if (!categoryTouched || categories.value.firstOrNull { it.id == categoryId }?.type != categoryTypeFor(k)) {
            categoryId = null
            categoryTouched = false
        }
    }

    fun changePayee(text: String) {
        payee = text
        if (categoryTouched) return
        suggestJob?.cancel()
        suggestJob = viewModelScope.launch {
            delay(350)
            val suggestion = repo.suggestCategory(text)
            if (!categoryTouched && suggestion != null &&
                categories.value.firstOrNull { it.id == suggestion }?.type == categoryTypeFor(kind)
            ) categoryId = suggestion
        }
    }

    /** Returns true when saved. */
    suspend fun save(): Boolean {
        showErrors = true
        val paise = amountPaise ?: return false
        val from = accountId ?: return false
        if (toAccountError) return false
        val ts = LocalDateTime.of(date, time).atZone(Period.zone).toInstant().toEpochMilli()
        val base = original ?: Txn(amountPaise = paise, kind = kind, accountId = from, timestamp = ts)
        repo.saveTxn(
            base.copy(
                amountPaise = paise,
                kind = kind,
                accountId = from,
                counterAccountId = if (kind == TxnKind.TRANSFER) toAccountId else null,
                categoryId = if (kind == TxnKind.TRANSFER) null else categoryId,
                timestamp = ts,
                payeeName = payee.trim().ifEmpty { null },
                payApp = payApp,
                note = note.trim().ifEmpty { null },
                tags = tags.split(" ", ",").map { it.trim().removePrefix("#").lowercase() }
                    .filter { it.isNotEmpty() }.distinct().joinToString(","),
            ),
        )
        return true
    }

    suspend fun delete() = repo.deleteTxn(id)

    companion object {
        fun categoryTypeFor(kind: TxnKind) = if (kind == TxnKind.INCOME) CategoryType.INCOME else CategoryType.EXPENSE
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EditTransactionScreen(id: Long, onDone: () -> Unit) {
    val repo = LocalContext.current.container.repo
    val vm: EditTxnViewModel = viewModel { EditTxnViewModel(repo, id) }
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var pickDate by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    // New transactions default to the first account so the common case needs fewer taps.
    androidx.compose.runtime.LaunchedEffect(accounts) {
        if (vm.isNew && vm.accountId == null) vm.accountId = accounts.firstOrNull { !it.archived }?.id
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (vm.isNew) "Add transaction" else "Edit transaction") },
                navigationIcon = {
                    IconButton(onClick = onDone) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                actions = {
                    if (!vm.isNew) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Delete") }
                },
            )
        },
    ) { padding ->
        if (!vm.loaded) return@Scaffold
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                EDITABLE_KINDS.forEachIndexed { i, k ->
                    SegmentedButton(
                        selected = vm.kind == k,
                        onClick = { vm.changeKind(k) },
                        shape = SegmentedButtonDefaults.itemShape(i, EDITABLE_KINDS.size),
                    ) { Text(k.label) }
                }
            }

            OutlinedTextField(
                value = vm.amount,
                onValueChange = { vm.amount = it.filter { c -> c.isDigit() || c == '.' || c == ',' } },
                label = { Text("Amount") },
                prefix = { Text("₹ ") },
                isError = vm.amountError,
                supportingText = if (vm.amountError) ({ Text("Enter a valid amount") }) else null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                textStyle = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.fillMaxWidth(),
            )

            Dropdown(
                label = when (vm.kind) {
                    TxnKind.TRANSFER -> "From account"
                    TxnKind.INCOME, TxnKind.REFUND -> "Received in"
                    else -> "Paid from"
                },
                options = accounts,
                selected = accounts.firstOrNull { it.id == vm.accountId },
                optionLabel = { it.name },
                onSelect = { vm.accountId = it.id },
                isError = vm.accountError,
            )

            if (vm.kind == TxnKind.TRANSFER) {
                Dropdown(
                    label = "To account",
                    options = accounts.filter { it.id != vm.accountId },
                    selected = accounts.firstOrNull { it.id == vm.toAccountId },
                    optionLabel = { it.name },
                    onSelect = { vm.toAccountId = it.id },
                    isError = vm.toAccountError,
                )
                Text(
                    "Use transfers for moving money between your own accounts, ATM withdrawals (→ Cash) and credit card bill payments. They don't count as spending.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            OutlinedTextField(
                value = vm.payee,
                onValueChange = vm::changePayee,
                label = { Text(if (vm.kind == TxnKind.INCOME) "From (payer)" else if (vm.kind == TxnKind.TRANSFER) "Description" else "Paid to (merchant / person)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            if (vm.kind != TxnKind.TRANSFER) {
                val type = EditTxnViewModel.categoryTypeFor(vm.kind)
                Text("Category", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    categories.filter { it.type == type && (!it.archived || it.id == vm.categoryId) }.forEach { c ->
                        FilterChip(
                            selected = vm.categoryId == c.id,
                            onClick = { vm.pickCategory(if (vm.categoryId == c.id) null else c.id) },
                            label = { Text("${c.icon} ${c.name}") },
                        )
                    }
                }

                Dropdown(
                    label = "Paid via",
                    options = PayApp.entries,
                    selected = vm.payApp,
                    optionLabel = { it.label },
                    onSelect = { vm.payApp = it },
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { pickDate = true }, modifier = Modifier.weight(1f)) {
                    Text("📅  " + vm.date.format(DateTimeFormatter.ofPattern("d MMM yyyy")))
                }
                OutlinedButton(onClick = { pickTime = true }, modifier = Modifier.weight(1f)) {
                    Text("🕒  " + vm.time.format(DateTimeFormatter.ofPattern("h:mm a")))
                }
            }

            OutlinedTextField(
                value = vm.note,
                onValueChange = { vm.note = it },
                label = { Text("Note (optional)") },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = vm.tags,
                onValueChange = { vm.tags = it },
                label = { Text("Tags (optional), e.g. #goa-trip") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(4.dp))
            Button(
                onClick = { scope.launch { if (vm.save()) onDone() } },
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) { Text("Save") }
        }
    }

    if (pickDate) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = vm.date.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { pickDate = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let {
                        vm.date = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()
                    }
                    pickDate = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { pickDate = false }) { Text("Cancel") } },
        ) { DatePicker(state) }
    }

    if (pickTime) {
        val state = rememberTimePickerState(vm.time.hour, vm.time.minute, is24Hour = false)
        AlertDialog(
            onDismissRequest = { pickTime = false },
            confirmButton = {
                TextButton(onClick = { vm.time = LocalTime.of(state.hour, state.minute); pickTime = false }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { pickTime = false }) { Text("Cancel") } },
            text = { TimePicker(state) },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete transaction?") },
            text = { Text("This can't be undone.") },
            confirmButton = {
                TextButton(onClick = { scope.launch { vm.delete(); confirmDelete = false; onDone() } }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}
