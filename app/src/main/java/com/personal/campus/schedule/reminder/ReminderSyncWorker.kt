package com.personal.campus.schedule.reminder

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.personal.campus.schedule.widget.WidgetUpdateHelper

/**
 * Battery-friendly WorkManager worker that periodically reconciles scheduled reminders,
 * widgets, and (if enabled) automatic course-to-calendar sync without keeping any persistent
 * background service alive.
 */
class ReminderSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return runCatching {
            ReminderScheduler.rescheduleAllSuspend(applicationContext)
            WidgetUpdateHelper.refreshAllWidgetsSuspend(applicationContext)
            Result.success()
        }.getOrElse {
            Result.retry()
        }
    }
}
