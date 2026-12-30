package com.personal.campus.schedule.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.personal.campus.schedule.data.local.entity.CalendarEventMappingEntity
import com.personal.campus.schedule.data.local.entity.CourseEntity
import com.personal.campus.schedule.data.local.entity.CourseOverrideEntity
import com.personal.campus.schedule.data.local.entity.CourseSessionEntity
import com.personal.campus.schedule.data.local.entity.SemesterEntity
import com.personal.campus.schedule.data.local.entity.TimeSlotEntity
import kotlinx.coroutines.flow.Flow

data class SemesterSessionCount(
    val semesterId: Long,
    val sessionCount: Int
)

@Dao
interface ScheduleDao {

    // --- Semesters ---

    @Query("SELECT * FROM semesters ORDER BY id ASC")
    fun observeSemesters(): Flow<List<SemesterEntity>>

    @Query("SELECT * FROM semesters ORDER BY id ASC")
    suspend fun getAllSemesters(): List<SemesterEntity>

    @Query("SELECT * FROM semesters WHERE isActive = 1 LIMIT 1")
    fun observeActiveSemester(): Flow<SemesterEntity?>

    @Query("SELECT * FROM semesters WHERE isActive = 1 LIMIT 1")
    suspend fun getActiveSemester(): SemesterEntity?

    @Query("SELECT * FROM semesters WHERE isCurrentForReminder = 1 LIMIT 1")
    fun observeCurrentReminderSemester(): Flow<SemesterEntity?>

    @Query("SELECT * FROM semesters WHERE isCurrentForReminder = 1 LIMIT 1")
    suspend fun getCurrentReminderSemester(): SemesterEntity?

    @Query("SELECT * FROM semesters WHERE id = :semesterId LIMIT 1")
    suspend fun getSemesterById(semesterId: Long): SemesterEntity?

    @Query("SELECT * FROM semesters WHERE semesterCode = :code AND semesterCode != '' LIMIT 1")
    suspend fun getSemesterByCode(code: String): SemesterEntity?

    @Query("SELECT * FROM semesters ORDER BY id ASC LIMIT 1")
    suspend fun getFirstSemester(): SemesterEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSemester(semester: SemesterEntity): Long

    @Update
    suspend fun updateSemester(semester: SemesterEntity)

    @Query("UPDATE semesters SET isActive = 0")
    suspend fun clearActiveSemesters()

    @Query("UPDATE semesters SET isActive = 1 WHERE id = :semesterId")
    suspend fun activateSemester(semesterId: Long)

    @Query("UPDATE semesters SET isCurrentForReminder = 0")
    suspend fun clearCurrentReminderSemesters()

    @Query("UPDATE semesters SET isCurrentForReminder = 1 WHERE id = :semesterId")
    suspend fun markCurrentReminderSemester(semesterId: Long)

    @Query("DELETE FROM semesters WHERE id = :semesterId")
    suspend fun deleteSemesterById(semesterId: Long)

    @Query(
        """
        SELECT c.semesterId AS semesterId, COUNT(cs.id) AS sessionCount
        FROM course_sessions cs
        INNER JOIN courses c ON cs.courseId = c.id
        GROUP BY c.semesterId
        """
    )
    fun observeSessionCountsBySemester(): Flow<List<SemesterSessionCount>>

    // --- Time Slots ---

    @Query("SELECT * FROM time_slots WHERE semesterId = :semesterId ORDER BY sectionNumber ASC")
    fun observeTimeSlots(semesterId: Long): Flow<List<TimeSlotEntity>>

    @Query("SELECT * FROM time_slots WHERE semesterId = :semesterId ORDER BY sectionNumber ASC")
    suspend fun getTimeSlots(semesterId: Long): List<TimeSlotEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTimeSlots(slots: List<TimeSlotEntity>)

    @Query("DELETE FROM time_slots WHERE semesterId = :semesterId")
    suspend fun deleteTimeSlotsForSemester(semesterId: Long)

    // --- Courses ---

    @Query("SELECT * FROM courses WHERE semesterId = :semesterId ORDER BY id ASC")
    fun observeCourses(semesterId: Long): Flow<List<CourseEntity>>

    @Query("SELECT * FROM courses WHERE semesterId = :semesterId ORDER BY id ASC")
    suspend fun getCourses(semesterId: Long): List<CourseEntity>

    @Query("SELECT * FROM courses WHERE id = :courseId LIMIT 1")
    suspend fun getCourseById(courseId: Long): CourseEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCourse(course: CourseEntity): Long

    @Update
    suspend fun updateCourse(course: CourseEntity)

    @Query("DELETE FROM courses WHERE id = :courseId")
    suspend fun deleteCourseById(courseId: Long)

