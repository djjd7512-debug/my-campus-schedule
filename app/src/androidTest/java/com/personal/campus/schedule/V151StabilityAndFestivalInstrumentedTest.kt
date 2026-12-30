package com.personal.campus.schedule

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.personal.campus.schedule.data.importer.ConflictResolutionPolicy
import com.personal.campus.schedule.data.local.database.ScheduleDatabase
import com.personal.campus.schedule.data.preferences.AppPreferences
import com.personal.campus.schedule.data.repository.CourseFormInput
import com.personal.campus.schedule.data.repository.ScheduleRepository
import com.personal.campus.schedule.domain.calendar.FestivalThemeId
import com.personal.campus.schedule.domain.model.EditScope
import com.personal.campus.schedule.domain.model.ImportCourseCandidate
import com.personal.campus.schedule.domain.model.ImportMode
import com.personal.campus.schedule.domain.model.ImportPreviewResult
import com.personal.campus.schedule.domain.usecase.ResolveWeekScheduleUseCase
import com.personal.campus.schedule.util.WeekMaskUtils
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Android 15 Emulator instrumentation tests for V1.5.1:
 * 1. Split, merge, and odd/even week transitions preserve ALL_WEEKS & SINGLE_WEEK local overrides
 *    without ghost weeks or lost edits.
 * 2. Historical semesters, manual courses, and user settings remain intact during sync.
 * 3. Festival decoration, animation, and preview preferences persist reliably in DataStore.
 */
@RunWith(AndroidJUnit4::class)
class V151StabilityAndFestivalInstrumentedTest {

