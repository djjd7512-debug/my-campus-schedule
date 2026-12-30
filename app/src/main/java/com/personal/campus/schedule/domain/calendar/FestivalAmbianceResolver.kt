package com.personal.campus.schedule.domain.calendar

import java.time.LocalDate

enum class FestivalThemeId(
    val id: String,
    val label: String,
    val isSolemn: Boolean = false,
    val supportsAnimation: Boolean = true
) {
    NONE("none", "无装饰", isSolemn = false, supportsAnimation = false),
    SPRING_FESTIVAL("spring_festival", "春节", isSolemn = false, supportsAnimation = true),
    LANTERN_FESTIVAL("lantern_festival", "元宵节", isSolemn = false, supportsAnimation = true),
    DRAGON_BOAT("dragon_boat", "端午节", isSolemn = false, supportsAnimation = true),
    MID_AUTUMN("mid_autumn", "中秋节", isSolemn = false, supportsAnimation = true),
    QIXI("qixi", "七夕节", isSolemn = false, supportsAnimation = true),
    NEW_YEAR("new_year", "元旦", isSolemn = false, supportsAnimation = true),
    CHRISTMAS("christmas", "圣诞节", isSolemn = false, supportsAnimation = true),
    WINTER_SOLSTICE("winter_solstice", "冬至", isSolemn = false, supportsAnimation = true),
    NATIONAL_DAY("national_day", "国庆节", isSolemn = false, supportsAnimation = false),
    NATIONAL_MEMORIAL_DAY("national_memorial_day", "国家公祭日", isSolemn = true, supportsAnimation = false),
    SOLEMN_REMEMBRANCE("solemn_remembrance", "清明/庄重纪念日", isSolemn = true, supportsAnimation = false);

    companion object {
        fun fromId(raw: String?): FestivalThemeId? =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) }

        val previewableThemes: List<FestivalThemeId> = listOf(
            SPRING_FESTIVAL,
            LANTERN_FESTIVAL,
            DRAGON_BOAT,
            MID_AUTUMN,
            QIXI,
            NEW_YEAR,
            CHRISTMAS,
            WINTER_SOLSTICE,
            NATIONAL_DAY,
            NATIONAL_MEMORIAL_DAY,
            SOLEMN_REMEMBRANCE
        )
    }
}

data class FestivalAmbianceState(
    val themeId: FestivalThemeId,
    val title: String,
    val subtitle: String,
    val isSolemn: Boolean,
    val isNationalMemorialDay: Boolean,
    val animate: Boolean,
    val isPreview: Boolean
) {
    val isActive: Boolean get() = themeId != FestivalThemeId.NONE
}

/**
 * Pure-Kotlin festival ambiance resolver reusing [FestivalCatalog] and [ChineseLunarCalendar].
 *
 * Guarantees:
 * - Zero duplicate lunar/solar-term calculations.
 * - Never alters actual schedules, overrides, or day-off determinations.
 * - National Memorial Day (Dec 13) and solemn remembrance days (Qingming, Martyrs' Day, Sept 18)
 *   ALWAYS suppress celebratory animation and joyful greetings while keeping localized monochrome
 *   accents so course readability is preserved.
 * - Honors user decoration toggle, animation toggle, and power-save reduction.
 */
object FestivalAmbianceResolver {

    fun resolve(
        date: LocalDate,
        decorationEnabled: Boolean,
        animationEnabled: Boolean,
        previewThemeIdRaw: String = "",
        isPowerSaveMode: Boolean = false,
        reducedGlassMode: Boolean = false,
        resolvedFestivals: List<FestivalItem>? = null
    ): FestivalAmbianceState {
        if (!decorationEnabled) {
            return inactive()
        }

        val previewTheme = FestivalThemeId.fromId(previewThemeIdRaw)
            ?.takeIf { it != FestivalThemeId.NONE }
        if (previewTheme != null) {
            return buildState(
                themeId = previewTheme,
                animationEnabled = animationEnabled,
                isPowerSaveMode = isPowerSaveMode,
                reducedGlassMode = reducedGlassMode,
                isPreview = true,
                matchedFestivalName = null
            )
        }

        val festivals = resolvedFestivals ?: FestivalCatalog.resolveBuiltInForDate(
            date = date,
            includeChinese = true,
            includeInternational = true,
            includeSolarTerms = true
        )
        val (themeId, matchedName) = matchThemeFromFestivals(date, festivals)
        if (themeId == FestivalThemeId.NONE) {
            return inactive()
        }

        return buildState(
            themeId = themeId,
            animationEnabled = animationEnabled,
            isPowerSaveMode = isPowerSaveMode,
            reducedGlassMode = reducedGlassMode,
            isPreview = false,
            matchedFestivalName = matchedName
        )
    }

