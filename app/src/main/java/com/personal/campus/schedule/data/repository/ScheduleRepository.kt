package com.personal.campus.schedule.data.repository

import androidx.room.withTransaction
import com.personal.campus.schedule.data.importer.ConflictResolutionPolicy
import com.personal.campus.schedule.data.importer.JwxtCalendarInfo
import com.personal.campus.schedule.data.importer.JwxtSyncStateMachine
import com.personal.campus.schedule.data.importer.ScheduleDiffEngine
import com.personal.campus.schedule.data.local.database.ScheduleDatabase
import com.personal.campus.schedule.data.local.entity.CalendarEventMappingEntity
import com.personal.campus.schedule.data.local.entity.CourseEntity
import com.personal.campus.schedule.data.local.entity.CourseOverrideEntity
import com.personal.campus.schedule.data.local.entity.CourseSessionEntity
import com.personal.campus.schedule.data.local.entity.OverrideOperation
import com.personal.campus.schedule.data.local.entity.SemesterEntity
import com.personal.campus.schedule.data.local.entity.SessionSource
import com.personal.campus.schedule.data.local.entity.TimeSlotEntity
import com.personal.campus.schedule.domain.model.EditScope
import com.personal.campus.schedule.domain.model.ImportCourseCandidate
import com.personal.campus.schedule.domain.model.ImportMode
import com.personal.campus.schedule.domain.model.ImportPreviewResult
import com.personal.campus.schedule.domain.model.OverridePayload
import com.personal.campus.schedule.domain.model.ScheduleFieldNormalizer
import com.personal.campus.schedule.util.DateTimeUtils
import com.personal.campus.schedule.util.WeekMaskUtils
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate
import kotlin.math.abs

data class CourseFormInput(
    val name: String,
    val teacher: String,
    val location: String,
    val dayOfWeek: Int,
    val startSection: Int,
    val endSection: Int,
    val weekMask: Long,
    val colorIndex: Int,
    val note: String
)

data class ImportCommitSummary(
    val insertedCount: Int,
    val skippedDuplicateCount: Int,
    val updatedCount: Int = 0,
    val unchangedCount: Int = 0,
    val removedCount: Int = 0,
    val preservedOverrideCount: Int = 0,
    val convertedToManualCount: Int = 0,
    val blockedDeleteCount: Int = 0
)

