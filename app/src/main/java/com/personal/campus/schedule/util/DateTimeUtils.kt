package com.personal.campus.schedule.util

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

object DateTimeUtils {

    private val isoDateFormatter: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE
    private val monthDayFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d")
    private val timeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

    val defaultTimeSlots: List<Pair<String, String>> = listOf(
        "08:20" to "09:05", // 1
        "09:15" to "10:00", // 2
        "10:20" to "11:05", // 3
        "11:15" to "12:00", // 4
        "14:00" to "14:45", // 5
        "14:55" to "15:40", // 6
        "16:00" to "16:45", // 7
        "16:55" to "17:40", // 8
        "19:00" to "19:45", // 9
        "19:55" to "20:40"  // 10
    )

    fun parseDate(iso: String): LocalDate? =
        runCatching { LocalDate.parse(iso.trim(), isoDateFormatter) }.getOrNull()

    fun formatDate(date: LocalDate): String = date.format(isoDateFormatter)

    fun formatMonthDay(date: LocalDate): String = date.format(monthDayFormatter)

    fun parseTime(hhmm: String): LocalTime? {
        val parts = hhmm.trim().split(":")
        if (parts.size != 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        return runCatching { LocalTime.of(h, m) }.getOrNull()
    }

    fun formatTime(time: LocalTime): String = time.format(timeFormatter)

    fun dayOfWeekShortLabel(dayOfWeek: Int): String = when (dayOfWeek) {
        1 -> "周一"
        2 -> "周二"
        3 -> "周三"
        4 -> "周四"
        5 -> "周五"
        6 -> "周六"
        7 -> "周日"
        else -> "周$dayOfWeek"
    }

    fun dayOfWeekFullLabel(dayOfWeek: Int): String = when (dayOfWeek) {
        1 -> "星期一"
        2 -> "星期二"
        3 -> "星期三"
        4 -> "星期四"
        5 -> "星期五"
        6 -> "星期六"
        7 -> "星期日"
        else -> "星期$dayOfWeek"
    }

    fun mondayOf(date: LocalDate): LocalDate = date.with(DayOfWeek.MONDAY)
}
