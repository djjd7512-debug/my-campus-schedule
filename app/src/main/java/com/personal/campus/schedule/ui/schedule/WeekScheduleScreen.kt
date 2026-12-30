package com.personal.campus.schedule.ui.schedule

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personal.campus.schedule.data.local.entity.SemesterEntity
import com.personal.campus.schedule.data.local.entity.SessionSource
import com.personal.campus.schedule.data.local.entity.TimeSlotEntity
import com.personal.campus.schedule.domain.calendar.FestivalAmbianceResolver
import com.personal.campus.schedule.domain.model.EditScope
import com.personal.campus.schedule.domain.model.GlassEffectMode
import com.personal.campus.schedule.domain.model.ScheduledCourseItem
import com.personal.campus.schedule.domain.usecase.SemesterTimeState
import com.personal.campus.schedule.ui.FLOATING_NAV_CLEARANCE
import com.personal.campus.schedule.ui.components.FestivalAmbianceHeaderStrip
import com.personal.campus.schedule.ui.components.GlassSurfaceStyle
import com.personal.campus.schedule.ui.components.LiquidGlassBadge
import com.personal.campus.schedule.ui.components.LiquidGlassButton
import com.personal.campus.schedule.ui.components.LiquidGlassChip
import com.personal.campus.schedule.ui.components.LiquidGlassDialog
import com.personal.campus.schedule.ui.components.LiquidGlassDivider
import com.personal.campus.schedule.ui.components.LiquidGlassSurface
import com.personal.campus.schedule.ui.components.rememberIsPowerSaveMode
import com.personal.campus.schedule.ui.editor.CourseEditorSheet
import com.personal.campus.schedule.ui.theme.LocalIsDarkTheme
import com.personal.campus.schedule.ui.theme.LocalLiquidGlassColors
import com.personal.campus.schedule.ui.theme.LocalLiquidGlassConfig
import com.personal.campus.schedule.ui.theme.courseSwatchFor
import com.personal.campus.schedule.util.DateTimeUtils
import com.personal.campus.schedule.util.WeekMaskUtils

