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
import androidx.compose.foundation.horizontalScroll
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
import com.personal.campus.schedule.data.importer.JwxtExcelDownloader
import com.personal.campus.schedule.data.importer.JwxtOnlineImportConfig
import com.personal.campus.schedule.data.importer.JwxtPageCategory
import com.personal.campus.schedule.data.importer.JwxtSyncStateMachine
import com.personal.campus.schedule.data.importer.SyncStage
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
 * Strictly scoped bridge invoked ONLY on authenticated `tls.ccsut.cn` origin
 * for:
 * 1) Verifying session validity via same-origin `getXlzc` (never reading credentials)
 * 2) Triggering official export / receiving same-origin downloaded Excel bytes
 * 3) Optional fallback reading official `getZclistByXnxq` / `sdpkkbList` when Excel export is blocked
 */
private class JwxtSyncBridge(
    private val mainHandler: Handler,
    private val onSessionProbeResult: (httpStatus: Int, retZero: Boolean) -> Unit,
    private val onExportTriggerStatus: (found: Boolean, detail: String) -> Unit,
    private val onBinaryExportReady: (dataUrl: String, fileName: String, originTag: String) -> Unit,
    private val onBinaryExportFailed: (reason: String, fallbackHint: String) -> Unit,
    private val onApiSyncPayload: (xnxq: String, zclistJson: String, kbJson: String) -> Unit,
    private val onApiSyncFailed: (reason: String) -> Unit,
    private val onRenderDiagReport: (summary: String) -> Unit
) {
    @JavascriptInterface
    fun reportSessionProbe(httpStatus: Int, retZero: Boolean) {
        mainHandler.post { onSessionProbeResult(httpStatus, retZero) }
    }

    @JavascriptInterface
    fun reportExportTrigger(found: Boolean, detail: String) {
        mainHandler.post { onExportTriggerStatus(found, detail) }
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
    fun reportApiSyncPayload(xnxq: String, zclistJson: String, kbJson: String) {
        mainHandler.post { onApiSyncPayload(xnxq, zclistJson, kbJson) }
    }

    @JavascriptInterface
    fun reportApiSyncError(reason: String) {
        mainHandler.post { onApiSyncFailed(reason) }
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

    // Guard counters to avoid redirect loops during automatic handoff
    var portalAutoHopCount by remember { mutableIntStateOf(0) }
    var sessionProbeInFlight by remember { mutableStateOf(false) }
    var autoExportTriggered by remember { mutableStateOf(false) }
    var autoSyncEnabled by remember { mutableStateOf(true) }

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

    // Timeout guard for automatic export stage: fall back cleanly to manual assist / API option
    LaunchedEffect(stage, autoExportTriggered) {
        if (stage == SyncStage.EXPORTING_EXCEL && autoExportTriggered) {
            delay(10_000L)
            if (stage == SyncStage.EXPORTING_EXCEL && state.preview == null && !state.isParsing) {
                viewModel.logDiag("EXPORT", "自动触发官方 Excel 导出超时(10s)，尝试同源官方课表接口或切换手动模式")
                val wv = webViewRef
                if (wv != null && JwxtOnlineImportConfig.extractDisplayHost(currentUrl) == "tls.ccsut.cn") {
                    stage = SyncStage.FALLBACK_API_SYNC
                    runSameOriginApiFallback(wv, viewModel)
                } else {
                    stage = SyncStage.MANUAL_ASSIST
                    statusBanner = "未检测到自动导出文件，请在下方页面手动点击「导出」，或点击右上角切换本地导入"
                }
            }
        }
    }

    DisposableEffect(Unit) {
        viewModel.startNewSyncDiagnostics()
        JwxtExcelDownloader.cleanupTempDir(context.cacheDir)
        onDispose {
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
        if (wv != null && wv.canGoBack() && (stage == SyncStage.AWAITING_USER_AUTH || stage == SyncStage.MANUAL_ASSIST)) {
            wv.goBack()
        } else {
            onClose()
        }
    }

    fun triggerRelogin() {
        sslErrorMessage = null
        statusBanner = "已清除浏览器会话，请通过官方融合门户重新登录"
        viewModel.clearError()
        viewModel.logDiag("AUTH", "用户主动触发重新登录（清理 WebView Cookie）")
        portalAutoHopCount = 0
        autoExportTriggered = false
        sessionProbeInFlight = false
        autoSyncEnabled = true
        stage = SyncStage.AWAITING_USER_AUTH
        val cm = CookieManager.getInstance()
        cm.removeAllCookies {
            cm.flush()
            webViewRef?.apply {
                clearHistory()
                loadUrl(JwxtOnlineImportConfig.PORTAL_URL)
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

    fun probeJwxtSession(wv: WebView) {
        if (sessionProbeInFlight) return
        sessionProbeInFlight = true
        stage = SyncStage.VERIFYING_JWXT_SESSION
        viewModel.logDiag("AUTH", "在 tls.ccsut.cn 同源执行 getXlzc 会话核验")
        val js = """
            (function() {
                fetch('/admin/api/getXlzc', { method: 'GET', credentials: 'include' })
                  .then(function(resp) {
                      var code = resp.status;
                      return resp.text().then(function(txt) {
                          var ok = false;
                          try {
                              var obj = JSON.parse(txt);
                              ok = (obj && obj.ret === 0);
                          } catch(e) { ok = false; }
                          JwxtSyncBridge.reportSessionProbe(code, ok);
                      });
                  })
                  .catch(function() {
                      JwxtSyncBridge.reportSessionProbe(-1, false);
                  });
            })();
        """.trimIndent()
        wv.evaluateJavascript(js, null)
    }

    fun inspectAndTriggerOfficialExport(wv: WebView) {
        if (autoExportTriggered) return
        autoExportTriggered = true
        stage = SyncStage.EXPORTING_EXCEL
        viewModel.logDiag("EXPORT", "在个人课表页查找学校官方 Excel 导出按钮")
        // Only inspects normal export buttons/links on tls.ccsut.cn schedule page; never touches auth forms
        val js = """
            (function() {
                try {
                    var candidates = Array.prototype.slice.call(
                        document.querySelectorAll('a, button, input[type="button"], input[type="submit"], span')
                    );
                    var target = null;
                    for (var i = 0; i < candidates.length; i++) {
                        var el = candidates[i];
                        var text = (el.innerText || el.value || el.title || '').trim();
                        if (!text) continue;
                        if (text.indexOf('导出') !== -1 && (text.indexOf('课表') !== -1 || text.indexOf('Excel') !== -1 || text.indexOf('excel') !== -1 || text === '导出')) {
                            target = el;
                            break;
                        }
                    }
                    if (!target) {
                        for (var j = 0; j < candidates.length; j++) {
                            var el2 = candidates[j];
                            var onclickAttr = String(el2.getAttribute('onclick') || '');
                            var hrefAttr = String(el2.getAttribute('href') || '');
                            if (/export|dckb|kbdc|excel/i.test(onclickAttr) || /export|dckb|kbdc|excel/i.test(hrefAttr)) {
                                target = el2;
                                break;
                            }
                        }
                    }
                    if (target) {
                        var label = (target.innerText || target.value || target.tagName || 'export').trim().slice(0, 24);
                        target.click();
                        JwxtSyncBridge.reportExportTrigger(true, '已点击官方导出元素: ' + label);
                    } else {
                        JwxtSyncBridge.reportExportTrigger(false, '未在当前 DOM 找到显式导出按钮');
                    }
                } catch (e) {
                    JwxtSyncBridge.reportExportTrigger(false, '查找导出按钮异常: ' + String(e));
                }
            })();
        """.trimIndent()
        wv.evaluateJavascript(js, null)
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
                                    tint = if (isOfficialHost) glassColors.accentSecondary else glassColors.textSecondary,
                                    modifier = Modifier.size(11.dp)
                                )
                            }
                            Text(
                                text = displayHost + if (isOfficialHost) " · 官方域名" else "",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isOfficialHost) glassColors.accentSecondary else glassColors.textSecondary,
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
                                text = { Text("重新登录（清除会话）") },
                                leadingIcon = { Icon(Icons.Rounded.RestartAlt, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    triggerRelogin()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(if (stage == SyncStage.MANUAL_ASSIST) "恢复自动同步" else "切换手动导出模式") },
                                leadingIcon = { Icon(Icons.Rounded.Sync, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    if (stage == SyncStage.MANUAL_ASSIST) {
                                        autoSyncEnabled = true
                                        autoExportTriggered = false
                                        webViewRef?.let { probeJwxtSession(it) }
                                    } else {
                                        autoSyncEnabled = false
                                        stage = SyncStage.MANUAL_ASSIST
                                        statusBanner = "已切换为手动导出模式：请导航至「我的课表」并点击导出"
                                        viewModel.logDiag("FLOW", "用户手动切换至手动导出模式")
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
                SyncStage.CHECKING_SESSION -> "正在检测已有教务会话，若有效将直接同步…"
                SyncStage.AWAITING_USER_AUTH -> "请完成学校统一身份认证（密码 / 验证码 / 滑块），登录后进入课表导出 Excel"
                SyncStage.VERIFYING_JWXT_SESSION -> "正在核验教务系统会话状态（getXlzc）…"
                SyncStage.LOCATING_SCHEDULE -> "会话已确认，正在定位个人课表…"
                SyncStage.EXPORTING_EXCEL -> "正在获取学校官方课表导出并解析 Excel…"
                SyncStage.FALLBACK_API_SYNC -> "官方导出按钮未自动响应，正在尝试同源官方课表接口…"
                SyncStage.PARSING -> "正在解析与校验课表数据…"
                SyncStage.MANUAL_ASSIST -> "手动辅助模式：请导航至「我的课表」并点击导出，系统将自动接管解析"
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
                                if (wv != null && JwxtOnlineImportConfig.extractDisplayHost(currentUrl) == "tls.ccsut.cn") {
                                    stage = SyncStage.FALLBACK_API_SYNC
                                    runSameOriginApiFallback(wv, viewModel)
                                } else {
                                    statusBanner = "请先进入教务系统（tls.ccsut.cn）后再试"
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
                            TextButton(onClick = { triggerRelogin() }) { Text("重新登录") }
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

        // WebView + Native Semi-Auto Progress Overlay during non-interactive sync phases
        val showAutoOverlay = state.isParsing || stage in setOf(
            SyncStage.CHECKING_SESSION,
            SyncStage.VERIFYING_JWXT_SESSION,
            SyncStage.LOCATING_SCHEDULE,
            SyncStage.EXPORTING_EXCEL,
            SyncStage.FALLBACK_API_SYNC,
            SyncStage.PARSING
        )

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    buildSyncWebView(
                        context = ctx,
                        mainHandler = mainHandler,
                        viewModel = viewModel,
                        onUrlChanged = { url, back ->
                            currentUrl = url
                            canGoBack = back
                        },
                        onProgress = { p -> pageProgress = p },
                        onSslBlocked = { host ->
                            sslErrorMessage = "安全拦截：$host 的 HTTPS 证书校验未通过，已停止加载。"
                            stage = SyncStage.MANUAL_ASSIST
                        },
                        onPageFinished = { wv, url ->
                            val category = JwxtSyncStateMachine.classifyUrl(url)
                            viewModel.logUrlDiag("PAGE", "onPageFinished", url, "stage=$stage auto=$autoSyncEnabled")
                            if (!autoSyncEnabled) return@buildSyncWebView

                            when (category) {
                                JwxtPageCategory.AUTH_LOGIN -> {
                                    // User must authenticate normally (password/captcha/slider)
                                    sessionProbeInFlight = false
                                    autoExportTriggered = false
                                    stage = SyncStage.AWAITING_USER_AUTH
                                }
                                JwxtPageCategory.GATEWAY -> {
                                    // Sangfor aTrust gateway may show verification or auto-redirect; keep WebView visible
                                    stage = SyncStage.AWAITING_USER_AUTH
                                }
                                JwxtPageCategory.PORTAL_HOME -> {
                                    // Authenticated fusion portal reached -> automatically jump to JWXT (guarded against loops)
                                    if (portalAutoHopCount < 2) {
                                        portalAutoHopCount++
                                        stage = SyncStage.VERIFYING_JWXT_SESSION
                                        viewModel.logDiag("NAV", "融合门户已加载，自动跳转教务系统 (#$portalAutoHopCount)")
                                        wv.loadUrl(JwxtOnlineImportConfig.JWXT_ADMIN_URL)
                                    } else {
                                        viewModel.logDiag("NAV", "门户自动跳转次数达上限，保留页面供用户操作")
                                        stage = SyncStage.AWAITING_USER_AUTH
                                    }
                                }
                                JwxtPageCategory.JWXT_APP -> {
                                    if (url.contains("queryKbForXsd", ignoreCase = true)) {
                                        // Already on official student schedule page -> verify session or trigger official export
                                        if (stage == SyncStage.LOCATING_SCHEDULE || stage == SyncStage.VERIFYING_JWXT_SESSION) {
                                            inspectAndTriggerOfficialExport(wv)
                                        }
                                    } else if (stage == SyncStage.CHECKING_SESSION ||
                                        stage == SyncStage.AWAITING_USER_AUTH ||
                                        stage == SyncStage.VERIFYING_JWXT_SESSION
                                    ) {
                                        // Do NOT assume authenticated yet — probe getXlzc!
                                        probeJwxtSession(wv)
                                    }
                                }
                                JwxtPageCategory.OTHER -> Unit
                            }
                        },
                        onShortcutErrorFallback = { wv, fallbackUrl ->
                            viewModel.logDiag("NAV", "快捷入口加载异常，自动回退至教务系统标准入口")
                            statusBanner = "个人课表快捷入口暂不可用，已自动返回教务入口"
                            wv.loadUrl(fallbackUrl)
                        },
                        onSessionProbeResult = { httpCode, retZero ->
                            sessionProbeInFlight = false
                            viewModel.logDiag("AUTH", "getXlzc 核验结果: http=$httpCode retZero=$retZero")
                            val wv = webViewRef ?: return@buildSyncWebView
                            if (retZero) {
                                stage = SyncStage.LOCATING_SCHEDULE
                                autoExportTriggered = false
                                viewModel.logDiag("NAV", "教务会话有效，自动导航至个人课表页 queryKbForXsd")
                                wv.loadUrl(JwxtSyncStateMachine.JWXT_QUERY_KB_URL)
                            } else {
                                if (stage == SyncStage.CHECKING_SESSION || stage == SyncStage.VERIFYING_JWXT_SESSION) {
                                    stage = SyncStage.AWAITING_USER_AUTH
                                    viewModel.logDiag("AUTH", "教务会话未建立，跳转官方融合门户进行身份认证")
                                    wv.loadUrl(JwxtOnlineImportConfig.PORTAL_URL)
                                }
                            }
                        },
                        onExportTriggerStatus = { found, detail ->
                            viewModel.logDiag("EXPORT", "官方导出按钮探测: found=$found detail=$detail")
                            if (!found) {
                                val wv = webViewRef
                                if (wv != null) {
                                    stage = SyncStage.FALLBACK_API_SYNC
                                    viewModel.logDiag("EXPORT", "未找到导出按钮，自动切换至同源官方课表接口尝试获取")
                                    runSameOriginApiFallback(wv, viewModel)
                                } else {
                                    stage = SyncStage.MANUAL_ASSIST
                                    statusBanner = "未能自动定位导出按钮，请手动点击页面中的「导出」"
                                }
                            }
                        },
                        onSameOriginBinaryExport = { dataUrl, fileName, originTag ->
                            stage = SyncStage.PARSING
                            viewModel.logDiag("DOWNLOAD", "收到同源导出二进制 ($originTag), file=$fileName")
                            viewModel.handleOnlineExcelBlob(
                                dataUrl = dataUrl,
                                suggestedFileName = fileName,
                                allowAutoCommit = true
                            )
                        },
                        onSameOriginBinaryError = { reason, fallbackHint ->
                            viewModel.logDiag("DOWNLOAD", "同源二进制导出失败: $reason ($fallbackHint)")
                            val wv = webViewRef
                            if (autoSyncEnabled && wv != null && JwxtOnlineImportConfig.extractDisplayHost(currentUrl) == "tls.ccsut.cn") {
                                stage = SyncStage.FALLBACK_API_SYNC
                                runSameOriginApiFallback(wv, viewModel)
                            } else {
                                stage = SyncStage.MANUAL_ASSIST
                                statusBanner = "自动下载受限（$reason），已切至手动模式，也可点击右上角在系统浏览器中导出"
                            }
                        },
                        onHttpDownloadFallback = { url, userAgent, disposition, mimeType ->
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
                        onApiSyncPayload = { xnxq, zclistJson, kbJson ->
                            stage = SyncStage.PARSING
                            viewModel.logDiag("API", "收到同源官方课表 JSON (xnxq=$xnxq, len=${kbJson.length}B)")
                            viewModel.handleOnlineApiSyncPayload(
                                xnxq = xnxq,
                                zclistJson = zclistJson,
                                kbJson = kbJson,
                                allowAutoCommit = true
                            )
                        },
                        onApiSyncFailed = { reason ->
                            viewModel.logDiag("API", "同源官方课表接口失败: $reason")
                            stage = SyncStage.MANUAL_ASSIST
                            autoSyncEnabled = false
                            statusBanner = "自动获取未完成（$reason）。您可在下方手动点击导出，或改用本地 Excel 导入"
                        },
                        onRenderDiagReport = { summary ->
                            viewModel.logDiag("DOM", summary)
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
                                    SyncStage.LOCATING_SCHEDULE -> "正在定位个人课表…"
                                    SyncStage.EXPORTING_EXCEL -> "正在获取官方课表导出…"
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
                                        autoSyncEnabled = false
                                        stage = SyncStage.MANUAL_ASSIST
                                        viewModel.logDiag("FLOW", "用户从加载遮罩切换为手动操作")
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

private fun runSameOriginApiFallback(wv: WebView, viewModel: ImportViewModel) {
    val defaultXnxq = JwxtSyncStateMachine.inferCurrentXnxq()
    viewModel.logDiag("API", "执行同源 queryKbForXsd -> getZclistByXnxq -> sdpkkbList 备用同步")
    val js = """
        (function() {
            function extractVal(html, id) {
                var r1 = new RegExp('id=["\']' + id + '["\'][^>]*value=["\']([^"\']*)["\']', 'i');
                var m1 = html.match(r1);
                if (m1 && m1[1]) return m1[1].trim();
                var r2 = new RegExp('value=["\']([^"\']*)["\'][^>]*id=["\']' + id + '["\']', 'i');
                var m2 = html.match(r2);
                if (m2 && m2[1]) return m2[1].trim();
                return '';
            }
            fetch('/admin/pkgl/xskb/queryKbForXsd?xnxq=$defaultXnxq', { credentials: 'include' })
              .then(function(r) { return r.text(); })
              .then(function(html) {
                  var xhid = extractVal(html, 'xhid');
                  var xnxq = extractVal(html, 'xnxq');
                  var xqdm = extractVal(html, 'xqdm') || '01';
                  if (!xhid || !xnxq) {
                      return fetch('/admin/pkgl/xskb/queryKbForXsd', { credentials: 'include' })
                        .then(function(r2) { return r2.text(); })
                        .then(function(html2) {
                            return {
                                xhid: extractVal(html2, 'xhid'),
                                xnxq: extractVal(html2, 'xnxq'),
                                xqdm: extractVal(html2, 'xqdm') || '01'
                            };
                        });
                  }
                  return { xhid: xhid, xnxq: xnxq, xqdm: xqdm };
              })
              .then(function(meta) {
                  if (!meta.xhid || !meta.xnxq) {
                      throw new Error('未能从个人课表页提取学期标识（可能尚未登录或页面结构变化）');
                  }
                  var zcUrl = '/admin/api/getZclistByXnxq?xnxq=' + encodeURIComponent(meta.xnxq) + '&xqid=' + encodeURIComponent(meta.xqdm);
                  var kbUrl = '/admin/pkgl/xskb/sdpkkbList?xnxq=' + encodeURIComponent(meta.xnxq)
                      + '&xhid=' + encodeURIComponent(meta.xhid)
                      + '&xqdm=' + encodeURIComponent(meta.xqdm)
                      + '&zxzc=&zdzc=&xskbxslx=0';
                  return Promise.all([
                      fetch(zcUrl, { credentials: 'include' }).then(function(r) { return r.text(); }),
                      fetch(kbUrl, { credentials: 'include' }).then(function(r) { return r.text(); })
                  ]).then(function(arr) {
                      JwxtSyncBridge.reportApiSyncPayload(meta.xnxq, arr[0], arr[1]);
                  });
              })
              .catch(function(err) {
                  JwxtSyncBridge.reportApiSyncError(String(err && err.message ? err.message : err));
              });
        })();
    """.trimIndent()
    wv.evaluateJavascript(js, null)
}

@SuppressLint("SetJavaScriptEnabled")
private fun buildSyncWebView(
    context: Context,
    mainHandler: Handler,
    viewModel: ImportViewModel,
    onUrlChanged: (url: String, canGoBack: Boolean) -> Unit,
    onProgress: (Int) -> Unit,
    onSslBlocked: (host: String) -> Unit,
    onPageFinished: (wv: WebView, url: String) -> Unit,
    onShortcutErrorFallback: (wv: WebView, fallbackUrl: String) -> Unit,
    onSessionProbeResult: (httpStatus: Int, retZero: Boolean) -> Unit,
    onExportTriggerStatus: (found: Boolean, detail: String) -> Unit,
    onSameOriginBinaryExport: (dataUrl: String, fileName: String, originTag: String) -> Unit,
    onSameOriginBinaryError: (reason: String, fallbackHint: String) -> Unit,
    onHttpDownloadFallback: (url: String, userAgent: String?, disposition: String?, mimeType: String?) -> Unit,
    onApiSyncPayload: (xnxq: String, zclistJson: String, kbJson: String) -> Unit,
    onApiSyncFailed: (reason: String) -> Unit,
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

    webView.addJavascriptInterface(
        JwxtSyncBridge(
            mainHandler = mainHandler,
            onSessionProbeResult = onSessionProbeResult,
            onExportTriggerStatus = onExportTriggerStatus,
            onBinaryExportReady = onSameOriginBinaryExport,
            onBinaryExportFailed = onSameOriginBinaryError,
            onApiSyncPayload = onApiSyncPayload,
            onApiSyncFailed = onApiSyncFailed,
            onRenderDiagReport = onRenderDiagReport
        ),
        "JwxtSyncBridge"
    )

    webView.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            val targetUrl = request?.url?.toString() ?: return false
            if (request.isForMainFrame) {
                viewModel.logUrlDiag("NAV", "redirect/nav", targetUrl)
            }
            if (targetUrl.startsWith("https://") || targetUrl.startsWith("http://")) {
                return false
            }
            return true
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            super.onPageStarted(view, url, favicon)
            if (url != null) {
                viewModel.logUrlDiag("PAGE", "onPageStarted", url)
                onUrlChanged(url, view?.canGoBack() == true)
            }
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            super.onPageFinished(view, url)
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
            val tempWebView = WebView(context)
            tempWebView.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView?, req: WebResourceRequest?): Boolean {
                    val target = req?.url?.toString()
                    if (!target.isNullOrBlank() && (target.startsWith("https://") || target.startsWith("http://"))) {
                        viewModel.logUrlDiag("NAV", "target=_blank 重定向至同窗口", target)
                        webView.loadUrl(target)
                    }
                    tempWebView.destroy()
                    return true
                }
            }
            transport.webView = tempWebView
            resultMsg.sendToTarget()
            return true
        }
    }

    webView.setDownloadListener { url, userAgent, contentDisposition, mimetype, contentLength ->
        val safeName = JwxtOnlineImportConfig.extractFileNameFromDisposition(
            contentDisposition = contentDisposition,
            fallbackUrl = url,
            mimeType = mimetype
        )
        viewModel.logUrlDiag(
            "DOWNLOAD",
            "DownloadListener 触发",
            url,
            "mime=$mimetype len=$contentLength file=$safeName"
        )

        val currentHost = JwxtOnlineImportConfig.extractDisplayHost(webView.url)
        val downloadHost = JwxtOnlineImportConfig.extractDisplayHost(url)
        val canSameOriginFetch = JwxtOnlineImportConfig.isBlobUrl(url) ||
            (JwxtOnlineImportConfig.isHttpsUrl(url) && currentHost.isNotEmpty() && currentHost == downloadHost)

        if (canSameOriginFetch) {
            // Preferred: fetch inside the SAME WebView session so HttpOnly cookies & aTrust session stay intact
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
                                  JwxtSyncBridge.reportBinaryExport(String(reader.result), '$escapedName', 'webview-same-origin');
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
            webView.evaluateJavascript(js, null)
        } else if (JwxtOnlineImportConfig.isHttpsUrl(url)) {
            onHttpDownloadFallback(url, userAgent, contentDisposition, mimetype)
        } else {
            onSameOriginBinaryError("不支持非 HTTPS 下载链接", "non-https")
        }
    }

    return webView
}
