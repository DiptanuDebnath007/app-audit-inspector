package com.appaudit.inspector

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.appaudit.inspector.ui.screens.HomeScreen
import com.appaudit.inspector.ui.screens.LiveAuditScreen
import com.appaudit.inspector.ui.screens.ReportDetailScreen
import com.appaudit.inspector.ui.screens.ReportListScreen
import com.appaudit.inspector.ui.screens.SettingsScreen
import com.appaudit.inspector.ui.theme.AppAuditTheme
import com.appaudit.inspector.ui.viewmodel.AuditViewModel
import kotlinx.coroutines.launch

private enum class MainTab(val label: String) {
    INSPECT("Inspect"),
    LIVE("Live"),
    REPORTS("Reports"),
    SETTINGS("Settings")
}

class MainActivity : ComponentActivity() {

    private val viewModel: AuditViewModel by viewModels()
    private val pendingOpenSessionId = mutableStateOf<String?>(null)

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* handled gracefully */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestNotificationPermissionIfNeeded()
        handleIntent(intent)

        setContent {
            AppAuditTheme {
                val apps by viewModel.installedApps.collectAsState()
                val sessions by viewModel.sessions.collectAsState()
                val config by viewModel.config.collectAsState()
                val permissions by viewModel.permissions.collectAsState()
                val liveState by viewModel.liveState.collectAsState()
                val completedSessionId by viewModel.completedSessionId.collectAsState()

                var currentTab by remember { mutableStateOf(MainTab.INSPECT) }
                var selectedSessionId by remember { mutableStateOf<String?>(null) }

                val snackbarHostState = remember { SnackbarHostState() }
                val scope = rememberCoroutineScope()

                val intentSession = pendingOpenSessionId.value
                LaunchedEffect(intentSession) {
                    if (intentSession != null) {
                        viewModel.refreshSessions()
                        selectedSessionId = intentSession
                        currentTab = MainTab.REPORTS
                        pendingOpenSessionId.value = null
                    }
                }

                LaunchedEffect(completedSessionId) {
                    if (completedSessionId != null) {
                        viewModel.refreshSessions()
                    }
                }

                Scaffold(
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    bottomBar = {
                        if (selectedSessionId == null) {
                            NavigationBar {
                                NavigationBarItem(
                                    selected = currentTab == MainTab.INSPECT,
                                    onClick = { currentTab = MainTab.INSPECT },
                                    icon = { Icon(Icons.Default.BugReport, contentDescription = null) },
                                    label = { Text(MainTab.INSPECT.label) }
                                )
                                NavigationBarItem(
                                    selected = currentTab == MainTab.LIVE,
                                    onClick = { currentTab = MainTab.LIVE },
                                    icon = { Icon(Icons.Default.PlayCircle, contentDescription = null) },
                                    label = { Text(MainTab.LIVE.label) }
                                )
                                NavigationBarItem(
                                    selected = currentTab == MainTab.REPORTS,
                                    onClick = {
                                        viewModel.refreshSessions()
                                        currentTab = MainTab.REPORTS
                                    },
                                    icon = { Icon(Icons.Default.Assessment, contentDescription = null) },
                                    label = { Text(MainTab.REPORTS.label) }
                                )
                                NavigationBarItem(
                                    selected = currentTab == MainTab.SETTINGS,
                                    onClick = { currentTab = MainTab.SETTINGS },
                                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                                    label = { Text(MainTab.SETTINGS.label) }
                                )
                            }
                        }
                    }
                ) { innerPadding ->
                    androidx.compose.foundation.layout.Box(
                        modifier = Modifier.padding(innerPadding)
                    ) {
                        if (selectedSessionId != null) {
                            ReportDetailScreen(
                                session = viewModel.getSession(selectedSessionId!!),
                                onBack = {
                                    selectedSessionId = null
                                    viewModel.clearCompletedNavigation()
                                }
                            )
                        } else {
                            when (currentTab) {
                                MainTab.INSPECT -> HomeScreen(
                                    apps = apps,
                                    permissions = permissions,
                                    onRefreshApps = { viewModel.refreshInstalledApps() },
                                    onStartAudit = { app ->
                                        val started = viewModel.startAudit(app)
                                        if (started) {
                                            currentTab = MainTab.LIVE
                                        } else {
                                            scope.launch {
                                                snackbarHostState.showSnackbar(
                                                    "Please enable AppAudit Accessibility Service first."
                                                )
                                            }
                                        }
                                    }
                                )

                                MainTab.LIVE -> LiveAuditScreen(
                                    state = liveState,
                                    onTogglePause = { viewModel.togglePause() },
                                    onStopAudit = { viewModel.stopAudit() },
                                    onOpenLatestReport = { sid ->
                                        viewModel.refreshSessions()
                                        selectedSessionId = sid
                                        currentTab = MainTab.REPORTS
                                    }
                                )

                                MainTab.REPORTS -> ReportListScreen(
                                    sessions = sessions,
                                    onOpenSession = { sid -> selectedSessionId = sid },
                                    onDeleteSession = { sid -> viewModel.deleteSession(sid) }
                                )

                                MainTab.SETTINGS -> SettingsScreen(
                                    config = config,
                                    onSaveConfig = { viewModel.updateConfig(it) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshPermissions()
        viewModel.refreshSessions()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val sid = intent?.getStringExtra("open_session_id")
        if (!sid.isNullOrBlank()) {
            pendingOpenSessionId.value = sid
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
