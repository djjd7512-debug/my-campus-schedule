package com.personal.campus.schedule.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.personal.campus.schedule.data.update.UpdateRoutePreference
import com.personal.campus.schedule.domain.model.GlassEffectMode
import com.personal.campus.schedule.domain.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.scheduleDataStore: DataStore<Preferences> by preferencesDataStore(name = "app_settings")

data class UserSettings(
    // V1.0 / V1.1 existing appearance preferences
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val showNonCurrentWeek: Boolean = false,
    val glassEffectMode: GlassEffectMode = GlassEffectMode.AUTO,
    // V1.2 System Calendar preferences
    val calendarReadEnabled: Boolean = false,
    val calendarWriteEnabled: Boolean = false,
    val calendarAutoSyncEnabled: Boolean = true,
    val selectedReadCalendarIds: Set<Long> = emptySet(),
    val targetWriteCalendarId: Long = -1L,
    // V1.2 Smart Reminder & Humanistic Care preferences
    val remindersMasterEnabled: Boolean = true,
    val nextDayReminderEnabled: Boolean = true,
    val nextDayReminderMinuteOfDay: Int = 21 * 60 + 30, // 21:30 default
    val preClassReminderEnabled: Boolean = true,
    val preClassLeadMinutes: Int = 15,
    val personalEventReminderEnabled: Boolean = true,
    val noClassDayReminderEnabled: Boolean = true,
    val chineseFestivalReminderEnabled: Boolean = true,
    val internationalFestivalReminderEnabled: Boolean = true,
    val solarTermReminderEnabled: Boolean = true,
    val careCopyEnabled: Boolean = true,
    val festivalDecorationEnabled: Boolean = true,
    val festivalAnimationEnabled: Boolean = true,
    val festivalPreviewThemeId: String = "",
    val quietHoursEnabled: Boolean = false,
    val quietStartMinuteOfDay: Int = 23 * 60, // 23:00
    val quietEndMinuteOfDay: Int = 7 * 60,    // 07:00
    // V1.2.1 Heads-up banner notification controls (independent banner / sound / vibration)
    val notificationBannerEnabled: Boolean = true,
    val notificationSoundEnabled: Boolean = true,
    val notificationVibrationEnabled: Boolean = true,
    // V1.2.1 GitHub Releases online update preferences
    val autoCheckUpdatesEnabled: Boolean = true,
    val wifiOnlyAutoDownload: Boolean = true,
    val skippedUpdateTag: String = "",
    val lastUpdateCheckEpochMs: Long = 0L,
    val lastNotifiedUpdateTag: String = "",
    // V1.3.0 User manual calibration protection (prevents silent overwrite during auto-sync)
    val userCustomizedStartDate: Boolean = false,
    val userCustomizedTimeSlots: Boolean = false,
    // V1.4.0 Native SMS auth optional account remember (default OFF; NEVER stores password or SMS code)
    // and persistent SMS cooldown timestamp (survives screen recreation / process restart)
    val rememberAuthAccount: Boolean = false,
    val savedAuthAccount: String = "",
    val smsCooldownUntilEpochMs: Long = 0L,
    // V1.4.1 Multi-source update route preference & independent last-working-route caches
    val updateRoutePreference: UpdateRoutePreference = UpdateRoutePreference.AUTO,
    val lastWorkingCheckRouteId: String = "",
    val lastWorkingCheckRouteAtMs: Long = 0L,
    val lastWorkingDownloadRouteId: String = "",
    val lastWorkingDownloadRouteAtMs: Long = 0L,
    // V1.5.0 One-time bridge flag for legacy global customization protection -> per-semester Room columns
    val migratedSemesterCustomFlagsV15: Boolean = false
) {
    fun formatMinuteOfDay(minutes: Int): String {
        val clamped = minutes.coerceIn(0, 23 * 60 + 59)
        return "%02d:%02d".format(clamped / 60, clamped % 60)
    }

    val nextDayReminderTimeText: String get() = formatMinuteOfDay(nextDayReminderMinuteOfDay)
    val quietStartText: String get() = formatMinuteOfDay(quietStartMinuteOfDay)
    val quietEndText: String get() = formatMinuteOfDay(quietEndMinuteOfDay)
}

class AppPreferences(private val context: Context) {

