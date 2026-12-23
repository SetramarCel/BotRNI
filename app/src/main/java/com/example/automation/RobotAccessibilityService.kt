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
import com.example.data.BrowserProfileMode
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

    private var chromeOverlay: FloatingOverlayManager? = null
    private var firefoxOverlay: FloatingOverlayManager? = null
    private var voiceEngine: RobotVoiceEngine? = null

    private var currentConfig = RobotConfig()
    private var coordinatorJob: Job? = null

    private val chromeLane = BrowserLaneState(RobotTarget.CHROME)
    private val firefoxLane = BrowserLaneState(RobotTarget.FIREFOX)
    private var nextTurnIsFirefox = false

    @Volatile
    private var lastCreatorVoiceSpokenAtMs = 0L
    @Volatile
    private var lastOpenedIgLinkTarget: RobotTarget? = null
    @Volatile
    private var lastOpenedIgLinkAtMs: Long = 0L
    private var lastBrowserProfileMode: BrowserProfileMode? = null

    private class BrowserLaneState(val target: RobotTarget) {
        @Volatile
        var isRunning: Boolean = false
        @Volatile
        var isPaused: Boolean = false

        var hasVisitedInstagramForCurrentTask: Boolean = false
        var expectedInstagramUsername: String? = null
        var currentTaskKind: InstagramTaskKind = InstagramTaskKind.FOLLOW
        var instagramEnteredAtMs: Long = 0L
        var returnedToBrowserAtMs: Long = 0L
        var hasWaitedPostFollowVerifyDelay: Boolean = false

        var waitingSinceMs: Long = 0L
        var lastLoggedWaitingMsg: String = ""
        var scrollAttemptsOnTaskList: Int = 0
        var refreshAttemptsOnTaskList: Int = 0
        var soldeTachesCycleCount: Int = 0
        var lastActionKey: String = ""
        var sameActionAttempts: Int = 0
        var countedNextTaskScreen: Boolean = false

        var prSocialTabCountBeforeLink: Int = 1
        var protectionPauseUntilMs: Long = 0L
        var nextEligibleStepAtMs: Long = 0L
        var consecutiveFailedTaps: Int = 0
        var lastPauseDisplaySec: Long = -1L
        var currentWindowBounds: Rect? = null
        var igProfileConfirmed: Boolean = false
        var igScrollAttempts: Int = 0

        fun resetProgress() {
            hasVisitedInstagramForCurrentTask = false
            expectedInstagramUsername = null
            currentTaskKind = InstagramTaskKind.FOLLOW
            instagramEnteredAtMs = 0L
            returnedToBrowserAtMs = 0L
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
        }
    }

    private fun laneFor(target: RobotTarget): BrowserLaneState = when (target) {
        RobotTarget.CHROME -> chromeLane
        RobotTarget.FIREFOX -> firefoxLane
    }

    private fun userName(): String = currentConfig.userDisplayName.ifBlank { "R'Nirina Marcel" }

    companion object {
        private const val CREATOR_VOICE_REPEAT_INTERVAL_MS = 180_000L
        private const val ACCOUNT_PROTECTION_EXTRA_SECONDS = 60L
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        preferencesRepository = RobotPreferencesRepository(applicationContext)
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        chromeOverlay = FloatingOverlayManager(
            context = this,
            windowManager = wm,
            target = RobotTarget.CHROME,
            initialYDp = 64,
            showMicButton = true
        )
        firefoxOverlay = FloatingOverlayManager(
            context = this,
            windowManager = wm,
            target = RobotTarget.FIREFOX,
            initialYDp = 64,
            showMicButton = true
        )
        voiceEngine = RobotVoiceEngine(applicationContext)

        RobotStateStore.setServiceConnected(true)
        RobotStateStore.addLog("Service connecté — Chrome/Firefox + App Instagram (flottant tokana)")

        serviceScope.launch {
            preferencesRepository.configFlow.collect { config ->
                val modeChanged = lastBrowserProfileMode != config.browserProfileMode
                lastBrowserProfileMode = config.browserProfileMode
                currentConfig = config
                voiceEngine?.isVoiceEnabled = config.voiceEnabled
                if (modeChanged) {
                    selectTarget(targetForMode(config.browserProfileMode), fromConfig = true)
                } else {
                    syncOverlayVisibility()
                }
                updateKeepScreenOn()
            }
        }

        serviceScope.launch {
            RobotStateStore.chromeState.collect { laneState ->
                chromeOverlay?.renderState(laneState)
                updateKeepScreenOn()
            }
        }

        serviceScope.launch {
            RobotStateStore.firefoxState.collect { laneState ->
                firefoxOverlay?.renderState(laneState)
                updateKeepScreenOn()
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
        stopAllLanes("Service interrompu par le système", speakStop = false)
    }

    override fun onDestroy() {
        stopAllLanes("Service arrêté", speakStop = false)
        voiceEngine?.shutdown()
        voiceEngine = null
        chromeOverlay?.remove()
        chromeOverlay = null
        firefoxOverlay?.remove()
        firefoxOverlay = null
        RobotStateStore.setServiceConnected(false)
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun targetForMode(mode: BrowserProfileMode): RobotTarget = when (mode) {
        BrowserProfileMode.CHROME_AND_IG_LITE -> RobotTarget.CHROME
        BrowserProfileMode.FIREFOX_AND_IG_LITE -> RobotTarget.FIREFOX
    }

    private fun syncOverlayVisibility() {
        if (!currentConfig.showFloatingOverlay) {
            chromeOverlay?.setVisible(false)
            firefoxOverlay?.setVisible(false)
            return
        }
        val selected = RobotStateStore.selectedTarget.value
        chromeOverlay?.setVisible(selected == RobotTarget.CHROME)
        firefoxOverlay?.setVisible(selected == RobotTarget.FIREFOX)
    }

    private fun selectTarget(target: RobotTarget, fromConfig: Boolean = false) {
        val other = if (target == RobotTarget.CHROME) RobotTarget.FIREFOX else RobotTarget.CHROME
        val otherLane = laneFor(other)
        if (otherLane.isRunning && !otherLane.isPaused) {
            pauseLane(other)
        }
        val changed = RobotStateStore.selectedTarget.value != target
        RobotStateStore.setSelectedTarget(target)
        syncOverlayVisibility()
        updateKeepScreenOn()
        if (!fromConfig && changed) {
            RobotStateStore.addLog("Flottant voafidy: ${target.displayName} + App Instagram")
        }
    }

    private fun handleCommand(command: RobotCommand) {
        when (command) {
            is RobotCommand.SelectTarget -> selectTarget(command.target)
            is RobotCommand.StartOrResume -> startOrResumeLane(command.target)
            is RobotCommand.Pause -> pauseLane(command.target)
            is RobotCommand.Stop -> stopLane(command.target, "Arrêté par l'utilisateur")
            RobotCommand.StartAll -> startOrResumeLane(RobotStateStore.selectedTarget.value)
            RobotCommand.PauseAll -> {
                pauseLane(RobotTarget.CHROME)
                pauseLane(RobotTarget.FIREFOX)
            }
            RobotCommand.StopAll -> stopAllLanes("Robot arrêté", speakStop = true)
            RobotCommand.ShowOverlays -> syncOverlayVisibility()
            RobotCommand.HideOverlays -> {
                chromeOverlay?.remove()
                firefoxOverlay?.remove()
            }
        }
    }

    private fun startOrResumeLane(target: RobotTarget) {
        selectTarget(target)
        val lane = laneFor(target)
        if (lane.isRunning && !lane.isPaused) return

        if (lane.isRunning && lane.isPaused) {
            lane.isPaused = false
            lane.nextEligibleStepAtMs = 0L
            RobotStateStore.updateLaneState(
                target = target,
                status = RobotRunStatus.RUNNING,
                detail = "Reprise…"
            )
            RobotStateStore.addLog("${target.shortLabel}: reprise (App Instagram)")
            speakCreatorNotice(force = false)
            updateKeepScreenOn()
            ensureCoordinatorRunning()
            return
        }

        lane.resetProgress()
        lane.isRunning = true
        lane.isPaused = false
        RobotStateStore.resetLaneCompleted(target)
        RobotStateStore.updateLaneState(
            target = target,
            status = RobotRunStatus.RUNNING,
            step = WorkflowStep.IDLE,
            detail = "Démarrage (${target.shortLabel} + App IG)…"
        )
        RobotStateStore.addLog("${target.displayName} démarré (App Instagram)")
        speakCreatorNotice(force = true)

        // Open browser automatically if neither browser nor Instagram app is visible yet
        if (findWindowForLane(target) == null && findInstagramAppWindow() == null) {
            launchBrowser(target)
            lane.nextEligibleStepAtMs = System.currentTimeMillis() + 900L
        }

        updateKeepScreenOn()
        ensureCoordinatorRunning()
    }

    private fun pauseLane(target: RobotTarget) {
        val lane = laneFor(target)
        if (!lane.isRunning) return
        lane.isPaused = true
        RobotStateStore.updateLaneState(
            target = target,
            status = RobotRunStatus.PAUSED,
            detail = "En pause — ▶ Reprendre"
        )
        RobotStateStore.addLog("${target.shortLabel}: en pause")
        updateKeepScreenOn()
    }

    private fun stopLane(target: RobotTarget, reason: String) {
        val lane = laneFor(target)
        lane.isRunning = false
        lane.isPaused = false
        lane.resetProgress()
        RobotStateStore.updateLaneState(
            target = target,
            status = RobotRunStatus.IDLE,
            step = WorkflowStep.IDLE,
            detail = reason
        )
        RobotStateStore.addLog("${target.shortLabel}: $reason")
        if (!chromeLane.isRunning && !firefoxLane.isRunning) {
            voiceEngine?.stopSpeaking()
            coordinatorJob?.cancel()
            coordinatorJob = null
        }
        updateKeepScreenOn()
    }

    private fun stopAllLanes(reason: String, speakStop: Boolean) {
        chromeLane.isRunning = false
        chromeLane.isPaused = false
        chromeLane.resetProgress()
        firefoxLane.isRunning = false
        firefoxLane.isPaused = false
        firefoxLane.resetProgress()
        if (speakStop) {
            voiceEngine?.stopSpeaking()
        }
        coordinatorJob?.cancel()
        coordinatorJob = null
        RobotStateStore.updateLaneState(
            target = RobotTarget.CHROME,
            status = RobotRunStatus.IDLE,
            step = WorkflowStep.IDLE,
            detail = reason
        )
        RobotStateStore.updateLaneState(
            target = RobotTarget.FIREFOX,
            status = RobotRunStatus.IDLE,
            step = WorkflowStep.IDLE,
            detail = reason
        )
        RobotStateStore.addLog(reason)
        updateKeepScreenOn()
    }

    private fun updateKeepScreenOn() {
        val selected = RobotStateStore.selectedTarget.value
        val chromeActive = selected == RobotTarget.CHROME && chromeLane.isRunning && !chromeLane.isPaused
        val firefoxActive = selected == RobotTarget.FIREFOX && firefoxLane.isRunning && !firefoxLane.isPaused
        chromeOverlay?.setKeepScreenOn(chromeActive)
        firefoxOverlay?.setKeepScreenOn(firefoxActive)
    }

    private fun ensureCoordinatorRunning() {
        if (coordinatorJob?.isActive == true) return
        coordinatorJob = serviceScope.launch {
            try {
                runCoordinatorLoop()
            } catch (_: CancellationException) {
                // Normal stop
            } catch (e: Exception) {
                RobotStateStore.addLog("Erreur moteur: ${e.message}", isError = true)
            }
        }
    }

    private suspend fun runCoordinatorLoop() {
        while (chromeLane.isRunning || firefoxLane.isRunning) {
            val chromeActive = chromeLane.isRunning && !chromeLane.isPaused
            val firefoxActive = firefoxLane.isRunning && !firefoxLane.isPaused

            if (!chromeActive && !firefoxActive) {
                delay(120L)
                continue
            }

            speakCreatorNotice(force = false)

            // Fair round-robin turn selection between active lanes (prevents gesture collisions)
            val chosenLane = when {
                chromeActive && !firefoxActive -> chromeLane
                firefoxActive && !chromeActive -> firefoxLane
                nextTurnIsFirefox -> {
                    nextTurnIsFirefox = false
                    firefoxLane
                }
                else -> {
                    nextTurnIsFirefox = true
                    chromeLane
                }
            }

            val now = System.currentTimeMillis()
            if (chosenLane.nextEligibleStepAtMs > now) {
                // Try the other lane if it's ready right now!
                val otherLane = if (chosenLane === chromeLane) firefoxLane else chromeLane
                if (otherLane.isRunning && !otherLane.isPaused && otherLane.nextEligibleStepAtMs <= now) {
                    safeStepLane(otherLane)
                } else {
                    delay(minOf(90L, (chosenLane.nextEligibleStepAtMs - now).coerceAtLeast(35L)))
                }
                continue
            }

            safeStepLane(chosenLane)
            // Small yield so both lanes stay responsive & gestures never clash
            delay(55L)
        }
    }

    private suspend fun safeStepLane(lane: BrowserLaneState) {
        if (!lane.isRunning || lane.isPaused) return
        try {
            stepLane(lane)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            RobotStateStore.addLog(
                "${lane.target.shortLabel}: olana kely (${e.message ?: "node"}) — mitohy",
                isError = true
            )
            lane.nextEligibleStepAtMs = System.currentTimeMillis() + 260L
        }
    }

    private suspend fun stepLane(lane: BrowserLaneState) {
        if (lane.target != RobotStateStore.selectedTarget.value) {
            pauseLane(lane.target)
            return
        }
        val tag = lane.target.shortLabel
        val maxTasks = currentConfig.maxTasksPerRun
        val completed = RobotStateStore.getLaneState(lane.target).sessionCompleted
        if (maxTasks > 0 && completed >= maxTasks) {
            stopLane(lane.target, "Terminé : $maxTasks tâches effectuées")
            return
        }

        // Check per-lane account protection pause countdown first (independent of the other robot!)
        if (lane.protectionPauseUntilMs > 0L) {
            val remainingMs = lane.protectionPauseUntilMs - System.currentTimeMillis()
            if (remainingMs > 0L) {
                val remainingSec = (remainingMs + 999L) / 1000L
                if (remainingSec != lane.lastPauseDisplaySec) {
                    lane.lastPauseDisplaySec = remainingSec
                    RobotStateStore.updateLaneState(
                        target = lane.target,
                        status = RobotRunStatus.WAITING_LOADING,
                        step = WorkflowStep.IDLE,
                        detail = "Pause compte — ${formatCooldownDuration(remainingSec)}"
                    )
                }
                lane.nextEligibleStepAtMs = System.currentTimeMillis() + 900L
                return
            }

            val pm = getSystemService(POWER_SERVICE) as? PowerManager
            val km = getSystemService(KEYGUARD_SERVICE) as? KeyguardManager
            val screenOffOrLocked = (pm != null && !pm.isInteractive) || (km != null && km.isKeyguardLocked)
            if (screenOffOrLocked) {
                RobotStateStore.updateLaneState(
                    target = lane.target,
                    status = RobotRunStatus.WAITING_LOADING,
                    detail = "Pause tapitra — sokafy ny écran"
                )
                lane.nextEligibleStepAtMs = System.currentTimeMillis() + 600L
                return
            }

            lane.protectionPauseUntilMs = 0L
            lane.lastPauseDisplaySec = -1L
            RobotStateStore.addLog("$tag: tapitra ny pause (+60s) — manavao pejy")
            val winPair = findWindowForLane(lane.target)
            if (winPair != null) {
                val (root, wb) = winPair
                val (rw, rh) = getRealScreenSize()
                val dm = resources.displayMetrics
                val nodes = collectSmartNodes(root, rw, rh, wb)
                val soldeAfter = AccessibilityNodeFinder.findPrSocialBottomTab(nodes, "solde", rh, rw, wb)
                val tachesAfter = AccessibilityNodeFinder.findPrSocialBottomTab(nodes, "taches", rh, rw, wb)
                if (soldeAfter != null || tachesAfter != null) {
                    refreshViaSoldeAndTaches(lane, rw, rh, dm.density, soldeAfter, tachesAfter, false, wb)
                } else {
                    refreshPrSocial(lane, nodes, rw, rh, false, wb)
                }
            }
            return
        }

        val (realW, realH) = getRealScreenSize()
        val dm = resources.displayMetrics

        // 0. Check if Android opened an "Ouvrir avec" chooser — pick Instagram Lite (or Instagram)
        val chooserPair = findActiveChooserWindow()
        val recentChooserOwner = if (System.currentTimeMillis() - lastOpenedIgLinkAtMs <= 8000L) {
            lastOpenedIgLinkTarget
        } else {
            null
        }
        if (chooserPair != null && (recentChooserOwner == null || recentChooserOwner == lane.target)) {
            val (cRoot, cBounds) = chooserPair
            val chooserNodes = AccessibilityNodeFinder.collectVisibleNodes(cRoot)
            val chooserTarget = AccessibilityNodeFinder.findAppChooserInstagram(chooserNodes)
            if (chooserTarget != null) {
                RobotStateStore.updateLaneState(
                    target = lane.target,
                    status = RobotRunStatus.RUNNING,
                    step = WorkflowStep.OPEN_INSTAGRAM,
                    detail = "Ouverture ${chooserTarget.combinedLabel.ifBlank { "App Instagram" }}…"
                )
                RobotStateStore.addLog("$tag: misafidy ${chooserTarget.combinedLabel.ifBlank { "App Instagram" }}")
                tapSnapshot(lane, chooserTarget, enforceWindowBounds = false)
                lastOpenedIgLinkTarget = null
                lastOpenedIgLinkAtMs = 0L
                lane.nextEligibleStepAtMs = System.currentTimeMillis() + 650L
                return
            }
            if (cBounds.isEmpty) return
        }

        // 0B. Handle native Instagram App (Instagram Lite / Instagram) when open
        val igAppPair = findInstagramAppWindow()
        val browserPairQuick = findWindowForLane(lane.target)
        val igAppForeground = isInstagramAppForeground()
        if (igAppPair != null) {
            val justOpenedLink = (System.currentTimeMillis() - lastOpenedIgLinkAtMs <= 20_000L) &&
                (lastOpenedIgLinkTarget == null || lastOpenedIgLinkTarget == lane.target)
            val shouldAutomateIgApp = !lane.hasVisitedInstagramForCurrentTask && (
                igAppForeground ||
                    browserPairQuick == null ||
                    lane.instagramEnteredAtMs > 0L ||
                    justOpenedLink
                )
            if (shouldAutomateIgApp) {
                val (igRoot, igBounds) = igAppPair
                lane.currentWindowBounds = Rect(igBounds)
                val igNodes = collectSmartNodes(igRoot, realW, realH, igBounds)
                lane.scrollAttemptsOnTaskList = 0
                lane.refreshAttemptsOnTaskList = 0
                lane.lastActionKey = ""
                lane.sameActionAttempts = 0
                lane.countedNextTaskScreen = false
                if (lane.instagramEnteredAtMs == 0L) {
                    lane.instagramEnteredAtMs = System.currentTimeMillis()
                }

                val isLikeMode = lane.currentTaskKind == InstagramTaskKind.LIKE ||
                    (lane.expectedInstagramUsername == null &&
                        AccessibilityNodeFinder.isInstagramReelsOrPostScreen(igNodes, realW, realH, igBounds))
                val handled = if (isLikeMode) {
                    lane.currentTaskKind = InstagramTaskKind.LIKE
                    handleInstagramWebLikeScreen(
                        lane = lane,
                        root = igRoot,
                        nodes = igNodes,
                        screenWidth = realW,
                        screenHeight = realH,
                        density = dm.density,
                        winBounds = igBounds,
                        fromInstagramApp = true
                    )
                } else {
                    handleInstagramWebFollowScreen(
                        lane = lane,
                        nodes = igNodes,
                        screenWidth = realW,
                        screenHeight = realH,
                        winBounds = igBounds,
                        fromInstagramApp = true
                    )
                }

                if (handled) {
                    lane.waitingSinceMs = 0L
                    lane.lastLoggedWaitingMsg = ""
                } else {
                    if (lane.waitingSinceMs == 0L) lane.waitingSinceMs = System.currentTimeMillis()
                    val elapsedSec = (System.currentTimeMillis() - lane.waitingSinceMs) / 1000L
                    RobotStateStore.updateLaneState(
                        target = lane.target,
                        status = RobotRunStatus.WAITING_LOADING,
                        step = WorkflowStep.WAIT_AND_SUIVRE,
                        detail = "App IG chargement (${elapsedSec}s)…"
                    )
                    if (AccessibilityNodeFinder.isInstagramProfileUnavailable(igNodes)) {
                        lane.waitingSinceMs = 0L
                        handleBrokenInstagramWebProfile(lane, realW, realH, igBounds, fromInstagramApp = true)
                    } else {
                        lane.nextEligibleStepAtMs = System.currentTimeMillis() + 200L
                    }
                }
                return
            } else if (lane.hasVisitedInstagramForCurrentTask && browserPairQuick == null) {
                returnToBrowserFromInstagramApp(lane)
                return
            }
        }

        // 1. Locate THIS lane's dedicated browser window (Chrome vs Firefox — strictly isolated!)
        val windowPair = browserPairQuick
        if (windowPair == null) {
            val pm = getSystemService(POWER_SERVICE) as? PowerManager
            val km = getSystemService(KEYGUARD_SERVICE) as? KeyguardManager
            val screenLocked = (pm != null && !pm.isInteractive) || (km != null && km.isKeyguardLocked)
            if (lane.waitingSinceMs == 0L) lane.waitingSinceMs = System.currentTimeMillis()
            val elapsedSec = (System.currentTimeMillis() - lane.waitingSinceMs) / 1000L

            RobotStateStore.updateLaneState(
                target = lane.target,
                status = RobotRunStatus.WAITING_LOADING,
                detail = if (screenLocked) {
                    "Écran mikatona"
                } else {
                    "$tag tsy hita — sokafy (split-screen) ${elapsedSec}s"
                }
            )
            // Only auto-relaunch if the OTHER lane isn't actively occupying full-screen
            val otherLane = if (lane === chromeLane) firefoxLane else chromeLane
            val otherActive = otherLane.isRunning && !otherLane.isPaused
            if (!screenLocked && !otherActive && elapsedSec >= 4L) {
                RobotStateStore.addLog("$tag: fanokafana indray")
                launchBrowser(lane.target)
                lane.waitingSinceMs = System.currentTimeMillis()
            }
            lane.nextEligibleStepAtMs = System.currentTimeMillis() + 500L
            return
        }

        val (root, winBounds) = windowPair
        lane.currentWindowBounds = Rect(winBounds)
        val nodes = collectSmartNodes(root, realW, realH, winBounds)

        // 2. If THIS browser's tab tray is open, close Instagram Web tab or pick pr.social tab
        if (AccessibilityNodeFinder.isBrowserTabTrayOpen(nodes)) {
            lane.waitingSinceMs = 0L
            val closeIgBtn = AccessibilityNodeFinder.findBrowserCloseInstagramTabInTray(nodes, realH, winBounds)
            val prTab = AccessibilityNodeFinder.findBrowserPrSocialTabInTray(nodes)
            when {
                closeIgBtn != null -> {
                    RobotStateStore.addLog("$tag: fanidiana onglet Instagram")
                    tapSnapshot(lane, closeIgBtn, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
                }
                prTab != null -> {
                    RobotStateStore.addLog("$tag: miverina onglet pr.social")
                    tapSnapshot(lane, prTab, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
                }
                else -> {
                    performSafeBack(lane, nodes, realW, realH, winBounds)
                }
            }
            lane.nextEligibleStepAtMs = System.currentTimeMillis() + 340L
            return
        }

        // 3. Inside Instagram Web tab (BOTH Chrome AND Firefox stay in-browser — NO Instagram APK!)
        if (AccessibilityNodeFinder.isBrowserOnInstagramWebPage(nodes, realH, winBounds)) {
            lane.scrollAttemptsOnTaskList = 0
            lane.refreshAttemptsOnTaskList = 0
            lane.lastActionKey = ""
            lane.sameActionAttempts = 0
            lane.countedNextTaskScreen = false
            if (lane.instagramEnteredAtMs == 0L) {
                lane.instagramEnteredAtMs = System.currentTimeMillis()
            }

            // Dismiss "Ouvrir l'app" / "Pas maintenant" / "Continuer sur le web" popups
            val dismissBtn = AccessibilityNodeFinder.findInstagramWebDismissPopupButton(nodes, realH, winBounds)
            if (dismissBtn != null) {
                RobotStateStore.addLog("$tag IG Web: manidy popup")
                tapSnapshot(lane, dismissBtn, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
                lane.nextEligibleStepAtMs = System.currentTimeMillis() + 260L
                return
            }

            val isLikeMode = lane.currentTaskKind == InstagramTaskKind.LIKE ||
                (lane.expectedInstagramUsername == null &&
                    AccessibilityNodeFinder.isInstagramReelsOrPostScreen(nodes, realW, realH, winBounds))
            val handled = if (isLikeMode) {
                lane.currentTaskKind = InstagramTaskKind.LIKE
                handleInstagramWebLikeScreen(lane, root, nodes, realW, realH, dm.density, winBounds)
            } else {
                handleInstagramWebFollowScreen(lane, nodes, realW, realH, winBounds)
            }

            if (handled) {
                lane.waitingSinceMs = 0L
                lane.lastLoggedWaitingMsg = ""
            } else {
                if (lane.waitingSinceMs == 0L) lane.waitingSinceMs = System.currentTimeMillis()
                val elapsedSec = (System.currentTimeMillis() - lane.waitingSinceMs) / 1000L
                RobotStateStore.updateLaneState(
                    target = lane.target,
                    status = RobotRunStatus.WAITING_LOADING,
                    step = WorkflowStep.WAIT_AND_SUIVRE,
                    detail = "IG Web chargement (${elapsedSec}s)…"
                )
                if (AccessibilityNodeFinder.isInstagramProfileUnavailable(nodes)) {
                    lane.waitingSinceMs = 0L
                    handleBrokenInstagramWebProfile(lane, realW, realH, winBounds)
                } else {
                    lane.nextEligibleStepAtMs = System.currentTimeMillis() + 180L
                }
            }
            return
        } else {
            // Remember current tab count while on pr.social inside THIS browser
            lane.instagramEnteredAtMs = 0L
            lane.igProfileConfirmed = false
            lane.igScrollAttempts = 0
            val tabBtn = AccessibilityNodeFinder.findBrowserTabSwitcherButton(nodes, realW, realH, winBounds)
            val parsedCount = AccessibilityNodeFinder.parseBrowserTabCount(tabBtn)
            if (parsedCount != null && parsedCount > 0) {
                lane.prSocialTabCountBeforeLink = parsedCount
            }
        }

        // 4. On pr.social inside THIS browser (mobile OR desktop "version ordinateur")
        if (!AccessibilityNodeFinder.isOnPrSocialPage(nodes)) {
            if (lane.waitingSinceMs == 0L) lane.waitingSinceMs = System.currentTimeMillis()
            val elapsedSec = (System.currentTimeMillis() - lane.waitingSinceMs) / 1000L
            RobotStateStore.updateLaneState(
                target = lane.target,
                status = RobotRunStatus.WAITING_LOADING,
                detail = "Miandry pr.social ao amin'ny $tag (${elapsedSec}s)…"
            )
            lane.nextEligibleStepAtMs = System.currentTimeMillis() + 300L
            return
        }

        // Skip Commentaire modal completely
        if (AccessibilityNodeFinder.isCommentTaskModalOpen(nodes)) {
            lane.waitingSinceMs = 0L
            lane.lastLoggedWaitingMsg = ""
            lane.scrollAttemptsOnTaskList = 0
            lane.refreshAttemptsOnTaskList = 0
            lane.countedNextTaskScreen = false
            lane.hasVisitedInstagramForCurrentTask = false
            lane.expectedInstagramUsername = null
            lane.returnedToBrowserAtMs = 0L
            lane.hasWaitedPostFollowVerifyDelay = false
            lane.lastActionKey = ""
            lane.sameActionAttempts = 0
            lane.currentTaskKind = InstagramTaskKind.FOLLOW

            RobotStateStore.updateLaneState(
                target = lane.target,
                status = RobotRunStatus.WAITING_LOADING,
                step = WorkflowStep.IDLE,
                detail = "Commentaire — miala…"
            )
            RobotStateStore.addLog("$tag: commentaire hita — miala")

            val cancelBtn = AccessibilityNodeFinder.findCancelTaskButton(nodes)
            val startBtnNow = AccessibilityNodeFinder.findStartTaskButton(nodes)
            val countdownNow = AccessibilityNodeFinder.isStartTaskCountdownActive(nodes)
            val soldeTabBefore = AccessibilityNodeFinder.findPrSocialBottomTab(nodes, "solde", realH, realW, winBounds)
            val tachesTabBefore = AccessibilityNodeFinder.findPrSocialBottomTab(nodes, "taches", realH, realW, winBounds)

            when {
                cancelBtn != null && startBtnNow == null && !countdownNow -> {
                    tapSnapshot(lane, cancelBtn, preferNodeClickFirst = false, pauseOnRepeatedFailure = false)
                    lane.nextEligibleStepAtMs = System.currentTimeMillis() + 320L
                }
                soldeTabBefore != null || tachesTabBefore != null -> {
                    lane.soldeTachesCycleCount++
                    refreshViaSoldeAndTaches(
                        lane = lane,
                        screenWidth = realW,
                        screenHeight = realH,
                        density = dm.density,
                        soldeTab = soldeTabBefore,
                        tachesTab = tachesTabBefore,
                        preferDomClick = (lane.soldeTachesCycleCount % 2 == 0),
                        winBounds = winBounds
                    )
                }
                else -> {
                    performSafeBack(lane, nodes, realW, realH, winBounds)
                    lane.nextEligibleStepAtMs = System.currentTimeMillis() + 380L
                }
            }
            return
        }

        AccessibilityNodeFinder.detectChromeTaskKind(nodes)?.let { detected ->
            lane.currentTaskKind = detected
        }

        // Priority A: "Tâche suivante →"
        val nextTaskBtn = AccessibilityNodeFinder.findNextTaskButton(nodes)
        if (nextTaskBtn != null) {
            lane.waitingSinceMs = 0L
            lane.lastLoggedWaitingMsg = ""
            lane.scrollAttemptsOnTaskList = 0
            lane.refreshAttemptsOnTaskList = 0
            lane.hasVisitedInstagramForCurrentTask = false
            lane.expectedInstagramUsername = null
            lane.returnedToBrowserAtMs = 0L
            lane.hasWaitedPostFollowVerifyDelay = false
            lane.currentTaskKind = InstagramTaskKind.FOLLOW

            if (lane.lastActionKey != "next_task") {
                lane.lastActionKey = "next_task"
                lane.sameActionAttempts = 0
            }
            lane.sameActionAttempts++
            val preferDom = (lane.sameActionAttempts % 2 == 0)

            val spotsTaken = AccessibilityNodeFinder.isAllSpotsTaken(nodes)
            if (spotsTaken) {
                RobotStateStore.updateLaneState(
                    target = lane.target,
                    status = RobotRunStatus.RUNNING,
                    step = WorkflowStep.TAP_NEXT_TASK,
                    detail = "Places prises → Tâche suivante"
                )
            } else {
                if (!lane.countedNextTaskScreen) {
                    RobotStateStore.incrementLaneCompleted(lane.target)
                    preferencesRepository.incrementTotalCompletedTasks()
                    lane.countedNextTaskScreen = true
                }
                val countNow = RobotStateStore.getLaneState(lane.target).sessionCompleted
                RobotStateStore.updateLaneState(
                    target = lane.target,
                    status = RobotRunStatus.RUNNING,
                    step = WorkflowStep.TAP_NEXT_TASK,
                    detail = "Validé (#$countNow) → Suivante"
                )
                if (lane.sameActionAttempts == 1) {
                    RobotStateStore.addLog("$tag: tâche #$countNow validée!")
                }
            }

            tapSnapshot(lane, nextTaskBtn, preferNodeClickFirst = preferDom)
            lane.nextEligibleStepAtMs = System.currentTimeMillis() + 500L
            return
        }

        // Priority B: "Vérifier mon abonnement / J'aime" AFTER visiting Instagram Web
        val verifyBtn = AccessibilityNodeFinder.findVerifySubscriptionButton(nodes)
        if (verifyBtn != null && lane.hasVisitedInstagramForCurrentTask) {
            lane.waitingSinceMs = 0L
            lane.lastLoggedWaitingMsg = ""
            lane.scrollAttemptsOnTaskList = 0
            lane.countedNextTaskScreen = false

            if (!lane.hasWaitedPostFollowVerifyDelay) {
                val sinceReturnMs = if (lane.returnedToBrowserAtMs > 0L) {
                    System.currentTimeMillis() - lane.returnedToBrowserAtMs
                } else {
                    0L
                }
                val remainingWait = (1000L - sinceReturnMs).coerceIn(0L, 1000L)
                if (remainingWait > 0L) {
                    RobotStateStore.updateLaneState(
                        target = lane.target,
                        status = RobotRunStatus.WAITING_LOADING,
                        step = WorkflowStep.TAP_VERIFIER,
                        detail = "Miandry alohan'ny Vérifier…"
                    )
                    lane.nextEligibleStepAtMs = System.currentTimeMillis() + remainingWait
                    return
                }
                lane.hasWaitedPostFollowVerifyDelay = true
            }

            if (lane.lastActionKey != "verify") {
                lane.lastActionKey = "verify"
                lane.sameActionAttempts = 0
            }
            lane.sameActionAttempts++
            val preferDom = (lane.sameActionAttempts % 2 == 0)
            val label = verifyBtn.combinedLabel.ifBlank { "Vérifier" }

            RobotStateStore.updateLaneState(
                target = lane.target,
                status = RobotRunStatus.RUNNING,
                step = WorkflowStep.TAP_VERIFIER,
                detail = "Clic : $label"
            )
            if (lane.sameActionAttempts == 1) {
                RobotStateStore.addLog("$tag: clic $label")
            }

            tapSnapshot(lane, verifyBtn, preferNodeClickFirst = preferDom)
            if (lane.sameActionAttempts >= 5) {
                lane.hasVisitedInstagramForCurrentTask = false
                lane.expectedInstagramUsername = null
                lane.returnedToBrowserAtMs = 0L
                lane.hasWaitedPostFollowVerifyDelay = false
            }
            lane.nextEligibleStepAtMs = System.currentTimeMillis() + 900L
            return
        }

        // Priority B2: "Une pause pour protéger vos comptes" — pause ONLY THIS lane!
        val protectionPause = AccessibilityNodeFinder.findAccountProtectionPause(nodes, realH, winBounds)
        if (protectionPause != null) {
            lane.waitingSinceMs = 0L
            lane.lastLoggedWaitingMsg = ""
            lane.scrollAttemptsOnTaskList = 0
            lane.refreshAttemptsOnTaskList = 0
            lane.soldeTachesCycleCount = 0
            lane.lastActionKey = ""
            lane.sameActionAttempts = 0
            lane.countedNextTaskScreen = false
            lane.hasVisitedInstagramForCurrentTask = false
            lane.expectedInstagramUsername = null
            lane.returnedToBrowserAtMs = 0L
            lane.hasWaitedPostFollowVerifyDelay = false

            val waitSeconds = if (protectionPause.remainingSeconds != null) {
                protectionPause.remainingSeconds + ACCOUNT_PROTECTION_EXTRA_SECONDS
            } else {
                ACCOUNT_PROTECTION_EXTRA_SECONDS
            }
            lane.protectionPauseUntilMs = System.currentTimeMillis() + (waitSeconds * 1000L)
            lane.lastPauseDisplaySec = waitSeconds
            RobotStateStore.addLog(
                "$tag: pause compte (${formatCooldownDuration(waitSeconds)}) — ny robot iray mbola mandeha!"
            )
            RobotStateStore.updateLaneState(
                target = lane.target,
                status = RobotRunStatus.WAITING_LOADING,
                step = WorkflowStep.IDLE,
                detail = "Pause compte — ${formatCooldownDuration(waitSeconds)}"
            )
            lane.nextEligibleStepAtMs = System.currentTimeMillis() + 900L
            return
        }

        // Priority C: "www.instagram..." link BEFORE visiting Instagram Web
        val igLink = AccessibilityNodeFinder.findInstagramLinkNode(nodes, realH, winBounds)
        if (igLink != null && !lane.hasVisitedInstagramForCurrentTask) {
            lane.waitingSinceMs = 0L
            lane.lastLoggedWaitingMsg = ""
            lane.scrollAttemptsOnTaskList = 0
            lane.countedNextTaskScreen = false
            AccessibilityNodeFinder.detectChromeTaskKind(nodes)?.let { lane.currentTaskKind = it }
            lane.expectedInstagramUsername = if (lane.currentTaskKind == InstagramTaskKind.LIKE) {
                null
            } else {
                AccessibilityNodeFinder.extractUsernameFromInstagramUrl(igLink.combinedLabel)
                    ?: AccessibilityNodeFinder.extractModalTargetUsername(nodes, realH, winBounds)
                    ?: lane.expectedInstagramUsername
            }

            if (lane.lastActionKey != "ig_link") {
                lane.lastActionKey = "ig_link"
                lane.sameActionAttempts = 0
            }
            lane.sameActionAttempts++
            val preferDom = (lane.sameActionAttempts % 2 == 0)

            val (tapX, tapY) = AccessibilityNodeFinder.safeInstagramLinkTapPoint(igLink, winBounds.width())
            lane.instagramEnteredAtMs = 0L
            lane.igProfileConfirmed = false
            lane.igScrollAttempts = 0
            val badge = if (lane.currentTaskKind == InstagramTaskKind.LIKE) "J'aime" else "Suivre"
            RobotStateStore.updateLaneState(
                target = lane.target,
                status = RobotRunStatus.RUNNING,
                step = WorkflowStep.OPEN_INSTAGRAM,
                detail = lane.expectedInstagramUsername?.let { "Ouverture @$it (App IG)…" }
                    ?: "Ouverture App IG ($badge)…"
            )
            if (lane.sameActionAttempts == 1) {
                val userMsg = lane.expectedInstagramUsername?.let { " — tadidy @$it" } ?: ""
                RobotStateStore.addLog("$tag: ouverture lien App Instagram ($badge)$userMsg")
            }

            lastOpenedIgLinkTarget = lane.target
            lastOpenedIgLinkAtMs = System.currentTimeMillis()
            tapAtPointOrNode(
                lane = lane,
                rawX = tapX,
                rawY = tapY,
                node = igLink.node,
                preferNodeClickFirst = preferDom
            )
            lane.nextEligibleStepAtMs = System.currentTimeMillis() + 950L
            return
        }

        // Priority D: "Commencer" button (ready)
        val startBtn = AccessibilityNodeFinder.findStartTaskButton(nodes)
        if (startBtn != null) {
            lane.waitingSinceMs = 0L
            lane.lastLoggedWaitingMsg = ""
            lane.scrollAttemptsOnTaskList = 0
            lane.countedNextTaskScreen = false
            lane.hasVisitedInstagramForCurrentTask = false
            AccessibilityNodeFinder.detectChromeTaskKind(nodes)?.let { lane.currentTaskKind = it }
            lane.expectedInstagramUsername = if (lane.currentTaskKind == InstagramTaskKind.LIKE) {
                null
            } else {
                AccessibilityNodeFinder.extractModalTargetUsername(nodes, realH, winBounds)
                    ?: lane.expectedInstagramUsername
            }

            if (lane.lastActionKey != "commencer") {
                lane.lastActionKey = "commencer"
                lane.sameActionAttempts = 0
            }
            lane.sameActionAttempts++
            val preferDom = (lane.sameActionAttempts % 2 == 0)

            RobotStateStore.updateLaneState(
                target = lane.target,
                status = RobotRunStatus.RUNNING,
                step = WorkflowStep.TAP_COMMENCER,
                detail = "Clic : Commencer"
            )
            if (lane.sameActionAttempts == 1) {
                RobotStateStore.addLog("$tag: clic Commencer")
            }

            tapSnapshot(lane, startBtn, preferNodeClickFirst = preferDom)
            lane.nextEligibleStepAtMs = System.currentTimeMillis() + 650L
            return
        }

        // Priority D2: "Commencer dans Xs" countdown
        if (AccessibilityNodeFinder.isStartTaskCountdownActive(nodes)) {
            lane.waitingSinceMs = 0L
            lane.lastActionKey = ""
            lane.sameActionAttempts = 0
            RobotStateStore.updateLaneState(
                target = lane.target,
                status = RobotRunStatus.WAITING_LOADING,
                step = WorkflowStep.TAP_COMMENCER,
                detail = "Chrono Commencer…"
            )
            lane.nextEligibleStepAtMs = System.currentTimeMillis() + 260L
            return
        }

        // Priority E: Task list row ("Abonnement sur Instagram" or "J'aime sur Instagram")
        val taskRow = AccessibilityNodeFinder.findInstagramTaskRow(nodes, realH, realW, winBounds)
        if (taskRow != null) {
            lane.waitingSinceMs = 0L
            lane.lastLoggedWaitingMsg = ""
            lane.scrollAttemptsOnTaskList = 0
            lane.refreshAttemptsOnTaskList = 0
            lane.soldeTachesCycleCount = 0
            lane.countedNextTaskScreen = false
            lane.hasVisitedInstagramForCurrentTask = false
            lane.expectedInstagramUsername = null
            lane.returnedToBrowserAtMs = 0L
            lane.hasWaitedPostFollowVerifyDelay = false

            val rowNorm = taskRow.combinedLabel.replace('’', '\'').replace('‘', '\'')
            lane.currentTaskKind = if (
                rowNorm.contains("j'aime", ignoreCase = true) ||
                rowNorm.contains("jaime", ignoreCase = true)
            ) {
                InstagramTaskKind.LIKE
            } else {
                InstagramTaskKind.FOLLOW
            }

            if (lane.lastActionKey != "task_row") {
                lane.lastActionKey = "task_row"
                lane.sameActionAttempts = 0
            }
            lane.sameActionAttempts++
            val preferDom = (lane.sameActionAttempts % 2 == 0)

            val taskTitle = if (lane.currentTaskKind == InstagramTaskKind.LIKE) {
                "J'aime sur Instagram"
            } else {
                "Abonnement sur Instagram"
            }
            RobotStateStore.updateLaneState(
                target = lane.target,
                status = RobotRunStatus.RUNNING,
                step = WorkflowStep.SELECT_TASK,
                detail = "Sélection : $taskTitle"
            )
            if (lane.sameActionAttempts == 1) {
                RobotStateStore.addLog("$tag: clic $taskTitle")
            }

            tapSnapshot(lane, taskRow, preferNodeClickFirst = preferDom)
            lane.nextEligibleStepAtMs = System.currentTimeMillis() + 550L
            return
        }

        // Fallback: refresh Solde/Portefeuille <-> Tâches
        if (lane.waitingSinceMs == 0L) lane.waitingSinceMs = System.currentTimeMillis()
        val elapsedMs = System.currentTimeMillis() - lane.waitingSinceMs
        val noTasksText = AccessibilityNodeFinder.isNoTasksAvailable(nodes)
        val hasCommentTask = AccessibilityNodeFinder.hasCommentTaskOnScreen(nodes)
        val modalOpen = AccessibilityNodeFinder.isTaskModalOpen(nodes)
        val soldeTab = AccessibilityNodeFinder.findPrSocialBottomTab(nodes, "solde", realH, realW, winBounds)
        val tachesTab = AccessibilityNodeFinder.findPrSocialBottomTab(nodes, "taches", realH, realW, winBounds)

        if (lane.hasVisitedInstagramForCurrentTask && !modalOpen && elapsedMs >= 10_000L) {
            lane.hasVisitedInstagramForCurrentTask = false
        }

        if ((!modalOpen || elapsedMs >= 3000L) &&
            (soldeTab != null || tachesTab != null) &&
            (noTasksText || (hasCommentTask && elapsedMs >= 350L) || elapsedMs >= 650L)
        ) {
            lane.soldeTachesCycleCount++
            RobotStateStore.updateLaneState(
                target = lane.target,
                status = RobotRunStatus.WAITING_LOADING,
                detail = "Actualisation (#${lane.soldeTachesCycleCount})…"
            )
            refreshViaSoldeAndTaches(
                lane = lane,
                screenWidth = realW,
                screenHeight = realH,
                density = dm.density,
                soldeTab = soldeTab,
                tachesTab = tachesTab,
                preferDomClick = (lane.soldeTachesCycleCount % 2 == 0),
                winBounds = winBounds
            )
            lane.scrollAttemptsOnTaskList = 0
            lane.refreshAttemptsOnTaskList = 0
            lane.waitingSinceMs = System.currentTimeMillis()
        } else if (!modalOpen && !noTasksText && elapsedMs >= 1200L && lane.scrollAttemptsOnTaskList < 1) {
            lane.scrollAttemptsOnTaskList++
            performVerticalSwipe(realW, realH, startYFraction = 0.42f, endYFraction = 0.72f, durationMs = 200L, winBounds = winBounds)
            lane.waitingSinceMs = System.currentTimeMillis()
            lane.nextEligibleStepAtMs = System.currentTimeMillis() + 300L
        } else if (!modalOpen && (noTasksText || elapsedMs >= 1800L)) {
            lane.refreshAttemptsOnTaskList++
            refreshPrSocial(lane, nodes, realW, realH, lane.scrollAttemptsOnTaskList > 0, winBounds)
            lane.scrollAttemptsOnTaskList = 0
            lane.waitingSinceMs = System.currentTimeMillis()
        } else {
            RobotStateStore.updateLaneState(
                target = lane.target,
                status = RobotRunStatus.WAITING_LOADING,
                detail = "Fikarohana tâche (${elapsedMs / 1000L}s)…"
            )
            lane.nextEligibleStepAtMs = System.currentTimeMillis() + 240L
        }
    }

    private suspend fun handleInstagramWebFollowScreen(
        lane: BrowserLaneState,
        nodes: List<ScreenNodeSnapshot>,
        screenWidth: Int,
        screenHeight: Int,
        winBounds: Rect,
        fromInstagramApp: Boolean = false
    ): Boolean {
        val tag = lane.target.shortLabel
        val surfaceTag = if (fromInstagramApp) "App IG" else "IG Web"
        val timeInIgMs = System.currentTimeMillis() - lane.instagramEnteredAtMs
        val targetUsername = lane.expectedInstagramUsername
        val targetMatches = targetUsername?.let {
            AccessibilityNodeFinder.isExpectedProfileVisible(nodes, it, screenHeight, winBounds)
        } ?: false
        if (targetMatches && !lane.igProfileConfirmed) {
            lane.igProfileConfirmed = true
            RobotStateStore.addLog("$tag $surfaceTag: voamarina @$targetUsername ✓")
        }

        if (timeInIgMs >= 1400L && AccessibilityNodeFinder.isInstagramProfileUnavailable(nodes)) {
            RobotStateStore.addLog("$tag $surfaceTag: profil introuvable", isError = true)
            handleBrokenInstagramWebProfile(lane, screenWidth, screenHeight, winBounds, fromInstagramApp)
            return true
        }

        // STRICT username verification: NEVER click S'abonner / Suivre or trust Déjà suivi
        // until the remembered target @username is confirmed on screen or in the URL bar!
        if (targetUsername != null && !targetMatches && !lane.igProfileConfirmed) {
            RobotStateStore.updateLaneState(
                target = lane.target,
                status = RobotRunStatus.WAITING_LOADING,
                step = WorkflowStep.WAIT_AND_SUIVRE,
                detail = "Mitady @$targetUsername (${timeInIgMs / 1000L}s)…"
            )
            val waitMsg = "waiting_user_$targetUsername"
            if (timeInIgMs >= 4000L && lane.lastLoggedWaitingMsg != waitMsg) {
                lane.lastLoggedWaitingMsg = waitMsg
                RobotStateStore.addLog("$tag $surfaceTag: miandry fanamarinana @$targetUsername (nodes=${nodes.size})")
            }
            lane.nextEligibleStepAtMs = System.currentTimeMillis() + 200L
            return true
        }

        val profileSettled = targetMatches || lane.igProfileConfirmed || timeInIgMs >= 750L
        val followBtn = AccessibilityNodeFinder.findInstagramFollowButton(nodes, screenWidth, screenHeight, winBounds)
        if (followBtn != null) {
            if (!profileSettled) return false

            RobotStateStore.updateLaneState(
                target = lane.target,
                status = RobotRunStatus.RUNNING,
                step = WorkflowStep.WAIT_AND_SUIVRE,
                detail = targetUsername?.let { "$surfaceTag @$it — ${followBtn.combinedLabel.ifBlank { "S'abonner" }}" }
                    ?: "$surfaceTag — ${followBtn.combinedLabel.ifBlank { "S'abonner" }}"
            )
            RobotStateStore.addLog("$tag $surfaceTag: clic ${followBtn.combinedLabel.ifBlank { "S'abonner" }}" + (targetUsername?.let { " (@$it)" } ?: ""))

            tapSnapshot(lane, followBtn)
            waitWithPauseSupport(lane, currentConfig.followSettleDelayMs.coerceIn(700L, 1800L))
            if (!lane.isRunning || lane.isPaused) return true

            val checkPair = if (fromInstagramApp) findInstagramAppWindow() else findWindowForLane(lane.target)
            if (checkPair != null) {
                val (checkRoot, checkBounds) = checkPair
                val afterNodes = collectSmartNodes(checkRoot, screenWidth, screenHeight, checkBounds)
                val stillShowing = AccessibilityNodeFinder.findInstagramFollowButton(afterNodes, screenWidth, screenHeight, checkBounds)
                val nowFollowing = AccessibilityNodeFinder.isAlreadyFollowingOnInstagram(afterNodes, screenWidth, screenHeight, checkBounds)
                if (stillShowing != null && !nowFollowing) {
                    RobotStateStore.addLog("$tag $surfaceTag: nouvel essai Suivre / S'abonner")
                    tapSnapshot(lane, stillShowing, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
                    waitWithPauseSupport(lane, 850L)
                }
            }

            lane.hasVisitedInstagramForCurrentTask = true
            lane.instagramEnteredAtMs = 0L
            lane.igProfileConfirmed = false
            lane.igScrollAttempts = 0
            if (fromInstagramApp) {
                returnToBrowserFromInstagramApp(lane)
            } else {
                returnToPrSocialTab(lane, screenWidth, screenHeight)
            }
            return true
        }

        if (AccessibilityNodeFinder.isAlreadyFollowingOnInstagram(nodes, screenWidth, screenHeight, winBounds)) {
            val safeToTrust = (targetUsername != null && (targetMatches || lane.igProfileConfirmed)) ||
                (targetUsername == null && timeInIgMs >= 2400L)
            if (!safeToTrust) return false

            RobotStateStore.addLog("$tag $surfaceTag: déjà suivi" + (targetUsername?.let { " (@$it)" } ?: "") + " — retour")
            lane.hasVisitedInstagramForCurrentTask = true
            lane.instagramEnteredAtMs = 0L
            lane.igProfileConfirmed = false
            lane.igScrollAttempts = 0
            if (fromInstagramApp) {
                returnToBrowserFromInstagramApp(lane)
            } else {
                returnToPrSocialTab(lane, screenWidth, screenHeight)
            }
            return true
        }

        // Scroll down safely if bio pushes Suivre / S'abonner below the visible viewport.
        val profileVisible = lane.igProfileConfirmed ||
            AccessibilityNodeFinder.isInstagramProfileHeaderVisible(nodes) ||
            timeInIgMs >= 1500L
        val suggestionsVisible = AccessibilityNodeFinder.hasSuggestionsSectionVisible(nodes, screenHeight, winBounds)
        if (profileVisible && !suggestionsVisible && timeInIgMs >= 950L && lane.igScrollAttempts < 5) {
            lane.igScrollAttempts++
            val scrollUpBackToTop = (lane.igScrollAttempts == 4)
            val startY = if (scrollUpBackToTop) 0.32f else 0.76f
            val endY = if (scrollUpBackToTop) 0.78f else 0.28f
            val actionDesc = if (scrollUpBackToTop) "miverina ambony" else "midina mitady S'abonner"
            RobotStateStore.updateLaneState(
                target = lane.target,
                status = RobotRunStatus.RUNNING,
                step = WorkflowStep.WAIT_AND_SUIVRE,
                detail = "Scroll ($actionDesc #${lane.igScrollAttempts})…"
            )
            RobotStateStore.addLog("$tag $surfaceTag: $actionDesc (#${lane.igScrollAttempts}, nodes=${nodes.size})")
            val swiped = performVerticalSwipe(
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                startYFraction = startY,
                endYFraction = endY,
                durationMs = 300L,
                winBounds = winBounds,
                xFraction = 0.50f
            )
            if (!swiped) {
                RobotStateStore.addLog("$tag $surfaceTag: scroll voasakana (gesture cancelled)", isError = true)
            }
            lane.nextEligibleStepAtMs = System.currentTimeMillis() + 500L
            return true
        }

        return false
    }

    private suspend fun handleInstagramWebLikeScreen(
        lane: BrowserLaneState,
        root: AccessibilityNodeInfo?,
        nodes: List<ScreenNodeSnapshot>,
        screenWidth: Int,
        screenHeight: Int,
        density: Float,
        winBounds: Rect,
        fromInstagramApp: Boolean = false
    ): Boolean {
        val tag = lane.target.shortLabel
        val surfaceTag = if (fromInstagramApp) "App IG" else "IG Web"
        val timeInIgMs = System.currentTimeMillis() - lane.instagramEnteredAtMs

        if (timeInIgMs >= 1400L && AccessibilityNodeFinder.isInstagramProfileUnavailable(nodes)) {
            RobotStateStore.addLog("$tag $surfaceTag: publication introuvable", isError = true)
            handleBrokenInstagramWebProfile(lane, screenWidth, screenHeight, winBounds, fromInstagramApp)
            return true
        }

        val hasTopBar = AccessibilityNodeFinder.hasInstagramTopLoadingBar(root, screenWidth, screenHeight, density, winBounds)
        if ((hasTopBar && timeInIgMs < minOf(currentConfig.loadingTimeoutSeconds * 1000L, 6_000L)) || timeInIgMs < 650L) {
            return false
        }

        val likeBtn = AccessibilityNodeFinder.findInstagramLikeButton(nodes, screenWidth, screenHeight, winBounds)
        val alreadyLiked = AccessibilityNodeFinder.isAlreadyLikedOnInstagram(nodes, screenHeight, winBounds)
        if (likeBtn != null) {
            val clickedLabel = likeBtn.combinedLabel.ifBlank { "J'adore" }
            RobotStateStore.updateLaneState(
                target = lane.target,
                status = RobotRunStatus.RUNNING,
                step = WorkflowStep.WAIT_AND_SUIVRE,
                detail = "$surfaceTag — $clickedLabel"
            )
            RobotStateStore.addLog("$tag $surfaceTag: clic $clickedLabel")
            tapSnapshot(lane, likeBtn)
            waitWithPauseSupport(lane, currentConfig.followSettleDelayMs.coerceIn(700L, 1600L))
            lane.hasVisitedInstagramForCurrentTask = true
            lane.instagramEnteredAtMs = 0L
            if (fromInstagramApp) {
                returnToBrowserFromInstagramApp(lane)
            } else {
                returnToPrSocialTab(lane, screenWidth, screenHeight)
            }
            return true
        }

        if (alreadyLiked) {
            RobotStateStore.addLog("$tag $surfaceTag: déjà aimé — retour")
            lane.hasVisitedInstagramForCurrentTask = true
            lane.instagramEnteredAtMs = 0L
            if (fromInstagramApp) {
                returnToBrowserFromInstagramApp(lane)
            } else {
                returnToPrSocialTab(lane, screenWidth, screenHeight)
            }
            return true
        }

        val fallbackHeart = AccessibilityNodeFinder.findReelsHeartFallbackPoint(nodes, screenWidth, screenHeight, density, winBounds)
        if (fallbackHeart != null) {
            val (pt, snap) = fallbackHeart
            RobotStateStore.addLog("$tag $surfaceTag: clic cœur J'aime")
            tapAtPointOrNode(lane, pt.first, pt.second, snap?.node)
            waitWithPauseSupport(lane, 650L)
            lane.hasVisitedInstagramForCurrentTask = true
            lane.instagramEnteredAtMs = 0L
            if (fromInstagramApp) {
                returnToBrowserFromInstagramApp(lane)
            } else {
                returnToPrSocialTab(lane, screenWidth, screenHeight)
            }
            return true
        }

        return false
    }

    private suspend fun handleBrokenInstagramWebProfile(
        lane: BrowserLaneState,
        screenWidth: Int,
        screenHeight: Int,
        winBounds: Rect,
        fromInstagramApp: Boolean = false
    ) {
        lane.instagramEnteredAtMs = 0L
        when (currentConfig.brokenLinkAction) {
            BrokenLinkAction.PAUSE_AND_NOTIFY -> {
                lane.isPaused = true
                RobotStateStore.updateLaneState(
                    target = lane.target,
                    status = RobotRunStatus.PAUSED,
                    detail = "Profil introuvable — en pause"
                )
            }
            BrokenLinkAction.CANCEL_AND_CONTINUE -> {
                lane.hasVisitedInstagramForCurrentTask = false
                lane.expectedInstagramUsername = null
                if (fromInstagramApp) {
                    returnToBrowserFromInstagramApp(lane)
                } else {
                    returnToPrSocialTab(lane, screenWidth, screenHeight)
                }
                waitWithPauseSupport(lane, 900L)
                val (r, wb) = findWindowForLane(lane.target) ?: return
                val nodes = collectSmartNodes(r, screenWidth, screenHeight, wb)
                val cancelBtn = AccessibilityNodeFinder.findCancelTaskButton(nodes)
                if (cancelBtn != null) {
                    RobotStateStore.addLog("${lane.target.shortLabel}: annulation tâche bloquée")
                    tapSnapshot(lane, cancelBtn)
                }
            }
        }
        if (winBounds.isEmpty) return
    }

    private suspend fun returnToBrowserFromInstagramApp(lane: BrowserLaneState) {
        val tag = lane.target.shortLabel
        RobotStateStore.updateLaneState(
            target = lane.target,
            status = RobotRunStatus.WAITING_LOADING,
            step = WorkflowStep.RETURN_TO_CHROME,
            detail = "Retour $tag…"
        )
        lane.igProfileConfirmed = false
        lane.igScrollAttempts = 0
        if (currentConfig.returnToChromeMode == ReturnToChromeMode.RECENTS_SWITCH) {
            performGlobalAction(GLOBAL_ACTION_RECENTS)
            waitWithPauseSupport(lane, 400L)
        }
        launchBrowser(lane.target)
        RobotStateStore.addLog("$tag: tafaverina $tag (avy App IG)")
        lane.returnedToBrowserAtMs = System.currentTimeMillis()
        lane.hasWaitedPostFollowVerifyDelay = false
        lane.nextEligibleStepAtMs = System.currentTimeMillis() + 650L
    }

    private suspend fun returnToPrSocialTab(
        lane: BrowserLaneState,
        screenWidth: Int,
        screenHeight: Int
    ) {
        val tag = lane.target.shortLabel
        RobotStateStore.updateLaneState(
            target = lane.target,
            status = RobotRunStatus.WAITING_LOADING,
            step = WorkflowStep.RETURN_TO_CHROME,
            detail = "Retour onglet pr.social…"
        )

        val (root, wb) = findWindowForLane(lane.target) ?: run {
            lane.returnedToBrowserAtMs = System.currentTimeMillis()
            lane.hasWaitedPostFollowVerifyDelay = false
            return
        }
        val nodes = collectSmartNodes(root, screenWidth, screenHeight, wb)
        val tabBtn = AccessibilityNodeFinder.findBrowserTabSwitcherButton(nodes, screenWidth, screenHeight, wb)
        val tabCount = AccessibilityNodeFinder.parseBrowserTabCount(tabBtn) ?: 1

        if (tabBtn != null && tabCount > lane.prSocialTabCountBeforeLink.coerceAtLeast(1)) {
            tapSnapshot(lane, tabBtn, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
            waitWithPauseSupport(lane, 320L)
            val (tRoot, tBounds) = findWindowForLane(lane.target) ?: return
            val trayNodes = collectSmartNodes(tRoot, screenWidth, screenHeight, tBounds)
            val closeIgBtn = AccessibilityNodeFinder.findBrowserCloseInstagramTabInTray(trayNodes, screenHeight, tBounds)
            val prTab = AccessibilityNodeFinder.findBrowserPrSocialTabInTray(trayNodes)
            when {
                closeIgBtn != null -> {
                    tapSnapshot(lane, closeIgBtn, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
                }
                prTab != null -> {
                    tapSnapshot(lane, prTab, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
                }
                else -> {
                    performSafeBack(lane, trayNodes, screenWidth, screenHeight, tBounds)
                }
            }
            waitWithPauseSupport(lane, 260L)
        } else {
            val usedToolbarBack = performSafeBack(lane, nodes, screenWidth, screenHeight, wb)
            if (usedToolbarBack) {
                waitWithPauseSupport(lane, 420L)
            }
            // Fallback: if still sitting on Instagram Web, open tab switcher and pick pr.social
            val (cRoot, cBounds) = findWindowForLane(lane.target) ?: return
            val checkNodes = collectSmartNodes(cRoot, screenWidth, screenHeight, cBounds)
            if (AccessibilityNodeFinder.isBrowserOnInstagramWebPage(checkNodes, screenHeight, cBounds)) {
                val fallbackTabBtn = AccessibilityNodeFinder.findBrowserTabSwitcherButton(checkNodes, screenWidth, screenHeight, cBounds)
                if (fallbackTabBtn != null) {
                    tapSnapshot(lane, fallbackTabBtn, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
                    waitWithPauseSupport(lane, 320L)
                    val (trRoot, trBounds) = findWindowForLane(lane.target) ?: return
                    val trayNodes = collectSmartNodes(trRoot, screenWidth, screenHeight, trBounds)
                    val closeIgBtn = AccessibilityNodeFinder.findBrowserCloseInstagramTabInTray(trayNodes, screenHeight, trBounds)
                    val prTab = AccessibilityNodeFinder.findBrowserPrSocialTabInTray(trayNodes)
                    if (closeIgBtn != null) {
                        tapSnapshot(lane, closeIgBtn, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
                    } else if (prTab != null) {
                        tapSnapshot(lane, prTab, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
                    }
                    waitWithPauseSupport(lane, 260L)
                }
            }
        }

        RobotStateStore.addLog("$tag: tafaverina pr.social")
        lane.returnedToBrowserAtMs = System.currentTimeMillis()
        lane.hasWaitedPostFollowVerifyDelay = false
        lane.nextEligibleStepAtMs = System.currentTimeMillis() + 300L
    }

    private suspend fun performSafeBack(
        lane: BrowserLaneState,
        nodes: List<ScreenNodeSnapshot>,
        screenWidth: Int,
        screenHeight: Int,
        winBounds: Rect
    ): Boolean {
        // Prefer the browser's own toolbar Back button (safe in split-screen!) over GLOBAL_ACTION_BACK
        val backBtn = AccessibilityNodeFinder.findBrowserToolbarBackButton(nodes, screenWidth, screenHeight, winBounds)
        if (backBtn != null) {
            val clicked = tryClickNodeOrParent(backBtn.node)
            if (clicked) return true
            return dispatchHumanTap(backBtn.tapX, backBtn.tapY)
        }
        // In split-screen with both robots active, NEVER send GLOBAL_ACTION_BACK to the wrong focused window!
        val otherLane = if (lane === chromeLane) firefoxLane else chromeLane
        val bothActive = (chromeLane.isRunning && !chromeLane.isPaused) &&
            (firefoxLane.isRunning && !firefoxLane.isPaused)
        if (bothActive && otherLane.currentWindowBounds != null && !isWindowFocusedForLane(lane.target)) {
            RobotStateStore.addLog("${lane.target.shortLabel}: tsy nandefa Back (fenêtre hafa no actif)")
            return false
        }
        return performGlobalAction(GLOBAL_ACTION_BACK)
    }

    private fun isWindowFocusedForLane(target: RobotTarget): Boolean {
        val matchesPkg: (String) -> Boolean = when (target) {
            RobotTarget.CHROME -> ::isChromePackage
            RobotTarget.FIREFOX -> ::isFirefoxPackage
        }
        return runCatching {
            windows.orEmpty().any { win ->
                val pkg = win.root?.packageName?.toString().orEmpty()
                win.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                    matchesPkg(pkg) &&
                    (win.isFocused || win.isActive)
            }
        }.getOrDefault(false)
    }

    private suspend fun refreshViaSoldeAndTaches(
        lane: BrowserLaneState,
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
            if (lane.soldeTachesCycleCount == 1 || lane.soldeTachesCycleCount % 5 == 0) {
                RobotStateStore.addLog("${lane.target.shortLabel}: actualisation $navLabel ↔ Tâches")
            }
            tapAtPointOrNode(
                lane = lane,
                rawX = soldeTab.tapX,
                rawY = computeNavTapY(soldeTab),
                node = soldeTab.node,
                preferNodeClickFirst = preferDomClick,
                pauseOnRepeatedFailure = false
            )
            waitWithPauseSupport(lane, 420L)
            if (!lane.isRunning || lane.isPaused) return
        }

        val (afterRoot, afterBounds) = findWindowForLane(lane.target) ?: return
        val afterNodes = collectSmartNodes(afterRoot, screenWidth, screenHeight, afterBounds)
        val freshTaches = AccessibilityNodeFinder.findPrSocialBottomTab(afterNodes, "taches", screenHeight, screenWidth, afterBounds)
        if (freshTaches != null) {
            tapAtPointOrNode(
                lane = lane,
                rawX = freshTaches.tapX,
                rawY = computeNavTapY(freshTaches),
                node = freshTaches.node,
                preferNodeClickFirst = preferDomClick,
                pauseOnRepeatedFailure = false
            )
            lane.nextEligibleStepAtMs = System.currentTimeMillis() + 800L
        } else if (tachesTab != null) {
            // Do not pass stale pre-navigation node reference; use fresh window coordinates only
            tapAtPointOrNode(
                lane = lane,
                rawX = tachesTab.tapX,
                rawY = computeNavTapY(tachesTab),
                node = null,
                preferNodeClickFirst = false,
                pauseOnRepeatedFailure = false
            )
            lane.nextEligibleStepAtMs = System.currentTimeMillis() + 800L
        } else {
            refreshPrSocial(lane, afterNodes, screenWidth, screenHeight, false, afterBounds)
        }
    }

    private suspend fun refreshPrSocial(
        lane: BrowserLaneState,
        nodes: List<ScreenNodeSnapshot>,
        screenWidth: Int,
        screenHeight: Int,
        wasScrolledDown: Boolean,
        winBounds: Rect
    ) {
        val refreshBtn = AccessibilityNodeFinder.findRefreshPageButton(nodes, screenHeight, winBounds)
        if (refreshBtn != null) {
            tapSnapshot(lane, refreshBtn, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
            lane.nextEligibleStepAtMs = System.currentTimeMillis() + 650L
            return
        }
        if (wasScrolledDown) {
            performVerticalSwipe(screenWidth, screenHeight, 0.35f, 0.78f, 190L, winBounds)
            waitWithPauseSupport(lane, 90L)
        }
        performVerticalSwipe(screenWidth, screenHeight, 0.28f, 0.80f, 250L, winBounds)
        lane.nextEligibleStepAtMs = System.currentTimeMillis() + 750L
    }

    private fun handleVoiceActionRequest(request: VoiceActionRequest) {
        serviceScope.launch {
            val activeTarget = RobotStateStore.selectedTarget.value
            val (root, wb) = findWindowForLane(activeTarget) ?: run {
                val (rw, rh) = getRealScreenSize()
                rootInActiveWindow to Rect(0, 0, rw, rh)
            }
            when (request) {
                VoiceActionRequest.GlobalBack -> {
                    val nodes = AccessibilityNodeFinder.collectVisibleNodes(root)
                    performSafeBack(laneFor(activeTarget), nodes, wb.width(), wb.height(), wb)
                }
                VoiceActionRequest.ScrollDown -> {
                    performVerticalSwipe(wb.width(), wb.height(), 0.70f, 0.38f, 240L, wb)
                }
                VoiceActionRequest.OpenChrome -> launchBrowser(activeTarget)
                VoiceActionRequest.RefreshPage -> {
                    val nodes = AccessibilityNodeFinder.collectVisibleNodes(root)
                    refreshPrSocial(laneFor(activeTarget), nodes, wb.width(), wb.height(), true, wb)
                }
                is VoiceActionRequest.TapByText -> {
                    val nodes = AccessibilityNodeFinder.collectVisibleNodes(root)
                    val match = AccessibilityNodeFinder.findNodeBySpokenText(nodes, request.targetQuery)
                    if (match != null) {
                        RobotStateStore.addLog("Feo: manindry « ${match.combinedLabel.take(36)} »")
                        tapSnapshot(laneFor(activeTarget), match)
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

    private suspend fun waitWithPauseSupport(lane: BrowserLaneState, durationMs: Long) {
        var remaining = durationMs
        while (remaining > 0 && lane.isRunning && !lane.isPaused) {
            val chunk = minOf(80L, remaining)
            delay(chunk)
            remaining -= chunk
        }
    }

    private suspend fun tapSnapshot(
        lane: BrowserLaneState,
        snapshot: ScreenNodeSnapshot,
        preferNodeClickFirst: Boolean = false,
        pauseOnRepeatedFailure: Boolean = true,
        enforceWindowBounds: Boolean = true
    ): Boolean {
        return tapAtPointOrNode(
            lane = lane,
            rawX = snapshot.tapX,
            rawY = snapshot.tapY,
            node = snapshot.node,
            preferNodeClickFirst = preferNodeClickFirst,
            pauseOnRepeatedFailure = pauseOnRepeatedFailure,
            enforceWindowBounds = enforceWindowBounds
        )
    }

    private suspend fun tapAtPointOrNode(
        lane: BrowserLaneState,
        rawX: Int,
        rawY: Int,
        node: AccessibilityNodeInfo?,
        preferNodeClickFirst: Boolean = false,
        pauseOnRepeatedFailure: Boolean = true,
        enforceWindowBounds: Boolean = true
    ): Boolean {
        // Strict split-screen isolation: never dispatch a tap outside this lane's own browser window!
        if (enforceWindowBounds) {
            val wb = lane.currentWindowBounds
            if (wb != null && !wb.isEmpty) {
                val safeRect = Rect(wb.left - 4, wb.top - 4, wb.right + 4, wb.bottom + 4)
                if (!safeRect.contains(rawX, rawY)) {
                    RobotStateStore.addLog("${lane.target.shortLabel}: tap voasakana (ivelan'ny fenêtre)", isError = true)
                    return tryClickNodeOrParent(node)
                }
            }
        }
        val pad = (8 * resources.displayMetrics.density).toInt()
        val chromeCovered = chromeOverlay?.getOverlayScreenBounds()?.let { r ->
            Rect(r.left - pad, r.top - pad, r.right + pad, r.bottom + pad).contains(rawX, rawY)
        } == true
        val firefoxCovered = firefoxOverlay?.getOverlayScreenBounds()?.let { r ->
            Rect(r.left - pad, r.top - pad, r.right + pad, r.bottom + pad).contains(rawX, rawY)
        } == true

        var succeeded = false
        if (preferNodeClickFirst) {
            succeeded = tryClickNodeOrParent(node)
        }

        if (!succeeded && (chromeCovered || firefoxCovered)) {
            if (chromeCovered) chromeOverlay?.setTemporaryPassthrough(true)
            if (firefoxCovered) firefoxOverlay?.setTemporaryPassthrough(true)
            try {
                delay(80L)
                succeeded = dispatchHumanTap(rawX, rawY)
            } finally {
                if (chromeCovered) chromeOverlay?.setTemporaryPassthrough(false)
                if (firefoxCovered) firefoxOverlay?.setTemporaryPassthrough(false)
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
            lane.consecutiveFailedTaps = 0
        } else if (pauseOnRepeatedFailure) {
            lane.consecutiveFailedTaps++
            if (lane.consecutiveFailedTaps >= 8) {
                lane.consecutiveFailedTaps = 0
                RobotStateStore.addLog("${lane.target.shortLabel}: tsindry voasakana — mitohy", isError = true)
            }
        } else {
            lane.consecutiveFailedTaps = 0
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
        val chromeCovered = chromeOverlay?.getOverlayScreenBounds()?.let { Rect.intersects(it, swipeBand) } == true
        val firefoxCovered = firefoxOverlay?.getOverlayScreenBounds()?.let { Rect.intersects(it, swipeBand) } == true

        if (chromeCovered) chromeOverlay?.setTemporaryPassthrough(true)
        if (firefoxCovered) firefoxOverlay?.setTemporaryPassthrough(true)
        return try {
            if (chromeCovered || firefoxCovered) delay(70L)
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
            if (chromeCovered) chromeOverlay?.setTemporaryPassthrough(false)
            if (firefoxCovered) firefoxOverlay?.setTemporaryPassthrough(false)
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

    private fun findWindowForLane(target: RobotTarget): Pair<AccessibilityNodeInfo, Rect>? {
        val (realW, realH) = getRealScreenSize()
        val fallbackRect = Rect(0, 0, realW, realH)
        val matchesPkg: (String) -> Boolean = when (target) {
            RobotTarget.CHROME -> ::isChromePackage
            RobotTarget.FIREFOX -> ::isFirefoxPackage
        }

        val matchingWin = runCatching {
            windows.orEmpty().firstOrNull { win ->
                val winRoot = win.root ?: return@firstOrNull false
                val pkg = winRoot.packageName?.toString().orEmpty()
                win.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                    winRoot.childCount > 0 &&
                    matchesPkg(pkg)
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
        if (matchesPkg(activePkg)) {
            val rect = Rect()
            val ok = runCatching { active.getBoundsInScreen(rect) }.isSuccess
            val validRect = if (ok && !rect.isEmpty && rect.width() > 80 && rect.height() > 80) rect else fallbackRect
            return active to validRect
        }
        return null
    }

    private fun launchBrowser(target: RobotTarget) {
        val packages = when (target) {
            RobotTarget.CHROME -> listOf("com.android.chrome", "com.chrome.beta", "com.chrome.dev")
            RobotTarget.FIREFOX -> listOf(
                "org.mozilla.firefox",
                "org.mozilla.firefox_beta",
                "org.mozilla.fenix",
                "org.mozilla.focus"
            )
        }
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

    private fun isInstagramAppPackage(pkg: String): Boolean {
        return pkg == "com.instagram.lite" || pkg == "com.instagram.android"
    }

    private fun isChromePackage(pkg: String): Boolean {
        return pkg == "com.android.chrome" || pkg == "com.chrome.beta" || pkg == "com.chrome.dev"
    }

    private fun isFirefoxPackage(pkg: String): Boolean {
        return pkg == "org.mozilla.firefox" ||
            pkg == "org.mozilla.firefox_beta" ||
            pkg == "org.mozilla.fenix" ||
            pkg == "org.mozilla.focus"
    }
}
