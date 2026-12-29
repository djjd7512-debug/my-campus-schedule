package com.personal.campus.schedule.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.personal.campus.schedule.MainActivity
import com.personal.campus.schedule.R
import com.personal.campus.schedule.domain.model.CourseTimeStatus
import com.personal.campus.schedule.domain.usecase.SemesterTimeState
import com.personal.campus.schedule.domain.usecase.TodayScheduleResult
import com.personal.campus.schedule.util.DateTimeUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Medium widget (4x3): Displays today's course list (up to 4 items + overflow summary).
 */
class TodayCoursesWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val result = WidgetUpdateHelper.loadTodaySchedule(context)
                updateWidgets(context, appWidgetManager, appWidgetIds, result)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private val rowContainerIds = intArrayOf(
            R.id.widget_row_1,
            R.id.widget_row_2,
            R.id.widget_row_3,
            R.id.widget_row_4
        )
        private val rowNameIds = intArrayOf(
            R.id.widget_row_1_name,
            R.id.widget_row_2_name,
            R.id.widget_row_3_name,
            R.id.widget_row_4_name
        )
        private val rowMetaIds = intArrayOf(
            R.id.widget_row_1_meta,
            R.id.widget_row_2_meta,
            R.id.widget_row_3_meta,
            R.id.widget_row_4_meta
        )
        private val rowTimeIds = intArrayOf(
            R.id.widget_row_1_time,
            R.id.widget_row_2_time,
            R.id.widget_row_3_time,
            R.id.widget_row_4_time
        )

        fun updateWidgets(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetIds: IntArray,
            result: TodayScheduleResult
        ) {
            val dateLabel = DateTimeUtils.formatMonthDay(result.date)
            val dayLabel = DateTimeUtils.dayOfWeekShortLabel(result.date.dayOfWeek.value)
            val header = when (result.weekStatus.state) {
                SemesterTimeState.IN_PROGRESS -> "第${result.weekStatus.rawWeek}周 · $dayLabel"
                SemesterTimeState.BEFORE_START -> "未开学 · $dayLabel"
                SemesterTimeState.AFTER_END -> "已结课 · $dayLabel"
            }

            // Show upcoming/ongoing first if total > 4, otherwise all items in order
            val displayItems = if (result.items.size > 4) {
                val active = result.items.filter { it.status != CourseTimeStatus.FINISHED }
                if (active.isNotEmpty()) active.take(4) else result.items.takeLast(4)
            } else {
                result.items
            }
            val hiddenCount = (result.items.size - displayItems.size).coerceAtLeast(0)

            for (widgetId in appWidgetIds) {
                val views = RemoteViews(context.packageName, R.layout.widget_today_courses)
                views.setTextViewText(R.id.widget_today_header, header)
                views.setTextViewText(R.id.widget_today_date, "$dateLabel · 共${result.items.size}节")

                if (displayItems.isEmpty()) {
                    views.setViewVisibility(R.id.widget_today_empty, View.VISIBLE)
                    views.setViewVisibility(R.id.widget_today_list_container, View.GONE)
                    views.setViewVisibility(R.id.widget_today_more, View.GONE)
                } else {
                    views.setViewVisibility(R.id.widget_today_empty, View.GONE)
                    views.setViewVisibility(R.id.widget_today_list_container, View.VISIBLE)

                    for (i in 0 until 4) {
                        val course = displayItems.getOrNull(i)
                        if (course == null) {
                            views.setViewVisibility(rowContainerIds[i], View.GONE)
                        } else {
                            views.setViewVisibility(rowContainerIds[i], View.VISIBLE)
                            val prefix = when {
                                course.status == CourseTimeStatus.ONGOING -> "● "
                                course.isNext -> "▶ "
                                course.status == CourseTimeStatus.FINISHED -> "✓ "
                                else -> ""
                            }
                            views.setTextViewText(rowNameIds[i], "$prefix${course.item.name}")
                            val meta = buildString {
                                append("${course.item.startSection}-${course.item.endSection}节")
                                if (course.item.location.isNotBlank()) {
                                    append(" · ${course.item.location}")
                                }
                            }
                            views.setTextViewText(rowMetaIds[i], meta)
                            views.setTextViewText(rowTimeIds[i], "${course.startTimeText}\n${course.endTimeText}")

                            val rowIntent = Intent(context, MainActivity::class.java).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                                putExtra(WidgetUpdateHelper.EXTRA_OPEN_TAB, WidgetUpdateHelper.TAB_TODAY)
                                putExtra(WidgetUpdateHelper.EXTRA_COURSE_SESSION_ID, course.item.sessionId)
                            }
                            val rowPi = PendingIntent.getActivity(
                                context,
                                widgetId * 10 + i + 7000,
                                rowIntent,
                                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                            )
                            views.setOnClickPendingIntent(rowContainerIds[i], rowPi)
                        }
                    }

                    if (hiddenCount > 0) {
                        views.setViewVisibility(R.id.widget_today_more, View.VISIBLE)
                        views.setTextViewText(R.id.widget_today_more, "还有 $hiddenCount 门课程，点击查看全部")
                    } else {
                        views.setViewVisibility(R.id.widget_today_more, View.GONE)
                    }
                }

                val rootIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra(WidgetUpdateHelper.EXTRA_OPEN_TAB, WidgetUpdateHelper.TAB_TODAY)
                }
                val rootPi = PendingIntent.getActivity(
                    context,
                    widgetId + 6000,
                    rootIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.widget_today_root, rootPi)
                appWidgetManager.updateAppWidget(widgetId, views)
            }
        }
    }
}
