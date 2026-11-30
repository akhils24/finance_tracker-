package com.personal.fintrack.domain

import com.personal.fintrack.data.model.AccountWithBalance
import com.personal.fintrack.data.model.PayApp
import com.personal.fintrack.data.model.TxnKind
import com.personal.fintrack.data.model.TxnRow
import com.personal.fintrack.data.model.TxnStatus
import com.personal.fintrack.util.Period

data class Share(
    val key: String,
    val label: String,
    val icon: String?,
    val color: Long,
    val amountPaise: Long,
    val count: Int,
)

data class AccountSummary(
    val account: AccountWithBalance,
    val spentPaise: Long,
    val count: Int,
)

data class DashboardData(
    val period: Period,
    val spentPaise: Long,
    val incomePaise: Long,
    val prevSpentPaise: Long,
    /** Part of [spentPaise] paid from pots (money set aside earlier, e.g. an annual premium). */
    val potFundedPaise: Long,
    val prevPotFundedPaise: Long,
    val txnCount: Int,
    val byAccount: List<AccountSummary>,
    val byCategory: List<Share>,
    val byApp: List<Share>,
    val recent: List<TxnRow>,
) {
    val netPaise: Long get() = incomePaise - spentPaise

    /**
     * % change vs previous period, ignoring pot-funded payments so an annual premium
     * doesn't look like overspending. Null when there is nothing to compare with.
     */
    val changePct: Int?
        get() {
            val now = spentPaise - potFundedPaise
            val before = prevSpentPaise - prevPotFundedPaise
            return if (before <= 0) null else (((now - before) * 100.0) / before).toInt()
        }
}

object Summaries {
    /**
     * How much a row adds to "spending": spends count (only *your share* of a split), refunds reduce it.
     * Transfers (own accounts, ATM, card bill), income, lending/repayments and excluded categories don't count.
     */
    fun spendDelta(row: TxnRow): Long {
        if (row.txn.status != TxnStatus.CONFIRMED || row.categoryExcluded == true) return 0
        return when (row.txn.kind) {
            TxnKind.SPEND -> row.mySharePaise
            TxnKind.REFUND -> -row.txn.amountPaise
            else -> 0
        }
    }

    private fun isIncome(row: TxnRow) =
        row.txn.status == TxnStatus.CONFIRMED && row.txn.kind == TxnKind.INCOME

    fun build(
        period: Period,
        rows: List<TxnRow>,
        previousRows: List<TxnRow>,
        accounts: List<AccountWithBalance>,
    ): DashboardData {
        val spending = rows.filter { spendDelta(it) != 0L }

        val byAccount = accounts.map { a ->
            val mine = spending.filter { it.txn.accountId == a.account.id }
            AccountSummary(a, mine.sumOf(::spendDelta), mine.count { it.txn.kind == TxnKind.SPEND })
        }

        val byCategory = spending.groupBy { it.txn.categoryId }
            .map { (id, list) ->
                val first = list.first()
                Share(
                    key = id?.toString() ?: "none",
                    label = first.categoryName ?: "Uncategorised",
                    icon = first.categoryIcon ?: "❔",
                    color = first.categoryColor ?: 0xFF94A3B8,
                    amountPaise = list.sumOf(::spendDelta),
                    count = list.count { it.txn.kind == TxnKind.SPEND },
                )
            }
            .filter { it.amountPaise > 0 }
            .sortedByDescending { it.amountPaise }

        val byApp = spending.groupBy { it.txn.payApp }
            .map { (app, list) ->
                Share(
                    key = app.name,
                    label = app.label,
                    icon = null,
                    color = APP_COLORS[app] ?: 0xFF94A3B8,
                    amountPaise = list.sumOf(::spendDelta),
                    count = list.count { it.txn.kind == TxnKind.SPEND },
                )
            }
            .filter { it.amountPaise > 0 }
            .sortedByDescending { it.amountPaise }

        return DashboardData(
            period = period,
            spentPaise = rows.sumOf(::spendDelta),
            incomePaise = rows.filter(::isIncome).sumOf { it.txn.amountPaise },
            prevSpentPaise = previousRows.sumOf(::spendDelta),
            potFundedPaise = rows.filter { it.txn.potId != null }.sumOf(::spendDelta),
            prevPotFundedPaise = previousRows.filter { it.txn.potId != null }.sumOf(::spendDelta),
            txnCount = rows.size,
            byAccount = byAccount,
            byCategory = byCategory,
            byApp = byApp,
            recent = rows.take(5),
        )
    }

    private val APP_COLORS = mapOf(
        PayApp.GPAY to 0xFF60A5FA,
        PayApp.BHIM to 0xFFFB923C,
        PayApp.PAYZAPP to 0xFFA78BFA,
        PayApp.SLICE to 0xFFF472B6,
        PayApp.PHONEPE to 0xFF818CF8,
        PayApp.PAYTM to 0xFF22D3EE,
        PayApp.OTHER to 0xFFFBBF24,
        PayApp.NONE to 0xFF94A3B8,
    )
}
