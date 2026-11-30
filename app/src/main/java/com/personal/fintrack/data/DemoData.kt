package com.personal.fintrack.data

import com.personal.fintrack.data.model.Account
import com.personal.fintrack.data.model.Category
import com.personal.fintrack.data.model.PayApp
import com.personal.fintrack.data.model.PotCadence
import com.personal.fintrack.data.model.Txn
import com.personal.fintrack.data.model.TxnKind
import com.personal.fintrack.data.model.TxnSource
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.random.Random

/**
 * Realistic sample data mirroring the user's real money flow (PLAN.md §2):
 * HDFC salary account for everyday spending, SBI holding only insurance pots,
 * a Pixel Play card used via PayZapp, slice savings/credit, a split movie bill.
 * Every transaction is tagged [TxnSource.DEMO] so it can be removed.
 */
object DemoData {
    /** A transaction plus the split shares / pot allocations / pot / person it refers to by name. */
    data class Entry(
        val txn: Txn,
        val shares: List<Pair<String, Long>> = emptyList(),
        val allocations: List<Pair<String, Long>> = emptyList(),
        val potName: String? = null,
        val personName: String? = null,
    )

    data class DemoPot(
        val name: String, val icon: String, val color: Long, val cadence: PotCadence,
        val monthlyPaise: Long, val targetPaise: Long?, val dueDay: Int?, val dueInMonths: Long?, val openingPaise: Long,
    )

    /** Opening balances applied to accounts the user hasn't set yet (paise; credit accounts negative = owed). */
    val openingBalances = mapOf(
        "SBI" to 9_000_00L,
        "HDFC Bank" to 40_000_00L,
        "slice Savings" to 6_000_00L,
        "HDFC Pixel Play" to 0L,
        "slice Credit" to 0L,
        "Cash" to 1_500_00L,
    )

    val pots = listOf(
        DemoPot("Term insurance", "🛡️", 0xFF60A5FA, PotCadence.MONTHLY, 2_000_00, null, 15, null, 2_000_00),
        DemoPot("Health insurance", "🏥", 0xFF4ADE80, PotCadence.YEARLY, 2_000_00, 20_000_00, null, 4, 6_000_00),
        DemoPot("Cover policy", "☂️", 0xFFFBBF24, PotCadence.YEARLY, 1_000_00, 10_000_00, null, 7, 1_000_00),
    )

    val people = listOf("Rahul", "Priya", "Arjun", "Sneha")

    private data class Merchant(
        val name: String, val category: String, val min: Int, val max: Int,
        val perMonth: Int, val account: String, val app: PayApp,
    )

    private val merchants = listOf(
        Merchant("Swiggy", "Food & Dining", 180, 650, 7, "HDFC Bank", PayApp.GPAY),
        Merchant("Zomato", "Food & Dining", 200, 700, 4, "HDFC Bank", PayApp.GPAY),
        Merchant("Chai Point", "Food & Dining", 20, 90, 10, "HDFC Bank", PayApp.BHIM),
        Merchant("Blinkit", "Groceries", 150, 900, 5, "slice Savings", PayApp.SLICE),
        Merchant("Reliance Fresh", "Groceries", 300, 1800, 2, "HDFC Bank", PayApp.BHIM),
        Merchant("Uber", "Travel", 120, 480, 6, "HDFC Bank", PayApp.GPAY),
        Merchant("Namma Metro", "Travel", 30, 60, 8, "HDFC Bank", PayApp.BHIM),
        Merchant("Indian Oil", "Fuel", 500, 1500, 2, "HDFC Pixel Play", PayApp.PAYZAPP),
        Merchant("BESCOM", "Bills & Utilities", 900, 1600, 1, "HDFC Bank", PayApp.GPAY),
        Merchant("Airtel", "Recharge & Subscriptions", 299, 299, 1, "HDFC Bank", PayApp.GPAY),
        Merchant("Netflix", "Recharge & Subscriptions", 199, 199, 1, "HDFC Pixel Play", PayApp.PAYZAPP),
        Merchant("Amazon", "Shopping", 400, 3500, 2, "HDFC Pixel Play", PayApp.PAYZAPP),
        Merchant("Myntra", "Shopping", 700, 2500, 1, "slice Credit", PayApp.SLICE),
        Merchant("Apollo Pharmacy", "Health", 120, 800, 1, "HDFC Bank", PayApp.GPAY),
        Merchant("Local Kirana", "Groceries", 50, 400, 4, "Cash", PayApp.NONE),
    )

