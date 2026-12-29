package com.personal.campus.schedule.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "time_slots",
    foreignKeys = [
        ForeignKey(
            entity = SemesterEntity::class,
            parentColumns = ["id"],
            childColumns = ["semesterId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["semesterId", "sectionNumber"], unique = true)
    ]
)
data class TimeSlotEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val semesterId: Long,
    val sectionNumber: Int,
    /** HH:mm */
    val startTime: String,
    /** HH:mm */
    val endTime: String
)
