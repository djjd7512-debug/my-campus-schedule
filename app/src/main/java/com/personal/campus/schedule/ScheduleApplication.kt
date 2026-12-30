package com.personal.campus.schedule

import android.app.Application
import com.personal.campus.schedule.data.local.database.ScheduleDatabase
import com.personal.campus.schedule.data.preferences.AppPreferences
import com.personal.campus.schedule.data.repository.ScheduleRepository
import com.personal.campus.schedule.data.update.AppUpdateManager
import com.personal.campus.schedule.reminder.ReminderNotificationHelper
import com.personal.campus.schedule.reminder.ReminderScheduler
import com.personal.campus.schedule.widget.WidgetUpdateHelper

class ScheduleApplication : Application() {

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
        WidgetUpdateHelper.scheduleMidnightRefresh(this)
        ReminderScheduler.rescheduleAllAsync(this)
        updateManager.triggerStartupCheckIfEnabled()
    }
}
