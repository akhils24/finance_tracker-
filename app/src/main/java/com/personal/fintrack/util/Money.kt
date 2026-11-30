package com.personal.fintrack.util

import android.icu.text.NumberFormat
import android.icu.util.ULocale
import java.math.BigDecimal
import java.util.Locale
import kotlin.math.abs

object Money {
    private val locale = ULocale("en_IN")

    /** ₹1,23,456 or ₹1,23,456.50 (Indian digit grouping). */
    fun format(paise: Long, alwaysShowPaise: Boolean = false): String {
        val nf = NumberFormat.getCurrencyInstance(locale)
        val showPaise = alwaysShowPaise || paise % 100 != 0L
        nf.minimumFractionDigits = if (showPaise) 2 else 0
        nf.maximumFractionDigits = if (showPaise) 2 else 0
        return nf.format(BigDecimal.valueOf(paise, 2))
    }

    /** Short form for tight spaces: ₹950, ₹12.4K, ₹1.2L, ₹3.4Cr. */
    fun compact(paise: Long): String {
        val rupees = abs(paise) / 100.0
        val sign = if (paise < 0) "-" else ""
        val text = when {
            rupees >= 1_00_00_000 -> "%.1fCr".format(Locale.US, rupees / 1_00_00_000)
            rupees >= 1_00_000 -> "%.1fL".format(Locale.US, rupees / 1_00_000)
            rupees >= 10_000 -> "%.1fK".format(Locale.US, rupees / 1_000)
            else -> return sign + format(abs(paise) / 100 * 100)
        }
        return "$sign₹${text.replace(".0", "")}"
    }

    /** Parses user input like "1,250.5" → 125050 paise. Returns null if invalid. */
    fun parse(input: String): Long? {
        val bd = input.replace(",", "").replace("₹", "").trim().toBigDecimalOrNull() ?: return null
        if (bd.signum() <= 0 || bd.scale() > 2) return null
        return runCatching { bd.movePointRight(2).longValueExact() }.getOrNull()
    }

    /** Like [parse] but accepts 0 (e.g. an opening balance or "nothing owed"). Blank → null. */
    fun parseAllowZero(input: String): Long? {
        val bd = input.replace(",", "").replace("₹", "").trim().toBigDecimalOrNull() ?: return null
        if (bd.signum() < 0 || bd.scale() > 2) return null
        return runCatching { bd.movePointRight(2).longValueExact() }.getOrNull()
    }

    fun toInput(paise: Long): String = BigDecimal.valueOf(paise, 2).stripTrailingZeros().toPlainString()
}
