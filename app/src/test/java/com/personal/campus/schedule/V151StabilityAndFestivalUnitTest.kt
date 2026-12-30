package com.personal.campus.schedule

import com.personal.campus.schedule.data.calendar.SystemCalendarManager
import com.personal.campus.schedule.data.importer.CompletenessStatus
import com.personal.campus.schedule.data.importer.DataCompletenessEvaluator
import com.personal.campus.schedule.data.importer.JwxtOnlineImportConfig
import com.personal.campus.schedule.data.importer.ScheduleDiffEngine
import com.personal.campus.schedule.data.importer.XlsxWorkbookReader
import com.personal.campus.schedule.data.local.entity.CourseEntity
import com.personal.campus.schedule.data.local.entity.CourseSessionEntity
import com.personal.campus.schedule.data.local.entity.SemesterEntity
import com.personal.campus.schedule.data.local.entity.SessionSource
import com.personal.campus.schedule.data.local.entity.TimeSlotEntity
import com.personal.campus.schedule.domain.calendar.FestivalAmbianceResolver
import com.personal.campus.schedule.domain.calendar.FestivalCatalog
import com.personal.campus.schedule.domain.calendar.FestivalThemeId
import com.personal.campus.schedule.domain.model.ImportCourseCandidate
import com.personal.campus.schedule.domain.model.ImportPreviewResult
import com.personal.campus.schedule.domain.usecase.ResolveWeekScheduleUseCase
import com.personal.campus.schedule.reminder.ReminderSchedulePlanner
import com.personal.campus.schedule.util.WeekMaskUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class V151StabilityAndFestivalUnitTest {

    @Test
    fun teachingWeekOccurrenceLevelCompletenessDetectsPartialWeekTruncationEvenWhenSessionCountUnchanged() {
        val courses = (1..4).map { CourseEntity(it.toLong(), 1L, "课程$it", "教师$it") }
        val existingSessions = (1..4).map { idx ->
            CourseSessionEntity(
                id = idx.toLong(), courseId = idx.toLong(), dayOfWeek = idx,
                startSection = 1, endSection = 2, location = "R$idx",
                weekMask = WeekMaskUtils.fromRange(1, 16), source = SessionSource.IMPORTED
            )
        }

        // All 4 sessions still exist and maxWeek is STILL 16, BUT weeks 2..15 were truncated by a partial API response!
        val truncatedIncoming = existingSessions.map { s ->
            val c = courses.first { it.id == s.courseId }
            ImportCourseCandidate(
                c.name, c.teacher, s.location, s.dayOfWeek, s.startSection, s.endSection,
                WeekMaskUtils.fromWeeks(listOf(1, 16)), "1,16周"
            )
        }
        val preview = ImportPreviewResult("partial_weeks.json", "2026-2027学年第1学期", 16, null, truncatedIncoming, emptyList())
        val diff = ScheduleDiffEngine.computeDiff(courses, existingSessions, emptyList(), truncatedIncoming)
        val assessment = DataCompletenessEvaluator.evaluate(preview, courses, existingSessions, diff)

        assertEquals(CompletenessStatus.SUSPECT_INCOMPLETE, assessment.status)
        assertFalse(assessment.allowAutoDelete)
        assertFalse(assessment.allowDestructiveDelete)
        assertTrue(assessment.reasons.any { it.contains("教学周") || it.contains("周") })
    }

    @Test
    fun calendarSyncReportAccuratelyReportsFailuresInsteadOfFakeSuccess() {
        val ok = SystemCalendarManager.buildSyncReport(
            targetCalendarId = 3L, targetCalendarName = "我的课表",
            inserted = 5, updated = 2, deleted = 1, unchanged = 10,
            failedInserts = 0, failedUpdates = 0, failedDeletes = 0
        )
        assertTrue(ok.success)
        assertEquals(0, ok.failedCount)

        val failInsert = SystemCalendarManager.buildSyncReport(
            targetCalendarId = 3L, targetCalendarName = "我的课表",
            inserted = 0, updated = 0, deleted = 0, unchanged = 0,
            failedInserts = 2, failedUpdates = 0, failedDeletes = 0
        )
        assertFalse(failInsert.success)
        assertEquals(2, failInsert.failedCount)
        assertTrue(failInsert.message.contains("失败"))

        val failDelete = SystemCalendarManager.buildSyncReport(
            targetCalendarId = 3L, targetCalendarName = "我的课表",
            inserted = 1, updated = 0, deleted = 0, unchanged = 3,
            failedInserts = 0, failedUpdates = 1, failedDeletes = 1
        )
        assertFalse(failDelete.success)
        assertEquals(2, failDelete.failedCount)
    }

    @Test
    fun preClassReminderGroupsSimultaneousClassesAndCatchesNearClassReschedules() {
        val sem = SemesterEntity(1L, "2026-2027学年第1学期", "2026-09-07", 20, true, "2026-2027-1", isCurrentForReminder = true)
        val c1 = CourseEntity(1L, 1L, "高等数学", "张老师")
        val c2 = CourseEntity(2L, 1L, "大学英语", "李老师")
        // Two conflicting courses BOTH on Monday Week 1 Sections 1-2 (08:20)
        val s1 = CourseSessionEntity(10L, 1L, 1, 1, 2, "A101", WeekMaskUtils.fromRange(1, 16), SessionSource.IMPORTED)
        val s2 = CourseSessionEntity(20L, 2L, 1, 1, 2, "B202", WeekMaskUtils.fromRange(1, 16), SessionSource.IMPORTED)
        val slots = listOf(
            TimeSlotEntity(1L, 1L, 1, "08:20", "09:05"),
            TimeSlotEntity(2L, 1L, 2, "09:15", "10:00")
        )
        val zone = ZoneId.of("Asia/Shanghai")

        // 1. Before lead window (07:50, lead=15m -> trigger 08:05): BOTH simultaneous classes must be included!
        val normalAlarm = ReminderSchedulePlanner.findNextPreClassAlarm(
            semester = sem, courses = listOf(c1, c2), sessions = listOf(s1, s2),
            overrides = emptyList(), timeSlots = slots, leadMinutes = 15,
            nowDateTime = LocalDateTime.of(2026, 9, 7, 7, 50), zoneId = zone
        )
        assertNotNull(normalAlarm)
        assertEquals(2, normalAlarm!!.simultaneousCourses.size)
        assertFalse(normalAlarm.isNearClassCatchUp)

        // 2. Near-class reschedule: at 08:10 (only 10m before 08:20, inside 15m lead window) -> must catch up!
        val catchUp = ReminderSchedulePlanner.findNextPreClassAlarm(
            semester = sem, courses = listOf(c1, c2), sessions = listOf(s1, s2),
            overrides = emptyList(), timeSlots = slots, leadMinutes = 15,
            nowDateTime = LocalDateTime.of(2026, 9, 7, 8, 10), zoneId = zone,
            lastDeliveredDedupKey = null
        )
        assertNotNull("Rescheduled class inside lead window must not be missed", catchUp)
        assertTrue(catchUp!!.isNearClassCatchUp)
        assertEquals(2, catchUp.simultaneousCourses.size)

        // 3. Once delivered (same dedupKey), catch-up must NOT re-fire!
        val afterDelivered = ReminderSchedulePlanner.findNextPreClassAlarm(
            semester = sem, courses = listOf(c1, c2), sessions = listOf(s1, s2),
            overrides = emptyList(), timeSlots = slots, leadMinutes = 15,
            nowDateTime = LocalDateTime.of(2026, 9, 7, 8, 11), zoneId = zone,
            lastDeliveredDedupKey = catchUp.dedupKey
        )
        assertNotNull(afterDelivered)
        // Next alarm should advance to next week (2026-09-14), not repeat 2026-09-07!
        assertEquals(java.time.LocalDate.of(2026, 9, 14), afterDelivered!!.date)
    }

    @Test
    fun webViewNavigationGuardAndXlsxSecurityLimitsBlockDangerousInputs() {
        // WebView navigation & download guards
        assertTrue(JwxtOnlineImportConfig.isAllowedWebViewNavigationUrl("https://tls.ccsut.cn/admin"))
        assertTrue(JwxtOnlineImportConfig.isAllowedWebViewNavigationUrl("https://auth.ccsut.cn/backstage/cas/login"))
        assertFalse(JwxtOnlineImportConfig.isAllowedWebViewNavigationUrl("http://tls.ccsut.cn/admin"))
        assertFalse(JwxtOnlineImportConfig.isAllowedWebViewNavigationUrl("javascript:alert(1)"))
        assertFalse(JwxtOnlineImportConfig.isAllowedWebViewNavigationUrl("file:///etc/passwd"))
        assertTrue(JwxtOnlineImportConfig.isTrustedDownloadUrl("https://tls.ccsut.cn/report/raqsoft/export.xlsx"))
        assertFalse(JwxtOnlineImportConfig.isTrustedDownloadUrl("https://evil.example.com/fake.xlsx"))
        assertFalse(JwxtOnlineImportConfig.isTrustedDownloadUrl("http://tls.ccsut.cn/report/export.xlsx"))

        // XLSX path traversal rejection
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("../evil.xml"))
            zos.write("<root/>".toByteArray())
            zos.closeEntry()
        }
        var rejectedTraversal = false
        try {
            XlsxWorkbookReader.read(ByteArrayInputStream(baos.toByteArray()))
        } catch (e: IllegalArgumentException) {
            rejectedTraversal = e.message.orEmpty().contains("非法路径")
        }
        assertTrue("ZIP path traversal must be rejected", rejectedTraversal)

        // XLSX excessive zip entry count rejection
        val bombBaos = ByteArrayOutputStream()
        ZipOutputStream(bombBaos).use { zos ->
            for (i in 0..XlsxWorkbookReader.MAX_ZIP_ENTRIES) {
                zos.putNextEntry(ZipEntry("entry_$i.txt"))
                zos.closeEntry()
            }
        }
        var rejectedBomb = false
        try {
            XlsxWorkbookReader.read(ByteArrayInputStream(bombBaos.toByteArray()))
        } catch (e: IllegalArgumentException) {
            rejectedBomb = e.message.orEmpty().contains("条目数")
        }
        assertTrue("Excessive ZIP entries must be rejected", rejectedBomb)
    }

    @Test
    fun festivalAmbianceResolvesAllFestivalsAndSolemnDaysAccurately() {
        fun resolveDate(date: LocalDate) = FestivalAmbianceResolver.resolve(
            date = date,
            decorationEnabled = true,
            animationEnabled = true
        )

        // New Year (Jan 1)
        val newYear = resolveDate(LocalDate.of(2026, 1, 1))
        assertEquals(FestivalThemeId.NEW_YEAR, newYear.themeId)
        assertTrue(newYear.animate)
        assertFalse(newYear.isSolemn)

        // Spring Festival Eve & Day (2026-02-16 & 2026-02-17)
        assertEquals(FestivalThemeId.SPRING_FESTIVAL, resolveDate(LocalDate.of(2026, 2, 16)).themeId)
        assertEquals(FestivalThemeId.SPRING_FESTIVAL, resolveDate(LocalDate.of(2026, 2, 17)).themeId)

        // Lantern Festival (2026-03-03 = Lunar 1/15)
        assertEquals(FestivalThemeId.LANTERN_FESTIVAL, resolveDate(LocalDate.of(2026, 3, 3)).themeId)

        // Qingming Festival (Solemn -> animate MUST be false)
        val qingmingDate = (4..6).map { LocalDate.of(2026, 4, it) }.first { d ->
            FestivalCatalog.resolveBuiltInForDate(d, true, true, true).any { it.name.contains("清明") }
        }
        val qingming = resolveDate(qingmingDate)
        assertEquals(FestivalThemeId.SOLEMN_REMEMBRANCE, qingming.themeId)
        assertTrue(qingming.isSolemn)
        assertFalse(qingming.animate)

        // Dragon Boat Festival (2026-06-19 = Lunar 5/5)
        assertEquals(FestivalThemeId.DRAGON_BOAT, resolveDate(LocalDate.of(2026, 6, 19)).themeId)

        // Qixi (2026-08-19 = Lunar 7/7)
        assertEquals(FestivalThemeId.QIXI, resolveDate(LocalDate.of(2026, 8, 19)).themeId)

        // Mid-Autumn (2026-09-25 = Lunar 8/15)
        assertEquals(FestivalThemeId.MID_AUTUMN, resolveDate(LocalDate.of(2026, 9, 25)).themeId)

        // National Day (Oct 1 - dignified static red/gold)
        val nationalDay = resolveDate(LocalDate.of(2026, 10, 1))
        assertEquals(FestivalThemeId.NATIONAL_DAY, nationalDay.themeId)
        assertFalse(nationalDay.isSolemn)

        // National Memorial Day (Dec 13 - localized monochrome solemn, NO celebratory animation)
        val memorial = resolveDate(LocalDate.of(2026, 12, 13))
        assertEquals(FestivalThemeId.NATIONAL_MEMORIAL_DAY, memorial.themeId)
        assertTrue(memorial.isSolemn)
        assertTrue(memorial.isNationalMemorialDay)
        assertFalse("National Memorial Day must pause celebratory animation", memorial.animate)
        assertTrue(memorial.subtitle.contains("铭记历史"))

        // Winter Solstice (solar term Dec 21/22)
        val solsticeDate = (20..23).map { LocalDate.of(2026, 12, it) }.first { d ->
            FestivalCatalog.resolveBuiltInForDate(d, true, true, true).any { it.name.contains("冬至") }
        }
        assertEquals(FestivalThemeId.WINTER_SOLSTICE, resolveDate(solsticeDate).themeId)

        // Christmas Eve & Christmas Day (Dec 24 & Dec 25 -> snow animation enabled)
        assertEquals(FestivalThemeId.CHRISTMAS, resolveDate(LocalDate.of(2026, 12, 24)).themeId)
        val xmas = resolveDate(LocalDate.of(2026, 12, 25))
        assertEquals(FestivalThemeId.CHRISTMAS, xmas.themeId)
        assertTrue(xmas.animate)

        // Ordinary non-festival day -> NONE
        val ordinary = resolveDate(LocalDate.of(2026, 5, 13))
        assertEquals(FestivalThemeId.NONE, ordinary.themeId)
        assertFalse(ordinary.isActive)
    }

    @Test
    fun festivalControlsPowerSavePreviewAndScheduleIndependence() {
        val xmasDate = LocalDate.of(2026, 12, 25)
        val ordinaryDate = LocalDate.of(2026, 5, 13)

        // 1. Master decoration OFF disables both real festival & preview
        val disabled = FestivalAmbianceResolver.resolve(
            date = xmasDate, decorationEnabled = false, animationEnabled = true,
            previewThemeIdRaw = FestivalThemeId.SPRING_FESTIVAL.id
        )
        assertFalse(disabled.isActive)

        // 2. Animation toggle OFF keeps decoration visible but stops animation
        val noAnim = FestivalAmbianceResolver.resolve(
            date = xmasDate, decorationEnabled = true, animationEnabled = false
        )
        assertTrue(noAnim.isActive)
        assertFalse(noAnim.animate)

        // 3. Power-save mode or reduced glass suppresses animation
        val powerSave = FestivalAmbianceResolver.resolve(
            date = xmasDate, decorationEnabled = true, animationEnabled = true, isPowerSaveMode = true
        )
        assertTrue(powerSave.isActive)
        assertFalse(powerSave.animate)

        val reducedGlass = FestivalAmbianceResolver.resolve(
            date = xmasDate, decorationEnabled = true, animationEnabled = true, reducedGlassMode = true
        )
        assertTrue(reducedGlass.isActive)
        assertFalse(reducedGlass.animate)

        // 4. Preview mode works on ordinary non-festival days for every previewable theme
        FestivalThemeId.previewableThemes.forEach { theme ->
            val preview = FestivalAmbianceResolver.resolve(
                date = ordinaryDate, decorationEnabled = true, animationEnabled = true,
                previewThemeIdRaw = theme.id
            )
            assertEquals(theme, preview.themeId)
            assertTrue(preview.isPreview)
            assertTrue(preview.title.contains("预览"))
            if (theme.isSolemn) {
                assertFalse(preview.animate)
            }
        }

        // 5. Festival ambiance never alters actual schedule resolution
        val c = CourseEntity(1L, 1L, "计算机组成原理", "陈老师")
        val s = CourseSessionEntity(1L, 1L, 5, 1, 2, "A101", WeekMaskUtils.fromRange(1, 16), SessionSource.IMPORTED)
        val resolvedNormal = ResolveWeekScheduleUseCase().execute(
            targetWeek = 15,
            courses = listOf(c),
            sessions = listOf(s),
            overrides = emptyList(),
            includeNonCurrentWeek = false
        )
        assertEquals(1, resolvedNormal.size)
        assertEquals("计算机组成原理", resolvedNormal.first().name)
    }
}
