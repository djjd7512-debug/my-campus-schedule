package com.personal.campus.schedule.ui.update

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.personal.campus.schedule.data.update.AppUpdateUiState
import com.personal.campus.schedule.data.update.GitHubReleaseInfo
import com.personal.campus.schedule.data.update.InstallLaunchStatus
import com.personal.campus.schedule.data.update.UpdatePhase
import com.personal.campus.schedule.data.update.formatByteSize
import com.personal.campus.schedule.ui.components.GlassSurfaceStyle
import com.personal.campus.schedule.ui.components.LiquidGlassBadge
import com.personal.campus.schedule.ui.components.LiquidGlassButton
import com.personal.campus.schedule.ui.components.LiquidGlassChip
import com.personal.campus.schedule.ui.components.LiquidGlassDialog
import com.personal.campus.schedule.ui.components.LiquidGlassSurface
import com.personal.campus.schedule.ui.theme.LocalLiquidGlassColors

/**
 * Liquid Glass update dialog presenting version diff, release notes, APK size,
 * live download progress, integrity/signature verification status, and explicit
 * user-confirmed installation actions (Update Now / Later / Skip Version).
 */
@Composable
fun AppUpdateDialog(
    state: AppUpdateUiState,
    release: GitHubReleaseInfo,
    onStartDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onLaunchInstall: (Context) -> InstallLaunchStatus,
    onOpenUnknownSourcesSettings: (Context) -> Unit,
    onLater: () -> Unit,
    onSkipVersion: () -> Unit
) {
    val context = LocalContext.current
    val glassColors = LocalLiquidGlassColors.current
    val isBusy = state.phase == UpdatePhase.DOWNLOADING || state.phase == UpdatePhase.VERIFYING

    LiquidGlassDialog(
        onDismissRequest = {
            if (!isBusy) onLater()
        },
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.NewReleases,
                        contentDescription = null,
                        tint = glassColors.accent,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = "发现新版本",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = glassColors.textPrimary
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    LiquidGlassBadge(
                        text = release.tagName,
                        tint = glassColors.accent
                    )
                }
                Text(
                    text = "当前 v${state.currentVersionName} → 最新 v${release.versionName} · ${release.formattedSize}" +
                        if (release.publishedDateOnly.isNotBlank()) " · ${release.publishedDateOnly}" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = glassColors.textSecondary
                )
                state.activeRouteLabel?.takeIf { it.isNotBlank() }?.let { routeLabel ->
                    Text(
                        text = "当前线路：$routeLabel",
                        style = MaterialTheme.typography.labelSmall,
                        color = glassColors.accent
                    )
                }
            }
        },
        content = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Recessed Liquid Glass Changelog Card
                LiquidGlassSurface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    style = GlassSurfaceStyle.CARD,
                    elevation = 0.dp,
                    contentPadding = PaddingValues(12.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 64.dp, max = 210.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = release.releaseTitle,
                            style = MaterialTheme.typography.labelLarge,
                            color = glassColors.textPrimary
                        )
                        Text(
                            text = release.changelog.trim().ifBlank { "包含稳定性与体验优化，建议更新。" },
                            style = MaterialTheme.typography.bodySmall,
                            color = glassColors.textSecondary
                        )
                    }
                }

                // Live Download Progress / Integrity Verification / Ready / Error Card
                when (state.phase) {
                    UpdatePhase.DOWNLOADING -> {
                        LiquidGlassSurface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            style = GlassSurfaceStyle.TINTED_ACCENT,
                            elevation = 0.dp,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    val pct = (state.downloadProgress * 100f).toInt().coerceIn(0, 100)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (state.totalBytes > 0L) {
                                                "下载中 ${formatByteSize(state.downloadedBytes)} / ${formatByteSize(state.totalBytes)} ($pct%)"
                                            } else {
                                                "下载中 ${formatByteSize(state.downloadedBytes)}"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = glassColors.textPrimary
                                        )
                                        state.statusMessage?.takeIf { it.isNotBlank() }?.let { msg ->
                                            Text(
                                                text = msg,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = glassColors.textSecondary
                                            )
                                        }
                                    }
                                    LiquidGlassChip(
                                        text = "取消",
                                        leadingIcon = Icons.Rounded.Close,
                                        onClick = onCancelDownload
                                    )
                                }
                                if (state.totalBytes > 0L) {
                                    LinearProgressIndicator(
                                        progress = { state.downloadProgress },
                                        color = glassColors.accent,
                                        trackColor = glassColors.divider,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(5.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                    )
                                } else {
                                    LinearProgressIndicator(
                                        color = glassColors.accent,
                                        trackColor = glassColors.divider,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(5.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                    )
                                }
                            }
                        }
                    }

                    UpdatePhase.VERIFYING -> {
                        LiquidGlassSurface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            style = GlassSurfaceStyle.TINTED_ACCENT,
                            elevation = 0.dp,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "正在校验 APK 完整性、包名、版本号与数字签名…",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = glassColors.textPrimary
                                )
                                LinearProgressIndicator(
                                    color = glassColors.accent,
                                    trackColor = glassColors.divider,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                )
                            }
                        }
                    }

                    UpdatePhase.READY_TO_INSTALL -> {
                        LiquidGlassSurface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            style = GlassSurfaceStyle.TINTED_ACCENT,
                            elevation = 0.dp,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = glassColors.liveStatus,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "安全校验已通过（包名、版本号与签名一致）",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = glassColors.textPrimary
                                    )
                                    Text(
                                        text = if (state.requiresInstallPermission) {
                                            "首次应用内安装需授予“安装未知应用”权限，覆盖安装将完整保留课表、日历映射与个人设置。"
                                        } else {
                                            "点击下方按钮唤起系统安装器并由您确认安装，覆盖升级不会丢失本地课表与设置。"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = glassColors.textSecondary
                                    )
                                }
                            }
                        }
                    }

                    UpdatePhase.ERROR -> {
                        state.errorMessage?.let { err ->
                            LiquidGlassSurface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                style = GlassSurfaceStyle.ERROR_SOFT,
                                elevation = 0.dp,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ErrorOutline,
                                        contentDescription = null,
                                        tint = glassColors.error,
                                        modifier = Modifier.size(17.dp)
                                    )
                                    Text(
                                        text = err,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = glassColors.error
                                    )
                                }
                            }
                        }
                    }

                    else -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Security,
                                contentDescription = null,
                                tint = glassColors.textSecondary,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "多源容错下载后将自动校验包名、版本号、SHA-256 与本机数字签名，安装须经您确认",
                                style = MaterialTheme.typography.labelSmall,
                                color = glassColors.textSecondary
                            )
                        }
                    }
                }
            }
        },
        actions = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Primary Action
                when {
                    state.phase == UpdatePhase.READY_TO_INSTALL && state.requiresInstallPermission -> {
                        LiquidGlassButton(
                            text = "去授权安装未知应用",
                            icon = Icons.Rounded.InstallMobile,
                            primary = true,
                            height = 42.dp,
                            onClick = { onOpenUnknownSourcesSettings(context) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    state.phase == UpdatePhase.READY_TO_INSTALL -> {
                        LiquidGlassButton(
                            text = "立即安装（需确认）",
                            icon = Icons.Rounded.InstallMobile,
                            primary = true,
                            height = 42.dp,
                            onClick = {
                                val status = onLaunchInstall(context)
                                if (status == InstallLaunchStatus.NEEDS_UNKNOWN_SOURCES_PERMISSION) {
                                    onOpenUnknownSourcesSettings(context)
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    state.phase == UpdatePhase.DOWNLOADING -> {
                        LiquidGlassButton(
                            text = "正在下载安装包…",
                            primary = true,
                            enabled = false,
                            height = 42.dp,
                            onClick = {},
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    state.phase == UpdatePhase.VERIFYING -> {
                        LiquidGlassButton(
                            text = "正在安全校验…",
                            primary = true,
                            enabled = false,
                            height = 42.dp,
                            onClick = {},
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    else -> {
                        LiquidGlassButton(
                            text = if (state.phase == UpdatePhase.ERROR) "重新下载更新" else "立即更新",
                            icon = Icons.Rounded.CloudDownload,
                            primary = true,
                            height = 42.dp,
                            onClick = onStartDownload,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                // Secondary Row: Later & Skip This Version
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        enabled = !isBusy,
                        onClick = onSkipVersion
                    ) {
                        Text(
                            text = "跳过此版本",
                            style = MaterialTheme.typography.labelMedium,
                            color = glassColors.textSecondary
                        )
                    }
                    TextButton(
                        enabled = !isBusy,
                        onClick = onLater
                    ) {
                        Text(
                            text = "稍后更新",
                            style = MaterialTheme.typography.labelMedium,
                            color = glassColors.textPrimary
                        )
                    }
                }
            }
        }
    )
}
