package com.personal.fintrack

import com.personal.fintrack.data.Defaults
import com.personal.fintrack.data.DemoData
import com.personal.fintrack.data.model.Account
import com.personal.fintrack.data.model.AccountType
import com.personal.fintrack.data.model.AccountWithBalance
import com.personal.fintrack.data.model.PayApp
import com.personal.fintrack.data.model.Txn
import com.personal.fintrack.data.model.TxnKind
import com.personal.fintrack.data.model.TxnRow
import com.personal.fintrack.data.model.TxnSource
import com.personal.fintrack.data.model.TxnStatus
import com.personal.fintrack.domain.Summaries
import com.personal.fintrack.util.Money
import com.personal.fintrack.util.Period
import com.personal.fintrack.util.PeriodType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SummariesTest {
    private val sbi = Account(id = 1, name = "SBI", type = AccountType.BANK)
    private val card = Account(id = 2, name = "Pixel Play", type = AccountType.CREDIT_CARD)

    private fun row(
        rupees: Long, kind: TxnKind, account: Account = sbi, categoryId: Long? = 10,
        excluded: Boolean = false, status: TxnStatus = TxnStatus.CONFIRMED, app: PayApp = PayApp.GPAY,
    ) = TxnRow(
        txn = Txn(amountPaise = rupees * 100, kind = kind, accountId = account.id, categoryId = categoryId,
            timestamp = 0, payApp = app, status = status),
        accountName = account.name, accountType = account.type, counterAccountName = null,
        categoryName = "Food", categoryIcon = "🍔", categoryColor = 0xFF000000, categoryExcluded = excluded,
    )

    @Test fun `spends count, refunds reduce, transfers and income do not count`() {
        val rows = listOf(
            row(500, TxnKind.SPEND),
            row(200, TxnKind.REFUND),
            row(10_000, TxnKind.TRANSFER),
            row(50_000, TxnKind.INCOME, categoryId = 20),
        )
        val d = Summaries.build(Period.of(PeriodType.MONTH), rows, emptyList(), emptyList())
        assertEquals(300_00L, d.spentPaise)
        assertEquals(50_000_00L, d.incomePaise)
        assertEquals(49_700_00L, d.netPaise)
    }

    @Test fun `excluded categories and unconfirmed rows are not spending`() {
        val rows = listOf(
            row(5000, TxnKind.SPEND, excluded = true),
            row(100, TxnKind.SPEND, status = TxnStatus.NEEDS_REVIEW),
            row(40, TxnKind.SPEND),
        )
        assertEquals(40_00L, Summaries.build(Period.of(PeriodType.MONTH), rows, emptyList(), emptyList()).spentPaise)
    }

    @Test fun `breakdown by account and app`() {
        val rows = listOf(
            row(100, TxnKind.SPEND, sbi, app = PayApp.GPAY),
            row(250, TxnKind.SPEND, card, app = PayApp.PAYZAPP),
            row(50, TxnKind.SPEND, card, app = PayApp.PAYZAPP),
        )
        val accounts = listOf(AccountWithBalance(sbi, 0), AccountWithBalance(card, -300_00))
        val d = Summaries.build(Period.of(PeriodType.MONTH), rows, emptyList(), accounts)
        assertEquals(listOf(100_00L, 300_00L), d.byAccount.map { it.spentPaise })
        assertEquals(listOf(1, 2), d.byAccount.map { it.count })
        assertEquals("PAYZAPP", d.byApp.first().key)
        assertEquals(300_00L, d.byApp.first().amountPaise)
    }

    @Test fun `change vs previous period`() {
        val d = Summaries.build(
            Period.of(PeriodType.MONTH),
            listOf(row(150, TxnKind.SPEND)), listOf(row(100, TxnKind.SPEND)), emptyList(),
        )
        assertEquals(50, d.changePct)
        assertNull(Summaries.build(Period.of(PeriodType.MONTH), emptyList(), emptyList(), emptyList()).changePct)
    }

    @Test fun `month period and its previous month`() {
        val p = Period.of(PeriodType.MONTH, LocalDate.of(2026, 3, 15))
        assertEquals(LocalDate.of(2026, 3, 1), p.start)
        assertEquals(LocalDate.of(2026, 3, 31), p.endInclusive)
        val prev = p.previous()
        assertEquals(LocalDate.of(2026, 2, 1), prev.start)
        assertEquals(LocalDate.of(2026, 2, 28), prev.endInclusive)
        assertTrue(p.from < p.to)
    }

    @Test fun `week starts on Monday and custom range previous has same length`() {
        val w = Period.of(PeriodType.WEEK, LocalDate.of(2026, 11, 30)) // a Monday
        assertEquals(LocalDate.of(2026, 11, 30), w.start)
        assertEquals(LocalDate.of(2026, 12, 6), w.endInclusive)
        val c = Period.custom(LocalDate.of(2026, 11, 10), LocalDate.of(2026, 11, 19))
        assertEquals(LocalDate.of(2026, 10, 31), c.previous().start)
        assertEquals(LocalDate.of(2026, 11, 9), c.previous().endInclusive)
    }

    @Test fun `amount parsing`() {
        assertEquals(125_050L, Money.parse("1,250.5"))
        assertEquals(45_000L, Money.parse("450"))
        assertEquals(99L, Money.parse("0.99"))
        assertNull(Money.parse("0"))
        assertNull(Money.parse("-5"))
        assertNull(Money.parse("1.234"))
        assertNull(Money.parse("abc"))
        assertEquals("1250.5", Money.toInput(125_050))
        assertEquals("450", Money.toInput(45_000))
    }

    @Test fun `demo data is tagged and references real accounts`() {
        val accounts = Defaults.accounts().mapIndexed { i, a -> a.copy(id = i + 1L) }
        val categories = Defaults.categories().mapIndexed { i, c -> c.copy(id = i + 1L) }
        val txns = DemoData.generate(accounts, categories)
        assertTrue(txns.size > 100)
        assertTrue(txns.all { it.source == TxnSource.DEMO })
        val ids = accounts.map { it.id }.toSet()
        assertTrue(txns.all { it.accountId in ids && (it.counterAccountId == null || it.counterAccountId in ids) })
        assertTrue(txns.filter { it.kind == TxnKind.TRANSFER }.all { it.counterAccountId != null })
        assertTrue(txns.all { it.timestamp <= System.currentTimeMillis() + 86_400_000 })
    }
}
