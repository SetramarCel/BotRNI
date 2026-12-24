package com.example.ui

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.text.TextUtils
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.automation.RobotAccessibilityService
import com.example.automation.RobotCommand
import com.example.automation.RobotLogEntry
import com.example.automation.RobotRunStatus
import com.example.automation.RobotStateStore
import com.example.automation.RobotVoiceEngine
import com.example.automation.WorkflowStep
import com.example.data.BrokenLinkAction
import com.example.data.BrowserProfileMode
import com.example.data.ReturnToChromeMode
import com.example.data.RobotConfig
import com.example.data.RobotPreferencesRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class InstalledAppsStatus(
    val chromeInstalled: Boolean = false,
    val instagramLiteInstalled: Boolean = false,
    val instagramFullInstalled: Boolean = false
)

data class RobotDashboardUiState(
    val isServiceEnabled: Boolean = false,
    val runStatus: RobotRunStatus = RobotRunStatus.IDLE,
    val currentStep: WorkflowStep = WorkflowStep.IDLE,
    val statusDetail: String = "Prêt — Firefox + App Instagram",
    val lastVoiceAnnouncement: String = "",
    val sessionCompleted: Int = 0,
    val totalCompleted: Int = 0,
    val config: RobotConfig = RobotConfig(),
    val logs: List<RobotLogEntry> = emptyList(),
    val installedApps: InstalledAppsStatus = InstalledAppsStatus()
)

class RobotViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = RobotPreferencesRepository(application.applicationContext)
    private val systemAccessibilityEnabled = MutableStateFlow(false)
    private val installedAppsState = MutableStateFlow(InstalledAppsStatus())
    private var previewVoiceEngine: RobotVoiceEngine? = null

    private val runtimeFlow = combine(
        RobotStateStore.isServiceConnected,
        systemAccessibilityEnabled,
        RobotStateStore.runStatus,
        RobotStateStore.currentStep,
        RobotStateStore.statusDetail
    ) { connected, sysEnabled, status, step, detail ->
        RuntimeSnapshot(
            isEnabled = connected || sysEnabled,
            status = status,
            step = step,
            detail = detail
        )
    }

    val uiState: StateFlow<RobotDashboardUiState> = combine(
        runtimeFlow,
        RobotStateStore.sessionCompletedCount,
        repository.totalCompletedTasksFlow,
        repository.configFlow,
        RobotStateStore.logs,
        installedAppsState,
        RobotStateStore.lastVoiceAnnouncement
    ) { values ->
        val runtime = values[0] as RuntimeSnapshot
        val sessionCount = values[1] as Int
        val totalCount = values[2] as Int
        val config = values[3] as RobotConfig
        @Suppress("UNCHECKED_CAST")
        val logs = values[4] as List<RobotLogEntry>
        val apps = values[5] as InstalledAppsStatus
        val lastAnnouncement = values[6] as String

        RobotDashboardUiState(
            isServiceEnabled = runtime.isEnabled,
            runStatus = runtime.status,
            currentStep = runtime.step,
            statusDetail = runtime.detail,
            lastVoiceAnnouncement = lastAnnouncement,
            sessionCompleted = sessionCount,
            totalCompleted = totalCount,
            config = config,
            logs = logs,
            installedApps = apps
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = RobotDashboardUiState()
    )

    init {
        refreshSystemStatus()
    }

    fun refreshSystemStatus() {
        val ctx = getApplication<Application>()
        systemAccessibilityEnabled.value = isAccessibilityServiceEnabledInSettings(ctx)
        installedAppsState.value = InstalledAppsStatus(
            chromeInstalled = isPackageInstalled(ctx, "org.mozilla.firefox") ||
                isPackageInstalled(ctx, "org.mozilla.fenix") ||
                isPackageInstalled(ctx, "org.mozilla.firefox_beta") ||
                isPackageInstalled(ctx, "org.mozilla.focus") ||
                isPackageInstalled(ctx, "org.mozilla.fennec_fdroid"),
            instagramLiteInstalled = isPackageInstalled(ctx, "com.instagram.lite"),
            instagramFullInstalled = isPackageInstalled(ctx, "com.instagram.android")
        )
    }

    fun startOrResume() {
        RobotStateStore.sendCommand(RobotCommand.StartOrResume)
    }

    fun pause() {
        RobotStateStore.sendCommand(RobotCommand.Pause)
    }

    fun stop() {
        RobotStateStore.sendCommand(RobotCommand.Stop)
    }

    fun clearLogs() {
        RobotStateStore.clearLogs()
    }

    fun updateMinDelay(ms: Long) {
        viewModelScope.launch {
            repository.updateConfig { cfg ->
                val clampedMin = ms.coerceIn(400L, 4000L)
                cfg.copy(
                    minHumanDelayMs = clampedMin,
                    maxHumanDelayMs = maxOf(cfg.maxHumanDelayMs, clampedMin + 300L)
                )
            }
        }
    }

    fun updateMaxDelay(ms: Long) {
        viewModelScope.launch {
            repository.updateConfig { cfg ->
                cfg.copy(maxHumanDelayMs = ms.coerceIn(cfg.minHumanDelayMs + 200L, 6000L))
            }
        }
    }

    fun updateFollowSettleDelay(ms: Long) {
        viewModelScope.launch {
            repository.updateConfig { it.copy(followSettleDelayMs = ms.coerceIn(1000L, 6000L)) }
        }
    }

    fun updateLoadingTimeout(seconds: Int) {
        viewModelScope.launch {
            repository.updateConfig { it.copy(loadingTimeoutSeconds = seconds.coerceIn(10, 60)) }
        }
    }

    fun updateMaxTasksPerRun(count: Int) {
        viewModelScope.launch {
            repository.updateConfig { it.copy(maxTasksPerRun = count.coerceAtLeast(0)) }
        }
    }

    fun updateBrowserProfileMode(mode: BrowserProfileMode) {
        viewModelScope.launch {
            repository.updateConfig { it.copy(browserProfileMode = mode) }
        }
    }

    fun updateReturnToChromeMode(mode: ReturnToChromeMode) {
        viewModelScope.launch {
            repository.updateConfig { it.copy(returnToChromeMode = mode) }
        }
    }

    fun updateBrokenLinkAction(action: BrokenLinkAction) {
        viewModelScope.launch {
            repository.updateConfig { it.copy(brokenLinkAction = action) }
        }
    }

    fun updateShowFloatingOverlay(show: Boolean) {
        viewModelScope.launch {
            repository.updateConfig { it.copy(showFloatingOverlay = show) }
            RobotStateStore.sendCommand(
                if (show) RobotCommand.ShowOverlay else RobotCommand.HideOverlay
            )
        }
    }

    fun updateVoiceEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateConfig { it.copy(voiceEnabled = enabled) }
        }
    }

    fun updateUserDisplayName(name: String) {
        viewModelScope.launch {
            repository.updateConfig { it.copy(userDisplayName = name.take(40)) }
        }
    }

    fun openVoiceCommandDialog(context: Context) {
        val intent = Intent(context, VoiceCommandActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        runCatching { context.startActivity(intent) }
    }

    fun testVoiceGreeting(context: Context) {
        val engine = previewVoiceEngine ?: RobotVoiceEngine(context.applicationContext).also {
            previewVoiceEngine = it
        }
        val activeName = uiState.value.config.userDisplayName.trim().ifBlank { "R'Nirina Marcel" }
        engine.isVoiceEnabled = true
        engine.speak(
            text = "$activeName a créé cette application, et elle n'est pas à vendre.",
            dedupWindowMs = 200L
        )
    }

    override fun onCleared() {
        previewVoiceEngine?.shutdown()
        previewVoiceEngine = null
        super.onCleared()
    }

    fun openAccessibilitySettings(context: Context) {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        runCatching { context.startActivity(intent) }
    }

    fun openAppDetailsSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        runCatching { context.startActivity(intent) }
    }

    fun openPrSocialInChrome(context: Context) {
        val targetPackages = listOf(
            "org.mozilla.firefox",
            "org.mozilla.fenix",
            "org.mozilla.firefox_beta",
            "org.mozilla.focus",
            "org.mozilla.fennec_fdroid"
        )
        for (pkg in targetPackages) {
            val urlIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://pr.social/tasks")).apply {
                setPackage(pkg)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            if (runCatching { context.startActivity(urlIntent) }.isSuccess) return
        }
        val fallback = Intent(Intent.ACTION_VIEW, Uri.parse("https://pr.social/tasks")).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        runCatching { context.startActivity(fallback) }
    }

    private fun isPackageInstalled(context: Context, packageName: String): Boolean {
        return runCatching {
            context.packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
        }.recoverCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(packageName, 0)
        }.isSuccess
    }

    private fun isAccessibilityServiceEnabledInSettings(context: Context): Boolean {
        val expectedComponent = ComponentName(context, RobotAccessibilityService::class.java)
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabledServices)
        while (splitter.hasNext()) {
            val componentStr = splitter.next()
            val parsed = ComponentName.unflattenFromString(componentStr)
            if (parsed != null && parsed == expectedComponent) {
                return true
            }
        }
        return false
    }

    private data class RuntimeSnapshot(
        val isEnabled: Boolean,
        val status: RobotRunStatus,
        val step: WorkflowStep,
        val detail: String
    )
}
