package com.personal.fintrack.capture

import androidx.room.withTransaction
import com.personal.fintrack.data.db.AppDatabase
import com.personal.fintrack.data.model.Account
import com.personal.fintrack.data.model.CategoryType
import com.personal.fintrack.data.model.ParseStatus
import com.personal.fintrack.data.model.PayApp
import com.personal.fintrack.data.model.PotAllocation
import com.personal.fintrack.data.model.PotCadence
import com.personal.fintrack.data.model.RawMessage
import com.personal.fintrack.data.model.Txn
import com.personal.fintrack.data.model.TxnKind
import com.personal.fintrack.data.model.TxnSource
import com.personal.fintrack.data.model.TxnStatus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs

enum class IngestOutcome { UNRELATED, DUPLICATE_MESSAGE, IGNORED, MERGED, TRANSFER, CONFIRMED, NEEDS_REVIEW, FAILED }

/**
 * Captured message → stored raw message → parsed → merged with an existing transaction, paired into a transfer,
 * or created (confirmed when certain, otherwise sent to the review inbox).
 * Everything runs on the phone; nothing leaves it.
 */
class CapturePipeline(private val db: AppDatabase) {
    private val mutex = Mutex()
    private val zone: ZoneId get() = ZoneId.systemDefault()

    suspend fun ingest(input: RawInput): IngestOutcome = mutex.withLock {
        if (!Parsers.isCandidate(input)) return IngestOutcome.UNRELATED
        db.withTransaction { ingestLocked(input) }
    }

    private suspend fun ingestLocked(input: RawInput): IngestOutcome {
        val raws = db.rawMessages()
        val fp = fingerprint(input)
        if (raws.countFingerprintSince(fp, input.receivedAt - 3 * DAY) > 0) return IngestOutcome.DUPLICATE_MESSAGE

        val result = Parsers.parse(input)
        val rawId = raws.insert(
            RawMessage(
                source = input.channel.source, sender = input.sender, title = input.title, body = input.body,
                receivedAt = input.receivedAt, fingerprint = fp,
                parseStatus = if (result is ParseResult.Parsed) ParseStatus.PENDING else ParseStatus.IGNORED,
                parserId = (result as? ParseResult.Parsed)?.txn?.parserId, parserVersion = Parsers.VERSION,
            ),
        )
        val p = (result as? ParseResult.Parsed)?.txn ?: return IngestOutcome.IGNORED

        val accounts = db.accounts().all()
        val res = Matching.resolveAccount(p, accounts)
        if (res.accountId == null) return IngestOutcome.FAILED
        res.learnLast4?.let { digits ->
            accounts.firstOrNull { it.id == res.accountId }?.let { db.accounts().upsert(it.copy(last4 = digits)) }
        }
        val ts = timestampFor(p, input.receivedAt)

        // Existing transactions that might be the same payment or the other side of a transfer.
        val nearby = db.txns().candidates(p.amountPaise, ts - Matching.MANUAL_WINDOW_MS, ts + Matching.MANUAL_WINDOW_MS)
        val links = if (nearby.isEmpty()) emptyList() else raws.linksFor(nearby.map { it.id })
        val candidates = nearby.map { t ->
            Candidate(
                id = t.id, amountPaise = t.amountPaise, kind = t.kind, accountId = t.accountId,
                accountCertain = t.accountHint == null, timestamp = t.timestamp, upiRef = t.upiRef, source = t.source,
                channels = links.filter { it.transactionId == t.id }.mapNotNull { l -> Channel.entries.firstOrNull { it.source == l.source } }.toSet(),
            )
        }

        candidates.filter { Matching.isSamePayment(it, p, res, input.channel, ts) }
            .minByOrNull { abs(it.timestamp - ts) }
            ?.let { match ->
                enrich(db.txns().get(match.id)!!, p, res, ts)
                raws.link(rawId, match.id)
                updateBalance(p, res)
                return IngestOutcome.MERGED
            }

        candidates.filter { Matching.isTransferPair(it, p, res, ts) }
            .minByOrNull { abs(it.timestamp - ts) }
            ?.let { other ->
                makeTransfer(db.txns().get(other.id)!!, p, res, accounts)
                raws.link(rawId, other.id)
                updateBalance(p, res)
                return IngestOutcome.TRANSFER
            }

        val (txn, outcome) = newTxn(p, res, ts, input.channel.source, accounts)
        val id = db.txns().upsert(txn)
        raws.link(rawId, id)
        updateBalance(p, res)
        return outcome
    }

