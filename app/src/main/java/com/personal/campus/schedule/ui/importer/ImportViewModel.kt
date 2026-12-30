package com.personal.campus.schedule.ui.importer

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.personal.campus.schedule.ScheduleApplication
import com.personal.campus.schedule.data.importer.JwxtExcelDownloader
import com.personal.campus.schedule.data.importer.JwxtSyncStateMachine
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
    val applyDetectedSemesterMeta: Boolean = true,
    val confirmedStartDateIso: String = "",
    val errorMessage: String? = null,
    val requiresRelogin: Boolean = false,
    val commitSummary: ImportCommitSummary? = null,
    val autoSyncCompletedMessage: String? = null
)

class ImportViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as ScheduleApplication
    private val repository = app.repository

    val diagnosticLog = SyncDiagnosticLog()
    private val onlineImportInFlight = AtomicBoolean(false)
    private val commitInFlight = AtomicBoolean(false)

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
    }

    override fun onCleared() {
        super.onCleared()
        JwxtExcelDownloader.cleanupTempDir(app.cacheDir)
    }

    fun startNewSyncDiagnostics() {
        onlineImportInFlight.set(false)
        diagnosticLog.clear()
        diagnosticLog.record("SYNC", "开始新的教务在线同步诊断会话")
        _uiState.update {
            it.copy(
                errorMessage = null,
                requiresRelogin = false,
                autoSyncCompletedMessage = null,
                confirmationDecision = null
            )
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
                val semester = repository.ensureInitialized()
                val rawPreview = withContext(Dispatchers.IO) {
                    app.contentResolver.openInputStream(uri)?.use { stream ->
                        ScheduleImporter.parseStream(stream, fileName)
                    } ?: throw IllegalStateException("无法打开所选文件流")
                }
                val annotated = repository.annotateDuplicates(semester.id, rawPreview)
                _uiState.update {
                    it.copy(
                        isParsing = false,
                        preview = annotated,
                        confirmedStartDateIso = semester.startDate,
                        errorMessage = if (annotated.candidates.isEmpty() && annotated.warnings.isNotEmpty()) {
                            annotated.warnings.first()
                        } else {
                            null
                        }
                    )
                }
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
                finalizeOnlineParsedPreview(rawPreview, detectedStartDate = null, allowAutoCommit = allowAutoCommit)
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
                finalizeOnlineParsedPreview(rawPreview, detectedStartDate = null, allowAutoCommit = allowAutoCommit)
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
        allowAutoCommit: Boolean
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
                val (rawPreview, startDate) = withContext(Dispatchers.Default) {
                    val cal = JwxtSyncStateMachine.parseZclistResponse(zclistJson)
                    val parsed = JwxtSyncStateMachine.parseSdpkkbListJson(
                        json = kbJson,
                        xnxq = xnxq,
                        fileNameLabel = "教务系统在线同步 ($xnxq)"
                    )
                    val adjusted = if (cal != null && cal.totalWeeks > 0) {
                        parsed.copy(detectedMaxWeek = maxOf(parsed.detectedMaxWeek, cal.totalWeeks))
                    } else {
                        parsed
                    }
                    adjusted to cal?.startDateIso
                }
                diagnosticLog.record("PARSE", "同源官方课表接口解析完成：${rawPreview.candidates.size} 条，开学日=${startDate ?: "未提供"}")
                finalizeOnlineParsedPreview(rawPreview, detectedStartDate = startDate, allowAutoCommit = allowAutoCommit)
            } catch (e: SessionExpiredException) {
                diagnosticLog.record("AUTH", "课表接口返回未授权：${e.message}")
                _uiState.update {
                    it.copy(
                        isParsing = false,
                        preview = null,
                        requiresRelogin = true,
                        errorMessage = e.message ?: "教务会话已过期，请重新登录"
                    )
                }
            } catch (t: Throwable) {
                diagnosticLog.record("ERR", "同源课表接口解析异常：${t.message}")
                _uiState.update {
                    it.copy(
                        isParsing = false,
                        preview = null,
                        errorMessage = "解析教务课表失败（现有课表未受影响）：${t.message ?: "未知错误"}"
                    )
                }
            } finally {
                onlineImportInFlight.set(false)
            }
        }
    }

    private suspend fun finalizeOnlineParsedPreview(
        rawPreview: ImportPreviewResult,
        detectedStartDate: String?,
        allowAutoCommit: Boolean
    ) {
        val semester = repository.ensureInitialized()
        val annotated = repository.annotateDuplicates(semester.id, rawPreview)
        val courses = repository.getCoursesSnapshot(semester.id)
        val sessions = repository.getSessionsSnapshot(semester.id)
        val overrides = repository.getOverridesSnapshot(semester.id)

        val decision = JwxtSyncStateMachine.evaluateSyncConfirmation(
            preview = annotated,
            existingCourses = courses,
            existingSessions = sessions,
            existingOverrides = overrides,
            currentSemesterName = semester.name
        )
        val resolvedStartDate = detectedStartDate?.takeIf { it.isNotBlank() } ?: semester.startDate

        if (allowAutoCommit && !decision.requiresConfirmation && annotated.candidates.isNotEmpty()) {
            val autoMode = if (decision.removedCount > 0 && decision.userOverrideCount == 0) {
                ImportMode.REPLACE_IMPORTED_KEEP_MANUAL
            } else {
                ImportMode.MERGE_SKIP_DUPLICATES
            }
            val summary = repository.commitImport(
                semesterId = semester.id,
                preview = annotated,
                mode = autoMode,
                applyDetectedSemesterMeta = true,
                confirmedStartDateIso = resolvedStartDate
            )
            JwxtExcelDownloader.cleanupTempDir(app.cacheDir)
            WidgetUpdateHelper.refreshAllWidgets(app)
            ReminderScheduler.rescheduleAllAsync(app, triggerAutoCalendarSync = true)
            val msg = if (autoMode == ImportMode.REPLACE_IMPORTED_KEEP_MANUAL) {
                "课表自动同步完成：已更新 ${annotated.candidates.size} 条排课（保留个人手动课程）"
            } else {
                "课表自动同步完成：共 ${annotated.candidates.size} 条排课（新增 ${summary.insertedCount} 条，保持 ${summary.skippedDuplicateCount} 条不变）"
            }
            diagnosticLog.record("SYNC", "无冲突自动提交完成 (mode=$autoMode)：$msg")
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
            diagnosticLog.record("SYNC", "需要用户确认后再提交：reasons=${decision.reasons.joinToString("; ")}")
            _uiState.update {
                it.copy(
                    isParsing = false,
                    preview = annotated,
                    confirmationDecision = decision,
                    confirmedStartDateIso = resolvedStartDate,
                    errorMessage = if (annotated.candidates.isEmpty() && annotated.warnings.isNotEmpty()) {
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

    fun setApplyDetectedSemesterMeta(enabled: Boolean) {
        _uiState.update { it.copy(applyDetectedSemesterMeta = enabled) }
    }

    fun setConfirmedStartDate(isoDate: String) {
        val aligned = DateTimeUtils.parseDate(isoDate)
            ?.let { DateTimeUtils.formatDate(DateTimeUtils.mondayOf(it)) }
            ?: isoDate
        _uiState.update { it.copy(confirmedStartDateIso = aligned) }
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
        val currentPreview = _uiState.value.preview ?: return
        if (currentPreview.candidates.isEmpty()) return
        if (!commitInFlight.compareAndSet(false, true)) return

        viewModelScope.launch {
            _uiState.update { it.copy(isCommitting = true, errorMessage = null) }
            try {
                val semester = repository.ensureInitialized()
                val summary = repository.commitImport(
                    semesterId = semester.id,
                    preview = currentPreview,
                    mode = _uiState.value.importMode,
                    applyDetectedSemesterMeta = _uiState.value.applyDetectedSemesterMeta,
                    confirmedStartDateIso = _uiState.value.confirmedStartDateIso.takeIf { it.isNotBlank() }
                )
                JwxtExcelDownloader.cleanupTempDir(app.cacheDir)
                WidgetUpdateHelper.refreshAllWidgets(app)
                ReminderScheduler.rescheduleAllAsync(app, triggerAutoCalendarSync = true)
                val msg = "导入成功：新增 ${summary.insertedCount} 条排课，跳过重复 ${summary.skippedDuplicateCount} 条"
                _uiState.update {
                    it.copy(
                        isCommitting = false,
                        commitSummary = summary,
                        preview = null,
                        confirmationDecision = null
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
