package com.personal.campus.schedule.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.personal.campus.schedule.ScheduleApplication
import com.personal.campus.schedule.data.calendar.SystemCalendarManager
import com.personal.campus.schedule.domain.calendar.FestivalCategory
import com.personal.campus.schedule.domain.care.CareMessageEngine
import com.personal.campus.schedule.domain.usecase.ResolveDailyAgendaUseCase
import com.personal.campus.schedule.domain.usecase.ResolveTodayScheduleUseCase
import com.personal.campus.schedule.widget.WidgetUpdateHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.abs

class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val pending = goAsync()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as? ScheduleApplication ?: return@launch
                when (action) {
                    Intent.ACTION_BOOT_COMPLETED,
                    Intent.ACTION_MY_PACKAGE_REPLACED,
                    Intent.ACTION_DATE_CHANGED,
                    Intent.ACTION_TIME_CHANGED,
                    Intent.ACTION_TIMEZONE_CHANGED,
                    "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED" -> {
                        ReminderScheduler.rescheduleAllSuspend(app)
                        WidgetUpdateHelper.refreshAllWidgetsSuspend(app)
                        app.updateManager.scheduleOrCancelPeriodicCheckAsync()
                    }

                    ReminderScheduler.ACTION_PRE_CLASS -> handlePreClass(app, intent)
                    ReminderScheduler.ACTION_NEXT_DAY -> handleNextDay(app, intent)
                    ReminderScheduler.ACTION_PERSONAL_EVENT -> handlePersonalEvent(app, intent)
                    ReminderScheduler.ACTION_FESTIVAL -> handleFestival(app, intent)
                    ReminderScheduler.ACTION_LAST_CLASS -> handleLastClass(app, intent)
                }
            } finally {
                // Always chain/refresh the next upcoming alarms after processing
                runCatching { ReminderScheduler.rescheduleAllSuspend(context.applicationContext) }
                pending.finish()
            }
        }
    }

    private suspend fun handlePreClass(app: ScheduleApplication, intent: Intent) {
        val settings = app.preferences.getSnapshot()
        if (!settings.remindersMasterEnabled || !settings.preClassReminderEnabled) return

        val triggerMs = intent.getLongExtra(ReminderScheduler.EXTRA_TRIGGER_MILLIS, 0L)
        val dedupKey = intent.getStringExtra(ReminderScheduler.EXTRA_DEDUP_KEY).orEmpty()
        val sessionId = intent.getLongExtra(ReminderScheduler.EXTRA_SESSION_ID, -1L)

        val today = LocalDate.now()
        val now = LocalTime.now()
        val semester = app.repository.getCurrentReminderSemesterSnapshot()
        val res = ResolveTodayScheduleUseCase().execute(
            semester = semester,
            courses = app.repository.getCoursesSnapshot(semester.id),
            sessions = app.repository.getSessionsSnapshot(semester.id),
            overrides = app.repository.getOverridesSnapshot(semester.id),
            timeSlots = app.repository.getTimeSlotsSnapshot(semester.id),
            today = today,
            now = LocalTime.MIN
        )

        // Dynamically re-verify all courses starting soon (handles cancellations, near-class reschedules, AND simultaneous classes!)
        val maxWindowMin = settings.preClassLeadMinutes + 20
        val upcoming = res.items.filter { c ->
            val minutesUntilStart = (c.startTime.toSecondOfDay() - now.toSecondOfDay()) / 60
            minutesUntilStart in 0..maxWindowMin
        }
        if (upcoming.isEmpty()) return

        // Pick all simultaneous courses at the earliest upcoming startTime (or matching sessionId's startTime)
        val anchorStartTime = upcoming.firstOrNull { sessionId > 0L && it.item.sessionId == sessionId }?.startTime
            ?: upcoming.minOf { it.startTime }
        val matchedGroup = upcoming.filter { it.startTime == anchorStartTime }
        if (matchedGroup.isEmpty()) return

        val (title, body) = if (matchedGroup.size == 1) {
            val single = matchedGroup.first()
            val minutesLeft = ((single.startTime.toSecondOfDay() - now.toSecondOfDay()) / 60).coerceAtLeast(1)
            val msg = CareMessageEngine.buildPreClassMessage(
                course = single,
                leadMinutes = minOf(settings.preClassLeadMinutes, minutesLeft),
                careEnabled = settings.careCopyEnabled
            )
            msg.title to msg.body
        } else {
            val startText = matchedGroup.first().startTimeText
            val summary = matchedGroup.joinToString("；") { c ->
                val loc = c.item.location.takeIf { it.isNotBlank() }?.let { "（$it）" }.orEmpty()
                "${c.item.name}$loc"
            }
            "即将上课（同时 ${matchedGroup.size} 门 · $startText）" to "以下课程时间重叠，请确认实际前往教室：$summary"
        }
        val primarySessionId = matchedGroup.first().item.sessionId
        ReminderNotificationHelper.postReminderIfAllowed(
            context = app,
            settings = settings,
            channelId = ReminderNotificationHelper.CHANNEL_PRE_CLASS,
            notificationId = ReminderNotificationHelper.NOTIF_ID_PRE_CLASS,
            title = title,
            body = body,
            dedupSlot = "last_pre_class",
            dedupKey = dedupKey,
            scheduledTriggerMillis = triggerMs,
            openTab = WidgetUpdateHelper.TAB_WEEK,
            courseSessionId = primarySessionId
        )
    }

    private suspend fun handleNextDay(app: ScheduleApplication, intent: Intent) {
        val settings = app.preferences.getSnapshot()
        if (!settings.remindersMasterEnabled || !settings.nextDayReminderEnabled) return

        val triggerMs = intent.getLongExtra(ReminderScheduler.EXTRA_TRIGGER_MILLIS, 0L)
        val dedupKey = intent.getStringExtra(ReminderScheduler.EXTRA_DEDUP_KEY).orEmpty()

        val today = LocalDate.now()
        val tomorrow = today.plusDays(1)
        val semester = app.repository.getCurrentReminderSemesterSnapshot()
        val courses = app.repository.getCoursesSnapshot(semester.id)
        val sessions = app.repository.getSessionsSnapshot(semester.id)
        val overrides = app.repository.getOverridesSnapshot(semester.id)
        val slots = app.repository.getTimeSlotsSnapshot(semester.id)

        val ownIds = app.repository.getAllMappedSystemEventIds()
        val canReadCal = settings.calendarReadEnabled && SystemCalendarManager.hasReadPermission(app)
        val todayEvents = if (canReadCal) {
            SystemCalendarManager.queryEventsForDate(app, today, settings.selectedReadCalendarIds, ownIds)
        } else emptyList()
        val tomorrowEvents = if (canReadCal) {
            SystemCalendarManager.queryEventsForDate(app, tomorrow, settings.selectedReadCalendarIds, ownIds)
        } else emptyList()

        val agendaUseCase = ResolveDailyAgendaUseCase()
        val todayAgenda = agendaUseCase.execute(
            semester = semester,
            courses = courses,
            sessions = sessions,
            overrides = overrides,
            timeSlots = slots,
            personalEventsOnDate = todayEvents,
            targetDate = today,
            includeChineseFestivals = settings.chineseFestivalReminderEnabled,
            includeInternationalFestivals = settings.internationalFestivalReminderEnabled,
            includeSolarTerms = settings.solarTermReminderEnabled
        )
        val tomorrowAgenda = agendaUseCase.execute(
            semester = semester,
            courses = courses,
            sessions = sessions,
            overrides = overrides,
            timeSlots = slots,
            personalEventsOnDate = tomorrowEvents,
            targetDate = tomorrow,
            includeChineseFestivals = settings.chineseFestivalReminderEnabled,
            includeInternationalFestivals = settings.internationalFestivalReminderEnabled,
            includeSolarTerms = settings.solarTermReminderEnabled
        )

        // Respect the independent no-class-day reminder toggle
        if (tomorrowAgenda.courses.isEmpty() &&
            tomorrowAgenda.totalPersonalEventCount == 0 &&
            !settings.noClassDayReminderEnabled
        ) {
            return
        }

        val msg = CareMessageEngine.buildNextDayBriefing(
            todayAgenda = todayAgenda,
            tomorrowAgenda = tomorrowAgenda,
            careEnabled = settings.careCopyEnabled
        )
        ReminderNotificationHelper.postReminderIfAllowed(
            context = app,
            settings = settings,
            channelId = ReminderNotificationHelper.CHANNEL_NEXT_DAY,
            notificationId = ReminderNotificationHelper.NOTIF_ID_NEXT_DAY,
            title = msg.title,
            body = msg.body,
            dedupSlot = "last_next_day",
            dedupKey = dedupKey,
            scheduledTriggerMillis = triggerMs,
            openTab = WidgetUpdateHelper.TAB_TODAY
        )
    }

    private suspend fun handlePersonalEvent(app: ScheduleApplication, intent: Intent) {
        val settings = app.preferences.getSnapshot()
        if (!settings.remindersMasterEnabled ||
            !settings.personalEventReminderEnabled ||
            !settings.calendarReadEnabled ||
            !SystemCalendarManager.hasReadPermission(app)
        ) return

        val triggerMs = intent.getLongExtra(ReminderScheduler.EXTRA_TRIGGER_MILLIS, 0L)
        val dedupKey = intent.getStringExtra(ReminderScheduler.EXTRA_DEDUP_KEY).orEmpty()
        val eventId = intent.getLongExtra(ReminderScheduler.EXTRA_EVENT_ID, -1L)

        val today = LocalDate.now()
        val ownIds = app.repository.getAllMappedSystemEventIds()
        val events = SystemCalendarManager.queryEventsForDate(app, today, settings.selectedReadCalendarIds, ownIds)
        val semester = app.repository.getCurrentReminderSemesterSnapshot()
        val agenda = ResolveDailyAgendaUseCase().execute(
            semester = semester,
            courses = emptyList(),
            sessions = emptyList(),
            overrides = emptyList(),
            timeSlots = emptyList(),
            personalEventsOnDate = events,
            targetDate = today
        )
        val resolved = agenda.timedPersonalEvents.firstOrNull { it.event.eventId == eventId } ?: return
        val msg = CareMessageEngine.buildPersonalEventMessage(
            event = resolved,
            leadMinutes = settings.preClassLeadMinutes,
            careEnabled = settings.careCopyEnabled
        )
        ReminderNotificationHelper.postReminderIfAllowed(
            context = app,
            settings = settings,
            channelId = ReminderNotificationHelper.CHANNEL_PERSONAL_EVENT,
            notificationId = ReminderNotificationHelper.NOTIF_ID_PERSONAL_EVENT,
            title = msg.title,
            body = msg.body,
            dedupSlot = "last_personal_event",
            dedupKey = dedupKey,
            scheduledTriggerMillis = triggerMs,
            openTab = WidgetUpdateHelper.TAB_TODAY
        )
    }

    private suspend fun handleFestival(app: ScheduleApplication, intent: Intent) {
        val settings = app.preferences.getSnapshot()
        if (!settings.remindersMasterEnabled) return

        val triggerMs = intent.getLongExtra(ReminderScheduler.EXTRA_TRIGGER_MILLIS, 0L)
        val dedupKey = intent.getStringExtra(ReminderScheduler.EXTRA_DEDUP_KEY).orEmpty()
        val today = LocalDate.now()

        val ownIds = app.repository.getAllMappedSystemEventIds()
        val calEvents = if (settings.calendarReadEnabled && SystemCalendarManager.hasReadPermission(app)) {
            SystemCalendarManager.queryEventsForDate(app, today, settings.selectedReadCalendarIds, ownIds)
        } else emptyList()

        val semester = app.repository.getCurrentReminderSemesterSnapshot()
        val agenda = ResolveDailyAgendaUseCase().execute(
            semester = semester,
            courses = emptyList(),
            sessions = emptyList(),
            overrides = emptyList(),
            timeSlots = emptyList(),
            personalEventsOnDate = calEvents,
            targetDate = today,
            includeChineseFestivals = settings.chineseFestivalReminderEnabled,
            includeInternationalFestivals = settings.internationalFestivalReminderEnabled,
            includeSolarTerms = settings.solarTermReminderEnabled
        )
        if (agenda.festivals.isEmpty()) return

        // Merge same-day festivals/solar terms into ONE single calm notification
        val primary = agenda.festivals.firstOrNull { it.isSolemn }
            ?: agenda.festivals.firstOrNull { it.category != FestivalCategory.SOLAR_TERM }
            ?: agenda.festivals.first()
        val primaryMsg = CareMessageEngine.festivalMessage(primary, today, settings.careCopyEnabled)
        val extraNames = agenda.festivals.filter { it.name != primary.name }.map { it.name }
        val mergedBody = if (extraNames.isNotEmpty() && !primary.isSolemn) {
            "${primaryMsg.body}（今日亦逢：${extraNames.joinToString("、")}）"
        } else {
            primaryMsg.body
        }

        ReminderNotificationHelper.postReminderIfAllowed(
            context = app,
            settings = settings,
            channelId = ReminderNotificationHelper.CHANNEL_FESTIVAL,
            notificationId = ReminderNotificationHelper.NOTIF_ID_FESTIVAL,
            title = primaryMsg.title,
            body = mergedBody,
            dedupSlot = "last_festival",
            dedupKey = dedupKey,
            scheduledTriggerMillis = triggerMs,
            openTab = WidgetUpdateHelper.TAB_TODAY
        )
    }

    private suspend fun handleLastClass(app: ScheduleApplication, intent: Intent) {
        val settings = app.preferences.getSnapshot()
        if (!settings.remindersMasterEnabled || !settings.careCopyEnabled) return

        val triggerMs = intent.getLongExtra(ReminderScheduler.EXTRA_TRIGGER_MILLIS, 0L)
        val dedupKey = intent.getStringExtra(ReminderScheduler.EXTRA_DEDUP_KEY).orEmpty()
        val today = LocalDate.now()
        val semester = app.repository.getCurrentReminderSemesterSnapshot()
        val res = ResolveTodayScheduleUseCase().execute(
            semester = semester,
            courses = app.repository.getCoursesSnapshot(semester.id),
            sessions = app.repository.getSessionsSnapshot(semester.id),
            overrides = app.repository.getOverridesSnapshot(semester.id),
            timeSlots = app.repository.getTimeSlotsSnapshot(semester.id),
            today = today,
            now = LocalTime.MIN
        )
        if (res.items.isEmpty()) return

        val msg = CareMessageEngine.buildLastClassFinishedMessage(today, res.items.size, careEnabled = true)
        ReminderNotificationHelper.postReminderIfAllowed(
            context = app,
            settings = settings,
            channelId = ReminderNotificationHelper.CHANNEL_NEXT_DAY,
            notificationId = ReminderNotificationHelper.NOTIF_ID_LAST_CLASS,
            title = msg.title,
            body = msg.body,
            dedupSlot = "last_class_done",
            dedupKey = dedupKey,
            scheduledTriggerMillis = triggerMs,
            openTab = WidgetUpdateHelper.TAB_TODAY
        )
    }
}
