package com.personal.fintrack.ui.accounts

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.personal.fintrack.container
import com.personal.fintrack.data.PALETTE
import com.personal.fintrack.data.Repository
import com.personal.fintrack.data.model.Account
import com.personal.fintrack.data.model.AccountType
import com.personal.fintrack.data.model.AccountWithBalance
import com.personal.fintrack.data.model.PersonWithBalance
import com.personal.fintrack.data.model.PotWithBalance
import com.personal.fintrack.domain.PotStatus
import com.personal.fintrack.ui.components.BalanceTone
import com.personal.fintrack.ui.components.Dropdown
import com.personal.fintrack.ui.components.EmptyState
import com.personal.fintrack.ui.components.IconBadge
import com.personal.fintrack.ui.components.ShareBar
import com.personal.fintrack.ui.components.accountTypeIcon
import com.personal.fintrack.ui.components.balanceDisplay
import com.personal.fintrack.ui.components.color
import com.personal.fintrack.ui.components.potStateText
import com.personal.fintrack.ui.people.AddPersonDialog
import com.personal.fintrack.ui.theme.LocalMoneyColors
import com.personal.fintrack.util.Money
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter

class MoneyViewModel(repo: Repository) : ViewModel() {
    val accounts: StateFlow<List<AccountWithBalance>?> =
        repo.accountsWithBalance().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val pots: StateFlow<List<PotWithBalance>> =
        repo.potsWithBalance().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val people: StateFlow<List<PersonWithBalance>> =
        repo.peopleWithBalance().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}

enum class MoneyTab(val label: String) { ACCOUNTS("Accounts"), POTS("Pots"), PEOPLE("People") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoneyScreen(
    initialTab: MoneyTab,
    onEditAccount: (Long) -> Unit,
    onEditPot: (Long) -> Unit,
    onOpenPerson: (Long) -> Unit,
) {
    val repo = LocalContext.current.container.repo
    val vm: MoneyViewModel = viewModel { MoneyViewModel(repo) }
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    var addPerson by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(title = { Text("Money") })
                PrimaryTabRow(selectedTabIndex = tab.ordinal) {
                    MoneyTab.entries.forEach { t ->
                        Tab(selected = tab == t, onClick = { tab = t }, text = { Text(t.label) })
                    }
                }
            }
        },
        floatingActionButton = {
            FloatingActionButton(onClick = {
                when (tab) {
                    MoneyTab.ACCOUNTS -> onEditAccount(0)
                    MoneyTab.POTS -> onEditPot(0)
                    MoneyTab.PEOPLE -> addPerson = true
                }
            }) { Icon(Icons.Filled.Add, "Add") }
        },
        contentWindowInsets = WindowInsets(0),
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (tab) {
                MoneyTab.ACCOUNTS -> AccountsTab(vm, onEditAccount)
                MoneyTab.POTS -> PotsTab(vm, onEditPot)
                MoneyTab.PEOPLE -> PeopleTab(vm, onOpenPerson)
            }
        }
    }
    if (addPerson) AddPersonDialog(onDismiss = { addPerson = false })
}

@Composable
private fun SummaryTile(content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) { content() }
    }
}

