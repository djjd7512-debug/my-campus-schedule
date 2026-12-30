package com.personal.campus.schedule.domain.calendar

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

enum class FestivalCategory {
    CHINESE_STATUTORY,
    CHINESE_TRADITIONAL,
    CHINESE_MEMORIAL,
    SOLEMN_MEMORIAL,
    SOLAR_TERM,
    INTERNATIONAL,
    SYSTEM_HOLIDAY
}

enum class FestivalSource {
    SYSTEM_CALENDAR,
    BUILT_IN
}

data class FestivalItem(
    val date: LocalDate,
    val name: String,
    val category: FestivalCategory,
    val isSolemn: Boolean = false,
    val isConfirmedHolidayOff: Boolean = false,
    val isMakeupWorkday: Boolean = false,
    val source: FestivalSource = FestivalSource.BUILT_IN
)

/**
 * Pure-Kotlin festival, solar-term, and system-calendar holiday resolver.
 *
 * Rules:
 * - Covers comprehensive Chinese statutory holidays, traditional lunar holidays, cultural/commemorative
 *   dates, solemn memorial days, complete 24 solar terms, and widely-known international festivals.
 * - Supports arbitrary future academic years (no single-year hardcoding).
 * - Prioritizes system-calendar holiday/vacation entries when accessible, deduplicating overlaps.
 * - Strictly separates festival dates from confirmed official/school days off: NEVER declares
 *   the user is on vacation solely because of a festival date or weekend!
 */
object FestivalCatalog {

    /**
     * Computes built-in cultural festivals & solar terms for [date].
     */
    fun resolveBuiltInForDate(
        date: LocalDate,
        includeChinese: Boolean = true,
        includeInternational: Boolean = true,
        includeSolarTerms: Boolean = true
    ): List<FestivalItem> {
        val result = ArrayList<FestivalItem>(4)
        val month = date.monthValue
        val day = date.dayOfMonth
        val lunar = ChineseLunarCalendar.toLunar(date)
        val solarTerm = ChineseLunarCalendar.solarTermOn(date)

        if (includeChinese) {
            // 1. Gregorian Chinese statutory & commemorative dates
            when (month to day) {
                1 to 1 -> result.add(FestivalItem(date, "元旦", FestivalCategory.CHINESE_STATUTORY))
                3 to 8 -> result.add(FestivalItem(date, "妇女节", FestivalCategory.CHINESE_MEMORIAL))
                3 to 12 -> result.add(FestivalItem(date, "植树节", FestivalCategory.CHINESE_MEMORIAL))
                5 to 1 -> result.add(FestivalItem(date, "劳动节", FestivalCategory.CHINESE_STATUTORY))
                5 to 4 -> result.add(FestivalItem(date, "青年节", FestivalCategory.CHINESE_MEMORIAL))
                6 to 1 -> result.add(FestivalItem(date, "儿童节", FestivalCategory.CHINESE_MEMORIAL))
                7 to 1 -> result.add(FestivalItem(date, "建党节", FestivalCategory.CHINESE_MEMORIAL))
                8 to 1 -> result.add(FestivalItem(date, "建军节", FestivalCategory.CHINESE_MEMORIAL))
                9 to 10 -> result.add(FestivalItem(date, "教师节", FestivalCategory.CHINESE_MEMORIAL))
                9 to 18 -> result.add(FestivalItem(date, "九一八事变纪念日", FestivalCategory.SOLEMN_MEMORIAL, isSolemn = true))
                9 to 30 -> result.add(FestivalItem(date, "烈士纪念日", FestivalCategory.SOLEMN_MEMORIAL, isSolemn = true))
                10 to 1 -> result.add(FestivalItem(date, "国庆节", FestivalCategory.CHINESE_STATUTORY))
                12 to 13 -> result.add(FestivalItem(date, "国家公祭日", FestivalCategory.SOLEMN_MEMORIAL, isSolemn = true))
            }

            // 2. Qingming (astronomical solar term date -> statutory + solemn remembrance)
            if (solarTerm == "清明") {
                result.add(FestivalItem(date, "清明节", FestivalCategory.CHINESE_STATUTORY, isSolemn = true))
            }

            // 3. Lunar Chinese statutory & traditional festivals (skip leap months per tradition)
            if (lunar != null && !lunar.isLeapMonth) {
                if (lunar.isLunarNewYearsEve) {
                    result.add(FestivalItem(date, "除夕", FestivalCategory.CHINESE_TRADITIONAL))
                }
                when (lunar.lunarMonth to lunar.lunarDay) {
                    1 to 1 -> result.add(FestivalItem(date, "春节", FestivalCategory.CHINESE_STATUTORY))
                    1 to 15 -> result.add(FestivalItem(date, "元宵节", FestivalCategory.CHINESE_TRADITIONAL))
                    2 to 2 -> result.add(FestivalItem(date, "龙抬头", FestivalCategory.CHINESE_TRADITIONAL))
                    5 to 5 -> result.add(FestivalItem(date, "端午节", FestivalCategory.CHINESE_STATUTORY))
                    7 to 7 -> result.add(FestivalItem(date, "七夕节", FestivalCategory.CHINESE_TRADITIONAL))
                    7 to 15 -> result.add(FestivalItem(date, "中元节", FestivalCategory.CHINESE_TRADITIONAL, isSolemn = true))
                    8 to 15 -> result.add(FestivalItem(date, "中秋节", FestivalCategory.CHINESE_STATUTORY))
                    9 to 9 -> result.add(FestivalItem(date, "重阳节", FestivalCategory.CHINESE_TRADITIONAL))
                    12 to 8 -> result.add(FestivalItem(date, "腊八节", FestivalCategory.CHINESE_TRADITIONAL))
                    12 to 23 -> result.add(FestivalItem(date, "小年", FestivalCategory.CHINESE_TRADITIONAL))
                }
            }
        }

        // 4. Widely-recognized International Festivals (curated concise set)
        if (includeInternational) {
            when (month to day) {
                2 to 14 -> result.add(FestivalItem(date, "情人节", FestivalCategory.INTERNATIONAL))
                10 to 31 -> result.add(FestivalItem(date, "万圣节", FestivalCategory.INTERNATIONAL))
                12 to 24 -> result.add(FestivalItem(date, "平安夜", FestivalCategory.INTERNATIONAL))
                12 to 25 -> result.add(FestivalItem(date, "圣诞节", FestivalCategory.INTERNATIONAL))
            }
            if (date == mothersDay(date.year)) {
                result.add(FestivalItem(date, "母亲节", FestivalCategory.INTERNATIONAL))
            }
            if (date == fathersDay(date.year)) {
                result.add(FestivalItem(date, "父亲节", FestivalCategory.INTERNATIONAL))
            }
        }

        // 5. Complete 24 Solar Terms (avoid duplicate label when 清明节 already emitted)
        if (includeSolarTerms && solarTerm != null) {
            val alreadyHasQingming = solarTerm == "清明" && result.any { it.name == "清明节" }
            if (!alreadyHasQingming) {
                result.add(FestivalItem(date, solarTerm, FestivalCategory.SOLAR_TERM))
            }
        }

        return result
    }

