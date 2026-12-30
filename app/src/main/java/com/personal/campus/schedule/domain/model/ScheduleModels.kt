package com.personal.campus.schedule.domain.model

import java.time.LocalTime

enum class ThemeMode(val label: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色模式"),
    DARK("深色模式")
}

enum class GlassEffectMode(val label: String, val shortLabel: String) {
    AUTO("智能适配", "智能"),
    ENHANCED("通透模糊", "通透"),
    REDUCED("轻盈省电", "省电")
}

enum class EditScope {
    ALL_WEEKS,
    SINGLE_WEEK
}

enum class CourseTimeStatus {
    FINISHED,
    ONGOING,
    UPCOMING
}

enum class ImportMode(val label: String, val description: String) {
    MERGE_SKIP_DUPLICATES(
        "增量合并（跳过重复）",
        "保留现有课程与手工修改，自动跳过已存在的相同排课"
    ),
    REPLACE_IMPORTED_KEEP_MANUAL(
        "差异同步（保留手动课程与调课）",
        "按差异精准新增、更新或移除已导入排课，完整保留手动课程、备注与未冲突的调课记录"
    )
}

/**
 * Resolved course block ready to be rendered in a specific teaching week.
 */
data class ScheduledCourseItem(
    val sessionId: Long,
    val courseId: Long,
    val name: String,
    val teacher: String,
    val location: String,
    val dayOfWeek: Int,
    val startSection: Int,
    val endSection: Int,
    val weekMask: Long,
    val colorIndex: Int,
    val note: String,
    val source: String,
    val isInCurrentWeek: Boolean,
    val hasOverride: Boolean = false,
    val isSingleWeekOverride: Boolean = false,
    val conflictIndex: Int = 0,
    val conflictCount: Int = 1
)

data class TodayCourseItem(
    val item: ScheduledCourseItem,
    val startTime: LocalTime,
    val endTime: LocalTime,
    val startTimeText: String,
    val endTimeText: String,
    val status: CourseTimeStatus,
    val isNext: Boolean
)

/**
 * JSON-serializable payload stored inside [com.personal.campus.schedule.data.local.entity.CourseOverrideEntity.updatedData].
 */
data class OverridePayload(
    val name: String? = null,
    val teacher: String? = null,
    val location: String? = null,
    val dayOfWeek: Int? = null,
    val startSection: Int? = null,
    val endSection: Int? = null,
    val weekMask: Long? = null,
    val colorIndex: Int? = null,
    val note: String? = null
) {
    fun toJson(): String {
        val parts = ArrayList<String>(9)
        name?.let { parts.add("\"name\":\"${escapeJson(it)}\"") }
        teacher?.let { parts.add("\"teacher\":\"${escapeJson(it)}\"") }
        location?.let { parts.add("\"location\":\"${escapeJson(it)}\"") }
        dayOfWeek?.let { parts.add("\"dayOfWeek\":$it") }
        startSection?.let { parts.add("\"startSection\":$it") }
        endSection?.let { parts.add("\"endSection\":$it") }
        weekMask?.let { parts.add("\"weekMask\":$it") }
        colorIndex?.let { parts.add("\"colorIndex\":$it") }
        note?.let { parts.add("\"note\":\"${escapeJson(it)}\"") }
        return "{${parts.joinToString(",")}}"
    }

    companion object {
        private fun escapeJson(value: String): String = buildString(value.length) {
            for (ch in value) {
                when (ch) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> append(ch)
                }
            }
        }

        private fun unescapeJson(value: String): String = buildString(value.length) {
            var i = 0
            while (i < value.length) {
                val ch = value[i]
                if (ch == '\\' && i + 1 < value.length) {
                    when (val next = value[i + 1]) {
                        '\\' -> append('\\')
                        '"' -> append('"')
                        'n' -> append('\n')
                        'r' -> append('\r')
                        't' -> append('\t')
                        else -> append(next)
                    }
                    i += 2
                } else {
                    append(ch)
                    i++
                }
            }
        }

        private fun extractString(json: String, key: String): String? {
            val regex = Regex(""""$key"\s*:\s*"((?:\\.|[^"\\])*)"""")
            return regex.find(json)?.groupValues?.get(1)?.let { unescapeJson(it) }
        }

        private fun extractLong(json: String, key: String): Long? {
            val regex = Regex(""""$key"\s*:\s*(-?\d+)""")
            return regex.find(json)?.groupValues?.get(1)?.toLongOrNull()
        }

        fun fromJson(json: String): OverridePayload {
            if (json.isBlank() || json.trim() == "{}") return OverridePayload()
            return OverridePayload(
                name = extractString(json, "name"),
                teacher = extractString(json, "teacher"),
                location = extractString(json, "location"),
                dayOfWeek = extractLong(json, "dayOfWeek")?.toInt(),
                startSection = extractLong(json, "startSection")?.toInt(),
                endSection = extractLong(json, "endSection")?.toInt(),
                weekMask = extractLong(json, "weekMask"),
                colorIndex = extractLong(json, "colorIndex")?.toInt(),
                note = extractString(json, "note")
            )
        }
    }
}

/**
 * Normalizes course text fields across JSON API and Excel imports so minor whitespace
 * or full-width punctuation differences never cause duplicate sessions.
 */
object ScheduleFieldNormalizer {
    private val whitespaceRegex = Regex("""[\s\u00A0\u3000]+""")

    fun cleanDisplay(raw: String): String =
        raw.replace(whitespaceRegex, " ").trim()

    fun canonicalKeyPart(raw: String): String =
        cleanDisplay(raw)
            .replace('（', '(')
            .replace('）', ')')
            .replace('：', ':')
            .replace('，', ',')
}

data class ImportCourseCandidate(
    val name: String,
    val teacher: String,
    val location: String,
    val dayOfWeek: Int,
    val startSection: Int,
    val endSection: Int,
    val weekMask: Long,
    val weekExpressionRaw: String,
    val isDuplicate: Boolean = false
) {
    /** Canonical fingerprint used for deduplication across JSON and Excel imports. */
    fun semanticKey(): String =
        "${ScheduleFieldNormalizer.canonicalKeyPart(name)}|" +
            "${ScheduleFieldNormalizer.canonicalKeyPart(teacher)}|" +
            "${ScheduleFieldNormalizer.canonicalKeyPart(location)}|" +
            "$dayOfWeek|$startSection|$endSection|$weekMask"
}

data class ImportPreviewResult(
    val fileName: String,
    val detectedSemesterName: String?,
    val detectedMaxWeek: Int,
    val sheetRemark: String?,
    val candidates: List<ImportCourseCandidate>,
    val warnings: List<String>,
    val duplicateCount: Int = 0,
    val detectedStartDateIso: String? = null,
    val detectedTimeSlots: List<Pair<String, String>> = emptyList(),
    val syncSourceTag: String = "LOCAL_EXCEL"
)
