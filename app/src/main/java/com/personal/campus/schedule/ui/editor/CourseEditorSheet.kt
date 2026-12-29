package com.personal.campus.schedule.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.personal.campus.schedule.data.repository.CourseFormInput
import com.personal.campus.schedule.domain.model.EditScope
import com.personal.campus.schedule.domain.model.ScheduledCourseItem
import com.personal.campus.schedule.ui.theme.CoursePalettes
import com.personal.campus.schedule.ui.theme.LocalIsDarkTheme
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

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = if (editingItem == null) "添加课程" else "编辑课程",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )

            if (editingItem != null) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "修改范围",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = editScope == EditScope.ALL_WEEKS,
                            onClick = { editScope = EditScope.ALL_WEEKS },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)
                        ) {
                            Text("全部适用周次")
                        }
                        SegmentedButton(
                            selected = editScope == EditScope.SINGLE_WEEK,
                            onClick = { editScope = EditScope.SINGLE_WEEK },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)
                        ) {
                            Text("仅第 ${currentWeek} 周")
                        }
                    }
                }
            }

            OutlinedTextField(
                value = name,
                onValueChange = {
                    name = it
                    validationError = null
                },
                label = { Text("课程名称 *") },
                placeholder = { Text("例如：高等数学1（上）") },
                singleLine = true,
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
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = location,
                    onValueChange = { location = it },
                    label = { Text("上课地点") },
                    placeholder = { Text("如 7-北303") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }

            // Weekday picker
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "星期",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    for (d in 1..7) {
                        FilterChip(
                            selected = dayOfWeek == d,
                            onClick = { dayOfWeek = d },
                            label = { Text(DateTimeUtils.dayOfWeekShortLabel(d)) }
                        )
                    }
                }
            }

            // Section start / end steppers
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "上课节次（第 $startSection - $endSection 节）",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SectionStepper(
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
                    SectionStepper(
                        label = "结束节",
                        value = endSection,
                        min = startSection,
                        max = safeMaxSection,
                        onChange = { newEnd -> endSection = newEnd },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Week selector (only active when adding or editing ALL_WEEKS)
            if (editingItem == null || editScope == EditScope.ALL_WEEKS) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "上课周次：${WeekMaskUtils.format(weekMask)}",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        TextButton(onClick = { weekMask = WeekMaskUtils.fromRange(1, safeTotalWeeks) }) {
                            Text("全选")
                        }
                        TextButton(onClick = { weekMask = WeekMaskUtils.fromRange(1, safeTotalWeeks, 2) }) {
                            Text("单周")
                        }
                        TextButton(onClick = { weekMask = WeekMaskUtils.fromRange(2, safeTotalWeeks, 2) }) {
                            Text("双周")
                        }
                        TextButton(onClick = { weekMask = 0L }) {
                            Text("清空")
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        for (w in 1..safeTotalWeeks) {
                            val selected = WeekMaskUtils.hasWeek(weekMask, w)
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (selected) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.surfaceVariant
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
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (selected) MaterialTheme.colorScheme.onPrimary
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // Color palette picker
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "卡片配色",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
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
                                    width = if (selected) 2.5.dp else 1.dp,
                                    color = if (selected) swatch.accent else MaterialTheme.colorScheme.outlineVariant,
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
                                    modifier = Modifier.size(18.dp)
                                )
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
                modifier = Modifier.fillMaxWidth()
            )

            validationError?.let { err ->
                Text(
                    text = err,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                OutlinedButton(onClick = onDismiss) {
                    Text("取消")
                }
                Spacer(modifier = Modifier.width(10.dp))
                Button(
                    onClick = {
                        val trimmedName = name.trim()
                        if (trimmedName.isEmpty()) {
                            validationError = "请输入课程名称"
                            return@Button
                        }
                        if ((editingItem == null || editScope == EditScope.ALL_WEEKS) && weekMask == 0L) {
                            validationError = "请至少选择一个上课周次"
                            return@Button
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
                    }
                ) {
                    Text("保存")
                }
            }
        }
    }
}

@Composable
private fun SectionStepper(
    label: String,
    value: Int,
    min: Int,
    max: Int,
    onChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = { if (value > min) onChange(value - 1) },
                enabled = value > min
            ) {
                Text("-", fontWeight = FontWeight.Bold)
            }
            Text(
                text = "$value",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            TextButton(
                onClick = { if (value < max) onChange(value + 1) },
                enabled = value < max
            ) {
                Text("+", fontWeight = FontWeight.Bold)
            }
        }
    }
}
