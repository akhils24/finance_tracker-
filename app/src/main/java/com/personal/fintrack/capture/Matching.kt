package com.personal.fintrack.capture

import com.personal.fintrack.data.model.Account
import com.personal.fintrack.data.model.Person
import com.personal.fintrack.data.model.TxnKind
import com.personal.fintrack.data.model.TxnSource
import kotlin.math.abs

/** Which account a parsed message belongs to. */
data class Resolution(
    val accountId: Long?,
    /** False → the transaction goes to review and the user confirms the account once. */
    val certain: Boolean,
    /** Last 4 digits to store on the account after this message (auto-learning). */
    val learnLast4: String? = null,
    val hint: AccountHint? = null,
)

data class AccountHint(val institution: String?, val last4: String?, val instrument: Instrument) {
    fun encode(): String = "${institution.orEmpty()}|${last4.orEmpty()}|${instrument.name}"

    fun label(): String = buildString {
        append(institution ?: "Unknown bank")
        append(if (instrument == Instrument.CREDIT_CARD) " card" else " account")
        last4?.let { append(" ••$it") }
    }

    companion object {
        fun decode(s: String?): AccountHint? {
            val parts = s?.split("|") ?: return null
            if (parts.size != 3) return null
            return AccountHint(
                parts[0].ifEmpty { null }, parts[1].ifEmpty { null },
                runCatching { Instrument.valueOf(parts[2]) }.getOrDefault(Instrument.UNKNOWN),
            )
        }
    }
}

/** A stored transaction considered as a possible duplicate of a new message. */
data class Candidate(
    val id: Long,
    val amountPaise: Long,
    val kind: TxnKind,
    val accountId: Long,
    val accountCertain: Boolean,
    val timestamp: Long,
    val upiRef: String?,
    val source: TxnSource,
    /** Channels of the raw messages already merged into this transaction. */
    val channels: Set<Channel>,
)

object Matching {
    private const val MIN = 60_000L
    const val DUPLICATE_WINDOW_MS = 30 * MIN
    const val MANUAL_WINDOW_MS = 90 * MIN
    const val TRANSFER_WINDOW_MS = 60 * MIN

    private fun Account.matchesInstitution(inst: String): Boolean =
        institution?.equals(inst, ignoreCase = true) == true || name.contains(inst, ignoreCase = true)

    private fun Account.fits(instrument: Instrument): Boolean = when (instrument) {
        Instrument.CREDIT_CARD -> type.isCredit
        Instrument.BANK_ACCOUNT -> !type.isCredit && type != com.personal.fintrack.data.model.AccountType.CASH
        Instrument.UNKNOWN -> type != com.personal.fintrack.data.model.AccountType.CASH
    }

    fun resolveAccount(p: ParsedTxn, accounts: List<Account>): Resolution {
        val live = accounts.filter { !it.archived && it.fits(p.instrument) }
        val hint = AccountHint(p.institution, p.last4, p.instrument)

        // 1. Exact last-4 match.
        if (p.last4 != null) {
            val byDigits = live.filter { it.last4 == p.last4 }
            if (byDigits.size == 1) return Resolution(byDigits.single().id, certain = true)
        }
        // 2. Only one account of that bank and kind → it must be this one; remember its digits.
        if (p.institution != null) {
            val byBank = live.filter { it.matchesInstitution(p.institution) }
            val unclaimed = byBank.filter { it.last4 == null || it.last4 == p.last4 }
            if (unclaimed.size == 1 && byBank.size == 1) {
                val a = unclaimed.single()
                return Resolution(a.id, certain = true, learnLast4 = p.last4?.takeIf { a.last4 == null })
            }
            if (byBank.isNotEmpty()) return Resolution(byBank.first().id, certain = false, hint = hint)
        }
        // 3. Unknown — best guess, user confirms in review.
        val guess = live.firstOrNull { !it.isReserved && !it.type.isCredit } ?: live.firstOrNull()
        return Resolution(guess?.id, certain = false, hint = hint)
    }

    private fun isOutflow(kind: TxnKind) =
        kind == TxnKind.SPEND || kind == TxnKind.TRANSFER || kind == TxnKind.LENT || kind == TxnKind.REPAYMENT_MADE

    /**
     * Is [c] the same payment as the new message [p]?
     *  - Same UPI reference → yes. Different references → no.
     *  - Otherwise same amount + direction, compatible account, close in time, and the new message comes from a
     *    channel not yet merged (two SMS for ₹20 each are two payments; an SMS + an email are one).
     */
    fun isSamePayment(c: Candidate, p: ParsedTxn, res: Resolution, channel: Channel, timestamp: Long): Boolean {
        if (c.amountPaise != p.amountPaise) return false
        if (isOutflow(c.kind) != (p.direction == Direction.DEBIT)) return false
        if (p.upiRef != null && c.upiRef != null) return p.upiRef == c.upiRef
        val accountOk = c.accountId == res.accountId || !res.certain || !c.accountCertain
        if (!accountOk) return false
        val window = if (c.source == TxnSource.MANUAL) MANUAL_WINDOW_MS else DUPLICATE_WINDOW_MS
        if (abs(c.timestamp - timestamp) > window) return false
        if (c.source == TxnSource.MANUAL) return true
        return channel !in c.channels
    }

    /** Debit from one own account and credit into another, same amount, close in time → one transfer. */
    fun isTransferPair(c: Candidate, p: ParsedTxn, res: Resolution, timestamp: Long): Boolean {
        if (!res.certain || !c.accountCertain || res.accountId == null || c.accountId == res.accountId) return false
        if (c.amountPaise != p.amountPaise || abs(c.timestamp - timestamp) > TRANSFER_WINDOW_MS) return false
        return when (p.direction) {
            Direction.DEBIT -> c.kind == TxnKind.INCOME
            Direction.CREDIT -> c.kind == TxnKind.SPEND
        }
    }

    /**
     * Does a masked UPI ID from a bank message ("******4321@superyes", "*4321@superyes")
     * match a stored one ("9876504321@superyes")?
     */
    fun vpaMatches(masked: String?, stored: String?): Boolean {
        if (masked.isNullOrBlank() || stored.isNullOrBlank()) return false
        val (mUser, mDomain) = masked.lowercase().split("@").let { (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: "") }
        val (sUser, sDomain) = stored.lowercase().split("@").let { (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: "") }
        if (mDomain != sDomain) return false
        val visible = mUser.trimStart('*', 'x')
        return visible.isNotEmpty() && sUser.endsWith(visible)
    }

    private fun normName(s: String) = s.lowercase().replace(Regex("""[^a-z ]"""), " ").split(" ").filter { it.length > 1 }

    /** Person who paid / was paid, by UPI ID first, then by name (all name words of the person appear). */
    fun findPerson(p: ParsedTxn, people: List<Person>): Person? {
        people.firstOrNull { vpaMatches(p.vpa, it.upiId) }?.let { return it }
        val words = p.counterparty?.let(::normName)?.toSet() ?: return null
        if (words.isEmpty()) return null
        return people.filter { person ->
            val pw = normName(person.name)
            pw.isNotEmpty() && pw.all { it in words }
        }.maxByOrNull { normName(it.name).size }
    }
}
