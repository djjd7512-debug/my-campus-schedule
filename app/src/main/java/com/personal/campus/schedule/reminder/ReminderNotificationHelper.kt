package com.personal.campus.schedule.reminder

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.personal.campus.schedule.MainActivity
import com.personal.campus.schedule.R
import com.personal.campus.schedule.data.preferences.UserSettings
import com.personal.campus.schedule.widget.WidgetUpdateHelper
import java.time.LocalTime

object ReminderNotificationHelper {

    const val CHANNEL_PRE_CLASS = "channel_pre_class"
    const val CHANNEL_NEXT_DAY = "channel_next_day"
    const val CHANNEL_PERSONAL_EVENT = "channel_personal_event"
    const val CHANNEL_FESTIVAL = "channel_festival"

    const val NOTIF_ID_PRE_CLASS = 2101
    const val NOTIF_ID_NEXT_DAY = 2102
    const val NOTIF_ID_PERSONAL_EVENT = 2103
    const val NOTIF_ID_FESTIVAL = 2104
    const val NOTIF_ID_LAST_CLASS = 2105
    const val NOTIF_ID_TEST_PREVIEW = 2199

    private const val PREF_DEDUP = "reminder_delivery_dedup"

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channels = listOf(
            NotificationChannel(
                CHANNEL_PRE_CLASS,
                "课前提醒",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "上课前提前提醒课程名称、时间与教室"
            },
            NotificationChannel(
                CHANNEL_NEXT_DAY,
                "次日安排与关怀",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "每晚发送明日课程概览、早八提醒、日程冲突及放学关怀"
            },
            NotificationChannel(
                CHANNEL_PERSONAL_EVENT,
                "个人日程提醒",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "来自系统日历的个人日程临近提醒"
            },
            NotificationChannel(
                CHANNEL_FESTIVAL,
                "节日与节气问候",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "中国传统节日、国际节日、纪念日与二十四节气问候"
            }
        )
        nm.createNotificationChannels(channels)
    }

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
     * Posts a notification cleanly while strictly respecting notification permission,
     * user quiet-hours window, deduplication, and staleness protection.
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
        bypassQuietHours: Boolean = false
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

        ensureChannels(context)
        val tapIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(WidgetUpdateHelper.EXTRA_OPEN_TAB, openTab)
            if (courseSessionId > 0L) {
                putExtra(WidgetUpdateHelper.EXTRA_COURSE_SESSION_ID, courseSessionId)
            }
        }
        val pi = PendingIntent.getActivity(
            context,
            notificationId,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val priority = if (channelId == CHANNEL_PRE_CLASS || channelId == CHANNEL_PERSONAL_EVENT) {
            NotificationCompat.PRIORITY_HIGH
        } else {
            NotificationCompat.PRIORITY_DEFAULT
        }

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_schedule)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(priority)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        return runCatching {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
            if (dedupKey.isNotBlank()) {
                prefs.edit().putString(dedupSlot, dedupKey).apply()
            }
            true
        }.getOrDefault(false)
    }
}