    @Query("DELETE FROM courses WHERE semesterId = :semesterId AND id NOT IN (SELECT DISTINCT courseId FROM course_sessions)")
    suspend fun deleteOrphanCourses(semesterId: Long)

    // --- Sessions ---

    @Query(
        """
        SELECT cs.* FROM course_sessions cs
        INNER JOIN courses c ON cs.courseId = c.id
        WHERE c.semesterId = :semesterId
        ORDER BY cs.dayOfWeek ASC, cs.startSection ASC
        """
    )
    fun observeSessionsForSemester(semesterId: Long): Flow<List<CourseSessionEntity>>

    @Query(
        """
        SELECT cs.* FROM course_sessions cs
        INNER JOIN courses c ON cs.courseId = c.id
        WHERE c.semesterId = :semesterId
        ORDER BY cs.dayOfWeek ASC, cs.startSection ASC
        """
    )
    suspend fun getSessionsForSemester(semesterId: Long): List<CourseSessionEntity>

    @Query("SELECT * FROM course_sessions WHERE id = :sessionId LIMIT 1")
    suspend fun getSessionById(sessionId: Long): CourseSessionEntity?

    @Query("SELECT * FROM course_sessions WHERE courseId = :courseId")
    suspend fun getSessionsByCourseId(courseId: Long): List<CourseSessionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSession(session: CourseSessionEntity): Long

    @Update
    suspend fun updateSession(session: CourseSessionEntity)

    @Query("DELETE FROM course_sessions WHERE id = :sessionId")
    suspend fun deleteSessionById(sessionId: Long)

    @Query(
        """
        DELETE FROM course_sessions
        WHERE source = 'IMPORTED'
        AND courseId IN (SELECT id FROM courses WHERE semesterId = :semesterId)
        """
    )
    suspend fun deleteImportedSessionsForSemester(semesterId: Long)

    // --- Overrides ---

    @Query(
        """
        SELECT co.* FROM course_overrides co
        INNER JOIN course_sessions cs ON co.targetSessionId = cs.id
        INNER JOIN courses c ON cs.courseId = c.id
        WHERE c.semesterId = :semesterId
        """
    )
    fun observeOverridesForSemester(semesterId: Long): Flow<List<CourseOverrideEntity>>

    @Query(
        """
        SELECT co.* FROM course_overrides co
        INNER JOIN course_sessions cs ON co.targetSessionId = cs.id
        INNER JOIN courses c ON cs.courseId = c.id
        WHERE c.semesterId = :semesterId
        """
    )
    suspend fun getOverridesForSemester(semesterId: Long): List<CourseOverrideEntity>

    @Query("SELECT * FROM course_overrides WHERE targetSessionId = :sessionId")
    suspend fun getOverridesForSession(sessionId: Long): List<CourseOverrideEntity>

    @Query("SELECT * FROM course_overrides WHERE targetSessionId = :sessionId AND targetWeek IS NULL LIMIT 1")
    suspend fun getAllWeekOverride(sessionId: Long): CourseOverrideEntity?

    @Query("SELECT * FROM course_overrides WHERE targetSessionId = :sessionId AND targetWeek = :week LIMIT 1")
    suspend fun getSingleWeekOverride(sessionId: Long, week: Int): CourseOverrideEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOverride(override: CourseOverrideEntity): Long

    @Update
    suspend fun updateOverride(override: CourseOverrideEntity)

    @Query("DELETE FROM course_overrides WHERE id = :overrideId")
    suspend fun deleteOverrideById(overrideId: Long)

    @Query("DELETE FROM course_overrides WHERE targetSessionId = :sessionId AND targetWeek IS NOT NULL")
    suspend fun deleteSingleWeekOverridesForSession(sessionId: Long)

    @Query("DELETE FROM course_overrides WHERE targetSessionId = :sessionId")
    suspend fun deleteOverridesForSession(sessionId: Long)

    // --- System Calendar Event Mappings (Room v2) ---

    @Query("SELECT * FROM calendar_event_mappings WHERE semesterId = :semesterId")
    suspend fun getCalendarMappingsForSemester(semesterId: Long): List<CalendarEventMappingEntity>

    @Query("SELECT * FROM calendar_event_mappings")
    suspend fun getAllCalendarMappings(): List<CalendarEventMappingEntity>

    @Query("SELECT systemEventId FROM calendar_event_mappings")
    suspend fun getAllMappedSystemEventIds(): List<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCalendarMapping(mapping: CalendarEventMappingEntity): Long

    @Query("DELETE FROM calendar_event_mappings WHERE id = :id")
    suspend fun deleteCalendarMappingById(id: Long)

    @Query("DELETE FROM calendar_event_mappings WHERE semesterId = :semesterId")
    suspend fun deleteCalendarMappingsForSemester(semesterId: Long)
}
