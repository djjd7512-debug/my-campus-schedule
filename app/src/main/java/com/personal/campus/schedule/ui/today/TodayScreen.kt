package com.personal.campus.schedule.ui.today

import android.app.DatePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personal.campus.schedule.domain.calendar.FestivalAmbianceResolver
import com.personal.campus.schedule.domain.calendar.FestivalCategory
import com.personal.campus.schedule.domain.calendar.FestivalItem
import com.personal.campus.schedule.domain.model.CourseTimeStatus
import com.personal.campus.schedule.domain.model.GlassEffectMode
import com.personal.campus.schedule.domain.model.TodayCourseItem
import com.personal.campus.schedule.domain.usecase.AgendaConflict
import com.personal.campus.schedule.domain.usecase.ResolvedPersonalEvent
import com.personal.campus.schedule.domain.usecase.SemesterTimeState
import com.personal.campus.schedule.domain.usecase.UnifiedAgendaEntry
import com.personal.campus.schedule.ui.FLOATING_NAV_CLEARANCE
import com.personal.campus.schedule.ui.components.FestivalAmbianceHeaderStrip
import com.personal.campus.schedule.ui.components.GlassSurfaceStyle
import com.personal.campus.schedule.ui.components.LiquidGlassBadge
import com.personal.campus.schedule.ui.components.LiquidGlassButton
import com.personal.campus.schedule.ui.components.LiquidGlassChip
import com.personal.campus.schedule.ui.components.LiquidGlassCircleButton
import com.personal.campus.schedule.ui.components.LiquidGlassSurface
import com.personal.campus.schedule.ui.components.rememberIsPowerSaveMode
import com.personal.campus.schedule.ui.theme.LocalLiquidGlassColors
import com.personal.campus.schedule.ui.theme.LocalLiquidGlassConfig
import com.personal.campus.schedule.ui.theme.courseSwatchFor
import com.personal.campus.schedule.util.DateTimeUtils
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
fun TodayScreen(
    viewModel: TodayViewModel,
    onJumpToWeek: () -> Unit,
    onClickCourse: (sessionId: Long) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val glassColors = LocalLiquidGlassColors.current
    val glassConfig = LocalLiquidGlassConfig.current
    val isPowerSave = rememberIsPowerSaveMode()

    val festivalAmbiance = remember(
        state.date,
        state.festivals,
        state.festivalDecorationEnabled,
        state.festivalAnimationEnabled,
        state.festivalPreviewThemeId,
        isPowerSave,
        glassConfig.mode
    ) {
        FestivalAmbianceResolver.resolve(
            date = state.date,
            decorationEnabled = state.festivalDecorationEnabled,
            animationEnabled = state.festivalAnimationEnabled,
            previewThemeIdRaw = state.festivalPreviewThemeId,
            isPowerSaveMode = isPowerSave,
            reducedGlassMode = glassConfig.mode == GlassEffectMode.REDUCED,
            resolvedFestivals = state.festivals
        )
    }

    LaunchedEffect(Unit) {
        viewModel.refreshCalendar()
    }

    val isViewingToday = state.date == state.realToday
    val isViewingTomorrow = state.date == state.realToday.plusDays(1)
    val pageTitle = when {
        isViewingToday -> "今日日程"
        isViewingTomorrow -> "明日日程"
        else -> "${state.date.monthValue}月${state.date.dayOfMonth}日"
    }
    val dayLabel = DateTimeUtils.dayOfWeekFullLabel(state.date.dayOfWeek.value)
    val subtitleText = buildString {
        append(DateTimeUtils.formatDate(state.date))
        append(" · ")
        append(dayLabel)
        if (state.lunarLabel.isNotBlank()) {
            append(" · ")
            append(state.lunarLabel)
        }
    }
    val weekLabel = when (state.weekStatus.state) {
        SemesterTimeState.IN_PROGRESS -> "第 ${state.weekStatus.rawWeek} 周"
        SemesterTimeState.BEFORE_START -> "尚未开学"
        SemesterTimeState.AFTER_END -> "学期已结束"
    }

    val festiveDecorActive = state.festivalDecorationEnabled &&
        state.festivals.any { !it.isSolemn && it.category != FestivalCategory.SOLAR_TERM }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        // Floating Title & Date Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = pageTitle,
                    style = MaterialTheme.typography.titleLarge,
                    color = glassColors.textPrimary
                )
                Text(
                    text = subtitleText,
                    style = MaterialTheme.typography.labelMedium,
                    color = glassColors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (state.calendarReadEnabled && state.hasCalendarReadPermission) {
                    LiquidGlassCircleButton(
                        icon = Icons.Rounded.Refresh,
                        contentDescription = "刷新系统日历",
                        size = 32.dp,
                        iconSize = 16.dp,
                        onClick = { viewModel.refreshCalendar() }
                    )
                }
                LiquidGlassBadge(
                    text = weekLabel,
                    tint = glassColors.accent
                )
            }
        }

        if (festivalAmbiance.isActive) {
            FestivalAmbianceHeaderStrip(
                ambiance = festivalAmbiance,
                height = 46.dp,
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 8.dp)
            )
        }

        // Date Switcher Capsule Row (Prev / Today / Tomorrow / Pick Date / Next)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            LiquidGlassCircleButton(
                icon = Icons.Rounded.ChevronLeft,
                contentDescription = "前一天",
                size = 32.dp,
                iconSize = 18.dp,
                onClick = { viewModel.shiftDays(-1L) }
            )
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                LiquidGlassChip(
                    text = "今天",
                    selected = isViewingToday,
                    onClick = { viewModel.selectToday() }
                )
                LiquidGlassChip(
                    text = "明天",
                    selected = isViewingTomorrow,
                    onClick = { viewModel.selectTomorrow() }
                )
                LiquidGlassChip(
                    text = if (!isViewingToday && !isViewingTomorrow) {
                        "${state.date.monthValue}/${state.date.dayOfMonth}"
                    } else "选日期",
                    leadingIcon = Icons.Rounded.CalendarMonth,
                    selected = !isViewingToday && !isViewingTomorrow,
                    onClick = {
                        DatePickerDialog(
                            context,
                            { _, y, m, d -> viewModel.selectDate(LocalDate.of(y, m + 1, d)) },
                            state.date.year,
                            state.date.monthValue - 1,
                            state.date.dayOfMonth
                        ).show()
                    }
                )
            }
            LiquidGlassCircleButton(
                icon = Icons.Rounded.ChevronRight,
                contentDescription = "后一天",
                size = 32.dp,
                iconSize = 18.dp,
                onClick = { viewModel.shiftDays(1L) }
            )
        }

        if (state.isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = FLOATING_NAV_CLEARANCE),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = glassColors.accent, strokeWidth = 2.6.dp)
            }
            return@Column
        }

        val ongoing = if (isViewingToday) state.items.firstOrNull { it.status == CourseTimeStatus.ONGOING } else null
        val heroItem = ongoing ?: state.nextCourse
        val hasAnyAgenda = state.timeline.isNotEmpty() || state.allDayEvents.isNotEmpty()

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 2.dp,
                bottom = 12.dp
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Contextual Greeting + Festival/Solar Term Badges
            if (state.greetingText.isNotBlank() || state.festivals.isNotEmpty()) {
                item(key = "greeting-card") {
                    GreetingAndFestivalGlassCard(
                        greeting = state.greetingText,
                        festivals = state.festivals,
                        festiveDecor = festiveDecorActive
                    )
                }
            }

            // Course vs Personal Event Time Conflict Alert
            if (state.conflicts.isNotEmpty()) {
                item(key = "conflicts-banner") {
                    AgendaConflictBanner(conflicts = state.conflicts)
                }
            }

            // All-day / Multi-day Personal Events from System Calendar
            if (state.allDayEvents.isNotEmpty()) {
                item(key = "all-day-events") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "全天与跨日安排 (${state.allDayEvents.size})",
                            style = MaterialTheme.typography.labelMedium,
                            color = glassColors.textSecondary,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                        state.allDayEvents.forEach { ev ->
                            PersonalEventGlassCard(resolved = ev)
                        }
                    }
                }
            }

            if (!hasAnyAgenda) {
                item(key = "empty-day") {
                    EmptyAgendaGlassCard(
                        isToday = isViewingToday,
                        isTomorrow = isViewingTomorrow,
                        greeting = state.greetingText,
                        onJumpToWeek = onJumpToWeek,
                        onCheckTomorrow = { viewModel.selectTomorrow() }
                    )
                }
            } else {
                if (heroItem != null) {
                    item(key = "hero") {
                        HeroGlassCourseCard(
                            course = heroItem,
                            onClick = { onClickCourse(heroItem.item.sessionId) }
                        )
                    }
                }

                item(key = "list-header") {
                    val remainingCourses = state.items.count { it.status != CourseTimeStatus.FINISHED }
                    val summaryParts = buildList {
                        if (state.items.isNotEmpty()) {
                            add(
                                if (isViewingToday) "${state.items.size} 门课（待上 $remainingCourses）"
                                else "${state.items.size} 门课"
                            )
                        }
                        if (state.personalEventCount > 0) {
                            add("${state.personalEventCount} 项个人日程")
                        }
                    }.joinToString(" · ")

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "时间线",
                            style = MaterialTheme.typography.titleSmall,
                            color = glassColors.textPrimary
                        )
                        Text(
                            text = summaryParts,
                            style = MaterialTheme.typography.labelMedium,
                            color = glassColors.textSecondary
                        )
                    }
                }

                items(state.timeline, key = { it.stableKey }) { entry ->
                    when (entry) {
                        is UnifiedAgendaEntry.CourseEntry -> TodayGlassCourseCard(
                            course = entry.course,
                            hasPersonalConflict = entry.hasPersonalConflict,
                            onClick = { onClickCourse(entry.course.item.sessionId) }
                        )
                        is UnifiedAgendaEntry.PersonalEventEntry -> PersonalEventGlassCard(
                            resolved = entry.resolved
                        )
                    }
                }
            }

            item(key = "bottom-clearance") {
                Spacer(
                    modifier = Modifier
                        .navigationBarsPadding()
                        .height(FLOATING_NAV_CLEARANCE + 16.dp)
                )
            }
        }
    }
}

