package com.personal.campus.schedule.data.importer

import com.personal.campus.schedule.domain.model.ImportCourseCandidate
import com.personal.campus.schedule.domain.model.ImportPreviewResult
import com.personal.campus.schedule.domain.model.ScheduleFieldNormalizer
import com.personal.campus.schedule.util.WeekMaskUtils

/**
 * General schedule parser tailored and verified against Changsha Institute of Technology (长沙工业学院)
 * JWXT exported timetables (`xskb`), while supporting merged vertical cells, multi-course cells,
 * odd/even/discontinuous week patterns, and minor formatting variations across semesters.
 */
object CcsutScheduleExcelParser {

    private val semesterRegex = Regex("""(\d{4}\s*-\s*\d{4}\s*学年\s*第\s*[12一二]\s*学期)""")
    private val weekdayMatchers: List<Pair<Int, List<String>>> = listOf(
        1 to listOf("星期一", "周一", "Mon"),
        2 to listOf("星期二", "周二", "Tue"),
        3 to listOf("星期三", "周三", "Wed"),
        4 to listOf("星期四", "周四", "Thu"),
        5 to listOf("星期五", "周五", "Fri"),
        6 to listOf("星期六", "周六", "Sat"),
        7 to listOf("星期日", "星期天", "周日", "周天", "Sun")
    )

    // Primary anchor: "教师名【5-18周】" or "教师名【6,10-16周】" or "教师名[1-15周(单)]"
    private val primaryAnchorRegex = Regex(
        """^(.*?)\s*[【\[]([^】\]]*周[^】\]]*)[】\]]\s*(.*)$"""
    )
    // Secondary anchor: "教师名(5-18周)" or "教师名（1-15单周）"
    private val secondaryAnchorRegex = Regex(
        """^(.*?)\s*[（(]([^）)]*周[^）)]*)[）)]\s*(.*)$"""
    )
    // Fallback standalone week line: "5-18周", "第1-16周(单)", "6,10-16周"
    private val standaloneWeekRegex = Regex(
        """^第?\s*\d{1,2}(?:\s*[-~至—–,，、]\s*\d{1,2})*\s*周(?:\s*[（(]?[单双][）)]?)?$"""
    )

    private data class RawSessionEntry(
        val name: String,
        val teacher: String,
        val location: String,
        val dayOfWeek: Int,
        val startSection: Int,
        val endSection: Int,
        val weekMask: Long,
        val weekExpressionRaw: String
    )

