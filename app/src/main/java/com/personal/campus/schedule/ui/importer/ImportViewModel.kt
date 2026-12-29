package com.personal.campus.schedule.ui.importer

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.personal.campus.schedule.ScheduleApplication
import com.personal.campus.schedule.data.importer.ScheduleImporter
import com.personal.campus.schedule.data.repository.ImportCommitSummary
import com.personal.campus.schedule.domain.model.ImportMode
import com.personal.campus.schedule.domain.model.ImportPreviewResult
import com.personal.campus.schedule.widget.WidgetUpdateHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ImportUiState(
    val isParsing: Boolean = false,
    val isCommitting: Boolean = false,
    val preview: ImportPreviewResult? = null,
    val importMode: ImportMode = ImportMode.MERGE_SKIP_DUPLICATES,
    val applyDetectedSemesterMeta: Boolean = true,
    val errorMessage: String? = null,
    val commitSummary: ImportCommitSummary? = null
)

class ImportViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as ScheduleApplication
    private val repository = app.repository

    private val _uiState = MutableStateFlow(ImportUiState())
    val uiState: StateFlow<ImportUiState> = _uiState.asStateFlow()

    fun parseUri(uri: Uri) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isParsing = true,
                    errorMessage = null,
                    preview = null,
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

    fun selectImportMode(mode: ImportMode) {
        _uiState.update { it.copy(importMode = mode) }
    }

    fun setApplyDetectedSemesterMeta(enabled: Boolean) {
        _uiState.update { it.copy(applyDetectedSemesterMeta = enabled) }
    }

    fun cancelPreview() {
        _uiState.update {
            it.copy(
                preview = null,
                errorMessage = null,
                commitSummary = null
            )
        }
    }

    fun confirmImport(onSuccess: () -> Unit = {}) {
        val currentPreview = _uiState.value.preview ?: return
        if (currentPreview.candidates.isEmpty()) return

        viewModelScope.launch {
            _uiState.update { it.copy(isCommitting = true, errorMessage = null) }
            try {
                val semester = repository.ensureInitialized()
                val summary = repository.commitImport(
                    semesterId = semester.id,
                    preview = currentPreview,
                    mode = _uiState.value.importMode,
                    applyDetectedSemesterMeta = _uiState.value.applyDetectedSemesterMeta
                )
                WidgetUpdateHelper.refreshAllWidgets(app)
                _uiState.update {
                    it.copy(
                        isCommitting = false,
                        commitSummary = summary,
                        preview = null
                    )
                }
                onSuccess()
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isCommitting = false,
                        errorMessage = "导入提交失败，现有课表未受影响：${t.message ?: "未知错误"}"
                    )
                }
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