@Composable
private fun GreetingAndFestivalGlassCard(
    greeting: String,
    festivals: List<FestivalItem>,
    festiveDecor: Boolean
) {
    val glassColors = LocalLiquidGlassColors.current
    val warmGold = Color(0xFFD97706)

    LiquidGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        style = if (festiveDecor) GlassSurfaceStyle.TINTED_ACCENT else GlassSurfaceStyle.CARD,
        elevation = 4.dp,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (festivals.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (festiveDecor) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = warmGold,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    festivals.forEach { fest ->
                        val pillTint = when {
                            fest.isSolemn -> glassColors.textSecondary
                            fest.category == FestivalCategory.SOLAR_TERM -> Color(0xFF0D9488)
                            fest.category == FestivalCategory.INTERNATIONAL -> Color(0xFF6366F1)
                            festiveDecor -> warmGold
                            else -> glassColors.accent
                        }
                        val suffix = when {
                            fest.isMakeupWorkday -> " · 调休补班"
                            fest.isConfirmedHolidayOff -> " · 休"
                            else -> ""
                        }
                        LiquidGlassBadge(
                            text = "${fest.name}$suffix",
                            tint = pillTint,
                            filled = false
                        )
                    }
                }
            }
            if (greeting.isNotBlank()) {
                Text(
                    text = greeting,
                    style = MaterialTheme.typography.bodySmall,
                    color = glassColors.textPrimary,
                    lineHeight = 19.sp
                )
            }
        }
    }
}

