package com.personal.campus.schedule

import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.personal.campus.schedule.data.importer.ConflictResolutionPolicy
import com.personal.campus.schedule.data.importer.JwxtSyncStateMachine
import com.personal.campus.schedule.data.importer.RemovedCourseConflictPolicy
import com.personal.campus.schedule.data.local.database.ScheduleDatabase
import com.personal.campus.schedule.data.local.entity.CourseOverrideEntity
import com.personal.campus.schedule.data.local.entity.OverrideOperation
import com.personal.campus.schedule.data.local.entity.SessionSource
import com.personal.campus.schedule.data.repository.CourseFormInput
import com.personal.campus.schedule.data.repository.ScheduleRepository
import com.personal.campus.schedule.domain.model.EditScope
import com.personal.campus.schedule.domain.model.ImportCourseCandidate
import com.personal.campus.schedule.domain.model.ImportMode
import com.personal.campus.schedule.domain.model.ImportPreviewResult
import com.personal.campus.schedule.domain.usecase.ResolveWeekScheduleUseCase
import com.personal.campus.schedule.util.WeekMaskUtils
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Real Room SQLite & Android 15 Emulator instrumented verification for V1.5.0 Phase 1:
 * 1. Repeated sync & JSON <-> Excel alternating sync preserve exact DB session IDs and course IDs.
 * 2. Location/teacher/time/week updates do NOT cascade-delete CourseOverrideEntitys or CourseEntity notes.
 * 3. Conflict resolution (KEEP_LOCAL_OVERRIDES converts removed overridden session to MANUAL vs ACCEPT_OFFICIAL_OVERWRITE).
 * 4. Partial API payload blocks automatic destructive deletion inside repository.
 * 5. Delete ALL_WEEKS cleans up SINGLE_WEEK overrides and leaves 0 ghost courses.
 * 6. Room transaction failure rolls back all partial writes atomically.
 * 7. Real V1.4.1 (Room v2) desensitized database copy upgrades & syncs with zero data loss.
 */
@RunWith(AndroidJUnit4::class)
class V150DiffSyncAndDataProtectionInstrumentedTest {

