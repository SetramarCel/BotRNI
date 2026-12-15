package com.example.automation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.os.Build
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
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
    private var hasAnnouncedIgLoadingForCurrentTask = false
    private var expectedInstagramUsername: String? = null
    private var instagramEnteredAtMs = 0L
    private var lastActionTimeMs = 0L

    private fun userName(): String = currentConfig.userDisplayName.ifBlank { "R'Nirina Marcel" }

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
                    voiceEngine?.speak("${userName()}, miverina.", dedupWindowMs = 600L)
                    performGlobalAction(GLOBAL_ACTION_BACK)
                }
                VoiceActionRequest.ScrollDown -> {
                    voiceEngine?.speak("${userName()}, midina ambany.", dedupWindowMs = 600L)
                    performGentleScrollDown(dm.widthPixels, dm.heightPixels)
                }
                VoiceActionRequest.OpenChrome -> {
                    voiceEngine?.speak("${userName()}, manokatra Chrome.", dedupWindowMs = 600L)
                    launchChrome()
                }
                is VoiceActionRequest.TapByText -> {
                    val nodes = AccessibilityNodeFinder.collectVisibleNodes(rootInActiveWindow)
                    val match = AccessibilityNodeFinder.findNodeBySpokenText(nodes, request.targetQuery)
                    if (match != null) {
                        val label = match.combinedLabel.take(36)
                        voiceEngine?.speak("${userName()}, manindry $label.", dedupWindowMs = 400L)
                        RobotStateStore.addLog("Feo: manindry « $label »")
                        tapSnapshot(match)
                    } else {
                        voiceEngine?.speak("${userName()}, tsy hitako eo ny hoe ${request.targetQuery}.", dedupWindowMs = 400L)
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
                voiceEngine?.speak("${userName()}, manohy ny asa ny robot.", dedupWindowMs = 1000L)
            }
            return
        }

        isPaused = false
        isStopRequested = false
        hasVisitedInstagramForCurrentTask = false
        hasAnnouncedIgLoadingForCurrentTask = false
        expectedInstagramUsername = null
        instagramEnteredAtMs = 0L
        RobotStateStore.resetSessionCompleted()
        RobotStateStore.updateState(
            status = RobotRunStatus.RUNNING,
            step = WorkflowStep.IDLE,
            detail = "Démarrage — analyse de l'écran…"
        )
        RobotStateStore.addLog("Robot démarré (${userName()})")
        voiceEngine?.speak("Salama ${userName()}, manomboka ny asa ny robot izao.", dedupWindowMs = 1000L)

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
                voiceEngine?.speak("${userName()}, nisy olana kely ny robot.", dedupWindowMs = 1500L)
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
            voiceEngine?.speak("Mijanona kely ny robot, ${userName()}.", dedupWindowMs = 1000L)
        }
    }

    private fun stopAutomation(reason: String, speakStop: Boolean = true) {
        val wasActive = automationJob?.isActive == true
        isStopRequested = true
        isPaused = false
        hasVisitedInstagramForCurrentTask = false
        hasAnnouncedIgLoadingForCurrentTask = false
        expectedInstagramUsername = null
        instagramEnteredAtMs = 0L
        automationJob?.cancel()
        automationJob = null
        RobotStateStore.updateState(
            status = RobotRunStatus.IDLE,
            step = WorkflowStep.IDLE,
            detail = reason
        )
        RobotStateStore.addLog(reason)
        if (speakStop && wasActive) {
            voiceEngine?.speak("Najanona ny robot, ${userName()}.", dedupWindowMs = 1000L)
        }
    }

    private suspend fun runWorkflowLoop() {
        val initialPkg = rootInActiveWindow?.packageName?.toString().orEmpty()
        if (initialPkg == packageName) {
            // User clicked Démarrer from inside ClickBot: switch automatically to Chrome!
            RobotStateStore.updateState(
                status = RobotRunStatus.WAITING_LOADING,
                detail = "Ouverture de Chrome…"
            )
            RobotStateStore.addLog("Ouverture de Chrome")
            launchChrome()
            waitWithPauseSupport(1600L)
        }

        var waitingSinceMs = 0L
        var lastLoggedWaitingMsg = ""
        var scrollAttemptsOnTaskList = 0

        while (!isStopRequested) {
            // Respect Pause instantaneously
            while (isPaused && !isStopRequested) {
                delay(150L)
            }
            if (isStopRequested) break

            // Enforce loop limit if configured
            val maxTasks = currentConfig.maxTasksPerRun
            if (maxTasks > 0 && RobotStateStore.sessionCompletedCount.value >= maxTasks) {
                stopAutomation("Terminé : $maxTasks tâches effectuées")
                break
            }

            val root = rootInActiveWindow
            val pkg = root?.packageName?.toString().orEmpty()
            val nodes = AccessibilityNodeFinder.collectVisibleNodes(root)
            val dm = resources.displayMetrics
            val screenWidth = dm.widthPixels
            val screenHeight = dm.heightPixels

            // 0. Check if Android opened an "Ouvrir avec" chooser for Instagram Lite
            val chooserTarget = AccessibilityNodeFinder.findAppChooserInstagram(nodes)
            if (chooserTarget != null) {
                waitingSinceMs = 0L
                RobotStateStore.updateState(
                    status = RobotRunStatus.RUNNING,
                    step = WorkflowStep.OPEN_INSTAGRAM,
                    detail = "Sélection d'Instagram Lite…"
                )
                humanDelay()
                if (isStopRequested || isPaused) continue
                tapSnapshot(chooserTarget)
                waitWithPauseSupport(1400L)
                continue
            }

            // 1. Inside Instagram Lite / Instagram
            if (isInstagramPackage(pkg)) {
                scrollAttemptsOnTaskList = 0
                if (instagramEnteredAtMs == 0L) {
                    instagramEnteredAtMs = System.currentTimeMillis()
                }
                val handled = handleInstagramScreen(nodes, screenHeight)
                if (handled) {
                    waitingSinceMs = 0L
                    lastLoggedWaitingMsg = ""
                    continue
                } else {
                    if (waitingSinceMs == 0L) waitingSinceMs = System.currentTimeMillis()
                    val elapsedSec = (System.currentTimeMillis() - waitingSinceMs) / 1000L
                    val msg = expectedInstagramUsername?.let {
                        "Chargement @$it (${elapsedSec}s)…"
                    } ?: "Attente chargement Instagram (${elapsedSec}s)…"
                    RobotStateStore.updateState(
                        status = RobotRunStatus.WAITING_LOADING,
                        step = WorkflowStep.WAIT_AND_SUIVRE,
                        detail = msg
                    )
                    if (lastLoggedWaitingMsg != "ig_wait") {
                        RobotStateStore.addLog("Chargement profil Instagram Lite…")
                        lastLoggedWaitingMsg = "ig_wait"
                    }
                    if (!hasAnnouncedIgLoadingForCurrentTask) {
                        hasAnnouncedIgLoadingForCurrentTask = true
                        voiceEngine?.speak(
                            "${userName()}, miandry ny chargement aloha vao manindry Suivre.",
                            dedupWindowMs = 1500L,
                            flushCurrent = false
                        )
                    }

                    if (elapsedSec >= currentConfig.loadingTimeoutSeconds) {
                        waitingSinceMs = 0L
                        handleBrokenInstagramProfile()
                    } else {
                        delay(300L)
                    }
                    continue
                }
            } else {
                instagramEnteredAtMs = 0L
            }

            // 2. Inside Chrome (or Samsung/default browser) on pr.social
            if (isBrowserPackage(pkg) || AccessibilityNodeFinder.isOnPrSocialPage(nodes)) {
                // Priority A: "Tâche suivante ->" (Screenshot 6 OR "Toutes les places sont prises")
                val nextTaskBtn = AccessibilityNodeFinder.findNextTaskButton(nodes)
                if (nextTaskBtn != null) {
                    waitingSinceMs = 0L
                    lastLoggedWaitingMsg = ""
                    scrollAttemptsOnTaskList = 0
                    hasVisitedInstagramForCurrentTask = false
                    hasAnnouncedIgLoadingForCurrentTask = false
                    expectedInstagramUsername = null

                    val spotsTaken = AccessibilityNodeFinder.isAllSpotsTaken(nodes)
                    if (spotsTaken) {
                        RobotStateStore.updateState(
                            status = RobotRunStatus.RUNNING,
                            step = WorkflowStep.TAP_NEXT_TASK,
                            detail = "Places déjà prises → Tâche suivante"
                        )
                        RobotStateStore.addLog("Places déjà prises — clic Tâche suivante")
                        voiceEngine?.speak("Efa feno ny toerana, manindry Tâche suivante.", dedupWindowMs = 1200L)
                    } else {
                        RobotStateStore.incrementSessionCompleted()
                        preferencesRepository.incrementTotalCompletedTasks()
                        val totalNow = RobotStateStore.sessionCompletedCount.value

                        RobotStateStore.updateState(
                            status = RobotRunStatus.RUNNING,
                            step = WorkflowStep.TAP_NEXT_TASK,
                            detail = "Vérifié (#$totalNow) → Tâche suivante"
                        )
                        RobotStateStore.addLog("Tâche #$totalNow validée — clic Tâche suivante")
                        voiceEngine?.speak("Vita ny tâche, manindry Tâche suivante.", dedupWindowMs = 1200L)
                    }

                    humanDelay()
                    if (isStopRequested || isPaused) continue
                    val freshNextBtn = AccessibilityNodeFinder.findNextTaskButton(
                        AccessibilityNodeFinder.collectVisibleNodes(rootInActiveWindow)
                    ) ?: nextTaskBtn
                    tapSnapshot(freshNextBtn)
                    waitForTransition(700L)
                    continue
                }

                // Priority B: "Vérifier mon abonnement" AFTER returning from Instagram (Screenshot 5)
                val verifyBtn = AccessibilityNodeFinder.findVerifySubscriptionButton(nodes)
                if (verifyBtn != null && hasVisitedInstagramForCurrentTask) {
                    waitingSinceMs = 0L
                    lastLoggedWaitingMsg = ""
                    scrollAttemptsOnTaskList = 0

                    RobotStateStore.updateState(
                        status = RobotRunStatus.RUNNING,
                        step = WorkflowStep.TAP_VERIFIER,
                        detail = "Clic : Vérifier mon abonnement"
                    )
                    RobotStateStore.addLog("Clic sur Vérifier mon abonnement")
                    voiceEngine?.speak("Manindry Vérifier mon abonnement.", dedupWindowMs = 1200L)

                    humanDelay()
                    if (isStopRequested || isPaused) continue
                    val freshVerifyBtn = AccessibilityNodeFinder.findVerifySubscriptionButton(
                        AccessibilityNodeFinder.collectVisibleNodes(rootInActiveWindow)
                    ) ?: verifyBtn
                    tapSnapshot(freshVerifyBtn)

                    // Wait for pr.social server verification loading!
                    RobotStateStore.updateState(
                        status = RobotRunStatus.WAITING_LOADING,
                        step = WorkflowStep.TAP_VERIFIER,
                        detail = "Attente vérification serveur pr.social…"
                    )
                    waitForNextScreenOrTimeout(timeoutMs = currentConfig.loadingTimeoutSeconds * 1000L) { nextNodes ->
                        AccessibilityNodeFinder.findNextTaskButton(nextNodes) != null ||
                            AccessibilityNodeFinder.findStartTaskButton(nextNodes) != null ||
                            AccessibilityNodeFinder.findInstagramTaskRow(nextNodes, screenHeight) != null
                    }
                    hasVisitedInstagramForCurrentTask = false
                    hasAnnouncedIgLoadingForCurrentTask = false
                    expectedInstagramUsername = null
                    continue
                }

                // Priority C: "www.instagram...." link BEFORE visiting Instagram (Screenshot 3)
                val igLink = AccessibilityNodeFinder.findInstagramLinkNode(nodes)
                if (igLink != null && !hasVisitedInstagramForCurrentTask) {
                    waitingSinceMs = 0L
                    lastLoggedWaitingMsg = ""
                    scrollAttemptsOnTaskList = 0
                    hasAnnouncedIgLoadingForCurrentTask = false
                    expectedInstagramUsername = AccessibilityNodeFinder.extractModalTargetUsername(nodes, screenHeight)
                        ?: expectedInstagramUsername

                    RobotStateStore.updateState(
                        status = RobotRunStatus.RUNNING,
                        step = WorkflowStep.OPEN_INSTAGRAM,
                        detail = "Ouverture du lien www.instagram…"
                    )
                    RobotStateStore.addLog("Clic sur www.instagram")
                    voiceEngine?.speak("Manokatra ny rohy Instagram.", dedupWindowMs = 1200L)

                    humanDelay()
                    if (isStopRequested || isPaused) continue
                    val freshIgLink = AccessibilityNodeFinder.findInstagramLinkNode(
                        AccessibilityNodeFinder.collectVisibleNodes(rootInActiveWindow)
                    ) ?: igLink
                    val (tapX, tapY) = AccessibilityNodeFinder.safeInstagramLinkTapPoint(freshIgLink, screenWidth)
                    instagramEnteredAtMs = 0L
                    dispatchHumanTap(tapX, tapY)

                    // Wait for Instagram Lite to open
                    RobotStateStore.updateState(
                        status = RobotRunStatus.WAITING_LOADING,
                        step = WorkflowStep.WAIT_AND_SUIVRE,
                        detail = "Attente ouverture Instagram Lite…"
                    )
                    waitForPackageOrChooser(timeoutMs = 10_000L)
                    continue
                }

                // Priority D: "Commencer • $0.002" (Screenshot 2)
                val startBtn = AccessibilityNodeFinder.findStartTaskButton(nodes)
                if (startBtn != null) {
                    waitingSinceMs = 0L
                    lastLoggedWaitingMsg = ""
                    scrollAttemptsOnTaskList = 0
                    hasVisitedInstagramForCurrentTask = false
                    hasAnnouncedIgLoadingForCurrentTask = false
                    expectedInstagramUsername = AccessibilityNodeFinder.extractModalTargetUsername(nodes, screenHeight)

                    RobotStateStore.updateState(
                        status = RobotRunStatus.RUNNING,
                        step = WorkflowStep.TAP_COMMENCER,
                        detail = "Clic : Commencer la tâche"
                    )
                    RobotStateStore.addLog("Clic sur Commencer")
                    voiceEngine?.speak("Manindry Commencer.", dedupWindowMs = 1200L)

                    humanDelay()
                    if (isStopRequested || isPaused) continue
                    val freshStartBtn = AccessibilityNodeFinder.findStartTaskButton(
                        AccessibilityNodeFinder.collectVisibleNodes(rootInActiveWindow)
                    ) ?: startBtn
                    tapSnapshot(freshStartBtn)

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
                        val stalledSameButton = (System.currentTimeMillis() - waitStarted) >= 3500L &&
                            AccessibilityNodeFinder.findStartTaskButton(nextNodes) != null
                        progressed || stalledSameButton
                    }
                    continue
                }

                // Priority E: Task list "Abonnement sur Instagram" (Screenshot 1)
                val taskRow = AccessibilityNodeFinder.findInstagramTaskRow(nodes, screenHeight)
                if (taskRow != null) {
                    waitingSinceMs = 0L
                    lastLoggedWaitingMsg = ""
                    scrollAttemptsOnTaskList = 0
                    hasVisitedInstagramForCurrentTask = false
                    hasAnnouncedIgLoadingForCurrentTask = false
                    expectedInstagramUsername = null

                    RobotStateStore.updateState(
                        status = RobotRunStatus.RUNNING,
                        step = WorkflowStep.SELECT_TASK,
                        detail = "Sélection : Abonnement sur Instagram"
                    )
                    RobotStateStore.addLog("Clic sur Abonnement sur Instagram")
                    voiceEngine?.speak("Manindry Abonnement sur Instagram.", dedupWindowMs = 1200L)

                    humanDelay()
                    if (isStopRequested || isPaused) continue
                    val freshTaskRow = AccessibilityNodeFinder.findInstagramTaskRow(
                        AccessibilityNodeFinder.collectVisibleNodes(rootInActiveWindow),
                        screenHeight
                    ) ?: taskRow
                    tapSnapshot(freshTaskRow)

                    // Wait for bottom sheet modal ("Commencer" or "Tâche suivante") to appear
                    RobotStateStore.updateState(
                        status = RobotRunStatus.WAITING_LOADING,
                        step = WorkflowStep.TAP_COMMENCER,
                        detail = "Attente ouverture fenêtre tâche…"
                    )
                    waitForNextScreenOrTimeout(timeoutMs = 4500L) { nextNodes ->
                        AccessibilityNodeFinder.findStartTaskButton(nextNodes) != null ||
                            AccessibilityNodeFinder.findInstagramLinkNode(nextNodes) != null ||
                            AccessibilityNodeFinder.findNextTaskButton(nextNodes) != null
                    }
                    continue
                }

                // Nothing matched yet on pr.social -> might be loading page!
                if (waitingSinceMs == 0L) waitingSinceMs = System.currentTimeMillis()
                val elapsedSec = (System.currentTimeMillis() - waitingSinceMs) / 1000L
                RobotStateStore.updateState(
                    status = RobotRunStatus.WAITING_LOADING,
                    detail = "Attente chargement page Chrome (${elapsedSec}s)…"
                )
                if (elapsedSec >= 5 && scrollAttemptsOnTaskList < 2 && !AccessibilityNodeFinder.isTaskModalOpen(nodes)) {
                    scrollAttemptsOnTaskList++
                    performGentleScrollDown(screenWidth, screenHeight)
                    waitingSinceMs = System.currentTimeMillis()
                } else if (elapsedSec >= currentConfig.loadingTimeoutSeconds) {
                    RobotStateStore.updateState(
                        status = RobotRunStatus.PAUSED,
                        detail = "Aucune tâche détectée — ouvrez pr.social/tasks puis ▶"
                    )
                    RobotStateStore.addLog("Timeout attente sur Chrome — mis en pause", isError = true)
                    isPaused = true
                    waitingSinceMs = 0L
                } else {
                    delay(400L)
                }
                continue
            }

            // 3. If user is in Recents or another system window temporarily
            if (pkg.contains("launcher") || pkg.contains("systemui")) {
                val chromeCard = AccessibilityNodeFinder.findChromeInRecents(nodes)
                if (chromeCard != null && hasVisitedInstagramForCurrentTask) {
                    tapSnapshot(chromeCard)
                    waitWithPauseSupport(1000L)
                    continue
                }
            }

            // Otherwise wait briefly for active window to settle
            if (waitingSinceMs == 0L) waitingSinceMs = System.currentTimeMillis()
            val elapsed = (System.currentTimeMillis() - waitingSinceMs) / 1000L
            if (elapsed >= currentConfig.loadingTimeoutSeconds) {
                RobotStateStore.updateState(
                    status = RobotRunStatus.PAUSED,
                    detail = "En pause : revenez sur pr.social/tasks dans Chrome"
                )
                isPaused = true
                waitingSinceMs = 0L
            } else {
                delay(400L)
            }
        }
    }

    private suspend fun handleInstagramScreen(
        nodes: List<ScreenNodeSnapshot>,
        screenHeight: Int
    ): Boolean {
        val timeInIgMs = System.currentTimeMillis() - instagramEnteredAtMs
        val targetMatches = expectedInstagramUsername?.let {
            AccessibilityNodeFinder.isExpectedProfileVisible(nodes, it)
        } ?: false

        // Check broken / unavailable profile first (after brief settle)
        if (timeInIgMs >= 900L && AccessibilityNodeFinder.isInstagramProfileUnavailable(nodes)) {
            RobotStateStore.addLog("Profil Instagram introuvable", isError = true)
            handleBrokenInstagramProfile()
            return true
        }

        // Wait for the newly opened profile to settle before reading Follow / Following state,
        // so we never act on the previous task's cached profile screen.
        val profileSettled = targetMatches || timeInIgMs >= 2000L

        // Check if Follow ("Suivre") button is visible
        val followBtn = AccessibilityNodeFinder.findInstagramFollowButton(nodes, screenHeight)
        if (followBtn != null) {
            if (!profileSettled) return false

            RobotStateStore.updateState(
                status = RobotRunStatus.RUNNING,
                step = WorkflowStep.WAIT_AND_SUIVRE,
                detail = "Profil chargé — clic sur Suivre"
            )
            RobotStateStore.addLog("Clic sur Suivre (Instagram Lite)")
            voiceEngine?.speak("${userName()}, manindry Suivre ao amin'ny Instagram.", dedupWindowMs = 1500L)

            humanDelay()
            if (isStopRequested || isPaused) return true

            val freshFollowBtn = AccessibilityNodeFinder.findInstagramFollowButton(
                AccessibilityNodeFinder.collectVisibleNodes(rootInActiveWindow),
                screenHeight
            ) ?: followBtn
            tapSnapshot(freshFollowBtn)

            // Wait like a human so Instagram registers the follow cleanly
            RobotStateStore.updateState(
                status = RobotRunStatus.WAITING_LOADING,
                step = WorkflowStep.RETURN_TO_CHROME,
                detail = "Confirmation abonnement…"
            )
            waitWithPauseSupport(currentConfig.followSettleDelayMs)
            if (isStopRequested || isPaused) return true

            // Verify that "Suivre" actually changed; if still "Suivre", retry once!
            val afterTapNodes = AccessibilityNodeFinder.collectVisibleNodes(rootInActiveWindow)
            val stillShowingSuivre = AccessibilityNodeFinder.findInstagramFollowButton(afterTapNodes, screenHeight)
            if (stillShowingSuivre != null) {
                RobotStateStore.addLog("Nouvel essai clic Suivre…")
                if (!tryClickNodeOrParent(stillShowingSuivre.node)) {
                    dispatchHumanTap(stillShowingSuivre.tapX, stillShowingSuivre.tapY)
                }
                waitWithPauseSupport(1500L)
                if (isStopRequested || isPaused) return true
            }

            hasVisitedInstagramForCurrentTask = true
            instagramEnteredAtMs = 0L
            returnToChrome()
            return true
        }

        // Check if already following ("Suivi(e)" / "Abonné(e)" / "Demandé(e)")
        // CRITICAL: Never trust "already following" unless the expected @username is visible OR >= 3.8s elapsed!
        if (AccessibilityNodeFinder.isAlreadyFollowingOnInstagram(nodes, screenHeight)) {
            val safeToTrustAlreadyFollowing = (expectedInstagramUsername != null && targetMatches) ||
                timeInIgMs >= 3800L
            if (!safeToTrustAlreadyFollowing) {
                return false
            }

            RobotStateStore.updateState(
                status = RobotRunStatus.RUNNING,
                step = WorkflowStep.RETURN_TO_CHROME,
                detail = "Déjà suivi — retour vers Chrome"
            )
            RobotStateStore.addLog("Déjà suivi — retour vers Chrome")
            voiceEngine?.speak("${userName()}, efa narahina io ka miverina ao amin'ny Chrome.", dedupWindowMs = 1500L)
            hasVisitedInstagramForCurrentTask = true
            instagramEnteredAtMs = 0L
            waitWithPauseSupport(700L)
            if (!isStopRequested && !isPaused) {
                returnToChrome()
            }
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
                    detail = "Profil bloqué ou non chargé — robot en pause"
                )
                voiceEngine?.speak("${userName()}, tsy tafiditra ilay profil ka mijanona kely.", dedupWindowMs = 1500L)
            }
            BrokenLinkAction.CANCEL_AND_CONTINUE -> {
                hasVisitedInstagramForCurrentTask = false
                expectedInstagramUsername = null
                voiceEngine?.speak("${userName()}, tsy mety misokatra ny profil, manafoana ny tâche.", dedupWindowMs = 1500L)
                returnToChrome()
                waitWithPauseSupport(1400L)
                if (isStopRequested || isPaused) return
                val nodes = AccessibilityNodeFinder.collectVisibleNodes(rootInActiveWindow)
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
        voiceEngine?.speak("Miverina ao amin'ny Chrome.", dedupWindowMs = 2000L)

        when (currentConfig.returnToChromeMode) {
            ReturnToChromeMode.DIRECT_LAUNCH -> {
                launchChrome()
                waitWithPauseSupport(1100L)
                val currentPkg = rootInActiveWindow?.packageName?.toString().orEmpty()
                if (!isBrowserPackage(currentPkg)) {
                    switchViaRecentsFallback()
                }
            }
            ReturnToChromeMode.RECENTS_SWITCH -> {
                switchViaRecentsFallback()
            }
        }
    }

    private suspend fun switchViaRecentsFallback() {
        performGlobalAction(GLOBAL_ACTION_RECENTS)
        waitWithPauseSupport(750L)
        if (isStopRequested || isPaused) return

        val recentsNodes = AccessibilityNodeFinder.collectVisibleNodes(rootInActiveWindow)
        val chromeCard = AccessibilityNodeFinder.findChromeInRecents(recentsNodes)
        if (chromeCard != null) {
            tapSnapshot(chromeCard)
            waitWithPauseSupport(900L)
        } else {
            // Fallback to direct Chrome resume if card wasn't exposed by OEM launcher
            launchChrome()
            waitWithPauseSupport(1000L)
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
            val root = rootInActiveWindow
            val pkg = root?.packageName?.toString().orEmpty()
            if (isInstagramPackage(pkg)) return
            val nodes = AccessibilityNodeFinder.collectVisibleNodes(root)
            if (AccessibilityNodeFinder.findAppChooserInstagram(nodes) != null) return
            delay(250L)
        }
    }

    private suspend fun waitForNextScreenOrTimeout(
        timeoutMs: Long,
        predicate: (List<ScreenNodeSnapshot>) -> Boolean
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        delay(250L)
        while (System.currentTimeMillis() < deadline && !isStopRequested) {
            while (isPaused && !isStopRequested) delay(120L)
            if (isStopRequested) return
            val nodes = AccessibilityNodeFinder.collectVisibleNodes(rootInActiveWindow)
            if (predicate(nodes)) return
            delay(250L)
        }
    }

    private suspend fun waitForTransition(baseMs: Long) {
        val jitter = Random.nextLong(150L, 450L)
        waitWithPauseSupport(baseMs + jitter)
    }

    private suspend fun humanDelay() {
        val min = currentConfig.minHumanDelayMs.coerceAtLeast(300L)
        val max = currentConfig.maxHumanDelayMs.coerceAtLeast(min + 150L)
        val chosen = Random.nextLong(min, max + 1)
        waitWithPauseSupport(chosen)
    }

    private suspend fun waitWithPauseSupport(durationMs: Long) {
        val step = 100L
        var remaining = durationMs
        while (remaining > 0 && !isStopRequested) {
            if (isPaused) {
                delay(120L)
                continue
            }
            val chunk = minOf(step, remaining)
            delay(chunk)
            remaining -= chunk
        }
    }

    private suspend fun tapSnapshot(snapshot: ScreenNodeSnapshot) {
        lastActionTimeMs = System.currentTimeMillis()
        // Dispatching a human gesture at the bounding box works reliably across Chrome WebViews and Instagram Lite
        val tapped = dispatchHumanTap(snapshot.tapX, snapshot.tapY)
        if (!tapped) {
            tryClickNodeOrParent(snapshot.node)
        }
    }

    private fun tryClickNodeOrParent(node: AccessibilityNodeInfo?): Boolean {
        var current = node
        var depth = 0
        while (current != null && depth < 5) {
            if (current.isClickable && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true
            }
            current = current.parent
            depth++
        }
        return false
    }

    private suspend fun dispatchHumanTap(rawX: Int, rawY: Int): Boolean {
        val dm = resources.displayMetrics
        val jitterPx = (3 * dm.density).toInt().coerceAtLeast(2)
        val x = (rawX + Random.nextInt(-jitterPx, jitterPx + 1)).coerceIn(12, dm.widthPixels - 12)
        val y = (rawY + Random.nextInt(-jitterPx, jitterPx + 1)).coerceIn(12, dm.heightPixels - 12)

        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val duration = Random.nextLong(60L, 105L)
        val stroke = GestureDescription.StrokeDescription(path, 0L, duration)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()

        return suspendCoroutine { cont ->
            val dispatched = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        cont.resume(false)
                    }
                },
                null
            )
            if (!dispatched) {
                cont.resume(false)
            }
        }
    }

    private suspend fun performGentleScrollDown(screenWidth: Int, screenHeight: Int) {
        val x = (screenWidth * 0.5f)
        val startY = (screenHeight * 0.70f)
        val endY = (screenHeight * 0.38f)
        val path = Path().apply {
            moveTo(x, startY)
            lineTo(x, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 420L))
            .build()
        suspendCoroutine<Unit> { cont ->
            val ok = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        cont.resume(Unit)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        cont.resume(Unit)
                    }
                },
                null
            )
            if (!ok) cont.resume(Unit)
        }
    }

    private fun isInstagramPackage(pkg: String): Boolean {
        return pkg == "com.instagram.lite" || pkg == "com.instagram.android"
    }

    private fun isBrowserPackage(pkg: String): Boolean {
        return pkg == "com.android.chrome" ||
            pkg == "com.chrome.beta" ||
            pkg == "com.chrome.dev" ||
            pkg == "com.sec.android.app.sbrowser" ||
            pkg == "com.huawei.browser"
    }
}
