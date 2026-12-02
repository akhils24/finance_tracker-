package com.personal.fintrack

import com.personal.fintrack.capture.Channel
import com.personal.fintrack.capture.Direction
import com.personal.fintrack.capture.Instrument
import com.personal.fintrack.capture.ParseResult
import com.personal.fintrack.capture.ParsedTxn
import com.personal.fintrack.capture.Parsers
import com.personal.fintrack.capture.RawInput
import com.personal.fintrack.data.model.PayApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Samples copy the exact wording/layout of real messages (Nov 2026),
 * with names, account digits, UPI IDs and reference numbers replaced.
 */
class ParsersTest {
    private fun sms(sender: String, body: String) = RawInput(Channel.SMS, sender, null, body, 0)
    private fun gmail(title: String, body: String) = RawInput(Channel.EMAIL, Parsers.PKG_GMAIL, title, body, 0)
    private fun notif(pkg: String, title: String, body: String) = RawInput(Channel.NOTIFICATION, pkg, title, body, 0)

    private fun parsed(input: RawInput): ParsedTxn {
        val r = Parsers.parse(input)
        assertTrue("expected Parsed but was $r", r is ParseResult.Parsed)
        return (r as ParseResult.Parsed).txn
    }

    @Test fun `HDFC SMS - UPI sent`() {
        val p = parsed(
            sms(
                "AD-HDFCBK-T",
                "Sent Rs.200.00\nFrom HDFC Bank A/C *1234\nTo RAHUL KUMAR M\nOn 30/11/26\nRef 600011112222\nNot You?\n" +
                    "Call 18002586161/SMS BLOCK UPI to 7308080808",
            ),
        )
        assertEquals(200_00L, p.amountPaise)
        assertEquals(Direction.DEBIT, p.direction)
        assertEquals(Instrument.BANK_ACCOUNT, p.instrument)
        assertEquals("HDFC", p.institution)
        assertEquals("1234", p.last4)
        assertEquals("Rahul Kumar M", p.counterparty)
        assertEquals("600011112222", p.upiRef)
        assertEquals(LocalDate.of(2026, 11, 30), p.date)
        assertTrue(p.confident)
    }

    @Test fun `HDFC SMS - UPI credit`() {
        val p = parsed(
            sms(
                "JX-HDFCBK-S",
                "Credit Alert!\nRs.100.00 credited to HDFC Bank A/c XX1234 on 30-11-26 from VPA *4321@superyes (UPI 600033334444)",
            ),
        )
        assertEquals(100_00L, p.amountPaise)
        assertEquals(Direction.CREDIT, p.direction)
        assertEquals("1234", p.last4)
        assertEquals("*4321@superyes", p.vpa)
        assertEquals("600033334444", p.upiRef)
        assertTrue(p.confident)
    }

    @Test fun `HDFC SMS - Pixel credit card spend`() {
        val p = parsed(
            sms(
                "VM-HDFCBK-S",
                "Rs 351.59 used on HDFC Bank PIXEL Card at ETERNAL LIMITED on 30/11/26 23:58.Not You? " +
                    "SMS BLOCKPCC 5678 to 8433642286 or https://1.hdfc.bank.in/HDFCBK/s/abcdEF",
            ),
        )
        assertEquals(351_59L, p.amountPaise)
        assertEquals(Direction.DEBIT, p.direction)
        assertEquals(Instrument.CREDIT_CARD, p.instrument)
        assertEquals("5678", p.last4)
        assertEquals("Eternal Limited", p.counterparty)
        assertEquals(LocalDateTime.of(2026, 11, 30, 23, 58), p.occurredAt)
        assertNull(p.upiRef)
    }

    @Test fun `HDFC email - UPI debit`() {
        val p = parsed(
            gmail(
                "HDFC Bank InstaAlerts",
                "❗ You have done a UPI txn. Check details!\nRs.200.00 is debited from your account ending 1234 towards VPA " +
                    "******4321@superyes (RAHUL KUMAR M) on 30-11-26.\nUPI transaction reference no.: \n600011112222.For more details on " +
                    "Service charges and Fees, click here.\n© HDFC Bank",
            ),
        )
        assertEquals(200_00L, p.amountPaise)
        assertEquals(Direction.DEBIT, p.direction)
        assertEquals("1234", p.last4)
        assertEquals("Rahul Kumar M", p.counterparty)
        assertEquals("******4321@superyes", p.vpa)
        assertEquals("600011112222", p.upiRef)
    }

