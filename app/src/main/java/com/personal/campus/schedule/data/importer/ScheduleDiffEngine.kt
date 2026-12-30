package com.personal.campus.schedule.data.importer

import com.personal.campus.schedule.data.local.entity.CourseEntity
import com.personal.campus.schedule.data.local.entity.CourseOverrideEntity
import com.personal.campus.schedule.data.local.entity.CourseSessionEntity
import com.personal.campus.schedule.data.local.entity.SessionSource
import com.personal.campus.schedule.domain.model.ImportCourseCandidate
import com.personal.campus.schedule.domain.model.ImportPreviewResult
import com.personal.campus.schedule.domain.model.ScheduleFieldNormalizer
import com.personal.campus.schedule.util.WeekMaskUtils

enum class DiffChangeType {
    UNCHANGED,
    LOCATION_CHANGED,
    TEACHER_CHANGED,
    TIME_CHANGED,
    WEEKS_CHANGED,
    MULTI_FIELD_UPDATED,
    SPLIT,
    MERGED,
    ADDED,
    REMOVED
}

enum class SyncConflictType {
    OFFICIAL_MODIFIED_WITH_LOCAL_OVERRIDE,
    OFFICIAL_REMOVED_WITH_LOCAL_OVERRIDE
}

enum class ConflictResolutionPolicy(val label: String, val description: String) {
    KEEP_LOCAL_OVERRIDES(
        "保留本地调课与修改",
        "更新官方排课基准，但保留你的单周/全周调课记录（仅作用于仍存在的官方课程）"
    ),
    ACCEPT_OFFICIAL_OVERWRITE(
        "采用官方最新排课",
        "以教务最新排课为准，清除与本次官方变更冲突的本地调课记录"
    )
}

/**
 * Explicit user decision required when an official course is cancelled/removed in the latest
 * sync payload while the user still has local edits/overrides on that session.
 * NEVER defaults to auto-converting a cancelled official course into an active reminder-triggering manual course.
 */
enum class RemovedCourseConflictPolicy(val label: String, val description: String) {
    UNDECIDED(
        "待选择处理方式",
        "请明确选择保留该课程为手动课程，或接受官方取消并移除"
    ),
    ACCEPT_CANCELLATION(
        "接受官方取消（移除且不再提醒）",
        "移除已取消的官方排课及其本地调课记录，避免触发已取消课程的提醒"
    ),
    KEEP_AS_MANUAL(
        "保留为手动课程（继续显示与提醒）",
        "将受影响的课程转为独立手动课程，完整保留本地调课与备注并继续参与提醒"
    )
}

enum class CompletenessStatus {
    COMPLETE,
    REQUIRES_REMOVAL_CONFIRMATION,
    SUSPECT_INCOMPLETE,
    EMPTY_OR_INVALID
}

data class DataCompletenessAssessment(
    val status: CompletenessStatus,
    /** Whether auto-sync is allowed to delete missing sessions without user confirmation (ONLY true when 0 removals). */
    val allowAutoDelete: Boolean,
    /** Whether user-confirmed diff sync is permitted to delete missing sessions (false when data looks incomplete/corrupted). */
    val allowDestructiveDelete: Boolean,
    val reasons: List<String>
)

data class ExistingImportedRecord(
    val session: CourseSessionEntity,
    val course: CourseEntity,
    val overrides: List<CourseOverrideEntity>
) {
    fun canonicalKey(): String =
        "${ScheduleFieldNormalizer.canonicalKeyPart(course.name)}|" +
            "${ScheduleFieldNormalizer.canonicalKeyPart(course.teacher)}|" +
            "${ScheduleFieldNormalizer.canonicalKeyPart(session.location)}|" +
            "${session.dayOfWeek}|${session.startSection}|${session.endSection}|${session.weekMask}"
}

data class DiffSessionUpdate(
    val existing: ExistingImportedRecord,
    val incoming: ImportCourseCandidate,
    val changeType: DiffChangeType
)

data class DiffSplitGroup(
    val existing: ExistingImportedRecord,
    val primaryIncoming: ImportCourseCandidate,
    val additionalIncoming: List<ImportCourseCandidate>
)

data class DiffMergeGroup(
    val primaryExisting: ExistingImportedRecord,
    val mergedOutExisting: List<ExistingImportedRecord>,
    val incoming: ImportCourseCandidate
)

