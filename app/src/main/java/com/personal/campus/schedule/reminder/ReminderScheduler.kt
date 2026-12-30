package com.personal.campus.schedule.reminder

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.personal.campus.schedule.ScheduleApplication
import com.personal.campus.schedule.data.calendar.SystemCalendarManager
import com.personal.campus.schedule.domain.usecase.ResolveTodayScheduleUseCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.TimeUnit

/**
 * Coordinates exact/inexact [AlarmManager] alarms for time-critical reminders and
 * battery-friendly [WorkManager] periodic reconciliation (6h interval, zero foreground services).
 */
object ReminderScheduler {

    const val ACTION_PRE_CLASS = "com.personal.campus.schedule.ACTION_REMINDER_PRE_CLASS"
    const val ACTION_NEXT_DAY = "com.personal.campus.schedule.ACTION_REMINDER_NEXT_DAY"
    const val ACTION_PERSONAL_EVENT = "com.personal.campus.schedule.ACTION_REMINDER_PERSONAL_EVENT"
    const val ACTION_FESTIVAL = "com.personal.campus.schedule.ACTION_REMINDER_FESTIVAL"
    const val ACTION_LAST_CLASS = "com.personal.campus.schedule.ACTION_REMINDER_LAST_CLASS"

    const val EXTRA_TRIGGER_MILLIS = "extra_trigger_millis"
    const val EXTRA_DEDUP_KEY = "extra_dedup_key"
    const val EXTRA_SESSION_ID = "extra_session_id"
    const val EXTRA_EVENT_ID = "extra_event_id"

    private const val REQ_PRE_CLASS = 3101
    private const val REQ_NEXT_DAY = 3102
    private const val REQ_PERSONAL_EVENT = 3103
    private const val REQ_FESTIVAL = 3104
    private const val REQ_LAST_CLASS = 3105

    private const val PERIODIC_WORK_NAME = "campus_schedule_reminder_reconcile"

    private val schedulerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val rescheduleMutex = Mutex()

