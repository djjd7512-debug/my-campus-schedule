package com.personal.campus.schedule.ui.importer

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.personal.campus.schedule.ScheduleApplication
import com.personal.campus.schedule.data.auth.NativeAuthStateMachine
import com.personal.campus.schedule.data.importer.ConflictResolutionPolicy
import com.personal.campus.schedule.data.importer.JwxtExcelDownloader
import com.personal.campus.schedule.data.importer.JwxtSyncStateMachine
import com.personal.campus.schedule.data.importer.RemovedCourseConflictPolicy
import com.personal.campus.schedule.data.importer.ScheduleImporter
import com.personal.campus.schedule.data.importer.SessionExpiredException
import com.personal.campus.schedule.data.importer.SyncConfirmationDecision
import com.personal.campus.schedule.data.importer.SyncDiagnosticLog
import com.personal.campus.schedule.data.repository.ImportCommitSummary
import com.personal.campus.schedule.domain.model.ImportMode
import com.personal.campus.schedule.domain.model.ImportPreviewResult
import com.personal.campus.schedule.reminder.ReminderScheduler
import com.personal.campus.schedule.util.DateTimeUtils
import com.personal.campus.schedule.widget.WidgetUpdateHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

data class ImportUiState(
    val isParsing: Boolean = false,
    val isCommitting: Boolean = false,
    val preview: ImportPreviewResult? = null,
    val confirmationDecision: SyncConfirmationDecision? = null,
    val importMode: ImportMode = ImportMode.MERGE_SKIP_DUPLICATES,
    val conflictPolicy: ConflictResolutionPolicy = ConflictResolutionPolicy.KEEP_LOCAL_OVERRIDES,
    val removedConflictPolicy: RemovedCourseConflictPolicy = RemovedCourseConflictPolicy.UNDECIDED,
    val targetSemesterId: Long? = null,
    val isNewSemesterTarget: Boolean = false,
    val setNewSemesterAsReminder: Boolean = true,
    val applyDetectedSemesterMeta: Boolean = true,
    val applyDetectedTimeSlots: Boolean = true,
    val userCustomizedStartDate: Boolean = false,
    val userCustomizedTimeSlots: Boolean = false,
    val confirmedStartDateIso: String = "",
    val startDateManuallyPickedInPreview: Boolean = false,
    val errorMessage: String? = null,
    val requiresRelogin: Boolean = false,
    val commitSummary: ImportCommitSummary? = null,
    val autoSyncCompletedMessage: String? = null,
    // V1.4.0 Native SMS auth opt-in account remember (default OFF) & persistent SMS cooldown
    val rememberAuthAccount: Boolean = false,
    val savedAuthAccount: String = "",
    val smsCooldownUntilEpochMs: Long = 0L
)

class ImportViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as ScheduleApplication
    private val repository = app.repository

    val diagnosticLog = SyncDiagnosticLog()
    private val onlineImportInFlight = AtomicBoolean(false)
    private val commitInFlight = AtomicBoolean(false)
    @Volatile
    private var l2EnrichedCalendar: Pair<String, String>? = null

    private val _uiState = MutableStateFlow(ImportUiState())
    val uiState: StateFlow<ImportUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val semester = repository.ensureInitialized()
            _uiState.update {
                if (it.confirmedStartDateIso.isBlank()) {
                    it.copy(confirmedStartDateIso = semester.startDate)
                } else {
                    it
                }
            }
        }
        viewModelScope.launch {
            app.preferences.settingsFlow.collect { settings ->
                _uiState.update { state ->
                    state.copy(
                        rememberAuthAccount = settings.rememberAuthAccount,
                        savedAuthAccount = if (settings.rememberAuthAccount) settings.savedAuthAccount else "",
                        smsCooldownUntilEpochMs = maxOf(state.smsCooldownUntilEpochMs, settings.smsCooldownUntilEpochMs)
                    )
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        JwxtExcelDownloader.cleanupTempDir(app.cacheDir)
    }

    fun startNewSyncDiagnostics() {
        onlineImportInFlight.set(false)
        l2EnrichedCalendar = null
        diagnosticLog.clear()
        diagnosticLog.record("SYNC", "开始新的教务认证与在线同步诊断会话 (V1.4 原生认证 + L1-JSON)")
        _uiState.update {
            it.copy(
                errorMessage = null,
                requiresRelogin = false,
                autoSyncCompletedMessage = null,
                confirmationDecision = null,
                startDateManuallyPickedInPreview = false
            )
        }
    }

    /**
     * Toggles opt-in remembering of student ID / mobile number ONLY (default OFF).
     * Disabling immediately wipes any stored account from DataStore.
     */
    fun setRememberAuthAccount(remember: Boolean, currentAccount: String = "") {
        val cleaned = if (remember) currentAccount.filter { it.isDigit() }.take(12) else ""
        _uiState.update {
            it.copy(
                rememberAuthAccount = remember,
                savedAuthAccount = if (remember && cleaned.isNotEmpty()) cleaned else if (remember) it.savedAuthAccount else ""
            )
        }
        viewModelScope.launch {
            app.preferences.setRememberAuthAccount(remember, cleaned)
        }
    }

    fun persistAccountIfRemembered(normalizedAccount: String) {
        if (!_uiState.value.rememberAuthAccount) return
        val cleaned = normalizedAccount.filter { it.isDigit() }.take(12)
        if (cleaned.isEmpty()) return
        _uiState.update { it.copy(savedAuthAccount = cleaned) }
        viewModelScope.launch {
            app.preferences.setRememberAuthAccount(true, cleaned)
        }
    }

    /**
     * Persists SMS cooldown deadline monotonically to DataStore so screen rebuilds or app
     * restarts can NEVER reset an active cooldown or bypass server rate limits.
     */
    fun recordSmsCooldown(seconds: Int) {
        val nextUntil = NativeAuthStateMachine.computeNextCooldownUntilEpochMs(
            existingCooldownUntilMs = _uiState.value.smsCooldownUntilEpochMs,
            nowEpochMs = System.currentTimeMillis(),
            requestedSeconds = seconds
        )
        _uiState.update { it.copy(smsCooldownUntilEpochMs = nextUntil) }
        viewModelScope.launch {
            app.preferences.updateSmsCooldownUntil(nextUntil)
        }
    }

    fun recordL2CalendarMetaEnrichment(xnxq: String, zclistJson: String) {
        if (xnxq.isNotBlank() && zclistJson.trim().startsWith("{")) {
            l2EnrichedCalendar = xnxq to zclistJson
            diagnosticLog.record("META", "L2 伴随获取校历元信息完成 (xnxq=$xnxq, len=${zclistJson.length}B)")
        }
    }

    fun logDiag(category: String, message: String) {
        diagnosticLog.record(category, message)
    }

    fun logUrlDiag(category: String, action: String, url: String?, extra: String = "") {
        diagnosticLog.recordUrlEvent(category, action, url, extra)
    }

    fun parseUri(uri: Uri) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isParsing = true,
                    errorMessage = null,
                    requiresRelogin = false,
                    preview = null,
                    confirmationDecision = null,
                    commitSummary = null
                )
            }
            try {
                val fileName = resolveDisplayName(uri)
                val rawPreview = withContext(Dispatchers.IO) {
                    app.contentResolver.openInputStream(uri)?.use { stream ->
                        ScheduleImporter.parseStream(stream, fileName)
                    } ?: throw IllegalStateException("无法打开所选文件流")
                }
                finalizeOnlineParsedPreview(rawPreview, allowAutoCommit = false)
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isParsing = false,
                        preview = null,
                        errorMessage = t.message ?: "解析 Excel 失败，请检查文件格式是否为教务系统导出的课表"
                    )
                }
            }
        }
    }

    fun handleOnlineExcelHttp(
        url: String,
        cookieProvider: (String) -> String?,
        userAgent: String?,
        referer: String?,
        contentDisposition: String?,
        mimeType: String?,
        allowAutoCommit: Boolean
    ) {
        if (!onlineImportInFlight.compareAndSet(false, true)) {
            diagnosticLog.record("GUARD", "检测到重复的 HTTP 下载导入请求，已自动忽略")
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isParsing = true,
                    errorMessage = null,
                    requiresRelogin = false,
                    preview = null,
                    confirmationDecision = null
                )
            }
            try {
                val rawPreview = withContext(Dispatchers.IO) {
                    JwxtExcelDownloader.downloadAndParseFromHttp(
                        url = url,
                        cookieProvider = cookieProvider,
                        userAgent = userAgent,
                        referer = referer,
                        contentDisposition = contentDisposition,
                        mimeType = mimeType,
                        cacheDir = app.cacheDir
                    )
                }
                diagnosticLog.record("PARSE", "HTTP 下载 Excel 解析完成：${rawPreview.candidates.size} 条，warnings=${rawPreview.warnings.size}")
                val enriched = enrichPreviewWithCalendarMeta(
                    rawPreview = rawPreview.copy(syncSourceTag = "L2_AUTO_EXCEL"),
                    calendarPair = l2EnrichedCalendar
                )
                finalizeOnlineParsedPreview(enriched, allowAutoCommit = allowAutoCommit)
            } catch (e: SessionExpiredException) {
                diagnosticLog.record("AUTH", "下载检测到会话过期：${e.message}")
                _uiState.update {
                    it.copy(
                        isParsing = false,
                        preview = null,
                        requiresRelogin = true,
                        errorMessage = e.message ?: "登录已过期，请重新登录"
                    )
                }
            } catch (t: Throwable) {
                diagnosticLog.record("ERR", "HTTP 下载解析异常：${t.message}")
                _uiState.update {
                    it.copy(
                        isParsing = false,
                        preview = null,
                        errorMessage = "下载或解析失败（现有课表未受影响）：${t.message ?: "未知错误"}"
                    )
                }
            } finally {
                onlineImportInFlight.set(false)
            }
        }
    }

    fun handleOnlineExcelBlob(
        dataUrl: String,
        suggestedFileName: String,
        allowAutoCommit: Boolean
    ) {
        if (!onlineImportInFlight.compareAndSet(false, true)) {
            diagnosticLog.record("GUARD", "检测到重复的同源二进制导出请求，已自动忽略")
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isParsing = true,
                    errorMessage = null,
                    requiresRelogin = false,
                    preview = null,
                    confirmationDecision = null
                )
            }
            try {
                val rawPreview = withContext(Dispatchers.IO) {
                    JwxtExcelDownloader.parseFromBlobDataUrl(
                        dataUrl = dataUrl,
                        suggestedFileName = suggestedFileName,
                        cacheDir = app.cacheDir
                    )
                }
                diagnosticLog.record("PARSE", "WebView 同源导出 Excel 解析完成：${rawPreview.candidates.size} 条，warnings=${rawPreview.warnings.size}")
                val enriched = enrichPreviewWithCalendarMeta(
                    rawPreview = rawPreview.copy(syncSourceTag = "L2_AUTO_EXCEL"),
                    calendarPair = l2EnrichedCalendar
                )
                finalizeOnlineParsedPreview(enriched, allowAutoCommit = allowAutoCommit)
            } catch (e: SessionExpiredException) {
                diagnosticLog.record("AUTH", "同源导出返回登录页：${e.message}")
                _uiState.update {
                    it.copy(
                        isParsing = false,
                        preview = null,
                        requiresRelogin = true,
                        errorMessage = e.message ?: "登录已过期，请重新登录"
                    )
                }
            } catch (t: Throwable) {
                diagnosticLog.record("ERR", "同源导出解析异常：${t.message}")
                _uiState.update {
                    it.copy(
                        isParsing = false,
                        preview = null,
                        errorMessage = "导出文件解析失败（现有课表未受影响）：${t.message ?: "未知错误"}"
                    )
                }
            } finally {
                onlineImportInFlight.set(false)
            }
        }
    }

    fun handleOnlineApiSyncPayload(
        xnxq: String,
        zclistJson: String,
        kbJson: String,
        allowAutoCommit: Boolean,
        usedPath: String = "",
        onDegradeToL2: ((reason: String) -> Unit)? = null
    ) {
        if (!onlineImportInFlight.compareAndSet(false, true)) {
            diagnosticLog.record("GUARD", "检测到重复的同源接口导入请求，已自动忽略")
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isParsing = true,
                    errorMessage = null,
                    requiresRelogin = false,
                    preview = null,
                    confirmationDecision = null
                )
            }
            try {
                val parsedWithMeta = withContext(Dispatchers.Default) {
                    val parsed = JwxtSyncStateMachine.parseSdpkkbListJson(
                        json = kbJson,
                        xnxq = xnxq,
                        fileNameLabel = "教务 JSON 同步 ($xnxq)",
                        syncSourceTag = "L1_JSON_API"
                    )
                    enrichPreviewWithCalendarMeta(
                        rawPreview = parsed,
                        calendarPair = if (zclistJson.isNotBlank()) xnxq to zclistJson else null
                    )
                }

                // Preserve valid calendar metadata even if course list degrades to L2 Excel
                if (zclistJson.isNotBlank() && xnxq.isNotBlank()) {
                    recordL2CalendarMetaEnrichment(xnxq, zclistJson)
                }

                // If L1 returned empty courses while L2 degradation callback is supplied, degrade automatically to L2 Excel!
                if (parsedWithMeta.candidates.isEmpty() && onDegradeToL2 != null) {
                    diagnosticLog.record("L1->L2", "L1 JSON 解析得到 0 条课程（path=$usedPath），自动降级至 L2 润乾 Excel 导出")
                    _uiState.update { it.copy(isParsing = false, errorMessage = null) }
                    onlineImportInFlight.set(false)
                    onDegradeToL2("JSON 接口未返回有效课程数据")
                    return@launch
                }

                diagnosticLog.record(
                    "PARSE",
                    "L1 JSON 同步解析完成 (path=$usedPath)：${parsedWithMeta.candidates.size} 条，开学日=${parsedWithMeta.detectedStartDateIso ?: "保留本地"}，作息=${parsedWithMeta.detectedTimeSlots.size} 节，warnings=${parsedWithMeta.warnings.size}"
                )
                finalizeOnlineParsedPreview(parsedWithMeta, allowAutoCommit = allowAutoCommit)
            } catch (e: SessionExpiredException) {
                diagnosticLog.record("AUTH", "L1 课表接口返回会话过期：${e.message}")
                _uiState.update {
                    it.copy(
                        isParsing = false,
                        preview = null,
                        requiresRelogin = true,
                        errorMessage = e.message ?: "教务会话已过期，请重新登录"
                    )
                }
            } catch (t: Throwable) {
                diagnosticLog.record("ERR", "L1 同源课表接口解析异常：${t.message}")
                if (onDegradeToL2 != null) {
                    if (zclistJson.isNotBlank() && xnxq.isNotBlank()) {
                        recordL2CalendarMetaEnrichment(xnxq, zclistJson)
                    }
                    _uiState.update { it.copy(isParsing = false, errorMessage = null) }
                    onlineImportInFlight.set(false)
                    onDegradeToL2(t.message ?: "JSON 接口解析异常")
                } else {
                    _uiState.update {
                        it.copy(
                            isParsing = false,
                            preview = null,
                            errorMessage = "解析教务课表失败（现有课表未受影响）：${t.message ?: "未知错误"}"
                        )
                    }
                }
            } finally {
                onlineImportInFlight.set(false)
            }
        }
    }

    private fun enrichPreviewWithCalendarMeta(
        rawPreview: ImportPreviewResult,
        calendarPair: Pair<String, String>?
    ): ImportPreviewResult {
        if (calendarPair == null || calendarPair.second.isBlank()) return rawPreview
        val (xnxq, zclistJson) = calendarPair
        val rawCal = JwxtSyncStateMachine.parseZclistResponse(zclistJson) ?: return rawPreview
        val validated = JwxtSyncStateMachine.validateCalendarInfo(
            cal = rawCal,
            expectedXnxq = xnxq.ifBlank { rawPreview.detectedSemesterName },
            parsedCourseMaxWeek = rawPreview.detectedMaxWeek
        )
        val mergedWarnings = (rawPreview.warnings + validated.warnings).distinct()
        return rawPreview.copy(
            detectedStartDateIso = validated.startDateIso ?: rawPreview.detectedStartDateIso,
            detectedMaxWeek = validated.totalWeeks ?: rawPreview.detectedMaxWeek,
            detectedTimeSlots = if (validated.timeSlots.isNotEmpty()) validated.timeSlots else rawPreview.detectedTimeSlots,
            warnings = mergedWarnings
        )
    }

    private suspend fun finalizeOnlineParsedPreview(
        rawPreview: ImportPreviewResult,
        allowAutoCommit: Boolean
    ) {
        val viewingSemester = repository.ensureInitialized()
        val settings = app.preferences.getSnapshot()
        if (!settings.migratedSemesterCustomFlagsV15) {
            repository.migrateLegacyCustomizationFlagsIfNeeded(
                legacyStartDate = settings.userCustomizedStartDate,
                legacyTimeSlots = settings.userCustomizedTimeSlots
            )
            app.preferences.markMigratedSemesterCustomFlagsV15()
        }

        val detectedCode = JwxtSyncStateMachine.normalizeSemesterKey(rawPreview.detectedSemesterName)
            ?.takeIf { Regex("""^\d{4}-\d{4}-[12]$""").matches(it) }
        val matchedByCode = if (detectedCode != null) {
            repository.findSemesterByOfficialCodeOrName(rawPreview.detectedSemesterName)
        } else {
            null
        }
        val isNewSemesterTarget = detectedCode != null && matchedByCode == null
        val targetSemester = if (isNewSemesterTarget) null else (matchedByCode ?: viewingSemester)

        val annotated = if (targetSemester != null) {
            repository.annotateDuplicates(targetSemester.id, rawPreview)
        } else {
            rawPreview.copy(duplicateCount = 0)
        }

        val courses = targetSemester?.let { repository.getCoursesSnapshot(it.id) }.orEmpty()
        val sessions = targetSemester?.let { repository.getSessionsSnapshot(it.id) }.orEmpty()
        val overrides = targetSemester?.let { repository.getOverridesSnapshot(it.id) }.orEmpty()
        val currentSlots = targetSemester?.let { repository.getTimeSlotsSnapshot(it.id) }.orEmpty()

        val perSemesterCustomStart = targetSemester?.userCustomizedStartDate ?: false
        val perSemesterCustomSlots = targetSemester != null && (
            targetSemester.userCustomizedTimeSlots ||
                JwxtSyncStateMachine.hasCustomizedTimeSlotsComparedToDefault(currentSlots)
            )

        val rawDecision = JwxtSyncStateMachine.evaluateSyncConfirmation(
            preview = annotated,
            existingCourses = courses,
            existingSessions = sessions,
            existingOverrides = overrides,
            currentSemesterName = targetSemester?.name ?: viewingSemester.name,
            currentStartDateIso = targetSemester?.startDate,
            currentTimeSlots = currentSlots,
            userCustomizedStartDate = perSemesterCustomStart,
            userCustomizedTimeSlots = perSemesterCustomSlots
        )

        val decision = if (isNewSemesterTarget) {
            val newSemReasons = ArrayList<String>()
            newSemReasons.add(
                "检测到新学期「${annotated.detectedSemesterName}」，将自动建立独立学期记录，不会覆盖或修改现有学期课表"
            )
            if (annotated.candidates.isEmpty()) {
                newSemReasons.add("该新学期当前尚无已发布课程，确认后将建立空学期（原有学期数据保持完整）")
            }
            for (r in rawDecision.reasons) {
                if (!r.contains("首次同步") && !r.contains("学期变更") && !r.contains("未解析到有效课程")) {
                    newSemReasons.add(r)
                }
            }
            rawDecision.copy(
                requiresConfirmation = true,
                reasons = newSemReasons,
                semesterChanged = true,
                isNewSemesterTarget = true
            )
        } else {
            rawDecision
        }

        val resolvedStartDate = when {
            isNewSemesterTarget -> annotated.detectedStartDateIso?.takeIf { it.isNotBlank() }
                ?: JwxtSyncStateMachine.defaultStartDateForSemesterCode(detectedCode)
            perSemesterCustomStart -> targetSemester!!.startDate
            else -> annotated.detectedStartDateIso?.takeIf { it.isNotBlank() } ?: targetSemester!!.startDate
        }
        val shouldApplySlotsByDefault = !perSemesterCustomSlots && annotated.detectedTimeSlots.isNotEmpty()

        if (allowAutoCommit &&
            !decision.requiresConfirmation &&
            !isNewSemesterTarget &&
            decision.allowAutoDelete &&
            annotated.candidates.isNotEmpty() &&
            targetSemester != null
        ) {
            val summary = repository.commitImport(
                semesterId = targetSemester.id,
                preview = annotated,
                mode = ImportMode.REPLACE_IMPORTED_KEEP_MANUAL,
                applyDetectedSemesterMeta = true,
                confirmedStartDateIso = resolvedStartDate,
                applyDetectedTimeSlots = shouldApplySlotsByDefault,
                detectedTimeSlots = annotated.detectedTimeSlots,
                conflictPolicy = ConflictResolutionPolicy.KEEP_LOCAL_OVERRIDES,
                allowDestructiveDelete = false,
                removedConflictPolicy = RemovedCourseConflictPolicy.UNDECIDED,
                createNewSemesterIfDifferent = true,
                switchViewingToTargetSemester = true,
                setTargetAsCurrentReminder = false
            )
            JwxtExcelDownloader.cleanupTempDir(app.cacheDir)
            WidgetUpdateHelper.refreshAllWidgets(app)
            ReminderScheduler.rescheduleAllAsync(app, triggerAutoCalendarSync = true)
            val channelLabel = if (annotated.syncSourceTag == "L1_JSON_API") "JSON 接口同步" else "Excel 导出同步"
            val metaNote = buildString {
                if (annotated.detectedStartDateIso != null && !perSemesterCustomStart) {
                    append(" · 已同步开学日")
                }
                if (shouldApplySlotsByDefault) {
                    append("与 ${annotated.detectedTimeSlots.size} 节作息")
                }
            }
            val msg = buildString {
                append("$channelLabel 完成（${summary.targetSemesterName}）：")
                append("新增 ${summary.insertedCount} 条")
                if (summary.updatedCount > 0) append("，更新 ${summary.updatedCount} 条")
                append("，保持 ${summary.unchangedCount} 条不变")
                append(metaNote)
            }
            diagnosticLog.record("SYNC", "无冲突自动提交完成 (source=${annotated.syncSourceTag}, sem=${summary.targetSemesterName})：$msg")
            _uiState.update {
                it.copy(
                    isParsing = false,
                    preview = null,
                    confirmationDecision = decision,
                    commitSummary = summary,
                    autoSyncCompletedMessage = msg
                )
            }
        } else {
            diagnosticLog.record("SYNC", "需要用户确认后再提交 (source=${annotated.syncSourceTag}, newSem=$isNewSemesterTarget)：reasons=${decision.reasons.joinToString("; ")}")
            _uiState.update {
                it.copy(
                    isParsing = false,
                    preview = annotated,
                    confirmationDecision = decision,
                    targetSemesterId = targetSemester?.id,
                    isNewSemesterTarget = isNewSemesterTarget,
                    setNewSemesterAsReminder = isNewSemesterTarget,
                    importMode = when {
                        isNewSemesterTarget -> ImportMode.REPLACE_IMPORTED_KEEP_MANUAL
                        !decision.allowDestructiveDelete -> ImportMode.MERGE_SKIP_DUPLICATES
                        decision.removedCount > 0 -> ImportMode.REPLACE_IMPORTED_KEEP_MANUAL
                        else -> it.importMode
                    },
                    conflictPolicy = ConflictResolutionPolicy.KEEP_LOCAL_OVERRIDES,
                    removedConflictPolicy = RemovedCourseConflictPolicy.UNDECIDED,
                    confirmedStartDateIso = resolvedStartDate,
                    applyDetectedTimeSlots = shouldApplySlotsByDefault,
                    userCustomizedStartDate = perSemesterCustomStart,
                    userCustomizedTimeSlots = perSemesterCustomSlots,
                    startDateManuallyPickedInPreview = false,
                    errorMessage = if (annotated.candidates.isEmpty() && !isNewSemesterTarget && annotated.warnings.isNotEmpty()) {
                        annotated.warnings.first()
                    } else {
                        null
                    }
                )
            }
        }
    }

    fun consumeAutoSyncMessage() {
        _uiState.update { it.copy(autoSyncCompletedMessage = null) }
    }

    fun selectImportMode(mode: ImportMode) {
        _uiState.update { it.copy(importMode = mode) }
    }

    fun selectConflictPolicy(policy: ConflictResolutionPolicy) {
        _uiState.update { it.copy(conflictPolicy = policy) }
    }

    fun selectRemovedConflictPolicy(policy: RemovedCourseConflictPolicy) {
        _uiState.update { it.copy(removedConflictPolicy = policy) }
    }

    fun setNewSemesterAsReminder(enabled: Boolean) {
        _uiState.update { it.copy(setNewSemesterAsReminder = enabled) }
    }

    fun setApplyDetectedSemesterMeta(enabled: Boolean) {
        _uiState.update { it.copy(applyDetectedSemesterMeta = enabled) }
    }

    fun setApplyDetectedTimeSlots(enabled: Boolean) {
        _uiState.update { it.copy(applyDetectedTimeSlots = enabled) }
    }

    fun setConfirmedStartDate(isoDate: String, adoptedOfficial: Boolean = false) {
        val aligned = DateTimeUtils.parseDate(isoDate)
            ?.let { DateTimeUtils.formatDate(DateTimeUtils.mondayOf(it)) }
            ?: isoDate
        _uiState.update {
            it.copy(
                confirmedStartDateIso = aligned,
                startDateManuallyPickedInPreview = !adoptedOfficial
            )
        }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null, requiresRelogin = false) }
    }

    fun cancelPreview() {
        JwxtExcelDownloader.cleanupTempDir(app.cacheDir)
        _uiState.update {
            it.copy(
                preview = null,
                confirmationDecision = null,
                errorMessage = null,
                requiresRelogin = false,
                commitSummary = null
            )
        }
    }

    fun confirmImport(onSuccess: (summaryText: String) -> Unit = {}) {
        val snapshotState = _uiState.value
        val currentPreview = snapshotState.preview ?: return
        if (currentPreview.candidates.isEmpty() && !snapshotState.isNewSemesterTarget) return
        val needsRemovedDecision = snapshotState.importMode == ImportMode.REPLACE_IMPORTED_KEEP_MANUAL &&
            snapshotState.confirmationDecision?.allowDestructiveDelete == true &&
            snapshotState.confirmationDecision.hasRemovedOverrideConflicts &&
            snapshotState.removedConflictPolicy == RemovedCourseConflictPolicy.UNDECIDED
        if (needsRemovedDecision) {
            _uiState.update { it.copy(errorMessage = "请先为「官方已取消但有本地调课」的课程选择保留或接受取消") }
            return
        }
        if (!commitInFlight.compareAndSet(false, true)) return

        viewModelScope.launch {
            _uiState.update { it.copy(isCommitting = true, errorMessage = null) }
            try {
                val fallbackSemester = repository.ensureInitialized()
                val shouldApplySlots = snapshotState.applyDetectedTimeSlots && currentPreview.detectedTimeSlots.isNotEmpty()
                val summary = repository.commitImport(
                    semesterId = snapshotState.targetSemesterId ?: fallbackSemester.id,
                    preview = currentPreview,
                    mode = snapshotState.importMode,
                    applyDetectedSemesterMeta = snapshotState.applyDetectedSemesterMeta,
                    confirmedStartDateIso = snapshotState.confirmedStartDateIso.takeIf { it.isNotBlank() },
                    applyDetectedTimeSlots = shouldApplySlots,
                    detectedTimeSlots = currentPreview.detectedTimeSlots,
                    conflictPolicy = snapshotState.conflictPolicy,
                    allowDestructiveDelete = snapshotState.confirmationDecision?.allowDestructiveDelete ?: true,
                    removedConflictPolicy = snapshotState.removedConflictPolicy,
                    createNewSemesterIfDifferent = true,
                    switchViewingToTargetSemester = true,
                    setTargetAsCurrentReminder = snapshotState.isNewSemesterTarget && snapshotState.setNewSemesterAsReminder
                )
                val targetSemId = summary.targetSemesterId.takeIf { it > 0L } ?: fallbackSemester.id
                if (snapshotState.startDateManuallyPickedInPreview) {
                    repository.setSemesterCustomizationFlags(targetSemId, userCustomizedStartDate = true)
                } else if (currentPreview.detectedStartDateIso != null &&
                    snapshotState.confirmedStartDateIso == currentPreview.detectedStartDateIso
                ) {
                    repository.setSemesterCustomizationFlags(targetSemId, userCustomizedStartDate = false)
                }
                if (shouldApplySlots) {
                    repository.setSemesterCustomizationFlags(targetSemId, userCustomizedTimeSlots = false)
                }
                JwxtExcelDownloader.cleanupTempDir(app.cacheDir)
                WidgetUpdateHelper.refreshAllWidgets(app)
                ReminderScheduler.rescheduleAllAsync(app, triggerAutoCalendarSync = true)
                val msg = buildString {
                    if (summary.createdNewSemester) {
                        append("已新建独立学期「${summary.targetSemesterName}」：")
                    } else {
                        append("导入成功（${summary.targetSemesterName}）：")
                    }
                    append("新增 ${summary.insertedCount} 条")
                    if (summary.updatedCount > 0) append("，更新 ${summary.updatedCount} 条")
                    if (summary.removedCount > 0) append("，移除 ${summary.removedCount} 条")
                    if (summary.unchangedCount > 0) append("，不变 ${summary.unchangedCount} 条")
                    if (summary.preservedOverrideCount > 0) append("（已保护 ${summary.preservedOverrideCount} 条调课记录）")
                    if (shouldApplySlots) append("，已同步 ${currentPreview.detectedTimeSlots.size} 节作息")
                }
                _uiState.update {
                    it.copy(
                        isCommitting = false,
                        commitSummary = summary,
                        preview = null,
                        confirmationDecision = null,
                        isNewSemesterTarget = false,
                        targetSemesterId = null
                    )
                }
                onSuccess(msg)
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isCommitting = false,
                        errorMessage = "导入提交失败，现有课表未受影响：${t.message ?: "未知错误"}"
                    )
                }
            } finally {
                commitInFlight.set(false)
            }
        }
    }

    private fun resolveDisplayName(uri: Uri): String {
        val cursor = app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        cursor?.use {
            if (it.moveToFirst()) {
                val idx = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val name = it.getString(idx)
                    if (!name.isNullOrBlank()) return name
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "schedule.xlsx"
    }
}