    private object Keys {
        val THEME_MODE = intPreferencesKey("theme_mode")
        val SHOW_NON_CURRENT_WEEK = booleanPreferencesKey("show_non_current_week")
        val GLASS_EFFECT_MODE = intPreferencesKey("glass_effect_mode")

        val CALENDAR_READ_ENABLED = booleanPreferencesKey("calendar_read_enabled")
        val CALENDAR_WRITE_ENABLED = booleanPreferencesKey("calendar_write_enabled")
        val CALENDAR_AUTO_SYNC_ENABLED = booleanPreferencesKey("calendar_auto_sync_enabled")
        val SELECTED_READ_CALENDAR_IDS = stringSetPreferencesKey("selected_read_calendar_ids")
        val TARGET_WRITE_CALENDAR_ID = longPreferencesKey("target_write_calendar_id")

        val REMINDERS_MASTER_ENABLED = booleanPreferencesKey("reminders_master_enabled")
        val NEXT_DAY_REMINDER_ENABLED = booleanPreferencesKey("next_day_reminder_enabled")
        val NEXT_DAY_REMINDER_MIN = intPreferencesKey("next_day_reminder_minute")
        val PRE_CLASS_REMINDER_ENABLED = booleanPreferencesKey("pre_class_reminder_enabled")
        val PRE_CLASS_LEAD_MINUTES = intPreferencesKey("pre_class_lead_minutes")
        val PERSONAL_EVENT_REMINDER_ENABLED = booleanPreferencesKey("personal_event_reminder_enabled")
        val NO_CLASS_DAY_REMINDER_ENABLED = booleanPreferencesKey("no_class_day_reminder_enabled")
        val CHINESE_FESTIVAL_REMINDER_ENABLED = booleanPreferencesKey("chinese_festival_reminder_enabled")
        val INTERNATIONAL_FESTIVAL_REMINDER_ENABLED = booleanPreferencesKey("international_festival_reminder_enabled")
        val SOLAR_TERM_REMINDER_ENABLED = booleanPreferencesKey("solar_term_reminder_enabled")
        val CARE_COPY_ENABLED = booleanPreferencesKey("care_copy_enabled")
        val FESTIVAL_DECORATION_ENABLED = booleanPreferencesKey("festival_decoration_enabled")
        val FESTIVAL_ANIMATION_ENABLED = booleanPreferencesKey("festival_animation_enabled")
        val FESTIVAL_PREVIEW_THEME_ID = stringPreferencesKey("festival_preview_theme_id")
        val QUIET_HOURS_ENABLED = booleanPreferencesKey("quiet_hours_enabled")
        val QUIET_START_MIN = intPreferencesKey("quiet_start_minute")
        val QUIET_END_MIN = intPreferencesKey("quiet_end_minute")

        val NOTIFICATION_BANNER_ENABLED = booleanPreferencesKey("notification_banner_enabled")
        val NOTIFICATION_SOUND_ENABLED = booleanPreferencesKey("notification_sound_enabled")
        val NOTIFICATION_VIBRATION_ENABLED = booleanPreferencesKey("notification_vibration_enabled")

        val AUTO_CHECK_UPDATES_ENABLED = booleanPreferencesKey("auto_check_updates_enabled")
        val WIFI_ONLY_AUTO_DOWNLOAD = booleanPreferencesKey("wifi_only_auto_download")
        val SKIPPED_UPDATE_TAG = stringPreferencesKey("skipped_update_tag")
        val LAST_UPDATE_CHECK_EPOCH_MS = longPreferencesKey("last_update_check_epoch_ms")
        val LAST_NOTIFIED_UPDATE_TAG = stringPreferencesKey("last_notified_update_tag")

        val USER_CUSTOMIZED_START_DATE = booleanPreferencesKey("user_customized_start_date")
        val USER_CUSTOMIZED_TIME_SLOTS = booleanPreferencesKey("user_customized_time_slots")

        val REMEMBER_AUTH_ACCOUNT = booleanPreferencesKey("remember_auth_account")
        val SAVED_AUTH_ACCOUNT = stringPreferencesKey("saved_auth_account")
        val SMS_COOLDOWN_UNTIL_EPOCH_MS = longPreferencesKey("sms_cooldown_until_epoch_ms")