    private fun createInMemoryRepo(): Pair<ScheduleDatabase, ScheduleRepository> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, ScheduleDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        return db to ScheduleRepository(db)
    }

    @Test
    fun diffSyncPreservesUnchangedIdsManualCoursesNotesAndOverridesAcrossJsonAndExcel() = runBlocking {
        val (db, repo) = createInMemoryRepo()
        try {
            val semester = repo.ensureInitialized()
            val manualId = repo.addManualCourse(
                semester.id,
                CourseFormInput("自习竞赛", "自我", "图书馆", 6, 1, 2, WeekMaskUtils.fromRange(1, 16), 7, "手动笔记")
            )

            // Initial JSON sync
            val cMath = ImportCourseCandidate("高等数学(上)", "张老师", "7-北303", 1, 1, 2, WeekMaskUtils.fromRange(1, 16), "1-16周")
            val cPhys = ImportCourseCandidate("大学物理", "李老师", "4-南201", 2, 3, 4, WeekMaskUtils.fromRange(1, 16), "1-16周")
            val preview1 = ImportPreviewResult("sync.json", semester.name, 16, null, listOf(cMath, cPhys), emptyList())

            repo.commitImport(semester.id, preview1, ImportMode.REPLACE_IMPORTED_KEEP_MANUAL, false)

            val sessionsAfter1 = repo.getSessionsSnapshot(semester.id)
            val mathSession1 = sessionsAfter1.first { it.location == "7-北303" }
            val physSession1 = sessionsAfter1.first { it.location == "4-南201" }

            // Add single-week override on week 5 of Math & week 6 delete on Physics
            repo.editSession(
                mathSession1.id, EditScope.SINGLE_WEEK, 5,
                CourseFormInput("高等数学(上)", "张老师", "临时教室9-101", 1, 1, 2, mathSession1.weekMask, 0, "周五调课")
            )
            repo.deleteSession(physSession1.id, EditScope.SINGLE_WEEK, 6)

            // Alternating Excel sync: Math unchanged (only whitespace/parens differ), Physics room changed to 4-南505
            val cMathExcel = ImportCourseCandidate("高等数学（上） ", " 张老师 ", "  7-北303  ", 1, 1, 2, WeekMaskUtils.fromRange(1, 16), "1-16周")
            val cPhysChanged = ImportCourseCandidate("大学物理", "李老师", "4-南505", 2, 3, 4, WeekMaskUtils.fromRange(1, 16), "1-16周")
            val preview2 = ImportPreviewResult("sync.xlsx", semester.name, 16, null, listOf(cMathExcel, cPhysChanged), emptyList())

            val summary = repo.commitImport(
                semester.id, preview2, ImportMode.REPLACE_IMPORTED_KEEP_MANUAL, false,
                conflictPolicy = ConflictResolutionPolicy.KEEP_LOCAL_OVERRIDES
            )

            assertEquals(0, summary.insertedCount)
            assertEquals(1, summary.unchangedCount)
            assertEquals(1, summary.updatedCount)
            assertEquals(2, summary.preservedOverrideCount)

            val sessionsAfter2 = repo.getSessionsSnapshot(semester.id)
            assertEquals(3, sessionsAfter2.size) // 2 imported + 1 manual
            // Unchanged Math session kept exact ID!
            assertTrue(sessionsAfter2.any { it.id == mathSession1.id })
            // Updated Physics session ALSO kept exact ID!
            val physSession2 = sessionsAfter2.first { it.id == physSession1.id }
            assertEquals("4-南505", physSession2.location)
            // Manual course untouched!
            assertTrue(sessionsAfter2.any { it.id == manualId && it.source == SessionSource.MANUAL })
            // Both overrides survived!
            val overridesAfter2 = repo.getOverridesSnapshot(semester.id)
            assertEquals(2, overridesAfter2.size)
        } finally {
            db.close()
        }
    }

    @Test
    fun officialRemovalWithLocalOverrideConvertsToManualWhenKeepingLocalOverrides() = runBlocking {
        val (db, repo) = createInMemoryRepo()
        try {
            val semester = repo.ensureInitialized()
            val c1 = ImportCourseCandidate("选修课A", "周老师", "1-101", 3, 5, 6, WeekMaskUtils.fromRange(1, 12), "1-12周")
            val c2 = ImportCourseCandidate("必修课B", "吴老师", "2-202", 4, 1, 2, WeekMaskUtils.fromRange(1, 16), "1-16周")
            repo.commitImport(
                semester.id,
                ImportPreviewResult("init.json", semester.name, 16, null, listOf(c1, c2), emptyList()),
                ImportMode.REPLACE_IMPORTED_KEEP_MANUAL,
                false
            )

            val s1 = repo.getSessionsSnapshot(semester.id).first { it.location == "1-101" }
            repo.editSession(
                s1.id, EditScope.SINGLE_WEEK, 4,
                CourseFormInput("选修课A", "周老师", "自习室", 3, 5, 6, s1.weekMask, 0, "保留笔记")
            )

            // Official drops c1, keeps c2:
            // 1) Default UNDECIDED must REFUSE silent conversion to an active reminder-triggering MANUAL course!
            var refusedUndecided = false
            try {
                repo.commitImport(
                    semester.id,
                    ImportPreviewResult("next.json", semester.name, 16, null, listOf(c2), emptyList()),
                    ImportMode.REPLACE_IMPORTED_KEEP_MANUAL,
                    false,
                    conflictPolicy = ConflictResolutionPolicy.KEEP_LOCAL_OVERRIDES,
                    allowDestructiveDelete = true,
                    removedConflictPolicy = RemovedCourseConflictPolicy.UNDECIDED
                )
            } catch (_: IllegalStateException) {
                refusedUndecided = true
            }
            assertTrue("Must refuse silent conversion when user has not decided", refusedUndecided)
            assertEquals(SessionSource.IMPORTED, repo.getSessionsSnapshot(semester.id).first { it.id == s1.id }.source)

            // 2) Only when user explicitly picks KEEP_AS_MANUAL does it convert and preserve overrides!
            val summary = repo.commitImport(
                semester.id,
                ImportPreviewResult("next.json", semester.name, 16, null, listOf(c2), emptyList()),
                ImportMode.REPLACE_IMPORTED_KEEP_MANUAL,
                false,
                conflictPolicy = ConflictResolutionPolicy.KEEP_LOCAL_OVERRIDES,
                allowDestructiveDelete = true,
                removedConflictPolicy = RemovedCourseConflictPolicy.KEEP_AS_MANUAL
            )

            assertEquals(1, summary.convertedToManualCount)
            val s1After = repo.getSessionsSnapshot(semester.id).first { it.id == s1.id }
            assertEquals(SessionSource.MANUAL, s1After.source)
            assertEquals(1, repo.getOverridesSnapshot(semester.id).size)
        } finally {
            db.close()
        }
    }

    @Test
    fun incompletePayloadBlocksDestructiveDeletionInRepository() = runBlocking {
        val (db, repo) = createInMemoryRepo()
        try {
            val semester = repo.ensureInitialized()
            val fullList = (1..6).map { day ->
                ImportCourseCandidate("课程$day", "师$day", "室$day", day, 1, 2, WeekMaskUtils.fromRange(1, 16), "1-16周")
            }
            repo.commitImport(
                semester.id,
                ImportPreviewResult("full.json", semester.name, 16, null, fullList, emptyList()),
                ImportMode.REPLACE_IMPORTED_KEEP_MANUAL,
                false
            )

            // Partial payload returns only 3 courses (50% - would have been missed by <50% threshold!)
            val partial = fullList.take(3)
            val previewPartial = ImportPreviewResult("partial.json", semester.name, 16, null, partial, emptyList())
            val decision = JwxtSyncStateMachine.evaluateSyncConfirmation(
                preview = previewPartial,
                existingCourses = repo.getCoursesSnapshot(semester.id),
                existingSessions = repo.getSessionsSnapshot(semester.id),
                existingOverrides = repo.getOverridesSnapshot(semester.id),
                currentSemesterName = semester.name
            )
            assertFalse(decision.allowDestructiveDelete)

            val summary = repo.commitImport(
                semester.id,
                previewPartial,
                ImportMode.REPLACE_IMPORTED_KEEP_MANUAL,
                false,
                allowDestructiveDelete = decision.allowDestructiveDelete
            )
            assertEquals(3, summary.blockedDeleteCount)
            assertEquals(6, repo.getSessionsSnapshot(semester.id).size)
        } finally {
            db.close()
        }
    }

    @Test
    fun deleteAllWeeksAfterSingleWeekEditLeavesZeroGhostCourses() = runBlocking {
        val (db, repo) = createInMemoryRepo()
        try {
            val semester = repo.ensureInitialized()
            val c1 = ImportCourseCandidate("计算机网络", "郑老师", "5-101", 2, 3, 4, WeekMaskUtils.fromRange(1, 16), "1-16周")
            repo.commitImport(
                semester.id,
                ImportPreviewResult("init.json", semester.name, 16, null, listOf(c1), emptyList()),
                ImportMode.REPLACE_IMPORTED_KEEP_MANUAL,
                false
            )
            val s1 = repo.getSessionsSnapshot(semester.id).first()

            // Single-week edit on week 5
            repo.editSession(
                s1.id, EditScope.SINGLE_WEEK, 5,
                CourseFormInput("计算机网络", "郑老师", "5-999", 2, 3, 4, s1.weekMask, 0, "")
            )
            // Now delete ALL weeks
            repo.deleteSession(s1.id, EditScope.ALL_WEEKS, 5)

            // Single-week override must be cleaned up and ResolveWeekScheduleUseCase returns empty for week 5!
            val resolveWeek = ResolveWeekScheduleUseCase()
            val week5 = resolveWeek.execute(
                5,
                repo.getCoursesSnapshot(semester.id),
                repo.getSessionsSnapshot(semester.id),
                repo.getOverridesSnapshot(semester.id)
            )
            assertTrue(week5.isEmpty())
            val overrides = repo.getOverridesSnapshot(semester.id)
            assertEquals(1, overrides.size)
            assertEquals(OverrideOperation.DELETE, overrides[0].operation)
            assertEquals(null, overrides[0].targetWeek)
        } finally {
            db.close()
        }
    }

    @Test
    fun roomTransactionFailureRollsBackAllChangesAtomically() = runBlocking {
        val (db, repo) = createInMemoryRepo()
        try {
            val semester = repo.ensureInitialized()
            val c1 = ImportCourseCandidate("原有课程", "张老师", "1-101", 1, 1, 2, WeekMaskUtils.fromRange(1, 16), "1-16周")
            repo.commitImport(
                semester.id,
                ImportPreviewResult("init.json", semester.name, 16, null, listOf(c1), emptyList()),
                ImportMode.REPLACE_IMPORTED_KEEP_MANUAL,
                false
            )
            val beforeSessions = repo.getSessionsSnapshot(semester.id)
            assertEquals(1, beforeSessions.size)

            // Simulate a failure mid-transaction after inserting a dummy course
            var rolledBack = false
            try {
                db.runInTransaction {
                    db.openHelper.writableDatabase.execSQL(
                        "INSERT INTO courses (semesterId, name, teacher, color, note) VALUES (${semester.id}, '事务测试课', '李老师', 0, '')"
                    )
                    throw IllegalStateException("Simulated DB write failure")
                }
            } catch (_: IllegalStateException) {
                rolledBack = true
            }

            assertTrue(rolledBack)
            val afterCourses = repo.getCoursesSnapshot(semester.id)
            assertEquals(1, afterCourses.size)
            assertEquals("原有课程", afterCourses[0].name)
        } finally {
            db.close()
        }
    }

    @Test
    fun realV141DatabaseCopyUpgradesAndSyncsNonDestructively() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dbFile = File(context.cacheDir, "v141_desensitized_copy.db")
        if (dbFile.exists()) dbFile.delete()

        // 1. Create a real SQLite database file using exact V1.4.1 Room v2 schema & populate desensitized V1.4.1 rows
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
        openHelper.writableDatabase.use { sqlDb ->
            sqlDb.execSQL("INSERT INTO semesters (id, name, startDate, totalWeeks, isActive) VALUES (1, '2026-2027学年第1学期', '2026-09-07', 20, 1)")
            sqlDb.execSQL("INSERT INTO courses (id, semesterId, name, teacher, color, note) VALUES (10, 1, '高等数学', '张老师', 2, 'V1.4.1备注')")
            sqlDb.execSQL("INSERT INTO course_sessions (id, courseId, dayOfWeek, startSection, endSection, location, weekMask, source) VALUES (100, 10, 1, 1, 2, '7-北303', ${WeekMaskUtils.fromRange(1, 16)}, 'IMPORTED')")
            sqlDb.execSQL("INSERT INTO course_overrides (id, targetSessionId, targetWeek, operation, updatedData, updatedAt) VALUES (500, 100, 5, 'MODIFY', '{\"location\":\"9-南101\"}', 1700000000000)")
        }
        openHelper.close()

        // 2. Open with V1.5.0 Room v3 ScheduleDatabase (MIGRATION_2_3) and run diff sync
        val roomDb = Room.databaseBuilder(context, ScheduleDatabase::class.java, dbFile.absolutePath)
            .addMigrations(ScheduleDatabase.MIGRATION_1_2, ScheduleDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = ScheduleRepository(roomDb)
            val incoming = listOf(
                ImportCourseCandidate("高等数学", "张老师", "7-北303", 1, 1, 2, WeekMaskUtils.fromRange(1, 16), "1-16周")
            )
            val summary = repo.commitImport(
                1L,
                ImportPreviewResult("v150_sync.json", "2026-2027学年第1学期", 20, null, incoming, emptyList()),
                ImportMode.REPLACE_IMPORTED_KEEP_MANUAL,
                false
            )
            assertEquals(1, summary.unchangedCount)
            assertEquals(100L, repo.getSessionsSnapshot(1L).first().id)
            assertEquals("V1.4.1备注", repo.getCoursesSnapshot(1L).first().note)
            assertEquals(1, repo.getOverridesSnapshot(1L).size)
        } finally {
            roomDb.close()
            dbFile.delete()
        }
    }
}
