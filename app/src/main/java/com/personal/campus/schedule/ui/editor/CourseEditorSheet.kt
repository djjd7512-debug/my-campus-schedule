package com.personal.campus.schedule.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.personal.campus.schedule.data.repository.CourseFormInput
import com.personal.campus.schedule.domain.model.EditScope
import com.personal.campus.schedule.domain.model.ScheduledCourseItem
import com.personal.campus.schedule.ui.components.GlassSurfaceStyle
import com.personal.campus.schedule.ui.components.LiquidGlassButton
import com.personal.campus.schedule.ui.components.LiquidGlassChip
import com.personal.campus.schedule.ui.components.LiquidGlassDivider
import com.personal.campus.schedule.ui.components.LiquidGlassSegmentedControl
import com.personal.campus.schedule.ui.components.LiquidGlassSurface
import com.personal.campus.schedule.ui.schedule.GlassSheetHandle
import com.personal.campus.schedule.ui.theme.CoursePalettes
import com.personal.campus.schedule.ui.theme.LocalIsDarkTheme
import com.personal.campus.schedule.ui.theme.LocalLiquidGlassColors
import com.personal.campus.schedule.util.DateTimeUtils
import com.personal.campus.schedule.util.WeekMaskUtils

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CourseEditorSheet(
    editingItem: ScheduledCourseItem?,
    initialDayOfWeek: Int,
    initialStartSection: Int,
    initialEndSection: Int,
    currentWeek: Int,
    totalWeeks: Int,
    maxSectionCount: Int,
    onDismiss: () -> Unit,
    onSave: (scope: EditScope, input: CourseFormInput) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isDark = LocalIsDarkTheme.current
    val glassColors = LocalLiquidGlassColors.current
    val safeMaxSection = maxSectionCount.coerceAtLeast(10)
    val safeTotalWeeks = totalWeeks.coerceIn(1, 30)

    var name by remember { mutableStateOf(editingItem?.name ?: "") }
    var teacher by remember { mutableStateOf(editingItem?.teacher ?: "") }
    var location by remember { mutableStateOf(editingItem?.location ?: "") }
    var dayOfWeek by remember { mutableIntStateOf(editingItem?.dayOfWeek ?: initialDayOfWeek.coerceIn(1, 7)) }
    var startSection by remember {
        mutableIntStateOf((editingItem?.startSection ?: initialStartSection).coerceIn(1, safeMaxSection))
    }
    var endSection by remember {
        mutableIntStateOf((editingItem?.endSection ?: initialEndSection).coerceIn(startSection, safeMaxSection))
    }
    var weekMask by remember {
        mutableLongStateOf(
            editingItem?.weekMask
                ?: WeekMaskUtils.fromRange(1, minOf(16, safeTotalWeeks))
        )
    }
    var colorIndex by remember { mutableIntStateOf(editingItem?.colorIndex ?: 0) }
    var note by remember { mutableStateOf(editingItem?.note ?: "") }
    var editScope by remember { mutableStateOf(EditScope.ALL_WEEKS) }
    var validationError by remember { mutableStateOf<String?>(null) }

    val fieldShape = RoundedCornerShape(16.dp)
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = glassColors.accent,
        unfocusedBorderColor = glassColors.borderBottomRight,
        focusedContainerColor = glassColors.chipFillTop,
        unfocusedContainerColor = glassColors.chipFillBottom,
        focusedLabelColor = glassColors.accent,
        unfocusedLabelColor = glassColors.textSecondary,
        focusedTextColor = glassColors.textPrimary,
        unfocusedTextColor = glassColors.textPrimary
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = glassColors.sheetFillTop,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = {
            Box(modifier = Modifier.statusBarsPadding()) {
                GlassSheetHandle()
            }
        }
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
            Text(
                text = if (editingItem == null) "添加课程" else "编辑课程",
                style = MaterialTheme.typography.titleLarge,
                color = glassColors.textPrimary
            )

            if (editingItem != null) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "修改范围",
                        style = MaterialTheme.typography.labelLarge,
                        color = glassColors.textSecondary
                    )
                    LiquidGlassSegmentedControl(
                        items = listOf(EditScope.ALL_WEEKS, EditScope.SINGLE_WEEK),
                        selectedItem = editScope,
                        labelProvider = {
                            if (it == EditScope.ALL_WEEKS) "全部适用周次" else "仅第 ${currentWeek} 周"
                        },
                        onSelect = { editScope = it }
                    )
                }
            }

            // Basic Info Group
            LiquidGlassSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                style = GlassSurfaceStyle.CARD,
                elevation = 2.dp,
                contentPadding = PaddingValues(14.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = {
                            name = it
                            validationError = null
                        },
                        label = { Text("课程名称 *") },
                        placeholder = { Text("例如：高等数学1（上）") },
                        singleLine = true,
                        shape = fieldShape,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = teacher,
                            onValueChange = { teacher = it },
                            label = { Text("任课教师") },
                            singleLine = true,
                            shape = fieldShape,
                            colors = fieldColors,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = location,
                            onValueChange = { location = it },
                            label = { Text("上课地点") },
                            placeholder = { Text("如 7-北303") },
                            singleLine = true,
                            shape = fieldShape,
                            colors = fieldColors,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Weekday & Section Group
            LiquidGlassSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                style = GlassSurfaceStyle.CARD,
                elevation = 2.dp,
                contentPadding = PaddingValues(14.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "星期与节次（第 $startSection - $endSection 节）",
                        style = MaterialTheme.typography.labelLarge,
                        color = glassColors.textSecondary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        for (d in 1..7) {
                            val selected = dayOfWeek == d
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(CircleShape)
                                    .background(
                                        if (selected) {
                                            Brush.linearGradient(listOf(glassColors.accentFillStart, glassColors.accentFillEnd))
                                        } else {
                                            Brush.linearGradient(listOf(glassColors.chipFillTop, glassColors.chipFillBottom))
                                        }
                                    )
                                    .border(
                                        width = 0.8.dp,
                                        color = if (selected) Color.White.copy(alpha = 0.45f) else glassColors.borderMiddle,
                                        shape = CircleShape
                                    )
                                    .clickable { dayOfWeek = d }
                                    .padding(vertical = 7.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = DateTimeUtils.dayOfWeekShortLabel(d),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) glassColors.onAccentFill else glassColors.textPrimary
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        GlassSectionStepper(
                            label = "起始节",
                            value = startSection,
                            min = 1,
                            max = safeMaxSection,
                            onChange = { newStart ->
                                startSection = newStart
                                if (endSection < newStart) endSection = newStart
                            },
                            modifier = Modifier.weight(1f)
                        )
                        GlassSectionStepper(
                            label = "结束节",
                            value = endSection,
                            min = startSection,
                            max = safeMaxSection,
                            onChange = { newEnd -> endSection = newEnd },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Week selector (only active when adding or editing ALL_WEEKS)
            if (editingItem == null || editScope == EditScope.ALL_WEEKS) {
                LiquidGlassSurface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    style = GlassSurfaceStyle.CARD,
                    elevation = 2.dp,
                    contentPadding = PaddingValues(14.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "上课周次：${WeekMaskUtils.format(weekMask)}",
                            style = MaterialTheme.typography.labelLarge,
                            color = glassColors.textSecondary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            LiquidGlassChip(text = "全选", onClick = { weekMask = WeekMaskUtils.fromRange(1, safeTotalWeeks) })
                            LiquidGlassChip(text = "单周", onClick = { weekMask = WeekMaskUtils.fromRange(1, safeTotalWeeks, 2) })
                            LiquidGlassChip(text = "双周", onClick = { weekMask = WeekMaskUtils.fromRange(2, safeTotalWeeks, 2) })
                            LiquidGlassChip(text = "清空", onClick = { weekMask = 0L })
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            for (w in 1..safeTotalWeeks) {
                                val selected = WeekMaskUtils.hasWeek(weekMask, w)
                                val pillShape = RoundedCornerShape(11.dp)
                                Box(
                                    modifier = Modifier
                                        .size(37.dp)
                                        .clip(pillShape)
                                        .background(
                                            if (selected) {
                                                Brush.linearGradient(listOf(glassColors.accentFillStart, glassColors.accentFillEnd))
                                            } else {
                                                Brush.linearGradient(listOf(glassColors.chipFillTop, glassColors.chipFillBottom))
                                            }
                                        )
                                        .border(
                                            width = 0.8.dp,
                                            color = if (selected) Color.White.copy(alpha = 0.45f) else glassColors.borderMiddle,
                                            shape = pillShape
                                        )
                                        .clickable {
                                            weekMask = if (selected) {
                                                WeekMaskUtils.removeWeek(weekMask, w)
                                            } else {
                                                WeekMaskUtils.addWeek(weekMask, w)
                                            }
                                            validationError = null
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "$w",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (selected) glassColors.onAccentFill else glassColors.textPrimary
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Color palette picker
            LiquidGlassSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                style = GlassSurfaceStyle.CARD,
                elevation = 2.dp,
                contentPadding = PaddingValues(14.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "卡片配色",
                        style = MaterialTheme.typography.labelLarge,
                        color = glassColors.textSecondary
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CoursePalettes.forEachIndexed { idx, swatch ->
                            val bg = if (isDark) swatch.darkBg else swatch.lightBg
                            val selected = colorIndex == idx
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(bg)
                                    .border(
                                        width = if (selected) 2.2.dp else 0.9.dp,
                                        color = if (selected) swatch.accent else glassColors.borderMiddle,
                                        shape = CircleShape
                                    )
                                    .clickable { colorIndex = idx },
                                contentAlignment = Alignment.Center
                            ) {
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = swatch.name,
                                        tint = swatch.accent,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("备注") },
                placeholder = { Text("例如：实验课带电脑、调课说明等") },
                minLines = 2,
                maxLines = 3,
                shape = fieldShape,
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth()
            )

            validationError?.let { err ->
                Text(
                    text = err,
                    color = glassColors.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }

            LiquidGlassDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                LiquidGlassButton(
                    text = "取消",
                    primary = false,
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                )
                LiquidGlassButton(
                    text = "保存课程",
                    primary = true,
                    onClick = {
                        val trimmedName = name.trim()
                        if (trimmedName.isEmpty()) {
                            validationError = "请输入课程名称"
                            return@LiquidGlassButton
                        }
                        if ((editingItem == null || editScope == EditScope.ALL_WEEKS) && weekMask == 0L) {
                            validationError = "请至少选择一个上课周次"
                            return@LiquidGlassButton
                        }
                        onSave(
                            if (editingItem == null) EditScope.ALL_WEEKS else editScope,
                            CourseFormInput(
                                name = trimmedName,
                                teacher = teacher.trim(),
                                location = location.trim(),
                                dayOfWeek = dayOfWeek,
                                startSection = startSection,
                                endSection = endSection,
                                weekMask = weekMask,
                                colorIndex = colorIndex,
                                note = note.trim()
                            )
                        )
                    },
                    modifier = Modifier.weight(1.4f)
                )
            }
        }
    }
}

@Composable
private fun GlassSectionStepper(
    label: String,
    value: Int,
    min: Int,
    max: Int,
    onChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val glassColors = LocalLiquidGlassColors.current
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(glassColors.chipFillTop)
            .border(0.8.dp, glassColors.borderMiddle, CircleShape)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = glassColors.textSecondary
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(glassColors.elevatedFillTop)
                    .clickable(enabled = value > min) { onChange(value - 1) },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Remove,
                    contentDescription = "减少",
                    tint = if (value > min) glassColors.textPrimary else glassColors.textTertiary,
                    modifier = Modifier.size(16.dp)
                )
            }
            Text(
                text = "$value",
                style = MaterialTheme.typography.titleMedium,
                color = glassColors.textPrimary
            )
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(glassColors.elevatedFillTop)
                    .clickable(enabled = value < max) { onChange(value + 1) },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "增加",
                    tint = if (value < max) glassColors.textPrimary else glassColors.textTertiary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}
