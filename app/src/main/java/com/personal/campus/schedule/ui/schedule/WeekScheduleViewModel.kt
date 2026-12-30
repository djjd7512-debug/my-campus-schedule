package com.personal.campus.schedule.ui.schedule

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.personal.campus.schedule.ScheduleApplication
import com.personal.campus.schedule.data.local.entity.SemesterEntity
import com.personal.campus.schedule.data.local.entity.TimeSlotEntity
import com.personal.campus.schedule.data.repository.CourseFormInput
import com.personal.campus.schedule.domain.model.EditScope
import com.personal.campus.schedule.domain.model.ScheduledCourseItem
import com.personal.campus.schedule.domain.usecase.ResolveWeekScheduleUseCase
import com.personal.campus.schedule.domain.usecase.SemesterTimeState
import com.personal.campus.schedule.domain.usecase.WeekCalculator
import com.personal.campus.schedule.domain.usecase.WeekStatus
import com.personal.campus.schedule.reminder.ReminderScheduler
import com.personal.campus.schedule.widget.WidgetUpdateHelper
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

data class WeekScheduleUiState(
    val isLoading: Boolean = true,
    val semester: SemesterEntity? = null,
    val allSemesters: List<SemesterEntity> = emptyList(),
    val sessionCountBySemester: Map<Long, Int> = emptyMap(),
    val currentReminderSemester: SemesterEntity? = null,
    val semesterSessionCount: Int = 0,
    val currentWeekStatus: WeekStatus = WeekStatus(1, 1, SemesterTimeState.IN_PROGRESS),
    val selectedWeek: Int = 1,
    val weekDates: List<LocalDate> = emptyList(),
    val today: LocalDate = LocalDate.now(),
    val timeSlots: List<TimeSlotEntity> = emptyList(),
    val courses: List<ScheduledCourseItem> = emptyList(),
    val showNonCurrentWeek: Boolean = false,
    val festivalDecorationEnabled: Boolean = true,
    val festivalAnimationEnabled: Boolean = true,
    val festivalPreviewThemeId: String = ""
) {
    val isViewingNonReminderSemester: Boolean
        get() = semester != null &&
            currentReminderSemester != null &&
            semester.id != currentReminderSemester.id
}

