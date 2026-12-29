package com.personal.campus.schedule.ui.today

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personal.campus.schedule.domain.model.CourseTimeStatus
import com.personal.campus.schedule.domain.model.TodayCourseItem
import com.personal.campus.schedule.domain.usecase.SemesterTimeState
import com.personal.campus.schedule.ui.FLOATING_NAV_CLEARANCE
import com.personal.campus.schedule.ui.components.GlassSurfaceStyle
import com.personal.campus.schedule.ui.components.LiquidGlassBadge
import com.personal.campus.schedule.ui.components.LiquidGlassButton
import com.personal.campus.schedule.ui.components.LiquidGlassSurface
import com.personal.campus.schedule.ui.theme.LocalLiquidGlassColors
import com.personal.campus.schedule.ui.theme.courseSwatchFor
import com.personal.campus.schedule.util.DateTimeUtils

@Composable
fun TodayScreen(
    viewModel: TodayViewModel,
    onJumpToWeek: () -> Unit,
    onClickCourse: (sessionId: Long) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val glassColors = LocalLiquidGlassColors.current

    val dayLabel = DateTimeUtils.dayOfWeekFullLabel(state.date.dayOfWeek.value)
    val weekLabel = when (state.weekStatus.state) {
        SemesterTimeState.IN_PROGRESS -> "第 ${state.weekStatus.rawWeek} 周"
        SemesterTimeState.BEFORE_START -> "尚未开学"
        SemesterTimeState.AFTER_END -> "学期已结束"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        // Floating Title & Date Pill Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "今日课程",
                    style = MaterialTheme.typography.titleLarge,
                    color = glassColors.textPrimary
                )
                Text(
                    text = "${DateTimeUtils.formatDate(state.date)} · $dayLabel",
                    style = MaterialTheme.typography.labelMedium,
                    color = glassColors.textSecondary
                )
            }
            LiquidGlassBadge(
                text = weekLabel,
                tint = glassColors.accent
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

        if (state.items.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
                    .padding(horizontal = 28.dp)
                    .padding(bottom = FLOATING_NAV_CLEARANCE + 24.dp),
                contentAlignment = Alignment.Center
            ) {
                LiquidGlassSurface(
                    shape = RoundedCornerShape(28.dp),
                    style = GlassSurfaceStyle.ELEVATED,
                    elevation = 12.dp,
                    contentPadding = PaddingValues(horizontal = 26.dp, vertical = 28.dp)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(58.dp)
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
                                modifier = Modifier.size(30.dp)
                            )
                        }
                        Text(
                            text = "今天没有课程安排",
                            style = MaterialTheme.typography.titleMedium,
                            color = glassColors.textPrimary
                        )
                        Text(
                            text = "享受从容的一天，或前往周课表查看本周其他安排。",
                            style = MaterialTheme.typography.bodySmall,
                            color = glassColors.textSecondary
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        LiquidGlassButton(
                            text = "查看本周课表",
                            icon = Icons.Rounded.CalendarToday,
                            primary = true,
                            height = 42.dp,
                            onClick = onJumpToWeek
                        )
                    }
                }
            }
            return@Column
        }

        val ongoing = state.items.firstOrNull { it.status == CourseTimeStatus.ONGOING }
        val heroItem = ongoing ?: state.nextCourse

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 4.dp,
                bottom = 12.dp
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (heroItem != null) {
                item(key = "hero") {
                    HeroGlassCourseCard(
                        course = heroItem,
                        onClick = { onClickCourse(heroItem.item.sessionId) }
                    )
                }
            }

            item(key = "list-header") {
                val remaining = state.items.count { it.status != CourseTimeStatus.FINISHED }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "今日日程",
                        style = MaterialTheme.typography.titleSmall,
                        color = glassColors.textPrimary
                    )
                    Text(
                        text = "共 ${state.items.size} 门 · 待上 $remaining 门",
                        style = MaterialTheme.typography.labelMedium,
                        color = glassColors.textSecondary
                    )
                }
            }

            items(state.items, key = { "${it.item.sessionId}-${it.item.startSection}" }) { course ->
                TodayGlassCourseCard(
                    course = course,
                    onClick = { onClickCourse(course.item.sessionId) }
                )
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
                    tint = if (course.status == CourseTimeStatus.ONGOING) glassColors.accentSecondary else glassColors.accent,
                    filled = true
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Schedule,
                        contentDescription = null,
                        tint = glassColors.accent,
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
                            tint = glassColors.accent,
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
        isOngoing -> glassColors.accentSecondary
        isNext -> glassColors.accent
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
                    .background(swatch.accent)
            )
            Spacer(modifier = Modifier.width(12.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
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
