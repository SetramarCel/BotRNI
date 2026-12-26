package com.example.automation

import com.example.data.BotRunStatus
import com.example.data.BotRuntimeState
import com.example.data.BotTarget
import com.example.data.LogEntry
import com.example.data.TaskKind
import com.example.data.UpdateInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

object AsabyrnimadaState {
    private val nextLogId = AtomicLong(1L)
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private val _serviceConnected = MutableStateFlow(false)
    val serviceConnected: StateFlow<Boolean> = _serviceConnected.asStateFlow()

    private val _chromeState = MutableStateFlow(BotRuntimeState(BotTarget.CHROME))
    val chromeState: StateFlow<BotRuntimeState> = _chromeState.asStateFlow()

    private val _viaState = MutableStateFlow(BotRuntimeState(BotTarget.VIA))
    val viaState: StateFlow<BotRuntimeState> = _viaState.asStateFlow()

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    private val _updateInfo = MutableStateFlow<UpdateInfo?>(null)
    val updateInfo: StateFlow<UpdateInfo?> = _updateInfo.asStateFlow()

    private val commandListeners = mutableListOf<(BotCommand) -> Unit>()

    sealed interface BotCommand {
        data class Start(val target: BotTarget) : BotCommand
        data class Pause(val target: BotTarget) : BotCommand
        data class Stop(val target: BotTarget) : BotCommand
        data object StartBoth : BotCommand
        data object StopBoth : BotCommand
        data object TestVoice : BotCommand
    }

    fun setServiceConnected(connected: Boolean) {
        _serviceConnected.value = connected
        if (!connected) {
            _chromeState.update { it.copy(status = BotRunStatus.STOPPED, isRunning = false, isPaused = false, detail = "Service arrêté") }
            _viaState.update { it.copy(status = BotRunStatus.STOPPED, isRunning = false, isPaused = false, detail = "Service arrêté") }
        }
    }

    fun updateBot(
        target: BotTarget,
        status: BotRunStatus? = null,
        detail: String? = null,
        activeUsername: String? = null,
        clearUsername: Boolean = false,
        activeTaskKind: TaskKind? = null,
        isRunning: Boolean? = null,
        isPaused: Boolean? = null,
        protectionRemainingSec: Long? = null,
        incCompleted: Boolean = false,
        incSkippedAlready: Boolean = false,
        incRefresh: Boolean = false
    ) {
        val flow = if (target == BotTarget.CHROME) _chromeState else _viaState
        flow.update { s ->
            s.copy(
                status = status ?: s.status,
                detail = detail ?: s.detail,
                activeUsername = if (clearUsername) null else (activeUsername ?: s.activeUsername),
                activeTaskKind = activeTaskKind ?: s.activeTaskKind,
                isRunning = isRunning ?: s.isRunning,
                isPaused = isPaused ?: s.isPaused,
                protectionRemainingSec = protectionRemainingSec ?: s.protectionRemainingSec,
                tasksCompleted = s.tasksCompleted + if (incCompleted) 1 else 0,
                skippedAlreadyDone = s.skippedAlreadyDone + if (incSkippedAlready) 1 else 0,
                refreshCycles = s.refreshCycles + if (incRefresh) 1 else 0
            )
        }
    }

    fun setUpdateInfo(info: UpdateInfo) {
        _updateInfo.value = info
    }

    fun log(message: String, target: BotTarget? = null, isError: Boolean = false) {
        val entry = LogEntry(
            id = nextLogId.getAndIncrement(),
            timeText = timeFmt.format(Date()),
            target = target,
            message = message,
            isError = isError
        )
        _logs.update { list -> (listOf(entry) + list).take(60) }
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }

    fun registerListener(listener: (BotCommand) -> Unit) {
        synchronized(commandListeners) {
            commandListeners.add(listener)
        }
    }

    fun unregisterListener(listener: (BotCommand) -> Unit) {
        synchronized(commandListeners) {
            commandListeners.remove(listener)
        }
    }

    fun sendCommand(command: BotCommand) {
        val snapshot = synchronized(commandListeners) { commandListeners.toList() }
        snapshot.forEach { it(command) }
    }
}
