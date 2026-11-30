package com.personal.fintrack.data.model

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
 *  - SPEND, LENT           → money leaves [Txn.accountId]
 *  - INCOME, REFUND, BORROWED → money enters [Txn.accountId]
 *  - TRANSFER              → leaves [Txn.accountId], enters [Txn.counterAccountId]
 *    (covers own-account transfers, ATM withdrawals to Cash, credit-card bill payments)
 */
enum class TxnKind(val label: String) {
    SPEND("Spend"),
    INCOME("Income"),
    TRANSFER("Transfer"),
    REFUND("Refund"),
    LENT("Lent"),
    BORROWED("Borrowed");

    val isInflow: Boolean get() = this == INCOME || this == REFUND || this == BORROWED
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
)

/** Every captured message, kept verbatim so it can be re-parsed later (Phase 2). */
@Serializable
@Entity(tableName = "raw_messages", indices = [Index("receivedAt"), Index("transactionId")])
data class RawMessage(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val source: TxnSource,
    val sender: String,
    val body: String,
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
)