    private fun timestampFor(p: ParsedTxn, receivedAt: Long): Long {
        p.occurredAt?.let { at ->
            val ms = at.atZone(zone).toInstant().toEpochMilli()
            if (abs(ms - receivedAt) < 3 * DAY) return ms
        }
        val receivedDate = Instant.ofEpochMilli(receivedAt).atZone(zone).toLocalDate()
        p.date?.let { d ->
            if (abs(d.toEpochDay() - receivedDate.toEpochDay()) > 1) return d.atTime(LocalTime.NOON).atZone(zone).toInstant().toEpochMilli()
        }
        return receivedAt
    }

    private suspend fun newTxn(
        p: ParsedTxn, res: Resolution, ts: Long, source: TxnSource, accounts: List<Account>,
    ): Pair<Txn, IngestOutcome> {
        val account = accounts.first { it.id == res.accountId }
        val payee = p.counterparty ?: p.vpa
        val rule = payee?.let { db.merchantRules().find(it.trim().lowercase()) }
        val categories = db.categories().all()

        var kind = when (p.direction) {
            Direction.DEBIT -> TxnKind.SPEND
            Direction.CREDIT -> if (p.instrument == Instrument.CREDIT_CARD || account.type.isCredit) TxnKind.REFUND else TxnKind.INCOME
        }
        val wantedType = if (kind == TxnKind.INCOME) CategoryType.INCOME else CategoryType.EXPENSE
        var categoryId = rule?.categoryId?.takeIf { id -> categories.firstOrNull { it.id == id }?.type == wantedType }

        // Money from someone you split a bill with → suggest "got paid back" (always confirmed by you).
        var personId: Long? = null
        if (kind == TxnKind.INCOME) {
            Matching.findPerson(p, db.people().all())?.let { person ->
                kind = TxnKind.REPAYMENT_RECEIVED
                personId = person.id
                categoryId = null
            }
        }

        var potId: Long? = null
        if (account.isReserved && kind == TxnKind.SPEND) potId = rule?.potId ?: guessPot(account.id, p.amountPaise)

        val confirmed = p.confident && res.certain && when (kind) {
            TxnKind.SPEND -> !account.isReserved || rule?.potId != null
            TxnKind.INCOME, TxnKind.REFUND -> rule != null
            else -> false
        }

        val txn = Txn(
            amountPaise = p.amountPaise,
            kind = kind,
            accountId = account.id,
            categoryId = categoryId,
            timestamp = ts,
            payeeName = payee,
            payeeVpa = p.vpa,
            upiRef = p.upiRef,
            payApp = p.app ?: if (p.upiRef != null || p.vpa != null) PayApp.UPI_UNKNOWN else PayApp.NONE,
            status = if (confirmed) TxnStatus.CONFIRMED else TxnStatus.NEEDS_REVIEW,
            source = source,
            personId = personId,
            potId = potId,
            accountHint = if (res.certain) null else res.hint?.encode(),
        )
        return txn to if (confirmed) IngestOutcome.CONFIRMED else IngestOutcome.NEEDS_REVIEW
    }

    /** A pot whose monthly payment or target equals this amount — e.g. ₹2,000 term premium. */
    private suspend fun guessPot(accountId: Long, amountPaise: Long): Long? =
        db.pots().all().filter { it.accountId == accountId && !it.archived }
            .filter { (it.cadence == PotCadence.MONTHLY && it.monthlyPaise == amountPaise) || it.targetPaise == amountPaise }
            .singleOrNull()?.id

