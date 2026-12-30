package com.personal.campus.schedule.domain.usecase

import com.personal.campus.schedule.data.local.entity.CourseEntity
import com.personal.campus.schedule.data.local.entity.CourseOverrideEntity
import com.personal.campus.schedule.data.local.entity.CourseSessionEntity
import com.personal.campus.schedule.data.local.entity.SemesterEntity
import com.personal.campus.schedule.data.local.entity.TimeSlotEntity
import com.personal.campus.schedule.domain.calendar.ChineseLunarCalendar
import com.personal.campus.schedule.domain.calendar.FestivalCatalog
import com.personal.campus.schedule.domain.calendar.FestivalItem
import com.personal.campus.schedule.domain.calendar.LunarDate
import com.personal.campus.schedule.domain.model.CourseTimeStatus
import com.personal.campus.schedule.domain.model.TodayCourseItem
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class PersonalCalendarEvent(
    val eventId: Long,
    val calendarId: Long,
    val calendarName: String,
    val accountName: String,
    val title: String,
    val location: String = "",
    val description: String = "",
    val startEpochMillis: Long,
    val endEpochMillis: Long,
    val allDay: Boolean = false,
    val colorInt: Int = 0,
    val isRecurring: Boolean = false,
    val isMultiDay: Boolean = false,
    val isHolidayCalendar: Boolean = false
)

data class ResolvedPersonalEvent(
    val event: PersonalCalendarEvent,
    val displayStartTime: LocalTime,
    val displayEndTime: LocalTime,
    val timeRangeText: String,
    val status: CourseTimeStatus,
    val hasCourseConflict: Boolean = false
)

data class AgendaConflict(
    val course: TodayCourseItem,
    val personalEvent: ResolvedPersonalEvent,
    val overlapStart: LocalTime,
    val overlapEnd: LocalTime
)

sealed class UnifiedAgendaEntry {
    abstract val sortMinuteOfDay: Int
    abstract val stableKey: String

    data class CourseEntry(
        val course: TodayCourseItem,
        val hasPersonalConflict: Boolean
    ) : UnifiedAgendaEntry() {
        override val sortMinuteOfDay: Int
            get() = course.startTime.hour * 60 + course.startTime.minute
        override val stableKey: String
            get() = "course-${course.item.sessionId}-${course.item.startSection}"
    }

    data class PersonalEventEntry(
        val resolved: ResolvedPersonalEvent
    ) : UnifiedAgendaEntry() {
        override val sortMinuteOfDay: Int
            get() = if (resolved.event.allDay) -1 else (resolved.displayStartTime.hour * 60 + resolved.displayStartTime.minute)
        override val stableKey: String
            get() = "cal-${resolved.event.eventId}-${resolved.event.startEpochMillis}"
    }
}

data class DailyAgendaResult(
    val date: LocalDate,
    val lunarDate: LunarDate?,
    val weekStatus: WeekStatus,
    val courses: List<TodayCourseItem>,
    val nextCourse: TodayCourseItem?,
    val allDayEvents: List<ResolvedPersonalEvent>,
    val timedPersonalEvents: List<ResolvedPersonalEvent>,
    val timeline: List<UnifiedAgendaEntry>,
    val conflicts: List<AgendaConflict>,
    val festivals: List<FestivalItem>
) {
    val hasConfirmedHolidayOff: Boolean
        get() = festivals.any { it.isConfirmedHolidayOff } && !festivals.any { it.isMakeupWorkday }

    val hasMakeupWorkday: Boolean
        get() = festivals.any { it.isMakeupWorkday }

    val totalPersonalEventCount: Int
        get() = allDayEvents.size + timedPersonalEvents.size
}

/**
 * Pure-Kotlin use case combining courses, system-calendar personal events (normal, all-day,
 * recurring instances, multi-day), time-overlap conflict detection, lunar calendar, and
 * deduplicated Chinese/international festivals + 24 solar terms for any target [LocalDate].
 */
