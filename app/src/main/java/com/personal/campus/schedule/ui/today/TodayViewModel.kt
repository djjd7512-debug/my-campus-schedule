package com.personal.campus.schedule.ui.today

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.personal.campus.schedule.ScheduleApplication
import com.personal.campus.schedule.data.calendar.SystemCalendarManager
import com.personal.campus.schedule.data.local.entity.CourseEntity
import com.personal.campus.schedule.data.local.entity.CourseOverrideEntity
import com.personal.campus.schedule.data.local.entity.CourseSessionEntity
import com.personal.campus.schedule.data.local.entity.SemesterEntity
import com.personal.campus.schedule.data.local.entity.TimeSlotEntity
import com.personal.campus.schedule.data.preferences.UserSettings
import com.personal.campus.schedule.domain.calendar.FestivalItem
import com.personal.campus.schedule.domain.care.CareMessageEngine
import com.personal.campus.schedule.domain.model.TodayCourseItem
import com.personal.campus.schedule.domain.usecase.AgendaConflict
import com.personal.campus.schedule.domain.usecase.PersonalCalendarEvent
import com.personal.campus.schedule.domain.usecase.ResolveDailyAgendaUseCase
import com.personal.campus.schedule.domain.usecase.ResolvedPersonalEvent
import com.personal.campus.schedule.domain.usecase.SemesterTimeState
import com.personal.campus.schedule.domain.usecase.UnifiedAgendaEntry
import com.personal.campus.schedule.domain.usecase.WeekStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime

data class TodayUiState(
    val isLoading: Boolean = true,
    val semesterName: String = "",
    val date: LocalDate = LocalDate.now(),
    val realToday: LocalDate = LocalDate.now(),
    val lunarLabel: String = "",
    val weekStatus: WeekStatus = WeekStatus(1, 1, SemesterTimeState.IN_PROGRESS),
    val greetingText: String = "",
    val festivals: List<FestivalItem> = emptyList(),
    val items: List<TodayCourseItem> = emptyList(),
    val nextCourse: TodayCourseItem? = null,
    val allDayEvents: List<ResolvedPersonalEvent> = emptyList(),
    val timeline: List<UnifiedAgendaEntry> = emptyList(),
    val conflicts: List<AgendaConflict> = emptyList(),
    val personalEventCount: Int = 0,
    val calendarReadEnabled: Boolean = false,
    val hasCalendarReadPermission: Boolean = false,
    val festivalDecorationEnabled: Boolean = true,
    val festivalAnimationEnabled: Boolean = true,
    val festivalPreviewThemeId: String = "",
    val careCopyEnabled: Boolean = true
)

