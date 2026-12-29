package com.personal.campus.schedule.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarViewWeek
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.viewmodel.compose.viewModel
import com.personal.campus.schedule.ui.importer.ImportScreen
import com.personal.campus.schedule.ui.importer.ImportViewModel
import com.personal.campus.schedule.ui.importer.JwxtSyncScreen
import com.personal.campus.schedule.ui.schedule.WeekScheduleScreen
import com.personal.campus.schedule.ui.schedule.WeekScheduleViewModel
import com.personal.campus.schedule.ui.settings.SettingsScreen
import com.personal.campus.schedule.ui.settings.SettingsViewModel
import com.personal.campus.schedule.ui.today.TodayScreen
import com.personal.campus.schedule.ui.today.TodayViewModel
import com.personal.campus.schedule.widget.WidgetUpdateHelper

enum class MainTab(val label: String, val icon: ImageVector) {
    WEEK("周课表", Icons.Rounded.CalendarViewWeek),
    TODAY("今日", Icons.Rounded.Today),
    SETTINGS("设置", Icons.Rounded.Settings)
}

@Composable
fun CampusScheduleApp(
    launchTabRequest: String? = null,
    launchSessionId: Long? = null,
    onConsumeLaunchRequest: () -> Unit = {}
) {
    var currentTab by remember { mutableStateOf(MainTab.WEEK) }
    var showImportScreen by remember { mutableStateOf(false) }
    var showJwxtWebBrowser by remember { mutableStateOf(false) }
    var highlightSessionId by remember { mutableStateOf<Long?>(null) }
    var syncResultBanner by remember { mutableStateOf<String?>(null) }

    val weekViewModel: WeekScheduleViewModel = viewModel()
    val todayViewModel: TodayViewModel = viewModel()
    val importViewModel: ImportViewModel = viewModel()
    val settingsViewModel: SettingsViewModel = viewModel()

    LaunchedEffect(launchTabRequest, launchSessionId) {
        if (launchTabRequest != null || launchSessionId != null) {
            when (launchTabRequest) {
                WidgetUpdateHelper.TAB_TODAY -> currentTab = MainTab.TODAY
                WidgetUpdateHelper.TAB_WEEK -> currentTab = MainTab.WEEK
            }
            if (launchSessionId != null && launchSessionId > 0L) {
                weekViewModel.backToCurrentWeek()
                currentTab = MainTab.WEEK
                highlightSessionId = launchSessionId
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
        return
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                MainTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = currentTab == tab,
                        onClick = { currentTab = tab },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) }
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (currentTab) {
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
}