    /**
     * Merges system-calendar holiday/festival entries (when accessible) with built-in festivals,
     * preferring system holiday metadata (such as confirmed statutory day-off vs makeup workday)
     * while deduplicating overlapping names.
     */
    fun mergeWithSystemCalendarHolidays(
        date: LocalDate,
        systemHolidayTitles: List<String>,
        includeChinese: Boolean = true,
        includeInternational: Boolean = true,
        includeSolarTerms: Boolean = true
    ): List<FestivalItem> {
        val builtIn = resolveBuiltInForDate(
            date = date,
            includeChinese = includeChinese,
            includeInternational = includeInternational,
            includeSolarTerms = includeSolarTerms
        )
        if (systemHolidayTitles.isEmpty()) return builtIn

        val merged = LinkedHashMap<String, FestivalItem>()

        // Index built-in entries by canonical key first
        for (item in builtIn) {
            merged[canonicalFestivalKey(item.name)] = item
        }

        // Overlay system calendar entries (preferring confirmed off / makeup flags from system)
        for (rawTitle in systemHolidayTitles) {
            val cleaned = rawTitle.trim()
            if (cleaned.isEmpty()) continue
            val isMakeup = isMakeupWorkdayTitle(cleaned)
            val isConfirmedOff = !isMakeup && isConfirmedHolidayOffTitle(cleaned)
            val baseName = stripHolidayStatusSuffix(cleaned).ifBlank { cleaned }
            val key = canonicalFestivalKey(baseName)
            val existing = merged[key]
            if (existing != null) {
                merged[key] = existing.copy(
                    isConfirmedHolidayOff = existing.isConfirmedHolidayOff || isConfirmedOff,
                    isMakeupWorkday = existing.isMakeupWorkday || isMakeup,
                    source = FestivalSource.SYSTEM_CALENDAR
                )
            } else {
                val solemn = isSolemnTitle(baseName)
                merged[key] = FestivalItem(
                    date = date,
                    name = baseName,
                    category = if (solemn) FestivalCategory.SOLEMN_MEMORIAL else FestivalCategory.SYSTEM_HOLIDAY,
                    isSolemn = solemn,
                    isConfirmedHolidayOff = isConfirmedOff,
                    isMakeupWorkday = isMakeup,
                    source = FestivalSource.SYSTEM_CALENDAR
                )
            }
        }

        return merged.values.toList()
    }

