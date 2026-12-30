package com.personal.campus.schedule.reminder

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.personal.campus.schedule.MainActivity
import com.personal.campus.schedule.R
import com.personal.campus.schedule.data.preferences.UserSettings
import com.personal.campus.schedule.widget.WidgetUpdateHelper
import java.time.LocalTime

enum class NotificationCategory(
    val baseKey: String,
    val displayName: String,
    val description: String,
    val androidCategory: String
) {
    PRE_CLASS(
        baseKey = "v2_pre_class",
        displayName = "课前提醒",
        description = "上课前提前弹出顶部横幅提醒课程名称、时间与教室",
        androidCategory = NotificationCompat.CATEGORY_EVENT
    ),
    NEXT_DAY(
        baseKey = "v2_next_day",
        displayName = "明日安排与人文关怀",
        description = "每晚汇总明日上课、早八、放假提醒、无课日及放学关怀",
        androidCategory = NotificationCompat.CATEGORY_MESSAGE
    ),
    PERSONAL_EVENT(
        baseKey = "v2_personal_event",
        displayName = "个人日程提醒",
        description = "来自系统日历的个人定时日程临近顶部横幅提醒",
        androidCategory = NotificationCompat.CATEGORY_EVENT
    ),
    FESTIVAL(
        baseKey = "v2_festival",
        displayName = "节日与节气祝福",
        description = "中国传统节日、国际节日、庄重纪念日与二十四节气问候",
        androidCategory = NotificationCompat.CATEGORY_MESSAGE
    ),
    APP_UPDATE(
        baseKey = "v2_app_update",
        displayName = "应用版本更新",
        description = "检测到 GitHub Releases 稳定新版本时弹出顶部横幅提示",
        androidCategory = NotificationCompat.CATEGORY_RECOMMENDATION
    )
}

object ReminderNotificationHelper {

    // Legacy V1.2.0 channel IDs kept only as semantic keys & for automatic cleanup on upgrade
    const val CHANNEL_PRE_CLASS = "channel_pre_class"
    const val CHANNEL_NEXT_DAY = "channel_next_day"
    const val CHANNEL_PERSONAL_EVENT = "channel_personal_event"
    const val CHANNEL_FESTIVAL = "channel_festival"
    const val CHANNEL_APP_UPDATE = "channel_app_update"

    val LEGACY_CHANNEL_IDS: List<String> = listOf(
        CHANNEL_PRE_CLASS,
        CHANNEL_NEXT_DAY,
        CHANNEL_PERSONAL_EVENT,
        CHANNEL_FESTIVAL
    )

    const val NOTIF_ID_PRE_CLASS = 2101
    const val NOTIF_ID_NEXT_DAY = 2102
    const val NOTIF_ID_PERSONAL_EVENT = 2103
    const val NOTIF_ID_FESTIVAL = 2104
    const val NOTIF_ID_LAST_CLASS = 2105
    const val NOTIF_ID_APP_UPDATE = 2106
    const val NOTIF_ID_TEST_PREVIEW = 2199

    const val EXTRA_OPEN_UPDATE_DIALOG = "extra_open_update_dialog"

    private const val PREF_DEDUP = "reminder_delivery_dedup"
    private val BANNER_VIBRATION_PATTERN = longArrayOf(0L, 140L, 80L, 140L)

    /**
     * Pure-Kotlin deterministic channel ID builder.
     * On Android 8+ (API 26+), channel importance/sound/vibration are immutable after creation.
     * Encoding the active (banner, sound, vibration) profile into versioned `v2_` channel IDs
     * and deleting superseded legacy/stale channel variants ensures:
     * 1) Seamless migration from V1.2.0 `IMPORTANCE_DEFAULT` channels to V1.2.1 `IMPORTANCE_HIGH` heads-up channels;
     * 2) Immediate in-app effect when toggling Banner, Sound, or Vibration independently;
     * 3) System Notification Settings stays clean with exactly 5 channels (never accumulating stale duplicates).
     */
    fun resolveChannelId(
        category: NotificationCategory,
        bannerEnabled: Boolean,
        soundEnabled: Boolean,
        vibrationEnabled: Boolean
    ): String {
        val b = if (bannerEnabled) 1 else 0
        val s = if (soundEnabled) 1 else 0
        val v = if (vibrationEnabled) 1 else 0
        return "${category.baseKey}_b${b}_s${s}_v${v}"
    }

