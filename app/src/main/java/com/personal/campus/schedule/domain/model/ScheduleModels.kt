package com.personal.campus.schedule.domain.model

import org.json.JSONObject
import java.time.LocalTime

enum class ThemeMode(val label: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色模式"),
    DARK("深色模式")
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
        "替换历史导入（保留手动课程）",
        "仅更新之前导入的排课，完整保留你手动添加的课程"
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
        val obj = JSONObject()
        name?.let { obj.put("name", it) }
        teacher?.let { obj.put("teacher", it) }
        location?.let { obj.put("location", it) }
        dayOfWeek?.let { obj.put("dayOfWeek", it) }
        startSection?.let { obj.put("startSection", it) }
        endSection?.let { obj.put("endSection", it) }
        weekMask?.let { obj.put("weekMask", it) }
        colorIndex?.let { obj.put("colorIndex", it) }
        note?.let { obj.put("note", it) }
        return obj.toString()
    }

    companion object {
        fun fromJson(json: String): OverridePayload {
            if (json.isBlank()) return OverridePayload()
            return runCatching {
                val obj = JSONObject(json)
                OverridePayload(
                    name = if (obj.has("name")) obj.getString("name") else null,
                    teacher = if (obj.has("teacher")) obj.getString("teacher") else null,
                    location = if (obj.has("location")) obj.getString("location") else null,
                    dayOfWeek = if (obj.has("dayOfWeek")) obj.getInt("dayOfWeek") else null,
                    startSection = if (obj.has("startSection")) obj.getInt("startSection") else null,
                    endSection = if (obj.has("endSection")) obj.getInt("endSection") else null,
                    weekMask = if (obj.has("weekMask")) obj.getLong("weekMask") else null,
                    colorIndex = if (obj.has("colorIndex")) obj.getInt("colorIndex") else null,
                    note = if (obj.has("note")) obj.getString("note") else null
                )
            }.getOrDefault(OverridePayload())
        }
    }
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
    /** Canonical fingerprint used for deduplication on re-import. */
    fun semanticKey(): String =
        "${name.trim()}|${teacher.trim()}|${location.trim()}|$dayOfWeek|$startSection|$endSection|$weekMask"
}

data class ImportPreviewResult(
    val fileName: String,
    val detectedSemesterName: String?,
    val detectedMaxWeek: Int,
    val sheetRemark: String?,
    val candidates: List<ImportCourseCandidate>,
    val warnings: List<String>,
    val duplicateCount: Int = 0
)