        val UPDATE_ROUTE_PREFERENCE = stringPreferencesKey("update_route_preference")
        val LAST_WORKING_CHECK_ROUTE_ID = stringPreferencesKey("last_working_check_route_id")
        val LAST_WORKING_CHECK_ROUTE_AT_MS = longPreferencesKey("last_working_check_route_at_ms")
        val LAST_WORKING_DOWNLOAD_ROUTE_ID = stringPreferencesKey("last_working_download_route_id")
        val LAST_WORKING_DOWNLOAD_ROUTE_AT_MS = longPreferencesKey("last_working_download_route_at_ms")

        val MIGRATED_SEMESTER_CUSTOM_FLAGS_V15 = booleanPreferencesKey("migrated_semester_custom_flags_v15")
    }

    val settingsFlow: Flow<UserSettings> = context.scheduleDataStore.data.map { prefs ->
        val modeOrdinal = prefs[Keys.THEME_MODE] ?: ThemeMode.SYSTEM.ordinal
        val mode = ThemeMode.entries.getOrElse(modeOrdinal) { ThemeMode.SYSTEM }
        val glassOrdinal = prefs[Keys.GLASS_EFFECT_MODE] ?: GlassEffectMode.AUTO.ordinal
        val glassMode = GlassEffectMode.entries.getOrElse(glassOrdinal) { GlassEffectMode.AUTO }
        val readIds = prefs[Keys.SELECTED_READ_CALENDAR_IDS]
            ?.mapNotNull { it.toLongOrNull() }
            ?.toSet()
            ?: emptySet()

        UserSettings(
            themeMode = mode,
            showNonCurrentWeek = prefs[Keys.SHOW_NON_CURRENT_WEEK] ?: false,
            glassEffectMode = glassMode,
            calendarReadEnabled = prefs[Keys.CALENDAR_READ_ENABLED] ?: false,
            calendarWriteEnabled = prefs[Keys.CALENDAR_WRITE_ENABLED] ?: false,
            calendarAutoSyncEnabled = prefs[Keys.CALENDAR_AUTO_SYNC_ENABLED] ?: true,
            selectedReadCalendarIds = readIds,
            targetWriteCalendarId = prefs[Keys.TARGET_WRITE_CALENDAR_ID] ?: -1L,
            remindersMasterEnabled = prefs[Keys.REMINDERS_MASTER_ENABLED] ?: true,
            nextDayReminderEnabled = prefs[Keys.NEXT_DAY_REMINDER_ENABLED] ?: true,
            nextDayReminderMinuteOfDay = prefs[Keys.NEXT_DAY_REMINDER_MIN] ?: (21 * 60 + 30),
            preClassReminderEnabled = prefs[Keys.PRE_CLASS_REMINDER_ENABLED] ?: true,
            preClassLeadMinutes = prefs[Keys.PRE_CLASS_LEAD_MINUTES] ?: 15,
            personalEventReminderEnabled = prefs[Keys.PERSONAL_EVENT_REMINDER_ENABLED] ?: true,
            noClassDayReminderEnabled = prefs[Keys.NO_CLASS_DAY_REMINDER_ENABLED] ?: true,
            chineseFestivalReminderEnabled = prefs[Keys.CHINESE_FESTIVAL_REMINDER_ENABLED] ?: true,
            internationalFestivalReminderEnabled = prefs[Keys.INTERNATIONAL_FESTIVAL_REMINDER_ENABLED] ?: true,
            solarTermReminderEnabled = prefs[Keys.SOLAR_TERM_REMINDER_ENABLED] ?: true,
            careCopyEnabled = prefs[Keys.CARE_COPY_ENABLED] ?: true,
            festivalDecorationEnabled = prefs[Keys.FESTIVAL_DECORATION_ENABLED] ?: true,
            festivalAnimationEnabled = prefs[Keys.FESTIVAL_ANIMATION_ENABLED] ?: true,
            festivalPreviewThemeId = prefs[Keys.FESTIVAL_PREVIEW_THEME_ID].orEmpty(),
            quietHoursEnabled = prefs[Keys.QUIET_HOURS_ENABLED] ?: false,
            quietStartMinuteOfDay = prefs[Keys.QUIET_START_MIN] ?: (23 * 60),
            quietEndMinuteOfDay = prefs[Keys.QUIET_END_MIN] ?: (7 * 60),
            notificationBannerEnabled = prefs[Keys.NOTIFICATION_BANNER_ENABLED] ?: true,
            notificationSoundEnabled = prefs[Keys.NOTIFICATION_SOUND_ENABLED] ?: true,
            notificationVibrationEnabled = prefs[Keys.NOTIFICATION_VIBRATION_ENABLED] ?: true,
            autoCheckUpdatesEnabled = prefs[Keys.AUTO_CHECK_UPDATES_ENABLED] ?: true,
            wifiOnlyAutoDownload = prefs[Keys.WIFI_ONLY_AUTO_DOWNLOAD] ?: true,
            skippedUpdateTag = prefs[Keys.SKIPPED_UPDATE_TAG].orEmpty(),
            lastUpdateCheckEpochMs = prefs[Keys.LAST_UPDATE_CHECK_EPOCH_MS] ?: 0L,
            lastNotifiedUpdateTag = prefs[Keys.LAST_NOTIFIED_UPDATE_TAG].orEmpty(),
            userCustomizedStartDate = prefs[Keys.USER_CUSTOMIZED_START_DATE] ?: false,
            userCustomizedTimeSlots = prefs[Keys.USER_CUSTOMIZED_TIME_SLOTS] ?: false,
            rememberAuthAccount = prefs[Keys.REMEMBER_AUTH_ACCOUNT] ?: false,
            savedAuthAccount = if (prefs[Keys.REMEMBER_AUTH_ACCOUNT] == true) {
                prefs[Keys.SAVED_AUTH_ACCOUNT].orEmpty()
            } else {
                ""
            },
            smsCooldownUntilEpochMs = prefs[Keys.SMS_COOLDOWN_UNTIL_EPOCH_MS] ?: 0L,
            updateRoutePreference = UpdateRoutePreference.fromId(prefs[Keys.UPDATE_ROUTE_PREFERENCE]),
            lastWorkingCheckRouteId = prefs[Keys.LAST_WORKING_CHECK_ROUTE_ID].orEmpty(),
            lastWorkingCheckRouteAtMs = prefs[Keys.LAST_WORKING_CHECK_ROUTE_AT_MS] ?: 0L,
            lastWorkingDownloadRouteId = prefs[Keys.LAST_WORKING_DOWNLOAD_ROUTE_ID].orEmpty(),
            lastWorkingDownloadRouteAtMs = prefs[Keys.LAST_WORKING_DOWNLOAD_ROUTE_AT_MS] ?: 0L,
            migratedSemesterCustomFlagsV15 = prefs[Keys.MIGRATED_SEMESTER_CUSTOM_FLAGS_V15] ?: false
        )
    }

