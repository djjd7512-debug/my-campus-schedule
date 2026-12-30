package com.personal.campus.schedule.ui.settings

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.webkit.CookieManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.EventAvailable
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personal.campus.schedule.BuildConfig
import com.personal.campus.schedule.data.local.entity.SemesterEntity
import com.personal.campus.schedule.data.local.entity.TimeSlotEntity
import com.personal.campus.schedule.data.update.UpdatePhase
import com.personal.campus.schedule.data.update.UpdateRoutePreference
import com.personal.campus.schedule.data.update.UpdateSourceRegistry
import com.personal.campus.schedule.domain.calendar.FestivalAmbianceResolver
import com.personal.campus.schedule.domain.calendar.FestivalThemeId
import com.personal.campus.schedule.domain.model.GlassEffectMode
import com.personal.campus.schedule.domain.model.ThemeMode
import com.personal.campus.schedule.ui.FLOATING_NAV_CLEARANCE
import com.personal.campus.schedule.ui.components.FestivalAmbianceHeaderStrip
import com.personal.campus.schedule.ui.components.GlassSurfaceStyle
import com.personal.campus.schedule.ui.components.LiquidGlassButton
import com.personal.campus.schedule.ui.components.LiquidGlassChip
import com.personal.campus.schedule.ui.components.LiquidGlassDialog
import com.personal.campus.schedule.ui.components.LiquidGlassDivider
import com.personal.campus.schedule.ui.components.LiquidGlassSegmentedControl
import com.personal.campus.schedule.ui.components.LiquidGlassSurface
import com.personal.campus.schedule.ui.components.rememberIsPowerSaveMode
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
    var showCreateSemesterDialog by remember { mutableStateOf(false) }
    var pendingDeleteSemester by remember { mutableStateOf<SemesterEntity?>(null) }
    var showTimeSlotsDialog by remember { mutableStateOf(false) }
    var showReadCalendarsDialog by remember { mutableStateOf(false) }
    var showTargetCalendarDialog by remember { mutableStateOf(false) }
    var feedbackBanner by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        viewModel.refreshCapabilitiesAndCalendars()
    }

    val readCalendarPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshCapabilitiesAndCalendars()
        if (granted) {
            viewModel.setCalendarReadEnabled(true)
            feedbackBanner = "已授权读取系统日历，可在「今日日程」查看个人安排"
        } else {
            viewModel.setCalendarReadEnabled(false)
            feedbackBanner = "未授予日历读取权限，课表与其他功能仍可正常使用"
        }
    }

    val writeCalendarPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        viewModel.refreshCapabilitiesAndCalendars()
        val ok = (result[Manifest.permission.READ_CALENDAR] == true) &&
            (result[Manifest.permission.WRITE_CALENDAR] == true)
        if (ok) {
            viewModel.setCalendarWriteEnabled(true)
            viewModel.syncCoursesToCalendarNow { msg -> feedbackBanner = msg }
        } else {
            viewModel.setCalendarWriteEnabled(false)
            feedbackBanner = "未授予日历读写权限，课程将仅保存在本应用本地数据库"
        }
    }

    val notificationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshCapabilitiesAndCalendars()
        if (granted) {
            viewModel.setRemindersMasterEnabled(true)
            feedbackBanner = "已开启通知权限，智能课前与次日提醒已生效"
        } else {
            feedbackBanner = "未授予通知权限，提醒将暂停；其余功能不受影响"
        }
    }

    val settings = state.userSettings
    val caps = state.capabilities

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
                text = "学期、日历联动、智能提醒与液态玻璃外观",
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

                    LiquidGlassDivider(modifier = Modifier.padding(vertical = 10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "多学期管理 (${state.allSemesters.size})",
                                style = MaterialTheme.typography.labelLarge,
                                color = glassColors.textPrimary
                            )
                            Text(
                                text = "各学期课表、开学日、作息与调课完全独立",
                                style = MaterialTheme.typography.labelSmall,
                                color = glassColors.textSecondary
                            )
                        }
                        LiquidGlassChip(
                            text = "+ 新建学期",
                            selected = true,
                            onClick = { showCreateSemesterDialog = true }
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    val orderedSemesters = state.allSemesters.sortedWith(
                        compareByDescending<SemesterEntity> { it.semesterCode.ifBlank { it.name } }
                            .thenByDescending { it.id }
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        orderedSemesters.forEach { sem ->
                            val isViewing = sem.id == semester.id
                            val isReminder = sem.id == state.currentReminderSemesterId
                            val count = state.sessionCountBySemester[sem.id] ?: 0
                            LiquidGlassSurface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (!isViewing) {
                                            viewModel.switchViewingSemester(sem.id)
                                            feedbackBanner = "已切换查看「${sem.name}」"
                                        }
                                    },
                                shape = RoundedCornerShape(16.dp),
                                style = if (isViewing) GlassSurfaceStyle.TINTED_ACCENT else GlassSurfaceStyle.CARD,
                                elevation = 2.dp,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = sem.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = glassColors.textPrimary,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (isViewing) {
                                            Text(
                                                text = "查看中",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = glassColors.accent
                                            )
                                        }
                                        if (isReminder) {
                                            Text(
                                                text = "当前提醒",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = glassColors.accentSecondary
                                            )
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "${sem.startDate} · ${sem.totalWeeks}周 · ${count}节",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = glassColors.textSecondary
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            if (!isReminder) {
                                                Text(
                                                    text = "设为提醒学期",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = glassColors.accent,
                                                    modifier = Modifier
                                                        .clip(CircleShape)
                                                        .clickable {
                                                            viewModel.setCurrentReminderSemester(sem.id) { msg ->
                                                                feedbackBanner = msg
                                                            }
                                                        }
                                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                            if (state.allSemesters.size > 1) {
                                                Text(
                                                    text = "删除",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = glassColors.error,
                                                    modifier = Modifier
                                                        .clip(CircleShape)
                                                        .clickable { pendingDeleteSemester = sem }
                                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 2. Schedule Data Import
            SettingsGlassGroup(title = "课表数据") {
                Text(
                    text = "支持原生统一身份认证与 L1 接口极速同步（含官方开学日与作息），并保留官方网页登录与本地 .xlsx / .xls 导入兜底。绝不保存密码和验证码。",
                    style = MaterialTheme.typography.bodySmall,
                    color = glassColors.textSecondary
                )
                Spacer(modifier = Modifier.height(12.dp))
                LiquidGlassButton(
                    text = "同步教务课表",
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
                Spacer(modifier = Modifier.height(8.dp))
                LiquidGlassButton(
                    text = "清除本地教务登录会话",
                    icon = Icons.Rounded.DeleteSweep,
                    primary = false,
                    height = 40.dp,
                    onClick = {
                        val cm = CookieManager.getInstance()
                        cm.removeAllCookies {
                            cm.flush()
                        }
                        feedbackBanner = "已清除本机教务登录会话（本地课表不受影响）。如需从学校服务端退出，请前往官方网页手动注销。"
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // 3. V1.2 System Calendar Integration
            SettingsGlassGroup(title = "系统日历联动") {
                SettingsGlassSwitchRow(
                    title = "读取系统日历日程",
                    subtitle = if (caps.hasCalendarRead) {
                        "已授权 · 在「今日日程」统一展示个人安排并检测时间冲突"
                    } else {
                        "授权后可在应用内查看本地、厂商及同步账户中的个人日程"
                    },
                    checked = settings.calendarReadEnabled && caps.hasCalendarRead,
                    onCheckedChange = { enable ->
                        if (enable && !caps.hasCalendarRead) {
                            readCalendarPermLauncher.launch(Manifest.permission.READ_CALENDAR)
                        } else {
                            viewModel.setCalendarReadEnabled(enable)
                        }
                    }
                )

                if (settings.calendarReadEnabled && caps.hasCalendarRead) {
                    Spacer(modifier = Modifier.height(8.dp))
                    val readDesc = if (settings.selectedReadCalendarIds.isEmpty()) {
                        "全部可见日历（${caps.calendars.count { !it.isDedicatedAppCalendar }} 个）"
                    } else {
                        "已选 ${settings.selectedReadCalendarIds.size} 个日历账户"
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("参与同步的读取日历", style = MaterialTheme.typography.bodySmall, color = glassColors.textSecondary)
                            Text(readDesc, style = MaterialTheme.typography.bodyMedium, color = glassColors.textPrimary)
                        }
                        LiquidGlassChip(
                            text = "选择来源",
                            selected = true,
                            onClick = {
                                viewModel.refreshCapabilitiesAndCalendars()
                                showReadCalendarsDialog = true
                            }
                        )
                    }
                }

                LiquidGlassDivider(modifier = Modifier.padding(vertical = 10.dp))

                SettingsGlassSwitchRow(
                    title = "将课程写入系统日历",
                    subtitle = "优先创建独立「我的课表」本地日历，仅管理本应用创建的事件，绝不改动其他应用日程",
                    checked = settings.calendarWriteEnabled && caps.hasCalendarWrite,
                    onCheckedChange = { enable ->
                        if (enable && (!caps.hasCalendarRead || !caps.hasCalendarWrite)) {
                            writeCalendarPermLauncher.launch(
                                arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
                            )
                        } else {
                            viewModel.setCalendarWriteEnabled(enable)
                        }
                    }
                )

                if (settings.calendarWriteEnabled && caps.hasCalendarWrite) {
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingsGlassSwitchRow(
                        title = "课表变动后自动同步至系统日历",
                        subtitle = "新增、调课、删除或重新导入课表时自动更新对应日历事件",
                        checked = settings.calendarAutoSyncEnabled,
                        onCheckedChange = { viewModel.setCalendarAutoSyncEnabled(it) }
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    val targetName = caps.calendars.firstOrNull { it.id == settings.targetWriteCalendarId }?.displayName
                        ?: "我的课表（独立本地日历）"
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("课程写入目标日历", style = MaterialTheme.typography.bodySmall, color = glassColors.textSecondary)
                            Text(targetName, style = MaterialTheme.typography.bodyMedium, color = glassColors.textPrimary)
                        }
                        LiquidGlassChip(
                            text = "更换目标",
                            onClick = {
                                viewModel.refreshCapabilitiesAndCalendars()
                                showTargetCalendarDialog = true
                            }
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LiquidGlassButton(
                            text = if (caps.isSyncingCalendar) "同步中…" else "立即同步课表",
                            icon = Icons.Rounded.Sync,
                            primary = true,
                            enabled = !caps.isSyncingCalendar,
                            height = 40.dp,
                            onClick = {
                                viewModel.syncCoursesToCalendarNow { msg -> feedbackBanner = msg }
                            },
                            modifier = Modifier.weight(1.3f)
                        )
                        LiquidGlassButton(
                            text = "清理事件",
                            icon = Icons.Rounded.DeleteSweep,
                            primary = false,
                            enabled = !caps.isSyncingCalendar,
                            height = 40.dp,
                            onClick = {
                                viewModel.clearAppCalendarEvents { msg -> feedbackBanner = msg }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // 4. V1.2 Smart Reminders & Humanistic Care
            SettingsGlassGroup(title = "智能提醒与人文关怀") {
                SettingsGlassSwitchRow(
                    title = "智能提醒总开关",
                    subtitle = if (caps.hasNotificationPermission) {
                        "通知权限已就绪" + if (caps.canExactAlarm) " · 支持精确到点提醒" else " · 当前为节能闹钟模式"
                    } else {
                        "点击开启将申请系统通知权限"
                    },
                    checked = settings.remindersMasterEnabled,
                    onCheckedChange = { enable ->
                        if (enable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !caps.hasNotificationPermission) {
                            notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            viewModel.setRemindersMasterEnabled(enable)
                        }
                    }
                )

                if (settings.remindersMasterEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !caps.canExactAlarm) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "如需分钟级精准课前提醒，可开启系统精确闹钟权限",
                            style = MaterialTheme.typography.bodySmall,
                            color = glassColors.textSecondary,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        LiquidGlassChip(
                            text = "去授权",
                            leadingIcon = Icons.Rounded.Alarm,
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                            Uri.parse("package:${context.packageName}")
                                        )
                                    )
                                }
                            }
                        )
                    }
                }

                if (settings.remindersMasterEnabled) {
                    LiquidGlassDivider(modifier = Modifier.padding(vertical = 10.dp))

                    // Next-day evening briefing
                    SettingsGlassSwitchRow(
                        title = "次日安排概览提醒",
                        subtitle = "每晚 ${settings.nextDayReminderTimeText} 汇总明日课程、早八、日程与冲突",
                        checked = settings.nextDayReminderEnabled,
                        onCheckedChange = { viewModel.setNextDayReminderEnabled(it) }
                    )
                    if (settings.nextDayReminderEnabled) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("提醒时间", style = MaterialTheme.typography.bodySmall, color = glassColors.textSecondary)
                            LiquidGlassChip(
                                text = settings.nextDayReminderTimeText,
                                leadingIcon = Icons.Rounded.Schedule,
                                selected = true,
                                onClick = {
                                    val h = settings.nextDayReminderMinuteOfDay / 60
                                    val m = settings.nextDayReminderMinuteOfDay % 60
                                    TimePickerDialog(
                                        context,
                                        { _, pickedH, pickedM ->
                                            viewModel.setNextDayReminderTime(pickedH, pickedM)
                                            feedbackBanner = "次日提醒时间已设为 %02d:%02d".format(pickedH, pickedM)
                                        },
                                        h, m, true
                                    ).show()
                                }
                            )
                        }
                    }

                    LiquidGlassDivider(modifier = Modifier.padding(vertical = 10.dp))

                    // Pre-class reminder
                    SettingsGlassSwitchRow(
                        title = "课前提醒",
                        subtitle = "提前 ${settings.preClassLeadMinutes} 分钟提醒课程名称、时间与教室",
                        checked = settings.preClassReminderEnabled,
                        onCheckedChange = { viewModel.setPreClassReminderEnabled(it) }
                    )
                    if (settings.preClassReminderEnabled) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(5, 10, 15, 20, 30, 45).forEach { mins ->
                                LiquidGlassChip(
                                    text = "${mins}分",
                                    selected = settings.preClassLeadMinutes == mins,
                                    onClick = { viewModel.setPreClassLeadMinutes(mins) }
                                )
                            }
                        }
                    }

                    LiquidGlassDivider(modifier = Modifier.padding(vertical = 10.dp))

                    SettingsGlassSwitchRow(
                        title = "个人日程提醒",
                        subtitle = "针对系统日历中读取的个人定时日程提前提醒",
                        checked = settings.personalEventReminderEnabled,
                        onCheckedChange = { viewModel.setPersonalEventReminderEnabled(it) }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingsGlassSwitchRow(
                        title = "无课日与假期提醒",
                        subtitle = "依据真实课表、补课与确认假期发送轻松或返课提醒",
                        checked = settings.noClassDayReminderEnabled,
                        onCheckedChange = { viewModel.setNoClassDayReminderEnabled(it) }
                    )

                    LiquidGlassDivider(modifier = Modifier.padding(vertical = 10.dp))

                    Text("文化日历与人文关怀", style = MaterialTheme.typography.labelLarge, color = glassColors.textPrimary)
                    Spacer(modifier = Modifier.height(6.dp))
                    SettingsGlassSwitchRow(
                        title = "中国节日与纪念日",
                        subtitle = "法定节日、农历传统节日及庄重纪念日（严肃表达）",
                        checked = settings.chineseFestivalReminderEnabled,
                        onCheckedChange = { viewModel.setChineseFestivalReminderEnabled(it) }
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    SettingsGlassSwitchRow(
                        title = "国际常用节日",
                        subtitle = "情人节、母亲节、父亲节、万圣节、平安夜、圣诞节",
                        checked = settings.internationalFestivalReminderEnabled,
                        onCheckedChange = { viewModel.setInternationalFestivalReminderEnabled(it) }
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    SettingsGlassSwitchRow(
                        title = "二十四节气",
                        subtitle = "按天文节气精准推送与展示节气问候",
                        checked = settings.solarTermReminderEnabled,
                        onCheckedChange = { viewModel.setSolarTermReminderEnabled(it) }
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    SettingsGlassSwitchRow(
                        title = "情感化人文关怀文案",
                        subtitle = "本地原创多套温暖文案，关闭后切换为简洁事实风格",
                        checked = settings.careCopyEnabled,
                        onCheckedChange = { viewModel.setCareCopyEnabled(it) }
                    )

                    LiquidGlassDivider(modifier = Modifier.padding(vertical = 10.dp))

                    Text("横幅、声音与振动", style = MaterialTheme.typography.labelLarge, color = glassColors.textPrimary)
                    Spacer(modifier = Modifier.height(6.dp))
                    SettingsGlassSwitchRow(
                        title = "顶部横幅弹出",
                        subtitle = "类似微信消息样式在屏幕顶部弹出提醒（使用系统高优先级渠道，不申请悬浮窗权限）",
                        checked = settings.notificationBannerEnabled,
                        onCheckedChange = { viewModel.setNotificationBannerEnabled(it) }
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    SettingsGlassSwitchRow(
                        title = "通知提示音",
                        subtitle = "提醒到达时播放系统默认提示音",
                        checked = settings.notificationSoundEnabled,
                        onCheckedChange = { viewModel.setNotificationSoundEnabled(it) }
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    SettingsGlassSwitchRow(
                        title = "通知振动",
                        subtitle = "提醒到达时配合轻快双脉冲振动反馈",
                        checked = settings.notificationVibrationEnabled,
                        onCheckedChange = { viewModel.setNotificationVibrationEnabled(it) }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "部分国产系统需在系统通知管理中开启「横幅/悬浮通知」",
                            style = MaterialTheme.typography.labelSmall,
                            color = glassColors.textSecondary,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        LiquidGlassChip(
                            text = "通知渠道",
                            leadingIcon = Icons.Rounded.Tune,
                            onClick = {
                                runCatching {
                                    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                    }
                                    context.startActivity(intent)
                                }
                            }
                        )
                    }

                    LiquidGlassDivider(modifier = Modifier.padding(vertical = 10.dp))

                    SettingsGlassSwitchRow(
                        title = "勿扰时间段",
                        subtitle = if (settings.quietHoursEnabled) {
                            "${settings.quietStartText} – ${settings.quietEndText} 期间静默不打扰"
                        } else {
                            "开启后可在夜间休息时段屏蔽提醒通知"
                        },
                        checked = settings.quietHoursEnabled,
                        onCheckedChange = { viewModel.setQuietHoursEnabled(it) }
                    )
                    if (settings.quietHoursEnabled) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            LiquidGlassChip(
                                text = "开始 ${settings.quietStartText}",
                                onClick = {
                                    val h = settings.quietStartMinuteOfDay / 60
                                    val m = settings.quietStartMinuteOfDay % 60
                                    TimePickerDialog(
                                        context,
                                        { _, ph, pm ->
                                            viewModel.setQuietHoursRange(ph * 60 + pm, settings.quietEndMinuteOfDay)
                                        },
                                        h, m, true
                                    ).show()
                                }
                            )
                            LiquidGlassChip(
                                text = "结束 ${settings.quietEndText}",
                                onClick = {
                                    val h = settings.quietEndMinuteOfDay / 60
                                    val m = settings.quietEndMinuteOfDay % 60
                                    TimePickerDialog(
                                        context,
                                        { _, ph, pm ->
                                            viewModel.setQuietHoursRange(settings.quietStartMinuteOfDay, ph * 60 + pm)
                                        },
                                        h, m, true
                                    ).show()
                                }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    LiquidGlassButton(
                        text = if (settings.notificationBannerEnabled) "发送顶部横幅测试通知" else "发送次日提醒预览通知",
                        icon = Icons.Rounded.NotificationsActive,
                        primary = false,
                        height = 42.dp,
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !caps.hasNotificationPermission) {
                                notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                viewModel.sendPreviewNextDayNotification { msg -> feedbackBanner = msg }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // 5. Appearance & Liquid Glass Controls
            SettingsGlassGroup(title = "外观与液态玻璃") {
                Text(
                    text = "主题模式",
                    style = MaterialTheme.typography.labelLarge,
                    color = glassColors.textPrimary
                )
                Spacer(modifier = Modifier.height(8.dp))
                LiquidGlassSegmentedControl(
                    items = ThemeMode.entries,
                    selectedItem = settings.themeMode,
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
                    selectedItem = settings.glassEffectMode,
                    labelProvider = { it.label },
                    onSelect = { viewModel.setGlassEffectMode(it) }
                )

                Spacer(modifier = Modifier.height(14.dp))
                LiquidGlassDivider()
                Spacer(modifier = Modifier.height(8.dp))

                SettingsGlassSwitchRow(
                    title = "显示非本周课程",
                    subtitle = "在周课表上淡化展示其他周次的课程",
                    checked = settings.showNonCurrentWeek,
                    onCheckedChange = { viewModel.setShowNonCurrentWeek(it) }
                )

                Spacer(modifier = Modifier.height(14.dp))
                LiquidGlassDivider()
                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = "节日氛围体验",
                    style = MaterialTheme.typography.labelLarge,
                    color = glassColors.textPrimary
                )
                Spacer(modifier = Modifier.height(6.dp))
                SettingsGlassSwitchRow(
                    title = "节日轻氛围装饰",
                    subtitle = "完全本地运行，复用农历与节气引擎，仅作轻量视觉点缀且不影响排课或放假判断",
                    checked = settings.festivalDecorationEnabled,
                    onCheckedChange = { viewModel.setFestivalDecorationEnabled(it) }
                )
                if (settings.festivalDecorationEnabled) {
                    Spacer(modifier = Modifier.height(6.dp))
                    SettingsGlassSwitchRow(
                        title = "节日轻动效",
                        subtitle = "圣诞飘雪、花灯星光等微动画；省电模式与庄重纪念日自动暂停",
                        checked = settings.festivalAnimationEnabled,
                        onCheckedChange = { viewModel.setFestivalAnimationEnabled(it) }
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "节日效果预览（非节日期间可用于测试）",
                        style = MaterialTheme.typography.bodySmall,
                        color = glassColors.textSecondary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        LiquidGlassChip(
                            text = "跟随日期",
                            selected = settings.festivalPreviewThemeId.isBlank(),
                            onClick = {
                                viewModel.setFestivalPreviewThemeId("")
                                feedbackBanner = "节日氛围已恢复为跟随实际日期"
                            }
                        )
                        FestivalThemeId.previewableThemes.forEach { theme ->
                            LiquidGlassChip(
                                text = theme.label,
                                selected = settings.festivalPreviewThemeId == theme.id,
                                onClick = {
                                    viewModel.setFestivalPreviewThemeId(theme.id)
                                    feedbackBanner = "已切换节日预览：${theme.label}"
                                }
                            )
                        }
                    }
                    val isPowerSave = rememberIsPowerSaveMode()
                    val previewAmbiance = remember(
                        settings.festivalDecorationEnabled,
                        settings.festivalAnimationEnabled,
                        settings.festivalPreviewThemeId,
                        settings.glassEffectMode,
                        isPowerSave
                    ) {
                        FestivalAmbianceResolver.resolve(
                            date = LocalDate.now(),
                            decorationEnabled = settings.festivalDecorationEnabled,
                            animationEnabled = settings.festivalAnimationEnabled,
                            previewThemeIdRaw = settings.festivalPreviewThemeId,
                            isPowerSaveMode = isPowerSave,
                            reducedGlassMode = settings.glassEffectMode == GlassEffectMode.REDUCED
                        )
                    }
                    if (previewAmbiance.isActive) {
                        Spacer(modifier = Modifier.height(10.dp))
                        FestivalAmbianceHeaderStrip(
                            ambiance = previewAmbiance,
                            height = 46.dp
                        )
                    }
                }
            }

            // 6. V1.2.1 / V1.4.1 Multi-Source GitHub Online Updates
            val updateState = state.updateState
            SettingsGlassGroup(title = "应用更新（多源容错）") {
                val availableRel = updateState.availableRelease
                val updateStatusDesc = when {
                    updateState.phase == UpdatePhase.CHECKING -> updateState.statusMessage ?: "正在自动择优线路检查最新版本…"
                    availableRel != null && updateState.phase == UpdatePhase.READY_TO_INSTALL ->
                        "新版 ${availableRel.tagName} 已下载并通过完整性与签名校验，等待确认安装"
                    availableRel != null && updateState.phase == UpdatePhase.DOWNLOADING ->
                        "正在下载新版 ${availableRel.tagName}（${(updateState.downloadProgress * 100).toInt()}%）"
                    availableRel != null -> "发现新稳定版本 ${availableRel.tagName}（${availableRel.formattedSize}）"
                    !updateState.errorMessage.isNullOrBlank() -> updateState.errorMessage
                    !updateState.statusMessage.isNullOrBlank() -> updateState.statusMessage
                    else -> "当前版本 v${BuildConfig.VERSION_NAME} · 公开源无 Token · 本机签名信任锚定"
                }
                Text(
                    text = updateStatusDesc,
                    style = MaterialTheme.typography.bodySmall,
                    color = when {
                        !updateState.errorMessage.isNullOrBlank() && availableRel == null -> glassColors.error
                        availableRel != null -> glassColors.accent
                        else -> glassColors.textSecondary
                    }
                )
                Spacer(modifier = Modifier.height(10.dp))
                LiquidGlassButton(
                    text = when {
                        updateState.phase == UpdatePhase.CHECKING -> "正在检查更新…"
                        availableRel != null -> "查看并更新至 ${availableRel.tagName}"
                        updateState.phase == UpdatePhase.ERROR -> "重新检查更新"
                        else -> "检查更新"
                    },
                    icon = Icons.Rounded.SystemUpdate,
                    primary = availableRel != null,
                    enabled = updateState.phase != UpdatePhase.CHECKING,
                    height = 42.dp,
                    onClick = {
                        if (availableRel != null) {
                            viewModel.checkForUpdatesNow()
                        } else {
                            viewModel.forceCheckForUpdatesNow()
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                LiquidGlassDivider(modifier = Modifier.padding(vertical = 10.dp))

                Text(
                    text = "更新线路选择",
                    style = MaterialTheme.typography.labelLarge,
                    color = glassColors.textPrimary
                )
                Spacer(modifier = Modifier.height(4.dp))
                val cachedCheckName = UpdateSourceRegistry.findById(settings.lastWorkingCheckRouteId)?.displayName
                val cachedDlName = UpdateSourceRegistry.findById(settings.lastWorkingDownloadRouteId)?.displayName
                val routeHint = buildString {
                    append(settings.updateRoutePreference.description)
                    if (settings.updateRoutePreference == UpdateRoutePreference.AUTO &&
                        (!cachedCheckName.isNullOrBlank() || !cachedDlName.isNullOrBlank())
                    ) {
                        append("\n最近可用：")
                        if (!cachedCheckName.isNullOrBlank()) append("检测 $cachedCheckName")
                        if (!cachedCheckName.isNullOrBlank() && !cachedDlName.isNullOrBlank()) append(" · ")
                        if (!cachedDlName.isNullOrBlank()) append("下载 $cachedDlName")
                    }
                }
                Text(
                    text = routeHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = glassColors.textSecondary
                )
                Spacer(modifier = Modifier.height(8.dp))
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    UpdateRoutePreference.entries.forEach { routePref ->
                        LiquidGlassChip(
                            text = routePref.label,
                            selected = settings.updateRoutePreference == routePref,
                            onClick = {
                                viewModel.setUpdateRoutePreference(routePref)
                                feedbackBanner = "已切换更新线路为「${routePref.label}」"
                            }
                        )
                    }
                }

                LiquidGlassDivider(modifier = Modifier.padding(vertical = 10.dp))

                SettingsGlassSwitchRow(
                    title = "自动检查更新",
                    subtitle = "启动时检查一次，并在后台每 6 小时静默检查最新稳定版",
                    checked = settings.autoCheckUpdatesEnabled,
                    onCheckedChange = { viewModel.setAutoCheckUpdatesEnabled(it) }
                )
                Spacer(modifier = Modifier.height(6.dp))
                SettingsGlassSwitchRow(
                    title = "仅在 Wi-Fi 下自动下载",
                    subtitle = "发现新版时在 Wi-Fi 下后台预下载并校验，安装始终需您确认",
                    checked = settings.wifiOnlyAutoDownload,
                    onCheckedChange = { viewModel.setWifiOnlyAutoDownload(it) }
                )
                if (settings.skippedUpdateTag.isNotBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "已跳过提示的版本：${settings.skippedUpdateTag}",
                            style = MaterialTheme.typography.labelSmall,
                            color = glassColors.textSecondary
                        )
                        LiquidGlassChip(
                            text = "恢复提醒",
                            onClick = {
                                viewModel.clearSkippedUpdateTag()
                                feedbackBanner = "已重置跳过版本记录"
                            }
                        )
                    }
                }
            }

            // 7. About App & Open Source Entry
            SettingsGlassGroup(title = "关于应用") {
                SettingsGlassInfoRow("应用名称", "我的课表")
                LiquidGlassDivider(modifier = Modifier.padding(vertical = 6.dp))
                SettingsGlassInfoRow("当前版本", "v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})")
                LiquidGlassDivider(modifier = Modifier.padding(vertical = 6.dp))
                Text(
                    text = "开源与隐私说明",
                    style = MaterialTheme.typography.labelLarge,
                    color = glassColors.textPrimary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "本应用为完全开源的本地课表工具，不设任何个人数据收集服务器，不嵌入广告或第三方统计 SDK。课表同步的登录认证完全通过学校官方教务与统一身份认证系统完成，密码与个人数据仅保存在本机。",
                    style = MaterialTheme.typography.bodySmall,
                    color = glassColors.textSecondary
                )
                LiquidGlassDivider(modifier = Modifier.padding(vertical = 10.dp))
                SettingsExternalLinkRow(
                    icon = Icons.Rounded.Code,
                    title = "源码仓库",
                    subtitle = "github.com/djjd7512-debug/my-campus-schedule",
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/djjd7512-debug/my-campus-schedule"))
                            )
                        }.onFailure { feedbackBanner = "未检测到可打开链接的浏览器" }
                    }
                )
                LiquidGlassDivider(modifier = Modifier.padding(vertical = 6.dp))
                SettingsExternalLinkRow(
                    icon = Icons.Rounded.BugReport,
                    title = "问题反馈",
                    subtitle = "提交缺陷报告或功能建议（GitHub Issues）",
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/djjd7512-debug/my-campus-schedule/issues"))
                            )
                        }.onFailure { feedbackBanner = "未检测到可打开链接的浏览器" }
                    }
                )
                LiquidGlassDivider(modifier = Modifier.padding(vertical = 6.dp))
                SettingsExternalLinkRow(
                    icon = Icons.Rounded.History,
                    title = "历史版本",
                    subtitle = "查看版本更新日志与历史安装包（Releases）",
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/djjd7512-debug/my-campus-schedule/releases"))
                            )
                        }.onFailure { feedbackBanner = "未检测到可打开链接的浏览器" }
                    }
                )
            }

            Spacer(
                modifier = Modifier
                    .navigationBarsPadding()
                    .height(FLOATING_NAV_CLEARANCE + 20.dp)
            )
        }
    }

    // Dialog: Select System Calendars to Read
    if (showReadCalendarsDialog) {
        val selectable = caps.calendars.filter { !it.isDedicatedAppCalendar }
        var selectedIds by remember(settings.selectedReadCalendarIds, selectable) {
            mutableStateOf(
                if (settings.selectedReadCalendarIds.isEmpty()) {
                    selectable.map { it.id }.toSet()
                } else {
                    settings.selectedReadCalendarIds
                }
            )
        }
        LiquidGlassDialog(
            onDismissRequest = { showReadCalendarsDialog = false },
            title = {
                Text("选择读取的系统日历", style = MaterialTheme.typography.titleMedium, color = glassColors.textPrimary)
            },
            content = {
                if (selectable.isEmpty()) {
                    Text("未在系统日历数据库中发现其他日历账户。", style = MaterialTheme.typography.bodySmall, color = glassColors.textSecondary)
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        selectable.forEach { cal ->
                            val checked = cal.id in selectedIds
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        selectedIds = if (checked) selectedIds - cal.id else selectedIds + cal.id
                                    }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { isCh ->
                                        selectedIds = if (isCh) selectedIds + cal.id else selectedIds - cal.id
                                    },
                                    colors = CheckboxDefaults.colors(checkedColor = glassColors.accent)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(cal.displayName, style = MaterialTheme.typography.bodyMedium, color = glassColors.textPrimary)
                                    val meta = buildString {
                                        append(cal.accountName.ifBlank { "本地日历" })
                                        if (cal.isHolidayCalendar) append(" · 节假日")
                                    }
                                    Text(meta, style = MaterialTheme.typography.labelSmall, color = glassColors.textSecondary)
                                }
                            }
                        }
                    }
                }
            },
            actions = {
                LiquidGlassButton(
                    text = "取消",
                    primary = false,
                    height = 38.dp,
                    onClick = { showReadCalendarsDialog = false }
                )
                LiquidGlassButton(
                    text = "保存",
                    primary = true,
                    height = 38.dp,
                    onClick = {
                        val toSave = if (selectedIds.size == selectable.size) emptySet() else selectedIds
                        viewModel.setSelectedReadCalendarIds(toSave)
                        showReadCalendarsDialog = false
                        feedbackBanner = "已更新参与读取的系统日历来源"
                    }
                )
            }
        )
    }

    // Dialog: Create New Independent Semester
    if (showCreateSemesterDialog) {
        var newName by remember { mutableStateOf("") }
        var newStartDate by remember { mutableStateOf(DateTimeUtils.formatDate(DateTimeUtils.mondayOf(LocalDate.now()))) }
        var newTotalWeeksText by remember { mutableStateOf("20") }
        var newAsReminder by remember { mutableStateOf(false) }

        LiquidGlassDialog(
            onDismissRequest = { showCreateSemesterDialog = false },
            title = {
                Text("新建独立学期", style = MaterialTheme.typography.titleMedium, color = glassColors.textPrimary)
            },
            content = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("学期名称（如 2026-2027学年第2学期）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("第一周周一", style = MaterialTheme.typography.labelMedium, color = glassColors.textSecondary)
                            Text(newStartDate, style = MaterialTheme.typography.bodyMedium, color = glassColors.accent)
                        }
                        LiquidGlassChip(
                            text = "选择日期",
                            selected = true,
                            onClick = {
                                val d = DateTimeUtils.parseDate(newStartDate) ?: LocalDate.now()
                                DatePickerDialog(
                                    context,
                                    { _, y, m, day ->
                                        newStartDate = DateTimeUtils.formatDate(DateTimeUtils.mondayOf(LocalDate.of(y, m + 1, day)))
                                    },
                                    d.year,
                                    d.monthValue - 1,
                                    d.dayOfMonth
                                ).show()
                            }
                        )
                    }
                    OutlinedTextField(
                        value = newTotalWeeksText,
                        onValueChange = { newTotalWeeksText = it.filter { ch -> ch.isDigit() }.take(2) },
                        label = { Text("学期总周数 (1-30)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { newAsReminder = !newAsReminder },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = newAsReminder,
                            onCheckedChange = { newAsReminder = it },
                            colors = CheckboxDefaults.colors(checkedColor = glassColors.accent)
                        )
                        Text(
                            text = "同时设为当前提醒与今日日程学期",
                            style = MaterialTheme.typography.bodySmall,
                            color = glassColors.textPrimary
                        )
                    }
                }
            },
            actions = {
                LiquidGlassButton(
                    text = "取消",
                    primary = false,
                    height = 38.dp,
                    onClick = { showCreateSemesterDialog = false }
                )
                LiquidGlassButton(
                    text = "创建",
                    primary = true,
                    enabled = newName.trim().isNotEmpty(),
                    height = 38.dp,
                    onClick = {
                        val weeks = (newTotalWeeksText.toIntOrNull() ?: 20).coerceIn(1, 30)
                        viewModel.createNewSemester(newName.trim(), newStartDate, weeks, newAsReminder) { msg ->
                            feedbackBanner = msg
                        }
                        showCreateSemesterDialog = false
                    }
                )
            }
        )
    }

    // Dialog: Delete Semester Confirmation
    pendingDeleteSemester?.let { targetSem ->
        LiquidGlassDialog(
            onDismissRequest = { pendingDeleteSemester = null },
            title = {
                Text("删除「${targetSem.name}」", style = MaterialTheme.typography.titleMedium, color = glassColors.textPrimary)
            },
            content = {
                Text(
                    text = "将删除该学期下的全部课程、排课、调课记录与独立作息，不影响其他学期数据及系统日历中已同步的事件。",
                    style = MaterialTheme.typography.bodySmall,
                    color = glassColors.textSecondary
                )
            },
            actions = {
                LiquidGlassButton(
                    text = "取消",
                    primary = false,
                    height = 38.dp,
                    onClick = { pendingDeleteSemester = null }
                )
                LiquidGlassButton(
                    text = "确认删除",
                    primary = true,
                    destructive = true,
                    height = 38.dp,
                    onClick = {
                        viewModel.deleteSemester(targetSem.id) { msg -> feedbackBanner = msg }
                        pendingDeleteSemester = null
                    }
                )
            }
        )
    }

    // Dialog: Select Target System Calendar for Course Writing (with explicit cloud-sync privacy notice)
    if (showTargetCalendarDialog) {
        val writable = caps.calendars.filter { it.isWritable }
        var pickedId by remember(settings.targetWriteCalendarId) { mutableStateOf(settings.targetWriteCalendarId) }
        val pickedAccount = writable.firstOrNull { it.id == pickedId }

        LiquidGlassDialog(
            onDismissRequest = { showTargetCalendarDialog = false },
            title = {
                Text("选择课程写入目标日历", style = MaterialTheme.typography.titleMedium, color = glassColors.textPrimary)
            },
            content = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(270.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { pickedId = -1L }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = pickedId <= 0L,
                            onClick = { pickedId = -1L },
                            colors = RadioButtonDefaults.colors(selectedColor = glassColors.accent)
                        )
                        Column {
                            Text("我的课表（推荐 · 独立本地日历）", style = MaterialTheme.typography.bodyMedium, color = glassColors.textPrimary)
                            Text("纯本地隔离存储，便于统一管理与清理", style = MaterialTheme.typography.labelSmall, color = glassColors.textSecondary)
                        }
                    }

                    writable.filter { !it.isDedicatedAppCalendar }.forEach { cal ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { pickedId = cal.id }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = pickedId == cal.id,
                                onClick = { pickedId = cal.id },
                                colors = RadioButtonDefaults.colors(selectedColor = glassColors.accent)
                            )
                            Column {
                                Text(cal.displayName, style = MaterialTheme.typography.bodyMedium, color = glassColors.textPrimary)
                                Text(
                                    text = if (cal.isCloudSynced) "${cal.accountName} · 云同步账户" else "${cal.accountName.ifBlank { "本机" }} · 本地日历",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (cal.isCloudSynced) glassColors.error else glassColors.textSecondary
                                )
                            }
                        }
                    }

                    if (pickedAccount != null && pickedAccount.isCloudSynced) {
                        Spacer(modifier = Modifier.height(6.dp))
                        LiquidGlassSurface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            style = GlassSurfaceStyle.ERROR_SOFT,
                            elevation = 0.dp,
                            contentPadding = PaddingValues(10.dp)
                        ) {
                            Text(
                                text = "隐私提示：所选日历属于云同步账户（${pickedAccount.accountName}），写入的课程可能会通过该账户自动同步至对应云端日历服务。",
                                style = MaterialTheme.typography.bodySmall,
                                color = glassColors.error
                            )
                        }
                    }
                }
            },
            actions = {
                LiquidGlassButton(
                    text = "取消",
                    primary = false,
                    height = 38.dp,
                    onClick = { showTargetCalendarDialog = false }
                )
                LiquidGlassButton(
                    text = "确定并保存",
                    icon = Icons.Rounded.EventAvailable,
                    primary = true,
                    height = 38.dp,
                    onClick = {
                        viewModel.setTargetWriteCalendarId(pickedId)
                        showTargetCalendarDialog = false
                        feedbackBanner = "已更新目标写入日历，点击「立即同步课表」即可应用"
                    }
                )
            }
        )
    }

    // Semester Edit Glass Dialog (preserved from V1.1)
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

    // Time Slots Edit Glass Dialog (preserved from V1.1)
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
private fun SettingsGlassSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val glassColors = LocalLiquidGlassColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 10.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = glassColors.textPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = glassColors.textSecondary
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = glassColors.onAccentFill,
                checkedTrackColor = glassColors.accentFillStart,
                uncheckedThumbColor = glassColors.textSecondary,
                uncheckedTrackColor = glassColors.chipFillBottom
            )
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

@Composable
private fun SettingsExternalLinkRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    val glassColors = LocalLiquidGlassColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = title,
            tint = glassColors.accent,
            modifier = Modifier.size(20.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = glassColors.textPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = glassColors.textSecondary
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
            contentDescription = "打开链接",
            tint = glassColors.textSecondary,
            modifier = Modifier.size(16.dp)
        )
    }
}
