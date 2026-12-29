package com.personal.campus.schedule.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

object SessionSource {
    const val MANUAL = "MANUAL"
    const val IMPORTED = "IMPORTED"
}

@Entity(
    tableName = "course_sessions",
    foreignKeys = [
        ForeignKey(
            entity = CourseEntity::class,
            parentColumns = ["id"],
            childColumns = ["courseId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["courseId"]),
        Index(value = ["dayOfWeek", "startSection"])
    ]
)
data class CourseSessionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val courseId: Long,
    /** 1 = Monday .. 7 = Sunday */
    val dayOfWeek: Int,
    val startSection: Int,
    val endSection: Int,
    val location: String = "",
    /** Bitmask of teaching weeks (bit w-1 represents week w) */
    val weekMask: Long,
    /** [SessionSource.MANUAL] or [SessionSource.IMPORTED] */
    val source: String = SessionSource.MANUAL
)
