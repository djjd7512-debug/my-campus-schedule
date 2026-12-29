package com.personal.campus.schedule.domain.usecase

import com.personal.campus.schedule.data.local.entity.CourseEntity
import com.personal.campus.schedule.data.local.entity.CourseOverrideEntity
import com.personal.campus.schedule.data.local.entity.CourseSessionEntity
import com.personal.campus.schedule.data.local.entity.SemesterEntity
import com.personal.campus.schedule.data.local.entity.TimeSlotEntity
import com.personal.campus.schedule.domain.model.CourseTimeStatus
import com.personal.campus.schedule.domain.model.TodayCourseItem
import com.personal.campus.schedule.util.DateTimeUtils
import java.time.LocalDate
import java.time.LocalTime

data class TodayScheduleResult(
    val date: LocalDate,
    val weekStatus: WeekStatus,
    val items: List<TodayCourseItem>,
    val nextCourse: TodayCourseItem?
)

class ResolveTodayScheduleUseCase(
    private val resolveWeekScheduleUseCase: ResolveWeekScheduleUseCase = ResolveWeekScheduleUseCase()
) {

    fun execute(
        semester: SemesterEntity,
        courses: List<CourseEntity>,
        sessions: List<CourseSessionEntity>,
        overrides: List<CourseOverrideEntity>,
        timeSlots: List<TimeSlotEntity>,
        today: LocalDate = LocalDate.now(),
        now: LocalTime = LocalTime.now()
    ): TodayScheduleResult {
        val weekStatus = WeekCalculator.calculateCurrentWeek(
            startDateIso = semester.startDate,
            totalWeeks = semester.totalWeeks,
            today = today
        )

        if (weekStatus.state != SemesterTimeState.IN_PROGRESS) {
            return TodayScheduleResult(
                date = today,
                weekStatus = weekStatus,
                items = emptyList(),
                nextCourse = null
            )
        }

        val slotMap = timeSlots.associateBy { it.sectionNumber }
        val dayOfWeek = today.dayOfWeek.value // 1..7

        val weekCourses = resolveWeekScheduleUseCase.execute(
            targetWeek = weekStatus.rawWeek,
            courses = courses,
            sessions = sessions,
            overrides = overrides,
            includeNonCurrentWeek = false
        ).filter { it.dayOfWeek == dayOfWeek }
            .sortedWith(compareBy({ it.startSection }, { it.endSection }, { it.name }))

        var foundNext = false
        val todayItems = ArrayList<TodayCourseItem>(weekCourses.size)
        var nextItem: TodayCourseItem? = null

        for (item in weekCourses) {
            val startSlot = slotMap[item.startSection]
            val endSlot = slotMap[item.endSection]

            val defaultStart = DateTimeUtils.defaultTimeSlots
                .getOrNull(item.startSection - 1)?.first ?: "08:00"
            val defaultEnd = DateTimeUtils.defaultTimeSlots
                .getOrNull(item.endSection - 1)?.second ?: "09:40"

            val startTimeText = startSlot?.startTime ?: defaultStart
            val endTimeText = endSlot?.endTime ?: defaultEnd
            val startTime = DateTimeUtils.parseTime(startTimeText) ?: LocalTime.of(8, 0)
            val endTime = DateTimeUtils.parseTime(endTimeText) ?: LocalTime.of(9, 40)

            val status = when {
                now.isAfter(endTime) -> CourseTimeStatus.FINISHED
                !now.isBefore(startTime) && !now.isAfter(endTime) -> CourseTimeStatus.ONGOING
                else -> CourseTimeStatus.UPCOMING
            }

            val isNext = if (!foundNext && status == CourseTimeStatus.UPCOMING) {
                foundNext = true
                true
            } else {
                false
            }

            val todayItem = TodayCourseItem(
                item = item,
                startTime = startTime,
                endTime = endTime,
                startTimeText = startTimeText,
                endTimeText = endTimeText,
                status = status,
                isNext = isNext
            )
            todayItems.add(todayItem)
            if (isNext) {
                nextItem = todayItem
            }
        }

        // If a course is ongoing and there is no upcoming course, keep nextCourse as null (ongoing is highlighted separately)
        return TodayScheduleResult(
            date = today,
            weekStatus = weekStatus,
            items = todayItems,
            nextCourse = nextItem
        )
    }
}