    fun parse(workbook: SpreadsheetWorkbook, fileName: String): ImportPreviewResult {
        val warnings = ArrayList<String>()
        val sheet = selectTargetSheet(workbook)
            ?: return ImportPreviewResult(
                fileName = fileName,
                detectedSemesterName = null,
                detectedMaxWeek = 20,
                sheetRemark = null,
                candidates = emptyList(),
                warnings = listOf("工作簿为空，未检测到可解析的课表工作表")
            )

        val headerRowInfo = findHeaderRow(sheet)
            ?: return ImportPreviewResult(
                fileName = fileName,
                detectedSemesterName = detectSemesterName(sheet, sheet.maxRow.coerceAtMost(5)),
                detectedMaxWeek = 20,
                sheetRemark = null,
                candidates = emptyList(),
                warnings = listOf("未识别到星期表头（例如「星期一」至「星期日」），请确认文件为教务课表导出表")
            )

        val (headerRow, sectionCol, dayColumns) = headerRowInfo
        val detectedSemesterName = detectSemesterName(sheet, headerRow)

        val rawEntries = ArrayList<RawSessionEntry>()
        var sheetRemark: String? = null

        for (row in (headerRow + 1)..sheet.maxRow) {
            val sectionText = sheet.getEffectiveValue(row, sectionCol).trim()
            if (sectionText.isEmpty()) continue

            if (sectionText.contains("备注") || sectionText.contains("说明")) {
                val remarkParts = dayColumns.keys
                    .map { col -> sheet.getEffectiveValue(row, col).trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                if (remarkParts.isNotEmpty()) {
                    sheetRemark = remarkParts.joinToString("\n")
                }
                continue
            }

            val rowSectionRange = parseSectionRange(sectionText)
            if (rowSectionRange == null) {
                continue
            }

            for ((col, dayOfWeek) in dayColumns) {
                val merged = sheet.findMergedRegion(row, col)
                if (merged != null && !merged.isTopLeft(row, col)) {
                    // Already processed at top-left cell of this merged region
                    continue
                }

                val cellText = sheet.getEffectiveValue(row, col).trim()
                if (cellText.isEmpty()) continue

                // Compute section span if cell is vertically merged across multiple section rows
                var startSec = rowSectionRange.first
                var endSec = rowSectionRange.second
                if (merged != null && merged.endRow > merged.startRow) {
                    for (mr in merged.startRow..merged.endRow) {
                        val sText = sheet.getEffectiveValue(mr, sectionCol).trim()
                        val sRange = parseSectionRange(sText)
                        if (sRange != null) {
                            startSec = minOf(startSec, sRange.first)
                            endSec = maxOf(endSec, sRange.second)
                        }
                    }
                }

                val parsedBlocks = parseCellCourses(
                    cellText = cellText,
                    dayOfWeek = dayOfWeek,
                    startSection = startSec,
                    endSection = endSec,
                    warnings = warnings
                )
                rawEntries.addAll(parsedBlocks)
            }
        }

        val mergedCandidates = mergeConsecutiveSections(rawEntries)
        val maxWeek = mergedCandidates
            .maxOfOrNull { WeekMaskUtils.maxWeekIn(it.weekMask) }
            ?.coerceAtLeast(16)
            ?: 20

        if (mergedCandidates.isEmpty() && warnings.isEmpty()) {
            warnings.add("已识别表头，但未在单元格中提取到任何课程安排")
        }

        return ImportPreviewResult(
            fileName = fileName,
            detectedSemesterName = detectedSemesterName,
            detectedMaxWeek = maxWeek,
            sheetRemark = sheetRemark,
            candidates = mergedCandidates,
            warnings = warnings
        )
    }

    private fun selectTargetSheet(workbook: SpreadsheetWorkbook): SpreadsheetSheet? {
        if (workbook.sheets.isEmpty()) return null
        // 1. Prefer sheet explicitly named xskb or containing 课表
        workbook.sheets.firstOrNull {
            it.name.equals("xskb", ignoreCase = true) || it.name.contains("课表")
        }?.let { return it }
        // 2. Otherwise pick first sheet that contains a weekday header
        workbook.sheets.firstOrNull { findHeaderRow(it) != null }?.let { return it }
        return workbook.sheets.first()
    }

    private data class HeaderInfo(
        val headerRow: Int,
        val sectionCol: Int,
        val dayColumns: Map<Int, Int> // colIndex -> dayOfWeek (1..7)
    )

    private fun findHeaderRow(sheet: SpreadsheetSheet): HeaderInfo? {
        val searchLimit = sheet.maxRow.coerceAtMost(15)
        for (row in 0..searchLimit) {
            val dayCols = LinkedHashMap<Int, Int>()
            var sectionCol = -1
            for (col in 0..sheet.maxCol) {
                val text = sheet.getEffectiveValue(row, col).trim()
                if (text.isEmpty()) continue
                if (text.contains("节次") || text == "节" || text.contains("时间")) {
                    if (sectionCol == -1) sectionCol = col
                }
                for ((dayNum, keywords) in weekdayMatchers) {
                    if (keywords.any { text.contains(it, ignoreCase = true) }) {
                        dayCols[col] = dayNum
                        break
                    }
                }
            }
            if (dayCols.size >= 3) {
                val resolvedSectionCol = if (sectionCol != -1) {
                    sectionCol
                } else {
                    (dayCols.keys.minOrNull()?.minus(1))?.coerceAtLeast(0) ?: 0
                }
                return HeaderInfo(row, resolvedSectionCol, dayCols)
            }
        }
        return null
    }

    private fun detectSemesterName(sheet: SpreadsheetSheet, beforeRow: Int): String? {
        for (r in 0..beforeRow) {
            for (c in 0..sheet.maxCol) {
                val text = sheet.getRawValue(r, c).trim()
                if (text.isEmpty()) continue
                val match = semesterRegex.find(text)
                if (match != null) {
                    return match.groupValues[1].replace(Regex("\\s+"), "")
                }
            }
        }
        return null
    }

    internal fun parseSectionRange(raw: String): Pair<Int, Int>? {
        val text = raw.trim()
        if (text.isEmpty()) return null

        // Direct integer: "1", "10"
        text.toIntOrNull()?.let { n ->
            if (n in 1..20) return n to n
        }

        // Range: "1-2", "1-2节", "第3-4节"
        val rangeMatch = Regex("""(\d{1,2})\s*[-~至—–]\s*(\d{1,2})""").find(text)
        if (rangeMatch != null) {
            val a = rangeMatch.groupValues[1].toIntOrNull()
            val b = rangeMatch.groupValues[2].toIntOrNull()
            if (a != null && b != null && a in 1..20 && b in 1..20) {
                return minOf(a, b) to maxOf(a, b)
            }
        }

        // Single section with Chinese wrapper: "第1节", "1节"
        val singleMatch = Regex("""^第?\s*(\d{1,2})\s*节?$""").find(text)
        if (singleMatch != null) {
            val n = singleMatch.groupValues[1].toIntOrNull()
            if (n != null && n in 1..20) return n to n
        }

        // Big section ("第一大节" -> 1..2, etc.)
        val bigSectionMap = mapOf(
            "第一大节" to (1 to 2),
            "第二大节" to (3 to 4),
            "第三大节" to (5 to 6),
            "第四大节" to (7 to 8),
            "第五大节" to (9 to 10),
            "第一二节" to (1 to 2),
            "第三四节" to (3 to 4),
            "第五六节" to (5 to 6),
            "第七八节" to (7 to 8),
            "第九十节" to (9 to 10)
        )
        for ((k, v) in bigSectionMap) {
            if (text.contains(k)) return v
        }

        return null
    }

    private fun parseCellCourses(
        cellText: String,
        dayOfWeek: Int,
        startSection: Int,
        endSection: Int,
        warnings: MutableList<String>
    ): List<RawSessionEntry> {
        val lines = cellText
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .split("\n")
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        if (lines.isEmpty()) return emptyList()

        // Find anchor lines containing teacher + week expression (e.g. "陈伟宏【16周】")
        data class AnchorHit(
            val lineIndex: Int,
            val teacher: String,
            val weekRaw: String,
            val inlineLocation: String
        )

        val anchors = ArrayList<AnchorHit>()
        for (i in lines.indices) {
            val line = lines[i]
            val m = primaryAnchorRegex.find(line) ?: secondaryAnchorRegex.find(line)
            if (m != null) {
                val teacher = m.groupValues[1].trim()
                val weekRaw = m.groupValues[2].trim()
                val trailing = m.groupValues[3].trim()
                val mask = WeekMaskUtils.parseExpression(weekRaw)
                if (mask != 0L) {
                    anchors.add(AnchorHit(i, teacher, weekRaw, trailing))
                }
            }
        }

        if (anchors.isNotEmpty()) {
            val entries = ArrayList<RawSessionEntry>(anchors.size)
            for (k in anchors.indices) {
                val anchor = anchors[k]
                val prevAnchorIdx = if (k > 0) anchors[k - 1].lineIndex else -1
                val nextAnchorIdx = if (k + 1 < anchors.size) anchors[k + 1].lineIndex else lines.size

                // Course name is the line immediately before this anchor (if available after previous anchor)
                val name = if (anchor.lineIndex - 1 > prevAnchorIdx) {
                    lines[anchor.lineIndex - 1]
                } else {
                    "未命名课程"
                }

                // Determine location:
                // - Prefer inline trailing text if present on the anchor line
                // - Otherwise, look at lines between anchor.lineIndex and nextAnchorIdx:
                //   if there is another anchor after us, the line at nextAnchorIdx - 1 belongs to next course's name,
                //   so location exists only when (nextAnchorIdx - anchor.lineIndex) >= 3.
                //   If this is the last anchor, any line after anchor.lineIndex is location.
                val location = when {
                    anchor.inlineLocation.isNotEmpty() -> anchor.inlineLocation
                    k + 1 < anchors.size -> {
                        val gapStart = anchor.lineIndex + 1
                        val gapEndExclusive = nextAnchorIdx - 1
                        if (gapStart < gapEndExclusive) {
                            lines.subList(gapStart, gapEndExclusive).joinToString(" ")
                        } else {
                            ""
                        }
                    }
                    else -> {
                        val gapStart = anchor.lineIndex + 1
                        if (gapStart < lines.size) {
                            lines.subList(gapStart, lines.size).joinToString(" ")
                        } else {
                            ""
                        }
                    }
                }

                val weekMask = WeekMaskUtils.parseExpression(anchor.weekRaw)
                entries.add(
                    RawSessionEntry(
                        name = cleanCourseName(name),
                        teacher = ScheduleFieldNormalizer.cleanDisplay(anchor.teacher),
                        location = ScheduleFieldNormalizer.cleanDisplay(location),
                        dayOfWeek = dayOfWeek,
                        startSection = startSection,
                        endSection = endSection,
                        weekMask = weekMask,
                        weekExpressionRaw = anchor.weekRaw
                    )
                )
            }
            return entries
        }

        // Fallback strategy: standalone week lines (e.g. Name / Teacher / 1-16周 / Location)
        val weekLineIndices = lines.indices.filter { standaloneWeekRegex.matches(lines[it]) }
        if (weekLineIndices.isNotEmpty()) {
            val entries = ArrayList<RawSessionEntry>()
            for (k in weekLineIndices.indices) {
                val wIdx = weekLineIndices[k]
                val prevWIdx = if (k > 0) weekLineIndices[k - 1] else -1
                val nextWIdx = if (k + 1 < weekLineIndices.size) weekLineIndices[k + 1] else lines.size
                val weekRaw = lines[wIdx]
                val weekMask = WeekMaskUtils.parseExpression(weekRaw)
                if (weekMask == 0L) continue

                val beforeCount = wIdx - prevWIdx - 1
                val name: String
                val teacher: String
                if (beforeCount >= 2) {
                    teacher = lines[wIdx - 1]
                    name = lines[wIdx - 2]
                } else if (beforeCount == 1) {
                    name = lines[wIdx - 1]
                    teacher = ""
                } else {
                    name = "未命名课程"
                    teacher = ""
                }

                val location = if (k + 1 < weekLineIndices.size) {
                    if (wIdx + 1 < nextWIdx - 2) lines[wIdx + 1] else ""
                } else {
                    if (wIdx + 1 < lines.size) lines[wIdx + 1] else ""
                }

                entries.add(
                    RawSessionEntry(
                        name = cleanCourseName(name),
                        teacher = ScheduleFieldNormalizer.cleanDisplay(teacher),
                        location = ScheduleFieldNormalizer.cleanDisplay(location),
                        dayOfWeek = dayOfWeek,
                        startSection = startSection,
                        endSection = endSection,
                        weekMask = weekMask,
                        weekExpressionRaw = weekRaw
                    )
                )
            }
            if (entries.isNotEmpty()) return entries
        }

        warnings.add("未能识别周${dayOfWeek}第${startSection}节单元格内容：${lines.first().take(24)}")
        return emptyList()
    }

    private fun cleanCourseName(raw: String): String =
        ScheduleFieldNormalizer.cleanDisplay(raw)

    /**
     * Merges identical course sessions occupying adjacent sections on the same day
     * (e.g., identical entries in Section 1 and Section 2 become Section 1..2).
     */
    private fun mergeConsecutiveSections(rawEntries: List<RawSessionEntry>): List<ImportCourseCandidate> {
        if (rawEntries.isEmpty()) return emptyList()

        data class GroupKey(
            val name: String,
            val teacher: String,
            val location: String,
            val dayOfWeek: Int,
            val weekMask: Long
        )

        val grouped = LinkedHashMap<GroupKey, MutableList<RawSessionEntry>>()
        for (entry in rawEntries) {
            val key = GroupKey(
                name = entry.name,
                teacher = entry.teacher,
                location = entry.location,
                dayOfWeek = entry.dayOfWeek,
                weekMask = entry.weekMask
            )
            grouped.getOrPut(key) { ArrayList() }.add(entry)
        }

        val merged = ArrayList<ImportCourseCandidate>()
        for ((key, list) in grouped) {
            val sorted = list.sortedWith(compareBy({ it.startSection }, { it.endSection }))
            var curStart = sorted[0].startSection
            var curEnd = sorted[0].endSection
            val rawExpr = sorted[0].weekExpressionRaw

            for (i in 1 until sorted.size) {
                val next = sorted[i]
                if (next.startSection <= curEnd + 1) {
                    curEnd = maxOf(curEnd, next.endSection)
                } else {
                    merged.add(
                        ImportCourseCandidate(
                            name = key.name,
                            teacher = key.teacher,
                            location = key.location,
                            dayOfWeek = key.dayOfWeek,
                            startSection = curStart,
                            endSection = curEnd,
                            weekMask = key.weekMask,
                            weekExpressionRaw = rawExpr
                        )
                    )
                    curStart = next.startSection
                    curEnd = next.endSection
                }
            }
            merged.add(
                ImportCourseCandidate(
                    name = key.name,
                    teacher = key.teacher,
                    location = key.location,
                    dayOfWeek = key.dayOfWeek,
                    startSection = curStart,
                    endSection = curEnd,
                    weekMask = key.weekMask,
                    weekExpressionRaw = rawExpr
                )
            )
        }

        return merged.sortedWith(
            compareBy<ImportCourseCandidate> { it.dayOfWeek }
                .thenBy { it.startSection }
                .thenBy { it.name }
                .thenBy { WeekMaskUtils.toWeekList(it.weekMask).firstOrNull() ?: 0 }
        )
    }
}