data class SyncConflict(
    val type: SyncConflictType,
    val existing: ExistingImportedRecord,
    val incoming: ImportCourseCandidate?,
    val changeType: DiffChangeType,
    val description: String
)

data class ScheduleDiffResult(
    val unchanged: List<ExistingImportedRecord>,
    val updated: List<DiffSessionUpdate>,
    val splits: List<DiffSplitGroup>,
    val merges: List<DiffMergeGroup>,
    val added: List<ImportCourseCandidate>,
    val removed: List<ExistingImportedRecord>,
    val conflicts: List<SyncConflict>
) {
    val unchangedCount: Int get() = unchanged.size
    val updatedCount: Int get() = updated.size + splits.size + merges.size
    val addedCount: Int get() = added.size + splits.sumOf { it.additionalIncoming.size }
    val removedCount: Int get() = removed.size + merges.sumOf { it.mergedOutExisting.size }

    val hasAnyChanges: Boolean
        get() = updated.isNotEmpty() || splits.isNotEmpty() || merges.isNotEmpty() ||
            added.isNotEmpty() || removed.isNotEmpty()
}

/**
 * Pure-Kotlin structural diff engine for schedule synchronization.
 *
 * Guarantees:
 * 1. Unchanged sessions keep their exact [CourseSessionEntity.id] and [CourseEntity.id].
 * 2. JSON and Excel channels normalize to identical canonical keys so alternating never duplicates.
 * 3. Reliable 1-to-1 matching detects location, teacher, time/section, and weekMask changes,
 *    plus same-slot splits and merges; ambiguous candidates are NEVER force-merged.
 * 4. Official changes that touch sessions with [CourseOverrideEntity] emit explicit [SyncConflict]s.
 */
object ScheduleDiffEngine {

