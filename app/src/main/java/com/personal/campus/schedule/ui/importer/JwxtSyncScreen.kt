package com.personal.campus.schedule.ui.importer

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.personal.campus.schedule.BuildConfig
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personal.campus.schedule.data.auth.AccountValidationResult
import com.personal.campus.schedule.data.auth.AuthPresentationMode
import com.personal.campus.schedule.data.auth.CasPageInspectionOutcome
import com.personal.campus.schedule.data.auth.NativeAuthScripts
import com.personal.campus.schedule.data.auth.NativeAuthStage
import com.personal.campus.schedule.data.auth.NativeAuthStateMachine
import com.personal.campus.schedule.data.auth.SendCodeOutcome
import com.personal.campus.schedule.data.auth.SmsCodeValidationResult
import com.personal.campus.schedule.data.importer.JwxtApiSyncScripts
import com.personal.campus.schedule.data.importer.JwxtAutoSyncScripts
import com.personal.campus.schedule.data.importer.JwxtExcelDownloader
import com.personal.campus.schedule.data.importer.JwxtOnlineImportConfig
import com.personal.campus.schedule.data.importer.JwxtPageCategory
import com.personal.campus.schedule.data.importer.JwxtSyncStateMachine
import com.personal.campus.schedule.data.importer.L1FailureAction
import com.personal.campus.schedule.data.importer.PostAuthProbeAction
import com.personal.campus.schedule.data.importer.SyncStage
import com.personal.campus.schedule.ui.auth.NativeAuthPanel
import com.personal.campus.schedule.ui.components.GlassSurfaceStyle
import com.personal.campus.schedule.ui.components.LiquidGlassBackdrop
import com.personal.campus.schedule.ui.components.LiquidGlassButton
import com.personal.campus.schedule.ui.components.LiquidGlassChip
import com.personal.campus.schedule.ui.components.LiquidGlassCircleButton
import com.personal.campus.schedule.ui.components.LiquidGlassDivider
import com.personal.campus.schedule.ui.components.LiquidGlassSurface
import com.personal.campus.schedule.ui.schedule.GlassSheetHandle
import com.personal.campus.schedule.ui.theme.LocalLiquidGlassColors
import kotlinx.coroutines.delay

private const val DESKTOP_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

/**
 * Produces a standard Android Chrome Mobile User-Agent from the device's real WebView UA
 * by removing the `; wv` and `Version/x.x` markers that cause some campus SSO SPAs to
 * enter broken embedded-webview branches.
 */
internal fun buildStandardMobileUserAgent(defaultUa: String): String {
    return defaultUa
        .replace("; wv)", ")")
        .replace(Regex("""\s*Version/\d+(?:\.\d+)*\s*"""), " ")
        .replace(Regex("""\s{2,}"""), " ")
        .trim()
}

/**
 * Strictly scoped bridge with Kotlin-side origin, stage, and monotonic request-ID guards:
 * - Auth callbacks accepted ONLY on verified `https://auth.ccsut.cn` in `NATIVE_GLASS` mode
 * - JWXT sync callbacks accepted ONLY on verified `https://tls.ccsut.cn`
 */
