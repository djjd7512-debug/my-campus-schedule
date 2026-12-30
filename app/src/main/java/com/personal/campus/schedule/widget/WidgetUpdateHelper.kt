package com.personal.campus.schedule.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.personal.campus.schedule.ScheduleApplication
import com.personal.campus.schedule.domain.usecase.ResolveTodayScheduleUseCase
import com.personal.campus.schedule.domain.usecase.TodayScheduleResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

object WidgetUpdateHelper {

    const val ACTION_MIDNIGHT_REFRESH = "com.personal.campus.schedule.ACTION_MIDNIGHT_WIDGET_REFRESH"
    const val EXTRA_OPEN_TAB = "open_tab"
    const val EXTRA_COURSE_SESSION_ID = "course_session_id"
    const val TAB_TODAY = "today"
    const val TAB_WEEK = "week"

    private val widgetScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val widgetRefreshMutex = Mutex()

    fun refreshAllWidgets(context: Context) {
        val appContext = context.applicationContext
        widgetScope.launch {
            refreshAllWidgetsSuspend(appContext)
        }
    }

    suspend fun refreshAllWidgetsSuspend(context: Context) = widgetRefreshMutex.withLock {
        val appContext = context.applicationContext
        val manager = AppWidgetManager.getInstance(appContext) ?: return@withLock
        val todayResult = loadTodaySchedule(appContext)

        val nextIds = manager.getAppWidgetIds(
            ComponentName(appContext, NextCourseWidgetProvider::class.java)
        )
        if (nextIds.isNotEmpty()) {
            NextCourseWidgetProvider.updateWidgets(appContext, manager, nextIds, todayResult)
        }

        val todayIds = manager.getAppWidgetIds(
            ComponentName(appContext, TodayCoursesWidgetProvider::class.java)
        )
        if (todayIds.isNotEmpty()) {
            TodayCoursesWidgetProvider.updateWidgets(appContext, manager, todayIds, todayResult)
        }
    }

    suspend fun loadTodaySchedule(
        context: Context,
        today: LocalDate = LocalDate.now(),
        now: LocalTime = LocalTime.now()
    ): TodayScheduleResult {
        val app = context.applicationContext as ScheduleApplication
        val repo = app.repository
        val semester = repo.getCurrentReminderSemesterSnapshot()
        val courses = repo.getCoursesSnapshot(semester.id)
        val sessions = repo.getSessionsSnapshot(semester.id)
        val overrides = repo.getOverridesSnapshot(semester.id)
        val timeSlots = repo.getTimeSlotsSnapshot(semester.id)
        return ResolveTodayScheduleUseCase().execute(
            semester = semester,
            courses = courses,
            sessions = sessions,
            overrides = overrides,
            timeSlots = timeSlots,
            today = today,
            now = now
        )
    }

    /**
     * Schedules an inexact wake-up shortly after midnight (00:05) so widgets update promptly
     * when the calendar date rolls over, without requiring exact alarm permissions.
     */
    fun scheduleMidnightRefresh(context: Context) {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(appContext, WidgetDateChangeReceiver::class.java).apply {
            action = ACTION_MIDNIGHT_REFRESH
        }
        val pi = PendingIntent.getBroadcast(
            appContext,
            4001,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val nextMidnightMillis = LocalDate.now()
            .plusDays(1)
            .atTime(0, 5)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()

        runCatching {
            alarmManager.setInexactRepeating(
                AlarmManager.RTC,
                nextMidnightMillis,
                AlarmManager.INTERVAL_DAY,
                pi
            )
        }
    }
}