    fun computeDiff(
        existingCourses: List<CourseEntity>,
        existingSessions: List<CourseSessionEntity>,
        existingOverrides: List<CourseOverrideEntity>,
        incomingCandidates: List<ImportCourseCandidate>
    ): ScheduleDiffResult {
        val courseMap = existingCourses.associateBy { it.id }
        val overridesBySession = existingOverrides.groupBy { it.targetSessionId }

        val existingRecords = existingSessions
            .filter { it.source == SessionSource.IMPORTED }
            .mapNotNull { s ->
                val c = courseMap[s.courseId] ?: return@mapNotNull null
                ExistingImportedRecord(
                    session = s,
                    course = c,
                    overrides = overridesBySession[s.id].orEmpty()
                )
            }

        // Deduplicate identical candidates within the incoming payload itself
        val dedupIncoming = LinkedHashMap<String, ImportCourseCandidate>(incomingCandidates.size)
        for (cand in incomingCandidates) {
            dedupIncoming.putIfAbsent(cand.semanticKey(), cand)
        }
        val incomingList = dedupIncoming.values.toList()

        val matchedExistingIds = HashSet<Long>()
        val matchedIncomingKeys = HashSet<String>()

        val unchanged = ArrayList<ExistingImportedRecord>()
        val updated = ArrayList<DiffSessionUpdate>()
        val splits = ArrayList<DiffSplitGroup>()
        val merges = ArrayList<DiffMergeGroup>()

        // Pass 1: Exact canonical match -> UNCHANGED (preserve DB IDs)
        val existingByKey = HashMap<String, MutableList<ExistingImportedRecord>>()
        for (rec in existingRecords) {
            existingByKey.getOrPut(rec.canonicalKey()) { ArrayList() }.add(rec)
        }
        for (cand in incomingList) {
            val key = cand.semanticKey()
            val bucket = existingByKey[key]
            val match = bucket?.firstOrNull { it.session.id !in matchedExistingIds }
            if (match != null) {
                matchedExistingIds.add(match.session.id)
                matchedIncomingKeys.add(key)
                unchanged.add(match)
            }
        }

        // Pass 2: Same (canonicalName, dayOfWeek, startSection, endSection) -> Split / Merge / Update
        data class SlotKey(val name: String, val day: Int, val start: Int, val end: Int)

        val remExistingBySlot = existingRecords
            .filter { it.session.id !in matchedExistingIds }
            .groupBy {
                SlotKey(
                    ScheduleFieldNormalizer.canonicalKeyPart(it.course.name),
                    it.session.dayOfWeek,
                    it.session.startSection,
                    it.session.endSection
                )
            }
        val remIncomingBySlot = incomingList
            .filter { it.semanticKey() !in matchedIncomingKeys }
            .groupBy {
                SlotKey(
                    ScheduleFieldNormalizer.canonicalKeyPart(it.name),
                    it.dayOfWeek,
                    it.startSection,
                    it.endSection
                )
            }

        for ((slotKey, slotExisting) in remExistingBySlot) {
            val slotIncoming = remIncomingBySlot[slotKey] ?: continue
            if (slotExisting.size == 1 && slotIncoming.size > 1) {
                // 1 -> N Split (e.g. odd/even week split or teacher split in same slot)
                val e = slotExisting[0]
                val unionMask = slotIncoming.fold(0L) { acc, c -> acc or c.weekMask }
                if ((e.session.weekMask and unionMask) != 0L) {
                    val overrideWeeks = e.overrides.mapNotNull { it.targetWeek }.toSet()
                    val primary = slotIncoming.maxByOrNull { cand ->
                        val overrideHit = overrideWeeks.count { w -> (cand.weekMask and (1L shl (w - 1))) != 0L }
                        val overlap = java.lang.Long.bitCount(e.session.weekMask and cand.weekMask)
                        overrideHit * 1000 + overlap
                    } ?: slotIncoming.first()
                    val extras = slotIncoming.filter { it.semanticKey() != primary.semanticKey() }
                    matchedExistingIds.add(e.session.id)
                    slotIncoming.forEach { matchedIncomingKeys.add(it.semanticKey()) }
                    splits.add(DiffSplitGroup(existing = e, primaryIncoming = primary, additionalIncoming = extras))
                }
            } else if (slotExisting.size > 1 && slotIncoming.size == 1) {
                // N -> 1 Merge (e.g. odd + even merged back into 1-16)
                val i = slotIncoming[0]
                val unionMask = slotExisting.fold(0L) { acc, r -> acc or r.session.weekMask }
                if ((unionMask and i.weekMask) != 0L) {
                    val primary = slotExisting.maxByOrNull { rec ->
                        val hasOv = if (rec.overrides.isNotEmpty()) 1000 else 0
                        val overlap = java.lang.Long.bitCount(rec.session.weekMask and i.weekMask)
                        hasOv + overlap
                    } ?: slotExisting.first()
                    val mergedOut = slotExisting.filter { it.session.id != primary.session.id }
                    slotExisting.forEach { matchedExistingIds.add(it.session.id) }
                    matchedIncomingKeys.add(i.semanticKey())
                    merges.add(DiffMergeGroup(primaryExisting = primary, mergedOutExisting = mergedOut, incoming = i))
                }
            } else if (slotExisting.size == 1 && slotIncoming.size == 1) {
                val e = slotExisting[0]
                val i = slotIncoming[0]
                val changeType = classifySameSlotChange(e, i)
                matchedExistingIds.add(e.session.id)
                matchedIncomingKeys.add(i.semanticKey())
                updated.add(DiffSessionUpdate(existing = e, incoming = i, changeType = changeType))
            } else {
                // M > 1 and N > 1 in same slot: only match strictly unambiguous single-field changes
                matchUniqueSameSlotPairs(
                    slotExisting = slotExisting,
                    slotIncoming = slotIncoming,
                    matchedExistingIds = matchedExistingIds,
                    matchedIncomingKeys = matchedIncomingKeys,
                    updated = updated
                )
            }
        }

        // Pass 3: Time/Section change (same course, same teacher, overlapping weeks, unique best match)
        val remExistingByName = existingRecords
            .filter { it.session.id !in matchedExistingIds }
            .groupBy { ScheduleFieldNormalizer.canonicalKeyPart(it.course.name) }
        val remIncomingByName = incomingList
            .filter { it.semanticKey() !in matchedIncomingKeys }
            .groupBy { ScheduleFieldNormalizer.canonicalKeyPart(it.name) }

        for ((nameKey, nameExisting) in remExistingByName) {
            val nameIncoming = remIncomingByName[nameKey] ?: continue
            matchUniqueTimeChanges(
                nameExisting = nameExisting,
                nameIncoming = nameIncoming,
                matchedExistingIds = matchedExistingIds,
                matchedIncomingKeys = matchedIncomingKeys,
                updated = updated
            )
        }

        val added = incomingList.filter { it.semanticKey() !in matchedIncomingKeys }
        val removed = existingRecords.filter { it.session.id !in matchedExistingIds }

        // Collect conflicts where official changes touch sessions that have local overrides
        val conflicts = ArrayList<SyncConflict>()
        for (upd in updated) {
            if (upd.existing.overrides.isNotEmpty()) {
                conflicts.add(
                    SyncConflict(
                        type = SyncConflictType.OFFICIAL_MODIFIED_WITH_LOCAL_OVERRIDE,
                        existing = upd.existing,
                        incoming = upd.incoming,
                        changeType = upd.changeType,
                        description = "「${upd.existing.course.name}」官方发生${describeChange(upd.changeType)}，与本地 ${upd.existing.overrides.size} 条调课/修改记录存在冲突"
                    )
                )
            }
        }
        for (sp in splits) {
            if (sp.existing.overrides.isNotEmpty()) {
                conflicts.add(
                    SyncConflict(
                        type = SyncConflictType.OFFICIAL_MODIFIED_WITH_LOCAL_OVERRIDE,
                        existing = sp.existing,
                        incoming = sp.primaryIncoming,
                        changeType = DiffChangeType.SPLIT,
                        description = "「${sp.existing.course.name}」官方拆分为 ${1 + sp.additionalIncoming.size} 段排课，与本地 ${sp.existing.overrides.size} 条调课记录存在冲突"
                    )
                )
            }
        }
        for (mg in merges) {
            val ovCount = mg.primaryExisting.overrides.size + mg.mergedOutExisting.sumOf { it.overrides.size }
            if (ovCount > 0) {
                conflicts.add(
                    SyncConflict(
                        type = SyncConflictType.OFFICIAL_MODIFIED_WITH_LOCAL_OVERRIDE,
                        existing = mg.primaryExisting,
                        incoming = mg.incoming,
                        changeType = DiffChangeType.MERGED,
                        description = "「${mg.primaryExisting.course.name}」官方合并排课，与本地 $ovCount 条调课记录存在冲突"
                    )
                )
            }
        }
        for (rem in removed) {
            if (rem.overrides.isNotEmpty()) {
                conflicts.add(
                    SyncConflict(
                        type = SyncConflictType.OFFICIAL_REMOVED_WITH_LOCAL_OVERRIDE,
                        existing = rem,
                        incoming = null,
                        changeType = DiffChangeType.REMOVED,
                        description = "「${rem.course.name}」在本次同步结果中已取消/缺失，但本地保留有 ${rem.overrides.size} 条调课/修改记录"
                    )
                )
            }
        }

        return ScheduleDiffResult(
            unchanged = unchanged,
            updated = updated,
            splits = splits,
            merges = merges,
            added = added,
            removed = removed,
            conflicts = conflicts
        )
    }

