package com.personal.campus.schedule.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.WatchLater
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.personal.campus.schedule.ScheduleApplication
import com.personal.campus.schedule.ui.components.InteractiveLiquidGlassNavBar
import com.personal.campus.schedule.ui.components.LiquidGlassBackdrop
import com.personal.campus.schedule.ui.components.LiquidNavItem
import com.personal.campus.schedule.ui.components.captureGlassBackdrop
import com.personal.campus.schedule.ui.importer.ImportScreen
import com.personal.campus.schedule.ui.importer.ImportViewModel
import com.personal.campus.schedule.ui.importer.JwxtSyncScreen
import com.personal.campus.schedule.ui.schedule.WeekScheduleScreen
import com.personal.campus.schedule.ui.schedule.WeekScheduleViewModel
import com.personal.campus.schedule.ui.settings.SettingsScreen
import com.personal.campus.schedule.ui.settings.SettingsViewModel
import com.personal.campus.schedule.ui.theme.LocalLiquidGlassColors
import com.personal.campus.schedule.ui.theme.LocalLiquidGlassConfig
import com.personal.campus.schedule.ui.today.TodayScreen
import com.personal.campus.schedule.ui.today.TodayViewModel
import com.personal.campus.schedule.ui.update.AppUpdateDialog
import com.personal.campus.schedule.widget.WidgetUpdateHelper

enum class MainTab(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    WEEK("周课表", Icons.Rounded.GridView, Icons.Outlined.GridView),
    TODAY("今日", Icons.Rounded.WatchLater, Icons.Outlined.Schedule),
    SETTINGS("设置", Icons.Rounded.Settings, Icons.Outlined.Settings)
}

/** Bottom clearance reserved inside scrollable main tabs so content clears the floating nav pill. */
val FLOATING_NAV_CLEARANCE = 90.dp

