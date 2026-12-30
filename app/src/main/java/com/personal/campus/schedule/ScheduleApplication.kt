package com.personal.campus.schedule

import android.app.Application
import com.personal.campus.schedule.data.local.database.ScheduleDatabase
import com.personal.campus.schedule.data.preferences.AppPreferences
import com.personal.campus.schedule.data.repository.ScheduleRepository
import com.personal.campus.schedule.data.update.AppUpdateManager
import com.personal.campus.schedule.reminder.ReminderScheduler
import com.personal.campus.schedule.widget.WidgetUpdateHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class ScheduleApplication : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var database: ScheduleDatabase
        private set

    lateinit var repository: ScheduleRepository
        private set

    lateinit var preferences: AppPreferences
        private set

    lateinit var updateManager: AppUpdateManager
        private set

    override fun onCreate() {
        super.onCreate()
        database = ScheduleDatabase.getInstance(this)
        repository = ScheduleRepository(database)
        preferences = AppPreferences(this)
        updateManager = AppUpdateManager(this, preferences)
        appScope.launch {
            runCatching {
                repository.ensureInitialized()
                val settings = preferences.getSnapshot()
                if (!settings.migratedSemesterCustomFlagsV15) {
                    repository.migrateLegacyCustomizationFlagsIfNeeded(
                        legacyStartDate = settings.userCustomizedStartDate,
                        legacyTimeSlots = settings.userCustomizedTimeSlots
                    )
                    preferences.markMigratedSemesterCustomFlagsV15()
                }
            }
        }
        WidgetUpdateHelper.scheduleMidnightRefresh(this)
        ReminderScheduler.rescheduleAllAsync(this)
        updateManager.triggerStartupCheckIfEnabled()
    }
}
