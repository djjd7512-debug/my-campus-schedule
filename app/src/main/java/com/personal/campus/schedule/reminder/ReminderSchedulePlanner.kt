package com.personal.campus.schedule.reminder

import com.personal.campus.schedule.data.local.entity.CourseEntity
import com.personal.campus.schedule.data.local.entity.CourseOverrideEntity
import com.personal.campus.schedule.data.local.entity.CourseSessionEntity
import com.personal.campus.schedule.data.local.entity.SemesterEntity
import com.personal.campus.schedule.data.local.entity.TimeSlotEntity
import com.personal.campus.schedule.domain.model.TodayCourseItem
import com.personal.campus.schedule.domain.usecase.PersonalCalendarEvent
import com.personal.campus.schedule.domain.usecase.ResolveTodayScheduleUseCase
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

data class PlannedPreClassAlarm(
    val date: LocalDate,
    val course: TodayCourseItem,
    val triggerEpochMillis: Long,
    val dedupKey: String,
    /** All simultaneous courses sharing the same start time so none are missed! */
    val simultaneousCourses: List<TodayCourseItem> = listOf(course),
    /** True when a class was added/rescheduled inside the lead window before it starts. */
    val isNearClassCatchUp: Boolean = false
)

data class PlannedPersonalEventAlarm(
    val event: PersonalCalendarEvent,
    val triggerEpochMillis: Long,
    val dedupKey: String
)

/**
 * Pure-Kotlin reminder planning, quiet-hours checking, and deduplication/staleness guard.
 * Zero Android dependencies so every scheduling edge case is 100% JVM unit-testable.
 */
object ReminderSchedulePlanner {

    const val STALE_THRESHOLD_MILLIS = 45 * 60_000L

    /**
     * Checks whether [minuteOfDay] (0..1439) falls inside a user's quiet hours window,
     * correctly handling both same-day windows (e.g. 13:00–14:30) and cross-midnight windows
     * (e.g. 23:00–07:00).
     */
    fun isWithinQuietHours(
        minuteOfDay: Int,
        quietHoursEnabled: Boolean,
        startMinute: Int,
        endMinute: Int
    ): Boolean {
        if (!quietHoursEnabled || startMinute == endMinute) return false
        return if (startMinute < endMinute) {
            minuteOfDay in startMinute until endMinute
        } else {
            // Cross-midnight (e.g., 23:00 .. 07:00)
            minuteOfDay >= startMinute || minuteOfDay < endMinute
        }
    }

    /**
     * Guards against duplicate firing and stale delayed alarms (e.g. after long Doze/power-off).
     */
    fun shouldDeliverReminder(
        scheduledTriggerMillis: Long,
        nowMillis: Long,
        dedupKey: String,
        lastDeliveredKey: String?
    ): Boolean {
        if (dedupKey.isNotBlank() && dedupKey == lastDeliveredKey) return false
        if (scheduledTriggerMillis > 0L && (nowMillis - scheduledTriggerMillis) > STALE_THRESHOLD_MILLIS) {
            return false
        }
        return true
    }

