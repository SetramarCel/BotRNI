package com.example.automation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Path
import android.os.Build
import android.os.PowerManager
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.example.data.BrokenLinkAction
import com.example.data.ReturnToChromeMode
import com.example.data.RobotConfig
import com.example.data.RobotPreferencesRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.random.Random

class RobotAccessibilityService : AccessibilityService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var preferencesRepository: RobotPreferencesRepository
    private var overlayManager: FloatingOverlayManager? = null
    private var voiceEngine: RobotVoiceEngine? = null

    private var currentConfig = RobotConfig()
    private var automationJob: Job? = null

    // Workflow runtime tracking
    @Volatile
    private var isPaused = false
    @Volatile
    private var isStopRequested = false

    private var hasVisitedInstagramForCurrentTask = false
    private var expectedInstagramUsername: String? = null
    private var currentTaskKind: InstagramTaskKind = InstagramTaskKind.FOLLOW
    private var instagramEnteredAtMs = 0L
    private var returnedToChromeAtMs = 0L
    private var hasWaitedPostFollowVerifyDelay = false
    private var lastActionTimeMs = 0L
    private var consecutiveFailedTaps = 0
    private var protectionPauseUntilMs = 0L
    @Volatile
    private var lastCreatorVoiceSpokenAtMs = 0L

    private fun userName(): String = currentConfig.userDisplayName.ifBlank { "R'Nirina Marcel" }

    companion object {
        private const val CREATOR_VOICE_REPEAT_INTERVAL_MS = 180_000L
        private const val ACCOUNT_PROTECTION_EXTRA_SECONDS = 60L
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        preferencesRepository = RobotPreferencesRepository(applicationContext)
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        overlayManager = FloatingOverlayManager(this, wm)
        voiceEngine = RobotVoiceEngine(applicationContext)

        RobotStateStore.setServiceConnected(true)
        RobotStateStore.addLog("Service d'accessibilité connecté")

        serviceScope.launch {
            preferencesRepository.configFlow.collect { config ->
                currentConfig = config
                voiceEngine?.isVoiceEnabled = config.voiceEnabled
                overlayManager?.setVisible(config.showFloatingOverlay)
            }
        }

        serviceScope.launch {
            combine(
                RobotStateStore.runStatus,
                RobotStateStore.statusDetail,
                RobotStateStore.sessionCompletedCount
            ) { status, detail, count ->
                Triple(status, detail, count)
            }.collect { (status, detail, count) ->
                overlayManager?.renderState(status, detail, count)
            }
        }

        serviceScope.launch {
            RobotStateStore.commands.collect { command ->
                handleCommand(command)
            }
        }

        serviceScope.launch {
            RobotStateStore.voiceRequests.collect { request ->
                handleVoiceActionRequest(request)
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // State polling inside the coroutine loop handles UI reading safely & consistently
    }

    override fun onInterrupt() {
        stopAutomation("Service interrompu par le système", speakStop = false)
    }

    override fun onDestroy() {
        stopAutomation("Service arrêté", speakStop = false)
        voiceEngine?.shutdown()
        voiceEngine = null
        overlayManager?.remove()
        overlayManager = null
        RobotStateStore.setServiceConnected(false)
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun handleCommand(command: RobotCommand) {
        when (command) {
            RobotCommand.START_OR_RESUME -> startOrResumeAutomation()
            RobotCommand.PAUSE -> pauseAutomation()
            RobotCommand.STOP -> stopAutomation("Arrêté par l'utilisateur", speakStop = true)
            RobotCommand.SHOW_OVERLAY -> overlayManager?.show()
            RobotCommand.HIDE_OVERLAY -> overlayManager?.remove()
        }
    }

    private fun handleVoiceActionRequest(request: VoiceActionRequest) {
        serviceScope.launch {
            val dm = resources.displayMetrics
            when (request) {
                VoiceActionRequest.GlobalBack -> {
                    performGlobalAction(GLOBAL_ACTION_BACK)
                }
                VoiceActionRequest.ScrollDown -> {
                    val (realW, realH) = getRealScreenSize()
                    performGentleScrollDown(realW, realH)
                }
                VoiceActionRequest.OpenChrome -> {
                    launchChrome()
                }
                VoiceActionRequest.RefreshPage -> {
                    val (realW, realH) = getRealScreenSize()
                    val nodes = AccessibilityNodeFinder.collectVisibleNodes(activeRootOrBestWindow())
                    RobotStateStore.addLog("Feo: manavao (actualiser) ny pejy")
                    refreshPrSocialInChrome(nodes, realW, realH, wasScrolledDown = true)
                }
                is VoiceActionRequest.TapByText -> {
                    val nodes = AccessibilityNodeFinder.collectVisibleNodes(activeRootOrBestWindow())
                    val match = AccessibilityNodeFinder.findNodeBySpokenText(nodes, request.targetQuery)
                    if (match != null) {
                        val label = match.combinedLabel.take(36)
                        RobotStateStore.addLog("Feo: manindry « $label »")
                        tapSnapshot(match)
                    } else {
                        RobotStateStore.addLog("Feo: tsy hita « ${request.targetQuery} »", isError = true)
                    }
                }
            }
        }
    }

    private fun startOrResumeAutomation() {
        if (automationJob?.isActive == true) {
            if (isPaused) {
                isPaused = false
                RobotStateStore.updateState(
                    status = RobotRunStatus.RUNNING,
                    detail = "Reprise en cours…"
                )
                RobotStateStore.addLog("Reprise du robot")
                speakCreatorNotice(force = false)
            }
            return
        }

        isPaused = false
        isStopRequested = false
        hasVisitedInstagramForCurrentTask = false
        expectedInstagramUsername = null
        currentTaskKind = InstagramTaskKind.FOLLOW
        instagramEnteredAtMs = 0L
        returnedToChromeAtMs = 0L
        hasWaitedPostFollowVerifyDelay = false
        consecutiveFailedTaps = 0
        protectionPauseUntilMs = 0L
        RobotStateStore.resetSessionCompleted()
        RobotStateStore.updateState(
            status = RobotRunStatus.RUNNING,
            step = WorkflowStep.IDLE,
            detail = "Démarrage — ${userName()}…"
        )
        RobotStateStore.addLog("Robot démarré (${userName()})")
        speakCreatorNotice(force = true)

        automationJob = serviceScope.launch {
            try {
                runWorkflowLoop()
            } catch (_: CancellationException) {
                // Normal cancellation via Stop
            } catch (e: Exception) {
                RobotStateStore.updateState(
                    status = RobotRunStatus.ERROR,
                    detail = "Erreur: ${e.message ?: "inconnue"}"
                )
                RobotStateStore.addLog("Erreur moteur: ${e.message}", isError = true)
            }
        }
    }

    private fun pauseAutomation() {
        if (automationJob?.isActive == true) {
            isPaused = true
            RobotStateStore.updateState(
                status = RobotRunStatus.PAUSED,
                detail = "En pause — appuyez ▶ Reprendre"
            )
            RobotStateStore.addLog("Robot mis en pause")
        }
    }

    private fun stopAutomation(reason: String, speakStop: Boolean = true) {
        isStopRequested = true
        isPaused = false
        hasVisitedInstagramForCurrentTask = false
        expectedInstagramUsername = null
        currentTaskKind = InstagramTaskKind.FOLLOW
        instagramEnteredAtMs = 0L
        returnedToChromeAtMs = 0L
        hasWaitedPostFollowVerifyDelay = false
        protectionPauseUntilMs = 0L
        overlayManager?.setKeepScreenOn(false)
        if (speakStop) {
            voiceEngine?.stopSpeaking()
        }
        automationJob?.cancel()
        automationJob = null
        RobotStateStore.updateState(
            status = RobotRunStatus.IDLE,
            step = WorkflowStep.IDLE,
            detail = reason
        )
        RobotStateStore.addLog(reason)
    }

    private fun speakCreatorNotice(force: Boolean = false) {
        if (!currentConfig.voiceEnabled || isStopRequested || isPaused) return
        val now = System.currentTimeMillis()
        if (!force && (now - lastCreatorVoiceSpokenAtMs) < CREATOR_VOICE_REPEAT_INTERVAL_MS) {
            return
        }
        lastCreatorVoiceSpokenAtMs = now
        voiceEngine?.speak(
            text = "${userName()} a créé cette application, et elle n'est pas à vendre.",
            dedupWindowMs = if (force) 800L else 60_000L,
            flushCurrent = force
        )
    }

    private suspend fun runWorkflowLoop() {
        if (isStopRequested) return

        val initialPkg = activeRootOrBestWindow()?.packageName?.toString().orEmpty()
        if (initialPkg == packageName || initialPkg.isEmpty()) {
            // User clicked Démarrer from inside falieryzaoahhh: switch immediately to Chrome!
            RobotStateStore.updateState(
                status = RobotRunStatus.WAITING_LOADING,
                detail = "Ouverture de Chrome…"
            )
            RobotStateStore.addLog("Ouverture de Chrome")
            launchChrome()
            waitForBrowserForeground(timeoutMs = 1200L)
        }

        var waitingSinceMs = 0L
        var lastLoggedWaitingMsg = ""
        var scrollAttemptsOnTaskList = 0
        var refreshAttemptsOnTaskList = 0
        var soldeTachesCycleCount = 0
        var lastChromeActionKey = ""
        var sameChromeActionAttempts = 0
        var countedNextTaskScreen = false

        while (!isStopRequested) {
            try {
            // Respect Pause instantaneously
            while (isPaused && !isStopRequested) {
                delay(100L)
            }
            if (isStopRequested) break

            speakCreatorNotice(force = false)

            // Enforce loop limit if configured
            val maxTasks = currentConfig.maxTasksPerRun
            if (maxTasks > 0 && RobotStateStore.sessionCompletedCount.value >= maxTasks) {
                stopAutomation("Terminé : $maxTasks tâches effectuées")
                break
            }

            val root = activeRootOrBestWindow()
            val pkg = root?.packageName?.toString().orEmpty()
            val dm = resources.displayMetrics
            val (screenWidth, screenHeight) = getRealScreenSize()
            val nodes = collectSmartNodes(root, screenWidth, screenHeight)

            // 0. Check if Android opened an "Ouvrir avec" chooser for Instagram Lite
            val chooserTarget = AccessibilityNodeFinder.findAppChooserInstagram(nodes)
            if (chooserTarget != null) {
                waitingSinceMs = 0L
                RobotStateStore.updateState(
                    status = RobotRunStatus.RUNNING,
                    step = WorkflowStep.OPEN_INSTAGRAM,
                    detail = "Sélection d'Instagram Lite…"
                )
                if (isStopRequested || isPaused) continue
                tapSnapshot(chooserTarget)
                waitForPackageOrChooser(timeoutMs = 1500L)
                continue
            }

            // 1. Inside Instagram Lite / Instagram
            if (isInstagramPackage(pkg)) {
                scrollAttemptsOnTaskList = 0
                refreshAttemptsOnTaskList = 0
                lastChromeActionKey = ""
                sameChromeActionAttempts = 0
                countedNextTaskScreen = false
                if (instagramEnteredAtMs == 0L) {
                    instagramEnteredAtMs = System.currentTimeMillis()
                }
                val isLikeMode = currentTaskKind == InstagramTaskKind.LIKE ||
                    (expectedInstagramUsername == null &&
                        AccessibilityNodeFinder.isInstagramReelsOrPostScreen(nodes, screenWidth, screenHeight))

                val handled = if (isLikeMode) {
                    currentTaskKind = InstagramTaskKind.LIKE
                    handleInstagramLikeScreen(root, nodes, screenWidth, screenHeight, dm.density)
                } else {
                    handleInstagramScreen(nodes, screenWidth, screenHeight)
                }

                if (handled) {
                    waitingSinceMs = 0L
                    lastLoggedWaitingMsg = ""
                    continue
                } else {
                    if (waitingSinceMs == 0L) waitingSinceMs = System.currentTimeMillis()
                    val elapsedSec = (System.currentTimeMillis() - waitingSinceMs) / 1000L
                    val hasTopBar = isLikeMode && AccessibilityNodeFinder.hasInstagramTopLoadingBar(
                        root,
                        screenWidth,
                        screenHeight,
                        dm.density
                    )
                    val msg = when {
                        isLikeMode && hasTopBar -> "Miandry chargement eo ambony (${elapsedSec}s)…"
                        isLikeMode -> "Chargement publication J'aime (${elapsedSec}s)…"
                        expectedInstagramUsername != null -> "Chargement @$expectedInstagramUsername (${elapsedSec}s)…"
                        else -> "Attente chargement Instagram (${elapsedSec}s)…"
                    }
                    RobotStateStore.updateState(
                        status = RobotRunStatus.WAITING_LOADING,
                        step = WorkflowStep.WAIT_AND_SUIVRE,
                        detail = msg
                    )
                    val waitLogKey = if (isLikeMode) "ig_like_wait" else "ig_wait"
                    if (lastLoggedWaitingMsg != waitLogKey) {
                        RobotStateStore.addLog(
                            when {
                                isLikeMode -> "Miandry chargement J'aime eo ambony…"
                                expectedInstagramUsername != null -> "Attente profil @$expectedInstagramUsername…"
                                else -> "Chargement profil Instagram Lite…"
                            }
                        )
                        lastLoggedWaitingMsg = waitLogKey
                    }

                    if (AccessibilityNodeFinder.isInstagramProfileUnavailable(nodes)) {
                        waitingSinceMs = 0L
                        handleBrokenInstagramProfile()
                    } else {
                        if (elapsedSec > 0 && elapsedSec % 20L == 0L && lastLoggedWaitingMsg != "ig_slow_$elapsedSec") {
                            val targetTag = when {
                                isLikeMode -> "J'aime"
                                expectedInstagramUsername != null -> "@$expectedInstagramUsername"
                                else -> "Suivre"
                            }
                            RobotStateStore.addLog("Miandry chargement ela ($targetTag, ${elapsedSec}s) — mbola mitohy…")
                            lastLoggedWaitingMsg = "ig_slow_$elapsedSec"
                        }
                        delay(90L)
                    }
                    continue
                }
            } else {
                instagramEnteredAtMs = 0L
            }

            // 2. Inside Chrome (or Samsung/default browser) on pr.social
            if (isBrowserPackage(pkg) || AccessibilityNodeFinder.isOnPrSocialPage(nodes)) {
                // Skip Commentaire tasks completely: NEVER click Commencer / open link / verify; leave and refresh Solde → Tâches.
                if (AccessibilityNodeFinder.isCommentTaskModalOpen(nodes)) {
                    waitingSinceMs = 0L
                    lastLoggedWaitingMsg = ""
                    scrollAttemptsOnTaskList = 0
                    refreshAttemptsOnTaskList = 0
                    countedNextTaskScreen = false
                    hasVisitedInstagramForCurrentTask = false
                    expectedInstagramUsername = null
                    returnedToChromeAtMs = 0L
                    hasWaitedPostFollowVerifyDelay = false
                    lastChromeActionKey = ""
                    sameChromeActionAttempts = 0
                    currentTaskKind = InstagramTaskKind.FOLLOW

                    RobotStateStore.updateState(
                        status = RobotRunStatus.WAITING_LOADING,
                        step = WorkflowStep.IDLE,
                        detail = "Commentaire hita — miala (Solde → Tâches)…"
                    )
                    RobotStateStore.addLog("Commentaire hita — tsy manao azy, miverina Solde → Tâches")

                    val cancelBtn = AccessibilityNodeFinder.findCancelTaskButton(nodes)
                    val startBtnNow = AccessibilityNodeFinder.findStartTaskButton(nodes)
                    val countdownNow = AccessibilityNodeFinder.isStartTaskCountdownActive(nodes)
                    val soldeTabBefore = AccessibilityNodeFinder.findPrSocialBottomTab(nodes, "solde", screenHeight)
                    val tachesTabBefore = AccessibilityNodeFinder.findPrSocialBottomTab(nodes, "taches", screenHeight)

                    if (cancelBtn != null && startBtnNow == null && !countdownNow) {
                        val freshCancelNodes = collectSmartNodes(activeRootOrBestWindow(), screenWidth, screenHeight)
                        val freshCancel = AccessibilityNodeFinder.findCancelTaskButton(freshCancelNodes)
                        if (freshCancel != null && AccessibilityNodeFinder.isCommentTaskModalOpen(freshCancelNodes)) {
                            tapSnapshot(freshCancel, preferNodeClickFirst = false, pauseOnRepeatedFailure = false)
                            waitWithPauseSupport(280L)
                        }
                    } else if (soldeTabBefore != null || tachesTabBefore != null) {
                        // Prefer direct Solde → Tâches switch to avoid Back minimizing Chrome on DOM overlays
                        soldeTachesCycleCount++
                        refreshViaSoldeAndTachesInChrome(
                            screenWidth = screenWidth,
                            screenHeight = screenHeight,
                            density = dm.density,
                            soldeTab = soldeTabBefore,
                            tachesTab = tachesTabBefore,
                            preferDomClick = (soldeTachesCycleCount % 2 == 0)
                        )
                        if (isStopRequested || isPaused) continue
                        val checkRoot = activeRootOrBestWindow()
                        val checkNodes = collectSmartNodes(checkRoot, screenWidth, screenHeight)
                        if (AccessibilityNodeFinder.isCommentTaskModalOpen(checkNodes)) {
                            performGlobalAction(GLOBAL_ACTION_BACK)
                            waitWithPauseSupport(380L)
                        }
                        if (!isBrowserPackage(activeRootOrBestWindow()?.packageName?.toString().orEmpty())) {
                            launchChrome()
                            waitForBrowserForeground(timeoutMs = 1000L)
                        }
                        continue
                    } else {
                        performGlobalAction(GLOBAL_ACTION_BACK)
                        waitWithPauseSupport(380L)
                        if (!isBrowserPackage(activeRootOrBestWindow()?.packageName?.toString().orEmpty())) {
                            launchChrome()
                            waitForBrowserForeground(timeoutMs = 1000L)
                        }
                    }
                    if (isStopRequested || isPaused) continue

                    val afterCloseNodes = collectSmartNodes(activeRootOrBestWindow(), screenWidth, screenHeight)
                    val soldeTabNow = AccessibilityNodeFinder.findPrSocialBottomTab(afterCloseNodes, "solde", screenHeight)
                    val tachesTabNow = AccessibilityNodeFinder.findPrSocialBottomTab(afterCloseNodes, "taches", screenHeight)
                    if (soldeTabNow != null || tachesTabNow != null) {
                        soldeTachesCycleCount++
                        refreshViaSoldeAndTachesInChrome(
                            screenWidth = screenWidth,
                            screenHeight = screenHeight,
                            density = dm.density,
                            soldeTab = soldeTabNow,
                            tachesTab = tachesTabNow,
                            preferDomClick = (soldeTachesCycleCount % 2 == 0)
                        )
                    }
                    continue
                }

                AccessibilityNodeFinder.detectChromeTaskKind(nodes)?.let { detected ->
                    currentTaskKind = detected
                }

                // Priority A: "Tâche suivante ->" (Screenshot 6 OR "Toutes les places sont prises")
                val nextTaskBtn = AccessibilityNodeFinder.findNextTaskButton(nodes)
                if (nextTaskBtn != null) {
                    waitingSinceMs = 0L
                    lastLoggedWaitingMsg = ""
                    scrollAttemptsOnTaskList = 0
                    refreshAttemptsOnTaskList = 0
                    hasVisitedInstagramForCurrentTask = false
                    expectedInstagramUsername = null
                    returnedToChromeAtMs = 0L
                    hasWaitedPostFollowVerifyDelay = false
                    currentTaskKind = InstagramTaskKind.FOLLOW

                    if (lastChromeActionKey != "next_task") {
                        lastChromeActionKey = "next_task"
                        sameChromeActionAttempts = 0
                    }
                    sameChromeActionAttempts++
                    val isRetryAttempt = sameChromeActionAttempts > 1
                    val preferDomClick = (sameChromeActionAttempts % 2 == 0)

                    val spotsTaken = AccessibilityNodeFinder.isAllSpotsTaken(nodes)
                    if (spotsTaken) {
                        RobotStateStore.updateState(
                            status = RobotRunStatus.RUNNING,
                            step = WorkflowStep.TAP_NEXT_TASK,
                            detail = "Places déjà prises → Tâche suivante"
                        )
                        if (!isRetryAttempt) {
                            RobotStateStore.addLog("Places déjà prises — clic Tâche suivante")
                        }
                    } else {
                        if (!countedNextTaskScreen) {
                            RobotStateStore.incrementSessionCompleted()
                            preferencesRepository.incrementTotalCompletedTasks()
                            countedNextTaskScreen = true
                        }
                        val totalNow = RobotStateStore.sessionCompletedCount.value

                        RobotStateStore.updateState(
                            status = RobotRunStatus.RUNNING,
                            step = WorkflowStep.TAP_NEXT_TASK,
                            detail = "Vérifié (#$totalNow) → Tâche suivante"
                        )
                        if (!isRetryAttempt) {
                            RobotStateStore.addLog("Tâche #$totalNow validée — clic Tâche suivante")
                        }
                    }

                    if (isStopRequested || isPaused) continue
                    val freshNextNodes = collectSmartNodes(activeRootOrBestWindow(), screenWidth, screenHeight)
                    val freshNextBtn = AccessibilityNodeFinder.findNextTaskButton(freshNextNodes) ?: continue
                    if (isRetryAttempt) {
                        RobotStateStore.addLog("Chrome: nouvel essai clic Tâche suivante")
                    }
                    tapSnapshot(freshNextBtn, preferNodeClickFirst = preferDomClick)
                    waitForNextScreenOrTimeout(timeoutMs = 1300L) { nextNodes ->
                        AccessibilityNodeFinder.findNextTaskButton(nextNodes) == null ||
                            AccessibilityNodeFinder.findInstagramTaskRow(nextNodes, screenHeight) != null ||
                            AccessibilityNodeFinder.findStartTaskButton(nextNodes) != null ||
                            AccessibilityNodeFinder.isStartTaskCountdownActive(nextNodes)
                    }
                    continue
                }

                // Priority B: "Vérifier mon abonnement" / "Vérifier mon J'aime" AFTER returning from Instagram
                val verifyBtn = AccessibilityNodeFinder.findVerifySubscriptionButton(nodes)
                if (verifyBtn != null && hasVisitedInstagramForCurrentTask) {
                    waitingSinceMs = 0L
                    lastLoggedWaitingMsg = ""
                    scrollAttemptsOnTaskList = 0
                    countedNextTaskScreen = false

                    if (lastChromeActionKey != "verify") {
                        lastChromeActionKey = "verify"
                        sameChromeActionAttempts = 0
                    }
                    sameChromeActionAttempts++
                    val isRetryAttempt = sameChromeActionAttempts > 1
                    val preferDomClick = (sameChromeActionAttempts % 2 == 0)

                    val verifyLabel = verifyBtn.combinedLabel.ifBlank { "Vérifier" }
                    if (!hasWaitedPostFollowVerifyDelay) {
                        val sinceReturnMs = if (returnedToChromeAtMs > 0L) {
                            System.currentTimeMillis() - returnedToChromeAtMs
                        } else {
                            0L
                        }
                        val remainingWaitMs = (1200L - sinceReturnMs).coerceIn(0L, 1200L)
                        if (remainingWaitMs > 0L) {
                            RobotStateStore.updateState(
                                status = RobotRunStatus.WAITING_LOADING,
                                step = WorkflowStep.TAP_VERIFIER,
                                detail = "Miandry chargement alohan'ny Vérifier…"
                            )
                            waitWithPauseSupport(remainingWaitMs)
                            if (isStopRequested || isPaused) continue
                        }
                        hasWaitedPostFollowVerifyDelay = true
                    }

                    RobotStateStore.updateState(
                        status = RobotRunStatus.RUNNING,
                        step = WorkflowStep.TAP_VERIFIER,
                        detail = if (isRetryAttempt) "Nouvel essai : Vérifier" else "Clic : $verifyLabel"
                    )
                    RobotStateStore.addLog(
                        if (isRetryAttempt) "Chrome: nouvel essai $verifyLabel"
                        else "Clic sur $verifyLabel"
                    )

                    if (isStopRequested || isPaused) continue
                    val freshVerifyNodes = collectSmartNodes(activeRootOrBestWindow(), screenWidth, screenHeight)
                    if (AccessibilityNodeFinder.isCommentTaskModalOpen(freshVerifyNodes)) continue
                    val freshVerifyBtn = AccessibilityNodeFinder.findVerifySubscriptionButton(freshVerifyNodes) ?: continue
                    tapSnapshot(freshVerifyBtn, preferNodeClickFirst = preferDomClick)

                    // Wait for pr.social server verification loading or next task countdown ("Commencer dans Xs")
                    RobotStateStore.updateState(
                        status = RobotRunStatus.WAITING_LOADING,
                        step = WorkflowStep.TAP_VERIFIER,
                        detail = "Attente vérification serveur pr.social…"
                    )
                    val verifyStart = System.currentTimeMillis()
                    waitForNextScreenOrTimeout(timeoutMs = currentConfig.loadingTimeoutSeconds * 1000L) { nextNodes ->
                        val progressed = AccessibilityNodeFinder.findNextTaskButton(nextNodes) != null ||
                            AccessibilityNodeFinder.findStartTaskButton(nextNodes) != null ||
                            AccessibilityNodeFinder.isStartTaskCountdownActive(nextNodes) ||
                            AccessibilityNodeFinder.findInstagramTaskRow(nextNodes, screenHeight) != null ||
                            AccessibilityNodeFinder.isAllSpotsTaken(nextNodes)
                        val stalledUntouched = sameChromeActionAttempts < 4 &&
                            (System.currentTimeMillis() - verifyStart) >= 2600L &&
                            AccessibilityNodeFinder.findVerifySubscriptionButton(nextNodes) != null
                        progressed || stalledUntouched
                    }
                    val postVerifyNodes = collectSmartNodes(activeRootOrBestWindow(), screenWidth, screenHeight)
                    val stillSameVerifyBtn = AccessibilityNodeFinder.findVerifySubscriptionButton(postVerifyNodes) != null &&
                        AccessibilityNodeFinder.findNextTaskButton(postVerifyNodes) == null &&
                        !AccessibilityNodeFinder.isAllSpotsTaken(postVerifyNodes)
                    if (!stillSameVerifyBtn || sameChromeActionAttempts >= 5) {
                        hasVisitedInstagramForCurrentTask = false
                        expectedInstagramUsername = null
                        returnedToChromeAtMs = 0L
                        hasWaitedPostFollowVerifyDelay = false
                    }
                    continue
                }

                // Priority B2: "Une pause pour protéger vos comptes" — wait cooldown + 60s before resuming
                val protectionPause = AccessibilityNodeFinder.findAccountProtectionPause(nodes, screenHeight)
                if (protectionPause != null) {
                    waitingSinceMs = 0L
                    lastLoggedWaitingMsg = ""
                    scrollAttemptsOnTaskList = 0
                    refreshAttemptsOnTaskList = 0
                    soldeTachesCycleCount = 0
                    lastChromeActionKey = ""
                    sameChromeActionAttempts = 0
                    countedNextTaskScreen = false
                    hasVisitedInstagramForCurrentTask = false
                    expectedInstagramUsername = null
                    returnedToChromeAtMs = 0L
                    hasWaitedPostFollowVerifyDelay = false

                    val waitSeconds = if (protectionPause.remainingSeconds != null) {
                        protectionPause.remainingSeconds + ACCOUNT_PROTECTION_EXTRA_SECONDS
                    } else {
                        ACCOUNT_PROTECTION_EXTRA_SECONDS
                    }
                    protectionPauseUntilMs = System.currentTimeMillis() + (waitSeconds * 1000L)

                    val logMsg = if (protectionPause.remainingSeconds != null) {
                        "Pause compte hita (${formatCooldownDuration(protectionPause.remainingSeconds)}) + 60s → miandry ${formatCooldownDuration(waitSeconds)}"
                    } else {
                        "Pause compte hita — miandry 60s alohan'ny hijerena indray"
                    }
                    RobotStateStore.addLog(logMsg)

                    val resumed = waitForAccountProtectionCooldown(protectionPauseUntilMs)
                    protectionPauseUntilMs = 0L
                    if (!resumed || isStopRequested || isPaused) continue

                    RobotStateStore.addLog("Tapitra ny pause (+60s) — manavao Solde → Tâches")
                    val afterPauseNodes = collectSmartNodes(activeRootOrBestWindow(), screenWidth, screenHeight)
                    val soldeAfter = AccessibilityNodeFinder.findPrSocialBottomTab(afterPauseNodes, "solde", screenHeight)
                    val tachesAfter = AccessibilityNodeFinder.findPrSocialBottomTab(afterPauseNodes, "taches", screenHeight)
                    if (soldeAfter != null || tachesAfter != null) {
                        refreshViaSoldeAndTachesInChrome(
                            screenWidth = screenWidth,
                            screenHeight = screenHeight,
                            density = dm.density,
                            soldeTab = soldeAfter,
                            tachesTab = tachesAfter,
                            preferDomClick = false
                        )
                    } else {
                        refreshPrSocialInChrome(
                            nodes = afterPauseNodes,
                            screenWidth = screenWidth,
                            screenHeight = screenHeight,
                            wasScrolledDown = false
                        )
                    }
                    continue
                }

                // Priority C: "www.instagram...." link BEFORE visiting Instagram
                val igLink = AccessibilityNodeFinder.findInstagramLinkNode(nodes)
                if (igLink != null && !hasVisitedInstagramForCurrentTask) {
                    waitingSinceMs = 0L
                    lastLoggedWaitingMsg = ""
                    scrollAttemptsOnTaskList = 0
                    countedNextTaskScreen = false
                    val detectedKind = AccessibilityNodeFinder.detectChromeTaskKind(nodes)
                    if (detectedKind != null) currentTaskKind = detectedKind

                    expectedInstagramUsername = if (currentTaskKind == InstagramTaskKind.LIKE) {
                        null
                    } else {
                        AccessibilityNodeFinder.extractModalTargetUsername(nodes, screenHeight)
                            ?: expectedInstagramUsername
                    }

                    if (lastChromeActionKey != "ig_link") {
                        lastChromeActionKey = "ig_link"
                        sameChromeActionAttempts = 0
                    }
                    sameChromeActionAttempts++
                    val isRetryAttempt = sameChromeActionAttempts > 1
                    val preferDomClick = (sameChromeActionAttempts % 2 == 0)

                    val taskBadge = if (currentTaskKind == InstagramTaskKind.LIKE) "J'aime" else "Suivre"
                    RobotStateStore.updateState(
                        status = RobotRunStatus.RUNNING,
                        step = WorkflowStep.OPEN_INSTAGRAM,
                        detail = if (currentTaskKind == InstagramTaskKind.LIKE) {
                            "Ouverture publication ($taskBadge)…"
                        } else {
                            expectedInstagramUsername?.let { "Ouverture @$it…" }
                                ?: "Ouverture du lien www.instagram…"
                        }
                    )
                    RobotStateStore.addLog(
                        if (isRetryAttempt) {
                            "Chrome: nouvel essai www.instagram ($taskBadge)"
                        } else if (currentTaskKind == InstagramTaskKind.LIKE) {
                            "Clic sur www.instagram (J'aime)"
                        } else {
                            expectedInstagramUsername?.let { "Clic sur www.instagram (@$it)" }
                                ?: "Clic sur www.instagram"
                        }
                    )

                    if (isStopRequested || isPaused) continue
                    val freshIgNodes = collectSmartNodes(activeRootOrBestWindow(), screenWidth, screenHeight)
                    if (AccessibilityNodeFinder.isCommentTaskModalOpen(freshIgNodes)) continue
                    val freshIgLink = AccessibilityNodeFinder.findInstagramLinkNode(freshIgNodes) ?: continue
                    val (tapX, tapY) = AccessibilityNodeFinder.safeInstagramLinkTapPoint(freshIgLink, screenWidth)
                    instagramEnteredAtMs = 0L
                    tapAtPointOrNode(
                        rawX = tapX,
                        rawY = tapY,
                        node = freshIgLink.node,
                        bounds = freshIgLink.bounds,
                        preferNodeClickFirst = preferDomClick
                    )

                    // Wait for Instagram Lite to open
                    RobotStateStore.updateState(
                        status = RobotRunStatus.WAITING_LOADING,
                        step = WorkflowStep.WAIT_AND_SUIVRE,
                        detail = "Attente ouverture Instagram Lite…"
                    )
                    waitForPackageOrChooser(timeoutMs = if (isRetryAttempt) 5_500L else 3_200L)
                    continue
                }

                // Priority D: "Commencer • $0.002" (ready — NOT "Commencer dans 3 s")
                val startBtn = AccessibilityNodeFinder.findStartTaskButton(nodes)
                if (startBtn != null) {
                    waitingSinceMs = 0L
                    lastLoggedWaitingMsg = ""
                    scrollAttemptsOnTaskList = 0
                    countedNextTaskScreen = false
                    hasVisitedInstagramForCurrentTask = false
                    val detectedKind = AccessibilityNodeFinder.detectChromeTaskKind(nodes)
                    if (detectedKind != null) currentTaskKind = detectedKind
                    expectedInstagramUsername = if (currentTaskKind == InstagramTaskKind.LIKE) {
                        null
                    } else {
                        AccessibilityNodeFinder.extractModalTargetUsername(nodes, screenHeight)
                    }

                    if (lastChromeActionKey != "commencer") {
                        lastChromeActionKey = "commencer"
                        sameChromeActionAttempts = 0
                    }
                    sameChromeActionAttempts++
                    val isRetryAttempt = sameChromeActionAttempts > 1
                    val preferDomClick = (sameChromeActionAttempts % 2 == 0)

                    RobotStateStore.updateState(
                        status = RobotRunStatus.RUNNING,
                        step = WorkflowStep.TAP_COMMENCER,
                        detail = if (isRetryAttempt) "Nouvel essai : Commencer" else "Clic : Commencer la tâche"
                    )
                    RobotStateStore.addLog(
                        if (isRetryAttempt) "Chrome: nouvel essai Commencer"
                        else "Clic sur Commencer"
                    )

                    if (isStopRequested || isPaused) continue
                    val freshStartNodes = collectSmartNodes(activeRootOrBestWindow(), screenWidth, screenHeight)
                    if (AccessibilityNodeFinder.isCommentTaskModalOpen(freshStartNodes)) continue
                    val freshStartBtn = AccessibilityNodeFinder.findStartTaskButton(freshStartNodes) ?: continue
                    tapSnapshot(freshStartBtn, preferNodeClickFirst = preferDomClick)

                    // Wait for "www.instagram" link or "Toutes les places sont prises" (early-retry if button stays untouched)
                    RobotStateStore.updateState(
                        status = RobotRunStatus.WAITING_LOADING,
                        step = WorkflowStep.OPEN_INSTAGRAM,
                        detail = "Attente chargement du lien Instagram…"
                    )
                    val waitStarted = System.currentTimeMillis()
                    waitForNextScreenOrTimeout(timeoutMs = currentConfig.loadingTimeoutSeconds * 1000L) { nextNodes ->
                        val progressed = AccessibilityNodeFinder.findInstagramLinkNode(nextNodes) != null ||
                            AccessibilityNodeFinder.findVerifySubscriptionButton(nextNodes) != null ||
                            AccessibilityNodeFinder.findNextTaskButton(nextNodes) != null ||
                            AccessibilityNodeFinder.isAllSpotsTaken(nextNodes)
                        val stalledSameButton = sameChromeActionAttempts < 4 &&
                            (System.currentTimeMillis() - waitStarted) >= 1800L &&
                            AccessibilityNodeFinder.findStartTaskButton(nextNodes) != null
                        progressed || stalledSameButton
                    }
                    continue
                }

                // Priority D2: "Commencer dans 3 s" countdown — wait until countdown finishes and turns into "Commencer"
                if (AccessibilityNodeFinder.isStartTaskCountdownActive(nodes)) {
                    waitingSinceMs = 0L
                    scrollAttemptsOnTaskList = 0
                    countedNextTaskScreen = false
                    lastChromeActionKey = ""
                    sameChromeActionAttempts = 0
                    RobotStateStore.updateState(
                        status = RobotRunStatus.WAITING_LOADING,
                        step = WorkflowStep.TAP_COMMENCER,
                        detail = "Attente chrono (Commencer dans…)"
                    )
                    if (lastLoggedWaitingMsg != "countdown") {
                        RobotStateStore.addLog("Chrono Commencer en cours…")
                        lastLoggedWaitingMsg = "countdown"
                    }
                    delay(120L)
                    continue
                }

                // Priority E: Task list "Abonnement sur Instagram" or "J'aime sur Instagram"
                val taskRow = AccessibilityNodeFinder.findInstagramTaskRow(nodes, screenHeight)
                if (taskRow != null) {
                    waitingSinceMs = 0L
                    lastLoggedWaitingMsg = ""
                    scrollAttemptsOnTaskList = 0
                    refreshAttemptsOnTaskList = 0
                    soldeTachesCycleCount = 0
                    countedNextTaskScreen = false
                    hasVisitedInstagramForCurrentTask = false
                    expectedInstagramUsername = null
                    returnedToChromeAtMs = 0L
                    hasWaitedPostFollowVerifyDelay = false
                    val rowLabelNorm = taskRow.combinedLabel.replace('’', '\'').replace('‘', '\'')
                    currentTaskKind = if (
                        rowLabelNorm.contains("j'aime", ignoreCase = true) ||
                        rowLabelNorm.contains("jaime", ignoreCase = true)
                    ) {
                        InstagramTaskKind.LIKE
                    } else {
                        InstagramTaskKind.FOLLOW
                    }

                    if (lastChromeActionKey != "task_row") {
                        lastChromeActionKey = "task_row"
                        sameChromeActionAttempts = 0
                    }
                    sameChromeActionAttempts++
                    val isRetryAttempt = sameChromeActionAttempts > 1
                    val preferDomClick = (sameChromeActionAttempts % 2 == 0)

                    val taskTitle = if (currentTaskKind == InstagramTaskKind.LIKE) {
                        "J'aime sur Instagram"
                    } else {
                        "Abonnement sur Instagram"
                    }
                    RobotStateStore.updateState(
                        status = RobotRunStatus.RUNNING,
                        step = WorkflowStep.SELECT_TASK,
                        detail = if (isRetryAttempt) "Nouvel essai : tâche Instagram" else "Sélection : $taskTitle"
                    )
                    RobotStateStore.addLog(
                        if (isRetryAttempt) "Chrome: nouvel essai $taskTitle"
                        else "Clic sur $taskTitle"
                    )

                    if (isStopRequested || isPaused) continue
                    val freshTaskNodes = collectSmartNodes(activeRootOrBestWindow(), screenWidth, screenHeight)
                    if (AccessibilityNodeFinder.isTaskModalOpen(freshTaskNodes)) continue
                    val freshTaskRow = AccessibilityNodeFinder.findInstagramTaskRow(freshTaskNodes, screenHeight) ?: continue
                    tapSnapshot(freshTaskRow, preferNodeClickFirst = preferDomClick)

                    // Wait for bottom sheet modal ("Commencer", countdown, "www.instagram" or "Tâche suivante") to appear
                    RobotStateStore.updateState(
                        status = RobotRunStatus.WAITING_LOADING,
                        step = WorkflowStep.TAP_COMMENCER,
                        detail = "Attente ouverture fenêtre tâche…"
                    )
                    waitForNextScreenOrTimeout(timeoutMs = if (isRetryAttempt) 2400L else 1700L) { nextNodes ->
                        AccessibilityNodeFinder.findStartTaskButton(nextNodes) != null ||
                            AccessibilityNodeFinder.isStartTaskCountdownActive(nextNodes) ||
                            AccessibilityNodeFinder.findInstagramLinkNode(nextNodes) != null ||
                            AccessibilityNodeFinder.findNextTaskButton(nextNodes) != null ||
                            AccessibilityNodeFinder.findVerifySubscriptionButton(nextNodes) != null
                    }
                    continue
                }

                // Nothing matched yet on pr.social -> continuous endless Solde <-> Tâches refresh until Follow/Like appears!
                if (waitingSinceMs == 0L) waitingSinceMs = System.currentTimeMillis()
                val elapsedMs = System.currentTimeMillis() - waitingSinceMs
                val elapsedSec = elapsedMs / 1000L
                val noTasksText = AccessibilityNodeFinder.isNoTasksAvailable(nodes)
                val hasCommentTask = AccessibilityNodeFinder.hasCommentTaskOnScreen(nodes)
                val modalOpen = AccessibilityNodeFinder.isTaskModalOpen(nodes)
                val soldeTab = AccessibilityNodeFinder.findPrSocialBottomTab(nodes, "solde", screenHeight)
                val tachesTab = AccessibilityNodeFinder.findPrSocialBottomTab(nodes, "taches", screenHeight)

                if (hasVisitedInstagramForCurrentTask && !modalOpen && elapsedMs >= 10_000L) {
                    hasVisitedInstagramForCurrentTask = false
                }

                if ((!modalOpen || elapsedMs >= 3000L) &&
                    (soldeTab != null || tachesTab != null) &&
                    (noTasksText || hasCommentTask || elapsedMs >= 450L)
                ) {
                    soldeTachesCycleCount++
                    RobotStateStore.updateState(
                        status = RobotRunStatus.WAITING_LOADING,
                        detail = if (hasCommentTask) {
                            "Commentaire hita — Solde ↔ Tâches (#$soldeTachesCycleCount)…"
                        } else {
                            "Tsy misy tâche — Solde ↔ Tâches (#$soldeTachesCycleCount)…"
                        }
                    )
                    if (soldeTachesCycleCount == 1 || soldeTachesCycleCount % 5 == 0) {
                        RobotStateStore.addLog(
                            if (hasCommentTask) "Commentaire ihany no hita — Solde → Tâches (#$soldeTachesCycleCount)"
                            else "Actualisation Solde → Tâches (#$soldeTachesCycleCount)"
                        )
                    }
                    refreshViaSoldeAndTachesInChrome(
                        screenWidth = screenWidth,
                        screenHeight = screenHeight,
                        density = dm.density,
                        soldeTab = soldeTab,
                        tachesTab = tachesTab,
                        preferDomClick = (soldeTachesCycleCount % 2 == 0)
                    )
                    scrollAttemptsOnTaskList = 0
                    refreshAttemptsOnTaskList = 0
                    lastLoggedWaitingMsg = ""
                    waitingSinceMs = System.currentTimeMillis()
                } else {
                    RobotStateStore.updateState(
                        status = RobotRunStatus.WAITING_LOADING,
                        detail = if (noTasksText) {
                            "Tsy misy tâche — mi-actualiser pr.social…"
                        } else {
                            "Chrome (${nodes.size} nœuds) — fikarohana tâche (${elapsedSec}s)…"
                        }
                    )
                    if (lastLoggedWaitingMsg != "chrome_wait" && elapsedMs >= 1200L) {
                        RobotStateStore.addLog("Chrome [$pkg]: ${nodes.size} nœuds hita")
                        lastLoggedWaitingMsg = "chrome_wait"
                    }

                    if (!modalOpen && !noTasksText && elapsedMs >= 1200L && scrollAttemptsOnTaskList < 1) {
                        scrollAttemptsOnTaskList++
                        // Gentle swipe down (scroll up) so fixed bottom bar & top tasks reappear if scrolled
                        performVerticalSwipe(screenWidth, screenHeight, startYFraction = 0.42f, endYFraction = 0.72f, durationMs = 220L)
                        waitingSinceMs = System.currentTimeMillis()
                    } else if (!modalOpen && (noTasksText || elapsedMs >= 1600L)) {
                        refreshAttemptsOnTaskList++
                        RobotStateStore.updateState(
                            status = RobotRunStatus.WAITING_LOADING,
                            detail = "Actualisation pr.social ($refreshAttemptsOnTaskList)…"
                        )
                        if (refreshAttemptsOnTaskList == 1 || refreshAttemptsOnTaskList % 5 == 0) {
                            RobotStateStore.addLog("Actualisation continue pr.social (#$refreshAttemptsOnTaskList)")
                        }
                        refreshPrSocialInChrome(
                            nodes = nodes,
                            screenWidth = screenWidth,
                            screenHeight = screenHeight,
                            wasScrolledDown = scrollAttemptsOnTaskList > 0
                        )
                        scrollAttemptsOnTaskList = 0
                        lastLoggedWaitingMsg = ""
                        waitingSinceMs = System.currentTimeMillis()
                    } else {
                        delay(120L)
                    }
                }
                continue
            }

            // 3. If user is in Recents or another system window temporarily
            if (pkg.contains("launcher") || pkg.contains("systemui")) {
                val chromeCard = AccessibilityNodeFinder.findChromeInRecents(nodes)
                if (chromeCard != null && hasVisitedInstagramForCurrentTask) {
                    tapSnapshot(chromeCard)
                    waitForBrowserForeground(timeoutMs = 1100L)
                    continue
                }
            }

            // Otherwise wait patiently (never auto-pause to "Reprendre" during slow app switching)
            if (waitingSinceMs == 0L) waitingSinceMs = System.currentTimeMillis()
            val elapsed = (System.currentTimeMillis() - waitingSinceMs) / 1000L
            val pm = getSystemService(POWER_SERVICE) as? PowerManager
            val km = getSystemService(KEYGUARD_SERVICE) as? KeyguardManager
            val screenLocked = (pm != null && !pm.isInteractive) || (km != null && km.isKeyguardLocked)
            RobotStateStore.updateState(
                status = RobotRunStatus.WAITING_LOADING,
                detail = if (screenLocked) {
                    "Écran mikatona — sokafy dia mitohy"
                } else {
                    "Miandry Chrome / Instagram (${elapsed}s)…"
                }
            )
            if (!screenLocked && elapsed >= 10L) {
                RobotStateStore.addLog("Miverina manokatra Chrome (${elapsed}s)")
                launchChrome()
                waitForBrowserForeground(timeoutMs = 1500L)
                waitingSinceMs = System.currentTimeMillis()
            } else {
                delay(180L)
            }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                RobotStateStore.addLog("Tsy nijanona (olana kely): ${e.message ?: "node"}", isError = true)
                delay(220L)
            }
        }
    }

    private suspend fun handleInstagramScreen(
        nodes: List<ScreenNodeSnapshot>,
        screenWidth: Int,
        screenHeight: Int
    ): Boolean {
        val timeInIgMs = System.currentTimeMillis() - instagramEnteredAtMs
        val targetUsername = expectedInstagramUsername
        val targetMatches = targetUsername?.let {
            AccessibilityNodeFinder.isExpectedProfileVisible(nodes, it, screenHeight)
        } ?: false

        // Check broken / unavailable profile first (after brief settle)
        if (timeInIgMs >= 1400L && AccessibilityNodeFinder.isInstagramProfileUnavailable(nodes)) {
            RobotStateStore.addLog("Profil Instagram introuvable", isError = true)
            handleBrokenInstagramProfile()
            return true
        }

        // CRITICAL: Never interact with or leave a stale/wrong profile when we know the target @username!
        if (targetUsername != null && !targetMatches) {
            return false
        }

        val profileSettled = targetMatches || timeInIgMs >= 700L

        // Check if main profile Follow ("Suivre") button is visible (strictly in profile action row)
        val followBtn = AccessibilityNodeFinder.findInstagramFollowButton(nodes, screenWidth, screenHeight)
        if (followBtn != null) {
            if (!profileSettled) return false

            RobotStateStore.updateState(
                status = RobotRunStatus.RUNNING,
                step = WorkflowStep.WAIT_AND_SUIVRE,
                detail = targetUsername?.let { "Profil @$it prêt — clic sur Suivre" }
                    ?: "Profil chargé — clic sur Suivre"
            )
            RobotStateStore.addLog(
                targetUsername?.let { "Clic sur Suivre (@$it)" }
                    ?: "Clic sur Suivre (Instagram Lite)"
            )

            if (isStopRequested || isPaused) return true

            val freshFollowNodes = AccessibilityNodeFinder.collectVisibleNodes(activeRootOrBestWindow())
            val freshFollowBtn = AccessibilityNodeFinder.findInstagramFollowButton(
                freshFollowNodes,
                screenWidth,
                screenHeight
            ) ?: return false
            tapSnapshot(freshFollowBtn)

            // Poll quickly until Instagram switches Suivre -> Suivi(e) (or settle timeout)
            RobotStateStore.updateState(
                status = RobotRunStatus.WAITING_LOADING,
                step = WorkflowStep.RETURN_TO_CHROME,
                detail = "Confirmation abonnement…"
            )
            val followWaitMs = currentConfig.followSettleDelayMs.coerceAtLeast(700L)
            waitForNextScreenOrTimeout(timeoutMs = followWaitMs) { nextNodes ->
                AccessibilityNodeFinder.isAlreadyFollowingOnInstagram(nextNodes, screenWidth, screenHeight)
            }
            if (isStopRequested || isPaused) return true

            // Retry up to 2 times if the main "Suivre" button hasn't switched to "Suivi(e)" yet
            repeat(2) {
                val afterTapNodes = AccessibilityNodeFinder.collectVisibleNodes(activeRootOrBestWindow())
                val stillShowingSuivre = AccessibilityNodeFinder.findInstagramFollowButton(
                    afterTapNodes,
                    screenWidth,
                    screenHeight
                )
                val nowFollowing = AccessibilityNodeFinder.isAlreadyFollowingOnInstagram(
                    afterTapNodes,
                    screenWidth,
                    screenHeight
                )
                if (nowFollowing || stillShowingSuivre == null) {
                    return@repeat
                }
                RobotStateStore.addLog("Nouvel essai clic Suivre…")
                tapSnapshot(stillShowingSuivre, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
                waitForNextScreenOrTimeout(timeoutMs = 1000L) { nextNodes ->
                    AccessibilityNodeFinder.isAlreadyFollowingOnInstagram(nextNodes, screenWidth, screenHeight)
                }
                if (isStopRequested || isPaused) return true
            }

            val finalNodes = AccessibilityNodeFinder.collectVisibleNodes(activeRootOrBestWindow())
            val stillUnfollowed = AccessibilityNodeFinder.findInstagramFollowButton(
                finalNodes,
                screenWidth,
                screenHeight
            ) != null && !AccessibilityNodeFinder.isAlreadyFollowingOnInstagram(
                finalNodes,
                screenWidth,
                screenHeight
            )
            if (stillUnfollowed) {
                // Keep waiting & retrying automatically on slow network instead of pausing to "Reprendre"
                RobotStateStore.updateState(
                    status = RobotRunStatus.WAITING_LOADING,
                    step = WorkflowStep.WAIT_AND_SUIVRE,
                    detail = "Suivre mbola miandry réseau — manandrana indray…"
                )
                RobotStateStore.addLog("Suivre mbola hita (réseau ela) — manandrana indray…")
                waitWithPauseSupport(1400L)
                return false
            }

            hasVisitedInstagramForCurrentTask = true
            instagramEnteredAtMs = 0L
            returnToChrome()
            return true
        }

        // Check if already following ("Suivi(e)" / "Abonné(e)" / "Demandé(e)")
        // CRITICAL: Only trust "already following" if the expected @username actually matched!
        if (AccessibilityNodeFinder.isAlreadyFollowingOnInstagram(nodes, screenWidth, screenHeight)) {
            val safeToTrustAlreadyFollowing = (targetUsername != null && targetMatches) ||
                (targetUsername == null && timeInIgMs >= 2600L)
            if (!safeToTrustAlreadyFollowing) {
                return false
            }

            RobotStateStore.updateState(
                status = RobotRunStatus.RUNNING,
                step = WorkflowStep.RETURN_TO_CHROME,
                detail = "Déjà suivi — retour vers Chrome"
            )
            RobotStateStore.addLog("Déjà suivi — retour vers Chrome")
            hasVisitedInstagramForCurrentTask = true
            instagramEnteredAtMs = 0L
            if (!isStopRequested && !isPaused) {
                returnToChrome()
            }
            return true
        }

        return false
    }

    private suspend fun handleInstagramLikeScreen(
        root: AccessibilityNodeInfo?,
        nodes: List<ScreenNodeSnapshot>,
        screenWidth: Int,
        screenHeight: Int,
        density: Float
    ): Boolean {
        val timeInIgMs = System.currentTimeMillis() - instagramEnteredAtMs

        if (timeInIgMs >= 1400L && AccessibilityNodeFinder.isInstagramProfileUnavailable(nodes)) {
            RobotStateStore.addLog("Publication Instagram introuvable", isError = true)
            handleBrokenInstagramProfile()
            return true
        }

        // Wait for the top loading progress bar ("chargement eny ambony") to finish before liking
        val hasTopLoadingBar = AccessibilityNodeFinder.hasInstagramTopLoadingBar(
            root = root,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            density = density
        )
        val maxTopBarWaitMs = minOf(currentConfig.loadingTimeoutSeconds * 1000L, 6_500L)
        val minLikeSettleMs = 650L
        if ((hasTopLoadingBar && timeInIgMs < maxTopBarWaitMs) || timeInIgMs < minLikeSettleMs) {
            return false
        }

        var useBoundsFallback = false
        var scanNodes = nodes
        var likeBtn = AccessibilityNodeFinder.findInstagramLikeButton(scanNodes, screenWidth, screenHeight)
        var alreadyLiked = AccessibilityNodeFinder.isAlreadyLikedOnInstagram(scanNodes, screenHeight)
        var fallbackHeart = if (likeBtn == null && !alreadyLiked) {
            AccessibilityNodeFinder.findReelsHeartFallbackPoint(
                nodes = scanNodes,
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                density = density
            )
        } else {
            null
        }

        // Retry with screen-bounds visibility fallback if higher/scrim-covered heart wasn't marked visibleToUser
        if (likeBtn == null && !alreadyLiked && fallbackHeart == null) {
            val fallbackNodes = AccessibilityNodeFinder.collectVisibleNodes(
                root = root,
                allowScreenBoundsFallback = true,
                screenWidth = screenWidth,
                screenHeight = screenHeight
            )
            if (fallbackNodes.size > scanNodes.size) {
                val fbLike = AccessibilityNodeFinder.findInstagramLikeButton(fallbackNodes, screenWidth, screenHeight)
                val fbAlready = AccessibilityNodeFinder.isAlreadyLikedOnInstagram(fallbackNodes, screenHeight)
                val fbHeart = if (fbLike == null && !fbAlready) {
                    AccessibilityNodeFinder.findReelsHeartFallbackPoint(
                        nodes = fallbackNodes,
                        screenWidth = screenWidth,
                        screenHeight = screenHeight,
                        density = density
                    )
                } else {
                    null
                }
                if (fbLike != null || fbAlready || fbHeart != null) {
                    useBoundsFallback = true
                    scanNodes = fallbackNodes
                    likeBtn = fbLike
                    alreadyLiked = fbAlready
                    fallbackHeart = fbHeart
                }
            }
        }

        fun fetchLikeNodes(): List<ScreenNodeSnapshot> =
            AccessibilityNodeFinder.collectVisibleNodes(
                root = activeRootOrBestWindow(),
                allowScreenBoundsFallback = useBoundsFallback,
                screenWidth = screenWidth,
                screenHeight = screenHeight
            )

        val initialLikeBtn = likeBtn
        if (initialLikeBtn != null) {
            RobotStateStore.updateState(
                status = RobotRunStatus.WAITING_LOADING,
                step = WorkflowStep.WAIT_AND_SUIVRE,
                detail = "Mijery tsara ny toerana J'aime…"
            )
            // Brief settle check so any upward layout shift finishes before tapping
            waitWithPauseSupport(110L)
            if (isStopRequested || isPaused) return true

            var freshLikeNodes = fetchLikeNodes()
            var freshLikeBtn = AccessibilityNodeFinder.findInstagramLikeButton(
                freshLikeNodes,
                screenWidth,
                screenHeight
            ) ?: return false
            if (kotlin.math.abs(freshLikeBtn.tapY - initialLikeBtn.tapY) > (6 * density).toInt()) {
                waitWithPauseSupport(140L)
                if (isStopRequested || isPaused) return true
                freshLikeNodes = fetchLikeNodes()
                freshLikeBtn = AccessibilityNodeFinder.findInstagramLikeButton(
                    freshLikeNodes,
                    screenWidth,
                    screenHeight
                ) ?: return false
            }

            RobotStateStore.updateState(
                status = RobotRunStatus.RUNNING,
                step = WorkflowStep.WAIT_AND_SUIVRE,
                detail = "Chargement terminé — clic sur J'aime"
            )
            RobotStateStore.addLog("Clic sur J'aime (Instagram Lite)")
            tapSnapshot(freshLikeBtn)

            RobotStateStore.updateState(
                status = RobotRunStatus.WAITING_LOADING,
                step = WorkflowStep.RETURN_TO_CHROME,
                detail = "Confirmation J'aime…"
            )
            val likeWaitMs = currentConfig.followSettleDelayMs.coerceAtLeast(800L)
            waitForNextScreenOrTimeout(timeoutMs = likeWaitMs) { nextNodes ->
                AccessibilityNodeFinder.isAlreadyLikedOnInstagram(nextNodes, screenHeight)
            }
            if (isStopRequested || isPaused) return true

            // Retry up to 2 times if Heart hasn't turned into Liked state yet
            repeat(2) {
                val afterNodes = fetchLikeNodes()
                val stillUnlikedBtn = AccessibilityNodeFinder.findInstagramLikeButton(
                    afterNodes,
                    screenWidth,
                    screenHeight
                )
                val nowLiked = AccessibilityNodeFinder.isAlreadyLikedOnInstagram(afterNodes, screenHeight)
                if (nowLiked || stillUnlikedBtn == null) {
                    return@repeat
                }
                RobotStateStore.addLog("Nouvel essai clic J'aime…")
                tapSnapshot(stillUnlikedBtn, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
                waitForNextScreenOrTimeout(timeoutMs = 950L) { nextNodes ->
                    AccessibilityNodeFinder.isAlreadyLikedOnInstagram(nextNodes, screenHeight)
                }
                if (isStopRequested || isPaused) return true
            }

            val finalNodes = fetchLikeNodes()
            val stillNotLiked = AccessibilityNodeFinder.findInstagramLikeButton(
                finalNodes,
                screenWidth,
                screenHeight
            ) != null && !AccessibilityNodeFinder.isAlreadyLikedOnInstagram(finalNodes, screenHeight)
            if (stillNotLiked) {
                // Keep waiting & retrying automatically on slow network instead of pausing to "Reprendre"
                RobotStateStore.updateState(
                    status = RobotRunStatus.WAITING_LOADING,
                    step = WorkflowStep.WAIT_AND_SUIVRE,
                    detail = "J'aime mbola miandry réseau — manandrana indray…"
                )
                RobotStateStore.addLog("J'aime mbola hita (réseau ela) — manandrana indray…")
                waitWithPauseSupport(1400L)
                return false
            }

            hasVisitedInstagramForCurrentTask = true
            instagramEnteredAtMs = 0L
            returnToChrome()
            return true
        }

        if (alreadyLiked) {
            RobotStateStore.updateState(
                status = RobotRunStatus.RUNNING,
                step = WorkflowStep.RETURN_TO_CHROME,
                detail = "Déjà aimé — retour vers Chrome"
            )
            RobotStateStore.addLog("Déjà aimé — retour vers Chrome")
            hasVisitedInstagramForCurrentTask = true
            instagramEnteredAtMs = 0L
            if (!isStopRequested && !isPaused) {
                returnToChrome()
            }
            return true
        }

        // Fallback when Instagram Lite Reels omits text/contentDesc on the Heart icon:
        // Tap ONCE ONLY (never double-tap unlabeled heart, or a second tap could unlike it).
        if (fallbackHeart != null) {
            RobotStateStore.updateState(
                status = RobotRunStatus.WAITING_LOADING,
                step = WorkflowStep.WAIT_AND_SUIVRE,
                detail = "Mijery tsara ny cœur J'aime…"
            )
            // Brief settle check so upward Reels caption/layout shifts finish & labeled heart can populate
            waitWithPauseSupport(140L)
            if (isStopRequested || isPaused) return true

            var freshNodes = fetchLikeNodes()
            var freshLabeledLike = AccessibilityNodeFinder.findInstagramLikeButton(
                freshNodes,
                screenWidth,
                screenHeight
            )
            if (freshLabeledLike == null && !AccessibilityNodeFinder.isAlreadyLikedOnInstagram(freshNodes, screenHeight)) {
                val secondCheck = AccessibilityNodeFinder.findReelsHeartFallbackPoint(
                    nodes = freshNodes,
                    screenWidth = screenWidth,
                    screenHeight = screenHeight,
                    density = density
                )
                if (secondCheck != null &&
                    kotlin.math.abs(secondCheck.first.second - fallbackHeart.first.second) > (6 * density).toInt()
                ) {
                    // Heart shifted vertically — wait once more to lock on the settled coordinates
                    waitWithPauseSupport(160L)
                    if (isStopRequested || isPaused) return true
                    freshNodes = fetchLikeNodes()
                    freshLabeledLike = AccessibilityNodeFinder.findInstagramLikeButton(
                        freshNodes,
                        screenWidth,
                        screenHeight
                    )
                }
            }

            if (freshLabeledLike != null) {
                RobotStateStore.updateState(
                    status = RobotRunStatus.RUNNING,
                    step = WorkflowStep.WAIT_AND_SUIVRE,
                    detail = "Chargement terminé — clic sur J'aime"
                )
                RobotStateStore.addLog("Clic sur J'aime (Instagram Lite)")
                tapSnapshot(freshLabeledLike)
            } else if (!AccessibilityNodeFinder.isAlreadyLikedOnInstagram(freshNodes, screenHeight)) {
                val refreshedFallback = AccessibilityNodeFinder.findReelsHeartFallbackPoint(
                    nodes = freshNodes,
                    screenWidth = screenWidth,
                    screenHeight = screenHeight,
                    density = density
                ) ?: return false
                val (pt, snap) = refreshedFallback
                RobotStateStore.updateState(
                    status = RobotRunStatus.RUNNING,
                    step = WorkflowStep.WAIT_AND_SUIVRE,
                    detail = "Chargement terminé — clic sur cœur J'aime"
                )
                RobotStateStore.addLog("Clic sur cœur J'aime (Reels)")
                tapAtPointOrNode(
                    rawX = pt.first,
                    rawY = pt.second,
                    node = snap?.node,
                    bounds = snap?.bounds
                )
            }

            RobotStateStore.updateState(
                status = RobotRunStatus.WAITING_LOADING,
                step = WorkflowStep.RETURN_TO_CHROME,
                detail = "Confirmation J'aime…"
            )
            waitWithPauseSupport(minOf(currentConfig.followSettleDelayMs, 650L))
            if (isStopRequested || isPaused) return true

            hasVisitedInstagramForCurrentTask = true
            instagramEnteredAtMs = 0L
            returnToChrome()
            return true
        }

        return false
    }

    private suspend fun handleBrokenInstagramProfile() {
        instagramEnteredAtMs = 0L
        when (currentConfig.brokenLinkAction) {
            BrokenLinkAction.PAUSE_AND_NOTIFY -> {
                isPaused = true
                RobotStateStore.updateState(
                    status = RobotRunStatus.PAUSED,
                    detail = "Profil introuvable — robot en pause"
                )
            }
            BrokenLinkAction.CANCEL_AND_CONTINUE -> {
                hasVisitedInstagramForCurrentTask = false
                expectedInstagramUsername = null
                returnToChrome()
                waitWithPauseSupport(1400L)
                if (isStopRequested || isPaused) return
                val nodes = AccessibilityNodeFinder.collectVisibleNodes(activeRootOrBestWindow())
                val cancelBtn = AccessibilityNodeFinder.findCancelTaskButton(nodes)
                if (cancelBtn != null) {
                    RobotStateStore.addLog("Annulation de la tâche bloquée")
                    tapSnapshot(cancelBtn)
                    waitWithPauseSupport(1000L)
                }
            }
        }
    }

    private suspend fun returnToChrome() {
        RobotStateStore.updateState(
            status = RobotRunStatus.WAITING_LOADING,
            step = WorkflowStep.RETURN_TO_CHROME,
            detail = "Retour vers Chrome (pr.social)…"
        )
        RobotStateStore.addLog("Retour vers Chrome")

        when (currentConfig.returnToChromeMode) {
            ReturnToChromeMode.DIRECT_LAUNCH -> {
                launchChrome()
                waitForBrowserForeground(timeoutMs = 1100L)
                val currentPkg = activeRootOrBestWindow()?.packageName?.toString().orEmpty()
                if (!isBrowserPackage(currentPkg)) {
                    switchViaRecentsFallback()
                }
            }
            ReturnToChromeMode.RECENTS_SWITCH -> {
                switchViaRecentsFallback()
            }
        }
        returnedToChromeAtMs = System.currentTimeMillis()
        hasWaitedPostFollowVerifyDelay = false
    }

    private suspend fun switchViaRecentsFallback() {
        performGlobalAction(GLOBAL_ACTION_RECENTS)
        waitWithPauseSupport(550L)
        if (isStopRequested || isPaused) return

        val recentsNodes = AccessibilityNodeFinder.collectVisibleNodes(activeRootOrBestWindow())
        val chromeCard = AccessibilityNodeFinder.findChromeInRecents(recentsNodes)
        if (chromeCard != null) {
            tapSnapshot(chromeCard)
            waitForBrowserForeground(timeoutMs = 1000L)
        } else {
            // Fallback to direct Chrome resume if card wasn't exposed by OEM launcher
            launchChrome()
            waitForBrowserForeground(timeoutMs = 1000L)
        }
    }

    private suspend fun waitForBrowserForeground(timeoutMs: Long) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline && !isStopRequested) {
            if (isPaused) return
            val pkg = activeRootOrBestWindow()?.packageName?.toString().orEmpty()
            if (isBrowserPackage(pkg)) {
                delay(60L)
                return
            }
            delay(60L)
        }
    }

    private fun launchChrome() {
        val chromePackages = listOf("com.android.chrome", "com.chrome.beta", "com.chrome.dev")
        for (pkg in chromePackages) {
            val intent = packageManager.getLaunchIntentForPackage(pkg)
            if (intent != null) {
                // Keep existing tab/state without clearing task!
                intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                runCatching {
                    startActivity(intent)
                    return
                }
            }
        }
    }

    private suspend fun waitForPackageOrChooser(timeoutMs: Long) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline && !isStopRequested) {
            if (isPaused) return
            val root = activeRootOrBestWindow()
            val pkg = root?.packageName?.toString().orEmpty()
            if (isInstagramPackage(pkg)) return
            val nodes = AccessibilityNodeFinder.collectVisibleNodes(root)
            if (AccessibilityNodeFinder.findAppChooserInstagram(nodes) != null) return
            delay(60L)
        }
    }

    private suspend fun waitForNextScreenOrTimeout(
        timeoutMs: Long,
        predicate: (List<ScreenNodeSnapshot>) -> Boolean
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        val (realW, realH) = getRealScreenSize()
        delay(60L)
        while (System.currentTimeMillis() < deadline && !isStopRequested) {
            while (isPaused && !isStopRequested) delay(100L)
            if (isStopRequested) return
            val nodes = collectSmartNodes(activeRootOrBestWindow(), realW, realH)
            if (predicate(nodes)) return
            delay(70L)
        }
    }

    private fun collectSmartNodes(
        root: AccessibilityNodeInfo?,
        screenWidth: Int,
        screenHeight: Int
    ): List<ScreenNodeSnapshot> {
        val pkg = root?.packageName?.toString().orEmpty()
        val nodes = AccessibilityNodeFinder.collectVisibleNodes(root)
        if (isBrowserPackage(pkg) &&
            (!AccessibilityNodeFinder.isOnPrSocialPage(nodes) ||
                (AccessibilityNodeFinder.findInstagramTaskRow(nodes, screenHeight) == null &&
                    !AccessibilityNodeFinder.isTaskModalOpen(nodes) &&
                    AccessibilityNodeFinder.findPrSocialBottomTab(nodes, "solde", screenHeight) == null))
        ) {
            val fallbackNodes = AccessibilityNodeFinder.collectVisibleNodes(
                root = root,
                allowScreenBoundsFallback = true,
                screenWidth = screenWidth,
                screenHeight = screenHeight
            )
            if (fallbackNodes.size > nodes.size) {
                return fallbackNodes
            }
        }
        return nodes
    }

    private suspend fun waitForAccountProtectionCooldown(deadlineMs: Long): Boolean {
        var lastDisplayedSec = -1L
        var notifiedLockedScreen = false
        while (!isStopRequested) {
            if (isPaused) {
                delay(200L)
                continue
            }
            val remainingMs = deadlineMs - System.currentTimeMillis()
            if (remainingMs <= 0L) {
                val pm = getSystemService(POWER_SERVICE) as? PowerManager
                val km = getSystemService(KEYGUARD_SERVICE) as? KeyguardManager
                val screenOffOrLocked = (pm != null && !pm.isInteractive) || (km != null && km.isKeyguardLocked)
                if (screenOffOrLocked) {
                    if (!notifiedLockedScreen) {
                        notifiedLockedScreen = true
                        RobotStateStore.updateState(
                            status = RobotRunStatus.WAITING_LOADING,
                            step = WorkflowStep.IDLE,
                            detail = "Tapitra ny pause — sokafy ny écran dia mitohy"
                        )
                        RobotStateStore.addLog("Tapitra ny pause (+60s) — miandry fanokafana écran/code")
                    }
                    delay(500L)
                    continue
                }
                return true
            }
            val remainingSec = (remainingMs + 999L) / 1000L
            if (remainingSec != lastDisplayedSec) {
                lastDisplayedSec = remainingSec
                RobotStateStore.updateState(
                    status = RobotRunStatus.WAITING_LOADING,
                    step = WorkflowStep.IDLE,
                    detail = "Pause compte — miverina afaka ${formatCooldownDuration(remainingSec)}"
                )
            }
            delay(minOf(remainingMs, 1000L))
        }
        return false
    }

    private fun formatCooldownDuration(totalSeconds: Long): String {
        val safe = totalSeconds.coerceAtLeast(0L)
        val hours = safe / 3600L
        val minutes = (safe % 3600L) / 60L
        val seconds = safe % 60L
        return when {
            hours > 0L -> "${hours}h ${minutes.toString().padStart(2, '0')}m ${seconds.toString().padStart(2, '0')}s"
            minutes > 0L -> "${minutes}m ${seconds.toString().padStart(2, '0')}s"
            else -> "${seconds}s"
        }
    }

    private suspend fun waitWithPauseSupport(durationMs: Long) {
        val step = 100L
        var remaining = durationMs
        while (remaining > 0 && !isStopRequested) {
            if (isPaused) {
                delay(120L)
                continue
            }
            speakCreatorNotice(force = false)
            val chunk = minOf(step, remaining)
            delay(chunk)
            remaining -= chunk
        }
    }

    private suspend fun tapSnapshot(
        snapshot: ScreenNodeSnapshot,
        preferNodeClickFirst: Boolean = false,
        pauseOnRepeatedFailure: Boolean = true
    ): Boolean {
        return tapAtPointOrNode(
            rawX = snapshot.tapX,
            rawY = snapshot.tapY,
            node = snapshot.node,
            bounds = snapshot.bounds,
            preferNodeClickFirst = preferNodeClickFirst,
            pauseOnRepeatedFailure = pauseOnRepeatedFailure
        )
    }

    private suspend fun tapAtPointOrNode(
        rawX: Int,
        rawY: Int,
        node: AccessibilityNodeInfo?,
        bounds: android.graphics.Rect? = null,
        preferNodeClickFirst: Boolean = false,
        pauseOnRepeatedFailure: Boolean = true
    ): Boolean {
        lastActionTimeMs = System.currentTimeMillis()
        val overlayRect = overlayManager?.getOverlayScreenBounds()
        val paddedOverlay = overlayRect?.let { rect ->
            val pad = (8 * resources.displayMetrics.density).toInt()
            android.graphics.Rect(
                rect.left - pad,
                rect.top - pad,
                rect.right + pad,
                rect.bottom + pad
            )
        }
        val coveredByOverlay = paddedOverlay?.contains(rawX, rawY) == true

        var succeeded = false
        if (preferNodeClickFirst) {
            succeeded = tryClickNodeOrParent(node)
        }

        if (!succeeded && coveredByOverlay) {
            // Briefly pass touches through overlay so the pixel underneath gets the exact center touch gesture
            overlayManager?.setTemporaryPassthrough(true)
            try {
                delay(85L)
                succeeded = dispatchHumanTap(rawX, rawY)
            } finally {
                overlayManager?.setTemporaryPassthrough(false)
            }
            if (!succeeded) {
                succeeded = tryClickNodeOrParent(node)
            }
        } else if (!succeeded) {
            succeeded = dispatchHumanTap(rawX, rawY)
            if (!succeeded) {
                succeeded = tryClickNodeOrParent(node)
            }
        }

        if (succeeded) {
            consecutiveFailedTaps = 0
        } else if (pauseOnRepeatedFailure) {
            consecutiveFailedTaps++
            RobotStateStore.addLog("Tsy nahomby ny tsindry ($consecutiveFailedTaps)", isError = true)
            if (consecutiveFailedTaps >= 8) {
                consecutiveFailedTaps = 0
                RobotStateStore.updateState(
                    status = RobotRunStatus.WAITING_LOADING,
                    detail = "Manandrana indray (tsindry voasakana)…"
                )
                RobotStateStore.addLog(
                    "Tsindry voasakana kely — miandry 500ms dia mitohy (tsy mijanona)",
                    isError = true
                )
                waitWithPauseSupport(500L)
            }
        } else {
            consecutiveFailedTaps = 0
        }
        return succeeded
    }


    private fun getRealScreenSize(): Pair<Int, Int> {
        val wm = getSystemService(WINDOW_SERVICE) as? WindowManager
        if (wm != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val b = wm.maximumWindowMetrics.bounds
                if (b.width() > 0 && b.height() > 0) {
                    return b.width() to b.height()
                }
            } else {
                val realMetrics = android.util.DisplayMetrics()
                @Suppress("DEPRECATION")
                wm.defaultDisplay?.getRealMetrics(realMetrics)
                if (realMetrics.widthPixels > 0 && realMetrics.heightPixels > 0) {
                    return realMetrics.widthPixels to realMetrics.heightPixels
                }
            }
        }
        val dm = resources.displayMetrics
        return dm.widthPixels to dm.heightPixels
    }

    private fun tryClickNodeOrParent(node: AccessibilityNodeInfo?): Boolean {
        val (_, realHeight) = getRealScreenSize()
        val maxStrictHeight = (realHeight * 0.36f).toInt()
        val maxFallbackHeight = (realHeight * 0.14f).toInt()
        val rect = android.graphics.Rect()

        // Pass 1: strictly target truly clickable nodes (avoid non-clickable Chrome wrapper divs)
        var current = node
        var depth = 0
        while (current != null && depth < 10) {
            val clicked = runCatching {
                current.getBoundsInScreen(rect)
                val reasonableSize = depth == 0 || rect.height() <= maxStrictHeight
                if (reasonableSize && current.isClickable && current.isEnabled) {
                    current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                } else {
                    false
                }
            }.getOrDefault(false)
            if (clicked) return true
            current = runCatching { current.parent }.getOrNull()
            depth++
        }

        // Pass 2: fallback to compact nodes exposing ACTION_CLICK even if isClickable is false
        current = node
        depth = 0
        while (current != null && depth < 4) {
            val clicked = runCatching {
                current.getBoundsInScreen(rect)
                val compactSize = rect.height() <= maxFallbackHeight
                val hasClickAction = current.actionList.any {
                    it.id == AccessibilityNodeInfo.ACTION_CLICK
                }
                if (compactSize && current.isEnabled && hasClickAction) {
                    current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                } else {
                    false
                }
            }.getOrDefault(false)
            if (clicked) return true
            current = runCatching { current.parent }.getOrNull()
            depth++
        }
        return false
    }

    private suspend fun dispatchHumanTap(rawX: Int, rawY: Int): Boolean {
        val dm = resources.displayMetrics
        val (realW, realH) = getRealScreenSize()
        val jitterPx = (2 * dm.density).toInt().coerceAtLeast(1)
        val x = (rawX + Random.nextInt(-jitterPx, jitterPx + 1)).coerceIn(8, realW - 8)
        val y = (rawY + Random.nextInt(-jitterPx, jitterPx + 1)).coerceIn(8, realH - 8)

        val path = Path().apply {
            moveTo(x.toFloat(), y.toFloat())
            lineTo((x + 1f).coerceAtMost(realW - 1f), (y + 1f).coerceAtMost(realH - 1f))
        }
        val duration = Random.nextLong(48L, 75L)
        val stroke = GestureDescription.StrokeDescription(path, 0L, duration)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()

        return withTimeoutOrNull(1800L) {
            suspendCoroutine { cont ->
                var resumed = false
                val dispatched = dispatchGesture(
                    gesture,
                    object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            if (!resumed) {
                                resumed = true
                                cont.resume(true)
                            }
                        }

                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            if (!resumed) {
                                resumed = true
                                RobotStateStore.addLog("Geste annulé à ($x, $y)", isError = true)
                                cont.resume(false)
                            }
                        }
                    },
                    null
                )
                if (!dispatched && !resumed) {
                    resumed = true
                    RobotStateStore.addLog("Geste rejeté par le système ($x, $y)", isError = true)
                    cont.resume(false)
                }
            }
        } ?: false
    }

    private suspend fun refreshViaSoldeAndTachesInChrome(
        screenWidth: Int,
        screenHeight: Int,
        density: Float,
        soldeTab: ScreenNodeSnapshot?,
        tachesTab: ScreenNodeSnapshot?,
        preferDomClick: Boolean
    ) {
        if (soldeTab != null) {
            val soldeY = if (!soldeTab.isClickable && soldeTab.bounds.height() < (24 * density)) {
                (soldeTab.bounds.top - (8 * density).toInt()).coerceAtLeast((screenHeight * 0.76f).toInt())
            } else {
                soldeTab.tapY
            }
            tapAtPointOrNode(
                rawX = soldeTab.tapX,
                rawY = soldeY,
                node = soldeTab.node,
                bounds = soldeTab.bounds,
                preferNodeClickFirst = preferDomClick,
                pauseOnRepeatedFailure = false
            )
            // Brief wait so Chrome navigates cleanly to Solde before switching back to Tâches
            val soldeDeadline = System.currentTimeMillis() + 450L
            waitWithPauseSupport(140L)
            while (System.currentTimeMillis() < soldeDeadline && !isStopRequested && !isPaused) {
                val curNodes = collectSmartNodes(activeRootOrBestWindow(), screenWidth, screenHeight)
                val onSoldeView = curNodes.any { snap ->
                    val l = snap.combinedLabel.lowercase()
                    l.contains("retirer") || l.contains("retrait") || l.contains("solde disponible") ||
                        l.contains("historique")
                }
                if (onSoldeView) break
                delay(50L)
            }
            if (isStopRequested || isPaused) return
        }

        val afterSoldeNodes = collectSmartNodes(activeRootOrBestWindow(), screenWidth, screenHeight)
        val freshTachesTab = AccessibilityNodeFinder.findPrSocialBottomTab(afterSoldeNodes, "taches", screenHeight)
            ?: tachesTab
        if (freshTachesTab != null) {
            val tachesY = if (!freshTachesTab.isClickable && freshTachesTab.bounds.height() < (24 * density)) {
                (freshTachesTab.bounds.top - (8 * density).toInt()).coerceAtLeast((screenHeight * 0.76f).toInt())
            } else {
                freshTachesTab.tapY
            }
            tapAtPointOrNode(
                rawX = freshTachesTab.tapX,
                rawY = tachesY,
                node = freshTachesTab.node,
                bounds = freshTachesTab.bounds,
                preferNodeClickFirst = preferDomClick,
                pauseOnRepeatedFailure = false
            )
            val startWait = System.currentTimeMillis()
            waitForNextScreenOrTimeout(timeoutMs = 1300L) { nextNodes ->
                AccessibilityNodeFinder.findInstagramTaskRow(nextNodes, screenHeight) != null ||
                    AccessibilityNodeFinder.isTaskModalOpen(nextNodes) ||
                    ((System.currentTimeMillis() - startWait) >= 550L &&
                        AccessibilityNodeFinder.isNoTasksAvailable(nextNodes))
            }
        } else {
            refreshPrSocialInChrome(
                nodes = afterSoldeNodes,
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                wasScrolledDown = false
            )
        }
    }

    private suspend fun refreshPrSocialInChrome(
        nodes: List<ScreenNodeSnapshot>,
        screenWidth: Int,
        screenHeight: Int,
        wasScrolledDown: Boolean
    ) {
        val refreshBtn = AccessibilityNodeFinder.findRefreshPageButton(nodes, screenHeight)
        if (refreshBtn != null) {
            tapSnapshot(refreshBtn, preferNodeClickFirst = true)
            waitForNextScreenOrTimeout(timeoutMs = 1200L) { nextNodes ->
                AccessibilityNodeFinder.findInstagramTaskRow(nextNodes, screenHeight) != null ||
                    AccessibilityNodeFinder.isTaskModalOpen(nextNodes)
            }
            return
        }
        if (wasScrolledDown) {
            performVerticalSwipe(screenWidth, screenHeight, startYFraction = 0.35f, endYFraction = 0.78f, durationMs = 190L)
            waitWithPauseSupport(90L)
        }
        // Fast pull-to-refresh gesture in Chrome
        performVerticalSwipe(screenWidth, screenHeight, startYFraction = 0.26f, endYFraction = 0.80f, durationMs = 260L)
        waitForNextScreenOrTimeout(timeoutMs = 1200L) { nextNodes ->
            AccessibilityNodeFinder.findInstagramTaskRow(nextNodes, screenHeight) != null ||
                AccessibilityNodeFinder.isTaskModalOpen(nextNodes)
        }
    }

    private suspend fun performGentleScrollDown(screenWidth: Int, screenHeight: Int) {
        performVerticalSwipe(screenWidth, screenHeight, startYFraction = 0.70f, endYFraction = 0.38f, durationMs = 260L)
    }

    private suspend fun performVerticalSwipe(
        screenWidth: Int,
        screenHeight: Int,
        startYFraction: Float,
        endYFraction: Float,
        durationMs: Long
    ) {
        val x = (screenWidth * 0.5f)
        val startY = (screenHeight * startYFraction)
        val endY = (screenHeight * endYFraction)
        val path = Path().apply {
            moveTo(x, startY)
            lineTo(x, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
            .build()
        withTimeoutOrNull(durationMs + 1500L) {
            suspendCoroutine<Unit> { cont ->
                var resumed = false
                val ok = dispatchGesture(
                    gesture,
                    object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            if (!resumed) {
                                resumed = true
                                cont.resume(Unit)
                            }
                        }

                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            if (!resumed) {
                                resumed = true
                                cont.resume(Unit)
                            }
                        }
                    },
                    null
                )
                if (!ok && !resumed) {
                    resumed = true
                    cont.resume(Unit)
                }
            }
        }
    }

    private fun activeRootOrBestWindow(): AccessibilityNodeInfo? {
        val active = rootInActiveWindow
        val activePkg = active?.packageName?.toString().orEmpty()
        if (active != null && activePkg.isNotEmpty() && activePkg != packageName && active.childCount > 0) {
            return active
        }
        val appRoot = runCatching {
            val candidates = windows.orEmpty().filter { win ->
                val winRoot = win.root
                val winPkg = winRoot?.packageName?.toString().orEmpty()
                win.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                    winPkg.isNotEmpty() &&
                    winPkg != packageName &&
                    winRoot.childCount > 0
            }
            (candidates.firstOrNull {
                val p = it.root?.packageName?.toString().orEmpty()
                (it.isActive || it.isFocused) && (isBrowserPackage(p) || isInstagramPackage(p))
            } ?: candidates.firstOrNull { it.isActive || it.isFocused }
                ?: candidates.firstOrNull {
                    val p = it.root?.packageName?.toString().orEmpty()
                    isBrowserPackage(p) || isInstagramPackage(p)
                } ?: candidates.firstOrNull())?.root
        }.getOrNull()
        return appRoot ?: active
    }

    private fun isInstagramPackage(pkg: String): Boolean {
        return pkg == "com.instagram.lite" || pkg == "com.instagram.android"
    }

    private fun isBrowserPackage(pkg: String): Boolean {
        return pkg == "com.android.chrome" ||
            pkg == "com.chrome.beta" ||
            pkg == "com.chrome.dev" ||
            pkg == "com.sec.android.app.sbrowser" ||
            pkg == "com.huawei.browser" ||
            pkg == "com.opera.browser" ||
            pkg == "com.brave.browser" ||
            pkg == "com.microsoft.emmx"
    }
}
