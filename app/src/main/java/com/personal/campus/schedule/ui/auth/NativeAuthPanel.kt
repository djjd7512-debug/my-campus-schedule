package com.personal.campus.schedule.ui.auth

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PersonOutline
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.personal.campus.schedule.data.auth.NativeAuthStage
import com.personal.campus.schedule.ui.components.GlassSurfaceStyle
import com.personal.campus.schedule.ui.components.LiquidGlassButton
import com.personal.campus.schedule.ui.components.LiquidGlassChip
import com.personal.campus.schedule.ui.components.LiquidGlassCircleButton
import com.personal.campus.schedule.ui.components.LiquidGlassDivider
import com.personal.campus.schedule.ui.components.LiquidGlassSurface
import com.personal.campus.schedule.ui.theme.LocalLiquidGlassColors

/**
 * Original Liquid Glass native SMS authentication & fast-sync surface for V1.4.0.
 *
 * Design & privacy guarantees:
 * - Full Light & Dark mode parity with the app's neutral smoky-grey / milky-white glass system
 * - Opt-in "记住账号" checkbox (default OFF); NEVER stores password or SMS code
 * - Clearly distinguishes local session clearing ("清除本地登录会话") from school server logout
 * - Keeps official WebView login & local Excel import permanently accessible as fallbacks
 */
