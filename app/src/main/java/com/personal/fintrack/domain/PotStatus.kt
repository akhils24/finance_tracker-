package com.personal.fintrack.domain

import com.personal.fintrack.data.model.Pot
import com.personal.fintrack.data.model.PotCadence
import java.time.LocalDate
import java.time.temporal.ChronoUnit

sealed interface PotState {
    /** Has everything needed for the next payment. */
    data object Ready : PotState

    /** Not full yet, but the monthly set-aside will get there in time. */
    data class OnTrack(val stillNeededPaise: Long) : PotState

    /** Monthly set-aside isn't enough: add this much more per month. */
    data class Behind(val extraPerMonthPaise: Long) : PotState

    /** Payment is due within ~a month and the pot is short by this much. */
    data class Short(val shortByPaise: Long) : PotState

    /** One-time pot whose date has passed. */
    data object Overdue : PotState

    /**
     * No due date (save-up pot, or a yearly / one-time pot with the date switched off): just progress.
     * [monthsToGo] is null when nothing is set aside each month.
     */
    data class Saving(val stillNeededPaise: Long, val monthsToGo: Long?) : PotState

    /** Save-up / no-date pot that has reached its target. */
    data object Reached : PotState
}

data class PotProgress(
    val targetPaise: Long,
    val nextDue: LocalDate?,
    val state: PotState,
) {
    fun fraction(balancePaise: Long): Float =
        if (targetPaise <= 0) 0f else (balancePaise.toFloat() / targetPaise).coerceIn(0f, 1f)
}

object PotStatus {
    /** Next due date: monthly pots on [Pot.dueDay]; yearly pots roll forward a year at a time. */
    fun nextDue(pot: Pot, today: LocalDate): LocalDate? = when (pot.cadence) {
        PotCadence.MONTHLY -> pot.dueDay?.let { d ->
            val thisMonth = today.withDayOfMonth(d.coerceAtMost(today.lengthOfMonth()))
            if (!thisMonth.isBefore(today)) thisMonth
            else today.plusMonths(1).let { it.withDayOfMonth(d.coerceAtMost(it.lengthOfMonth())) }
        }
        PotCadence.YEARLY -> pot.dueEpochDay?.let { epoch ->
            var due = LocalDate.ofEpochDay(epoch)
            while (due.isBefore(today)) due = due.plusYears(1)
            due
        }
        PotCadence.ONCE -> pot.dueEpochDay?.let(LocalDate::ofEpochDay)
        PotCadence.SAVE_UP -> null
    }

    /** True when the pot has no due date: it only tracks progress towards its target. */
    fun hasNoDueDate(pot: Pot): Boolean = when (pot.cadence) {
        PotCadence.MONTHLY -> false
        PotCadence.SAVE_UP -> true
        PotCadence.YEARLY, PotCadence.ONCE -> pot.dueEpochDay == null
    }

    fun progress(pot: Pot, balancePaise: Long, today: LocalDate = LocalDate.now()): PotProgress {
        val target = when (pot.cadence) {
            PotCadence.MONTHLY -> pot.monthlyPaise
            else -> pot.targetPaise ?: pot.monthlyPaise
        }
        val due = nextDue(pot, today)
        val needed = target - balancePaise

        if (hasNoDueDate(pot)) {
            val state = if (needed <= 0) PotState.Reached
            else PotState.Saving(needed, pot.monthlyPaise.takeIf { it > 0 }?.let { (needed + it - 1) / it })
            return PotProgress(target, null, state)
        }

        val state: PotState = when {
            needed <= 0 -> PotState.Ready
            pot.cadence == PotCadence.ONCE && due != null && due.isBefore(today) -> PotState.Overdue
            due == null -> PotState.OnTrack(needed)
            // Monthly pots are refilled every month, so only warn in the last week before the debit.
            pot.cadence == PotCadence.MONTHLY ->
                if (ChronoUnit.DAYS.between(today, due) <= 7) PotState.Short(needed) else PotState.OnTrack(needed)
            ChronoUnit.DAYS.between(today, due) <= 31 -> PotState.Short(needed)
            else -> {
                // Whole months of saving left before the due date.
                val months = ChronoUnit.MONTHS.between(today.withDayOfMonth(1), due.withDayOfMonth(1)).coerceAtLeast(1)
                val perMonthNeeded = (needed + months - 1) / months
                if (pot.monthlyPaise >= perMonthNeeded) PotState.OnTrack(needed)
                else PotState.Behind(perMonthNeeded - pot.monthlyPaise)
            }
        }
        return PotProgress(target, due, state)
    }
}
