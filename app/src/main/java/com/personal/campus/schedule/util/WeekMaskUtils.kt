package com.personal.campus.schedule.util

/**
 * Teaching week bitmask utilities.
 * Bit (week - 1) corresponds to teaching week [week] (1-indexed, supports weeks 1..60).
 */
object WeekMaskUtils {

    const val MAX_WEEK = 60

    fun singleWeek(week: Int): Long {
        if (week !in 1..MAX_WEEK) return 0L
        return 1L shl (week - 1)
    }

    fun fromWeeks(weeks: Iterable<Int>): Long {
        var mask = 0L
        for (w in weeks) {
            if (w in 1..MAX_WEEK) {
                mask = mask or (1L shl (w - 1))
            }
        }
        return mask
    }

    fun fromRange(start: Int, end: Int, step: Int = 1): Long {
        if (start > end || step <= 0) return 0L
        var mask = 0L
        var w = start.coerceAtLeast(1)
        val clampedEnd = end.coerceAtMost(MAX_WEEK)
        while (w <= clampedEnd) {
            mask = mask or (1L shl (w - 1))
            w += step
        }
        return mask
    }

    fun hasWeek(mask: Long, week: Int): Boolean {
        if (week !in 1..MAX_WEEK) return false
        return (mask and (1L shl (week - 1))) != 0L
    }

    fun addWeek(mask: Long, week: Int): Long {
        if (week !in 1..MAX_WEEK) return mask
        return mask or (1L shl (week - 1))
    }

    fun removeWeek(mask: Long, week: Int): Long {
        if (week !in 1..MAX_WEEK) return mask
        return mask and (1L shl (week - 1)).inv()
    }

    fun toWeekList(mask: Long, maxWeek: Int = MAX_WEEK): List<Int> {
        val result = ArrayList<Int>()
        val limit = maxWeek.coerceAtMost(MAX_WEEK)
        for (w in 1..limit) {
            if (hasWeek(mask, w)) {
                result.add(w)
            }
        }
        return result
    }

    fun maxWeekIn(mask: Long): Int {
        for (w in MAX_WEEK downTo 1) {
            if (hasWeek(mask, w)) return w
        }
        return 0
    }

    /**
     * Parses flexible Chinese / ASCII teaching week expressions, e.g.:
     * - "5-18周"
     * - "6,10-16周"
     * - "7-15,17-18周"
     * - "1-15周(单)" / "1-15单周" / "1-15(单)"
     * - "2-16周(双)" / "2-16双周"
     * - "16周" / "第5周" / "1-8,10,12-16"
     */
    fun parseExpression(raw: String): Long {
        val cleaned = raw
            .replace("【", "")
            .replace("】", "")
            .replace("[", "")
            .replace("]", "")
            .replace("第", "")
            .replace("、", ",")
            .replace("，", ",")
            .replace(";", ",")
            .replace("；", ",")
            .replace("~", "-")
            .replace("至", "-")
            .replace("—", "-")
            .replace("–", "-")
            .trim()
        if (cleaned.isEmpty()) return 0L

        var globalParity = 0 // 0 = all, 1 = odd, 2 = even
        val globalLower = cleaned
        val segments = cleaned.split(",").map { it.trim() }.filter { it.isNotEmpty() }

        // Detect trailing global odd/even marker when not inside a specific segment
        if (segments.size > 1) {
            val last = segments.last()
            if (last.contains("单") && !segments.first().contains("单") && !segments.first().contains("双")) {
                globalParity = 1
            } else if (last.contains("双") && !segments.first().contains("单") && !segments.first().contains("双")) {
                globalParity = 2
            }
        }

        var mask = 0L
        val rangeRegex = Regex("""(\d+)\s*-\s*(\d+)""")
        val singleRegex = Regex("""\d+""")

        for (seg in segments) {
            val segParity = when {
                seg.contains("单") -> 1
                seg.contains("双") -> 2
                else -> globalParity
            }
            val rangeMatch = rangeRegex.find(seg)
            if (rangeMatch != null) {
                val a = rangeMatch.groupValues[1].toIntOrNull() ?: continue
                val b = rangeMatch.groupValues[2].toIntOrNull() ?: continue
                val lo = minOf(a, b)
                val hi = maxOf(a, b)
                if (hi < 1 || lo > MAX_WEEK) continue
                val start = lo.coerceAtLeast(1)
                val end = hi.coerceAtMost(MAX_WEEK)
                for (w in start..end) {
                    val matchesParity = when (segParity) {
                        1 -> w % 2 == 1
                        2 -> w % 2 == 0
                        else -> true
                    }
                    if (matchesParity) {
                        mask = addWeek(mask, w)
                    }
                }
            } else {
                val singleMatch = singleRegex.find(seg)
                val w = singleMatch?.value?.toIntOrNull()
                if (w != null && w in 1..MAX_WEEK) {
                    mask = addWeek(mask, w)
                }
            }
        }

        // Fallback if whole string had no commas and globalLower had a pattern missed above
        if (mask == 0L && globalLower.isNotEmpty() && !rangeRegex.containsMatchIn(globalLower)) {
            singleRegex.findAll(globalLower).forEach { m ->
                m.value.toIntOrNull()?.let { mask = addWeek(mask, it) }
            }
        }
        return mask
    }

    /**
     * Formats a week bitmask into a compact Chinese label:
     * e.g. "5-18周", "6,10-16周", "1-15周(单)", "2-16周(双)".
     */
    fun format(mask: Long, includeSuffix: Boolean = true): String {
        val weeks = toWeekList(mask)
        if (weeks.isEmpty()) return "无周次"
        if (weeks.size == 1) return if (includeSuffix) "${weeks[0]}周" else "${weeks[0]}"

        val suffix = if (includeSuffix) "周" else ""

        // Check pure continuous odd or even sequence (length >= 3)
        if (weeks.size >= 3) {
            val allOdd = weeks.all { it % 2 == 1 }
            val allEven = weeks.all { it % 2 == 0 }
            val stepTwo = (1 until weeks.size).all { weeks[it] - weeks[it - 1] == 2 }
            if (stepTwo && allOdd) {
                return "${weeks.first()}-${weeks.last()}$suffix(单)"
            }
            if (stepTwo && allEven) {
                return "${weeks.first()}-${weeks.last()}$suffix(双)"
            }
        }

        // Group into continuous ranges
        val parts = ArrayList<String>()
        var rangeStart = weeks[0]
        var prev = weeks[0]
        for (i in 1 until weeks.size) {
            val curr = weeks[i]
            if (curr == prev + 1) {
                prev = curr
            } else {
                parts.add(if (rangeStart == prev) "$rangeStart" else "$rangeStart-$prev")
                rangeStart = curr
                prev = curr
            }
        }
        parts.add(if (rangeStart == prev) "$rangeStart" else "$rangeStart-$prev")
        return parts.joinToString(",") + suffix
    }
}