private val TIME_COL_WIDTH = 36.dp
private val GRID_HORIZONTAL_INSET = 6.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WeekScheduleScreen(
    viewModel: WeekScheduleViewModel,
    highlightSessionId: Long? = null,
    onConsumeHighlight: () -> Unit = {},
    syncBannerMessage: String? = null,
    onDismissSyncBanner: () -> Unit = {},
    onOpenSync: () -> Unit = {},
    onOpenImport: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val isDark = LocalIsDarkTheme.current
    val glassColors = LocalLiquidGlassColors.current
    val glassConfig = LocalLiquidGlassConfig.current
    val isPowerSave = rememberIsPowerSaveMode()
    val festivalAmbiance = remember(
        state.today,
        state.festivalDecorationEnabled,
        state.festivalAnimationEnabled,
        state.festivalPreviewThemeId,
        isPowerSave,
        glassConfig.mode
    ) {
        FestivalAmbianceResolver.resolve(
            date = state.today,
            decorationEnabled = state.festivalDecorationEnabled,
            animationEnabled = state.festivalAnimationEnabled,
            previewThemeIdRaw = state.festivalPreviewThemeId,
            isPowerSaveMode = isPowerSave,
            reducedGlassMode = glassConfig.mode == GlassEffectMode.REDUCED
        )
    }

    var showWeekPicker by remember { mutableStateOf(false) }
    var showSemesterPicker by remember { mutableStateOf(false) }
    var selectedDetailItem by remember { mutableStateOf<ScheduledCourseItem?>(null) }
    var editorRequest by remember { mutableStateOf<EditorRequest?>(null) }
    var deleteConfirmItem by remember { mutableStateOf<ScheduledCourseItem?>(null) }

    LaunchedEffect(highlightSessionId, state.courses) {
        if (highlightSessionId != null && state.courses.isNotEmpty()) {
            val found = state.courses.firstOrNull { it.sessionId == highlightSessionId }
            if (found != null) {
                selectedDetailItem = found
                onConsumeHighlight()
            }
        }
    }

    val semester = state.semester
    val totalWeeks = semester?.totalWeeks ?: 20
    val isViewingCurrentWeek = state.selectedWeek == state.currentWeekStatus.clampedWeek

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        // 1. Floating Liquid Glass Top Capsule Toolbar
        WeekFloatingHeader(
            selectedWeek = state.selectedWeek,
            totalWeeks = totalWeeks,
            semesterName = semester?.name,
            hasMultipleSemesters = state.allSemesters.size > 1,
            weekState = state.currentWeekStatus.state,
            isViewingCurrentWeek = isViewingCurrentWeek,
            onPrevWeek = { viewModel.previousWeek() },
            onNextWeek = { viewModel.nextWeek() },
            onOpenWeekPicker = { showWeekPicker = true },
            onOpenSemesterPicker = { showSemesterPicker = true },
            onBackToCurrentWeek = { viewModel.backToCurrentWeek() },
            onOpenSync = onOpenSync,
            onOpenImport = onOpenImport,
            onAddCourse = {
                editorRequest = EditorRequest(
                    editingItem = null,
                    dayOfWeek = state.today.dayOfWeek.value,
                    startSection = 1,
                    endSection = 2
                )
            }
        )

        // Subtle non-obstructive festival ambiance strip (never alters schedule or blocks interactions)
        if (festivalAmbiance.isActive) {
            FestivalAmbianceHeaderStrip(
                ambiance = festivalAmbiance,
                height = 42.dp,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 3.dp)
            )
        }

        // Subtle Liquid Glass banner when browsing a historical / non-reminder semester
        if (state.isViewingNonReminderSemester && semester != null) {
            LiquidGlassSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 3.dp),
                shape = RoundedCornerShape(16.dp),
                style = GlassSurfaceStyle.CARD,
                elevation = 3.dp,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "正在浏览非当前提醒学期（今日日程与提醒仍按「${state.currentReminderSemester?.name}」运行）",
                        style = MaterialTheme.typography.labelSmall,
                        color = glassColors.textSecondary,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "回当前学期",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = glassColors.accent,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(glassColors.accentSoft)
                            .clickable { viewModel.returnToCurrentReminderSemester() }
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
        }

        // Optional sync completion glass banner
        syncBannerMessage?.let { msg ->
            LiquidGlassSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                shape = RoundedCornerShape(16.dp),
                style = GlassSurfaceStyle.TINTED_ACCENT,
                elevation = 4.dp,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = glassColors.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "知道了",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = glassColors.accent,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(onClick = onDismissSyncBanner)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }

        if (state.isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = FLOATING_NAV_CLEARANCE),
                contentAlignment = Alignment.Center
            ) {
                LiquidGlassSurface(
                    shape = RoundedCornerShape(24.dp),
                    style = GlassSurfaceStyle.ELEVATED,
                    contentPadding = PaddingValues(24.dp)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(
                            color = glassColors.accent,
                            strokeWidth = 2.6.dp,
                            modifier = Modifier.size(30.dp)
                        )
                        Text(
                            text = "正在加载课表…",
                            style = MaterialTheme.typography.bodySmall,
                            color = glassColors.textSecondary
                        )
                    }
                }
            }
            return@Column
        }

        // 2. Compact Translucent Weekday Header Strip
        WeekdayGlassHeaderRow(
            dates = state.weekDates,
            today = state.today
        )

        Spacer(modifier = Modifier.height(4.dp))

        // 3. Adaptive High-Utilization Timetable Grid
        val slots = state.timeSlots.ifEmpty {
            DateTimeUtils.defaultTimeSlots.mapIndexed { idx, (s, e) ->
                TimeSlotEntity(id = idx.toLong(), semesterId = 0L, sectionNumber = idx + 1, startTime = s, endTime = e)
            }
        }
        val sectionCount = slots.size.coerceAtLeast(10)

        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            // Fit the full 10-section day neatly above the floating bottom glass capsule on modern phones,
            // while preserving generous card readability (bounded 54dp..64dp) and smooth vertical scroll.
            val visibleScheduleHeight = (maxHeight - FLOATING_NAV_CLEARANCE - 16.dp).coerceAtLeast(420.dp)
            val sectionHeight: Dp = (visibleScheduleHeight / sectionCount.coerceAtMost(10))
                .coerceIn(54.dp, 64.dp)
            val totalGridHeight = sectionHeight * sectionCount

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(bottom = FLOATING_NAV_CLEARANCE + 12.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = GRID_HORIZONTAL_INSET)
                            .height(totalGridHeight)
                    ) {
                        // Left Time & Section Axis (ultra-clean, minimal visual weight)
                        Column(
                            modifier = Modifier
                                .width(TIME_COL_WIDTH)
                                .fillMaxHeight()
                        ) {
                            for (idx in 0 until sectionCount) {
                                val slot = slots.getOrNull(idx)
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(sectionHeight)
                                        .drawBehind {
                                            if (idx > 0) {
                                                val isBreak = idx == 4 || idx == 8
                                                drawLine(
                                                    color = if (isBreak) glassColors.gridBreakLine else glassColors.gridLine,
                                                    start = Offset(4.dp.toPx(), 0f),
                                                    end = Offset(size.width - 2.dp.toPx(), 0f),
                                                    strokeWidth = if (isBreak) 0.8.dp.toPx() else 0.5.dp.toPx()
                                                )
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(
                                            text = "${idx + 1}",
                                            fontSize = 11.5.sp,
                                            lineHeight = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = glassColors.textPrimary
                                        )
                                        if (slot != null) {
                                            Text(
                                                text = slot.startTime,
                                                fontSize = 8.5.sp,
                                                lineHeight = 10.sp,
                                                color = glassColors.textSecondary
                                            )
                                            Text(
                                                text = slot.endTime,
                                                fontSize = 8.sp,
                                                lineHeight = 9.5.sp,
                                                color = glassColors.textTertiary
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // 7-day Timetable Grid Canvas + Tap Cells + Liquid Glass Course Cards
                        BoxWithConstraints(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .drawBehind {
                                    val colW = size.width / 7f
                                    val rowH = size.height / sectionCount.toFloat()

                                    // Delicate horizontal hairlines (slightly emphasized after section 4 & 8)
                                    for (r in 1 until sectionCount) {
                                        val y = rowH * r
                                        val isBreak = r == 4 || r == 8
                                        drawLine(
                                            color = if (isBreak) glassColors.gridBreakLine else glassColors.gridLine,
                                            start = Offset(0f, y),
                                            end = Offset(size.width, y),
                                            strokeWidth = if (isBreak) 0.85.dp.toPx() else 0.5.dp.toPx()
                                        )
                                    }
                                    // Subtle vertical column hairlines
                                    for (c in 1 until 7) {
                                        val x = colW * c
                                        drawLine(
                                            color = glassColors.gridLine,
                                            start = Offset(x, 0f),
                                            end = Offset(x, size.height),
                                            strokeWidth = 0.5.dp.toPx()
                                        )
                                    }
                                }
                        ) {
                            val colWidth: Dp = maxWidth / 7

                            // Tap-to-add background slots + soft Today column wash
                            Row(modifier = Modifier.fillMaxSize()) {
                                for (dayIdx in 0 until 7) {
                                    val isTodayCol = state.weekDates.getOrNull(dayIdx) == state.today
                                    Column(
                                        modifier = Modifier
                                            .width(colWidth)
                                            .fillMaxHeight()
                                            .then(
                                                if (isTodayCol) {
                                                    Modifier.background(
                                                        Brush.verticalGradient(
                                                            listOf(
                                                                glassColors.todayColumnTint,
                                                                glassColors.todayColumnTint.copy(alpha = glassColors.todayColumnTint.alpha * 0.35f)
                                                            )
                                                        )
                                                    )
                                                } else {
                                                    Modifier
                                                }
                                            )
                                    ) {
                                        for (secIdx in 1..sectionCount) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(sectionHeight)
                                                    .clickable {
                                                        val defaultEnd = (secIdx + 1).coerceAtMost(sectionCount)
                                                        editorRequest = EditorRequest(
                                                            editingItem = null,
                                                            dayOfWeek = dayIdx + 1,
                                                            startSection = secIdx,
                                                            endSection = defaultEnd
                                                        )
                                                    }
                                            )
                                        }
                                    }
                                }
                            }

                            // Course cards overlay
                            for (course in state.courses) {
                                val dayIndex = (course.dayOfWeek - 1).coerceIn(0, 6)
                                val span = (course.endSection - course.startSection + 1).coerceAtLeast(1)
                                val laneWidth = colWidth / course.conflictCount.coerceAtLeast(1)
                                val xOffset = colWidth * dayIndex + laneWidth * course.conflictIndex
                                val yOffset = sectionHeight * (course.startSection - 1)
                                val cardHeight = sectionHeight * span

                                CourseGridGlassCard(
                                    item = course,
                                    span = span,
                                    isDark = isDark,
                                    modifier = Modifier
                                        .offset(x = xOffset, y = yOffset)
                                        .width(laneWidth)
                                        .height(cardHeight)
                                        .padding(horizontal = 1.2.dp, vertical = 1.3.dp),
                                    onClick = { selectedDetailItem = course }
                                )
                            }
                        }
                    }
                }

                // Serene floating Liquid Glass empty state when the week has no classes
                if (state.courses.isEmpty()) {
                    LiquidGlassSurface(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 128.dp, start = 28.dp, end = 28.dp),
                        shape = RoundedCornerShape(26.dp),
                        style = GlassSurfaceStyle.ELEVATED,
                        elevation = 14.dp,
                        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 22.dp)
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(glassColors.accentSoft)
                                    .border(0.8.dp, glassColors.borderTopLeft, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CalendarMonth,
                                    contentDescription = null,
                                    tint = glassColors.accent,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Text(
                                text = if (state.semesterSessionCount == 0) {
                                    "「${semester?.name ?: "当前学期"}」暂无课程"
                                } else {
                                    "第 ${state.selectedWeek} 周暂无课程"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                color = glassColors.textPrimary,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = if (state.semesterSessionCount == 0) {
                                    "该学期目前为空，可在线同步、导入 Excel 或手动添加课程，不会影响其他已保存学期。"
                                } else {
                                    "可在线同步教务课表、导入 Excel，或轻点空格添加课程。"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = glassColors.textSecondary,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                LiquidGlassButton(
                                    text = "同步课表",
                                    icon = Icons.Rounded.Sync,
                                    primary = true,
                                    height = 40.dp,
                                    onClick = onOpenSync
                                )
                                LiquidGlassButton(
                                    text = "导入 Excel",
                                    primary = false,
                                    height = 40.dp,
                                    onClick = onOpenImport
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Week picker sheet
    if (showWeekPicker) {
        WeekPickerGlassSheet(
            selectedWeek = state.selectedWeek,
            currentWeek = state.currentWeekStatus.clampedWeek,
            totalWeeks = totalWeeks,
            onSelect = { w ->
                viewModel.selectWeek(w)
                showWeekPicker = false
            },
            onDismiss = { showWeekPicker = false }
        )
    }

    // Multi-semester switcher glass sheet
    if (showSemesterPicker) {
        SemesterSwitcherGlassSheet(
            semesters = state.allSemesters,
            viewingSemesterId = semester?.id ?: -1L,
            reminderSemesterId = state.currentReminderSemester?.id ?: -1L,
            sessionCountBySemester = state.sessionCountBySemester,
            onSwitchViewing = { id ->
                viewModel.switchViewingSemester(id)
                showSemesterPicker = false
            },
            onSetReminder = { id ->
                viewModel.setCurrentReminderSemester(id)
            },
            onDismiss = { showSemesterPicker = false }
        )
    }

    // Course detail sheet
    selectedDetailItem?.let { item ->
        val overlappingItems = state.courses.filter {
            it.dayOfWeek == item.dayOfWeek &&
                it.startSection <= item.endSection &&
                it.endSection >= item.startSection
        }
        CourseDetailGlassSheet(
            item = item,
            overlappingItems = overlappingItems,
            timeSlots = state.timeSlots,
            currentWeek = state.selectedWeek,
            onSelectSibling = { selectedDetailItem = it },
            onDismiss = { selectedDetailItem = null },
            onEdit = {
                selectedDetailItem = null
                editorRequest = EditorRequest(
                    editingItem = item,
                    dayOfWeek = item.dayOfWeek,
                    startSection = item.startSection,
                    endSection = item.endSection
                )
            },
            onDelete = {
                selectedDetailItem = null
                deleteConfirmItem = item
            },
            onRestore = {
                viewModel.restoreOverrides(item.sessionId) {
                    selectedDetailItem = null
                }
            }
        )
    }

    // Course add/edit sheet
    editorRequest?.let { req ->
        CourseEditorSheet(
            editingItem = req.editingItem,
            initialDayOfWeek = req.dayOfWeek,
            initialStartSection = req.startSection,
            initialEndSection = req.endSection,
            currentWeek = state.selectedWeek,
            totalWeeks = totalWeeks,
            maxSectionCount = state.timeSlots.size.coerceAtLeast(10),
            onDismiss = { editorRequest = null },
            onSave = { scope, input ->
                val editing = req.editingItem
                if (editing == null) {
                    viewModel.addCourse(input) { editorRequest = null }
                } else {
                    viewModel.editCourse(editing.sessionId, scope, state.selectedWeek, input) {
                        editorRequest = null
                    }
                }
            }
        )
    }

    // Delete confirmation glass dialog
    deleteConfirmItem?.let { item ->
        LiquidGlassDialog(
            onDismissRequest = { deleteConfirmItem = null },
            title = {
                Text(
                    text = "删除「${item.name}」",
                    style = MaterialTheme.typography.titleMedium,
                    color = glassColors.textPrimary
                )
            },
            content = {
                Text(
                    text = "请选择仅移除第 ${state.selectedWeek} 周的该节安排，或删除该课程的全部适用周次。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = glassColors.textSecondary
                )
            },
            actions = {
                LiquidGlassButton(
                    text = "取消",
                    primary = false,
                    height = 38.dp,
                    onClick = { deleteConfirmItem = null }
                )
                LiquidGlassButton(
                    text = "仅删本周",
                    primary = false,
                    height = 38.dp,
                    onClick = {
                        viewModel.deleteCourse(item.sessionId, EditScope.SINGLE_WEEK, state.selectedWeek) {
                            deleteConfirmItem = null
                        }
                    }
                )
                LiquidGlassButton(
                    text = "删全部周",
                    primary = true,
                    destructive = true,
                    height = 38.dp,
                    onClick = {
                        viewModel.deleteCourse(item.sessionId, EditScope.ALL_WEEKS, state.selectedWeek) {
                            deleteConfirmItem = null
                        }
                    }
                )
            }
        )
    }
}

private data class EditorRequest(
    val editingItem: ScheduledCourseItem?,
    val dayOfWeek: Int,
    val startSection: Int,
    val endSection: Int
)

@Composable
private fun WeekFloatingHeader(
    selectedWeek: Int,
    totalWeeks: Int,
    semesterName: String?,
    hasMultipleSemesters: Boolean,
    weekState: SemesterTimeState,
    isViewingCurrentWeek: Boolean,
    onPrevWeek: () -> Unit,
    onNextWeek: () -> Unit,
    onOpenWeekPicker: () -> Unit,
    onOpenSemesterPicker: () -> Unit,
    onBackToCurrentWeek: () -> Unit,
    onOpenSync: () -> Unit,
    onOpenImport: () -> Unit,
    onAddCourse: () -> Unit
) {
    val glassColors = LocalLiquidGlassColors.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Left: Floating Glass Week Selector Capsule
        LiquidGlassSurface(
            modifier = Modifier
                .weight(1f)
                .height(50.dp),
            shape = CircleShape,
            style = GlassSurfaceStyle.ELEVATED,
            elevation = 8.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable(enabled = selectedWeek > 1, role = Role.Button, onClick = onPrevWeek),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ChevronLeft,
                        contentDescription = "上一周",
                        tint = if (selectedWeek > 1) glassColors.textPrimary else glassColors.textTertiary.copy(alpha = 0.45f),
                        modifier = Modifier.size(20.dp)
                    )
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(onClick = onOpenWeekPicker)
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "第 $selectedWeek 周",
                            fontSize = 15.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = glassColors.textPrimary,
                            maxLines = 1
                        )
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "选择教学周",
                            tint = glassColors.textSecondary,
                            modifier = Modifier.size(15.dp)
                        )
                        if (!isViewingCurrentWeek) {
                            Text(
                                text = "回本周",
                                fontSize = 10.sp,
                                lineHeight = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = glassColors.onAccentFill,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(glassColors.accentFillStart)
                                    .clickable(onClick = onBackToCurrentWeek)
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        } else {
                            val badge = when (weekState) {
                                SemesterTimeState.BEFORE_START -> "未开学"
                                SemesterTimeState.AFTER_END -> "已结课"
                                SemesterTimeState.IN_PROGRESS -> "本周"
                            }
                            Text(
                                text = badge,
                                fontSize = 9.5.sp,
                                lineHeight = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = glassColors.accent,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(glassColors.accentSoft)
                                    .padding(horizontal = 6.dp, vertical = 1.5.dp)
                            )
                        }
                    }
                    if (!semesterName.isNullOrBlank()) {
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(onClick = onOpenSemesterPicker)
                                .padding(horizontal = 4.dp, vertical = 0.5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = semesterName,
                                fontSize = 10.sp,
                                lineHeight = 12.sp,
                                color = glassColors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (hasMultipleSemesters) {
                                Icon(
                                    imageVector = Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = "切换学期",
                                    tint = glassColors.accent,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable(enabled = selectedWeek < totalWeeks, role = Role.Button, onClick = onNextWeek),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = "下一周",
                        tint = if (selectedWeek < totalWeeks) glassColors.textPrimary else glassColors.textTertiary.copy(alpha = 0.45f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // Right: Unified Floating Glass Action Capsule (Sync | Import | Add)
        LiquidGlassSurface(
            modifier = Modifier.height(50.dp),
            shape = CircleShape,
            style = GlassSurfaceStyle.ELEVATED,
            elevation = 8.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxHeight()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CapsuleToolbarIcon(
                    icon = Icons.Rounded.Sync,
                    contentDescription = "同步课表",
                    tint = glassColors.textPrimary,
                    onClick = onOpenSync
                )
                Box(
                    modifier = Modifier
                        .width(0.6.dp)
                        .height(18.dp)
                        .background(glassColors.divider)
                )
                CapsuleToolbarIcon(
                    icon = Icons.Rounded.FileUpload,
                    contentDescription = "导入课表",
                    tint = glassColors.textPrimary,
                    onClick = onOpenImport
                )
                Box(
                    modifier = Modifier
                        .width(0.6.dp)
                        .height(18.dp)
                        .background(glassColors.divider)
                )
                CapsuleToolbarIcon(
                    icon = Icons.Rounded.Add,
                    contentDescription = "添加课程",
                    tint = glassColors.accent,
                    onClick = onAddCourse
                )
            }
        }
    }
}

@Composable
private fun CapsuleToolbarIcon(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(width = 38.dp, height = 40.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(19.dp)
        )
    }
}

@Composable
private fun WeekdayGlassHeaderRow(
    dates: List<java.time.LocalDate>,
    today: java.time.LocalDate
) {
    val glassColors = LocalLiquidGlassColors.current

    LiquidGlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GRID_HORIZONTAL_INSET),
        shape = RoundedCornerShape(16.dp),
        style = GlassSurfaceStyle.CARD,
        elevation = 3.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier.width(TIME_COL_WIDTH),
                contentAlignment = Alignment.Center
            ) {
                val monthText = dates.firstOrNull()?.monthValue?.let { "${it}月" } ?: ""
                Text(
                    text = monthText,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = glassColors.textSecondary
                )
            }
            for (i in 0 until 7) {
                val date = dates.getOrNull(i)
                val isToday = date == today
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 1.5.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .then(
                            if (isToday) {
                                Modifier
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(glassColors.accentFillStart, glassColors.accentFillEnd)
                                        )
                                    )
                                    .border(0.7.dp, Color.White.copy(alpha = 0.45f), RoundedCornerShape(11.dp))
                            } else {
                                Modifier
                            }
                        )
                        .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = DateTimeUtils.dayOfWeekShortLabel(i + 1),
                        fontSize = 11.sp,
                        lineHeight = 13.sp,
                        fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium,
                        color = if (isToday) glassColors.onAccentFill else glassColors.textPrimary
                    )
                    if (date != null) {
                        Text(
                            text = DateTimeUtils.formatMonthDay(date),
                            fontSize = 9.5.sp,
                            lineHeight = 11.sp,
                            color = if (isToday) glassColors.onAccentFill.copy(alpha = 0.85f) else glassColors.textSecondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CourseGridGlassCard(
    item: ScheduledCourseItem,
    span: Int,
    isDark: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val glassColors = LocalLiquidGlassColors.current
    val swatch = courseSwatchFor(item.colorIndex)
    val cardShape = RoundedCornerShape(10.dp)

    val fillTop = when {
        !item.isInCurrentWeek -> glassColors.chipFillTop.copy(alpha = 0.45f)
        isDark -> swatch.darkBg.copy(alpha = 0.80f)
        else -> swatch.lightBg.copy(alpha = 0.88f)
    }
    val fillBottom = when {
        !item.isInCurrentWeek -> glassColors.chipFillBottom.copy(alpha = 0.35f)
        isDark -> swatch.darkBg.copy(alpha = 0.62f)
        else -> swatch.lightBg.copy(alpha = 0.72f)
    }
    val textColor = when {
        !item.isInCurrentWeek -> glassColors.textSecondary
        isDark -> swatch.darkText
        else -> swatch.lightText
    }
    val borderBrush = if (item.conflictCount > 1) {
        Brush.linearGradient(listOf(glassColors.error.copy(alpha = 0.85f), glassColors.error.copy(alpha = 0.45f)))
    } else if (!item.isInCurrentWeek) {
        Brush.linearGradient(listOf(glassColors.borderMiddle, glassColors.borderBottomRight))
    } else {
        Brush.linearGradient(
            listOf(
                if (isDark) Color.White.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.92f),
                swatch.accent.copy(alpha = if (isDark) 0.42f else 0.32f)
            )
        )
    }

    val nameMaxLines = when {
        span >= 4 -> 6
        span == 3 -> 5
        span == 2 && item.conflictCount > 1 -> 5
        span == 2 -> 4
        else -> 2
    }

    Box(
        modifier = modifier
            .alpha(if (item.isInCurrentWeek) 1f else 0.56f)
            .clip(cardShape)
            .drawWithCache {
                val bgBrush = Brush.linearGradient(
                    colors = listOf(fillTop, fillBottom),
                    start = Offset.Zero,
                    end = Offset(size.width * 0.4f, size.height)
                )
                val topGlow = Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = if (isDark) 0.11f else 0.42f),
                        Color.Transparent
                    ),
                    endY = (size.height * 0.34f).coerceAtLeast(14f)
                )
                onDrawBehind {
                    drawRect(bgBrush)
                    drawRect(topGlow)
                }
            }
            .border(
                width = if (item.conflictCount > 1) 1.15.dp else 0.75.dp,
                brush = borderBrush,
                shape = cardShape
            )
            .clickable(onClick = onClick)
            .padding(
                horizontal = if (item.conflictCount > 1) 2.2.dp else 3.5.dp,
                vertical = 4.dp
            )
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                // Micro translucent jewel accent bar (zero horizontal space loss)
                if (item.isInCurrentWeek) {
                    Box(
                        modifier = Modifier
                            .width(14.dp)
                            .height(2.5.dp)
                            .clip(CircleShape)
                            .background(swatch.accent.copy(alpha = if (isDark) 0.9f else 0.75f))
                    )
                }
                Text(
                    text = if (item.isInCurrentWeek) item.name else "[非本周]${item.name}",
                    fontSize = if (item.conflictCount > 1) 9.5.sp else 10.5.sp,
                    lineHeight = if (item.conflictCount > 1) 11.5.sp else 12.8.sp,
                    letterSpacing = (-0.15).sp,
                    fontWeight = FontWeight.SemiBold,
                    color = textColor,
                    maxLines = nameMaxLines,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                if (span >= 3 && item.teacher.isNotBlank() && item.conflictCount == 1) {
                    Text(
                        text = item.teacher,
                        fontSize = 8.5.sp,
                        lineHeight = 10.sp,
                        color = textColor.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (item.location.isNotBlank()) {
                    Text(
                        text = item.location,
                        fontSize = 9.sp,
                        lineHeight = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = textColor.copy(alpha = 0.86f),
                        maxLines = if (span >= 2) 2 else 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (item.conflictCount > 1) {
                    Text(
                        text = "冲突",
                        fontSize = 8.sp,
                        lineHeight = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = glassColors.error
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun WeekPickerGlassSheet(
    selectedWeek: Int,
    currentWeek: Int,
    totalWeeks: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val glassColors = LocalLiquidGlassColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = glassColors.sheetFillTop,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { GlassSheetHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "切换教学周",
                    style = MaterialTheme.typography.titleMedium,
                    color = glassColors.textPrimary
                )
                if (selectedWeek != currentWeek) {
                    LiquidGlassChip(
                        text = "回到第${currentWeek}周",
                        selected = true,
                        onClick = { onSelect(currentWeek) }
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for (w in 1..totalWeeks) {
                    val isSelected = w == selectedWeek
                    val isCurrent = w == currentWeek
                    val pillShape = RoundedCornerShape(14.dp)
                    Box(
                        modifier = Modifier
                            .size(width = 62.dp, height = 44.dp)
                            .clip(pillShape)
                            .background(
                                when {
                                    isSelected -> Brush.linearGradient(
                                        listOf(glassColors.accentFillStart, glassColors.accentFillEnd)
                                    )
                                    isCurrent -> Brush.linearGradient(
                                        listOf(glassColors.accentSoft, glassColors.accentSoft)
                                    )
                                    else -> Brush.linearGradient(
                                        listOf(glassColors.chipFillTop, glassColors.chipFillBottom)
                                    )
                                }
                            )
                            .border(
                                width = 0.85.dp,
                                color = when {
                                    isSelected -> Color.White.copy(alpha = 0.45f)
                                    isCurrent -> glassColors.accent.copy(alpha = 0.45f)
                                    else -> glassColors.borderMiddle
                                },
                                shape = pillShape
                            )
                            .clickable { onSelect(w) },
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "第${w}周",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isSelected || isCurrent) FontWeight.Bold else FontWeight.Medium,
                                color = when {
                                    isSelected -> glassColors.onAccentFill
                                    isCurrent -> glassColors.textPrimary
                                    else -> glassColors.textPrimary
                                }
                            )
                            if (isCurrent) {
                                Text(
                                    text = "本周",
                                    fontSize = 8.5.sp,
                                    lineHeight = 10.sp,
                                    color = if (isSelected) glassColors.onAccentFill.copy(alpha = 0.85f) else glassColors.textSecondary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CourseDetailGlassSheet(
    item: ScheduledCourseItem,
    overlappingItems: List<ScheduledCourseItem>,
    timeSlots: List<TimeSlotEntity>,
    currentWeek: Int,
    onSelectSibling: (ScheduledCourseItem) -> Unit,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onRestore: () -> Unit
) {
    val glassColors = LocalLiquidGlassColors.current
    val swatch = courseSwatchFor(item.colorIndex)
    val startSlot = timeSlots.firstOrNull { it.sectionNumber == item.startSection }
    val endSlot = timeSlots.firstOrNull { it.sectionNumber == item.endSection }
    val timeRange = if (startSlot != null && endSlot != null) {
        "${startSlot.startTime} - ${endSlot.endTime}"
    } else {
        ""
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = glassColors.sheetFillTop,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { GlassSheetHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (overlappingItems.size > 1) {
                LiquidGlassSurface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    style = GlassSurfaceStyle.ERROR_SOFT,
                    elevation = 0.dp,
                    contentPadding = PaddingValues(12.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = glassColors.error,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "该时段存在 ${overlappingItems.size} 门冲突课程，点击切换：",
                                style = MaterialTheme.typography.labelMedium,
                                color = glassColors.error
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            overlappingItems.forEach { sibling ->
                                LiquidGlassChip(
                                    text = sibling.name,
                                    selected = sibling.sessionId == item.sessionId,
                                    tint = glassColors.error,
                                    onClick = { onSelectSibling(sibling) }
                                )
                            }
                        }
                    }
                }
            }

            // Course Title Header with Color Accent Pill
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .width(5.dp)
                        .height(34.dp)
                        .clip(CircleShape)
                        .background(swatch.accent)
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.titleLarge,
                        color = glassColors.textPrimary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val sourceLabel = if (item.source == SessionSource.IMPORTED) "Excel 导入" else "手动添加"
                        LiquidGlassBadge(text = sourceLabel, tint = swatch.accent)
                        if (item.hasOverride) {
                            LiquidGlassBadge(
                                text = if (item.isSingleWeekOverride) "第${currentWeek}周已调整" else "已自定义修改",
                                tint = glassColors.accent
                            )
                        }
                    }
                }
            }

            // Grouped Glass Details Card
            LiquidGlassSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                style = GlassSurfaceStyle.CARD,
                elevation = 2.dp,
                contentPadding = PaddingValues(14.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    DetailGlassRow(
                        icon = Icons.Rounded.Schedule,
                        label = "上课时间",
                        value = "${DateTimeUtils.dayOfWeekFullLabel(item.dayOfWeek)} 第 ${item.startSection}-${item.endSection} 节" +
                            if (timeRange.isNotEmpty()) "  ($timeRange)" else "",
                        tint = swatch.accent
                    )
                    LiquidGlassDivider()
                    DetailGlassRow(
                        icon = Icons.Rounded.CalendarMonth,
                        label = "上课周次",
                        value = WeekMaskUtils.format(item.weekMask),
                        tint = swatch.accent
                    )
                    if (item.location.isNotBlank()) {
                        LiquidGlassDivider()
                        DetailGlassRow(
                            icon = Icons.Rounded.LocationOn,
                            label = "上课地点",
                            value = item.location,
                            tint = swatch.accent
                        )
                    }
                    if (item.teacher.isNotBlank()) {
                        LiquidGlassDivider()
                        DetailGlassRow(
                            icon = Icons.Rounded.Person,
                            label = "任课教师",
                            value = item.teacher,
                            tint = swatch.accent
                        )
                    }
                    if (item.note.isNotBlank()) {
                        LiquidGlassDivider()
                        DetailGlassRow(
                            icon = Icons.AutoMirrored.Rounded.Notes,
                            label = "课程备注",
                            value = item.note,
                            tint = swatch.accent
                        )
                    }
                }
            }

            // Rounded Glass Action Pills
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                LiquidGlassButton(
                    text = "删除",
                    icon = Icons.Rounded.DeleteOutline,
                    primary = false,
                    destructive = true,
                    onClick = onDelete,
                    modifier = Modifier.weight(1f)
                )
                if (item.hasOverride) {
                    LiquidGlassButton(
                        text = "还原",
                        icon = Icons.Rounded.Restore,
                        primary = false,
                        onClick = onRestore,
                        modifier = Modifier.weight(1f)
                    )
                }
                LiquidGlassButton(
                    text = "编辑",
                    icon = Icons.Rounded.Edit,
                    primary = true,
                    onClick = onEdit,
                    modifier = Modifier.weight(1.1f)
                )
            }
        }
    }
}

@Composable
fun GlassSheetHandle() {
    val glassColors = LocalLiquidGlassColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(38.dp)
                .height(4.dp)
                .clip(CircleShape)
                .background(glassColors.textTertiary.copy(alpha = 0.45f))
        )
    }
}

@Composable
private fun DetailGlassRow(
    icon: ImageVector,
    label: String,
    value: String,
    tint: Color
) {
    val glassColors = LocalLiquidGlassColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(tint.copy(alpha = if (glassColors.isDark) 0.22f else 0.13f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(16.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = glassColors.textSecondary
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = glassColors.textPrimary
            )
        }
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SemesterSwitcherGlassSheet(
    semesters: List<SemesterEntity>,
    viewingSemesterId: Long,
    reminderSemesterId: Long,
    sessionCountBySemester: Map<Long, Int>,
    onSwitchViewing: (Long) -> Unit,
    onSetReminder: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    val glassColors = LocalLiquidGlassColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = glassColors.sheetFillTop,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { GlassSheetHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "切换学期",
                style = MaterialTheme.typography.titleLarge,
                color = glassColors.textPrimary
            )
            Text(
                text = "切换仅改变当前查看的周课表；提醒、今日日程与小组件始终遵循「当前提醒学期」，浏览历史学期不会触发过期提醒。",
                style = MaterialTheme.typography.bodySmall,
                color = glassColors.textSecondary
            )
            val ordered = semesters.sortedWith(
                compareByDescending<SemesterEntity> { it.semesterCode.ifBlank { it.name } }
                    .thenByDescending { it.id }
            )
            for (sem in ordered) {
                val isViewing = sem.id == viewingSemesterId
                val isReminder = sem.id == reminderSemesterId
                val count = sessionCountBySemester[sem.id] ?: 0
                LiquidGlassSurface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSwitchViewing(sem.id) },
                    shape = RoundedCornerShape(20.dp),
                    style = if (isViewing) GlassSurfaceStyle.TINTED_ACCENT else GlassSurfaceStyle.CARD,
                    elevation = if (isViewing) 6.dp else 2.dp,
                    contentPadding = PaddingValues(14.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = sem.name,
                                style = MaterialTheme.typography.titleSmall,
                                color = glassColors.textPrimary,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (isViewing) {
                                LiquidGlassBadge(text = "正在查看", tint = glassColors.accent)
                            }
                            if (isReminder) {
                                LiquidGlassBadge(text = "当前提醒", tint = glassColors.accentSecondary)
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "开学 ${sem.startDate} · ${sem.totalWeeks}周 · ${count}节排课",
                                style = MaterialTheme.typography.bodySmall,
                                color = glassColors.textSecondary
                            )
                            if (!isReminder) {
                                Text(
                                    text = "设为当前提醒",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = glassColors.accent,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(glassColors.accentSoft)
                                        .clickable { onSetReminder(sem.id) }
                                        .padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}