@Composable
private fun AgendaConflictBanner(conflicts: List<AgendaConflict>) {
    val glassColors = LocalLiquidGlassColors.current
    val hhmm = DateTimeFormatter.ofPattern("HH:mm")

    LiquidGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        style = GlassSurfaceStyle.ERROR_SOFT,
        elevation = 3.dp,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.WarningAmber,
                    contentDescription = null,
                    tint = glassColors.error,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "检测到 ${conflicts.size} 处课程与个人日程时间冲突",
                    style = MaterialTheme.typography.labelLarge,
                    color = glassColors.error
                )
            }
            conflicts.take(3).forEach { c ->
                Text(
                    text = "• ${c.course.item.name} 与「${c.personalEvent.event.title}」在 ${c.overlapStart.format(hhmm)}–${c.overlapEnd.format(hhmm)} 重叠",
                    style = MaterialTheme.typography.bodySmall,
                    color = glassColors.textPrimary
                )
            }
        }
    }
}

@Composable
private fun PersonalEventGlassCard(resolved: ResolvedPersonalEvent) {
    val glassColors = LocalLiquidGlassColors.current
    val event = resolved.event
    val isFinished = resolved.status == CourseTimeStatus.FINISHED
    val accentColor = if (event.colorInt != 0) {
        Color(event.colorInt).copy(alpha = 1f)
    } else {
        Color(0xFF8B5CF6)
    }

    LiquidGlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (isFinished) 0.62f else 1f),
        shape = RoundedCornerShape(20.dp),
        style = GlassSurfaceStyle.CARD,
        elevation = 4.dp,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(42.dp)
                    .clip(CircleShape)
                    .background(if (resolved.hasCourseConflict) glassColors.error else accentColor)
            )
            Spacer(modifier = Modifier.width(12.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Event,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = event.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = glassColors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (resolved.hasCourseConflict) {
                        LiquidGlassBadge(
                            text = "时间冲突",
                            tint = glassColors.error,
                            filled = false
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = event.calendarName,
                        style = MaterialTheme.typography.labelSmall,
                        color = accentColor
                    )
                    if (event.isRecurring) {
                        Icon(
                            imageVector = Icons.Rounded.Repeat,
                            contentDescription = "重复日程",
                            tint = glassColors.textTertiary,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                    if (event.location.isNotBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.LocationOn,
                                contentDescription = null,
                                tint = glassColors.textSecondary,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = event.location,
                                style = MaterialTheme.typography.bodySmall,
                                color = glassColors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = resolved.timeRangeText,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = glassColors.textPrimary
            )
        }
    }
}

@Composable
private fun EmptyAgendaGlassCard(
    isToday: Boolean,
    isTomorrow: Boolean,
    greeting: String,
    onJumpToWeek: () -> Unit,
    onCheckTomorrow: () -> Unit
) {
    val glassColors = LocalLiquidGlassColors.current
    val headline = when {
        isToday -> "今天没有课程与日程安排"
        isTomorrow -> "明天没有课程与日程安排"
        else -> "这一天没有课程与日程安排"
    }

    LiquidGlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        shape = RoundedCornerShape(26.dp),
        style = GlassSurfaceStyle.ELEVATED,
        elevation = 10.dp,
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 26.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            listOf(
                                glassColors.accent.copy(alpha = 0.20f),
                                glassColors.accentSecondary.copy(alpha = 0.14f)
                            )
                        )
                    )
                    .border(0.9.dp, glassColors.borderTopLeft, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.WbSunny,
                    contentDescription = null,
                    tint = glassColors.accent,
                    modifier = Modifier.size(28.dp)
                )
            }
            Text(
                text = headline,
                style = MaterialTheme.typography.titleMedium,
                color = glassColors.textPrimary
            )
            Text(
                text = greeting.ifBlank { "享受从容的一天，或前往周课表查看本周其他安排。" },
                style = MaterialTheme.typography.bodySmall,
                color = glassColors.textSecondary
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LiquidGlassButton(
                    text = "查看周课表",
                    icon = Icons.Rounded.CalendarToday,
                    primary = true,
                    height = 40.dp,
                    onClick = onJumpToWeek
                )
                if (isToday) {
                    LiquidGlassButton(
                        text = "看看明天",
                        primary = false,
                        height = 40.dp,
                        onClick = onCheckTomorrow
                    )
                }
            }
        }
    }
}

