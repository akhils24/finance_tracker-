package com.personal.fintrack.data.model

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

/** All money is stored as integer paise (₹1 = 100) to avoid floating-point errors. */

enum class AccountType(val label: String) {
    BANK("Bank account"),
    CREDIT_CARD("Credit card"),
    CREDIT_LINE("Credit line"),
    WALLET("Wallet"),
    UPI_LITE("UPI Lite"),
    CASH("Cash");

    /** Credit accounts show "outstanding" (money owed) instead of a balance. */
    val isCredit: Boolean get() = this == CREDIT_CARD || this == CREDIT_LINE
}

/**
 * What a transaction means. Money direction is derived from this:
 *  - SPEND, LENT, REPAYMENT_MADE                  → money leaves [Txn.accountId]
 *  - INCOME, REFUND, BORROWED, REPAYMENT_RECEIVED → money enters [Txn.accountId]
 *  - TRANSFER → leaves [Txn.accountId], enters [Txn.counterAccountId]
 *    (covers own-account transfers, ATM withdrawals to Cash, credit-card bill payments)
 * LENT / BORROWED / REPAYMENT_* always have a [Txn.personId] and are neither income nor spending.
 */
enum class TxnKind(val label: String) {
    SPEND("Spend"),
    INCOME("Income"),
    TRANSFER("Transfer"),
    REFUND("Refund"),
    LENT("Lent"),
    BORROWED("Borrowed"),
    REPAYMENT_RECEIVED("Got paid back"),
    REPAYMENT_MADE("Paid back");

    val isInflow: Boolean get() = this == INCOME || this == REFUND || this == BORROWED || this == REPAYMENT_RECEIVED
    val needsPerson: Boolean get() = this == LENT || this == BORROWED || this == REPAYMENT_RECEIVED || this == REPAYMENT_MADE
}

enum class PotCadence(val label: String, val short: String) {
    MONTHLY("Due every month", "Monthly"),
    YEARLY("Due every year", "Yearly"),
    ONCE("Due once", "One time"),

    /** Save up to a target with no due date (e.g. emergency fund). */
    SAVE_UP("Save up to a target", "Save up"),
}

enum class TxnStatus { CONFIRMED, NEEDS_REVIEW }

enum class TxnSource { MANUAL, SMS, NOTIFICATION, EMAIL_PREVIEW, STATEMENT, QR, DEMO }

enum class CategoryType { EXPENSE, INCOME }

enum class PayApp(val label: String) {
    NONE("Direct / card / cash"),
    GPAY("Google Pay"),
    BHIM("BHIM"),
    PAYZAPP("PayZapp"),
    SLICE("slice"),
    PHONEPE("PhonePe"),
    PAYTM("Paytm"),
    UPI_UNKNOWN("UPI (app unknown)"),
    OTHER("Other app"),
}

enum class ParseStatus { PENDING, PARSED, IGNORED, FAILED }

@Serializable
@Entity(tableName = "accounts")
data class Account(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: AccountType,
    val institution: String? = null,
    val last4: String? = null,
    /** For credit accounts a negative opening balance means money already owed. */
    val openingBalancePaise: Long = 0,
    val creditLimitPaise: Long? = null,
    val statementDay: Int? = null,
    val dueDay: Int? = null,
    /** Filled from "Avl Bal" in bank SMS (Phase 2). */
    val lastKnownBalancePaise: Long? = null,
    val lastBalanceAt: Long? = null,
    val color: Long = 0xFF5EEAD4,
    val archived: Boolean = false,
    val sortOrder: Int = 0,
    /** False until the user enters an opening balance — the UI then shows "Set balance" instead of a guess. */
    @ColumnInfo(defaultValue = "0") val openingBalanceSet: Boolean = false,
    /** Pot account: all money here is reserved and is NEVER shown as available/spendable. */
    @ColumnInfo(defaultValue = "0") val isReserved: Boolean = false,
)

@Serializable
@Entity(tableName = "categories")
data class Category(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val icon: String,
    val color: Long,
    val type: CategoryType = CategoryType.EXPENSE,
    /** e.g. investments — still recorded, but not counted as spending. */
    val excludedFromSpend: Boolean = false,
    val archived: Boolean = false,
    val sortOrder: Int = 0,
    /** Monthly spending limit (expense categories). Null = no limit. The monthly limit is the sum of these. */
    val monthlyLimitPaise: Long? = null,
)

