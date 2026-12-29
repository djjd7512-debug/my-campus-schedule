package com.personal.campus.schedule.ui.schedule

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personal.campus.schedule.data.local.entity.SessionSource
import com.personal.campus.schedule.data.local.entity.TimeSlotEntity
import com.personal.campus.schedule.domain.model.EditScope
import com.personal.campus.schedule.domain.model.ScheduledCourseItem
import com.personal.campus.schedule.domain.usecase.SemesterTimeState
import com.personal.campus.schedule.ui.editor.CourseEditorSheet
import com.personal.campus.schedule.ui.theme.LocalIsDarkTheme
import com.personal.campus.schedule.ui.theme.courseSwatchFor
import com.personal.campus.schedule.util.DateTimeUtils
import com.personal.campus.schedule.util.WeekMaskUtils

private val TIME_COL_WIDTH = 44.dp
private val SECTION_HEIGHT = 64.dp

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

    var showWeekPicker by remember { mutableStateOf(false) }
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

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface
            ),
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(
                        onClick = { viewModel.previousWeek() },
                        enabled = state.selectedWeek > 1,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Rounded.ChevronLeft, contentDescription = "上一周")
                    }
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showWeekPicker = true }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        horizontalAlignment = Alignment.Start
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "第 ${state.selectedWeek} 周",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            val badgeText = when {
                                state.currentWeekStatus.state == SemesterTimeState.BEFORE_START -> "未开学"
                                state.currentWeekStatus.state == SemesterTimeState.AFTER_END -> "已结课"
                                isViewingCurrentWeek -> "本周"
                                else -> null
                            }
                            if (badgeText != null) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = badgeText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(MaterialTheme.colorScheme.primaryContainer)
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        if (semester != null) {
                            Text(
                                text = semester.name,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    IconButton(
                        onClick = { viewModel.nextWeek() },
                        enabled = state.selectedWeek < totalWeeks,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Rounded.ChevronRight, contentDescription = "下一周")
                    }
                }
            },
            actions = {
                if (!isViewingCurrentWeek) {
                    AssistChip(
                        onClick = { viewModel.backToCurrentWeek() },
                        label = { Text("本周", style = MaterialTheme.typography.labelMedium) },
                        modifier = Modifier.padding(end = 4.dp)
                    )
                }
                IconButton(onClick = onOpenSync) {
                    Icon(Icons.Rounded.Sync, contentDescription = "同步课表")
                }
                IconButton(onClick = onOpenImport) {
                    Icon(Icons.Rounded.FileUpload, contentDescription = "导入课表")
                }
                IconButton(
                    onClick = {
                        editorRequest = EditorRequest(
                            editingItem = null,
                            dayOfWeek = state.today.dayOfWeek.value,
                            startSection = 1,
                            endSection = 2
                        )
                    }
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = "添加课程")
                }
            }
        )

        syncBannerMessage?.let { msg ->
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onDismissSyncBanner) {
                        Text("知道了")
                    }
                }
            }
        }

        if (state.isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Column
        }

        // Weekday header bar (Mon..Sun)
        WeekdayHeaderRow(
            dates = state.weekDates,
            today = state.today
        )

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // Scrollable timetable grid
        val slots = state.timeSlots.ifEmpty {
            DateTimeUtils.defaultTimeSlots.mapIndexed { idx, (s, e) ->
                TimeSlotEntity(id = idx.toLong(), semesterId = 0L, sectionNumber = idx + 1, startTime = s, endTime = e)
            }
        }
        val sectionCount = slots.size.coerceAtLeast(10)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            val totalHeight = SECTION_HEIGHT * sectionCount
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(totalHeight)
            ) {
                // Left section & time axis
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
                                .height(SECTION_HEIGHT)
                                .border(
                                    width = 0.5.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = "${idx + 1}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                if (slot != null) {
                                    Text(
                                        text = slot.startTime,
                                        fontSize = 9.sp,
                                        lineHeight = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = slot.endTime,
                                        fontSize = 9.sp,
                                        lineHeight = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                                    )
                                }
                            }
                        }
                    }
                }

                // 7-day grid body
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) {
                    val colWidth: Dp = maxWidth / 7

                    // Background cells (tap empty slot to quick-add course)
                    Row(modifier = Modifier.fillMaxSize()) {
                        for (dayIdx in 0 until 7) {
                            val isTodayCol = state.weekDates.getOrNull(dayIdx) == state.today
                            Column(
                                modifier = Modifier
                                    .width(colWidth)
                                    .fillMaxHeight()
                                    .background(
                                        if (isTodayCol) {
                                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.18f)
                                        } else {
                                            Color.Transparent
                                        }
                                    )
                            ) {
                                for (secIdx in 1..sectionCount) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(SECTION_HEIGHT)
                                            .border(
                                                width = 0.5.dp,
                                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                            )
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
                        val yOffset = SECTION_HEIGHT * (course.startSection - 1)
                        val cardHeight = SECTION_HEIGHT * span

                        CourseGridCard(
                            item = course,
                            isDark = isDark,
                            modifier = Modifier
                                .offset(x = xOffset, y = yOffset)
                                .width(laneWidth)
                                .height(cardHeight)
                                .padding(horizontal = 1.5.dp, vertical = 1.5.dp),
                            onClick = { selectedDetailItem = course }
                        )
                    }
                }
            }

            // Helpful subtle empty banner when semester has zero courses
            if (state.courses.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    tonalElevation = 2.dp,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(top = 120.dp, start = 28.dp, end = 28.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "第 ${state.selectedWeek} 周暂无课程",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "可导入长沙工业学院教务导出的 Excel 课表，或点击任意空格手动添加课程。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = onOpenSync) {
                                Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("同步课表")
                            }
                            OutlinedButton(onClick = onOpenImport) {
                                Text("导入 Excel")
                            }
                        }
                    }
                }
            }
        }
    }

    // Week picker sheet
    if (showWeekPicker) {
        WeekPickerSheet(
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

    // Course detail sheet
    selectedDetailItem?.let { item ->
        val overlappingItems = state.courses.filter {
            it.dayOfWeek == item.dayOfWeek &&
                it.startSection <= item.endSection &&
                it.endSection >= item.startSection
        }
        CourseDetailSheet(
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

    // Delete scope confirmation dialog
    deleteConfirmItem?.let { item ->
        AlertDialog(
            onDismissRequest = { deleteConfirmItem = null },
            title = { Text("删除「${item.name}」") },
            text = {
                Text("请选择仅删除第 ${state.selectedWeek} 周的该节安排，还是删除该课程的全部适用周次。")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteCourse(item.sessionId, EditScope.ALL_WEEKS, state.selectedWeek) {
                            deleteConfirmItem = null
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("删除全部周")
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { deleteConfirmItem = null }) {
                        Text("取消")
                    }
                    TextButton(
                        onClick = {
                            viewModel.deleteCourse(item.sessionId, EditScope.SINGLE_WEEK, state.selectedWeek) {
                                deleteConfirmItem = null
                            }
                        }
                    ) {
                        Text("仅删本周")
                    }
                }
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
private fun WeekdayHeaderRow(
    dates: List<java.time.LocalDate>,
    today: java.time.LocalDate
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.width(TIME_COL_WIDTH),
            contentAlignment = Alignment.Center
        ) {
            val monthText = dates.firstOrNull()?.monthValue?.let { "${it}月" } ?: ""
            Text(
                text = monthText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        for (i in 0 until 7) {
            val date = dates.getOrNull(i)
            val isToday = date == today
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 2.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (isToday) MaterialTheme.colorScheme.primaryContainer
                        else Color.Transparent
                    )
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = DateTimeUtils.dayOfWeekShortLabel(i + 1),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium,
                    color = if (isToday) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurface
                )
                if (date != null) {
                    Text(
                        text = DateTimeUtils.formatMonthDay(date),
                        fontSize = 10.sp,
                        color = if (isToday) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun CourseGridCard(
    item: ScheduledCourseItem,
    isDark: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val swatch = courseSwatchFor(item.colorIndex)
    val bgColor = if (item.isInCurrentWeek) {
        if (isDark) swatch.darkBg else swatch.lightBg
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val textColor = if (item.isInCurrentWeek) {
        if (isDark) swatch.darkText else swatch.lightText
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val borderColor = if (item.conflictCount > 1) {
        MaterialTheme.colorScheme.error.copy(alpha = 0.7f)
    } else {
        swatch.accent.copy(alpha = if (item.isInCurrentWeek) 0.35f else 0.15f)
    }

    Box(
        modifier = modifier
            .alpha(if (item.isInCurrentWeek) 1f else 0.45f)
            .clip(RoundedCornerShape(8.dp))
            .background(bgColor)
            .border(width = if (item.conflictCount > 1) 1.2.dp else 0.6.dp, color = borderColor, shape = RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 4.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = if (item.isInCurrentWeek) item.name else "[非本周]${item.name}",
                fontSize = if (item.conflictCount > 1) 10.sp else 11.sp,
                lineHeight = if (item.conflictCount > 1) 12.sp else 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = textColor,
                maxLines = if (item.endSection > item.startSection) 4 else 2,
                overflow = TextOverflow.Ellipsis
            )
            Column {
                if (item.location.isNotBlank()) {
                    Text(
                        text = "@${item.location}",
                        fontSize = 9.5.sp,
                        lineHeight = 11.sp,
                        color = textColor.copy(alpha = 0.85f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (item.conflictCount > 1) {
                    Text(
                        text = "冲突",
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun WeekPickerSheet(
    selectedWeek: Int,
    currentWeek: Int,
    totalWeeks: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "切换教学周",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for (w in 1..totalWeeks) {
                    val isSelected = w == selectedWeek
                    val isCurrent = w == currentWeek
                    Box(
                        modifier = Modifier
                            .size(width = 58.dp, height = 42.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                when {
                                    isSelected -> MaterialTheme.colorScheme.primary
                                    isCurrent -> MaterialTheme.colorScheme.primaryContainer
                                    else -> MaterialTheme.colorScheme.surfaceVariant
                                }
                            )
                            .clickable { onSelect(w) },
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "第${w}周",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isSelected || isCurrent) FontWeight.Bold else FontWeight.Normal,
                                color = when {
                                    isSelected -> MaterialTheme.colorScheme.onPrimary
                                    isCurrent -> MaterialTheme.colorScheme.onPrimaryContainer
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                            if (isCurrent) {
                                Text(
                                    text = "本周",
                                    fontSize = 9.sp,
                                    color = if (isSelected) MaterialTheme.colorScheme.onPrimary
                                    else MaterialTheme.colorScheme.primary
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
private fun CourseDetailSheet(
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
    val startSlot = timeSlots.firstOrNull { it.sectionNumber == item.startSection }
    val endSlot = timeSlots.firstOrNull { it.sectionNumber == item.endSection }
    val timeRange = if (startSlot != null && endSlot != null) {
        "${startSlot.startTime} - ${endSlot.endTime}"
    } else {
        ""
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (overlappingItems.size > 1) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "该时段存在 ${overlappingItems.size} 门冲突课程，可切换查看：",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            overlappingItems.forEach { sibling ->
                                AssistChip(
                                    onClick = { onSelectSibling(sibling) },
                                    label = {
                                        Text(
                                            sibling.name,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            fontWeight = if (sibling.sessionId == item.sessionId) FontWeight.Bold else FontWeight.Normal
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val sourceLabel = if (item.source == SessionSource.IMPORTED) "Excel 导入" else "手动添加"
                    DetailBadge(sourceLabel)
                    if (item.hasOverride) {
                        DetailBadge(if (item.isSingleWeekOverride) "第${currentWeek}周已调整" else "已自定义修改")
                    }
                }
            }

            HorizontalDivider()

            DetailRow(
                icon = Icons.Rounded.Schedule,
                label = "时间",
                value = "${DateTimeUtils.dayOfWeekFullLabel(item.dayOfWeek)} 第 ${item.startSection}-${item.endSection} 节" +
                    if (timeRange.isNotEmpty()) " ($timeRange)" else ""
            )
            DetailRow(
                icon = Icons.Rounded.Schedule,
                label = "周次",
                value = WeekMaskUtils.format(item.weekMask)
            )
            if (item.location.isNotBlank()) {
                DetailRow(icon = Icons.Rounded.LocationOn, label = "地点", value = item.location)
            }
            if (item.teacher.isNotBlank()) {
                DetailRow(icon = Icons.Rounded.Person, label = "教师", value = item.teacher)
            }
            if (item.note.isNotBlank()) {
                DetailRow(icon = Icons.AutoMirrored.Rounded.Notes, label = "备注", value = item.note)
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onDelete,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("删除")
                }
                if (item.hasOverride) {
                    OutlinedButton(
                        onClick = onRestore,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("还原")
                    }
                }
                Button(
                    onClick = onEdit,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("编辑")
                }
            }
        }
    }
}

@Composable
private fun DetailBadge(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(horizontal = 8.dp, vertical = 2.dp)
    )
}

@Composable
private fun DetailRow(icon: ImageVector, label: String, value: String) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(18.dp)
        )
        Column {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}
