package com.personal.fintrack.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.personal.fintrack.data.model.AccountType
import com.personal.fintrack.data.model.AccountWithBalance
import com.personal.fintrack.data.model.TxnKind
import com.personal.fintrack.data.model.TxnRow
import com.personal.fintrack.ui.theme.LocalMoneyColors
import com.personal.fintrack.util.Dates
import com.personal.fintrack.util.Money

@Composable
fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                action?.invoke()
            }
            Spacer(Modifier.padding(top = 8.dp))
            content()
        }
    }
}

@Composable
fun ColorDot(color: Long, size: Dp = 10.dp) {
    Box(Modifier.size(size).background(Color(color), CircleShape))
}

/** Emoji inside a soft tinted circle. */
@Composable
fun IconBadge(icon: String, color: Long, size: Dp = 40.dp) {
    Box(
        Modifier.size(size).background(Color(color).copy(alpha = 0.18f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(icon, fontSize = (size.value * 0.45f).sp)
    }
}

fun accountTypeIcon(type: AccountType): String = when (type) {
    AccountType.BANK -> "🏦"
    AccountType.CREDIT_CARD -> "💳"
    AccountType.CREDIT_LINE -> "🧾"
    AccountType.WALLET -> "👛"
    AccountType.UPI_LITE -> "⚡"
    AccountType.CASH -> "💵"
}

/** Signed, coloured amount for a transaction row. */
@Composable
fun TxnAmount(kind: TxnKind, paise: Long, modifier: Modifier = Modifier) {
    val colors = LocalMoneyColors.current
    val (prefix, color) = when {
        kind == TxnKind.TRANSFER -> "" to colors.neutral
        kind.isInflow -> "+" to colors.income
        else -> "−" to colors.spend
    }
    Text(
        prefix + Money.format(paise),
        modifier = modifier,
        color = color,
        style = MaterialTheme.typography.bodyLarge,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
    )
}

fun txnTitle(row: TxnRow): String {
    val t = row.txn
    val person = row.personName ?: "someone"
    return when (t.kind) {
        TxnKind.TRANSFER -> t.payeeName ?: "Transfer"
        TxnKind.REPAYMENT_RECEIVED -> "$person paid you back"
        TxnKind.REPAYMENT_MADE -> "You paid $person back"
        TxnKind.LENT -> "Lent to $person"
        TxnKind.BORROWED -> "Borrowed from $person"
        else -> t.payeeName ?: row.categoryName ?: t.kind.label
    }
}

@Composable
fun TxnListItem(row: TxnRow, onClick: () -> Unit, showDate: Boolean = false) {
    val t = row.txn
    val subtitle = buildString {
        if (t.status == com.personal.fintrack.data.model.TxnStatus.NEEDS_REVIEW) append("⚠️ Review · ")
        when {
            t.kind == TxnKind.TRANSFER -> append("${row.accountName} → ${row.counterAccountName ?: "?"}")
            t.kind.needsPerson -> append(row.accountName)
            else -> {
                append(row.categoryName ?: "Uncategorised")
                append(" · ")
                append(row.accountName)
            }
        }
        row.potName?.let { append(" · from $it pot") }
        if (showDate) append(" · ${Dates.date(t.timestamp)}") else append(" · ${Dates.time(t.timestamp)}")
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            t.kind == TxnKind.TRANSFER -> IconBadge("🔁", 0xFF94A3B8)
            t.kind.needsPerson -> IconBadge("👥", 0xFF60A5FA)
            else -> IconBadge(row.categoryIcon ?: "❔", row.categoryColor ?: 0xFF94A3B8)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(txnTitle(row), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            TxnAmount(t.kind, t.amountPaise)
            if (row.splitCount > 0) {
                Text(
                    "your share ${Money.format(row.mySharePaise)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

enum class BalanceTone { NORMAL, OWED, MUTED, ACTION }

data class BalanceDisplay(val value: String, val caption: String, val tone: BalanceTone)

/**
 * One rule for showing an account's money everywhere:
 *  - opening balance never entered → "Set balance" (never a made-up number)
 *  - pot account → shown only as reserved, never as spendable balance
 *  - credit → "outstanding", or "extra paid" if overpaid
 */
fun balanceDisplay(a: AccountWithBalance): BalanceDisplay {
    val acc = a.account
    val b = a.balancePaise
    return when {
        !acc.openingBalanceSet -> BalanceDisplay("Set balance", "not set yet", BalanceTone.ACTION)
        acc.isReserved -> BalanceDisplay("🔒 " + Money.format(b), "reserved in pots", BalanceTone.MUTED)
        acc.type.isCredit && b > 0 -> BalanceDisplay(Money.format(b), "extra paid", BalanceTone.NORMAL)
        acc.type.isCredit -> BalanceDisplay(Money.format(-b), "outstanding", BalanceTone.OWED)
        else -> BalanceDisplay(Money.format(b), "balance", BalanceTone.NORMAL)
    }
}

@Composable
fun BalanceTone.color(): Color = when (this) {
    BalanceTone.NORMAL -> MaterialTheme.colorScheme.onSurface
    BalanceTone.OWED -> LocalMoneyColors.current.warning
    BalanceTone.MUTED -> MaterialTheme.colorScheme.onSurfaceVariant
    BalanceTone.ACTION -> MaterialTheme.colorScheme.primary
}

/** Read-only dropdown for picking one option. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> Dropdown(
    label: String,
    options: List<T>,
    selected: T?,
    optionLabel: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }, modifier = modifier) {
        OutlinedTextField(
            value = selected?.let(optionLabel) ?: "",
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            isError = isError,
            singleLine = true,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable, true),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(optionLabel(option)) },
                    onClick = { onSelect(option); expanded = false },
                )
            }
        }
    }
}

@Composable
fun EmptyState(emoji: String, title: String, body: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(
        modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(emoji, fontSize = 44.sp)
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        action?.invoke()
    }
}
