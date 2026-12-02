package com.personal.fintrack.domain

import com.personal.fintrack.data.model.AccountWithBalance
import com.personal.fintrack.data.model.Category
import com.personal.fintrack.data.model.CategoryType
import com.personal.fintrack.data.model.Pot
import com.personal.fintrack.data.model.TxnKind
import com.personal.fintrack.data.model.TxnRow
import com.personal.fintrack.data.model.TxnStatus
import com.personal.fintrack.util.Dates
import java.time.LocalDate
import java.time.YearMonth

/** One category's spending against its limit for a month. */
data class CategoryBudget(
    val category: Category,
    val spentPaise: Long,
    /** At the current pace this category will end the month this much over its limit (current month only). */
    val projectedOverPaise: Long? = null,
) {
    val limitPaise: Long? get() = category.monthlyLimitPaise
    val leftPaise: Long? get() = limitPaise?.let { it - spentPaise }
    val fraction: Float get() = limitPaise?.takeIf { it > 0 }?.let { spentPaise.toFloat() / it } ?: 0f
}

/**
 * The plan for one calendar month (PLAN.md §11.1):
 * income for the month − pot set-aside − bills = available; compared with the sum of category limits.
 */
data class MonthPlan(
    val month: YearMonth,
    val today: LocalDate,
    /** All income counted for this month (salary received at the end of last month included). */
    val incomePaise: Long,
    val salaryPaise: Long,
    val salaryDate: LocalDate?,
    /** Sum of the pots' monthly amounts. */
    val potsPlannedPaise: Long,
    /** Actually moved into pot accounts (SBI, slice Savings) for this month. */
    val potsMovedPaise: Long,
    /** Recurring bills (Phase 3b). */
    val billsPaise: Long,
    /** Spending that counts against limits: my share, refunds subtracted, pot-funded payments excluded. */
    val spentPaise: Long,
    /** Paid from pots this month — shown for information, never against limits. */
    val potFundedPaise: Long,
    /** Part of [spentPaise] in categories without a limit (and uncategorised). */
    val noLimitSpentPaise: Long,
    /** Expense categories with a limit or with spending, most urgent first. */
    val categories: List<CategoryBudget>,
) {
    val limitsTotalPaise: Long get() = categories.sumOf { it.limitPaise ?: 0L }
    val hasLimits: Boolean get() = limitsTotalPaise > 0
    val availablePaise: Long get() = incomePaise - potsPlannedPaise - billsPaise
    /** Positive = money not assigned to any limit (savings); negative = limits add up to more than you have. */
    val unplannedPaise: Long get() = availablePaise - limitsTotalPaise

    /** Left of the monthly limit (sum of category limits); null until limits are set. Negative = over. */
    val leftPaise: Long? get() = if (hasLimits) limitsTotalPaise - spentPaise else null
    val fraction: Float get() = if (hasLimits) spentPaise.toFloat() / limitsTotalPaise else 0f

    val isCurrent: Boolean get() = YearMonth.from(today) == month
    /** Days left including today (current month); whole month for a future month; 0 for a past month. */
    val daysLeft: Int
        get() = when {
            isCurrent -> month.lengthOfMonth() - today.dayOfMonth + 1
            month.isAfter(YearMonth.from(today)) -> month.lengthOfMonth()
            else -> 0
        }
    val perDayPaise: Long? get() = leftPaise?.takeIf { it > 0 && daysLeft > 0 }?.let { it / daysLeft }
}

/**
 * What can really be spent for the rest of the month, from actual money (PLAN.md §11.2).
 * Pot accounts are never included.
 */
data class SafeToSpend(
    /** Spendable accounts: bank accounts that are not pot accounts, cash, wallets. */
    val spendablePaise: Long,
    /** Owed on credit cards / credit lines — card spends must be repaid from spendable money. */
    val creditOwedPaise: Long,
    /** Next month's salary that has already arrived, minus what was already moved to pots from it. */
    val nextMonthHeldPaise: Long,
    /** This month's pot transfer not yet made — that money is still sitting in HDFC. */
    val potTransferPendingPaise: Long,
    /** Bills still due this month (Phase 3b). */
    val billsDuePaise: Long,
    /** Accounts whose balance isn't set; until set, no number is shown. */
    val missingBalances: List<String>,
    val daysLeft: Int,
) {
    val ready: Boolean get() = missingBalances.isEmpty()
    val totalPaise: Long
        get() = spendablePaise - creditOwedPaise - nextMonthHeldPaise - potTransferPendingPaise - billsDuePaise
    val perDayPaise: Long get() = if (totalPaise > 0 && daysLeft > 0) totalPaise / daysLeft else 0
}

