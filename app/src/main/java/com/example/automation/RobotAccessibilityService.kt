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
import com.example.data.AppUpdateChecker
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.random.Random

class RobotAccessibilityService : AccessibilityService() {

    private class BotSession(val target: BotTarget) {
        @Volatile var isRunning: Boolean = false
        @Volatile var isPaused: Boolean = false

        var hasVisitedInstagramForCurrentTask: Boolean = false
        var expectedInstagramUsername: String? = null
        var currentTaskKind: InstagramTaskKind = InstagramTaskKind.FOLLOW
        var instagramEnteredAtMs: Long = 0L
        var returnedToBrowserAtMs: Long = 0L
        var hasWaitedPostReturnVerifyDelay: Boolean = false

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
        var igProfileConfirmed: Boolean = false
        var igScrollAttempts: Int = 0
        var prModalScrollAttempts: Int = 0
        var verifyStartedAtMs: Long = 0L
        var lastVerifyTapAtMs: Long = 0L
        @Volatile var lastOpenedIgLinkAtMs: Long = 0L

        val isActive: Boolean get() = isRunning && !isPaused

        fun resetProgress() {
            hasVisitedInstagramForCurrentTask = false
            expectedInstagramUsername = null
            currentTaskKind = InstagramTaskKind.FOLLOW
            instagramEnteredAtMs = 0L
            returnedToBrowserAtMs = 0L
            hasWaitedPostReturnVerifyDelay = false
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
            igProfileConfirmed = false
            igScrollAttempts = 0
            prModalScrollAttempts = 0
            verifyStartedAtMs = 0L
            lastVerifyTapAtMs = 0L
            lastOpenedIgLinkAtMs = 0L
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var preferencesRepository: RobotPreferencesRepository

    private var overlayManager: FloatingOverlayManager? = null
    private var voiceEngine: RobotVoiceEngine? = null

    private var currentConfig = RobotConfig()
    private var chromeJob: Job? = null
    private var viaJob: Job? = null
    private val gestureMutex = Mutex()

    private val chromeSession = BotSession(BotTarget.CHROME)
    private val viaSession = BotSession(BotTarget.VIA)

    @Volatile
    private var lastCreatorVoiceSpokenAtMs = 0L

    private fun userName(): String = currentConfig.userDisplayName.ifBlank { "R'Nirina Marcel" }

    companion object {
        private const val CREATOR_VOICE_REPEAT_INTERVAL_MS = 180_000L
        private const val ACCOUNT_PROTECTION_EXTRA_SECONDS = 60L
        private const val ACCOUNT_PROTECTION_FALLBACK_SECONDS = 120L
        private const val POST_RETURN_VERIFY_WAIT_MS = 2_000L
        private const val VERIFY_MAX_WAIT_MS = 120_000L
        private const val VERIFY_RETRY_INTERVAL_MS = 6_000L
        private val CHROME_PACKAGES = listOf("com.android.chrome", "com.chrome.beta", "com.chrome.dev")
        private val VIA_PACKAGES = listOf("mark.via.gp", "mark.via", "mark.via.pro")
    }

    private fun sessionOf(target: BotTarget): BotSession =
        if (target == BotTarget.CHROME) chromeSession else viaSession

    override fun onServiceConnected() {
        super.onServiceConnected()
        preferencesRepository = RobotPreferencesRepository(applicationContext)
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        overlayManager = FloatingOverlayManager(context = this, windowManager = wm)
        voiceEngine = RobotVoiceEngine(applicationContext)

        RobotStateStore.setServiceConnected(true)
        RobotStateStore.addLog("Service connecté — Chrome (+ App IG) & Via (IG Web) prêts")

        serviceScope.launch {
            preferencesRepository.configFlow.collect { config ->
                currentConfig = config
                voiceEngine?.isVoiceEnabled = config.voiceEnabled
                overlayManager?.setVisible(config.showFloatingOverlay)
                updateKeepScreenOn()
            }
        }

        serviceScope.launch {
            RobotStateStore.chromeState.collect { renderOverlay() }
        }
        serviceScope.launch {
            RobotStateStore.viaState.collect { renderOverlay() }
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

        serviceScope.launch {
            runCatching {
                val cfg = preferencesRepository.configFlow.first()
                if (cfg.autoUpdateCheckEnabled && AppUpdateChecker.isDue(cfg.lastUpdateCheckMs)) {
                    val result = AppUpdateChecker.checkGitHubUpdate(cfg.updateRepoPath)
                    val now = System.currentTimeMillis()
                    preferencesRepository.updateConfig {
                        it.copy(
                            lastUpdateCheckMs = now,
                            latestUpdateTag = if (result.hasNewerVersion) result.latestTag else "",
                            latestUpdateUrl = result.downloadUrl
                        )
                    }
                    if (result.hasNewerVersion) {
                        RobotStateStore.addLog("Mise à jour vaovao hita: ${result.latestTag}")
                    }
                }
            }
        }
    }

    private fun renderOverlay() {
        overlayManager?.renderBoth(
            chrome = RobotStateStore.chromeState.value,
            via = RobotStateStore.viaState.value
        )
        updateKeepScreenOn()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() {
        stopBot(BotTarget.CHROME, "Service interrompu", speakStop = false)
        stopBot(BotTarget.VIA, "Service interrompu", speakStop = false)
    }

    override fun onDestroy() {
        stopBot(BotTarget.CHROME, "Service arrêté", speakStop = false)
        stopBot(BotTarget.VIA, "Service arrêté", speakStop = false)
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
            is RobotCommand.StartOrResume -> startOrResumeBot(command.target)
            is RobotCommand.Pause -> pauseBot(command.target)
            is RobotCommand.Stop -> stopBot(command.target, "Arrêté", speakStop = false)
            RobotCommand.StartAll -> {
                startOrResumeBot(BotTarget.CHROME)
                startOrResumeBot(BotTarget.VIA)
            }
            RobotCommand.PauseAll -> {
                pauseBot(BotTarget.CHROME)
                pauseBot(BotTarget.VIA)
            }
            RobotCommand.StopAll -> {
                stopBot(BotTarget.CHROME, "Arrêté par l'utilisateur", speakStop = true)
                stopBot(BotTarget.VIA, "Arrêté par l'utilisateur", speakStop = false)
            }
            RobotCommand.ShowOverlay -> overlayManager?.show()
            RobotCommand.HideOverlay -> overlayManager?.remove()
        }
    }

    private fun startOrResumeBot(target: BotTarget) {
        val session = sessionOf(target)
        if (session.isRunning && !session.isPaused) return

        val label = target.shortLabel
        if (session.isRunning && session.isPaused) {
            session.isPaused = false
            session.nextEligibleStepAtMs = 0L
            RobotStateStore.updateBotState(
                target = target,
                status = RobotRunStatus.RUNNING,
                detail = "Reprise…"
            )
            RobotStateStore.addLog("$label: reprise")
            speakCreatorNotice(force = false)
            updateKeepScreenOn()
            ensureWorkerRunning()
            return
        }

        session.resetProgress()
        session.isRunning = true
        session.isPaused = false
        RobotStateStore.resetSessionCompleted(target)
        RobotStateStore.updateBotState(
            target = target,
            status = RobotRunStatus.RUNNING,
            step = WorkflowStep.IDLE,
            detail = if (target == BotTarget.CHROME) "Démarrage (App IG)…" else "Démarrage (IG Web)…"
        )
        RobotStateStore.addLog("${target.displayLabel} démarré")
        speakCreatorNotice(force = true)

        if (findBrowserWindow(target) == null &&
            !(target == BotTarget.CHROME && findInstagramAppWindow() != null)
        ) {
            launchBrowser(target)
            session.nextEligibleStepAtMs = System.currentTimeMillis() + 750L
        }

        updateKeepScreenOn()
        ensureWorkerRunning()
    }

    private fun pauseBot(target: BotTarget) {
        val session = sessionOf(target)
        if (!session.isRunning) return
        session.isPaused = true
        RobotStateStore.updateBotState(
            target = target,
            status = RobotRunStatus.PAUSED,
            detail = "En pause — ▶"
        )
        RobotStateStore.addLog("${target.shortLabel}: en pause")
        updateKeepScreenOn()
    }

    private fun stopBot(target: BotTarget, reason: String, speakStop: Boolean) {
        val session = sessionOf(target)
        session.isRunning = false
        session.isPaused = false
        session.resetProgress()
        if (speakStop) {
            voiceEngine?.stopSpeaking()
        }
        RobotStateStore.updateBotState(
            target = target,
            status = RobotRunStatus.IDLE,
            step = WorkflowStep.IDLE,
            detail = reason
        )
        RobotStateStore.addLog("${target.shortLabel}: $reason")
        if (target == BotTarget.CHROME) {
            chromeJob?.cancel()
            chromeJob = null
        } else {
            viaJob?.cancel()
            viaJob = null
        }
        updateKeepScreenOn()
    }

    private fun updateKeepScreenOn() {
        val anyActive = chromeSession.isActive || viaSession.isActive
        overlayManager?.setKeepScreenOn(anyActive)
    }

    private fun ensureWorkerRunning() {
        if (chromeSession.isRunning && chromeJob?.isActive != true) {
            chromeJob = serviceScope.launch { runSessionLoop(chromeSession) }
        }
        if (viaSession.isRunning && viaJob?.isActive != true) {
            viaJob = serviceScope.launch { runSessionLoop(viaSession) }
        }
    }

    private suspend fun runSessionLoop(session: BotSession) {
        try {
            while (session.isRunning) {
                if (!session.isActive) {
                    delay(140L)
                    continue
                }
                speakCreatorNotice(force = false)
                val now = System.currentTimeMillis()
                if (session.nextEligibleStepAtMs > now) {
                    delay(minOf(90L, (session.nextEligibleStepAtMs - now).coerceAtLeast(30L)))
                    continue
                }
                try {
                    stepBot(session)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    RobotStateStore.addLog(
                        "${session.target.shortLabel}: olana kely (${e.message ?: "node"}) — mitohy",
                        isError = true
                    )
                    session.nextEligibleStepAtMs = System.currentTimeMillis() + 300L
                }
                delay(65L)
            }
        } catch (_: CancellationException) {
            // Normal stop
        } catch (e: Exception) {
            RobotStateStore.addLog("${session.target.shortLabel}: erreur (${e.message})", isError = true)
        }
    }

    private suspend fun stepBot(session: BotSession) {
        val target = session.target
        val tag = target.shortLabel
        val useInstagramApp = (target == BotTarget.CHROME)

        val maxTasks = currentConfig.maxTasksPerRun
        val completed = RobotStateStore.stateOf(target).sessionCompleted
        if (maxTasks > 0 && completed >= maxTasks) {
            stopBot(target, "Terminé : $maxTasks tâches", speakStop = false)
            return
        }

        // Check account protection pause countdown first (strictly respected!)
        if (session.protectionPauseUntilMs > 0L) {
            val remainingMs = session.protectionPauseUntilMs - System.currentTimeMillis()
            if (remainingMs > 0L) {
                val remainingSec = (remainingMs + 999L) / 1000L
                if (remainingSec != session.lastPauseDisplaySec) {
                    session.lastPauseDisplaySec = remainingSec
                    RobotStateStore.updateBotState(
                        target = target,
                        status = RobotRunStatus.WAITING_LOADING,
                        step = WorkflowStep.IDLE,
                        detail = "Pause compte — ${formatCooldownDuration(remainingSec)}"
                    )
                }
                session.nextEligibleStepAtMs = System.currentTimeMillis() + 900L
                return
            }

            val pm = getSystemService(POWER_SERVICE) as? PowerManager
            val km = getSystemService(KEYGUARD_SERVICE) as? KeyguardManager
            val screenOffOrLocked = (pm != null && !pm.isInteractive) || (km != null && km.isKeyguardLocked)
            if (screenOffOrLocked) {
                RobotStateStore.updateBotState(
                    target = target,
                    status = RobotRunStatus.WAITING_LOADING,
                    detail = "Pause tapitra — sokafy ny écran"
                )
                session.nextEligibleStepAtMs = System.currentTimeMillis() + 600L
                return
            }

            session.protectionPauseUntilMs = 0L
            session.lastPauseDisplaySec = -1L
            RobotStateStore.addLog("$tag: tapitra ny pause (+60s) — manavao pejy")
            findBrowserWindow(target)?.let { (root, wb) ->
                val (rw, rh) = getRealScreenSize()
                val dm = resources.displayMetrics
                val nodes = collectSmartNodes(root, rw, rh, wb)
                val soldeAfter = AccessibilityNodeFinder.findPrSocialBottomTab(nodes, "solde", rh, rw, wb)
                val tachesAfter = AccessibilityNodeFinder.findPrSocialBottomTab(nodes, "taches", rh, rw, wb)
                if (soldeAfter != null || tachesAfter != null) {
                    refreshViaSoldeAndTaches(session, rw, rh, dm.density, soldeAfter, tachesAfter, false, wb)
                } else {
                    refreshPrSocial(session, nodes, rw, rh, false, wb)
                }
            }
            return
        }

        val (realW, realH) = getRealScreenSize()
        val dm = resources.displayMetrics
        val justOpenedLink = System.currentTimeMillis() - session.lastOpenedIgLinkAtMs <= 20_000L

        // 0. Android "Ouvrir avec" chooser
        val chooserPair = findActiveChooserWindow()
        if (chooserPair != null) {
            val (cRoot, cBounds) = chooserPair
            val chooserNodes = AccessibilityNodeFinder.collectVisibleNodes(cRoot)
            val chooserTarget = if (useInstagramApp) {
                if (justOpenedLink) AccessibilityNodeFinder.findAppChooserInstagram(chooserNodes) else null
            } else {
                if (justOpenedLink) AccessibilityNodeFinder.findAppChooserVia(chooserNodes) else null
            }
            if (chooserTarget != null) {
                val chosenLabel = chooserTarget.combinedLabel.ifBlank {
                    if (useInstagramApp) "App Instagram" else "Via Browser"
                }
                RobotStateStore.updateBotState(
                    target = target,
                    status = RobotRunStatus.RUNNING,
                    step = WorkflowStep.OPEN_INSTAGRAM,
                    detail = "Ouverture $chosenLabel…"
                )
                RobotStateStore.addLog("$tag: misafidy $chosenLabel")
                tapSnapshot(chooserTarget, enforceWindowBounds = false)
                session.lastOpenedIgLinkAtMs = 0L
                session.nextEligibleStepAtMs = System.currentTimeMillis() + 550L
                return
            }
            if (!cBounds.isEmpty && justOpenedLink) {
                session.nextEligibleStepAtMs = System.currentTimeMillis() + 200L
                return
            }
        }

        val browserPair = findBrowserWindow(target)

        // 0B. Chrome ONLY: handle native Instagram APK (Instagram Lite preferred, then Instagram)
        if (useInstagramApp) {
            val igAppPair = findInstagramAppWindow()
            val igAppForeground = isInstagramAppForeground()
            if (igAppPair != null) {
                val shouldAutomateIgApp = !session.hasVisitedInstagramForCurrentTask && (
                    igAppForeground ||
                        browserPair == null ||
                        session.instagramEnteredAtMs > 0L ||
                        justOpenedLink
                    )
                if (shouldAutomateIgApp) {
                    val (igRoot, igBounds) = igAppPair
                    val igNodes = collectSmartNodes(igRoot, realW, realH, igBounds)
                    session.scrollAttemptsOnTaskList = 0
                    session.refreshAttemptsOnTaskList = 0
                    session.prModalScrollAttempts = 0
                    session.lastActionKey = ""
                    session.sameActionAttempts = 0
                    session.countedNextTaskScreen = false
                    if (session.instagramEnteredAtMs == 0L) {
                        session.instagramEnteredAtMs = System.currentTimeMillis()
                    }

                    val isLikeMode = session.currentTaskKind == InstagramTaskKind.LIKE ||
                        (session.expectedInstagramUsername == null &&
                            AccessibilityNodeFinder.isInstagramReelsOrPostScreen(igNodes, realW, realH, igBounds))
                    val handled = if (isLikeMode) {
                        session.currentTaskKind = InstagramTaskKind.LIKE
                        handleInstagramLikeScreen(session, igRoot, igNodes, realW, realH, dm.density, igBounds, fromInstagramApp = true)
                    } else {
                        handleInstagramFollowScreen(session, igRoot, igNodes, realW, realH, dm.density, igBounds, fromInstagramApp = true)
                    }

                    if (handled) {
                        session.waitingSinceMs = 0L
                        session.lastLoggedWaitingMsg = ""
                    } else {
                        if (session.waitingSinceMs == 0L) session.waitingSinceMs = System.currentTimeMillis()
                        val elapsedSec = (System.currentTimeMillis() - session.waitingSinceMs) / 1000L
                        RobotStateStore.updateBotState(
                            target = target,
                            status = RobotRunStatus.WAITING_LOADING,
                            step = WorkflowStep.WAIT_AND_SUIVRE,
                            detail = "App IG chargement (${elapsedSec}s)…"
                        )
                        if (AccessibilityNodeFinder.isInstagramProfileUnavailable(igNodes)) {
                            session.waitingSinceMs = 0L
                            handleBrokenInstagramProfile(session, realW, realH, igBounds, fromInstagramApp = true)
                        } else {
                            session.nextEligibleStepAtMs = System.currentTimeMillis() + 180L
                        }
                    }
                    return
                } else if (session.hasVisitedInstagramForCurrentTask && browserPair == null) {
                    returnToBrowserFromInstagramApp(session)
                    return
                }
            }
        } else if (justOpenedLink && browserPair == null && (isInstagramAppForeground() || (!chromeSession.isActive && isChromeForeground()))) {
            // Via Browser must NEVER work inside Instagram APK or Chrome — return immediately to Via!
            RobotStateStore.addLog("Via: tsy mivoaka makany Chrome/App IG — miverina Via")
            launchBrowser(BotTarget.VIA)
            session.nextEligibleStepAtMs = System.currentTimeMillis() + 500L
            return
        }

        // 1. Locate browser window (Chrome or Via)
        if (browserPair == null) {
            val pm = getSystemService(POWER_SERVICE) as? PowerManager
            val km = getSystemService(KEYGUARD_SERVICE) as? KeyguardManager
            val screenLocked = (pm != null && !pm.isInteractive) || (km != null && km.isKeyguardLocked)
            if (session.waitingSinceMs == 0L) session.waitingSinceMs = System.currentTimeMillis()
            val elapsedSec = (System.currentTimeMillis() - session.waitingSinceMs) / 1000L

            val otherRunning = if (target == BotTarget.CHROME) viaSession.isActive else chromeSession.isActive
            RobotStateStore.updateBotState(
                target = target,
                status = RobotRunStatus.WAITING_LOADING,
                detail = when {
                    screenLocked -> "Écran mikatona"
                    otherRunning -> "$tag: ataovy demi-écran/flottant"
                    else -> "$tag tsy hita (${elapsedSec}s)"
                }
            )
            // Only auto-relaunch if the other bot isn't actively occupying full screen
            if (!screenLocked && !otherRunning && elapsedSec >= 4L) {
                RobotStateStore.addLog("$tag: fanokafana indray")
                launchBrowser(target)
                session.waitingSinceMs = System.currentTimeMillis()
            }
            session.nextEligibleStepAtMs = System.currentTimeMillis() + 500L
            return
        }

        val (root, winBounds) = browserPair
        val nodes = collectSmartNodes(root, realW, realH, winBounds)

        // 2. If browser tab tray is open, close Instagram Web tab or pick pr.social tab
        if (AccessibilityNodeFinder.isBrowserTabTrayOpen(nodes)) {
            session.waitingSinceMs = 0L
            val closeIgBtn = AccessibilityNodeFinder.findBrowserCloseInstagramTabInTray(nodes, realH, winBounds)
            val prTab = AccessibilityNodeFinder.findBrowserPrSocialTabInTray(nodes)
            when {
                closeIgBtn != null -> {
                    RobotStateStore.addLog("$tag: fanidiana onglet Instagram")
                    tapSnapshot(closeIgBtn, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
                }
                prTab != null -> {
                    RobotStateStore.addLog("$tag: miverina onglet pr.social")
                    tapSnapshot(prTab, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
                }
                else -> {
                    performSafeBack(nodes, realW, realH, winBounds)
                }
            }
            session.nextEligibleStepAtMs = System.currentTimeMillis() + 300L
            return
        }

        // 3. Instagram Web tab inside Via (PRIMARY for Via!) or fallback inside Chrome
        if (AccessibilityNodeFinder.isBrowserOnInstagramWebPage(nodes, realH, winBounds)) {
            session.scrollAttemptsOnTaskList = 0
            session.refreshAttemptsOnTaskList = 0
            session.prModalScrollAttempts = 0
            session.lastActionKey = ""
            session.sameActionAttempts = 0
            session.countedNextTaskScreen = false
            if (session.instagramEnteredAtMs == 0L) {
                session.instagramEnteredAtMs = System.currentTimeMillis()
            }

            val dismissBtn = AccessibilityNodeFinder.findInstagramWebDismissPopupButton(nodes, realH, winBounds)
            if (dismissBtn != null) {
                RobotStateStore.addLog("$tag IG Web: manidy popup")
                tapSnapshot(dismissBtn, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
                session.nextEligibleStepAtMs = System.currentTimeMillis() + 240L
                return
            }

            val isLikeMode = session.currentTaskKind == InstagramTaskKind.LIKE ||
                (session.expectedInstagramUsername == null &&
                    AccessibilityNodeFinder.isInstagramReelsOrPostScreen(nodes, realW, realH, winBounds))
            val handled = if (isLikeMode) {
                session.currentTaskKind = InstagramTaskKind.LIKE
                handleInstagramLikeScreen(session, root, nodes, realW, realH, dm.density, winBounds, fromInstagramApp = false)
            } else {
                handleInstagramFollowScreen(session, root, nodes, realW, realH, dm.density, winBounds, fromInstagramApp = false)
            }

            if (handled) {
                session.waitingSinceMs = 0L
                session.lastLoggedWaitingMsg = ""
            } else {
                if (session.waitingSinceMs == 0L) session.waitingSinceMs = System.currentTimeMillis()
                val elapsedSec = (System.currentTimeMillis() - session.waitingSinceMs) / 1000L
                RobotStateStore.updateBotState(
                    target = target,
                    status = RobotRunStatus.WAITING_LOADING,
                    step = WorkflowStep.WAIT_AND_SUIVRE,
                    detail = "IG Web chargement (${elapsedSec}s)…"
                )
                if (AccessibilityNodeFinder.isInstagramProfileUnavailable(nodes)) {
                    session.waitingSinceMs = 0L
                    handleBrokenInstagramProfile(session, realW, realH, winBounds, fromInstagramApp = false)
                } else {
                    session.nextEligibleStepAtMs = System.currentTimeMillis() + 160L
                }
            }
            return
        } else {
            session.instagramEnteredAtMs = 0L
            session.igProfileConfirmed = false
            session.igScrollAttempts = 0
            val tabBtn = AccessibilityNodeFinder.findBrowserTabSwitcherButton(nodes, realW, realH, winBounds)
            val parsedCount = AccessibilityNodeFinder.parseBrowserTabCount(tabBtn)
            if (parsedCount != null && parsedCount > 0) {
                session.prSocialTabCountBeforeLink = parsedCount
            }
        }

        // 4. On pr.social (mobile OR desktop "version ordinateur" OR split-screen)
        if (!AccessibilityNodeFinder.isOnPrSocialPage(nodes)) {
            if (session.waitingSinceMs == 0L) session.waitingSinceMs = System.currentTimeMillis()
            val elapsedSec = (System.currentTimeMillis() - session.waitingSinceMs) / 1000L
            RobotStateStore.updateBotState(
                target = target,
                status = RobotRunStatus.WAITING_LOADING,
                detail = "Miandry pr.social ($tag ${elapsedSec}s)…"
            )
            session.nextEligibleStepAtMs = System.currentTimeMillis() + 260L
            return
        }

        // Skip Commentaire modal cleanly
        if (AccessibilityNodeFinder.isCommentTaskModalOpen(nodes)) {
            session.waitingSinceMs = 0L
            session.lastLoggedWaitingMsg = ""
            session.scrollAttemptsOnTaskList = 0
            session.refreshAttemptsOnTaskList = 0
            session.prModalScrollAttempts = 0
            session.countedNextTaskScreen = false
            session.hasVisitedInstagramForCurrentTask = false
            session.expectedInstagramUsername = null
            session.returnedToBrowserAtMs = 0L
            session.hasWaitedPostReturnVerifyDelay = false
            session.verifyStartedAtMs = 0L
            session.lastVerifyTapAtMs = 0L
            session.lastActionKey = ""
            session.sameActionAttempts = 0
            session.currentTaskKind = InstagramTaskKind.FOLLOW

            RobotStateStore.updateBotState(
                target = target,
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
                    tapSnapshot(cancelBtn, preferNodeClickFirst = false, pauseOnRepeatedFailure = false)
                    session.nextEligibleStepAtMs = System.currentTimeMillis() + 280L
                }
                soldeTabBefore != null || tachesTabBefore != null -> {
                    session.soldeTachesCycleCount++
                    refreshViaSoldeAndTaches(
                        session = session,
                        screenWidth = realW,
                        screenHeight = realH,
                        density = dm.density,
                        soldeTab = soldeTabBefore,
                        tachesTab = tachesTabBefore,
                        preferDomClick = (session.soldeTachesCycleCount % 2 == 0),
                        winBounds = winBounds
                    )
                }
                else -> {
                    performSafeBack(nodes, realW, realH, winBounds)
                    session.nextEligibleStepAtMs = System.currentTimeMillis() + 320L
                }
            }
            return
        }

        AccessibilityNodeFinder.detectChromeTaskKind(nodes)?.let { detected ->
            session.currentTaskKind = detected
        }

        // Priority A: "Tâche suivante →"
        val nextTaskBtn = AccessibilityNodeFinder.findNextTaskButton(nodes)
        if (nextTaskBtn != null) {
            session.waitingSinceMs = 0L
            session.lastLoggedWaitingMsg = ""
            session.scrollAttemptsOnTaskList = 0
            session.refreshAttemptsOnTaskList = 0
            session.prModalScrollAttempts = 0
            session.hasVisitedInstagramForCurrentTask = false
            session.expectedInstagramUsername = null
            session.returnedToBrowserAtMs = 0L
            session.hasWaitedPostReturnVerifyDelay = false
            session.verifyStartedAtMs = 0L
            session.lastVerifyTapAtMs = 0L
            session.currentTaskKind = InstagramTaskKind.FOLLOW

            if (session.lastActionKey != "next_task") {
                session.lastActionKey = "next_task"
                session.sameActionAttempts = 0
            }
            session.sameActionAttempts++
            val preferDom = (session.sameActionAttempts % 2 == 0)

            val spotsTaken = AccessibilityNodeFinder.isAllSpotsTaken(nodes)
            if (spotsTaken) {
                RobotStateStore.updateBotState(
                    target = target,
                    status = RobotRunStatus.RUNNING,
                    step = WorkflowStep.TAP_NEXT_TASK,
                    detail = "Places prises → Suivante"
                )
            } else {
                if (!session.countedNextTaskScreen) {
                    RobotStateStore.incrementSessionCompleted(target)
                    preferencesRepository.incrementTotalCompletedTasks()
                    session.countedNextTaskScreen = true
                }
                val countNow = RobotStateStore.stateOf(target).sessionCompleted
                RobotStateStore.updateBotState(
                    target = target,
                    status = RobotRunStatus.RUNNING,
                    step = WorkflowStep.TAP_NEXT_TASK,
                    detail = "Validé (#$countNow) → Suivante"
                )
                if (session.sameActionAttempts == 1) {
                    RobotStateStore.addLog("$tag: tâche #$countNow validée!")
                }
            }

            tapSnapshot(nextTaskBtn, preferNodeClickFirst = preferDom)
            session.nextEligibleStepAtMs = System.currentTimeMillis() + 360L
            return
        }

        // Priority B: "Vérifier mon abonnement / J'aime" AFTER visiting Instagram
        // Waits 2 FULL seconds after returning from Instagram, then checks loading bar, then keeps up to 2 min wait!
        val verifyBtn = AccessibilityNodeFinder.findVerifySubscriptionButton(nodes)
        if (verifyBtn != null && session.hasVisitedInstagramForCurrentTask) {
            session.waitingSinceMs = 0L
            session.lastLoggedWaitingMsg = ""
            session.scrollAttemptsOnTaskList = 0
            session.prModalScrollAttempts = 0
            session.countedNextTaskScreen = false

            val now = System.currentTimeMillis()
            if (!session.hasWaitedPostReturnVerifyDelay) {
                val sinceReturnMs = if (session.returnedToBrowserAtMs > 0L) now - session.returnedToBrowserAtMs else 0L
                val remainingWait = (POST_RETURN_VERIFY_WAIT_MS - sinceReturnMs).coerceIn(0L, POST_RETURN_VERIFY_WAIT_MS)
                if (remainingWait > 0L) {
                    val waitSec = ((remainingWait + 999L) / 1000L)
                    RobotStateStore.updateBotState(
                        target = target,
                        status = RobotRunStatus.WAITING_LOADING,
                        step = WorkflowStep.TAP_VERIFIER,
                        detail = "Miandry ${waitSec}s → Vérifier"
                    )
                    session.nextEligibleStepAtMs = now + minOf(250L, remainingWait)
                    return
                }
                session.hasWaitedPostReturnVerifyDelay = true
            }

            val browserLoading = AccessibilityNodeFinder.hasInstagramTopLoadingBar(root, realW, realH, dm.density, winBounds)
            if (session.verifyStartedAtMs == 0L) {
                if (browserLoading) {
                    RobotStateStore.updateBotState(
                        target = target,
                        status = RobotRunStatus.WAITING_LOADING,
                        step = WorkflowStep.TAP_VERIFIER,
                        detail = "Chargement alohan'ny Vérifier…"
                    )
                    session.nextEligibleStepAtMs = now + 180L
                    return
                }
                session.verifyStartedAtMs = now
                session.lastVerifyTapAtMs = now
                if (session.lastActionKey != "verify") {
                    session.lastActionKey = "verify"
                    session.sameActionAttempts = 0
                }
                session.sameActionAttempts++
                val label = verifyBtn.combinedLabel.ifBlank { "Vérifier" }
                RobotStateStore.updateBotState(
                    target = target,
                    status = RobotRunStatus.RUNNING,
                    step = WorkflowStep.TAP_VERIFIER,
                    detail = "Clic : $label"
                )
                RobotStateStore.addLog("$tag: clic $label")
                tapSnapshot(verifyBtn, preferNodeClickFirst = false)
                session.nextEligibleStepAtMs = now + 360L
                return
            }

            val elapsedVerifyMs = now - session.verifyStartedAtMs
            val elapsedSec = elapsedVerifyMs / 1000L
            if (elapsedVerifyMs >= VERIFY_MAX_WAIT_MS) {
                RobotStateStore.addLog("$tag: Vérifier niandry 2min — miverina mitady", isError = true)
                session.hasVisitedInstagramForCurrentTask = false
                session.expectedInstagramUsername = null
                session.returnedToBrowserAtMs = 0L
                session.hasWaitedPostReturnVerifyDelay = false
                session.verifyStartedAtMs = 0L
                session.lastVerifyTapAtMs = 0L
                session.nextEligibleStepAtMs = now + 260L
                return
            }

            if (browserLoading) {
                RobotStateStore.updateBotState(
                    target = target,
                    status = RobotRunStatus.WAITING_LOADING,
                    step = WorkflowStep.TAP_VERIFIER,
                    detail = "Vérif. (${elapsedSec}s / 120s)…"
                )
                session.nextEligibleStepAtMs = now + 200L
                return
            }

            if (now - session.lastVerifyTapAtMs >= VERIFY_RETRY_INTERVAL_MS) {
                session.lastVerifyTapAtMs = now
                session.sameActionAttempts++
                val preferDom = (session.sameActionAttempts % 2 == 0)
                val label = verifyBtn.combinedLabel.ifBlank { "Vérifier" }
                RobotStateStore.updateBotState(
                    target = target,
                    status = RobotRunStatus.RUNNING,
                    step = WorkflowStep.TAP_VERIFIER,
                    detail = "Vérifier indray (${elapsedSec}s)"
                )
                RobotStateStore.addLog("$tag: nouvel essai $label (${elapsedSec}s)")
                tapSnapshot(verifyBtn, preferNodeClickFirst = preferDom)
                session.nextEligibleStepAtMs = now + 320L
            } else {
                RobotStateStore.updateBotState(
                    target = target,
                    status = RobotRunStatus.WAITING_LOADING,
                    step = WorkflowStep.TAP_VERIFIER,
                    detail = "Miandry (${elapsedSec}s / 120s)"
                )
                session.nextEligibleStepAtMs = now + 220L
            }
            return
        }

        // Priority B2: "Une pause pour protéger vos comptes"
        val protectionPause = AccessibilityNodeFinder.findAccountProtectionPause(nodes, realH, winBounds)
        if (protectionPause != null) {
            session.waitingSinceMs = 0L
            session.lastLoggedWaitingMsg = ""
            session.scrollAttemptsOnTaskList = 0
            session.refreshAttemptsOnTaskList = 0
            session.prModalScrollAttempts = 0
            session.soldeTachesCycleCount = 0
            session.lastActionKey = ""
            session.sameActionAttempts = 0
            session.countedNextTaskScreen = false
            session.hasVisitedInstagramForCurrentTask = false
            session.expectedInstagramUsername = null
            session.returnedToBrowserAtMs = 0L
            session.hasWaitedPostReturnVerifyDelay = false
            session.verifyStartedAtMs = 0L
            session.lastVerifyTapAtMs = 0L

            val waitSeconds = if (protectionPause.remainingSeconds != null) {
                protectionPause.remainingSeconds + ACCOUNT_PROTECTION_EXTRA_SECONDS
            } else {
                ACCOUNT_PROTECTION_FALLBACK_SECONDS
            }
            session.protectionPauseUntilMs = System.currentTimeMillis() + (waitSeconds * 1000L)
            session.lastPauseDisplaySec = waitSeconds
            RobotStateStore.addLog("$tag: pause compte (${formatCooldownDuration(waitSeconds)})")
            RobotStateStore.updateBotState(
                target = target,
                status = RobotRunStatus.WAITING_LOADING,
                step = WorkflowStep.IDLE,
                detail = "Pause compte — ${formatCooldownDuration(waitSeconds)}"
            )
            session.nextEligibleStepAtMs = System.currentTimeMillis() + 900L
            return
        }

        // Priority C: "www.instagram..." link — STRICTLY ONLY inside an active PR.social task modal!
        val igLink = AccessibilityNodeFinder.findInstagramLinkNode(nodes, realH, winBounds)
        if (igLink != null && !session.hasVisitedInstagramForCurrentTask) {
            session.waitingSinceMs = 0L
            session.lastLoggedWaitingMsg = ""
            session.scrollAttemptsOnTaskList = 0
            session.prModalScrollAttempts = 0
            session.countedNextTaskScreen = false
            AccessibilityNodeFinder.detectChromeTaskKind(nodes)?.let { session.currentTaskKind = it }
            session.expectedInstagramUsername = if (session.currentTaskKind == InstagramTaskKind.LIKE) {
                null
            } else {
                AccessibilityNodeFinder.extractUsernameFromInstagramUrl(igLink.combinedLabel)
                    ?: AccessibilityNodeFinder.extractModalTargetUsername(nodes, realH, winBounds)
                    ?: session.expectedInstagramUsername
            }

            if (session.lastActionKey != "ig_link") {
                session.lastActionKey = "ig_link"
                session.sameActionAttempts = 0
            }
            session.sameActionAttempts++
            val preferDom = (session.sameActionAttempts % 2 == 0)

            val (tapX, tapY) = AccessibilityNodeFinder.safeInstagramLinkTapPoint(igLink, winBounds.width())
            session.instagramEnteredAtMs = 0L
            session.igProfileConfirmed = false
            session.igScrollAttempts = 0
            val badge = if (session.currentTaskKind == InstagramTaskKind.LIKE) "J'adore" else "Suivre"
            val dest = if (useInstagramApp) "App IG" else "IG Web"
            RobotStateStore.updateBotState(
                target = target,
                status = RobotRunStatus.RUNNING,
                step = WorkflowStep.OPEN_INSTAGRAM,
                detail = session.expectedInstagramUsername?.let { "Ouverture @$it ($dest)…" }
                    ?: "Ouverture $dest ($badge)…"
            )
            if (session.sameActionAttempts == 1) {
                val userMsg = session.expectedInstagramUsername?.let { " — tadidy @$it" } ?: ""
                RobotStateStore.addLog("$tag: ouverture lien $dest ($badge)$userMsg")
            }

            session.lastOpenedIgLinkAtMs = System.currentTimeMillis()
            tapAtPointOrNode(
                rawX = tapX,
                rawY = tapY,
                node = igLink.node,
                preferNodeClickFirst = preferDom
            )
            session.nextEligibleStepAtMs = System.currentTimeMillis() + 650L
            return
        }

        // Priority D: "Commencer" button (ready)
        val startBtn = AccessibilityNodeFinder.findStartTaskButton(nodes)
        if (startBtn != null) {
            session.waitingSinceMs = 0L
            session.lastLoggedWaitingMsg = ""
            session.scrollAttemptsOnTaskList = 0
            session.prModalScrollAttempts = 0
            session.countedNextTaskScreen = false
            session.hasVisitedInstagramForCurrentTask = false
            AccessibilityNodeFinder.detectChromeTaskKind(nodes)?.let { session.currentTaskKind = it }
            session.expectedInstagramUsername = if (session.currentTaskKind == InstagramTaskKind.LIKE) {
                null
            } else {
                AccessibilityNodeFinder.extractModalTargetUsername(nodes, realH, winBounds)
                    ?: session.expectedInstagramUsername
            }

            if (session.lastActionKey != "commencer") {
                session.lastActionKey = "commencer"
                session.sameActionAttempts = 0
            }
            session.sameActionAttempts++
            val preferDom = (session.sameActionAttempts % 2 == 0)

            RobotStateStore.updateBotState(
                target = target,
                status = RobotRunStatus.RUNNING,
                step = WorkflowStep.TAP_COMMENCER,
                detail = "Clic : Commencer"
            )
            if (session.sameActionAttempts == 1) {
                RobotStateStore.addLog("$tag: clic Commencer")
            }

            tapSnapshot(startBtn, preferNodeClickFirst = preferDom)
            session.nextEligibleStepAtMs = System.currentTimeMillis() + 450L
            return
        }

        // Priority D2: "Commencer dans Xs" countdown
        if (AccessibilityNodeFinder.isStartTaskCountdownActive(nodes)) {
            session.waitingSinceMs = 0L
            session.lastActionKey = ""
            session.sameActionAttempts = 0
            RobotStateStore.updateBotState(
                target = target,
                status = RobotRunStatus.WAITING_LOADING,
                step = WorkflowStep.TAP_COMMENCER,
                detail = "Chrono Commencer…"
            )
            session.nextEligibleStepAtMs = System.currentTimeMillis() + 240L
            return
        }

        // Priority E: Task list row ("Abonnement sur Instagram" or "J'aime sur Instagram")
        val taskRow = AccessibilityNodeFinder.findInstagramTaskRow(nodes, realH, realW, winBounds)
        if (taskRow != null) {
            session.waitingSinceMs = 0L
            session.lastLoggedWaitingMsg = ""
            session.scrollAttemptsOnTaskList = 0
            session.refreshAttemptsOnTaskList = 0
            session.prModalScrollAttempts = 0
            session.soldeTachesCycleCount = 0
            session.countedNextTaskScreen = false
            session.hasVisitedInstagramForCurrentTask = false
            session.expectedInstagramUsername = null
            session.returnedToBrowserAtMs = 0L
            session.hasWaitedPostReturnVerifyDelay = false
            session.verifyStartedAtMs = 0L
            session.lastVerifyTapAtMs = 0L

            val rowNorm = taskRow.combinedLabel.replace('’', '\'').replace('‘', '\'')
            session.currentTaskKind = if (
                rowNorm.contains("j'aime", ignoreCase = true) ||
                rowNorm.contains("jaime", ignoreCase = true)
            ) {
                InstagramTaskKind.LIKE
            } else {
                InstagramTaskKind.FOLLOW
            }

            if (session.lastActionKey != "task_row") {
                session.lastActionKey = "task_row"
                session.sameActionAttempts = 0
            }
            session.sameActionAttempts++
            val preferDom = (session.sameActionAttempts % 2 == 0)

            val taskTitle = if (session.currentTaskKind == InstagramTaskKind.LIKE) {
                "J'aime sur Instagram"
            } else {
                "Abonnement sur Instagram"
            }
            RobotStateStore.updateBotState(
                target = target,
                status = RobotRunStatus.RUNNING,
                step = WorkflowStep.SELECT_TASK,
                detail = "Sélection : $taskTitle"
            )
            if (session.sameActionAttempts == 1) {
                RobotStateStore.addLog("$tag: clic $taskTitle")
            }

            tapSnapshot(taskRow, preferNodeClickFirst = preferDom)
            session.nextEligibleStepAtMs = System.currentTimeMillis() + 380L
            return
        }

        // Fallback: Smart scroll inside split-screen / desktop modal, then fast refresh when no tasks!
        if (session.waitingSinceMs == 0L) session.waitingSinceMs = System.currentTimeMillis()
        val elapsedMs = System.currentTimeMillis() - session.waitingSinceMs
        val noTasksText = AccessibilityNodeFinder.isNoTasksAvailable(nodes)
        val hasCommentTask = AccessibilityNodeFinder.hasCommentTaskOnScreen(nodes)
        val modalOpen = AccessibilityNodeFinder.isTaskModalOpen(nodes)
        val soldeTab = AccessibilityNodeFinder.findPrSocialBottomTab(nodes, "solde", realH, realW, winBounds)
        val tachesTab = AccessibilityNodeFinder.findPrSocialBottomTab(nodes, "taches", realH, realW, winBounds)

        // If modal IS open (e.g., split-screen / desktop layout hiding Commencer, lien IG, or Vérifier!), scroll to reveal it!
        if (modalOpen && session.prModalScrollAttempts < 3 && elapsedMs >= 350L) {
            session.prModalScrollAttempts++
            val scrollUp = (session.prModalScrollAttempts == 3)
            val startY = if (scrollUp) 0.30f else 0.78f
            val endY = if (scrollUp) 0.78f else 0.28f
            RobotStateStore.updateBotState(
                target = target,
                status = RobotRunStatus.RUNNING,
                detail = "Scroll tâche (#${session.prModalScrollAttempts})…"
            )
            performVerticalSwipe(realW, realH, startY, endY, 240L, winBounds, xFraction = 0.55f)
            session.waitingSinceMs = System.currentTimeMillis()
            session.nextEligibleStepAtMs = System.currentTimeMillis() + 280L
            return
        }

        if (session.hasVisitedInstagramForCurrentTask && !modalOpen && elapsedMs >= 8_000L) {
            session.hasVisitedInstagramForCurrentTask = false
        }

        // If we somehow landed on Portefeuille / Tableau de bord / Parrainage / Profil, ALWAYS tap Tâches directly!
        val onOtherSection = AccessibilityNodeFinder.isOnOtherPrSocialSection(nodes, realW, realH, winBounds)
        if (onOtherSection && tachesTab != null) {
            session.soldeTachesCycleCount++
            RobotStateStore.updateBotState(
                target = target,
                status = RobotRunStatus.RUNNING,
                detail = "Retour Tâches…"
            )
            RobotStateStore.addLog("$tag: miverina ao amin'ny Tâches")
            tapAtPointOrNode(
                rawX = tachesTab.tapX,
                rawY = tachesTab.tapY,
                node = tachesTab.node,
                preferNodeClickFirst = (session.soldeTachesCycleCount % 2 == 0),
                pauseOnRepeatedFailure = false
            )
            session.waitingSinceMs = System.currentTimeMillis()
            session.nextEligibleStepAtMs = System.currentTimeMillis() + 650L
            return
        }

        // Fast refresh immediately when empty state ("no tasks") or after quick scroll check on task list!
        val refreshPageBtn = AccessibilityNodeFinder.findRefreshPageButton(nodes, realH, winBounds)
        if (!modalOpen && refreshPageBtn != null && (noTasksText || elapsedMs >= 650L)) {
            session.soldeTachesCycleCount++
            RobotStateStore.updateBotState(
                target = target,
                status = RobotRunStatus.WAITING_LOADING,
                detail = "Actualisation (#${session.soldeTachesCycleCount})…"
            )
            tapSnapshot(refreshPageBtn, preferNodeClickFirst = (session.soldeTachesCycleCount % 2 == 0), pauseOnRepeatedFailure = false)
            session.scrollAttemptsOnTaskList = 0
            session.waitingSinceMs = System.currentTimeMillis()
            session.nextEligibleStepAtMs = System.currentTimeMillis() + 650L
        } else if ((!modalOpen || elapsedMs >= 2600L) &&
            (tachesTab != null && (soldeTab != null || onOtherSection)) &&
            (noTasksText || (hasCommentTask && elapsedMs >= 300L) || elapsedMs >= 600L)
        ) {
            session.soldeTachesCycleCount++
            session.prModalScrollAttempts = 0
            RobotStateStore.updateBotState(
                target = target,
                status = RobotRunStatus.WAITING_LOADING,
                detail = "Actualisation (#${session.soldeTachesCycleCount})…"
            )
            refreshViaSoldeAndTaches(
                session = session,
                screenWidth = realW,
                screenHeight = realH,
                density = dm.density,
                soldeTab = if (onOtherSection) null else soldeTab,
                tachesTab = tachesTab,
                preferDomClick = (session.soldeTachesCycleCount % 2 == 0),
                winBounds = winBounds
            )
            session.scrollAttemptsOnTaskList = 0
            session.refreshAttemptsOnTaskList = 0
            session.waitingSinceMs = System.currentTimeMillis()
        } else if (!modalOpen && !noTasksText && elapsedMs >= 450L && session.scrollAttemptsOnTaskList < 2) {
            session.scrollAttemptsOnTaskList++
            val swipeDownToRevealMore = (session.scrollAttemptsOnTaskList == 1)
            val startY = if (swipeDownToRevealMore) 0.76f else 0.32f
            val endY = if (swipeDownToRevealMore) 0.28f else 0.76f
            RobotStateStore.updateBotState(
                target = target,
                status = RobotRunStatus.RUNNING,
                detail = "Scroll tâche…"
            )
            performVerticalSwipe(realW, realH, startY, endY, 220L, winBounds, xFraction = 0.55f)
            session.waitingSinceMs = System.currentTimeMillis()
            session.nextEligibleStepAtMs = System.currentTimeMillis() + 260L
        } else if (!modalOpen && (noTasksText || elapsedMs >= 1400L)) {
            session.refreshAttemptsOnTaskList++
            refreshPrSocial(session, nodes, realW, realH, session.scrollAttemptsOnTaskList > 0, winBounds)
            session.scrollAttemptsOnTaskList = 0
            session.waitingSinceMs = System.currentTimeMillis()
        } else {
            RobotStateStore.updateBotState(
                target = target,
                status = RobotRunStatus.WAITING_LOADING,
                detail = "Fikarohana tâche (${elapsedMs / 1000L}s)…"
            )
            session.nextEligibleStepAtMs = System.currentTimeMillis() + 200L
        }
    }

    private suspend fun handleInstagramFollowScreen(
        session: BotSession,
        root: AccessibilityNodeInfo?,
        nodes: List<ScreenNodeSnapshot>,
        screenWidth: Int,
        screenHeight: Int,
        density: Float,
        winBounds: Rect,
        fromInstagramApp: Boolean
    ): Boolean {
        val target = session.target
        val surfaceTag = if (fromInstagramApp) "App IG" else "${target.shortLabel} IG Web"
        val timeInIgMs = System.currentTimeMillis() - session.instagramEnteredAtMs
        val maxLoadingMs = currentConfig.loadingTimeoutSeconds * 1000L
        val targetUsername = session.expectedInstagramUsername
        val targetMatches = targetUsername?.let {
            AccessibilityNodeFinder.isExpectedProfileVisible(nodes, it, screenHeight, winBounds)
        } ?: false
        if (targetMatches && !session.igProfileConfirmed) {
            session.igProfileConfirmed = true
            RobotStateStore.addLog("$surfaceTag: voamarina @$targetUsername ✓")
        }

        if (AccessibilityNodeFinder.hasInstagramTopLoadingBar(root, screenWidth, screenHeight, density, winBounds) &&
            timeInIgMs < maxLoadingMs
        ) {
            return false
        }

        if (timeInIgMs >= 1200L && AccessibilityNodeFinder.isInstagramProfileUnavailable(nodes)) {
            RobotStateStore.addLog("$surfaceTag: profil introuvable", isError = true)
            handleBrokenInstagramProfile(session, screenWidth, screenHeight, winBounds, fromInstagramApp)
            return true
        }

        // Strict @username verification before clicking Suivre/S'abonner/Follow OR trusting déjà suivi
        if (targetUsername != null && !targetMatches && !session.igProfileConfirmed) {
            val urlNow = AccessibilityNodeFinder.getBrowserUrlBarText(nodes, screenHeight, winBounds)
            val urlUsername = AccessibilityNodeFinder.extractUsernameFromInstagramUrl(urlNow)
            val definiteWrongUser = urlUsername != null && !urlUsername.equals(targetUsername, ignoreCase = true)
            if (definiteWrongUser && timeInIgMs >= 2200L) {
                RobotStateStore.addLog("$surfaceTag: diso profil (@$urlUsername != @$targetUsername) — miverina", isError = true)
                finishInstagramVisit(session, screenWidth, screenHeight, fromInstagramApp, markVisited = false)
                return true
            }

            // If split-screen or desktop view hides the @username header, gently scroll to reveal it
            val profileHeaderVisible = AccessibilityNodeFinder.isInstagramProfileHeaderVisible(nodes)
            val followOrFollowingVisible =
                AccessibilityNodeFinder.findInstagramFollowButton(nodes, screenWidth, screenHeight, winBounds) != null ||
                    AccessibilityNodeFinder.isAlreadyFollowingOnInstagram(nodes, screenWidth, screenHeight, winBounds)

            if (!definiteWrongUser && timeInIgMs >= 4500L && (followOrFollowingVisible || profileHeaderVisible)) {
                session.igProfileConfirmed = true
                RobotStateStore.addLog("$surfaceTag: tsy voavaky @$targetUsername — mandray profil eo anoloana")
            } else if (timeInIgMs >= 14_000L) {
                RobotStateStore.addLog("$surfaceTag: niandry 14s @$targetUsername — miverina tsy manao Vérifier", isError = true)
                finishInstagramVisit(session, screenWidth, screenHeight, fromInstagramApp, markVisited = false)
                return true
            } else {
                if (timeInIgMs >= 1800L && session.igScrollAttempts < 2 && !followOrFollowingVisible) {
                    session.igScrollAttempts++
                    val swipeUpToTop = (session.igScrollAttempts == 1)
                    val sY = if (swipeUpToTop) 0.28f else 0.72f
                    val eY = if (swipeUpToTop) 0.78f else 0.30f
                    performVerticalSwipe(screenWidth, screenHeight, sY, eY, 240L, winBounds, xFraction = 0.50f)
                }
                RobotStateStore.updateBotState(
                    target = target,
                    status = RobotRunStatus.WAITING_LOADING,
                    step = WorkflowStep.WAIT_AND_SUIVRE,
                    detail = "Mitady @$targetUsername (${timeInIgMs / 1000L}s)…"
                )
                val waitMsg = "waiting_user_$targetUsername"
                if (timeInIgMs >= 3000L && session.lastLoggedWaitingMsg != waitMsg) {
                    session.lastLoggedWaitingMsg = waitMsg
                    RobotStateStore.addLog("$surfaceTag: miandry fanamarinana @$targetUsername")
                }
                session.nextEligibleStepAtMs = System.currentTimeMillis() + 220L
                return true
            }
        }

        // Always check for an active Suivre / S'abonner / Sabonner button FIRST so a stray label
        // elsewhere on the page can NEVER make the robot wrongly skip an unfollowed profile!
        val followBtn = AccessibilityNodeFinder.findInstagramFollowButton(nodes, screenWidth, screenHeight, winBounds)
        val alreadyFollowing = AccessibilityNodeFinder.isAlreadyFollowingOnInstagram(nodes, screenWidth, screenHeight, winBounds)

        // Only return straight to PR.social (without tapping Instagram) when truly ALREADY followed
        // and NO Suivre / S'abonner / Sabonner button is displayed on the profile.
        if (followBtn == null && alreadyFollowing) {
            val safeToTrust = (targetUsername != null && (targetMatches || session.igProfileConfirmed)) ||
                (targetUsername == null && timeInIgMs >= 1400L)
            if (!safeToTrust) return false

            RobotStateStore.addLog("$surfaceTag: efa voasuivre" + (targetUsername?.let { " (@$it)" } ?: "") + " — retour direct")
            finishInstagramVisit(session, screenWidth, screenHeight, fromInstagramApp, markVisited = true)
            return true
        }

        val profileSettled = targetMatches || session.igProfileConfirmed || timeInIgMs >= 550L
        if (followBtn != null) {
            if (!profileSettled) return false

            // Short settle + fresh bounds re-read prevents tapping mid-layout-shift
            waitWithPauseSupport(session, 160L)
            if (!session.isActive) return true

            var confirmedFollowed = false
            var tappedAtLeastOnce = false
            for (attempt in 0 until 3) {
                val activePair = if (fromInstagramApp) findInstagramAppWindow() else findBrowserWindow(target)
                val activeBtn: ScreenNodeSnapshot
                if (activePair != null) {
                    val (curRoot, curBounds) = activePair
                    val curNodes = collectSmartNodes(curRoot, screenWidth, screenHeight, curBounds)
                    val curFollowBtn = AccessibilityNodeFinder.findInstagramFollowButton(curNodes, screenWidth, screenHeight, curBounds)
                    val curAlreadyFollowing = AccessibilityNodeFinder.isAlreadyFollowingOnInstagram(curNodes, screenWidth, screenHeight, curBounds)
                    if (curFollowBtn == null && curAlreadyFollowing) {
                        confirmedFollowed = true
                        RobotStateStore.addLog("$surfaceTag: voamarina efa voasuivre ✓")
                        break
                    }
                    activeBtn = curFollowBtn ?: if (attempt == 0) followBtn else break
                } else {
                    if (attempt == 0) activeBtn = followBtn else break
                }

                val label = activeBtn.combinedLabel.ifBlank { "Suivre" }
                val preferDom = (attempt == 2)
                val allowAutoNode = (attempt != 1)
                RobotStateStore.updateBotState(
                    target = target,
                    status = RobotRunStatus.RUNNING,
                    step = WorkflowStep.WAIT_AND_SUIVRE,
                    detail = (targetUsername?.let { "@$it — " } ?: "") + "$label (${attempt + 1}/3)"
                )
                if (attempt == 0) {
                    RobotStateStore.addLog("$surfaceTag: clic $label" + (targetUsername?.let { " (@$it)" } ?: ""))
                } else {
                    RobotStateStore.addLog("$surfaceTag: manandrana indray $label (${attempt + 1}/3)")
                }

                val tapOk = tapSnapshot(
                    activeBtn,
                    preferNodeClickFirst = preferDom,
                    pauseOnRepeatedFailure = false,
                    allowAutoNodeFirst = allowAutoNode
                )
                if (tapOk) tappedAtLeastOnce = true
                val waitAfter = if (attempt == 0) {
                    currentConfig.followSettleDelayMs.coerceIn(700L, 1500L)
                } else {
                    850L
                }
                waitWithPauseSupport(session, waitAfter)
                if (!session.isActive) return true

                val checkPair = if (fromInstagramApp) findInstagramAppWindow() else findBrowserWindow(target)
                if (checkPair != null) {
                    val (checkRoot, checkBounds) = checkPair
                    val afterNodes = collectSmartNodes(checkRoot, screenWidth, screenHeight, checkBounds)
                    val stillShowing = AccessibilityNodeFinder.findInstagramFollowButton(afterNodes, screenWidth, screenHeight, checkBounds)
                    val nowFollowing = AccessibilityNodeFinder.isAlreadyFollowingOnInstagram(afterNodes, screenWidth, screenHeight, checkBounds)
                    if (nowFollowing && stillShowing == null) {
                        confirmedFollowed = true
                        RobotStateStore.addLog("$surfaceTag: Suivre vita ✓" + (targetUsername?.let { " (@$it)" } ?: ""))
                        break
                    }
                    if (stillShowing == null && tappedAtLeastOnce) {
                        break
                    }
                } else {
                    break
                }
            }

            if (!confirmedFollowed && !tappedAtLeastOnce) {
                RobotStateStore.addLog("$surfaceTag: tsy nahomby ny clic Suivre", isError = true)
            }
            finishInstagramVisit(
                session = session,
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                fromInstagramApp = fromInstagramApp,
                markVisited = confirmedFollowed || tappedAtLeastOnce
            )
            return true
        }

        // Scroll down safely if bio or split-screen/desktop view hides Suivre / S'abonner / Follow
        val profileVisible = session.igProfileConfirmed ||
            AccessibilityNodeFinder.isInstagramProfileHeaderVisible(nodes) ||
            timeInIgMs >= 1300L
        val suggestionsVisible = AccessibilityNodeFinder.hasSuggestionsSectionVisible(nodes, screenHeight, winBounds)
        if (profileVisible && !suggestionsVisible && timeInIgMs >= 800L && session.igScrollAttempts < 5) {
            session.igScrollAttempts++
            val scrollUpBackToTop = (session.igScrollAttempts == 4)
            val startY = if (scrollUpBackToTop) 0.30f else 0.76f
            val endY = if (scrollUpBackToTop) 0.78f else 0.28f
            val actionDesc = if (scrollUpBackToTop) "miverina ambony" else "midina mitady Suivre/S'abonner"
            RobotStateStore.updateBotState(
                target = target,
                status = RobotRunStatus.RUNNING,
                step = WorkflowStep.WAIT_AND_SUIVRE,
                detail = "Scroll (#${session.igScrollAttempts})…"
            )
            RobotStateStore.addLog("$surfaceTag: $actionDesc (#${session.igScrollAttempts})")
            performVerticalSwipe(screenWidth, screenHeight, startY, endY, 260L, winBounds, xFraction = 0.50f)
            session.nextEligibleStepAtMs = System.currentTimeMillis() + 420L
            return true
        }

        return false
    }

    private suspend fun handleInstagramLikeScreen(
        session: BotSession,
        root: AccessibilityNodeInfo?,
        nodes: List<ScreenNodeSnapshot>,
        screenWidth: Int,
        screenHeight: Int,
        density: Float,
        winBounds: Rect,
        fromInstagramApp: Boolean
    ): Boolean {
        val target = session.target
        val surfaceTag = if (fromInstagramApp) "App IG" else "${target.shortLabel} IG Web"
        val timeInIgMs = System.currentTimeMillis() - session.instagramEnteredAtMs

        if (timeInIgMs >= 1200L && AccessibilityNodeFinder.isInstagramProfileUnavailable(nodes)) {
            RobotStateStore.addLog("$surfaceTag: publication introuvable", isError = true)
            handleBrokenInstagramProfile(session, screenWidth, screenHeight, winBounds, fromInstagramApp)
            return true
        }

        val hasTopBar = AccessibilityNodeFinder.hasInstagramTopLoadingBar(root, screenWidth, screenHeight, density, winBounds)
        if ((hasTopBar && timeInIgMs < currentConfig.loadingTimeoutSeconds * 1000L) || timeInIgMs < 550L) {
            return false
        }

        val likeBtn = AccessibilityNodeFinder.findInstagramLikeButton(nodes, screenWidth, screenHeight, winBounds)
        val alreadyLiked = AccessibilityNodeFinder.isAlreadyLikedOnInstagram(nodes, screenHeight, winBounds)
        if (likeBtn == null && alreadyLiked) {
            RobotStateStore.addLog("$surfaceTag: efa adoré — retour direct")
            finishInstagramVisit(session, screenWidth, screenHeight, fromInstagramApp)
            return true
        }

        if (likeBtn != null) {
            var confirmedLiked = false
            var tappedLike = false
            for (attempt in 0 until 2) {
                val activePair = if (fromInstagramApp) findInstagramAppWindow() else findBrowserWindow(target)
                val activeBtn = if (activePair != null) {
                    val (curRoot, curBounds) = activePair
                    val curNodes = collectSmartNodes(curRoot, screenWidth, screenHeight, curBounds)
                    val curLike = AccessibilityNodeFinder.findInstagramLikeButton(curNodes, screenWidth, screenHeight, curBounds)
                    val curAlready = AccessibilityNodeFinder.isAlreadyLikedOnInstagram(curNodes, screenHeight, curBounds)
                    if (curLike == null && curAlready) {
                        confirmedLiked = true
                        RobotStateStore.addLog("$surfaceTag: voamarina efa adoré ✓")
                        break
                    }
                    curLike ?: if (attempt == 0) likeBtn else break
                } else {
                    if (attempt == 0) likeBtn else break
                }

                val clickedLabel = activeBtn.combinedLabel.ifBlank { "J'adore" }
                RobotStateStore.updateBotState(
                    target = target,
                    status = RobotRunStatus.RUNNING,
                    step = WorkflowStep.WAIT_AND_SUIVRE,
                    detail = if (attempt == 0) clickedLabel else "$clickedLabel (2/2)"
                )
                RobotStateStore.addLog(
                    if (attempt == 0) "$surfaceTag: clic $clickedLabel"
                    else "$surfaceTag: manandrana indray $clickedLabel (2/2)"
                )
                val ok = tapSnapshot(
                    activeBtn,
                    preferNodeClickFirst = (attempt == 1),
                    allowAutoNodeFirst = (attempt == 0),
                    pauseOnRepeatedFailure = false
                )
                if (ok) tappedLike = true
                waitWithPauseSupport(session, currentConfig.followSettleDelayMs.coerceIn(600L, 1400L))
                if (!session.isActive) return true

                val checkPair = if (fromInstagramApp) findInstagramAppWindow() else findBrowserWindow(target)
                if (checkPair != null) {
                    val (checkRoot, checkBounds) = checkPair
                    val afterNodes = collectSmartNodes(checkRoot, screenWidth, screenHeight, checkBounds)
                    val stillShowing = AccessibilityNodeFinder.findInstagramLikeButton(afterNodes, screenWidth, screenHeight, checkBounds)
                    val nowLiked = AccessibilityNodeFinder.isAlreadyLikedOnInstagram(afterNodes, screenHeight, checkBounds)
                    if (nowLiked && stillShowing == null) {
                        confirmedLiked = true
                        RobotStateStore.addLog("$surfaceTag: J'adore vita ✓")
                        break
                    }
                    if (stillShowing == null) break
                } else {
                    break
                }
            }
            if (!confirmedLiked && !tappedLike) {
                RobotStateStore.addLog("$surfaceTag: tsy nahomby ny clic J'adore", isError = true)
            }
            finishInstagramVisit(session, screenWidth, screenHeight, fromInstagramApp, markVisited = confirmedLiked || tappedLike)
            return true
        }

        val fallbackHeart = AccessibilityNodeFinder.findReelsHeartFallbackPoint(nodes, screenWidth, screenHeight, density, winBounds)
        if (fallbackHeart != null) {
            val (pt, snap) = fallbackHeart
            RobotStateStore.addLog("$surfaceTag: clic cœur J'adore")
            tapAtPointOrNode(pt.first, pt.second, snap?.node, explicitWindowBounds = winBounds)
            waitWithPauseSupport(session, 600L)
            finishInstagramVisit(session, screenWidth, screenHeight, fromInstagramApp)
            return true
        }

        // Scroll carefully if J'adore moved below the image/video (bottom bar in split-screen or desktop mode!)
        if (timeInIgMs >= 850L && session.igScrollAttempts < 5) {
            session.igScrollAttempts++
            val scrollUp = (session.igScrollAttempts == 4)
            val startY = if (scrollUp) 0.28f else 0.78f
            val endY = if (scrollUp) 0.80f else 0.26f
            val desc = if (scrollUp) "miverina ambony" else "midina mitady J'adore"
            RobotStateStore.updateBotState(
                target = target,
                status = RobotRunStatus.RUNNING,
                step = WorkflowStep.WAIT_AND_SUIVRE,
                detail = "Scroll J'adore (#${session.igScrollAttempts})…"
            )
            RobotStateStore.addLog("$surfaceTag: $desc (#${session.igScrollAttempts})")
            performVerticalSwipe(screenWidth, screenHeight, startY, endY, 260L, winBounds, xFraction = 0.50f)
            session.nextEligibleStepAtMs = System.currentTimeMillis() + 420L
            return true
        }

        return false
    }

    private suspend fun finishInstagramVisit(
        session: BotSession,
        screenWidth: Int,
        screenHeight: Int,
        fromInstagramApp: Boolean,
        markVisited: Boolean = true
    ) {
        session.hasVisitedInstagramForCurrentTask = markVisited
        session.instagramEnteredAtMs = 0L
        session.igProfileConfirmed = false
        session.igScrollAttempts = 0
        if (fromInstagramApp) {
            returnToBrowserFromInstagramApp(session)
        } else {
            returnToPrSocialTab(session, screenWidth, screenHeight)
        }
    }

    private suspend fun handleBrokenInstagramProfile(
        session: BotSession,
        screenWidth: Int,
        screenHeight: Int,
        winBounds: Rect,
        fromInstagramApp: Boolean
    ) {
        session.instagramEnteredAtMs = 0L
        when (currentConfig.brokenLinkAction) {
            BrokenLinkAction.PAUSE_AND_NOTIFY -> {
                session.isPaused = true
                RobotStateStore.updateBotState(
                    target = session.target,
                    status = RobotRunStatus.PAUSED,
                    detail = "Profil introuvable — en pause"
                )
            }
            BrokenLinkAction.CANCEL_AND_CONTINUE -> {
                session.hasVisitedInstagramForCurrentTask = false
                session.expectedInstagramUsername = null
                if (fromInstagramApp) {
                    returnToBrowserFromInstagramApp(session)
                } else {
                    returnToPrSocialTab(session, screenWidth, screenHeight)
                }
                waitWithPauseSupport(session, 750L)
                val (r, wb) = findBrowserWindow(session.target) ?: return
                val nodes = collectSmartNodes(r, screenWidth, screenHeight, wb)
                val cancelBtn = AccessibilityNodeFinder.findCancelTaskButton(nodes)
                if (cancelBtn != null) {
                    RobotStateStore.addLog("${session.target.shortLabel}: annulation tâche bloquée")
                    tapSnapshot(cancelBtn)
                }
            }
        }
        if (winBounds.isEmpty) return
    }

    private suspend fun returnToBrowserFromInstagramApp(session: BotSession) {
        val target = session.target
        RobotStateStore.updateBotState(
            target = target,
            status = RobotRunStatus.WAITING_LOADING,
            step = WorkflowStep.RETURN_TO_BROWSER,
            detail = "Retour ${target.shortLabel}…"
        )
        val multiWindow = isMultiWindowMode()
        // Never trigger GLOBAL_ACTION_RECENTS in multi-window mode — it collapses split-screen / covers other bots!
        if (!multiWindow && currentConfig.returnToChromeMode == ReturnToChromeMode.RECENTS_SWITCH) {
            performGlobalAction(GLOBAL_ACTION_RECENTS)
            waitWithPauseSupport(session, 380L)
        }
        // In multi-window mode, if Chrome's window is already visible on screen, do NOT steal focus by relaunching!
        if (!multiWindow || findBrowserWindow(target) == null) {
            launchBrowser(target)
        }
        RobotStateStore.addLog("Tafaverina ${target.shortLabel} (avy App IG)")
        session.returnedToBrowserAtMs = System.currentTimeMillis()
        session.hasWaitedPostReturnVerifyDelay = false
        session.nextEligibleStepAtMs = System.currentTimeMillis() + 500L
    }

    private suspend fun returnToPrSocialTab(
        session: BotSession,
        screenWidth: Int,
        screenHeight: Int
    ) {
        val target = session.target
        RobotStateStore.updateBotState(
            target = target,
            status = RobotRunStatus.WAITING_LOADING,
            step = WorkflowStep.RETURN_TO_BROWSER,
            detail = "Retour pr.social…"
        )

        val (root, wb) = findBrowserWindow(target) ?: run {
            session.returnedToBrowserAtMs = System.currentTimeMillis()
            session.hasWaitedPostReturnVerifyDelay = false
            return
        }
        val nodes = collectSmartNodes(root, screenWidth, screenHeight, wb)
        val tabBtn = AccessibilityNodeFinder.findBrowserTabSwitcherButton(nodes, screenWidth, screenHeight, wb)
        val tabCount = AccessibilityNodeFinder.parseBrowserTabCount(tabBtn) ?: 1

        if (tabBtn != null && tabCount > session.prSocialTabCountBeforeLink.coerceAtLeast(1)) {
            tapSnapshot(tabBtn, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
            waitWithPauseSupport(session, 300L)
            val (tRoot, tBounds) = findBrowserWindow(target) ?: return
            val trayNodes = collectSmartNodes(tRoot, screenWidth, screenHeight, tBounds)
            val closeIgBtn = AccessibilityNodeFinder.findBrowserCloseInstagramTabInTray(trayNodes, screenHeight, tBounds)
            val prTab = AccessibilityNodeFinder.findBrowserPrSocialTabInTray(trayNodes)
            when {
                closeIgBtn != null -> tapSnapshot(closeIgBtn, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
                prTab != null -> tapSnapshot(prTab, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
                else -> performSafeBack(trayNodes, screenWidth, screenHeight, tBounds)
            }
            waitWithPauseSupport(session, 240L)
        } else {
            val usedToolbarBack = performSafeBack(nodes, screenWidth, screenHeight, wb)
            if (usedToolbarBack) {
                waitWithPauseSupport(session, 380L)
            }
            val (cRoot, cBounds) = findBrowserWindow(target) ?: return
            val checkNodes = collectSmartNodes(cRoot, screenWidth, screenHeight, cBounds)
            if (AccessibilityNodeFinder.isBrowserOnInstagramWebPage(checkNodes, screenHeight, cBounds)) {
                val fallbackTabBtn = AccessibilityNodeFinder.findBrowserTabSwitcherButton(checkNodes, screenWidth, screenHeight, cBounds)
                if (fallbackTabBtn != null) {
                    tapSnapshot(fallbackTabBtn, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
                    waitWithPauseSupport(session, 300L)
                    val (trRoot, trBounds) = findBrowserWindow(target) ?: return
                    val trayNodes = collectSmartNodes(trRoot, screenWidth, screenHeight, trBounds)
                    val closeIgBtn = AccessibilityNodeFinder.findBrowserCloseInstagramTabInTray(trayNodes, screenHeight, trBounds)
                    val prTab = AccessibilityNodeFinder.findBrowserPrSocialTabInTray(trayNodes)
                    if (closeIgBtn != null) {
                        tapSnapshot(closeIgBtn, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
                    } else if (prTab != null) {
                        tapSnapshot(prTab, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
                    }
                    waitWithPauseSupport(session, 240L)
                }
            }
        }

        RobotStateStore.addLog("${target.shortLabel}: tafaverina pr.social")
        session.returnedToBrowserAtMs = System.currentTimeMillis()
        session.hasWaitedPostReturnVerifyDelay = false
        session.nextEligibleStepAtMs = System.currentTimeMillis() + 260L
    }

    private suspend fun performSafeBack(
        nodes: List<ScreenNodeSnapshot>,
        screenWidth: Int,
        screenHeight: Int,
        winBounds: Rect
    ): Boolean {
        val backBtn = AccessibilityNodeFinder.findBrowserToolbarBackButton(nodes, screenWidth, screenHeight, winBounds)
        if (backBtn != null) {
            return tapSnapshot(backBtn, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
        }
        // In multi-window (2–4 windows), GLOBAL_ACTION_BACK hits the WRONG window — fall back to Tab Switcher instead!
        if (isMultiWindowMode()) {
            return false
        }
        return performGlobalAction(GLOBAL_ACTION_BACK)
    }

    private suspend fun refreshViaSoldeAndTaches(
        session: BotSession,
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
        // Never leave Tâches for Portefeuille unless we also have a verified Tâches button to come right back!
        if (soldeTab != null && tachesTab != null) {
            if (session.soldeTachesCycleCount == 1 || session.soldeTachesCycleCount % 5 == 0) {
                RobotStateStore.addLog("${session.target.shortLabel}: actualisation $navLabel ↔ Tâches")
            }
            tapAtPointOrNode(
                rawX = soldeTab.tapX,
                rawY = computeNavTapY(soldeTab),
                node = soldeTab.node,
                preferNodeClickFirst = preferDomClick,
                pauseOnRepeatedFailure = false
            )
            waitWithPauseSupport(session, 480L)
            if (!session.isActive) return
        }

        // Verify and retry tapping Tâches so Desktop mode NEVER stays stranded on Portefeuille!
        for (attempt in 0 until 2) {
            val (afterRoot, afterBounds) = findBrowserWindow(session.target) ?: return
            val afterNodes = collectSmartNodes(afterRoot, screenWidth, screenHeight, afterBounds)
            val freshTaches = AccessibilityNodeFinder.findPrSocialBottomTab(afterNodes, "taches", screenHeight, screenWidth, afterBounds)
            val useDom = if (attempt == 0) preferDomClick else !preferDomClick
            if (freshTaches != null) {
                tapAtPointOrNode(
                    rawX = freshTaches.tapX,
                    rawY = computeNavTapY(freshTaches),
                    node = freshTaches.node,
                    preferNodeClickFirst = useDom,
                    pauseOnRepeatedFailure = false
                )
            } else if (tachesTab != null) {
                tapAtPointOrNode(
                    rawX = tachesTab.tapX,
                    rawY = computeNavTapY(tachesTab),
                    node = null,
                    preferNodeClickFirst = false,
                    pauseOnRepeatedFailure = false
                )
            } else {
                refreshPrSocial(session, afterNodes, screenWidth, screenHeight, false, afterBounds)
                return
            }

            waitWithPauseSupport(session, 520L)
            if (!session.isActive) return
            val (verifyRoot, verifyBounds) = findBrowserWindow(session.target) ?: return
            val verifyNodes = collectSmartNodes(verifyRoot, screenWidth, screenHeight, verifyBounds)
            if (!AccessibilityNodeFinder.isOnOtherPrSocialSection(verifyNodes, screenWidth, screenHeight, verifyBounds)) {
                break
            }
        }
        session.nextEligibleStepAtMs = System.currentTimeMillis() + 550L
    }

    private suspend fun refreshPrSocial(
        session: BotSession,
        nodes: List<ScreenNodeSnapshot>,
        screenWidth: Int,
        screenHeight: Int,
        wasScrolledDown: Boolean,
        winBounds: Rect
    ) {
        val refreshBtn = AccessibilityNodeFinder.findRefreshPageButton(nodes, screenHeight, winBounds)
        if (refreshBtn != null) {
            tapSnapshot(refreshBtn, preferNodeClickFirst = true, pauseOnRepeatedFailure = false)
            session.nextEligibleStepAtMs = System.currentTimeMillis() + 550L
            return
        }
        if (wasScrolledDown) {
            performVerticalSwipe(screenWidth, screenHeight, 0.35f, 0.78f, 170L, winBounds)
            waitWithPauseSupport(session, 80L)
        }
        performVerticalSwipe(screenWidth, screenHeight, 0.28f, 0.80f, 220L, winBounds)
        session.nextEligibleStepAtMs = System.currentTimeMillis() + 600L
    }

    private fun handleVoiceActionRequest(request: VoiceActionRequest) {
        serviceScope.launch {
            val preferredWindow = when {
                viaSession.isActive && !chromeSession.isActive -> findBrowserWindow(BotTarget.VIA)
                chromeSession.isActive && !viaSession.isActive -> findBrowserWindow(BotTarget.CHROME)
                else -> findBrowserWindow(BotTarget.CHROME) ?: findBrowserWindow(BotTarget.VIA)
            }
            val (root, wb) = preferredWindow ?: run {
                val (rw, rh) = getRealScreenSize()
                rootInActiveWindow to Rect(0, 0, rw, rh)
            }
            when (request) {
                VoiceActionRequest.GlobalBack -> {
                    val nodes = AccessibilityNodeFinder.collectVisibleNodes(root)
                    performSafeBack(nodes, wb.width(), wb.height(), wb)
                }
                VoiceActionRequest.ScrollDown -> {
                    performVerticalSwipe(wb.width(), wb.height(), 0.72f, 0.36f, 220L, wb)
                }
                is VoiceActionRequest.OpenBrowser -> launchBrowser(request.target)
                VoiceActionRequest.RefreshPage -> {
                    val nodes = AccessibilityNodeFinder.collectVisibleNodes(root)
                    val activeSession = if (viaSession.isActive && !chromeSession.isActive) viaSession else chromeSession
                    refreshPrSocial(activeSession, nodes, wb.width(), wb.height(), true, wb)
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
            text = "Il est interdit de vendre cet APK, car le partager endommage le bot.",
            dedupWindowMs = if (force) 800L else 60_000L,
            flushCurrent = force
        )
    }

    private suspend fun waitWithPauseSupport(session: BotSession, durationMs: Long) {
        var remaining = durationMs
        while (remaining > 0 && session.isActive) {
            val chunk = minOf(80L, remaining)
            delay(chunk)
            remaining -= chunk
        }
    }

    private suspend fun tapSnapshot(
        snapshot: ScreenNodeSnapshot,
        preferNodeClickFirst: Boolean = false,
        pauseOnRepeatedFailure: Boolean = true,
        enforceWindowBounds: Boolean = true,
        explicitWindowBounds: Rect? = null,
        allowAutoNodeFirst: Boolean = true
    ): Boolean {
        return tapAtPointOrNode(
            rawX = snapshot.tapX,
            rawY = snapshot.tapY,
            node = snapshot.node,
            preferNodeClickFirst = preferNodeClickFirst,
            pauseOnRepeatedFailure = pauseOnRepeatedFailure,
            enforceWindowBounds = enforceWindowBounds,
            explicitWindowBounds = explicitWindowBounds,
            allowAutoNodeFirst = allowAutoNodeFirst
        )
    }

    private suspend fun tapAtPointOrNode(
        rawX: Int,
        rawY: Int,
        node: AccessibilityNodeInfo?,
        preferNodeClickFirst: Boolean = false,
        pauseOnRepeatedFailure: Boolean = true,
        enforceWindowBounds: Boolean = true,
        explicitWindowBounds: Rect? = null,
        allowAutoNodeFirst: Boolean = true
    ): Boolean {
        // Resolve the node's OWN window bounds so 2–4 concurrent windows never leak bounds into each other!
        val ownBounds: Rect? = explicitWindowBounds ?: node?.let { n ->
            runCatching {
                val r = Rect()
                n.window?.getBoundsInScreen(r)
                if (!r.isEmpty && r.width() > 50 && r.height() > 50) r else null
            }.getOrNull()
        }
        if (enforceWindowBounds && ownBounds != null && !ownBounds.isEmpty) {
            val safeRect = Rect(ownBounds.left - 4, ownBounds.top - 4, ownBounds.right + 4, ownBounds.bottom + 4)
            if (!safeRect.contains(rawX, rawY)) {
                RobotStateStore.addLog("Tap voasakana (ivelan'ny fenêtre)", isError = true)
                return tryClickNodeOrParent(node)
            }
        }

        // In multi-window (2–4 windows), ALWAYS prefer ACTION_CLICK first so unfocused windows click directly without stealing focus!
        val tryNodeFirst = preferNodeClickFirst || (allowAutoNodeFirst && node != null && isMultiWindowMode())
        var succeeded = false
        if (tryNodeFirst) {
            succeeded = tryClickNodeOrParent(node)
        }

        if (!succeeded) {
            succeeded = gestureMutex.withLock {
                val pad = (8 * resources.displayMetrics.density).toInt()
                val overlayCovered = overlayManager?.getOverlayScreenBounds()?.let { r ->
                    Rect(r.left - pad, r.top - pad, r.right + pad, r.bottom + pad).contains(rawX, rawY)
                } == true
                if (overlayCovered) {
                    overlayManager?.setTemporaryPassthrough(true)
                    try {
                        delay(130L)
                        val tapped = dispatchHumanTap(rawX, rawY)
                        delay(60L)
                        tapped
                    } finally {
                        overlayManager?.setTemporaryPassthrough(false)
                    }
                } else {
                    dispatchHumanTap(rawX, rawY)
                }
            }
            if (!succeeded) {
                succeeded = tryClickNodeOrParent(node)
            }
        }

        if (pauseOnRepeatedFailure && !succeeded) {
            // Do not crash or freeze on transient gesture failure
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
        val duration = Random.nextLong(42L, 68L)
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, duration))
            .build()

        return withTimeoutOrNull(1800L) {
            suspendCoroutine { cont ->
                var resumed = false
                val dispatched = runCatching {
                    dispatchGesture(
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
                }.getOrDefault(false)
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
        return gestureMutex.withLock {
            val overlayCovered = overlayManager?.getOverlayScreenBounds()?.let { Rect.intersects(it, swipeBand) } == true
            if (overlayCovered) overlayManager?.setTemporaryPassthrough(true)
            try {
                if (overlayCovered) delay(90L)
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
                        val ok = runCatching {
                            dispatchGesture(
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
                        }.getOrDefault(false)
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

    private fun getVisibleAppWindows(): List<Triple<AccessibilityWindowInfo, AccessibilityNodeInfo, Rect>> {
        val (realW, realH) = getRealScreenSize()
        val screenRect = Rect(0, 0, realW, realH)
        return runCatching {
            windows.orEmpty().mapNotNull { win ->
                if (win.type != AccessibilityWindowInfo.TYPE_APPLICATION) return@mapNotNull null
                val root = win.root ?: return@mapNotNull null
                if (root.childCount <= 0) return@mapNotNull null
                val rect = Rect()
                val ok = runCatching { win.getBoundsInScreen(rect) }.isSuccess
                val valid = if (ok && !rect.isEmpty) rect else screenRect
                if (valid.width() < 140 || valid.height() < 140 || !Rect.intersects(valid, screenRect)) {
                    return@mapNotNull null
                }
                Triple(win, root, valid)
            }
        }.getOrDefault(emptyList())
    }

    private fun isMultiWindowMode(): Boolean {
        return (chromeSession.isActive && viaSession.isActive) || getVisibleAppWindows().size >= 2
    }

    private fun findBrowserWindow(target: BotTarget): Pair<AccessibilityNodeInfo, Rect>? {
        val (realW, realH) = getRealScreenSize()
        val fallbackRect = Rect(0, 0, realW, realH)
        val matcher: (String) -> Boolean = if (target == BotTarget.CHROME) ::isChromePackage else ::isViaPackage
        val matching = getVisibleAppWindows()
            .filter { (_, root, _) -> matcher(root.packageName?.toString().orEmpty()) }
            .sortedWith(
                compareByDescending<Triple<AccessibilityWindowInfo, AccessibilityNodeInfo, Rect>> {
                    it.first.isFocused || it.first.isActive
                }.thenByDescending { it.third.width().toLong() * it.third.height().toLong() }
            )
            .firstOrNull()

        if (matching != null) {
            return matching.second to matching.third
        }

        val active = runCatching { rootInActiveWindow }.getOrNull() ?: return null
        val activePkg = runCatching { active.packageName?.toString().orEmpty() }.getOrDefault("")
        if (matcher(activePkg)) {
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
        val matching = getVisibleAppWindows()
            .filter { (_, root, _) -> isInstagramAppPackage(root.packageName?.toString().orEmpty()) }
            .sortedWith(
                compareByDescending<Triple<AccessibilityWindowInfo, AccessibilityNodeInfo, Rect>> {
                    it.second.packageName?.toString() == "com.instagram.lite"
                }.thenByDescending {
                    it.first.isFocused || it.first.isActive
                }.thenByDescending { it.third.width().toLong() * it.third.height().toLong() }
            )
            .firstOrNull()

        if (matching != null) {
            return matching.second to matching.third
        }

        val active = runCatching { rootInActiveWindow }.getOrNull() ?: return null
        val activePkg = runCatching { active.packageName?.toString().orEmpty() }.getOrDefault("")
        if (isInstagramAppPackage(activePkg)) {
            val rect = Rect()
            val ok = runCatching { active.getBoundsInScreen(rect) }.isSuccess
            val validRect = if (ok && !rect.isEmpty && rect.width() > 80 && rect.height() > 80) rect else fallbackRect
            return active to validRect
        }
        return null
    }

    private fun isInstagramAppForeground(): Boolean {
        val activePkg = runCatching { rootInActiveWindow?.packageName?.toString().orEmpty() }.getOrDefault("")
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

    private fun isChromeForeground(): Boolean {
        val activePkg = runCatching { rootInActiveWindow?.packageName?.toString().orEmpty() }.getOrDefault("")
        if (isChromePackage(activePkg)) return true
        return runCatching {
            windows.orEmpty().any { win ->
                val pkg = win.root?.packageName?.toString().orEmpty()
                win.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                    isChromePackage(pkg) &&
                    (win.isFocused || win.isActive)
            }
        }.getOrDefault(false)
    }

    private fun launchBrowser(target: BotTarget) {
        val packages = if (target == BotTarget.CHROME) CHROME_PACKAGES else VIA_PACKAGES
        for (pkg in packages) {
            val intent = packageManager.getLaunchIntentForPackage(pkg)
            if (intent != null) {
                intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                if (runCatching { startActivity(intent) }.isSuccess) return
            }
        }
        RobotStateStore.addLog("${target.shortLabel} tsy hita ao amin'ny telefona!", isError = true)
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
        return pkg in CHROME_PACKAGES
    }

    private fun isViaPackage(pkg: String): Boolean {
        return pkg in VIA_PACKAGES || pkg.startsWith("mark.via")
    }
}