private class JwxtSyncBridge(
    private val mainHandler: Handler,
    private val onAuthPageInspected: (requestId: Int, hasVisibleChallenge: Boolean, executionKey: String, bodySnippet: String, wasAfterSubmit: Boolean) -> Unit,
    private val onSendSmsResult: (requestId: Int, httpStatus: Int, retryAfterSec: Int, snippet: String, kind: String) -> Unit,
    private val onLoginSubmitDispatched: (requestId: Int, ok: Boolean, reason: String) -> Unit,
    private val onSessionProbeResult: (probeToken: Int, httpStatus: Int, retZero: Boolean) -> Unit,
    private val onL1SyncSuccess: (runId: Int, xnxq: String, zclistJson: String, kbJson: String, usedPath: String) -> Unit,
    private val onL1SyncFailure: (runId: Int, kind: String, httpStatus: Int, finalUrl: String, snippet: String) -> Unit,
    private val onCalendarMetaEnriched: (runId: Int, xnxq: String, zclistJson: String) -> Unit,
    private val onScheduleLocated: (runId: Int, outcome: String, diag: String) -> Unit,
    private val onScheduleReady: (runId: Int, ready: Boolean, diag: String) -> Unit,
    private val onExportStep: (runId: Int, step: String, diag: String) -> Unit,
    private val onBinaryExportReady: (dataUrl: String, fileName: String, originTag: String) -> Unit,
    private val onBinaryExportFailed: (reason: String, fallbackHint: String) -> Unit,
    private val onRenderDiagReport: (summary: String) -> Unit
) {
    @JavascriptInterface
    fun reportAuthPageInspected(
        requestId: Int,
        hasVisibleChallenge: Boolean,
        executionKey: String,
        bodySnippet: String,
        wasAfterSubmit: Boolean
    ) {
        mainHandler.post {
            onAuthPageInspected(requestId, hasVisibleChallenge, executionKey, bodySnippet, wasAfterSubmit)
        }
    }

    @JavascriptInterface
    fun reportSendSmsResult(
        requestId: Int,
        httpStatus: Int,
        retryAfterSec: Int,
        snippet: String,
        kind: String
    ) {
        mainHandler.post {
            onSendSmsResult(requestId, httpStatus, retryAfterSec, snippet, kind)
        }
    }

    @JavascriptInterface
    fun reportLoginSubmitDispatched(requestId: Int, ok: Boolean, reason: String) {
        mainHandler.post {
            onLoginSubmitDispatched(requestId, ok, reason)
        }
    }

    @JavascriptInterface
    fun reportSessionProbe(probeToken: Int, httpStatus: Int, retZero: Boolean) {
        mainHandler.post { onSessionProbeResult(probeToken, httpStatus, retZero) }
    }

    @JavascriptInterface
    fun reportL1SyncSuccess(runId: Int, xnxq: String, zclistJson: String, kbJson: String, usedPath: String) {
        mainHandler.post { onL1SyncSuccess(runId, xnxq, zclistJson, kbJson, usedPath) }
    }

    @JavascriptInterface
    fun reportL1SyncFailure(runId: Int, kind: String, httpStatus: Int, finalUrl: String, snippet: String) {
        mainHandler.post { onL1SyncFailure(runId, kind, httpStatus, finalUrl, snippet) }
    }

    @JavascriptInterface
    fun reportCalendarMetaEnriched(runId: Int, xnxq: String, zclistJson: String) {
        mainHandler.post { onCalendarMetaEnriched(runId, xnxq, zclistJson) }
    }

    @JavascriptInterface
    fun reportScheduleLocated(runId: Int, outcome: String, diag: String) {
        mainHandler.post { onScheduleLocated(runId, outcome, diag) }
    }

    @JavascriptInterface
    fun reportScheduleReady(runId: Int, ready: Boolean, diag: String) {
        mainHandler.post { onScheduleReady(runId, ready, diag) }
    }

    @JavascriptInterface
    fun reportExportStep(runId: Int, step: String, diag: String) {
        mainHandler.post { onExportStep(runId, step, diag) }
    }

    @JavascriptInterface
    fun reportBinaryExport(dataUrl: String, fileName: String, originTag: String) {
        mainHandler.post { onBinaryExportReady(dataUrl, fileName, originTag) }
    }

    @JavascriptInterface
    fun reportBinaryExportError(reason: String, fallbackHint: String) {
        mainHandler.post { onBinaryExportFailed(reason, fallbackHint) }
    }

    @JavascriptInterface
    fun reportRenderDiag(summary: String) {
        mainHandler.post { onRenderDiagReport(summary) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JwxtSyncScreen(
    viewModel: ImportViewModel,
    onClose: () -> Unit,
    onSwitchToLocalExcel: () -> Unit,
    onPreviewReady: () -> Unit,
    onAutoSyncFinished: (summaryMessage: String) -> Unit
) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var currentUrl by remember { mutableStateOf(JwxtOnlineImportConfig.JWXT_ADMIN_URL) }
    var canGoBack by remember { mutableStateOf(false) }
    var pageProgress by remember { mutableIntStateOf(0) }
    var desktopMode by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showDiagSheet by remember { mutableStateOf(false) }
    var copiedNotice by remember { mutableStateOf(false) }

    var stage by remember { mutableStateOf(SyncStage.CHECKING_SESSION) }
    var statusBanner by remember { mutableStateOf<String?>(null) }
    var sslErrorMessage by remember { mutableStateOf<String?>(null) }
    var exportSubstepText by remember { mutableStateOf<String?>(null) }

    // V1.4.0 Native Liquid Glass SMS Auth state (SMS code is strictly transient, never persisted)
    var presentationMode by remember { mutableStateOf(AuthPresentationMode.NATIVE_GLASS) }
    var nativeAuthStage by remember { mutableStateOf(NativeAuthStage.CHECKING_EXISTING_SESSION) }
    var accountInput by remember { mutableStateOf("") }
    var accountPrefilledOnce by remember { mutableStateOf(false) }
    var smsCodeInput by remember { mutableStateOf("") }
    var casExecutionKey by remember { mutableStateOf("") }
    var nativeFeedback by remember { mutableStateOf<String?>(null) }
    var nativeFeedbackIsError by remember { mutableStateOf(false) }
    var cooldownRemainingSeconds by remember { mutableIntStateOf(0) }
    var authInspectRequestId by remember { mutableIntStateOf(0) }
    var sendSmsRequestId by remember { mutableIntStateOf(0) }
    var loginSubmitRequestId by remember { mutableIntStateOf(0) }

    // Guard counters & cancellation token for event-driven automatic sync + V1.2.1 P0 first-login recovery
    var portalAutoHopCount by remember { mutableIntStateOf(0) }
    var gatewayPostAuthHopCount by remember { mutableIntStateOf(0) }
    var totalAutoRedirects by remember { mutableIntStateOf(0) }
    var hasVisitedAuthLogin by remember { mutableStateOf(false) }
    var activeProbeToken by remember { mutableIntStateOf(0) }
    var sessionProbeRetryCount by remember { mutableIntStateOf(0) }
    var postAuthAdminReloadCount by remember { mutableIntStateOf(0) }
    var sessionVerified by remember { mutableStateOf(false) }
    var syncRunId by remember { mutableIntStateOf(0) }
    var l1AllowAutoDegrade by remember { mutableStateOf(true) }
    var locateScheduleAttempts by remember { mutableIntStateOf(0) }
    var directScheduleNavAttempted by remember { mutableStateOf(false) }
    var clickedPrintOnSchedulePage by remember { mutableStateOf(false) }
    var exportOriginUrl by remember { mutableStateOf<String?>(null) }
    var printSubpageExportAttempted by remember { mutableStateOf(false) }
    var exportDownloadPending by remember { mutableStateOf(false) }
    var downloadInFlight by remember { mutableStateOf(false) }
    var lastDownloadAcceptedAtMs by remember { mutableStateOf(0L) }
    var lastDownloadFingerprint by remember { mutableStateOf<String?>(null) }
    var autoSyncEnabled by remember { mutableStateOf(true) }
    val popupWebViews = remember { mutableListOf<WebView>() }
    val pendingTimers = remember { mutableListOf<Runnable>() }

    fun cancelPendingPostAuthTimers() {
        pendingTimers.forEach { mainHandler.removeCallbacks(it) }
        pendingTimers.clear()
    }

    fun scheduleManagedTimer(delayMs: Long, action: () -> Unit) {
        lateinit var runnable: Runnable
        runnable = Runnable {
            pendingTimers.remove(runnable)
            action()
        }
        pendingTimers.add(runnable)
        mainHandler.postDelayed(runnable, delayMs)
    }

    fun flushCookiesQuietly() {
        runCatching { CookieManager.getInstance().flush() }
    }

    fun nextRunId(): Int {
        syncRunId += 1
        return syncRunId
    }

    fun cancelInPageAutomation(wv: WebView?) {
        val nextId = nextRunId()
        activeProbeToken += 1
        cancelPendingPostAuthTimers()
        exportDownloadPending = false
        exportSubstepText = null
        if (wv != null && JwxtSyncStateMachine.isTrustedJwxtOrigin(wv.url)) {
            wv.evaluateJavascript(
                JwxtAutoSyncScripts.buildCancelScript(nextId) + "\nwindow.__jwxtSyncRunId = $nextId;",
                null
            )
        }
    }

    fun enterManualAssist(reasonLog: String, banner: String) {
        cancelInPageAutomation(webViewRef)
        downloadInFlight = false
        autoSyncEnabled = false
        presentationMode = AuthPresentationMode.OFFICIAL_WEBVIEW
        stage = SyncStage.MANUAL_ASSIST
        statusBanner = banner
        viewModel.logDiag("FALLBACK", "降级至手动辅助模式：$reasonLog")
    }

    fun switchToOfficialWebView(reasonLog: String, banner: String, fallbackStage: NativeAuthStage) {
        smsCodeInput = ""
        authInspectRequestId += 1
        sendSmsRequestId += 1
        loginSubmitRequestId += 1
        nativeAuthStage = fallbackStage
        presentationMode = AuthPresentationMode.OFFICIAL_WEBVIEW
        statusBanner = banner
        viewModel.logDiag("AUTH", "切换至官方网页认证：$reasonLog")
    }

    // Opt-in remembered account prefill (ONLY if user previously checked "记住账号"; default OFF)
    LaunchedEffect(state.rememberAuthAccount, state.savedAuthAccount) {
        if (!accountPrefilledOnce && state.rememberAuthAccount && state.savedAuthAccount.isNotBlank() && accountInput.isBlank()) {
            accountInput = state.savedAuthAccount
            accountPrefilledOnce = true
        }
    }

    // Persistent SMS cooldown ticker (backed by DataStore; NEVER resets on screen rebuild or restart)
    LaunchedEffect(state.smsCooldownUntilEpochMs) {
        while (true) {
            val remaining = NativeAuthStateMachine.computeRemainingCooldownSeconds(
                cooldownUntilEpochMs = state.smsCooldownUntilEpochMs,
                nowEpochMs = System.currentTimeMillis()
            )
            cooldownRemainingSeconds = remaining
            if (remaining <= 0) break
            delay(500L)
        }
    }

    // Watchdog guards for native auth preparation & gateway handoff (never stalls forever)
    LaunchedEffect(presentationMode, nativeAuthStage, authInspectRequestId) {
        if (presentationMode != AuthPresentationMode.NATIVE_GLASS) return@LaunchedEffect
        when (nativeAuthStage) {
            NativeAuthStage.CHECKING_EXISTING_SESSION,
            NativeAuthStage.PREPARING_AUTH -> {
                delay(NativeAuthStateMachine.PREPARE_AUTH_TIMEOUT_MS)
                if (presentationMode == AuthPresentationMode.NATIVE_GLASS &&
                    (nativeAuthStage == NativeAuthStage.CHECKING_EXISTING_SESSION || nativeAuthStage == NativeAuthStage.PREPARING_AUTH) &&
                    state.preview == null && !state.isParsing
                ) {
                    switchToOfficialWebView(
                        reasonLog = "原生认证准备超时(${NativeAuthStateMachine.PREPARE_AUTH_TIMEOUT_MS}ms)",
                        banner = "认证页初始化较慢，已切换至官方网页登录，完成后将自动同步课表",
                        fallbackStage = NativeAuthStage.NATIVE_UNAVAILABLE_FALLBACK
                    )
                }
            }
            NativeAuthStage.COMPLETING_GATEWAY_HANDOFF -> {
                delay(20_000L)
                if (presentationMode == AuthPresentationMode.NATIVE_GLASS &&
                    nativeAuthStage == NativeAuthStage.COMPLETING_GATEWAY_HANDOFF &&
                    !sessionVerified && state.preview == null && !state.isParsing
                ) {
                    switchToOfficialWebView(
                        reasonLog = "认证后网关与教务衔接超限(20s)",
                        banner = "网关跳转耗时较长，已展示当前官方页面便于确认，登录态已保留",
                        fallbackStage = NativeAuthStage.NATIVE_UNAVAILABLE_FALLBACK
                    )
                }
            }
            else -> Unit
        }
    }

    val displayHost = remember(currentUrl) {
        JwxtOnlineImportConfig.extractDisplayHost(currentUrl).ifEmpty { "tls.ccsut.cn" }
    }
    val isOfficialHost = remember(displayHost) {
        JwxtOnlineImportConfig.isOfficialSchoolHost(displayHost)
    }

    // Navigate automatically when preview is ready or auto-commit completed
    LaunchedEffect(state.preview) {
        if (state.preview != null) {
            viewModel.logDiag("FLOW", "课表解析成功，进入预览确认页 (${state.preview?.candidates?.size} 条)")
            onPreviewReady()
        }
    }
    LaunchedEffect(state.autoSyncCompletedMessage) {
        val msg = state.autoSyncCompletedMessage
        if (!msg.isNullOrBlank()) {
            viewModel.consumeAutoSyncMessage()
            onAutoSyncFinished(msg)
        }
    }
    LaunchedEffect(state.errorMessage, state.requiresRelogin, state.isParsing) {
        if (!state.isParsing) {
            downloadInFlight = false
        }
        if (!state.isParsing && state.preview == null && !state.errorMessage.isNullOrBlank() && stage == SyncStage.PARSING) {
            if (state.requiresRelogin) {
                sessionVerified = false
                stage = SyncStage.AWAITING_USER_AUTH
            } else {
                autoSyncEnabled = false
                stage = SyncStage.MANUAL_ASSIST
            }
        }
    }

    // Stage-aware timeout guards for automatic export & download capture (never hangs overlay forever)
    LaunchedEffect(stage, exportDownloadPending, syncRunId) {
        if (!autoSyncEnabled) return@LaunchedEffect
        when {
            stage == SyncStage.EXPORTING_EXCEL && exportDownloadPending -> {
                delay(12_000L)
                if (stage == SyncStage.EXPORTING_EXCEL && exportDownloadPending && state.preview == null && !state.isParsing) {
                    enterManualAssist(
                        reasonLog = "触发官方导出后 12s 未收到文件下载响应",
                        banner = "未检测到自动下载文件，已保留当前课表页面，请手动点击「打印」并导出 Excel，或使用本地导入"
                    )
                }
            }
            stage == SyncStage.EXPORTING_EXCEL && !exportDownloadPending -> {
                delay(22_000L)
                if (stage == SyncStage.EXPORTING_EXCEL && !exportDownloadPending && state.preview == null && !state.isParsing) {
                    enterManualAssist(
                        reasonLog = "打印/导出流程总时长超限(22s)",
                        banner = "未能自动完成打印导出，已切至手动辅助模式，您可在当前页面手动操作或改用本地 Excel 导入"
                    )
                }
            }
        }
    }

    DisposableEffect(Unit) {
        viewModel.startNewSyncDiagnostics()
        JwxtExcelDownloader.cleanupTempDir(context.cacheDir)
        onDispose {
            smsCodeInput = ""
            casExecutionKey = ""
            cancelPendingPostAuthTimers()
            popupWebViews.toList().forEach { pw ->
                runCatching {
                    pw.stopLoading()
                    pw.destroy()
                }
            }
            popupWebViews.clear()
            webViewRef?.apply {
                stopLoading()
                destroy()
            }
            webViewRef = null
            JwxtExcelDownloader.cleanupTempDir(context.cacheDir)
        }
    }

    BackHandler {
        val wv = webViewRef
        if (presentationMode == AuthPresentationMode.OFFICIAL_WEBVIEW &&
            wv != null &&
            wv.canGoBack() &&
            (stage == SyncStage.AWAITING_USER_AUTH || stage == SyncStage.MANUAL_ASSIST)
        ) {
            wv.goBack()
        } else {
            smsCodeInput = ""
            onClose()
        }
    }

    /**
     * Clears ONLY local WebView cookies & in-memory auth state.
     * Clearly distinguished from school server-side logout; preserves all synced local Room courses.
     */
    fun clearLocalSessionAndRestart(stayInNativeMode: Boolean = false) {
        sslErrorMessage = null
        smsCodeInput = ""
        casExecutionKey = ""
        authInspectRequestId += 1
        sendSmsRequestId += 1
        loginSubmitRequestId += 1
        val clearedNotice = "已清除本机教务登录会话（不影响本地课表；如需退出学校服务端请前往官方网页手动注销）"
        statusBanner = clearedNotice
        nativeFeedback = clearedNotice
        nativeFeedbackIsError = false
        viewModel.clearError()
        viewModel.logDiag("AUTH", "用户主动清除本机浏览器会话（不清除本地课表，非服务端注销）")
        cancelInPageAutomation(webViewRef)
        portalAutoHopCount = 0
        gatewayPostAuthHopCount = 0
        totalAutoRedirects = 0
        hasVisitedAuthLogin = false
        sessionProbeRetryCount = 0
        postAuthAdminReloadCount = 0
        sessionVerified = false
        locateScheduleAttempts = 0
        directScheduleNavAttempted = false
        clickedPrintOnSchedulePage = false
        exportOriginUrl = null
        printSubpageExportAttempted = false
        downloadInFlight = false
        lastDownloadAcceptedAtMs = 0L
        lastDownloadFingerprint = null
        autoSyncEnabled = true
        stage = SyncStage.CHECKING_SESSION
        nativeAuthStage = NativeAuthStage.PREPARING_AUTH
        presentationMode = if (stayInNativeMode) AuthPresentationMode.NATIVE_GLASS else AuthPresentationMode.OFFICIAL_WEBVIEW
        val cm = CookieManager.getInstance()
        cm.removeAllCookies {
            cm.flush()
            webViewRef?.apply {
                clearHistory()
                loadUrl(
                    if (stayInNativeMode) JwxtOnlineImportConfig.JWXT_ADMIN_URL
                    else JwxtOnlineImportConfig.PORTAL_URL
                )
            }
        }
    }

    fun inspectNativeAuthPage(wv: WebView, wasAfterSubmit: Boolean) {
        val pageUrl = wv.url ?: currentUrl
        if (!NativeAuthStateMachine.isTrustedAuthOrigin(pageUrl)) {
            viewModel.logDiag("AUTH_GUARD", "跳过非 auth.ccsut.cn 同源页面检测")
            return
        }
        authInspectRequestId += 1
        val reqId = authInspectRequestId
        nativeAuthStage = if (wasAfterSubmit) NativeAuthStage.SUBMITTING_LOGIN else NativeAuthStage.PREPARING_AUTH
        viewModel.logDiag("AUTH", "在 auth.ccsut.cn 执行同源认证页状态检测 (req=$reqId, afterSubmit=$wasAfterSubmit)")
        wv.evaluateJavascript(
            NativeAuthScripts.buildInspectAuthPageScript(
                requestId = reqId,
                wasAfterSubmit = wasAfterSubmit
            ),
            null
        )
    }

    fun requestNativeSmsCode() {
        val wv = webViewRef
        if (cooldownRemainingSeconds > 0) {
            nativeFeedback = "请遵守发送间隔，${cooldownRemainingSeconds} 秒后再获取验证码"
            nativeFeedbackIsError = true
            return
        }
        when (val accCheck = NativeAuthStateMachine.validateAccount(accountInput)) {
            is AccountValidationResult.Invalid -> {
                nativeFeedback = accCheck.message
                nativeFeedbackIsError = true
                return
            }
            is AccountValidationResult.Valid -> {
                if (wv == null || !NativeAuthStateMachine.isTrustedAuthOrigin(wv.url ?: currentUrl)) {
                    switchToOfficialWebView(
                        reasonLog = "发码前页面非 auth.ccsut.cn 同源",
                        banner = "认证会话已变化，请通过官方网页完成登录",
                        fallbackStage = NativeAuthStage.NATIVE_UNAVAILABLE_FALLBACK
                    )
                    return
                }
                viewModel.persistAccountIfRemembered(accCheck.normalized)
                sendSmsRequestId += 1
                val reqId = sendSmsRequestId
                nativeAuthStage = NativeAuthStage.SENDING_CODE
                nativeFeedback = null
                nativeFeedbackIsError = false
                viewModel.logDiag(
                    "AUTH",
                    "发起同源短信验证码请求 (req=$reqId, kind=${accCheck.kind}, masked=${NativeAuthStateMachine.maskAccountForDisplay(accCheck.normalized)})"
                )
                wv.evaluateJavascript(
                    NativeAuthScripts.buildSendSmsCodeScript(
                        requestId = reqId,
                        normalizedDigitsAccount = accCheck.normalized
                    ),
                    null
                )
                scheduleManagedTimer(NativeAuthStateMachine.SEND_CODE_TIMEOUT_MS + 2_000L) {
                    if (reqId == sendSmsRequestId && nativeAuthStage == NativeAuthStage.SENDING_CODE) {
                        sendSmsRequestId += 1
                        nativeAuthStage = NativeAuthStage.READY_FOR_INPUT
                        nativeFeedback = "验证码请求超时，请检查网络后重试或切换官方网页登录"
                        nativeFeedbackIsError = true
                        viewModel.logDiag("AUTH", "短信验证码发送看门狗超时 (req=$reqId)")
                    }
                }
            }
        }
    }

    fun submitNativeSmsLogin() {
        val wv = webViewRef
        val accCheck = NativeAuthStateMachine.validateAccount(accountInput)
        if (accCheck is AccountValidationResult.Invalid) {
            nativeFeedback = accCheck.message
            nativeFeedbackIsError = true
            return
        }
        val codeCheck = NativeAuthStateMachine.validateSmsCode(smsCodeInput)
        if (codeCheck is SmsCodeValidationResult.Invalid) {
            nativeFeedback = codeCheck.message
            nativeFeedbackIsError = true
            return
        }
        val validAccount = (accCheck as AccountValidationResult.Valid).normalized
        val validCode = (codeCheck as SmsCodeValidationResult.Valid).normalized

        if (wv == null || casExecutionKey.isBlank() || !NativeAuthStateMachine.isTrustedAuthOrigin(wv.url ?: currentUrl)) {
            smsCodeInput = ""
            switchToOfficialWebView(
                reasonLog = "提交前缺少有效 executionKey 或非 auth.ccsut.cn 同源",
                banner = "认证令牌已刷新，请通过官方网页完成登录",
                fallbackStage = NativeAuthStage.NATIVE_UNAVAILABLE_FALLBACK
            )
            return
        }

        viewModel.persistAccountIfRemembered(validAccount)
        // Immediately wipe SMS code from UI state so it never lingers in memory
        smsCodeInput = ""
        hasVisitedAuthLogin = true
        loginSubmitRequestId += 1
        val reqId = loginSubmitRequestId
        nativeAuthStage = NativeAuthStage.SUBMITTING_LOGIN
        nativeFeedback = null
        nativeFeedbackIsError = false
        viewModel.logDiag(
            "AUTH",
            "提交标准 CAS 短信登录表单 (req=$reqId, masked=${NativeAuthStateMachine.maskAccountForDisplay(validAccount)})"
        )
        wv.evaluateJavascript(
            NativeAuthScripts.buildSubmitSmsLoginFormScript(
                requestId = reqId,
                normalizedDigitsAccount = validAccount,
                normalizedDigitsSmsCode = validCode,
                executionKey = casExecutionKey
            ),
            null
        )
        scheduleManagedTimer(NativeAuthStateMachine.SUBMIT_LOGIN_TIMEOUT_MS) {
            if (reqId == loginSubmitRequestId &&
                presentationMode == AuthPresentationMode.NATIVE_GLASS &&
                nativeAuthStage == NativeAuthStage.SUBMITTING_LOGIN &&
                !sessionVerified
            ) {
                switchToOfficialWebView(
                    reasonLog = "原生表单登录提交超时(${NativeAuthStateMachine.SUBMIT_LOGIN_TIMEOUT_MS}ms)",
                    banner = "认证响应超时，已展示当前官方网页便于您确认或完成验证",
                    fallbackStage = NativeAuthStage.NATIVE_UNAVAILABLE_FALLBACK
                )
            }
        }
    }

    fun openInSystemBrowser() {
        val target = if (JwxtOnlineImportConfig.isHttpsUrl(currentUrl)) {
            currentUrl
        } else {
            JwxtOnlineImportConfig.PORTAL_URL
        }
        viewModel.logDiag("FALLBACK", "用户选择在系统浏览器打开 host=$displayHost")
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target)))
        }.onFailure {
            statusBanner = "无法唤起系统浏览器，请手动访问 https://ehall.ccsut.cn/"
        }
    }

    fun probeJwxtSession(wv: WebView, reasonTag: String = "initial") {
        if (!autoSyncEnabled) return
        val pageUrl = wv.url ?: currentUrl
        if (!JwxtSyncStateMachine.isTrustedJwxtOrigin(pageUrl)) {
            viewModel.logDiag("AUTH", "跳过非同源页面上的会话核验")
            return
        }
        cancelPendingPostAuthTimers()
        activeProbeToken += 1
        val token = activeProbeToken
        stage = SyncStage.VERIFYING_JWXT_SESSION
        flushCookiesQuietly()
        viewModel.logDiag(
            "AUTH",
            "在 tls.ccsut.cn 同源执行 getXlzc 会话核验 (token=$token, reason=$reasonTag, retry=$sessionProbeRetryCount, postAuth=$hasVisitedAuthLogin)"
        )
        val js = """
            (function() {
                fetch('/admin/api/getXlzc', { method: 'GET', credentials: 'include', cache: 'no-store' })
                  .then(function(resp) {
                      var code = resp.status;
                      return resp.text().then(function(txt) {
                          var ok = false;
                          try {
                              var obj = JSON.parse(txt);
                              ok = (obj && obj.ret === 0);
                          } catch(e) { ok = false; }
                          JwxtSyncBridge.reportSessionProbe($token, code, ok);
                      });
                  })
                  .catch(function() {
                      JwxtSyncBridge.reportSessionProbe($token, -1, false);
                  });
            })();
        """.trimIndent()
        wv.evaluateJavascript(js, null)

        // Watchdog: if JS context is torn down by redirect or fetch stalls, NEVER stay stuck forever
        scheduleManagedTimer(JwxtSyncStateMachine.PROBE_WATCHDOG_TIMEOUT_MS) {
            if (token == activeProbeToken && !sessionVerified && autoSyncEnabled && stage == SyncStage.VERIFYING_JWXT_SESSION) {
                viewModel.logDiag("AUTH", "getXlzc 核验超时未回调 (token=$token)，触发受控重试评估")
                // Synthesize transient timeout code (-2) through the same post-auth policy
                val curUrl = webViewRef?.url ?: currentUrl
                val decision = JwxtSyncStateMachine.evaluatePostAuthProbeFailure(
                    hasVisitedAuthLogin = hasVisitedAuthLogin,
                    httpCode = -2,
                    retryCount = sessionProbeRetryCount,
                    postAuthAdminReloadCount = postAuthAdminReloadCount,
                    totalAutoRedirects = totalAutoRedirects,
                    currentUrl = curUrl
                )
                viewModel.logDiag("AUTH", "超时策略结果: action=${decision.action} | ${decision.reason}")
                when (decision.action) {
                    PostAuthProbeAction.RETRY_PROBE -> {
                        sessionProbeRetryCount += 1
                        scheduleManagedTimer(decision.delayMs) {
                            webViewRef?.let { activeWv ->
                                if (autoSyncEnabled && !sessionVerified &&
                                    JwxtOnlineImportConfig.extractDisplayHost(activeWv.url) == "tls.ccsut.cn"
                                ) {
                                    probeJwxtSession(activeWv, reasonTag = "watchdog-retry-$sessionProbeRetryCount")
                                }
                            }
                        }
                    }
                    PostAuthProbeAction.RELOAD_JWXT_ADMIN -> {
                        postAuthAdminReloadCount += 1
                        totalAutoRedirects += 1
                        sessionProbeRetryCount += 1
                        flushCookiesQuietly()
                        webViewRef?.loadUrl(JwxtOnlineImportConfig.JWXT_CASLOGIN_URL)
                    }
                    PostAuthProbeAction.REDIRECT_TO_PORTAL_AUTH -> {
                        totalAutoRedirects += 1
                        stage = SyncStage.AWAITING_USER_AUTH
                        webViewRef?.loadUrl(JwxtOnlineImportConfig.PORTAL_URL)
                    }
                    PostAuthProbeAction.FALLBACK_MANUAL_ASSIST -> {
                        enterManualAssist(
                            reasonLog = decision.reason,
                            banner = "登录状态核验超时，已保留当前会话并切至手动辅助模式，可直接点击页面或刷新继续"
                        )
                    }
                }
            }
        }
    }

    fun startLocateSchedule(wv: WebView) {
        if (locateScheduleAttempts >= 2) {
            if (!directScheduleNavAttempted) {
                directScheduleNavAttempted = true
                stage = SyncStage.LOCATING_SCHEDULE
                viewModel.logDiag("NAV", "主页菜单定位达上限，回退直接打开官方个人课表页 queryKbForXsd")
                wv.loadUrl(JwxtSyncStateMachine.JWXT_QUERY_KB_URL)
            } else {
                enterManualAssist(
                    reasonLog = "自动定位「我的课表」重试次数达上限",
                    banner = "未能自动进入「我的课表」，请手动点击页面菜单进入课表并导出 Excel"
                )
            }
            return
        }
        locateScheduleAttempts += 1
        val runId = nextRunId()
        exportDownloadPending = false
        exportSubstepText = null
        stage = SyncStage.LOCATING_SCHEDULE
        viewModel.logDiag("NAV", "在教务首页启动 DOM/iframe 观察器自动定位「我的课表」 (#$locateScheduleAttempts, run=$runId)")
        wv.evaluateJavascript(JwxtAutoSyncScripts.buildLocateMyScheduleScript(runId), null)
    }

    fun startWaitScheduleReady(wv: WebView) {
        val runId = nextRunId()
        exportDownloadPending = false
        exportSubstepText = null
        stage = SyncStage.WAITING_SCHEDULE_READY
        viewModel.logDiag("DOM", "启动 MutationObserver 等待课程数据、学期控件及打印/导出入口加载完成 (run=$runId)")
        wv.evaluateJavascript(JwxtAutoSyncScripts.buildWaitScheduleReadyScript(runId), null)
    }

    fun startPrintAndExport(wv: WebView, printSubpageOnly: Boolean) {
        val runId = nextRunId()
        exportDownloadPending = false
        if (!printSubpageOnly) {
            clickedPrintOnSchedulePage = false
            exportOriginUrl = wv.url ?: currentUrl
        }
        exportSubstepText = if (printSubpageOnly) {
            "已在打印预览页定位 Excel 导出入口…"
        } else {
            "正在定位「打印」及 Excel 导出入口…"
        }
        stage = SyncStage.EXPORTING_EXCEL
        viewModel.logDiag(
            "EXPORT",
            if (printSubpageOnly) {
                "在打印预览子页启动 Excel 导出定位 (run=$runId)"
            } else {
                "在个人课表页启动「打印」-> Excel 两阶段自动导出 (run=$runId)"
            }
        )
        wv.evaluateJavascript(
            JwxtAutoSyncScripts.buildPrintAndExportScript(
                runId = runId,
                printSubpageOnly = printSubpageOnly
            ),
            null
        )
    }

    fun startL2ExcelFallback(wv: WebView, reasonLog: String, bannerHint: String? = null) {
        if (!autoSyncEnabled) return
        cancelInPageAutomation(wv)
        if (!bannerHint.isNullOrBlank()) {
            statusBanner = bannerHint
        }
        viewModel.logDiag("L1->L2", "自动降级至 L2 网页 Excel 导出：$reasonLog")
        // Non-blocking calendar enrichment so L2 Excel import can also benefit from official startDate/timeSlots
        if (JwxtSyncStateMachine.isTrustedJwxtOrigin(wv.url ?: currentUrl)) {
            wv.evaluateJavascript(JwxtApiSyncScripts.buildCalendarMetaEnrichScript(runId = syncRunId), null)
        }
        val curCat = JwxtSyncStateMachine.classifyUrl(wv.url ?: currentUrl)
        when (curCat) {
            JwxtPageCategory.JWXT_SCHEDULE_PAGE,
            JwxtPageCategory.JWXT_MODULE_SHELL -> {
                viewModel.logDiag("L2", "当前已在课表模块页，直接等待 L2 课表就绪")
                startWaitScheduleReady(wv)
            }
            JwxtPageCategory.JWXT_HOME -> {
                viewModel.logDiag("L2", "在教务首页启动 L2 自动进入「我的课表」")
                startLocateSchedule(wv)
            }
            else -> {
                stage = SyncStage.LOCATING_SCHEDULE
                viewModel.logDiag("L2", "导航至教务首页入口执行 L2 自动导出")
                wv.loadUrl(JwxtOnlineImportConfig.JWXT_ADMIN_URL)
            }
        }
    }

    fun startL1JsonApiSync(wv: WebView, allowAutoDegradeToL2: Boolean) {
        val pageUrl = wv.url ?: currentUrl
        if (!JwxtSyncStateMachine.isTrustedJwxtOrigin(pageUrl)) {
            val decision = JwxtSyncStateMachine.classifyL1Failure(
                httpStatus = 0,
                finalResponseUrl = pageUrl,
                responseBodySnippet = "non-tls-origin",
                errorKind = "origin_mismatch"
            )
            viewModel.logDiag("L1", "Kotlin 侧拦截非同源 L1 请求: ${decision.diagReason}")
            if (allowAutoDegradeToL2 && autoSyncEnabled) {
                startL2ExcelFallback(wv, reasonLog = decision.diagReason, bannerHint = decision.userMessage)
            } else {
                enterManualAssist(
                    reasonLog = decision.diagReason,
                    banner = "请先进入教务系统（https://tls.ccsut.cn）后再试"
                )
            }
            return
        }
        cancelPendingPostAuthTimers()
        l1AllowAutoDegrade = allowAutoDegradeToL2
        val runId = nextRunId()
        exportDownloadPending = false
        exportSubstepText = "正在通过同源 JSON 接口同步课表、开学日与作息…"
        stage = if (allowAutoDegradeToL2) SyncStage.SYNCING_JSON_API else SyncStage.FALLBACK_API_SYNC
        viewModel.logDiag("L1", "启动 L1 同源 JSON API 同步 (run=$runId, autoDegrade=$allowAutoDegradeToL2)")
        wv.evaluateJavascript(JwxtApiSyncScripts.buildL1JsonSyncScript(runId = runId), null)

        scheduleManagedTimer(JwxtSyncStateMachine.L1_TOTAL_TIMEOUT_MS) {
            if (runId == syncRunId &&
                (stage == SyncStage.SYNCING_JSON_API || stage == SyncStage.FALLBACK_API_SYNC) &&
                state.preview == null && !state.isParsing
            ) {
                val decision = JwxtSyncStateMachine.classifyL1Failure(
                    httpStatus = -2,
                    finalResponseUrl = webViewRef?.url ?: currentUrl,
                    responseBodySnippet = "l1-total-timeout",
                    errorKind = "timeout"
                )
                viewModel.logDiag(
                    "L1",
                    "L1 同源 JSON 同步总时长超限 (${JwxtSyncStateMachine.L1_TOTAL_TIMEOUT_MS}ms): ${decision.diagReason}"
                )
                val activeWv = webViewRef
                if (l1AllowAutoDegrade && autoSyncEnabled && activeWv != null) {
                    startL2ExcelFallback(activeWv, reasonLog = decision.diagReason, bannerHint = decision.userMessage)
                } else {
                    enterManualAssist(
                        reasonLog = decision.diagReason,
                        banner = "同源接口请求超时，已切至手动辅助模式，您可手动导出 Excel 或改用本地导入"
                    )
                }
            }
        }
    }

    val glassColors = LocalLiquidGlassColors.current

    Box(modifier = Modifier.fillMaxSize()) {
        LiquidGlassBackdrop()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Liquid Glass Browser Chrome Toolbar (keeps official school webpage completely untouched)
            LiquidGlassSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                shape = RoundedCornerShape(22.dp),
                style = GlassSurfaceStyle.ELEVATED,
                elevation = 8.dp,
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    LiquidGlassCircleButton(
                        icon = Icons.Rounded.Close,
                        contentDescription = "关闭",
                        size = 34.dp,
                        iconSize = 18.dp,
                        onClick = onClose
                    )

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp)
                    ) {
                        Text(
                            text = when (stage) {
                                SyncStage.AWAITING_USER_AUTH -> "教务身份认证"
                                SyncStage.MANUAL_ASSIST -> "教务课表（手动辅助）"
                                else -> "同步教务课表"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = glassColors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (JwxtOnlineImportConfig.isHttpsUrl(currentUrl)) {
                                Icon(
                                    imageVector = Icons.Rounded.Lock,
                                    contentDescription = "HTTPS",
                                    tint = if (isOfficialHost) glassColors.liveStatus else glassColors.textSecondary,
                                    modifier = Modifier.size(11.dp)
                                )
                            }
                            Text(
                                text = displayHost + if (isOfficialHost) " · 官方域名" else "",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isOfficialHost) glassColors.liveStatus else glassColors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    LiquidGlassCircleButton(
                        icon = Icons.Rounded.BugReport,
                        contentDescription = "脱敏诊断日志",
                        size = 34.dp,
                        iconSize = 17.dp,
                        onClick = { showDiagSheet = true }
                    )
                    LiquidGlassCircleButton(
                        icon = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回",
                        enabled = canGoBack,
                        size = 34.dp,
                        iconSize = 17.dp,
                        onClick = { webViewRef?.goBack() }
                    )
                    LiquidGlassCircleButton(
                        icon = Icons.Rounded.Refresh,
                        contentDescription = "刷新",
                        size = 34.dp,
                        iconSize = 17.dp,
                        onClick = {
                            sslErrorMessage = null
                            webViewRef?.reload()
                        }
                    )
                    Box {
                        LiquidGlassCircleButton(
                            icon = Icons.Rounded.MoreVert,
                            contentDescription = "更多选项",
                            size = 34.dp,
                            iconSize = 17.dp,
                            onClick = { showOverflowMenu = true }
                        )
                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("查看/复制脱敏诊断日志") },
                                leadingIcon = { Icon(Icons.Rounded.BugReport, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    showDiagSheet = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("返回原生快捷登录") },
                                leadingIcon = { Icon(Icons.Rounded.Lock, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    presentationMode = AuthPresentationMode.NATIVE_GLASS
                                    webViewRef?.let { wv ->
                                        if (NativeAuthStateMachine.isTrustedAuthOrigin(wv.url)) {
                                            inspectNativeAuthPage(wv, wasAfterSubmit = false)
                                        } else {
                                            nativeAuthStage = NativeAuthStage.CHECKING_EXISTING_SESSION
                                            wv.loadUrl(JwxtOnlineImportConfig.JWXT_ADMIN_URL)
                                        }
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("清除本地登录会话") },
                                leadingIcon = { Icon(Icons.Rounded.RestartAlt, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    clearLocalSessionAndRestart(stayInNativeMode = false)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(if (stage == SyncStage.MANUAL_ASSIST) "恢复自动同步" else "切换手动导出模式") },
                                leadingIcon = { Icon(Icons.Rounded.Sync, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    if (stage == SyncStage.MANUAL_ASSIST) {
                                        autoSyncEnabled = true
                                        portalAutoHopCount = 0
                                        gatewayPostAuthHopCount = 0
                                        totalAutoRedirects = 0
                                        sessionProbeRetryCount = 0
                                        postAuthAdminReloadCount = 0
                                        locateScheduleAttempts = 0
                                        directScheduleNavAttempted = false
                                        clickedPrintOnSchedulePage = false
                                        exportOriginUrl = null
                                        printSubpageExportAttempted = false
                                        exportDownloadPending = false
                                        downloadInFlight = false
                                        webViewRef?.let { wv ->
                                            if (JwxtOnlineImportConfig.extractDisplayHost(wv.url) == "tls.ccsut.cn") {
                                                probeJwxtSession(wv, reasonTag = "manual-resume")
                                            } else {
                                                stage = SyncStage.CHECKING_SESSION
                                                wv.loadUrl(JwxtOnlineImportConfig.JWXT_ADMIN_URL)
                                            }
                                        }
                                    } else {
                                        enterManualAssist(
                                            reasonLog = "用户手动切换至手动导出模式",
                                            banner = "已切换为手动导出模式：请进入「我的课表」并通过「打印」导出 Excel"
                                        )
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("在系统浏览器中打开") },
                                leadingIcon = { Icon(Icons.Rounded.OpenInBrowser, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    openInSystemBrowser()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(if (desktopMode) "切换手机版视图" else "切换桌面版视图") },
                                leadingIcon = { Icon(Icons.Rounded.DesktopWindows, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    desktopMode = !desktopMode
                                    viewModel.logDiag("WEB", "切换视图 desktopMode=$desktopMode")
                                    webViewRef?.apply {
                                        settings.userAgentString = if (desktopMode) {
                                            DESKTOP_UA
                                        } else {
                                            buildStandardMobileUserAgent(WebSettings.getDefaultUserAgent(context))
                                        }
                                        settings.loadWithOverviewMode = true
                                        reload()
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("改用本地 Excel 文件导入") },
                                leadingIcon = { Icon(Icons.Rounded.FileUpload, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    onSwitchToLocalExcel()
                                }
                            )
                        }
                    }
                }
            }

            // Stage guidance glass strip
            val stageTip = when (stage) {
                SyncStage.CHECKING_SESSION -> "正在检测已有教务会话，若有效将直接自动同步…"
                SyncStage.AWAITING_USER_AUTH -> "请完成学校统一身份认证（密码 / 验证码 / 滑块），认证成功后将自动同步课表"
                SyncStage.VERIFYING_JWXT_SESSION -> "正在核验教务系统会话状态（getXlzc）…"
                SyncStage.SYNCING_JSON_API -> "会话已确认，正在通过同源 JSON 接口快速同步课表、开学日与作息…"
                SyncStage.LOCATING_SCHEDULE -> "已切换网页导出通道，正在自动定位并进入「我的课表」…"
                SyncStage.WAITING_SCHEDULE_READY -> "正在等待课程数据、学期控件与打印/导出入口加载完成…"
                SyncStage.EXPORTING_EXCEL -> exportSubstepText ?: "正在自动操作「打印」并导出官方 Excel 课表…"
                SyncStage.FALLBACK_API_SYNC -> "正在尝试同源官方课表接口…"
                SyncStage.PARSING -> "正在解析、校验课表并检查数据冲突…"
                SyncStage.MANUAL_ASSIST -> "手动辅助模式：请进入「我的课表」并通过「打印」导出 Excel，系统将自动接管解析"
            }

            LiquidGlassSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp),
                shape = RoundedCornerShape(14.dp),
                style = GlassSurfaceStyle.TINTED_ACCENT,
                elevation = 2.dp,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    text = stageTip,
                    style = MaterialTheme.typography.labelSmall,
                    color = glassColors.textPrimary
                )
            }

            // Quick glass navigation pills
            if (stage == SyncStage.MANUAL_ASSIST || stage == SyncStage.AWAITING_USER_AUTH) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    LiquidGlassChip(
                        text = "融合门户",
                        onClick = {
                            viewModel.logDiag("NAV", "用户点击快捷项：融合门户")
                            webViewRef?.loadUrl(JwxtOnlineImportConfig.PORTAL_URL)
                        }
                    )
                    LiquidGlassChip(
                        text = "教务系统",
                        onClick = {
                            viewModel.logDiag("NAV", "用户点击快捷项：教务系统")
                            webViewRef?.loadUrl(JwxtOnlineImportConfig.JWXT_ADMIN_URL)
                        }
                    )
                    LiquidGlassChip(
                        text = "个人课表",
                        onClick = {
                            viewModel.logDiag("NAV", "用户点击快捷项：个人课表页")
                            webViewRef?.loadUrl(JwxtSyncStateMachine.JWXT_QUERY_KB_URL)
                        }
                    )
                    if (stage == SyncStage.MANUAL_ASSIST) {
                        LiquidGlassChip(
                            text = "同源接口获取",
                            selected = true,
                            onClick = {
                                val wv = webViewRef
                                if (wv != null && JwxtSyncStateMachine.isTrustedJwxtOrigin(wv.url ?: currentUrl)) {
                                    startL1JsonApiSync(wv, allowAutoDegradeToL2 = false)
                                } else {
                                    statusBanner = "请先进入教务系统（https://tls.ccsut.cn）后再试"
                                }
                            }
                        )
                    }
                    LiquidGlassChip(
                        text = "系统浏览器",
                        onClick = { openInSystemBrowser() }
                    )
                }
            } else {
                Spacer(modifier = Modifier.height(6.dp))
            }

            if (pageProgress in 1..99) {
                LinearProgressIndicator(
                    progress = { pageProgress / 100f },
                    color = glassColors.accent,
                    trackColor = glassColors.divider,
                    modifier = Modifier.fillMaxWidth().height(2.5.dp)
                )
            }

            // SSL error banner
            sslErrorMessage?.let { msg ->
                LiquidGlassSurface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(14.dp),
                    style = GlassSurfaceStyle.ERROR_SOFT,
                    elevation = 2.dp,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = glassColors.error, modifier = Modifier.size(17.dp))
                        Text(msg, style = MaterialTheme.typography.bodySmall, color = glassColors.error, modifier = Modifier.weight(1f))
                        TextButton(onClick = { openInSystemBrowser() }) { Text("系统浏览器") }
                    }
                }
            }

            // Download / parse error banner
            state.errorMessage?.let { err ->
                LiquidGlassSurface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(14.dp),
                    style = GlassSurfaceStyle.ERROR_SOFT,
                    elevation = 2.dp,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = glassColors.error, modifier = Modifier.size(17.dp))
                        Text(err, style = MaterialTheme.typography.bodySmall, color = glassColors.error, modifier = Modifier.weight(1f))
                        if (state.requiresRelogin) {
                            TextButton(onClick = { clearLocalSessionAndRestart(stayInNativeMode = false) }) { Text("清除并重登") }
                        } else {
                            TextButton(onClick = { viewModel.clearError() }) { Text("关闭") }
                        }
                    }
                }
            }

            // Info banner
            statusBanner?.let { info ->
                LiquidGlassSurface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(14.dp),
                    style = GlassSurfaceStyle.CARD,
                    elevation = 2.dp,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(info, style = MaterialTheme.typography.bodySmall, color = glassColors.textPrimary, modifier = Modifier.weight(1f))
                        TextButton(onClick = { statusBanner = null }) { Text("知道了") }
                    }
                }
            }

        // WebView + Native Auto-Sync Progress Overlay during non-interactive sync phases
        val showAutoOverlay = state.isParsing || stage in setOf(
            SyncStage.CHECKING_SESSION,
            SyncStage.VERIFYING_JWXT_SESSION,
            SyncStage.SYNCING_JSON_API,
            SyncStage.LOCATING_SCHEDULE,
            SyncStage.WAITING_SCHEDULE_READY,
            SyncStage.EXPORTING_EXCEL,
            SyncStage.FALLBACK_API_SYNC,
            SyncStage.PARSING
        )

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                update = { wv ->
                    wv.visibility = if (presentationMode == AuthPresentationMode.OFFICIAL_WEBVIEW) {
                        View.VISIBLE
                    } else {
                        View.INVISIBLE
                    }
                },
                factory = { ctx ->
                    buildSyncWebView(
                        context = ctx,
                        mainHandler = mainHandler,
                        viewModel = viewModel,
                        popupWebViews = popupWebViews,
                        onAuthPageInspected = { reqId, hasVisibleChallenge, executionKey, bodySnippet, wasAfterSubmit ->
                            val guard = NativeAuthStateMachine.validateNativeAuthBridgeCall(
                                currentPageUrl = webViewRef?.url,
                                presentationMode = presentationMode,
                                currentStage = nativeAuthStage,
                                allowedStages = setOf(
                                    NativeAuthStage.CHECKING_EXISTING_SESSION,
                                    NativeAuthStage.PREPARING_AUTH,
                                    NativeAuthStage.READY_FOR_INPUT,
                                    NativeAuthStage.SUBMITTING_LOGIN
                                ),
                                callbackRequestId = reqId,
                                activeRequestId = authInspectRequestId
                            )
                            if (!guard.allowed) {
                                viewModel.logDiag("AUTH_GUARD", "拦截非可信/过期认证页回调: ${guard.rejectReason}")
                                return@buildSyncWebView
                            }
                            val outcome = NativeAuthStateMachine.classifyCasPageOrPostResult(
                                currentUrl = webViewRef?.url,
                                bodySnippet = bodySnippet,
                                hasVisibleCaptchaOrSlider = hasVisibleChallenge,
                                extractedExecutionKey = executionKey.ifBlank { null },
                                wasAfterSubmit = wasAfterSubmit
                            )
                            viewModel.logDiag("AUTH", "认证页状态分类: ${outcome::class.simpleName} (afterSubmit=$wasAfterSubmit)")
                            when (outcome) {
                                is CasPageInspectionOutcome.Ready -> {
                                    casExecutionKey = outcome.executionKey
                                    nativeAuthStage = NativeAuthStage.READY_FOR_INPUT
                                }
                                is CasPageInspectionOutcome.RedirectingToGateway -> {
                                    nativeAuthStage = NativeAuthStage.COMPLETING_GATEWAY_HANDOFF
                                }
                                is CasPageInspectionOutcome.CodeInvalidOrExpired -> {
                                    smsCodeInput = ""
                                    if (!outcome.refreshedExecutionKey.isNullOrBlank()) {
                                        casExecutionKey = outcome.refreshedExecutionKey
                                        nativeFeedback = outcome.userMessage
                                        nativeFeedbackIsError = true
                                        nativeAuthStage = NativeAuthStage.READY_FOR_INPUT
                                    } else {
                                        switchToOfficialWebView(
                                            reasonLog = outcome.diagReason,
                                            banner = "${outcome.userMessage}，请通过官方网页继续登录",
                                            fallbackStage = NativeAuthStage.NATIVE_UNAVAILABLE_FALLBACK
                                        )
                                    }
                                }
                                is CasPageInspectionOutcome.AccountAlreadyOnline -> {
                                    smsCodeInput = ""
                                    if (executionKey.isNotBlank()) casExecutionKey = executionKey
                                    nativeFeedback = outcome.userMessage
                                    nativeFeedbackIsError = true
                                    nativeAuthStage = NativeAuthStage.READY_FOR_INPUT
                                }
                                is CasPageInspectionOutcome.RateLimited -> {
                                    smsCodeInput = ""
                                    if (executionKey.isNotBlank()) casExecutionKey = executionKey
                                    viewModel.recordSmsCooldown(outcome.retryAfterSeconds)
                                    nativeFeedback = outcome.userMessage
                                    nativeFeedbackIsError = true
                                    nativeAuthStage = NativeAuthStage.READY_FOR_INPUT
                                }
                                is CasPageInspectionOutcome.SecurityChallengeRequired -> {
                                    switchToOfficialWebView(
                                        reasonLog = outcome.diagReason,
                                        banner = outcome.userMessage,
                                        fallbackStage = NativeAuthStage.SECURITY_CHALLENGE_REQUIRED
                                    )
                                }
                                is CasPageInspectionOutcome.NativeUnavailable -> {
                                    switchToOfficialWebView(
                                        reasonLog = outcome.diagReason,
                                        banner = outcome.userMessage,
                                        fallbackStage = NativeAuthStage.NATIVE_UNAVAILABLE_FALLBACK
                                    )
                                }
                            }
                        },
                        onSendSmsResult = { reqId, httpStatus, retryAfterSec, snippet, kind ->
                            val guard = NativeAuthStateMachine.validateNativeAuthBridgeCall(
                                currentPageUrl = webViewRef?.url,
                                presentationMode = presentationMode,
                                currentStage = nativeAuthStage,
                                allowedStages = setOf(NativeAuthStage.SENDING_CODE),
                                callbackRequestId = reqId,
                                activeRequestId = sendSmsRequestId
                            )
                            if (!guard.allowed) {
                                viewModel.logDiag("AUTH_GUARD", "拦截非可信/过期发码回调: ${guard.rejectReason}")
                                return@buildSyncWebView
                            }
                            sendSmsRequestId += 1
                            cancelPendingPostAuthTimers()
                            val outcome = NativeAuthStateMachine.classifySendCodeResponse(
                                httpStatus = httpStatus,
                                responseBody = snippet,
                                errorKind = kind,
                                retryAfterHeaderSeconds = retryAfterSec.takeIf { it > 0 }
                            )
                            viewModel.logDiag("AUTH", "短信验证码请求结果: ${outcome::class.simpleName} (http=$httpStatus)")
                            when (outcome) {
                                is SendCodeOutcome.Sent -> {
                                    viewModel.recordSmsCooldown(outcome.cooldownSeconds)
                                    nativeFeedback = outcome.userMessage
                                    nativeFeedbackIsError = false
                                    nativeAuthStage = NativeAuthStage.READY_FOR_INPUT
                                }
                                is SendCodeOutcome.RateLimited -> {
                                    viewModel.recordSmsCooldown(outcome.retryAfterSeconds)
                                    nativeFeedback = outcome.userMessage
                                    nativeFeedbackIsError = true
                                    nativeAuthStage = NativeAuthStage.READY_FOR_INPUT
                                }
                                is SendCodeOutcome.SecurityChallengeRequired -> {
                                    switchToOfficialWebView(
                                        reasonLog = outcome.diagReason,
                                        banner = outcome.userMessage,
                                        fallbackStage = NativeAuthStage.SECURITY_CHALLENGE_REQUIRED
                                    )
                                }
                                is SendCodeOutcome.NativeUnavailable -> {
                                    switchToOfficialWebView(
                                        reasonLog = outcome.diagReason,
                                        banner = outcome.userMessage,
                                        fallbackStage = NativeAuthStage.NATIVE_UNAVAILABLE_FALLBACK
                                    )
                                }
                                is SendCodeOutcome.InvalidAccount -> {
                                    nativeFeedback = outcome.userMessage
                                    nativeFeedbackIsError = true
                                    nativeAuthStage = NativeAuthStage.READY_FOR_INPUT
                                }
                                is SendCodeOutcome.NetworkError -> {
                                    nativeFeedback = outcome.userMessage
                                    nativeFeedbackIsError = true
                                    nativeAuthStage = NativeAuthStage.READY_FOR_INPUT
                                }
                            }
                        },
                        onLoginSubmitDispatched = { reqId, ok, reason ->
                            val guard = NativeAuthStateMachine.validateNativeAuthBridgeCall(
                                currentPageUrl = webViewRef?.url,
                                presentationMode = presentationMode,
                                currentStage = nativeAuthStage,
                                allowedStages = setOf(NativeAuthStage.SUBMITTING_LOGIN),
                                callbackRequestId = reqId,
                                activeRequestId = loginSubmitRequestId
                            )
                            if (!guard.allowed) {
                                viewModel.logDiag("AUTH_GUARD", "拦截非可信/过期登录提交回调: ${guard.rejectReason}")
                                return@buildSyncWebView
                            }
                            if (!ok) {
                                viewModel.logDiag("AUTH", "原生登录表单提交受阻: $reason")
                                switchToOfficialWebView(
                                    reasonLog = "form_submit_failed($reason)",
                                    banner = "无法直接提交认证表单，已切换至官方网页登录",
                                    fallbackStage = NativeAuthStage.NATIVE_UNAVAILABLE_FALLBACK
                                )
                            } else {
                                viewModel.logDiag("AUTH", "标准 CAS 登录表单已提交，等待认证与网关跳转")
                            }
                        },
                        onUrlChanged = { url, back ->
                            val previousCategory = JwxtSyncStateMachine.classifyUrl(currentUrl)
                            currentUrl = url
                            canGoBack = back
                            val cat = JwxtSyncStateMachine.classifyUrl(url)

                            // Any main-frame transition invalidates in-flight probe/post-auth timers cleanly
                            cancelPendingPostAuthTimers()
                            if (previousCategory == JwxtPageCategory.AUTH_LOGIN && cat != JwxtPageCategory.AUTH_LOGIN) {
                                flushCookiesQuietly()
                                casExecutionKey = ""
                                smsCodeInput = ""
                                if (presentationMode == AuthPresentationMode.NATIVE_GLASS) {
                                    nativeAuthStage = NativeAuthStage.COMPLETING_GATEWAY_HANDOFF
                                }
                                viewModel.logUrlDiag("AUTH", "离开统一身份认证页，已刷新 WebView Cookie", url)
                            }

                            if (cat == JwxtPageCategory.AUTH_LOGIN) {
                                hasVisitedAuthLogin = true
                                sessionVerified = false
                                activeProbeToken += 1
                                sessionProbeRetryCount = 0
                                postAuthAdminReloadCount = 0
                                portalAutoHopCount = 0
                                gatewayPostAuthHopCount = 0
                                locateScheduleAttempts = 0
                                directScheduleNavAttempted = false
                                clickedPrintOnSchedulePage = false
                                exportOriginUrl = null
                                printSubpageExportAttempted = false
                                exportDownloadPending = false
                                nextRunId()
                                if (autoSyncEnabled) {
                                    stage = SyncStage.AWAITING_USER_AUTH
                                }
                            } else if (cat == JwxtPageCategory.GATEWAY) {
                                sessionVerified = false
                                activeProbeToken += 1
                                locateScheduleAttempts = 0
                                directScheduleNavAttempted = false
                                clickedPrintOnSchedulePage = false
                                exportOriginUrl = null
                                printSubpageExportAttempted = false
                                exportDownloadPending = false
                                nextRunId()
                            } else if (!sessionVerified) {
                                // Main-frame redirect inside tls.ccsut.cn / ehall.ccsut.cn invalidates prior probe token
                                activeProbeToken += 1
                            }
                        },
                        onProgress = { p -> pageProgress = p },
                        onSslBlocked = { host ->
                            sslErrorMessage = "安全拦截：$host 的 HTTPS 证书校验未通过，已停止加载。"
                            cancelInPageAutomation(webViewRef)
                            autoSyncEnabled = false
                            presentationMode = AuthPresentationMode.OFFICIAL_WEBVIEW
                            stage = SyncStage.MANUAL_ASSIST
                        },
                        onMainFrameLoadError = { _, _, desc ->
                            cancelPendingPostAuthTimers()
                            casExecutionKey = ""
                            val msg = "无法连接学校认证服务（${desc.ifBlank { "网络不可用" }}），请检查网络后重试，或使用本地 Excel 导入"
                            statusBanner = msg
                            nativeFeedback = msg
                            nativeFeedbackIsError = true
                            if (presentationMode == AuthPresentationMode.NATIVE_GLASS) {
                                nativeAuthStage = NativeAuthStage.READY_FOR_INPUT
                            }
                        },
                        onPageFinished = { wv, url ->
                            val category = JwxtSyncStateMachine.classifyUrl(url)
                            viewModel.logUrlDiag(
                                "PAGE",
                                "onPageFinished",
                                url,
                                "stage=$stage auto=$autoSyncEnabled verified=$sessionVerified postAuth=$hasVisitedAuthLogin retry=$sessionProbeRetryCount"
                            )
                            if (!autoSyncEnabled) return@buildSyncWebView

                            when (category) {
                                JwxtPageCategory.AUTH_LOGIN -> {
                                    hasVisitedAuthLogin = true
                                    activeProbeToken += 1
                                    cancelPendingPostAuthTimers()
                                    sessionVerified = false
                                    exportDownloadPending = false
                                    nextRunId()
                                    stage = SyncStage.AWAITING_USER_AUTH
                                    if (presentationMode == AuthPresentationMode.NATIVE_GLASS) {
                                        if (NativeAuthStateMachine.isTrustedAuthOrigin(url)) {
                                            val afterSubmit = nativeAuthStage == NativeAuthStage.SUBMITTING_LOGIN
                                            inspectNativeAuthPage(wv, wasAfterSubmit = afterSubmit)
                                        } else {
                                            switchToOfficialWebView(
                                                reasonLog = "认证页落点非 auth.ccsut.cn",
                                                banner = "当前登录页位于其他官方认证入口，请直接完成验证",
                                                fallbackStage = NativeAuthStage.NATIVE_UNAVAILABLE_FALLBACK
                                            )
                                        }
                                    }
                                }
                                JwxtPageCategory.GATEWAY -> {
                                    sessionVerified = false
                                    flushCookiesQuietly()
                                    // If user ALREADY completed auth and gateway lands on post-auth portal without redirecting to JWXT,
                                    // wait briefly (1.5s) for natural redirect; if still parked here, advance automatically to JWXT CAS SSO!
                                    if (hasVisitedAuthLogin &&
                                        JwxtSyncStateMachine.isGatewayPostAuthLandingUrl(url) &&
                                        gatewayPostAuthHopCount < JwxtSyncStateMachine.MAX_GATEWAY_POST_AUTH_HOPS &&
                                        totalAutoRedirects < JwxtSyncStateMachine.MAX_AUTO_REDIRECT_BUDGET
                                    ) {
                                        stage = SyncStage.VERIFYING_JWXT_SESSION
                                        if (presentationMode == AuthPresentationMode.NATIVE_GLASS) {
                                            nativeAuthStage = if (hasVisitedAuthLogin) {
                                                NativeAuthStage.COMPLETING_GATEWAY_HANDOFF
                                            } else {
                                                NativeAuthStage.PREPARING_AUTH
                                            }
                                        }
                                        viewModel.logUrlDiag("NAV", "认证后抵达网关页，等待自动重定向或自动衔接教务 CAS 入口", url)
                                        scheduleManagedTimer(1_500L) {
                                            val activeWv = webViewRef ?: return@scheduleManagedTimer
                                            val nowUrl = activeWv.url ?: currentUrl
                                            if (autoSyncEnabled &&
                                                !sessionVerified &&
                                                JwxtSyncStateMachine.isGatewayPostAuthLandingUrl(nowUrl) &&
                                                gatewayPostAuthHopCount < JwxtSyncStateMachine.MAX_GATEWAY_POST_AUTH_HOPS &&
                                                totalAutoRedirects < JwxtSyncStateMachine.MAX_AUTO_REDIRECT_BUDGET
                                            ) {
                                                gatewayPostAuthHopCount += 1
                                                totalAutoRedirects += 1
                                                flushCookiesQuietly()
                                                val targetJwxtUrl = if (gatewayPostAuthHopCount == 1) {
                                                    JwxtOnlineImportConfig.JWXT_CASLOGIN_URL
                                                } else {
                                                    JwxtOnlineImportConfig.JWXT_ADMIN_URL
                                                }
                                                viewModel.logDiag(
                                                    "NAV",
                                                    "网关页未自动跳转，主动导航至教务入口 (#$gatewayPostAuthHopCount, totalRedir=$totalAutoRedirects)"
                                                )
                                                activeWv.loadUrl(targetJwxtUrl)
                                            }
                                        }
                                    } else {
                                        stage = SyncStage.AWAITING_USER_AUTH
                                    }
                                }
                                JwxtPageCategory.PORTAL_HOME -> {
                                    flushCookiesQuietly()
                                    // Authenticated fusion portal reached -> brief settle (500ms) then jump straight to JWXT CAS SSO
                                    if (portalAutoHopCount < JwxtSyncStateMachine.MAX_PORTAL_AUTO_HOPS &&
                                        totalAutoRedirects < JwxtSyncStateMachine.MAX_AUTO_REDIRECT_BUDGET
                                    ) {
                                        stage = SyncStage.VERIFYING_JWXT_SESSION
                                        if (presentationMode == AuthPresentationMode.NATIVE_GLASS) {
                                            nativeAuthStage = if (hasVisitedAuthLogin) {
                                                NativeAuthStage.COMPLETING_GATEWAY_HANDOFF
                                            } else {
                                                NativeAuthStage.PREPARING_AUTH
                                            }
                                        }
                                        scheduleManagedTimer(500L) {
                                            val activeWv = webViewRef ?: return@scheduleManagedTimer
                                            if (autoSyncEnabled &&
                                                !sessionVerified &&
                                                JwxtSyncStateMachine.classifyUrl(activeWv.url ?: currentUrl) == JwxtPageCategory.PORTAL_HOME
                                            ) {
                                                portalAutoHopCount += 1
                                                totalAutoRedirects += 1
                                                flushCookiesQuietly()
                                                val targetJwxtUrl = if (portalAutoHopCount == 1) {
                                                    JwxtOnlineImportConfig.JWXT_CASLOGIN_URL
                                                } else {
                                                    JwxtOnlineImportConfig.JWXT_ADMIN_URL
                                                }
                                                viewModel.logDiag(
                                                    "NAV",
                                                    "融合门户已加载，自动衔接教务系统 (#$portalAutoHopCount, totalRedir=$totalAutoRedirects)"
                                                )
                                                activeWv.loadUrl(targetJwxtUrl)
                                            }
                                        }
                                    } else {
                                        enterManualAssist(
                                            reasonLog = "门户自动跳转次数达上限(portal=$portalAutoHopCount, total=$totalAutoRedirects)",
                                            banner = "已到达学校门户，请手动点击进入「教务管理系统」并打开「我的课表」"
                                        )
                                    }
                                }
                                JwxtPageCategory.JWXT_HOME -> {
                                    flushCookiesQuietly()
                                    if (!sessionVerified) {
                                        // NEVER assume authenticated solely because login page disappeared -> verify via getXlzc
                                        probeJwxtSession(wv, reasonTag = "jwxt-home-finish")
                                    } else if (stage !in setOf(
                                            SyncStage.SYNCING_JSON_API,
                                            SyncStage.FALLBACK_API_SYNC,
                                            SyncStage.WAITING_SCHEDULE_READY,
                                            SyncStage.EXPORTING_EXCEL,
                                            SyncStage.PARSING
                                        )
                                    ) {
                                        startLocateSchedule(wv)
                                    }
                                }
                                JwxtPageCategory.JWXT_MODULE_SHELL -> {
                                    flushCookiesQuietly()
                                    val navigatedDuringExport = stage == SyncStage.EXPORTING_EXCEL &&
                                        !printSubpageExportAttempted &&
                                        (clickedPrintOnSchedulePage || !url.equals(exportOriginUrl, ignoreCase = true))
                                    if (!sessionVerified) {
                                        probeJwxtSession(wv, reasonTag = "module-shell-finish")
                                    } else if (navigatedDuringExport) {
                                        printSubpageExportAttempted = true
                                        viewModel.logUrlDiag("EXPORT", "打印跳转至模块页完成，重新注入 Stage2 Excel 导出检测", url)
                                        startPrintAndExport(wv, printSubpageOnly = true)
                                    } else if (stage in setOf(
                                            SyncStage.CHECKING_SESSION,
                                            SyncStage.AWAITING_USER_AUTH,
                                            SyncStage.VERIFYING_JWXT_SESSION,
                                            SyncStage.LOCATING_SCHEDULE
                                        )
                                    ) {
                                        // Entered module shell (e.g. /admin/indexMain/<id> after clicking 「我的课表」) -> wait for inner schedule iframe/controls
                                        startWaitScheduleReady(wv)
                                    }
                                }
                                JwxtPageCategory.JWXT_SCHEDULE_PAGE -> {
                                    flushCookiesQuietly()
                                    val navigatedDuringExport = stage == SyncStage.EXPORTING_EXCEL &&
                                        !printSubpageExportAttempted &&
                                        (JwxtSyncStateMachine.isPrintSubpageUrl(url) || clickedPrintOnSchedulePage || !url.equals(exportOriginUrl, ignoreCase = true))
                                    if (!sessionVerified) {
                                        probeJwxtSession(wv, reasonTag = "schedule-page-finish")
                                    } else if (navigatedDuringExport) {
                                        printSubpageExportAttempted = true
                                        viewModel.logUrlDiag("EXPORT", "打印跳转至课表/打印子页完成，重新注入 Stage2 Excel 导出检测", url)
                                        startPrintAndExport(wv, printSubpageOnly = true)
                                    } else if (stage in setOf(
                                            SyncStage.CHECKING_SESSION,
                                            SyncStage.AWAITING_USER_AUTH,
                                            SyncStage.VERIFYING_JWXT_SESSION,
                                            SyncStage.LOCATING_SCHEDULE
                                        )
                                    ) {
                                        startWaitScheduleReady(wv)
                                    }
                                }
                                JwxtPageCategory.JWXT_APP -> {
                                    flushCookiesQuietly()
                                    val navigatedDuringExport = stage == SyncStage.EXPORTING_EXCEL &&
                                        !printSubpageExportAttempted &&
                                        (JwxtSyncStateMachine.isPrintSubpageUrl(url) || clickedPrintOnSchedulePage || !url.equals(exportOriginUrl, ignoreCase = true))
                                    if (navigatedDuringExport) {
                                        printSubpageExportAttempted = true
                                        viewModel.logUrlDiag("EXPORT", "打印跳转至子页完成，重新注入 Stage2 Excel 导出检测", url)
                                        startPrintAndExport(wv, printSubpageOnly = true)
                                    } else if (!sessionVerified) {
                                        if (JwxtSyncStateMachine.isCasHandoffUrl(url)) {
                                            // Wait briefly for CAS ticket/caslogin page to finish its own redirect; if still parked, probe session!
                                            stage = SyncStage.VERIFYING_JWXT_SESSION
                                            viewModel.logUrlDiag("AUTH", "检测到教务 CAS 会话交接页，等待会话落定后自动核验", url)
                                            scheduleManagedTimer(1_000L) {
                                                val activeWv = webViewRef ?: return@scheduleManagedTimer
                                                if (autoSyncEnabled && !sessionVerified &&
                                                    JwxtOnlineImportConfig.extractDisplayHost(activeWv.url) == "tls.ccsut.cn"
                                                ) {
                                                    probeJwxtSession(activeWv, reasonTag = "cas-handoff-settle")
                                                }
                                            }
                                        } else {
                                            probeJwxtSession(wv, reasonTag = "jwxt-app-finish")
                                        }
                                    }
                                }
                                JwxtPageCategory.OTHER -> Unit
                            }
                        },
                        onPopupPrintPageFinished = { popupWv, url ->
                            if (autoSyncEnabled &&
                                stage == SyncStage.EXPORTING_EXCEL &&
                                !printSubpageExportAttempted &&
                                JwxtOnlineImportConfig.extractDisplayHost(url) == "tls.ccsut.cn"
                            ) {
                                printSubpageExportAttempted = true
                                val runId = nextRunId()
                                exportSubstepText = "已在打印窗口中定位 Excel 导出入口…"
                                viewModel.logUrlDiag("EXPORT", "弹窗打印页加载完成，尝试自动导出 Excel", url, "run=$runId")
                                popupWv.evaluateJavascript(
                                    JwxtAutoSyncScripts.buildPrintAndExportScript(
                                        runId = runId,
                                        printSubpageOnly = true
                                    ),
                                    null
                                )
                            }
                        },
                        onShortcutErrorFallback = { wv, fallbackUrl ->
                            viewModel.logDiag("NAV", "快捷入口加载异常，自动回退至教务系统标准入口")
                            statusBanner = "个人课表快捷入口暂不可用，已自动返回教务入口"
                            wv.loadUrl(fallbackUrl)
                        },
                        onSessionProbeResult = { probeToken, httpCode, retZero ->
                            val probeGuard = NativeAuthStateMachine.validateJwxtSyncBridgeCall(
                                currentPageUrl = webViewRef?.url,
                                callbackRunId = probeToken,
                                activeRunId = activeProbeToken
                            )
                            if (!probeGuard.allowed) {
                                viewModel.logDiag("SYNC_GUARD", "拦截非可信/过期会话核验回调: ${probeGuard.rejectReason}")
                                return@buildSyncWebView
                            }
                            cancelPendingPostAuthTimers()
                            viewModel.logDiag(
                                "AUTH",
                                "getXlzc 核验结果: token=$probeToken http=$httpCode retZero=$retZero postAuth=$hasVisitedAuthLogin retry=$sessionProbeRetryCount"
                            )
                            val wv = webViewRef ?: return@buildSyncWebView
                            if (retZero) {
                                flushCookiesQuietly()
                                sessionVerified = true
                                sessionProbeRetryCount = 0
                                postAuthAdminReloadCount = 0
                                locateScheduleAttempts = 0
                                directScheduleNavAttempted = false
                                clickedPrintOnSchedulePage = false
                                printSubpageExportAttempted = false
                                nativeAuthStage = NativeAuthStage.SYNCING_SCHEDULE
                                viewModel.logDiag("NAV", "教务会话核验通过，优先启动 L1 同源 JSON API 同步")
                                startL1JsonApiSync(wv, allowAutoDegradeToL2 = true)
                            } else {
                                sessionVerified = false
                                val decision = JwxtSyncStateMachine.evaluatePostAuthProbeFailure(
                                    hasVisitedAuthLogin = hasVisitedAuthLogin,
                                    httpCode = httpCode,
                                    retryCount = sessionProbeRetryCount,
                                    postAuthAdminReloadCount = postAuthAdminReloadCount,
                                    totalAutoRedirects = totalAutoRedirects,
                                    currentUrl = wv.url ?: currentUrl
                                )
                                viewModel.logDiag("AUTH", "会话核验未通过决策: action=${decision.action} | ${decision.reason}")
                                when (decision.action) {
                                    PostAuthProbeAction.RETRY_PROBE -> {
                                        sessionProbeRetryCount += 1
                                        stage = SyncStage.VERIFYING_JWXT_SESSION
                                        scheduleManagedTimer(decision.delayMs) {
                                            val activeWv = webViewRef ?: return@scheduleManagedTimer
                                            if (autoSyncEnabled && !sessionVerified &&
                                                JwxtSyncStateMachine.isTrustedJwxtOrigin(activeWv.url)
                                            ) {
                                                probeJwxtSession(activeWv, reasonTag = "post-auth-retry-$sessionProbeRetryCount")
                                            }
                                        }
                                    }
                                    PostAuthProbeAction.RELOAD_JWXT_ADMIN -> {
                                        postAuthAdminReloadCount += 1
                                        totalAutoRedirects += 1
                                        sessionProbeRetryCount += 1
                                        stage = SyncStage.VERIFYING_JWXT_SESSION
                                        flushCookiesQuietly()
                                        scheduleManagedTimer(decision.delayMs) {
                                            val activeWv = webViewRef ?: return@scheduleManagedTimer
                                            if (autoSyncEnabled && !sessionVerified) {
                                                activeWv.loadUrl(JwxtOnlineImportConfig.JWXT_CASLOGIN_URL)
                                            }
                                        }
                                    }
                                    PostAuthProbeAction.REDIRECT_TO_PORTAL_AUTH -> {
                                        totalAutoRedirects += 1
                                        stage = SyncStage.AWAITING_USER_AUTH
                                        if (presentationMode == AuthPresentationMode.NATIVE_GLASS) {
                                            nativeAuthStage = NativeAuthStage.PREPARING_AUTH
                                        }
                                        wv.loadUrl(JwxtOnlineImportConfig.PORTAL_URL)
                                    }
                                    PostAuthProbeAction.FALLBACK_MANUAL_ASSIST -> {
                                        enterManualAssist(
                                            reasonLog = decision.reason,
                                            banner = "登录后教务会话暂未就绪，已保留登录状态并切换手动辅助模式，您可直接点击「教务系统」或改用本地 Excel 导入"
                                        )
                                    }
                                }
                            }
                        },
                        onL1SyncSuccess = { runId, xnxq, zclistJson, kbJson, usedPath ->
                            val syncGuard = NativeAuthStateMachine.validateJwxtSyncBridgeCall(
                                currentPageUrl = webViewRef?.url,
                                callbackRunId = runId,
                                activeRunId = syncRunId
                            )
                            if (!syncGuard.allowed) {
                                viewModel.logDiag("SYNC_GUARD", "拦截非可信/过期 L1 响应: ${syncGuard.rejectReason}")
                                return@buildSyncWebView
                            }
                            val allowDegrade = l1AllowAutoDegrade
                            cancelInPageAutomation(webViewRef)
                            stage = SyncStage.PARSING
                            viewModel.logDiag(
                                "L1",
                                "收到 L1 同源 JSON 响应 (path=$usedPath, xnxq=$xnxq, zcLen=${zclistJson.length}B, kbLen=${kbJson.length}B)"
                            )
                            viewModel.handleOnlineApiSyncPayload(
                                xnxq = xnxq,
                                zclistJson = zclistJson,
                                kbJson = kbJson,
                                allowAutoCommit = true,
                                usedPath = usedPath,
                                onDegradeToL2 = if (allowDegrade && autoSyncEnabled) {
                                    { reason ->
                                        val activeWv = webViewRef
                                        if (activeWv != null && autoSyncEnabled) {
                                            startL2ExcelFallback(
                                                wv = activeWv,
                                                reasonLog = reason,
                                                bannerHint = "JSON 接口返回异常（$reason），正在自动切换至网页 Excel 导出…"
                                            )
                                        } else {
                                            enterManualAssist(
                                                reasonLog = reason,
                                                banner = "自动同步降级未完成（$reason），已切至手动辅助模式"
                                            )
                                        }
                                    }
                                } else {
                                    null
                                }
                            )
                        },
                        onL1SyncFailure = { runId, kind, httpStatus, finalUrl, snippet ->
                            val syncGuard = NativeAuthStateMachine.validateJwxtSyncBridgeCall(
                                currentPageUrl = webViewRef?.url,
                                callbackRunId = runId,
                                activeRunId = syncRunId
                            )
                            if (!syncGuard.allowed) {
                                viewModel.logDiag("SYNC_GUARD", "拦截非可信/过期 L1 失败回调: ${syncGuard.rejectReason}")
                                return@buildSyncWebView
                            }
                            cancelPendingPostAuthTimers()
                            val decision = JwxtSyncStateMachine.classifyL1Failure(
                                httpStatus = httpStatus,
                                finalResponseUrl = finalUrl,
                                responseBodySnippet = snippet,
                                errorKind = kind
                            )
                            viewModel.logDiag(
                                "L1",
                                "L1 同源接口失败分类: cat=${decision.category} action=${decision.action} | ${decision.diagReason}"
                            )
                            val activeWv = webViewRef
                            when (decision.action) {
                                L1FailureAction.PROMPT_RELOGIN -> {
                                    cancelInPageAutomation(activeWv)
                                    sessionVerified = false
                                    autoSyncEnabled = true
                                    stage = SyncStage.AWAITING_USER_AUTH
                                    statusBanner = decision.userMessage
                                    nativeFeedback = decision.userMessage
                                    nativeFeedbackIsError = true
                                    if (presentationMode == AuthPresentationMode.NATIVE_GLASS && activeWv != null) {
                                        nativeAuthStage = NativeAuthStage.PREPARING_AUTH
                                        activeWv.loadUrl(JwxtOnlineImportConfig.PORTAL_URL)
                                    }
                                    viewModel.logDiag("AUTH", "L1 确认教务会话已失效，停止自动重试并提示重新认证")
                                }
                                L1FailureAction.DEGRADE_TO_L2_EXCEL -> {
                                    if (l1AllowAutoDegrade && autoSyncEnabled && activeWv != null) {
                                        startL2ExcelFallback(
                                            wv = activeWv,
                                            reasonLog = decision.diagReason,
                                            bannerHint = decision.userMessage
                                        )
                                    } else {
                                        enterManualAssist(
                                            reasonLog = decision.diagReason,
                                            banner = "${decision.userMessage} 您可在页面手动导出或改用本地 Excel 导入"
                                        )
                                    }
                                }
                            }
                        },
                        onCalendarMetaEnriched = { _, xnxq, zclistJson ->
                            if (!JwxtSyncStateMachine.isTrustedJwxtOrigin(webViewRef?.url)) {
                                viewModel.logDiag("SYNC_GUARD", "拦截非同源校历元信息回调")
                                return@buildSyncWebView
                            }
                            if (sessionVerified && xnxq.isNotBlank() && zclistJson.isNotBlank()) {
                                viewModel.recordL2CalendarMetaEnrichment(xnxq, zclistJson)
                            }
                        },
                        onScheduleLocated = { runId, outcome, diag ->
                            val locGuard = NativeAuthStateMachine.validateJwxtSyncBridgeCall(
                                currentPageUrl = webViewRef?.url,
                                callbackRunId = runId,
                                activeRunId = syncRunId
                            )
                            if (!locGuard.allowed || !autoSyncEnabled || stage != SyncStage.LOCATING_SCHEDULE) {
                                return@buildSyncWebView
                            }
                            viewModel.logDiag("NAV", "自动定位「我的课表」: outcome=$outcome | $diag")
                            val wv = webViewRef ?: return@buildSyncWebView
                            when (outcome) {
                                "clicked_menu_nav" -> {
                                    // Informational progress log: clicked 「我的课表」 on /admin; keep waiting for iframe load or navigation
                                }
                                "already_in_frame", "clicked_menu_iframe" -> {
                                    startWaitScheduleReady(wv)
                                }
                                else -> {
                                    if (!directScheduleNavAttempted) {
                                        directScheduleNavAttempted = true
                                        viewModel.logDiag("NAV", "教务主页未直接呈现课表 iframe，回退访问官方个人课表入口 queryKbForXsd")
                                        wv.loadUrl(JwxtSyncStateMachine.JWXT_QUERY_KB_URL)
                                    } else {
                                        enterManualAssist(
                                            reasonLog = "定位「我的课表」失败 ($outcome)",
                                            banner = "未能自动进入「我的课表」，请在页面中手动点击「我的课表」并导出 Excel"
                                        )
                                    }
                                }
                            }
                        },
                        onScheduleReady = { runId, ready, diag ->
                            val readyGuard = NativeAuthStateMachine.validateJwxtSyncBridgeCall(
                                currentPageUrl = webViewRef?.url,
                                callbackRunId = runId,
                                activeRunId = syncRunId
                            )
                            if (!readyGuard.allowed || !autoSyncEnabled || stage != SyncStage.WAITING_SCHEDULE_READY) {
                                return@buildSyncWebView
                            }
                            viewModel.logDiag("DOM", "个人课表就绪检测: ready=$ready | $diag")
                            val wv = webViewRef ?: return@buildSyncWebView
                            if (ready) {
                                startPrintAndExport(wv, printSubpageOnly = false)
                            } else if (!directScheduleNavAttempted &&
                                JwxtSyncStateMachine.classifyUrl(wv.url ?: currentUrl) == JwxtPageCategory.JWXT_MODULE_SHELL
                            ) {
                                directScheduleNavAttempted = true
                                stage = SyncStage.LOCATING_SCHEDULE
                                viewModel.logDiag("NAV", "模块页未检测到个人课表控件，回退直接打开官方个人课表入口 queryKbForXsd")
                                wv.loadUrl(JwxtSyncStateMachine.JWXT_QUERY_KB_URL)
                            } else {
                                enterManualAssist(
                                    reasonLog = "等待课表数据/打印入口加载超时 ($diag)",
                                    banner = "课表或导出控件加载超时，已切换手动辅助模式，您可直接点击页面「打印」导出 Excel"
                                )
                            }
                        },
                        onExportStep = { runId, step, diag ->
                            val expGuard = NativeAuthStateMachine.validateJwxtSyncBridgeCall(
                                currentPageUrl = webViewRef?.url,
                                callbackRunId = runId,
                                activeRunId = syncRunId
                            )
                            if (!expGuard.allowed || !autoSyncEnabled) {
                                return@buildSyncWebView
                            }
                            viewModel.logDiag("EXPORT", "打印/导出自动化步骤: step=$step | $diag")
                            val wv = webViewRef
                            when (step) {
                                "clicked_print" -> {
                                    clickedPrintOnSchedulePage = true
                                    exportSubstepText = "已点击「打印」，正在等待打印报表页面加载…"
                                }
                                "clicked_direct_excel" -> {
                                    // May either start download directly OR open a Raqsoft 「打印报表页面」 modal;
                                    // keep exportDownloadPending=false until report icon is clicked or direct_excel_no_modal fires
                                    clickedPrintOnSchedulePage = true
                                    exportSubstepText = "已触发课表打印/导出入口，等待报表或文件响应…"
                                }
                                "report_iframe_detected" -> {
                                    exportDownloadPending = false
                                    exportSubstepText = "已打开打印报表页面，等待课表渲染并定位 Excel 图标…"
                                }
                                "clicked_report_excel" -> {
                                    // Do NOT start download timeout yet: Raqsoft opens 「导出Excel设置」 dialog first
                                    exportDownloadPending = false
                                    exportSubstepText = "已点击报表 Excel 图标，等待「导出Excel设置」弹窗…"
                                }
                                "excel_settings_dialog_detected" -> {
                                    exportDownloadPending = false
                                    exportSubstepText = "已检测到「导出Excel设置」弹窗，正在选择 xlsx 与不分页…"
                                }
                                "excel_settings_configured" -> {
                                    exportDownloadPending = false
                                    exportSubstepText = "已选定 xlsx + 不分页（不导出公式），正在确认导出…"
                                }
                                "clicked_excel_settings_confirm" -> {
                                    // Requirement: start the file download timeout timer ONLY after clicking 「确定」!
                                    exportDownloadPending = true
                                    exportSubstepText = "已点击「确定」触发 xlsx 导出，等待课表文件下载…"
                                }
                                "excel_settings_not_found" -> {
                                    // Either direct download already in flight or dialog structure changed; wait briefly via download timer
                                    exportDownloadPending = true
                                    exportSubstepText = "未检测到导出设置弹窗，等待直接下载响应…"
                                }
                                "clicked_subpage_export_menu" -> {
                                    exportSubstepText = "已点击打印页「导出」入口，正在定位 Excel 选项…"
                                }
                                "clicked_print_excel", "clicked_subpage_excel" -> {
                                    exportDownloadPending = true
                                    exportSubstepText = "已触发官方 Excel 导出，等待课表文件下载…"
                                }
                                "direct_excel_no_modal" -> {
                                    // Direct button did not open any report modal and no download arrived within 12s
                                    enterManualAssist(
                                        reasonLog = "触发导出入口后未打开报表弹窗且未收到文件下载 ($diag)",
                                        banner = "未检测到自动下载文件，已保留当前页面，请手动点击页面导出图标或改用本地导入"
                                    )
                                }
                                "report_excel_not_found" -> {
                                    // Keep the already-open 「打印报表页面」 modal intact so user can tap the green Excel icon directly
                                    enterManualAssist(
                                        reasonLog = "打印报表页面未定位到 Excel 图标 ($diag)",
                                        banner = "已打开打印报表页面，未能自动定位绿色 Excel 图标，请直接点击工具栏最左侧绿色 Excel 图标下载"
                                    )
                                }
                                "no_print_or_export", "print_submenu_not_found", "subpage_excel_not_found" -> {
                                    val curCat = JwxtSyncStateMachine.classifyUrl(wv?.url ?: currentUrl)
                                    if (!directScheduleNavAttempted && wv != null &&
                                        (curCat == JwxtPageCategory.JWXT_HOME || curCat == JwxtPageCategory.JWXT_MODULE_SHELL)
                                    ) {
                                        directScheduleNavAttempted = true
                                        stage = SyncStage.LOCATING_SCHEDULE
                                        viewModel.logDiag("EXPORT", "当前视图未定位到打印导出入口，尝试直接打开 queryKbForXsd")
                                        wv.loadUrl(JwxtSyncStateMachine.JWXT_QUERY_KB_URL)
                                    } else {
                                        enterManualAssist(
                                            reasonLog = "未定位到官方打印/Excel导出入口 ($step | $diag)",
                                            banner = "未能自动定位报表 Excel 图标，已保留当前页面，请直接点击工具栏绿色 Excel 图标下载"
                                        )
                                    }
                                }
                            }
                        },
                        onDownloadIntercepted = { fingerprint ->
                            val nowMs = System.currentTimeMillis()
                            val accept = JwxtSyncStateMachine.shouldAcceptDownloadTrigger(
                                downloadOrParseInFlight = downloadInFlight || state.isParsing,
                                lastAcceptedAtMs = lastDownloadAcceptedAtMs,
                                nowMs = nowMs,
                                lastFingerprint = lastDownloadFingerprint,
                                currentFingerprint = fingerprint
                            )
                            if (accept) {
                                downloadInFlight = true
                                lastDownloadAcceptedAtMs = nowMs
                                lastDownloadFingerprint = fingerprint
                                cancelInPageAutomation(webViewRef)
                                stage = SyncStage.PARSING
                            } else {
                                viewModel.logDiag("GUARD", "检测到重复下载触发，已自动忽略 ($fingerprint)")
                            }
                            accept
                        },
                        onSameOriginBinaryExport = { dataUrl, fileName, originTag ->
                            if (!JwxtSyncStateMachine.isTrustedJwxtOrigin(webViewRef?.url ?: currentUrl)) {
                                viewModel.logDiag("SYNC_GUARD", "拦截非同源二进制导出回调 ($originTag)")
                                return@buildSyncWebView
                            }
                            cancelInPageAutomation(webViewRef)
                            stage = SyncStage.PARSING
                            viewModel.logDiag("DOWNLOAD", "收到同源导出二进制 ($originTag), file=$fileName")
                            viewModel.handleOnlineExcelBlob(
                                dataUrl = dataUrl,
                                suggestedFileName = fileName,
                                allowAutoCommit = true
                            )
                        },
                        onSameOriginBinaryError = { reason, fallbackHint ->
                            if (!JwxtSyncStateMachine.isTrustedJwxtOrigin(webViewRef?.url ?: currentUrl)) {
                                viewModel.logDiag("SYNC_GUARD", "拦截非同源二进制导出异常回调")
                                return@buildSyncWebView
                            }
                            downloadInFlight = false
                            viewModel.logDiag("DOWNLOAD", "同源二进制导出失败: $reason ($fallbackHint)")
                            enterManualAssist(
                                reasonLog = "同源二进制导出失败 ($reason/$fallbackHint)",
                                banner = "自动下载受限（$reason），已切至手动模式，您可手动导出或点击右上角改用系统浏览器 / 本地导入"
                            )
                        },
                        onHttpDownloadFallback = { url, userAgent, disposition, mimeType ->
                            if (!JwxtOnlineImportConfig.isTrustedDownloadUrl(url)) {
                                downloadInFlight = false
                                viewModel.logUrlDiag("SYNC_GUARD", "拦截非学校 HTTPS 下载地址", url)
                                return@buildSyncWebView
                            }
                            cancelInPageAutomation(webViewRef)
                            stage = SyncStage.PARSING
                            viewModel.logUrlDiag("DOWNLOAD", "HttpURLConnection 备用下载", url, "mime=$mimeType")
                            viewModel.handleOnlineExcelHttp(
                                url = url,
                                cookieProvider = { target -> CookieManager.getInstance().getCookie(target) },
                                userAgent = userAgent,
                                referer = currentUrl,
                                contentDisposition = disposition,
                                mimeType = mimeType,
                                allowAutoCommit = true
                            )
                        },
                        onRenderDiagReport = { summary ->
                            val pageHost = JwxtOnlineImportConfig.extractDisplayHost(webViewRef?.url ?: currentUrl)
                            if (JwxtOnlineImportConfig.isOfficialSchoolHost(pageHost)) {
                                viewModel.logDiag("DOM", summary)
                            }
                        }
                    ).also { wv ->
                        webViewRef = wv
                        viewModel.logUrlDiag("NAV", "初始化会话检测", JwxtOnlineImportConfig.JWXT_ADMIN_URL)
                        wv.loadUrl(JwxtOnlineImportConfig.JWXT_ADMIN_URL)
                    }
                }
            )

            if (showAutoOverlay) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(glassColors.canvasMid.copy(alpha = 0.88f)),
                    contentAlignment = Alignment.Center
                ) {
                    LiquidGlassSurface(
                        modifier = Modifier.padding(horizontal = 28.dp),
                        shape = RoundedCornerShape(26.dp),
                        style = GlassSurfaceStyle.ELEVATED,
                        elevation = 14.dp,
                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 24.dp)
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
                                text = when (stage) {
                                    SyncStage.CHECKING_SESSION -> "正在检测登录状态…"
                                    SyncStage.VERIFYING_JWXT_SESSION -> "正在核验教务会话…"
                                    SyncStage.SYNCING_JSON_API -> "正在通过教务接口快速同步课表…"
                                    SyncStage.LOCATING_SCHEDULE -> "正在自动进入「我的课表」…"
                                    SyncStage.WAITING_SCHEDULE_READY -> "正在等待课表与导出控件加载…"
                                    SyncStage.EXPORTING_EXCEL -> exportSubstepText ?: "正在自动操作「打印」并导出 Excel…"
                                    SyncStage.FALLBACK_API_SYNC -> "正在读取教务课表数据…"
                                    else -> "正在解析与校验课表…"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                color = glassColors.textPrimary
                            )
                            Text(
                                text = "如长时间停留或页面需要额外交互，可随时切换手动操作或查看脱敏日志",
                                style = MaterialTheme.typography.bodySmall,
                                color = glassColors.textSecondary
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                LiquidGlassButton(
                                    text = "手动操作",
                                    primary = false,
                                    height = 38.dp,
                                    onClick = {
                                        enterManualAssist(
                                            reasonLog = "用户从加载遮罩切换为手动操作",
                                            banner = "已切换至手动辅助模式：您可直接操作页面并点击导出"
                                        )
                                    }
                                )
                                LiquidGlassButton(
                                    text = "脱敏日志",
                                    primary = false,
                                    height = 38.dp,
                                    onClick = { showDiagSheet = true }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

        // V1.4.0 Native Liquid Glass Authentication & Fast-Sync Overlay (covers WebView seamlessly)
        if (presentationMode == AuthPresentationMode.NATIVE_GLASS) {
            val (nativeTitle, nativeDetail) = when (nativeAuthStage) {
                NativeAuthStage.CHECKING_EXISTING_SESSION ->
                    "正在检测已有登录会话…" to "若本地登录态仍然有效，将直接极速同步课表（无需重新登录）"
                NativeAuthStage.PREPARING_AUTH ->
                    "正在连接学校统一身份认证…" to "正在准备安全认证通道，正常过程不展示网页跳转"
                NativeAuthStage.COMPLETING_GATEWAY_HANDOFF ->
                    "认证已通过，正在自动接入教务系统…" to "正在自动完成校园网关与教务会话建立，无需手动点击「教务系统」"
                NativeAuthStage.SYNCING_SCHEDULE -> when (stage) {
                    SyncStage.SYNCING_JSON_API -> "正在通过 L1 接口极速同步课表…" to "自动拉取课程安排、官方开学日期、总周数与作息时间表"
                    SyncStage.LOCATING_SCHEDULE,
                    SyncStage.WAITING_SCHEDULE_READY,
                    SyncStage.EXPORTING_EXCEL -> "正在通过备用导出通道获取课表…" to (exportSubstepText ?: "自动完成官方课表导出并解析")
                    else -> "正在解析与校验课表数据…" to "核对冲突并保护您的手动修改记录"
                }
                else -> "长沙工业学院统一身份认证" to ""
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
            ) {
                LiquidGlassBackdrop()
                NativeAuthPanel(
                    stage = nativeAuthStage,
                    syncStatusTitle = nativeTitle,
                    syncStatusDetail = nativeDetail,
                    accountInput = accountInput,
                    onAccountChange = {
                        accountInput = it
                        if (nativeFeedbackIsError) nativeFeedback = null
                    },
                    smsCodeInput = smsCodeInput,
                    onSmsCodeChange = {
                        smsCodeInput = it
                        if (nativeFeedbackIsError) nativeFeedback = null
                    },
                    rememberAccount = state.rememberAuthAccount,
                    onRememberAccountChange = { checked ->
                        viewModel.setRememberAuthAccount(checked, accountInput)
                    },
                    cooldownRemainingSeconds = cooldownRemainingSeconds,
                    isExecutionKeyReady = casExecutionKey.isNotBlank(),
                    feedbackMessage = nativeFeedback ?: state.errorMessage,
                    isErrorFeedback = nativeFeedbackIsError || !state.errorMessage.isNullOrBlank(),
                    onSendSmsCode = { requestNativeSmsCode() },
                    onSubmitLogin = { submitNativeSmsLogin() },
                    onRetryConnect = {
                        nativeFeedback = null
                        nativeFeedbackIsError = false
                        casExecutionKey = ""
                        smsCodeInput = ""
                        nativeAuthStage = NativeAuthStage.CHECKING_EXISTING_SESSION
                        webViewRef?.loadUrl(JwxtOnlineImportConfig.JWXT_ADMIN_URL)
                    },
                    onSwitchToOfficialWebView = {
                        switchToOfficialWebView(
                            reasonLog = "用户主动切换官方网页登录",
                            banner = "已切换至官方网页登录（支持密码、短信与滑块验证），认证成功后将自动同步课表",
                            fallbackStage = NativeAuthStage.NATIVE_UNAVAILABLE_FALLBACK
                        )
                    },
                    onSwitchToLocalExcel = {
                        smsCodeInput = ""
                        onSwitchToLocalExcel()
                    },
                    onClearLocalSession = {
                        clearLocalSessionAndRestart(stayInNativeMode = true)
                    },
                    onOpenDiagLog = { showDiagSheet = true },
                    onClose = {
                        smsCodeInput = ""
                        onClose()
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                )
            }
        }
    }

    // Sanitized Diagnostic Log BottomSheet
    if (showDiagSheet) {
        var diagRefreshTick by remember { mutableIntStateOf(0) }
        val events = remember(diagRefreshTick, showDiagSheet) { viewModel.diagnosticLog.snapshot() }
        ModalBottomSheet(
            onDismissRequest = {
                showDiagSheet = false
                copiedNotice = false
            },
            containerColor = glassColors.sheetFillTop,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            dragHandle = { GlassSheetHandle() }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "脱敏诊断日志 (${events.size})",
                            style = MaterialTheme.typography.titleMedium,
                            color = glassColors.textPrimary
                        )
                        Text(
                            text = "不含账号、密码、验证码、Cookie 与 Token",
                            style = MaterialTheme.typography.labelSmall,
                            color = glassColors.textSecondary
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        LiquidGlassButton(
                            text = "采集渲染",
                            primary = false,
                            height = 36.dp,
                            onClick = {
                                webViewRef?.let { wv ->
                                    collectSanitizedRenderDiagnostics(wv)
                                    mainHandler.postDelayed({ diagRefreshTick++ }, 250L)
                                }
                            }
                        )
                        LiquidGlassButton(
                            text = if (copiedNotice) "已复制" else "复制",
                            icon = Icons.Rounded.ContentCopy,
                            primary = true,
                            height = 36.dp,
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("sync_diag_log", viewModel.diagnosticLog.exportText()))
                                copiedNotice = true
                            }
                        )
                    }
                }
                LiquidGlassDivider()
                LiquidGlassSurface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(340.dp),
                    shape = RoundedCornerShape(18.dp),
                    style = GlassSurfaceStyle.CARD,
                    elevation = 0.dp,
                    contentPadding = PaddingValues(12.dp)
                ) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(events) { ev ->
                            Text(
                                text = "[${ev.timestamp}] [${ev.category}] ${ev.message}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                color = glassColors.textPrimary
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Collects strictly sanitized viewport & DOM structure counts (zero form values,
 * zero user text, zero cookies/tokens) to diagnose blank-page / layout issues.
 */
private fun collectSanitizedRenderDiagnostics(wv: WebView) {
    val js = """
        (function() {
            try {
                var root = document.querySelector('app-root');
                var rootRect = root ? root.getBoundingClientRect() : null;
                var pre = document.querySelector('.preloader');
                var preStyle = pre ? window.getComputedStyle(pre) : null;
                var inputs = document.querySelectorAll('input').length;
                var buttons = document.querySelectorAll('button').length;
                var forms = document.querySelectorAll('form').length;
                var iframes = document.querySelectorAll('iframe').length;
                var summary = 'ready=' + document.readyState
                    + ' vp=' + window.innerWidth + 'x' + window.innerHeight
                    + ' doc=' + document.documentElement.clientWidth + 'x' + document.documentElement.clientHeight
                    + ' scrollH=' + document.documentElement.scrollHeight
                    + ' appRoot=' + (rootRect ? Math.round(rootRect.width) + 'x' + Math.round(rootRect.height) + '(ch=' + root.childElementCount + ')' : 'none')
                    + ' preloader=' + (preStyle ? preStyle.display + '/' + preStyle.opacity : 'none')
                    + ' inputs=' + inputs + ' btns=' + buttons + ' forms=' + forms + ' iframes=' + iframes
                    + ' tac=' + (typeof window.TAC);
                JwxtSyncBridge.reportRenderDiag(summary);
            } catch (e) {
                JwxtSyncBridge.reportRenderDiag('diag-err=' + String(e && e.message ? e.message : e));
            }
        })();
    """.trimIndent()
    wv.evaluateJavascript(js, null)
}

@SuppressLint("SetJavaScriptEnabled")
private fun buildSyncWebView(
    context: Context,
    mainHandler: Handler,
    viewModel: ImportViewModel,
    popupWebViews: MutableList<WebView>,
    onAuthPageInspected: (requestId: Int, hasVisibleChallenge: Boolean, executionKey: String, bodySnippet: String, wasAfterSubmit: Boolean) -> Unit,
    onSendSmsResult: (requestId: Int, httpStatus: Int, retryAfterSec: Int, snippet: String, kind: String) -> Unit,
    onLoginSubmitDispatched: (requestId: Int, ok: Boolean, reason: String) -> Unit,
    onUrlChanged: (url: String, canGoBack: Boolean) -> Unit,
    onProgress: (Int) -> Unit,
    onSslBlocked: (host: String) -> Unit,
    onMainFrameLoadError: (url: String?, errorCode: Int, description: String) -> Unit,
    onPageFinished: (wv: WebView, url: String) -> Unit,
    onPopupPrintPageFinished: (popupWv: WebView, url: String) -> Unit,
    onShortcutErrorFallback: (wv: WebView, fallbackUrl: String) -> Unit,
    onSessionProbeResult: (probeToken: Int, httpStatus: Int, retZero: Boolean) -> Unit,
    onL1SyncSuccess: (runId: Int, xnxq: String, zclistJson: String, kbJson: String, usedPath: String) -> Unit,
    onL1SyncFailure: (runId: Int, kind: String, httpStatus: Int, finalUrl: String, snippet: String) -> Unit,
    onCalendarMetaEnriched: (runId: Int, xnxq: String, zclistJson: String) -> Unit,
    onScheduleLocated: (runId: Int, outcome: String, diag: String) -> Unit,
    onScheduleReady: (runId: Int, ready: Boolean, diag: String) -> Unit,
    onExportStep: (runId: Int, step: String, diag: String) -> Unit,
    onDownloadIntercepted: (fingerprint: String) -> Boolean,
    onSameOriginBinaryExport: (dataUrl: String, fileName: String, originTag: String) -> Unit,
    onSameOriginBinaryError: (reason: String, fallbackHint: String) -> Unit,
    onHttpDownloadFallback: (url: String, userAgent: String?, disposition: String?, mimeType: String?) -> Unit,
    onRenderDiagReport: (summary: String) -> Unit
): WebView {
    if (BuildConfig.DEBUG) {
        WebView.setWebContentsDebuggingEnabled(true)
    }
    val webView = WebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        setBackgroundColor(Color.WHITE)
    }
    val cookieManager = CookieManager.getInstance()
    cookieManager.setAcceptCookie(true)
    cookieManager.setAcceptThirdPartyCookies(webView, true)

    val defaultUa = WebSettings.getDefaultUserAgent(context)
    val standardMobileUa = buildStandardMobileUserAgent(defaultUa)
    viewModel.logDiag("WEB", "WebView 初始化: uaMode=standard-mobile mixedContent=COMPATIBILITY_MODE thirdPartyCookie=true")

    webView.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        javaScriptCanOpenWindowsAutomatically = true
        setSupportMultipleWindows(true)
        useWideViewPort = true
        loadWithOverviewMode = true
        setSupportZoom(true)
        builtInZoomControls = true
        displayZoomControls = false
        textZoom = 100
        userAgentString = standardMobileUa
        // Match Chrome's compatibility mode for passive mixed content while keeping strict SSL cert verification
        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        allowFileAccess = false
        allowContentAccess = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            isAlgorithmicDarkeningAllowed = false
        }
    }

    val sharedBridge = JwxtSyncBridge(
        mainHandler = mainHandler,
        onAuthPageInspected = onAuthPageInspected,
        onSendSmsResult = onSendSmsResult,
        onLoginSubmitDispatched = onLoginSubmitDispatched,
        onSessionProbeResult = onSessionProbeResult,
        onL1SyncSuccess = onL1SyncSuccess,
        onL1SyncFailure = onL1SyncFailure,
        onCalendarMetaEnriched = onCalendarMetaEnriched,
        onScheduleLocated = onScheduleLocated,
        onScheduleReady = onScheduleReady,
        onExportStep = onExportStep,
        onBinaryExportReady = onSameOriginBinaryExport,
        onBinaryExportFailed = onSameOriginBinaryError,
        onRenderDiagReport = onRenderDiagReport
    )
    webView.addJavascriptInterface(sharedBridge, "JwxtSyncBridge")

    fun handleWebViewDownload(
        sourceWebView: WebView,
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimetype: String?,
        contentLength: Long,
        originTag: String
    ) {
        val safeName = JwxtOnlineImportConfig.extractFileNameFromDisposition(
            contentDisposition = contentDisposition,
            fallbackUrl = url,
            mimeType = mimetype
        )
        val fingerprint = "${JwxtOnlineImportConfig.sanitizeUrlForDisplay(url)}|$safeName|$contentLength"
        if (!onDownloadIntercepted(fingerprint)) {
            return
        }
        viewModel.logUrlDiag(
            "DOWNLOAD",
            "DownloadListener 触发 ($originTag)",
            url,
            "mime=$mimetype len=$contentLength file=$safeName"
        )

        val currentHost = JwxtOnlineImportConfig.extractDisplayHost(sourceWebView.url ?: webView.url)
        val downloadHost = JwxtOnlineImportConfig.extractDisplayHost(url)
        val isBlob = JwxtOnlineImportConfig.isBlobUrl(url)
        val canSameOriginFetch = isBlob ||
            (JwxtOnlineImportConfig.isHttpsUrl(url) && currentHost.isNotEmpty() && currentHost == downloadHost)

        if (canSameOriginFetch) {
            // Preferred: fetch inside the SAME WebView session so HttpOnly cookies, blob URLs & aTrust session stay intact
            val fetchTargetWv = if (isBlob) sourceWebView else webView
            val escapedUrl = url.replace("\\", "\\\\").replace("'", "\\'")
            val escapedName = safeName.replace("'", "")
            val js = """
                (function() {
                    fetch('$escapedUrl', { credentials: 'include' })
                      .then(function(resp) {
                          if (!resp.ok) {
                              throw new Error('HTTP ' + resp.status);
                          }
                          return resp.blob();
                      })
                      .then(function(blob) {
                          var reader = new FileReader();
                          reader.onloadend = function() {
                              if (reader.result) {
                                  JwxtSyncBridge.reportBinaryExport(String(reader.result), '$escapedName', '$originTag');
                              } else {
                                  JwxtSyncBridge.reportBinaryExportError('导出内容为空', 'empty');
                              }
                          };
                          reader.onerror = function() {
                              JwxtSyncBridge.reportBinaryExportError('FileReader 读取失败', 'reader');
                          };
                          reader.readAsDataURL(blob);
                      })
                      .catch(function(e) {
                          JwxtSyncBridge.reportBinaryExportError(String(e && e.message ? e.message : e), 'fetch-failed');
                      });
                })();
            """.trimIndent()
            fetchTargetWv.evaluateJavascript(js, null)
        } else if (JwxtOnlineImportConfig.isHttpsUrl(url)) {
            onHttpDownloadFallback(url, userAgent, contentDisposition, mimetype)
        } else {
            onSameOriginBinaryError("不支持非 HTTPS 下载链接", "non-https")
        }
    }

    webView.webViewClient = object : WebViewClient() {
        private var currentMainFrameFailed = false

        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            val targetUrl = request?.url?.toString() ?: return false
            if (request.isForMainFrame) {
                viewModel.logUrlDiag("NAV", "redirect/nav", targetUrl)
            }
            if (JwxtOnlineImportConfig.isAllowedWebViewNavigationUrl(targetUrl)) {
                return false
            }
            viewModel.logUrlDiag("GUARD", "blocked_untrusted_nav", targetUrl)
            return true
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            super.onPageStarted(view, url, favicon)
            currentMainFrameFailed = false
            if (url != null) {
                viewModel.logUrlDiag("PAGE", "onPageStarted", url)
                onUrlChanged(url, view?.canGoBack() == true)
            }
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            super.onPageFinished(view, url)
            if (currentMainFrameFailed) {
                return
            }
            if (view != null && url != null) {
                onUrlChanged(url, view.canGoBack())
                onPageFinished(view, url)
            }
        }

        override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
            // Security requirement: NEVER ignore HTTPS certificate errors
            handler?.cancel()
            val host = JwxtOnlineImportConfig.extractDisplayHost(error?.url).ifEmpty { "当前站点" }
            viewModel.logDiag("SSL", "HTTPS 证书校验失败，已拒绝继续 host=$host primaryError=${error?.primaryError}")
            onSslBlocked(host)
        }

        override fun onReceivedHttpError(
            view: WebView?,
            request: WebResourceRequest?,
            errorResponse: WebResourceResponse?
        ) {
            super.onReceivedHttpError(view, request, errorResponse)
            val url = request?.url?.toString()
            val code = errorResponse?.statusCode ?: 0
            val isMain = request?.isForMainFrame == true
            viewModel.logUrlDiag(
                if (isMain) "HTTP_ERR" else "SUB_HTTP_ERR",
                "main=$isMain http=$code method=${request?.method ?: "?"}",
                url
            )
            if (isMain && view != null && code >= 400 && JwxtOnlineImportConfig.isShortcutUrl(url)) {
                onShortcutErrorFallback(view, JwxtOnlineImportConfig.resolveShortcutFallback(url))
            }
        }

        override fun onReceivedError(
            view: WebView?,
            request: WebResourceRequest?,
            error: WebResourceError?
        ) {
            super.onReceivedError(view, request, error)
            val url = request?.url?.toString()
            val isMain = request?.isForMainFrame == true
            val desc = error?.description?.toString()?.take(60).orEmpty()
            viewModel.logUrlDiag(
                if (isMain) "WEB_ERR" else "SUB_WEB_ERR",
                "main=$isMain errCode=${error?.errorCode} desc=$desc",
                url
            )
            if (isMain && !desc.contains("ERR_ABORTED", ignoreCase = true)) {
                currentMainFrameFailed = true
                onMainFrameLoadError(url, error?.errorCode ?: -1, desc)
            }
            if (isMain && view != null && JwxtOnlineImportConfig.isShortcutUrl(url)) {
                onShortcutErrorFallback(view, JwxtOnlineImportConfig.resolveShortcutFallback(url))
            }
        }
    }

    webView.webChromeClient = object : WebChromeClient() {
        override fun onProgressChanged(view: WebView?, newProgress: Int) {
            onProgress(newProgress)
        }

        override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
            if (consoleMessage != null) {
                val level = consoleMessage.messageLevel()
                if (level == ConsoleMessage.MessageLevel.ERROR || level == ConsoleMessage.MessageLevel.WARNING) {
                    val safeSrc = JwxtOnlineImportConfig.sanitizeUrlForDisplay(consoleMessage.sourceId()).ifEmpty { "inline" }
                    val rawMsg = consoleMessage.message().orEmpty().take(200)
                    viewModel.logDiag(
                        "JS_${level.name}",
                        "$safeSrc:${consoleMessage.lineNumber()} | $rawMsg"
                    )
                }
            }
            return super.onConsoleMessage(consoleMessage)
        }

        override fun onCreateWindow(
            view: WebView?,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: Message?
        ): Boolean {
            val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
            val tempWebView = WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.userAgentString = webView.settings.userAgentString
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                settings.allowFileAccess = false
                settings.allowContentAccess = false
            }
            cookieManager.setAcceptThirdPartyCookies(tempWebView, true)
            tempWebView.addJavascriptInterface(sharedBridge, "JwxtSyncBridge")
            popupWebViews.add(tempWebView)

            fun releasePopupLater(delayMs: Long) {
                mainHandler.postDelayed({
                    if (popupWebViews.remove(tempWebView)) {
                        runCatching {
                            tempWebView.stopLoading()
                            tempWebView.destroy()
                        }
                    }
                }, delayMs)
            }

            tempWebView.setDownloadListener { url, userAgent, contentDisposition, mimetype, contentLength ->
                handleWebViewDownload(
                    sourceWebView = tempWebView,
                    url = url,
                    userAgent = userAgent,
                    contentDisposition = contentDisposition,
                    mimetype = mimetype,
                    contentLength = contentLength,
                    originTag = "webview-popup"
                )
                releasePopupLater(8_000L)
            }

            tempWebView.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView?, req: WebResourceRequest?): Boolean {
                    val target = req?.url?.toString()
                    val isGet = req?.method.equals("GET", ignoreCase = true)
                    if (isGet && !target.isNullOrBlank() && (target.startsWith("https://") || target.startsWith("http://"))) {
                        val ref = webView.url
                        viewModel.logUrlDiag("NAV", "target=_blank 重定向至同窗口", target)
                        if (!ref.isNullOrBlank() && JwxtOnlineImportConfig.isHttpsUrl(ref) &&
                            JwxtOnlineImportConfig.isOfficialSchoolHost(JwxtOnlineImportConfig.extractDisplayHost(ref))
                        ) {
                            webView.loadUrl(target, mapOf("Referer" to ref))
                        } else {
                            webView.loadUrl(target)
                        }
                        releasePopupLater(0L)
                        return true
                    }
                    return false
                }

                override fun onPageFinished(v: WebView?, url: String?) {
                    super.onPageFinished(v, url)
                    if (v != null && !url.isNullOrBlank()) {
                        onPopupPrintPageFinished(v, url)
                    }
                }

                override fun onReceivedSslError(v: WebView?, handler: SslErrorHandler?, error: SslError?) {
                    // Security requirement: NEVER ignore HTTPS certificate errors even in popup windows
                    handler?.cancel()
                    val host = JwxtOnlineImportConfig.extractDisplayHost(error?.url).ifEmpty { "当前站点" }
                    viewModel.logDiag("SSL", "弹窗 HTTPS 证书校验失败，已拒绝继续 host=$host")
                    onSslBlocked(host)
                    releasePopupLater(0L)
                }
            }
            // Safety cap so unused popup WebViews never leak
            releasePopupLater(30_000L)
            transport.webView = tempWebView
            resultMsg.sendToTarget()
            return true
        }
    }

    webView.setDownloadListener { url, userAgent, contentDisposition, mimetype, contentLength ->
        handleWebViewDownload(
            sourceWebView = webView,
            url = url,
            userAgent = userAgent,
            contentDisposition = contentDisposition,
            mimetype = mimetype,
            contentLength = contentLength,
            originTag = "webview-same-origin"
        )
    }

    return webView
}
