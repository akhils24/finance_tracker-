package com.personal.fintrack

import com.personal.fintrack.capture.AccountHint
import com.personal.fintrack.capture.Candidate
import com.personal.fintrack.capture.Channel
import com.personal.fintrack.capture.Direction
import com.personal.fintrack.capture.Instrument
import com.personal.fintrack.capture.Matching
import com.personal.fintrack.capture.ParsedTxn
import com.personal.fintrack.capture.Resolution
import com.personal.fintrack.data.Defaults
import com.personal.fintrack.data.model.Person
import com.personal.fintrack.data.model.TxnKind
import com.personal.fintrack.data.model.TxnSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MatchingTest {
    private val accounts = Defaults.accounts().mapIndexed { i, a -> a.copy(id = i + 1L) }
    private val sbi = accounts.first { it.name == "SBI" }
    private val hdfc = accounts.first { it.name == "HDFC Bank" }
    private val pixel = accounts.first { it.name == "HDFC Pixel Play" }
    private val t0 = 1_764_500_000_000L
    private val min = 60_000L

    private fun parsed(
        amount: Long, dir: Direction, inst: Instrument = Instrument.BANK_ACCOUNT, institution: String? = "HDFC",
        last4: String? = "1234", ref: String? = null, name: String? = null, vpa: String? = null,
    ) = ParsedTxn(amount, dir, inst, institution, last4, name, vpa, ref, parserId = "t", confident = true)

    private fun cand(
        id: Long, amount: Long, kind: TxnKind, accountId: Long, ts: Long, ref: String? = null,
        channels: Set<Channel> = setOf(Channel.SMS), source: TxnSource = TxnSource.SMS, certain: Boolean = true,
    ) = Candidate(id, amount, kind, accountId, certain, ts, ref, source, channels)

    @Test fun `single HDFC bank account learns its digits from the first message`() {
        val r = Matching.resolveAccount(parsed(100, Direction.DEBIT), accounts)
        assertEquals(hdfc.id, r.accountId)
        assertTrue(r.certain)
        assertEquals("1234", r.learnLast4)
    }

    @Test fun `card messages go to the credit card, not the bank account`() {
        val r = Matching.resolveAccount(parsed(100, Direction.DEBIT, Instrument.CREDIT_CARD, last4 = "5678"), accounts)
        assertEquals(pixel.id, r.accountId)
        assertTrue(r.certain)
    }

    @Test fun `known digits win, different digits are uncertain`() {
        val withDigits = accounts.map { if (it.id == hdfc.id) it.copy(last4 = "1234") else it }
        assertEquals(Resolution(hdfc.id, certain = true), Matching.resolveAccount(parsed(100, Direction.DEBIT), withDigits))
        val other = Matching.resolveAccount(parsed(100, Direction.DEBIT, last4 = "9999"), withDigits)
        assertFalse(other.certain)
        assertEquals("HDFC account ••9999", other.hint!!.label())
    }

    @Test fun `Google Pay notification has no bank - uncertain guess`() {
        val r = Matching.resolveAccount(parsed(100, Direction.CREDIT, institution = null, last4 = null), accounts)
        assertFalse(r.certain)
    }

    @Test fun `SMS then email for the same UPI payment merge by reference`() {
        val sms = cand(1, 200_00, TxnKind.SPEND, hdfc.id, t0, ref = "600011112222")
        val email = parsed(200_00, Direction.DEBIT, ref = "600011112222", name = "Rahul")
        assertTrue(Matching.isSamePayment(sms, email, Resolution(hdfc.id, true), Channel.EMAIL, t0 + 2 * min))
        val otherRef = parsed(200_00, Direction.DEBIT, ref = "699999999999")
        assertFalse(Matching.isSamePayment(sms, otherRef, Resolution(hdfc.id, true), Channel.EMAIL, t0 + 2 * min))
    }

    @Test fun `Google Pay paid-you merges with the bank credit SMS by amount and time`() {
        val smsCredit = cand(1, 100_00, TxnKind.INCOME, hdfc.id, t0, ref = "600033334444")
        val gpay = parsed(100_00, Direction.CREDIT, institution = null, last4 = null, name = "Rahul")
        assertTrue(Matching.isSamePayment(smsCredit, gpay, Resolution(hdfc.id, false), Channel.NOTIFICATION, t0 + min))
    }

    @Test fun `two separate SMS for the same amount are two payments`() {
        val firstTea = cand(1, 20_00, TxnKind.SPEND, hdfc.id, t0)
        val secondTea = parsed(20_00, Direction.DEBIT)
        assertFalse(Matching.isSamePayment(firstTea, secondTea, Resolution(hdfc.id, true), Channel.SMS, t0 + 5 * min))
    }

    @Test fun `debit never merges with credit, and far-apart times don't merge`() {
        val credit = cand(1, 100_00, TxnKind.INCOME, hdfc.id, t0)
        assertFalse(Matching.isSamePayment(credit, parsed(100_00, Direction.DEBIT), Resolution(hdfc.id, true), Channel.EMAIL, t0))
        val spend = cand(2, 100_00, TxnKind.SPEND, hdfc.id, t0)
        assertFalse(Matching.isSamePayment(spend, parsed(100_00, Direction.DEBIT), Resolution(hdfc.id, true), Channel.EMAIL, t0 + 45 * min))
    }

    @Test fun `captured message enriches a spend you already added by hand`() {
        val manual = cand(1, 351_59, TxnKind.SPEND, pixel.id, t0, channels = emptySet(), source = TxnSource.MANUAL)
        val sms = parsed(351_59, Direction.DEBIT, Instrument.CREDIT_CARD, last4 = "5678")
        assertTrue(Matching.isSamePayment(manual, sms, Resolution(pixel.id, true), Channel.SMS, t0 + 60 * min))
    }

    @Test fun `salary-day HDFC debit and SBI credit become one transfer`() {
        val sbiCredit = cand(1, 5_000_00, TxnKind.INCOME, sbi.id, t0)
        val hdfcDebit = parsed(5_000_00, Direction.DEBIT)
        assertTrue(Matching.isTransferPair(sbiCredit, hdfcDebit, Resolution(hdfc.id, true), t0 + 3 * min))
        // Same account is not a transfer.
        assertFalse(Matching.isTransferPair(sbiCredit, hdfcDebit, Resolution(sbi.id, true), t0 + 3 * min))
    }

    @Test fun `masked UPI IDs match stored ones`() {
        assertTrue(Matching.vpaMatches("******4321@superyes", "9876504321@superyes"))
        assertTrue(Matching.vpaMatches("*4321@superyes", "9876504321@superyes"))
        assertFalse(Matching.vpaMatches("*4321@oksbi", "9876504321@superyes"))
        assertFalse(Matching.vpaMatches("*9999@superyes", "9876504321@superyes"))
    }

    @Test fun `repayment payer found by UPI ID or by name`() {
        val people = listOf(Person(id = 1, name = "Rahul"), Person(id = 2, name = "Priya", upiId = "9876504321@superyes"))
        assertEquals(1L, Matching.findPerson(parsed(1, Direction.CREDIT, name = "Rahul Kumar M"), people)?.id)
        assertEquals(2L, Matching.findPerson(parsed(1, Direction.CREDIT, vpa = "*4321@superyes"), people)?.id)
        assertNull(Matching.findPerson(parsed(1, Direction.CREDIT, name = "Swiggy"), people))
    }

    @Test fun `account hint round-trips`() {
        val h = AccountHint("HDFC", "1234", Instrument.CREDIT_CARD)
        assertEquals(h, AccountHint.decode(h.encode()))
        assertEquals("HDFC card ••1234", h.label())
    }
}