    suspend fun getSnapshot(): UserSettings = settingsFlow.first()

    suspend fun setThemeMode(mode: ThemeMode) {
        context.scheduleDataStore.edit { it[Keys.THEME_MODE] = mode.ordinal }
    }

    suspend fun setShowNonCurrentWeek(enabled: Boolean) {
        context.scheduleDataStore.edit { it[Keys.SHOW_NON_CURRENT_WEEK] = enabled }
    }

    suspend fun setGlassEffectMode(mode: GlassEffectMode) {
        context.scheduleDataStore.edit { it[Keys.GLASS_EFFECT_MODE] = mode.ordinal }
    }

    suspend fun setCalendarReadEnabled(enabled: Boolean) {
        context.scheduleDataStore.edit { it[Keys.CALENDAR_READ_ENABLED] = enabled }
    }

    suspend fun setCalendarWriteEnabled(enabled: Boolean) {
        context.scheduleDataStore.edit { it[Keys.CALENDAR_WRITE_ENABLED] = enabled }
    }

    suspend fun setCalendarAutoSyncEnabled(enabled: Boolean) {
        context.scheduleDataStore.edit { it[Keys.CALENDAR_AUTO_SYNC_ENABLED] = enabled }
    }

    suspend fun setSelectedReadCalendarIds(ids: Set<Long>) {
        context.scheduleDataStore.edit {
            it[Keys.SELECTED_READ_CALENDAR_IDS] = ids.map { id -> id.toString() }.toSet()
        }
    }

    suspend fun setTargetWriteCalendarId(calendarId: Long) {
        context.scheduleDataStore.edit { it[Keys.TARGET_WRITE_CALENDAR_ID] = calendarId }
    }

