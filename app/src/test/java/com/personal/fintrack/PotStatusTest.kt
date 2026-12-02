package com.personal.fintrack

import com.personal.fintrack.data.model.Pot
import com.personal.fintrack.data.model.PotCadence
import com.personal.fintrack.domain.PotState
import com.personal.fintrack.domain.PotStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class PotStatusTest {
    private val today = LocalDate.of(2026, 11, 30)

    private fun yearly(monthly: Long, target: Long, due: LocalDate) = Pot(
        accountId = 1, name = "Health", icon = "🏥", color = 0, cadence = PotCadence.YEARLY,
        monthlyPaise = monthly * 100, targetPaise = target * 100, dueEpochDay = due.toEpochDay(),
    )

    private val term = Pot(accountId = 1, name = "Term", icon = "🛡️", color = 0, cadence = PotCadence.MONTHLY,
        monthlyPaise = 2_000_00, dueDay = 15)

    @Test fun `monthly pot is due on its day this month or next`() {
        assertEquals(LocalDate.of(2026, 12, 15), PotStatus.nextDue(term, today))
        assertEquals(LocalDate.of(2026, 11, 15), PotStatus.nextDue(term, LocalDate.of(2026, 11, 15)))
    }

    @Test fun `monthly pot only warns in the last week`() {
        assertTrue(PotStatus.progress(term, 0, today).state is PotState.OnTrack)
        assertTrue(PotStatus.progress(term, 0, LocalDate.of(2026, 12, 10)).state is PotState.Short)
        assertEquals(PotState.Ready, PotStatus.progress(term, 2_000_00, LocalDate.of(2026, 12, 10)).state)
    }

    @Test fun `yearly pot on track when monthly saving covers the gap`() {
        // ₹20,000 due in 6 months, ₹10,000 saved, saving ₹2,000/month → enough.
        val p = yearly(2_000, 20_000, today.plusMonths(6))
        assertTrue(PotStatus.progress(p, 10_000_00, today).state is PotState.OnTrack)
    }

    @Test fun `yearly pot behind tells how much more per month`() {
        // ₹10,000 due in 4 months, nothing saved, saving ₹1,000/month → need ₹2,500/month.
        val p = yearly(1_000, 10_000, today.plusMonths(4))
        assertEquals(PotState.Behind(1_500_00), PotStatus.progress(p, 0, today).state)
    }

    @Test fun `yearly due date rolls forward after it passes`() {
        val p = yearly(2_000, 20_000, LocalDate.of(2025, 3, 10))
        assertEquals(LocalDate.of(2027, 3, 10), PotStatus.nextDue(p, today))
    }

    @Test fun `short shortly before due`() {
        val p = yearly(2_000, 20_000, today.plusDays(20))
        assertEquals(PotState.Short(5_000_00), PotStatus.progress(p, 15_000_00, today).state)
    }

    @Test fun `save-up pot shows progress and months to go, never short`() {
        val emergency = Pot(accountId = 1, name = "Emergency", icon = "🆘", color = 0, cadence = PotCadence.SAVE_UP,
            monthlyPaise = 5_000_00, targetPaise = 50_000_00)
        assertNull(PotStatus.nextDue(emergency, today))
        assertEquals(PotState.Saving(32_000_00, 7), PotStatus.progress(emergency, 18_000_00, today).state)
        assertEquals(PotState.Reached, PotStatus.progress(emergency, 50_000_00, today).state)
        // No monthly amount → no estimate.
        assertEquals(PotState.Saving(50_000_00, null), PotStatus.progress(emergency.copy(monthlyPaise = 0), 0, today).state)
    }

    @Test fun `yearly pot with the due date switched off behaves like save-up`() {
        val noDate = yearly(2_000, 20_000, today).copy(dueEpochDay = null)
        assertTrue(PotStatus.hasNoDueDate(noDate))
        assertTrue(PotStatus.progress(noDate, 0, today).state is PotState.Saving)
    }
}
