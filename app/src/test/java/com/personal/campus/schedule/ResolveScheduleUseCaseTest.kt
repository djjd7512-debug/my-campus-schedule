package com.personal.campus.schedule

import com.personal.campus.schedule.data.local.entity.CourseEntity
import com.personal.campus.schedule.data.local.entity.CourseOverrideEntity
import com.personal.campus.schedule.data.local.entity.CourseSessionEntity
import com.personal.campus.schedule.data.local.entity.OverrideOperation
import com.personal.campus.schedule.data.local.entity.SemesterEntity
import com.personal.campus.schedule.data.local.entity.SessionSource
import com.personal.campus.schedule.data.local.entity.TimeSlotEntity
import com.personal.campus.schedule.domain.model.CourseTimeStatus
import com.personal.campus.schedule.domain.model.OverridePayload
import com.personal.campus.schedule.domain.usecase.ResolveTodayScheduleUseCase
import com.personal.campus.schedule.domain.usecase.ResolveWeekScheduleUseCase
import com.personal.campus.schedule.util.WeekMaskUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class ResolveScheduleUseCaseTest {

    private val resolveWeek = ResolveWeekScheduleUseCase()
    private val resolveToday = ResolveTodayScheduleUseCase(resolveWeek)

    @Test
    fun appliesSingleWeekModifyAndDeleteOverridesWithoutMutatingBaseSession() {
        val course = CourseEntity(id = 1L, semesterId = 1L, name = "高等数学", teacher = "张老师", color = 2)
        val session = CourseSessionEntity(
            id = 10L,
            courseId = 1L,
            dayOfWeek = 1,
            startSection = 3,
            endSection = 4,
            location = "7-北303",
            weekMask = WeekMaskUtils.fromRange(1, 16),
            source = SessionSource.IMPORTED
        )
        val overrides = listOf(
            // Week 5 room moved to 9-南204
            CourseOverrideEntity(
                id = 100L,
                targetSessionId = 10L,
                targetWeek = 5,
                operation = OverrideOperation.MODIFY,
                updatedData = OverridePayload(location = "9-南204").toJson()
            ),
            // Week 6 cancelled
            CourseOverrideEntity(
                id = 101L,
                targetSessionId = 10L,
                targetWeek = 6,
                operation = OverrideOperation.DELETE
            )
        )

        val week4 = resolveWeek.execute(4, listOf(course), listOf(session), overrides)
        assertEquals(1, week4.size)
        assertEquals("7-北303", week4[0].location)
        assertFalse(week4[0].hasOverride)

        val week5 = resolveWeek.execute(5, listOf(course), listOf(session), overrides)
        assertEquals(1, week5.size)
        assertEquals("9-南204", week5[0].location)
        assertTrue(week5[0].hasOverride)
        assertTrue(week5[0].isSingleWeekOverride)

        val week6 = resolveWeek.execute(6, listOf(course), listOf(session), overrides)
        assertTrue(week6.isEmpty())
    }

    @Test
    fun detectsSectionConflictsAndAssignsSideBySideLanes() {
        val c1 = CourseEntity(id = 1L, semesterId = 1L, name = "课程A", teacher = "甲")
        val c2 = CourseEntity(id = 2L, semesterId = 1L, name = "课程B", teacher = "乙")
        val s1 = CourseSessionEntity(
            id = 1L, courseId = 1L, dayOfWeek = 2, startSection = 3, endSection = 4,
            location = "A101", weekMask = WeekMaskUtils.singleWeek(5)
        )
        val s2 = CourseSessionEntity(
            id = 2L, courseId = 2L, dayOfWeek = 2, startSection = 4, endSection = 5,
            location = "B202", weekMask = WeekMaskUtils.singleWeek(5)
        )

        val resolved = resolveWeek.execute(5, listOf(c1, c2), listOf(s1, s2), emptyList())
        assertEquals(2, resolved.size)
        assertEquals(2, resolved[0].conflictCount)
        assertEquals(2, resolved[1].conflictCount)
        assertEquals(setOf(0, 1), resolved.map { it.conflictIndex }.toSet())
    }

    @Test
    fun resolvesTodayStatusesAndNextCourseCorrectly() {
        val semester = SemesterEntity(id = 1L, name = "测试学期", startDate = "2026-09-07", totalWeeks = 20, isActive = true)
        val slots = listOf(
            TimeSlotEntity(1, 1, 1, "08:20", "09:05"),
            TimeSlotEntity(2, 1, 2, "09:15", "10:00"),
            TimeSlotEntity(3, 1, 3, "10:20", "11:05"),
            TimeSlotEntity(4, 1, 4, "11:15", "12:00"),
            TimeSlotEntity(5, 1, 5, "14:00", "14:45"),
            TimeSlotEntity(6, 1, 6, "14:55", "15:40")
        )
        val courses = listOf(
            CourseEntity(1, 1, "早课", "王老师"),
            CourseEntity(2, 1, "上午课", "李老师"),
            CourseEntity(3, 1, "下午课", "赵老师")
        )
        val sessions = listOf(
            CourseSessionEntity(1, 1, 1, 1, 2, "101", WeekMaskUtils.fromRange(1, 16)),
            CourseSessionEntity(2, 2, 1, 3, 4, "202", WeekMaskUtils.fromRange(1, 16)),
            CourseSessionEntity(3, 3, 1, 5, 6, "303", WeekMaskUtils.fromRange(1, 16))
        )

        // Monday Week 1 at 10:40 -> course 1 FINISHED, course 2 ONGOING, course 3 UPCOMING & NEXT
        val result = resolveToday.execute(
            semester = semester,
            courses = courses,
            sessions = sessions,
            overrides = emptyList(),
            timeSlots = slots,
            today = LocalDate.of(2026, 9, 7),
            now = LocalTime.of(10, 40)
        )

        assertEquals(3, result.items.size)
        assertEquals(CourseTimeStatus.FINISHED, result.items[0].status)
        assertEquals(CourseTimeStatus.ONGOING, result.items[1].status)
        assertEquals(CourseTimeStatus.UPCOMING, result.items[2].status)
        assertNotNull(result.nextCourse)
        assertEquals("下午课", result.nextCourse?.item?.name)
    }
}
