package com.personal.campus.schedule.ui.settings

import android.app.DatePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personal.campus.schedule.BuildConfig
import com.personal.campus.schedule.data.local.entity.TimeSlotEntity
import com.personal.campus.schedule.domain.model.GlassEffectMode
import com.personal.campus.schedule.domain.model.ThemeMode
import com.personal.campus.schedule.ui.FLOATING_NAV_CLEARANCE
import com.personal.campus.schedule.ui.components.GlassSurfaceStyle
import com.personal.campus.schedule.ui.components.LiquidGlassButton
import com.personal.campus.schedule.ui.components.LiquidGlassChip
import com.personal.campus.schedule.ui.components.LiquidGlassDialog
import com.personal.campus.schedule.ui.components.LiquidGlassDivider
import com.personal.campus.schedule.ui.components.LiquidGlassSegmentedControl
import com.personal.campus.schedule.ui.components.LiquidGlassSurface
import com.personal.campus.schedule.ui.theme.LocalLiquidGlassColors
import com.personal.campus.schedule.ui.theme.LocalLiquidGlassConfig
import com.personal.campus.schedule.util.DateTimeUtils
import java.time.LocalDate

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onOpenImport: () -> Unit,
    onOpenJwxtOnlineImport: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val glassColors = LocalLiquidGlassColors.current
    val glassConfig = LocalLiquidGlassConfig.current

    var showSemesterDialog by remember { mutableStateOf(false) }
    var showTimeSlotsDialog by remember { mutableStateOf(false) }
    var feedbackBanner by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        // Floating Clean Header
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = "设置",
                style = MaterialTheme.typography.titleLarge,
                color = glassColors.textPrimary
            )
            Text(
                text = "学期、作息、外观与课表数据",
                style = MaterialTheme.typography.labelMedium,
                color = glassColors.textSecondary
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            feedbackBanner?.let { msg ->
                LiquidGlassSurface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    style = GlassSurfaceStyle.TINTED_ACCENT,
                    elevation = 4.dp,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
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
                                .clickable { feedbackBanner = null }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            // 1. Semester & Schedule Config
            val semester = state.semester
            SettingsGlassGroup(title = "学期与作息") {
                if (semester != null) {
                    SettingsGlassInfoRow("当前学期", semester.name)
                    LiquidGlassDivider(modifier = Modifier.padding(vertical = 6.dp))
                    SettingsGlassInfoRow("第一周周一（开学日）", semester.startDate)
                    LiquidGlassDivider(modifier = Modifier.padding(vertical = 6.dp))
                    SettingsGlassInfoRow("学期总周数", "共 ${semester.totalWeeks} 周")
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        LiquidGlassButton(
                            text = "学期设置",
                            icon = Icons.Rounded.CalendarMonth,
                            primary = false,
                            height = 42.dp,
                            onClick = { showSemesterDialog = true },
                            modifier = Modifier.weight(1f)
                        )
                        LiquidGlassButton(
                            text = "作息 (${state.timeSlots.size}节)",
                            icon = Icons.Rounded.Schedule,
                            primary = false,
                            height = 42.dp,
                            onClick = { showTimeSlotsDialog = true },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // 2. Schedule Data Import
            SettingsGlassGroup(title = "课表数据") {
                Text(
                    text = "支持在内置浏览器中登录教务系统导出 Excel 并自动接管解析，或离线导入本地 .xlsx / .xls 文件。日常完全离线运行，不保存账号密码。",
                    style = MaterialTheme.typography.bodySmall,
                    color = glassColors.textSecondary
                )
                Spacer(modifier = Modifier.height(12.dp))
                LiquidGlassButton(
                    text = "从教务系统在线导入",
                    icon = Icons.Rounded.Language,
                    primary = true,
                    height = 44.dp,
                    onClick = onOpenJwxtOnlineImport,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                LiquidGlassButton(
                    text = "导入本地 Excel 课表（备用）",
                    icon = Icons.Rounded.FileUpload,
                    primary = false,
                    height = 44.dp,
                    onClick = onOpenImport,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // 3. Appearance & Liquid Glass Controls
            SettingsGlassGroup(title = "外观与液态玻璃") {
                Text(
                    text = "主题模式",
                    style = MaterialTheme.typography.labelLarge,
                    color = glassColors.textPrimary
                )
                Spacer(modifier = Modifier.height(8.dp))
                LiquidGlassSegmentedControl(
                    items = ThemeMode.entries,
                    selectedItem = state.userSettings.themeMode,
                    labelProvider = { it.label },
                    onSelect = { viewModel.setThemeMode(it) }
                )

                Spacer(modifier = Modifier.height(14.dp))
                LiquidGlassDivider()
                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = "玻璃材质效果",
                    style = MaterialTheme.typography.labelLarge,
                    color = glassColors.textPrimary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = glassConfig.statusDescription,
                    style = MaterialTheme.typography.bodySmall,
                    color = glassColors.textSecondary
                )
                Spacer(modifier = Modifier.height(8.dp))
                LiquidGlassSegmentedControl(
                    items = GlassEffectMode.entries,
                    selectedItem = state.userSettings.glassEffectMode,
                    labelProvider = { it.label },
                    onSelect = { viewModel.setGlassEffectMode(it) }
                )

                Spacer(modifier = Modifier.height(14.dp))
                LiquidGlassDivider()
                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "显示非本周课程",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = glassColors.textPrimary
                        )
                        Text(
                            text = "在周课表上淡化展示其他周次的课程",
                            style = MaterialTheme.typography.bodySmall,
                            color = glassColors.textSecondary
                        )
                    }
                    Switch(
                        checked = state.userSettings.showNonCurrentWeek,
                        onCheckedChange = { viewModel.setShowNonCurrentWeek(it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = glassColors.onAccentFill,
                            checkedTrackColor = glassColors.accentFillStart,
                            uncheckedThumbColor = glassColors.textSecondary,
                            uncheckedTrackColor = glassColors.chipFillBottom
                        )
                    )
                }
            }

            // 4. About & Privacy
            SettingsGlassGroup(title = "关于与隐私") {
                SettingsGlassInfoRow("应用名称", "我的课表")
                LiquidGlassDivider(modifier = Modifier.padding(vertical = 6.dp))
                SettingsGlassInfoRow("当前版本", "v${BuildConfig.VERSION_NAME} · Liquid Glass")
                LiquidGlassDivider(modifier = Modifier.padding(vertical = 6.dp))
                SettingsGlassInfoRow("数据存储", "本地 Room 离线优先 · 不记录凭据")
            }

            Spacer(
                modifier = Modifier
                    .navigationBarsPadding()
                    .height(FLOATING_NAV_CLEARANCE + 20.dp)
            )
        }
    }

    // Semester Edit Glass Dialog
    if (showSemesterDialog && state.semester != null) {
        val sem = state.semester!!
        var name by remember(sem) { mutableStateOf(sem.name) }
        var startDate by remember(sem) { mutableStateOf(sem.startDate) }
        var totalWeeks by remember(sem) { mutableIntStateOf(sem.totalWeeks) }

        val fieldColors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = glassColors.accent,
            unfocusedBorderColor = glassColors.borderBottomRight,
            focusedContainerColor = glassColors.chipFillTop,
            unfocusedContainerColor = glassColors.chipFillBottom,
            focusedTextColor = glassColors.textPrimary,
            unfocusedTextColor = glassColors.textPrimary
        )

        LiquidGlassDialog(
            onDismissRequest = { showSemesterDialog = false },
            title = {
                Text(
                    text = "学期设置",
                    style = MaterialTheme.typography.titleMedium,
                    color = glassColors.textPrimary
                )
            },
            content = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("学期名称") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "开学日期（自动对齐至周一）",
                            style = MaterialTheme.typography.labelMedium,
                            color = glassColors.textSecondary
                        )
                        Text(
                            text = startDate,
                            style = MaterialTheme.typography.titleMedium,
                            color = glassColors.accent
                        )
                    }
                    LiquidGlassChip(
                        text = "选择日期",
                        selected = true,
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
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "学期总周数",
                        style = MaterialTheme.typography.bodyMedium,
                        color = glassColors.textPrimary
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(glassColors.chipFillTop)
                                .clickable(enabled = totalWeeks > 1) { totalWeeks-- },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.Remove, contentDescription = "减少", tint = glassColors.textPrimary, modifier = Modifier.size(16.dp))
                        }
                        Text("$totalWeeks 周", fontWeight = FontWeight.SemiBold, color = glassColors.textPrimary)
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(glassColors.chipFillTop)
                                .clickable(enabled = totalWeeks < 30) { totalWeeks++ },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "增加", tint = glassColors.textPrimary, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            },
            actions = {
                LiquidGlassButton(
                    text = "取消",
                    primary = false,
                    height = 38.dp,
                    onClick = { showSemesterDialog = false }
                )
                LiquidGlassButton(
                    text = "保存",
                    primary = true,
                    height = 38.dp,
                    onClick = {
                        viewModel.saveSemester(name, startDate, totalWeeks) {
                            showSemesterDialog = false
                            feedbackBanner = "学期配置已更新"
                        }
                    }
                )
            }
        )
    }

    // Time Slots Edit Glass Dialog
    if (showTimeSlotsDialog && state.semester != null) {
        val semesterId = state.semester!!.id
        val editableSlots = remember(state.timeSlots) {
            mutableStateListOf<TimeSlotEntity>().apply {
                addAll(state.timeSlots.sortedBy { it.sectionNumber })
            }
        }
        var timeError by remember { mutableStateOf<String?>(null) }

        val fieldColors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = glassColors.accent,
            unfocusedBorderColor = glassColors.borderBottomRight,
            focusedContainerColor = glassColors.chipFillTop,
            unfocusedContainerColor = glassColors.chipFillBottom,
            focusedTextColor = glassColors.textPrimary,
            unfocusedTextColor = glassColors.textPrimary
        )

        LiquidGlassDialog(
            onDismissRequest = { showTimeSlotsDialog = false },
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "作息时间表",
                        style = MaterialTheme.typography.titleMedium,
                        color = glassColors.textPrimary
                    )
                    LiquidGlassChip(
                        text = "恢复默认",
                        leadingIcon = Icons.Rounded.Restore,
                        onClick = {
                            viewModel.resetDefaultTimeSlots {
                                showTimeSlotsDialog = false
                                feedbackBanner = "已恢复默认 10 节作息时间"
                            }
                        }
                    )
                }
            },
            content = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(340.dp)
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
                                color = glassColors.textSecondary,
                                modifier = Modifier.width(42.dp)
                            )
                            OutlinedTextField(
                                value = slot.startTime,
                                onValueChange = { v ->
                                    editableSlots[idx] = slot.copy(startTime = v)
                                    timeError = null
                                },
                                singleLine = true,
                                label = { Text("上课") },
                                shape = RoundedCornerShape(14.dp),
                                colors = fieldColors,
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
                                shape = RoundedCornerShape(14.dp),
                                colors = fieldColors,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LiquidGlassChip(
                            text = "+ 增加一节",
                            selected = true,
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
                        )
                        if (editableSlots.size > 6) {
                            LiquidGlassChip(
                                text = "- 删除末节",
                                tint = glassColors.error,
                                onClick = { editableSlots.removeAt(editableSlots.lastIndex) }
                            )
                        }
                    }
                    timeError?.let { err ->
                        Text(err, color = glassColors.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            actions = {
                LiquidGlassButton(
                    text = "取消",
                    primary = false,
                    height = 38.dp,
                    onClick = { showTimeSlotsDialog = false }
                )
                LiquidGlassButton(
                    text = "保存",
                    primary = true,
                    height = 38.dp,
                    onClick = {
                        val valid = editableSlots.all {
                            DateTimeUtils.parseTime(it.startTime) != null &&
                                DateTimeUtils.parseTime(it.endTime) != null
                        }
                        if (!valid) {
                            timeError = "时间格式需为 HH:mm（例如 08:20）"
                            return@LiquidGlassButton
                        }
                        viewModel.saveTimeSlots(editableSlots.toList()) {
                            showTimeSlotsDialog = false
                            feedbackBanner = "作息时间已保存"
                        }
                    }
                )
            }
        )
    }
}

@Composable
private fun SettingsGlassGroup(
    title: String,
    content: @Composable () -> Unit
) {
    val glassColors = LocalLiquidGlassColors.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = glassColors.textSecondary,
            modifier = Modifier.padding(start = 6.dp)
        )
        LiquidGlassSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            style = GlassSurfaceStyle.CARD,
            elevation = 6.dp,
            contentPadding = PaddingValues(16.dp)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                content()
            }
        }
    }
}

@Composable
private fun SettingsGlassInfoRow(label: String, value: String) {
    val glassColors = LocalLiquidGlassColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = glassColors.textSecondary
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = glassColors.textPrimary,
            textAlign = TextAlign.End
        )
    }
}