    /**
     * Finds the earliest upcoming pre-class reminder trigger within the next [lookaheadDays] days:
     * - Fully honors single/double weeks, discontinuous weeks, single-week overrides, and deletions.
     * - Groups simultaneous/conflicting courses starting at the same time into [PlannedPreClassAlarm.simultaneousCourses]
     *   so neither class is silently skipped.
     * - Detects classes rescheduled/added inside the lead-time window before class start (as long as not
     *   already delivered via [lastDeliveredDedupKey]) and schedules a near-class catch-up alarm.
     */
    fun findNextPreClassAlarm(
        semester: SemesterEntity,
        courses: List<CourseEntity>,
        sessions: List<CourseSessionEntity>,
        overrides: List<CourseOverrideEntity>,
        timeSlots: List<TimeSlotEntity>,
        leadMinutes: Int,
        nowDateTime: LocalDateTime,
        zoneId: ZoneId = ZoneId.systemDefault(),
        lookaheadDays: Int = 14,
        resolveTodayUseCase: ResolveTodayScheduleUseCase = ResolveTodayScheduleUseCase(),
        lastDeliveredDedupKey: String? = null
    ): PlannedPreClassAlarm? {
        val safeLead = leadMinutes.coerceIn(1, 120)
        val nowMs = nowDateTime.atZone(zoneId).toInstant().toEpochMilli()
        val today = nowDateTime.toLocalDate()

        for (dayOffset in 0L..lookaheadDays.toLong()) {
            val date = today.plusDays(dayOffset)
            val res = resolveTodayUseCase.execute(
                semester = semester,
                courses = courses,
                sessions = sessions,
                overrides = overrides,
                timeSlots = timeSlots,
                today = date,
                now = LocalTime.MIN
            )
            if (res.items.isEmpty()) continue

            // Group simultaneous courses by startTime so conflicting classes at the exact same slot
            // are delivered together rather than silently skipping the second course.
            val groupedByStart = res.items.groupBy { it.startTime }.toSortedMap()
            for ((startTime, group) in groupedByStart) {
                val classStartMs = date.atTime(startTime).atZone(zoneId).toInstant().toEpochMilli()
                val scheduledTriggerMs = classStartMs - safeLead * 60_000L
                val sessionIdsPart = group.map { it.item.sessionId }.sorted().joinToString("+")
                val stableDedupKey = "pre:$date:$startTime:$sessionIdsPart"

                if (scheduledTriggerMs > nowMs + 5_000L) {
                    return PlannedPreClassAlarm(
                        date = date,
                        course = group.first(),
                        triggerEpochMillis = scheduledTriggerMs,
                        dedupKey = stableDedupKey,
                        simultaneousCourses = group,
                        isNearClassCatchUp = false
                    )
                }

                // Near-class reschedule catch-up: class hasn't started yet (> 60s remaining), we are inside
                // the lead window, and this exact group has not been delivered yet!
                if (classStartMs > nowMs + 60_000L && stableDedupKey != lastDeliveredDedupKey) {
                    return PlannedPreClassAlarm(
                        date = date,
                        course = group.first(),
                        triggerEpochMillis = nowMs + 6_000L,
                        dedupKey = stableDedupKey,
                        simultaneousCourses = group,
                        isNearClassCatchUp = true
                    )
                }
            }
        }
        return null
    }

    /**
     * Finds the next timed personal calendar event reminder trigger (skipping all-day & holiday items).
     */
    fun findNextPersonalEventAlarm(
        events: List<PersonalCalendarEvent>,
        leadMinutes: Int,
        nowEpochMillis: Long
    ): PlannedPersonalEventAlarm? {
        val safeLeadMs = leadMinutes.coerceIn(1, 120) * 60_000L
        return events
            .asSequence()
            .filter { !it.allDay && !it.isHolidayCalendar }
            .map { ev ->
                val triggerMs = ev.startEpochMillis - safeLeadMs
                PlannedPersonalEventAlarm(
                    event = ev,
                    triggerEpochMillis = triggerMs,
                    dedupKey = "cal:${ev.eventId}:${ev.startEpochMillis}:$triggerMs"
                )
            }
            .filter { it.triggerEpochMillis > nowEpochMillis + 5_000L }
            .minByOrNull { it.triggerEpochMillis }
    }

    /**
     * Computes the next trigger timestamp for a daily wall-clock alarm (e.g. 21:30 next-day briefing
     * or 08:30 festival greeting).
     */
    fun nextDailyTriggerMillis(
        minuteOfDay: Int,
        nowDateTime: LocalDateTime,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Long {
        val clamped = minuteOfDay.coerceIn(0, 23 * 60 + 59)
        val targetTime = LocalTime.of(clamped / 60, clamped % 60)
        var candidate = nowDateTime.toLocalDate().atTime(targetTime)
        if (!candidate.isAfter(nowDateTime.plusSeconds(10))) {
            candidate = candidate.plusDays(1)
        }
        return candidate.atZone(zoneId).toInstant().toEpochMilli()
    }

    /**
     * Computes today's final class end timestamp (when today has courses that haven't finished yet),
     * or null if today has no remaining classes.
     */
    fun findTodayLastClassEndMillis(
        todayCourses: List<TodayCourseItem>,
        today: LocalDate,
        nowDateTime: LocalDateTime,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Long? {
        if (todayCourses.isEmpty()) return null
        val lastEnd = todayCourses.maxOf { it.endTime }
        val endMs = today.atTime(lastEnd).atZone(zoneId).toInstant().toEpochMilli()
        val nowMs = nowDateTime.atZone(zoneId).toInstant().toEpochMilli()
        return if (endMs > nowMs + 10_000L) endMs else null
    }

    fun formatLocalTime(epochMillis: Long, zoneId: ZoneId = ZoneId.systemDefault()): LocalTime =
        Instant.ofEpochMilli(epochMillis).atZone(zoneId).toLocalTime()
}
