package com.personal.fintrack.capture

import com.personal.fintrack.data.model.PayApp
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * Turns captured messages into [ParseResult]s.
 *
 * Order: ignore rules → bank/app-specific parsers (exact, confident) → generic fallback (goes to review).
 * Patterns are built from real samples (PLAN.md §9); tests use anonymised copies.
 * Bump [VERSION] when patterns change so stored raw messages can be re-parsed.
 */
object Parsers {
    const val VERSION = 1

    // ---- Package names of apps whose notifications we read (nothing else is ever looked at) ----
    const val PKG_GPAY = "com.google.android.apps.nbu.paisa.user"
    const val PKG_PAYZAPP = "com.enstage.wibmo.hdfc"
    const val PKG_BHIM = "in.org.npci.upiapp"
    const val PKG_SLICE = "indwin.c3.shareapp"
    const val PKG_GMAIL = "com.google.android.gm"
    const val PKG_HDFC = "com.snapwork.hdfc"
    const val PKG_SBI_YONO = "com.sbi.lotusintouch"

    val WATCHED_PACKAGES = setOf(PKG_GPAY, PKG_PAYZAPP, PKG_BHIM, PKG_SLICE, PKG_GMAIL, PKG_HDFC, PKG_SBI_YONO)

    private val APP_FOR_PACKAGE = mapOf(
        PKG_GPAY to PayApp.GPAY, PKG_PAYZAPP to PayApp.PAYZAPP, PKG_BHIM to PayApp.BHIM, PKG_SLICE to PayApp.SLICE,
    )
    private val INSTITUTION_FOR_PACKAGE = mapOf(
        PKG_PAYZAPP to "HDFC", PKG_SLICE to "slice", PKG_HDFC to "HDFC", PKG_SBI_YONO to "SBI",
    )

    /** Bank sender-ID tokens (the middle part of "AD-HDFCBK-T"). */
    private val SMS_INSTITUTIONS = listOf(
        Regex("HDFC", RegexOption.IGNORE_CASE) to "HDFC",
        Regex("SBI|CBSSBI", RegexOption.IGNORE_CASE) to "SBI",
        Regex("SLICE|SLCE|NESFB", RegexOption.IGNORE_CASE) to "slice",
    )

    /** Commercial SMS sender IDs look like "AD-HDFCBK" / "JX-HDFCBK-S". Personal numbers are never read. */
    private val DLT_SENDER = Regex("^[A-Z0-9]{2}-[A-Z0-9]{3,9}(-[A-Z])?$", RegexOption.IGNORE_CASE)

    private const val AMT = """(\d[\d,]*(?:\.\d{1,2})?)"""
    private const val DATE = """(\d{1,2}[/-]\d{1,2}[/-]\d{2,4})"""
    private val ANY_AMOUNT = Regex("""(?:rs\.?|inr|₹)\s*$AMT""", RegexOption.IGNORE_CASE)

    /** Cheap pre-check used before storing anything: must look like a bank/app money message. */
    fun isCandidate(input: RawInput): Boolean {
        val text = "${input.title.orEmpty()} ${input.body}"
        if (!ANY_AMOUNT.containsMatchIn(text)) return false
        return when (input.channel) {
            Channel.SMS -> DLT_SENDER.matches(input.sender.trim())
            Channel.NOTIFICATION -> input.sender in WATCHED_PACKAGES
            Channel.EMAIL -> institutionForEmail(input.title) != null
        }
    }

