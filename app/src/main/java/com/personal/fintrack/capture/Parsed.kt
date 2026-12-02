package com.personal.fintrack.capture

import com.personal.fintrack.data.model.PayApp
import com.personal.fintrack.data.model.TxnSource
import java.time.LocalDate
import java.time.LocalDateTime

/** Where a captured message came from. */
enum class Channel(val source: TxnSource) {
    SMS(TxnSource.SMS),
    NOTIFICATION(TxnSource.NOTIFICATION),
    EMAIL(TxnSource.EMAIL_PREVIEW),
}

/**
 * One captured message, before parsing.
 * @param sender SMS sender ID (e.g. "AD-HDFCBK-T") or the app package for notifications.
 * @param title notification title (Gmail: the email's sender name; Google Pay: "X paid you ₹100").
 */
data class RawInput(
    val channel: Channel,
    val sender: String,
    val title: String?,
    val body: String,
    val receivedAt: Long,
)

enum class Direction { DEBIT, CREDIT }

enum class Instrument { BANK_ACCOUNT, CREDIT_CARD, UNKNOWN }

data class ParsedTxn(
    val amountPaise: Long,
    val direction: Direction,
    val instrument: Instrument,
    /** "HDFC", "SBI", "slice" — matched against Account.institution. */
    val institution: String?,
    val last4: String?,
    /** Payee for debits, payer for credits (person or merchant). */
    val counterparty: String?,
    val vpa: String?,
    val upiRef: String?,
    /** Exact date-time if the message states it (card SMS do). */
    val occurredAt: LocalDateTime? = null,
    /** Date stated in the message, if any. */
    val date: LocalDate? = null,
    val balancePaise: Long? = null,
    val app: PayApp? = null,
    val parserId: String,
    /** True when a bank-specific pattern matched exactly; generic guesses are false and go to review. */
    val confident: Boolean,
)

sealed interface ParseResult {
    data class Parsed(val txn: ParsedTxn) : ParseResult

    /** A financial message that is deliberately not a transaction (OTP, failed payment, reminder…). */
    data class Ignored(val reason: String) : ParseResult

    /** Nothing to do with money. */
    data object Unrelated : ParseResult
}
