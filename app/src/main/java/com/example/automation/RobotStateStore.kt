package com.example.automation

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class BotTarget(val shortLabel: String, val displayLabel: String) {
    CHROME("Chrome", "PR.social Chrome (+ App IG)"),
    VIA("Via", "PR.social Via (IG Web)")
}

enum class RobotRunStatus(val label: String) {
    IDLE("Prêt"),
    RUNNING("En cours"),
    WAITING_LOADING("Attente…"),
    PAUSED("En pause"),
    ERROR("Erreur / Bloqué")
}

enum class WorkflowStep(val stepNumber: Int, val label: String) {
    IDLE(0, "En attente de démarrage"),
    SELECT_TASK(1, "Abonnement / J'aime"),
    TAP_COMMENCER(2, "Commencer la tâche"),
    OPEN_INSTAGRAM(3, "Ouvrir Instagram"),
    WAIT_AND_SUIVRE(4, "Suivre / S'abonner / J'adore"),
    RETURN_TO_BROWSER(5, "Retour navigateur"),
    TAP_VERIFIER(6, "Vérifier (après 2s)"),
    TAP_NEXT_TASK(7, "Tâche suivante ↻")
}

data class BotRuntimeState(
    val target: BotTarget,
    val runStatus: RobotRunStatus = RobotRunStatus.IDLE,
    val currentStep: WorkflowStep = WorkflowStep.IDLE,
    val statusDetail: String = if (target == BotTarget.CHROME) "Prêt — Chrome + App IG" else "Prêt — Via (IG Web)",
    val sessionCompleted: Int = 0
)

sealed interface RobotCommand {
    data class StartOrResume(val target: BotTarget) : RobotCommand
    data class Pause(val target: BotTarget) : RobotCommand
    data class Stop(val target: BotTarget) : RobotCommand
    data object StartAll : RobotCommand
    data object PauseAll : RobotCommand
    data object StopAll : RobotCommand
    data object ShowOverlay : RobotCommand
    data object HideOverlay : RobotCommand
}

sealed interface VoiceActionRequest {
    data object GlobalBack : VoiceActionRequest
    data object ScrollDown : VoiceActionRequest
    data class OpenBrowser(val target: BotTarget) : VoiceActionRequest
    data object RefreshPage : VoiceActionRequest
    data class TapByText(val targetQuery: String, val rawSpeech: String) : VoiceActionRequest
}

data class RobotLogEntry(
    val id: Long,
    val timestamp: String,
    val message: String,
    val isError: Boolean = false
)

object RobotStateStore {
    private val _isServiceConnected = MutableStateFlow(false)
    val isServiceConnected: StateFlow<Boolean> = _isServiceConnected.asStateFlow()

    private val _chromeState = MutableStateFlow(BotRuntimeState(BotTarget.CHROME))
    val chromeState: StateFlow<BotRuntimeState> = _chromeState.asStateFlow()

    private val _viaState = MutableStateFlow(BotRuntimeState(BotTarget.VIA))
    val viaState: StateFlow<BotRuntimeState> = _viaState.asStateFlow()

    private val _lastVoiceAnnouncement = MutableStateFlow("")
    val lastVoiceAnnouncement: StateFlow<String> = _lastVoiceAnnouncement.asStateFlow()

    private val _logs = MutableStateFlow<List<RobotLogEntry>>(emptyList())
    val logs: StateFlow<List<RobotLogEntry>> = _logs.asStateFlow()

    private val _commands = MutableSharedFlow<RobotCommand>(extraBufferCapacity = 32)
    val commands: SharedFlow<RobotCommand> = _commands.asSharedFlow()

    private val _voiceRequests = MutableSharedFlow<VoiceActionRequest>(extraBufferCapacity = 16)
    val voiceRequests: SharedFlow<VoiceActionRequest> = _voiceRequests.asSharedFlow()

    private var logCounter = 0L
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    fun stateOf(target: BotTarget): BotRuntimeState {
        return if (target == BotTarget.CHROME) _chromeState.value else _viaState.value
    }

    fun setServiceConnected(connected: Boolean) {
        _isServiceConnected.value = connected
        if (!connected) {
            _chromeState.value = BotRuntimeState(
                target = BotTarget.CHROME,
                statusDetail = "Accessibilité inactive"
            )
            _viaState.value = BotRuntimeState(
                target = BotTarget.VIA,
                statusDetail = "Accessibilité inactive"
            )
        } else {
            if (_chromeState.value.runStatus == RobotRunStatus.IDLE) {
                _chromeState.value = _chromeState.value.copy(statusDetail = "Prêt — Chrome + App IG")
            }
            if (_viaState.value.runStatus == RobotRunStatus.IDLE) {
                _viaState.value = _viaState.value.copy(statusDetail = "Prêt — Via (IG Web)")
            }
        }
    }

    fun updateBotState(
        target: BotTarget,
        status: RobotRunStatus? = null,
        step: WorkflowStep? = null,
        detail: String? = null
    ) {
        val flow = if (target == BotTarget.CHROME) _chromeState else _viaState
        val current = flow.value
        flow.value = current.copy(
            runStatus = status ?: current.runStatus,
            currentStep = step ?: current.currentStep,
            statusDetail = detail ?: current.statusDetail
        )
    }

    fun incrementSessionCompleted(target: BotTarget) {
        val flow = if (target == BotTarget.CHROME) _chromeState else _viaState
        flow.value = flow.value.copy(sessionCompleted = flow.value.sessionCompleted + 1)
    }

    fun resetSessionCompleted(target: BotTarget) {
        val flow = if (target == BotTarget.CHROME) _chromeState else _viaState
        flow.value = flow.value.copy(sessionCompleted = 0)
    }

    fun setLastVoiceAnnouncement(text: String) {
        _lastVoiceAnnouncement.value = text
    }

    fun addLog(message: String, isError: Boolean = false) {
        val entry = RobotLogEntry(
            id = ++logCounter,
            timestamp = timeFormat.format(Date()),
            message = message,
            isError = isError
        )
        _logs.value = (listOf(entry) + _logs.value).take(90)
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }

    fun sendCommand(command: RobotCommand) {
        _commands.tryEmit(command)
    }

    fun sendVoiceRequest(request: VoiceActionRequest) {
        _voiceRequests.tryEmit(request)
    }
}