    private fun classifySameSlotChange(
        existing: ExistingImportedRecord,
        incoming: ImportCourseCandidate
    ): DiffChangeType {
        val locChanged = ScheduleFieldNormalizer.canonicalKeyPart(existing.session.location) !=
            ScheduleFieldNormalizer.canonicalKeyPart(incoming.location)
        val teacherChanged = ScheduleFieldNormalizer.canonicalKeyPart(existing.course.teacher) !=
            ScheduleFieldNormalizer.canonicalKeyPart(incoming.teacher)
        val weeksChanged = existing.session.weekMask != incoming.weekMask

        val diffCount = (if (locChanged) 1 else 0) +
            (if (teacherChanged) 1 else 0) +
            (if (weeksChanged) 1 else 0)

        return when {
            diffCount > 1 -> DiffChangeType.MULTI_FIELD_UPDATED
            locChanged -> DiffChangeType.LOCATION_CHANGED
            teacherChanged -> DiffChangeType.TEACHER_CHANGED
            weeksChanged -> DiffChangeType.WEEKS_CHANGED
            else -> DiffChangeType.UNCHANGED
        }
    }

    private fun matchUniqueSameSlotPairs(
        slotExisting: List<ExistingImportedRecord>,
        slotIncoming: List<ImportCourseCandidate>,
        matchedExistingIds: MutableSet<Long>,
        matchedIncomingKeys: MutableSet<String>,
        updated: MutableList<DiffSessionUpdate>
    ) {
        // Match only when 2 out of 3 (teacher, location, weekMask) match uniquely
        for (e in slotExisting) {
            if (e.session.id in matchedExistingIds) continue
            val eTeacher = ScheduleFieldNormalizer.canonicalKeyPart(e.course.teacher)
            val eLoc = ScheduleFieldNormalizer.canonicalKeyPart(e.session.location)
            val candidates = slotIncoming.filter { i ->
                if (i.semanticKey() in matchedIncomingKeys) return@filter false
                val iTeacher = ScheduleFieldNormalizer.canonicalKeyPart(i.teacher)
                val iLoc = ScheduleFieldNormalizer.canonicalKeyPart(i.location)
                val twoMatch = (eTeacher == iTeacher && e.session.weekMask == i.weekMask) ||
                    (eLoc == iLoc && eTeacher == iTeacher) ||
                    (eLoc == iLoc && e.session.weekMask == i.weekMask)
                twoMatch
            }
            if (candidates.size == 1) {
                val i = candidates[0]
                val reverseMatches = slotExisting.count { other ->
                    other.session.id !in matchedExistingIds && run {
                        val oTeacher = ScheduleFieldNormalizer.canonicalKeyPart(other.course.teacher)
                        val oLoc = ScheduleFieldNormalizer.canonicalKeyPart(other.session.location)
                        val iTeacher = ScheduleFieldNormalizer.canonicalKeyPart(i.teacher)
                        val iLoc = ScheduleFieldNormalizer.canonicalKeyPart(i.location)
                        (oTeacher == iTeacher && other.session.weekMask == i.weekMask) ||
                            (oLoc == iLoc && oTeacher == iTeacher) ||
                            (oLoc == iLoc && other.session.weekMask == i.weekMask)
                    }
                }
                if (reverseMatches == 1) {
                    matchedExistingIds.add(e.session.id)
                    matchedIncomingKeys.add(i.semanticKey())
                    updated.add(DiffSessionUpdate(e, i, classifySameSlotChange(e, i)))
                }
            }
        }
    }

