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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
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
import com.personal.fintrack.data.model.Person
import com.personal.fintrack.data.model.Pot
import com.personal.fintrack.data.model.PotAllocation
import com.personal.fintrack.data.model.RawMessage
import com.personal.fintrack.data.model.TxnStatus
import com.personal.fintrack.capture.AccountHint
import com.personal.fintrack.util.Dates
import com.personal.fintrack.domain.Planning
import com.personal.fintrack.data.model.SplitShare
import com.personal.fintrack.data.model.Txn
import com.personal.fintrack.data.model.TxnKind
import com.personal.fintrack.ui.components.Dropdown
import com.personal.fintrack.ui.people.AddPersonDialog
import com.personal.fintrack.util.Money
import com.personal.fintrack.util.Period
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Prefill for "record a repayment" coming from a person's page. */
data class TxnPrefill(val kind: TxnKind? = null, val personId: Long? = null, val amountPaise: Long? = null)

private fun kindHelp(kind: TxnKind): String? = when (kind) {
    TxnKind.TRANSFER -> "Moving money between your own accounts: salary → SBI pots, ATM withdrawals (→ Cash), credit card bill payments. Not spending."
    TxnKind.REFUND -> "Money back for something you bought. It reduces spending in its category."
    TxnKind.LENT -> "You gave someone money they'll return. Not spending."
    TxnKind.BORROWED -> "Someone gave you money you'll return. Not income."
    TxnKind.REPAYMENT_RECEIVED -> "Someone paid you back — e.g. their share of a Google Pay split. Not income."
    TxnKind.REPAYMENT_MADE -> "You returned money you borrowed. Not spending."
    else -> null
}

class SplitDraft(val personId: Long, amount: String = "") {
    var amount by mutableStateOf(amount)
}

class EditTxnViewModel(private val repo: Repository, private val id: Long, prefill: TxnPrefill) : ViewModel() {
    val isNew = id == 0L
    var loaded by mutableStateOf(isNew)
        private set

    var kind by mutableStateOf(prefill.kind ?: TxnKind.SPEND)
    var amount by mutableStateOf(prefill.amountPaise?.let(Money::toInput).orEmpty())
    var accountId by mutableStateOf<Long?>(null)
    var toAccountId by mutableStateOf<Long?>(null)
    var categoryId by mutableStateOf<Long?>(null)
    var personId by mutableStateOf(prefill.personId)
    var potId by mutableStateOf<Long?>(null)
    var payee by mutableStateOf("")
    var payApp by mutableStateOf(PayApp.GPAY)
    var date by mutableStateOf(LocalDate.now())
    var time by mutableStateOf(LocalTime.now().withSecond(0).withNano(0))
    var note by mutableStateOf("")
    var tags by mutableStateOf("")
    var showErrors by mutableStateOf(false)
    /** Income only: month chosen by the user (yyyymm); null = automatic (see Planning.autoIncomeMonth). */
    var incomeMonthOverride by mutableStateOf<Int?>(null)

    // Split
    var splitOn by mutableStateOf(false)
    var splitEqual by mutableStateOf(true)
    val splitPeople = mutableStateListOf<SplitDraft>()
    private val writtenOff = mutableMapOf<Long, Long>()

    // Transfer into a pot account: potId -> amount text
    val allocations = mutableStateMapOf<Long, String>()
    private var allocationsTouched = !isNew

    var original: Txn? = null
        private set
    private var categoryTouched = !isNew

    /** The bank SMS / notifications this transaction was built from (auto-captured only). */
    var sourceMessages by mutableStateOf<List<RawMessage>>(emptyList())
        private set
    var accountHint by mutableStateOf<AccountHint?>(null)
        private set
    private var suggestJob: Job? = null

