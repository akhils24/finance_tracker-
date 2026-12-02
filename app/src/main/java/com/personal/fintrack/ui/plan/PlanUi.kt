package com.personal.fintrack.ui.plan

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.personal.fintrack.data.Repository
import com.personal.fintrack.data.model.AccountWithBalance
import com.personal.fintrack.data.model.Category
import com.personal.fintrack.data.model.TxnRow
import com.personal.fintrack.domain.CategoryBudget
import com.personal.fintrack.domain.MonthPlan
import com.personal.fintrack.domain.Planning
import com.personal.fintrack.domain.SafeToSpend
import com.personal.fintrack.ui.components.IconBadge
import com.personal.fintrack.ui.theme.LocalMoneyColors
import com.personal.fintrack.util.Dates
import com.personal.fintrack.util.Money
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.time.LocalDate
import java.time.YearMonth

/** Everything the Plan tab and the home hero need for one month. */
data class PlanState(
    val plan: MonthPlan,
    /** Only for the current month. */
    val safe: SafeToSpend?,
    /** Every active expense category (limited first), for setting limits. */
    val allBudgets: List<CategoryBudget>,
    /** Average monthly spend per category over the 3 months before this one. */
    val averages: Map<Long, Long>,
    val rows: List<TxnRow>,
    val accounts: List<AccountWithBalance>,
)

fun planState(repo: Repository, month: YearMonth): Flow<PlanState> {
    val from = Dates.startOfDay(month.minusMonths(3).atDay(1))
    val monthStart = Dates.startOfDay(month.atDay(1))
    val to = Dates.startOfDay(month.plusMonths(1).atDay(1))
    return combine(repo.rows(from, to), repo.categories(), repo.allPots(), repo.accountsWithBalance(), repo.allAccounts()) {
            rows, cats, pots, accounts, allAccounts ->
        val reserved = allAccounts.filter { it.isReserved }.map { it.id }.toSet()
        val plan = Planning.monthPlan(month, LocalDate.now(), rows, cats, pots, reserved)
        val shown = plan.categories.map { it.category.id }.toSet()
        val rest = cats
            .filter { it.type == com.personal.fintrack.data.model.CategoryType.EXPENSE && !it.archived && !it.excludedFromSpend }
            .filter { it.id !in shown }
            .map { CategoryBudget(it, 0) }
        PlanState(
            plan = plan,
            safe = if (plan.isCurrent) Planning.safeToSpend(plan, rows, accounts, reserved) else null,
            allBudgets = plan.categories + rest,
            averages = Planning.averageByCategory(rows.filter { it.txn.timestamp < monthStart }, 3, reserved),
            rows = rows,
            accounts = accounts,
        )
    }
}

/** Green below 80%, amber from 80%, red when over. */
@Composable
fun budgetColor(fraction: Float): Color {
    val money = LocalMoneyColors.current
    return when {
        fraction > 1f -> MaterialTheme.colorScheme.error
        fraction >= 0.8f -> money.warning
        else -> money.income
    }
}

@Composable
fun ProgressLine(fraction: Float, color: Color, height: Dp = 8.dp) {
    Box(
        Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(height / 2))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        Box(
            Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f))
                .clip(RoundedCornerShape(height / 2)).background(color),
        )
    }
}

/** One category: spent / limit, bar, and what's left or the pace warning. */
@Composable
fun CategoryBudgetRow(b: CategoryBudget, onClick: (() -> Unit)? = null) {
    val c = b.category
    val limit = b.limitPaise
    Column(
        Modifier.fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(c.icon, c.color, 32.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(c.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = when {
                    limit == null -> if (onClick != null) "No limit · tap to set" else "No limit"
                    b.spentPaise > limit -> "${Money.format(b.spentPaise - limit)} over ⚠️"
                    b.projectedOverPaise != null -> "${Money.format(limit - b.spentPaise)} left · on track to overspend by ${Money.format(b.projectedOverPaise)}"
                    else -> "${Money.format(limit - b.spentPaise)} left"
                }
                Text(
                    sub, style = MaterialTheme.typography.bodySmall,
                    color = if (limit != null && (b.spentPaise > limit || b.projectedOverPaise != null)) budgetColor(b.fraction.coerceAtLeast(0.8f))
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                Money.format(b.spentPaise) + (limit?.let { " / " + Money.compact(it) } ?: ""),
                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
            )
        }
        if (limit != null) {
            Spacer(Modifier.height(6.dp))
            ProgressLine(b.fraction, budgetColor(b.fraction), 6.dp)
        }
    }
}

/** Set / change / remove a category's monthly limit. */
@Composable
fun LimitDialog(category: Category, averagePaise: Long?, onDismiss: () -> Unit, onSave: (Long?) -> Unit) {
    var text by remember { mutableStateOf(category.monthlyLimitPaise?.let(Money::toInput).orEmpty()) }
    val parsed = Money.parse(text)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${category.icon} ${category.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text, onValueChange = { text = it.filter { c -> c.isDigit() || c == '.' || c == ',' } },
                    label = { Text("Monthly limit") }, prefix = { Text("₹ ") }, singleLine = true,
                    isError = text.isNotBlank() && parsed == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                if (averagePaise != null && averagePaise > 0) {
                    Text(
                        "You spent about ${Money.format(averagePaise)} a month here over the last 3 months.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = { text = Money.toInput(roundUp(averagePaise)) }) {
                        Text("Use ${Money.format(roundUp(averagePaise))}")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = text.isBlank() || parsed != null, onClick = { onSave(parsed) }) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (category.monthlyLimitPaise != null) TextButton(onClick = { onSave(null) }) { Text("Remove limit") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

/** Round up to the next ₹500 so suggestions are easy numbers. */
private fun roundUp(paise: Long): Long = ((paise + 49_999) / 50_000) * 50_000
