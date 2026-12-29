package com.personal.campus.schedule.ui.today

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.personal.campus.schedule.ScheduleApplication
import com.personal.campus.schedule.data.local.entity.CourseEntity
import com.personal.campus.schedule.data.local.entity.CourseOverrideEntity
import com.personal.campus.schedule.data.local.entity.CourseSessionEntity
import com.personal.campus.schedule.data.local.entity.SemesterEntity
import com.personal.campus.schedule.data.local.entity.TimeSlotEntity
import com.personal.campus.schedule.domain.model.TodayCourseItem
import com.personal.campus.schedule.domain.usecase.ResolveTodayScheduleUseCase
import com.personal.campus.schedule.domain.usecase.SemesterTimeState
import com.personal.campus.schedule.domain.usecase.WeekStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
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
    val weekStatus: WeekStatus = WeekStatus(1, 1, SemesterTimeState.IN_PROGRESS),
    val items: List<TodayCourseItem> = emptyList(),
    val nextCourse: TodayCourseItem? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class TodayViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = (application as ScheduleApplication).repository
    private val resolveTodayUseCase = ResolveTodayScheduleUseCase()

    init {
        viewModelScope.launch {
            repository.ensureInitialized()
        }
    }

    // Emit current time every 30 seconds so ongoing/next status stays accurate
    private val clockFlow = flow {
        while (true) {
            emit(LocalDate.now() to LocalTime.now())
            delay(30_000L)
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
                Bundle(semester, slots, courses, sessions, overrides)
            }
        }
    }

    val uiState: StateFlow<TodayUiState> = combine(activeDataFlow, clockFlow) { bundle, (today, now) ->
        if (bundle == null) {
            TodayUiState(isLoading = true, date = today)
        } else {
            val res = resolveTodayUseCase.execute(
                semester = bundle.semester,
                courses = bundle.courses,
                sessions = bundle.sessions,
                overrides = bundle.overrides,
                timeSlots = bundle.slots,
                today = today,
                now = now
            )
            TodayUiState(
                isLoading = false,
                semesterName = bundle.semester.name,
                date = res.date,
                weekStatus = res.weekStatus,
                items = res.items,
                nextCourse = res.nextCourse
            )
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = TodayUiState()
    )

    private data class Bundle(
        val semester: SemesterEntity,
        val slots: List<TimeSlotEntity>,
        val courses: List<CourseEntity>,
        val sessions: List<CourseSessionEntity>,
        val overrides: List<CourseOverrideEntity>
    )
}
