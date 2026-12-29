package com.personal.campus.schedule.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarViewWeek
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.personal.campus.schedule.ui.components.GlassSurfaceStyle
import com.personal.campus.schedule.ui.components.LiquidGlassBackdrop
import com.personal.campus.schedule.ui.components.LiquidGlassSurface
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
import com.personal.campus.schedule.widget.WidgetUpdateHelper

enum class MainTab(val label: String, val icon: ImageVector) {
    WEEK("周课表", Icons.Rounded.CalendarViewWeek),
    TODAY("今日", Icons.Rounded.Today),
    SETTINGS("设置", Icons.Rounded.Settings)
}

/** Bottom clearance reserved inside scrollable main tabs so content clears the floating nav pill. */
val FLOATING_NAV_CLEARANCE = 88.dp

@Composable
fun CampusScheduleApp(
    launchTabRequest: String? = null,
    launchSessionId: Long? = null,
    onConsumeLaunchRequest: () -> Unit = {}
) {
    var currentTab by rememberSaveable { mutableStateOf(MainTab.WEEK) }
    var showImportScreen by rememberSaveable { mutableStateOf(false) }
    var showJwxtWebBrowser by rememberSaveable { mutableStateOf(false) }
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
    val backdropLayer = rememberGraphicsLayer()

    Box(modifier = Modifier.fillMaxSize()) {
        // Recorded backdrop + active screen layer (live-blurred underneath the floating capsule nav on API 31+)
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
                    (fadeIn(animationSpec = tween(220)) +
                        scaleIn(initialScale = 0.985f, animationSpec = tween(220)))
                        .togetherWith(fadeOut(animationSpec = tween(150)))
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

        // Subtle bottom atmospheric scrim so scrolled content clears system nav icons gracefully
        val glassColors = LocalLiquidGlassColors.current
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(92.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            glassColors.canvasBottom.copy(alpha = 0.72f),
                            glassColors.canvasBottom.copy(alpha = 0.94f)
                        )
                    )
                )
        )

        // Floating Liquid Glass Capsule Bottom Navigation
        FloatingLiquidGlassNavBar(
            currentTab = currentTab,
            onSelectTab = { currentTab = it },
            backdropLayer = backdropLayer,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 28.dp, vertical = 10.dp)
        )
    }
}

@Composable
private fun FloatingLiquidGlassNavBar(
    currentTab: MainTab,
    onSelectTab: (MainTab) -> Unit,
    backdropLayer: GraphicsLayer,
    modifier: Modifier = Modifier
) {
    val colors = LocalLiquidGlassColors.current
    val config = LocalLiquidGlassConfig.current

    LiquidGlassSurface(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 310.dp)
            .height(62.dp),
        shape = CircleShape,
        style = GlassSurfaceStyle.NAV_CAPSULE,
        elevation = 16.dp,
        borderWidth = 1.dp,
        backdropLayer = backdropLayer,
        blurRadius = config.navBlurRadius
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp, vertical = 5.dp)
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MainTab.entries.forEach { tab ->
                val selected = currentTab == tab
                val contentColor by animateColorAsState(
                    targetValue = if (selected) colors.accent else colors.textSecondary,
                    animationSpec = tween(200),
                    label = "nav_item_color"
                )
                val iconScale by animateFloatAsState(
                    targetValue = if (selected) 1.08f else 0.96f,
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "nav_icon_scale"
                )
                val interactionSource = remember { MutableInteractionSource() }

                val activePillBrush = remember(colors) {
                    Brush.linearGradient(
                        listOf(colors.navActivePillTop, colors.navActivePillBottom)
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .then(
                            if (selected) {
                                Modifier
                                    .background(activePillBrush)
                                    .border(
                                        width = 0.85.dp,
                                        brush = Brush.linearGradient(
                                            listOf(
                                                colors.borderTopLeft,
                                                colors.accent.copy(alpha = if (colors.isDark) 0.4f else 0.28f)
                                            )
                                        ),
                                        shape = CircleShape
                                    )
                            } else {
                                Modifier
                            }
                        )
                        .selectable(
                            selected = selected,
                            interactionSource = interactionSource,
                            indication = null,
                            role = Role.Tab,
                            onClick = { onSelectTab(tab) }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = tab.label,
                            tint = contentColor,
                            modifier = Modifier
                                .size(21.dp)
                                .graphicsLayer {
                                    scaleX = iconScale
                                    scaleY = iconScale
                                }
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = tab.label,
                            fontSize = 10.5.sp,
                            lineHeight = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = contentColor,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
