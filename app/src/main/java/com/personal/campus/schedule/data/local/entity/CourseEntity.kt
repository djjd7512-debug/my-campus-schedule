package com.personal.campus.schedule.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "courses",
    foreignKeys = [
        ForeignKey(
            entity = SemesterEntity::class,
            parentColumns = ["id"],
            childColumns = ["semesterId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["semesterId"]),
        Index(value = ["semesterId", "name"])
    ]
)
data class CourseEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val semesterId: Long,
    val name: String,
    val teacher: String = "",
    /** Palette index (0..11) for low-saturation soft colors */
    val color: Int = 0,
    val note: String = ""
)
