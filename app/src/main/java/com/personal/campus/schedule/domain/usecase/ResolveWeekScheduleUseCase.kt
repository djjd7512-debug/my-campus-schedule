package com.personal.campus.schedule.domain.usecase

import com.personal.campus.schedule.data.local.entity.CourseEntity
import com.personal.campus.schedule.data.local.entity.CourseOverrideEntity
import com.personal.campus.schedule.data.local.entity.CourseSessionEntity
import com.personal.campus.schedule.data.local.entity.OverrideOperation
import com.personal.campus.schedule.domain.model.OverridePayload
import com.personal.campus.schedule.domain.model.ScheduledCourseItem
import com.personal.campus.schedule.util.WeekMaskUtils

class ResolveWeekScheduleUseCase {

    /**
     * Resolves all course blocks for [targetWeek], layering [overrides] non-destructively
     * over [sessions] and annotating overlapping section conflicts per day.
     */
    fun execute(
        targetWeek: Int,
        courses: List<CourseEntity>,
        sessions: List<CourseSessionEntity>,
        overrides: List<CourseOverrideEntity>,
        includeNonCurrentWeek: Boolean = false
    ): List<ScheduledCourseItem> {
        val courseMap = courses.associateBy { it.id }
        val allWeekOverrideMap = overrides
            .filter { it.targetWeek == null }
            .associateBy { it.targetSessionId }
        val singleWeekOverrideMap = overrides
            .filter { it.targetWeek == targetWeek }
            .associateBy { it.targetSessionId }

        val resolved = ArrayList<ScheduledCourseItem>(sessions.size)

        for (session in sessions) {
            val course = courseMap[session.courseId] ?: continue
            val allOverride = allWeekOverrideMap[session.id]
            val singleOverride = singleWeekOverrideMap[session.id]

            // If all-week deleted -> unconditionally skip (prevents stale single-week overrides from lingering)
            if (allOverride?.operation == OverrideOperation.DELETE) {
                continue
            }
            // If explicitly deleted for this single week -> skip
            if (singleOverride?.operation == OverrideOperation.DELETE) {
                continue
            }

            // Start from base course + session
            var name = course.name
            var teacher = course.teacher
            var location = session.location
            var dayOfWeek = session.dayOfWeek
            var startSection = session.startSection
            var endSection = session.endSection
            var weekMask = session.weekMask
            var colorIndex = course.color
            var note = course.note
            var hasOverride = false
            var isSingleOverride = false

            // Apply all-week MODIFY override first
            if (allOverride?.operation == OverrideOperation.MODIFY) {
                val p = OverridePayload.fromJson(allOverride.updatedData)
                p.name?.let { name = it }
                p.teacher?.let { teacher = it }
                p.location?.let { location = it }
                p.dayOfWeek?.let { dayOfWeek = it }
                p.startSection?.let { startSection = it }
                p.endSection?.let { endSection = it }
                p.weekMask?.let { weekMask = it }
                p.colorIndex?.let { colorIndex = it }
                p.note?.let { note = it }
                hasOverride = true
            }

            // Apply single-week MODIFY override for targetWeek
            if (singleOverride?.operation == OverrideOperation.MODIFY) {
                val p = OverridePayload.fromJson(singleOverride.updatedData)
                p.name?.let { name = it }
                p.teacher?.let { teacher = it }
                p.location?.let { location = it }
                p.dayOfWeek?.let { dayOfWeek = it }
                p.startSection?.let { startSection = it }
                p.endSection?.let { endSection = it }
                p.colorIndex?.let { colorIndex = it }
                p.note?.let { note = it }
                hasOverride = true
                isSingleOverride = true
            }

            val inCurrentWeek = isSingleOverride || WeekMaskUtils.hasWeek(weekMask, targetWeek)
            if (!inCurrentWeek && !includeNonCurrentWeek) {
                continue
            }

            val safeStart = startSection.coerceAtLeast(1)
            val safeEnd = endSection.coerceAtLeast(safeStart)

            resolved.add(
                ScheduledCourseItem(
                    sessionId = session.id,
                    courseId = course.id,
                    name = name,
                    teacher = teacher,
                    location = location,
                    dayOfWeek = dayOfWeek.coerceIn(1, 7),
                    startSection = safeStart,
                    endSection = safeEnd,
                    weekMask = weekMask,
                    colorIndex = colorIndex,
                    note = note,
                    source = session.source,
                    isInCurrentWeek = inCurrentWeek,
                    hasOverride = hasOverride,
                    isSingleWeekOverride = isSingleOverride
                )
            )
        }

        return assignConflictLanes(resolved)
    }

    /**
     * Detects overlapping courses on the same day (e.g., two courses both in sections 3-4
     * or partially overlapping 1-2 and 2-3) and assigns lane index + lane count per connected
     * conflict cluster so UI renders them side-by-side cleanly without hiding any course.
     */
    private fun assignConflictLanes(items: List<ScheduledCourseItem>): List<ScheduledCourseItem> {
        if (items.isEmpty()) return emptyList()

        val result = ArrayList<ScheduledCourseItem>(items.size)
        val byDay = items.groupBy { it.dayOfWeek }

        for ((_, dayItems) in byDay) {
            val sorted = dayItems.sortedWith(
                compareByDescending<ScheduledCourseItem> { it.isInCurrentWeek }
                    .thenBy { it.startSection }
                    .thenByDescending { it.endSection - it.startSection }
                    .thenBy { it.sessionId }
            )

            // Partition into connected overlap clusters
            val clusters = ArrayList<MutableList<ScheduledCourseItem>>()
            var currentCluster = mutableListOf<ScheduledCourseItem>()
            var clusterMaxEnd = -1

            for (item in sorted) {
                if (currentCluster.isEmpty()) {
                    currentCluster.add(item)
                    clusterMaxEnd = item.endSection
                } else if (item.startSection <= clusterMaxEnd) {
                    currentCluster.add(item)
                    if (item.endSection > clusterMaxEnd) {
                        clusterMaxEnd = item.endSection
                    }
                } else {
                    clusters.add(currentCluster)
                    currentCluster = mutableListOf(item)
                    clusterMaxEnd = item.endSection
                }
            }
            if (currentCluster.isNotEmpty()) {
                clusters.add(currentCluster)
            }

            // Greedy interval graph coloring per cluster
            for (cluster in clusters) {
                if (cluster.size == 1) {
                    result.add(cluster[0].copy(conflictIndex = 0, conflictCount = 1))
                    continue
                }
                val laneEndSections = ArrayList<Int>()
                val assignments = ArrayList<Pair<ScheduledCourseItem, Int>>(cluster.size)
                for (item in cluster) {
                    var assignedLane = -1
                    for (laneIdx in laneEndSections.indices) {
                        if (laneEndSections[laneIdx] < item.startSection) {
                            assignedLane = laneIdx
                            laneEndSections[laneIdx] = item.endSection
                            break
                        }
                    }
                    if (assignedLane == -1) {
                        assignedLane = laneEndSections.size
                        laneEndSections.add(item.endSection)
                    }
                    assignments.add(item to assignedLane)
                }
                val totalLanes = laneEndSections.size
                for ((item, lane) in assignments) {
                    result.add(item.copy(conflictIndex = lane, conflictCount = totalLanes))
                }
            }
        }

        return result.sortedWith(
            compareBy<ScheduledCourseItem> { it.dayOfWeek }
                .thenBy { it.startSection }
                .thenBy { it.conflictIndex }
        )
    }
}
