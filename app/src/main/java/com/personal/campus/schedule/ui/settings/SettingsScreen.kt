package com.personal.campus.schedule.ui.settings

import android.app.DatePickerDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personal.campus.schedule.BuildConfig
import com.personal.campus.schedule.data.local.entity.TimeSlotEntity
import com.personal.campus.schedule.domain.model.ThemeMode
import com.personal.campus.schedule.util.DateTimeUtils
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onOpenImport: () -> Unit,
    onOpenJwxtOnlineImport: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var showSemesterDialog by remember { mutableStateOf(false) }
    var showTimeSlotsDialog by remember { mutableStateOf(false) }
    var feedbackBanner by remember { mutableStateOf<String?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("设置", fontWeight = FontWeight.Bold) }
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            feedbackBanner?.let { msg ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        TextButton(onClick = { feedbackBanner = null }) { Text("知道了") }
                    }
                }
            }

            // 1. Semester & Schedule Config
            val semester = state.semester
            SettingsSectionCard(title = "学期与作息") {
                if (semester != null) {
                    SettingsInfoRow("当前学期", semester.name)
                    SettingsInfoRow("第一周周一（开学日）", semester.startDate)
                    SettingsInfoRow("学期总周数", "共 ${semester.totalWeeks} 周")
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = { showSemesterDialog = true },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.CalendarMonth, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("学期设置")
                        }
                        OutlinedButton(
                            onClick = { showTimeSlotsDialog = true },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Schedule, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("作息时间 (${state.timeSlots.size}节)")
                        }
                    }
                }
            }

            // 2. Schedule Import (Online JWXT + Permanent Local Excel Backup)
            SettingsSectionCard(title = "课表数据") {
                Text(
                    text = "支持在内置浏览器中主动登录教务系统导出课表，或离线导入本地 .xlsx / .xls 文件。日常使用完全离线，不保存账号密码。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = onOpenJwxtOnlineImport,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Language, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("从教务系统在线导入")
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onOpenImport,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.FileUpload, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("导入本地 Excel 课表（备用）")
                }
            }

            // 3. Appearance & Display
            SettingsSectionCard(title = "外观与显示") {
                Text(
                    text = "主题模式",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(6.dp))
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    ThemeMode.entries.forEachIndexed { idx, mode ->
                        SegmentedButton(
                            selected = state.userSettings.themeMode == mode,
                            onClick = { viewModel.setThemeMode(mode) },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = idx,
                                count = ThemeMode.entries.size
                            )
                        ) {
                            Text(mode.label, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("显示非本周课程", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text(
                            text = "在周课表上淡化展示其他周次的课程",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.userSettings.showNonCurrentWeek,
                        onCheckedChange = { viewModel.setShowNonCurrentWeek(it) }
                    )
                }
            }

            // 4. About
            SettingsSectionCard(title = "关于") {
                SettingsInfoRow("应用名称", "我的课表")
                SettingsInfoRow("版本", "v${BuildConfig.VERSION_NAME} (V1.1)")
                SettingsInfoRow("数据隐私", "本地 Room 离线存储 · 仅在线导入按需联网 · 不记录凭据")
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    // Semester Edit Dialog
    if (showSemesterDialog && state.semester != null) {
        val sem = state.semester!!
        var name by remember(sem) { mutableStateOf(sem.name) }
        var startDate by remember(sem) { mutableStateOf(sem.startDate) }
        var totalWeeks by remember(sem) { mutableIntStateOf(sem.totalWeeks) }

        AlertDialog(
            onDismissRequest = { showSemesterDialog = false },
            title = { Text("学期设置") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("学期名称") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("开学日期（自动对齐至周一）", style = MaterialTheme.typography.labelMedium)
                            Text(startDate, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = {
                                val parsed = DateTimeUtils.parseDate(startDate) ?: LocalDate.now()
                                DatePickerDialog(
                                    context,
                                    { _, year, month, day ->
                                        val picked = LocalDate.of(year, month + 1, day)
                                        startDate = DateTimeUtils.formatDate(DateTimeUtils.mondayOf(picked))
                                    },
                                    parsed.year,
                                    parsed.monthValue - 1,
                                    parsed.dayOfMonth
                                ).show()
                            }
                        ) {
                            Text("选择日期")
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("学期总周数", style = MaterialTheme.typography.bodyMedium)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { if (totalWeeks > 1) totalWeeks-- }) { Text("-") }
                            Text("$totalWeeks 周", fontWeight = FontWeight.SemiBold)
                            TextButton(onClick = { if (totalWeeks < 30) totalWeeks++ }) { Text("+") }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.saveSemester(name, startDate, totalWeeks) {
                            showSemesterDialog = false
                            feedbackBanner = "学期配置已更新"
                        }
                    }
                ) {
                    Text("保存")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSemesterDialog = false }) { Text("取消") }
            }
        )
    }

    // Time Slots Edit Dialog
    if (showTimeSlotsDialog && state.semester != null) {
        val semesterId = state.semester!!.id
        val editableSlots = remember(state.timeSlots) {
            mutableStateListOf<TimeSlotEntity>().apply {
                addAll(state.timeSlots.sortedBy { it.sectionNumber })
            }
        }
        var timeError by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { showTimeSlotsDialog = false },
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("作息时间表")
                    TextButton(
                        onClick = {
                            viewModel.resetDefaultTimeSlots {
                                showTimeSlotsDialog = false
                                feedbackBanner = "已恢复默认 10 节作息时间"
                            }
                        }
                    ) {
                        Icon(Icons.Rounded.Restore, contentDescription = null)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("恢复默认")
                    }
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    editableSlots.forEachIndexed { idx, slot ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "第${idx + 1}节",
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.width(44.dp)
                            )
                            OutlinedTextField(
                                value = slot.startTime,
                                onValueChange = { v ->
                                    editableSlots[idx] = slot.copy(startTime = v)
                                    timeError = null
                                },
                                singleLine = true,
                                label = { Text("上课") },
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = slot.endTime,
                                onValueChange = { v ->
                                    editableSlots[idx] = slot.copy(endTime = v)
                                    timeError = null
                                },
                                singleLine = true,
                                label = { Text("下课") },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                if (editableSlots.size < 14) {
                                    val nextNum = editableSlots.size + 1
                                    editableSlots.add(
                                        TimeSlotEntity(
                                            semesterId = semesterId,
                                            sectionNumber = nextNum,
                                            startTime = "20:50",
                                            endTime = "21:35"
                                        )
                                    )
                                }
                            }
                        ) {
                            Text("+ 增加一节")
                        }
                        if (editableSlots.size > 6) {
                            OutlinedButton(
                                onClick = { editableSlots.removeAt(editableSlots.lastIndex) }
                            ) {
                                Text("- 删除末节")
                            }
                        }
                    }
                    timeError?.let { err ->
                        Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val valid = editableSlots.all {
                            DateTimeUtils.parseTime(it.startTime) != null &&
                                DateTimeUtils.parseTime(it.endTime) != null
                        }
                        if (!valid) {
                            timeError = "时间格式需为 HH:mm（例如 08:20）"
                            return@Button
                        }
                        viewModel.saveTimeSlots(editableSlots.toList()) {
                            showTimeSlotsDialog = false
                            feedbackBanner = "作息时间已保存"
                        }
                    }
                ) {
                    Text("保存")
                }
            },
            dismissButton = {
                TextButton(onClick = { showTimeSlotsDialog = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun SettingsInfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium
        )
    }
}