object Planning {
    /** Salary arriving in the last N days of a month is next month's income (paid on the last working day). */
    const val SALARY_WINDOW_DAYS = 5

    /** Before this day of the month, pace warnings are too noisy to be useful. */
    private const val PACE_FROM_DAY = 5

    fun key(month: YearMonth): Int = month.year * 100 + month.monthValue
    fun monthOf(key: Int): YearMonth = YearMonth.of(key / 100, key % 100)

    fun isSalary(row: TxnRow): Boolean =
        row.txn.kind == TxnKind.INCOME && row.categoryName?.contains("salary", ignoreCase = true) == true

    /** Automatic rule: salary in the last [SALARY_WINDOW_DAYS] days of a month counts for the next month. */
    fun autoIncomeMonth(date: LocalDate, salary: Boolean): YearMonth {
        val ym = YearMonth.from(date)
        return if (salary && date.dayOfMonth > date.lengthOfMonth() - SALARY_WINDOW_DAYS) ym.plusMonths(1) else ym
    }

    /** The month an income row counts for: the user's choice if set, else the automatic rule. */
    fun incomeMonth(row: TxnRow): YearMonth =
        row.txn.incomeMonth?.let(::monthOf) ?: autoIncomeMonth(Dates.localDate(row.txn.timestamp), isSalary(row))

    private fun confirmed(row: TxnRow) = row.txn.status == TxnStatus.CONFIRMED

    /** Paid from pot money (a pot, or any pot account) — never counts against limits or spendable money. */
    fun isPotFunded(row: TxnRow, reservedAccountIds: Set<Long>): Boolean =
        row.txn.potId != null || row.txn.accountId in reservedAccountIds

    /** Own money moved from a spendable account into a pot account (SBI, slice Savings). */
    fun isPotTransfer(row: TxnRow, reservedAccountIds: Set<Long>): Boolean =
        confirmed(row) && row.txn.kind == TxnKind.TRANSFER &&
            row.txn.counterAccountId in reservedAccountIds && row.txn.accountId !in reservedAccountIds

    private fun salaryRows(rows: List<TxnRow>, month: YearMonth) =
        rows.filter { confirmed(it) && isSalary(it) && incomeMonth(it) == month }

    /** Pot transfers made from [fromMillis] until [untilMillis] (exclusive). */
    private fun movedToPots(rows: List<TxnRow>, reserved: Set<Long>, fromMillis: Long, untilMillis: Long?): Long =
        rows.filter { isPotTransfer(it, reserved) && it.txn.timestamp >= fromMillis && (untilMillis == null || it.txn.timestamp < untilMillis) }
            .sumOf { it.txn.amountPaise }

