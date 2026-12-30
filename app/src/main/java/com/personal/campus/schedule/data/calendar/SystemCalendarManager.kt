package com.personal.campus.schedule.data.calendar

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import com.personal.campus.schedule.data.local.entity.CalendarEventMappingEntity
import com.personal.campus.schedule.data.repository.ScheduleRepository
import com.personal.campus.schedule.domain.calendar.FestivalCatalog
import com.personal.campus.schedule.domain.usecase.PersonalCalendarEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TimeZone

data class SystemCalendarAccount(
    val id: Long,
    val displayName: String,
    val accountName: String,
    val accountType: String,
    val colorInt: Int,
    val isWritable: Boolean,
    val isLocal: Boolean,
    val isDedicatedAppCalendar: Boolean,
    val isHolidayCalendar: Boolean
) {
    val isCloudSynced: Boolean
        get() = !isLocal && accountType.isNotBlank() && accountType != CalendarContract.ACCOUNT_TYPE_LOCAL
}

data class CalendarSyncReport(
    val success: Boolean,
    val targetCalendarId: Long = -1L,
    val targetCalendarName: String = "",
    val inserted: Int = 0,
    val updated: Int = 0,
    val deleted: Int = 0,
    val unchanged: Int = 0,
    val failedCount: Int = 0,
    val message: String = ""
)

/**
 * Android CalendarContract bridge for:
 * 1) Reading local / OEM / account-synced calendars and expanding recurring/multi-day/all-day instances
 * 2) Managing a dedicated local 「我的课表」 calendar (or user-selected target calendar)
 * 3) Idempotent course-to-calendar writing/updating/deleting using Room [CalendarEventMappingEntity]
 *    without ever altering or removing events created by other apps.
 */
object SystemCalendarManager {

    private val calendarSyncMutex = Mutex()

    /**
     * Pure-Kotlin report builder ensuring any insert/update/delete failure accurately marks
     * [CalendarSyncReport.success] = false instead of silently reporting success.
     */
    fun buildSyncReport(
        targetCalendarId: Long,
        targetCalendarName: String,
        inserted: Int,
        updated: Int,
        deleted: Int,
        unchanged: Int,
        failedInserts: Int,
        failedUpdates: Int,
        failedDeletes: Int
    ): CalendarSyncReport {
        val totalFailed = failedInserts + failedUpdates + failedDeletes
        val msg = if (totalFailed > 0) {
            "同步「$targetCalendarName」存在 $totalFailed 项失败（写入失败 $failedInserts、更新失败 $failedUpdates、删除失败 $failedDeletes；成功：新增 $inserted，更新 $updated，清理 $deleted）"
        } else {
            "已同步至「$targetCalendarName」：新增 $inserted，更新 $updated，清理 $deleted，未变 $unchanged"
        }
        return CalendarSyncReport(
            success = totalFailed == 0,
            targetCalendarId = targetCalendarId,
            targetCalendarName = targetCalendarName,
            inserted = inserted,
            updated = updated,
            deleted = deleted,
            unchanged = unchanged,
            failedCount = totalFailed,
            message = msg
        )
    }

    const val DEDICATED_ACCOUNT_NAME = "我的课表"
    const val DEDICATED_CALENDAR_NAME = "my_campus_schedule_calendar"
    const val DEDICATED_DISPLAY_NAME = "我的课表"
    private const val DEDICATED_COLOR = 0xFF3B82F6.toInt()

    fun hasReadPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED

    fun hasWritePermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED

