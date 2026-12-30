package com.personal.campus.schedule.ui.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.personal.campus.schedule.ScheduleApplication
import com.personal.campus.schedule.data.calendar.SystemCalendarAccount
import com.personal.campus.schedule.data.calendar.SystemCalendarManager
import com.personal.campus.schedule.data.local.entity.SemesterEntity
import com.personal.campus.schedule.data.local.entity.TimeSlotEntity
import com.personal.campus.schedule.data.preferences.UserSettings
import com.personal.campus.schedule.data.update.AppUpdateUiState
import com.personal.campus.schedule.data.update.UpdateRoutePreference
import com.personal.campus.schedule.domain.care.CareMessageEngine
import com.personal.campus.schedule.domain.model.GlassEffectMode
import com.personal.campus.schedule.domain.model.ThemeMode
import com.personal.campus.schedule.domain.usecase.ResolveDailyAgendaUseCase
import com.personal.campus.schedule.reminder.ReminderNotificationHelper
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

data class RuntimeCapabilityStatus(
    val hasCalendarRead: Boolean = false,
    val hasCalendarWrite: Boolean = false,
    val hasNotificationPermission: Boolean = false,
    val canExactAlarm: Boolean = true,
    val calendars: List<SystemCalendarAccount> = emptyList(),
    val isSyncingCalendar: Boolean = false
)

