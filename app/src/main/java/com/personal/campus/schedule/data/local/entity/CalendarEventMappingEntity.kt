package com.personal.campus.schedule.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Stable 1-to-1 mapping between a resolved course occurrence (sessionId + weekNumber)
 * and the corresponding Android CalendarContract event created by this app.
 *
 * Ensures idempotent calendar sync (zero duplicates) and guarantees this app NEVER modifies
 * or deletes calendar events created by other apps or the user.
 */
@Entity(
    tableName = "calendar_event_mappings",
    indices = [
        Index(value = ["sessionId", "weekNumber"], unique = true),
        Index(value = ["semesterId"])
    ]
)
data class CalendarEventMappingEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val semesterId: Long,
    val sessionId: Long,
    val weekNumber: Int,
    val calendarId: Long,
    val systemEventId: Long,
    val fingerprint: String,
    val updatedAt: Long = System.currentTimeMillis()
)
