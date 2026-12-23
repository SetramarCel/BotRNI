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

enum class RobotTarget(val displayName: String, val shortLabel: String) {
    CHROME("PR.social Chrome", "Chrome"),
    FIREFOX("PR.social Firefox", "Firefox")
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
    OPEN_INSTAGRAM(3, "Ouvrir App Instagram"),
    WAIT_AND_SUIVRE(4, "Suivre / J'aime (App IG)"),
    RETURN_TO_CHROME(5, "Retour navigateur"),
    TAP_VERIFIER(6, "Vérifier la tâche"),
    TAP_NEXT_TASK(7, "Tâche suivante ↻")
}

data class RobotLaneUiState(
    val target: RobotTarget,
    val runStatus: RobotRunStatus = RobotRunStatus.IDLE,
    val currentStep: WorkflowStep = WorkflowStep.IDLE,
    val statusDetail: String = "Prêt — cliquez Démarrer",
    val sessionCompleted: Int = 0
)

sealed interface RobotCommand {
    data class SelectTarget(val target: RobotTarget) : RobotCommand
    data class StartOrResume(val target: RobotTarget) : RobotCommand
    data class Pause(val target: RobotTarget) : RobotCommand
    data class Stop(val target: RobotTarget) : RobotCommand
    data object StartAll : RobotCommand
    data object PauseAll : RobotCommand
    data object StopAll : RobotCommand
    data object ShowOverlays : RobotCommand
    data object HideOverlays : RobotCommand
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

    private val _selectedTarget = MutableStateFlow(RobotTarget.CHROME)
    val selectedTarget: StateFlow<RobotTarget> = _selectedTarget.asStateFlow()

    private val _chromeState = MutableStateFlow(
        RobotLaneUiState(
            target = RobotTarget.CHROME,
            statusDetail = "Prêt — Chrome + App IG"
        )
    )
    val chromeState: StateFlow<RobotLaneUiState> = _chromeState.asStateFlow()

    private val _firefoxState = MutableStateFlow(
        RobotLaneUiState(
            target = RobotTarget.FIREFOX,
            statusDetail = "Prêt — Firefox + App IG"
        )
    )
    val firefoxState: StateFlow<RobotLaneUiState> = _firefoxState.asStateFlow()

    private val _runStatus = MutableStateFlow(RobotRunStatus.IDLE)
    val runStatus: StateFlow<RobotRunStatus> = _runStatus.asStateFlow()

    private val _currentStep = MutableStateFlow(WorkflowStep.IDLE)
    val currentStep: StateFlow<WorkflowStep> = _currentStep.asStateFlow()

    private val _statusDetail = MutableStateFlow("Safidio Chrome na Firefox (+ App Instagram)")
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

    fun setSelectedTarget(target: RobotTarget) {
        _selectedTarget.value = target
        syncAggregates()
    }

    fun laneStateFlow(target: RobotTarget): StateFlow<RobotLaneUiState> = when (target) {
        RobotTarget.CHROME -> chromeState
        RobotTarget.FIREFOX -> firefoxState
    }

    fun getLaneState(target: RobotTarget): RobotLaneUiState = when (target) {
        RobotTarget.CHROME -> _chromeState.value
        RobotTarget.FIREFOX -> _firefoxState.value
    }

    fun setServiceConnected(connected: Boolean) {
        _isServiceConnected.value = connected
        if (!connected) {
            _chromeState.value = _chromeState.value.copy(
                runStatus = RobotRunStatus.IDLE,
                currentStep = WorkflowStep.IDLE,
                statusDetail = "Accessibilité désactivée"
            )
            _firefoxState.value = _firefoxState.value.copy(
                runStatus = RobotRunStatus.IDLE,
                currentStep = WorkflowStep.IDLE,
                statusDetail = "Accessibilité désactivée"
            )
            syncAggregates()
        } else {
            if (_chromeState.value.runStatus == RobotRunStatus.IDLE) {
                _chromeState.value = _chromeState.value.copy(statusDetail = "Prêt — Chrome + App IG")
            }
            if (_firefoxState.value.runStatus == RobotRunStatus.IDLE) {
                _firefoxState.value = _firefoxState.value.copy(statusDetail = "Prêt — Firefox + App IG")
            }
            syncAggregates()
        }
    }

    fun updateLaneState(
        target: RobotTarget,
        status: RobotRunStatus? = null,
        step: WorkflowStep? = null,
        detail: String? = null
    ) {
        val targetFlow = when (target) {
            RobotTarget.CHROME -> _chromeState
            RobotTarget.FIREFOX -> _firefoxState
        }
        val cur = targetFlow.value
        targetFlow.value = cur.copy(
            runStatus = status ?: cur.runStatus,
            currentStep = step ?: cur.currentStep,
            statusDetail = detail ?: cur.statusDetail
        )
        syncAggregates()
    }

    fun incrementLaneCompleted(target: RobotTarget) {
        val targetFlow = when (target) {
            RobotTarget.CHROME -> _chromeState
            RobotTarget.FIREFOX -> _firefoxState
        }
        targetFlow.value = targetFlow.value.copy(
            sessionCompleted = targetFlow.value.sessionCompleted + 1
        )
        syncAggregates()
    }

    fun resetLaneCompleted(target: RobotTarget) {
        val targetFlow = when (target) {
            RobotTarget.CHROME -> _chromeState
            RobotTarget.FIREFOX -> _firefoxState
        }
        targetFlow.value = targetFlow.value.copy(sessionCompleted = 0)
        syncAggregates()
    }

    private fun syncAggregates() {
        val c = _chromeState.value
        val f = _firefoxState.value
        _sessionCompletedCount.value = c.sessionCompleted + f.sessionCompleted

        val cRunning = c.runStatus == RobotRunStatus.RUNNING || c.runStatus == RobotRunStatus.WAITING_LOADING
        val fRunning = f.runStatus == RobotRunStatus.RUNNING || f.runStatus == RobotRunStatus.WAITING_LOADING
        _runStatus.value = when {
            cRunning || fRunning -> RobotRunStatus.RUNNING
            c.runStatus == RobotRunStatus.PAUSED || f.runStatus == RobotRunStatus.PAUSED -> RobotRunStatus.PAUSED
            c.runStatus == RobotRunStatus.ERROR || f.runStatus == RobotRunStatus.ERROR -> RobotRunStatus.ERROR
            else -> RobotRunStatus.IDLE
        }
        _currentStep.value = when {
            cRunning -> c.currentStep
            fRunning -> f.currentStep
            else -> WorkflowStep.IDLE
        }
        _statusDetail.value = if (!_isServiceConnected.value) {
            "Service d'accessibilité désactivé"
        } else {
            "Chrome: ${c.runStatus.label} (${c.sessionCompleted}) • Firefox: ${f.runStatus.label} (${f.sessionCompleted})"
        }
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
