package com.personal.fintrack.ui.components

import com.personal.fintrack.domain.PotState
import com.personal.fintrack.util.Money

fun potStateText(state: PotState): String = when (state) {
    PotState.Ready -> "ready ✅"
    is PotState.OnTrack -> "on track"
    is PotState.Behind -> "add ${Money.format(state.extraPerMonthPaise)}/month more ⚠️"
    is PotState.Short -> "short by ${Money.format(state.shortByPaise)} ⚠️"
    PotState.Overdue -> "due date passed ⚠️"
    is PotState.Saving -> state.monthsToGo?.let { m -> if (m <= 1) "about a month to go" else "about $m months to go" } ?: "saving up"
    PotState.Reached -> "reached 🎯"
}
