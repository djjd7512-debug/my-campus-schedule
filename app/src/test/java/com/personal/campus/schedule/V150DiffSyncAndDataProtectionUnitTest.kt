package com.personal.campus.schedule

import com.personal.campus.schedule.data.importer.CcsutScheduleExcelParser
import com.personal.campus.schedule.data.importer.CompletenessStatus
import com.personal.campus.schedule.data.importer.DataCompletenessEvaluator
import com.personal.campus.schedule.data.importer.DiffChangeType
import com.personal.campus.schedule.data.importer.JwxtApiSyncScripts
import com.personal.campus.schedule.data.importer.JwxtSyncStateMachine
import com.personal.campus.schedule.data.importer.ScheduleDiffEngine
import com.personal.campus.schedule.data.importer.SpreadsheetSheet
import com.personal.campus.schedule.data.importer.SpreadsheetWorkbook
import com.personal.campus.schedule.data.importer.SyncConflictType
import com.personal.campus.schedule.data.local.entity.CourseEntity
import com.personal.campus.schedule.data.local.entity.CourseOverrideEntity
import com.personal.campus.schedule.data.local.entity.CourseSessionEntity
import com.personal.campus.schedule.data.local.entity.OverrideOperation
import com.personal.campus.schedule.data.local.entity.SemesterEntity
import com.personal.campus.schedule.data.local.entity.SessionSource
import com.personal.campus.schedule.data.local.entity.TimeSlotEntity
import com.personal.campus.schedule.domain.model.ImportCourseCandidate
import com.personal.campus.schedule.domain.model.ImportPreviewResult
import com.personal.campus.schedule.domain.model.OverridePayload
import com.personal.campus.schedule.domain.usecase.ResolveWeekScheduleUseCase
import com.personal.campus.schedule.reminder.ReminderSchedulePlanner
import com.personal.campus.schedule.util.WeekMaskUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class V150DiffSyncAndDataProtectionUnitTest {

    @Test
    fun identicalScheduleRepeatedSyncIsIdempotentAndPreservesAllIds() {
        val course = CourseEntity(id = 11L, semesterId = 1L, name = "高等数学(上)", teacher = "张老师", color = 3, note = "重点")
        val s1 = CourseSessionEntity(
            id = 101L, courseId = 11L, dayOfWeek = 1, startSection = 1, endSection = 2,
            location = "7-北303", weekMask = WeekMaskUtils.fromRange(1, 16), source = SessionSource.IMPORTED
        )
        val cand = ImportCourseCandidate(
            name = "高等数学(上)", teacher = "张老师", location = "7-北303",
            dayOfWeek = 1, startSection = 1, endSection = 2,
            weekMask = WeekMaskUtils.fromRange(1, 16), weekExpressionRaw = "1-16周"
        )

        val diff = ScheduleDiffEngine.computeDiff(
            existingCourses = listOf(course),
            existingSessions = listOf(s1),
            existingOverrides = emptyList(),
            incomingCandidates = listOf(cand)
        )

        assertEquals(1, diff.unchangedCount)
        assertEquals(0, diff.updatedCount)
        assertEquals(0, diff.addedCount)
        assertEquals(0, diff.removedCount)
        assertFalse(diff.hasAnyChanges)
        assertEquals(101L, diff.unchanged[0].session.id)
        assertEquals(11L, diff.unchanged[0].course.id)
    }

    @Test
    fun detectsLocationTeacherTimeAndWeekChangesWithoutTouchingUnchangedIds() {
        val c1 = CourseEntity(id = 1L, semesterId = 1L, name = "高等数学", teacher = "张老师", color = 1)
        val c2 = CourseEntity(id = 2L, semesterId = 1L, name = "大学物理", teacher = "李老师", color = 2)
        val c3 = CourseEntity(id = 3L, semesterId = 1L, name = "程序设计", teacher = "王老师", color = 3)
        val c4 = CourseEntity(id = 4L, semesterId = 1L, name = "线性代数", teacher = "赵老师", color = 4)

        val sUnchanged = CourseSessionEntity(10L, 1L, 1, 1, 2, "A101", WeekMaskUtils.fromRange(1, 16), SessionSource.IMPORTED)
        val sLocChanged = CourseSessionEntity(11L, 2L, 2, 3, 4, "B201", WeekMaskUtils.fromRange(1, 16), SessionSource.IMPORTED)
        val sTeacherChanged = CourseSessionEntity(12L, 3L, 3, 5, 6, "C301", WeekMaskUtils.fromRange(1, 16), SessionSource.IMPORTED)
        val sTimeAndWeekChanged = CourseSessionEntity(13L, 4L, 4, 1, 2, "D401", WeekMaskUtils.fromRange(1, 16), SessionSource.IMPORTED)

        val incoming = listOf(
            ImportCourseCandidate("高等数学", "张老师", "A101", 1, 1, 2, WeekMaskUtils.fromRange(1, 16), "1-16周"),
            ImportCourseCandidate("大学物理", "李老师", "B999", 2, 3, 4, WeekMaskUtils.fromRange(1, 16), "1-16周"),
            ImportCourseCandidate("程序设计", "刘老师", "C301", 3, 5, 6, WeekMaskUtils.fromRange(1, 16), "1-16周"),
            // Moved from Thu 1-2 to Fri 3-4, odd weeks only
            ImportCourseCandidate("线性代数", "赵老师", "D401", 5, 3, 4, WeekMaskUtils.parseExpression("1-15(单)"), "1-15(单)")
        )

        val diff = ScheduleDiffEngine.computeDiff(
            existingCourses = listOf(c1, c2, c3, c4),
            existingSessions = listOf(sUnchanged, sLocChanged, sTeacherChanged, sTimeAndWeekChanged),
            existingOverrides = emptyList(),
            incomingCandidates = incoming
        )

        assertEquals(1, diff.unchangedCount)
        assertEquals(10L, diff.unchanged[0].session.id)
        assertEquals(3, diff.updated.size)
        assertEquals(0, diff.addedCount)
        assertEquals(0, diff.removedCount)

        val byId = diff.updated.associateBy { it.existing.session.id }
        assertEquals(DiffChangeType.LOCATION_CHANGED, byId[11L]?.changeType)
        assertEquals(DiffChangeType.TEACHER_CHANGED, byId[12L]?.changeType)
        assertEquals(DiffChangeType.TIME_CHANGED, byId[13L]?.changeType)
    }

    @Test
    fun handlesSplitsMergesOddEvenDiscontinuousWeeksAndRefusesAmbiguousForceMerge() {
        // 1. Split: 1-16 weeks split into odd weeks + even weeks at same slot
        val c1 = CourseEntity(1L, 1L, "体育", "周老师")
        val sSplit = CourseSessionEntity(20L, 1L, 1, 7, 8, "操场", WeekMaskUtils.fromRange(1, 16), SessionSource.IMPORTED)

        val splitIncoming = listOf(
            ImportCourseCandidate("体育", "周老师", "南操场", 1, 7, 8, WeekMaskUtils.parseExpression("1-15(单)"), "1-15(单)"),
            ImportCourseCandidate("体育", "周老师", "体育馆", 1, 7, 8, WeekMaskUtils.parseExpression("2-16(双)"), "2-16(双)")
        )
        val splitDiff = ScheduleDiffEngine.computeDiff(listOf(c1), listOf(sSplit), emptyList(), splitIncoming)
        assertEquals(1, splitDiff.splits.size)
        assertEquals(20L, splitDiff.splits[0].existing.session.id)
        assertEquals(1, splitDiff.splits[0].additionalIncoming.size)
        assertEquals(0, splitDiff.removedCount)

        // 2. Merge: discontinuous weeks merged back into one
        val sOdd = CourseSessionEntity(21L, 1L, 1, 7, 8, "操场", WeekMaskUtils.parseExpression("1-7(单),9-15(单)"), SessionSource.IMPORTED)
        val sEven = CourseSessionEntity(22L, 1L, 1, 7, 8, "操场", WeekMaskUtils.parseExpression("2-8(双),10-16(双)"), SessionSource.IMPORTED)
        val mergeIncoming = listOf(
            ImportCourseCandidate("体育", "周老师", "操场", 1, 7, 8, WeekMaskUtils.fromRange(1, 16), "1-16周")
        )
        val mergeDiff = ScheduleDiffEngine.computeDiff(listOf(c1), listOf(sOdd, sEven), emptyList(), mergeIncoming)
        assertEquals(1, mergeDiff.merges.size)
        assertEquals(1, mergeDiff.merges[0].mergedOutExisting.size)
        assertEquals(0, mergeDiff.added.size)

        // 3. Ambiguous time moves: 2 identical sessions of same course both move to different days -> must NOT force-merge
        val c2 = CourseEntity(2L, 1L, "大学英语", "陈老师")
        val e1 = CourseSessionEntity(31L, 2L, 1, 1, 2, "外语楼", WeekMaskUtils.fromRange(1, 16), SessionSource.IMPORTED)
        val e2 = CourseSessionEntity(32L, 2L, 3, 1, 2, "外语楼", WeekMaskUtils.fromRange(1, 16), SessionSource.IMPORTED)
        val ambIncoming = listOf(
            ImportCourseCandidate("大学英语", "陈老师", "外语楼", 2, 3, 4, WeekMaskUtils.fromRange(1, 16), "1-16周"),
            ImportCourseCandidate("大学英语", "陈老师", "外语楼", 4, 5, 6, WeekMaskUtils.fromRange(1, 16), "1-16周")
        )
        val ambDiff = ScheduleDiffEngine.computeDiff(listOf(c2), listOf(e1, e2), emptyList(), ambIncoming)
        assertEquals(0, ambDiff.updated.size)
        assertEquals(2, ambDiff.added.size)
        assertEquals(2, ambDiff.removed.size)
    }

    @Test
    fun jsonAndExcelChannelsNormalizeIdenticallyAndProduceZeroDuplicates() {
        val json = """
            {"ret":0,"data":[
              {"kcmc":"高等数学（A） ","tmc":" 张老师","croommc":"7-北 303","xingqi":1,"djc":1,"djs":2,"zcstr":"1,3,5,7,9,11,13,15"}
            ]}
        """.trimIndent()
        val jsonPreview = JwxtSyncStateMachine.parseSdpkkbListJson(json, "2026-2027-1")

        // Build equivalent Excel sheet with full-width/half-width & spacing differences
        val cells = mapOf(
            (0 to 0) to "节次",
            (0 to 1) to "星期一",
            (0 to 2) to "星期二",
            (0 to 3) to "星期三",
            (1 to 0) to "1-2节",
            (1 to 1) to "高等数学(A)\n张老师【1-15周(单)】\n7-北  303"
        )
        val workbook = SpreadsheetWorkbook(listOf(SpreadsheetSheet("xskb", 2, 4, cells, emptyList())))
        val excelPreview = CcsutScheduleExcelParser.parse(workbook, "sync.xlsx")

        assertEquals(1, jsonPreview.candidates.size)
        assertEquals(1, excelPreview.candidates.size)
        assertEquals(jsonPreview.candidates[0].semanticKey(), excelPreview.candidates[0].semanticKey())

        // Simulate JSON already in DB, then Excel imported -> UNCHANGED (0 added, 0 removed)
        val existingCourse = CourseEntity(5L, 1L, jsonPreview.candidates[0].name, jsonPreview.candidates[0].teacher)
        val existingSession = CourseSessionEntity(
            55L, 5L, jsonPreview.candidates[0].dayOfWeek,
            jsonPreview.candidates[0].startSection, jsonPreview.candidates[0].endSection,
            jsonPreview.candidates[0].location, jsonPreview.candidates[0].weekMask, SessionSource.IMPORTED
        )
        val diff = ScheduleDiffEngine.computeDiff(
            listOf(existingCourse), listOf(existingSession), emptyList(), excelPreview.candidates
        )
        assertEquals(1, diff.unchangedCount)
        assertEquals(55L, diff.unchanged[0].session.id)
        assertFalse(diff.hasAnyChanges)
    }

    @Test
    fun detectsOfficialChangeAndRemovalConflictsWithLocalOverrides() {
        val c1 = CourseEntity(1L, 1L, "数据结构", "林老师")
        val c2 = CourseEntity(2L, 1L, "操作系统", "黄老师")
        val s1 = CourseSessionEntity(10L, 1L, 1, 3, 4, "3-101", WeekMaskUtils.fromRange(1, 16), SessionSource.IMPORTED)
        val s2 = CourseSessionEntity(20L, 2L, 2, 5, 6, "3-202", WeekMaskUtils.fromRange(1, 16), SessionSource.IMPORTED)

        val ov1 = CourseOverrideEntity(
            id = 100L, targetSessionId = 10L, targetWeek = 5,
            operation = OverrideOperation.MODIFY,
            updatedData = OverridePayload(location = "自选教室").toJson()
        )
        val ov2 = CourseOverrideEntity(
            id = 101L, targetSessionId = 20L, targetWeek = 6,
            operation = OverrideOperation.DELETE
        )

        // s1 room changed by official, s2 removed by official
        val incoming = listOf(
            ImportCourseCandidate("数据结构", "林老师", "3-505", 1, 3, 4, WeekMaskUtils.fromRange(1, 16), "1-16周")
        )

        val diff = ScheduleDiffEngine.computeDiff(
            existingCourses = listOf(c1, c2),
            existingSessions = listOf(s1, s2),
            existingOverrides = listOf(ov1, ov2),
            incomingCandidates = incoming
        )

        assertEquals(2, diff.conflicts.size)
        assertTrue(diff.conflicts.any { it.type == SyncConflictType.OFFICIAL_MODIFIED_WITH_LOCAL_OVERRIDE })
        assertTrue(diff.conflicts.any { it.type == SyncConflictType.OFFICIAL_REMOVED_WITH_LOCAL_OVERRIDE })
    }

    @Test
    fun partialApiDataLessThan50PercentThresholdStillBlocksAutoDelete() {
        // 10 existing imported sessions across 5 weekdays (2 per day)
        val courses = (1..5).map { idx ->
            CourseEntity(idx.toLong(), 1L, "课程$idx", "教师$idx")
        }
        val existingSessions = (1..5).flatMap { day ->
            listOf(
                CourseSessionEntity(day * 10L + 1, day.toLong(), day, 1, 2, "R1", WeekMaskUtils.fromRange(1, 16), SessionSource.IMPORTED),
                CourseSessionEntity(day * 10L + 2, day.toLong(), day, 3, 4, "R2", WeekMaskUtils.fromRange(1, 16), SessionSource.IMPORTED)
            )
        }

        // Incoming returns 6 out of 10 (60% -> would have passed old >50% threshold!), missing day 4 and day 5
        val partialIncoming = existingSessions.take(6).map { s ->
            val c = courses.first { it.id == s.courseId }
            ImportCourseCandidate(c.name, c.teacher, s.location, s.dayOfWeek, s.startSection, s.endSection, s.weekMask, "1-16周")
        }
        val preview = ImportPreviewResult(
            fileName = "partial.json",
            detectedSemesterName = "2026-2027学年第1学期",
            detectedMaxWeek = 16,
            sheetRemark = null,
            candidates = partialIncoming,
            warnings = emptyList()
        )

        val decision = JwxtSyncStateMachine.evaluateSyncConfirmation(
            preview = preview,
            existingCourses = courses,
            existingSessions = existingSessions,
            existingOverrides = emptyList(),
            currentSemesterName = "2026-2027学年第1学期"
        )

        assertTrue(decision.requiresConfirmation)
        assertEquals(CompletenessStatus.SUSPECT_INCOMPLETE, decision.completenessStatus)
        assertFalse(decision.allowDestructiveDelete)

        // Also verify DataCompletenessEvaluator with warnings present -> blocks destructive delete
        val withWarningPreview = preview.copy(
            candidates = existingSessions.drop(1).map { s ->
                val c = courses.first { it.id == s.courseId }
                ImportCourseCandidate(c.name, c.teacher, s.location, s.dayOfWeek, s.startSection, s.endSection, s.weekMask, "1-16周")
            },
            warnings = listOf("部分记录解析异常")
        )
        val diffWithWarning = ScheduleDiffEngine.computeDiff(courses, existingSessions, emptyList(), withWarningPreview.candidates)
        val assessWithWarning = DataCompletenessEvaluator.evaluate(withWarningPreview, courses, existingSessions, diffWithWarning)
        assertEquals(CompletenessStatus.SUSPECT_INCOMPLETE, assessWithWarning.status)
        assertFalse(assessWithWarning.allowDestructiveDelete)
    }

    @Test
    fun allWeekDeleteUnconditionallyHidesStaleSingleWeekModifyOverride() {
        val resolveWeek = ResolveWeekScheduleUseCase()
        val course = CourseEntity(1L, 1L, "计算机网络", "郑老师")
        val session = CourseSessionEntity(10L, 1L, 2, 3, 4, "5-101", WeekMaskUtils.fromRange(1, 16), SessionSource.IMPORTED)
        val overrides = listOf(
            // Single-week edit on week 5
            CourseOverrideEntity(
                id = 1L, targetSessionId = 10L, targetWeek = 5,
                operation = OverrideOperation.MODIFY,
                updatedData = OverridePayload(location = "临时教室").toJson()
            ),
            // Later deleted for ALL weeks
            CourseOverrideEntity(
                id = 2L, targetSessionId = 10L, targetWeek = null,
                operation = OverrideOperation.DELETE
            )
        )

        // Week 5 MUST be empty (no ghost course!)
        val week5 = resolveWeek.execute(5, listOf(course), listOf(session), overrides)
        assertTrue(week5.isEmpty())

        val week6 = resolveWeek.execute(6, listOf(course), listOf(session), overrides)
        assertTrue(week6.isEmpty())
    }

    @Test
    fun missingOnlyOneOrTwoCoursesStillBlocksAutoDeleteAndRequiresConfirmation() {
        val courses = (1..10).map { CourseEntity(it.toLong(), 1L, "课程$it", "教师$it") }
        val existingSessions = (1..10).map { idx ->
            CourseSessionEntity(
                id = idx.toLong(), courseId = idx.toLong(),
                dayOfWeek = ((idx - 1) % 5) + 1, startSection = if (idx <= 5) 1 else 3, endSection = if (idx <= 5) 2 else 4,
                location = "R$idx", weekMask = WeekMaskUtils.fromRange(1, 16), source = SessionSource.IMPORTED
            )
        }
        // Only 1 course missing out of 10 (10% drop) -> MUST STILL require confirmation and forbid auto-delete!
        val missingOne = existingSessions.drop(1).map { s ->
            val c = courses.first { it.id == s.courseId }
            ImportCourseCandidate(c.name, c.teacher, s.location, s.dayOfWeek, s.startSection, s.endSection, s.weekMask, "1-16周")
        }
        val preview = ImportPreviewResult(
            fileName = "missing_one.json",
            detectedSemesterName = "2026-2027学年第1学期",
            detectedMaxWeek = 16,
            sheetRemark = null,
            candidates = missingOne,
            warnings = emptyList()
        )
        val decision = JwxtSyncStateMachine.evaluateSyncConfirmation(
            preview = preview,
            existingCourses = courses,
            existingSessions = existingSessions,
            existingOverrides = emptyList(),
            currentSemesterName = "2026-2027学年第1学期"
        )
        assertTrue(decision.requiresConfirmation)
        assertEquals(CompletenessStatus.REQUIRES_REMOVAL_CONFIRMATION, decision.completenessStatus)
        assertFalse(decision.allowAutoDelete)
        assertTrue(decision.allowDestructiveDelete)
    }

    @Test
    fun parsesMixedOddEvenAbnormalWeeksDiscontinuousCalendarAndMissingTimeSlots() {
        // 1. Mixed odd/even + discontinuous weeks
        val mixedMask = WeekMaskUtils.parseExpression("1-7(单),8-14(双),16,18")
        assertEquals(listOf(1, 3, 5, 7, 8, 10, 12, 14, 16, 18), WeekMaskUtils.toWeekList(mixedMask))

        // 2. Abnormal week strings do not crash and safely yield 0L
        assertEquals(0L, WeekMaskUtils.parseExpression("0周"))
        assertEquals(0L, WeekMaskUtils.parseExpression("99-120周"))
        assertEquals(0L, WeekMaskUtils.parseExpression("无效文本"))

        // 3. Discontinuous zclist calendar (missing week 2 / 14-day jump) -> rejected, local dates protected
        val brokenZclistJson = """
            {"ret":0,"zclist":[
              {"zc":1,"minrq":"2026-09-07"},
              {"zc":3,"minrq":"2026-09-21"},
              {"zc":4,"minrq":"2026-09-28"}
            ],"jcsjszList":[]}
        """.trimIndent()
        val brokenCal = JwxtSyncStateMachine.parseZclistResponse(brokenZclistJson)
        val validatedBroken = JwxtSyncStateMachine.validateCalendarInfo(brokenCal, expectedXnxq = "2026-2027-1")
        assertNull(validatedBroken.startDateIso)
        assertNull(validatedBroken.totalWeeks)
        assertTrue(validatedBroken.warnings.any { it.contains("不连续") })

        // 4. Valid continuous calendar WITH missing jcsjszList -> keeps startDate/totalWeeks, returns empty timeSlots without error
        val weeksJson = (1..18).joinToString(",") { w ->
            val d = java.time.LocalDate.of(2026, 9, 7).plusWeeks((w - 1).toLong())
            """{"zc":$w,"minrq":"$d"}"""
        }
        val missingSlotsJson = """{"ret":0,"zclist":[$weeksJson]}"""
        val validCal = JwxtSyncStateMachine.parseZclistResponse(missingSlotsJson)
        val validatedMissingSlots = JwxtSyncStateMachine.validateCalendarInfo(validCal, expectedXnxq = "2026-2027-1")
        assertEquals("2026-09-07", validatedMissingSlots.startDateIso)
        assertEquals(18, validatedMissingSlots.totalWeeks)
        assertTrue(validatedMissingSlots.timeSlots.isEmpty())
    }

    @Test
    fun officialSemesterCodePrioritizedOverDeviceMonthAndHistoricalSemesterTriggersZeroReminders() {
        // Default L1 script prefers server-supplied official semester (PREFERRED_XNXQ is empty by default)
        val defaultScript = JwxtApiSyncScripts.buildL1JsonSyncScript(runId = 1)
        assertTrue(defaultScript.contains("var PREFERRED_XNXQ = '';"))

        // Start date fallback derived from official semester code, NOT phone month
        assertEquals("2027-02-22", JwxtSyncStateMachine.defaultStartDateForSemesterCode("2026-2027-2"))
        assertEquals("2025-09-01", JwxtSyncStateMachine.defaultStartDateForSemesterCode("2025-2026-1"))

        // Expired historical semester MUST NOT trigger pre-class reminders
        val historical = SemesterEntity(
            id = 1L, name = "2025-2026学年第1学期", startDate = "2025-09-01", totalWeeks = 18,
            isActive = true, semesterCode = "2025-2026-1", isCurrentForReminder = false
        )
        val course = CourseEntity(1L, 1L, "历史课程", "张老师")
        val session = CourseSessionEntity(10L, 1L, 1, 1, 2, "101", WeekMaskUtils.fromRange(1, 18), SessionSource.IMPORTED)
        val slots = listOf(
            TimeSlotEntity(1L, 1L, 1, "08:20", "09:05"),
            TimeSlotEntity(2L, 1L, 2, "09:15", "10:00")
        )
        val nextAlarm = ReminderSchedulePlanner.findNextPreClassAlarm(
            semester = historical,
            courses = listOf(course),
            sessions = listOf(session),
            overrides = emptyList(),
            timeSlots = slots,
            leadMinutes = 15,
            nowDateTime = LocalDateTime.of(2026, 9, 14, 7, 30)
        )
        assertNull("Expired historical semester must never schedule pre-class alarms", nextAlarm)
    }
}
