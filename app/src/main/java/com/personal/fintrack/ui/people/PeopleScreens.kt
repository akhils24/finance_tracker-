package com.personal.fintrack.ui.people

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personal.fintrack.container
import com.personal.fintrack.data.model.Person
import com.personal.fintrack.data.model.TxnKind
import com.personal.fintrack.ui.components.TxnListItem
import com.personal.fintrack.ui.theme.LocalMoneyColors
import com.personal.fintrack.util.Money
import kotlinx.coroutines.launch

/** Add or edit a person. [existing] null = new. */
@Composable
fun AddPersonDialog(existing: Person? = null, onDismiss: () -> Unit, onSaved: (Long) -> Unit = {}) {
    val repo = LocalContext.current.container.repo
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var upi by remember { mutableStateOf(existing?.upiId.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Add person" else "Edit person") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(
                    value = upi, onValueChange = { upi = it.trim() }, singleLine = true,
                    label = { Text("UPI ID (optional)") },
                    supportingText = { Text("Lets the app recognise their Google Pay repayments automatically later") },
                )
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                scope.launch {
                    val id = repo.savePerson((existing ?: Person(name = name)).copy(name = name, upiId = upi.ifBlank { null }))
                    onSaved(id)
                    onDismiss()
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonScreen(
    id: Long,
    onBack: () -> Unit,
    onOpenTxn: (Long) -> Unit,
    onRecordRepayment: (kind: TxnKind, personId: Long, amountPaise: Long) -> Unit,
) {
    val repo = LocalContext.current.container.repo
    val people by remember(id) { repo.peopleWithBalance() }.collectAsStateWithLifecycle(initialValue = null)
    val rows by remember(id) { repo.rowsForPerson(id) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val me = people?.firstOrNull { it.person.id == id }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val money = LocalMoneyColors.current
    var editing by remember { mutableStateOf(false) }
    var confirmWriteOff by remember { mutableStateOf(false) }
    // Write-off applies to split-bill shares only.
    val openShares = rows.any { it.splitCount > 0 && it.txn.kind == TxnKind.SPEND }
    androidx.compose.runtime.LaunchedEffect(people, me) {
        if (people != null && me == null) onBack() // person removed (e.g. demo data cleared)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(me?.person?.name ?: "") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = { IconButton(onClick = { editing = true }) { Icon(Icons.Filled.Edit, "Edit") } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (me == null) return@Scaffold
        val owes = me.owesMePaise
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            when {
                                owes > 0 -> "${me.person.name} owes you"
                                owes < 0 -> "You owe ${me.person.name}"
                                else -> "All settled"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            Money.format(kotlin.math.abs(owes)),
                            style = MaterialTheme.typography.displaySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (owes >= 0) money.income else money.warning,
                        )
                        me.person.upiId?.let { Text("UPI: $it", style = MaterialTheme.typography.bodySmall) }
                        if (owes != 0L) {
                            Spacer(Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = {
                                    onRecordRepayment(
                                        if (owes > 0) TxnKind.REPAYMENT_RECEIVED else TxnKind.REPAYMENT_MADE,
                                        id, kotlin.math.abs(owes),
                                    )
                                }) { Text(if (owes > 0) "They paid me" else "I paid them") }
                                if (owes > 0 && openShares) {
                                    OutlinedButton(onClick = { confirmWriteOff = true }) { Text("Write off") }
                                }
                            }
                        }
                    }
                }
            }
            item {
                Text(
                    "History",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 16.dp, bottom = 4.dp),
                )
            }
            items(rows, key = { it.txn.id }) { row -> TxnListItem(row, onClick = { onOpenTxn(row.txn.id) }, showDate = true) }
        }
    }

    if (editing && me != null) AddPersonDialog(existing = me.person, onDismiss = { editing = false })

    if (confirmWriteOff && me != null) {
        AlertDialog(
            onDismissRequest = { confirmWriteOff = false },
            title = { Text("Write off ${Money.format(me.owesMePaise)}?") },
            text = {
                Text(
                    "You stop expecting this money from ${me.person.name}. Their unpaid share of split bills " +
                        "becomes your own spending on those bills.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmWriteOff = false
                    scope.launch {
                        val done = repo.writeOff(id, me.owesMePaise)
                        snackbar.showSnackbar("Wrote off ${Money.format(done)}")
                    }
                }) { Text("Write off") }
            },
            dismissButton = { TextButton(onClick = { confirmWriteOff = false }) { Text("Cancel") } },
        )
    }
}