    private fun createInMemoryRepo(): Pair<ScheduleDatabase, ScheduleRepository> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, ScheduleDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        return db to ScheduleRepository(db)
    }

    @Test
    fun splitMergeAndOddEvenWeekTransitionsPreserveAllAndSingleWeekOverridesWithoutGhosting() = runBlocking {
        val (db, repo) = createInMemoryRepo()
        try {
            val sem = repo.ensureInitialized()
            val fullMask = WeekMaskUtils.fromRange(1, 16)
            val oddMask = WeekMaskUtils.parseExpression("1-15(单)")
            val evenMask = WeekMaskUtils.parseExpression("2-16(双)")

            // Initial sync: 4 courses including target "高等数学" (1-16 weeks)
            val initial = ImportPreviewResult(
                fileName = "init.json",
                detectedSemesterName = sem.name,
                detectedMaxWeek = 16,
                sheetRemark = null,
                candidates = listOf(
                    ImportCourseCandidate("高等数学", "张老师", "7-北303", 1, 1, 2, fullMask, "1-16周"),
                    ImportCourseCandidate("大学物理", "李老师", "7-北304", 2, 1, 2, fullMask, "1-16周"),
                    ImportCourseCandidate("线性代数", "王老师", "7-北305", 3, 1, 2, fullMask, "1-16周"),
                    ImportCourseCandidate("数据结构", "赵老师", "7-北306", 4, 1, 2, fullMask, "1-16周")
                ),
                warnings = emptyList(),
                detectedStartDateIso = "2026-09-07"
            )
            repo.commitImport(
                semesterId = sem.id,
                preview = initial,
                mode = ImportMode.REPLACE_IMPORTED_KEEP_MANUAL,
                applyDetectedSemesterMeta = false
            )

            val activeSemId = sem.id
            val mathCourse = repo.getCoursesSnapshot(activeSemId).first { it.name == "高等数学" }
            val mathSession = repo.getSessionsSnapshot(activeSemId).first { it.courseId == mathCourse.id }

            // User applies BOTH an ALL_WEEKS room/note edit AND a SINGLE_WEEK week-4 location override
            repo.editSession(
                sessionId = mathSession.id,
                scope = EditScope.ALL_WEEKS,
                targetWeek = 1,
                input = CourseFormInput(
                    name = mathCourse.name,
                    teacher = mathCourse.teacher,
                    location = "自定义-A101",
                    dayOfWeek = 1,
                    startSection = 1,
                    endSection = 2,
                    weekMask = fullMask,
                    colorIndex = mathCourse.color,
                    note = "期中带计算器"
                )
            )
            repo.editSession(
                sessionId = mathSession.id,
                scope = EditScope.SINGLE_WEEK,
                targetWeek = 4,
                input = CourseFormInput(
                    name = mathCourse.name,
                    teacher = mathCourse.teacher,
                    location = "临时-阶梯教室",
                    dayOfWeek = 1,
                    startSection = 1,
                    endSection = 2,
                    weekMask = fullMask,
                    colorIndex = mathCourse.color,
                    note = "期中带计算器"
                )
            )

            // 1. Official SPLIT: 1-16周 splits into 1-15(单) + 2-16(双)
            val splitPreview = initial.copy(
                fileName = "split.json",
                candidates = listOf(
                    ImportCourseCandidate("高等数学", "张老师", "7-北303", 1, 1, 2, oddMask, "1-15(单)"),
                    ImportCourseCandidate("高等数学", "张老师", "7-北303", 1, 1, 2, evenMask, "2-16(双)"),
                    ImportCourseCandidate("大学物理", "李老师", "7-北304", 2, 1, 2, fullMask, "1-16周"),
                    ImportCourseCandidate("线性代数", "王老师", "7-北305", 3, 1, 2, fullMask, "1-16周"),
                    ImportCourseCandidate("数据结构", "赵老师", "7-北306", 4, 1, 2, fullMask, "1-16周")
                )
            )
            repo.commitImport(
                semesterId = activeSemId,
                preview = splitPreview,
                mode = ImportMode.REPLACE_IMPORTED_KEEP_MANUAL,
                applyDetectedSemesterMeta = false,
                conflictPolicy = ConflictResolutionPolicy.KEEP_LOCAL_OVERRIDES
            )

            val coursesAfterSplit = repo.getCoursesSnapshot(activeSemId)
            val sessionsAfterSplit = repo.getSessionsSnapshot(activeSemId)
            val overridesAfterSplit = repo.getOverridesSnapshot(activeSemId)
            val resolver = ResolveWeekScheduleUseCase()

            // Week 3 (odd): MUST show exactly ONE 高等数学 session with ALL_WEEKS custom room, NO duplicate ghost from even part!
            val week3Math = resolver.execute(
                targetWeek = 3, courses = coursesAfterSplit, sessions = sessionsAfterSplit, overrides = overridesAfterSplit, includeNonCurrentWeek = false
            ).filter { it.name == "高等数学" }
            assertEquals("Odd week must show exactly 1 session after split (no ghost from ALL_WEEKS weekMask)", 1, week3Math.size)
            assertEquals("自定义-A101", week3Math.first().location)

            // Week 4 (even): MUST show exactly ONE 高等数学 session preserving SINGLE_WEEK override "临时-阶梯教室"!
            val week4Math = resolver.execute(
                targetWeek = 4, courses = coursesAfterSplit, sessions = sessionsAfterSplit, overrides = overridesAfterSplit, includeNonCurrentWeek = false
            ).filter { it.name == "高等数学" }
            assertEquals("Even week 4 must show exactly 1 session after split", 1, week4Math.size)
            assertEquals("临时-阶梯教室", week4Math.first().location)

            // Week 6 (even): MUST also carry the cloned ALL_WEEKS edit "自定义-A101"
            val week6Math = resolver.execute(
                targetWeek = 6, courses = coursesAfterSplit, sessions = sessionsAfterSplit, overrides = overridesAfterSplit, includeNonCurrentWeek = false
            ).filter { it.name == "高等数学" }
            assertEquals(1, week6Math.size)
            assertEquals("自定义-A101", week6Math.first().location)

            // 2. Official MERGE back into 1-16周
            repo.commitImport(
                semesterId = activeSemId,
                preview = initial.copy(fileName = "merged_back.json"),
                mode = ImportMode.REPLACE_IMPORTED_KEEP_MANUAL,
                applyDetectedSemesterMeta = false,
                conflictPolicy = ConflictResolutionPolicy.KEEP_LOCAL_OVERRIDES
            )
            val coursesAfterMerge = repo.getCoursesSnapshot(activeSemId)
            val sessionsAfterMerge = repo.getSessionsSnapshot(activeSemId)
            val overridesAfterMerge = repo.getOverridesSnapshot(activeSemId)

            val w3Merged = resolver.execute(
                targetWeek = 3, courses = coursesAfterMerge, sessions = sessionsAfterMerge, overrides = overridesAfterMerge, includeNonCurrentWeek = false
            ).filter { it.name == "高等数学" }
            val w4Merged = resolver.execute(
                targetWeek = 4, courses = coursesAfterMerge, sessions = sessionsAfterMerge, overrides = overridesAfterMerge, includeNonCurrentWeek = false
            ).filter { it.name == "高等数学" }
            val w6Merged = resolver.execute(
                targetWeek = 6, courses = coursesAfterMerge, sessions = sessionsAfterMerge, overrides = overridesAfterMerge, includeNonCurrentWeek = false
            ).filter { it.name == "高等数学" }

            assertEquals(1, w3Merged.size)
            assertEquals("自定义-A101", w3Merged.first().location)
            assertEquals(1, w4Merged.size)
            assertEquals("临时-阶梯教室", w4Merged.first().location)
            assertEquals(1, w6Merged.size)
            assertEquals("自定义-A101", w6Merged.first().location)

            // 3. Odd -> Even week switch on a course with ALL_WEEKS override must NOT lock course onto old odd weeks
            val physicsCourse = coursesAfterMerge.first { it.name == "大学物理" }
            val physicsSession = sessionsAfterMerge.first { it.courseId == physicsCourse.id }
            repo.editSession(
                sessionId = physicsSession.id,
                scope = EditScope.ALL_WEEKS,
                targetWeek = 1,
                input = CourseFormInput(
                    name = physicsCourse.name,
                    teacher = physicsCourse.teacher,
                    location = "物理实验室-自定义",
                    dayOfWeek = 2,
                    startSection = 1,
                    endSection = 2,
                    weekMask = fullMask,
                    colorIndex = physicsCourse.color,
                    note = "带实验报告"
                )
            )
            // Official changes 大学物理 from 1-16 to 2-16(双)
            val evenChangePreview = initial.copy(
                fileName = "even_change.json",
                candidates = listOf(
                    ImportCourseCandidate("高等数学", "张老师", "7-北303", 1, 1, 2, fullMask, "1-16周"),
                    ImportCourseCandidate("大学物理", "李老师", "7-北304", 2, 1, 2, evenMask, "2-16(双)"),
                    ImportCourseCandidate("线性代数", "王老师", "7-北305", 3, 1, 2, fullMask, "1-16周"),
                    ImportCourseCandidate("数据结构", "赵老师", "7-北306", 4, 1, 2, fullMask, "1-16周")
                )
            )
            repo.commitImport(
                semesterId = activeSemId,
                preview = evenChangePreview,
                mode = ImportMode.REPLACE_IMPORTED_KEEP_MANUAL,
                applyDetectedSemesterMeta = false,
                conflictPolicy = ConflictResolutionPolicy.KEEP_LOCAL_OVERRIDES
            )
            val cEnd = repo.getCoursesSnapshot(activeSemId)
            val sEnd = repo.getSessionsSnapshot(activeSemId)
            val oEnd = repo.getOverridesSnapshot(activeSemId)

            val w3Phys = resolver.execute(3, cEnd, sEnd, oEnd, false).filter { it.name == "大学物理" }
            val w4Phys = resolver.execute(4, cEnd, sEnd, oEnd, false).filter { it.name == "大学物理" }
            assertEquals("Odd week 3 should have NO 大学物理 after official changed it to even weeks", 0, w3Phys.size)
            assertEquals("Even week 4 should show 大学物理 with preserved local room", 1, w4Phys.size)
            assertEquals("物理实验室-自定义", w4Phys.first().location)
        } finally {
            db.close()
        }
    }

    @Test
    fun festivalPreferencesPersistCleanlyInDataStore() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = AppPreferences(context)
        val initial = prefs.settingsFlow.first()
        try {
            prefs.setFestivalDecorationEnabled(true)
            prefs.setFestivalAnimationEnabled(false)
            prefs.setFestivalPreviewThemeId(FestivalThemeId.CHRISTMAS.id)

            val updated = prefs.settingsFlow.first()
            assertTrue(updated.festivalDecorationEnabled)
            assertFalse(updated.festivalAnimationEnabled)
            assertEquals(FestivalThemeId.CHRISTMAS.id, updated.festivalPreviewThemeId)

            prefs.setFestivalPreviewThemeId("")
            prefs.setFestivalAnimationEnabled(true)
            val restored = prefs.settingsFlow.first()
            assertEquals("", restored.festivalPreviewThemeId)
            assertTrue(restored.festivalAnimationEnabled)
        } finally {
            prefs.setFestivalDecorationEnabled(initial.festivalDecorationEnabled)
            prefs.setFestivalAnimationEnabled(initial.festivalAnimationEnabled)
            prefs.setFestivalPreviewThemeId(initial.festivalPreviewThemeId)
        }
    }
}