data class SettingsUiState(
    val semester: SemesterEntity? = null,
    val allSemesters: List<SemesterEntity> = emptyList(),
    val sessionCountBySemester: Map<Long, Int> = emptyMap(),
    val currentReminderSemesterId: Long = -1L,
    val timeSlots: List<TimeSlotEntity> = emptyList(),
    val userSettings: UserSettings = UserSettings(),
    val capabilities: RuntimeCapabilityStatus = RuntimeCapabilityStatus(),
    val updateState: AppUpdateUiState = AppUpdateUiState()
)

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as ScheduleApplication
    private val repository = app.repository
    private val preferences = app.preferences

    private val capabilitiesFlow = MutableStateFlow(RuntimeCapabilityStatus())

    init {
        viewModelScope.launch {
            repository.ensureInitialized()
            refreshCapabilitiesAndCalendars()
        }
    }

    private val timeSlotsFlow = repository.activeSemesterFlow.flatMapLatest { semester ->
        if (semester == null) flowOf(emptyList()) else repository.observeTimeSlots(semester.id)
    }

    private val semesterBundleFlow = combine(
        repository.activeSemesterFlow,
        repository.allSemestersFlow,
        repository.sessionCountsBySemesterFlow,
        repository.currentReminderSemesterFlow
    ) { active, all, counts, reminder ->
        SemesterOverviewBundle(
            active = active,
            all = all,
            counts = counts.associate { it.semesterId to it.sessionCount },
            reminderId = reminder?.id ?: active?.id ?: -1L
        )
    }

    val uiState: StateFlow<SettingsUiState> = combine(
        semesterBundleFlow,
        timeSlotsFlow,
        preferences.settingsFlow,
        capabilitiesFlow,
        app.updateManager.uiState
    ) { semBundle, slots, settings, caps, updateState ->
        SettingsUiState(
            semester = semBundle.active,
            allSemesters = semBundle.all,
            sessionCountBySemester = semBundle.counts,
            currentReminderSemesterId = semBundle.reminderId,
            timeSlots = slots,
            userSettings = settings,
            capabilities = caps,
            updateState = updateState
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState()
    )

    private data class SemesterOverviewBundle(
        val active: SemesterEntity?,
        val all: List<SemesterEntity>,
        val counts: Map<Long, Int>,
        val reminderId: Long
    )

    fun refreshCapabilitiesAndCalendars() {
        viewModelScope.launch {
            val read = SystemCalendarManager.hasReadPermission(app)
            val write = SystemCalendarManager.hasWritePermission(app)
            val notif = ReminderNotificationHelper.hasNotificationPermission(app)
            val exact = ReminderScheduler.canScheduleExactAlarms(app)
            val calendars = if (read) SystemCalendarManager.listCalendars(app) else emptyList()
            capabilitiesFlow.value = capabilitiesFlow.value.copy(
                hasCalendarRead = read,
                hasCalendarWrite = write,
                hasNotificationPermission = notif,
                canExactAlarm = exact,
                calendars = calendars
            )
        }
    }

    fun saveSemester(name: String, startDateIso: String, totalWeeks: Int, onSaved: () -> Unit = {}) {
        val currentSemester = uiState.value.semester ?: return
        val semesterId = currentSemester.id
        viewModelScope.launch {
            val normalizedNew = com.personal.campus.schedule.util.DateTimeUtils.parseDate(startDateIso)
                ?.let { com.personal.campus.schedule.util.DateTimeUtils.formatDate(com.personal.campus.schedule.util.DateTimeUtils.mondayOf(it)) }
            val startDateChanged = !normalizedNew.isNullOrBlank() && normalizedNew != currentSemester.startDate
            repository.updateSemesterConfig(
                semesterId = semesterId,
                name = name,
                startDateIso = startDateIso,
                totalWeeks = totalWeeks,
                markStartDateCustomized = if (startDateChanged) true else null
            )
            WidgetUpdateHelper.refreshAllWidgets(app)
            ReminderScheduler.rescheduleAllAsync(app, triggerAutoCalendarSync = true)
            onSaved()
        }
    }

    fun switchViewingSemester(semesterId: Long) {
        viewModelScope.launch {
            repository.switchViewingSemester(semesterId)
        }
    }

    fun setCurrentReminderSemester(semesterId: Long, onDone: (String) -> Unit = {}) {
        viewModelScope.launch {
            repository.setCurrentReminderSemester(semesterId)
            val sem = repository.getSemesterByIdSnapshot(semesterId)
            WidgetUpdateHelper.refreshAllWidgets(app)
            ReminderScheduler.rescheduleAllAsync(app, triggerAutoCalendarSync = true)
            onDone("已将「${sem?.name ?: "所选学期"}」设为当前提醒与今日日程学期")
        }
    }

    fun createNewSemester(
        name: String,
        startDateIso: String,
        totalWeeks: Int,
        setAsReminder: Boolean,
        onCreated: (String) -> Unit = {}
    ) {
        viewModelScope.launch {
            val created = repository.createSemester(
                name = name,
                startDateIso = startDateIso.takeIf { it.isNotBlank() },
                totalWeeks = totalWeeks,
                setAsViewing = true,
                setAsCurrentForReminder = setAsReminder
            )
            if (setAsReminder) {
                WidgetUpdateHelper.refreshAllWidgets(app)
                ReminderScheduler.rescheduleAllAsync(app, triggerAutoCalendarSync = true)
            }
            onCreated("已新建独立学期「${created.name}」")
        }
    }

    fun deleteSemester(semesterId: Long, onResult: (String) -> Unit = {}) {
        viewModelScope.launch {
            val deleted = repository.deleteSemester(semesterId)
            if (deleted) {
                WidgetUpdateHelper.refreshAllWidgets(app)
                ReminderScheduler.rescheduleAllAsync(app)
                onResult("已删除该学期及其课表数据（其他学期与系统日历事件不受影响）")
            } else {
                onResult("至少需保留 1 个学期，无法删除最后一个学期")
            }
        }
    }

    fun saveTimeSlots(slots: List<TimeSlotEntity>, onSaved: () -> Unit = {}) {
        val semesterId = uiState.value.semester?.id ?: return
        viewModelScope.launch {
            repository.updateTimeSlots(semesterId, slots, markCustomized = true)
            WidgetUpdateHelper.refreshAllWidgets(app)
            ReminderScheduler.rescheduleAllAsync(app, triggerAutoCalendarSync = true)
            onSaved()
        }
    }

    fun resetDefaultTimeSlots(onSaved: () -> Unit = {}) {
        val semesterId = uiState.value.semester?.id ?: return
        viewModelScope.launch {
            repository.resetTimeSlotsToDefault(semesterId)
            WidgetUpdateHelper.refreshAllWidgets(app)
            ReminderScheduler.rescheduleAllAsync(app, triggerAutoCalendarSync = true)
            onSaved()
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { preferences.setThemeMode(mode) }
    }

    fun setShowNonCurrentWeek(enabled: Boolean) {
        viewModelScope.launch { preferences.setShowNonCurrentWeek(enabled) }
    }

    fun setGlassEffectMode(mode: GlassEffectMode) {
        viewModelScope.launch { preferences.setGlassEffectMode(mode) }
    }

    // --- System Calendar Settings ---

    fun setCalendarReadEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setCalendarReadEnabled(enabled)
            refreshCapabilitiesAndCalendars()
            ReminderScheduler.rescheduleAllAsync(app)
        }
    }

    fun setCalendarWriteEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setCalendarWriteEnabled(enabled)
            refreshCapabilitiesAndCalendars()
        }
    }

    fun setCalendarAutoSyncEnabled(enabled: Boolean) {
        viewModelScope.launch { preferences.setCalendarAutoSyncEnabled(enabled) }
    }

    fun setSelectedReadCalendarIds(ids: Set<Long>) {
        viewModelScope.launch {
            preferences.setSelectedReadCalendarIds(ids)
            ReminderScheduler.rescheduleAllAsync(app)
        }
    }

    fun setTargetWriteCalendarId(calendarId: Long) {
        viewModelScope.launch {
            preferences.setTargetWriteCalendarId(calendarId)
        }
    }

    fun syncCoursesToCalendarNow(onResult: (String) -> Unit) {
        viewModelScope.launch {
            capabilitiesFlow.value = capabilitiesFlow.value.copy(isSyncingCalendar = true)
            try {
                val settings = preferences.getSnapshot()
                val report = SystemCalendarManager.syncCoursesToSystemCalendar(
                    context = app,
                    repository = repository,
                    preferredTargetCalendarId = settings.targetWriteCalendarId
                )
                if (report.success && report.targetCalendarId > 0L && settings.targetWriteCalendarId <= 0L) {
                    preferences.setTargetWriteCalendarId(report.targetCalendarId)
                }
                refreshCapabilitiesAndCalendars()
                onResult(report.message)
            } finally {
                capabilitiesFlow.value = capabilitiesFlow.value.copy(isSyncingCalendar = false)
            }
        }
    }

    fun clearAppCalendarEvents(onResult: (String) -> Unit) {
        viewModelScope.launch {
            capabilitiesFlow.value = capabilitiesFlow.value.copy(isSyncingCalendar = true)
            try {
                val removed = SystemCalendarManager.clearAppSyncedEvents(app, repository)
                onResult("已清理本应用同步的 $removed 条课程日历事件（其他应用日程不受影响）")
            } finally {
                capabilitiesFlow.value = capabilitiesFlow.value.copy(isSyncingCalendar = false)
            }
        }
    }

    // --- Smart Reminders & Care Settings ---

    fun setRemindersMasterEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setRemindersMasterEnabled(enabled)
            ReminderScheduler.rescheduleAllAsync(app)
        }
    }

    fun setNextDayReminderEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setNextDayReminderEnabled(enabled)
            ReminderScheduler.rescheduleAllAsync(app)
        }
    }

    fun setNextDayReminderTime(hour: Int, minute: Int) {
        viewModelScope.launch {
            preferences.setNextDayReminderMinuteOfDay(hour * 60 + minute)
            ReminderScheduler.rescheduleAllAsync(app)
        }
    }

    fun setPreClassReminderEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setPreClassReminderEnabled(enabled)
            ReminderScheduler.rescheduleAllAsync(app)
        }
    }

    fun setPreClassLeadMinutes(minutes: Int) {
        viewModelScope.launch {
            preferences.setPreClassLeadMinutes(minutes)
            ReminderScheduler.rescheduleAllAsync(app)
        }
    }

    fun setPersonalEventReminderEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setPersonalEventReminderEnabled(enabled)
            ReminderScheduler.rescheduleAllAsync(app)
        }
    }

    fun setNoClassDayReminderEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setNoClassDayReminderEnabled(enabled)
            ReminderScheduler.rescheduleAllAsync(app)
        }
    }

    fun setChineseFestivalReminderEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setChineseFestivalReminderEnabled(enabled)
            ReminderScheduler.rescheduleAllAsync(app)
        }
    }

    fun setInternationalFestivalReminderEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setInternationalFestivalReminderEnabled(enabled)
            ReminderScheduler.rescheduleAllAsync(app)
        }
    }

    fun setSolarTermReminderEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setSolarTermReminderEnabled(enabled)
            ReminderScheduler.rescheduleAllAsync(app)
        }
    }

    fun setCareCopyEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setCareCopyEnabled(enabled)
            ReminderScheduler.rescheduleAllAsync(app)
        }
    }

    fun setFestivalDecorationEnabled(enabled: Boolean) {
        viewModelScope.launch { preferences.setFestivalDecorationEnabled(enabled) }
    }

    fun setFestivalAnimationEnabled(enabled: Boolean) {
        viewModelScope.launch { preferences.setFestivalAnimationEnabled(enabled) }
    }

    fun setFestivalPreviewThemeId(themeId: String) {
        viewModelScope.launch { preferences.setFestivalPreviewThemeId(themeId) }
    }

    fun setQuietHoursEnabled(enabled: Boolean) {
        viewModelScope.launch { preferences.setQuietHoursEnabled(enabled) }
    }

    fun setQuietHoursRange(startMinute: Int, endMinute: Int) {
        viewModelScope.launch { preferences.setQuietHoursRange(startMinute, endMinute) }
    }

    // --- V1.2.1 Heads-up Banner / Sound / Vibration Controls ---

    fun setNotificationBannerEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setNotificationBannerEnabled(enabled)
            val updated = preferences.getSnapshot()
            ReminderNotificationHelper.syncChannelsForSettings(app, updated)
        }
    }

    fun setNotificationSoundEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setNotificationSoundEnabled(enabled)
            val updated = preferences.getSnapshot()
            ReminderNotificationHelper.syncChannelsForSettings(app, updated)
        }
    }

    fun setNotificationVibrationEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setNotificationVibrationEnabled(enabled)
            val updated = preferences.getSnapshot()
            ReminderNotificationHelper.syncChannelsForSettings(app, updated)
        }
    }

    // --- V1.2.1 GitHub Online Update Controls ---

    fun setAutoCheckUpdatesEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setAutoCheckUpdatesEnabled(enabled)
            app.updateManager.syncPeriodicWorker(enabled)
        }
    }

    fun setWifiOnlyAutoDownload(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setWifiOnlyAutoDownload(enabled)
        }
    }

    fun setUpdateRoutePreference(preference: UpdateRoutePreference) {
        viewModelScope.launch {
            preferences.setUpdateRoutePreference(preference)
        }
    }

    fun clearSkippedUpdateTag() {
        viewModelScope.launch {
            preferences.setSkippedUpdateTag("")
        }
    }

    fun checkForUpdatesNow() {
        app.updateManager.openDialogIfAvailableOrCheck()
    }

    fun forceCheckForUpdatesNow() {
        app.updateManager.checkForUpdatesManually()
    }

    fun sendPreviewNextDayNotification(onResult: (String) -> Unit) {
        viewModelScope.launch {
            if (!ReminderNotificationHelper.hasNotificationPermission(app)) {
                onResult("未授予通知权限，无法发送测试提醒（其他功能仍可正常使用）")
                return@launch
            }
            val settings = preferences.getSnapshot()
            val today = LocalDate.now()
            val tomorrow = today.plusDays(1)
            val semester = repository.ensureInitialized()
            val courses = repository.getCoursesSnapshot(semester.id)
            val sessions = repository.getSessionsSnapshot(semester.id)
            val overrides = repository.getOverridesSnapshot(semester.id)
            val slots = repository.getTimeSlotsSnapshot(semester.id)
            val ownIds = repository.getAllMappedSystemEventIds()
            val canCal = settings.calendarReadEnabled && SystemCalendarManager.hasReadPermission(app)
            val todayEvs = if (canCal) {
                SystemCalendarManager.queryEventsForDate(app, today, settings.selectedReadCalendarIds, ownIds)
            } else emptyList()
            val tomorrowEvs = if (canCal) {
                SystemCalendarManager.queryEventsForDate(app, tomorrow, settings.selectedReadCalendarIds, ownIds)
            } else emptyList()

            val uc = ResolveDailyAgendaUseCase()
            val todayAgenda = uc.execute(semester, courses, sessions, overrides, slots, todayEvs, today)
            val tomorrowAgenda = uc.execute(semester, courses, sessions, overrides, slots, tomorrowEvs, tomorrow)
            val msg = CareMessageEngine.buildNextDayBriefing(todayAgenda, tomorrowAgenda, settings.careCopyEnabled)

            val posted = ReminderNotificationHelper.postReminderIfAllowed(
                context = app,
                settings = settings,
                channelId = ReminderNotificationHelper.CHANNEL_NEXT_DAY,
                notificationId = ReminderNotificationHelper.NOTIF_ID_TEST_PREVIEW,
                title = msg.title,
                body = msg.body,
                dedupSlot = "preview_test",
                dedupKey = "preview_${System.currentTimeMillis()}",
                scheduledTriggerMillis = System.currentTimeMillis(),
                bypassQuietHours = true
            )
            onResult(
                if (posted) {
                    if (settings.notificationBannerEnabled) {
                        "已发送顶部横幅预览通知，请留意屏幕上方弹出"
                    } else {
                        "已发送预览通知，请下拉通知栏查看"
                    }
                } else {
                    "通知发送失败，请检查系统通知开关"
                }
            )
        }
    }
}