@Composable
private fun HeroGlassCourseCard(
    course: TodayCourseItem,
    onClick: () -> Unit
) {
    val glassColors = LocalLiquidGlassColors.current
    val swatch = courseSwatchFor(course.item.colorIndex)
    val label = if (course.status == CourseTimeStatus.ONGOING) "正在上课" else "下一节课"

    LiquidGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        style = GlassSurfaceStyle.TINTED_ACCENT,
        elevation = 10.dp,
        onClick = onClick,
        contentPadding = PaddingValues(18.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                LiquidGlassBadge(
                    text = label,
                    tint = if (course.status == CourseTimeStatus.ONGOING) glassColors.liveStatus else null,
                    filled = true
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Schedule,
                        contentDescription = null,
                        tint = glassColors.textSecondary,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "${course.startTimeText} – ${course.endTimeText}",
                        style = MaterialTheme.typography.labelLarge,
                        color = glassColors.textPrimary
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(4.dp)
                        .height(26.dp)
                        .clip(CircleShape)
                        .background(swatch.accent)
                )
                Text(
                    text = course.item.name,
                    style = MaterialTheme.typography.titleLarge,
                    color = glassColors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "第 ${course.item.startSection}-${course.item.endSection} 节",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = glassColors.textSecondary
                )
                if (course.item.location.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.LocationOn,
                            contentDescription = null,
                            tint = swatch.accent,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(2.dp))
                        Text(
                            text = course.item.location,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = glassColors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (course.item.teacher.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.Person,
                            contentDescription = null,
                            tint = glassColors.textSecondary,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(2.dp))
                        Text(
                            text = course.item.teacher,
                            style = MaterialTheme.typography.bodySmall,
                            color = glassColors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TodayGlassCourseCard(
    course: TodayCourseItem,
    hasPersonalConflict: Boolean,
    onClick: () -> Unit
) {
    val glassColors = LocalLiquidGlassColors.current
    val swatch = courseSwatchFor(course.item.colorIndex)
    val isFinished = course.status == CourseTimeStatus.FINISHED
    val isOngoing = course.status == CourseTimeStatus.ONGOING
    val isNext = course.isNext

    val statusText = when {
        isOngoing -> "进行中"
        isNext -> "下一节"
        isFinished -> "已结束"
        else -> "未开始"
    }
    val statusTint = when {
        isOngoing -> glassColors.liveStatus
        isNext -> swatch.accent
        isFinished -> glassColors.textTertiary
        else -> swatch.accent
    }

    LiquidGlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (isFinished) 0.58f else 1f),
        shape = RoundedCornerShape(20.dp),
        style = if (isOngoing || isNext) GlassSurfaceStyle.ELEVATED else GlassSurfaceStyle.CARD,
        elevation = if (isOngoing || isNext) 7.dp else 4.dp,
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 13.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(44.dp)
                    .clip(CircleShape)
                    .background(if (hasPersonalConflict) glassColors.error else swatch.accent)
            )
            Spacer(modifier = Modifier.width(12.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = course.item.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = glassColors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    LiquidGlassBadge(
                        text = statusText,
                        tint = statusTint,
                        filled = isOngoing
                    )
                    if (hasPersonalConflict) {
                        LiquidGlassBadge(
                            text = "日程冲突",
                            tint = glassColors.error,
                            filled = false
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "第 ${course.item.startSection}-${course.item.endSection} 节",
                        style = MaterialTheme.typography.bodySmall,
                        color = glassColors.textSecondary
                    )
                    if (course.item.location.isNotBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Rounded.LocationOn,
                                contentDescription = null,
                                modifier = Modifier.size(13.dp),
                                tint = glassColors.textSecondary
                            )
                            Text(
                                text = course.item.location,
                                style = MaterialTheme.typography.bodySmall,
                                color = glassColors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (course.item.teacher.isNotBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Rounded.Person,
                                contentDescription = null,
                                modifier = Modifier.size(13.dp),
                                tint = glassColors.textSecondary
                            )
                            Text(
                                text = course.item.teacher,
                                style = MaterialTheme.typography.bodySmall,
                                color = glassColors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = course.startTimeText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isOngoing || isNext) glassColors.accent else glassColors.textPrimary
                )
                Text(
                    text = course.endTimeText,
                    fontSize = 11.sp,
                    color = glassColors.textTertiary
                )
            }
        }
    }
}