    val accounts: StateFlow<List<Account>> = repo.allAccounts().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val categories: StateFlow<List<Category>> = repo.categories().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val people: StateFlow<List<Person>> = repo.allPeople().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val pots: StateFlow<List<Pot>> = repo.allPots().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    init {
        if (!isNew) viewModelScope.launch {
            repo.getTxn(id)?.let { t ->
                original = t
                kind = t.kind
                amount = Money.toInput(t.amountPaise)
                accountId = t.accountId
                toAccountId = t.counterAccountId
                categoryId = t.categoryId
                personId = t.personId
                potId = t.potId
                payee = t.payeeName.orEmpty()
                payApp = t.payApp
                val dt = Instant.ofEpochMilli(t.timestamp).atZone(Period.zone).toLocalDateTime()
                date = dt.toLocalDate()
                time = dt.toLocalTime()
                note = t.note.orEmpty()
                tags = t.tags.split(",").filter { it.isNotBlank() }.joinToString(" ") { "#$it" }
                incomeMonthOverride = t.incomeMonth
            }
            val shares = repo.splitsForTxn(id)
            if (shares.isNotEmpty()) {
                splitOn = true
                val total = amountPaise ?: 0
                val equal = shares.map { it.amountPaise }.distinct().size == 1 &&
                    shares.first().amountPaise == total / (shares.size + 1)
                splitEqual = equal
                shares.forEach {
                    splitPeople += SplitDraft(it.personId, Money.toInput(it.amountPaise))
                    writtenOff[it.personId] = it.writtenOffPaise
                }
            }
            repo.allocationsForTxn(id).forEach { allocations[it.potId] = Money.toInput(it.amountPaise) }
            sourceMessages = repo.rawForTxn(id)
            accountHint = AccountHint.decode(original?.accountHint)
            loaded = true
        }
    }

    val amountPaise: Long? get() = Money.parse(amount)

    // ---- Which month an income counts for ----
    private val isSalaryCategory: Boolean
        get() = categories.value.firstOrNull { it.id == categoryId }?.name?.contains("salary", ignoreCase = true) == true
    val autoIncomeMonth: YearMonth get() = Planning.autoIncomeMonth(date, isSalaryCategory)
    val incomeMonth: YearMonth get() = incomeMonthOverride?.let(Planning::monthOf) ?: autoIncomeMonth

    fun pickIncomeMonth(month: YearMonth) {
        incomeMonthOverride = if (month == autoIncomeMonth) null else Planning.key(month)
    }

    // ---- Split maths ----
    /** Others' shares in paise, or null if a custom amount is invalid. */
    fun otherShares(): List<Pair<Long, Long>>? {
        val total = amountPaise ?: 0
        if (splitEqual) {
            val per = total / (splitPeople.size + 1)
            return splitPeople.map { it.personId to per }
        }
        return splitPeople.map { d -> d.personId to (Money.parse(d.amount) ?: return null) }
    }

    val mySharePaise: Long? get() = otherShares()?.let { (amountPaise ?: 0) - it.sumOf { s -> s.second } }

    fun toggleSplitPerson(personId: Long) {
        val existing = splitPeople.firstOrNull { it.personId == personId }
        if (existing != null) splitPeople.remove(existing) else splitPeople += SplitDraft(personId)
    }

    // ---- Pot allocation maths ----
    fun prefillAllocations(potsInAccount: List<Pot>) {
        if (allocationsTouched || kind != TxnKind.TRANSFER) return
        allocations.clear()
        potsInAccount.forEach { allocations[it.id] = Money.toInput(it.monthlyPaise) }
    }

    fun setAllocation(potId: Long, text: String) {
        allocationsTouched = true
        allocations[potId] = text
    }

    val allocatedPaise: Long get() = allocations.values.sumOf { Money.parseAllowZero(it) ?: 0L }

    // ---- Validation ----
    val amountError: Boolean get() = showErrors && amountPaise == null
    val accountError: Boolean get() = showErrors && accountId == null
    val toAccountError: Boolean
        get() = showErrors && kind == TxnKind.TRANSFER && (toAccountId == null || toAccountId == accountId)
    val personError: Boolean get() = showErrors && kind.needsPerson && personId == null
    val splitError: String?
        get() {
            if (kind != TxnKind.SPEND || !splitOn) return null
            if (splitPeople.isEmpty()) return "Pick who you split with"
            val mine = mySharePaise ?: return "Enter an amount for everyone"
            if (mine < 0) return "Others' shares are more than the total"
            return null
        }
    val allocationError: String?
        get() {
            if (kind != TxnKind.TRANSFER || allocations.isEmpty()) return null
            if (allocations.values.any { it.isNotBlank() && Money.parseAllowZero(it) == null }) return "Check the pot amounts"
            if (allocatedPaise > (amountPaise ?: 0)) return "Pots add up to more than the transfer"
            return null
        }

