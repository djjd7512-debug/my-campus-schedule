package com.personal.campus.schedule.domain.calendar

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

data class LunarDate(
    val lunarYear: Int,
    val lunarMonth: Int,
    val lunarDay: Int,
    val isLeapMonth: Boolean,
    val daysInLunarMonth: Int
) {
    val isLunarNewYearsEve: Boolean
        get() = !isLeapMonth && lunarMonth == 12 && lunarDay == daysInLunarMonth

    fun formatChinese(): String {
        val leapPrefix = if (isLeapMonth) "闰" else ""
        val monthStr = MONTH_NAMES.getOrElse(lunarMonth - 1) { "${lunarMonth}月" }
        val dayStr = DAY_NAMES.getOrElse(lunarDay - 1) { "${lunarDay}日" }
        return "$leapPrefix$monthStr$dayStr"
    }

    companion object {
        private val MONTH_NAMES = listOf(
            "正月", "二月", "三月", "四月", "五月", "六月",
            "七月", "八月", "九月", "十月", "冬月", "腊月"
        )
        private val DAY_NAMES = listOf(
            "初一", "初二", "初三", "初四", "初五", "初六", "初七", "初八", "初九", "初十",
            "十一", "十二", "十三", "十四", "十五", "十六", "十七", "十八", "十九", "二十",
            "廿一", "廿二", "廿三", "廿四", "廿五", "廿六", "廿七", "廿八", "廿九", "三十"
        )
    }
}

/**
 * Pure-Kotlin astronomical Chinese Lunar Calendar & 24 Solar Terms calculator (1900–2100).
 *
 * - Gregorian [LocalDate] is always the canonical underlying date representation.
 * - Correctly handles Gregorian leap years, lunar leap months, 29/30-day lunar months,
 *   cross-year lunar dates (e.g., Jan/Feb belonging to previous lunar year), and all 24 solar terms.
 * - Zero Android dependencies for 100% JVM unit testability across multiple academic years.
 */
object ChineseLunarCalendar {

    private const val MIN_YEAR = 1900
    private const val MAX_YEAR = 2100
    private val EPOCH_DATE: LocalDate = LocalDate.of(1900, 1, 31) // 1900年正月初一
    private val SHANGHAI_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")