@Composable
fun NativeAuthPanel(
    stage: NativeAuthStage,
    syncStatusTitle: String,
    syncStatusDetail: String,
    accountInput: String,
    onAccountChange: (String) -> Unit,
    smsCodeInput: String,
    onSmsCodeChange: (String) -> Unit,
    rememberAccount: Boolean,
    onRememberAccountChange: (Boolean) -> Unit,
    cooldownRemainingSeconds: Int,
    isExecutionKeyReady: Boolean,
    feedbackMessage: String?,
    isErrorFeedback: Boolean,
    onSendSmsCode: () -> Unit,
    onSubmitLogin: () -> Unit,
    onRetryConnect: () -> Unit,
    onSwitchToOfficialWebView: () -> Unit,
    onSwitchToLocalExcel: () -> Unit,
    onClearLocalSession: () -> Unit,
    onOpenDiagLog: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val glassColors = LocalLiquidGlassColors.current
    val isFullScreenBusy = stage in setOf(
        NativeAuthStage.CHECKING_EXISTING_SESSION,
        NativeAuthStage.PREPARING_AUTH,
        NativeAuthStage.COMPLETING_GATEWAY_HANDOFF,
        NativeAuthStage.SYNCING_SCHEDULE
    )
    val isSending = stage == NativeAuthStage.SENDING_CODE
    val isSubmitting = stage == NativeAuthStage.SUBMITTING_LOGIN

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
    ) {
        // Liquid Glass Header Bar
        LiquidGlassSurface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            shape = RoundedCornerShape(22.dp),
            style = GlassSurfaceStyle.ELEVATED,
            elevation = 8.dp,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LiquidGlassCircleButton(
                    icon = Icons.Rounded.Close,
                    contentDescription = "关闭",
                    size = 34.dp,
                    iconSize = 18.dp,
                    onClick = onClose
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "长沙工业学院教务同步",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = glassColors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = null,
                            tint = glassColors.liveStatus,
                            modifier = Modifier.size(11.dp)
                        )
                        Text(
                            text = "原生身份认证 · L1 极速同步",
                            style = MaterialTheme.typography.labelSmall,
                            color = glassColors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                LiquidGlassChip(
                    text = "网页登录",
                    onClick = onSwitchToOfficialWebView
                )
                LiquidGlassCircleButton(
                    icon = Icons.Rounded.BugReport,
                    contentDescription = "脱敏诊断日志",
                    size = 34.dp,
                    iconSize = 17.dp,
                    onClick = onOpenDiagLog
                )
            }
        }

        if (isFullScreenBusy) {
            // Centered Liquid Glass progress state (existing session reuse / gateway handoff / L1 sync)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.Center
            ) {
                LiquidGlassSurface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(28.dp),
                    style = GlassSurfaceStyle.ELEVATED,
                    elevation = 12.dp,
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 28.dp)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        CircularProgressIndicator(
                            color = glassColors.accent,
                            strokeWidth = 2.8.dp,
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = syncStatusTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = glassColors.textPrimary
                        )
                        Text(
                            text = syncStatusDetail,
                            style = MaterialTheme.typography.bodySmall,
                            color = glassColors.textSecondary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            LiquidGlassButton(
                                text = "官方网页登录",
                                icon = Icons.Rounded.Language,
                                primary = false,
                                height = 38.dp,
                                onClick = onSwitchToOfficialWebView
                            )
                            LiquidGlassButton(
                                text = "本地 Excel",
                                icon = Icons.Rounded.FileUpload,
                                primary = false,
                                height = 38.dp,
                                onClick = onSwitchToLocalExcel
                            )
                        }
                    }
                }
            }
        } else {
            // Native Liquid Glass SMS Login Form
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 1. School identity & auth overview card
                LiquidGlassSurface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    style = GlassSurfaceStyle.TINTED_ACCENT,
                    elevation = 4.dp,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "长沙工业学院 · 统一身份认证",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = glassColors.textPrimary
                        )
                        Text(
                            text = "通过学校官方短信验证码完成认证，成功后将自动完成网关跳转并极速同步个人课表、开学日期与作息时间。",
                            style = MaterialTheme.typography.bodySmall,
                            color = glassColors.textSecondary
                        )
                    }
                }

                // 2. Feedback / error / cooldown notice banner
                if (!feedbackMessage.isNullOrBlank()) {
                    LiquidGlassSurface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        style = if (isErrorFeedback) GlassSurfaceStyle.ERROR_SOFT else GlassSurfaceStyle.CARD,
                        elevation = 2.dp,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = if (isErrorFeedback) Icons.Rounded.ErrorOutline else Icons.Rounded.CheckCircleOutline,
                                contentDescription = null,
                                tint = if (isErrorFeedback) glassColors.error else glassColors.liveStatus,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = feedbackMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isErrorFeedback) glassColors.error else glassColors.textPrimary,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                // 3. Main SMS login input card
                LiquidGlassSurface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                    style = GlassSurfaceStyle.ELEVATED,
                    elevation = 10.dp,
                    contentPadding = PaddingValues(18.dp)
                ) {
                    val fieldColors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = glassColors.accent,
                        unfocusedBorderColor = glassColors.divider,
                        focusedLabelColor = glassColors.accent,
                        unfocusedLabelColor = glassColors.textSecondary,
                        focusedTextColor = glassColors.textPrimary,
                        unfocusedTextColor = glassColors.textPrimary,
                        cursorColor = glassColors.accent
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(
                            value = accountInput,
                            onValueChange = { raw ->
                                onAccountChange(raw.filter { it.isDigit() }.take(12))
                            },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !isSubmitting,
                            singleLine = true,
                            label = { Text("学号或手机号") },
                            placeholder = { Text("12 位学号或 11 位手机号") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.PersonOutline,
                                    contentDescription = null,
                                    tint = glassColors.textSecondary
                                )
                            },
                            trailingIcon = {
                                if (accountInput.isNotEmpty() && !isSubmitting) {
                                    IconButton(onClick = { onAccountChange("") }) {
                                        Icon(
                                            imageVector = Icons.Rounded.Clear,
                                            contentDescription = "清空账号",
                                            tint = glassColors.textSecondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Next
                            ),
                            shape = RoundedCornerShape(16.dp),
                            colors = fieldColors
                        )

                        // SMS verification code + Get Code button row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedTextField(
                                value = smsCodeInput,
                                onValueChange = { raw ->
                                    onSmsCodeChange(raw.filter { it.isDigit() }.take(6))
                                },
                                modifier = Modifier.weight(1f),
                                enabled = !isSubmitting,
                                singleLine = true,
                                label = { Text("短信验证码") },
                                placeholder = { Text("6 位数字") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Sms,
                                        contentDescription = null,
                                        tint = glassColors.textSecondary
                                    )
                                },
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Number,
                                    imeAction = ImeAction.Done
                                ),
                                keyboardActions = KeyboardActions(
                                    onDone = {
                                        if (!isSubmitting && isExecutionKeyReady) onSubmitLogin()
                                    }
                                ),
                                shape = RoundedCornerShape(16.dp),
                                colors = fieldColors
                            )

                            val sendBtnText = when {
                                isSending -> "发送中…"
                                cooldownRemainingSeconds > 0 -> "${cooldownRemainingSeconds}s"
                                else -> "获取验证码"
                            }
                            LiquidGlassButton(
                                text = sendBtnText,
                                primary = false,
                                enabled = !isSending && !isSubmitting && cooldownRemainingSeconds == 0 && isExecutionKeyReady,
                                height = 52.dp,
                                onClick = onSendSmsCode
                            )
                        }

                        // Opt-in Remember Account checkbox (default OFF; NEVER saves password/SMS code)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(enabled = !isSubmitting) {
                                    onRememberAccountChange(!rememberAccount)
                                }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = rememberAccount,
                                onCheckedChange = { if (!isSubmitting) onRememberAccountChange(it) },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = glassColors.accent,
                                    uncheckedColor = glassColors.textSecondary
                                )
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "记住账号（仅学号/手机号，不保存密码和验证码）",
                                style = MaterialTheme.typography.bodySmall,
                                color = glassColors.textSecondary
                            )
                        }

                        // Primary CTA: Login & Sync Schedule (or Retry Connect when auth token not yet loaded)
                        if (!isExecutionKeyReady && !isSubmitting && !isSending) {
                            LiquidGlassButton(
                                text = "重新连接学校认证服务",
                                primary = true,
                                height = 48.dp,
                                onClick = onRetryConnect,
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            LiquidGlassButton(
                                text = if (isSubmitting) "正在认证并同步课表…" else "登录并同步课表",
                                primary = true,
                                enabled = !isSubmitting && !isSending && isExecutionKeyReady &&
                                    accountInput.isNotBlank() && smsCodeInput.length == 6,
                                height = 48.dp,
                                onClick = onSubmitLogin,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }

                // 4. Fallback & local session management card
                LiquidGlassSurface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    style = GlassSurfaceStyle.CARD,
                    elevation = 4.dp,
                    contentPadding = PaddingValues(16.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "备用登录与会话管理",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = glassColors.textPrimary
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            LiquidGlassButton(
                                text = "官方网页登录",
                                icon = Icons.Rounded.Language,
                                primary = false,
                                height = 42.dp,
                                onClick = onSwitchToOfficialWebView,
                                modifier = Modifier.weight(1f)
                            )
                            LiquidGlassButton(
                                text = "本地 Excel",
                                icon = Icons.Rounded.FileUpload,
                                primary = false,
                                height = 42.dp,
                                onClick = onSwitchToLocalExcel,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        LiquidGlassDivider()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "清除本地登录会话",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = glassColors.textPrimary
                                )
                                Text(
                                    text = "仅清除本机 Cookie，不影响本地课表；如需退出学校服务端请前往官方网页",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = glassColors.textSecondary
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            LiquidGlassButton(
                                text = "清除",
                                icon = Icons.Rounded.DeleteSweep,
                                primary = false,
                                height = 36.dp,
                                onClick = onClearLocalSession
                            )
                        }
                    }
                }

                // 5. Privacy & security notice footer
                LiquidGlassSurface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    style = GlassSurfaceStyle.CARD,
                    elevation = 0.dp,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = glassColors.textSecondary,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(15.dp)
                        )
                        Text(
                            text = "隐私与安全说明：认证请求仅通过 HTTPS 直连学校官方域名（auth.ccsut.cn / zts.ccsut.cn / tls.ccsut.cn），绝不保存明文密码与短信验证码；如遇滑块或人机验证将自动切换官方网页由您本人完成，不绕过任何安全验证。",
                            style = MaterialTheme.typography.labelSmall,
                            color = glassColors.textSecondary
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}