    fun parse(input: RawInput): ParseResult {
        if (!isCandidate(input)) return ParseResult.Unrelated
        val text = normalize(input.body)
        val title = input.title?.let(::normalize).orEmpty()
        val all = "$title $text"

        ignoreReason(all)?.let { return ParseResult.Ignored(it) }

        val specific: ParsedTxn? = when (input.channel) {
            Channel.SMS -> if (institutionForSms(input.sender) == "HDFC") hdfcSms(text) else null
            Channel.EMAIL -> if (institutionForEmail(input.title) == "HDFC") hdfcEmail(text) else null
            Channel.NOTIFICATION -> when (input.sender) {
                PKG_GPAY -> gpay(title, text) ?: return ParseResult.Ignored("Google Pay notification without a payment")
                PKG_PAYZAPP -> payzapp(all)
                else -> null
            }
        }
        if (specific != null) return ParseResult.Parsed(specific)

        val institution = when (input.channel) {
            Channel.SMS -> institutionForSms(input.sender)
            Channel.EMAIL -> institutionForEmail(input.title)
            Channel.NOTIFICATION -> INSTITUTION_FOR_PACKAGE[input.sender]
        }
        return generic(all, institution, APP_FOR_PACKAGE[input.sender])
            ?.let { ParseResult.Parsed(it) }
            ?: ParseResult.Ignored("No amount and direction found")
    }

    // ---------------------------------------------------------------- ignore rules

    private val IGNORE_RULES = listOf(
        Regex("""\bOTP\b|one[- ]time password|verification code""", RegexOption.IGNORE_CASE) to "OTP",
        Regex("""\b(failed|declined|unsuccessful|could not be processed)\b""", RegexOption.IGNORE_CASE) to "Failed payment",
        Regex("""requested (?:money|₹|rs)|collect request|has requested|is requesting""", RegexOption.IGNORE_CASE) to "Payment request",
        Regex("""mandate.*(?:created|registered|set ?up|successful)|autopay.*(?:set ?up|created|registered)""", RegexOption.IGNORE_CASE) to "Mandate setup",
        Regex("""withdrawn from .{0,40}\bfund\b""", RegexOption.IGNORE_CASE) to "slice fund movement",
        Regex("""will be debited|is due\b|due on\b|minimum amount due|payment due|statement (?:is|has been) generated""", RegexOption.IGNORE_CASE) to "Reminder",
        Regex("""\b(pre-?approved|apply now|congratulations|you(?:'ve| have) won|offer ends|limited period)\b""", RegexOption.IGNORE_CASE) to "Promotion",
    )

    private fun ignoreReason(text: String): String? = IGNORE_RULES.firstOrNull { it.first.containsMatchIn(text) }?.second

    // ---------------------------------------------------------------- HDFC

    private val HDFC_SMS_SENT = Regex(
        """sent\s+rs\.?\s*$AMT\s+from\s+hdfc\s+bank\s+a/?c\s*[*x]*(\d{4})\s+to\s+(.+?)\s+on\s+$DATE\s+ref\s*(\d{6,})""",
        RegexOption.IGNORE_CASE,
    )
    private val HDFC_SMS_CREDIT = Regex(
        """rs\.?\s*$AMT\s+credited\s+to\s+hdfc\s+bank\s+a/?c\s*[*x]*(\d{4})\s+on\s+$DATE\s+from\s+vpa\s+(\S+?)\s*\(upi\s*(?:ref\.?\s*(?:no\.?)?)?\s*(\d{6,})\)""",
        RegexOption.IGNORE_CASE,
    )
    private val HDFC_SMS_CARD = Regex(
        """rs\.?\s*$AMT\s+(?:used|spent)\s+on\s+hdfc\s+bank\s+(.+?)\s+card\s+(?:x+(\d{4})\s+)?at\s+(.+?)\s+on\s+$DATE(?:\s+(\d{1,2}:\d{2}))?""",
        RegexOption.IGNORE_CASE,
    )
    private val CARD_LAST4 = Regex("""blockpcc\s+(\d{4})|card\s+(?:no\.?\s*)?x+(\d{4})""", RegexOption.IGNORE_CASE)