@Composable
fun CampusScheduleApp(
    launchTabRequest: String? = null,
    launchSessionId: Long? = null,
    launchOpenUpdateDialog: Boolean = false,
    onConsumeLaunchRequest: () -> Unit = {}
) {
    val app = LocalContext.current.applicationContext as ScheduleApplication
    val updateManager = app.updateManager
    val updateState by updateManager.uiState.collectAsStateWithLifecycle()

    var currentTab by rememberSaveable { mutableStateOf(MainTab.WEEK) }
    var showImportScreen by rememberSaveable { mutableStateOf(false) }
    var showJwxtWebBrowser by rememberSaveable { mutableStateOf(false) }
    var highlightSessionId by remember { mutableStateOf<Long?>(null) }
    var syncResultBanner by remember { mutableStateOf<String?>(null) }

    val weekViewModel: WeekScheduleViewModel = viewModel()
    val todayViewModel: TodayViewModel = viewModel()
    val importViewModel: ImportViewModel = viewModel()
    val settingsViewModel: SettingsViewModel = viewModel()

    LaunchedEffect(launchTabRequest, launchSessionId, launchOpenUpdateDialog) {
        if (launchTabRequest != null || launchSessionId != null || launchOpenUpdateDialog) {
            when (launchTabRequest) {
                WidgetUpdateHelper.TAB_TODAY -> currentTab = MainTab.TODAY
                WidgetUpdateHelper.TAB_WEEK -> currentTab = MainTab.WEEK
            }
            if (launchSessionId != null && launchSessionId > 0L) {
                weekViewModel.backToCurrentWeek()
                currentTab = MainTab.WEEK
                highlightSessionId = launchSessionId
            }
            if (launchOpenUpdateDialog) {
                updateManager.openDialogIfAvailableOrCheck()
            }
            onConsumeLaunchRequest()
        }
    }

    if (showJwxtWebBrowser) {
        JwxtSyncScreen(
            viewModel = importViewModel,
            onClose = {
                showJwxtWebBrowser = false
            },
            onSwitchToLocalExcel = {
                showJwxtWebBrowser = false
                showImportScreen = true
            },
            onPreviewReady = {
                showJwxtWebBrowser = false
                showImportScreen = true
            },
            onAutoSyncFinished = { summary ->
                showJwxtWebBrowser = false
                showImportScreen = false
                syncResultBanner = summary
                currentTab = MainTab.WEEK
            }
        )
        return
    }

    if (showImportScreen) {
        Box(modifier = Modifier.fillMaxSize()) {
            LiquidGlassBackdrop()
            ImportScreen(
                viewModel = importViewModel,
                onBack = { showImportScreen = false },
                onOpenJwxtOnlineImport = {
                    showImportScreen = false
                    showJwxtWebBrowser = true
                },
                onImportCompleted = { summary ->
                    showImportScreen = false
                    showJwxtWebBrowser = false
                    syncResultBanner = summary
                    currentTab = MainTab.WEEK
                }
            )
        }
        return
    }

    val glassConfig = LocalLiquidGlassConfig.current
    val glassColors = LocalLiquidGlassColors.current
    val backdropLayer = rememberGraphicsLayer()
    val navItems = remember {
        MainTab.entries.map {
            LiquidNavItem(
                label = it.label,
                selectedIcon = it.selectedIcon,
                unselectedIcon = it.unselectedIcon
            )
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Full-bleed recorded content layer -> course colors beneath the bar shine directly into live BlurEffect
        Box(
            modifier = Modifier
                .fillMaxSize()
                .captureGlassBackdrop(
                    backdropLayer = backdropLayer,
                    enabled = glassConfig.liveBlurEnabled
                )
        ) {
            LiquidGlassBackdrop()

            AnimatedContent(
                targetState = currentTab,
                transitionSpec = {
                    (fadeIn(animationSpec = tween(200)) +
                        scaleIn(initialScale = 0.988f, animationSpec = tween(200)))
                        .togetherWith(fadeOut(animationSpec = tween(140)))
                },
                label = "main_tab_transition"
            ) { tab ->
                when (tab) {
                    MainTab.WEEK -> WeekScheduleScreen(
                        viewModel = weekViewModel,
                        highlightSessionId = highlightSessionId,
                        onConsumeHighlight = { highlightSessionId = null },
                        syncBannerMessage = syncResultBanner,
                        onDismissSyncBanner = { syncResultBanner = null },
                        onOpenSync = { showJwxtWebBrowser = true },
                        onOpenImport = { showImportScreen = true }
                    )
                    MainTab.TODAY -> TodayScreen(
                        viewModel = todayViewModel,
                        onJumpToWeek = {
                            weekViewModel.backToCurrentWeek()
                            currentTab = MainTab.WEEK
                        },
                        onClickCourse = { sessionId ->
                            weekViewModel.backToCurrentWeek()
                            highlightSessionId = sessionId
                            currentTab = MainTab.WEEK
                        }
                    )
                    MainTab.SETTINGS -> SettingsScreen(
                        viewModel = settingsViewModel,
                        onOpenImport = { showImportScreen = true },
                        onOpenJwxtOnlineImport = { showJwxtWebBrowser = true }
                    )
                }
            }
        }

        // Delicate bottom edge fade limited strictly to the system nav bar inset zone,
        // leaving the floating glass capsule completely unobstructed for real blurred color bleed-through.
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(54.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            glassColors.canvasBottom.copy(alpha = 0.84f)
                        )
                    )
                )
        )

        // Interactive Elastic Liquid Glass Capsule Bottom Navigation
        InteractiveLiquidGlassNavBar(
            items = navItems,
            selectedIndex = currentTab.ordinal,
            onSelectIndex = { idx ->
                currentTab = MainTab.entries.getOrElse(idx) { MainTab.WEEK }
            },
            backdropLayer = backdropLayer,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 10.dp)
        )

        // Liquid Glass Update Dialog (triggered by startup auto-check, banner tap, or manual Settings check)
        val pendingRelease = updateState.availableRelease
        if (updateState.showDialog && pendingRelease != null) {
            AppUpdateDialog(
                state = updateState,
                release = pendingRelease,
                onStartDownload = { updateManager.startDownloadAndVerify(pendingRelease, userInitiated = true) },
                onCancelDownload = { updateManager.cancelDownload() },
                onLaunchInstall = { ctx -> updateManager.launchVerifiedInstaller(ctx) },
                onOpenUnknownSourcesSettings = { ctx ->
                    runCatching { ctx.startActivity(updateManager.buildUnknownSourcesSettingsIntent()) }
                },
                onLater = { updateManager.dismissDialogForLater() },
                onSkipVersion = { updateManager.skipCurrentRelease() }
            )
        }
    }
}
