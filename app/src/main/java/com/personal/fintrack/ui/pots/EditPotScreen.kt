package com.personal.fintrack.ui.pots

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.personal.fintrack.data.PALETTE
import com.personal.fintrack.data.Repository
import com.personal.fintrack.data.model.Account
import com.personal.fintrack.data.model.Category
import com.personal.fintrack.data.model.CategoryType
import com.personal.fintrack.data.model.Pot
import com.personal.fintrack.data.model.PotCadence
import com.personal.fintrack.ui.accounts.ColorPicker
import com.personal.fintrack.ui.accounts.SwitchRow
import com.personal.fintrack.ui.components.Dropdown
import com.personal.fintrack.util.Money
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

class EditPotViewModel(private val repo: Repository, private val id: Long) : ViewModel() {
    val isNew = id == 0L
    var loaded by mutableStateOf(isNew); private set
    var name by mutableStateOf("")
    var icon by mutableStateOf("🫙")
    var color by mutableStateOf(PALETTE[7])
    var accountId by mutableStateOf<Long?>(null)
    var categoryId by mutableStateOf<Long?>(null)
    var cadence by mutableStateOf(PotCadence.MONTHLY)
    var monthly by mutableStateOf("")
    var target by mutableStateOf("")
    var dueDay by mutableStateOf("")
    var dueDate by mutableStateOf<LocalDate?>(null)
    /** Yearly / one-time pots: the due date is optional. */
    var hasDueDate by mutableStateOf(true)
    var opening by mutableStateOf("")
    var archived by mutableStateOf(false)
    var showErrors by mutableStateOf(false)
    private var original: Pot? = null

    val accounts: StateFlow<List<Account>> = repo.allAccounts().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val categories: StateFlow<List<Category>> = repo.categories().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    init {
        if (!isNew) viewModelScope.launch {
            repo.getPot(id)?.let { p ->
                original = p
                name = p.name; icon = p.icon; color = p.color; accountId = p.accountId; categoryId = p.categoryId
                cadence = p.cadence; monthly = Money.toInput(p.monthlyPaise)
                target = p.targetPaise?.let(Money::toInput).orEmpty()
                dueDay = p.dueDay?.toString().orEmpty()
                dueDate = p.dueEpochDay?.let(LocalDate::ofEpochDay)
                hasDueDate = p.dueEpochDay != null
                opening = if (p.openingPaise == 0L) "" else Money.toInput(p.openingPaise)
                archived = p.archived
            }
            loaded = true
        }
    }

    val nameError get() = showErrors && name.isBlank()
    val accountError get() = showErrors && accountId == null
    /** Save-up pots may leave the monthly amount empty. */
    private val monthlyPaise: Long?
        get() = if (cadence == PotCadence.SAVE_UP && monthly.isBlank()) 0L else Money.parse(monthly)
    val monthlyError get() = showErrors && monthlyPaise == null
    val targetError get() = showErrors && cadence != PotCadence.MONTHLY && Money.parse(target) == null
    val dueError
        get() = showErrors && when (cadence) {
            PotCadence.MONTHLY -> dueDay.toIntOrNull()?.takeIf { it in 1..31 } == null
            PotCadence.YEARLY, PotCadence.ONCE -> hasDueDate && dueDate == null
            PotCadence.SAVE_UP -> false
        }
    private val datedPot get() = (cadence == PotCadence.YEARLY || cadence == PotCadence.ONCE) && hasDueDate

    suspend fun save(): Boolean {
        showErrors = true
        if (nameError || accountError || monthlyError || targetError || dueError) return false
        val base = original ?: Pot(accountId = accountId!!, name = name, icon = icon, color = color, cadence = cadence, monthlyPaise = 0)
        repo.savePot(
            base.copy(
                accountId = accountId!!, name = name.trim(), icon = icon.trim().ifEmpty { "🫙" }, color = color,
                categoryId = categoryId, cadence = cadence, monthlyPaise = monthlyPaise!!,
                targetPaise = if (cadence == PotCadence.MONTHLY) null else Money.parse(target),
                dueDay = if (cadence == PotCadence.MONTHLY) dueDay.toIntOrNull() else null,
                dueEpochDay = if (datedPot) dueDate?.toEpochDay() else null,
                openingPaise = Money.parseAllowZero(opening) ?: 0L,
                archived = archived,
            ),
        )
        return true
    }