    fun resolveChannelId(category: NotificationCategory, settings: UserSettings): String {
        return resolveChannelId(
            category = category,
            bannerEnabled = settings.notificationBannerEnabled,
            soundEnabled = settings.notificationSoundEnabled,
            vibrationEnabled = settings.notificationVibrationEnabled
        )
    }

    fun categoryFromLegacyOrKey(channelKey: String): NotificationCategory = when {
        channelKey == CHANNEL_PRE_CLASS || channelKey.startsWith(NotificationCategory.PRE_CLASS.baseKey) ->
            NotificationCategory.PRE_CLASS
        channelKey == CHANNEL_PERSONAL_EVENT || channelKey.startsWith(NotificationCategory.PERSONAL_EVENT.baseKey) ->
            NotificationCategory.PERSONAL_EVENT
        channelKey == CHANNEL_FESTIVAL || channelKey.startsWith(NotificationCategory.FESTIVAL.baseKey) ->
            NotificationCategory.FESTIVAL
        channelKey == CHANNEL_APP_UPDATE || channelKey.startsWith(NotificationCategory.APP_UPDATE.baseKey) ->
            NotificationCategory.APP_UPDATE
        else -> NotificationCategory.NEXT_DAY
    }

    /** Backwards-compatible default channel sync using standard heads-up defaults. */
    fun ensureChannels(context: Context) {
        syncChannelsForSettings(context, UserSettings())
    }

    /**
     * Migrates legacy V1.2.0 channels and ensures all 5 V1.2.1 channels exist with the exact
     * importance (IMPORTANCE_HIGH for heads-up banners vs IMPORTANCE_DEFAULT), sound, and vibration
     * matching [settings]. Never requests SYSTEM_ALERT_WINDOW.
     */
    fun syncChannelsForSettings(context: Context, settings: UserSettings) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val desiredIds = NotificationCategory.entries.associateWith { cat ->
            resolveChannelId(cat, settings)
        }
        val activeIdSet = desiredIds.values.toSet()

        // 1. Clean up legacy V1.2.0 channels & outdated profile variants so Android Settings stays tidy
        for (legacyId in LEGACY_CHANNEL_IDS) {
            runCatching { nm.deleteNotificationChannel(legacyId) }
        }
        runCatching {
            nm.notificationChannels.forEach { existing ->
                val id = existing.id ?: return@forEach
                val isManagedV2 = NotificationCategory.entries.any { id.startsWith("${it.baseKey}_") }
                if (isManagedV2 && id !in activeIdSet) {
                    nm.deleteNotificationChannel(id)
                }
            }
        }