    private fun matchUniqueTimeChanges(
        nameExisting: List<ExistingImportedRecord>,
        nameIncoming: List<ImportCourseCandidate>,
        matchedExistingIds: MutableSet<Long>,
        matchedIncomingKeys: MutableSet<String>,
        updated: MutableList<DiffSessionUpdate>
    ) {
        fun scorePair(e: ExistingImportedRecord, i: ImportCourseCandidate): Int {
            val eTeacher = ScheduleFieldNormalizer.canonicalKeyPart(e.course.teacher)
            val iTeacher = ScheduleFieldNormalizer.canonicalKeyPart(i.teacher)
            if (eTeacher != iTeacher) return -1
            val overlap = java.lang.Long.bitCount(e.session.weekMask and i.weekMask)
            if (overlap == 0) return -1
            var score = overlap
            if (e.session.weekMask == i.weekMask) score += 1000
            if (ScheduleFieldNormalizer.canonicalKeyPart(e.session.location) ==
                ScheduleFieldNormalizer.canonicalKeyPart(i.location)
            ) {
                score += 200
            }
            if (e.session.dayOfWeek == i.dayOfWeek) score += 50
            return score
        }

        // Only accept mutually unique best matches; if tied, do NOT force-merge
        for (e in nameExisting) {
            if (e.session.id in matchedExistingIds) continue
            val scoredI = nameIncoming
                .filter { it.semanticKey() !in matchedIncomingKeys }
                .map { it to scorePair(e, it) }
                .filter { it.second > 0 }
            if (scoredI.isEmpty()) continue
            val maxScoreI = scoredI.maxOf { it.second }
            val bestIs = scoredI.filter { it.second == maxScoreI }
            if (bestIs.size != 1) continue

            val bestI = bestIs[0].first
            val scoredE = nameExisting
                .filter { it.session.id !in matchedExistingIds }
                .map { it to scorePair(it, bestI) }
                .filter { it.second > 0 }
            val maxScoreE = scoredE.maxOfOrNull { it.second } ?: -1
            val bestEs = scoredE.filter { it.second == maxScoreE }
            if (bestEs.size == 1 && bestEs[0].first.session.id == e.session.id) {
                matchedExistingIds.add(e.session.id)
                matchedIncomingKeys.add(bestI.semanticKey())
                updated.add(DiffSessionUpdate(e, bestI, DiffChangeType.TIME_CHANGED))
            }
        }
    }