class ScheduleRepository(
    private val database: ScheduleDatabase
) {
    private val dao = database.scheduleDao()

    val activeSemesterFlow: Flow<SemesterEntity?> = dao.observeActiveSemester()
    val allSemestersFlow: Flow<List<SemesterEntity>> = dao.observeSemesters()

    fun observeTimeSlots(semesterId: Long): Flow<List<TimeSlotEntity>> =
        dao.observeTimeSlots(semesterId)

    fun observeCourses(semesterId: Long): Flow<List<CourseEntity>> =
        dao.observeCourses(semesterId)

    fun observeSessions(semesterId: Long): Flow<List<CourseSessionEntity>> =
        dao.observeSessionsForSemester(semesterId)

    fun observeOverrides(semesterId: Long): Flow<List<CourseOverrideEntity>> =
        dao.observeOverridesForSemester(semesterId)

    /**
     * Ensures there is always an active semester with default 10-section time slots on first launch.
     */
    suspend fun ensureInitialized(): SemesterEntity = database.withTransaction {
        val existingActive = dao.getActiveSemester()
        if (existingActive != null) {
            if (dao.getTimeSlots(existingActive.id).isEmpty()) {
                insertDefaultTimeSlots(existingActive.id)
            }
            return@withTransaction existingActive
        }

        val first = dao.getFirstSemester()
        if (first != null) {
            dao.activateSemester(first.id)
            if (dao.getTimeSlots(first.id).isEmpty()) {
                insertDefaultTimeSlots(first.id)
            }
            return@withTransaction first.copy(isActive = true)
        }

        val defaultSemester = buildDefaultSemester()
        val id = dao.insertSemester(defaultSemester)
        insertDefaultTimeSlots(id)
        defaultSemester.copy(id = id)
    }

    private fun buildDefaultSemester(): SemesterEntity {
        val today = LocalDate.now()
        val year = today.year
        val (name, startDate) = when {
            today.monthValue >= 8 -> "$year-${year + 1}学年第1学期" to LocalDate.of(year, 9, 1)
            today.monthValue == 1 -> "${year - 1}-${year}学年第1学期" to LocalDate.of(year - 1, 9, 1)
            else -> "${year - 1}-${year}学年第2学期" to LocalDate.of(year, 2, 24)
        }
        val monday = DateTimeUtils.mondayOf(startDate)
        return SemesterEntity(
            name = name,
            startDate = DateTimeUtils.formatDate(monday),
            totalWeeks = 20,
            isActive = true
        )
    }

    private suspend fun insertDefaultTimeSlots(semesterId: Long) {
        val slots = DateTimeUtils.defaultTimeSlots.mapIndexed { idx, (start, end) ->
            TimeSlotEntity(
                semesterId = semesterId,
                sectionNumber = idx + 1,
                startTime = start,
                endTime = end
            )
        }
        dao.insertTimeSlots(slots)
    }

    suspend fun getActiveSemesterSnapshot(): SemesterEntity = ensureInitialized()

    suspend fun getCoursesSnapshot(semesterId: Long): List<CourseEntity> =
        dao.getCourses(semesterId)

    suspend fun getSessionsSnapshot(semesterId: Long): List<CourseSessionEntity> =
        dao.getSessionsForSemester(semesterId)

    suspend fun getOverridesSnapshot(semesterId: Long): List<CourseOverrideEntity> =
        dao.getOverridesForSemester(semesterId)

    suspend fun getTimeSlotsSnapshot(semesterId: Long): List<TimeSlotEntity> =
        dao.getTimeSlots(semesterId)

    suspend fun getCalendarMappingsForSemester(semesterId: Long): List<CalendarEventMappingEntity> =
        dao.getCalendarMappingsForSemester(semesterId)

    suspend fun getAllCalendarMappings(): List<CalendarEventMappingEntity> =
        dao.getAllCalendarMappings()

    suspend fun getAllMappedSystemEventIds(): Set<Long> =
        dao.getAllMappedSystemEventIds().toHashSet()

    suspend fun upsertCalendarMapping(mapping: CalendarEventMappingEntity): Long =
        dao.upsertCalendarMapping(mapping)

    suspend fun deleteCalendarMappingById(id: Long) =
        dao.deleteCalendarMappingById(id)

    suspend fun deleteCalendarMappingsForSemester(semesterId: Long) =
        dao.deleteCalendarMappingsForSemester(semesterId)

    suspend fun updateSemesterConfig(
        semesterId: Long,
        name: String,
        startDateIso: String,
        totalWeeks: Int
    ) {
        database.withTransaction {
            val active = dao.getActiveSemester() ?: return@withTransaction
            if (active.id != semesterId) return@withTransaction
            val normalizedMonday = DateTimeUtils.parseDate(startDateIso)
                ?.let { DateTimeUtils.formatDate(DateTimeUtils.mondayOf(it)) }
                ?: active.startDate
            dao.updateSemester(
                active.copy(
                    name = name.trim().ifEmpty { active.name },
                    startDate = normalizedMonday,
                    totalWeeks = totalWeeks.coerceIn(1, 30)
                )
            )
        }
    }

    suspend fun updateTimeSlots(semesterId: Long, slots: List<TimeSlotEntity>) {
        database.withTransaction {
            dao.deleteTimeSlotsForSemester(semesterId)
            val normalized = slots
                .sortedBy { it.sectionNumber }
                .mapIndexed { idx, slot ->
                    TimeSlotEntity(
                        semesterId = semesterId,
                        sectionNumber = idx + 1,
                        startTime = slot.startTime.trim(),
                        endTime = slot.endTime.trim()
                    )
                }
            dao.insertTimeSlots(normalized)
        }
    }

    suspend fun resetTimeSlotsToDefault(semesterId: Long) {
        database.withTransaction {
            dao.deleteTimeSlotsForSemester(semesterId)
            insertDefaultTimeSlots(semesterId)
        }
    }

    // --- Course CRUD with non-destructive override support ---

    suspend fun addManualCourse(semesterId: Long, input: CourseFormInput): Long =
        database.withTransaction {
            val courseId = dao.insertCourse(
                CourseEntity(
                    semesterId = semesterId,
                    name = input.name.trim(),
                    teacher = input.teacher.trim(),
                    color = input.colorIndex.coerceIn(0, 11),
                    note = input.note.trim()
                )
            )
            dao.insertSession(
                CourseSessionEntity(
                    courseId = courseId,
                    dayOfWeek = input.dayOfWeek.coerceIn(1, 7),
                    startSection = input.startSection.coerceAtLeast(1),
                    endSection = input.endSection.coerceAtLeast(input.startSection),
                    location = input.location.trim(),
                    weekMask = input.weekMask,
                    source = SessionSource.MANUAL
                )
            )
        }

    suspend fun editSession(
        sessionId: Long,
        scope: EditScope,
        targetWeek: Int,
        input: CourseFormInput
    ) {
        database.withTransaction {
            val session = dao.getSessionById(sessionId) ?: return@withTransaction
            val course = dao.getCourseById(session.courseId) ?: return@withTransaction

            val payload = OverridePayload(
                name = input.name.trim(),
                teacher = input.teacher.trim(),
                location = input.location.trim(),
                dayOfWeek = input.dayOfWeek.coerceIn(1, 7),
                startSection = input.startSection.coerceAtLeast(1),
                endSection = input.endSection.coerceAtLeast(input.startSection),
                weekMask = if (scope == EditScope.ALL_WEEKS) input.weekMask else null,
                colorIndex = input.colorIndex.coerceIn(0, 11),
                note = input.note.trim()
            )

            if (session.source == SessionSource.MANUAL && scope == EditScope.ALL_WEEKS) {
                // Directly update manual course & session, clear stale all-week override
                dao.updateCourse(
                    course.copy(
                        name = input.name.trim(),
                        teacher = input.teacher.trim(),
                        color = input.colorIndex.coerceIn(0, 11),
                        note = input.note.trim()
                    )
                )
                dao.updateSession(
                    session.copy(
                        dayOfWeek = input.dayOfWeek.coerceIn(1, 7),
                        startSection = input.startSection.coerceAtLeast(1),
                        endSection = input.endSection.coerceAtLeast(input.startSection),
                        location = input.location.trim(),
                        weekMask = input.weekMask
                    )
                )
                dao.getAllWeekOverride(sessionId)?.let { dao.deleteOverrideById(it.id) }
                // Clean up single-week overrides on weeks that are no longer in the manual session's weekMask
                val singleOverrides = dao.getOverridesForSession(sessionId).filter { it.targetWeek != null }
                for (ov in singleOverrides) {
                    val w = ov.targetWeek ?: continue
                    if (!WeekMaskUtils.hasWeek(input.weekMask, w)) {
                        dao.deleteOverrideById(ov.id)
                    }
                }
            } else if (scope == EditScope.SINGLE_WEEK) {
                val existing = dao.getSingleWeekOverride(sessionId, targetWeek)
                val entity = CourseOverrideEntity(
                    id = existing?.id ?: 0L,
                    targetSessionId = sessionId,
                    targetWeek = targetWeek,
                    operation = OverrideOperation.MODIFY,
                    updatedData = payload.toJson(),
                    updatedAt = System.currentTimeMillis()
                )
                if (existing != null) dao.updateOverride(entity) else dao.insertOverride(entity)
            } else {
                // Imported session edited for ALL_WEEKS -> save non-destructive override
                val existing = dao.getAllWeekOverride(sessionId)
                val entity = CourseOverrideEntity(
                    id = existing?.id ?: 0L,
                    targetSessionId = sessionId,
                    targetWeek = null,
                    operation = OverrideOperation.MODIFY,
                    updatedData = payload.toJson(),
                    updatedAt = System.currentTimeMillis()
                )
                if (existing != null) dao.updateOverride(entity) else dao.insertOverride(entity)
            }
        }
    }

    suspend fun deleteSession(
        sessionId: Long,
        scope: EditScope,
        targetWeek: Int
    ) {
        database.withTransaction {
            val session = dao.getSessionById(sessionId) ?: return@withTransaction
            val course = dao.getCourseById(session.courseId)

            if (scope == EditScope.SINGLE_WEEK) {
                if (session.source == SessionSource.MANUAL) {
                    val newMask = WeekMaskUtils.removeWeek(session.weekMask, targetWeek)
                    if (newMask == 0L) {
                        dao.deleteSessionById(sessionId)
                        course?.let { dao.deleteOrphanCourses(it.semesterId) }
                    } else {
                        dao.updateSession(session.copy(weekMask = newMask))
                        dao.getSingleWeekOverride(sessionId, targetWeek)
                            ?.let { dao.deleteOverrideById(it.id) }
                    }
                } else {
                    val existing = dao.getSingleWeekOverride(sessionId, targetWeek)
                    val entity = CourseOverrideEntity(
                        id = existing?.id ?: 0L,
                        targetSessionId = sessionId,
                        targetWeek = targetWeek,
                        operation = OverrideOperation.DELETE,
                        updatedData = "{}",
                        updatedAt = System.currentTimeMillis()
                    )
                    if (existing != null) dao.updateOverride(entity) else dao.insertOverride(entity)
                }
            } else {
                if (session.source == SessionSource.MANUAL) {
                    dao.deleteSessionById(sessionId)
                    course?.let { dao.deleteOrphanCourses(it.semesterId) }
                } else {
                    // Non-destructive delete for imported session: clear single-week overrides so none linger
                    dao.deleteSingleWeekOverridesForSession(sessionId)
                    val existing = dao.getAllWeekOverride(sessionId)
                    val entity = CourseOverrideEntity(
                        id = existing?.id ?: 0L,
                        targetSessionId = sessionId,
                        targetWeek = null,
                        operation = OverrideOperation.DELETE,
                        updatedData = "{}",
                        updatedAt = System.currentTimeMillis()
                    )
                    if (existing != null) dao.updateOverride(entity) else dao.insertOverride(entity)
                }
            }
        }
    }

    suspend fun restoreSessionOverrides(sessionId: Long) {
        database.withTransaction {
            dao.deleteOverridesForSession(sessionId)
        }
    }

    // --- Excel Import Preview Annotation & Transactional Commit ---

    suspend fun annotateDuplicates(
        semesterId: Long,
        preview: ImportPreviewResult
    ): ImportPreviewResult {
        val existingKeys = buildExistingSemanticKeys(semesterId)
        var dupCount = 0
        val annotated = preview.candidates.map { candidate ->
            val dup = existingKeys.contains(candidate.semanticKey())
            if (dup) dupCount++
            candidate.copy(isDuplicate = dup)
        }
        return preview.copy(
            candidates = annotated,
            duplicateCount = dupCount
        )
    }

    /**
     * Commits parsed candidates atomically inside a Room transaction.
     * - MERGE_SKIP_DUPLICATES: preserves all existing courses & overrides, skips identical sessions.
     * - REPLACE_IMPORTED_KEEP_MANUAL: performs structural diff sync (preserving unchanged IDs,
     *   MANUAL courses, notes, and user overrides per [conflictPolicy], never bulk-deleting).
     * - Optionally updates TimeSlotEntity atomically ONLY when [applyDetectedTimeSlots] is true
     *   and [detectedTimeSlots] passes strict consistency validation.
     */
    suspend fun commitImport(
        semesterId: Long,
        preview: ImportPreviewResult,
        mode: ImportMode,
        applyDetectedSemesterMeta: Boolean,
        confirmedStartDateIso: String? = null,
        applyDetectedTimeSlots: Boolean = false,
        detectedTimeSlots: List<Pair<String, String>> = preview.detectedTimeSlots,
        conflictPolicy: ConflictResolutionPolicy = ConflictResolutionPolicy.KEEP_LOCAL_OVERRIDES,
        allowDestructiveDelete: Boolean = true
    ): ImportCommitSummary = database.withTransaction {
        val semester = dao.getActiveSemester()
        if (semester != null && semester.id == semesterId) {
            val newName = if (applyDetectedSemesterMeta) {
                preview.detectedSemesterName ?: semester.name
            } else {
                semester.name
            }
            val newTotalWeeks = if (applyDetectedSemesterMeta &&
                preview.detectedMaxWeek in JwxtSyncStateMachine.MIN_VALID_SEMESTER_WEEKS..JwxtSyncStateMachine.MAX_VALID_SEMESTER_WEEKS
            ) {
                if (JwxtSyncStateMachine.isSemesterChanged(semester.name, preview.detectedSemesterName)) {
                    preview.detectedMaxWeek
                } else {
                    maxOf(semester.totalWeeks, preview.detectedMaxWeek).coerceAtMost(JwxtSyncStateMachine.MAX_VALID_SEMESTER_WEEKS)
                }
            } else {
                semester.totalWeeks
            }
            val newStartDate = confirmedStartDateIso
                ?.let { DateTimeUtils.parseDate(it) }
                ?.let { DateTimeUtils.formatDate(DateTimeUtils.mondayOf(it)) }
                ?: semester.startDate

            if (newName != semester.name || newTotalWeeks != semester.totalWeeks || newStartDate != semester.startDate) {
                dao.updateSemester(
                    semester.copy(
                        name = newName,
                        startDate = newStartDate,
                        totalWeeks = newTotalWeeks
                    )
                )
            }

            // Defense-in-depth strict validation before writing official time slots to Room
            if (applyDetectedTimeSlots && detectedTimeSlots.isNotEmpty()) {
                val validated = JwxtSyncStateMachine.validateCalendarInfo(
                    cal = JwxtCalendarInfo(
                        startDateIso = null,
                        totalWeeks = newTotalWeeks,
                        periods = detectedTimeSlots
                    )
                )
                if (validated.timeSlots.size >= JwxtSyncStateMachine.MIN_VALID_TIME_SLOTS) {
                    dao.deleteTimeSlotsForSemester(semesterId)
                    dao.insertTimeSlots(
                        validated.timeSlots.mapIndexed { idx, (start, end) ->
                            TimeSlotEntity(
                                semesterId = semesterId,
                                sectionNumber = idx + 1,
                                startTime = start,
                                endTime = end
                            )
                        }
                    )
                }
            }
        }

        if (mode == ImportMode.REPLACE_IMPORTED_KEEP_MANUAL) {
            return@withTransaction commitDiffSyncInTransaction(
                semesterId = semesterId,
                candidates = preview.candidates,
                conflictPolicy = conflictPolicy,
                allowDestructiveDelete = allowDestructiveDelete
            )
        }

        val existingKeys = buildExistingSemanticKeys(semesterId).toMutableSet()
        val existingCourses = dao.getCourses(semesterId)
        val courseByNameTeacher = HashMap<Pair<String, String>, CourseEntity>()
        val colorByCourseName = HashMap<String, Int>()
        for (c in existingCourses) {
            val cName = ScheduleFieldNormalizer.canonicalKeyPart(c.name)
            val cTeacher = ScheduleFieldNormalizer.canonicalKeyPart(c.teacher)
            courseByNameTeacher[cName to cTeacher] = c
            colorByCourseName.putIfAbsent(cName, c.color)
        }

        var inserted = 0
        var skipped = 0

        for (candidate in preview.candidates) {
            val key = candidate.semanticKey()
            if (existingKeys.contains(key)) {
                skipped++
                continue
            }

            val courseEntity = resolveOrCreateCourseEntity(
                semesterId = semesterId,
                candidate = candidate,
                courseByNameTeacher = courseByNameTeacher,
                colorByCourseName = colorByCourseName
            )

            dao.insertSession(
                CourseSessionEntity(
                    courseId = courseEntity.id,
                    dayOfWeek = candidate.dayOfWeek.coerceIn(1, 7),
                    startSection = candidate.startSection.coerceAtLeast(1),
                    endSection = candidate.endSection.coerceAtLeast(candidate.startSection),
                    location = ScheduleFieldNormalizer.cleanDisplay(candidate.location),
                    weekMask = candidate.weekMask,
                    source = SessionSource.IMPORTED
                )
            )
            existingKeys.add(key)
            inserted++
        }

        ImportCommitSummary(
            insertedCount = inserted,
            skippedDuplicateCount = skipped,
            unchangedCount = skipped
        )
    }

    private suspend fun commitDiffSyncInTransaction(
        semesterId: Long,
        candidates: List<ImportCourseCandidate>,
        conflictPolicy: ConflictResolutionPolicy,
        allowDestructiveDelete: Boolean
    ): ImportCommitSummary {
        val existingCourses = dao.getCourses(semesterId)
        val existingSessions = dao.getSessionsForSemester(semesterId)
        val existingOverrides = dao.getOverridesForSemester(semesterId)

        val diff = ScheduleDiffEngine.computeDiff(
            existingCourses = existingCourses,
            existingSessions = existingSessions,
            existingOverrides = existingOverrides,
            incomingCandidates = candidates
        )

        val courseByNameTeacher = HashMap<Pair<String, String>, CourseEntity>()
        val colorByCourseName = HashMap<String, Int>()
        for (c in existingCourses) {
            val cName = ScheduleFieldNormalizer.canonicalKeyPart(c.name)
            val cTeacher = ScheduleFieldNormalizer.canonicalKeyPart(c.teacher)
            courseByNameTeacher[cName to cTeacher] = c
            colorByCourseName.putIfAbsent(cName, c.color)
        }

        // Also avoid duplicating MANUAL sessions when inserting ADDED candidates
        val manualKeys = HashSet<String>()
        val courseMap = existingCourses.associateBy { it.id }
        for (s in existingSessions) {
            if (s.source != SessionSource.MANUAL) continue
            val c = courseMap[s.courseId] ?: continue
            manualKeys.add(
                ImportCourseCandidate(
                    name = c.name,
                    teacher = c.teacher,
                    location = s.location,
                    dayOfWeek = s.dayOfWeek,
                    startSection = s.startSection,
                    endSection = s.endSection,
                    weekMask = s.weekMask,
                    weekExpressionRaw = ""
                ).semanticKey()
            )
        }

        var inserted = 0
        var skippedManualDup = 0
        var updated = 0
        var removed = 0
        var preservedOverrides = diff.unchanged.sumOf { it.overrides.size }
        var convertedToManual = 0
        var blockedDeletes = 0

        // 1. UNCHANGED: zero DB writes, session IDs & course IDs & overrides remain intact.

        // 2. UPDATED (location, teacher, time/section, weekMask, multi-field)
        for (upd in diff.updated) {
            val targetCourse = resolveCourseForUpdatedSession(
                semesterId = semesterId,
                oldCourse = upd.existing.course,
                incoming = upd.incoming,
                courseByNameTeacher = courseByNameTeacher,
                colorByCourseName = colorByCourseName
            )
            dao.updateSession(
                upd.existing.session.copy(
                    courseId = targetCourse.id,
                    dayOfWeek = upd.incoming.dayOfWeek.coerceIn(1, 7),
                    startSection = upd.incoming.startSection.coerceAtLeast(1),
                    endSection = upd.incoming.endSection.coerceAtLeast(upd.incoming.startSection),
                    location = ScheduleFieldNormalizer.cleanDisplay(upd.incoming.location),
                    weekMask = upd.incoming.weekMask
                )
            )
            if (upd.existing.overrides.isNotEmpty()) {
                if (conflictPolicy == ConflictResolutionPolicy.ACCEPT_OFFICIAL_OVERWRITE) {
                    dao.deleteOverridesForSession(upd.existing.session.id)
                } else {
                    preservedOverrides += upd.existing.overrides.size
                }
            }
            updated++
        }

        // 3. SPLITS (1 existing -> N incoming)
        for (sp in diff.splits) {
            val primaryCourse = resolveCourseForUpdatedSession(
                semesterId = semesterId,
                oldCourse = sp.existing.course,
                incoming = sp.primaryIncoming,
                courseByNameTeacher = courseByNameTeacher,
                colorByCourseName = colorByCourseName
            )
            dao.updateSession(
                sp.existing.session.copy(
                    courseId = primaryCourse.id,
                    dayOfWeek = sp.primaryIncoming.dayOfWeek.coerceIn(1, 7),
                    startSection = sp.primaryIncoming.startSection.coerceAtLeast(1),
                    endSection = sp.primaryIncoming.endSection.coerceAtLeast(sp.primaryIncoming.startSection),
                    location = ScheduleFieldNormalizer.cleanDisplay(sp.primaryIncoming.location),
                    weekMask = sp.primaryIncoming.weekMask
                )
            )
            updated++

            val extraInsertedPairs = ArrayList<Pair<ImportCourseCandidate, Long>>(sp.additionalIncoming.size)
            for (extra in sp.additionalIncoming) {
                val extraCourse = resolveOrCreateCourseEntity(
                    semesterId = semesterId,
                    candidate = extra,
                    courseByNameTeacher = courseByNameTeacher,
                    colorByCourseName = colorByCourseName,
                    fallbackColor = sp.existing.course.color,
                    fallbackNote = sp.existing.course.note
                )
                val newId = dao.insertSession(
                    CourseSessionEntity(
                        courseId = extraCourse.id,
                        dayOfWeek = extra.dayOfWeek.coerceIn(1, 7),
                        startSection = extra.startSection.coerceAtLeast(1),
                        endSection = extra.endSection.coerceAtLeast(extra.startSection),
                        location = ScheduleFieldNormalizer.cleanDisplay(extra.location),
                        weekMask = extra.weekMask,
                        source = SessionSource.IMPORTED
                    )
                )
                extraInsertedPairs.add(extra to newId)
                inserted++
            }

            if (sp.existing.overrides.isNotEmpty()) {
                if (conflictPolicy == ConflictResolutionPolicy.ACCEPT_OFFICIAL_OVERWRITE) {
                    dao.deleteOverridesForSession(sp.existing.session.id)
                } else {
                    for (ov in sp.existing.overrides) {
                        val w = ov.targetWeek
                        if (w != null && !WeekMaskUtils.hasWeek(sp.primaryIncoming.weekMask, w)) {
                            val targetExtra = extraInsertedPairs.firstOrNull { (cand, _) ->
                                WeekMaskUtils.hasWeek(cand.weekMask, w)
                            }
                            if (targetExtra != null) {
                                dao.updateOverride(ov.copy(targetSessionId = targetExtra.second))
                            }
                        }
                        preservedOverrides++
                    }
                }
            }
        }

        // 4. MERGES (N existing -> 1 incoming)
        for (mg in diff.merges) {
            val targetCourse = resolveCourseForUpdatedSession(
                semesterId = semesterId,
                oldCourse = mg.primaryExisting.course,
                incoming = mg.incoming,
                courseByNameTeacher = courseByNameTeacher,
                colorByCourseName = colorByCourseName
            )
            dao.updateSession(
                mg.primaryExisting.session.copy(
                    courseId = targetCourse.id,
                    dayOfWeek = mg.incoming.dayOfWeek.coerceIn(1, 7),
                    startSection = mg.incoming.startSection.coerceAtLeast(1),
                    endSection = mg.incoming.endSection.coerceAtLeast(mg.incoming.startSection),
                    location = ScheduleFieldNormalizer.cleanDisplay(mg.incoming.location),
                    weekMask = mg.incoming.weekMask
                )
            )
            updated++

            if (conflictPolicy == ConflictResolutionPolicy.ACCEPT_OFFICIAL_OVERWRITE) {
                dao.deleteOverridesForSession(mg.primaryExisting.session.id)
                for (sec in mg.mergedOutExisting) {
                    dao.deleteSessionById(sec.session.id)
                    removed++
                }
            } else {
                preservedOverrides += mg.primaryExisting.overrides.size
                val existingWeeks = mg.primaryExisting.overrides.mapNotNull { it.targetWeek }.toMutableSet()
                for (sec in mg.mergedOutExisting) {
                    for (ov in sec.overrides) {
                        val w = ov.targetWeek
                        if (w != null && w !in existingWeeks) {
                            dao.updateOverride(ov.copy(targetSessionId = mg.primaryExisting.session.id))
                            existingWeeks.add(w)
                            preservedOverrides++
                        }
                    }
                    dao.deleteSessionById(sec.session.id)
                    removed++
                }
            }
        }

        // 5. ADDED
        for (cand in diff.added) {
            if (cand.semanticKey() in manualKeys) {
                skippedManualDup++
                continue
            }
            val courseEntity = resolveOrCreateCourseEntity(
                semesterId = semesterId,
                candidate = cand,
                courseByNameTeacher = courseByNameTeacher,
                colorByCourseName = colorByCourseName
            )
            dao.insertSession(
                CourseSessionEntity(
                    courseId = courseEntity.id,
                    dayOfWeek = cand.dayOfWeek.coerceIn(1, 7),
                    startSection = cand.startSection.coerceAtLeast(1),
                    endSection = cand.endSection.coerceAtLeast(cand.startSection),
                    location = ScheduleFieldNormalizer.cleanDisplay(cand.location),
                    weekMask = cand.weekMask,
                    source = SessionSource.IMPORTED
                )
            )
            inserted++
        }

        // 6. REMOVED (strictly guarded by allowDestructiveDelete & conflictPolicy)
        for (rem in diff.removed) {
            if (!allowDestructiveDelete) {
                blockedDeletes++
                preservedOverrides += rem.overrides.size
                continue
            }
            if (rem.overrides.isNotEmpty() && conflictPolicy == ConflictResolutionPolicy.KEEP_LOCAL_OVERRIDES) {
                dao.updateSession(rem.session.copy(source = SessionSource.MANUAL))
                convertedToManual++
                preservedOverrides += rem.overrides.size
            } else {
                dao.deleteSessionById(rem.session.id)
                removed++
            }
        }

        dao.deleteOrphanCourses(semesterId)

        return ImportCommitSummary(
            insertedCount = inserted,
            skippedDuplicateCount = diff.unchangedCount + skippedManualDup,
            updatedCount = updated,
            unchangedCount = diff.unchangedCount,
            removedCount = removed,
            preservedOverrideCount = preservedOverrides,
            convertedToManualCount = convertedToManual,
            blockedDeleteCount = blockedDeletes
        )
    }

    private suspend fun resolveCourseForUpdatedSession(
        semesterId: Long,
        oldCourse: CourseEntity,
        incoming: ImportCourseCandidate,
        courseByNameTeacher: MutableMap<Pair<String, String>, CourseEntity>,
        colorByCourseName: MutableMap<String, Int>
    ): CourseEntity {
        val oldTeacherKey = ScheduleFieldNormalizer.canonicalKeyPart(oldCourse.teacher)
        val newNameDisplay = ScheduleFieldNormalizer.cleanDisplay(incoming.name)
        val newTeacherDisplay = ScheduleFieldNormalizer.cleanDisplay(incoming.teacher)
        val newNameKey = ScheduleFieldNormalizer.canonicalKeyPart(newNameDisplay)
        val newTeacherKey = ScheduleFieldNormalizer.canonicalKeyPart(newTeacherDisplay)

        if (oldTeacherKey == newTeacherKey) {
            return oldCourse
        }

        courseByNameTeacher[newNameKey to newTeacherKey]?.let { return it }

        val sessionsUsingOld = dao.getSessionsByCourseId(oldCourse.id)
        if (sessionsUsingOld.size <= 1) {
            val updatedCourse = oldCourse.copy(teacher = newTeacherDisplay)
            dao.updateCourse(updatedCourse)
            courseByNameTeacher.remove(newNameKey to oldTeacherKey)
            courseByNameTeacher[newNameKey to newTeacherKey] = updatedCourse
            return updatedCourse
        }

        return resolveOrCreateCourseEntity(
            semesterId = semesterId,
            candidate = incoming,
            courseByNameTeacher = courseByNameTeacher,
            colorByCourseName = colorByCourseName,
            fallbackColor = oldCourse.color,
            fallbackNote = oldCourse.note
        )
    }

    private suspend fun resolveOrCreateCourseEntity(
        semesterId: Long,
        candidate: ImportCourseCandidate,
        courseByNameTeacher: MutableMap<Pair<String, String>, CourseEntity>,
        colorByCourseName: MutableMap<String, Int>,
        fallbackColor: Int? = null,
        fallbackNote: String = ""
    ): CourseEntity {
        val nameDisplay = ScheduleFieldNormalizer.cleanDisplay(candidate.name)
        val teacherDisplay = ScheduleFieldNormalizer.cleanDisplay(candidate.teacher)
        val nameKey = ScheduleFieldNormalizer.canonicalKeyPart(nameDisplay)
        val teacherKey = ScheduleFieldNormalizer.canonicalKeyPart(teacherDisplay)

        return courseByNameTeacher[nameKey to teacherKey] ?: run {
            val color = fallbackColor ?: colorByCourseName[nameKey] ?: pickPaletteIndex(nameDisplay, colorByCourseName.size)
            colorByCourseName.putIfAbsent(nameKey, color)
            val newCourse = CourseEntity(
                semesterId = semesterId,
                name = nameDisplay,
                teacher = teacherDisplay,
                color = color,
                note = fallbackNote
            )
            val newId = dao.insertCourse(newCourse)
            newCourse.copy(id = newId).also {
                courseByNameTeacher[nameKey to teacherKey] = it
            }
        }
    }

    private suspend fun buildExistingSemanticKeys(semesterId: Long): Set<String> {
        val courses = dao.getCourses(semesterId).associateBy { it.id }
        val sessions = dao.getSessionsForSemester(semesterId)
        val keys = HashSet<String>(sessions.size)
        for (s in sessions) {
            val c = courses[s.courseId] ?: continue
            val candidate = ImportCourseCandidate(
                name = c.name,
                teacher = c.teacher,
                location = s.location,
                dayOfWeek = s.dayOfWeek,
                startSection = s.startSection,
                endSection = s.endSection,
                weekMask = s.weekMask,
                weekExpressionRaw = ""
            )
            keys.add(candidate.semanticKey())
        }
        return keys
    }

    private fun pickPaletteIndex(courseName: String, fallbackIndex: Int): Int {
        if (courseName.isBlank()) return fallbackIndex % 12
        return abs(courseName.hashCode()) % 12
    }
}