    suspend fun listCalendars(context: Context): List<SystemCalendarAccount> = withContext(Dispatchers.IO) {
        if (!hasReadPermission(context)) return@withContext emptyList()
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.ACCOUNT_TYPE,
            CalendarContract.Calendars.CALENDAR_COLOR,
            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
            CalendarContract.Calendars.NAME
        )
        val result = ArrayList<SystemCalendarAccount>()
        runCatching {
            context.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                projection,
                null,
                null,
                "${CalendarContract.Calendars.CALENDAR_DISPLAY_NAME} ASC"
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    val displayName = cursor.getString(1).orEmpty().ifBlank { "未命名日历" }
                    val accountName = cursor.getString(2).orEmpty()
                    val accountType = cursor.getString(3).orEmpty()
                    val color = cursor.getInt(4)
                    val access = cursor.getInt(5)
                    val internalName = cursor.getString(6).orEmpty()
                    val isWritable = access >= CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR
                    val isLocal = accountType == CalendarContract.ACCOUNT_TYPE_LOCAL || accountType.isBlank()
                    val isDedicated = internalName == DEDICATED_CALENDAR_NAME &&
                        accountName == DEDICATED_ACCOUNT_NAME && isLocal
                    val isHoliday = FestivalCatalog.isHolidayCalendarName(displayName, accountName)
                    result.add(
                        SystemCalendarAccount(
                            id = id,
                            displayName = displayName,
                            accountName = accountName,
                            accountType = accountType,
                            colorInt = color,
                            isWritable = isWritable,
                            isLocal = isLocal,
                            isDedicatedAppCalendar = isDedicated,
                            isHolidayCalendar = isHoliday
                        )
                    )
                }
            }
        }
        result.sortedWith(
            compareByDescending<SystemCalendarAccount> { it.isDedicatedAppCalendar }
                .thenBy { it.isHolidayCalendar }
                .thenBy { it.displayName }
        )
    }

    /**
     * Queries Android CalendarContract.Instances for a specific [targetDate], automatically expanding
     * recurring events (RRULE), multi-day events, and all-day events (properly converting UTC all-day
     * boundaries). Filters out events written by this app to prevent duplicate display.
     */
    suspend fun queryEventsForDate(
        context: Context,
        targetDate: LocalDate,
        allowedCalendarIds: Set<Long>,
        ownMappedEventIds: Set<Long>,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<PersonalCalendarEvent> = withContext(Dispatchers.IO) {
        if (!hasReadPermission(context)) return@withContext emptyList()

        val calendarMeta = listCalendars(context).associateBy { it.id }
        val dayStartMs = targetDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val dayEndMs = targetDate.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        // Pad query window by ±1 day so UTC-anchored all-day events are never missed across timezones
        val queryStartMs = dayStartMs - 24 * 3600_000L
        val queryEndMs = dayEndMs + 24 * 3600_000L

        val uriBuilder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(uriBuilder, queryStartMs)
        ContentUris.appendId(uriBuilder, queryEndMs)

        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.CALENDAR_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.DESCRIPTION,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.DISPLAY_COLOR,
            CalendarContract.Instances.RRULE
        )

        val out = ArrayList<PersonalCalendarEvent>()
        val seenInstances = HashSet<String>()

        runCatching {
            context.contentResolver.query(
                uriBuilder.build(),
                projection,
                "${CalendarContract.Instances.VISIBLE} = 1",
                null,
                "${CalendarContract.Instances.BEGIN} ASC"
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val eventId = cursor.getLong(0)
                    val calendarId = cursor.getLong(1)
                    val title = cursor.getString(2).orEmpty().trim()
                    if (title.isEmpty()) continue
                    val location = cursor.getString(3).orEmpty().trim()
                    val description = cursor.getString(4).orEmpty()
                    val beginMs = cursor.getLong(5)
                    val endMs = cursor.getLong(6)
                    val allDay = cursor.getInt(7) == 1
                    val color = cursor.getInt(8)
                    val rrule = cursor.getString(9).orEmpty()

                    val cal = calendarMeta[calendarId]
                    val isHolidayCal = cal?.isHolidayCalendar == true

                    // Exclude our own synced course events so courses are never duplicated as personal events
                    if (cal?.isDedicatedAppCalendar == true ||
                        eventId in ownMappedEventIds ||
                        description.contains(CourseCalendarSyncPlanner.APP_EVENT_MARKER)
                    ) {
                        continue
                    }

                    // Respect user calendar selection (still allow holiday calendars to feed festival metadata)
                    if (allowedCalendarIds.isNotEmpty() && calendarId !in allowedCalendarIds && !isHolidayCal) {
                        continue
                    }

                    val isMultiDay: Boolean
                    val fallsOnDate: Boolean
                    if (allDay) {
                        val startUtcDate = Instant.ofEpochMilli(beginMs).atZone(ZoneOffset.UTC).toLocalDate()
                        val endUtcExclusive = Instant.ofEpochMilli(maxOf(endMs, beginMs + 86_400_000L))
                            .atZone(ZoneOffset.UTC).toLocalDate()
                        val lastInclusiveDate = if (endUtcExclusive.isAfter(startUtcDate)) {
                            endUtcExclusive.minusDays(1)
                        } else {
                            startUtcDate
                        }
                        isMultiDay = lastInclusiveDate.isAfter(startUtcDate)
                        fallsOnDate = !targetDate.isBefore(startUtcDate) && !targetDate.isAfter(lastInclusiveDate)
                    } else {
                        val effectiveEnd = if (endMs > beginMs) endMs else beginMs + 1_000L
                        val startLocalDate = Instant.ofEpochMilli(beginMs).atZone(zoneId).toLocalDate()
                        val endLocalDate = Instant.ofEpochMilli(effectiveEnd - 1L).atZone(zoneId).toLocalDate()
                        isMultiDay = endLocalDate.isAfter(startLocalDate)
                        fallsOnDate = effectiveEnd > dayStartMs && beginMs < dayEndMs
                    }

                    if (!fallsOnDate) continue

                    val instanceKey = "$eventId:$beginMs:$endMs"
                    if (!seenInstances.add(instanceKey)) continue

                    out.add(
                        PersonalCalendarEvent(
                            eventId = eventId,
                            calendarId = calendarId,
                            calendarName = cal?.displayName ?: "系统日历",
                            accountName = cal?.accountName.orEmpty(),
                            title = title,
                            location = location,
                            description = description,
                            startEpochMillis = beginMs,
                            endEpochMillis = endMs,
                            allDay = allDay,
                            colorInt = color,
                            isRecurring = rrule.isNotBlank(),
                            isMultiDay = isMultiDay,
                            isHolidayCalendar = isHolidayCal
                        )
                    )
                }
            }
        }
        out
    }

    /**
     * Ensures the dedicated local 「我的课表」 calendar exists in Android's CalendarProvider.
     * Returns its calendar ID, or null if creation is unsupported by the OEM provider.
     */
    suspend fun ensureDedicatedAppCalendar(context: Context): Long? = withContext(Dispatchers.IO) {
        if (!hasReadPermission(context) || !hasWritePermission(context)) return@withContext null

        val existing = listCalendars(context).firstOrNull { it.isDedicatedAppCalendar }
        if (existing != null) return@withContext existing.id

        val syncUri = asSyncAdapterUri(
            CalendarContract.Calendars.CONTENT_URI,
            DEDICATED_ACCOUNT_NAME,
            CalendarContract.ACCOUNT_TYPE_LOCAL
        )
        val values = ContentValues().apply {
            put(CalendarContract.Calendars.ACCOUNT_NAME, DEDICATED_ACCOUNT_NAME)
            put(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(CalendarContract.Calendars.NAME, DEDICATED_CALENDAR_NAME)
            put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, DEDICATED_DISPLAY_NAME)
            put(CalendarContract.Calendars.CALENDAR_COLOR, DEDICATED_COLOR)
            put(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, CalendarContract.Calendars.CAL_ACCESS_OWNER)
            put(CalendarContract.Calendars.OWNER_ACCOUNT, DEDICATED_ACCOUNT_NAME)
            put(CalendarContract.Calendars.CALENDAR_TIME_ZONE, TimeZone.getDefault().id)
            put(CalendarContract.Calendars.VISIBLE, 1)
            put(CalendarContract.Calendars.SYNC_EVENTS, 1)
        }
        runCatching {
            val insertedUri = context.contentResolver.insert(syncUri, values)
            insertedUri?.let { ContentUris.parseId(it) }
        }.getOrNull()
    }

    /**
     * Idempotently syncs all resolved course occurrences of the active semester to the target
     * system calendar (preferring the dedicated 「我的课表」 calendar unless the user selected another).
     * Never modifies or deletes events not tracked in [CalendarEventMappingEntity].
     */
    suspend fun syncCoursesToSystemCalendar(
        context: Context,
        repository: ScheduleRepository,
        preferredTargetCalendarId: Long,
        targetSemesterId: Long? = null
    ): CalendarSyncReport = withContext(Dispatchers.IO) {
        calendarSyncMutex.withLock {
            syncCoursesToSystemCalendarLocked(
                context = context,
                repository = repository,
                preferredTargetCalendarId = preferredTargetCalendarId,
                targetSemesterId = targetSemesterId
            )
        }
    }

    private suspend fun syncCoursesToSystemCalendarLocked(
        context: Context,
        repository: ScheduleRepository,
        preferredTargetCalendarId: Long,
        targetSemesterId: Long? = null
    ): CalendarSyncReport {
        if (!hasReadPermission(context) || !hasWritePermission(context)) {
            return CalendarSyncReport(
                success = false,
                message = "尚未授予系统日历读写权限，无法同步课程到系统日历"
            )
        }

        val allCalendars = listCalendars(context)
        val writable = allCalendars.filter { it.isWritable }

        var targetCal = writable.firstOrNull { it.id == preferredTargetCalendarId }
        if (targetCal == null) {
            val dedicatedId = ensureDedicatedAppCalendar(context)
            if (dedicatedId != null) {
                targetCal = listCalendars(context).firstOrNull { it.id == dedicatedId }
            }
        }
        if (targetCal == null) {
            targetCal = writable.firstOrNull { it.isLocal } ?: writable.firstOrNull()
        }
        if (targetCal == null) {
            return CalendarSyncReport(
                success = false,
                message = "当前设备未找到可写入的系统日历账户"
            )
        }

        val semester = if (targetSemesterId != null && targetSemesterId > 0L) {
            repository.getSemesterByIdSnapshot(targetSemesterId) ?: repository.getCurrentReminderSemesterSnapshot()
        } else {
            repository.getCurrentReminderSemesterSnapshot()
        }
        val courses = repository.getCoursesSnapshot(semester.id)
        val sessions = repository.getSessionsSnapshot(semester.id)
        val overrides = repository.getOverridesSnapshot(semester.id)
        val slots = repository.getTimeSlotsSnapshot(semester.id)
        val existingMappings = repository.getCalendarMappingsForSemester(semester.id)

        val desired = CourseCalendarSyncPlanner.buildDesiredOccurrences(
            semester = semester,
            courses = courses,
            sessions = sessions,
            overrides = overrides,
            timeSlots = slots
        )
        val diff = CourseCalendarSyncPlanner.computeSyncDiff(
            desired = desired,
            existingMappings = existingMappings,
            targetCalendarId = targetCal.id
        )

        val tzId = TimeZone.getDefault().id
        var deletedCount = 0
        var updatedCount = 0
        var insertedCount = 0
        var failedDeletes = 0
        var failedUpdates = 0
        var failedInserts = 0

        // 1. Delete stale / removed / migrated mapped events (ONLY events created by this app!)
        for (mapping in diff.toDelete) {
            val deleteResult = runCatching {
                val delUri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, mapping.systemEventId)
                context.contentResolver.delete(delUri, null, null)
            }
            if (deleteResult.isSuccess) {
                repository.deleteCalendarMappingById(mapping.id)
                deletedCount++
            } else {
                // Keep mapping so subsequent sync can retry deleting the orphaned calendar event
                failedDeletes++
            }
        }

        // 2. Update changed mapped events in place (re-inserting only if user deleted the event externally)
        for ((mapping, occ) in diff.toUpdate) {
            val values = buildEventContentValues(targetCal.id, occ, tzId)
            val updateResult = runCatching {
                val updUri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, mapping.systemEventId)
                context.contentResolver.update(updUri, values, null, null)
            }
            if (updateResult.isFailure) {
                failedUpdates++
                continue
            }
            val rows = updateResult.getOrDefault(0)
            if (rows > 0) {
                repository.upsertCalendarMapping(
                    mapping.copy(
                        fingerprint = occ.fingerprint,
                        updatedAt = System.currentTimeMillis()
                    )
                )
                updatedCount++
            } else {
                // External deletion -> insert fresh event and update mapping
                val newId = insertCalendarEvent(context, values)
                if (newId != null) {
                    repository.upsertCalendarMapping(
                        mapping.copy(
                            calendarId = targetCal.id,
                            systemEventId = newId,
                            fingerprint = occ.fingerprint,
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                    insertedCount++
                } else {
                    failedUpdates++
                }
            }
        }

        // 3. Insert newly added course occurrences
        for (occ in diff.toInsert) {
            val values = buildEventContentValues(targetCal.id, occ, tzId)
            val newId = insertCalendarEvent(context, values)
            if (newId != null) {
                repository.upsertCalendarMapping(
                    CalendarEventMappingEntity(
                        semesterId = semester.id,
                        sessionId = occ.sessionId,
                        weekNumber = occ.weekNumber,
                        calendarId = targetCal.id,
                        systemEventId = newId,
                        fingerprint = occ.fingerprint
                    )
                )
                insertedCount++
            } else {
                failedInserts++
            }
        }

        return buildSyncReport(
            targetCalendarId = targetCal.id,
            targetCalendarName = targetCal.displayName,
            inserted = insertedCount,
            updated = updatedCount,
            deleted = deletedCount,
            unchanged = diff.unchangedCount,
            failedInserts = failedInserts,
            failedUpdates = failedUpdates,
            failedDeletes = failedDeletes
        )
    }

    /**
     * Removes ONLY calendar events created by this app (for example when user clears synced course events).
     */
    suspend fun clearAppSyncedEvents(
        context: Context,
        repository: ScheduleRepository
    ): Int = withContext(Dispatchers.IO) {
        calendarSyncMutex.withLock {
            if (!hasWritePermission(context)) return@withLock 0
            val mappings = repository.getAllCalendarMappings()
            var removed = 0
            for (m in mappings) {
                val delRes = runCatching {
                    val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, m.systemEventId)
                    context.contentResolver.delete(uri, null, null)
                }
                if (delRes.isSuccess) {
                    repository.deleteCalendarMappingById(m.id)
                    removed++
                }
            }
            removed
        }
    }

    /**
     * Emits a refresh tick whenever Android's system Calendar database changes.
     */
    fun observeCalendarChanges(context: Context): Flow<Long> = callbackFlow {
        trySend(System.currentTimeMillis())
        if (!hasReadPermission(context)) {
            awaitClose { }
            return@callbackFlow
        }
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                trySend(System.currentTimeMillis())
            }
        }
        runCatching {
            context.contentResolver.registerContentObserver(
                CalendarContract.Events.CONTENT_URI,
                true,
                observer
            )
        }
        awaitClose {
            runCatching { context.contentResolver.unregisterContentObserver(observer) }
        }
    }

    private fun buildEventContentValues(
        calendarId: Long,
        occ: DesiredCourseCalendarEvent,
        timeZoneId: String
    ): ContentValues = ContentValues().apply {
        put(CalendarContract.Events.CALENDAR_ID, calendarId)
        put(CalendarContract.Events.TITLE, occ.title)
        put(CalendarContract.Events.EVENT_LOCATION, occ.location)
        put(CalendarContract.Events.DESCRIPTION, occ.description)
        put(CalendarContract.Events.DTSTART, occ.startEpochMillis)
        put(CalendarContract.Events.DTEND, occ.endEpochMillis)
        put(CalendarContract.Events.EVENT_TIMEZONE, timeZoneId)
        put(CalendarContract.Events.HAS_ALARM, 0) // App manages its own smart reminders
    }

    private fun insertCalendarEvent(context: Context, values: ContentValues): Long? =
        runCatching {
            context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
                ?.let { ContentUris.parseId(it) }
        }.getOrNull()

    private fun asSyncAdapterUri(uri: Uri, accountName: String, accountType: String): Uri =
        uri.buildUpon()
            .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
            .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, accountName)
            .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, accountType)
            .build()
}