    /** Second Sunday of May. */
    fun mothersDay(year: Int): LocalDate =
        LocalDate.of(year, 5, 1).with(TemporalAdjusters.dayOfWeekInMonth(2, DayOfWeek.SUNDAY))

    /** Third Sunday of June. */
    fun fathersDay(year: Int): LocalDate =
        LocalDate.of(year, 6, 1).with(TemporalAdjusters.dayOfWeekInMonth(3, DayOfWeek.SUNDAY))

    fun isHolidayCalendarName(calendarName: String?, accountName: String?): Boolean {
        val blob = "${calendarName.orEmpty()} ${accountName.orEmpty()}".lowercase()
        return blob.contains("节假日") ||
            blob.contains("法定假日") ||
            blob.contains("中国节") ||
            blob.contains("holiday") ||
            blob.contains("holidays") ||
            blob.contains("#holiday@group.v.calendar.google.com")
    }

    private fun isMakeupWorkdayTitle(title: String): Boolean {
        val lower = title.lowercase()
        return lower.contains("补班") ||
            lower.contains("调休上班") ||
            lower.contains("补课") ||
            Regex("""[（(【\[]班[）)】\]]""").containsMatchIn(title) ||
            title.endsWith("班")
    }

    private fun isConfirmedHolidayOffTitle(title: String): Boolean {
        val lower = title.lowercase()
        return lower.contains("放假") ||
            lower.contains("法定节假日") ||
            lower.contains("公休日") ||
            lower.contains("调休放假") ||
            Regex("""[（(【\[]休[）)】\]]""").containsMatchIn(title) ||
            lower.contains("假期")
    }

    private fun stripHolidayStatusSuffix(title: String): String = title
        .replace(Regex("""[（(【\[](休|班|放假|补班|调休|法定节假日)[）)】\]]"""), "")
        .replace(Regex("""\s*(放假|休假|补班|调休上班)\s*$"""), "")
        .trim()

    private fun isSolemnTitle(name: String): Boolean =
        name.contains("公祭") || name.contains("烈士") || name.contains("九一八") ||
            name.contains("清明") || name.contains("悼念") || name.contains("哀悼")

    internal fun canonicalFestivalKey(name: String): String {
        val norm = name.trim()
            .replace("国际", "")
            .replace("中国", "")
            .replace("中华", "")
            .replace("（休）", "")
            .replace("(休)", "")
            .trim()
        return when {
            norm.contains("春节") || norm.contains("农历新年") -> "春节"
            norm.contains("元旦") -> "元旦"
            norm.contains("清明") -> "清明节"
            norm.contains("劳动") || norm.contains("五一") -> "劳动节"
            norm.contains("端午") -> "端午节"
            norm.contains("中秋") -> "中秋节"
            norm.contains("国庆") -> "国庆节"
            norm.contains("除夕") -> "除夕"
            norm.contains("元宵") -> "元宵节"
            norm.contains("七夕") -> "七夕节"
            norm.contains("重阳") -> "重阳节"
            norm.contains("腊八") -> "腊八节"
            norm.contains("小年") -> "小年"
            norm.contains("龙抬头") -> "龙抬头"
            norm.contains("中元") -> "中元节"
            norm.contains("妇女") -> "妇女节"
            norm.contains("青年") -> "青年节"
            norm.contains("儿童") -> "儿童节"
            norm.contains("建党") -> "建党节"
            norm.contains("建军") -> "建军节"
            norm.contains("教师") -> "教师节"
            norm.contains("公祭") -> "国家公祭日"
            norm.contains("烈士") -> "烈士纪念日"
            norm.contains("九一八") -> "九一八事变纪念日"
            norm.contains("情人") -> "情人节"
            norm.contains("母亲") -> "母亲节"
            norm.contains("父亲") -> "父亲节"
            norm.contains("万圣") -> "万圣节"
            norm.contains("平安夜") -> "平安夜"
            norm.contains("圣诞") -> "圣诞节"
            else -> norm.lowercase()
        }
    }
}