    /**
     * Standard 201-year (1900–2100) bit-packed Chinese lunar calendar table.
     * - Bit 16 (0x10000): leap month has 30 days if set, else 29 days
     * - Bits 15..4: months 1..12 (bit 15 = month 1 ... bit 4 = month 12), 30 days if set, else 29
     * - Bits 3..0 (0x0000F): leap month index (1..12), or 0 if no leap month in that year
     */
    private val LUNAR_INFO = intArrayOf(
        0x04bd8, 0x04ae0, 0x0a570, 0x054d5, 0x0d260, 0x0d950, 0x16554, 0x056a0, 0x09ad0, 0x055d2, // 1900-1909
        0x04ae0, 0x0a5b6, 0x0a4d0, 0x0d250, 0x1d255, 0x0b540, 0x0d6a0, 0x0ada2, 0x095b0, 0x14977, // 1910-1919
        0x04970, 0x0a4b0, 0x0b4b5, 0x06a50, 0x06d40, 0x1ab54, 0x02b60, 0x09570, 0x052f2, 0x04970, // 1920-1929
        0x06566, 0x0d4a0, 0x0ea50, 0x06e95, 0x05ad0, 0x02b60, 0x186e3, 0x092e0, 0x1c8d7, 0x0c950, // 1930-1939
        0x0d4a0, 0x1d8a6, 0x0b550, 0x056a0, 0x1a5b4, 0x025d0, 0x092d0, 0x0d2b2, 0x0a950, 0x0b557, // 1940-1949
        0x06ca0, 0x0b550, 0x15355, 0x04da0, 0x0a5b0, 0x14573, 0x052b0, 0x0a9a8, 0x0e950, 0x06aa0, // 1950-1959
        0x0aea6, 0x0ab50, 0x04b60, 0x0aae4, 0x0a570, 0x05260, 0x0f263, 0x0d950, 0x05b57, 0x056a0, // 1960-1969
        0x096d0, 0x04dd5, 0x04ad0, 0x0a4d0, 0x0d4d4, 0x0d250, 0x0d558, 0x0b540, 0x0b6a0, 0x195a6, // 1970-1979
        0x095b0, 0x049b0, 0x0a974, 0x0a4b0, 0x0b27a, 0x06a50, 0x06d40, 0x0af46, 0x0ab60, 0x09570, // 1980-1989
        0x04af5, 0x04970, 0x064b0, 0x074a3, 0x0ea50, 0x06b58, 0x055c0, 0x0ab60, 0x096d5, 0x092e0, // 1990-1999
        0x0c960, 0x0d954, 0x0d4a0, 0x0da50, 0x07552, 0x056a0, 0x0abb7, 0x025d0, 0x092d0, 0x0cab5, // 2000-2009
        0x0a950, 0x0b4a0, 0x0baa4, 0x0ad50, 0x055d9, 0x04ba0, 0x0a5b0, 0x15176, 0x052b0, 0x0a930, // 2010-2019
        0x07954, 0x06aa0, 0x0ad50, 0x05b52, 0x04b60, 0x0a6e6, 0x0a4e0, 0x0d260, 0x0ea65, 0x0d530, // 2020-2029
        0x05aa0, 0x076a3, 0x096d0, 0x04afb, 0x04ad0, 0x0a4d0, 0x1d0b6, 0x0d250, 0x0d520, 0x0dd45, // 2030-2039
        0x0b5a0, 0x056d0, 0x055b2, 0x049b0, 0x0a577, 0x0a4b0, 0x0aa50, 0x1b255, 0x06d20, 0x0ada0, // 2040-2049
        0x14b63, 0x09370, 0x049f8, 0x04970, 0x064b0, 0x168a6, 0x0ea50, 0x06b20, 0x1a6c4, 0x0aae0, // 2050-2059
        0x0a2e0, 0x0d2e3, 0x0c960, 0x0d557, 0x0d4a0, 0x0da50, 0x05d55, 0x056a0, 0x0a6d0, 0x055d4, // 2060-2069
        0x052d0, 0x0a9b8, 0x0a950, 0x0b4a0, 0x0b6a6, 0x0ad50, 0x055a0, 0x0aba4, 0x0a5b0, 0x052b0, // 2070-2079
        0x0b273, 0x06930, 0x07337, 0x06aa0, 0x0ad50, 0x14b55, 0x04b60, 0x0a570, 0x054e4, 0x0d160, // 2080-2089
        0x0e968, 0x0d520, 0x0daa0, 0x16aa6, 0x056d0, 0x04ae0, 0x0a9d4, 0x0a2d0, 0x0d150, 0x0f252, // 2090-2099
        0x0d520 // 2100
    )

    val SOLAR_TERM_NAMES = listOf(
        "小寒", "大寒", "立春", "雨水", "惊蛰", "春分",
        "清明", "谷雨", "立夏", "小满", "芒种", "夏至",
        "小暑", "大暑", "立秋", "处暑", "白露", "秋分",
        "寒露", "霜降", "立冬", "小雪", "大雪", "冬至"
    )

    /**
     * Minute offsets from 1900-01-06 02:05 UTC for each of the 24 solar terms.
     */
    private val SOLAR_TERM_MINUTE_OFFSETS = longArrayOf(
        0L, 21208L, 42467L, 63836L, 85337L, 107014L,
        128867L, 150921L, 173149L, 195551L, 218072L, 240693L,
        263343L, 285989L, 308563L, 331033L, 353350L, 375494L,
        397447L, 419210L, 440795L, 462224L, 483532L, 504758L
    )

    // 1900-01-06 02:05:00 UTC in epoch milliseconds
    private const val SOLAR_TERM_BASE_UTC_MS = -2208549300000L
    private const val TROPICAL_YEAR_MS = 31556925974.7

    fun leapMonthOf(lunarYear: Int): Int {
        if (lunarYear !in MIN_YEAR..MAX_YEAR) return 0
        return LUNAR_INFO[lunarYear - MIN_YEAR] and 0x0F
    }

    fun leapMonthDays(lunarYear: Int): Int {
        if (leapMonthOf(lunarYear) == 0) return 0
        return if ((LUNAR_INFO[lunarYear - MIN_YEAR] and 0x10000) != 0) 30 else 29
    }

    fun monthDays(lunarYear: Int, lunarMonth: Int): Int {
        if (lunarYear !in MIN_YEAR..MAX_YEAR || lunarMonth !in 1..12) return 29
        return if ((LUNAR_INFO[lunarYear - MIN_YEAR] and (0x10000 shr lunarMonth)) != 0) 30 else 29
    }