@Composable
private fun Figure(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = color)
    }
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun AccountsTab(vm: MoneyViewModel, onEdit: (Long) -> Unit) {
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val list = accounts ?: return
    val money = LocalMoneyColors.current
    val set = list.filter { it.account.openingBalanceSet }
    // Pot accounts are deliberately left out of "you have" — that money is already committed.
    val youHave = set.filter { !it.account.type.isCredit && !it.account.isReserved }.sumOf { it.balancePaise }
    val youOwe = set.filter { it.account.type.isCredit }.sumOf { maxOf(0, -it.balancePaise) }
    val unset = list.count { !it.account.openingBalanceSet }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            SummaryTile {
                Row {
                    Figure("You have (banks & cash)", Money.format(youHave), money.income, Modifier.weight(1f))
                    Figure("You owe (cards & credit)", Money.format(youOwe), money.warning, Modifier.weight(1f))
                }
                if (list.any { it.account.isReserved }) {
                    Spacer(Modifier.height(8.dp))
                    Note("🔒 Pot money is not included — it's already set aside.")
                }
            }
        }
        if (unset > 0) {
            item {
                Note(
                    "$unset ${if (unset == 1) "account needs" else "accounts need"} an opening balance. " +
                        "Tap it and enter what your bank shows today — after that the app keeps it up to date.",
                )
            }
        }
        items(list, key = { it.account.id }) { item ->
            val a = item.account
            val shown = balanceDisplay(item)
            ListItem(
                modifier = Modifier.clip(RoundedCornerShape(16.dp)).clickable { onEdit(a.id) },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                leadingContent = { IconBadge(accountTypeIcon(a.type), a.color) },
                headlineContent = { Text(a.name) },
                supportingContent = {
                    Text(
                        buildString {
                            append(if (a.isReserved) "Pot account" else a.type.label)
                            a.last4?.let { append(" ··$it") }
                            if (a.type.isCredit && a.dueDay != null) append(" · due on ${a.dueDay}")
                        },
                    )
                },
                trailingContent = {
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            shown.value,
                            fontWeight = if (shown.tone == BalanceTone.MUTED) FontWeight.Normal else FontWeight.SemiBold,
                            color = shown.tone.color(),
                        )
                        Text(shown.caption, style = MaterialTheme.typography.labelSmall)
                    }
                },
            )
        }
    }
}

