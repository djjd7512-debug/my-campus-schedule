package com.personal.campus.schedule.domain.usecase

import com.personal.campus.schedule.util.DateTimeUtils
import java.time.LocalDate
import java.time.temporal.ChronoUnit

enum class SemesterTimeState {
    BEFORE_START,
    IN_PROGRESS,
    AFTER_END
}

data class WeekStatus(
    val rawWeek: Int,
    val clampedWeek: Int,
    val state: SemesterTimeState
)

object WeekCalculator {

    /**
     * Calculates the current teaching week from [startDateIso] (Monday of Week 1)
     * relative to [today].
     */
    fun calculateCurrentWeek(
        startDateIso: String,
        totalWeeks: Int,
        today: LocalDate = LocalDate.now()
    ): WeekStatus {
        val safeTotal = totalWeeks.coerceAtLeast(1)
        val parsed = DateTimeUtils.parseDate(startDateIso) ?: return WeekStatus(
            rawWeek = 1,
            clampedWeek = 1,
            state = SemesterTimeState.IN_PROGRESS
        )
        val week1Monday = DateTimeUtils.mondayOf(parsed)
        val daysBetween = ChronoUnit.DAYS.between(week1Monday, today)
        val rawWeek = Math.floorDiv(daysBetween, 7L).toInt() + 1

        return when {
            rawWeek < 1 -> WeekStatus(
                rawWeek = rawWeek,
                clampedWeek = 1,
                state = SemesterTimeState.BEFORE_START
            )
            rawWeek > safeTotal -> WeekStatus(
                rawWeek = rawWeek,
                clampedWeek = safeTotal,
                state = SemesterTimeState.AFTER_END
            )
            else -> WeekStatus(
                rawWeek = rawWeek,
                clampedWeek = rawWeek,
                state = SemesterTimeState.IN_PROGRESS
            )
        }
    }

    /**
     * Returns the 7 dates (Monday..Sunday) for the given 1-indexed [weekNumber].
     */
    fun datesForWeek(startDateIso: String, weekNumber: Int): List<LocalDate> {
        val parsed = DateTimeUtils.parseDate(startDateIso) ?: LocalDate.now()
        val week1Monday = DateTimeUtils.mondayOf(parsed)
        val targetMonday = week1Monday.plusWeeks((weekNumber - 1).toLong())
        return (0L..6L).map { targetMonday.plusDays(it) }
    }

    fun dateFor(startDateIso: String, weekNumber: Int, dayOfWeek: Int): LocalDate {
        val parsed = DateTimeUtils.parseDate(startDateIso) ?: LocalDate.now()
        val week1Monday = DateTimeUtils.mondayOf(parsed)
        return week1Monday.plusWeeks((weekNumber - 1).toLong()).plusDays((dayOfWeek - 1).toLong())
    }
}