        // 2. Create/update active channels matching independent Banner / Sound / Vibration controls
        val importance = if (settings.notificationBannerEnabled) {
            NotificationManager.IMPORTANCE_HIGH
        } else {
            NotificationManager.IMPORTANCE_DEFAULT
        }
        val soundUri = if (settings.notificationSoundEnabled) {
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        } else {
            null
        }
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val channels = NotificationCategory.entries.map { cat ->
            val id = desiredIds.getValue(cat)
            NotificationChannel(id, cat.displayName, importance).apply {
                description = cat.description
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setShowBadge(true)
                enableLights(true)
                if (soundUri != null) {
                    setSound(soundUri, audioAttrs)
                } else {
                    setSound(null, null)
                }
                if (settings.notificationVibrationEnabled) {
                    enableVibration(true)
                    vibrationPattern = BANNER_VIBRATION_PATTERN
                } else {
                    enableVibration(false)
                }
            }
        }
        nm.createNotificationChannels(channels)
    }

    fun getLastDeliveredKey(context: Context, dedupSlot: String): String? =
        context.getSharedPreferences(PREF_DEDUP, Context.MODE_PRIVATE).getString(dedupSlot, null)

    fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                return false
            }
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    /**
     * Posts a WeChat-style heads-up system banner notification (when [UserSettings.notificationBannerEnabled]
     * is true) while strictly respecting notification permission, quiet hours, deduplication, and
     * staleness protection. Uses native Android IMPORTANCE_HIGH channels only (no overlay permission).
     */
    @SuppressLint("MissingPermission")
    fun postReminderIfAllowed(
        context: Context,
        settings: UserSettings,
        channelId: String,
        notificationId: Int,
        title: String,
        body: String,
        dedupSlot: String,
        dedupKey: String,
        scheduledTriggerMillis: Long,
        openTab: String = WidgetUpdateHelper.TAB_TODAY,
        courseSessionId: Long = -1L,
        bypassQuietHours: Boolean = false,
        openUpdateDialog: Boolean = false
    ): Boolean {
        if (!hasNotificationPermission(context)) return false

        val nowMs = System.currentTimeMillis()
        val nowTime = LocalTime.now()
        val nowMin = nowTime.hour * 60 + nowTime.minute
        if (!bypassQuietHours && ReminderSchedulePlanner.isWithinQuietHours(
                minuteOfDay = nowMin,
                quietHoursEnabled = settings.quietHoursEnabled,
                startMinute = settings.quietStartMinuteOfDay,
                endMinute = settings.quietEndMinuteOfDay
            )
        ) {
            return false
        }

        val prefs = context.getSharedPreferences(PREF_DEDUP, Context.MODE_PRIVATE)
        val lastKey = prefs.getString(dedupSlot, null)
        if (!ReminderSchedulePlanner.shouldDeliverReminder(scheduledTriggerMillis, nowMs, dedupKey, lastKey)) {
            return false
        }

        val category = categoryFromLegacyOrKey(channelId)
        syncChannelsForSettings(context, settings)
        val activeChannelId = resolveChannelId(category, settings)

        val tapIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(WidgetUpdateHelper.EXTRA_OPEN_TAB, openTab)
            if (courseSessionId > 0L) {
                putExtra(WidgetUpdateHelper.EXTRA_COURSE_SESSION_ID, courseSessionId)
            }
            if (openUpdateDialog) {
                putExtra(EXTRA_OPEN_UPDATE_DIALOG, true)
            }
        }
        val pi = PendingIntent.getActivity(
            context,
            notificationId,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val priority = if (settings.notificationBannerEnabled) {
            NotificationCompat.PRIORITY_HIGH
        } else {
            NotificationCompat.PRIORITY_DEFAULT
        }

        val builder = NotificationCompat.Builder(context, activeChannelId)
            .setSmallIcon(R.drawable.ic_stat_schedule)
            .setContentTitle(title)
            .setContentText(body)
            .setTicker("$title：$body")
            .setStyle(NotificationCompat.BigTextStyle().setBigContentTitle(title).bigText(body))
            .setPriority(priority)
            .setCategory(category.androidCategory)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setWhen(nowMs)
            .setShowWhen(true)
            .setAutoCancel(true)
            .setContentIntent(pi)

        if (!settings.notificationBannerEnabled &&
            !settings.notificationSoundEnabled &&
            !settings.notificationVibrationEnabled
        ) {
            builder.setSilent(true)
        } else {
            if (settings.notificationSoundEnabled) {
                builder.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))
            }
            if (settings.notificationVibrationEnabled) {
                builder.setVibrate(BANNER_VIBRATION_PATTERN)
            }
        }

        val notification = builder.build()

        return runCatching {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
            if (dedupKey.isNotBlank()) {
                prefs.edit().putString(dedupSlot, dedupKey).apply()
            }
            true
        }.getOrDefault(false)
    }

    /**
     * Convenience helper for announcing a newly discovered stable GitHub Release via a heads-up
     * system banner notification, respecting notification permission, quiet hours, and per-tag dedup.
     */
    fun postAppUpdateBanner(
        context: Context,
        settings: UserSettings,
        versionTag: String,
        releaseTitle: String,
        changelogSnippet: String
    ): Boolean {
        val cleanSnippet = changelogSnippet.trim().ifBlank { "点击查看新版本详情并确认下载安装。" }
        return postReminderIfAllowed(
            context = context,
            settings = settings,
            channelId = CHANNEL_APP_UPDATE,
            notificationId = NOTIF_ID_APP_UPDATE,
            title = "发现新版本 $versionTag",
            body = "$releaseTitle：$cleanSnippet",
            dedupSlot = "last_app_update_banner",
            dedupKey = "app_update:$versionTag",
            scheduledTriggerMillis = System.currentTimeMillis(),
            openTab = WidgetUpdateHelper.TAB_WEEK,
            openUpdateDialog = true
        )
    }
}