@Composable
private fun PotsTab(vm: MoneyViewModel, onEdit: (Long) -> Unit) {
    val pots by vm.pots.collectAsStateWithLifecycle()
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val dateFmt = remember { DateTimeFormatter.ofPattern("d MMM yyyy") }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            SummaryTile {
                Figure("🔒 Reserved in pots", Money.format(pots.sumOf { it.balancePaise }), MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(6.dp))
                Note("Money set aside for payments you know are coming. It's never counted as money you can spend.")
                // Money in pot accounts that isn't assigned to any pot (or pots that exceed the account).
                accounts.orEmpty().filter { it.account.isReserved && it.account.openingBalanceSet }.forEach { acc ->
                    val inPots = pots.filter { it.pot.accountId == acc.account.id }.sumOf { it.balancePaise }
                    val diff = acc.balancePaise - inPots
                    if (diff != 0L) {
                        Spacer(Modifier.height(6.dp))
                        Note(
                            if (diff > 0) "${Money.format(diff)} in ${acc.account.name} isn't in any pot yet."
                            else "Pots add up to ${Money.format(-diff)} more than ${acc.account.name}'s balance — check the pots' \"already saved\" amounts.",
                        )
                    }
                }
            }
        }
        if (pots.isEmpty()) {
            item {
                EmptyState(
                    "🫙", "No pots yet",
                    "Create one for each payment you save up for — e.g. term insurance (₹2,000 every month), health insurance (₹20,000 a year).",
                )
            }
        }
        items(pots, key = { it.pot.id }) { p ->
            val progress = PotStatus.progress(p.pot, p.balancePaise)
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { onEdit(p.pot.id) },
            ) {
                Column(Modifier.padding(14.dp)) {
                    ShareBar(
                        leading = { IconBadge(p.pot.icon, p.pot.color, 36.dp) },
                        label = p.pot.name,
                        sub = "${Money.format(p.balancePaise)} of ${Money.format(progress.targetPaise)} · ${potStateText(progress.state)}",
                        amountPaise = p.balancePaise,
                        fraction = progress.fraction(p.balancePaise),
                        color = p.pot.color,
                    )
                    Spacer(Modifier.height(6.dp))
                    Note(
                        buildString {
                            if (p.pot.monthlyPaise > 0) append("${Money.format(p.pot.monthlyPaise)} a month · ")
                            append(if (PotStatus.hasNoDueDate(p.pot)) "saving up, no due date" else p.pot.cadence.label.lowercase())
                            progress.nextDue?.let { append(" · next due ${it.format(dateFmt)}") }
                            append(" · in ${p.accountName}")
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun PeopleTab(vm: MoneyViewModel, onOpen: (Long) -> Unit) {
    val people by vm.people.collectAsStateWithLifecycle()
    val money = LocalMoneyColors.current
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            SummaryTile {
                Row {
                    Figure("Owed to you", Money.format(people.sumOf { maxOf(0, it.owesMePaise) }), money.income, Modifier.weight(1f))
                    Figure("You owe", Money.format(people.sumOf { maxOf(0, -it.owesMePaise) }), money.warning, Modifier.weight(1f))
                }
            }
        }
        if (people.isEmpty()) {
            item {
                EmptyState("👥", "No people yet", "People are added when you split a bill, or tap + to add someone.")
            }
        }
        items(people, key = { it.person.id }) { p ->
            val owes = p.owesMePaise
            ListItem(
                modifier = Modifier.clip(RoundedCornerShape(16.dp)).clickable { onOpen(p.person.id) },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                leadingContent = { IconBadge(p.person.name.take(1).uppercase(), 0xFF60A5FA) },
                headlineContent = { Text(p.person.name) },
                supportingContent = { p.person.upiId?.let { Text(it) } },
                trailingContent = {
                    Column(horizontalAlignment = Alignment.End) {
                        when {
                            owes > 0 -> {
                                Text(Money.format(owes), fontWeight = FontWeight.SemiBold, color = money.income)
                                Text("owes you", style = MaterialTheme.typography.labelSmall)
                            }
                            owes < 0 -> {
                                Text(Money.format(-owes), fontWeight = FontWeight.SemiBold, color = money.warning)
                                Text("you owe", style = MaterialTheme.typography.labelSmall)
                            }
                            else -> Text("settled ✓", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                },
            )
        }
    }
}

// ---------------- Edit account ----------------

class EditAccountViewModel(private val repo: Repository, private val id: Long) : ViewModel() {
    val isNew = id == 0L
    var loaded by mutableStateOf(isNew); private set
    var name by mutableStateOf("")
    var type by mutableStateOf(AccountType.BANK)
    var institution by mutableStateOf("")
    var last4 by mutableStateOf("")
    var opening by mutableStateOf("")
    var creditLimit by mutableStateOf("")
    var statementDay by mutableStateOf("")
    var dueDay by mutableStateOf("")
    var color by mutableStateOf(PALETTE[7])
    var archived by mutableStateOf(false)
    var reserved by mutableStateOf(false)
    var showErrors by mutableStateOf(false)
    private var original: Account? = null

    init {
        if (!isNew) viewModelScope.launch {
            repo.getAccount(id)?.let { a ->
                original = a
                name = a.name; type = a.type; institution = a.institution.orEmpty(); last4 = a.last4.orEmpty()
                // Credit accounts store money owed as negative; the form shows it as a positive "amount owed".
                val openingShown = if (a.type.isCredit) -a.openingBalancePaise else a.openingBalancePaise
                opening = if (a.openingBalanceSet) Money.toInput(openingShown) else ""
                creditLimit = a.creditLimitPaise?.let(Money::toInput).orEmpty()
                statementDay = a.statementDay?.toString().orEmpty()
                dueDay = a.dueDay?.toString().orEmpty()
                color = a.color; archived = a.archived; reserved = a.isReserved
            }
            loaded = true
        }
    }

    private fun day(s: String) = s.toIntOrNull()?.takeIf { it in 1..31 }
    val nameError get() = showErrors && name.isBlank()
    val last4Error get() = showErrors && last4.isNotEmpty() && !Regex("\\d{4}").matches(last4)
    val openingError get() = showErrors && opening.isNotBlank() && Money.parseAllowZero(opening) == null

    suspend fun save(): Boolean {
        showErrors = true
        if (nameError || last4Error || openingError) return false
        val openingPaise = Money.parseAllowZero(opening)
        val base = original ?: Account(name = name, type = type)
        repo.saveAccount(
            base.copy(
                name = name.trim(),
                type = type,
                institution = institution.trim().ifEmpty { null },
                last4 = last4.ifEmpty { null },
                openingBalancePaise = (openingPaise ?: 0L).let { if (type.isCredit) -it else it },
                openingBalanceSet = openingPaise != null,
                creditLimitPaise = if (type.isCredit) Money.parse(creditLimit) else null,
                statementDay = if (type.isCredit) day(statementDay) else null,
                dueDay = if (type.isCredit) day(dueDay) else null,
                color = color,
                archived = archived,
                isReserved = reserved && !type.isCredit,
            ),
        )
        return true
    }

    suspend fun delete(): Boolean = repo.deleteAccountIfUnused(id)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditAccountScreen(id: Long, onDone: () -> Unit) {
    val repo = LocalContext.current.container.repo
    val vm: EditAccountViewModel = viewModel { EditAccountViewModel(repo, id) }
    val scope = rememberCoroutineScope()
    var confirmDelete by remember { mutableStateOf(false) }
    var deleteBlocked by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (vm.isNew) "Add account" else "Edit account") },
                navigationIcon = { IconButton(onClick = onDone) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    if (!vm.isNew) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Delete") }
                },
            )
        },
    ) { padding ->
        if (!vm.loaded) return@Scaffold
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            OutlinedTextField(
                value = vm.name, onValueChange = { vm.name = it }, label = { Text("Name") },
                isError = vm.nameError, singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            Dropdown(
                label = "Type", options = AccountType.entries, selected = vm.type,
                optionLabel = { "${accountTypeIcon(it)}  ${it.label}" }, onSelect = { vm.type = it },
            )
            OutlinedTextField(
                value = vm.institution, onValueChange = { vm.institution = it },
                label = { Text("Bank / issuer (e.g. HDFC)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = vm.last4,
                onValueChange = { vm.last4 = it.filter(Char::isDigit).take(4) },
                label = { Text("Last 4 digits of account / card") },
                supportingText = { Text("Used later to match bank SMS to this account") },
                isError = vm.last4Error,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = vm.opening,
                onValueChange = { vm.opening = it.filter { c -> c.isDigit() || c == '.' || c == ',' } },
                label = { Text(if (vm.type.isCredit) "Amount owed right now" else "Balance right now") },
                prefix = { Text("₹ ") },
                supportingText = {
                    Text(
                        if (vm.type.isCredit) "Enter 0 if nothing is due. Leave empty if you don't know yet."
                        else "What your bank shows today. Leave empty if you don't know yet.",
                    )
                },
                isError = vm.openingError,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            if (vm.type.isCredit) {
                OutlinedTextField(
                    value = vm.creditLimit,
                    onValueChange = { vm.creditLimit = it.filter { c -> c.isDigit() || c == '.' } },
                    label = { Text("Credit limit (optional)") }, prefix = { Text("₹ ") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = vm.statementDay, onValueChange = { vm.statementDay = it.filter(Char::isDigit).take(2) },
                        label = { Text("Statement day") }, singleLine = true, modifier = Modifier.weight(1f),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    OutlinedTextField(
                        value = vm.dueDay, onValueChange = { vm.dueDay = it.filter(Char::isDigit).take(2) },
                        label = { Text("Due day") }, singleLine = true, modifier = Modifier.weight(1f),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
            } else {
                SwitchRow(
                    "Pot account",
                    "All money here is set aside in pots (e.g. insurance). It is never shown as money you can spend.",
                    vm.reserved,
                ) { vm.reserved = it }
            }
            Text("Colour", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ColorPicker(vm.color) { vm.color = it }
            if (!vm.isNew) {
                SwitchRow("Archived", "Hide from lists; history is kept", vm.archived) { vm.archived = it }
            }
            Spacer(Modifier.height(4.dp))
            Button(onClick = { scope.launch { if (vm.save()) onDone() } }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Text("Save")
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete account?") },
            text = { Text("Accounts that already have transactions or pots can't be deleted — archive them instead.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        confirmDelete = false
                        if (vm.delete()) onDone() else deleteBlocked = true
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
    if (deleteBlocked) {
        AlertDialog(
            onDismissRequest = { deleteBlocked = false },
            title = { Text("Can't delete") },
            text = { Text("This account has transactions or pots. Turn on \"Archived\" to hide it instead.") },
            confirmButton = { TextButton(onClick = { deleteBlocked = false }) { Text("OK") } },
        )
    }
}

@Composable
fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColorPicker(selected: Long, onPick: (Long) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        PALETTE.forEach { c ->
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color(c))
                    .clickable { onPick(c) },
                contentAlignment = Alignment.Center,
            ) {
                if (c == selected) Box(Modifier.size(12.dp).clip(CircleShape).background(Color.White))
            }
        }
    }
}
