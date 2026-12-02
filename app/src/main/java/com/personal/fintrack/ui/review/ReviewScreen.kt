package com.personal.fintrack.ui.review

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personal.fintrack.capture.AccountHint
import com.personal.fintrack.container
import com.personal.fintrack.data.model.Account
import com.personal.fintrack.data.model.TxnKind
import com.personal.fintrack.data.model.TxnRow
import com.personal.fintrack.ui.components.Dropdown
import com.personal.fintrack.ui.components.EmptyState
import com.personal.fintrack.ui.components.TxnAmount
import com.personal.fintrack.ui.components.txnTitle
import com.personal.fintrack.util.Dates
import kotlinx.coroutines.launch

/** Auto-captured transactions the app wasn't sure about. One tap to confirm, or open the editor to fix. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReviewScreen(onBack: () -> Unit, onEdit: (Long) -> Unit) {
    val repo = LocalContext.current.container.repo
    val rows by remember { repo.reviewRows() }.collectAsStateWithLifecycle(initialValue = null)
    val accounts by remember { repo.allAccounts() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("To review") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        val list = rows ?: return@Scaffold
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (list.isEmpty()) {
                item { EmptyState("✅", "All caught up", "New payments the app isn't sure about will appear here.") }
            }
            items(list, key = { it.txn.id }) { row ->
                ReviewCard(
                    row = row,
                    accounts = accounts.filter { !it.archived },
                    onConfirm = { accountId -> scope.launch { repo.confirmTxn(row.txn.id, accountId) } },
                    onIgnore = { scope.launch { repo.ignoreTxn(row.txn.id) } },
                    onEdit = { onEdit(row.txn.id) },
                )
            }
        }
    }
}

/** Why this one needs a look, in plain words. */
private fun reason(row: TxnRow, hint: AccountHint?): String = when {
    hint != null -> "Which account is ${hint.label()}?"
    row.txn.kind == TxnKind.REPAYMENT_RECEIVED -> "Is this ${row.personName}'s share of a split bill?"
    row.txn.kind == TxnKind.INCOME -> "Money received — income, a repayment, or a refund?"
    row.txn.potId != null -> "Paid from the ${row.potName} pot?"
    row.accountType.isCredit && row.txn.kind == TxnKind.REFUND -> "Money back on your card — a refund?"
    else -> "Check the details"
}

@Composable
private fun ReviewCard(
    row: TxnRow,
    accounts: List<Account>,
    onConfirm: (Long?) -> Unit,
    onIgnore: () -> Unit,
    onEdit: () -> Unit,
) {
    val hint = AccountHint.decode(row.txn.accountHint)
    var account by remember(row.txn.id) { mutableStateOf<Account?>(null) }
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(reason(row, hint), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(txnTitle(row), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        buildString {
                            append(row.txn.kind.label)
                            row.categoryName?.let { append(" · $it") }
                            if (hint == null) append(" · ${row.accountName}")
                            append(" · ${Dates.date(row.txn.timestamp)} ${Dates.time(row.txn.timestamp)}")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                TxnAmount(row.txn.kind, row.txn.amountPaise)
            }
            if (hint != null) {
                Dropdown(
                    label = "Account",
                    options = accounts.filter { a -> if (hint.instrument.name == "CREDIT_CARD") a.type.isCredit else !a.type.isCredit },
                    selected = account,
                    optionLabel = { it.name },
                    onSelect = { account = it },
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    enabled = hint == null || account != null,
                    onClick = { onConfirm(account?.id) },
                ) { Text("Looks right") }
                OutlinedButton(onClick = onEdit) { Text("Edit") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onIgnore) { Text("Not a payment") }
            }
        }
    }
}
