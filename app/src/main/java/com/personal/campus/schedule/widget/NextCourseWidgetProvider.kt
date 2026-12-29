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
 * Small widget (2x2 / 4x2): Displays the ongoing or next upcoming course for today.
 */
class NextCourseWidgetProvider : AppWidgetProvider() {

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

            val ongoing = result.items.firstOrNull { it.status == CourseTimeStatus.ONGOING }
            val focus = ongoing ?: result.nextCourse

            for (widgetId in appWidgetIds) {
                val views = RemoteViews(context.packageName, R.layout.widget_next_course)
                views.setTextViewText(R.id.widget_next_header, header)
                views.setTextViewText(R.id.widget_next_date, dateLabel)

                if (focus != null) {
                    val badge = if (focus.status == CourseTimeStatus.ONGOING) "正在上课" else "下一节课"
                    views.setViewVisibility(R.id.widget_next_content_box, View.VISIBLE)
                    views.setViewVisibility(R.id.widget_next_empty, View.GONE)
                    views.setTextViewText(R.id.widget_next_badge, badge)
                    views.setTextViewText(R.id.widget_next_course_name, focus.item.name)
                    val meta = buildString {
                        append("${focus.startTimeText}-${focus.endTimeText}")
                        if (focus.item.location.isNotBlank()) {
                            append(" · ${focus.item.location}")
                        }
                    }
                    views.setTextViewText(R.id.widget_next_course_meta, meta)
                    views.setTextViewText(
                        R.id.widget_next_course_section,
                        "第${focus.item.startSection}-${focus.item.endSection}节"
                    )
                } else {
                    views.setViewVisibility(R.id.widget_next_content_box, View.GONE)
                    views.setViewVisibility(R.id.widget_next_empty, View.VISIBLE)
                    val emptyMsg = if (result.items.isNotEmpty()) {
                        "今日课程已全部结束"
                    } else {
                        "今天没有课程安排"
                    }
                    views.setTextViewText(R.id.widget_next_empty, emptyMsg)
                }

                val clickIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra(WidgetUpdateHelper.EXTRA_OPEN_TAB, WidgetUpdateHelper.TAB_TODAY)
                    if (focus != null) {
                        putExtra(WidgetUpdateHelper.EXTRA_COURSE_SESSION_ID, focus.item.sessionId)
                    }
                }
                val pi = PendingIntent.getActivity(
                    context,
                    widgetId + 5000,
                    clickIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.widget_next_root, pi)
                appWidgetManager.updateAppWidget(widgetId, views)
            }
        }
    }
}