@Serializable
@Entity(
    tableName = "transactions",
    indices = [
        Index("timestamp"),
        Index("accountId"),
        Index("counterAccountId"),
        Index("categoryId"),
        Index("upiRef"),
        Index("personId"),
        Index("potId"),
    ],
)
data class Txn(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val amountPaise: Long,
    val kind: TxnKind,
    val accountId: Long,
    val counterAccountId: Long? = null,
    val categoryId: Long? = null,
    val timestamp: Long,
    val payeeName: String? = null,
    val payeeVpa: String? = null,
    val upiRef: String? = null,
    val payApp: PayApp = PayApp.NONE,
    /** Comma-separated, lower-case, without '#'. */
    val tags: String = "",
    val note: String? = null,
    val status: TxnStatus = TxnStatus.CONFIRMED,
    val verified: Boolean = false,
    val linkedTxnId: Long? = null,
    val source: TxnSource = TxnSource.MANUAL,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    /** The other person for LENT / BORROWED / REPAYMENT_* kinds. */
    val personId: Long? = null,
    /** For a spend from a pot account: the pot it was paid from. */
    val potId: Long? = null,
    /**
     * Set when an auto-captured message named an account we couldn't match for sure,
     * as "INSTITUTION|LAST4|BANK_ACCOUNT|CREDIT_CARD|UNKNOWN". Cleared once the user picks the account.
     */
    val accountHint: String? = null,
    /**
     * Income only: the month this income is for, as yyyymm (e.g. 202701). Null = automatic
     * (salary in the last days of a month counts for the next month — see domain/Planning.kt).
     */
    val incomeMonth: Int? = null,
)

@Serializable
@Entity(tableName = "people")
data class Person(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** Used in Phase 2 to match incoming Google Pay repayments. */
    val upiId: String? = null,
    val archived: Boolean = false,
)

/** Someone else's share of a split spend. Your share = total − sum of others' effective shares. */
@Serializable
@Entity(tableName = "split_shares", indices = [Index("txnId"), Index("personId")])
data class SplitShare(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val txnId: Long,
    val personId: Long,
    val amountPaise: Long,
    /** Part of this share you've given up on collecting; it becomes your spend. */
    val writtenOffPaise: Long = 0,
)

@Serializable
@Entity(tableName = "pots", indices = [Index("accountId")])
data class Pot(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val accountId: Long,
    val name: String,
    val icon: String,
    val color: Long,
    /** Category used for payments made from this pot (e.g. Insurance). */
    val categoryId: Long? = null,
    val cadence: PotCadence,
    /** How much is set aside every month. */
    val monthlyPaise: Long,
    /** Amount needed by the due date (yearly / one-time pots). For monthly pots it equals [monthlyPaise]. */
    val targetPaise: Long? = null,
    /** Monthly pots: day of month the payment is debited. */
    val dueDay: Int? = null,
    /** Yearly / one-time pots: due date as epoch day. Yearly dates roll forward automatically. */
    val dueEpochDay: Long? = null,
    /** Already saved when tracking started. */
    val openingPaise: Long = 0,
    val archived: Boolean = false,
    val sortOrder: Int = 0,
)

/** Money put into a pot, usually as part of a transfer into the pot account. */
@Serializable
@Entity(tableName = "pot_allocations", indices = [Index("potId"), Index("txnId")])
data class PotAllocation(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val potId: Long,
    val txnId: Long? = null,
    val amountPaise: Long,
    val timestamp: Long,
)

/** Every captured message, kept verbatim so it can be re-parsed later (Phase 2). */
@Serializable
@Entity(tableName = "raw_messages", indices = [Index("receivedAt"), Index("transactionId"), Index("fingerprint")])
data class RawMessage(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val source: TxnSource,
    val sender: String,
    val body: String,
    /** Notification title (Gmail: sender name; Google Pay: "X paid you ₹100"). */
    val title: String? = null,
    /** Hash of source+sender+title+body, used to skip the same message arriving twice. */
    @ColumnInfo(defaultValue = "") val fingerprint: String = "",
    val receivedAt: Long,
    val parseStatus: ParseStatus = ParseStatus.PENDING,
    val parserId: String? = null,
    val parserVersion: Int? = null,
    val transactionId: Long? = null,
)

/** Learned "payee → category" mapping. [pattern] is the lower-cased payee name or VPA. */
@Serializable
@Entity(tableName = "merchant_rules", indices = [Index(value = ["pattern"], unique = true)])
data class MerchantRule(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pattern: String,
    val categoryId: Long,
    val learned: Boolean = true,
    /** Payments to this payee from a pot account come from this pot (e.g. HDFC Life → Term insurance). */
    val potId: Long? = null,
)

// ---- Query result types ----

data class AccountWithBalance(
    @Embedded val account: Account,
    val balancePaise: Long,
)

data class TxnRow(
    @Embedded val txn: Txn,
    val accountName: String,
    val accountType: AccountType,
    val counterAccountName: String?,
    val categoryName: String?,
    val categoryIcon: String?,
    val categoryColor: Long?,
    val categoryExcluded: Boolean?,
    /** Sum of other people's (not written-off) shares if this spend was split. */
    val splitOthersPaise: Long = 0,
    val splitCount: Int = 0,
    val personName: String? = null,
    val potName: String? = null,
) {
    /** What this transaction cost *you*: the whole amount unless it was split. */
    val mySharePaise: Long get() = txn.amountPaise - splitOthersPaise
}

data class PersonWithBalance(
    @Embedded val person: Person,
    /** Positive: they owe you. Negative: you owe them. */
    val owesMePaise: Long,
)

data class PotWithBalance(
    @Embedded val pot: Pot,
    val balancePaise: Long,
    val accountName: String,
)
