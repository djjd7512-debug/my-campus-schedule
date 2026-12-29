package com.personal.campus.schedule.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "semesters")
data class SemesterEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val name: String,
    /** ISO-8601 date of Monday of Week 1, e.g. "2026-09-07" */
    val startDate: String,
    val totalWeeks: Int = 20,
    val isActive: Boolean = false
)