    /** Fill in what the new message knows and the stored transaction doesn't. */
    private suspend fun enrich(t: Txn, p: ParsedTxn, res: Resolution, ts: Long) {
        val accountNowKnown = t.accountHint != null && res.certain
        var kind = t.kind
        var personId = t.personId
        var categoryId = t.categoryId
        if (t.kind == TxnKind.INCOME && t.status == TxnStatus.NEEDS_REVIEW && t.personId == null) {
            Matching.findPerson(p, db.people().all())?.let { kind = TxnKind.REPAYMENT_RECEIVED; personId = it.id; categoryId = null }
        }
        val payee = t.payeeName ?: p.counterparty
        if (categoryId == null && kind != TxnKind.REPAYMENT_RECEIVED && payee != null) {
            categoryId = db.merchantRules().find(payee.trim().lowercase())?.categoryId
        }
        val becomesConfirmed = t.status == TxnStatus.NEEDS_REVIEW && accountNowKnown && p.confident && kind == TxnKind.SPEND &&
            db.accounts().get(res.accountId!!)?.isReserved == false
        db.txns().upsert(
            t.copy(
                kind = kind,
                personId = personId,
                categoryId = categoryId,
                accountId = if (accountNowKnown) res.accountId!! else t.accountId,
                accountHint = if (accountNowKnown) null else t.accountHint,
                payeeName = payee,
                payeeVpa = listOfNotNull(t.payeeVpa, p.vpa).maxByOrNull { v -> v.count { it != '*' && it != 'x' } },
                upiRef = t.upiRef ?: p.upiRef,
                payApp = when {
                    p.app != null && (t.payApp == PayApp.NONE || t.payApp == PayApp.UPI_UNKNOWN) -> p.app
                    t.payApp == PayApp.NONE && p.upiRef != null -> PayApp.UPI_UNKNOWN
                    else -> t.payApp
                },
                timestamp = if (p.occurredAt != null && t.source != TxnSource.MANUAL) ts else t.timestamp,
                status = if (becomesConfirmed) TxnStatus.CONFIRMED else t.status,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    /** Turn an existing one-sided record into a transfer between two own accounts. */
    private suspend fun makeTransfer(other: Txn, p: ParsedTxn, res: Resolution, accounts: List<Account>) {
        val from = if (p.direction == Direction.DEBIT) res.accountId!! else other.accountId
        val to = if (p.direction == Direction.DEBIT) other.accountId else res.accountId!!
        val toAccount = accounts.first { it.id == to }
        var status = TxnStatus.CONFIRMED
        db.pots().deleteAllocationsForTxn(other.id)
        if (toAccount.isReserved) {
            // Salary-day transfer into the pot account: fill pots with their monthly amounts if that's exactly it.
            val pots = db.pots().all().filter { it.accountId == to && !it.archived }
            if (pots.isNotEmpty() && pots.sumOf { it.monthlyPaise } == p.amountPaise) {
                db.pots().insertAllocations(pots.map { PotAllocation(potId = it.id, txnId = other.id, amountPaise = it.monthlyPaise, timestamp = other.timestamp) })
            } else {
                status = TxnStatus.NEEDS_REVIEW
            }
        }
        db.splits().deleteForTxn(other.id)
        db.txns().upsert(
            other.copy(
                kind = TxnKind.TRANSFER, accountId = from, counterAccountId = to, categoryId = null, personId = null,
                potId = null, payeeName = "Transfer", accountHint = null, upiRef = other.upiRef ?: p.upiRef,
                status = status, updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    private suspend fun updateBalance(p: ParsedTxn, res: Resolution) {
        val bal = p.balancePaise ?: return
        if (!res.certain) return
        val a = db.accounts().get(res.accountId ?: return) ?: return
        db.accounts().upsert(a.copy(lastKnownBalancePaise = bal, lastBalanceAt = System.currentTimeMillis()))
    }

    private fun fingerprint(input: RawInput): String {
        val md = MessageDigest.getInstance("SHA-256")
        val key = "${input.channel}|${input.sender.trim().uppercase().split("-").getOrElse(1) { input.sender }}|${input.title.orEmpty()}|${Parsers.normalize(input.body)}"
        return md.digest(key.toByteArray()).take(16).joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val DAY = 24 * 60 * 60 * 1000L
    }
}
