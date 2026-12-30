package com.personal.campus.schedule.ui.importer

import android.app.DatePickerDialog
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personal.campus.schedule.data.importer.ConflictResolutionPolicy
import com.personal.campus.schedule.data.importer.RemovedCourseConflictPolicy
import com.personal.campus.schedule.data.importer.SyncConflictType
import com.personal.campus.schedule.domain.model.ImportCourseCandidate
import com.personal.campus.schedule.domain.model.ImportMode
import com.personal.campus.schedule.ui.components.GlassSurfaceStyle
import com.personal.campus.schedule.ui.components.LiquidGlassBadge
import com.personal.campus.schedule.ui.components.LiquidGlassButton
import com.personal.campus.schedule.ui.components.LiquidGlassChip
import com.personal.campus.schedule.ui.components.LiquidGlassCircleButton
import com.personal.campus.schedule.ui.components.LiquidGlassDivider
import com.personal.campus.schedule.ui.components.LiquidGlassSurface
import com.personal.campus.schedule.ui.theme.LocalLiquidGlassColors
import com.personal.campus.schedule.util.DateTimeUtils
import com.personal.campus.schedule.util.WeekMaskUtils
import java.time.LocalDate

@Composable
fun ImportScreen(
    viewModel: ImportViewModel,
    onBack: () -> Unit,
    onOpenJwxtOnlineImport: () -> Unit,
    onImportCompleted: (summaryText: String) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val glassColors = LocalLiquidGlassColors.current

    val openDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.parseUri(uri)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Floating Liquid Glass Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            LiquidGlassCircleButton(
                icon = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "返回",
                onClick = onBack
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (state.preview == null) "导入课表" else "确认导入预览",
                    style = MaterialTheme.typography.titleLarge,
                    color = glassColors.textPrimary
                )
                Text(
                    text = if (state.preview == null) "在线教务同步或本地 Excel 文件" else "核对课程与开学日期后写入本地",
                    style = MaterialTheme.typography.labelSmall,
                    color = glassColors.textSecondary
                )
            }
        }

        if (state.isParsing || state.isCommitting) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                LiquidGlassSurface(
                    shape = RoundedCornerShape(26.dp),
                    style = GlassSurfaceStyle.ELEVATED,
                    elevation = 12.dp,
                    contentPadding = PaddingValues(horizontal = 28.dp, vertical = 24.dp)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(
                            color = glassColors.accent,
                            strokeWidth = 2.6.dp,
                            modifier = Modifier.size(32.dp)
                        )
                        Text(
                            text = if (state.isParsing) "正在解析 Excel 课表…" else "正在安全写入本地数据库…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = glassColors.textPrimary
                        )
                    }
                }
            }
            return@Column
        }

        val preview = state.preview
        if (preview == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Primary Online JWXT Sync Card
                LiquidGlassSurface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                    style = GlassSurfaceStyle.TINTED_ACCENT,
                    elevation = 10.dp,
                    contentPadding = PaddingValues(18.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Language,
                                contentDescription = null,
                                tint = glassColors.accent,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "从长沙工业学院教务系统在线导入",
                                style = MaterialTheme.typography.titleMedium,
                                color = glassColors.textPrimary
                            )
                        }
                        Text(
                            text = "• 打开官方统一身份认证页面，由您本人完成密码、短信或滑块验证。\n" +
                                "• 认证成功后优先通过同源结构化 JSON 接口快速同步课表、开学日期与作息表；接口不可用时自动降级至润乾 Excel 导出。\n" +
                                "• 不记录密码、验证码与 Cookie，临时文件处理完毕后自动清理。",
                            style = MaterialTheme.typography.bodySmall,
                            color = glassColors.textSecondary
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        LiquidGlassButton(
                            text = "同步课表（教务在线）",
                            icon = Icons.Rounded.Language,
                            primary = true,
                            height = 46.dp,
                            onClick = {
                                viewModel.clearError()
                                onOpenJwxtOnlineImport()
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                // Permanent Offline Backup: Local Excel Card
                LiquidGlassSurface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                    style = GlassSurfaceStyle.CARD,
                    elevation = 6.dp,
                    contentPadding = PaddingValues(18.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Info,
                                contentDescription = null,
                                tint = glassColors.accentSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "本地 Excel 文件导入（永久离线备用）",
                                style = MaterialTheme.typography.titleMedium,
                                color = glassColors.textPrimary
                            )
                        }
                        Text(
                            text = "• 通过系统文件选择器读取已保存的 .xlsx 或 .xls 课表文件，无需联网与存储权限。\n" +
                                "• 支持合并单元格、单格多课、连续节次及单双周 / 不连续周次精准识别。",
                            style = MaterialTheme.typography.bodySmall,
                            color = glassColors.textSecondary
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        LiquidGlassButton(
                            text = "选择本地 Excel 文件 (.xlsx / .xls)",
                            icon = Icons.Rounded.FileUpload,
                            primary = false,
                            height = 46.dp,
                            onClick = {
                                openDocLauncher.launch(
                                    arrayOf(
                                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                        "application/vnd.ms-excel",
                                        "*/*"
                                    )
                                )
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                state.errorMessage?.let { err ->
                    LiquidGlassSurface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        style = GlassSurfaceStyle.ERROR_SOFT,
                        elevation = 2.dp,
                        contentPadding = PaddingValues(14.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = glassColors.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = glassColors.error
                            )
                        }
                    }
                }

                state.commitSummary?.let { summary ->
                    LiquidGlassSurface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        style = GlassSurfaceStyle.TINTED_ACCENT,
                        elevation = 2.dp,
                        contentPadding = PaddingValues(14.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = glassColors.accent,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "导入成功：新增 ${summary.insertedCount} 条排课，跳过重复 ${summary.skippedDuplicateCount} 条。",
                                style = MaterialTheme.typography.bodySmall,
                                color = glassColors.textPrimary
                            )
                        }
                    }
                }
            }
        } else {
            // Unified Preview & Confirmation Mode
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item(key = "summary") {
                    LiquidGlassSurface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(22.dp),
                        style = GlassSurfaceStyle.TINTED_ACCENT,
                        elevation = 8.dp,
                        contentPadding = PaddingValues(16.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = preview.fileName,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = glassColors.textPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                val sourceLabel = when (preview.syncSourceTag) {
                                    "L1_JSON_API" -> "JSON 接口直连"
                                    "L2_AUTO_EXCEL" -> "Excel 自动降级"
                                    else -> "本地 Excel"
                                }
                                LiquidGlassBadge(
                                    text = sourceLabel,
                                    tint = glassColors.accent
                                )
                            }
                            Text(
                                text = "解析到 ${preview.candidates.size} 条课程安排" +
                                    if (preview.duplicateCount > 0) "（其中 ${preview.duplicateCount} 条已存在）" else "",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = glassColors.accent
                            )
                            preview.detectedSemesterName?.let { semName ->
                                Text(
                                    text = "识别学期：$semName · 学期周数：共 ${preview.detectedMaxWeek} 周",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = glassColors.textSecondary
                                )
                            }
                            if (preview.detectedStartDateIso != null || preview.detectedTimeSlots.isNotEmpty()) {
                                val calDesc = buildList {
                                    preview.detectedStartDateIso?.let { add("官方开学日 $it") }
                                    if (preview.detectedTimeSlots.isNotEmpty()) {
                                        val firstStart = preview.detectedTimeSlots.first().first
                                        val lastEnd = preview.detectedTimeSlots.last().second
                                        add("官方作息 ${preview.detectedTimeSlots.size} 节（$firstStart–$lastEnd）")
                                    }
                                }.joinToString(" · ")
                                Text(
                                    text = calDesc,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = glassColors.textSecondary
                                )
                            }
                            preview.sheetRemark?.let { remark ->
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "表格备注：$remark",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = glassColors.textSecondary
                                )
                            }
                        }
                    }
                }

                state.confirmationDecision?.takeIf { it.reasons.isNotEmpty() || it.updatedCount > 0 || it.removedCount > 0 }?.let { decision ->
                    item(key = "sync-confirm-reasons") {
                        LiquidGlassSurface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            style = GlassSurfaceStyle.CARD,
                            elevation = 4.dp,
                            contentPadding = PaddingValues(14.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "差异同步与数据保护摘要",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = glassColors.accent
                                )
                                Text(
                                    text = "新增 ${decision.addedCount} · 变更 ${decision.updatedCount} · 移除 ${decision.removedCount} · 不变 ${decision.unchangedCount}",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = glassColors.textPrimary
                                )
                                decision.reasons.forEach { r ->
                                    Text(
                                        text = "• $r",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = glassColors.textSecondary
                                    )
                                }
                                if (!decision.allowDestructiveDelete) {
                                    Text(
                                        text = "• 数据完整性未确认：已禁止自动删除现有课程，保护本地课表安全。",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                        color = glassColors.error
                                    )
                                }
                            }
                        }
                    }
                }

                state.confirmationDecision?.takeIf { it.conflicts.isNotEmpty() }?.let { decision ->
                    item(key = "sync-conflict-policy") {
                        LiquidGlassSurface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            style = GlassSurfaceStyle.CARD,
                            elevation = 4.dp,
                            contentPadding = PaddingValues(14.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "官方变更与本地调课冲突 (${decision.conflicts.size})",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = glassColors.error
                                )
                                decision.conflicts.take(5).forEach { conflict ->
                                    Text(
                                        text = "• ${conflict.description}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = glassColors.textSecondary
                                    )
                                }
                                LiquidGlassDivider(modifier = Modifier.padding(vertical = 4.dp))
                                if (decision.hasModifiedOverrideConflicts) {
                                    Text(
                                        text = "官方排课变更与本地调课冲突处理",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = glassColors.textPrimary
                                    )
                                    ConflictResolutionPolicy.entries.forEach { policy ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable { viewModel.selectConflictPolicy(policy) }
                                                .padding(vertical = 3.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            RadioButton(
                                                selected = state.conflictPolicy == policy,
                                                onClick = { viewModel.selectConflictPolicy(policy) },
                                                colors = RadioButtonDefaults.colors(
                                                    selectedColor = glassColors.accent,
                                                    unselectedColor = glassColors.textTertiary
                                                )
                                            )
                                            Column {
                                                Text(
                                                    text = policy.label,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Medium,
                                                    color = glassColors.textPrimary
                                                )
                                                Text(
                                                    text = policy.description,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = glassColors.textSecondary
                                                )
                                            }
                                        }
                                    }
                                }
                                if (decision.hasRemovedOverrideConflicts) {
                                    LiquidGlassDivider(modifier = Modifier.padding(vertical = 4.dp))
                                    Text(
                                        text = "官方已取消课程（含本地调课）处理方式（必选）",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = glassColors.error
                                    )
                                    listOf(
                                        RemovedCourseConflictPolicy.ACCEPT_CANCELLATION,
                                        RemovedCourseConflictPolicy.KEEP_AS_MANUAL
                                    ).forEach { policy ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable { viewModel.selectRemovedConflictPolicy(policy) }
                                                .padding(vertical = 3.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            RadioButton(
                                                selected = state.removedConflictPolicy == policy,
                                                onClick = { viewModel.selectRemovedConflictPolicy(policy) },
                                                colors = RadioButtonDefaults.colors(
                                                    selectedColor = glassColors.accent,
                                                    unselectedColor = glassColors.textTertiary
                                                )
                                            )
                                            Column {
                                                Text(
                                                    text = policy.label,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Medium,
                                                    color = glassColors.textPrimary
                                                )
                                                Text(
                                                    text = policy.description,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = glassColors.textSecondary
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (preview.warnings.isNotEmpty()) {
                    item(key = "warnings") {
                        LiquidGlassSurface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            style = GlassSurfaceStyle.ERROR_SOFT,
                            elevation = 2.dp,
                            contentPadding = PaddingValues(14.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        Icons.Rounded.WarningAmber,
                                        contentDescription = null,
                                        tint = glassColors.error,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "解析提示 (${preview.warnings.size})",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = glassColors.error
                                    )
                                }
                                preview.warnings.forEach { w ->
                                    Text(
                                        text = "• $w",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = glassColors.error
                                    )
                                }
                            }
                        }
                    }
                }

                item(key = "options") {
                    LiquidGlassSurface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(22.dp),
                        style = GlassSurfaceStyle.CARD,
                        elevation = 5.dp,
                        contentPadding = PaddingValues(14.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "导入策略",
                                style = MaterialTheme.typography.titleSmall,
                                color = glassColors.textPrimary
                            )
                            ImportMode.entries.forEach { mode ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { viewModel.selectImportMode(mode) }
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = state.importMode == mode,
                                        onClick = { viewModel.selectImportMode(mode) },
                                        colors = RadioButtonDefaults.colors(
                                            selectedColor = glassColors.accent,
                                            unselectedColor = glassColors.textTertiary
                                        )
                                    )
                                    Column {
                                        Text(
                                            text = mode.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = glassColors.textPrimary
                                        )
                                        Text(
                                            text = mode.description,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = glassColors.textSecondary
                                        )
                                    }
                                }
                            }

                            LiquidGlassDivider(modifier = Modifier.padding(vertical = 6.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "学期起始日期（第一周周一）",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = glassColors.textPrimary
                                    )
                                    Text(
                                        text = state.confirmedStartDateIso.ifBlank { "未设置" },
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = glassColors.accent
                                    )
                                }
                                LiquidGlassChip(
                                    text = "修改日期",
                                    leadingIcon = Icons.Rounded.CalendarMonth,
                                    selected = true,
                                    onClick = {
                                        val parsed = DateTimeUtils.parseDate(state.confirmedStartDateIso)
                                            ?: LocalDate.now()
                                        DatePickerDialog(
                                            context,
                                            { _, year, month, day ->
                                                val picked = LocalDate.of(year, month + 1, day)
                                                viewModel.setConfirmedStartDate(DateTimeUtils.formatDate(picked))
                                            },
                                            parsed.year,
                                            parsed.monthValue - 1,
                                            parsed.dayOfMonth
                                        ).show()
                                    }
                                )
                            }

                            if (preview.detectedStartDateIso != null &&
                                preview.detectedStartDateIso != state.confirmedStartDateIso
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "官方校历开学日：${preview.detectedStartDateIso}（已保留你的手动设置）",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = glassColors.textSecondary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    LiquidGlassChip(
                                        text = "采用官方",
                                        onClick = {
                                            viewModel.setConfirmedStartDate(
                                                preview.detectedStartDateIso,
                                                adoptedOfficial = true
                                            )
                                        }
                                    )
                                }
                            }

                            if (state.isNewSemesterTarget) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable {
                                            viewModel.setNewSemesterAsReminder(!state.setNewSemesterAsReminder)
                                        },
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = state.setNewSemesterAsReminder,
                                        onCheckedChange = { viewModel.setNewSemesterAsReminder(it) },
                                        colors = CheckboxDefaults.colors(checkedColor = glassColors.accent)
                                    )
                                    Text(
                                        text = "将新建学期设为当前提醒与今日日程学期",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = glassColors.textPrimary
                                    )
                                }
                            }

                            if (preview.detectedSemesterName != null) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable {
                                            viewModel.setApplyDetectedSemesterMeta(!state.applyDetectedSemesterMeta)
                                        },
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = state.applyDetectedSemesterMeta,
                                        onCheckedChange = { viewModel.setApplyDetectedSemesterMeta(it) },
                                        colors = CheckboxDefaults.colors(checkedColor = glassColors.accent)
                                    )
                                    Text(
                                        text = "同步更新当前学期名称与总周数（${preview.detectedSemesterName}）",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = glassColors.textSecondary
                                    )
                                }
                            }

                            if (preview.detectedTimeSlots.isNotEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable {
                                            viewModel.setApplyDetectedTimeSlots(!state.applyDetectedTimeSlots)
                                        },
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = state.applyDetectedTimeSlots,
                                        onCheckedChange = { viewModel.setApplyDetectedTimeSlots(it) },
                                        colors = CheckboxDefaults.colors(checkedColor = glassColors.accent)
                                    )
                                    Column {
                                        Text(
                                            text = "同步更新作息时间表（官方 ${preview.detectedTimeSlots.size} 节）",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = glassColors.textSecondary
                                        )
                                        if (state.userCustomizedTimeSlots && !state.applyDetectedTimeSlots) {
                                            Text(
                                                text = "检测到你已自定义作息，默认不覆盖",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = glassColors.accent
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                item(key = "preview-title") {
                    Text(
                        text = "课程预览列表 (${preview.candidates.size})",
                        style = MaterialTheme.typography.titleSmall,
                        color = glassColors.textPrimary,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                }

                items(preview.candidates) { item ->
                    CandidatePreviewGlassRow(item)
                }
            }

            // Floating Frosted Bottom Confirmation Bar
            LiquidGlassSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                shape = RoundedCornerShape(24.dp),
                style = GlassSurfaceStyle.ELEVATED,
                elevation = 12.dp,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    LiquidGlassButton(
                        text = "取消",
                        primary = false,
                        onClick = { viewModel.cancelPreview() },
                        modifier = Modifier.weight(1f)
                    )
                    val needsRemovedChoice = state.importMode == ImportMode.REPLACE_IMPORTED_KEEP_MANUAL &&
                        state.confirmationDecision?.allowDestructiveDelete == true &&
                        state.confirmationDecision?.hasRemovedOverrideConflicts == true &&
                        state.removedConflictPolicy == RemovedCourseConflictPolicy.UNDECIDED
                    val canConfirm = (preview.candidates.isNotEmpty() || state.isNewSemesterTarget) && !needsRemovedChoice
                    LiquidGlassButton(
                        text = when {
                            needsRemovedChoice -> "请先选择取消课程处理方式"
                            state.isNewSemesterTarget && preview.candidates.isEmpty() -> "新建空学期"
                            else -> "确认导入 (${preview.candidates.size})"
                        },
                        primary = true,
                        enabled = canConfirm,
                        onClick = { viewModel.confirmImport(onSuccess = onImportCompleted) },
                        modifier = Modifier.weight(1.5f)
                    )
                }
            }
        }
    }
}

@Composable
private fun CandidatePreviewGlassRow(candidate: ImportCourseCandidate) {
    val glassColors = LocalLiquidGlassColors.current
    LiquidGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        style = GlassSurfaceStyle.CARD,
        elevation = 3.dp,
        contentPadding = PaddingValues(13.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = candidate.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = glassColors.textPrimary,
                    modifier = Modifier.weight(1f)
                )
                if (candidate.isDuplicate) {
                    LiquidGlassBadge(
                        text = "已存在",
                        tint = glassColors.accentSecondary
                    )
                }
            }
            Text(
                text = "${DateTimeUtils.dayOfWeekShortLabel(candidate.dayOfWeek)} 第 ${candidate.startSection}-${candidate.endSection} 节 · ${WeekMaskUtils.format(candidate.weekMask)}",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = glassColors.accent
            )
            val detail = listOfNotNull(
                candidate.teacher.takeIf { it.isNotBlank() }?.let { "教师：$it" },
                candidate.location.takeIf { it.isNotBlank() }?.let { "地点：$it" }
            ).joinToString("  ·  ")
            if (detail.isNotEmpty()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = glassColors.textSecondary
                )
            }
        }
    }
}