    private fun hdfcSms(text: String): ParsedTxn? {
        HDFC_SMS_SENT.find(text)?.let { m ->
            val (amt, last4, to, ds, ref) = m.destructured
            return ParsedTxn(
                amountPaise = paise(amt) ?: return null, direction = Direction.DEBIT, instrument = Instrument.BANK_ACCOUNT,
                institution = "HDFC", last4 = last4, counterparty = cleanName(to), vpa = null, upiRef = ref,
                date = date(ds), parserId = "hdfc.sms.sent", confident = true,
            )
        }
        HDFC_SMS_CREDIT.find(text)?.let { m ->
            val (amt, last4, ds, vpa, ref) = m.destructured
            return ParsedTxn(
                amountPaise = paise(amt) ?: return null, direction = Direction.CREDIT, instrument = Instrument.BANK_ACCOUNT,
                institution = "HDFC", last4 = last4, counterparty = null, vpa = vpa, upiRef = ref,
                date = date(ds), parserId = "hdfc.sms.credit", confident = true,
            )
        }
        HDFC_SMS_CARD.find(text)?.let { m ->
            val (amt, _, cardDigits, merchant, ds, ts) = m.destructured
            val last4 = cardDigits.ifEmpty { CARD_LAST4.find(text)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }.orEmpty() }
            val d = date(ds)
            return ParsedTxn(
                amountPaise = paise(amt) ?: return null, direction = Direction.DEBIT, instrument = Instrument.CREDIT_CARD,
                institution = "HDFC", last4 = last4.ifEmpty { null }, counterparty = cleanName(merchant), vpa = null, upiRef = null,
                occurredAt = d?.let { dd -> time(ts)?.let { dd.atTime(it) } }, date = d,
                parserId = "hdfc.sms.card", confident = true,
            )
        }
        return null
    }

    private val HDFC_EMAIL_DEBIT = Regex(
        """rs\.?\s*$AMT\s+(?:is|has been)\s+debited\s+from\s+your\s+(?:hdfc\s+bank\s+)?account\s+ending\s+(?:in\s+)?(\d{4})\s+towards\s+(?:vpa\s+)?(\S+)\s+\((.+?)\)\s+on\s+$DATE.*?reference\s+(?:no\.?|number)\s*:?\s*(\d{6,})""",
        setOf(RegexOption.IGNORE_CASE),
    )
    private val HDFC_EMAIL_CREDIT = Regex(
        """rs\.?\s*$AMT\s+has\s+been\s+(?:successfully\s+)?credited\s+to\s+your\s+hdfc\s+bank\s+account\s+ending\s+(?:in\s+)?(\d{4}).*?sender\s*:\s*(.+?)\s*\(vpa\s*:\s*(\S+?)\).*?reference\s+(?:no\.?|number)\s*:?\s*(\d{6,})""",
        setOf(RegexOption.IGNORE_CASE),
    )
    private val HDFC_EMAIL_CARD = Regex(
        """credit\s+card\s+ending\s+(?:with\s+|in\s+)?(\d{4}).*?transaction\s+of\s+rs\.?\s*$AMT\s+at\s+(.+?)\s+on\s+$DATE(?:\s+at\s+(\d{1,2}:\d{2}))?""",
        setOf(RegexOption.IGNORE_CASE),
    )

    private fun hdfcEmail(text: String): ParsedTxn? {
        HDFC_EMAIL_DEBIT.find(text)?.let { m ->
            val (amt, last4, vpa, name, ds, ref) = m.destructured
            return ParsedTxn(
                amountPaise = paise(amt) ?: return null, direction = Direction.DEBIT, instrument = Instrument.BANK_ACCOUNT,
                institution = "HDFC", last4 = last4, counterparty = cleanName(name), vpa = vpa, upiRef = ref,
                date = date(ds), parserId = "hdfc.email.debit", confident = true,
            )
        }
        HDFC_EMAIL_CREDIT.find(text)?.let { m ->
            val (amt, last4, name, vpa, ref) = m.destructured
            return ParsedTxn(
                amountPaise = paise(amt) ?: return null, direction = Direction.CREDIT, instrument = Instrument.BANK_ACCOUNT,
                institution = "HDFC", last4 = last4, counterparty = cleanName(name), vpa = vpa, upiRef = ref,
                parserId = "hdfc.email.credit", confident = true,
            )
        }
        HDFC_EMAIL_CARD.find(text)?.let { m ->
            val (last4, amt, merchant, ds, ts) = m.destructured
            val d = date(ds)
            return ParsedTxn(
                amountPaise = paise(amt) ?: return null, direction = Direction.DEBIT, instrument = Instrument.CREDIT_CARD,
                institution = "HDFC", last4 = last4, counterparty = cleanName(merchant), vpa = null, upiRef = null,
                occurredAt = d?.let { dd -> time(ts)?.let { dd.atTime(it) } }, date = d,
                parserId = "hdfc.email.card", confident = true,
            )
        }
        return null
    }

    // ---------------------------------------------------------------- Apps

    private val GPAY_RECEIVED = Regex("""^(.+?)\s+paid\s+you\s+₹\s*$AMT""", RegexOption.IGNORE_CASE)
    private val GPAY_SENT = listOf(
        Regex("""(?:you\s+)?paid\s+₹\s*$AMT\s+to\s+(.+)""", RegexOption.IGNORE_CASE),
        Regex("""₹\s*$AMT\s+(?:paid|sent)\s+to\s+(.+)""", RegexOption.IGNORE_CASE),
    )

    /** Google Pay: only clear "paid you" / "paid to" notifications; everything else (offers, rewards) is ignored. */
    private fun gpay(title: String, text: String): ParsedTxn? {
        GPAY_RECEIVED.find(title)?.let { m ->
            val (name, amt) = m.destructured
            return ParsedTxn(
                amountPaise = paise(amt) ?: return null, direction = Direction.CREDIT, instrument = Instrument.BANK_ACCOUNT,
                institution = null, last4 = null, counterparty = cleanName(name), vpa = null, upiRef = null,
                app = PayApp.GPAY, parserId = "gpay.received", confident = true,
            )
        }
        for (rx in GPAY_SENT) {
            rx.find("$title $text")?.let { m ->
                val (amt, name) = m.destructured
                return ParsedTxn(
                    amountPaise = paise(amt) ?: return null, direction = Direction.DEBIT, instrument = Instrument.BANK_ACCOUNT,
                    institution = null, last4 = null, counterparty = cleanName(name.substringBefore(" via ").substringBefore(". ")),
                    vpa = null, upiRef = null, app = PayApp.GPAY, parserId = "gpay.sent", confident = true,
                )
            }
        }
        return null
    }

    private val PAYZAPP_CARD = Regex(
        """payment\s+(?:for|of)\s+(?:inr|rs\.?|₹)\s*$AMT\s+(?:on|to|at)\s+(.+?)\s+from\s+your\s+(.+?)\s+credit\s+card""",
        RegexOption.IGNORE_CASE,
    )

    private fun payzapp(text: String): ParsedTxn? {
        val m = PAYZAPP_CARD.find(text) ?: return null
        val (amt, merchant, _) = m.destructured
        return ParsedTxn(
            amountPaise = paise(amt) ?: return null, direction = Direction.DEBIT, instrument = Instrument.CREDIT_CARD,
            institution = "HDFC", last4 = null, counterparty = cleanName(merchant), vpa = null, upiRef = null,
            app = PayApp.PAYZAPP, parserId = "payzapp.card", confident = true,
        )
    }

    // ---------------------------------------------------------------- Generic fallback

    private val DEBIT_WORDS = Regex("""\b(debited|sent|paid|spent|used|withdrawn|purchase|deducted)\b""", RegexOption.IGNORE_CASE)
    private val CREDIT_WORDS = Regex("""\b(credited|received|deposited|refund(?:ed)?|reversed|added to)\b""", RegexOption.IGNORE_CASE)
    private val LAST4 = Regex(
        """(?:a/?c|acct|account|card)\s*(?:no\.?\s*)?(?:ending\s*(?:in|with)?\s*)?[*x.\s]*(\d{4})\b""",
        RegexOption.IGNORE_CASE,
    )
    private val REF = Regex("""(?:upi\s*ref(?:erence)?|ref(?:erence)?\s*(?:no\.?|number)?|utr|rrn|upi)\s*[:.\-]?\s*(\d{10,})""", RegexOption.IGNORE_CASE)
    private val BALANCE = Regex("""(?:avl|avail(?:able)?)\.?\s*bal(?:ance)?\s*(?:is|:)?\s*(?:rs\.?|inr|₹)?\s*$AMT""", RegexOption.IGNORE_CASE)
    private val VPA = Regex("""([\w.*\-]+@[a-z][a-z0-9]+)""", RegexOption.IGNORE_CASE)
    private val COUNTERPARTY = Regex(
        """\b(?:to|from|at|towards)\s+(?:vpa\s+\S+\s+)?([A-Za-z][A-Za-z .&'\-]{2,40}?)(?=\s+on\b|\s+ref\b|\s+upi\b|\s*[.,(]|$)""",
    )

    private fun generic(text: String, institution: String?, app: PayApp?): ParsedTxn? {
        val amountMatch = ANY_AMOUNT.find(text) ?: return null
        val amount = paise(amountMatch.groupValues[1]) ?: return null
        val debitAt = DEBIT_WORDS.find(text)?.range?.first
        val creditAt = CREDIT_WORDS.find(text)?.range?.first
        val direction = when {
            debitAt != null && (creditAt == null || debitAt < creditAt) -> Direction.DEBIT
            creditAt != null -> Direction.CREDIT
            else -> return null
        }
        val balance = BALANCE.find(text)?.groupValues?.get(1)?.let(::paise)
        val isCard = Regex("""credit\s+card""", RegexOption.IGNORE_CASE).containsMatchIn(text)
        return ParsedTxn(
            amountPaise = amount,
            direction = direction,
            instrument = if (isCard) Instrument.CREDIT_CARD else Instrument.UNKNOWN,
            institution = institution,
            last4 = LAST4.find(text)?.groupValues?.get(1),
            counterparty = COUNTERPARTY.find(text)?.groupValues?.get(1)?.let(::cleanName)
                ?.takeUnless { it.lowercase() in setOf("your", "you", "a/c", "account", "vpa") },
            vpa = VPA.find(text)?.groupValues?.get(1),
            upiRef = REF.find(text)?.groupValues?.get(1),
            balancePaise = balance,
            app = app,
            parserId = "generic",
            confident = false,
        )
    }

    // ---------------------------------------------------------------- helpers

    fun institutionForSms(sender: String): String? =
        SMS_INSTITUTIONS.firstOrNull { it.first.containsMatchIn(sender.split("-").getOrElse(1) { sender }) }?.second

    /** Gmail notifications: the title is the email's sender name. Only bank senders are read. */
    fun institutionForEmail(title: String?): String? {
        val t = title?.lowercase() ?: return null
        return when {
            "hdfc" in t -> "HDFC"
            "sbi" in t || "state bank" in t -> "SBI"
            "slice" in t -> "slice"
            else -> null
        }
    }

    /** Removes soft hyphens and line-wrap hyphenation, collapses whitespace. */
    fun normalize(s: String): String = s
        .replace("­", "")
        .replace(Regex("""(?<=[a-z])-\s*\n\s*(?=[a-z])"""), "")
        .replace(Regex("""\s+"""), " ")
        .trim()

    fun paise(amount: String): Long? = runCatching {
        BigDecimal(amount.replace(",", "").trimEnd('.')).movePointRight(2).longValueExact()
    }.getOrNull()?.takeIf { it > 0 }

    private val DATE_FORMATS = listOf("d/M/yy", "d-M-yy", "d/M/yyyy", "d-M-yyyy").map { DateTimeFormatter.ofPattern(it) }

    fun date(s: String): LocalDate? = DATE_FORMATS.firstNotNullOfOrNull { f -> runCatching { LocalDate.parse(s, f) }.getOrNull() }

    private fun time(s: String): LocalTime? = if (s.isBlank()) null else runCatching {
        LocalTime.parse(s.padStart(5, '0'), DateTimeFormatter.ofPattern("HH:mm"))
    }.getOrNull()

    /** "VISHAKHAN PILLAI V P" → "Vishakhan Pillai V P"; trims trailing punctuation. */
    fun cleanName(s: String): String = s.trim().trimEnd('.', ',', ';', ':').split(Regex("""\s+""")).joinToString(" ") { w ->
        if (w.length <= 2 || w.any { it.isDigit() } || '@' in w) w
        else w.lowercase().replaceFirstChar { it.uppercase() }
    }
}
