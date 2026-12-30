package com.personal.campus.schedule.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "semesters",
    indices = [
        Index(value = ["semesterCode"])
    ]
)
data class SemesterEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val name: String,
    /** ISO-8601 date of Monday of Week 1, e.g. "2026-09-07" */
    val startDate: String,
    val totalWeeks: Int = 20,
    /** Currently viewed semester in WeekSchedule & Settings */
    val isActive: Boolean = false,
    /** Official canonical semester identifier, e.g. "2026-2027-1" (empty if manually named without year-term) */
    @ColumnInfo(defaultValue = "")
    val semesterCode: String = "",
    /** Per-semester user calibration protection for startDate */
    @ColumnInfo(defaultValue = "0")
    val userCustomizedStartDate: Boolean = false,
    /** Per-semester user calibration protection for timeSlots */
    @ColumnInfo(defaultValue = "0")
    val userCustomizedTimeSlots: Boolean = false,
    /** Explicit semester used for current reminders, Today agenda, widgets, and auto calendar sync */
    @ColumnInfo(defaultValue = "0")
    val isCurrentForReminder: Boolean = false
)