    fun pickCategory(id: Long?) {
        categoryId = id
        categoryTouched = true
    }

    fun pickPot(pot: Pot?) {
        potId = pot?.id
        if (pot?.categoryId != null && !categoryTouched) categoryId = pot.categoryId
    }

    fun changeKind(k: TxnKind) {
        if (k == kind) return
        kind = k
        if (k.needsPerson) categoryId = null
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
        if (toAccountError || personError || splitError != null || allocationError != null) return false
        val ts = LocalDateTime.of(date, time).atZone(Period.zone).toInstant().toEpochMilli()
        val fromAccount = accounts.value.firstOrNull { it.id == from }
        val personName = people.value.firstOrNull { it.id == personId }?.name
        val base = original ?: Txn(amountPaise = paise, kind = kind, accountId = from, timestamp = ts)

        val shares = if (kind == TxnKind.SPEND && splitOn) {
            otherShares().orEmpty().map { (pid, amt) ->
                SplitShare(txnId = 0, personId = pid, amountPaise = amt, writtenOffPaise = (writtenOff[pid] ?: 0L).coerceAtMost(amt))
            }
        } else emptyList()
        val allocs = if (kind == TxnKind.TRANSFER) {
            allocations.mapNotNull { (pid, text) ->
                Money.parseAllowZero(text)?.takeIf { it > 0 }?.let { PotAllocation(potId = pid, amountPaise = it, timestamp = ts) }
            }
        } else emptyList()

        repo.saveTxn(
            base.copy(
                amountPaise = paise,
                kind = kind,
                accountId = from,
                counterAccountId = if (kind == TxnKind.TRANSFER) toAccountId else null,
                categoryId = if (kind == TxnKind.TRANSFER || kind.needsPerson) null else categoryId,
                personId = if (kind.needsPerson) personId else null,
                potId = if ((kind == TxnKind.SPEND || kind == TxnKind.REFUND) && fromAccount?.isReserved == true) potId else null,
                timestamp = ts,
                payeeName = if (kind.needsPerson) personName else payee.trim().ifEmpty { null },
                payApp = payApp,
                note = note.trim().ifEmpty { null },
                tags = tags.split(" ", ",").map { it.trim().removePrefix("#").lowercase() }
                    .filter { it.isNotEmpty() }.distinct().joinToString(","),
                incomeMonth = if (kind == TxnKind.INCOME) incomeMonthOverride else null,
            ),
            shares = shares,
            allocations = allocs,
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
fun EditTransactionScreen(id: Long, prefill: TxnPrefill = TxnPrefill(), onDone: () -> Unit) {
    val repo = LocalContext.current.container.repo
    val vm: EditTxnViewModel = viewModel { EditTxnViewModel(repo, id, prefill) }
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val people by vm.people.collectAsStateWithLifecycle()
    val pots by vm.pots.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var pickDate by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var addPersonFor by remember { mutableStateOf<String?>(null) } // "person" or "split"

    val activeAccounts = accounts.filter { !it.archived || it.id == vm.accountId || it.id == vm.toAccountId }
    val fromAccount = accounts.firstOrNull { it.id == vm.accountId }
    val toAccount = accounts.firstOrNull { it.id == vm.toAccountId }

    // New transactions default to the first non-pot account so the common case needs fewer taps.
    LaunchedEffect(accounts) {
        if (vm.isNew && vm.accountId == null) {
            vm.accountId = accounts.firstOrNull { !it.archived && !it.isReserved && !it.type.isCredit && it.name.contains("HDFC") }?.id
                ?: accounts.firstOrNull { !it.archived && !it.isReserved }?.id
        }
    }
    LaunchedEffect(vm.toAccountId, pots, vm.kind) {
        val target = accounts.firstOrNull { it.id == vm.toAccountId }
        if (target?.isReserved == true) vm.prefillAllocations(pots.filter { it.accountId == target.id })
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (vm.isNew) "Add transaction" else "Edit transaction") },
                navigationIcon = { IconButton(onClick = onDone) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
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
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TxnKind.entries.forEach { k ->
                    FilterChip(selected = vm.kind == k, onClick = { vm.changeKind(k) }, label = { Text(k.label) })
                }
            }
            kindHelp(vm.kind)?.let { Help(it) }

            OutlinedTextField(
                value = vm.amount,
                onValueChange = { vm.amount = it.filter { c -> c.isDigit() || c == '.' || c == ',' } },
                label = { Text(if (vm.kind == TxnKind.SPEND) "Total amount paid" else "Amount") },
                prefix = { Text("₹ ") },
                isError = vm.amountError,
                supportingText = if (vm.amountError) ({ Text("Enter a valid amount") }) else null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                textStyle = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.fillMaxWidth(),
            )

            if (vm.kind.needsPerson) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Dropdown(
                        label = "Person",
                        options = people,
                        selected = people.firstOrNull { it.id == vm.personId },
                        optionLabel = { it.name },
                        onSelect = { vm.personId = it.id },
                        isError = vm.personError,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { addPersonFor = "person" }) { Text("+ New") }
                }
            }