    @Test fun `HDFC email - UPI credit with hyphenated line wrap`() {
        val p = parsed(
            gmail(
                "HDFC Bank InstaAlerts",
                "View: Account update for your HDFC Bank A/c\nWe're writing to inform you that Rs.100.00 has been successfully cred-\n" +
                    "ited to your HDFC Bank account ending in 1234.b. Sender: RAHUL KUMAR M (VPA: ******4321@superyes)\n" +
                    "c. UPI Reference No.: 600033334444\nFor more details on Service charges and Fees, click here.",
            ),
        )
        assertEquals(100_00L, p.amountPaise)
        assertEquals(Direction.CREDIT, p.direction)
        assertEquals("1234", p.last4)
        assertEquals("Rahul Kumar M", p.counterparty)
        assertEquals("******4321@superyes", p.vpa)
        assertEquals("600033334444", p.upiRef)
    }

    @Test fun `HDFC email - Pixel card`() {
        val p = parsed(
            gmail(
                "HDFC Bank",
                "Recent activity update on your Pixel Play Credit Card!\nDear Customer,\nGreetings from HDFC Bank!\n" +
                    "Thank you for using your HDFC Bank Pixel Play Credit Card ending with 5678.\nWe noticed a transaction of " +
                    "Rs. 351.59 at ETERNAL LIMITED on 30/11/26 at 23:58.\nYou can view more details of this trans-",
            ),
        )
        assertEquals(351_59L, p.amountPaise)
        assertEquals(Instrument.CREDIT_CARD, p.instrument)
        assertEquals("5678", p.last4)
        assertEquals("Eternal Limited", p.counterparty)
        assertEquals(LocalDateTime.of(2026, 11, 30, 23, 58), p.occurredAt)
    }

    @Test fun `Google Pay - paid you`() {
        val p = parsed(notif(Parsers.PKG_GPAY, "RAHUL KUMAR M paid you ₹100.00", "Paid via SuperMoney UPI"))
        assertEquals(100_00L, p.amountPaise)
        assertEquals(Direction.CREDIT, p.direction)
        assertEquals("Rahul Kumar M", p.counterparty)
        assertEquals(PayApp.GPAY, p.app)
        assertNull(p.last4)
    }

    @Test fun `Google Pay - offers are ignored`() {
        val r = Parsers.parse(notif(Parsers.PKG_GPAY, "Get ₹50 cashback", "Pay your electricity bill and win rewards"))
        assertTrue(r is ParseResult.Ignored)
    }

    @Test fun `PayZapp - Pixel card payment`() {
        val p = parsed(
            notif(
                Parsers.PKG_PAYZAPP, "Transaction Successful",
                "your payment for INR 351.59 on ETERNAL LIMITED from your Pixel Play credit card is successful",
            ),
        )
        assertEquals(351_59L, p.amountPaise)
        assertEquals(Instrument.CREDIT_CARD, p.instrument)
        assertEquals("HDFC", p.institution)
        assertEquals("Eternal Limited", p.counterparty)
        assertEquals(PayApp.PAYZAPP, p.app)
    }

    @Test fun `slice emergency fund movement is ignored`() {
        val r = Parsers.parse(gmail("slice", "₹5,000 has been withdrawn from Emergency fund"))
        assertTrue(r is ParseResult.Ignored)
    }

    @Test fun `OTP and failed payments are ignored`() {
        assertTrue(Parsers.parse(sms("AX-HDFCBK-T", "OTP for txn of Rs 500.00 at AMAZON is 123456")) is ParseResult.Ignored)
        assertTrue(Parsers.parse(sms("AX-SBIUPI-T", "Your UPI txn of Rs 250.00 has failed")) is ParseResult.Ignored)
    }

    @Test fun `personal SMS and non-bank emails are never read`() {
        assertEquals(ParseResult.Unrelated, Parsers.parse(sms("+919876543210", "send me Rs 500 for dinner")))
        assertEquals(ParseResult.Unrelated, Parsers.parse(gmail("Amazon.in", "Your order of Rs 499 has shipped")))
        assertEquals(ParseResult.Unrelated, Parsers.parse(notif("com.whatsapp", "Rahul", "paid you ₹100")))
    }

    @Test fun `generic fallback for unknown SBI format goes to review`() {
        val p = parsed(
            sms(
                "VM-SBIUPI-S",
                "Dear UPI user A/C X9999 debited by 2000.0 on date 15Dec26 trf to HDFC LIFE Refno 612345678901. " +
                    "If not u? call 1800111109. -SBI Rs 2000",
            ),
        )
        assertEquals("SBI", p.institution)
        assertEquals(Direction.DEBIT, p.direction)
        assertEquals("9999", p.last4)
        assertEquals("612345678901", p.upiRef)
        assertFalse(p.confident)
    }

    @Test fun `balance is read when present`() {
        val p = parsed(sms("VM-SBIINB-S", "Your A/c XX9999 is debited Rs 2,000.00 on 15-12-26. Avl Bal Rs 7,000.00"))
        assertEquals(2_000_00L, p.amountPaise)
        assertEquals(7_000_00L, p.balancePaise)
    }
}