    fun generate(accounts: List<Account>, categories: List<Category>, months: Int = 3, today: LocalDate = LocalDate.now()): List<Entry> {
        val rnd = Random(42)
        val acc = accounts.associateBy { it.name }
        val cat = categories.associateBy { it.name }
        val zone = ZoneId.systemDefault()
        val out = mutableListOf<Entry>()

        fun ts(date: LocalDate): Long =
            date.atTime(LocalTime.of(rnd.nextInt(8, 22), rnd.nextInt(0, 60))).atZone(zone).toInstant().toEpochMilli()

        fun add(
            paise: Long, kind: TxnKind, account: String, date: LocalDate,
            payee: String? = null, category: String? = null, app: PayApp = PayApp.NONE, to: String? = null,
            shares: List<Pair<String, Long>> = emptyList(), allocations: List<Pair<String, Long>> = emptyList(),
            pot: String? = null, person: String? = null,
        ): Long {
            val a = acc[account] ?: return 0
            if (date.isAfter(today)) return 0
            out += Entry(
                Txn(
                    amountPaise = paise,
                    kind = kind,
                    accountId = a.id,
                    counterAccountId = to?.let { acc[it]?.id },
                    categoryId = category?.let { cat[it]?.id },
                    timestamp = ts(date),
                    payeeName = payee,
                    payeeVpa = if (app != PayApp.NONE && payee != null) "${payee.lowercase().replace(" ", "")}@upi" else null,
                    upiRef = if (app != PayApp.NONE) (100000000000L + rnd.nextLong(899999999999L)).toString() else null,
                    payApp = app,
                    source = TxnSource.DEMO,
                ),
                shares, allocations, pot, person,
            )
            return paise
        }

        var cardSpendLastMonth = 0L
        for (m in months - 1 downTo 0) {
            val monthStart = today.withDayOfMonth(1).minusMonths(m.toLong())
            val days = monthStart.lengthOfMonth()
            fun day(d: Int): LocalDate = monthStart.withDayOfMonth(d.coerceIn(1, days))

            add(85_000_00, TxnKind.INCOME, "HDFC Bank", day(1), "Employer Pvt Ltd", "Salary")
            // Salary day: set money aside for insurance in SBI, split across pots.
            add(
                5_000_00, TxnKind.TRANSFER, "HDFC Bank", day(2), "Insurance pots", to = "SBI",
                allocations = listOf("Term insurance" to 2_000_00L, "Health insurance" to 2_000_00L, "Cover policy" to 1_000_00L),
            )
            add(2_000_00, TxnKind.SPEND, "SBI", day(15), "HDFC Life", "Insurance", PayApp.NONE, pot = "Term insurance")
            add(18_000_00, TxnKind.SPEND, "HDFC Bank", day(3), "Landlord", "Rent", PayApp.GPAY)
            add(5_000_00, TxnKind.SPEND, "HDFC Bank", day(5), "Groww SIP", "Investments", PayApp.GPAY)
            add(3_000_00, TxnKind.TRANSFER, "HDFC Bank", day(rnd.nextInt(8, 14)), "ATM withdrawal", to = "Cash")
            if (cardSpendLastMonth > 0) {
                add(cardSpendLastMonth, TxnKind.TRANSFER, "HDFC Bank", day(20), "Pixel Play bill", to = "HDFC Pixel Play")
            }

            var cardSpend = 0L
            for (merchant in merchants) {
                repeat(merchant.perMonth) {
                    val rupees = if (merchant.min == merchant.max) merchant.min else rnd.nextInt(merchant.min, merchant.max + 1)
                    val spent = add(rupees * 100L, TxnKind.SPEND, merchant.account, day(rnd.nextInt(1, days + 1)),
                        merchant.name, merchant.category, merchant.app)
                    if (merchant.account == "HDFC Pixel Play") cardSpend += spent
                }
            }
            add(rnd.nextLong(15, 120) * 100, TxnKind.INCOME, "HDFC Pixel Play", day(22), "Cashback", "Cashback & Rewards")
            cardSpendLastMonth = cardSpend

            if (m == 1) {
                cardSpendLastMonth -= add(649_00, TxnKind.REFUND, "HDFC Pixel Play", day(18), "Amazon", "Shopping", PayApp.PAYZAPP)
            }
            if (m == 0) {
                // Movie for 5, split on Google Pay: your share ₹300, two friends have paid back.
                val movieDay = day(minOf(today.dayOfMonth, 6))
                add(
                    1_500_00, TxnKind.SPEND, "HDFC Bank", movieDay, "PVR Cinemas", "Entertainment", PayApp.GPAY,
                    shares = people.map { it to 300_00L },
                )
                add(300_00, TxnKind.REPAYMENT_RECEIVED, "HDFC Bank", movieDay, "Rahul", app = PayApp.GPAY, person = "Rahul")
                add(300_00, TxnKind.REPAYMENT_RECEIVED, "HDFC Bank", movieDay, "Priya", app = PayApp.GPAY, person = "Priya")
            }
        }
        return out
    }
}
