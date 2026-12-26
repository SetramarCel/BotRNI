package com.example.data

enum class BotTarget(val shortLabel: String, val fullLabel: String) {
    CHROME("Chrome", "PR.social Chrome"),
    VIA("Via", "PR.social Via")
}

enum class TaskKind {
    FOLLOW,
    LIKE
}

enum class BotRunStatus(val label: String) {
    STOPPED("Arrêté"),
    READY("Prêt"),
    RUNNING("En cours"),
    WAITING_LOADING("Chargement…"),
    WAITING_VERIFY("Vérification…"),
    PAUSED("En pause"),
    PROTECTION_PAUSE("Pause sécurité")
}

enum class BrokenLinkAction {
    SKIP_AND_CONTINUE,
    PAUSE_AND_NOTIFY
}

data class AppConfig(
    val actionIntervalMs: Long = 160L,
    val postReturnVerifyDelayMs: Long = 2_000L,
    val followSettleDelayMs: Long = 850L,
    val loadingTimeoutSeconds: Int = 20,
    val showFloatingOverlay: Boolean = true,
    val keepScreenAwake: Boolean = true,
    val autoCheckUpdate24h: Boolean = true,
    val voiceNoticeEnabled: Boolean = true,
    val brokenLinkAction: BrokenLinkAction = BrokenLinkAction.SKIP_AND_CONTINUE,
    val preferViaIgWeb: Boolean = true,
    val preferChromeIgWeb: Boolean = true,
    val userDisplayName: String = "Asabyrnimada"
)

data class BotRuntimeState(
    val target: BotTarget,
    val status: BotRunStatus = BotRunStatus.STOPPED,
    val detail: String = "Prêt à démarrer",
    val activeUsername: String? = null,
    val activeTaskKind: TaskKind = TaskKind.FOLLOW,
    val tasksCompleted: Int = 0,
    val skippedAlreadyDone: Int = 0,
    val refreshCycles: Int = 0,
    val protectionRemainingSec: Long = 0L,
    val isRunning: Boolean = false,
    val isPaused: Boolean = false
)

data class LogEntry(
    val id: Long,
    val timeText: String,
    val target: BotTarget?,
    val message: String,
    val isError: Boolean = false
)

data class UpdateInfo(
    val latestVersion: String,
    val releaseUrl: String,
    val hasUpdate: Boolean,
    val checkedAtMs: Long,
    val statusMessage: String
)