@OptIn(ExperimentalCoroutinesApi::class)
class TodayViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as ScheduleApplication
    private val repository = app.repository
    private val preferences = app.preferences
    private val resolveAgendaUseCase = ResolveDailyAgendaUseCase()

    private val selectedDateFlow = MutableStateFlow(LocalDate.now())
    private val manualRefreshTick = MutableStateFlow(0L)

    init {
        viewModelScope.launch {
            repository.ensureInitialized()
        }
    }

    // Emit current wall-clock time every 30 seconds so ongoing/next course & event statuses stay live
    private val clockFlow = flow {
        while (true) {
            emit(LocalDate.now() to LocalTime.now())
            delay(30_000L)
        }
    }

    private val activeDataFlow = combine(
        repository.currentReminderSemesterFlow,
        repository.activeSemesterFlow
    ) { reminderSem, viewingSem ->
        reminderSem ?: viewingSem
    }.flatMapLatest { semester ->
        if (semester == null) {
            flowOf(null)
        } else {
            combine(
                repository.observeTimeSlots(semester.id),
                repository.observeCourses(semester.id),
                repository.observeSessions(semester.id),
                repository.observeOverrides(semester.id)
            ) { slots, courses, sessions, overrides ->
                Bundle(semester, slots, courses, sessions, overrides)
            }
        }
    }

    private val calendarChangeFlow = SystemCalendarManager.observeCalendarChanges(app)

    private val personalEventsFlow = combine(
        selectedDateFlow,
        preferences.settingsFlow,
        calendarChangeFlow,
        manualRefreshTick
    ) { targetDate, settings, _, _ ->
        targetDate to settings
    }.flatMapLatest { (targetDate, settings) ->
        flow {
            val hasPerm = SystemCalendarManager.hasReadPermission(app)
            if (settings.calendarReadEnabled && hasPerm) {
                val ownIds = repository.getAllMappedSystemEventIds()
                val events = SystemCalendarManager.queryEventsForDate(
                    context = app,
                    targetDate = targetDate,
                    allowedCalendarIds = settings.selectedReadCalendarIds,
                    ownMappedEventIds = ownIds
                )
                emit(CalendarQueryPack(events, hasPerm))
            } else {
                emit(CalendarQueryPack(emptyList(), hasPerm))
            }
        }
    }

    val uiState: StateFlow<TodayUiState> = combine(
        activeDataFlow,
        selectedDateFlow,
        clockFlow,
        preferences.settingsFlow,
        personalEventsFlow
    ) { bundle, targetDate, (realToday, realNow), settings, calPack ->
        if (bundle == null) {
            TodayUiState(isLoading = true, date = targetDate, realToday = realToday)
        } else {
            val agenda = resolveAgendaUseCase.execute(
                semester = bundle.semester,
                courses = bundle.courses,
                sessions = bundle.sessions,
                overrides = bundle.overrides,
                timeSlots = bundle.slots,
                personalEventsOnDate = calPack.events,
                targetDate = targetDate,
                realToday = realToday,
                realNow = realNow,
                includeChineseFestivals = settings.chineseFestivalReminderEnabled,
                includeInternationalFestivals = settings.internationalFestivalReminderEnabled,
                includeSolarTerms = settings.solarTermReminderEnabled
            )
            val greeting = CareMessageEngine.buildTodayGreeting(
                agenda = agenda,
                now = realNow,
                careEnabled = settings.careCopyEnabled
            )
            TodayUiState(
                isLoading = false,
                semesterName = bundle.semester.name,
                date = agenda.date,
                realToday = realToday,
                lunarLabel = agenda.lunarDate?.let { "农历${it.formatChinese()}" }.orEmpty(),
                weekStatus = agenda.weekStatus,
                greetingText = greeting,
                festivals = agenda.festivals,
                items = agenda.courses,
                nextCourse = agenda.nextCourse,
                allDayEvents = agenda.allDayEvents,
                timeline = agenda.timeline,
                conflicts = agenda.conflicts,
                personalEventCount = agenda.totalPersonalEventCount,
                calendarReadEnabled = settings.calendarReadEnabled,
                hasCalendarReadPermission = calPack.hasPermission,
                festivalDecorationEnabled = settings.festivalDecorationEnabled,
                festivalAnimationEnabled = settings.festivalAnimationEnabled,
                festivalPreviewThemeId = settings.festivalPreviewThemeId,
                careCopyEnabled = settings.careCopyEnabled
            )
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = TodayUiState()
    )

    fun selectToday() {
        selectedDateFlow.value = LocalDate.now()
    }

    fun selectTomorrow() {
        selectedDateFlow.value = LocalDate.now().plusDays(1)
    }

    fun selectDate(date: LocalDate) {
        selectedDateFlow.value = date
    }

    fun shiftDays(delta: Long) {
        selectedDateFlow.value = selectedDateFlow.value.plusDays(delta)
    }

    fun refreshCalendar() {
        manualRefreshTick.value = System.currentTimeMillis()
    }

    private data class Bundle(
        val semester: SemesterEntity,
        val slots: List<TimeSlotEntity>,
        val courses: List<CourseEntity>,
        val sessions: List<CourseSessionEntity>,
        val overrides: List<CourseOverrideEntity>
    )

    private data class CalendarQueryPack(
        val events: List<PersonalCalendarEvent>,
        val hasPermission: Boolean
    )
}
