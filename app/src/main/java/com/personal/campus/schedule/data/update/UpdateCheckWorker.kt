package com.personal.campus.schedule.data.update

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.personal.campus.schedule.ScheduleApplication

/**
 * Battery-friendly periodic background worker (6h interval, requires connected network)
 * that checks public GitHub Releases for new stable versions, posts a heads-up banner
 * notification when found, and auto-downloads on Wi-Fi when enabled.
 */
class UpdateCheckWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? ScheduleApplication ?: return Result.success()
        val settings = app.preferences.getSnapshot()
        if (!settings.autoCheckUpdatesEnabled) {
            return Result.success()
        }
        return runCatching {
            app.updateManager.checkForUpdatesSuspend(
                manual = false,
                showDialogOnNew = false
            )
            Result.success()
        }.getOrDefault(Result.success())
    }
}
