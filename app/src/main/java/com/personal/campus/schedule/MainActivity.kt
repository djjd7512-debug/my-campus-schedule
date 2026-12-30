package com.personal.campus.schedule

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personal.campus.schedule.data.preferences.UserSettings
import com.personal.campus.schedule.reminder.ReminderNotificationHelper
import com.personal.campus.schedule.ui.CampusScheduleApp
import com.personal.campus.schedule.ui.theme.LocalIsDarkTheme
import com.personal.campus.schedule.ui.theme.MyCampusScheduleTheme
import com.personal.campus.schedule.widget.WidgetUpdateHelper

class MainActivity : ComponentActivity() {

    private var pendingTab by mutableStateOf<String?>(null)
    private var pendingSessionId by mutableStateOf<Long?>(null)
    private var pendingOpenUpdateDialog by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        consumeIntent(intent)

        val app = application as ScheduleApplication

        setContent {
            val settings by app.preferences.settingsFlow.collectAsStateWithLifecycle(
                initialValue = UserSettings()
            )
            MyCampusScheduleTheme(
                themeMode = settings.themeMode,
                glassEffectMode = settings.glassEffectMode
            ) {
                val isDark = LocalIsDarkTheme.current
                LaunchedEffect(isDark) {
                    val barStyle = if (isDark) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    }
                    enableEdgeToEdge(
                        statusBarStyle = barStyle,
                        navigationBarStyle = barStyle
                    )
                }

                CampusScheduleApp(
                    launchTabRequest = pendingTab,
                    launchSessionId = pendingSessionId,
                    launchOpenUpdateDialog = pendingOpenUpdateDialog,
                    onConsumeLaunchRequest = {
                        pendingTab = null
                        pendingSessionId = null
                        pendingOpenUpdateDialog = false
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        (application as? ScheduleApplication)?.updateManager?.refreshInstallPermissionState()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeIntent(intent)
    }

    private fun consumeIntent(intent: Intent?) {
        if (intent == null) return
        val tab = intent.getStringExtra(WidgetUpdateHelper.EXTRA_OPEN_TAB)
        val sessionId = intent.getLongExtra(WidgetUpdateHelper.EXTRA_COURSE_SESSION_ID, -1L)
        val openUpdate = intent.getBooleanExtra(ReminderNotificationHelper.EXTRA_OPEN_UPDATE_DIALOG, false)
        if (tab != null) {
            pendingTab = tab
        }
        if (sessionId > 0L) {
            pendingSessionId = sessionId
        }
        if (openUpdate) {
            pendingOpenUpdateDialog = true
        }
    }
}
