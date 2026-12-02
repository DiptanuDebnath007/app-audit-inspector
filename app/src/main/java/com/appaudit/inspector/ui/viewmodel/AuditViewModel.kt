package com.appaudit.inspector.ui.viewmodel

import android.app.Application
import android.content.ComponentName
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.appaudit.inspector.data.AuditRepository
import com.appaudit.inspector.model.AuditConfig
import com.appaudit.inspector.model.AuditSession
import com.appaudit.inspector.model.InstalledAppInfo
import com.appaudit.inspector.model.LiveAuditState
import com.appaudit.inspector.service.InspectorAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class PermissionStatus(
    val accessibilityEnabled: Boolean = false,
    val overlayEnabled: Boolean = false
)

class AuditViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = AuditRepository(application)

    private val _installedApps = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    val installedApps: StateFlow<List<InstalledAppInfo>> = _installedApps.asStateFlow()

    private val _sessions = MutableStateFlow<List<AuditSession>>(emptyList())
    val sessions: StateFlow<List<AuditSession>> = _sessions.asStateFlow()

    private val _config = MutableStateFlow(repository.getConfig())
    val config: StateFlow<AuditConfig> = _config.asStateFlow()

    private val _permissions = MutableStateFlow(PermissionStatus())
    val permissions: StateFlow<PermissionStatus> = _permissions.asStateFlow()

    val liveState: StateFlow<LiveAuditState> = InspectorAccessibilityService.liveState
    val completedSessionId: StateFlow<String?> = InspectorAccessibilityService.completedSessionId

    init {
        refreshPermissions()
        refreshInstalledApps()
        refreshSessions()
    }

    fun refreshPermissions() {
        val ctx = getApplication<Application>()
        val accEnabled = isAccessibilityServiceEnabled()
        val overlayEnabled = Settings.canDrawOverlays(ctx)
        _permissions.value = PermissionStatus(
            accessibilityEnabled = accEnabled,
            overlayEnabled = overlayEnabled
        )
    }

    fun refreshInstalledApps() {
        viewModelScope.launch(Dispatchers.IO) {
            val ctx = getApplication<Application>()
            val pm = ctx.packageManager
            val packages = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(0)
            }

            val list = packages.mapNotNull { appInfo ->
                if (appInfo.packageName == ctx.packageName) return@mapNotNull null
                if (pm.getLaunchIntentForPackage(appInfo.packageName) == null) return@mapNotNull null

                val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val label = pm.getApplicationLabel(appInfo).toString()
                val version = runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        pm.getPackageInfo(appInfo.packageName, PackageManager.PackageInfoFlags.of(0)).versionName
                    } else {
                        @Suppress("DEPRECATION")
                        pm.getPackageInfo(appInfo.packageName, 0).versionName
                    }
                }.getOrNull() ?: "1.0"

                InstalledAppInfo(
                    packageName = appInfo.packageName,
                    appName = label,
                    versionName = version,
                    isSystemApp = isSystem
                )
            }.sortedWith(compareBy<InstalledAppInfo> { it.isSystemApp }.thenBy { it.appName.lowercase() })

            _installedApps.value = list
        }
    }

    fun refreshSessions() {
        viewModelScope.launch(Dispatchers.IO) {
            _sessions.value = repository.loadAllSessions()
        }
    }

    fun getSession(sessionId: String): AuditSession? {
        return _sessions.value.firstOrNull { it.id == sessionId } ?: repository.loadSession(sessionId)
    }

    fun updateConfig(newConfig: AuditConfig) {
        repository.saveConfig(newConfig)
        _config.value = repository.getConfig()
    }

    fun startAudit(app: InstalledAppInfo): Boolean {
        val service = InspectorAccessibilityService.instance ?: return false
        service.startAudit(app.packageName, app.appName, _config.value)
        return true
    }

    fun stopAudit() {
        InspectorAccessibilityService.instance?.stopAudit(openReportScreen = false)
        refreshSessions()
    }

    fun togglePause() {
        InspectorAccessibilityService.instance?.togglePause()
    }

    fun deleteSession(sessionId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.deleteSession(sessionId)
            _sessions.value = repository.loadAllSessions()
        }
    }

    fun clearCompletedNavigation() {
        InspectorAccessibilityService.clearCompletedSignal()
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        val ctx = getApplication<Application>()
        val expected = ComponentName(ctx, InspectorAccessibilityService::class.java).flattenToString()
        val enabledServices = Settings.Secure.getString(
            ctx.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabledServices)
        while (splitter.hasNext()) {
            val component = splitter.next()
            if (component.equals(expected, ignoreCase = true)) {
                return true
            }
        }
        return false
    }
}
