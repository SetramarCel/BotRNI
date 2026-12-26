package com.example.automation

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.data.AppConfig
import com.example.data.BotRunStatus
import com.example.data.BotTarget
import com.example.data.BrokenLinkAction
import com.example.data.TaskKind
import kotlinx.coroutines.delay

class BotWorker(
    val target: BotTarget,
    private val findBrowserWindow: () -> Pair<AccessibilityNodeInfo, Rect>?,
    private val findInstagramAppWindow: () -> Pair<AccessibilityNodeInfo, Rect>?,
    private val findChooserWindow: () -> Pair<AccessibilityNodeInfo, Rect>?,
    private val launchBrowser: () -> Unit,
    private val isMultiWindow: () -> Boolean,
    private val performGlobalBackIfSingle: () -> Boolean,
    private val executor: GestureExecutor,
    private val configProvider: () -> AppConfig,
    private val densityProvider: () -> Float
) {
    @Volatile var isRunning = false
    @Volatile var isPaused = false

    private var expectedUsername: String? = null
    private var currentTaskKind: TaskKind = TaskKind.FOLLOW
    private var hasVisitedInstagram = false
    private var instagramEnteredAtMs = 0L
    private var returnedToBrowserAtMs = 0L
    private var waitedPostReturn = false
    private var lastOpenedLinkAtMs = 0L
    private var verifyStartedAtMs = 0L
    private var lastVerifyTapAtMs = 0L
    private var tabCountBeforeLink = 1
    private var igProfileConfirmed = false
    private var igScrollAttempts = 0
    private var taskScrollAttempts = 0
    private var startTapAttempts = 0
    private var rowTapAttempts = 0
    private var prLoadingStartedAtMs = 0L
    private var protectionPauseUntilMs = 0L
    private var lastProtectionDisplaySec = -1L
    private var nextStepAtMs = 0L
    private var countedCurrentTask = false

    val isActive: Boolean get() = isRunning && !isPaused

    fun start() {
        val wasPaused = isRunning && isPaused
        isRunning = true
        isPaused = false
        if (!wasPaused) resetTaskState()
        AsabyrnimadaState.updateBot(
            target = target,
            status = BotRunStatus.RUNNING,
            detail = if (wasPaused) "Reprise…" else "Démarré",
            isRunning = true,
            isPaused = false,
            protectionRemainingSec = 0L
        )
        AsabyrnimadaState.log(if (wasPaused) "Reprise" else "Démarré", target)
    }

    fun pause() {
        if (!isRunning) return
        isPaused = true
        AsabyrnimadaState.updateBot(
            target = target,
            status = BotRunStatus.PAUSED,
            detail = "En pause",
            isRunning = true,
            isPaused = true
        )
        AsabyrnimadaState.log("En pause", target)
    }

    fun stop() {
        isRunning = false
        isPaused = false
        resetTaskState()
        AsabyrnimadaState.updateBot(
            target = target,
            status = BotRunStatus.STOPPED,
            detail = "Arrêté",
            clearUsername = true,
            isRunning = false,
            isPaused = false,
            protectionRemainingSec = 0L
        )
        AsabyrnimadaState.log("Arrêté", target)
    }

    private fun resetTaskState() {
        expectedUsername = null
        currentTaskKind = TaskKind.FOLLOW
        hasVisitedInstagram = false
        instagramEnteredAtMs = 0L
        returnedToBrowserAtMs = 0L
        waitedPostReturn = false
        verifyStartedAtMs = 0L
        lastVerifyTapAtMs = 0L
        igProfileConfirmed = false
        igScrollAttempts = 0
        taskScrollAttempts = 0
        startTapAttempts = 0
        rowTapAttempts = 0
        prLoadingStartedAtMs = 0L
        protectionPauseUntilMs = 0L
        lastProtectionDisplaySec = -1L
        nextStepAtMs = 0L
        countedCurrentTask = false
    }

    suspend fun tick() {
        if (!isActive) return
        val now = System.currentTimeMillis()
        if (now < nextStepAtMs) return

        // Handle active account-protection pause countdown
        if (protectionPauseUntilMs > 0L) {
            val remSec = ((protectionPauseUntilMs - now) / 1000L).coerceAtLeast(0L)
            if (remSec > 0L) {
                if (remSec != lastProtectionDisplaySec) {
                    lastProtectionDisplaySec = remSec
                    AsabyrnimadaState.updateBot(
                        target = target,
                        status = BotRunStatus.PROTECTION_PAUSE,
                        detail = "Pause sécurité: ${formatDuration(remSec)}",
                        protectionRemainingSec = remSec
                    )
                }
                nextStepAtMs = now + 500L
                return
            } else {
                protectionPauseUntilMs = 0L
                lastProtectionDisplaySec = -1L
                AsabyrnimadaState.log("Pause sécurité terminée — reprise", target)
            }
        }

        val cfg = configProvider()
        val density = densityProvider()

        // Handle "Ouvrir avec" chooser if this bot just tapped an Instagram link
        if (now - lastOpenedLinkAtMs <= 12_000L) {
            val chooser = findChooserWindow()
            if (chooser != null) {
                val (cRoot, cBounds) = chooser
                val cNodes = ScreenReader.collectSmart(cRoot, cBounds)
                val prefer = when {
                    target == BotTarget.VIA -> "via"
                    cfg.preferChromeIgWeb -> "chrome"
                    else -> "instagram lite"
                }
                val choice = InstagramFinder.findAppChooserMatch(cNodes, prefer)
                    ?: if (target == BotTarget.CHROME && !cfg.preferChromeIgWeb) {
                        InstagramFinder.findAppChooserMatch(cNodes, "instagram")
                    } else null
                if (choice != null) {
                    executor.tapNode(choice, preferNodeClick = true, explicitWindowBounds = cBounds)
                    AsabyrnimadaState.log("Choix: ${choice.label}", target)
                    nextStepAtMs = now + 450L
                    return
                }
            }
        }

        // If Chrome uses IG App and IG App is open for this task
        if (target == BotTarget.CHROME && !cfg.preferChromeIgWeb && (now - lastOpenedLinkAtMs <= 90_000L || instagramEnteredAtMs > 0L)) {
            val igApp = findInstagramAppWindow()
            if (igApp != null && !hasVisitedInstagram) {
                val (igRoot, igBounds) = igApp
                val igNodes = ScreenReader.collectSmart(igRoot, igBounds)
                handleInstagramScreen(igRoot, igNodes, igBounds, density, cfg, fromIgApp = true)
                return
            }
        }

        // Inspect this bot's browser window
        val browser = findBrowserWindow()
        if (browser == null) {
            AsabyrnimadaState.updateBot(
                target = target,
                status = BotRunStatus.WAITING_LOADING,
                detail = "Ouvrez ${target.shortLabel} sur PR.social"
            )
            nextStepAtMs = now + 600L
            return
        }

        val (root, wb) = browser
        val nodes = ScreenReader.collectSmart(root, wb)
        val urlText = InstagramFinder.getUrlBarText(nodes, wb)

        // Check active loading bar with a hard 4s cap on PR.social so Chrome NEVER freezes on "Chargement…"
        if (ScreenReader.hasActiveTopLoadingBar(root, wb, density)) {
            if (instagramEnteredAtMs > 0L) {
                if (now - instagramEnteredAtMs < cfg.loadingTimeoutSeconds * 1000L) {
                    AsabyrnimadaState.updateBot(target = target, status = BotRunStatus.WAITING_LOADING, detail = "Chargement…")
                    nextStepAtMs = now + 110L
                    return
                }
            } else {
                if (prLoadingStartedAtMs == 0L) prLoadingStartedAtMs = now
                if (now - prLoadingStartedAtMs < 3_500L) {
                    AsabyrnimadaState.updateBot(target = target, status = BotRunStatus.WAITING_LOADING, detail = "Chargement…")
                    nextStepAtMs = now + 110L
                    return
                }
            }
        } else {
            prLoadingStartedAtMs = 0L
        }

        // Check Instagram Web page inside this browser
        if (InstagramFinder.isOnInstagramPage(nodes, wb)) {
            if (hasVisitedInstagram && returnedToBrowserAtMs > 0L) {
                returnToPrSocialTab(wb, nodes)
                return
            }
            handleInstagramScreen(root, nodes, wb, density, cfg, fromIgApp = false)
            return
        }

        // Not on Instagram anymore — handle PR.social Desktop
        instagramEnteredAtMs = 0L
        igProfileConfirmed = false
        igScrollAttempts = 0

        if (!PrSocialFinder.isOnPrSocial(nodes, urlText)) {
            // Maybe we landed in the tab tray? Try selecting the PR.social tab!
            val prTab = InstagramFinder.findPrSocialTabInTray(nodes)
            if (prTab != null) {
                executor.tapNode(prTab, preferNodeClick = true, explicitWindowBounds = wb)
                AsabyrnimadaState.log("Retour onglet PR.social", target)
                nextStepAtMs = now + 350L
                return
            }
            AsabyrnimadaState.updateBot(
                target = target,
                status = BotRunStatus.WAITING_LOADING,
                detail = "En attente de pr.social/tasks…"
            )
            nextStepAtMs = now + 500L
            return
        }

        handlePrSocialScreen(nodes, wb, cfg)
    }

    private suspend fun handlePrSocialScreen(
        nodes: List<NodeSnap>,
        wb: Rect,
        cfg: AppConfig
    ) {
        val now = System.currentTimeMillis()

        // 1. Account protection pause check
        val pauseSec = PrSocialFinder.detectProtectionPauseSeconds(nodes)
        if (pauseSec != null && pauseSec > 0L) {
            protectionPauseUntilMs = now + (pauseSec + 10L) * 1000L
            lastProtectionDisplaySec = pauseSec + 10L
            AsabyrnimadaState.updateBot(
                target = target,
                status = BotRunStatus.PROTECTION_PAUSE,
                detail = "Pause sécurité: ${formatDuration(pauseSec + 10L)}",
                protectionRemainingSec = pauseSec + 10L
            )
            AsabyrnimadaState.log("Pause sécurité détectée (${formatDuration(pauseSec)})", target)
            return
        }

        // 2. "Toutes les places sont prises" / "Tâche suivante →"
        val nextBtn = PrSocialFinder.findNextTaskButton(nodes, wb)
        val allTaken = PrSocialFinder.isAllPlacesTaken(nodes)
        if (nextBtn != null && (allTaken || hasVisitedInstagram || verifyStartedAtMs > 0L || PrSocialFinder.isVerifyingState(nodes, wb))) {
            if (!allTaken && !countedCurrentTask && (hasVisitedInstagram || verifyStartedAtMs > 0L)) {
                countedCurrentTask = true
                AsabyrnimadaState.updateBot(target = target, incCompleted = true)
            }
            AsabyrnimadaState.updateBot(
                target = target,
                status = BotRunStatus.RUNNING,
                detail = if (allTaken) "Déjà pris → Tâche suivante" else "Tâche suivante →"
            )
            AsabyrnimadaState.log(if (allTaken) "Places prises → Tâche suivante" else "Tâche suivante →", target)
            executor.tapNode(nextBtn, explicitWindowBounds = wb)
            resetTaskState()
            nextStepAtMs = now + cfg.actionIntervalMs + 180L
            return
        }

        // 3. Returned from Instagram -> wait 2 seconds, then click "Vérifier mon abonnement"
        val verifyBtn = PrSocialFinder.findVerifyButton(nodes, wb)
        if (hasVisitedInstagram && verifyBtn != null) {
            if (!waitedPostReturn) {
                val baseReturn = if (returnedToBrowserAtMs > 0L) returnedToBrowserAtMs else now.also { returnedToBrowserAtMs = it }
                val elapsed = now - baseReturn
                if (elapsed < cfg.postReturnVerifyDelayMs) {
                    val leftMs = cfg.postReturnVerifyDelayMs - elapsed
                    AsabyrnimadaState.updateBot(
                        target = target,
                        status = BotRunStatus.WAITING_VERIFY,
                        detail = "Attente ${(leftMs / 1000.0).let { String.format("%.1f", it) }}s avant Vérifier…"
                    )
                    nextStepAtMs = now + minOf(180L, leftMs)
                    return
                }
                waitedPostReturn = true
            }

            if (verifyStartedAtMs == 0L) verifyStartedAtMs = now
            val sinceLastTap = now - lastVerifyTapAtMs
            if (lastVerifyTapAtMs == 0L || sinceLastTap >= 6_000L) {
                lastVerifyTapAtMs = now
                AsabyrnimadaState.updateBot(
                    target = target,
                    status = BotRunStatus.WAITING_VERIFY,
                    detail = "Clic ${verifyBtn.label.ifBlank { "Vérifier" }}"
                )
                AsabyrnimadaState.log("Clic Vérifier", target)
                executor.tapNode(verifyBtn, explicitWindowBounds = wb)
                nextStepAtMs = now + 500L
                return
            }

            if (now - verifyStartedAtMs >= 120_000L) {
                AsabyrnimadaState.log("Timeout Vérifier (2 min)", target, isError = true)
                resetTaskState()
            } else {
                AsabyrnimadaState.updateBot(
                    target = target,
                    status = BotRunStatus.WAITING_VERIFY,
                    detail = "En vérification…"
                )
                nextStepAtMs = now + 350L
            }
            return
        }

        // 3b. "Commencer · $0.002" panel -> capture @username & task kind, then tap Commencer!
        // (Checked BEFORE isVerifyingState so modal hint text can never block Commencer!)
        val startBtn = PrSocialFinder.findStartButton(nodes, wb)
        if (startBtn != null) {
            val panelUser = PrSocialFinder.extractPanelUsername(nodes, wb)
            if (panelUser != null) expectedUsername = panelUser
            currentTaskKind = PrSocialFinder.extractPanelTaskKind(nodes, wb)
            hasVisitedInstagram = false
            returnedToBrowserAtMs = 0L
            waitedPostReturn = false
            countedCurrentTask = false
            val attempt = startTapAttempts
            startTapAttempts = (startTapAttempts + 1) % 3
            val allowNodeFirst = (attempt != 1)
            val forceNodeClick = (attempt == 2)
            AsabyrnimadaState.updateBot(
                target = target,
                status = BotRunStatus.RUNNING,
                detail = "Commencer ${expectedUsername?.let { "@$it" } ?: ""}".trim(),
                activeUsername = expectedUsername,
                activeTaskKind = currentTaskKind
            )
            AsabyrnimadaState.log("Commencer ${expectedUsername?.let { "@$it" } ?: ""}".trim(), target)
            executor.tapNode(
                snap = startBtn,
                preferNodeClick = forceNodeClick,
                allowAutoNodeFirst = allowNodeFirst,
                explicitWindowBounds = wb
            )
            nextStepAtMs = now + cfg.actionIntervalMs + 80L
            return
        }
        startTapAttempts = 0

        // If "En vérification" is displayed with no Verify/Commencer/Link button, just wait for "Tâche suivante"
        if (PrSocialFinder.isVerifyingState(nodes, wb) && nextBtn == null) {
            AsabyrnimadaState.updateBot(
                target = target,
                status = BotRunStatus.WAITING_VERIFY,
                detail = "En vérification…"
            )
            nextStepAtMs = now + 350L
            return
        }

        // 4. Task started ("En cours") -> tap www.instagram... link (left-center to avoid copy icon!)
        val igLink = PrSocialFinder.findInstagramLinkNode(nodes, wb)
        if (igLink != null && !hasVisitedInstagram) {
            val capturedUser = PrSocialFinder.extractPanelUsername(nodes, wb)
            if (capturedUser != null) expectedUsername = capturedUser
            currentTaskKind = PrSocialFinder.extractPanelTaskKind(nodes, wb)
            tabCountBeforeLink = InstagramFinder.parseTabCount(InstagramFinder.findTabSwitcherButton(nodes, wb)) ?: 1
            lastOpenedLinkAtMs = now
            returnedToBrowserAtMs = 0L
            waitedPostReturn = false
            countedCurrentTask = false

            val safeTapX = igLink.bounds.left + (igLink.bounds.width() * 0.34f).toInt()
            val labelUser = expectedUsername?.let { "@$it" } ?: "Instagram"
            AsabyrnimadaState.updateBot(
                target = target,
                status = BotRunStatus.RUNNING,
                detail = "Ouverture $labelUser…",
                activeUsername = expectedUsername,
                activeTaskKind = currentTaskKind
            )
            AsabyrnimadaState.log("Ouvre $labelUser", target)
            executor.tapNode(
                snap = igLink,
                allowAutoNodeFirst = false,
                overrideX = safeTapX,
                overrideY = igLink.cy,
                explicitWindowBounds = wb
            )
            nextStepAtMs = now + 600L
            return
        }

        // 6. If on Portefeuille / Classement / another section -> go straight back to Tâches (verified retry)!
        if (PrSocialFinder.isOnOtherSection(nodes, wb)) {
            returnToTachesVerified(nodes, wb, savedTachesPoint = null)
            nextStepAtMs = System.currentTimeMillis() + 360L
            return
        }

        // 7. On Tâches list -> tap first Abonnement sur Instagram or Like sur Instagram row
        // Alternate real touch gesture vs ACTION_CLICK so unfocused split-screen Chrome ALWAYS reacts!
        val rowMatch = PrSocialFinder.findInstagramTaskRow(nodes, wb)
        if (rowMatch != null) {
            taskScrollAttempts = 0
            val attempt = rowTapAttempts
            rowTapAttempts = (rowTapAttempts + 1) % 2
            expectedUsername = rowMatch.username
            currentTaskKind = rowMatch.kind
            hasVisitedInstagram = false
            countedCurrentTask = false
            val tag = if (rowMatch.kind == TaskKind.LIKE) "Like" else "Abonnement"
            AsabyrnimadaState.updateBot(
                target = target,
                status = BotRunStatus.RUNNING,
                detail = "$tag ${rowMatch.username?.let { "@$it" } ?: "Instagram"}",
                activeUsername = rowMatch.username,
                activeTaskKind = rowMatch.kind
            )
            AsabyrnimadaState.log("Ouvre tâche $tag ${rowMatch.username?.let { "@$it" } ?: ""}".trim(), target)
            executor.tapNode(
                snap = rowMatch.node,
                preferNodeClick = (attempt == 1),
                allowAutoNodeFirst = false,
                explicitWindowBounds = wb
            )
            nextStepAtMs = now + cfg.actionIntervalMs + 60L
            return
        }
        rowTapAttempts = 0

        // 8. No Instagram task visible -> scroll task list once, then exact Tâches → Portefeuille → Tâches cycle!
        if (taskScrollAttempts < 1) {
            taskScrollAttempts++
            AsabyrnimadaState.updateBot(
                target = target,
                status = BotRunStatus.RUNNING,
                detail = "Recherche tâche abonnement…"
            )
            executor.swipeVertical(wb, 0.78f, 0.30f, 220L, xFrac = 0.56f)
            nextStepAtMs = now + 340L
            return
        }

        taskScrollAttempts = 0
        performPortefeuilleRefreshCycle(nodes, wb)
    }

    private suspend fun performPortefeuilleRefreshCycle(nodes: List<NodeSnap>, wb: Rect) {
        val portefeuilleBtn = PrSocialFinder.findSidebarItem(nodes, "portefeuille", wb)
        val tachesBtn = PrSocialFinder.findSidebarItem(nodes, "taches", wb)
        val savedTachesPoint = tachesBtn?.let { it.cx to it.cy }

        AsabyrnimadaState.updateBot(
            target = target,
            status = BotRunStatus.WAITING_LOADING,
            detail = "Actualisation Tâches → Portefeuille → Tâches…",
            incRefresh = true
        )
        AsabyrnimadaState.log("Actualisation Tâches → Portefeuille → Tâches", target)

        if (portefeuilleBtn != null && tachesBtn != null) {
            // Ensure we start from Portefeuille cleanly (try node click or touch if needed)
            var leftTaches = false
            for (attempt in 0 until 2) {
                val (curRoot, curBounds) = findBrowserWindow() ?: return
                val curNodes = ScreenReader.collectSmart(curRoot, curBounds)
                val freshPf = PrSocialFinder.findSidebarItem(curNodes, "portefeuille", curBounds) ?: portefeuilleBtn
                executor.tapNode(
                    snap = freshPf,
                    preferNodeClick = (attempt == 1),
                    allowAutoNodeFirst = (attempt == 0),
                    explicitWindowBounds = curBounds
                )
                pauseAwareDelay(480L)
                if (!isActive) return
                val (chkRoot, chkBounds) = findBrowserWindow() ?: return
                val chkNodes = ScreenReader.collectSmart(chkRoot, chkBounds)
                if (PrSocialFinder.isOnOtherSection(chkNodes, chkBounds)) {
                    leftTaches = true
                    break
                }
            }
            if (!leftTaches) {
                pauseAwareDelay(200L)
            }

            // Always return firmly to Tâches (up to 3 verified retries!)
            val (backRoot, backBounds) = findBrowserWindow() ?: return
            val backNodes = ScreenReader.collectSmart(backRoot, backBounds)
            returnToTachesVerified(backNodes, backBounds, savedTachesPoint)
            nextStepAtMs = System.currentTimeMillis() + 420L
            return
        }

        // Fallback if sidebar is momentarily scrolled out of view: toolbar reload or pull-to-refresh
        val reload = InstagramFinder.findToolbarRefreshButton(nodes, wb)
        if (reload != null) {
            executor.tapNode(reload, preferNodeClick = true, explicitWindowBounds = wb)
        } else {
            executor.swipeVertical(wb, 0.28f, 0.80f, 220L, xFrac = 0.56f)
        }
        nextStepAtMs = System.currentTimeMillis() + 600L
    }

    private suspend fun returnToTachesVerified(
        initialNodes: List<NodeSnap>,
        initialBounds: Rect,
        savedTachesPoint: Pair<Int, Int>?
    ) {
        AsabyrnimadaState.updateBot(target = target, status = BotRunStatus.RUNNING, detail = "Retour Tâches…")
        for (attempt in 0 until 3) {
            val (curRoot, curBounds) = if (attempt == 0) null to initialBounds else (findBrowserWindow() ?: return)
            val curNodes = if (attempt == 0) initialNodes else ScreenReader.collectSmart(curRoot, curBounds)
            val freshTaches = PrSocialFinder.findSidebarItem(curNodes, "taches", curBounds)
            if (freshTaches != null) {
                executor.tapNode(
                    snap = freshTaches,
                    preferNodeClick = (attempt == 2),
                    allowAutoNodeFirst = (attempt != 1),
                    explicitWindowBounds = curBounds
                )
            } else if (savedTachesPoint != null) {
                executor.tapPoint(savedTachesPoint.first, savedTachesPoint.second)
            } else {
                return
            }

            pauseAwareDelay(480L)
            if (!isActive) return
            val (vRoot, vBounds) = findBrowserWindow() ?: return
            val vNodes = ScreenReader.collectSmart(vRoot, vBounds)
            if (!PrSocialFinder.isOnOtherSection(vNodes, vBounds)) {
                return
            }
        }
    }

    private suspend fun handleInstagramScreen(
        root: AccessibilityNodeInfo,
        nodes: List<NodeSnap>,
        wb: Rect,
        density: Float,
        cfg: AppConfig,
        fromIgApp: Boolean
    ) {
        val now = System.currentTimeMillis()
        if (instagramEnteredAtMs == 0L) {
            instagramEnteredAtMs = now
            igProfileConfirmed = false
            igScrollAttempts = 0
        }
        val elapsedMs = now - instagramEnteredAtMs

        // Dismiss web popups ("Continuer sur le web", "Plus tard", "Pas maintenant")
        val popup = InstagramFinder.findPopupDismissButton(nodes, wb)
        if (popup != null) {
            executor.tapNode(popup, preferNodeClick = true, explicitWindowBounds = wb)
            nextStepAtMs = now + 260L
            return
        }

        if (ScreenReader.hasActiveTopLoadingBar(root, wb, density) && elapsedMs < cfg.loadingTimeoutSeconds * 1000L) {
            AsabyrnimadaState.updateBot(target = target, status = BotRunStatus.WAITING_LOADING, detail = "Chargement Instagram…")
            nextStepAtMs = now + 200L
            return
        }

        if (elapsedMs >= 1_200L && InstagramFinder.isProfileUnavailable(nodes)) {
            AsabyrnimadaState.log("Profil Instagram introuvable", target, isError = true)
            handleBrokenLink(wb, cfg, fromIgApp)
            return
        }

        if (currentTaskKind == TaskKind.LIKE) {
            handleInstagramLike(nodes, wb, cfg, fromIgApp, elapsedMs)
        } else {
            handleInstagramFollow(nodes, wb, cfg, fromIgApp, elapsedMs)
        }
    }

    private suspend fun handleInstagramFollow(
        nodes: List<NodeSnap>,
        wb: Rect,
        cfg: AppConfig,
        fromIgApp: Boolean,
        elapsedMs: Long
    ) {
        val targetUser = expectedUsername
        val userMatches = targetUser == null || InstagramFinder.isExpectedProfileVisible(nodes, targetUser, wb)
        if (userMatches && targetUser != null && !igProfileConfirmed) {
            igProfileConfirmed = true
            AsabyrnimadaState.log("Profil vérifié: @$targetUser ✓", target)
        }

        // Strict @username check with safe fallback if desktop/split hides handle
        if (targetUser != null && !userMatches && !igProfileConfirmed) {
            val urlUser = InstagramFinder.extractUsernameFromUrl(InstagramFinder.getUrlBarText(nodes, wb))
            val wrongUser = urlUser != null && !urlUser.equals(targetUser, ignoreCase = true)
            if (wrongUser && elapsedMs >= 2_200L) {
                AsabyrnimadaState.log("Mauvais profil (@$urlUser != @$targetUser) → retour", target, isError = true)
                finishInstagramVisit(wb, fromIgApp, markVisited = false)
                return
            }
            val headerReady = InstagramFinder.isProfileHeaderVisible(nodes) ||
                InstagramFinder.findFollowButton(nodes, wb) != null ||
                InstagramFinder.isAlreadyFollowing(nodes, wb)
            if (!wrongUser && elapsedMs >= 4_500L && headerReady) {
                igProfileConfirmed = true
            } else if (elapsedMs >= 14_000L) {
                AsabyrnimadaState.log("Timeout vérification @$targetUser → retour", target, isError = true)
                finishInstagramVisit(wb, fromIgApp, markVisited = false)
                return
            } else {
                AsabyrnimadaState.updateBot(
                    target = target,
                    status = BotRunStatus.WAITING_LOADING,
                    detail = "Vérif @$targetUser (${elapsedMs / 1000L}s)…"
                )
                nextStepAtMs = System.currentTimeMillis() + 240L
                return
            }
        }

        // ALWAYS check for active Suivre / S'abonner / Sabonner / S'abonne / Follow FIRST!
        val followBtn = InstagramFinder.findFollowButton(nodes, wb)
        val alreadyFollowing = InstagramFinder.isAlreadyFollowing(nodes, wb)

        // Truly already followed (NO Suivre/S'abonner button visible) -> do NOT tap anything, just return!
        if (followBtn == null && alreadyFollowing) {
            val safe = (targetUser != null && (userMatches || igProfileConfirmed)) || (targetUser == null && elapsedMs >= 1_200L)
            if (!safe) return
            AsabyrnimadaState.updateBot(
                target = target,
                status = BotRunStatus.RUNNING,
                detail = "Déjà suivi → retour",
                incSkippedAlready = true
            )
            AsabyrnimadaState.log("Déjà suivi${targetUser?.let { " (@$it)" } ?: ""} → retour direct", target)
            finishInstagramVisit(wb, fromIgApp, markVisited = true)
            return
        }

        if (followBtn != null) {
            pauseAwareDelay(140L)
            if (!isActive) return

            var confirmed = false
            var tappedAny = false
            for (attempt in 0 until 3) {
                val activePair = if (fromIgApp) findInstagramAppWindow() else findBrowserWindow()
                val activeBtn: NodeSnap
                val activeBounds: Rect
                if (activePair != null) {
                    val (curRoot, curBounds) = activePair
                    activeBounds = curBounds
                    val curNodes = ScreenReader.collectSmart(curRoot, curBounds)
                    val curFollow = InstagramFinder.findFollowButton(curNodes, curBounds)
                    val curAlready = InstagramFinder.isAlreadyFollowing(curNodes, curBounds)
                    if (curFollow == null && curAlready) {
                        confirmed = true
                        break
                    }
                    activeBtn = curFollow ?: if (attempt == 0) followBtn else break
                } else {
                    if (attempt == 0) {
                        activeBtn = followBtn
                        activeBounds = wb
                    } else break
                }

                val lbl = activeBtn.label.ifBlank { "S'abonner" }
                AsabyrnimadaState.updateBot(
                    target = target,
                    status = BotRunStatus.RUNNING,
                    detail = "$lbl (${attempt + 1}/3)"
                )
                AsabyrnimadaState.log("Clic $lbl (${attempt + 1}/3)", target)

                val ok = executor.tapNode(
                    snap = activeBtn,
                    preferNodeClick = (attempt == 2),
                    allowAutoNodeFirst = (attempt != 1),
                    explicitWindowBounds = activeBounds
                )
                if (ok) tappedAny = true

                pauseAwareDelay(if (attempt == 0) cfg.followSettleDelayMs else 850L)
                if (!isActive) return

                val checkPair = if (fromIgApp) findInstagramAppWindow() else findBrowserWindow()
                if (checkPair != null) {
                    val (cRoot, cBounds) = checkPair
                    val afterNodes = ScreenReader.collectSmart(cRoot, cBounds)
                    val stillThere = InstagramFinder.findFollowButton(afterNodes, cBounds)
                    val nowFollowing = InstagramFinder.isAlreadyFollowing(afterNodes, cBounds)
                    if (nowFollowing && stillThere == null) {
                        confirmed = true
                        AsabyrnimadaState.log("Suivi confirmé ✓", target)
                        break
                    }
                    if (stillThere == null && tappedAny) break
                } else break
            }

            finishInstagramVisit(wb, fromIgApp, markVisited = confirmed || tappedAny)
            return
        }

        // Scroll if button is pushed below the bio in split-screen/desktop
        if (elapsedMs >= 750L && igScrollAttempts < 5) {
            igScrollAttempts++
            val up = (igScrollAttempts == 4)
            executor.swipeVertical(wb, if (up) 0.30f else 0.78f, if (up) 0.78f else 0.28f, 240L, xFrac = 0.56f)
            nextStepAtMs = System.currentTimeMillis() + 380L
        }
    }

    private suspend fun handleInstagramLike(
        nodes: List<NodeSnap>,
        wb: Rect,
        cfg: AppConfig,
        fromIgApp: Boolean,
        elapsedMs: Long
    ) {
        val likeBtn = InstagramFinder.findLikeButton(nodes, wb)
        val alreadyLiked = InstagramFinder.isAlreadyLiked(nodes, wb)
        if (likeBtn == null && alreadyLiked) {
            AsabyrnimadaState.log("Déjà aimé → retour direct", target)
            AsabyrnimadaState.updateBot(target = target, incSkippedAlready = true)
            finishInstagramVisit(wb, fromIgApp, markVisited = true)
            return
        }

        if (likeBtn != null) {
            var confirmed = false
            var tappedAny = false
            for (attempt in 0 until 2) {
                val activePair = if (fromIgApp) findInstagramAppWindow() else findBrowserWindow()
                val activeBtn: NodeSnap
                val activeBounds: Rect
                if (activePair != null) {
                    val (curRoot, curBounds) = activePair
                    activeBounds = curBounds
                    val curNodes = ScreenReader.collectSmart(curRoot, curBounds)
                    val curLike = InstagramFinder.findLikeButton(curNodes, curBounds)
                    val curLiked = InstagramFinder.isAlreadyLiked(curNodes, curBounds)
                    if (curLike == null && curLiked) {
                        confirmed = true
                        break
                    }
                    activeBtn = curLike ?: if (attempt == 0) likeBtn else break
                } else {
                    if (attempt == 0) {
                        activeBtn = likeBtn
                        activeBounds = wb
                    } else break
                }

                AsabyrnimadaState.log("Clic ${activeBtn.label.ifBlank { "J'adore" }} (${attempt + 1}/2)", target)
                if (executor.tapNode(activeBtn, preferNodeClick = (attempt == 1), allowAutoNodeFirst = (attempt == 0), explicitWindowBounds = activeBounds)) {
                    tappedAny = true
                }
                pauseAwareDelay(cfg.followSettleDelayMs.coerceIn(600L, 1400L))
                if (!isActive) return

                val checkPair = if (fromIgApp) findInstagramAppWindow() else findBrowserWindow()
                if (checkPair != null) {
                    val (cRoot, cBounds) = checkPair
                    val afterNodes = ScreenReader.collectSmart(cRoot, cBounds)
                    if (InstagramFinder.isAlreadyLiked(afterNodes, cBounds) &&
                        InstagramFinder.findLikeButton(afterNodes, cBounds) == null
                    ) {
                        confirmed = true
                        AsabyrnimadaState.log("J'adore confirmé ✓", target)
                        break
                    }
                } else break
            }
            finishInstagramVisit(wb, fromIgApp, markVisited = confirmed || tappedAny)
            return
        }

        val fallbackHeart = InstagramFinder.findReelsHeartFallback(nodes, wb)
        if (fallbackHeart != null) {
            AsabyrnimadaState.log("Clic cœur J'adore", target)
            executor.tapPoint(fallbackHeart.first, fallbackHeart.second)
            pauseAwareDelay(600L)
            finishInstagramVisit(wb, fromIgApp, markVisited = true)
            return
        }

        if (elapsedMs >= 800L && igScrollAttempts < 5) {
            igScrollAttempts++
            val up = (igScrollAttempts == 4)
            executor.swipeVertical(wb, if (up) 0.30f else 0.78f, if (up) 0.78f else 0.28f, 240L, xFrac = 0.56f)
            nextStepAtMs = System.currentTimeMillis() + 380L
        }
    }

    private suspend fun handleBrokenLink(wb: Rect, cfg: AppConfig, fromIgApp: Boolean) {
        if (cfg.brokenLinkAction == BrokenLinkAction.PAUSE_AND_NOTIFY) {
            pause()
            return
        }
        finishInstagramVisit(wb, fromIgApp, markVisited = false)
        pauseAwareDelay(650L)
        val (r, b) = findBrowserWindow() ?: return
        val prNodes = ScreenReader.collectSmart(r, b)
        val cancelBtn = PrSocialFinder.findCancelOrBrokenLinkButton(prNodes, b)
        if (cancelBtn != null) {
            executor.tapNode(cancelBtn, explicitWindowBounds = b)
            AsabyrnimadaState.log("Lien invalide ignoré", target)
        }
        resetTaskState()
    }

    private suspend fun finishInstagramVisit(wb: Rect, fromIgApp: Boolean, markVisited: Boolean) {
        hasVisitedInstagram = markVisited
        instagramEnteredAtMs = 0L
        igProfileConfirmed = false
        igScrollAttempts = 0

        if (fromIgApp) {
            if (!isMultiWindow() || findBrowserWindow() == null) {
                launchBrowser()
            }
            returnedToBrowserAtMs = System.currentTimeMillis()
            waitedPostReturn = false
            nextStepAtMs = System.currentTimeMillis() + 450L
            return
        }

        val (bRoot, bBounds) = findBrowserWindow() ?: run {
            returnedToBrowserAtMs = System.currentTimeMillis()
            waitedPostReturn = false
            return
        }
        returnToPrSocialTab(bBounds, ScreenReader.collectSmart(bRoot, bBounds))
    }

    private suspend fun returnToPrSocialTab(wb: Rect, nodes: List<NodeSnap>) {
        val tabBtn = InstagramFinder.findTabSwitcherButton(nodes, wb)
        val tabCount = InstagramFinder.parseTabCount(tabBtn) ?: 1

        if (tabBtn != null && tabCount > tabCountBeforeLink.coerceAtLeast(1)) {
            executor.tapNode(tabBtn, preferNodeClick = true, explicitWindowBounds = wb)
            pauseAwareDelay(300L)
            val (tRoot, tBounds) = findBrowserWindow() ?: return
            val tray = ScreenReader.collectSmart(tRoot, tBounds)
            val closeIg = InstagramFinder.findCloseInstagramTabInTray(tray)
            val prTab = InstagramFinder.findPrSocialTabInTray(tray)
            when {
                closeIg != null -> executor.tapNode(closeIg, preferNodeClick = true, explicitWindowBounds = tBounds)
                prTab != null -> executor.tapNode(prTab, preferNodeClick = true, explicitWindowBounds = tBounds)
                else -> safeBack(tray, tBounds)
            }
        } else {
            val wentBack = safeBack(nodes, wb)
            if (wentBack) pauseAwareDelay(360L)
            val (cRoot, cBounds) = findBrowserWindow() ?: return
            val checkNodes = ScreenReader.collectSmart(cRoot, cBounds)
            if (InstagramFinder.isOnInstagramPage(checkNodes, cBounds)) {
                val tb = InstagramFinder.findTabSwitcherButton(checkNodes, cBounds)
                if (tb != null) {
                    executor.tapNode(tb, preferNodeClick = true, explicitWindowBounds = cBounds)
                    pauseAwareDelay(300L)
                    val (trRoot, trBounds) = findBrowserWindow() ?: return
                    val tray = ScreenReader.collectSmart(trRoot, trBounds)
                    val closeIg = InstagramFinder.findCloseInstagramTabInTray(tray)
                    val prTab = InstagramFinder.findPrSocialTabInTray(tray)
                    if (closeIg != null) {
                        executor.tapNode(closeIg, preferNodeClick = true, explicitWindowBounds = trBounds)
                    } else if (prTab != null) {
                        executor.tapNode(prTab, preferNodeClick = true, explicitWindowBounds = trBounds)
                    }
                }
            }
        }

        AsabyrnimadaState.log("Retour PR.social (attente 2s)", target)
        returnedToBrowserAtMs = System.currentTimeMillis()
        waitedPostReturn = false
        nextStepAtMs = System.currentTimeMillis() + 260L
    }

    private suspend fun safeBack(nodes: List<NodeSnap>, wb: Rect): Boolean {
        val backBtn = InstagramFinder.findToolbarBackButton(nodes, wb)
        if (backBtn != null) {
            return executor.tapNode(backBtn, preferNodeClick = true, explicitWindowBounds = wb)
        }
        if (isMultiWindow()) return false
        return performGlobalBackIfSingle()
    }

    private suspend fun pauseAwareDelay(ms: Long) {
        var left = ms
        while (left > 0L && isActive) {
            val step = minOf(80L, left)
            delay(step)
            left -= step
        }
    }

    private fun formatDuration(totalSec: Long): String {
        val s = totalSec.coerceAtLeast(0L)
        val h = s / 3600L
        val m = (s % 3600L) / 60L
        val sec = s % 60L
        return when {
            h > 0L -> "${h}h ${m.toString().padStart(2, '0')}m"
            m > 0L -> "${m}m ${sec.toString().padStart(2, '0')}s"
            else -> "${sec}s"
        }
    }
}
