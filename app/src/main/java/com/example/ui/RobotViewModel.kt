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
import com.example.data.AccessCodeManager
import com.example.data.BrokenLinkAction
import com.example.data.LicenseCheckResult
import com.example.data.LicenseCodeRecord
import com.example.data.LicenseRepository
import com.example.data.RedeemCodeResult
import com.example.data.ReturnToChromeMode
import com.example.data.RobotConfig
import com.example.data.RobotPreferencesRepository
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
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
    val statusDetail: String = "",
    val lastVoiceAnnouncement: String = "",
    val sessionCompleted: Int = 0,
    val totalCompleted: Int = 0,
    val config: RobotConfig = RobotConfig(),
    val logs: List<RobotLogEntry> = emptyList(),
    val installedApps: InstalledAppsStatus = InstalledAppsStatus()
)

class RobotViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = RobotPreferencesRepository(application.applicationContext)
    private val licenseRepository = LicenseRepository(application.applicationContext)
    private val deviceId = AccessCodeManager.getDeviceId(application.applicationContext)
    private val systemAccessibilityEnabled = MutableStateFlow(false)
    private val installedAppsState = MutableStateFlow(InstalledAppsStatus())

    private val _isAccessChecking = MutableStateFlow(true)
    val isAccessChecking: StateFlow<Boolean> = _isAccessChecking
    private val _isAccessBusy = MutableStateFlow(false)
    val isAccessBusy: StateFlow<Boolean> = _isAccessBusy
    private val _isAccessUnlocked = MutableStateFlow(false)
    val isAccessUnlocked: StateFlow<Boolean> = _isAccessUnlocked
    private val _isVerifiedOwner = MutableStateFlow(false)
    val isVerifiedOwner: StateFlow<Boolean> = _isVerifiedOwner
    private val _accessError = MutableStateFlow<String?>(null)
    val accessError: StateFlow<String?> = _accessError

    private val _claimedCodes = MutableStateFlow<List<LicenseCodeRecord>>(emptyList())
    val claimedCodes: StateFlow<List<LicenseCodeRecord>> = _claimedCodes
    private val _isAdminLoading = MutableStateFlow(false)
    val isAdminLoading: StateFlow<Boolean> = _isAdminLoading
    private val _adminMessage = MutableStateFlow<String?>(null)
    val adminMessage: StateFlow<String?> = _adminMessage

    val deviceIdShort: String = deviceId.take(10).uppercase()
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

    fun onAuthStateChanged(uid: String?) {
        _accessError.value = null
        _adminMessage.value = null
        if (uid.isNullOrBlank()) {
            _isVerifiedOwner.value = false
            _isAccessUnlocked.value = false
            _claimedCodes.value = emptyList()
            _isAccessChecking.value = false
            _isAccessBusy.value = false
            viewModelScope.launch {
                repository.clearUnlockedAccessCode()
            }
            return
        }
        checkLicenseForCurrentUser()
    }

    fun finishInitialAuthCheckWithoutUser() {
        _isAccessChecking.value = false
    }

    fun setAccessError(message: String?) {
        _accessError.value = message
    }

    fun setAccessBusy(busy: Boolean) {
        _isAccessBusy.value = busy
    }

    fun checkLicenseForCurrentUser() {
        val currentUser = Firebase.auth.currentUser
        if (currentUser == null) {
            _isVerifiedOwner.value = false
            _isAccessUnlocked.value = false
            _isAccessChecking.value = false
            return
        }

        val owner = licenseRepository.isVerifiedOwner()
        _isVerifiedOwner.value = owner
        if (owner) {
            _isAccessUnlocked.value = true
            _isAccessChecking.value = false
            _accessError.value = null
            return
        }

        _isAccessChecking.value = true
        viewModelScope.launch {
            when (val result = licenseRepository.checkCurrentUserLicense(deviceId)) {
                is LicenseCheckResult.Unlocked -> {
                    repository.saveUnlockedAccessCode(result.codeHash, deviceId)
                    _isAccessUnlocked.value = true
                    _accessError.value = null
                }
                LicenseCheckResult.NeedsCode -> {
                    repository.clearUnlockedAccessCode()
                    _isAccessUnlocked.value = false
                }
                is LicenseCheckResult.WrongDevice -> {
                    repository.clearUnlockedAccessCode()
                    _isAccessUnlocked.value = false
                    _accessError.value = result.message
                }
                is LicenseCheckResult.Error -> {
                    // Fail closed if not locally verified for this device
                    val localValid = repository.isAccessUnlocked(deviceId)
                    _isAccessUnlocked.value = localValid
                    if (!localValid) {
                        _accessError.value = result.message
                    }
                }
            }
            _isAccessChecking.value = false
        }
    }

    fun submitAccessCode(rawCode: String) {
        _accessError.value = null
        _isAccessBusy.value = true
        viewModelScope.launch {
            when (val result = licenseRepository.redeemCode(rawCode, deviceId)) {
                is RedeemCodeResult.Success -> {
                    repository.saveUnlockedAccessCode(result.codeHash, deviceId)
                    _isAccessUnlocked.value = true
                    _accessError.value = null
                }
                RedeemCodeResult.InvalidCode -> {
                    _accessError.value = "Code diso — hamarino tsara na mangataha code amin'ny tompony."
                }
                RedeemCodeResult.AlreadyUsedByOtherDevice -> {
                    _accessError.value = "Efa nampiasaina tamin'ny téléphone na kaonty hafa ity code ity. Code 1 = téléphone 1 ihany."
                }
                is RedeemCodeResult.Error -> {
                    _accessError.value = result.message
                }
            }
            _isAccessBusy.value = false
        }
    }

    fun refreshClaimedCodes() {
        if (!_isVerifiedOwner.value) return
        _isAdminLoading.value = true
        _adminMessage.value = null
        viewModelScope.launch {
            licenseRepository.listClaimedCodes()
                .onSuccess { list ->
                    _claimedCodes.value = list
                }
                .onFailure { err ->
                    _adminMessage.value = err.localizedMessage ?: "Tsy afaka namaky ny lisitra."
                }
            _isAdminLoading.value = false
        }
    }

    fun resetClaimedCode(record: LicenseCodeRecord) {
        if (!_isVerifiedOwner.value || record.id.isBlank()) return
        _isAdminLoading.value = true
        _adminMessage.value = null
        viewModelScope.launch {
            licenseRepository.resetClaimedCode(record.id, record.boundUid)
                .onSuccess {
                    _claimedCodes.value = _claimedCodes.value.filterNot { it.id == record.id }
                    _adminMessage.value = "Voaverina ny code — azo ampiasaina amin'ny téléphone vaovao."
                }
                .onFailure { err ->
                    _adminMessage.value = err.localizedMessage ?: "Tsy voaverina ilay code."
                }
            _isAdminLoading.value = false
        }
    }

    fun clearAccessError() {
        _accessError.value = null
    }

    fun refreshSystemStatus() {
        val ctx = getApplication<Application>()
        systemAccessibilityEnabled.value = isAccessibilityServiceEnabledInSettings(ctx)
        installedAppsState.value = InstalledAppsStatus(
            chromeInstalled = isPackageInstalled(ctx, "com.android.chrome") ||
                isPackageInstalled(ctx, "com.chrome.beta"),
            instagramLiteInstalled = isPackageInstalled(ctx, "com.instagram.lite"),
            instagramFullInstalled = isPackageInstalled(ctx, "com.instagram.android")
        )
    }

    fun startOrResume() {
        RobotStateStore.sendCommand(RobotCommand.START_OR_RESUME)
    }

    fun pause() {
        RobotStateStore.sendCommand(RobotCommand.PAUSE)
    }

    fun stop() {
        RobotStateStore.sendCommand(RobotCommand.STOP)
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
                if (show) RobotCommand.SHOW_OVERLAY else RobotCommand.HIDE_OVERLAY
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
        val urlIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://pr.social/tasks")).apply {
            setPackage("com.android.chrome")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val launchedChrome = runCatching { context.startActivity(urlIntent) }.isSuccess
        if (!launchedChrome) {
            val fallback = Intent(Intent.ACTION_VIEW, Uri.parse("https://pr.social/tasks")).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            runCatching { context.startActivity(fallback) }
        }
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
