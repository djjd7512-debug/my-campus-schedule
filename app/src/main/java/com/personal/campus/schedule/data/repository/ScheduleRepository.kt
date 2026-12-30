package com.personal.campus.schedule.data.repository

import androidx.room.withTransaction
import com.personal.campus.schedule.data.importer.ConflictResolutionPolicy
import com.personal.campus.schedule.data.importer.JwxtCalendarInfo
import com.personal.campus.schedule.data.importer.JwxtSyncStateMachine
import com.personal.campus.schedule.data.importer.RemovedCourseConflictPolicy
import com.personal.campus.schedule.data.importer.ScheduleDiffEngine
import com.personal.campus.schedule.data.local.dao.SemesterSessionCount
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
    val blockedDeleteCount: Int = 0,
    val targetSemesterId: Long = 0L,
    val targetSemesterName: String = "",
    val createdNewSemester: Boolean = false
)

class ScheduleRepository(
    private val database: ScheduleDatabase
) {
    private val dao = database.scheduleDao()

    val activeSemesterFlow: Flow<SemesterEntity?> = dao.observeActiveSemester()
    val currentReminderSemesterFlow: Flow<SemesterEntity?> = dao.observeCurrentReminderSemester()
    val allSemestersFlow: Flow<List<SemesterEntity>> = dao.observeSemesters()
    val sessionCountsBySemesterFlow: Flow<List<SemesterSessionCount>> = dao.observeSessionCountsBySemester()

    fun observeTimeSlots(semesterId: Long): Flow<List<TimeSlotEntity>> =
        dao.observeTimeSlots(semesterId)

    fun observeCourses(semesterId: Long): Flow<List<CourseEntity>> =
        dao.observeCourses(semesterId)

    fun observeSessions(semesterId: Long): Flow<List<CourseSessionEntity>> =
        dao.observeSessionsForSemester(semesterId)

    fun observeOverrides(semesterId: Long): Flow<List<CourseOverrideEntity>> =
        dao.observeOverridesForSemester(semesterId)

    /**
     * Ensures there is always an active viewing semester and a current reminder semester,
     * with default 10-section time slots on first launch.
     */
    suspend fun ensureInitialized(): SemesterEntity = database.withTransaction {
        val existingActive = dao.getActiveSemester()
        if (existingActive != null) {
            if (dao.getTimeSlots(existingActive.id).isEmpty()) {
                insertDefaultTimeSlots(existingActive.id)
            }
            if (dao.getCurrentReminderSemester() == null) {
                dao.markCurrentReminderSemester(existingActive.id)
                return@withTransaction existingActive.copy(isCurrentForReminder = true)
            }
            return@withTransaction existingActive
        }

        val first = dao.getFirstSemester()
        if (first != null) {
            dao.activateSemester(first.id)
            if (dao.getCurrentReminderSemester() == null) {
                dao.markCurrentReminderSemester(first.id)
            }
            if (dao.getTimeSlots(first.id).isEmpty()) {
                insertDefaultTimeSlots(first.id)
            }
            return@withTransaction dao.getSemesterById(first.id) ?: first.copy(isActive = true)
        }

        val defaultSemester = buildDefaultSemester()
        val id = dao.insertSemester(defaultSemester)
        insertDefaultTimeSlots(id)
        defaultSemester.copy(id = id)
    }

    private fun buildDefaultSemester(): SemesterEntity {
        val today = LocalDate.now()
        val year = today.year
        val (name, code, startDate) = when {
            today.monthValue >= 8 -> Triple("$year-${year + 1}学年第1学期", "$year-${year + 1}-1", LocalDate.of(year, 9, 1))
            today.monthValue == 1 -> Triple("${year - 1}-${year}学年第1学期", "${year - 1}-$year-1", LocalDate.of(year - 1, 9, 1))
            else -> Triple("${year - 1}-${year}学年第2学期", "${year - 1}-$year-2", LocalDate.of(year, 2, 24))
        }
        val monday = DateTimeUtils.mondayOf(startDate)
        return SemesterEntity(
            name = name,
            startDate = DateTimeUtils.formatDate(monday),
            totalWeeks = 20,
            isActive = true,
            semesterCode = code,
            userCustomizedStartDate = false,
            userCustomizedTimeSlots = false,
            isCurrentForReminder = true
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

    suspend fun getCurrentReminderSemesterSnapshot(): SemesterEntity = database.withTransaction {
        ensureInitialized()
        dao.getCurrentReminderSemester() ?: dao.getActiveSemester() ?: ensureInitialized()
    }

    suspend fun getAllSemestersSnapshot(): List<SemesterEntity> = dao.getAllSemesters()

    suspend fun getSemesterByIdSnapshot(semesterId: Long): SemesterEntity? = dao.getSemesterById(semesterId)

    suspend fun findSemesterByOfficialCodeOrName(detectedSemesterName: String?): SemesterEntity? {
        val normalized = JwxtSyncStateMachine.normalizeSemesterKey(detectedSemesterName) ?: return null
        dao.getSemesterByCode(normalized)?.let { return it }
        return dao.getAllSemesters().firstOrNull { sem ->
            JwxtSyncStateMachine.normalizeSemesterKey(sem.semesterCode.ifBlank { sem.name }) == normalized
        }
    }

    /**
     * One-time non-destructive bridge moving V1.3/V1.4 global DataStore customization flags
     * onto the pre-existing semester record so future new semesters remain completely independent.
     */
    suspend fun migrateLegacyCustomizationFlagsIfNeeded(
        legacyStartDate: Boolean,
        legacyTimeSlots: Boolean
    ) {
        if (!legacyStartDate && !legacyTimeSlots) return
        database.withTransaction {
            val active = dao.getCurrentReminderSemester() ?: dao.getActiveSemester() ?: return@withTransaction
            val updated = active.copy(
                userCustomizedStartDate = active.userCustomizedStartDate || legacyStartDate,
                userCustomizedTimeSlots = active.userCustomizedTimeSlots || legacyTimeSlots
            )
            if (updated != active) {
                dao.updateSemester(updated)
            }
        }
    }

    suspend fun createSemester(
        name: String,
        semesterCode: String = "",
        startDateIso: String? = null,
        totalWeeks: Int = 20,
        setAsViewing: Boolean = true,
        setAsCurrentForReminder: Boolean = false,
        timeSlots: List<Pair<String, String>>? = null
    ): SemesterEntity = database.withTransaction {
        val cleanName = name.trim().ifEmpty { "新学期" }
        val resolvedCode = semesterCode.trim().ifEmpty {
            JwxtSyncStateMachine.normalizeSemesterKey(cleanName).orEmpty()
        }
        val resolvedStartDate = startDateIso
            ?.let { DateTimeUtils.parseDate(it) }
            ?.let { DateTimeUtils.formatDate(DateTimeUtils.mondayOf(it)) }
            ?: JwxtSyncStateMachine.defaultStartDateForSemesterCode(resolvedCode.ifBlank { cleanName })

        if (setAsViewing) {
            dao.clearActiveSemesters()
        }
        if (setAsCurrentForReminder) {
            dao.clearCurrentReminderSemesters()
        }

        val entity = SemesterEntity(
            name = cleanName,
            startDate = resolvedStartDate,
            totalWeeks = totalWeeks.coerceIn(1, 30),
            isActive = setAsViewing,
            semesterCode = resolvedCode,
            userCustomizedStartDate = false,
            userCustomizedTimeSlots = false,
            isCurrentForReminder = setAsCurrentForReminder
        )
        val newId = dao.insertSemester(entity)
        if (!timeSlots.isNullOrEmpty()) {
            val validated = JwxtSyncStateMachine.validateCalendarInfo(
                cal = JwxtCalendarInfo(
                    startDateIso = null,
                    totalWeeks = entity.totalWeeks,
                    periods = timeSlots
                )
            )
            if (validated.timeSlots.size >= JwxtSyncStateMachine.MIN_VALID_TIME_SLOTS) {
                dao.insertTimeSlots(
                    validated.timeSlots.mapIndexed { idx, (start, end) ->
                        TimeSlotEntity(
                            semesterId = newId,
                            sectionNumber = idx + 1,
                            startTime = start,
                            endTime = end
                        )
                    }
                )
            } else {
                insertDefaultTimeSlots(newId)
            }
        } else {
            insertDefaultTimeSlots(newId)
        }
        entity.copy(id = newId)
    }

    /**
     * Switches the currently VIEWED semester (WeekSchedule / Settings) without changing
     * which semester drives active reminders, widgets, or Today agenda.
     */
    suspend fun switchViewingSemester(semesterId: Long) {
        database.withTransaction {
            val target = dao.getSemesterById(semesterId) ?: return@withTransaction
            dao.clearActiveSemesters()
            dao.activateSemester(target.id)
            if (dao.getTimeSlots(target.id).isEmpty()) {
                insertDefaultTimeSlots(target.id)
            }
        }
    }

    /**
     * Explicitly promotes [semesterId] to be the current semester used for reminders,
     * Today agenda, widgets, and automatic system calendar sync.
     */
    suspend fun setCurrentReminderSemester(semesterId: Long) {
        database.withTransaction {
            val target = dao.getSemesterById(semesterId) ?: return@withTransaction
            dao.clearCurrentReminderSemesters()
            dao.markCurrentReminderSemester(target.id)
        }
    }

    /**
     * Deletes a semester and its scoped data. Refuses to delete the last remaining semester.
     */
    suspend fun deleteSemester(semesterId: Long): Boolean = database.withTransaction {
        val all = dao.getAllSemesters()
        if (all.size <= 1) return@withTransaction false
        val target = all.firstOrNull { it.id == semesterId } ?: return@withTransaction false

        dao.deleteCalendarMappingsForSemester(semesterId)
        dao.deleteSemesterById(semesterId)

        val remaining = dao.getAllSemesters()
        val fallback = remaining.lastOrNull() ?: return@withTransaction true
        if (target.isActive) {
            dao.clearActiveSemesters()
            dao.activateSemester(fallback.id)
        }
        if (target.isCurrentForReminder) {
            dao.clearCurrentReminderSemesters()
            dao.markCurrentReminderSemester(fallback.id)
        }
        true
    }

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
        totalWeeks: Int,
        markStartDateCustomized: Boolean? = null
    ) {
        database.withTransaction {
            val target = dao.getSemesterById(semesterId) ?: return@withTransaction
            val normalizedMonday = DateTimeUtils.parseDate(startDateIso)
                ?.let { DateTimeUtils.formatDate(DateTimeUtils.mondayOf(it)) }
                ?: target.startDate
            val cleanName = name.trim().ifEmpty { target.name }
            val updatedCode = JwxtSyncStateMachine.normalizeSemesterKey(cleanName)
                ?.takeIf { Regex("""^\d{4}-\d{4}-[12]$""").matches(it) }
                ?: target.semesterCode
            val customStartFlag = markStartDateCustomized
                ?: (target.userCustomizedStartDate || normalizedMonday != target.startDate)
            dao.updateSemester(
                target.copy(
                    name = cleanName,
                    startDate = normalizedMonday,
                    totalWeeks = totalWeeks.coerceIn(1, 30),
                    semesterCode = updatedCode,
                    userCustomizedStartDate = customStartFlag
                )
            )
        }
    }

    suspend fun setSemesterCustomizationFlags(
        semesterId: Long,
        userCustomizedStartDate: Boolean? = null,
        userCustomizedTimeSlots: Boolean? = null
    ) {
        database.withTransaction {
            val target = dao.getSemesterById(semesterId) ?: return@withTransaction
            dao.updateSemester(
                target.copy(
                    userCustomizedStartDate = userCustomizedStartDate ?: target.userCustomizedStartDate,
                    userCustomizedTimeSlots = userCustomizedTimeSlots ?: target.userCustomizedTimeSlots
                )
            )
        }
    }

    suspend fun updateTimeSlots(semesterId: Long, slots: List<TimeSlotEntity>, markCustomized: Boolean = true) {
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
            if (markCustomized) {
                dao.getSemesterById(semesterId)?.let { sem ->
                    if (!sem.userCustomizedTimeSlots) {
                        dao.updateSemester(sem.copy(userCustomizedTimeSlots = true))
                    }
                }
            }
        }
    }

    suspend fun resetTimeSlotsToDefault(semesterId: Long) {
        database.withTransaction {
            dao.deleteTimeSlotsForSemester(semesterId)
            insertDefaultTimeSlots(semesterId)
            dao.getSemesterById(semesterId)?.let { sem ->
                if (sem.userCustomizedTimeSlots) {
                    dao.updateSemester(sem.copy(userCustomizedTimeSlots = false))
                }
            }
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
                // Ensure MANUAL course ownership is strictly isolated from any IMPORTED session
                val siblingSessions = dao.getSessionsByCourseId(course.id)
                val targetCourseId = if (siblingSessions.any { it.id != session.id && it.source == SessionSource.IMPORTED }) {
                    dao.insertCourse(
                        CourseEntity(
                            semesterId = course.semesterId,
                            name = input.name.trim(),
                            teacher = input.teacher.trim(),
                            color = input.colorIndex.coerceIn(0, 11),
                            note = input.note.trim()
                        )
                    )
                } else {
                    dao.updateCourse(
                        course.copy(
                            name = input.name.trim(),
                            teacher = input.teacher.trim(),
                            color = input.colorIndex.coerceIn(0, 11),
                            note = input.note.trim()
                        )
                    )
                    course.id
                }
                dao.updateSession(
                    session.copy(
                        courseId = targetCourseId,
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
     * - Multi-semester isolation: when [createNewSemesterIfDifferent] is true and [preview.detectedSemesterName]
     *   matches an official semester code that does not exist yet, creates a brand-new independent [SemesterEntity]
     *   instead of overwriting or renaming the existing semester. If an existing semester matches the official code,
     *   syncs strictly into that matching semester!
     * - MERGE_SKIP_DUPLICATES: preserves all existing courses & overrides, skips identical sessions.
     * - REPLACE_IMPORTED_KEEP_MANUAL: performs structural diff sync (preserving unchanged IDs,
     *   MANUAL courses, notes, and user overrides per [conflictPolicy] & [removedConflictPolicy], never bulk-deleting).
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
        allowDestructiveDelete: Boolean = true,
        removedConflictPolicy: RemovedCourseConflictPolicy = RemovedCourseConflictPolicy.UNDECIDED,
        createNewSemesterIfDifferent: Boolean = false,
        switchViewingToTargetSemester: Boolean = false,
        setTargetAsCurrentReminder: Boolean = false
    ): ImportCommitSummary = database.withTransaction {
        var createdNewSemester = false
        val detectedCode = JwxtSyncStateMachine.normalizeSemesterKey(preview.detectedSemesterName)
            ?.takeIf { Regex("""^\d{4}-\d{4}-[12]$""").matches(it) }

        var targetSemester = dao.getSemesterById(semesterId) ?: dao.getActiveSemester() ?: ensureInitialized()

        if (createNewSemesterIfDifferent && detectedCode != null) {
            val matchedExisting = dao.getSemesterByCode(detectedCode) ?: dao.getAllSemesters().firstOrNull { sem ->
                JwxtSyncStateMachine.normalizeSemesterKey(sem.semesterCode.ifBlank { sem.name }) == detectedCode
            }
            if (matchedExisting != null) {
                targetSemester = matchedExisting
            } else {
                // Brand-new official semester: create an independent record without mutating existing semesters!
                val newSemName = preview.detectedSemesterName?.trim()?.ifEmpty { null }
                    ?: JwxtSyncStateMachine.formatXnxqToSemesterName(detectedCode)
                    ?: detectedCode
                val newStartDate = confirmedStartDateIso
                    ?.let { DateTimeUtils.parseDate(it) }
                    ?.let { DateTimeUtils.formatDate(DateTimeUtils.mondayOf(it)) }
                    ?: preview.detectedStartDateIso
                        ?.let { DateTimeUtils.parseDate(it) }
                        ?.let { DateTimeUtils.formatDate(DateTimeUtils.mondayOf(it)) }
                    ?: JwxtSyncStateMachine.defaultStartDateForSemesterCode(detectedCode)
                val newTotalWeeks = preview.detectedMaxWeek
                    .takeIf { it in JwxtSyncStateMachine.MIN_VALID_SEMESTER_WEEKS..JwxtSyncStateMachine.MAX_VALID_SEMESTER_WEEKS }
                    ?: 20

                if (switchViewingToTargetSemester) {
                    dao.clearActiveSemesters()
                }
                if (setTargetAsCurrentReminder) {
                    dao.clearCurrentReminderSemesters()
                }
                val newEntity = SemesterEntity(
                    name = newSemName,
                    startDate = newStartDate,
                    totalWeeks = newTotalWeeks,
                    isActive = switchViewingToTargetSemester,
                    semesterCode = detectedCode,
                    userCustomizedStartDate = false,
                    userCustomizedTimeSlots = false,
                    isCurrentForReminder = setTargetAsCurrentReminder
                )
                val newId = dao.insertSemester(newEntity)
                insertDefaultTimeSlots(newId)
                targetSemester = newEntity.copy(id = newId)
                createdNewSemester = true
            }
        }

        val resolvedSemesterId = targetSemester.id

        if (!createdNewSemester) {
            if (switchViewingToTargetSemester && !targetSemester.isActive) {
                dao.clearActiveSemesters()
                dao.activateSemester(resolvedSemesterId)
                targetSemester = targetSemester.copy(isActive = true)
            }
            if (setTargetAsCurrentReminder && !targetSemester.isCurrentForReminder) {
                dao.clearCurrentReminderSemesters()
                dao.markCurrentReminderSemester(resolvedSemesterId)
                targetSemester = targetSemester.copy(isCurrentForReminder = true)
            }
        }

        // Update target semester metadata safely (never renaming an old semester to a different official semester when isolated)
        val sameOrEmptySemester = !createNewSemesterIfDifferent ||
            !JwxtSyncStateMachine.isSemesterChanged(targetSemester.semesterCode.ifBlank { targetSemester.name }, preview.detectedSemesterName)
        val newName = if (applyDetectedSemesterMeta && sameOrEmptySemester) {
            preview.detectedSemesterName ?: targetSemester.name
        } else {
            targetSemester.name
        }
        val newCode = if (targetSemester.semesterCode.isBlank() && detectedCode != null && sameOrEmptySemester) {
            detectedCode
        } else {
            targetSemester.semesterCode
        }
        val newTotalWeeks = if (applyDetectedSemesterMeta &&
            preview.detectedMaxWeek in JwxtSyncStateMachine.MIN_VALID_SEMESTER_WEEKS..JwxtSyncStateMachine.MAX_VALID_SEMESTER_WEEKS
        ) {
            if (createdNewSemester || JwxtSyncStateMachine.isSemesterChanged(targetSemester.name, preview.detectedSemesterName)) {
                preview.detectedMaxWeek
            } else {
                maxOf(targetSemester.totalWeeks, preview.detectedMaxWeek).coerceAtMost(JwxtSyncStateMachine.MAX_VALID_SEMESTER_WEEKS)
            }
        } else {
            targetSemester.totalWeeks
        }
        val newStartDate = confirmedStartDateIso
            ?.let { DateTimeUtils.parseDate(it) }
            ?.let { DateTimeUtils.formatDate(DateTimeUtils.mondayOf(it)) }
            ?: targetSemester.startDate

        if (newName != targetSemester.name ||
            newTotalWeeks != targetSemester.totalWeeks ||
            newStartDate != targetSemester.startDate ||
            newCode != targetSemester.semesterCode
        ) {
            targetSemester = targetSemester.copy(
                name = newName,
                startDate = newStartDate,
                totalWeeks = newTotalWeeks,
                semesterCode = newCode
            )
            dao.updateSemester(targetSemester)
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
                dao.deleteTimeSlotsForSemester(resolvedSemesterId)
                dao.insertTimeSlots(
                    validated.timeSlots.mapIndexed { idx, (start, end) ->
                        TimeSlotEntity(
                            semesterId = resolvedSemesterId,
                            sectionNumber = idx + 1,
                            startTime = start,
                            endTime = end
                        )
                    }
                )
            }
        }

        // Allow empty newly-created semester cleanly without touching any existing semester's data
        if (preview.candidates.isEmpty() && createdNewSemester) {
            return@withTransaction ImportCommitSummary(
                insertedCount = 0,
                skippedDuplicateCount = 0,
                targetSemesterId = resolvedSemesterId,
                targetSemesterName = targetSemester.name,
                createdNewSemester = true
            )
        }

        if (mode == ImportMode.REPLACE_IMPORTED_KEEP_MANUAL) {
            return@withTransaction commitDiffSyncInTransaction(
                semesterId = resolvedSemesterId,
                semesterName = targetSemester.name,
                createdNewSemester = createdNewSemester,
                candidates = preview.candidates,
                conflictPolicy = conflictPolicy,
                allowDestructiveDelete = allowDestructiveDelete,
                removedConflictPolicy = removedConflictPolicy
            )
        }

        val existingKeys = buildExistingSemanticKeys(resolvedSemesterId).toMutableSet()
        val existingCourses = dao.getCourses(resolvedSemesterId)
        val existingSessions = dao.getSessionsForSemester(resolvedSemesterId)
        val manualCourseIds = existingSessions.filter { it.source == SessionSource.MANUAL }.map { it.courseId }.toSet()
        val courseByNameTeacher = HashMap<Pair<String, String>, CourseEntity>()
        val colorByCourseName = HashMap<String, Int>()
        for (c in existingCourses) {
            val cName = ScheduleFieldNormalizer.canonicalKeyPart(c.name)
            val cTeacher = ScheduleFieldNormalizer.canonicalKeyPart(c.teacher)
            // Strict ownership isolation: IMPORTED sessions NEVER reuse a CourseEntity owned by MANUAL sessions
            if (c.id !in manualCourseIds) {
                courseByNameTeacher[cName to cTeacher] = c
            }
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
                semesterId = resolvedSemesterId,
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
            unchangedCount = skipped,
            targetSemesterId = resolvedSemesterId,
            targetSemesterName = targetSemester.name,
            createdNewSemester = createdNewSemester
        )
    }

    private suspend fun commitDiffSyncInTransaction(
        semesterId: Long,
        semesterName: String,
        createdNewSemester: Boolean,
        candidates: List<ImportCourseCandidate>,
        conflictPolicy: ConflictResolutionPolicy,
        allowDestructiveDelete: Boolean,
        removedConflictPolicy: RemovedCourseConflictPolicy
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

        // Strict ownership isolation: IMPORTED sessions NEVER share CourseEntity rows with MANUAL sessions
        val manualCourseIds = existingSessions.filter { it.source == SessionSource.MANUAL }.map { it.courseId }.toSet()
        val courseByNameTeacher = HashMap<Pair<String, String>, CourseEntity>()
        val colorByCourseName = HashMap<String, Int>()
        for (c in existingCourses) {
            val cName = ScheduleFieldNormalizer.canonicalKeyPart(c.name)
            val cTeacher = ScheduleFieldNormalizer.canonicalKeyPart(c.teacher)
            if (c.id !in manualCourseIds) {
                courseByNameTeacher[cName to cTeacher] = c
            }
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
                    // When official weekMask changes (e.g. full -> odd/even), clear stale weekMask in ALL_WEEKS override
                    // if it simply echoed the previous official weekMask, so new official weeks are never overwritten/ghosted.
                    if (upd.existing.session.weekMask != upd.incoming.weekMask) {
                        for (ov in upd.existing.overrides) {
                            if (ov.targetWeek == null) {
                                normalizeAllWeekOverrideForWeekChange(ov, upd.existing.session.weekMask)
                                    ?.let { dao.updateOverride(it) }
                            }
                        }
                    }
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
                        if (w == null) {
                            // ALL_WEEKS override: clear stale full weekMask so split parts retain their own official weeks,
                            // AND clone the ALL_WEEKS override onto every extra split part so edits/notes aren't lost!
                            val normalized = normalizeAllWeekOverrideForWeekChange(ov, sp.existing.session.weekMask) ?: ov
                            if (normalized != ov) {
                                dao.updateOverride(normalized)
                            }
                            val payloadForExtras = if (normalized.operation == OverrideOperation.MODIFY) {
                                OverridePayload.fromJson(normalized.updatedData).copy(weekMask = null).toJson()
                            } else {
                                normalized.updatedData
                            }
                            for ((_, extraSessionId) in extraInsertedPairs) {
                                dao.insertOverride(
                                    CourseOverrideEntity(
                                        id = 0L,
                                        targetSessionId = extraSessionId,
                                        targetWeek = null,
                                        operation = normalized.operation,
                                        updatedData = payloadForExtras,
                                        updatedAt = normalized.updatedAt
                                    )
                                )
                            }
                            preservedOverrides++
                        } else {
                            if (!WeekMaskUtils.hasWeek(sp.primaryIncoming.weekMask, w)) {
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
                var primaryHasAllWeekOverride = false
                for (ov in mg.primaryExisting.overrides) {
                    if (ov.targetWeek == null) {
                        primaryHasAllWeekOverride = true
                        // Clear stale partial weekMask so merged weeks aren't hidden!
                        normalizeAllWeekOverrideForWeekChange(ov, mg.primaryExisting.session.weekMask)
                            ?.let { dao.updateOverride(it) }
                    }
                }
                preservedOverrides += mg.primaryExisting.overrides.size
                val existingWeeks = mg.primaryExisting.overrides.mapNotNull { it.targetWeek }.toMutableSet()
                for (sec in mg.mergedOutExisting) {
                    for (ov in sec.overrides) {
                        val w = ov.targetWeek
                        if (w == null) {
                            if (!primaryHasAllWeekOverride) {
                                val normalized = normalizeAllWeekOverrideForWeekChange(ov, sec.session.weekMask) ?: ov
                                dao.updateOverride(normalized.copy(targetSessionId = mg.primaryExisting.session.id))
                                primaryHasAllWeekOverride = true
                                preservedOverrides++
                            }
                        } else if (w !in existingWeeks) {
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

        // 6. REMOVED (strictly guarded by allowDestructiveDelete & explicit removedConflictPolicy)
        for (rem in diff.removed) {
            if (!allowDestructiveDelete) {
                blockedDeletes++
                preservedOverrides += rem.overrides.size
                continue
            }
            if (rem.overrides.isNotEmpty()) {
                when (removedConflictPolicy) {
                    RemovedCourseConflictPolicy.UNDECIDED -> {
                        throw IllegalStateException("官方已取消「${rem.course.name}」但本地存在调课记录，请明确选择保留为手动课程或接受取消")
                    }
                    RemovedCourseConflictPolicy.KEEP_AS_MANUAL -> {
                        // Isolate CourseEntity ownership if shared with other IMPORTED sessions
                        val siblings = dao.getSessionsByCourseId(rem.course.id)
                        val manualCourseId = if (siblings.any { it.id != rem.session.id && it.source == SessionSource.IMPORTED }) {
                            dao.insertCourse(rem.course.copy(id = 0L))
                        } else {
                            rem.course.id
                        }
                        dao.updateSession(rem.session.copy(courseId = manualCourseId, source = SessionSource.MANUAL))
                        convertedToManual++
                        preservedOverrides += rem.overrides.size
                    }
                    RemovedCourseConflictPolicy.ACCEPT_CANCELLATION -> {
                        dao.deleteSessionById(rem.session.id)
                        removed++
                    }
                }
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
            blockedDeleteCount = blockedDeletes,
            targetSemesterId = semesterId,
            targetSemesterName = semesterName,
            createdNewSemester = createdNewSemester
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

        val sessionsUsingOld = dao.getSessionsByCourseId(oldCourse.id)
        val oldSharedWithManual = sessionsUsingOld.any { it.source == SessionSource.MANUAL }

        if (oldTeacherKey == newTeacherKey && !oldSharedWithManual) {
            return oldCourse
        }

        courseByNameTeacher[newNameKey to newTeacherKey]?.let { return it }

        if (sessionsUsingOld.size <= 1 && !oldSharedWithManual) {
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

    /**
     * When an ALL_WEEKS MODIFY override stored the old official [oldOfficialWeekMask] solely because
     * the editor form submitted all fields (e.g. user only changed location/note/color), clears
     * `weekMask` to `null` so official week changes (odd/even, split, merge) take effect cleanly
     * without duplicating or hiding weeks.
     */
    private fun normalizeAllWeekOverrideForWeekChange(
        ov: CourseOverrideEntity,
        oldOfficialWeekMask: Long
    ): CourseOverrideEntity? {
        if (ov.targetWeek != null || ov.operation != OverrideOperation.MODIFY) return null
        val payload = OverridePayload.fromJson(ov.updatedData)
        if (payload.weekMask == null) return null
        if (payload.weekMask == oldOfficialWeekMask) {
            return ov.copy(updatedData = payload.copy(weekMask = null).toJson())
        }
        return null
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
