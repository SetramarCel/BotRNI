package com.example.data

enum class BrowserProfileMode(val label: String, val description: String) {
    CHROME_AND_VIA(
        label = "PR.social Chrome (+ App IG) & Via (IG Web)",
        description = "Miasa mitokana na miaraka : Chrome mandeha amin'ny App Instagram, Via Browser mijanona ao anaty Via."
    )
}

enum class ReturnToChromeMode(val label: String, val description: String) {
    DIRECT_LAUNCH(
        label = "Retour direct navigateur",
        description = "Rouvre Chrome ou Via directement sur l'onglet pr.social sans passer par le menu Récents."
    ),
    RECENTS_SWITCH(
        label = "Via Récents (bouton carré)",
        description = "Ouvre les applications récentes et sélectionne Chrome ou Via, comme un geste humain."
    )
}

enum class BrokenLinkAction(val label: String, val description: String) {
    CANCEL_AND_CONTINUE(
        label = "Annuler la tâche et continuer",
        description = "Revient sur pr.social, clique Annuler la tâche puis passe au suivant."
    ),
    PAUSE_AND_NOTIFY(
        label = "Mettre en pause",
        description = "Met le bot concerné en pause si le profil Instagram ne charge pas."
    )
}

data class RobotConfig(
    val browserProfileMode: BrowserProfileMode = BrowserProfileMode.CHROME_AND_VIA,
    val minHumanDelayMs: Long = 450L,
    val maxHumanDelayMs: Long = 900L,
    val followSettleDelayMs: Long = 1600L,
    val loadingTimeoutSeconds: Int = 45,
    val maxTasksPerRun: Int = 0, // 0 = illimité jusqu'à Stop
    val returnToChromeMode: ReturnToChromeMode = ReturnToChromeMode.DIRECT_LAUNCH,
    val brokenLinkAction: BrokenLinkAction = BrokenLinkAction.CANCEL_AND_CONTINUE,
    val showFloatingOverlay: Boolean = true,
    val voiceEnabled: Boolean = true,
    val userDisplayName: String = "R'Nirina Marcel",
    val autoUpdateCheckEnabled: Boolean = true,
    val updateRepoPath: String = "SetramarCel/BotRNI",
    val lastUpdateCheckMs: Long = 0L,
    val latestUpdateTag: String = "",
    val latestUpdateUrl: String = ""
)
