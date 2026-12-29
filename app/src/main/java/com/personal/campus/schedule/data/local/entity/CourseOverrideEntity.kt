package com.personal.campus.schedule.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

object OverrideOperation {
    const val MODIFY = "MODIFY"
    const val DELETE = "DELETE"
}

/**
 * Stores non-destructive user edits/deletions layered over imported sessions.
 * - targetWeek == null: overrides all weeks of [targetSessionId]
 * - targetWeek != null: overrides only the specific teaching week
 */
@Entity(
    tableName = "course_overrides",
    foreignKeys = [
        ForeignKey(
            entity = CourseSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["targetSessionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["targetSessionId"]),
        Index(value = ["targetSessionId", "targetWeek"], unique = true)
    ]
)
data class CourseOverrideEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val targetSessionId: Long,
    val targetWeek: Int?,
    /** [OverrideOperation.MODIFY] or [OverrideOperation.DELETE] */
    val operation: String,
    /** JSON payload encoding overridden fields (name, teacher, location, dayOfWeek, startSection, endSection, weekMask, color, note) */
    val updatedData: String = "{}",
    val updatedAt: Long = System.currentTimeMillis()
)