    suspend fun delete(): Boolean = repo.deletePotIfUnused(id)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditPotScreen(id: Long, onDone: () -> Unit) {
    val repo = LocalContext.current.container.repo
    val vm: EditPotViewModel = viewModel { EditPotViewModel(repo, id) }
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var pickDate by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var deleteBlocked by remember { mutableStateOf(false) }

    // Pots normally live in a pot account (SBI); fall back to any bank if none is marked yet.
    val potAccounts = accounts.filter { it.isReserved && !it.archived }.ifEmpty { accounts.filter { !it.type.isCredit && !it.archived } }
    LaunchedEffect(potAccounts) {
        if (vm.isNew && vm.accountId == null) vm.accountId = potAccounts.firstOrNull()?.id
    }
    LaunchedEffect(categories) {
        if (vm.isNew && vm.categoryId == null) vm.categoryId = categories.firstOrNull { it.name == "Insurance" }?.id
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (vm.isNew) "New pot" else "Edit pot") },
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
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = vm.icon, onValueChange = { if (it.codePointCount(0, it.length) <= 2) vm.icon = it },
                    label = { Text("Emoji") }, singleLine = true, modifier = Modifier.weight(0.3f),
                )
                OutlinedTextField(
                    value = vm.name, onValueChange = { vm.name = it }, label = { Text("Name, e.g. Health insurance") },
                    isError = vm.nameError, singleLine = true, modifier = Modifier.weight(0.7f),
                )
            }

            Text("What kind of pot?", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                PotCadence.entries.forEachIndexed { i, c ->
                    SegmentedButton(
                        selected = vm.cadence == c, onClick = { vm.cadence = c },
                        shape = SegmentedButtonDefaults.itemShape(i, PotCadence.entries.size),
                    ) { Text(c.short, maxLines = 1) }
                }
            }
            Text(
                vm.cadence.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            OutlinedTextField(
                value = vm.monthly, onValueChange = { vm.monthly = it.filter { c -> c.isDigit() || c == '.' || c == ',' } },
                label = {
                    Text(
                        when (vm.cadence) {
                            PotCadence.MONTHLY -> "Monthly payment"
                            PotCadence.SAVE_UP -> "Set aside each month (optional)"
                            else -> "Set aside each month"
                        },
                    )
                },
                prefix = { Text("₹ ") }, isError = vm.monthlyError, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )

            if (vm.cadence == PotCadence.MONTHLY) {
                OutlinedTextField(
                    value = vm.dueDay, onValueChange = { vm.dueDay = it.filter(Char::isDigit).take(2) },
                    label = { Text("Debited on day of month") }, isError = vm.dueError, singleLine = true,
                    supportingText = { Text("e.g. 15 for the middle of the month") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
                )
            } else {
                OutlinedTextField(
                    value = vm.target, onValueChange = { vm.target = it.filter { c -> c.isDigit() || c == '.' || c == ',' } },
                    label = { Text(if (vm.cadence == PotCadence.SAVE_UP) "Target amount" else "Amount to pay") },
                    prefix = { Text("₹ ") }, isError = vm.targetError, singleLine = true,
                    supportingText = {
                        Text(if (vm.cadence == PotCadence.SAVE_UP) "e.g. ₹50,000 for an emergency fund" else "e.g. ₹20,000 for the yearly premium")
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(),
                )
                if (vm.cadence != PotCadence.SAVE_UP) {
                    SwitchRow(
                        "Has a due date",
                        if (vm.hasDueDate) "Warns you if the pot will be short in time" else "Just saving up — no warnings, only progress",
                        vm.hasDueDate,
                    ) { vm.hasDueDate = it }
                }
                if (vm.cadence != PotCadence.SAVE_UP && vm.hasDueDate) OutlinedButton(onClick = { pickDate = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        vm.dueDate?.let { "📅  Due on " + it.format(DateTimeFormatter.ofPattern("d MMM yyyy")) }
                            ?: "📅  Pick due date",
                        color = if (vm.dueError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    )
                }
                if (vm.cadence == PotCadence.YEARLY && vm.hasDueDate) {
                    Text(
                        "After each year's payment the due date moves forward a year automatically.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            OutlinedTextField(
                value = vm.opening, onValueChange = { vm.opening = it.filter { c -> c.isDigit() || c == '.' || c == ',' } },
                label = { Text("Already saved for this") }, prefix = { Text("₹ ") }, singleLine = true,
                supportingText = { Text("How much of the account's money already belongs to this pot") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(),
            )

            Dropdown(
                label = "Kept in account", options = potAccounts, selected = accounts.firstOrNull { it.id == vm.accountId },
                optionLabel = { it.name }, onSelect = { vm.accountId = it.id }, isError = vm.accountError,
            )
            Dropdown(
                label = "Category for its payments",
                options = categories.filter { it.type == CategoryType.EXPENSE && !it.archived },
                selected = categories.firstOrNull { it.id == vm.categoryId },
                optionLabel = { "${it.icon} ${it.name}" }, onSelect = { vm.categoryId = it.id },
            )

            Text("Colour", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ColorPicker(vm.color) { vm.color = it }
            if (!vm.isNew) SwitchRow("Archived", "Hide this pot; history is kept", vm.archived) { vm.archived = it }

            Spacer(Modifier.height(4.dp))
            Button(onClick = { scope.launch { if (vm.save()) onDone() } }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Text("Save")
            }
        }
    }

    if (pickDate) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = (vm.dueDate ?: LocalDate.now().plusMonths(1)).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { pickDate = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { vm.dueDate = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }
                    pickDate = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { pickDate = false }) { Text("Cancel") } },
        ) { DatePicker(state) }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete pot?") },
            text = { Text("Pots that already have money moved in or payments made can't be deleted — archive them instead.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch { confirmDelete = false; if (vm.delete()) onDone() else deleteBlocked = true }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
    if (deleteBlocked) {
        AlertDialog(
            onDismissRequest = { deleteBlocked = false },
            title = { Text("Can't delete") },
            text = { Text("This pot has history. Turn on \"Archived\" to hide it instead.") },
            confirmButton = { TextButton(onClick = { deleteBlocked = false }) { Text("OK") } },
        )
    }
}
