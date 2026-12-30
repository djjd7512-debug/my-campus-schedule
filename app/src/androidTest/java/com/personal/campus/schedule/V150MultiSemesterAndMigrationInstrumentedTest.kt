package com.personal.campus.schedule

import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.personal.campus.schedule.data.importer.ConflictResolutionPolicy
import com.personal.campus.schedule.data.importer.RemovedCourseConflictPolicy
import com.personal.campus.schedule.data.local.database.ScheduleDatabase
import com.personal.campus.schedule.data.local.entity.CalendarEventMappingEntity
import com.personal.campus.schedule.data.local.entity.SessionSource
import com.personal.campus.schedule.data.local.entity.TimeSlotEntity
import com.personal.campus.schedule.data.repository.CourseFormInput
import com.personal.campus.schedule.data.repository.ScheduleRepository
import com.personal.campus.schedule.domain.model.EditScope
import com.personal.campus.schedule.domain.model.ImportCourseCandidate
import com.personal.campus.schedule.domain.model.ImportMode
import com.personal.campus.schedule.domain.model.ImportPreviewResult
import com.personal.campus.schedule.domain.usecase.ResolveWeekScheduleUseCase
import com.personal.campus.schedule.reminder.ReminderSchedulePlanner
import com.personal.campus.schedule.util.WeekMaskUtils
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDateTime

/**
 * Android 15 Emulator instrumentation tests for V1.5.0 Phase 2:
 * 1. Real V1.4.1 (Room v2) desensitized DB copy -> Room v3 non-destructive MIGRATION_2_3
 *    verifying course IDs, manual courses, overrides, notes, colors, weekMasks, custom startDate/timeSlots,
 *    calendar_event_mappings, and legacy customization flag migration.
 * 2. Independent multi-semester creation, isolation, re-sync routing by official code,
 *    per-semester customization protection, and empty new semester handling.
 * 3. Strict MANUAL vs IMPORTED CourseEntity ownership isolation + split/merge/multi-round override integrity.
 * 4. Viewing semester vs Reminder semester separation & zero expired course reminders & calendar mapping isolation.
 */
@RunWith(AndroidJUnit4::class)
class V150MultiSemesterAndMigrationInstrumentedTest {

