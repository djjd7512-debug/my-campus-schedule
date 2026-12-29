package com.personal.campus.schedule.ui.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.personal.campus.schedule.ScheduleApplication
import com.personal.campus.schedule.data.local.entity.SemesterEntity
import com.personal.campus.schedule.data.local.entity.TimeSlotEntity
import com.personal.campus.schedule.data.preferences.UserSettings
import com.personal.campus.schedule.domain.model.GlassEffectMode
import com.personal.campus.schedule.domain.model.ThemeMode
import com.personal.campus.schedule.widget.WidgetUpdateHelper
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SettingsUiState(
    val semester: SemesterEntity? = null,
    val timeSlots: List<TimeSlotEntity> = emptyList(),
    val userSettings: UserSettings = UserSettings()
)

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as ScheduleApplication
    private val repository = app.repository
    private val preferences = app.preferences

    init {
        viewModelScope.launch {
            repository.ensureInitialized()
        }
    }

    private val timeSlotsFlow = repository.activeSemesterFlow.flatMapLatest { semester ->
        if (semester == null) flowOf(emptyList()) else repository.observeTimeSlots(semester.id)
    }

    val uiState: StateFlow<SettingsUiState> = combine(
        repository.activeSemesterFlow,
        timeSlotsFlow,
        preferences.settingsFlow
    ) { semester, slots, settings ->
        SettingsUiState(
            semester = semester,
            timeSlots = slots,
            userSettings = settings
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState()
    )

    fun saveSemester(name: String, startDateIso: String, totalWeeks: Int, onSaved: () -> Unit = {}) {
        val semesterId = uiState.value.semester?.id ?: return
        viewModelScope.launch {
            repository.updateSemesterConfig(semesterId, name, startDateIso, totalWeeks)
            WidgetUpdateHelper.refreshAllWidgets(app)
            onSaved()
        }
    }

    fun saveTimeSlots(slots: List<TimeSlotEntity>, onSaved: () -> Unit = {}) {
        val semesterId = uiState.value.semester?.id ?: return
        viewModelScope.launch {
            repository.updateTimeSlots(semesterId, slots)
            WidgetUpdateHelper.refreshAllWidgets(app)
            onSaved()
        }
    }

    fun resetDefaultTimeSlots(onSaved: () -> Unit = {}) {
        val semesterId = uiState.value.semester?.id ?: return
        viewModelScope.launch {
            repository.resetTimeSlotsToDefault(semesterId)
            WidgetUpdateHelper.refreshAllWidgets(app)
            onSaved()
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            preferences.setThemeMode(mode)
        }
    }

    fun setShowNonCurrentWeek(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setShowNonCurrentWeek(enabled)
        }
    }

    fun setGlassEffectMode(mode: GlassEffectMode) {
        viewModelScope.launch {
            preferences.setGlassEffectMode(mode)
        }
    }
}
