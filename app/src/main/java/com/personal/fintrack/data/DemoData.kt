package com.personal.fintrack.data

import com.personal.fintrack.data.model.Account
import com.personal.fintrack.data.model.AccountType
import com.personal.fintrack.data.model.Category
import com.personal.fintrack.data.model.PayApp
import com.personal.fintrack.data.model.Txn
import com.personal.fintrack.data.model.TxnKind
import com.personal.fintrack.data.model.TxnSource
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.random.Random

/** Realistic sample data for previewing the app. Every row is tagged [TxnSource.DEMO] so it can be removed. */
object DemoData {
    private data class Merchant(
        val name: String,
        val category: String,
        val min: Int,
        val max: Int,
        val perMonth: Int,
        val account: String,
        val app: PayApp,
    )

    private val merchants = listOf(
        Merchant("Swiggy", "Food & Dining", 180, 650, 7, "HDFC Bank", PayApp.GPAY),
        Merchant("Zomato", "Food & Dining", 200, 700, 4, "SBI", PayApp.GPAY),
        Merchant("Chai Point", "Food & Dining", 20, 90, 10, "HDFC Bank", PayApp.BHIM),
        Merchant("Blinkit", "Groceries", 150, 900, 5, "slice Savings", PayApp.SLICE),
        Merchant("Reliance Fresh", "Groceries", 300, 1800, 2, "SBI", PayApp.BHIM),
        Merchant("Uber", "Travel", 120, 480, 6, "HDFC Bank", PayApp.GPAY),
        Merchant("Namma Metro", "Travel", 30, 60, 8, "SBI", PayApp.BHIM),
        Merchant("Indian Oil", "Fuel", 500, 1500, 2, "HDFC Pixel Play", PayApp.PAYZAPP),
        Merchant("BESCOM", "Bills & Utilities", 900, 1600, 1, "SBI", PayApp.GPAY),
        Merchant("Airtel", "Recharge & Subscriptions", 299, 299, 1, "HDFC Bank", PayApp.GPAY),
        Merchant("Netflix", "Recharge & Subscriptions", 199, 199, 1, "HDFC Pixel Play", PayApp.PAYZAPP),
        Merchant("Amazon", "Shopping", 400, 3500, 2, "HDFC Pixel Play", PayApp.PAYZAPP),
        Merchant("Myntra", "Shopping", 700, 2500, 1, "slice Credit", PayApp.SLICE),
        Merchant("PVR Cinemas", "Entertainment", 300, 900, 1, "slice Credit", PayApp.SLICE),
        Merchant("Apollo Pharmacy", "Health", 120, 800, 1, "SBI", PayApp.GPAY),
        Merchant("Rahul", "Paid to People", 200, 1500, 1, "SBI", PayApp.GPAY),
        Merchant("Local Kirana", "Groceries", 50, 400, 4, "Cash", PayApp.NONE),
    )

    fun generate(accounts: List<Account>, categories: List<Category>, months: Int = 3): List<Txn> {
        val rnd = Random(42)
        val acc = accounts.associateBy { it.name }
        val cat = categories.associateBy { it.name }
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now()
        val out = mutableListOf<Txn>()

        fun ts(date: LocalDate, hourFrom: Int = 8, hourTo: Int = 22): Long =
            date.atTime(LocalTime.of(rnd.nextInt(hourFrom, hourTo), rnd.nextInt(0, 60)))
                .atZone(zone).toInstant().toEpochMilli()

        fun add(
            amountRupees: Int, kind: TxnKind, account: String, date: LocalDate,
            payee: String? = null, category: String? = null, app: PayApp = PayApp.NONE, to: String? = null,
        ) {
            val a = acc[account] ?: return
            if (date.isAfter(today)) return
            out += Txn(
                amountPaise = amountRupees * 100L,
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
            )
        }

        for (m in months - 1 downTo 0) {
            val monthStart = today.withDayOfMonth(1).minusMonths(m.toLong())
            val days = monthStart.lengthOfMonth()
            fun day(d: Int): LocalDate = monthStart.withDayOfMonth(d.coerceIn(1, days))

            add(85000, TxnKind.INCOME, "HDFC Bank", day(1), "Employer Pvt Ltd", "Salary")
            add(18000, TxnKind.SPEND, "SBI", day(3), "Landlord", "Rent", PayApp.GPAY)
            add(25000, TxnKind.TRANSFER, "HDFC Bank", day(2), "Own transfer", to = "SBI")
            add(5000, TxnKind.SPEND, "SBI", day(5), "Groww SIP", "Investments", PayApp.GPAY)
            add(3000, TxnKind.TRANSFER, "SBI", day(rnd.nextInt(8, 14)), "ATM withdrawal", to = "Cash")
            add(rnd.nextInt(4000, 9000), TxnKind.TRANSFER, "HDFC Bank", day(20), "Pixel Play bill", to = "HDFC Pixel Play")

            for (merchant in merchants) {
                repeat(merchant.perMonth) {
                    val amount = if (merchant.min == merchant.max) merchant.min else rnd.nextInt(merchant.min, merchant.max + 1)
                    val account = if (acc[merchant.account]?.type == AccountType.CASH) "Cash" else merchant.account
                    add(amount, TxnKind.SPEND, account, day(rnd.nextInt(1, days + 1)), merchant.name, merchant.category, merchant.app)
                }
            }
            add(rnd.nextInt(15, 120), TxnKind.INCOME, "HDFC Pixel Play", day(22), "Cashback", "Cashback & Rewards")
            if (m == 1) add(649, TxnKind.REFUND, "HDFC Pixel Play", day(18), "Amazon", "Shopping", PayApp.PAYZAPP)
        }
        return out
    }
}
