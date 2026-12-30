package com.personal.campus.schedule.data.calendar

import com.personal.campus.schedule.data.local.entity.CalendarEventMappingEntity
import com.personal.campus.schedule.data.local.entity.CourseEntity
import com.personal.campus.schedule.data.local.entity.CourseOverrideEntity
import com.personal.campus.schedule.data.local.entity.CourseSessionEntity
import com.personal.campus.schedule.data.local.entity.SemesterEntity
import com.personal.campus.schedule.data.local.entity.TimeSlotEntity
import com.personal.campus.schedule.domain.usecase.ResolveWeekScheduleUseCase
import com.personal.campus.schedule.domain.usecase.WeekCalculator
import com.personal.campus.schedule.util.DateTimeUtils
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

data class DesiredCourseCalendarEvent(
    val semesterId: Long,
    val sessionId: Long,
    val weekNumber: Int,
    val title: String,
    val location: String,
    val description: String,
    val startEpochMillis: Long,
    val endEpochMillis: Long,
    val fingerprint: String
) {
    val occurrenceKey: Pair<Long, Int> get() = sessionId to weekNumber
}

data class CalendarSyncDiff(
    val toInsert: List<DesiredCourseCalendarEvent>,
    val toUpdate: List<Pair<CalendarEventMappingEntity, DesiredCourseCalendarEvent>>,
    val toDelete: List<CalendarEventMappingEntity>,
    val unchangedCount: Int
)

/**
 * Pure-Kotlin course-to-calendar occurrence expansion and idempotent diff planner.
 * Zero Android dependencies so calendar sync deduplication, update, and deletion logic
 * is 100% JVM unit-testable.
 */
object CourseCalendarSyncPlanner {

    const val APP_EVENT_MARKER = "[由我的课表自动同步]"

    fun buildDesiredOccurrences(
        semester: SemesterEntity,
        courses: List<CourseEntity>,
        sessions: List<CourseSessionEntity>,
        overrides: List<CourseOverrideEntity>,
        timeSlots: List<TimeSlotEntity>,
        zoneId: ZoneId = ZoneId.systemDefault(),
        resolveWeekScheduleUseCase: ResolveWeekScheduleUseCase = ResolveWeekScheduleUseCase()
    ): List<DesiredCourseCalendarEvent> {
        val slotMap = timeSlots.associateBy { it.sectionNumber }
        val totalWeeks = semester.totalWeeks.coerceIn(1, 30)
        val out = ArrayList<DesiredCourseCalendarEvent>()

        for (week in 1..totalWeeks) {
            val resolved = resolveWeekScheduleUseCase.execute(
                targetWeek = week,
                courses = courses,
                sessions = sessions,
                overrides = overrides,
                includeNonCurrentWeek = false
            )
            for (item in resolved) {
                val date: LocalDate = WeekCalculator.dateFor(semester.startDate, week, item.dayOfWeek)
                val startSlot = slotMap[item.startSection]
                val endSlot = slotMap[item.endSection]
                val defaultStart = DateTimeUtils.defaultTimeSlots.getOrNull(item.startSection - 1)?.first ?: "08:20"
                val defaultEnd = DateTimeUtils.defaultTimeSlots.getOrNull(item.endSection - 1)?.second ?: "10:00"
                val startTime = DateTimeUtils.parseTime(startSlot?.startTime ?: defaultStart) ?: LocalTime.of(8, 20)
                val endTime = DateTimeUtils.parseTime(endSlot?.endTime ?: defaultEnd) ?: LocalTime.of(10, 0)

                val startMs = date.atTime(startTime).atZone(zoneId).toInstant().toEpochMilli()
                val endMs = date.atTime(endTime).atZone(zoneId).toInstant().toEpochMilli()
                if (endMs <= startMs) continue

                val desc = buildString {
                    append("第 $week 周 · 第 ${item.startSection}-${item.endSection} 节")
                    if (item.teacher.isNotBlank()) append("\n教师：${item.teacher}")
                    if (item.note.isNotBlank()) append("\n备注：${item.note}")
                    append("\n$APP_EVENT_MARKER")
                }

                val fingerprint = "${item.name}|${item.location}|$startMs|$endMs|${item.teacher}|${item.note}"
                out.add(
                    DesiredCourseCalendarEvent(
                        semesterId = semester.id,
                        sessionId = item.sessionId,
                        weekNumber = week,
                        title = item.name,
                        location = item.location,
                        description = desc,
                        startEpochMillis = startMs,
                        endEpochMillis = endMs,
                        fingerprint = fingerprint
                    )
                )
            }
        }
        return out
    }

    /**
     * Computes exact insert / update / delete plan against [existingMappings] for [targetCalendarId].
     * Switching target calendar automatically migrates only this app's mapped events without duplicating.
     */
    fun computeSyncDiff(
        desired: List<DesiredCourseCalendarEvent>,
        existingMappings: List<CalendarEventMappingEntity>,
        targetCalendarId: Long
    ): CalendarSyncDiff {
        val existingByKey = existingMappings.associateBy { it.sessionId to it.weekNumber }
        val desiredKeys = desired.map { it.occurrenceKey }.toHashSet()

        val toInsert = ArrayList<DesiredCourseCalendarEvent>()
        val toUpdate = ArrayList<Pair<CalendarEventMappingEntity, DesiredCourseCalendarEvent>>()
        val toDelete = ArrayList<CalendarEventMappingEntity>()
        var unchanged = 0

        // Any mapping no longer present in desired occurrences -> delete ONLY this app's mapped event
        for (mapping in existingMappings) {
            val key = mapping.sessionId to mapping.weekNumber
            if (key !in desiredKeys) {
                toDelete.add(mapping)
            } else if (mapping.calendarId != targetCalendarId) {
                // Target calendar changed -> delete old app event on old calendar and re-insert on new target
                toDelete.add(mapping)
            }
        }

        for (occ in desired) {
            val existing = existingByKey[occ.occurrenceKey]
            when {
                existing == null || existing.calendarId != targetCalendarId -> {
                    toInsert.add(occ)
                }
                existing.fingerprint != occ.fingerprint -> {
                    toUpdate.add(existing to occ)
                }
                else -> {
                    unchanged++
                }
            }
        }

        return CalendarSyncDiff(
            toInsert = toInsert,
            toUpdate = toUpdate,
            toDelete = toDelete,
            unchangedCount = unchanged
        )
    }
}
