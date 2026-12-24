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
    OPEN_INSTAGRAM(3, "Ouvrir App Instagram"),
    WAIT_AND_SUIVRE(4, "Suivre / J'adore (App IG)"),
    RETURN_TO_CHROME(5, "Retour Firefox"),
    TAP_VERIFIER(6, "Vérifier la tâche"),
    TAP_NEXT_TASK(7, "Tâche suivante ↻")
}

sealed interface RobotCommand {
    data object StartOrResume : RobotCommand
    data object Pause : RobotCommand
    data object Stop : RobotCommand
    data object ShowOverlay : RobotCommand
    data object HideOverlay : RobotCommand
}

sealed interface VoiceActionRequest {
    data object GlobalBack : VoiceActionRequest
    data object ScrollDown : VoiceActionRequest
    data object OpenChrome : VoiceActionRequest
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

    private val _runStatus = MutableStateFlow(RobotRunStatus.IDLE)
    val runStatus: StateFlow<RobotRunStatus> = _runStatus.asStateFlow()

    private val _currentStep = MutableStateFlow(WorkflowStep.IDLE)
    val currentStep: StateFlow<WorkflowStep> = _currentStep.asStateFlow()

    private val _statusDetail = MutableStateFlow("Prêt — Firefox + App Instagram")
    val statusDetail: StateFlow<String> = _statusDetail.asStateFlow()

    private val _lastVoiceAnnouncement = MutableStateFlow("")
    val lastVoiceAnnouncement: StateFlow<String> = _lastVoiceAnnouncement.asStateFlow()

    private val _sessionCompletedCount = MutableStateFlow(0)
    val sessionCompletedCount: StateFlow<Int> = _sessionCompletedCount.asStateFlow()

    private val _logs = MutableStateFlow<List<RobotLogEntry>>(emptyList())
    val logs: StateFlow<List<RobotLogEntry>> = _logs.asStateFlow()

    private val _commands = MutableSharedFlow<RobotCommand>(extraBufferCapacity = 32)
    val commands: SharedFlow<RobotCommand> = _commands.asSharedFlow()

    private val _voiceRequests = MutableSharedFlow<VoiceActionRequest>(extraBufferCapacity = 16)
    val voiceRequests: SharedFlow<VoiceActionRequest> = _voiceRequests.asSharedFlow()

    private var logCounter = 0L
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    fun setServiceConnected(connected: Boolean) {
        _isServiceConnected.value = connected
        if (!connected) {
            _runStatus.value = RobotRunStatus.IDLE
            _currentStep.value = WorkflowStep.IDLE
            _statusDetail.value = "Service d'accessibilité désactivé"
        } else if (_runStatus.value == RobotRunStatus.IDLE) {
            _statusDetail.value = "Prêt — Firefox + App Instagram"
        }
    }

    fun updateState(
        status: RobotRunStatus? = null,
        step: WorkflowStep? = null,
        detail: String? = null
    ) {
        if (status != null) _runStatus.value = status
        if (step != null) _currentStep.value = step
        if (detail != null) _statusDetail.value = detail
    }

    fun incrementSessionCompleted() {
        _sessionCompletedCount.value = _sessionCompletedCount.value + 1
    }

    fun resetSessionCompleted() {
        _sessionCompletedCount.value = 0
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
        _logs.value = (listOf(entry) + _logs.value).take(80)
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