class ResolveDailyAgendaUseCase(
    private val resolveTodayScheduleUseCase: ResolveTodayScheduleUseCase = ResolveTodayScheduleUseCase()
) {

    private val hhmm = DateTimeFormatter.ofPattern("HH:mm")

    fun execute(
        semester: SemesterEntity,
        courses: List<CourseEntity>,
        sessions: List<CourseSessionEntity>,
        overrides: List<CourseOverrideEntity>,
        timeSlots: List<TimeSlotEntity>,
        personalEventsOnDate: List<PersonalCalendarEvent>,
        targetDate: LocalDate,
        realToday: LocalDate = LocalDate.now(),
        realNow: LocalTime = LocalTime.now(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        includeChineseFestivals: Boolean = true,
        includeInternationalFestivals: Boolean = true,
        includeSolarTerms: Boolean = true
    ): DailyAgendaResult {
        val referenceNow = when {
            targetDate.isBefore(realToday) -> LocalTime.of(23, 59, 59)
            targetDate.isAfter(realToday) -> LocalTime.of(0, 0)
            else -> realNow
        }

        val courseResult = resolveTodayScheduleUseCase.execute(
            semester = semester,
            courses = courses,
            sessions = sessions,
            overrides = overrides,
            timeSlots = timeSlots,
            today = targetDate,
            now = referenceNow
        )

        // Separate holiday-subscription calendar events from user personal events
        val systemHolidayTitles = ArrayList<String>()
        val regularEvents = ArrayList<PersonalCalendarEvent>()
        for (ev in personalEventsOnDate) {
            if (ev.isHolidayCalendar) {
                systemHolidayTitles.add(ev.title)
            } else {
                regularEvents.add(ev)
            }
        }

        val festivals = FestivalCatalog.mergeWithSystemCalendarHolidays(
            date = targetDate,
            systemHolidayTitles = systemHolidayTitles,
            includeChinese = includeChineseFestivals,
            includeInternational = includeInternationalFestivals,
            includeSolarTerms = includeSolarTerms
        )

        val dayStartMs = targetDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val dayEndMs = targetDate.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()

        val allDayList = ArrayList<ResolvedPersonalEvent>()
        val timedList = ArrayList<ResolvedPersonalEvent>()

        for (ev in regularEvents) {
            if (ev.allDay) {
                val status = when {
                    targetDate.isBefore(realToday) -> CourseTimeStatus.FINISHED
                    targetDate.isAfter(realToday) -> CourseTimeStatus.UPCOMING
                    else -> CourseTimeStatus.ONGOING
                }
                allDayList.add(
                    ResolvedPersonalEvent(
                        event = ev,
                        displayStartTime = LocalTime.MIDNIGHT,
                        displayEndTime = LocalTime.of(23, 59),
                        timeRangeText = if (ev.isMultiDay) "跨日 · 全天" else "全天",
                        status = status,
                        hasCourseConflict = false
                    )
                )
            } else {
                val clippedStartMs = maxOf(ev.startEpochMillis, dayStartMs)
                val rawEndMs = if (ev.endEpochMillis > ev.startEpochMillis) ev.endEpochMillis else ev.startEpochMillis + 30 * 60_000L
                val clippedEndMs = minOf(rawEndMs, dayEndMs - 1_000L)
                if (clippedEndMs < clippedStartMs) continue

                val startLocal = Instant.ofEpochMilli(clippedStartMs).atZone(zoneId).toLocalTime()
                val endLocal = Instant.ofEpochMilli(clippedEndMs).atZone(zoneId).toLocalTime()

                val status = when {
                    targetDate.isBefore(realToday) -> CourseTimeStatus.FINISHED
                    targetDate.isAfter(realToday) -> CourseTimeStatus.UPCOMING
                    realNow.isAfter(endLocal) -> CourseTimeStatus.FINISHED
                    !realNow.isBefore(startLocal) && !realNow.isAfter(endLocal) -> CourseTimeStatus.ONGOING
                    else -> CourseTimeStatus.UPCOMING
                }

                val prefix = if (ev.isMultiDay) "跨日 " else ""
                timedList.add(
                    ResolvedPersonalEvent(
                        event = ev,
                        displayStartTime = startLocal,
                        displayEndTime = endLocal,
                        timeRangeText = "$prefix${startLocal.format(hhmm)}–${endLocal.format(hhmm)}",
                        status = status,
                        hasCourseConflict = false
                    )
                )
            }
        }

        // Detect exact time conflicts between timed courses and timed personal events
        val conflicts = ArrayList<AgendaConflict>()
        val conflictingCourseKeys = HashSet<String>()
        val conflictingEventIds = HashSet<Long>()

        for (c in courseResult.items) {
            for (pe in timedList) {
                val overlapStart = maxOf(c.startTime, pe.displayStartTime)
                val overlapEnd = minOf(c.endTime, pe.displayEndTime)
                if (overlapStart.isBefore(overlapEnd)) {
                    conflicts.add(
                        AgendaConflict(
                            course = c,
                            personalEvent = pe.copy(hasCourseConflict = true),
                            overlapStart = overlapStart,
                            overlapEnd = overlapEnd
                        )
                    )
                    conflictingCourseKeys.add("${c.item.sessionId}-${c.item.startSection}")
                    conflictingEventIds.add(pe.event.eventId)
                }
            }
        }

        val annotatedTimed = timedList
            .map { pe -> pe.copy(hasCourseConflict = pe.event.eventId in conflictingEventIds) }
            .sortedWith(compareBy({ it.displayStartTime }, { it.displayEndTime }, { it.event.title }))

        val timeline = ArrayList<UnifiedAgendaEntry>(courseResult.items.size + annotatedTimed.size)
        for (c in courseResult.items) {
            val hasConflict = "${c.item.sessionId}-${c.item.startSection}" in conflictingCourseKeys
            timeline.add(UnifiedAgendaEntry.CourseEntry(c, hasConflict))
        }
        for (pe in annotatedTimed) {
            timeline.add(UnifiedAgendaEntry.PersonalEventEntry(pe))
        }
        timeline.sortWith(compareBy<UnifiedAgendaEntry> { it.sortMinuteOfDay }.thenBy { it.stableKey })

        return DailyAgendaResult(
            date = targetDate,
            lunarDate = ChineseLunarCalendar.toLunar(targetDate),
            weekStatus = courseResult.weekStatus,
            courses = courseResult.items,
            nextCourse = if (targetDate == realToday) courseResult.nextCourse else null,
            allDayEvents = allDayList.sortedBy { it.event.title },
            timedPersonalEvents = annotatedTimed,
            timeline = timeline,
            conflicts = conflicts,
            festivals = festivals
        )
    }
}
