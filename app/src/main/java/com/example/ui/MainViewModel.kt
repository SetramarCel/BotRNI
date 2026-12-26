package com.example.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.automation.AsabyrnimadaState
import com.example.data.AppConfig
import com.example.data.BotTarget
import com.example.data.PreferencesStore
import com.example.data.UpdateChecker
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = PreferencesStore(application.applicationContext)

    val config: StateFlow<AppConfig> = prefs.configFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = AppConfig()
    )

    val serviceConnected = AsabyrnimadaState.serviceConnected
    val chromeState = AsabyrnimadaState.chromeState
    val viaState = AsabyrnimadaState.viaState
    val logs = AsabyrnimadaState.logs
    val updateInfo = AsabyrnimadaState.updateInfo

    fun updateConfig(transform: (AppConfig) -> AppConfig) {
        viewModelScope.launch { prefs.updateConfig(transform) }
    }

    fun startBot(target: BotTarget) {
        AsabyrnimadaState.sendCommand(AsabyrnimadaState.BotCommand.Start(target))
    }

    fun pauseBot(target: BotTarget) {
        AsabyrnimadaState.sendCommand(AsabyrnimadaState.BotCommand.Pause(target))
    }

    fun stopBot(target: BotTarget) {
        AsabyrnimadaState.sendCommand(AsabyrnimadaState.BotCommand.Stop(target))
    }

    fun startBoth() = AsabyrnimadaState.sendCommand(AsabyrnimadaState.BotCommand.StartBoth)
    fun stopBoth() = AsabyrnimadaState.sendCommand(AsabyrnimadaState.BotCommand.StopBoth)
    fun testVoice() = AsabyrnimadaState.sendCommand(AsabyrnimadaState.BotCommand.TestVoice)
    fun clearLogs() = AsabyrnimadaState.clearLogs()

    fun checkUpdatesNow() {
        viewModelScope.launch {
            val info = UpdateChecker.checkLatestRelease()
            prefs.saveLastUpdateCheck(info.checkedAtMs)
            AsabyrnimadaState.setUpdateInfo(info)
            AsabyrnimadaState.log(info.statusMessage)
        }
    }

    fun openUrl(url: String) {
        val ctx = getApplication<Application>()
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        runCatching { ctx.startActivity(intent) }
    }

    fun openAccessibilitySettings() {
        val ctx = getApplication<Application>()
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        runCatching { ctx.startActivity(intent) }
    }

    fun openPrSocialInChrome() {
        openInPackages(
            listOf("com.android.chrome", "com.chrome.beta", "com.chrome.dev"),
            "https://pr.social/tasks",
            "Chrome"
        )
    }

    fun openPrSocialInVia() {
        openInPackages(
            listOf("mark.via.gp", "mark.via", "mark.via.pro"),
            "https://pr.social/tasks",
            "Via Browser"
        )
    }

    private fun openInPackages(packages: List<String>, url: String, label: String) {
        val ctx = getApplication<Application>()
        val pm = ctx.packageManager
        for (pkg in packages) {
            if (pm.getLaunchIntentForPackage(pkg) != null) {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    setPackage(pkg)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                if (runCatching { ctx.startActivity(intent) }.isSuccess) return
            }
        }
        AsabyrnimadaState.log("$label non installé", isError = true)
    }
}