    fun lunarYearDays(lunarYear: Int): Int {
        if (lunarYear !in MIN_YEAR..MAX_YEAR) return 354
        var sum = 348 // 12 * 29
        var bit = 0x8000
        val info = LUNAR_INFO[lunarYear - MIN_YEAR]
        while (bit > 0x08) {
            if ((info and bit) != 0) sum++
            bit = bit shr 1
        }
        return sum + leapMonthDays(lunarYear)
    }

    /**
     * Converts a Gregorian [LocalDate] (1900-01-31 .. 2100-12-31) into its exact [LunarDate].
     */
    fun toLunar(date: LocalDate): LunarDate? {
        if (date.isBefore(EPOCH_DATE) || date.year > MAX_YEAR) return null
        var offset = ChronoUnit.DAYS.between(EPOCH_DATE, date).toInt()

        var year = MIN_YEAR
        while (year <= MAX_YEAR) {
            val daysInYear = lunarYearDays(year)
            if (offset < daysInYear) break
            offset -= daysInYear
            year++
        }
        if (year > MAX_YEAR) return null

        val leapMonth = leapMonthOf(year)
        var isLeap = false
        var month = 1
        var daysInCurrentMonth = 29

        while (month <= 12) {
            daysInCurrentMonth = if (isLeap) {
                leapMonthDays(year)
            } else {
                monthDays(year, month)
            }
            if (offset < daysInCurrentMonth) break
            offset -= daysInCurrentMonth
            if (leapMonth > 0 && month == leapMonth && !isLeap) {
                isLeap = true
            } else {
                if (isLeap) isLeap = false
                month++
            }
        }

        val day = offset + 1
        return LunarDate(
            lunarYear = year,
            lunarMonth = month,
            lunarDay = day,
            isLeapMonth = isLeap,
            daysInLunarMonth = daysInCurrentMonth
        )
    }

    /**
     * Converts a lunar date back to Gregorian [LocalDate].
     */
    fun toGregorian(lunarYear: Int, lunarMonth: Int, lunarDay: Int, isLeapMonth: Boolean = false): LocalDate? {
        if (lunarYear !in MIN_YEAR..MAX_YEAR || lunarMonth !in 1..12 || lunarDay !in 1..30) return null
        val leap = leapMonthOf(lunarYear)
        if (isLeapMonth && leap != lunarMonth) return null
        val maxDay = if (isLeapMonth) leapMonthDays(lunarYear) else monthDays(lunarYear, lunarMonth)
        if (lunarDay > maxDay) return null

        var offset = 0L
        for (y in MIN_YEAR until lunarYear) {
            offset += lunarYearDays(y)
        }
        for (m in 1 until lunarMonth) {
            offset += monthDays(lunarYear, m)
            if (leap == m) offset += leapMonthDays(lunarYear)
        }
        if (isLeapMonth) {
            offset += monthDays(lunarYear, lunarMonth)
        }
        offset += (lunarDay - 1)
        return EPOCH_DATE.plusDays(offset)
    }

    /**
     * Returns the exact Gregorian [LocalDate] (in China Standard Time UTC+8) of the [termIndex]-th
     * solar term (`0 = 小寒`, `6 = 清明`, ..., `23 = 冬至`) in [year].
     */
    fun solarTermDate(year: Int, termIndex: Int): LocalDate {
        require(termIndex in 0..23)
        val ms = SOLAR_TERM_BASE_UTC_MS +
            (TROPICAL_YEAR_MS * (year - 1900)).toLong() +
            SOLAR_TERM_MINUTE_OFFSETS[termIndex] * 60_000L
        return Instant.ofEpochMilli(ms).atZone(SHANGHAI_ZONE).toLocalDate()
    }

    /**
     * Returns the name of the 24 solar term falling on [date], or null if none.
     */
    fun solarTermOn(date: LocalDate): String? {
        if (date.year !in MIN_YEAR..MAX_YEAR) return null
        val month = date.monthValue
        val firstIndex = (month - 1) * 2
        for (idx in firstIndex..(firstIndex + 1)) {
            if (solarTermDate(date.year, idx) == date) {
                return SOLAR_TERM_NAMES[idx]
            }
        }
        return null
    }

    /**
     * Returns all 24 solar terms for [year] mapped as `(date -> name)`.
     */
    fun solarTermsInYear(year: Int): List<Pair<LocalDate, String>> =
        (0..23).map { idx -> solarTermDate(year, idx) to SOLAR_TERM_NAMES[idx] }
}
