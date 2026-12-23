package com.example.data

enum class BrowserProfileMode(val label: String, val description: String) {
    CHROME_AND_IG_LITE(
        label = "PR.social Chrome + App Instagram",
        description = "Miasa amin'ny Chrome sy ny application Instagram (flottant manga tokana)."
    ),
    FIREFOX_AND_IG_LITE(
        label = "PR.social Firefox + App Instagram",
        description = "Miasa amin'ny Firefox sy ny application Instagram (flottant volomboasary tokana)."
    )
}

enum class ReturnToChromeMode(val label: String, val description: String) {
    DIRECT_LAUNCH(
        label = "Retour direct Chrome",
        description = "Rouvre Chrome directement sur l'onglet pr.social sans passer par le menu Récents."
    ),
    RECENTS_SWITCH(
        label = "Via Récents (bouton carré)",
        description = "Ouvre les applications récentes et sélectionne Chrome, comme un geste humain."
    )
}

enum class BrokenLinkAction(val label: String, val description: String) {
    CANCEL_AND_CONTINUE(
        label = "Annuler la tâche et continuer",
        description = "Revient sur pr.social, clique Annuler la tâche puis passe au suivant."
    ),
    PAUSE_AND_NOTIFY(
        label = "Mettre en pause",
        description = "Met le robot en pause si le profil Instagram ne charge pas."
    )
}

data class RobotConfig(
    val browserProfileMode: BrowserProfileMode = BrowserProfileMode.CHROME_AND_IG_LITE,
    val minHumanDelayMs: Long = 500L,
    val maxHumanDelayMs: Long = 1050L,
    val followSettleDelayMs: Long = 1800L,
    val loadingTimeoutSeconds: Int = 45,
    val maxTasksPerRun: Int = 0, // 0 = illimité jusqu'à Stop
    val returnToChromeMode: ReturnToChromeMode = ReturnToChromeMode.DIRECT_LAUNCH,
    val brokenLinkAction: BrokenLinkAction = BrokenLinkAction.CANCEL_AND_CONTINUE,
    val showFloatingOverlay: Boolean = true,
    val voiceEnabled: Boolean = true,
    val userDisplayName: String = "R'Nirina Marcel"
)
