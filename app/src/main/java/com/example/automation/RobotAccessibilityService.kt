package com.example.automation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.os.Build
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
                    performGlobalAction(GLOBAL_ACTION_BACK)
                }
                VoiceActionRequest.ScrollDown -> {
                    performGentleScrollDown(dm.widthPixels, dm.heightPixels)
                }
                VoiceActionRequest.OpenChrome -> {
                    launchChrome()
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
            }
            return
        }

        isPaused = false
        isStopRequested = false
        hasVisitedInstagramForCurrentTask = false
        expectedInstagramUsername = null
        instagramEnteredAtMs = 0L
        RobotStateStore.resetSessionCompleted()
        RobotStateStore.updateState(
            status = RobotRunStatus.RUNNING,
            step = WorkflowStep.IDLE,
            detail = "Démarrage — ${userName()}…"
        )
        RobotStateStore.addLog("Robot démarré (${userName()})")
        voiceEngine?.speak(
            text = "${userName()} a créé cette application, et elle n'est pas à vendre.",
            dedupWindowMs = 800L
        )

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
        instagramEnteredAtMs = 0L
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

    private suspend fun waitForOpeningNoticeIfEnabled() {
        if (!currentConfig.voiceEnabled) return
        // Give TTS time to start & speak the creator / non-commercial notice before clicking anything
        waitWithPauseSupport(450L)
        val deadline = System.currentTimeMillis() + 2800L
        while (System.currentTimeMillis() < deadline && !isStopRequested) {
            if (isPaused) {
                delay(120L)
                continue
            }
            if (voiceEngine?.isSpeaking() != true) break
            delay(150L)
        }
    }

    private suspend fun runWorkflowLoop() {
        waitForOpeningNoticeIfEnabled()
        if (isStopRequested) return

        val initialPkg = activeRootOrBestWindow()?.packageName?.toString().orEmpty()
        if (initialPkg == packageName || initialPkg.isEmpty()) {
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
        var lastChromeActionKey = ""
        var sameChromeActionAttempts = 0
        var countedNextTaskScreen = false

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

            val root = activeRootOrBestWindow()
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
                lastChromeActionKey = ""
                sameChromeActionAttempts = 0
                countedNextTaskScreen = false
                if (instagramEnteredAtMs == 0L) {
                    instagramEnteredAtMs = System.currentTimeMillis()
                }
                val handled = handleInstagramScreen(nodes, screenWidth, screenHeight)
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
                        RobotStateStore.addLog(
                            expectedInstagramUsername?.let { "Attente profil @$it…" }
                                ?: "Chargement profil Instagram Lite…"
                        )
                        lastLoggedWaitingMsg = "ig_wait"
                    }

                    if (elapsedSec >= currentConfig.loadingTimeoutSeconds) {
                        waitingSinceMs = 0L
                        if (AccessibilityNodeFinder.isInstagramProfileUnavailable(nodes)) {
                            handleBrokenInstagramProfile()
                        } else {
                            // Never leave Instagram Lite back to pr.social when target hasn't been followed!
                            isPaused = true
                            val targetTag = expectedInstagramUsername?.let { "@$it" } ?: "Suivre"
                            RobotStateStore.updateState(
                                status = RobotRunStatus.PAUSED,
                                step = WorkflowStep.WAIT_AND_SUIVRE,
                                detail = "Tsy mbola voakitika ($targetTag) — mijanona eo aloha"
                            )
                            RobotStateStore.addLog("Pause: $targetTag tsy mbola voakitika", isError = true)
                        }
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
                    expectedInstagramUsername = null

                    val retryWithDomClick = lastChromeActionKey == "next_task" && sameChromeActionAttempts >= 1
                    if (lastChromeActionKey != "next_task") {
                        lastChromeActionKey = "next_task"
                        sameChromeActionAttempts = 0
                    }
                    sameChromeActionAttempts++

                    val spotsTaken = AccessibilityNodeFinder.isAllSpotsTaken(nodes)
                    if (spotsTaken) {
                        RobotStateStore.updateState(
                            status = RobotRunStatus.RUNNING,
                            step = WorkflowStep.TAP_NEXT_TASK,
                            detail = "Places déjà prises → Tâche suivante"
                        )
                        if (!retryWithDomClick) {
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
                        if (!retryWithDomClick) {
                            RobotStateStore.addLog("Tâche #$totalNow validée — clic Tâche suivante")
                        }
                    }

                    humanDelay()
                    if (isStopRequested || isPaused) continue
                    val freshNextBtn = AccessibilityNodeFinder.findNextTaskButton(
                        AccessibilityNodeFinder.collectVisibleNodes(activeRootOrBestWindow())
                    ) ?: nextTaskBtn
                    if (retryWithDomClick) {
                        RobotStateStore.addLog("Chrome: nouvel essai clic Tâche suivante")
                    }
                    tapSnapshot(freshNextBtn, preferNodeClickFirst = retryWithDomClick)
                    waitForTransition(950L)
                    continue
                }

                // Priority B: "Vérifier mon abonnement" AFTER returning from Instagram (Screenshot 5)
                val verifyBtn = AccessibilityNodeFinder.findVerifySubscriptionButton(nodes)
                if (verifyBtn != null && hasVisitedInstagramForCurrentTask) {
                    waitingSinceMs = 0L
                    lastLoggedWaitingMsg = ""
                    scrollAttemptsOnTaskList = 0
                    countedNextTaskScreen = false

                    val retryWithDomClick = lastChromeActionKey == "verify" && sameChromeActionAttempts >= 1
                    if (lastChromeActionKey != "verify") {
                        lastChromeActionKey = "verify"
                        sameChromeActionAttempts = 0
                    }
                    sameChromeActionAttempts++

                    RobotStateStore.updateState(
                        status = RobotRunStatus.RUNNING,
                        step = WorkflowStep.TAP_VERIFIER,
                        detail = if (retryWithDomClick) "Nouvel essai : Vérifier" else "Clic : Vérifier mon abonnement"
                    )
                    RobotStateStore.addLog(
                        if (retryWithDomClick) "Chrome: nouvel essai Vérifier mon abonnement"
                        else "Clic sur Vérifier mon abonnement"
                    )

                    humanDelay()
                    if (isStopRequested || isPaused) continue
                    val freshVerifyBtn = AccessibilityNodeFinder.findVerifySubscriptionButton(
                        AccessibilityNodeFinder.collectVisibleNodes(activeRootOrBestWindow())
                    ) ?: verifyBtn
                    tapSnapshot(freshVerifyBtn, preferNodeClickFirst = retryWithDomClick)

                    // Wait for pr.social server verification loading (retry quickly with DOM click if button stayed untouched)
                    RobotStateStore.updateState(
                        status = RobotRunStatus.WAITING_LOADING,
                        step = WorkflowStep.TAP_VERIFIER,
                        detail = "Attente vérification serveur pr.social…"
                    )
                    val verifyStart = System.currentTimeMillis()
                    waitForNextScreenOrTimeout(timeoutMs = currentConfig.loadingTimeoutSeconds * 1000L) { nextNodes ->
                        val progressed = AccessibilityNodeFinder.findNextTaskButton(nextNodes) != null ||
                            AccessibilityNodeFinder.findStartTaskButton(nextNodes) != null ||
                            AccessibilityNodeFinder.findInstagramTaskRow(nextNodes, screenHeight) != null ||
                            AccessibilityNodeFinder.isAllSpotsTaken(nextNodes)
                        val stalledUntouched = !retryWithDomClick &&
                            (System.currentTimeMillis() - verifyStart) >= 3500L &&
                            AccessibilityNodeFinder.findVerifySubscriptionButton(nextNodes) != null
                        progressed || stalledUntouched
                    }
                    val postVerifyNodes = AccessibilityNodeFinder.collectVisibleNodes(activeRootOrBestWindow())
                    val stillSameVerifyBtn = AccessibilityNodeFinder.findVerifySubscriptionButton(postVerifyNodes) != null &&
                        AccessibilityNodeFinder.findNextTaskButton(postVerifyNodes) == null &&
                        !AccessibilityNodeFinder.isAllSpotsTaken(postVerifyNodes)
                    if (!stillSameVerifyBtn || sameChromeActionAttempts >= 3) {
                        hasVisitedInstagramForCurrentTask = false
                        expectedInstagramUsername = null
                    }
                    continue
                }

                // Priority C: "www.instagram...." link BEFORE visiting Instagram (Screenshot 3)
                val igLink = AccessibilityNodeFinder.findInstagramLinkNode(nodes)
                if (igLink != null && !hasVisitedInstagramForCurrentTask) {
                    waitingSinceMs = 0L
                    lastLoggedWaitingMsg = ""
                    scrollAttemptsOnTaskList = 0
                    countedNextTaskScreen = false
                    expectedInstagramUsername = AccessibilityNodeFinder.extractModalTargetUsername(nodes, screenHeight)
                        ?: expectedInstagramUsername

                    val retryWithDomClick = lastChromeActionKey == "ig_link" && sameChromeActionAttempts >= 1
                    if (lastChromeActionKey != "ig_link") {
                        lastChromeActionKey = "ig_link"
                        sameChromeActionAttempts = 0
                    }
                    sameChromeActionAttempts++

                    RobotStateStore.updateState(
                        status = RobotRunStatus.RUNNING,
                        step = WorkflowStep.OPEN_INSTAGRAM,
                        detail = expectedInstagramUsername?.let { "Ouverture @$it…" }
                            ?: "Ouverture du lien www.instagram…"
                    )
                    RobotStateStore.addLog(
                        if (retryWithDomClick) {
                            "Chrome: nouvel essai www.instagram"
                        } else {
                            expectedInstagramUsername?.let { "Clic sur www.instagram (@$it)" }
                                ?: "Clic sur www.instagram"
                        }
                    )

                    humanDelay()
                    if (isStopRequested || isPaused) continue
                    val freshIgLink = AccessibilityNodeFinder.findInstagramLinkNode(
                        AccessibilityNodeFinder.collectVisibleNodes(activeRootOrBestWindow())
                    ) ?: igLink
                    val (tapX, tapY) = AccessibilityNodeFinder.safeInstagramLinkTapPoint(freshIgLink, screenWidth)
                    instagramEnteredAtMs = 0L
                    tapAtPointOrNode(
                        rawX = tapX,
                        rawY = tapY,
                        node = freshIgLink.node,
                        bounds = freshIgLink.bounds,
                        preferNodeClickFirst = retryWithDomClick
                    )

                    // Wait for Instagram Lite to open
                    RobotStateStore.updateState(
                        status = RobotRunStatus.WAITING_LOADING,
                        step = WorkflowStep.WAIT_AND_SUIVRE,
                        detail = "Attente ouverture Instagram Lite…"
                    )
                    waitForPackageOrChooser(timeoutMs = if (retryWithDomClick) 11_000L else 4_800L)
                    continue
                }

                // Priority D: "Commencer • $0.002" (Screenshot 2)
                val startBtn = AccessibilityNodeFinder.findStartTaskButton(nodes)
                if (startBtn != null) {
                    waitingSinceMs = 0L
                    lastLoggedWaitingMsg = ""
                    scrollAttemptsOnTaskList = 0
                    countedNextTaskScreen = false
                    hasVisitedInstagramForCurrentTask = false
                    expectedInstagramUsername = AccessibilityNodeFinder.extractModalTargetUsername(nodes, screenHeight)

                    val retryWithDomClick = lastChromeActionKey == "commencer" && sameChromeActionAttempts >= 1
                    if (lastChromeActionKey != "commencer") {
                        lastChromeActionKey = "commencer"
                        sameChromeActionAttempts = 0
                    }
                    sameChromeActionAttempts++

                    RobotStateStore.updateState(
                        status = RobotRunStatus.RUNNING,
                        step = WorkflowStep.TAP_COMMENCER,
                        detail = if (retryWithDomClick) "Nouvel essai : Commencer" else "Clic : Commencer la tâche"
                    )
                    RobotStateStore.addLog(
                        if (retryWithDomClick) "Chrome: nouvel essai Commencer"
                        else "Clic sur Commencer"
                    )

                    humanDelay()
                    if (isStopRequested || isPaused) continue
                    val freshStartBtn = AccessibilityNodeFinder.findStartTaskButton(
                        AccessibilityNodeFinder.collectVisibleNodes(activeRootOrBestWindow())
                    ) ?: startBtn
                    tapSnapshot(freshStartBtn, preferNodeClickFirst = retryWithDomClick)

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
                        val stalledSameButton = !retryWithDomClick &&
                            (System.currentTimeMillis() - waitStarted) >= 2200L &&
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
                    countedNextTaskScreen = false
                    hasVisitedInstagramForCurrentTask = false
                    expectedInstagramUsername = null

                    val retryWithDomClick = lastChromeActionKey == "task_row" && sameChromeActionAttempts >= 1
                    if (lastChromeActionKey != "task_row") {
                        lastChromeActionKey = "task_row"
                        sameChromeActionAttempts = 0
                    }
                    sameChromeActionAttempts++

                    RobotStateStore.updateState(
                        status = RobotRunStatus.RUNNING,
                        step = WorkflowStep.SELECT_TASK,
                        detail = if (retryWithDomClick) "Nouvel essai : tâche Instagram" else "Sélection : Abonnement sur Instagram"
                    )
                    RobotStateStore.addLog(
                        if (retryWithDomClick) "Chrome: nouvel essai Abonnement sur Instagram"
                        else "Clic sur Abonnement sur Instagram"
                    )

                    humanDelay()
                    if (isStopRequested || isPaused) continue
                    val freshTaskRow = AccessibilityNodeFinder.findInstagramTaskRow(
                        AccessibilityNodeFinder.collectVisibleNodes(activeRootOrBestWindow()),
                        screenHeight
                    ) ?: taskRow
                    tapSnapshot(freshTaskRow, preferNodeClickFirst = retryWithDomClick)

                    // Wait for bottom sheet modal ("Commencer", "www.instagram" or "Tâche suivante") to appear
                    RobotStateStore.updateState(
                        status = RobotRunStatus.WAITING_LOADING,
                        step = WorkflowStep.TAP_COMMENCER,
                        detail = "Attente ouverture fenêtre tâche…"
                    )
                    waitForNextScreenOrTimeout(timeoutMs = if (retryWithDomClick) 4500L else 2400L) { nextNodes ->
                        AccessibilityNodeFinder.findStartTaskButton(nextNodes) != null ||
                            AccessibilityNodeFinder.findInstagramLinkNode(nextNodes) != null ||
                            AccessibilityNodeFinder.findNextTaskButton(nextNodes) != null ||
                            AccessibilityNodeFinder.findVerifySubscriptionButton(nextNodes) != null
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
                if (lastLoggedWaitingMsg != "chrome_wait" && elapsedSec >= 2) {
                    RobotStateStore.addLog("Chrome: recherche tâche (${nodes.size} nœuds)")
                    lastLoggedWaitingMsg = "chrome_wait"
                }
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

        val profileSettled = targetMatches || timeInIgMs >= 2500L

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

            humanDelay()
            if (isStopRequested || isPaused) return true

            val freshFollowBtn = AccessibilityNodeFinder.findInstagramFollowButton(
                AccessibilityNodeFinder.collectVisibleNodes(activeRootOrBestWindow()),
                screenWidth,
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
                if (!tryClickNodeOrParent(stillShowingSuivre.node)) {
                    dispatchHumanTap(stillShowingSuivre.tapX, stillShowingSuivre.tapY)
                }
                waitWithPauseSupport(1500L)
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
                // Stay right on Instagram Lite and pause rather than leaving without following!
                isPaused = true
                RobotStateStore.updateState(
                    status = RobotRunStatus.PAUSED,
                    step = WorkflowStep.WAIT_AND_SUIVRE,
                    detail = "Tsy mbola voakitika ny Suivre — mijanona eo aloha"
                )
                RobotStateStore.addLog("Suivre mbola hita — mijanona eo amin'ny Instagram", isError = true)
                return true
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
                (targetUsername == null && timeInIgMs >= 4200L)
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
                waitWithPauseSupport(1100L)
                val currentPkg = activeRootOrBestWindow()?.packageName?.toString().orEmpty()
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

        val recentsNodes = AccessibilityNodeFinder.collectVisibleNodes(activeRootOrBestWindow())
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
            val root = activeRootOrBestWindow()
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
            val nodes = AccessibilityNodeFinder.collectVisibleNodes(activeRootOrBestWindow())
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

    private suspend fun tapSnapshot(
        snapshot: ScreenNodeSnapshot,
        preferNodeClickFirst: Boolean = false
    ) {
        tapAtPointOrNode(
            rawX = snapshot.tapX,
            rawY = snapshot.tapY,
            node = snapshot.node,
            bounds = snapshot.bounds,
            preferNodeClickFirst = preferNodeClickFirst
        )
    }

    private suspend fun tapAtPointOrNode(
        rawX: Int,
        rawY: Int,
        node: AccessibilityNodeInfo?,
        bounds: android.graphics.Rect? = null,
        preferNodeClickFirst: Boolean = false
    ) {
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

        if (coveredByOverlay || preferNodeClickFirst) {
            if (tryClickNodeOrParent(node)) {
                return
            }
        }

        if (coveredByOverlay && paddedOverlay != null && bounds != null) {
            val altPoint = findUnoccludedPoint(bounds, paddedOverlay)
            if (altPoint != null && dispatchHumanTap(altPoint.first, altPoint.second)) {
                return
            }
        }

        if (coveredByOverlay) {
            // Avoid tapping directly onto ClickBot's own floating overlay
            return
        }

        val tapped = dispatchHumanTap(rawX, rawY)
        if (!tapped) {
            tryClickNodeOrParent(node)
        }
    }

    private fun findUnoccludedPoint(
        bounds: android.graphics.Rect,
        overlay: android.graphics.Rect
    ): Pair<Int, Int>? {
        val w = bounds.width()
        val h = bounds.height()
        val candidates = listOf(
            bounds.left + (w * 0.15f).toInt() to bounds.centerY(),
            bounds.right - (w * 0.15f).toInt() to bounds.centerY(),
            bounds.left + (w * 0.25f).toInt() to bounds.centerY(),
            bounds.right - (w * 0.25f).toInt() to bounds.centerY(),
            bounds.centerX() to bounds.top + (h * 0.20f).toInt(),
            bounds.centerX() to bounds.bottom - (h * 0.20f).toInt(),
            bounds.left + (w * 0.12f).toInt() to bounds.top + (h * 0.25f).toInt(),
            bounds.right - (w * 0.12f).toInt() to bounds.bottom - (h * 0.25f).toInt()
        )
        return candidates.firstOrNull { (x, y) ->
            bounds.contains(x, y) && !overlay.contains(x, y)
        }
    }

    private fun tryClickNodeOrParent(node: AccessibilityNodeInfo?): Boolean {
        var current = node
        var depth = 0
        val maxReasonableHeight = (resources.displayMetrics.heightPixels * 0.45f).toInt()
        val rect = android.graphics.Rect()
        while (current != null && depth < 10) {
            current.getBoundsInScreen(rect)
            val reasonableSize = depth == 0 || rect.height() <= maxReasonableHeight
            val hasClickAction = current.actionList.any {
                it.id == AccessibilityNodeInfo.ACTION_CLICK
            }
            if (reasonableSize && (current.isClickable || hasClickAction)) {
                if (current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true
                }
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
        val duration = Random.nextLong(85L, 135L)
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

    private fun activeRootOrBestWindow(): AccessibilityNodeInfo? {
        val active = rootInActiveWindow
        if (active != null && active.packageName?.toString() != packageName) {
            return active
        }
        val appRoot = runCatching {
            val candidates = windows.orEmpty().filter { win ->
                val winPkg = win.root?.packageName?.toString().orEmpty()
                win.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                    winPkg.isNotEmpty() &&
                    winPkg != packageName
            }
            (candidates.firstOrNull { it.isActive || it.isFocused } ?: candidates.firstOrNull())?.root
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
