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
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.personal.fintrack.ui.components.Dropdown
import com.personal.fintrack.ui.components.IconBadge
import com.personal.fintrack.ui.components.accountTypeIcon
import com.personal.fintrack.ui.theme.LocalMoneyColors
import com.personal.fintrack.util.Money
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class AccountsViewModel(repo: Repository) : ViewModel() {
    val accounts: StateFlow<List<AccountWithBalance>?> =
        repo.accountsWithBalance().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsScreen(onEdit: (Long) -> Unit) {
    val repo = LocalContext.current.container.repo
    val vm: AccountsViewModel = viewModel { AccountsViewModel(repo) }
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val money = LocalMoneyColors.current

    Scaffold(
        topBar = { TopAppBar(title = { Text("Accounts") }) },
        floatingActionButton = {
            FloatingActionButton(onClick = { onEdit(0) }) { Icon(Icons.Filled.Add, "Add account") }
        },
        contentWindowInsets = WindowInsets(0),
    ) { padding ->
        val list = accounts ?: return@Scaffold
        val assets = list.filter { !it.account.type.isCredit }.sumOf { it.balancePaise }
        val owed = list.filter { it.account.type.isCredit }.sumOf { maxOf(0, -it.balancePaise) }
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(16.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text("In accounts & cash", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(Money.format(assets), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = money.income)
                        }
                        Column(Modifier.weight(1f)) {
                            Text("Owed on credit", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(Money.format(owed), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = money.warning)
                        }
                    }
                }
            }
            item {
                Text(
                    "Balances are calculated from your opening balance plus the transactions recorded here. " +
                        "Set each account's opening balance once so they match your bank.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }
            items(list, key = { it.account.id }) { item ->
                val a = item.account
                val credit = a.type.isCredit
                ListItem(
                    modifier = Modifier.clip(RoundedCornerShape(16.dp)).clickable { onEdit(a.id) },
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    leadingContent = { IconBadge(accountTypeIcon(a.type), a.color) },
                    headlineContent = { Text(a.name) },
                    supportingContent = {
                        Text(
                            buildString {
                                append(a.type.label)
                                a.last4?.let { append(" ··$it") }
                                if (credit && a.dueDay != null) append(" · due on ${a.dueDay}")
                            },
                        )
                    },
                    trailingContent = {
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                if (credit) Money.format(maxOf(0, -item.balancePaise)) else Money.format(item.balancePaise),
                                fontWeight = FontWeight.SemiBold,
                                color = if (credit) money.warning else MaterialTheme.colorScheme.onSurface,
                            )
                            Text(if (credit) "outstanding" else "balance", style = MaterialTheme.typography.labelSmall)
                        }
                    },
                )
            }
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
    var showErrors by mutableStateOf(false)
    private var original: Account? = null

    init {
        if (!isNew) viewModelScope.launch {
            repo.getAccount(id)?.let { a ->
                original = a
                name = a.name; type = a.type; institution = a.institution.orEmpty(); last4 = a.last4.orEmpty()
                // Credit accounts store money owed as negative; the form shows it as a positive "amount owed".
                val openingShown = if (a.type.isCredit) -a.openingBalancePaise else a.openingBalancePaise
                opening = if (openingShown == 0L) "" else Money.toInput(kotlin.math.abs(openingShown))
                creditLimit = a.creditLimitPaise?.let(Money::toInput).orEmpty()
                statementDay = a.statementDay?.toString().orEmpty()
                dueDay = a.dueDay?.toString().orEmpty()
                color = a.color; archived = a.archived
            }
            loaded = true
        }
    }

    private fun day(s: String) = s.toIntOrNull()?.takeIf { it in 1..31 }
    val nameError get() = showErrors && name.isBlank()
    val last4Error get() = showErrors && last4.isNotEmpty() && !Regex("\\d{4}").matches(last4)
    val openingError get() = showErrors && opening.isNotBlank() && Money.parse(opening) == null

    suspend fun save(): Boolean {
        showErrors = true
        if (nameError || last4Error || openingError) return false
        val openingPaise = Money.parse(opening) ?: 0L
        val base = original ?: Account(name = name, type = type)
        repo.saveAccount(
            base.copy(
                name = name.trim(),
                type = type,
                institution = institution.trim().ifEmpty { null },
                last4 = last4.ifEmpty { null },
                openingBalancePaise = if (type.isCredit) -openingPaise else openingPaise,
                creditLimitPaise = if (type.isCredit) Money.parse(creditLimit) else null,
                statementDay = if (type.isCredit) day(statementDay) else null,
                dueDay = if (type.isCredit) day(dueDay) else null,
                color = color,
                archived = archived,
            ),
        )
        return true
    }

    suspend fun delete(): Boolean = repo.deleteAccountIfUnused(id)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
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
                label = { Text(if (vm.type.isCredit) "Amount owed when you start tracking" else "Opening balance") },
                prefix = { Text("₹ ") },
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
            }
            Text("Colour", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ColorPicker(vm.color) { vm.color = it }
            if (!vm.isNew) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Archived")
                        Text("Hide from lists; history is kept", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = vm.archived, onCheckedChange = { vm.archived = it })
                }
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
            text = { Text("Accounts that already have transactions can't be deleted — archive them instead.") },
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
            text = { Text("This account has transactions. Turn on \"Archived\" to hide it instead.") },
            confirmButton = { TextButton(onClick = { deleteBlocked = false }) { Text("OK") } },
        )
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