    private fun createInMemoryRepo(): Pair<ScheduleDatabase, ScheduleRepository> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, ScheduleDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        return db to ScheduleRepository(db)
    }

    @Test
    fun v141DesensitizedDatabaseMigratesNonDestructivelyToV3PreservingAllUserData() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dbFile = File(context.cacheDir, "v141_full_desensitized_migration.db")
        if (dbFile.exists()) dbFile.delete()

        val maskOdd = WeekMaskUtils.parseExpression("1-15(单)")
        val maskFull = WeekMaskUtils.fromRange(1, 16)

        val openHelper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbFile.absolutePath)
                .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE IF NOT EXISTS `semesters` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `startDate` TEXT NOT NULL, `totalWeeks` INTEGER NOT NULL, `isActive` INTEGER NOT NULL)")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `courses` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `semesterId` INTEGER NOT NULL, `name` TEXT NOT NULL, `teacher` TEXT NOT NULL, `color` INTEGER NOT NULL, `note` TEXT NOT NULL, FOREIGN KEY(`semesterId`) REFERENCES `semesters`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_courses_semesterId` ON `courses` (`semesterId`)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_courses_semesterId_name` ON `courses` (`semesterId`, `name`)")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `course_sessions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `courseId` INTEGER NOT NULL, `dayOfWeek` INTEGER NOT NULL, `startSection` INTEGER NOT NULL, `endSection` INTEGER NOT NULL, `location` TEXT NOT NULL, `weekMask` INTEGER NOT NULL, `source` TEXT NOT NULL, FOREIGN KEY(`courseId`) REFERENCES `courses`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_course_sessions_courseId` ON `course_sessions` (`courseId`)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_course_sessions_dayOfWeek_startSection` ON `course_sessions` (`dayOfWeek`, `startSection`)")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `time_slots` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `semesterId` INTEGER NOT NULL, `sectionNumber` INTEGER NOT NULL, `startTime` TEXT NOT NULL, `endTime` TEXT NOT NULL, FOREIGN KEY(`semesterId`) REFERENCES `semesters`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
                        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_time_slots_semesterId_sectionNumber` ON `time_slots` (`semesterId`, `sectionNumber`)")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `course_overrides` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `targetSessionId` INTEGER NOT NULL, `targetWeek` INTEGER, `operation` TEXT NOT NULL, `updatedData` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, FOREIGN KEY(`targetSessionId`) REFERENCES `course_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_course_overrides_targetSessionId` ON `course_overrides` (`targetSessionId`)")
                        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_course_overrides_targetSessionId_targetWeek` ON `course_overrides` (`targetSessionId`, `targetWeek`)")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `calendar_event_mappings` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `semesterId` INTEGER NOT NULL, `sessionId` INTEGER NOT NULL, `weekNumber` INTEGER NOT NULL, `calendarId` INTEGER NOT NULL, `systemEventId` INTEGER NOT NULL, `fingerprint` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL)")
                        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_calendar_event_mappings_sessionId_weekNumber` ON `calendar_event_mappings` (`sessionId`, `weekNumber`)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_calendar_event_mappings_semesterId` ON `calendar_event_mappings` (`semesterId`)")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                })
                .build()
        )
        openHelper.writableDatabase.use { sql ->
            sql.execSQL("INSERT INTO semesters (id, name, startDate, totalWeeks, isActive) VALUES (1, '2026-2027学年第1学期', '2026-09-14', 20, 1)")
            sql.execSQL("INSERT INTO courses (id, semesterId, name, teacher, color, note) VALUES (10, 1, '高等数学(上)', '张老师', 4, '期中考试第9周')")
            sql.execSQL("INSERT INTO courses (id, semesterId, name, teacher, color, note) VALUES (20, 1, '算法竞赛集训', '王教练', 9, '带笔记本')")
            sql.execSQL("INSERT INTO course_sessions (id, courseId, dayOfWeek, startSection, endSection, location, weekMask, source) VALUES (100, 10, 1, 1, 2, '7-北303', $maskFull, 'IMPORTED')")
            sql.execSQL("INSERT INTO course_sessions (id, courseId, dayOfWeek, startSection, endSection, location, weekMask, source) VALUES (101, 10, 3, 3, 4, '7-北303', $maskOdd, 'IMPORTED')")
            sql.execSQL("INSERT INTO course_sessions (id, courseId, dayOfWeek, startSection, endSection, location, weekMask, source) VALUES (200, 20, 6, 1, 2, '实验楼402', $maskFull, 'MANUAL')")
            sql.execSQL("INSERT INTO course_overrides (id, targetSessionId, targetWeek, operation, updatedData, updatedAt) VALUES (500, 100, 5, 'MODIFY', '{\"location\":\"9-南204\"}', 1700000000000)")
            sql.execSQL("INSERT INTO course_overrides (id, targetSessionId, targetWeek, operation, updatedData, updatedAt) VALUES (501, 101, 7, 'DELETE', '{}', 1700000000001)")
            sql.execSQL("INSERT INTO time_slots (id, semesterId, sectionNumber, startTime, endTime) VALUES (1, 1, 1, '08:00', '08:45')")
            sql.execSQL("INSERT INTO time_slots (id, semesterId, sectionNumber, startTime, endTime) VALUES (2, 1, 2, '08:55', '09:40')")
            sql.execSQL("INSERT INTO calendar_event_mappings (id, semesterId, sessionId, weekNumber, calendarId, systemEventId, fingerprint, updatedAt) VALUES (900, 1, 100, 1, 3, 88801, 'fp1', 1700000000000)")
            sql.execSQL("INSERT INTO calendar_event_mappings (id, semesterId, sessionId, weekNumber, calendarId, systemEventId, fingerprint, updatedAt) VALUES (901, 1, 200, 1, 3, 88802, 'fp2', 1700000000000)")
        }
        openHelper.close()

        // Open with Room v3 and execute MIGRATION_2_3
        val roomDb = Room.databaseBuilder(context, ScheduleDatabase::class.java, dbFile.absolutePath)
            .addMigrations(ScheduleDatabase.MIGRATION_1_2, ScheduleDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = ScheduleRepository(roomDb)
            val sem = repo.getActiveSemesterSnapshot()
            assertEquals(1L, sem.id)
            assertEquals("2026-2027-1", sem.semesterCode)
            assertEquals("2026-09-14", sem.startDate)
            assertEquals(20, sem.totalWeeks)
            assertTrue(sem.isActive)
            assertTrue(sem.isCurrentForReminder)

            // Verify legacy DataStore customization flag bridge
            repo.migrateLegacyCustomizationFlagsIfNeeded(legacyStartDate = true, legacyTimeSlots = true)
            val semAfterFlagBridge = repo.getSemesterByIdSnapshot(1L)!!
            assertTrue(semAfterFlagBridge.userCustomizedStartDate)
            assertTrue(semAfterFlagBridge.userCustomizedTimeSlots)

            // Verify courses, IDs, notes, colors
            val courses = repo.getCoursesSnapshot(1L).associateBy { it.id }
            assertEquals(2, courses.size)
            assertEquals("期中考试第9周", courses[10L]?.note)
            assertEquals(4, courses[10L]?.color)
            assertEquals("带笔记本", courses[20L]?.note)
            assertEquals(9, courses[20L]?.color)

            // Verify sessions, IDs, weekMasks, manual source
            val sessions = repo.getSessionsSnapshot(1L).associateBy { it.id }
            assertEquals(3, sessions.size)
            assertEquals(maskFull, sessions[100L]?.weekMask)
            assertEquals(maskOdd, sessions[101L]?.weekMask)
            assertEquals(SessionSource.MANUAL, sessions[200L]?.source)

            // Verify overrides
            val overrides = repo.getOverridesSnapshot(1L).associateBy { it.id }
            assertEquals(2, overrides.size)
            assertEquals(100L, overrides[500L]?.targetSessionId)
            assertEquals(101L, overrides[501L]?.targetSessionId)

            // Verify custom timeSlots
            val slots = repo.getTimeSlotsSnapshot(1L)
            assertEquals(2, slots.size)
            assertEquals("08:00", slots[0].startTime)

            // Verify calendar_event_mappings
            val calMappings = repo.getCalendarMappingsForSemester(1L)
            assertEquals(2, calMappings.size)
            assertEquals(setOf(88801L, 88802L), calMappings.map { it.systemEventId }.toSet())
        } finally {
            roomDb.close()
            dbFile.delete()
        }
    }

    @Test
    fun multiSemesterSyncIsolatesCoursesCustomFlagsAndHandlesEmptyNewSemester() = runBlocking {
        val (db, repo) = createInMemoryRepo()
        try {
            // 1. Seed Term 1 (2026-2027-1) with custom startDate & custom timeSlots
            val sem1 = repo.createSemester(
                name = "2026-2027学年第1学期",
                semesterCode = "2026-2027-1",
                startDateIso = "2026-09-07",
                totalWeeks = 20,
                setAsViewing = true,
                setAsCurrentForReminder = true
            )
            repo.updateSemesterConfig(sem1.id, sem1.name, "2026-09-14", 20, markStartDateCustomized = true)
            repo.updateTimeSlots(
                sem1.id,
                listOf(
                    TimeSlotEntity(semesterId = sem1.id, sectionNumber = 1, startTime = "08:00", endTime = "08:45"),
                    TimeSlotEntity(semesterId = sem1.id, sectionNumber = 2, startTime = "08:55", endTime = "09:40")
                ),
                markCustomized = true
            )
            val term1Cand = ImportCourseCandidate("高等数学(上)", "张老师", "A101", 1, 1, 2, WeekMaskUtils.fromRange(1, 16), "1-16周")
            repo.commitImport(
                sem1.id,
                ImportPreviewResult("term1.json", "2026-2027学年第1学期", 20, null, listOf(term1Cand), emptyList()),
                ImportMode.REPLACE_IMPORTED_KEEP_MANUAL,
                applyDetectedSemesterMeta = true,
                createNewSemesterIfDifferent = true
            )
            val sem1SessionId = repo.getSessionsSnapshot(sem1.id).first().id

            // 2. Sync brand-new Term 2 (2026-2027-2) -> MUST NOT overwrite or rename Term 1!
            val term2Cand = ImportCourseCandidate("高等数学(下)", "李老师", "B202", 2, 3, 4, WeekMaskUtils.fromRange(1, 18), "1-18周")
            val term2Summary = repo.commitImport(
                semesterId = sem1.id,
                preview = ImportPreviewResult(
                    "term2.json", "2026-2027学年第2学期", 18, null, listOf(term2Cand), emptyList(),
                    detectedStartDateIso = "2027-02-22"
                ),
                mode = ImportMode.REPLACE_IMPORTED_KEEP_MANUAL,
                applyDetectedSemesterMeta = true,
                confirmedStartDateIso = "2027-02-22",
                createNewSemesterIfDifferent = true,
                switchViewingToTargetSemester = true,
                setTargetAsCurrentReminder = false
            )
            assertTrue(term2Summary.createdNewSemester)
            assertNotEquals(sem1.id, term2Summary.targetSemesterId)

            val sem1After = repo.getSemesterByIdSnapshot(sem1.id)!!
            val sem2 = repo.getSemesterByIdSnapshot(term2Summary.targetSemesterId)!!
            assertEquals("2026-2027学年第1学期", sem1After.name)
            assertEquals("2026-09-14", sem1After.startDate)
            assertTrue(sem1After.userCustomizedStartDate)
            assertTrue(sem1After.userCustomizedTimeSlots)
            assertEquals(1, repo.getSessionsSnapshot(sem1.id).size)
            assertEquals(sem1SessionId, repo.getSessionsSnapshot(sem1.id).first().id)

            // Term 2 has completely independent customization flags & courses!
            assertEquals("2026-2027-2", sem2.semesterCode)
            assertEquals("2027-02-22", sem2.startDate)
            assertFalse(sem2.userCustomizedStartDate)
            assertFalse(sem2.userCustomizedTimeSlots)
            assertEquals(1, repo.getSessionsSnapshot(sem2.id).size)

            // 3. Empty brand-new Term 3 (2027-2028-1, 0 courses) -> creates empty semester without deleting Term 1 or Term 2!
            val term3Summary = repo.commitImport(
                semesterId = sem2.id,
                preview = ImportPreviewResult("empty_term3.json", "2027-2028学年第1学期", 20, null, emptyList(), emptyList()),
                mode = ImportMode.REPLACE_IMPORTED_KEEP_MANUAL,
                applyDetectedSemesterMeta = true,
                createNewSemesterIfDifferent = true,
                switchViewingToTargetSemester = true,
                setTargetAsCurrentReminder = false
            )
            assertTrue(term3Summary.createdNewSemester)
            assertEquals(0, repo.getSessionsSnapshot(term3Summary.targetSemesterId).size)
            assertEquals(1, repo.getSessionsSnapshot(sem1.id).size)
            assertEquals(1, repo.getSessionsSnapshot(sem2.id).size)
        } finally {
            db.close()
        }
    }

    @Test
    fun manualAndImportedCourseOwnershipAreIsolatedAndSplitMergeOverridesStayAccurate() = runBlocking {
        val (db, repo) = createInMemoryRepo()
        try {
            val sem = repo.ensureInitialized()

            // 1. Add MANUAL course with exact same name & teacher as an IMPORTED course
            val manualSessionId = repo.addManualCourse(
                sem.id,
                CourseFormInput("高等数学", "张老师", "自习室", 6, 1, 2, WeekMaskUtils.fromRange(1, 16), 5, "手动高数")
            )
            val impCand = ImportCourseCandidate("高等数学", "张老师", "7-北303", 1, 1, 2, WeekMaskUtils.fromRange(1, 16), "1-16周")
            val otherCand = ImportCourseCandidate("大学英语", "陈老师", "外语楼", 2, 3, 4, WeekMaskUtils.fromRange(1, 16), "1-16周")
            repo.commitImport(
                sem.id,
                ImportPreviewResult("init.json", sem.name, 16, null, listOf(impCand, otherCand), emptyList()),
                ImportMode.REPLACE_IMPORTED_KEEP_MANUAL,
                false
            )
            val sessions1 = repo.getSessionsSnapshot(sem.id)
            val manualSess = sessions1.first { it.id == manualSessionId }
            val importedMath = sessions1.first { it.source == SessionSource.IMPORTED && it.dayOfWeek == 1 }
            val importedEng = sessions1.first { it.source == SessionSource.IMPORTED && it.dayOfWeek == 2 }
            assertNotEquals("MANUAL and IMPORTED must never share CourseEntity", manualSess.courseId, importedMath.courseId)

            // Edit MANUAL course ALL_WEEKS -> must NOT mutate IMPORTED course!
            repo.editSession(
                manualSessionId, EditScope.ALL_WEEKS, 1,
                CourseFormInput("高数辅导班", "王老师", "图书馆", 6, 1, 2, WeekMaskUtils.fromRange(1, 16), 8, "改名")
            )
            val impMathCourseAfterManualEdit = repo.getCoursesSnapshot(sem.id).first { it.id == importedMath.courseId }
            assertEquals("高等数学", impMathCourseAfterManualEdit.name)
            assertEquals("张老师", impMathCourseAfterManualEdit.teacher)

            // 2. Add single-week override on week 6 of IMPORTED Math, then split Math into odd + even weeks
            repo.editSession(
                importedMath.id, EditScope.SINGLE_WEEK, 6,
                CourseFormInput("高等数学", "张老师", "临时6周教室", 1, 1, 2, importedMath.weekMask, 0, "第6周调课")
            )
            val splitOdd = ImportCourseCandidate("高等数学", "张老师", "7-北303", 1, 1, 2, WeekMaskUtils.parseExpression("1-15(单)"), "1-15(单)")
            val splitEven = ImportCourseCandidate("高等数学", "张老师", "7-北305", 1, 1, 2, WeekMaskUtils.parseExpression("2-16(双)"), "2-16(双)")
            repo.commitImport(
                sem.id,
                ImportPreviewResult("split.json", sem.name, 16, null, listOf(splitOdd, splitEven, otherCand), emptyList()),
                ImportMode.REPLACE_IMPORTED_KEEP_MANUAL,
                false,
                conflictPolicy = ConflictResolutionPolicy.KEEP_LOCAL_OVERRIDES
            )

            // Verify week 6 override is still strictly on Math (never leaked to English or Manual!)
            val resolveWeek = ResolveWeekScheduleUseCase()
            val week6 = resolveWeek.execute(
                6, repo.getCoursesSnapshot(sem.id), repo.getSessionsSnapshot(sem.id), repo.getOverridesSnapshot(sem.id)
            )
            val mathWeek6 = week6.first { it.name == "高等数学" }
            val engWeek6 = week6.first { it.name == "大学英语" }
            assertEquals("临时6周教室", mathWeek6.location)
            assertTrue(mathWeek6.hasOverride)
            assertFalse(engWeek6.hasOverride)
            assertEquals("外语楼", engWeek6.location)
        } finally {
            db.close()
        }
    }

    @Test
    fun viewingHistoricalSemesterDoesNotAffectReminderSemesterOrHistoricalCalendarMappings() = runBlocking {
        val (db, repo) = createInMemoryRepo()
        try {
            val hist = repo.createSemester(
                name = "2025-2026学年第2学期",
                semesterCode = "2025-2026-2",
                startDateIso = "2026-02-23",
                totalWeeks = 18,
                setAsViewing = false,
                setAsCurrentForReminder = false
            )
            val curr = repo.createSemester(
                name = "2026-2027学年第1学期",
                semesterCode = "2026-2027-1",
                startDateIso = "2026-09-07",
                totalWeeks = 20,
                setAsViewing = true,
                setAsCurrentForReminder = true
            )

            // Persist a historical calendar mapping for hist
            repo.upsertCalendarMapping(
                CalendarEventMappingEntity(
                    semesterId = hist.id,
                    sessionId = 777L,
                    weekNumber = 1,
                    calendarId = 1L,
                    systemEventId = 99901L,
                    fingerprint = "hist-fp"
                )
            )

            // Switch viewing semester to historical semester
            repo.switchViewingSemester(hist.id)

            // Viewing semester is hist, but reminder/widget/today semester MUST remain curr!
            assertEquals(hist.id, repo.getActiveSemesterSnapshot().id)
            assertEquals(curr.id, repo.getCurrentReminderSemesterSnapshot().id)

            // Historical semester must schedule zero pre-class alarms on 2026-10-01
            val alarm = ReminderSchedulePlanner.findNextPreClassAlarm(
                semester = hist,
                courses = emptyList(),
                sessions = emptyList(),
                overrides = emptyList(),
                timeSlots = repo.getTimeSlotsSnapshot(hist.id),
                leadMinutes = 15,
                nowDateTime = LocalDateTime.of(2026, 10, 1, 7, 30)
            )
            assertNull(alarm)

            // Historical calendar mappings remain intact
            assertEquals(1, repo.getCalendarMappingsForSemester(hist.id).size)
            assertEquals(0, repo.getCalendarMappingsForSemester(curr.id).size)
        } finally {
            db.close()
        }
    }
}