    /**
     * @param rows transactions covering at least the previous and the given month (so last month's salary is seen).
     */
    fun monthPlan(
        month: YearMonth,
        today: LocalDate,
        rows: List<TxnRow>,
        categories: List<Category>,
        pots: List<Pot>,
        reservedAccountIds: Set<Long>,
        billsPaise: Long = 0,
    ): MonthPlan {
        val income = rows.filter { confirmed(it) && it.txn.kind == TxnKind.INCOME && incomeMonth(it) == month }
        val salary = salaryRows(rows, month)
        val nextSalaryAt = salaryRows(rows, month.plusMonths(1)).minOfOrNull { it.txn.timestamp }
        val salaryAt = salary.minOfOrNull { it.txn.timestamp }
        val moved = if (salaryAt != null) movedToPots(rows, reservedAccountIds, salaryAt, nextSalaryAt)
        else movedToPots(rows, reservedAccountIds, Dates.startOfDay(month.atDay(1)), Dates.startOfDay(month.plusMonths(1).atDay(1)))

        val inMonth = rows.filter { YearMonth.from(Dates.localDate(it.txn.timestamp)) == month }
        val spending = inMonth.filter { Summaries.spendDelta(it) != 0L }
        val (potFunded, budgeted) = spending.partition { isPotFunded(it, reservedAccountIds) }
        val spentByCategory = budgeted.groupBy { it.txn.categoryId }.mapValues { (_, l) -> l.sumOf(Summaries::spendDelta) }

        val isCurrent = YearMonth.from(today) == month
        val budgets = categories
            .filter { it.type == CategoryType.EXPENSE && !it.excludedFromSpend }
            .filter { (!it.archived && it.monthlyLimitPaise != null) || (spentByCategory[it.id] ?: 0) > 0 }
            .map { c ->
                val spent = spentByCategory[c.id] ?: 0L
                val limit = c.monthlyLimitPaise
                val over = if (isCurrent && limit != null && today.dayOfMonth >= PACE_FROM_DAY) {
                    val projected = spent * month.lengthOfMonth() / today.dayOfMonth
                    (projected - limit).takeIf { it > 0 && spent <= limit }
                } else null
                CategoryBudget(c, spent, over)
            }
            .sortedWith(
                compareByDescending<CategoryBudget> { it.limitPaise != null }
                    .thenByDescending { it.fraction }
                    .thenByDescending { it.spentPaise },
            )
        val limitedIds = budgets.filter { it.limitPaise != null }.map { it.category.id }.toSet()
        val spent = budgeted.sumOf(Summaries::spendDelta)

        return MonthPlan(
            month = month,
            today = today,
            incomePaise = income.sumOf { it.txn.amountPaise },
            salaryPaise = salary.sumOf { it.txn.amountPaise },
            salaryDate = salaryAt?.let(Dates::localDate),
            potsPlannedPaise = pots.filter { !it.archived }.sumOf { it.monthlyPaise },
            potsMovedPaise = moved,
            billsPaise = billsPaise,
            spentPaise = spent,
            potFundedPaise = potFunded.sumOf(Summaries::spendDelta),
            noLimitSpentPaise = spent - spentByCategory.filterKeys { it in limitedIds }.values.sum(),
            categories = budgets,
        )
    }

    /**
     * @param plan the current month's plan (gives pots planned/moved and the salary date).
     * @param rows same rows the plan was built from (must include this month and any early next-month salary).
     */
    fun safeToSpend(
        plan: MonthPlan,
        rows: List<TxnRow>,
        accounts: List<AccountWithBalance>,
        reservedAccountIds: Set<Long>,
        billsDuePaise: Long = 0,
    ): SafeToSpend {
        val live = accounts.filter { !it.account.archived && !it.account.isReserved && it.account.id !in reservedAccountIds }
        val spendable = live.filter { !it.account.type.isCredit }
        val credit = live.filter { it.account.type.isCredit }
        val missing = live.filter { !it.account.openingBalanceSet }.map { it.account.name }

        val nextSalary = salaryRows(rows, plan.month.plusMonths(1))
        val nextAt = nextSalary.minOfOrNull { it.txn.timestamp }
        val held = if (nextAt == null) 0L
        else (nextSalary.sumOf { it.txn.amountPaise } - movedToPots(rows, reservedAccountIds, nextAt, null)).coerceAtLeast(0)
        // Only known once this month's salary is recorded; before that we can't tell what's still to move.
        val pending = if (plan.salaryDate == null) 0L else (plan.potsPlannedPaise - plan.potsMovedPaise).coerceAtLeast(0)

        return SafeToSpend(
            spendablePaise = spendable.sumOf { it.balancePaise },
            creditOwedPaise = credit.sumOf { (-it.balancePaise).coerceAtLeast(0) },
            nextMonthHeldPaise = held,
            potTransferPendingPaise = pending,
            billsDuePaise = billsDuePaise,
            missingBalances = missing,
            daysLeft = plan.daysLeft.coerceAtLeast(1),
        )
    }

    /** Average monthly spend per category over the given past months — used to suggest limits. */
    fun averageByCategory(rows: List<TxnRow>, months: Int, reservedAccountIds: Set<Long>): Map<Long, Long> =
        rows.filter { Summaries.spendDelta(it) != 0L && !isPotFunded(it, reservedAccountIds) && it.txn.categoryId != null }
            .groupBy { it.txn.categoryId!! }
            .mapValues { (_, l) -> (l.sumOf(Summaries::spendDelta) / months.coerceAtLeast(1)).coerceAtLeast(0) }
}
