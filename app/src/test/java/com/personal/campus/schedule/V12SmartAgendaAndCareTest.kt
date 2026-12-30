package com.personal.campus.schedule

import com.personal.campus.schedule.data.calendar.CourseCalendarSyncPlanner
import com.personal.campus.schedule.data.local.entity.CalendarEventMappingEntity
import com.personal.campus.schedule.data.local.entity.CourseEntity
import com.personal.campus.schedule.data.local.entity.CourseOverrideEntity
import com.personal.campus.schedule.data.local.entity.CourseSessionEntity
import com.personal.campus.schedule.data.local.entity.OverrideOperation
import com.personal.campus.schedule.data.local.entity.SemesterEntity
import com.personal.campus.schedule.data.local.entity.SessionSource
import com.personal.campus.schedule.data.local.entity.TimeSlotEntity
import com.personal.campus.schedule.domain.calendar.ChineseLunarCalendar
import com.personal.campus.schedule.domain.calendar.FestivalCatalog
import com.personal.campus.schedule.domain.calendar.FestivalCategory
import com.personal.campus.schedule.domain.calendar.FestivalSource
import com.personal.campus.schedule.domain.care.CareMessageEngine
import com.personal.campus.schedule.domain.care.CareScenario
import com.personal.campus.schedule.domain.model.OverridePayload
import com.personal.campus.schedule.domain.usecase.PersonalCalendarEvent
import com.personal.campus.schedule.domain.usecase.ResolveDailyAgendaUseCase
import com.personal.campus.schedule.reminder.ReminderSchedulePlanner
import com.personal.campus.schedule.util.WeekMaskUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class V12SmartAgendaAndCareTest {

    private val defaultSlots = listOf(
        TimeSlotEntity(1, 1, 1, "08:20", "09:05"),
        TimeSlotEntity(2, 1, 2, "09:15", "10:00"),
        TimeSlotEntity(3, 1, 3, "10:20", "11:05"),
        TimeSlotEntity(4, 1, 4, "11:15", "12:00"),
        TimeSlotEntity(5, 1, 5, "14:00", "14:45"),
        TimeSlotEntity(6, 1, 6, "14:55", "15:40"),
        TimeSlotEntity(7, 1, 7, "16:00", "16:45"),
        TimeSlotEntity(8, 1, 8, "16:55", "17:40")
    )

    private val sampleSemester = SemesterEntity(
        id = 1L,
        name = "2026-2027学年第1学期",
        startDate = "2026-09-07", // Monday of Week 1
        totalWeeks = 18,
        isActive = true
    )

    @Test
    fun chineseLunarCalendarConvertsMultiYearDatesLeapMonthsAndRoundTripsAccurately() {
        // Spring Festivals across 2025..2030
        val expectedSpringFestivals = mapOf(
            2025 to LocalDate.of(2025, 1, 29),
            2026 to LocalDate.of(2026, 2, 17),
            2027 to LocalDate.of(2027, 2, 6),
            2028 to LocalDate.of(2028, 1, 26),
            2029 to LocalDate.of(2029, 2, 13),
            2030 to LocalDate.of(2030, 2, 3)
        )
        for ((year, date) in expectedSpringFestivals) {
            val lunar = ChineseLunarCalendar.toLunar(date)
            assertNotNull("Expected lunar date for $date", lunar)
            assertEquals("Lunar year for $date", year, lunar!!.lunarYear)
            assertEquals("Lunar month for $date", 1, lunar.lunarMonth)
            assertEquals("Lunar day for $date", 1, lunar.lunarDay)
            assertFalse(lunar.isLeapMonth)
            assertEquals("Round-trip Gregorian for $year", date, ChineseLunarCalendar.toGregorian(year, 1, 1))

            // Previous day must be Lunar New Year's Eve (除夕) of year - 1
            val eve = ChineseLunarCalendar.toLunar(date.minusDays(1))!!
            assertEquals(year - 1, eve.lunarYear)
            assertTrue("Expected 除夕 on ${date.minusDays(1)}", eve.isLunarNewYearsEve)
        }

        // Cross-year lunar date: 2026-01-15 belongs to lunar year 2025
        val crossYear = ChineseLunarCalendar.toLunar(LocalDate.of(2026, 1, 15))!!
        assertEquals(2025, crossYear.lunarYear)
        assertEquals(11, crossYear.lunarMonth)

        // Gregorian leap day 2024-02-29
        val leapDay = ChineseLunarCalendar.toLunar(LocalDate.of(2024, 2, 29))!!
        assertEquals(2024, leapDay.lunarYear)
        assertEquals(1, leapDay.lunarMonth)
        assertEquals(20, leapDay.lunarDay)

        // Lunar leap months: 2025 has 闰六月 (6), 2028 has 闰五月 (5)
        assertEquals(6, ChineseLunarCalendar.leapMonthOf(2025))
        assertEquals(5, ChineseLunarCalendar.leapMonthOf(2028))

        val leapMidMonth = ChineseLunarCalendar.toGregorian(2028, 5, 5, isLeapMonth = true)
        assertNotNull(leapMidMonth)
        val parsedLeap = ChineseLunarCalendar.toLunar(leapMidMonth!!)!!
        assertTrue(parsedLeap.isLeapMonth)
        assertEquals(5, parsedLeap.lunarMonth)
        assertEquals(5, parsedLeap.lunarDay)
        // Leap 5/5 must NOT falsely emit Dragon Boat Festival (端午节)
        val leapFestivals = FestivalCatalog.resolveBuiltInForDate(leapMidMonth)
        assertTrue(leapFestivals.none { it.name == "端午节" })

        // Verify Dragon Boat & Mid-Autumn in 2026 and 2027
        assertTrue(FestivalCatalog.resolveBuiltInForDate(LocalDate.of(2026, 6, 19)).any { it.name == "端午节" })
        assertTrue(FestivalCatalog.resolveBuiltInForDate(LocalDate.of(2026, 9, 25)).any { it.name == "中秋节" })
        assertTrue(FestivalCatalog.resolveBuiltInForDate(LocalDate.of(2027, 6, 9)).any { it.name == "端午节" })
        assertTrue(FestivalCatalog.resolveBuiltInForDate(LocalDate.of(2027, 9, 15)).any { it.name == "中秋节" })
    }

    @Test
    fun solarTermsMovingHolidaysSystemMergeAndSolemnToneWorkCorrectly() {
        // Complete 24 solar terms across 2026..2028
        for (year in 2026..2028) {
            val terms = ChineseLunarCalendar.solarTermsInYear(year)
            assertEquals(24, terms.size)
            assertEquals(24, terms.map { it.second }.distinct().size)
            assertTrue("Terms must be strictly chronological in $year", terms.zipWithNext().all { (a, b) -> a.first.isBefore(b.first) })
        }
        assertEquals("清明", ChineseLunarCalendar.solarTermOn(LocalDate.of(2026, 4, 5)))
        assertEquals("清明", ChineseLunarCalendar.solarTermOn(LocalDate.of(2027, 4, 5)))
        // Qingming should emit 清明节 (solemn) without duplicating 清明 solar term
        val qmItems = FestivalCatalog.resolveBuiltInForDate(LocalDate.of(2026, 4, 5))
        assertEquals(1, qmItems.size)
        assertEquals("清明节", qmItems[0].name)
        assertTrue(qmItems[0].isSolemn)

        // Moving international holidays
        assertEquals(LocalDate.of(2026, 5, 10), FestivalCatalog.mothersDay(2026))
        assertEquals(LocalDate.of(2027, 5, 9), FestivalCatalog.mothersDay(2027))
        assertEquals(LocalDate.of(2026, 6, 21), FestivalCatalog.fathersDay(2026))
        assertEquals(LocalDate.of(2027, 6, 20), FestivalCatalog.fathersDay(2027))
        assertTrue(FestivalCatalog.resolveBuiltInForDate(LocalDate.of(2026, 5, 10)).any { it.name == "母亲节" })
        assertTrue(FestivalCatalog.resolveBuiltInForDate(LocalDate.of(2026, 12, 24)).any { it.name == "平安夜" })
        assertTrue(FestivalCatalog.resolveBuiltInForDate(LocalDate.of(2026, 12, 25)).any { it.name == "圣诞节" })

        // System holiday merge deduplicates overlapping Spring Festival and captures confirmed off flag
        val mergedHoliday = FestivalCatalog.mergeWithSystemCalendarHolidays(
            date = LocalDate.of(2026, 2, 17),
            systemHolidayTitles = listOf("春节（休）")
        )
        assertEquals(1, mergedHoliday.count { it.name == "春节" })
        val spring = mergedHoliday.first { it.name == "春节" }
        assertTrue(spring.isConfirmedHolidayOff)
        assertFalse(spring.isMakeupWorkday)
        assertEquals(FestivalSource.SYSTEM_CALENDAR, spring.source)

        // Makeup workday ("补班") must NOT be treated as confirmed off
        val mergedMakeup = FestivalCatalog.mergeWithSystemCalendarHolidays(
            date = LocalDate.of(2026, 9, 20),
            systemHolidayTitles = listOf("中秋节补班（班）")
        )
        assertTrue(mergedMakeup.any { it.isMakeupWorkday && !it.isConfirmedHolidayOff })

        // Solemn memorial day tone must strictly be respectful, never celebratory
        val dec13 = FestivalCatalog.resolveBuiltInForDate(LocalDate.of(2026, 12, 13))
        val memorial = dec13.first { it.name == "国家公祭日" }
        assertEquals(FestivalCategory.SOLEMN_MEMORIAL, memorial.category)
        assertTrue(memorial.isSolemn)
        val solemnMsg = CareMessageEngine.festivalMessage(memorial, LocalDate.of(2026, 12, 13), careEnabled = true)
        assertFalse("Solemn memorial must never say 快乐", solemnMsg.body.contains("快乐"))
        assertFalse("Solemn memorial must never say 开心", solemnMsg.body.contains("开心"))
        assertTrue("Solemn memorial must mention 铭记", solemnMsg.body.contains("铭记"))
    }

    @Test
    fun oddEvenWeeksOverridesAndMakeupClassesDriveNextDayBriefingAccurately() {
        val mathCourse = CourseEntity(id = 1L, semesterId = 1L, name = "高等数学", teacher = "张老师")
        val labCourse = CourseEntity(id = 2L, semesterId = 1L, name = "大学物理实验", teacher = "李老师")

        // Odd-week Monday 1-2 (early 8 at 08:20)
        val oddMondaySession = CourseSessionEntity(
            id = 10L, courseId = 1L, dayOfWeek = 1, startSection = 1, endSection = 2,
            location = "7-北303", weekMask = WeekMaskUtils.parseExpression("1-15周(单)"), source = SessionSource.IMPORTED
        )
        // Saturday makeup class ONLY in Week 2 (2026-09-19)
        val satMakeupSession = CourseSessionEntity(
            id = 11L, courseId = 2L, dayOfWeek = 6, startSection = 3, endSection = 4,
            location = "实验楼A301", weekMask = WeekMaskUtils.fromWeeks(listOf(2)), source = SessionSource.MANUAL
        )

        val uc = ResolveDailyAgendaUseCase()

        // 1. Sunday of Week 1 (2026-09-13) -> Monday of Week 2 (2026-09-14) is EVEN week -> oddMondaySession must NOT appear!
        val sunW1 = uc.execute(sampleSemester, listOf(mathCourse, labCourse), listOf(oddMondaySession, satMakeupSession), emptyList(), defaultSlots, emptyList(), LocalDate.of(2026, 9, 13))
        val monW2 = uc.execute(sampleSemester, listOf(mathCourse, labCourse), listOf(oddMondaySession, satMakeupSession), emptyList(), defaultSlots, emptyList(), LocalDate.of(2026, 9, 14))
        assertTrue(monW2.courses.isEmpty())
        val evenWeekMsg = CareMessageEngine.buildNextDayBriefing(sunW1, monW2, careEnabled = true)
        assertEquals(CareScenario.NO_CLASS_TOMORROW, evenWeekMsg.scenario)

        // 2. Friday of Week 2 (2026-09-18) -> Saturday of Week 2 (2026-09-19) HAS makeup class -> MUST NOT claim weekend rest!
        val friW2 = uc.execute(sampleSemester, listOf(mathCourse, labCourse), listOf(oddMondaySession, satMakeupSession), emptyList(), defaultSlots, emptyList(), LocalDate.of(2026, 9, 18))
        val satW2 = uc.execute(sampleSemester, listOf(mathCourse, labCourse), listOf(oddMondaySession, satMakeupSession), emptyList(), defaultSlots, emptyList(), LocalDate.of(2026, 9, 19))
        assertEquals(1, satW2.courses.size)
        val makeupMsg = CareMessageEngine.buildNextDayBriefing(friW2, satW2, careEnabled = true)
        assertTrue("Saturday with makeup class must mention class name", makeupMsg.body.contains("大学物理实验"))
        assertFalse("Must NOT claim weekend rest when makeup class exists", makeupMsg.scenario == CareScenario.WEEKEND_REST)

        // 3. Sunday of Week 2 (2026-09-20) -> Monday of Week 3 (2026-09-21, ODD week) has early-8 Math -> EARLY_EIGHT!
        val sunW2 = uc.execute(sampleSemester, listOf(mathCourse, labCourse), listOf(oddMondaySession, satMakeupSession), emptyList(), defaultSlots, emptyList(), LocalDate.of(2026, 9, 20))
        val monW3 = uc.execute(sampleSemester, listOf(mathCourse, labCourse), listOf(oddMondaySession, satMakeupSession), emptyList(), defaultSlots, emptyList(), LocalDate.of(2026, 9, 21))
        val early8Msg = CareMessageEngine.buildNextDayBriefing(sunW2, monW3, careEnabled = true)
        assertEquals(CareScenario.EARLY_EIGHT, early8Msg.scenario)
        assertTrue(early8Msg.body.contains("高等数学"))
        assertTrue(early8Msg.body.contains("08:20"))

        // 4. Single-week DELETE override on Week 3 Monday -> cancels early-8 class cleanly!
        val deleteW3 = CourseOverrideEntity(
            id = 1L, targetSessionId = 10L, targetWeek = 3, operation = OverrideOperation.DELETE
        )
        val monW3Cancelled = uc.execute(sampleSemester, listOf(mathCourse, labCourse), listOf(oddMondaySession, satMakeupSession), listOf(deleteW3), defaultSlots, emptyList(), LocalDate.of(2026, 9, 21))
        assertTrue(monW3Cancelled.courses.isEmpty())
        val cancelledMsg = CareMessageEngine.buildNextDayBriefing(sunW2, monW3Cancelled, careEnabled = true)
        assertEquals(CareScenario.NO_CLASS_TOMORROW, cancelledMsg.scenario)
    }

    @Test
    fun agendaConflictDetectionAndPersonalEventsWorkAccurately() {
        val zone = ZoneId.of("Asia/Shanghai")
        val targetDate = LocalDate.of(2026, 9, 7) // Week 1 Monday
        val course = CourseEntity(id = 1L, semesterId = 1L, name = "高等数学", teacher = "张老师")
        val session = CourseSessionEntity(
            id = 10L, courseId = 1L, dayOfWeek = 1, startSection = 1, endSection = 2,
            location = "7-北303", weekMask = WeekMaskUtils.fromRange(1, 16), source = SessionSource.IMPORTED
        )

        val overlapEvent = PersonalCalendarEvent(
            eventId = 1001L,
            calendarId = 5L,
            calendarName = "个人日历",
            accountName = "local",
            title = "社团面试",
            location = "学生活动中心",
            startEpochMillis = targetDate.atTime(9, 30).atZone(zone).toInstant().toEpochMilli(),
            endEpochMillis = targetDate.atTime(10, 30).atZone(zone).toInstant().toEpochMilli(),
            allDay = false
        )
        val nonOverlapEvent = PersonalCalendarEvent(
            eventId = 1002L,
            calendarId = 5L,
            calendarName = "个人日历",
            accountName = "local",
            title = "图书馆自习",
            startEpochMillis = targetDate.atTime(10, 0).atZone(zone).toInstant().toEpochMilli(),
            endEpochMillis = targetDate.atTime(11, 30).atZone(zone).toInstant().toEpochMilli(),
            allDay = false
        )
        val allDayEvent = PersonalCalendarEvent(
            eventId = 1003L,
            calendarId = 5L,
            calendarName = "个人日历",
            accountName = "local",
            title = "社团招新周",
            startEpochMillis = targetDate.atStartOfDay(zone).toInstant().toEpochMilli(),
            endEpochMillis = targetDate.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
            allDay = true
        )

        val agenda = ResolveDailyAgendaUseCase().execute(
            semester = sampleSemester,
            courses = listOf(course),
            sessions = listOf(session),
            overrides = emptyList(),
            timeSlots = defaultSlots,
            personalEventsOnDate = listOf(overlapEvent, nonOverlapEvent, allDayEvent),
            targetDate = targetDate,
            realToday = targetDate,
            realNow = LocalTime.of(8, 0),
            zoneId = zone
        )

        assertEquals(1, agenda.allDayEvents.size)
        assertEquals(2, agenda.timedPersonalEvents.size)
        assertEquals(3, agenda.timeline.size) // 1 course + 2 timed personal events sorted chronologically
        assertEquals(1, agenda.conflicts.size)
        assertEquals("社团面试", agenda.conflicts[0].personalEvent.event.title)
        assertEquals(LocalTime.of(9, 30), agenda.conflicts[0].overlapStart)
        assertEquals(LocalTime.of(10, 0), agenda.conflicts[0].overlapEnd)
    }

    @Test
    fun calendarSyncPlannerDeduplicatesUpdatesDeletesAndMigratesTargetsCleanly() {
        val zone = ZoneId.of("Asia/Shanghai")
        val course = CourseEntity(id = 1L, semesterId = 1L, name = "线性代数", teacher = "王老师")
        val session = CourseSessionEntity(
            id = 20L, courseId = 1L, dayOfWeek = 2, startSection = 1, endSection = 2,
            location = "4-北105", weekMask = WeekMaskUtils.fromWeeks(listOf(1, 2)), source = SessionSource.IMPORTED
        )

        val desired1 = CourseCalendarSyncPlanner.buildDesiredOccurrences(
            semester = sampleSemester,
            courses = listOf(course),
            sessions = listOf(session),
            overrides = emptyList(),
            timeSlots = defaultSlots,
            zoneId = zone
        )
        assertEquals(2, desired1.size)

        // 1. Initial sync -> 2 inserts
        val diffInitial = CourseCalendarSyncPlanner.computeSyncDiff(desired1, emptyList(), targetCalendarId = 99L)
        assertEquals(2, diffInitial.toInsert.size)
        assertEquals(0, diffInitial.toUpdate.size)
        assertEquals(0, diffInitial.toDelete.size)

        // Simulate saved mappings
        val mappings = desired1.mapIndexed { idx, occ ->
            CalendarEventMappingEntity(
                id = idx + 1L, semesterId = 1L, sessionId = occ.sessionId,
                weekNumber = occ.weekNumber, calendarId = 99L,
                systemEventId = 5000L + idx, fingerprint = occ.fingerprint
            )
        }

        // 2. Re-sync unchanged -> 0 inserts, 0 updates, 0 deletes, 2 unchanged (zero duplicates!)
        val diffIdempotent = CourseCalendarSyncPlanner.computeSyncDiff(desired1, mappings, targetCalendarId = 99L)
        assertEquals(0, diffIdempotent.toInsert.size)
        assertEquals(0, diffIdempotent.toUpdate.size)
        assertEquals(0, diffIdempotent.toDelete.size)
        assertEquals(2, diffIdempotent.unchangedCount)

        // 3. Single-week room edit on Week 1 + single-week delete on Week 2 -> 1 update + 1 delete!
        val overrides = listOf(
            CourseOverrideEntity(
                id = 1L, targetSessionId = 20L, targetWeek = 1,
                operation = OverrideOperation.MODIFY,
                updatedData = OverridePayload(location = "7-南402").toJson()
            ),
            CourseOverrideEntity(
                id = 2L, targetSessionId = 20L, targetWeek = 2,
                operation = OverrideOperation.DELETE
            )
        )
        val desiredAfterEdit = CourseCalendarSyncPlanner.buildDesiredOccurrences(
            semester = sampleSemester,
            courses = listOf(course),
            sessions = listOf(session),
            overrides = overrides,
            timeSlots = defaultSlots,
            zoneId = zone
        )
        val diffAfterEdit = CourseCalendarSyncPlanner.computeSyncDiff(desiredAfterEdit, mappings, targetCalendarId = 99L)
        assertEquals(0, diffAfterEdit.toInsert.size)
        assertEquals(1, diffAfterEdit.toUpdate.size)
        assertEquals("7-南402", diffAfterEdit.toUpdate[0].second.location)
        assertEquals(1, diffAfterEdit.toDelete.size)
        assertEquals(2, diffAfterEdit.toDelete[0].weekNumber)
    }

    @Test
    fun reminderPlannerHandlesQuietHoursDeduplicationStalenessAndCancellation() {
        val zone = ZoneId.of("Asia/Shanghai")

        // Cross-midnight quiet hours (23:00 .. 07:00)
        assertTrue(ReminderSchedulePlanner.isWithinQuietHours(23 * 60 + 15, true, 23 * 60, 7 * 60))
        assertTrue(ReminderSchedulePlanner.isWithinQuietHours(2 * 60, true, 23 * 60, 7 * 60))
        assertFalse(ReminderSchedulePlanner.isWithinQuietHours(7 * 60, true, 23 * 60, 7 * 60))
        assertFalse(ReminderSchedulePlanner.isWithinQuietHours(15 * 60, true, 23 * 60, 7 * 60))
        assertFalse(ReminderSchedulePlanner.isWithinQuietHours(23 * 60 + 30, false, 23 * 60, 7 * 60))

        // Same-day quiet hours (13:00 .. 14:30)
        assertTrue(ReminderSchedulePlanner.isWithinQuietHours(13 * 60 + 30, true, 13 * 60, 14 * 60 + 30))
        assertFalse(ReminderSchedulePlanner.isWithinQuietHours(15 * 60, true, 13 * 60, 14 * 60 + 30))

        // Deduplication & staleness guard (> 45 min late rejected)
        val nowMs = 1_700_000_000_000L
        assertTrue(ReminderSchedulePlanner.shouldDeliverReminder(nowMs - 60_000L, nowMs, "key-1", "key-0"))
        assertFalse("Duplicate key must be suppressed", ReminderSchedulePlanner.shouldDeliverReminder(nowMs - 60_000L, nowMs, "key-1", "key-1"))
        assertFalse("Stale alarm (>45m late) must be suppressed", ReminderSchedulePlanner.shouldDeliverReminder(nowMs - 60 * 60_000L, nowMs, "key-2", null))

        // Pre-class alarm updates immediately when first class is cancelled via single-week DELETE override
        val c1 = CourseEntity(id = 1L, semesterId = 1L, name = "高等数学", teacher = "张老师")
        val c2 = CourseEntity(id = 2L, semesterId = 1L, name = "大学英语", teacher = "周老师")
        val s1 = CourseSessionEntity(
            id = 10L, courseId = 1L, dayOfWeek = 1, startSection = 1, endSection = 2,
            location = "7-303", weekMask = WeekMaskUtils.fromRange(1, 16), source = SessionSource.IMPORTED
        )
        val s2 = CourseSessionEntity(
            id = 11L, courseId = 2L, dayOfWeek = 1, startSection = 3, endSection = 4,
            location = "4-105", weekMask = WeekMaskUtils.fromRange(1, 16), source = SessionSource.IMPORTED
        )
        val nowDt = LocalDateTime.of(2026, 9, 7, 7, 30)

        val nextBeforeCancel = ReminderSchedulePlanner.findNextPreClassAlarm(
            sampleSemester, listOf(c1, c2), listOf(s1, s2), emptyList(), defaultSlots,
            leadMinutes = 15, nowDateTime = nowDt, zoneId = zone
        )
        assertNotNull(nextBeforeCancel)
        assertEquals("高等数学", nextBeforeCancel!!.course.item.name)
        assertEquals(LocalTime.of(8, 5), ReminderSchedulePlanner.formatLocalTime(nextBeforeCancel.triggerEpochMillis, zone))

        val cancelMath = CourseOverrideEntity(id = 1L, targetSessionId = 10L, targetWeek = 1, operation = OverrideOperation.DELETE)
        val nextAfterCancel = ReminderSchedulePlanner.findNextPreClassAlarm(
            sampleSemester, listOf(c1, c2), listOf(s1, s2), listOf(cancelMath), defaultSlots,
            leadMinutes = 15, nowDateTime = nowDt, zoneId = zone
        )
        assertNotNull(nextAfterCancel)
        assertEquals("大学英语", nextAfterCancel!!.course.item.name)
        assertEquals(LocalTime.of(10, 5), ReminderSchedulePlanner.formatLocalTime(nextAfterCancel.triggerEpochMillis, zone))

        // No classes when outside semester
        val afterSem = ReminderSchedulePlanner.findNextPreClassAlarm(
            sampleSemester, listOf(c1), listOf(s1), emptyList(), defaultSlots,
            leadMinutes = 15, nowDateTime = LocalDateTime.of(2027, 2, 1, 7, 30), zoneId = zone
        )
        assertNull(afterSem)
    }
}