@OptIn(ExperimentalCoroutinesApi::class)
class WeekScheduleViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as ScheduleApplication
    private val repository = app.repository
    private val preferences = app.preferences
    private val resolveWeekScheduleUseCase = ResolveWeekScheduleUseCase()

    private val selectedWeekOverride = MutableStateFlow<Int?>(null)
    private val todayFlow = MutableStateFlow(LocalDate.now())

    init {
        viewModelScope.launch {
            repository.ensureInitialized()
        }
    }

    private val activeDataFlow = repository.activeSemesterFlow.flatMapLatest { semester ->
        if (semester == null) {
            flowOf(null)
        } else {
            combine(
                repository.observeTimeSlots(semester.id),
                repository.observeCourses(semester.id),
                repository.observeSessions(semester.id),
                repository.observeOverrides(semester.id)
            ) { slots, courses, sessions, overrides ->
                SemesterDataBundle(semester, slots, courses, sessions, overrides)
            }
        }
    }

    private val multiSemesterMetaFlow = combine(
        repository.allSemestersFlow,
        repository.sessionCountsBySemesterFlow,
        repository.currentReminderSemesterFlow
    ) { allSemesters, counts, reminderSem ->
        MultiSemesterMeta(
            allSemesters = allSemesters,
            sessionCountBySemester = counts.associate { it.semesterId to it.sessionCount },
            currentReminderSemester = reminderSem
        )
    }

    val uiState: StateFlow<WeekScheduleUiState> = combine(
        activeDataFlow,
        multiSemesterMetaFlow,
        selectedWeekOverride,
        preferences.settingsFlow,
        todayFlow
    ) { bundle, multiMeta, weekOverride, settings, today ->
        if (bundle == null) {
            WeekScheduleUiState(isLoading = true, today = today)
        } else {
            val semester = bundle.semester
            val weekStatus = WeekCalculator.calculateCurrentWeek(
                startDateIso = semester.startDate,
                totalWeeks = semester.totalWeeks,
                today = today
            )
            val displayWeek = (weekOverride ?: weekStatus.clampedWeek)
                .coerceIn(1, semester.totalWeeks.coerceAtLeast(1))
            val dates = WeekCalculator.datesForWeek(semester.startDate, displayWeek)
            val resolved = resolveWeekScheduleUseCase.execute(
                targetWeek = displayWeek,
                courses = bundle.courses,
                sessions = bundle.sessions,
                overrides = bundle.overrides,
                includeNonCurrentWeek = settings.showNonCurrentWeek
            )
            WeekScheduleUiState(
                isLoading = false,
                semester = semester,
                allSemesters = multiMeta.allSemesters,
                sessionCountBySemester = multiMeta.sessionCountBySemester,
                currentReminderSemester = multiMeta.currentReminderSemester,
                semesterSessionCount = bundle.sessions.size,
                currentWeekStatus = weekStatus,
                selectedWeek = displayWeek,
                weekDates = dates,
                today = today,
                timeSlots = bundle.timeSlots,
                courses = resolved,
                showNonCurrentWeek = settings.showNonCurrentWeek,
                festivalDecorationEnabled = settings.festivalDecorationEnabled,
                festivalAnimationEnabled = settings.festivalAnimationEnabled,
                festivalPreviewThemeId = settings.festivalPreviewThemeId
            )
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = WeekScheduleUiState()
    )

    fun refreshToday() {
        todayFlow.value = LocalDate.now()
    }

    fun selectWeek(week: Int) {
        val maxWeek = uiState.value.semester?.totalWeeks?.coerceAtLeast(1) ?: 20
        selectedWeekOverride.value = week.coerceIn(1, maxWeek)
    }

    fun previousWeek() {
        selectWeek(uiState.value.selectedWeek - 1)
    }

    fun nextWeek() {
        selectWeek(uiState.value.selectedWeek + 1)
    }

    fun backToCurrentWeek() {
        selectedWeekOverride.value = null
    }

    fun switchViewingSemester(semesterId: Long) {
        viewModelScope.launch {
            repository.switchViewingSemester(semesterId)
            selectedWeekOverride.value = null
        }
    }

    fun setCurrentReminderSemester(semesterId: Long) {
        viewModelScope.launch {
            repository.setCurrentReminderSemester(semesterId)
            WidgetUpdateHelper.refreshAllWidgets(app)
            ReminderScheduler.rescheduleAllAsync(app, triggerAutoCalendarSync = true)
        }
    }

    fun returnToCurrentReminderSemester() {
        val reminderId = uiState.value.currentReminderSemester?.id ?: return
        switchViewingSemester(reminderId)
    }

    fun createSemester(name: String, startDateIso: String?, totalWeeks: Int, setAsReminder: Boolean) {
        viewModelScope.launch {
            repository.createSemester(
                name = name,
                startDateIso = startDateIso,
                totalWeeks = totalWeeks,
                setAsViewing = true,
                setAsCurrentForReminder = setAsReminder
            )
            selectedWeekOverride.value = null
            if (setAsReminder) {
                WidgetUpdateHelper.refreshAllWidgets(app)
                ReminderScheduler.rescheduleAllAsync(app, triggerAutoCalendarSync = true)
            }
        }
    }

    fun addCourse(input: CourseFormInput, onDone: () -> Unit = {}) {
        val semesterId = uiState.value.semester?.id ?: return
        viewModelScope.launch {
            repository.addManualCourse(semesterId, input)
            WidgetUpdateHelper.refreshAllWidgets(app)
            ReminderScheduler.rescheduleAllAsync(app, triggerAutoCalendarSync = true)
            onDone()
        }
    }

    fun editCourse(
        sessionId: Long,
        scope: EditScope,
        targetWeek: Int,
        input: CourseFormInput,
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch {
            repository.editSession(sessionId, scope, targetWeek, input)
            WidgetUpdateHelper.refreshAllWidgets(app)
            ReminderScheduler.rescheduleAllAsync(app, triggerAutoCalendarSync = true)
            onDone()
        }
    }

    fun deleteCourse(
        sessionId: Long,
        scope: EditScope,
        targetWeek: Int,
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch {
            repository.deleteSession(sessionId, scope, targetWeek)
            WidgetUpdateHelper.refreshAllWidgets(app)
            ReminderScheduler.rescheduleAllAsync(app, triggerAutoCalendarSync = true)
            onDone()
        }
    }

    fun restoreOverrides(sessionId: Long, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            repository.restoreSessionOverrides(sessionId)
            WidgetUpdateHelper.refreshAllWidgets(app)
            ReminderScheduler.rescheduleAllAsync(app, triggerAutoCalendarSync = true)
            onDone()
        }
    }

    private data class MultiSemesterMeta(
        val allSemesters: List<SemesterEntity>,
        val sessionCountBySemester: Map<Long, Int>,
        val currentReminderSemester: SemesterEntity?
    )

    private data class SemesterDataBundle(
        val semester: SemesterEntity,
        val timeSlots: List<TimeSlotEntity>,
        val courses: List<com.personal.campus.schedule.data.local.entity.CourseEntity>,
        val sessions: List<com.personal.campus.schedule.data.local.entity.CourseSessionEntity>,
        val overrides: List<com.personal.campus.schedule.data.local.entity.CourseOverrideEntity>
    )
}