    suspend fun setRemindersMasterEnabled(enabled: Boolean) {
        context.scheduleDataStore.edit { it[Keys.REMINDERS_MASTER_ENABLED] = enabled }
    }

    suspend fun setNextDayReminderEnabled(enabled: Boolean) {
        context.scheduleDataStore.edit { it[Keys.NEXT_DAY_REMINDER_ENABLED] = enabled }
    }

    suspend fun setNextDayReminderMinuteOfDay(minuteOfDay: Int) {
        context.scheduleDataStore.edit {
            it[Keys.NEXT_DAY_REMINDER_MIN] = minuteOfDay.coerceIn(0, 23 * 60 + 59)
        }
    }

    suspend fun setPreClassReminderEnabled(enabled: Boolean) {
        context.scheduleDataStore.edit { it[Keys.PRE_CLASS_REMINDER_ENABLED] = enabled }
    }

    suspend fun setPreClassLeadMinutes(minutes: Int) {
        context.scheduleDataStore.edit {
            it[Keys.PRE_CLASS_LEAD_MINUTES] = minutes.coerceIn(5, 90)
        }
    }

    suspend fun setPersonalEventReminderEnabled(enabled: Boolean) {
        context.scheduleDataStore.edit { it[Keys.PERSONAL_EVENT_REMINDER_ENABLED] = enabled }
    }

    suspend fun setNoClassDayReminderEnabled(enabled: Boolean) {
        context.scheduleDataStore.edit { it[Keys.NO_CLASS_DAY_REMINDER_ENABLED] = enabled }
    }

    suspend fun setChineseFestivalReminderEnabled(enabled: Boolean) {
        context.scheduleDataStore.edit { it[Keys.CHINESE_FESTIVAL_REMINDER_ENABLED] = enabled }
    }

    suspend fun setInternationalFestivalReminderEnabled(enabled: Boolean) {
        context.scheduleDataStore.edit { it[Keys.INTERNATIONAL_FESTIVAL_REMINDER_ENABLED] = enabled }
    }

    suspend fun setSolarTermReminderEnabled(enabled: Boolean) {
        context.scheduleDataStore.edit { it[Keys.SOLAR_TERM_REMINDER_ENABLED] = enabled }
    }

    suspend fun setCareCopyEnabled(enabled: Boolean) {
        context.scheduleDataStore.edit { it[Keys.CARE_COPY_ENABLED] = enabled }
    }

    suspend fun setFestivalDecorationEnabled(enabled: Boolean) {
        context.scheduleDataStore.edit { it[Keys.FESTIVAL_DECORATION_ENABLED] = enabled }
    }

    suspend fun setFestivalAnimationEnabled(enabled: Boolean) {
        context.scheduleDataStore.edit { it[Keys.FESTIVAL_ANIMATION_ENABLED] = enabled }
    }

    suspend fun setFestivalPreviewThemeId(themeId: String) {
        context.scheduleDataStore.edit { it[Keys.FESTIVAL_PREVIEW_THEME_ID] = themeId.trim() }
    }

    suspend fun setQuietHoursEnabled(enabled: Boolean) {
        context.scheduleDataStore.edit { it[Keys.QUIET_HOURS_ENABLED] = enabled }
    }

    suspend fun setQuietHoursRange(startMinute: Int, endMinute: Int) {
        context.scheduleDataStore.edit {
            it[Keys.QUIET_START_MIN] = startMinute.coerceIn(0, 23 * 60 + 59)
            it[Keys.QUIET_END_MIN] = endMinute.coerceIn(0, 23 * 60 + 59)
        }
    }

    suspend fun setNotificationBannerEnabled(enabled: Boolean) {
        context.scheduleDataStore.edit { it[Keys.NOTIFICATION_BANNER_ENABLED] = enabled }
    }

    suspend fun setNotificationSoundEnabled(enabled: Boolean) {
        context.scheduleDataStore.edit { it[Keys.NOTIFICATION_SOUND_ENABLED] = enabled }
    }

    suspend fun setNotificationVibrationEnabled(enabled: Boolean) {
        context.scheduleDataStore.edit { it[Keys.NOTIFICATION_VIBRATION_ENABLED] = enabled }
    }