    fun canScheduleExactAlarms(context: Context): Boolean {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.canScheduleExactAlarms()
        } else {
            true
        }
    }

    fun ensurePeriodicReconciliation(context: Context) {
        val request = PeriodicWorkRequestBuilder<ReminderSyncWorker>(6, TimeUnit.HOURS)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    fun rescheduleAllAsync(context: Context, triggerAutoCalendarSync: Boolean = false) {
        val appCtx = context.applicationContext
        schedulerScope.launch {
            rescheduleAllSuspend(appCtx)
            if (triggerAutoCalendarSync) {
                runAutoCalendarSyncIfEnabled(appCtx)
            }
        }
    }

    suspend fun runAutoCalendarSyncIfEnabled(context: Context) {
        val app = context.applicationContext as? ScheduleApplication ?: return
        val settings = app.preferences.getSnapshot()
        if (settings.calendarWriteEnabled &&
            settings.calendarAutoSyncEnabled &&
            SystemCalendarManager.hasReadPermission(app) &&
            SystemCalendarManager.hasWritePermission(app)
        ) {
            runCatching {
                val report = SystemCalendarManager.syncCoursesToSystemCalendar(
                    context = app,
                    repository = app.repository,
                    preferredTargetCalendarId = settings.targetWriteCalendarId
                )
                if (report.success && report.targetCalendarId > 0L && settings.targetWriteCalendarId <= 0L) {
                    app.preferences.setTargetWriteCalendarId(report.targetCalendarId)
                }
            }
        }
    }

    suspend fun rescheduleAllSuspend(context: Context) = rescheduleMutex.withLock {
        val app = context.applicationContext as? ScheduleApplication ?: return@withLock
        val settings = app.preferences.getSnapshot()
        ReminderNotificationHelper.syncChannelsForSettings(app, settings)
        ensurePeriodicReconciliation(app)

        if (!settings.remindersMasterEnabled) {
            cancelAllAlarms(app)
            return@withLock
        }

        val now = LocalDateTime.now()
        val today = now.toLocalDate()
        val semester = app.repository.getCurrentReminderSemesterSnapshot()
        val courses = app.repository.getCoursesSnapshot(semester.id)
        val sessions = app.repository.getSessionsSnapshot(semester.id)
        val overrides = app.repository.getOverridesSnapshot(semester.id)
        val timeSlots = app.repository.getTimeSlotsSnapshot(semester.id)

        // 1. Pre-class reminder (supports simultaneous classes & near-class reschedule catch-up)
        if (settings.preClassReminderEnabled) {
            val lastDeliveredPreKey = ReminderNotificationHelper.getLastDeliveredKey(app, "last_pre_class")
            val nextPre = ReminderSchedulePlanner.findNextPreClassAlarm(
                semester = semester,
                courses = courses,
                sessions = sessions,
                overrides = overrides,
                timeSlots = timeSlots,
                leadMinutes = settings.preClassLeadMinutes,
                nowDateTime = now,
                lastDeliveredDedupKey = lastDeliveredPreKey
            )
            if (nextPre != null) {
                scheduleAlarm(
                    context = app,
                    requestCode = REQ_PRE_CLASS,
                    action = ACTION_PRE_CLASS,
                    triggerAtMillis = nextPre.triggerEpochMillis,
                    dedupKey = nextPre.dedupKey,
                    sessionId = nextPre.course.item.sessionId
                )
            } else {
                cancelAlarm(app, REQ_PRE_CLASS, ACTION_PRE_CLASS)
            }
        } else {
            cancelAlarm(app, REQ_PRE_CLASS, ACTION_PRE_CLASS)
        }

        // 2. Evening next-day briefing (default 21:30)
        if (settings.nextDayReminderEnabled) {
            val nextTrigger = ReminderSchedulePlanner.nextDailyTriggerMillis(
                minuteOfDay = settings.nextDayReminderMinuteOfDay,
                nowDateTime = now
            )
            val targetDate = java.time.Instant.ofEpochMilli(nextTrigger)
                .atZone(java.time.ZoneId.systemDefault()).toLocalDate()
            scheduleAlarm(
                context = app,
                requestCode = REQ_NEXT_DAY,
                action = ACTION_NEXT_DAY,
                triggerAtMillis = nextTrigger,
                dedupKey = "nextday:$targetDate:${settings.nextDayReminderMinuteOfDay}"
            )
        } else {
            cancelAlarm(app, REQ_NEXT_DAY, ACTION_NEXT_DAY)
        }

        // 3. Personal calendar event reminder
        if (settings.personalEventReminderEnabled &&
            settings.calendarReadEnabled &&
            SystemCalendarManager.hasReadPermission(app)
        ) {
            val ownIds = app.repository.getAllMappedSystemEventIds()
            val todayEvents = SystemCalendarManager.queryEventsForDate(
                app, today, settings.selectedReadCalendarIds, ownIds
            )
            val tomorrowEvents = SystemCalendarManager.queryEventsForDate(
                app, today.plusDays(1), settings.selectedReadCalendarIds, ownIds
            )
            val nextEvent = ReminderSchedulePlanner.findNextPersonalEventAlarm(
                events = todayEvents + tomorrowEvents,
                leadMinutes = settings.preClassLeadMinutes,
                nowEpochMillis = System.currentTimeMillis()
            )
            if (nextEvent != null) {
                scheduleAlarm(
                    context = app,
                    requestCode = REQ_PERSONAL_EVENT,
                    action = ACTION_PERSONAL_EVENT,
                    triggerAtMillis = nextEvent.triggerEpochMillis,
                    dedupKey = nextEvent.dedupKey,
                    eventId = nextEvent.event.eventId
                )
            } else {
                cancelAlarm(app, REQ_PERSONAL_EVENT, ACTION_PERSONAL_EVENT)
            }
        } else {
            cancelAlarm(app, REQ_PERSONAL_EVENT, ACTION_PERSONAL_EVENT)
        }

        // 4. Morning festival & 24 solar-term greeting (08:30 daily check; merged into 1 notification)
        val anyFestivalEnabled = settings.chineseFestivalReminderEnabled ||
            settings.internationalFestivalReminderEnabled ||
            settings.solarTermReminderEnabled
        if (anyFestivalEnabled) {
            val festTrigger = ReminderSchedulePlanner.nextDailyTriggerMillis(
                minuteOfDay = 8 * 60 + 30,
                nowDateTime = now
            )
            val triggerDate = java.time.Instant.ofEpochMilli(festTrigger)
                .atZone(java.time.ZoneId.systemDefault()).toLocalDate()
            scheduleAlarm(
                context = app,
                requestCode = REQ_FESTIVAL,
                action = ACTION_FESTIVAL,
                triggerAtMillis = festTrigger,
                dedupKey = "festival:$triggerDate"
            )
        } else {
            cancelAlarm(app, REQ_FESTIVAL, ACTION_FESTIVAL)
        }

        // 5. End-of-last-class warm care notification (only when care copy enabled and today has remaining classes)
        if (settings.careCopyEnabled) {
            val todaySchedule = ResolveTodayScheduleUseCase().execute(
                semester = semester,
                courses = courses,
                sessions = sessions,
                overrides = overrides,
                timeSlots = timeSlots,
                today = today,
                now = LocalTime.MIN
            )
            val lastEndMs = ReminderSchedulePlanner.findTodayLastClassEndMillis(
                todayCourses = todaySchedule.items,
                today = today,
                nowDateTime = now
            )
            if (lastEndMs != null) {
                scheduleAlarm(
                    context = app,
                    requestCode = REQ_LAST_CLASS,
                    action = ACTION_LAST_CLASS,
                    triggerAtMillis = lastEndMs,
                    dedupKey = "lastclass:$today:$lastEndMs"
                )
            } else {
                cancelAlarm(app, REQ_LAST_CLASS, ACTION_LAST_CLASS)
            }
        } else {
            cancelAlarm(app, REQ_LAST_CLASS, ACTION_LAST_CLASS)
        }
    }

    fun cancelAllAlarms(context: Context) {
        cancelAlarm(context, REQ_PRE_CLASS, ACTION_PRE_CLASS)
        cancelAlarm(context, REQ_NEXT_DAY, ACTION_NEXT_DAY)
        cancelAlarm(context, REQ_PERSONAL_EVENT, ACTION_PERSONAL_EVENT)
        cancelAlarm(context, REQ_FESTIVAL, ACTION_FESTIVAL)
        cancelAlarm(context, REQ_LAST_CLASS, ACTION_LAST_CLASS)
    }

    @SuppressLint("ScheduleExactAlarm")
    private fun scheduleAlarm(
        context: Context,
        requestCode: Int,
        action: String,
        triggerAtMillis: Long,
        dedupKey: String,
        sessionId: Long = -1L,
        eventId: Long = -1L
    ) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            this.action = action
            putExtra(EXTRA_TRIGGER_MILLIS, triggerAtMillis)
            putExtra(EXTRA_DEDUP_KEY, dedupKey)
            if (sessionId > 0L) putExtra(EXTRA_SESSION_ID, sessionId)
            if (eventId > 0L) putExtra(EXTRA_EVENT_ID, eventId)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        runCatching {
            if (canScheduleExactAlarms(context)) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            }
        }
    }

    private fun cancelAlarm(context: Context, requestCode: Int, action: String) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, ReminderReceiver::class.java).apply { this.action = action }
        val pi = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        ) ?: return
        am.cancel(pi)
        pi.cancel()
    }
}