    internal fun matchThemeFromFestivals(
        date: LocalDate,
        festivals: List<FestivalItem>
    ): Pair<FestivalThemeId, String?> {
        // 1. National Memorial Day (Dec 13) always takes strict precedence
        if ((date.monthValue == 12 && date.dayOfMonth == 13) ||
            festivals.any { it.name.contains("国家公祭日") }
        ) {
            return FestivalThemeId.NATIONAL_MEMORIAL_DAY to "国家公祭日"
        }

        // 2. Other solemn memorial days (Qingming, Martyrs' Day, Sept 18, Zhongyuan) take precedence
        val solemn = festivals.firstOrNull { it.isSolemn }
        if (solemn != null) {
            return FestivalThemeId.SOLEMN_REMEMBRANCE to solemn.name
        }

        val names = festivals.map { it.name }
        return when {
            names.any { it.contains("春节") || it.contains("除夕") } ->
                FestivalThemeId.SPRING_FESTIVAL to names.first { it.contains("春节") || it.contains("除夕") }
            names.any { it.contains("元宵") } ->
                FestivalThemeId.LANTERN_FESTIVAL to "元宵节"
            names.any { it.contains("端午") } ->
                FestivalThemeId.DRAGON_BOAT to "端午节"
            names.any { it.contains("中秋") } ->
                FestivalThemeId.MID_AUTUMN to "中秋节"
            names.any { it.contains("七夕") } ->
                FestivalThemeId.QIXI to "七夕节"
            names.any { it.contains("国庆") } ->
                FestivalThemeId.NATIONAL_DAY to "国庆节"
            names.any { it.contains("冬至") } ->
                FestivalThemeId.WINTER_SOLSTICE to "冬至"
            names.any { it.contains("圣诞") || it.contains("平安夜") } ->
                FestivalThemeId.CHRISTMAS to names.first { it.contains("圣诞") || it.contains("平安夜") }
            names.any { it.contains("元旦") } ->
                FestivalThemeId.NEW_YEAR to "元旦"
            else -> FestivalThemeId.NONE to null
        }
    }

    private fun buildState(
        themeId: FestivalThemeId,
        animationEnabled: Boolean,
        isPowerSaveMode: Boolean,
        reducedGlassMode: Boolean,
        isPreview: Boolean,
        matchedFestivalName: String?
    ): FestivalAmbianceState {
        val label = matchedFestivalName ?: themeId.label
        val subtitle = when (themeId) {
            FestivalThemeId.SPRING_FESTIVAL -> "岁启新章，平安顺遂"
            FestivalThemeId.LANTERN_FESTIVAL -> "花灯映月，团圆安暖"
            FestivalThemeId.DRAGON_BOAT -> "粽香安康，自在从容"
            FestivalThemeId.MID_AUTUMN -> "明月清辉，桂香满园"
            FestivalThemeId.QIXI -> "星河微光，温柔相伴"
            FestivalThemeId.NEW_YEAR -> "新年新程，向光而行"
            FestivalThemeId.CHRISTMAS -> "冬日暖灯，轻雪静谧"
            FestivalThemeId.WINTER_SOLSTICE -> "冬至安暖，记得添衣"
            FestivalThemeId.NATIONAL_DAY -> "山河锦绣，家国同安"
            FestivalThemeId.NATIONAL_MEMORIAL_DAY -> "铭记历史，珍爱和平，深切缅怀遇难同胞。"
            FestivalThemeId.SOLEMN_REMEMBRANCE -> "慎终追远，铭记与缅怀。"
            FestivalThemeId.NONE -> ""
        }
        val shouldAnimate = themeId.supportsAnimation &&
            !themeId.isSolemn &&
            animationEnabled &&
            !isPowerSaveMode &&
            !reducedGlassMode

        return FestivalAmbianceState(
            themeId = themeId,
            title = if (isPreview) "$label · 预览" else label,
            subtitle = subtitle,
            isSolemn = themeId.isSolemn,
            isNationalMemorialDay = themeId == FestivalThemeId.NATIONAL_MEMORIAL_DAY,
            animate = shouldAnimate,
            isPreview = isPreview
        )
    }

    fun inactive(): FestivalAmbianceState = FestivalAmbianceState(
        themeId = FestivalThemeId.NONE,
        title = "",
        subtitle = "",
        isSolemn = false,
        isNationalMemorialDay = false,
        animate = false,
        isPreview = false
    )
}