    suspend fun setAutoCheckUpdatesEnabled(enabled: Boolean) {
        context.scheduleDataStore.edit { it[Keys.AUTO_CHECK_UPDATES_ENABLED] = enabled }
    }

    suspend fun setWifiOnlyAutoDownload(enabled: Boolean) {
        context.scheduleDataStore.edit { it[Keys.WIFI_ONLY_AUTO_DOWNLOAD] = enabled }
    }

    suspend fun setSkippedUpdateTag(tag: String) {
        context.scheduleDataStore.edit { it[Keys.SKIPPED_UPDATE_TAG] = tag.trim() }
    }

    suspend fun setLastUpdateCheckEpochMs(epochMs: Long) {
        context.scheduleDataStore.edit { it[Keys.LAST_UPDATE_CHECK_EPOCH_MS] = epochMs }
    }

    suspend fun setLastNotifiedUpdateTag(tag: String) {
        context.scheduleDataStore.edit { it[Keys.LAST_NOTIFIED_UPDATE_TAG] = tag.trim() }
    }

    suspend fun setUserCustomizedStartDate(customized: Boolean) {
        context.scheduleDataStore.edit { it[Keys.USER_CUSTOMIZED_START_DATE] = customized }
    }

    suspend fun setUserCustomizedTimeSlots(customized: Boolean) {
        context.scheduleDataStore.edit { it[Keys.USER_CUSTOMIZED_TIME_SLOTS] = customized }
    }

    /**
     * Opt-in account remember (student ID or mobile ONLY; default OFF).
     * Disabling immediately wipes any stored account identifier.
     * Passwords and SMS verification codes are NEVER persisted anywhere.
     */
    suspend fun setRememberAuthAccount(remember: Boolean, accountToSave: String = "") {
        context.scheduleDataStore.edit { prefs ->
            prefs[Keys.REMEMBER_AUTH_ACCOUNT] = remember
            if (remember) {
                val cleaned = accountToSave.trim()
                if (cleaned.isNotEmpty()) {
                    prefs[Keys.SAVED_AUTH_ACCOUNT] = cleaned
                }
            } else {
                prefs.remove(Keys.SAVED_AUTH_ACCOUNT)
            }
        }
    }

    suspend fun clearSavedAuthAccount() {
        context.scheduleDataStore.edit { prefs ->
            prefs[Keys.REMEMBER_AUTH_ACCOUNT] = false
            prefs.remove(Keys.SAVED_AUTH_ACCOUNT)
        }
    }

    /**
     * Persists the SMS send cooldown deadline so screen recreation or app restart
     * can NEVER reset or bypass SMS sending rate limits.
     */
    suspend fun updateSmsCooldownUntil(cooldownUntilEpochMs: Long) {
        context.scheduleDataStore.edit { prefs ->
            val current = prefs[Keys.SMS_COOLDOWN_UNTIL_EPOCH_MS] ?: 0L
            if (cooldownUntilEpochMs > current) {
                prefs[Keys.SMS_COOLDOWN_UNTIL_EPOCH_MS] = cooldownUntilEpochMs
            }
        }
    }

    suspend fun setUpdateRoutePreference(preference: UpdateRoutePreference) {
        context.scheduleDataStore.edit { it[Keys.UPDATE_ROUTE_PREFERENCE] = preference.id }
    }

    suspend fun saveLastWorkingCheckRoute(routeId: String, timestampMs: Long = System.currentTimeMillis()) {
        context.scheduleDataStore.edit {
            it[Keys.LAST_WORKING_CHECK_ROUTE_ID] = routeId.trim()
            it[Keys.LAST_WORKING_CHECK_ROUTE_AT_MS] = timestampMs
        }
    }

    suspend fun saveLastWorkingDownloadRoute(routeId: String, timestampMs: Long = System.currentTimeMillis()) {
        context.scheduleDataStore.edit {
            it[Keys.LAST_WORKING_DOWNLOAD_ROUTE_ID] = routeId.trim()
            it[Keys.LAST_WORKING_DOWNLOAD_ROUTE_AT_MS] = timestampMs
        }
    }

    suspend fun markMigratedSemesterCustomFlagsV15() {
        context.scheduleDataStore.edit {
            it[Keys.MIGRATED_SEMESTER_CUSTOM_FLAGS_V15] = true
        }
    }
}
