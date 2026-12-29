package com.personal.campus.schedule

import com.personal.campus.schedule.domain.usecase.SemesterTimeState
import com.personal.campus.schedule.domain.usecase.WeekCalculator
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class WeekCalculatorTest {

    @Test
    fun calculatesBeforeDuringAndAfterSemester() {
        val start = "2026-09-07" // Monday

        val before = WeekCalculator.calculateCurrentWeek(start, 20, LocalDate.of(2026, 9, 6))
        assertEquals(SemesterTimeState.BEFORE_START, before.state)
        assertEquals(1, before.clampedWeek)

        val week1 = WeekCalculator.calculateCurrentWeek(start, 20, LocalDate.of(2026, 9, 7))
        assertEquals(SemesterTimeState.IN_PROGRESS, week1.state)
        assertEquals(1, week1.rawWeek)

        val week17Tue = WeekCalculator.calculateCurrentWeek(start, 20, LocalDate.of(2026, 12, 29))
        assertEquals(SemesterTimeState.IN_PROGRESS, week17Tue.state)
        assertEquals(17, week17Tue.rawWeek)

        val after = WeekCalculator.calculateCurrentWeek(start, 20, LocalDate.of(2027, 2, 1))
        assertEquals(SemesterTimeState.AFTER_END, after.state)
        assertEquals(20, after.clampedWeek)
    }

    @Test
    fun alignsNonMondayStartDateToMonday() {
        // 2026-09-09 is Wednesday -> Week 1 Monday should align to 2026-09-07
        val dates = WeekCalculator.datesForWeek("2026-09-09", 1)
        assertEquals(7, dates.size)
        assertEquals(LocalDate.of(2026, 9, 7), dates.first())
        assertEquals(LocalDate.of(2026, 9, 13), dates.last())
    }
}