            vm.accountHint?.let { h ->
                Text(
                    "The bank message mentions ${h.label()}. Pick the right account — the app will remember it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Dropdown(
                label = when {
                    vm.kind == TxnKind.TRANSFER -> "From account"
                    vm.kind.isInflow -> "Received in"
                    else -> "Paid from"
                },
                options = activeAccounts,
                selected = fromAccount,
                optionLabel = { if (it.isReserved) "🔒 ${it.name}" else it.name },
                onSelect = { vm.accountId = it.id },
                isError = vm.accountError,
            )

            if (vm.kind == TxnKind.TRANSFER) {
                Dropdown(
                    label = "To account",
                    options = activeAccounts.filter { it.id != vm.accountId },
                    selected = toAccount,
                    optionLabel = { if (it.isReserved) "🔒 ${it.name}" else it.name },
                    onSelect = { vm.toAccountId = it.id },
                    isError = vm.toAccountError,
                )
                if (toAccount?.isReserved == true) {
                    AllocationSection(vm, pots.filter { it.accountId == toAccount.id })
                }
            }

            // Paying from a pot account: which pot did it come from?
            if ((vm.kind == TxnKind.SPEND || vm.kind == TxnKind.REFUND) && fromAccount?.isReserved == true) {
                val accountPots = pots.filter { it.accountId == fromAccount.id }
                Dropdown(
                    label = if (vm.kind == TxnKind.REFUND) "Back into pot" else "Paid from pot",
                    options = listOf<Pot?>(null) + accountPots,
                    selected = accountPots.firstOrNull { it.id == vm.potId },
                    optionLabel = { it?.let { p -> "${p.icon} ${p.name}" } ?: "Not from a pot" },
                    onSelect = vm::pickPot,
                )
            }

            if (!vm.kind.needsPerson) {
                OutlinedTextField(
                    value = vm.payee,
                    onValueChange = vm::changePayee,
                    label = {
                        Text(
                            when (vm.kind) {
                                TxnKind.INCOME -> "From (payer)"
                                TxnKind.TRANSFER -> "Description"
                                else -> "Paid to (merchant / person)"
                            },
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (vm.kind != TxnKind.TRANSFER && !vm.kind.needsPerson) {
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
            }

            if (vm.kind == TxnKind.INCOME) {
                val fmt = DateTimeFormatter.ofPattern("MMMM yyyy")
                val thisMonth = YearMonth.from(vm.date)
                Text("Counts for", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(thisMonth, thisMonth.plusMonths(1)).forEach { m ->
                        FilterChip(
                            selected = vm.incomeMonth == m,
                            onClick = { vm.pickIncomeMonth(m) },
                            label = { Text(m.format(fmt) + if (m == vm.autoIncomeMonth) " (auto)" else "") },
                        )
                    }
                }
                if (vm.autoIncomeMonth != thisMonth) {
                    Text(
                        "Salary in the last ${Planning.SALARY_WINDOW_DAYS} days of a month is next month's money.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (vm.kind == TxnKind.SPEND) {
                SplitSection(vm, people, onAddPerson = { addPersonFor = "split" })
            }

            if (vm.kind != TxnKind.TRANSFER) {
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
            ) { Text(if (vm.original?.status == TxnStatus.NEEDS_REVIEW) "Confirm" else "Save") }

            if (vm.sourceMessages.isNotEmpty()) SourceMessages(vm.sourceMessages)
        }
    }

    addPersonFor?.let { target ->
        AddPersonDialog(
            onDismiss = { addPersonFor = null },
            onSaved = { newId ->
                if (target == "split") vm.toggleSplitPerson(newId) else vm.personId = newId
            },
        )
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

@Composable
private fun Help(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Panel(content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun SplitSection(vm: EditTxnViewModel, people: List<Person>, onAddPerson: () -> Unit) {
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Split with others")
                Help("Only your share counts as your spending")
            }
            Switch(checked = vm.splitOn, onCheckedChange = { vm.splitOn = it })
        }
        if (!vm.splitOn) return@Panel

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            people.forEach { p ->
                FilterChip(
                    selected = vm.splitPeople.any { it.personId == p.id },
                    onClick = { vm.toggleSplitPerson(p.id) },
                    label = { Text(p.name) },
                )
            }
            AssistChip(onClick = onAddPerson, label = { Text("+ Add person") })
        }

        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(selected = vm.splitEqual, onClick = { vm.splitEqual = true }, shape = SegmentedButtonDefaults.itemShape(0, 2)) {
                Text("Equally")
            }
            SegmentedButton(selected = !vm.splitEqual, onClick = { vm.splitEqual = false }, shape = SegmentedButtonDefaults.itemShape(1, 2)) {
                Text("Custom amounts")
            }
        }

        if (!vm.splitEqual) {
            vm.splitPeople.forEach { d ->
                val name = people.firstOrNull { it.id == d.personId }?.name ?: "?"
                OutlinedTextField(
                    value = d.amount,
                    onValueChange = { d.amount = it.filter { c -> c.isDigit() || c == '.' || c == ',' } },
                    label = { Text("$name's share") },
                    prefix = { Text("₹ ") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        val others = vm.otherShares()
        if (vm.splitPeople.isNotEmpty() && others != null) {
            val each = if (vm.splitEqual) others.firstOrNull()?.second else null
            Text(
                buildString {
                    append("Your share: ${Money.format(maxOf(0, vm.mySharePaise ?: 0))}")
                    if (each != null) append(" · each of ${vm.splitPeople.size} others: ${Money.format(each)}")
                },
                fontWeight = FontWeight.SemiBold,
            )
        }
        vm.splitError?.takeIf { vm.showErrors }?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun AllocationSection(vm: EditTxnViewModel, potsInAccount: List<Pot>) {
    Panel {
        Text("Put into pots")
        if (potsInAccount.isEmpty()) {
            Help("No pots in this account yet. Create them under Money → Pots.")
            return@Panel
        }
        potsInAccount.forEach { p ->
            OutlinedTextField(
                value = vm.allocations[p.id].orEmpty(),
                onValueChange = { vm.setAllocation(p.id, it.filter { c -> c.isDigit() || c == '.' || c == ',' }) },
                label = { Text("${p.icon} ${p.name}") },
                prefix = { Text("₹ ") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        val left = (vm.amountPaise ?: 0) - vm.allocatedPaise
        if (left > 0) Help("${Money.format(left)} not put in any pot")
        vm.allocationError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun SourceMessages(messages: List<RawMessage>) {
    var open by remember { mutableStateOf(false) }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Captured from ${messages.size} ${if (messages.size == 1) "message" else "messages"}", Modifier.weight(1f))
            TextButton(onClick = { open = !open }) { Text(if (open) "Hide" else "Show") }
        }
        if (open) {
            messages.forEach { m ->
                val from = when (m.source) {
                    com.personal.fintrack.data.model.TxnSource.SMS -> "SMS · ${m.sender}"
                    com.personal.fintrack.data.model.TxnSource.EMAIL_PREVIEW -> "Email · ${m.title.orEmpty()}"
                    else -> "Notification · ${m.title.orEmpty()}"
                }
                Text("$from · ${Dates.date(m.receivedAt)} ${Dates.time(m.receivedAt)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                Text(m.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
