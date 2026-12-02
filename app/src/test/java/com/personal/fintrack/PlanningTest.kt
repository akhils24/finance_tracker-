package com.personal.fintrack

import com.personal.fintrack.data.model.Account
import com.personal.fintrack.data.model.AccountType
import com.personal.fintrack.data.model.AccountWithBalance
import com.personal.fintrack.data.model.Category
import com.personal.fintrack.data.model.CategoryType
import com.personal.fintrack.data.model.Pot
import com.personal.fintrack.data.model.PotCadence
import com.personal.fintrack.data.model.Txn
import com.personal.fintrack.data.model.TxnKind
import com.personal.fintrack.data.model.TxnRow
import com.personal.fintrack.domain.Planning
import com.personal.fintrack.util.Dates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class PlanningTest {
    private val hdfc = Account(id = 1, name = "HDFC", type = AccountType.BANK, openingBalanceSet = true)
    private val cash = Account(id = 2, name = "Cash", type = AccountType.CASH, openingBalanceSet = true)
    private val sbi = Account(id = 3, name = "SBI", type = AccountType.BANK, openingBalanceSet = true, isReserved = true)
    private val pixel = Account(id = 4, name = "Pixel Play", type = AccountType.CREDIT_CARD, openingBalanceSet = true)
    private val reserved = setOf(sbi.id)

    private val food = Category(id = 10, name = "Food", icon = "🍔", color = 0, monthlyLimitPaise = 6_000_00)
    private val shopping = Category(id = 11, name = "Shopping", icon = "🛍️", color = 0)
    private val insurance = Category(id = 12, name = "Insurance", icon = "🛡️", color = 0, monthlyLimitPaise = null)
    private val salaryCat = Category(id = 20, name = "Salary", icon = "💰", color = 0, type = CategoryType.INCOME)
    private val categories = listOf(food, shopping, insurance, salaryCat)

    private val pots = listOf(
        Pot(id = 1, accountId = sbi.id, name = "Term", icon = "", color = 0, cadence = PotCadence.MONTHLY, monthlyPaise = 2_000_00, dueDay = 15),
        Pot(id = 2, accountId = sbi.id, name = "Health", icon = "", color = 0, cadence = PotCadence.YEARLY, monthlyPaise = 2_000_00),
        Pot(id = 3, accountId = sbi.id, name = "Cover", icon = "", color = 0, cadence = PotCadence.YEARLY, monthlyPaise = 1_000_00),
    )
    private val jan = YearMonth.of(2027, 1)

    private fun at(date: LocalDate, hour: Int = 10) = Dates.startOfDay(date) + hour * 3_600_000L

    private fun row(
        rupees: Long, kind: TxnKind, date: LocalDate, account: Account = hdfc, category: Category? = null,
        to: Account? = null, potId: Long? = null, incomeMonth: Int? = null, hour: Int = 10,
    ) = TxnRow(
        txn = Txn(
            amountPaise = rupees * 100, kind = kind, accountId = account.id, counterAccountId = to?.id,
            categoryId = category?.id, timestamp = at(date, hour), potId = potId, incomeMonth = incomeMonth,
        ),
        accountName = account.name, accountType = account.type, counterAccountName = to?.name,
        categoryName = category?.name, categoryIcon = category?.icon, categoryColor = 0, categoryExcluded = false,
    )

    private fun salary(date: LocalDate, rupees: Long = 1_00_000, hour: Int = 9) =
        row(rupees, TxnKind.INCOME, date, category = salaryCat, hour = hour)

    private fun balances(hdfcRupees: Long, cashRupees: Long = 1_000, pixelRupees: Long = -4_000, cashSet: Boolean = true) = listOf(
        AccountWithBalance(hdfc, hdfcRupees * 100),
        AccountWithBalance(cash.copy(openingBalanceSet = cashSet), cashRupees * 100),
        AccountWithBalance(sbi, 20_000_00),
        AccountWithBalance(pixel, pixelRupees * 100),
    )

    @Test fun `salary in the last 5 days counts for next month`() {
        assertEquals(jan, Planning.autoIncomeMonth(LocalDate.of(2026, 12, 27), salary = true))
        assertEquals(jan, Planning.autoIncomeMonth(LocalDate.of(2026, 12, 31), salary = true))
        assertEquals(YearMonth.of(2026, 12), Planning.autoIncomeMonth(LocalDate.of(2026, 12, 26), salary = true))
        assertEquals(YearMonth.of(2026, 12), Planning.autoIncomeMonth(LocalDate.of(2026, 12, 30), salary = false))
        // February: last 5 days are 24–28.
        assertEquals(YearMonth.of(2027, 3), Planning.autoIncomeMonth(LocalDate.of(2027, 2, 24), salary = true))
        // A late salary on the 1st counts for that month.
        assertEquals(jan, Planning.autoIncomeMonth(LocalDate.of(2027, 1, 1), salary = true))
    }

    @Test fun `user's choice of month wins`() {
        val r = row(500, TxnKind.INCOME, LocalDate.of(2026, 12, 30), category = salaryCat, incomeMonth = 202612)
        assertEquals(YearMonth.of(2026, 12), Planning.incomeMonth(r))
    }

    private val janRows = listOf(
        salary(LocalDate.of(2026, 12, 31)),
        row(5_000, TxnKind.TRANSFER, LocalDate.of(2026, 12, 31), to = sbi, hour = 12),
        row(3_000, TxnKind.SPEND, LocalDate.of(2027, 1, 5), category = food),
        row(2_000, TxnKind.SPEND, LocalDate.of(2027, 1, 6), category = shopping),
        row(2_000, TxnKind.SPEND, LocalDate.of(2027, 1, 8), account = sbi, category = insurance, potId = 1),
        row(800, TxnKind.SPEND, LocalDate.of(2026, 12, 20), category = food), // last month
    )

    @Test fun `month plan uses last month's salary and leaves pot payments out of limits`() {
        val p = Planning.monthPlan(jan, LocalDate.of(2027, 1, 10), janRows, categories, pots, reserved)
        assertEquals(1_00_000_00, p.incomePaise)
        assertEquals(LocalDate.of(2026, 12, 31), p.salaryDate)
        assertEquals(5_000_00, p.potsPlannedPaise)
        assertEquals(5_000_00, p.potsMovedPaise)
        assertEquals(95_000_00, p.availablePaise)
        assertEquals(6_000_00, p.limitsTotalPaise)
        assertEquals(89_000_00, p.unplannedPaise)
        assertEquals(5_000_00, p.spentPaise) // food + shopping; the SBI premium is pot money
        assertEquals(2_000_00, p.potFundedPaise)
        assertEquals(2_000_00, p.noLimitSpentPaise) // shopping has no limit
        assertEquals(1_000_00L, p.leftPaise)
        assertEquals(22, p.daysLeft)
        val foodBudget = p.categories.first { it.category.id == food.id }
        assertEquals(3_000_00, foodBudget.spentPaise)
        // 3,000 in 10 days → ~9,300 by month end → 3,300 over.
        assertEquals(3_300_00L, foodBudget.projectedOverPaise)
        assertEquals(food.id, p.categories.first().category.id) // limited categories first
    }

    @Test fun `safe to spend excludes pot accounts and subtracts card dues`() {
        val p = Planning.monthPlan(jan, LocalDate.of(2027, 1, 10), janRows, categories, pots, reserved)
        val s = Planning.safeToSpend(p, janRows, balances(50_000), reserved)
        assertTrue(s.ready)
        assertEquals(51_000_00, s.spendablePaise) // HDFC + cash; SBI's 20,000 is never counted
        assertEquals(4_000_00, s.creditOwedPaise)
        assertEquals(0L, s.potTransferPendingPaise)
        assertEquals(47_000_00, s.totalPaise)
        assertEquals(47_000_00L / 22, s.perDayPaise)
    }

    @Test fun `pot transfer not yet made is held back`() {
        val rows = janRows.filter { it.txn.kind != TxnKind.TRANSFER }
        val p = Planning.monthPlan(jan, LocalDate.of(2027, 1, 2), rows, categories, pots, reserved)
        val s = Planning.safeToSpend(p, rows, balances(55_000), reserved)
        assertEquals(5_000_00, s.potTransferPendingPaise)
        assertEquals(47_000_00, s.totalPaise)
    }

    @Test fun `next month's salary arriving early is not this month's money`() {
        val rows = janRows + listOf(
            salary(LocalDate.of(2027, 1, 29)),
            row(3_000, TxnKind.TRANSFER, LocalDate.of(2027, 1, 29), to = sbi, hour = 12),
        )
        val p = Planning.monthPlan(jan, LocalDate.of(2027, 1, 30), rows, categories, pots, reserved)
        assertEquals(1_00_000_00, p.incomePaise) // February's salary doesn't count for January
        assertEquals(5_000_00, p.potsMovedPaise) // the 29 Jan transfer belongs to February
        val s = Planning.safeToSpend(p, rows, balances(1_47_000), reserved)
        assertEquals(97_000_00, s.nextMonthHeldPaise)
        assertEquals(1_48_000_00 - 4_000_00 - 97_000_00, s.totalPaise)
        assertEquals(2, s.daysLeft)
    }

    @Test fun `no number until every spendable balance is set`() {
        val p = Planning.monthPlan(jan, LocalDate.of(2027, 1, 10), janRows, categories, pots, reserved)
        val s = Planning.safeToSpend(p, janRows, balances(50_000, cashSet = false), reserved)
        assertFalse(s.ready)
        assertEquals(listOf("Cash"), s.missingBalances)
    }

    @Test fun `no limits means nothing left to show`() {
        val p = Planning.monthPlan(jan, LocalDate.of(2027, 1, 10), janRows, categories.map { it.copy(monthlyLimitPaise = null) }, pots, reserved)
        assertFalse(p.hasLimits)
        assertNull(p.leftPaise)
        assertEquals(5_000_00, p.noLimitSpentPaise)
    }

    @Test fun `limit suggestions average the past months without pot payments`() {
        val avg = Planning.averageByCategory(janRows, 3, reserved)
        assertEquals((3_000_00L + 800_00) / 3, avg[food.id])
        assertNull(avg[insurance.id])
    }
}
