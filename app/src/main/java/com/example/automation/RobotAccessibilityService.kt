package com.example.automation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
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
    private var workerJob: Job? = null

    @Volatile
    private var isRunning: Boolean = false
    @Volatile
    private var isPaused: Boolean = false

    private var hasVisitedInstagramForCurrentTask: Boolean = false
    private var expectedInstagramUsername: String? = null
    private var currentTaskKind: InstagramTaskKind = InstagramTaskKind.FOLLOW
    private var instagramEnteredAtMs: Long = 0L
    private var returnedToChromeAtMs: Long = 0L
    private var hasWaitedPostFollowVerifyDelay: Boolean = false

    private var waitingSinceMs: Long = 0L
    private var lastLoggedWaitingMsg: String = ""
    private var scrollAttemptsOnTaskList: Int = 0
    private var refreshAttemptsOnTaskList: Int = 0
    private var soldeTachesCycleCount: Int = 0
    private var lastActionKey: String = ""
    private var sameActionAttempts: Int = 0
    private var countedNextTaskScreen: Boolean = false

    private var prSocialTabCountBeforeLink: Int = 1
    private var protectionPauseUntilMs: Long = 0L
    private var nextEligibleStepAtMs: Long = 0L
    private var consecutiveFailedTaps: Int = 0
    private var lastPauseDisplaySec: Long = -1L
    private var currentWindowBounds: Rect? = null
    private var igProfileConfirmed: Boolean = false
    private var igScrollAttempts: Int = 0
    private var verifyStartedAtMs: Long = 0L
    private var lastVerifyTapAtMs: Long = 0L

    @Volatile
    private var lastCreatorVoiceSpokenAtMs = 0L
    @Volatile
    private var lastOpenedIgLinkAtMs: Long = 0L

    private fun userName(): String = currentConfig.userDisplayName.ifBlank { "R'Nirina Marcel" }

    companion object {
        private const val CREATOR_VOICE_REPEAT_INTERVAL_MS = 180_000L
        private const val ACCOUNT_PROTECTION_EXTRA_SECONDS = 60L
        private const val ACCOUNT_PROTECTION_FALLBACK_SECONDS = 120L
        private const val VERIFY_MAX_WAIT_MS = 120_000L
        private const val VERIFY_RETRY_INTERVAL_MS = 6_000L
    }

    private fun resetProgress() {
        hasVisitedInstagramForCurrentTask = false
        expectedInstagramUsername = null
        currentTaskKind = InstagramTaskKind.FOLLOW
        instagramEnteredAtMs = 0L
        returnedToChromeAtMs = 0L
        hasWaitedPostFollowVerifyDelay = false
        waitingSinceMs = 0L
        lastLoggedWaitingMsg = ""
        scrollAttemptsOnTaskList = 0
        refreshAttemptsOnTaskList = 0
        soldeTachesCycleCount = 0
        lastActionKey = ""
        sameActionAttempts = 0
        countedNextTaskScreen = false
        prSocialTabCountBeforeLink = 1
        protectionPauseUntilMs = 0L
        nextEligibleStepAtMs = 0L
        consecutiveFailedTaps = 0
        lastPauseDisplaySec = -1L
        currentWindowBounds = null
        igProfileConfirmed = false
        igScrollAttempts = 0
        verifyStartedAtMs = 0L
        lastVerifyTapAtMs = 0L
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        preferencesRepository = RobotPreferencesRepository(applicationContext)
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        overlayManager = FloatingOverlayManager(context = this, windowManager = wm)
        voiceEngine = RobotVoiceEngine(applicationContext)

        RobotStateStore.setServiceConnected(true)
        RobotStateStore.addLog("Service connecté — PR.social Firefox + App Instagram prêt")

        serviceScope.launch {
            preferencesRepository.configFlow.collect { config ->
                currentConfig = config
                voiceEngine?.isVoiceEnabled = config.voiceEnabled
                overlayManager?.setVisible(config.showFloatingOverlay)
                updateKeepScreenOn()
            }
        }

        serviceScope.launch {
            RobotStateStore.runStatus.collect { status ->
                overlayManager?.renderState(
                    status = status,
                    detail = RobotStateStore.statusDetail.value,
                    completed = RobotStateStore.sessionCompletedCount.value
                )
                updateKeepScreenOn()
            }
        }

        serviceScope.launch {
            RobotStateStore.statusDetail.collect { detail ->
                overlayManager?.renderState(
                    status = RobotStateStore.runStatus.value,
                    detail = detail,
                    completed = RobotStateStore.sessionCompletedCount.value
                )
            }
        }

        serviceScope.launch {
            RobotStateStore.sessionCompletedCount.collect { count ->
                overlayManager?.renderState(
                    status = RobotStateStore.runStatus.value,
                    detail = RobotStateStore.statusDetail.value,
                    completed = count
                )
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

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() {
        stopRobot("Service interrompu par le système", speakStop = false)
    }

    override fun onDestroy() {
        stopRobot("Service arrêté", speakStop = false)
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
            RobotCommand.StartOrResume -> startOrResumeRobot()
            RobotCommand.Pause -> pauseRobot()
            RobotCommand.Stop -> stopRobot("Arrêté par l'utilisateur", speakStop = true)
            RobotCommand.ShowOverlay -> overlayManager?.show()
            RobotCommand.HideOverlay -> overlayManager?.remove()
        }
    }

    private fun startOrResumeRobot() {
        if (isRunning && !isPaused) return

        if (isRunning && isPaused) {
            isPaused = false
            nextEligibleStepAtMs = 0L
            RobotStateStore.updateState(
                status = RobotRunStatus.RUNNING,
                detail = "Reprise…"
            )
            RobotStateStore.addLog("Firefox: reprise (App Instagram)")
            speakCreatorNotice(force = false)
            updateKeepScreenOn()
            ensureWorkerRunning()
            return
        }

        resetProgress()
        isRunning = true
        isPaused = false
        RobotStateStore.resetSessionCompleted()
        RobotStateStore.updateState(
            status = RobotRunStatus.RUNNING,
            step = WorkflowStep.IDLE,
            detail = "Démarrage (Firefox + App IG)…"
        )
        RobotStateStore.addLog("PR.social Firefox démarré (App Instagram)")
        speakCreatorNotice(force = true)

        if (findChromeWindow() == null && findInstagramAppWindow() == null) {
            launchChrome()
            nextEligibleStepAtMs = System.currentTimeMillis() + 900L
        }

        updateKeepScreenOn()
        ensureWorkerRunning()
    }

    private fun pauseRobot() {
        if (!isRunning) return
        isPaused = true
        RobotStateStore.updateState(
            status = RobotRunStatus.PAUSED,
            detail = "En pause — ▶ Reprendre"
        )
        RobotStateStore.addLog("Firefox: en pause")
        updateKeepScreenOn()
    }

    private fun stopRobot(reason: String, speakStop: Boolean) {
        isRunning = false
        isPaused = false
        resetProgress()
        if (speakStop) {
            voiceEngine?.stopSpeaking()
        }
        workerJob?.cancel()
        workerJob = null
        RobotStateStore.updateState(
            status = RobotRunStatus.IDLE,
            step = WorkflowStep.IDLE,
            detail = reason
        )
        RobotStateStore.addLog(reason)
        updateKeepScreenOn()
    }

    private fun updateKeepScreenOn() {
        overlayManager?.setKeepScreenOn(isRunning && !isPaused)
    }

    private fun ensureWorkerRunning() {
        if (workerJob?.isActive == true) return
        workerJob = serviceScope.launch {
            try {
                runWorkerLoop()
            } catch (_: CancellationException) {
                // Normal stop
            } catch (e: Exception) {
                RobotStateStore.addLog("Erreur moteur: ${e.message}", isError = true)
            }
        }
    }

    private suspend fun runWorkerLoop() {
        while (isRunning) {
            if (isPaused) {
                delay(120L)
                continue
            }

            speakCreatorNotice(force = false)

            val now = System.currentTimeMillis()
            if (nextEligibleStepAtMs > now) {
                delay(minOf(90L, (nextEligibleStepAtMs - now).coerceAtLeast(35L)))
                continue
            }

            try {
                stepRobot()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                RobotStateStore.addLog(
                    "Olana kely (${e.message ?: "node"}) — mitohy",
                    isError = true
                )
                nextEligibleStepAtMs = System.currentTimeMillis() + 260L
            }
            delay(55L)
        }
    }

    private suspend fun stepRobot() {
        val maxTasks = currentConfig.maxTasksPerRun
        val completed = RobotStateStore.sessionCompletedCount.value
        if (maxTasks > 0 && completed >= maxTasks) {
            stopRobot("Terminé : $maxTasks tâches effectuées", speakStop = true)
            return
        }

        // Check account protection pause countdown first
        if (protectionPauseUntilMs > 0L) {
            val remainingMs = protectionPauseUntilMs - System.currentTimeMillis()
            if (remainingMs > 0L) {
                val remainingSec = (remainingMs + 999L) / 1000L
                if (remainingSec != lastPauseDisplaySec) {
                    lastPauseDisplaySec = remainingSec
                    RobotStateStore.updateState(
                        status = RobotRunStatus.WAITING_LOADING,
                        step = WorkflowStep.IDLE,
                        detail = "Pause compte — ${formatCooldownDuration(remainingSec)}"
                    )
                }
                nextEligibleStepAtMs = System.currentTimeMillis() + 900L
                return
            }

            val pm = getSystemService(POWER_SERVICE) as? PowerManager
            val km = getSystemService(KEYGUARD_SERVICE) as? KeyguardManager
            val screenOffOrLocked = (pm != null && !pm.isInteractive) || (km != null && km.isKeyguardLocked)
            if (screenOffOrLocked) {
                RobotStateStore.updateState(
                    status = RobotRunStatus.WAITING_LOADING,
                    detail = "Pause tapitra — sokafy ny écran"
                )
                nextEligibleStepAtMs = System.currentTimeMillis() + 600L
                return
            }

            protectionPauseUntilMs = 0L
            lastPauseDisplaySec = -1L
            RobotStateStore.addLog("Tapitra ny pause (+60s) — manavao pejy")
            findChromeWindow()?.let { (root, wb) ->
                val (rw, rh) = getRealScreenSize()
                val dm = resources.displayMetrics
                val nodes = collectSmartNodes(root, rw, rh, wb)
                val soldeAfter = AccessibilityNodeFinder.findPrSocialBottomTab(nodes, "solde", rh, rw, wb)
                val tachesAfter = AccessibilityNodeFinder.findPrSocialBottomTab(nodes, "taches", rh, rw, wb)
                if (soldeAfter != null || tachesAfter != null) {
                    refreshViaSoldeAndTaches(rw, rh, dm.density, soldeAfter, tachesAfter, false, wb)
                } else {
                    refreshPrSocial(nodes, rw, rh, false, wb)
                }
            }
            return
        }

        val (realW, realH) = getRealScreenSize()
        val dm = resources.displayMetrics

        // 0. Android "Ouvrir avec" chooser — pick Instagram Lite first, then Instagram
        val chooserPair = findActiveChooserWindow()
        if (chooserPair != null) {
            val (cRoot, cBounds) = chooserPair
            val chooserNodes = AccessibilityNodeFinder.collectVisibleNodes(cRoot)
            val chooserTarget = AccessibilityNodeFinder.findAppChooserInstagram(chooserNodes)
            if (chooserTarget != null) {
                RobotStateStore.updateState(
                    status = RobotRunStatus.RUNNING,
                    step = WorkflowStep.OPEN_INSTAGRAM,
                    detail = "Ouverture ${chooserTarget.combinedLabel.ifBlank { "App Instagram" }}…"
                )
                RobotStateStore.addLog("Misafidy ${chooserTarget.combinedLabel.ifBlank { "App Instagram" }}")
                tapSnapshot(chooserTarget, enforceWindowBounds = false)
                lastOpenedIgLinkAtMs = 0L
                nextEligibleStepAtMs = System.currentTimeMillis() + 650L
                return
            }
            if (cBounds.isEmpty) return
        }

        // 0B. Handle native Instagram App (Instagram Lite / Instagram) when open
        val igAppPair = findInstagramAppWindow()
        val chromePairQuick = findChromeWindow()
        val igAppForeground = isInstagramAppForeground()
        if (igAppPair != null) {
            val justOpenedLink = System.currentTimeMillis() - lastOpenedIgLinkAtMs <= 20_000L
            val shouldAutomateIgApp = !hasVisitedInstagramForCurrentTask && (
                igAppForeground ||
                    chromePairQuick == null ||
                    instagramEnteredAtMs > 0L ||
                    justOpenedLink
                )
            if (shouldAutomateIgApp) {
                val (igRoot, igBounds) = igAppPair
                currentWindowBounds = Rect(igBounds)
                val igNodes = collectSmartNodes(igRoot, realW, realH, igBounds)
                scrollAttemptsOnTaskList = 0
                refreshAttemptsOnTaskList = 0
                lastActionKey = ""
                sameActionAttempts = 0
                countedNextTaskScreen = false
                if (instagramEnteredAtMs == 0L) {
                    instagramEnteredAtMs = System.currentTimeMillis()
                }

                val isLikeMode = currentTaskKind == InstagramTaskKind.LIKE ||
                    (expectedInstagramUsername == null &&
                        AccessibilityNodeFinder.isInstagramReelsOrPostScreen(igNodes, realW, realH, igBounds))
                val handled = if (isLikeMode) {
                    currentTaskKind = InstagramTaskKind.LIKE
                    handleInstagramLikeScreen(igRoot, igNodes, realW, realH, dm.density, igBounds, fromInstagramApp = true)
                } else {
                    handleInstagramFollowScreen(igRoot, igNodes, realW, realH, dm.density, igBounds, fromInstagramApp = true)
                }

                if (handled) {
                    waitingSinceMs = 0L
                    lastLoggedWaitingMsg = ""
                } else {
                    if (waitingSinceMs == 0L) waitingSinceMs = System.currentTimeMillis()
                    val elapsedSec = (System.currentTimeMillis() - waitingSinceMs) / 1000L
                    RobotStateStore.updateState(
                        status = RobotRunStatus.WAITING_LOADING,
                        step = WorkflowStep.WAIT_AND_SUIVRE,
                        detail = "App IG chargement (${elapsedSec}s)…"
                    )
                    if (AccessibilityNodeFinder.isInstagramProfileUnavailable(igNodes)) {
                        waitingSinceMs = 0L
                        handleBrokenInstagramProfile(realW, realH, igBounds, fromInstagramApp = true)
                    } else {
                        nextEligibleStepAtMs = System.currentTimeMillis() + 200L
                    }
                }
                return
            } else if (hasVisitedInstagramForCurrentTask && chromePairQuick == null) {
                returnToChromeFromInstagramApp()
                return
            }
        }

        // 1. Locate Firefox window
        val windowPair = chromePairQuick
        if (windowPair == null) {
            val pm = getSystemService(POWER_SERVICE) as? PowerManager
            val km = getSystemService(KEYGUARD_SERVICE) as? KeyguardManager
            val screenLocked = (pm != null && !pm.isInteractive) || (km != null && km.isKeyguardLocked)
            if (waitingSinceMs == 0L) waitingSinceMs = System.currentTimeMillis()
            val elapsedSec = (System.currentTimeMillis() - waitingSinceMs) / 1000L

            RobotStateStore.updateState(
                status = RobotRunStatus.WAITING_LOADING,
                detail = if (screenLocked) "Écran mikatona" else "Firefox tsy hita — sokafy (${elapsedSec}s)"
            )
            if (!screenLocked && elapsedSec >= 4L) {
                RobotStateStore.addLog("Firefox: fanokafana indray")
                launchChrome()
                waitingSinceMs = System.currentTimeMillis()
            }
            nextEligibleStepAtMs = System.currentTimeMillis() + 500L
            return
        }

        val (root, winBounds) = windowPair
        currentWindowBounds = Rect(winBounds)
        val nodes = collectSmartNodes(root, realW, realH, winBounds)

        // 2. If Firefox tab tray is open, close Instagram Web tab or pick pr.social tab
        if (AccessibilityNodeFinder.isBrowserTabTrayOpen(nodes)) {
            waitingSinceMs = 0L
            val closeIgBtn = AccessibilityNodeFinder.findBrowserCloseInstagramTabInTray(nodes, realH, winBounds)
            val prTab = AccessibilityNodeFinder.findBrowserPrSocialTabInTray(nodes)
            when {
                closeIgBtn != null -> {
                    RobotStateStore.addLog("Firefox: fanidiana onglet Instagram")
                    tapSnapshot(closeIgBtn, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
                }
                prTab != null -> {
                    RobotStateStore.addLog("Firefox: miverina onglet pr.social")
                    tapSnapshot(prTab, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
                }
                else -> {
                    performSafeBack(nodes, realW, realH, winBounds)
                }
            }
            nextEligibleStepAtMs = System.currentTimeMillis() + 340L
            return
        }

        // 3. Fallback: if Firefox opened an Instagram Web tab instead of the APK
        if (AccessibilityNodeFinder.isBrowserOnInstagramWebPage(nodes, realH, winBounds)) {
            scrollAttemptsOnTaskList = 0
            refreshAttemptsOnTaskList = 0
            lastActionKey = ""
            sameActionAttempts = 0
            countedNextTaskScreen = false
            if (instagramEnteredAtMs == 0L) {
                instagramEnteredAtMs = System.currentTimeMillis()
            }

            val dismissBtn = AccessibilityNodeFinder.findInstagramWebDismissPopupButton(nodes, realH, winBounds)
            if (dismissBtn != null) {
                RobotStateStore.addLog("IG Web: manidy popup")
                tapSnapshot(dismissBtn, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
                nextEligibleStepAtMs = System.currentTimeMillis() + 260L
                return
            }

            val isLikeMode = currentTaskKind == InstagramTaskKind.LIKE ||
                (expectedInstagramUsername == null &&
                    AccessibilityNodeFinder.isInstagramReelsOrPostScreen(nodes, realW, realH, winBounds))
            val handled = if (isLikeMode) {
                currentTaskKind = InstagramTaskKind.LIKE
                handleInstagramLikeScreen(root, nodes, realW, realH, dm.density, winBounds, fromInstagramApp = false)
            } else {
                handleInstagramFollowScreen(root, nodes, realW, realH, dm.density, winBounds, fromInstagramApp = false)
            }

            if (handled) {
                waitingSinceMs = 0L
                lastLoggedWaitingMsg = ""
            } else {
                if (waitingSinceMs == 0L) waitingSinceMs = System.currentTimeMillis()
                val elapsedSec = (System.currentTimeMillis() - waitingSinceMs) / 1000L
                RobotStateStore.updateState(
                    status = RobotRunStatus.WAITING_LOADING,
                    step = WorkflowStep.WAIT_AND_SUIVRE,
                    detail = "IG Web chargement (${elapsedSec}s)…"
                )
                if (AccessibilityNodeFinder.isInstagramProfileUnavailable(nodes)) {
                    waitingSinceMs = 0L
                    handleBrokenInstagramProfile(realW, realH, winBounds, fromInstagramApp = false)
                } else {
                    nextEligibleStepAtMs = System.currentTimeMillis() + 180L
                }
            }
            return
        } else {
            instagramEnteredAtMs = 0L
            igProfileConfirmed = false
            igScrollAttempts = 0
            val tabBtn = AccessibilityNodeFinder.findBrowserTabSwitcherButton(nodes, realW, realH, winBounds)
            val parsedCount = AccessibilityNodeFinder.parseBrowserTabCount(tabBtn)
            if (parsedCount != null && parsedCount > 0) {
                prSocialTabCountBeforeLink = parsedCount
            }
        }

        // 4. On pr.social inside Firefox (mobile OR desktop "version ordinateur")
        if (!AccessibilityNodeFinder.isOnPrSocialPage(nodes)) {
            if (waitingSinceMs == 0L) waitingSinceMs = System.currentTimeMillis()
            val elapsedSec = (System.currentTimeMillis() - waitingSinceMs) / 1000L
            RobotStateStore.updateState(
                status = RobotRunStatus.WAITING_LOADING,
                detail = "Miandry pr.social ao amin'ny Firefox (${elapsedSec}s)…"
            )
            nextEligibleStepAtMs = System.currentTimeMillis() + 300L
            return
        }

        // Skip Commentaire modal completely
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
            verifyStartedAtMs = 0L
            lastVerifyTapAtMs = 0L
            lastActionKey = ""
            sameActionAttempts = 0
            currentTaskKind = InstagramTaskKind.FOLLOW

            RobotStateStore.updateState(
                status = RobotRunStatus.WAITING_LOADING,
                step = WorkflowStep.IDLE,
                detail = "Commentaire — miala…"
            )
            RobotStateStore.addLog("Firefox: commentaire hita — miala")

            val cancelBtn = AccessibilityNodeFinder.findCancelTaskButton(nodes)
            val startBtnNow = AccessibilityNodeFinder.findStartTaskButton(nodes)
            val countdownNow = AccessibilityNodeFinder.isStartTaskCountdownActive(nodes)
            val soldeTabBefore = AccessibilityNodeFinder.findPrSocialBottomTab(nodes, "solde", realH, realW, winBounds)
            val tachesTabBefore = AccessibilityNodeFinder.findPrSocialBottomTab(nodes, "taches", realH, realW, winBounds)

            when {
                cancelBtn != null && startBtnNow == null && !countdownNow -> {
                    tapSnapshot(cancelBtn, preferNodeClickFirst = false, pauseOnRepeatedFailure = false)
                    nextEligibleStepAtMs = System.currentTimeMillis() + 320L
                }
                soldeTabBefore != null || tachesTabBefore != null -> {
                    soldeTachesCycleCount++
                    refreshViaSoldeAndTaches(
                        screenWidth = realW,
                        screenHeight = realH,
                        density = dm.density,
                        soldeTab = soldeTabBefore,
                        tachesTab = tachesTabBefore,
                        preferDomClick = (soldeTachesCycleCount % 2 == 0),
                        winBounds = winBounds
                    )
                }
                else -> {
                    performSafeBack(nodes, realW, realH, winBounds)
                    nextEligibleStepAtMs = System.currentTimeMillis() + 380L
                }
            }
            return
        }

        AccessibilityNodeFinder.detectChromeTaskKind(nodes)?.let { detected ->
            currentTaskKind = detected
        }

        // Priority A: "Tâche suivante →"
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
            verifyStartedAtMs = 0L
            lastVerifyTapAtMs = 0L
            currentTaskKind = InstagramTaskKind.FOLLOW

            if (lastActionKey != "next_task") {
                lastActionKey = "next_task"
                sameActionAttempts = 0
            }
            sameActionAttempts++
            val preferDom = (sameActionAttempts % 2 == 0)

            val spotsTaken = AccessibilityNodeFinder.isAllSpotsTaken(nodes)
            if (spotsTaken) {
                RobotStateStore.updateState(
                    status = RobotRunStatus.RUNNING,
                    step = WorkflowStep.TAP_NEXT_TASK,
                    detail = "Places prises → Tâche suivante"
                )
            } else {
                if (!countedNextTaskScreen) {
                    RobotStateStore.incrementSessionCompleted()
                    preferencesRepository.incrementTotalCompletedTasks()
                    countedNextTaskScreen = true
                }
                val countNow = RobotStateStore.sessionCompletedCount.value
                RobotStateStore.updateState(
                    status = RobotRunStatus.RUNNING,
                    step = WorkflowStep.TAP_NEXT_TASK,
                    detail = "Validé (#$countNow) → Suivante"
                )
                if (sameActionAttempts == 1) {
                    RobotStateStore.addLog("Firefox: tâche #$countNow validée!")
                }
            }

            tapSnapshot(nextTaskBtn, preferNodeClickFirst = preferDom)
            nextEligibleStepAtMs = System.currentTimeMillis() + 420L
            return
        }

        // Priority B: "Vérifier mon abonnement / J'aime" AFTER visiting Instagram
        // Keeps the full 2-minute verification wait window while staying fast when PR.social validates quickly.
        val verifyBtn = AccessibilityNodeFinder.findVerifySubscriptionButton(nodes)
        if (verifyBtn != null && hasVisitedInstagramForCurrentTask) {
            waitingSinceMs = 0L
            lastLoggedWaitingMsg = ""
            scrollAttemptsOnTaskList = 0
            countedNextTaskScreen = false

            val now = System.currentTimeMillis()
            if (!hasWaitedPostFollowVerifyDelay) {
                val sinceReturnMs = if (returnedToChromeAtMs > 0L) now - returnedToChromeAtMs else 0L
                val remainingWait = (1000L - sinceReturnMs).coerceIn(0L, 1000L)
                if (remainingWait > 0L) {
                    RobotStateStore.updateState(
                        status = RobotRunStatus.WAITING_LOADING,
                        step = WorkflowStep.TAP_VERIFIER,
                        detail = "Miandry alohan'ny Vérifier…"
                    )
                    nextEligibleStepAtMs = now + remainingWait
                    return
                }
                hasWaitedPostFollowVerifyDelay = true
            }

            val chromeLoading = AccessibilityNodeFinder.hasInstagramTopLoadingBar(root, realW, realH, dm.density, winBounds)
            if (verifyStartedAtMs == 0L) {
                if (chromeLoading) {
                    RobotStateStore.updateState(
                        status = RobotRunStatus.WAITING_LOADING,
                        step = WorkflowStep.TAP_VERIFIER,
                        detail = "Chargement alohan'ny Vérifier…"
                    )
                    nextEligibleStepAtMs = now + 200L
                    return
                }
                verifyStartedAtMs = now
                lastVerifyTapAtMs = now
                if (lastActionKey != "verify") {
                    lastActionKey = "verify"
                    sameActionAttempts = 0
                }
                sameActionAttempts++
                val label = verifyBtn.combinedLabel.ifBlank { "Vérifier" }
                RobotStateStore.updateState(
                    status = RobotRunStatus.RUNNING,
                    step = WorkflowStep.TAP_VERIFIER,
                    detail = "Clic : $label"
                )
                RobotStateStore.addLog("Firefox: clic $label")
                tapSnapshot(verifyBtn, preferNodeClickFirst = false)
                nextEligibleStepAtMs = now + 400L
                return
            }

            val elapsedVerifyMs = now - verifyStartedAtMs
            val elapsedSec = elapsedVerifyMs / 1000L
            if (elapsedVerifyMs >= VERIFY_MAX_WAIT_MS) {
                RobotStateStore.addLog("Firefox: Vérifier niandry 2min — miverina mitady", isError = true)
                hasVisitedInstagramForCurrentTask = false
                expectedInstagramUsername = null
                returnedToChromeAtMs = 0L
                hasWaitedPostFollowVerifyDelay = false
                verifyStartedAtMs = 0L
                lastVerifyTapAtMs = 0L
                nextEligibleStepAtMs = now + 300L
                return
            }

            if (chromeLoading) {
                RobotStateStore.updateState(
                    status = RobotRunStatus.WAITING_LOADING,
                    step = WorkflowStep.TAP_VERIFIER,
                    detail = "Vérification (${elapsedSec}s / 120s)…"
                )
                nextEligibleStepAtMs = now + 220L
                return
            }

            if (now - lastVerifyTapAtMs >= VERIFY_RETRY_INTERVAL_MS) {
                lastVerifyTapAtMs = now
                sameActionAttempts++
                val preferDom = (sameActionAttempts % 2 == 0)
                val label = verifyBtn.combinedLabel.ifBlank { "Vérifier" }
                RobotStateStore.updateState(
                    status = RobotRunStatus.RUNNING,
                    step = WorkflowStep.TAP_VERIFIER,
                    detail = "Vérifier indray (${elapsedSec}s / 120s)…"
                )
                RobotStateStore.addLog("Firefox: nouvel essai $label (${elapsedSec}s)")
                tapSnapshot(verifyBtn, preferNodeClickFirst = preferDom)
                nextEligibleStepAtMs = now + 350L
            } else {
                RobotStateStore.updateState(
                    status = RobotRunStatus.WAITING_LOADING,
                    step = WorkflowStep.TAP_VERIFIER,
                    detail = "Miandry validation (${elapsedSec}s / 120s)…"
                )
                nextEligibleStepAtMs = now + 250L
            }
            return
        }

        // Priority B2: "Une pause pour protéger vos comptes"
        val protectionPause = AccessibilityNodeFinder.findAccountProtectionPause(nodes, realH, winBounds)
        if (protectionPause != null) {
            waitingSinceMs = 0L
            lastLoggedWaitingMsg = ""
            scrollAttemptsOnTaskList = 0
            refreshAttemptsOnTaskList = 0
            soldeTachesCycleCount = 0
            lastActionKey = ""
            sameActionAttempts = 0
            countedNextTaskScreen = false
            hasVisitedInstagramForCurrentTask = false
            expectedInstagramUsername = null
            returnedToChromeAtMs = 0L
            hasWaitedPostFollowVerifyDelay = false
            verifyStartedAtMs = 0L
            lastVerifyTapAtMs = 0L

            val waitSeconds = if (protectionPause.remainingSeconds != null) {
                protectionPause.remainingSeconds + ACCOUNT_PROTECTION_EXTRA_SECONDS
            } else {
                ACCOUNT_PROTECTION_FALLBACK_SECONDS
            }
            protectionPauseUntilMs = System.currentTimeMillis() + (waitSeconds * 1000L)
            lastPauseDisplaySec = waitSeconds
            RobotStateStore.addLog("Firefox: pause compte (${formatCooldownDuration(waitSeconds)})")
            RobotStateStore.updateState(
                status = RobotRunStatus.WAITING_LOADING,
                step = WorkflowStep.IDLE,
                detail = "Pause compte — ${formatCooldownDuration(waitSeconds)}"
            )
            nextEligibleStepAtMs = System.currentTimeMillis() + 900L
            return
        }

        // Priority C: "www.instagram..." link BEFORE visiting Instagram
        val igLink = AccessibilityNodeFinder.findInstagramLinkNode(nodes, realH, winBounds)
        if (igLink != null && !hasVisitedInstagramForCurrentTask) {
            waitingSinceMs = 0L
            lastLoggedWaitingMsg = ""
            scrollAttemptsOnTaskList = 0
            countedNextTaskScreen = false
            AccessibilityNodeFinder.detectChromeTaskKind(nodes)?.let { currentTaskKind = it }
            expectedInstagramUsername = if (currentTaskKind == InstagramTaskKind.LIKE) {
                null
            } else {
                AccessibilityNodeFinder.extractUsernameFromInstagramUrl(igLink.combinedLabel)
                    ?: AccessibilityNodeFinder.extractModalTargetUsername(nodes, realH, winBounds)
                    ?: expectedInstagramUsername
            }

            if (lastActionKey != "ig_link") {
                lastActionKey = "ig_link"
                sameActionAttempts = 0
            }
            sameActionAttempts++
            val preferDom = (sameActionAttempts % 2 == 0)

            val (tapX, tapY) = AccessibilityNodeFinder.safeInstagramLinkTapPoint(igLink, winBounds.width())
            instagramEnteredAtMs = 0L
            igProfileConfirmed = false
            igScrollAttempts = 0
            val badge = if (currentTaskKind == InstagramTaskKind.LIKE) "J'adore" else "Suivre"
            RobotStateStore.updateState(
                status = RobotRunStatus.RUNNING,
                step = WorkflowStep.OPEN_INSTAGRAM,
                detail = expectedInstagramUsername?.let { "Ouverture @$it (App IG)…" }
                    ?: "Ouverture App IG ($badge)…"
            )
            if (sameActionAttempts == 1) {
                val userMsg = expectedInstagramUsername?.let { " — tadidy @$it" } ?: ""
                RobotStateStore.addLog("Firefox: ouverture lien App Instagram ($badge)$userMsg")
            }

            lastOpenedIgLinkAtMs = System.currentTimeMillis()
            tapAtPointOrNode(
                rawX = tapX,
                rawY = tapY,
                node = igLink.node,
                preferNodeClickFirst = preferDom
            )
            nextEligibleStepAtMs = System.currentTimeMillis() + 800L
            return
        }

        // Priority D: "Commencer" button (ready)
        val startBtn = AccessibilityNodeFinder.findStartTaskButton(nodes)
        if (startBtn != null) {
            waitingSinceMs = 0L
            lastLoggedWaitingMsg = ""
            scrollAttemptsOnTaskList = 0
            countedNextTaskScreen = false
            hasVisitedInstagramForCurrentTask = false
            AccessibilityNodeFinder.detectChromeTaskKind(nodes)?.let { currentTaskKind = it }
            expectedInstagramUsername = if (currentTaskKind == InstagramTaskKind.LIKE) {
                null
            } else {
                AccessibilityNodeFinder.extractModalTargetUsername(nodes, realH, winBounds)
                    ?: expectedInstagramUsername
            }

            if (lastActionKey != "commencer") {
                lastActionKey = "commencer"
                sameActionAttempts = 0
            }
            sameActionAttempts++
            val preferDom = (sameActionAttempts % 2 == 0)

            RobotStateStore.updateState(
                status = RobotRunStatus.RUNNING,
                step = WorkflowStep.TAP_COMMENCER,
                detail = "Clic : Commencer"
            )
            if (sameActionAttempts == 1) {
                RobotStateStore.addLog("Firefox: clic Commencer")
            }

            tapSnapshot(startBtn, preferNodeClickFirst = preferDom)
            nextEligibleStepAtMs = System.currentTimeMillis() + 550L
            return
        }

        // Priority D2: "Commencer dans Xs" countdown
        if (AccessibilityNodeFinder.isStartTaskCountdownActive(nodes)) {
            waitingSinceMs = 0L
            lastActionKey = ""
            sameActionAttempts = 0
            RobotStateStore.updateState(
                status = RobotRunStatus.WAITING_LOADING,
                step = WorkflowStep.TAP_COMMENCER,
                detail = "Chrono Commencer…"
            )
            nextEligibleStepAtMs = System.currentTimeMillis() + 260L
            return
        }

        // Priority E: Task list row ("Abonnement sur Instagram" or "J'aime sur Instagram")
        val taskRow = AccessibilityNodeFinder.findInstagramTaskRow(nodes, realH, realW, winBounds)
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
            verifyStartedAtMs = 0L
            lastVerifyTapAtMs = 0L

            val rowNorm = taskRow.combinedLabel.replace('’', '\'').replace('‘', '\'')
            currentTaskKind = if (
                rowNorm.contains("j'aime", ignoreCase = true) ||
                rowNorm.contains("jaime", ignoreCase = true)
            ) {
                InstagramTaskKind.LIKE
            } else {
                InstagramTaskKind.FOLLOW
            }

            if (lastActionKey != "task_row") {
                lastActionKey = "task_row"
                sameActionAttempts = 0
            }
            sameActionAttempts++
            val preferDom = (sameActionAttempts % 2 == 0)

            val taskTitle = if (currentTaskKind == InstagramTaskKind.LIKE) {
                "J'aime sur Instagram"
            } else {
                "Abonnement sur Instagram"
            }
            RobotStateStore.updateState(
                status = RobotRunStatus.RUNNING,
                step = WorkflowStep.SELECT_TASK,
                detail = "Sélection : $taskTitle"
            )
            if (sameActionAttempts == 1) {
                RobotStateStore.addLog("Firefox: clic $taskTitle")
            }

            tapSnapshot(taskRow, preferNodeClickFirst = preferDom)
            nextEligibleStepAtMs = System.currentTimeMillis() + 450L
            return
        }

        // Fallback: refresh Solde/Portefeuille <-> Tâches
        if (waitingSinceMs == 0L) waitingSinceMs = System.currentTimeMillis()
        val elapsedMs = System.currentTimeMillis() - waitingSinceMs
        val noTasksText = AccessibilityNodeFinder.isNoTasksAvailable(nodes)
        val hasCommentTask = AccessibilityNodeFinder.hasCommentTaskOnScreen(nodes)
        val modalOpen = AccessibilityNodeFinder.isTaskModalOpen(nodes)
        val soldeTab = AccessibilityNodeFinder.findPrSocialBottomTab(nodes, "solde", realH, realW, winBounds)
        val tachesTab = AccessibilityNodeFinder.findPrSocialBottomTab(nodes, "taches", realH, realW, winBounds)

        if (hasVisitedInstagramForCurrentTask && !modalOpen && elapsedMs >= 10_000L) {
            hasVisitedInstagramForCurrentTask = false
        }

        if ((!modalOpen || elapsedMs >= 3000L) &&
            (soldeTab != null || tachesTab != null) &&
            (noTasksText || (hasCommentTask && elapsedMs >= 350L) || elapsedMs >= 650L)
        ) {
            soldeTachesCycleCount++
            RobotStateStore.updateState(
                status = RobotRunStatus.WAITING_LOADING,
                detail = "Actualisation (#$soldeTachesCycleCount)…"
            )
            refreshViaSoldeAndTaches(
                screenWidth = realW,
                screenHeight = realH,
                density = dm.density,
                soldeTab = soldeTab,
                tachesTab = tachesTab,
                preferDomClick = (soldeTachesCycleCount % 2 == 0),
                winBounds = winBounds
            )
            scrollAttemptsOnTaskList = 0
            refreshAttemptsOnTaskList = 0
            waitingSinceMs = System.currentTimeMillis()
        } else if (!modalOpen && !noTasksText && elapsedMs >= 1200L && scrollAttemptsOnTaskList < 1) {
            scrollAttemptsOnTaskList++
            performVerticalSwipe(realW, realH, startYFraction = 0.42f, endYFraction = 0.72f, durationMs = 200L, winBounds = winBounds)
            waitingSinceMs = System.currentTimeMillis()
            nextEligibleStepAtMs = System.currentTimeMillis() + 300L
        } else if (!modalOpen && (noTasksText || elapsedMs >= 1800L)) {
            refreshAttemptsOnTaskList++
            refreshPrSocial(nodes, realW, realH, scrollAttemptsOnTaskList > 0, winBounds)
            scrollAttemptsOnTaskList = 0
            waitingSinceMs = System.currentTimeMillis()
        } else {
            RobotStateStore.updateState(
                status = RobotRunStatus.WAITING_LOADING,
                detail = "Fikarohana tâche (${elapsedMs / 1000L}s)…"
            )
            nextEligibleStepAtMs = System.currentTimeMillis() + 240L
        }
    }

    private suspend fun handleInstagramFollowScreen(
        root: AccessibilityNodeInfo?,
        nodes: List<ScreenNodeSnapshot>,
        screenWidth: Int,
        screenHeight: Int,
        density: Float,
        winBounds: Rect,
        fromInstagramApp: Boolean
    ): Boolean {
        val surfaceTag = if (fromInstagramApp) "App IG" else "IG Web"
        val timeInIgMs = System.currentTimeMillis() - instagramEnteredAtMs
        val maxLoadingMs = currentConfig.loadingTimeoutSeconds * 1000L
        val targetUsername = expectedInstagramUsername
        val targetMatches = targetUsername?.let {
            AccessibilityNodeFinder.isExpectedProfileVisible(nodes, it, screenHeight, winBounds)
        } ?: false
        if (targetMatches && !igProfileConfirmed) {
            igProfileConfirmed = true
            RobotStateStore.addLog("$surfaceTag: voamarina @$targetUsername ✓")
        }

        if (AccessibilityNodeFinder.hasInstagramTopLoadingBar(root, screenWidth, screenHeight, density, winBounds) &&
            timeInIgMs < maxLoadingMs
        ) {
            return false
        }

        if (timeInIgMs >= 1400L && AccessibilityNodeFinder.isInstagramProfileUnavailable(nodes)) {
            RobotStateStore.addLog("$surfaceTag: profil introuvable", isError = true)
            handleBrokenInstagramProfile(screenWidth, screenHeight, winBounds, fromInstagramApp)
            return true
        }

        // Strict @username verification before clicking S'abonner / Suivre or trusting Déjà suivi
        if (targetUsername != null && !targetMatches && !igProfileConfirmed) {
            RobotStateStore.updateState(
                status = RobotRunStatus.WAITING_LOADING,
                step = WorkflowStep.WAIT_AND_SUIVRE,
                detail = "Mitady @$targetUsername (${timeInIgMs / 1000L}s)…"
            )
            val waitMsg = "waiting_user_$targetUsername"
            if (timeInIgMs >= 4000L && lastLoggedWaitingMsg != waitMsg) {
                lastLoggedWaitingMsg = waitMsg
                RobotStateStore.addLog("$surfaceTag: miandry fanamarinana @$targetUsername (nodes=${nodes.size})")
            }
            nextEligibleStepAtMs = System.currentTimeMillis() + 200L
            return true
        }

        val profileSettled = targetMatches || igProfileConfirmed || timeInIgMs >= 750L
        val followBtn = AccessibilityNodeFinder.findInstagramFollowButton(nodes, screenWidth, screenHeight, winBounds)
        if (followBtn != null) {
            if (!profileSettled) return false

            val label = followBtn.combinedLabel.ifBlank { "S'abonner" }
            RobotStateStore.updateState(
                status = RobotRunStatus.RUNNING,
                step = WorkflowStep.WAIT_AND_SUIVRE,
                detail = targetUsername?.let { "$surfaceTag @$it — $label" } ?: "$surfaceTag — $label"
            )
            RobotStateStore.addLog("$surfaceTag: clic $label" + (targetUsername?.let { " (@$it)" } ?: ""))

            tapSnapshot(followBtn)
            waitWithPauseSupport(currentConfig.followSettleDelayMs.coerceIn(700L, 1800L))
            if (!isRunning || isPaused) return true

            val checkPair = if (fromInstagramApp) findInstagramAppWindow() else findChromeWindow()
            if (checkPair != null) {
                val (checkRoot, checkBounds) = checkPair
                val afterNodes = collectSmartNodes(checkRoot, screenWidth, screenHeight, checkBounds)
                val stillShowing = AccessibilityNodeFinder.findInstagramFollowButton(afterNodes, screenWidth, screenHeight, checkBounds)
                val nowFollowing = AccessibilityNodeFinder.isAlreadyFollowingOnInstagram(afterNodes, screenWidth, screenHeight, checkBounds)
                if (stillShowing != null && !nowFollowing) {
                    RobotStateStore.addLog("$surfaceTag: nouvel essai Suivre / S'abonner")
                    tapSnapshot(stillShowing, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
                    waitWithPauseSupport(850L)
                }
            }

            hasVisitedInstagramForCurrentTask = true
            instagramEnteredAtMs = 0L
            igProfileConfirmed = false
            igScrollAttempts = 0
            if (fromInstagramApp) {
                returnToChromeFromInstagramApp()
            } else {
                returnToPrSocialTab(screenWidth, screenHeight)
            }
            return true
        }

        if (AccessibilityNodeFinder.isAlreadyFollowingOnInstagram(nodes, screenWidth, screenHeight, winBounds)) {
            val safeToTrust = (targetUsername != null && (targetMatches || igProfileConfirmed)) ||
                (targetUsername == null && timeInIgMs >= 2400L)
            if (!safeToTrust) return false

            RobotStateStore.addLog("$surfaceTag: déjà suivi" + (targetUsername?.let { " (@$it)" } ?: "") + " — retour")
            hasVisitedInstagramForCurrentTask = true
            instagramEnteredAtMs = 0L
            igProfileConfirmed = false
            igScrollAttempts = 0
            if (fromInstagramApp) {
                returnToChromeFromInstagramApp()
            } else {
                returnToPrSocialTab(screenWidth, screenHeight)
            }
            return true
        }

        // Scroll down safely if bio pushes Suivre / S'abonner below the visible viewport
        val profileVisible = igProfileConfirmed ||
            AccessibilityNodeFinder.isInstagramProfileHeaderVisible(nodes) ||
            timeInIgMs >= 1500L
        val suggestionsVisible = AccessibilityNodeFinder.hasSuggestionsSectionVisible(nodes, screenHeight, winBounds)
        if (profileVisible && !suggestionsVisible && timeInIgMs >= 950L && igScrollAttempts < 5) {
            igScrollAttempts++
            val scrollUpBackToTop = (igScrollAttempts == 4)
            val startY = if (scrollUpBackToTop) 0.32f else 0.76f
            val endY = if (scrollUpBackToTop) 0.78f else 0.28f
            val actionDesc = if (scrollUpBackToTop) "miverina ambony" else "midina mitady S'abonner"
            RobotStateStore.updateState(
                status = RobotRunStatus.RUNNING,
                step = WorkflowStep.WAIT_AND_SUIVRE,
                detail = "Scroll ($actionDesc #$igScrollAttempts)…"
            )
            RobotStateStore.addLog("$surfaceTag: $actionDesc (#$igScrollAttempts)")
            performVerticalSwipe(
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                startYFraction = startY,
                endYFraction = endY,
                durationMs = 300L,
                winBounds = winBounds,
                xFraction = 0.50f
            )
            nextEligibleStepAtMs = System.currentTimeMillis() + 500L
            return true
        }

        return false
    }

    private suspend fun handleInstagramLikeScreen(
        root: AccessibilityNodeInfo?,
        nodes: List<ScreenNodeSnapshot>,
        screenWidth: Int,
        screenHeight: Int,
        density: Float,
        winBounds: Rect,
        fromInstagramApp: Boolean
    ): Boolean {
        val surfaceTag = if (fromInstagramApp) "App IG" else "IG Web"
        val timeInIgMs = System.currentTimeMillis() - instagramEnteredAtMs

        if (timeInIgMs >= 1400L && AccessibilityNodeFinder.isInstagramProfileUnavailable(nodes)) {
            RobotStateStore.addLog("$surfaceTag: publication introuvable", isError = true)
            handleBrokenInstagramProfile(screenWidth, screenHeight, winBounds, fromInstagramApp)
            return true
        }

        val hasTopBar = AccessibilityNodeFinder.hasInstagramTopLoadingBar(root, screenWidth, screenHeight, density, winBounds)
        if ((hasTopBar && timeInIgMs < currentConfig.loadingTimeoutSeconds * 1000L) || timeInIgMs < 650L) {
            return false
        }

        val likeBtn = AccessibilityNodeFinder.findInstagramLikeButton(nodes, screenWidth, screenHeight, winBounds)
        val alreadyLiked = AccessibilityNodeFinder.isAlreadyLikedOnInstagram(nodes, screenHeight, winBounds)
        if (likeBtn != null) {
            val clickedLabel = likeBtn.combinedLabel.ifBlank { "J'adore" }
            RobotStateStore.updateState(
                status = RobotRunStatus.RUNNING,
                step = WorkflowStep.WAIT_AND_SUIVRE,
                detail = "$surfaceTag — $clickedLabel"
            )
            RobotStateStore.addLog("$surfaceTag: clic $clickedLabel")
            tapSnapshot(likeBtn)
            waitWithPauseSupport(currentConfig.followSettleDelayMs.coerceIn(700L, 1600L))
            hasVisitedInstagramForCurrentTask = true
            instagramEnteredAtMs = 0L
            if (fromInstagramApp) {
                returnToChromeFromInstagramApp()
            } else {
                returnToPrSocialTab(screenWidth, screenHeight)
            }
            return true
        }

        if (alreadyLiked) {
            RobotStateStore.addLog("$surfaceTag: déjà adoré — retour")
            hasVisitedInstagramForCurrentTask = true
            instagramEnteredAtMs = 0L
            if (fromInstagramApp) {
                returnToChromeFromInstagramApp()
            } else {
                returnToPrSocialTab(screenWidth, screenHeight)
            }
            return true
        }

        val fallbackHeart = AccessibilityNodeFinder.findReelsHeartFallbackPoint(nodes, screenWidth, screenHeight, density, winBounds)
        if (fallbackHeart != null) {
            val (pt, snap) = fallbackHeart
            RobotStateStore.addLog("$surfaceTag: clic cœur J'adore")
            tapAtPointOrNode(pt.first, pt.second, snap?.node)
            waitWithPauseSupport(650L)
            hasVisitedInstagramForCurrentTask = true
            instagramEnteredAtMs = 0L
            if (fromInstagramApp) {
                returnToChromeFromInstagramApp()
            } else {
                returnToPrSocialTab(screenWidth, screenHeight)
            }
            return true
        }

        return false
    }

    private suspend fun handleBrokenInstagramProfile(
        screenWidth: Int,
        screenHeight: Int,
        winBounds: Rect,
        fromInstagramApp: Boolean
    ) {
        instagramEnteredAtMs = 0L
        when (currentConfig.brokenLinkAction) {
            BrokenLinkAction.PAUSE_AND_NOTIFY -> {
                isPaused = true
                RobotStateStore.updateState(
                    status = RobotRunStatus.PAUSED,
                    detail = "Profil introuvable — en pause"
                )
            }
            BrokenLinkAction.CANCEL_AND_CONTINUE -> {
                hasVisitedInstagramForCurrentTask = false
                expectedInstagramUsername = null
                if (fromInstagramApp) {
                    returnToChromeFromInstagramApp()
                } else {
                    returnToPrSocialTab(screenWidth, screenHeight)
                }
                waitWithPauseSupport(900L)
                val (r, wb) = findChromeWindow() ?: return
                val nodes = collectSmartNodes(r, screenWidth, screenHeight, wb)
                val cancelBtn = AccessibilityNodeFinder.findCancelTaskButton(nodes)
                if (cancelBtn != null) {
                    RobotStateStore.addLog("Firefox: annulation tâche bloquée")
                    tapSnapshot(cancelBtn)
                }
            }
        }
        if (winBounds.isEmpty) return
    }

    private suspend fun returnToChromeFromInstagramApp() {
        RobotStateStore.updateState(
            status = RobotRunStatus.WAITING_LOADING,
            step = WorkflowStep.RETURN_TO_CHROME,
            detail = "Retour Firefox…"
        )
        igProfileConfirmed = false
        igScrollAttempts = 0
        if (currentConfig.returnToChromeMode == ReturnToChromeMode.RECENTS_SWITCH) {
            performGlobalAction(GLOBAL_ACTION_RECENTS)
            waitWithPauseSupport(400L)
        }
        launchChrome()
        RobotStateStore.addLog("Tafaverina Firefox (avy App IG)")
        returnedToChromeAtMs = System.currentTimeMillis()
        hasWaitedPostFollowVerifyDelay = false
        nextEligibleStepAtMs = System.currentTimeMillis() + 650L
    }

    private suspend fun returnToPrSocialTab(
        screenWidth: Int,
        screenHeight: Int
    ) {
        RobotStateStore.updateState(
            status = RobotRunStatus.WAITING_LOADING,
            step = WorkflowStep.RETURN_TO_CHROME,
            detail = "Retour onglet pr.social…"
        )

        val (root, wb) = findChromeWindow() ?: run {
            returnedToChromeAtMs = System.currentTimeMillis()
            hasWaitedPostFollowVerifyDelay = false
            return
        }
        val nodes = collectSmartNodes(root, screenWidth, screenHeight, wb)
        val tabBtn = AccessibilityNodeFinder.findBrowserTabSwitcherButton(nodes, screenWidth, screenHeight, wb)
        val tabCount = AccessibilityNodeFinder.parseBrowserTabCount(tabBtn) ?: 1

        if (tabBtn != null && tabCount > prSocialTabCountBeforeLink.coerceAtLeast(1)) {
            tapSnapshot(tabBtn, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
            waitWithPauseSupport(320L)
            val (tRoot, tBounds) = findChromeWindow() ?: return
            val trayNodes = collectSmartNodes(tRoot, screenWidth, screenHeight, tBounds)
            val closeIgBtn = AccessibilityNodeFinder.findBrowserCloseInstagramTabInTray(trayNodes, screenHeight, tBounds)
            val prTab = AccessibilityNodeFinder.findBrowserPrSocialTabInTray(trayNodes)
            when {
                closeIgBtn != null -> tapSnapshot(closeIgBtn, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
                prTab != null -> tapSnapshot(prTab, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
                else -> performSafeBack(trayNodes, screenWidth, screenHeight, tBounds)
            }
            waitWithPauseSupport(260L)
        } else {
            val usedToolbarBack = performSafeBack(nodes, screenWidth, screenHeight, wb)
            if (usedToolbarBack) {
                waitWithPauseSupport(420L)
            }
            val (cRoot, cBounds) = findChromeWindow() ?: return
            val checkNodes = collectSmartNodes(cRoot, screenWidth, screenHeight, cBounds)
            if (AccessibilityNodeFinder.isBrowserOnInstagramWebPage(checkNodes, screenHeight, cBounds)) {
                val fallbackTabBtn = AccessibilityNodeFinder.findBrowserTabSwitcherButton(checkNodes, screenWidth, screenHeight, cBounds)
                if (fallbackTabBtn != null) {
                    tapSnapshot(fallbackTabBtn, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
                    waitWithPauseSupport(320L)
                    val (trRoot, trBounds) = findChromeWindow() ?: return
                    val trayNodes = collectSmartNodes(trRoot, screenWidth, screenHeight, trBounds)
                    val closeIgBtn = AccessibilityNodeFinder.findBrowserCloseInstagramTabInTray(trayNodes, screenHeight, trBounds)
                    val prTab = AccessibilityNodeFinder.findBrowserPrSocialTabInTray(trayNodes)
                    if (closeIgBtn != null) {
                        tapSnapshot(closeIgBtn, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
                    } else if (prTab != null) {
                        tapSnapshot(prTab, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
                    }
                    waitWithPauseSupport(260L)
                }
            }
        }

        RobotStateStore.addLog("Firefox: tafaverina pr.social")
        returnedToChromeAtMs = System.currentTimeMillis()
        hasWaitedPostFollowVerifyDelay = false
        nextEligibleStepAtMs = System.currentTimeMillis() + 300L
    }

    private suspend fun performSafeBack(
        nodes: List<ScreenNodeSnapshot>,
        screenWidth: Int,
        screenHeight: Int,
        winBounds: Rect
    ): Boolean {
        val backBtn = AccessibilityNodeFinder.findBrowserToolbarBackButton(nodes, screenWidth, screenHeight, winBounds)
        if (backBtn != null) {
            val clicked = tryClickNodeOrParent(backBtn.node)
            if (clicked) return true
            return dispatchHumanTap(backBtn.tapX, backBtn.tapY)
        }
        return performGlobalAction(GLOBAL_ACTION_BACK)
    }

    private suspend fun refreshViaSoldeAndTaches(
        screenWidth: Int,
        screenHeight: Int,
        density: Float,
        soldeTab: ScreenNodeSnapshot?,
        tachesTab: ScreenNodeSnapshot?,
        preferDomClick: Boolean,
        winBounds: Rect
    ) {
        fun computeNavTapY(tab: ScreenNodeSnapshot): Int {
            val isInBottomBar = tab.bounds.centerY() >= winBounds.top + (winBounds.height() * 0.72f).toInt()
            return if (isInBottomBar && !tab.isClickable && tab.bounds.height() < (24 * density)) {
                (tab.bounds.top - (8 * density).toInt()).coerceAtLeast(winBounds.top + (winBounds.height() * 0.74f).toInt())
            } else {
                tab.tapY
            }
        }

        val navLabel = soldeTab?.combinedLabel?.ifBlank { "Portefeuille" } ?: "Tâches"
        if (soldeTab != null) {
            if (soldeTachesCycleCount == 1 || soldeTachesCycleCount % 5 == 0) {
                RobotStateStore.addLog("Firefox: actualisation $navLabel ↔ Tâches")
            }
            tapAtPointOrNode(
                rawX = soldeTab.tapX,
                rawY = computeNavTapY(soldeTab),
                node = soldeTab.node,
                preferNodeClickFirst = preferDomClick,
                pauseOnRepeatedFailure = false
            )
            waitWithPauseSupport(420L)
            if (!isRunning || isPaused) return
        }

        val (afterRoot, afterBounds) = findChromeWindow() ?: return
        val afterNodes = collectSmartNodes(afterRoot, screenWidth, screenHeight, afterBounds)
        val freshTaches = AccessibilityNodeFinder.findPrSocialBottomTab(afterNodes, "taches", screenHeight, screenWidth, afterBounds)
        if (freshTaches != null) {
            tapAtPointOrNode(
                rawX = freshTaches.tapX,
                rawY = computeNavTapY(freshTaches),
                node = freshTaches.node,
                preferNodeClickFirst = preferDomClick,
                pauseOnRepeatedFailure = false
            )
            nextEligibleStepAtMs = System.currentTimeMillis() + 800L
        } else if (tachesTab != null) {
            tapAtPointOrNode(
                rawX = tachesTab.tapX,
                rawY = computeNavTapY(tachesTab),
                node = null,
                preferNodeClickFirst = false,
                pauseOnRepeatedFailure = false
            )
            nextEligibleStepAtMs = System.currentTimeMillis() + 800L
        } else {
            refreshPrSocial(afterNodes, screenWidth, screenHeight, false, afterBounds)
        }
    }

    private suspend fun refreshPrSocial(
        nodes: List<ScreenNodeSnapshot>,
        screenWidth: Int,
        screenHeight: Int,
        wasScrolledDown: Boolean,
        winBounds: Rect
    ) {
        val refreshBtn = AccessibilityNodeFinder.findRefreshPageButton(nodes, screenHeight, winBounds)
        if (refreshBtn != null) {
            tapSnapshot(refreshBtn, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
            nextEligibleStepAtMs = System.currentTimeMillis() + 650L
            return
        }
        if (wasScrolledDown) {
            performVerticalSwipe(screenWidth, screenHeight, 0.35f, 0.78f, 190L, winBounds)
            waitWithPauseSupport(90L)
        }
        performVerticalSwipe(screenWidth, screenHeight, 0.28f, 0.80f, 250L, winBounds)
        nextEligibleStepAtMs = System.currentTimeMillis() + 750L
    }

    private fun handleVoiceActionRequest(request: VoiceActionRequest) {
        serviceScope.launch {
            val (root, wb) = findChromeWindow() ?: run {
                val (rw, rh) = getRealScreenSize()
                rootInActiveWindow to Rect(0, 0, rw, rh)
            }
            when (request) {
                VoiceActionRequest.GlobalBack -> {
                    val nodes = AccessibilityNodeFinder.collectVisibleNodes(root)
                    performSafeBack(nodes, wb.width(), wb.height(), wb)
                }
                VoiceActionRequest.ScrollDown -> {
                    performVerticalSwipe(wb.width(), wb.height(), 0.70f, 0.38f, 240L, wb)
                }
                VoiceActionRequest.OpenChrome -> launchChrome()
                VoiceActionRequest.RefreshPage -> {
                    val nodes = AccessibilityNodeFinder.collectVisibleNodes(root)
                    refreshPrSocial(nodes, wb.width(), wb.height(), true, wb)
                }
                is VoiceActionRequest.TapByText -> {
                    val nodes = AccessibilityNodeFinder.collectVisibleNodes(root)
                    val match = AccessibilityNodeFinder.findNodeBySpokenText(nodes, request.targetQuery)
                    if (match != null) {
                        RobotStateStore.addLog("Feo: manindry « ${match.combinedLabel.take(36)} »")
                        tapSnapshot(match)
                    } else {
                        RobotStateStore.addLog("Feo: tsy hita « ${request.targetQuery} »", isError = true)
                    }
                }
            }
        }
    }

    private fun speakCreatorNotice(force: Boolean = false) {
        if (!currentConfig.voiceEnabled) return
        val now = System.currentTimeMillis()
        if (!force && (now - lastCreatorVoiceSpokenAtMs) < CREATOR_VOICE_REPEAT_INTERVAL_MS) return
        lastCreatorVoiceSpokenAtMs = now
        voiceEngine?.speak(
            text = "${userName()} a créé cette application, et elle n'est pas à vendre.",
            dedupWindowMs = if (force) 800L else 60_000L,
            flushCurrent = force
        )
    }

    private suspend fun waitWithPauseSupport(durationMs: Long) {
        var remaining = durationMs
        while (remaining > 0 && isRunning && !isPaused) {
            val chunk = minOf(80L, remaining)
            delay(chunk)
            remaining -= chunk
        }
    }

    private suspend fun tapSnapshot(
        snapshot: ScreenNodeSnapshot,
        preferNodeClickFirst: Boolean = false,
        pauseOnRepeatedFailure: Boolean = true,
        enforceWindowBounds: Boolean = true
    ): Boolean {
        return tapAtPointOrNode(
            rawX = snapshot.tapX,
            rawY = snapshot.tapY,
            node = snapshot.node,
            preferNodeClickFirst = preferNodeClickFirst,
            pauseOnRepeatedFailure = pauseOnRepeatedFailure,
            enforceWindowBounds = enforceWindowBounds
        )
    }

    private suspend fun tapAtPointOrNode(
        rawX: Int,
        rawY: Int,
        node: AccessibilityNodeInfo?,
        preferNodeClickFirst: Boolean = false,
        pauseOnRepeatedFailure: Boolean = true,
        enforceWindowBounds: Boolean = true
    ): Boolean {
        if (enforceWindowBounds) {
            val wb = currentWindowBounds
            if (wb != null && !wb.isEmpty) {
                val safeRect = Rect(wb.left - 4, wb.top - 4, wb.right + 4, wb.bottom + 4)
                if (!safeRect.contains(rawX, rawY)) {
                    RobotStateStore.addLog("Tap voasakana (ivelan'ny fenêtre)", isError = true)
                    return tryClickNodeOrParent(node)
                }
            }
        }
        val pad = (8 * resources.displayMetrics.density).toInt()
        val overlayCovered = overlayManager?.getOverlayScreenBounds()?.let { r ->
            Rect(r.left - pad, r.top - pad, r.right + pad, r.bottom + pad).contains(rawX, rawY)
        } == true

        var succeeded = false
        if (preferNodeClickFirst) {
            succeeded = tryClickNodeOrParent(node)
        }

        if (!succeeded && overlayCovered) {
            overlayManager?.setTemporaryPassthrough(true)
            try {
                delay(80L)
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
            if (consecutiveFailedTaps >= 8) {
                consecutiveFailedTaps = 0
                RobotStateStore.addLog("Tsindry voasakana — mitohy", isError = true)
            }
        } else {
            consecutiveFailedTaps = 0
        }
        return succeeded
    }

    private fun tryClickNodeOrParent(node: AccessibilityNodeInfo?): Boolean {
        val (_, realHeight) = getRealScreenSize()
        val maxStrictHeight = (realHeight * 0.36f).toInt()
        val maxFallbackHeight = (realHeight * 0.14f).toInt()
        val rect = Rect()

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

        current = node
        depth = 0
        while (current != null && depth < 4) {
            val clicked = runCatching {
                current.getBoundsInScreen(rect)
                val compactSize = rect.height() <= maxFallbackHeight
                val hasClickAction = current.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK }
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
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, duration))
            .build()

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
                                cont.resume(false)
                            }
                        }
                    },
                    null
                )
                if (!dispatched && !resumed) {
                    resumed = true
                    cont.resume(false)
                }
            }
        } ?: false
    }

    private suspend fun performVerticalSwipe(
        screenWidth: Int,
        screenHeight: Int,
        startYFraction: Float,
        endYFraction: Float,
        durationMs: Long,
        winBounds: Rect? = null,
        xFraction: Float = 0.62f
    ): Boolean {
        val wb = winBounds ?: Rect(0, 0, screenWidth, screenHeight)
        val x = wb.left + (wb.width() * xFraction)
        val startY = (wb.top + (wb.height() * startYFraction)).coerceIn(wb.top + 16f, wb.bottom - 16f)
        val endY = (wb.top + (wb.height() * endYFraction)).coerceIn(wb.top + 16f, wb.bottom - 16f)

        val swipeBand = Rect(
            (x - 24f).toInt(),
            minOf(startY, endY).toInt() - 16,
            (x + 24f).toInt(),
            maxOf(startY, endY).toInt() + 16
        )
        val overlayCovered = overlayManager?.getOverlayScreenBounds()?.let { Rect.intersects(it, swipeBand) } == true

        if (overlayCovered) overlayManager?.setTemporaryPassthrough(true)
        return try {
            if (overlayCovered) delay(70L)
            val path = Path().apply {
                moveTo(x, startY)
                lineTo(x, endY)
            }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
                .build()
            withTimeoutOrNull(durationMs + 1500L) {
                suspendCoroutine<Boolean> { cont ->
                    var resumed = false
                    val ok = dispatchGesture(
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
                                    cont.resume(false)
                                }
                            }
                        },
                        null
                    )
                    if (!ok && !resumed) {
                        resumed = true
                        cont.resume(false)
                    }
                }
            } ?: false
        } finally {
            if (overlayCovered) overlayManager?.setTemporaryPassthrough(false)
        }
    }

    private fun collectSmartNodes(
        root: AccessibilityNodeInfo?,
        screenWidth: Int,
        screenHeight: Int,
        winBounds: Rect
    ): List<ScreenNodeSnapshot> {
        val nodes = AccessibilityNodeFinder.collectVisibleNodes(root)
        if (!AccessibilityNodeFinder.isOnPrSocialPage(nodes) ||
            (AccessibilityNodeFinder.findInstagramTaskRow(nodes, screenHeight, screenWidth, winBounds) == null &&
                !AccessibilityNodeFinder.isTaskModalOpen(nodes) &&
                AccessibilityNodeFinder.findPrSocialBottomTab(nodes, "solde", screenHeight, screenWidth, winBounds) == null)
        ) {
            val fallbackNodes = AccessibilityNodeFinder.collectVisibleNodes(
                root = root,
                allowScreenBoundsFallback = true,
                screenWidth = screenWidth,
                screenHeight = screenHeight
            )
            if (fallbackNodes.size > nodes.size) return fallbackNodes
        }
        return nodes
    }

    private fun findActiveChooserWindow(): Pair<AccessibilityNodeInfo, Rect>? {
        val (realW, realH) = getRealScreenSize()
        val fallbackRect = Rect(0, 0, realW, realH)
        return runCatching {
            windows.orEmpty().firstNotNullOfOrNull { win ->
                val root = win.root ?: return@firstNotNullOfOrNull null
                val pkg = root.packageName?.toString().orEmpty()
                if (pkg == "android" || pkg.contains("intentresolver") || pkg.contains("resolver")) {
                    val rect = Rect()
                    val ok = runCatching { win.getBoundsInScreen(rect) }.isSuccess
                    root to (if (ok && !rect.isEmpty) rect else fallbackRect)
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    private fun findChromeWindow(): Pair<AccessibilityNodeInfo, Rect>? {
        val (realW, realH) = getRealScreenSize()
        val fallbackRect = Rect(0, 0, realW, realH)
        val matchingWin = runCatching {
            windows.orEmpty().firstOrNull { win ->
                val winRoot = win.root ?: return@firstOrNull false
                val pkg = winRoot.packageName?.toString().orEmpty()
                win.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                    winRoot.childCount > 0 &&
                    isChromePackage(pkg)
            }
        }.getOrNull()

        if (matchingWin != null) {
            val root = matchingWin.root ?: return null
            val rect = Rect()
            val ok = runCatching { matchingWin.getBoundsInScreen(rect) }.isSuccess
            val validRect = if (ok && !rect.isEmpty && rect.width() > 80 && rect.height() > 80) rect else fallbackRect
            return root to validRect
        }

        val active = rootInActiveWindow ?: return null
        val activePkg = active.packageName?.toString().orEmpty()
        if (isChromePackage(activePkg)) {
            val rect = Rect()
            val ok = runCatching { active.getBoundsInScreen(rect) }.isSuccess
            val validRect = if (ok && !rect.isEmpty && rect.width() > 80 && rect.height() > 80) rect else fallbackRect
            return active to validRect
        }
        return null
    }

    private fun findInstagramAppWindow(): Pair<AccessibilityNodeInfo, Rect>? {
        val (realW, realH) = getRealScreenSize()
        val fallbackRect = Rect(0, 0, realW, realH)
        val appWindows = runCatching {
            windows.orEmpty().filter { win ->
                val winRoot = win.root ?: return@filter false
                val pkg = winRoot.packageName?.toString().orEmpty()
                win.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                    winRoot.childCount > 0 &&
                    isInstagramAppPackage(pkg)
            }
        }.getOrDefault(emptyList())

        val preferred = appWindows.firstOrNull {
            it.root?.packageName?.toString() == "com.instagram.lite"
        } ?: appWindows.firstOrNull()

        if (preferred != null) {
            val root = preferred.root ?: return null
            val rect = Rect()
            val ok = runCatching { preferred.getBoundsInScreen(rect) }.isSuccess
            val validRect = if (ok && !rect.isEmpty && rect.width() > 80 && rect.height() > 80) rect else fallbackRect
            return root to validRect
        }

        val active = rootInActiveWindow ?: return null
        val activePkg = active.packageName?.toString().orEmpty()
        if (isInstagramAppPackage(activePkg)) {
            val rect = Rect()
            val ok = runCatching { active.getBoundsInScreen(rect) }.isSuccess
            val validRect = if (ok && !rect.isEmpty && rect.width() > 80 && rect.height() > 80) rect else fallbackRect
            return active to validRect
        }
        return null
    }

    private fun isInstagramAppForeground(): Boolean {
        val activePkg = rootInActiveWindow?.packageName?.toString().orEmpty()
        if (isInstagramAppPackage(activePkg)) return true
        return runCatching {
            windows.orEmpty().any { win ->
                val pkg = win.root?.packageName?.toString().orEmpty()
                win.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                    isInstagramAppPackage(pkg) &&
                    (win.isFocused || win.isActive)
            }
        }.getOrDefault(false)
    }

    private fun launchChrome() {
        val packages = listOf(
            "org.mozilla.firefox",
            "org.mozilla.fenix",
            "org.mozilla.firefox_beta",
            "org.mozilla.focus",
            "org.mozilla.fennec_fdroid"
        )
        for (pkg in packages) {
            val intent = packageManager.getLaunchIntentForPackage(pkg)
            if (intent != null) {
                intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                if (runCatching { startActivity(intent) }.isSuccess) return
            }
        }
    }

    private fun getRealScreenSize(): Pair<Int, Int> {
        val wm = getSystemService(WINDOW_SERVICE) as? WindowManager
        if (wm != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val b = wm.maximumWindowMetrics.bounds
                if (b.width() > 0 && b.height() > 0) return b.width() to b.height()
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

    private fun isInstagramAppPackage(pkg: String): Boolean {
        return pkg == "com.instagram.lite" || pkg == "com.instagram.android"
    }

    private fun isChromePackage(pkg: String): Boolean {
        return pkg == "org.mozilla.firefox" ||
            pkg == "org.mozilla.fenix" ||
            pkg == "org.mozilla.firefox_beta" ||
            pkg == "org.mozilla.focus" ||
            pkg == "org.mozilla.fennec_fdroid"
    }
}
