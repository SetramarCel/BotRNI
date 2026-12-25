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
import com.example.automation.BotRuntimeState
import com.example.automation.BotTarget
import com.example.automation.RobotAccessibilityService
import com.example.automation.RobotCommand
import com.example.automation.RobotLogEntry
import com.example.automation.RobotStateStore
import com.example.automation.RobotVoiceEngine
import com.example.data.AppUpdateChecker
import com.example.data.BrokenLinkAction
import com.example.data.ReturnToChromeMode
import com.example.data.RobotConfig
import com.example.data.RobotPreferencesRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class InstalledAppsStatus(
    val chromeInstalled: Boolean = false,
    val viaInstalled: Boolean = false,
    val instagramLiteInstalled: Boolean = false,
    val instagramFullInstalled: Boolean = false
)

data class UpdateUiStatus(
    val isChecking: Boolean = false,
    val message: String = ""
)

data class RobotDashboardUiState(
    val isServiceConnected: Boolean = false,
    val isServiceEnabledInSettings: Boolean = false,
    val chromeState: BotRuntimeState = BotRuntimeState(BotTarget.CHROME),
    val viaState: BotRuntimeState = BotRuntimeState(BotTarget.VIA),
    val lastVoiceAnnouncement: String = "",
    val totalCompleted: Int = 0,
    val config: RobotConfig = RobotConfig(),
    val logs: List<RobotLogEntry> = emptyList(),
    val installedApps: InstalledAppsStatus = InstalledAppsStatus(),
    val updateStatus: UpdateUiStatus = UpdateUiStatus()
) {
    val isServiceEnabled: Boolean get() = isServiceConnected || isServiceEnabledInSettings
    val isServiceKilled: Boolean get() = isServiceEnabledInSettings && !isServiceConnected
    val sessionCompletedTotal: Int get() = chromeState.sessionCompleted + viaState.sessionCompleted
}

class RobotViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = RobotPreferencesRepository(application.applicationContext)
    private val systemAccessibilityEnabled = MutableStateFlow(false)
    private val installedAppsState = MutableStateFlow(InstalledAppsStatus())
    private val updateUiStatus = MutableStateFlow(UpdateUiStatus())
    private var previewVoiceEngine: RobotVoiceEngine? = null

    private val botsFlow = combine(
        RobotStateStore.isServiceConnected,
        systemAccessibilityEnabled,
        RobotStateStore.chromeState,
        RobotStateStore.viaState,
        updateUiStatus
    ) { connected, sysEnabled, chrome, via, upd ->
        RuntimeSnapshot(
            isConnected = connected,
            isEnabledInSettings = sysEnabled,
            chrome = chrome,
            via = via,
            updateStatus = upd
        )
    }

    val uiState: StateFlow<RobotDashboardUiState> = combine(
        botsFlow,
        repository.totalCompletedTasksFlow,
        repository.configFlow,
        RobotStateStore.logs,
        installedAppsState,
        RobotStateStore.lastVoiceAnnouncement
    ) { values ->
        val runtime = values[0] as RuntimeSnapshot
        val totalCount = values[1] as Int
        val config = values[2] as RobotConfig
        @Suppress("UNCHECKED_CAST")
        val logs = values[3] as List<RobotLogEntry>
        val apps = values[4] as InstalledAppsStatus
        val lastAnnouncement = values[5] as String

        RobotDashboardUiState(
            isServiceConnected = runtime.isConnected,
            isServiceEnabledInSettings = runtime.isEnabledInSettings,
            chromeState = runtime.chrome,
            viaState = runtime.via,
            lastVoiceAnnouncement = lastAnnouncement,
            totalCompleted = totalCount,
            config = config,
            logs = logs,
            installedApps = apps,
            updateStatus = runtime.updateStatus
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = RobotDashboardUiState()
    )

    init {
        refreshSystemStatus()
        viewModelScope.launch {
            val cfg = repository.configFlow.first()
            if (cfg.autoUpdateCheckEnabled && AppUpdateChecker.isDue(cfg.lastUpdateCheckMs)) {
                runUpdateCheck(cfg.updateRepoPath)
            }
        }
    }

    fun refreshSystemStatus() {
        val ctx = getApplication<Application>()
        systemAccessibilityEnabled.value = isAccessibilityServiceEnabledInSettings(ctx)
        installedAppsState.value = InstalledAppsStatus(
            chromeInstalled = isPackageInstalled(ctx, "com.android.chrome") ||
                isPackageInstalled(ctx, "com.chrome.beta") ||
                isPackageInstalled(ctx, "com.chrome.dev"),
            viaInstalled = isPackageInstalled(ctx, "mark.via.gp") ||
                isPackageInstalled(ctx, "mark.via") ||
                isPackageInstalled(ctx, "mark.via.pro"),
            instagramLiteInstalled = isPackageInstalled(ctx, "com.instagram.lite"),
            instagramFullInstalled = isPackageInstalled(ctx, "com.instagram.android")
        )
    }

    fun startOrResume(target: BotTarget) {
        RobotStateStore.sendCommand(RobotCommand.StartOrResume(target))
    }

    fun pause(target: BotTarget) {
        RobotStateStore.sendCommand(RobotCommand.Pause(target))
    }

    fun stop(target: BotTarget) {
        RobotStateStore.sendCommand(RobotCommand.Stop(target))
    }

    fun startAll() {
        RobotStateStore.sendCommand(RobotCommand.StartAll)
    }

    fun stopAll() {
        RobotStateStore.sendCommand(RobotCommand.StopAll)
    }

    fun clearLogs() {
        RobotStateStore.clearLogs()
    }

    fun checkForUpdatesNow() {
        viewModelScope.launch {
            val cfg = repository.configFlow.first()
            runUpdateCheck(cfg.updateRepoPath)
        }
    }

    private suspend fun runUpdateCheck(repoPath: String) {
        updateUiStatus.value = UpdateUiStatus(isChecking = true, message = "Fanamarinana mise à jour…")
        val result = AppUpdateChecker.checkGitHubUpdate(repoPath)
        val now = System.currentTimeMillis()
        repository.updateConfig {
            it.copy(
                lastUpdateCheckMs = now,
                latestUpdateTag = if (result.hasNewerVersion) result.latestTag else "",
                latestUpdateUrl = result.downloadUrl
            )
        }
        updateUiStatus.value = UpdateUiStatus(isChecking = false, message = result.statusMessage)
    }

    fun updateMinDelay(ms: Long) {
        viewModelScope.launch {
            repository.updateConfig { cfg ->
                val clampedMin = ms.coerceIn(300L, 4000L)
                cfg.copy(
                    minHumanDelayMs = clampedMin,
                    maxHumanDelayMs = maxOf(cfg.maxHumanDelayMs, clampedMin + 200L)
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
            repository.updateConfig { it.copy(followSettleDelayMs = ms.coerceIn(800L, 6000L)) }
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

    fun updateAutoUpdateEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateConfig { it.copy(autoUpdateCheckEnabled = enabled) }
        }
    }

    fun updateRepoPath(path: String) {
        viewModelScope.launch {
            repository.updateConfig { it.copy(updateRepoPath = path.take(80)) }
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
        engine.isVoiceEnabled = true
        engine.speak(
            text = "Il est interdit de vendre cet APK, car le partager endommage le bot.",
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
        openPrSocialInPackages(
            context,
            listOf("com.android.chrome", "com.chrome.beta", "com.chrome.dev"),
            allowDefaultFallback = true
        )
    }

    fun openPrSocialInVia(context: Context) {
        val opened = openPrSocialInPackages(
            context,
            listOf("mark.via.gp", "mark.via", "mark.via.pro"),
            allowDefaultFallback = false
        )
        if (!opened) {
            RobotStateStore.addLog("Via Browser tsy hita — hamarino ny installation Via", isError = true)
        }
    }

    fun openExternalUrl(context: Context, url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        runCatching { context.startActivity(intent) }
    }

    private fun openPrSocialInPackages(
        context: Context,
        targetPackages: List<String>,
        allowDefaultFallback: Boolean
    ): Boolean {
        for (pkg in targetPackages) {
            val urlIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://pr.social/tasks")).apply {
                setPackage(pkg)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            if (runCatching { context.startActivity(urlIntent) }.isSuccess) return true
        }
        if (allowDefaultFallback) {
            val fallback = Intent(Intent.ACTION_VIEW, Uri.parse("https://pr.social/tasks")).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            return runCatching { context.startActivity(fallback) }.isSuccess
        }
        return false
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
        val isConnected: Boolean,
        val isEnabledInSettings: Boolean,
        val chrome: BotRuntimeState,
        val via: BotRuntimeState,
        val updateStatus: UpdateUiStatus
    )
}
