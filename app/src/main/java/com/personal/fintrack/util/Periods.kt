package com.personal.fintrack.util

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

enum class PeriodType(val label: String) {
    WEEK("This week"),
    MONTH("This month"),
    LAST_MONTH("Last month"),
    CUSTOM("Custom"),
}

/** A half-open time range [from, to) in epoch millis, plus the inclusive dates for display. */
data class Period(val type: PeriodType, val start: LocalDate, val endInclusive: LocalDate) {
    val from: Long get() = start.atStartOfDay(zone).toInstant().toEpochMilli()
    val to: Long get() = endInclusive.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val days: Long get() = ChronoUnit.DAYS.between(start, endInclusive) + 1

    val label: String
        get() = when {
            isWholeMonth -> start.format(MONTH_FMT)
            start.year == endInclusive.year && start.month == endInclusive.month ->
                "${start.dayOfMonth} – ${endInclusive.format(DAY_FMT)}"
            else -> "${start.format(DAY_FMT)} – ${endInclusive.format(DAY_FMT)}"
        }

    private val isWholeMonth: Boolean
        get() = start.dayOfMonth == 1 && endInclusive == start.with(TemporalAdjusters.lastDayOfMonth())

    /** The comparable period just before this one (previous month for month periods). */
    fun previous(): Period =
        if (isWholeMonth || type == PeriodType.MONTH) {
            val s = start.minusMonths(1).withDayOfMonth(1)
            Period(type, s, s.with(TemporalAdjusters.lastDayOfMonth()))
        } else {
            Period(type, start.minusDays(days), start.minusDays(1))
        }

    companion object {
        val zone: ZoneId get() = ZoneId.systemDefault()
        private val MONTH_FMT = DateTimeFormatter.ofPattern("MMMM yyyy")
        private val DAY_FMT = DateTimeFormatter.ofPattern("d MMM yyyy")

        fun of(type: PeriodType, today: LocalDate = LocalDate.now()): Period = when (type) {
            PeriodType.WEEK -> {
                val s = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                Period(type, s, s.plusDays(6))
            }
            PeriodType.MONTH, PeriodType.CUSTOM -> {
                val s = today.withDayOfMonth(1)
                Period(PeriodType.MONTH, s, s.with(TemporalAdjusters.lastDayOfMonth()))
            }
            PeriodType.LAST_MONTH -> {
                val s = today.minusMonths(1).withDayOfMonth(1)
                Period(type, s, s.with(TemporalAdjusters.lastDayOfMonth()))
            }
        }

        fun custom(start: LocalDate, endInclusive: LocalDate) = Period(PeriodType.CUSTOM, start, endInclusive)
    }
}

object Dates {
    private val dayHeader = DateTimeFormatter.ofPattern("EEE, d MMM yyyy")
    private val dateFmt = DateTimeFormatter.ofPattern("d MMM yyyy")
    private val timeFmt = DateTimeFormatter.ofPattern("h:mm a")

    fun localDate(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(Period.zone).toLocalDate()
    fun startOfDay(date: LocalDate): Long = date.atStartOfDay(Period.zone).toInstant().toEpochMilli()

    fun dayHeader(date: LocalDate): String {
        val today = LocalDate.now()
        return when (date) {
            today -> "Today"
            today.minusDays(1) -> "Yesterday"
            else -> date.format(dayHeader)
        }
    }

    fun date(millis: Long): String = localDate(millis).format(dateFmt)
    fun time(millis: Long): String = Instant.ofEpochMilli(millis).atZone(Period.zone).format(timeFmt)
}
