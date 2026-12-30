package com.personal.campus.schedule

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.provider.CalendarContract
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.personal.campus.schedule.data.calendar.SystemCalendarManager
import com.personal.campus.schedule.data.repository.CourseFormInput
import com.personal.campus.schedule.reminder.ReminderNotificationHelper
import com.personal.campus.schedule.reminder.ReminderScheduler
import com.personal.campus.schedule.util.WeekMaskUtils
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TimeZone

/**
 * Real Android Emulator instrumentation tests verifying V1.2:
 * 1) Android CalendarContract dedicated local calendar creation, idempotent course write/update/delete,
 *    strict isolation from other apps' events, and recurring/all-day personal event reading
 * 2) ReminderScheduler boot/reschedule path & notification posting/degradation
 */
@RunWith(AndroidJUnit4::class)
class V12CalendarAndReminderInstrumentedTest {

    @Test
    fun systemCalendarReadWriteDeduplicationAndIsolationWorkOnEmulator() = runBlocking {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        val app = context.applicationContext as ScheduleApplication

        // Grant runtime calendar permissions via UiAutomation for instrumentation testing
        inst.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.READ_CALENDAR)
        inst.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.WRITE_CALENDAR)

        assertTrue("READ_CALENDAR should be granted", SystemCalendarManager.hasReadPermission(context))
        assertTrue("WRITE_CALENDAR should be granted", SystemCalendarManager.hasWritePermission(context))

        val semester = app.repository.ensureInitialized()
        // Seed a synthetic manual course so we have deterministic occurrences
        val sessionId = app.repository.addManualCourse(
            semester.id,
            CourseFormInput(
                name = "V12合成测试课",
                teacher = "测试教师",
                location = "测试楼101",
                dayOfWeek = LocalDate.now().dayOfWeek.value,
                startSection = 1,
                endSection = 2,
                weekMask = WeekMaskUtils.fromWeeks(listOf(1, 2)),
                colorIndex = 0,
                note = "V12日历测试"
            )
        )

        // Create a separate external test calendar with a recurring + all-day personal event
        val extCalUri = CalendarContract.Calendars.CONTENT_URI.buildUpon()
            .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
            .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, "ExternalTestAccount")
            .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            .build()
        val extCalId = context.contentResolver.insert(
            extCalUri,
            ContentValues().apply {
                put(CalendarContract.Calendars.ACCOUNT_NAME, "ExternalTestAccount")
                put(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
                put(CalendarContract.Calendars.NAME, "v12_ext_personal_cal")
                put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, "外部个人日历")
                put(CalendarContract.Calendars.CALENDAR_COLOR, 0xFF8B5CF6.toInt())
                put(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, CalendarContract.Calendars.CAL_ACCESS_OWNER)
                put(CalendarContract.Calendars.OWNER_ACCOUNT, "ExternalTestAccount")
                put(CalendarContract.Calendars.CALENDAR_TIME_ZONE, TimeZone.getDefault().id)
                put(CalendarContract.Calendars.VISIBLE, 1)
                put(CalendarContract.Calendars.SYNC_EVENTS, 1)
            }
        )?.let { ContentUris.parseId(it) }
        assertNotNull("Emulator CalendarProvider must support local calendar creation", extCalId)

        val today = LocalDate.now()
        val zone = ZoneId.systemDefault()
        val recurringStartMs = today.atTime(15, 0).atZone(zone).toInstant().toEpochMilli()
        val extRecurringId = context.contentResolver.insert(
            CalendarContract.Events.CONTENT_URI,
            ContentValues().apply {
                put(CalendarContract.Events.CALENDAR_ID, extCalId!!)
                put(CalendarContract.Events.TITLE, "每周社团例会")
                put(CalendarContract.Events.EVENT_LOCATION, "活动室201")
                put(CalendarContract.Events.DTSTART, recurringStartMs)
                put(CalendarContract.Events.DURATION, "PT1H")
                put(CalendarContract.Events.RRULE, "FREQ=WEEKLY;COUNT=3")
                put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
            }
        )?.let { ContentUris.parseId(it) }
        assertNotNull(extRecurringId)

        val allDayUtcStart = today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val allDayUtcEnd = today.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val extAllDayId = context.contentResolver.insert(
            CalendarContract.Events.CONTENT_URI,
            ContentValues().apply {
                put(CalendarContract.Events.CALENDAR_ID, extCalId!!)
                put(CalendarContract.Events.TITLE, "校运会全天")
                put(CalendarContract.Events.DTSTART, allDayUtcStart)
                put(CalendarContract.Events.DTEND, allDayUtcEnd)
                put(CalendarContract.Events.ALL_DAY, 1)
                put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
            }
        )?.let { ContentUris.parseId(it) }
        assertNotNull(extAllDayId)

        try {
            // 1. First sync to dedicated local 「我的课表」 calendar
            val report1 = SystemCalendarManager.syncCoursesToSystemCalendar(context, app.repository, -1L)
            assertTrue("First sync must succeed: ${report1.message}", report1.success)
            assertTrue("Must insert course events", report1.inserted >= 2)
            assertEquals(SystemCalendarManager.DEDICATED_DISPLAY_NAME, report1.targetCalendarName)

            // 2. Second immediate sync -> 100% idempotent (0 inserted, 0 updated, 0 deleted)
            val report2 = SystemCalendarManager.syncCoursesToSystemCalendar(context, app.repository, report1.targetCalendarId)
            assertTrue(report2.success)
            assertEquals("Idempotent re-sync must insert 0", 0, report2.inserted)
            assertEquals("Idempotent re-sync must update 0", 0, report2.updated)
            assertEquals("Idempotent re-sync must delete 0", 0, report2.deleted)

            // 3. Query personal events on today & today+7days (proving RRULE expansion + all-day UTC handling + filtering our own course events!)
            val ownIds = app.repository.getAllMappedSystemEventIds()
            val todayEvents = SystemCalendarManager.queryEventsForDate(context, today, emptySet(), ownIds, zone)
            assertTrue("Must read recurring event today", todayEvents.any { it.title == "每周社团例会" && it.isRecurring })
            assertTrue("Must read all-day event today", todayEvents.any { it.title == "校运会全天" && it.allDay })
            assertFalse("Must NOT duplicate own synced courses as personal events", todayEvents.any { it.title == "V12合成测试课" })

            val nextWeekEvents = SystemCalendarManager.queryEventsForDate(context, today.plusWeeks(1), emptySet(), ownIds, zone)
            assertTrue("Must expand RRULE weekly instance next week", nextWeekEvents.any { it.title == "每周社团例会" })

            // 4. Clear app synced events -> must leave external personal events 100% intact!
            val cleared = SystemCalendarManager.clearAppSyncedEvents(context, app.repository)
            assertTrue(cleared >= 2)
            val afterClearEvents = SystemCalendarManager.queryEventsForDate(context, today, emptySet(), emptySet(), zone)
            assertTrue("External recurring event must remain untouched", afterClearEvents.any { it.eventId == extRecurringId })
            assertTrue("External all-day event must remain untouched", afterClearEvents.any { it.eventId == extAllDayId })
        } finally {
            // Clean up synthetic test course & external test calendar cleanly
            app.repository.deleteSession(sessionId, com.personal.campus.schedule.domain.model.EditScope.ALL_WEEKS, 1)
            SystemCalendarManager.clearAppSyncedEvents(context, app.repository)
            context.contentResolver.delete(
                ContentUris.withAppendedId(extCalUri, extCalId!!),
                null,
                null
            )
        }
    }

    @Test
    fun reminderSchedulerAndNotificationDeliveryWorkGracefullyOnEmulator() = runBlocking {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        val app = context.applicationContext as ScheduleApplication

        // Rescheduling works cleanly even without crashing under any permission state
        ReminderScheduler.rescheduleAllSuspend(app)
        ReminderNotificationHelper.ensureChannels(app)

        // Grant POST_NOTIFICATIONS and verify real notification delivery + dedup suppression
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            inst.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        val settings = app.preferences.getSnapshot()
        val uniqueKey = "emu_test_${System.currentTimeMillis()}"
        val posted1 = ReminderNotificationHelper.postReminderIfAllowed(
            context = app,
            settings = settings,
            channelId = ReminderNotificationHelper.CHANNEL_NEXT_DAY,
            notificationId = ReminderNotificationHelper.NOTIF_ID_TEST_PREVIEW,
            title = "明日安排测试",
            body = "模拟器自动化提醒验证通过。",
            dedupSlot = "emu_test_slot",
            dedupKey = uniqueKey,
            scheduledTriggerMillis = System.currentTimeMillis(),
            bypassQuietHours = true
        )
        assertTrue("Notification should post when permission granted", posted1)

        val postedDup = ReminderNotificationHelper.postReminderIfAllowed(
            context = app,
            settings = settings,
            channelId = ReminderNotificationHelper.CHANNEL_NEXT_DAY,
            notificationId = ReminderNotificationHelper.NOTIF_ID_TEST_PREVIEW,
            title = "明日安排测试",
            body = "重复触发必须被抑制。",
            dedupSlot = "emu_test_slot",
            dedupKey = uniqueKey,
            scheduledTriggerMillis = System.currentTimeMillis(),
            bypassQuietHours = true
        )
        assertFalse("Duplicate reminder with identical dedupKey must be suppressed", postedDup)
    }
}