    private fun describeChange(type: DiffChangeType): String = when (type) {
        DiffChangeType.LOCATION_CHANGED -> "教室调整"
        DiffChangeType.TEACHER_CHANGED -> "教师变更"
        DiffChangeType.TIME_CHANGED -> "时间/节次调整"
        DiffChangeType.WEEKS_CHANGED -> "周次调整"
        DiffChangeType.MULTI_FIELD_UPDATED -> "多项排课信息变更"
        DiffChangeType.SPLIT -> "排课拆分"
        DiffChangeType.MERGED -> "排课合并"
        DiffChangeType.ADDED -> "新增"
        DiffChangeType.REMOVED -> "取消"
        DiffChangeType.UNCHANGED -> "无变化"
    }
}

/**
 * Multi-dimensional data completeness evaluator.
 * Never relies solely on a 50% course-count drop threshold; whenever completeness cannot be
 * confirmed, automatic destructive deletion is strictly forbidden.
 */
object DataCompletenessEvaluator {

    fun evaluate(
        preview: ImportPreviewResult,
        existingCourses: List<CourseEntity>,
        existingImportedSessions: List<CourseSessionEntity>,
        diff: ScheduleDiffResult
    ): DataCompletenessAssessment {
        val reasons = ArrayList<String>()

        if (preview.candidates.isEmpty()) {
            reasons.add("未解析到有效课程数据，已禁止自动删除现有课程")
            return DataCompletenessAssessment(
                status = CompletenessStatus.EMPTY_OR_INVALID,
                allowAutoDelete = false,
                allowDestructiveDelete = false,
                reasons = reasons
            )
        }

        if (preview.warnings.isNotEmpty()) {
            reasons.add("解析过程存在 ${preview.warnings.size} 条告警，无法确认数据完整性，已禁止自动删除现有课程")
        }

        if (existingImportedSessions.isNotEmpty() && diff.removedCount > 0) {
            // 1. Absolute & proportional removal threshold (stricter than 50%: >= 25% or >= 3 sessions)
            if (diff.removedCount >= 3 ||
                (existingImportedSessions.size >= 4 && diff.removedCount * 4 >= existingImportedSessions.size)
            ) {
                reasons.add(
                    "本次同步将移除 ${diff.removedCount}/${existingImportedSessions.size} 条已导入排课，疑似接口返回不完整"
                )
            }

            // 2. Distinct course count drop check (>= 25% distinct courses missing)
            val courseMap = existingCourses.associateBy { it.id }
            val existingDistinctCourses = existingImportedSessions
                .mapNotNull { courseMap[it.courseId]?.name?.let { n -> ScheduleFieldNormalizer.canonicalKeyPart(n) } }
                .toSet()
            val incomingDistinctCourses = preview.candidates
                .map { ScheduleFieldNormalizer.canonicalKeyPart(it.name) }
                .toSet()
            if (existingDistinctCourses.size >= 3) {
                val missingCourses = existingDistinctCourses.count { it !in incomingDistinctCourses }
                if (missingCourses * 4 >= existingDistinctCourses.size) {
                    reasons.add("有 $missingCourses 门原有课程未出现在本次返回中，疑似部分数据缺失")
                }
            }

            // 3. Active weekday disappearance check (a weekday that had >= 2 sessions suddenly has 0)
            val existingByDay = existingImportedSessions.groupingBy { it.dayOfWeek }.eachCount()
            val incomingDays = preview.candidates.map { it.dayOfWeek }.toSet()
            val wipedDays = existingByDay.filter { (day, count) -> count >= 2 && day !in incomingDays }.keys
            if (wipedDays.isNotEmpty()) {
                reasons.add("原有课程较多的星期（周${wipedDays.sorted().joinToString("、")}）在本次结果中完全为空，疑似数据被截断")
            }

            // 4. Week coverage collapse check
            val existingMaxWeek = existingImportedSessions.maxOfOrNull { WeekMaskUtils.maxWeekIn(it.weekMask) } ?: 0
            val incomingMaxWeek = preview.candidates.maxOfOrNull { WeekMaskUtils.maxWeekIn(it.weekMask) } ?: 0
            if (existingMaxWeek >= 12 && incomingMaxWeek in 1..(existingMaxWeek / 2)) {
                reasons.add("同步结果最大周次从第 $existingMaxWeek 周骤降至第 $incomingMaxWeek 周，疑似仅返回部分周次")
            }
        }

        // 5. Actual teaching-week occurrence level completeness detection (catches partial-week truncation even when session count is unchanged!)
        var significantWeekShrinkCount = 0
        if (existingImportedSessions.isNotEmpty()) {
            val existingTotalOccurrences = existingImportedSessions.sumOf { java.lang.Long.bitCount(it.weekMask) }
            val incomingTotalOccurrences = preview.candidates.sumOf { java.lang.Long.bitCount(it.weekMask) }
            if (existingTotalOccurrences >= 16 && incomingTotalOccurrences * 4 <= existingTotalOccurrences * 3) {
                reasons.add(
                    "总教学周课次由 $existingTotalOccurrences 次骤降至 $incomingTotalOccurrences 次（降幅超 25%），疑似接口仅返回部分周次"
                )
            }

            // Check per-teaching-week coverage: a previously busy week (>= 3 classes) dropping to 0 classes
            val maxWeekToCheck = maxOf(
                existingImportedSessions.maxOfOrNull { WeekMaskUtils.maxWeekIn(it.weekMask) } ?: 0,
                preview.candidates.maxOfOrNull { WeekMaskUtils.maxWeekIn(it.weekMask) } ?: 0
            ).coerceAtMost(WeekMaskUtils.MAX_WEEK)
            val wipedTeachingWeeks = ArrayList<Int>()
            for (w in 1..maxWeekToCheck) {
                val prevCount = existingImportedSessions.count { WeekMaskUtils.hasWeek(it.weekMask, w) }
                if (prevCount >= 3) {
                    val nextCount = preview.candidates.count { WeekMaskUtils.hasWeek(it.weekMask, w) }
                    if (nextCount == 0) {
                        wipedTeachingWeeks.add(w)
                    }
                }
            }
            if (wipedTeachingWeeks.isNotEmpty()) {
                val label = wipedTeachingWeeks.take(4).joinToString("、")
                reasons.add("第 $label 周原有较多课程但本次同步完全为空，疑似按周次截断")
            }

            // Check individual matched sessions losing >= 50% of their teaching weeks (at least 2 weeks lost)
            for (upd in diff.updated) {
                val oldCnt = java.lang.Long.bitCount(upd.existing.session.weekMask)
                val newCnt = java.lang.Long.bitCount(upd.incoming.weekMask)
                if (oldCnt >= 4 && newCnt < oldCnt && (oldCnt - newCnt) >= 2 && newCnt * 2 <= oldCnt) {
                    significantWeekShrinkCount++
                }
            }
            if (significantWeekShrinkCount >= 2) {
                reasons.add("有 $significantWeekShrinkCount 条排课的教学周次缩减过半，疑似接口周次数据不完整")
            }
        }

        if (reasons.isNotEmpty()) {
            return DataCompletenessAssessment(
                status = CompletenessStatus.SUSPECT_INCOMPLETE,
                allowAutoDelete = false,
                allowDestructiveDelete = false,
                reasons = reasons
            )
        }

        // Even when only 1-2 sessions are missing or 1 session shrank >= 50% of its weeks, JWXT responses
        // do not include a server-side completeness proof: NEVER auto-delete without user confirmation.
        if (existingImportedSessions.isNotEmpty() && (diff.removedCount > 0 || significantWeekShrinkCount > 0)) {
            val confirmReasons = ArrayList<String>()
            if (diff.removedCount > 0) {
                confirmReasons.add("本次同步缺少 ${diff.removedCount} 条原有已导入排课，由于无法仅凭数量确认完整性，需您核对后确认是否移除")
            }
            if (significantWeekShrinkCount > 0) {
                confirmReasons.add("本次同步有 $significantWeekShrinkCount 条排课的教学周次大幅减少，请核对周次变更是否完整")
            }
            return DataCompletenessAssessment(
                status = CompletenessStatus.REQUIRES_REMOVAL_CONFIRMATION,
                allowAutoDelete = false,
                allowDestructiveDelete = true,
                reasons = confirmReasons
            )
        }

        return DataCompletenessAssessment(
            status = CompletenessStatus.COMPLETE,
            allowAutoDelete = true,
            allowDestructiveDelete = true,
            reasons = emptyList()
        )
    }
}
