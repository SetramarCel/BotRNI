package com.example.automation

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.example.data.AppConfig
import com.example.data.BotTarget
import com.example.data.PreferencesStore
import com.example.data.UpdateChecker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class AsabyrnimadaService : AccessibilityService() {

    companion object {
        private val CHROME_PACKAGES = listOf("com.android.chrome", "com.chrome.beta", "com.chrome.dev")
        private val VIA_PACKAGES = listOf("mark.via.gp", "mark.via", "mark.via.pro")
        private val IG_PACKAGES = setOf("com.instagram.lite", "com.instagram.android")
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var prefs: PreferencesStore
    private var overlay: FloatingOverlay? = null
    private var voiceNotice: VoiceNotice? = null
    private var config = AppConfig()

    private lateinit var executor: GestureExecutor
    private lateinit var chromeWorker: BotWorker
    private lateinit var viaWorker: BotWorker
    private var chromeJob: Job? = null
    private var viaJob: Job? = null

    private val commandListener: (AsabyrnimadaState.BotCommand) -> Unit = { cmd ->
        handleCommand(cmd)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        prefs = PreferencesStore(applicationContext)
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        overlay = FloatingOverlay(this, wm)
        voiceNotice = VoiceNotice(applicationContext)

        executor = GestureExecutor(
            service = this,
            screenSizeProvider = ::realScreenSize,
            isMultiWindowProvider = ::isMultiWindow,
            overlayBoundsProvider = { overlay?.getAllScreenBounds().orEmpty() },
            setOverlayPassthrough = { overlay?.setTemporaryPassthrough(it) }
        )

        chromeWorker = BotWorker(
            target = BotTarget.CHROME,
            findBrowserWindow = { findWindowFor { it in CHROME_PACKAGES } },
            findInstagramAppWindow = { findInstagramWindow() },
            findChooserWindow = ::findChooserWindow,
            launchBrowser = { launchPackages(CHROME_PACKAGES, "Chrome") },
            isMultiWindow = ::isMultiWindow,
            performGlobalBackIfSingle = {
                if (isMultiWindow()) false else performGlobalAction(GLOBAL_ACTION_BACK)
            },
            executor = executor,
            configProvider = { config },
            densityProvider = { resources.displayMetrics.density }
        )

        viaWorker = BotWorker(
            target = BotTarget.VIA,
            findBrowserWindow = { findWindowFor { it in VIA_PACKAGES || it.startsWith("mark.via") } },
            findInstagramAppWindow = { null }, // Via ALWAYS stays inside Via Browser!
            findChooserWindow = ::findChooserWindow,
            launchBrowser = { launchPackages(VIA_PACKAGES, "Via Browser") },
            isMultiWindow = ::isMultiWindow,
            performGlobalBackIfSingle = {
                if (isMultiWindow()) false else performGlobalAction(GLOBAL_ACTION_BACK)
            },
            executor = executor,
            configProvider = { config },
            densityProvider = { resources.displayMetrics.density }
        )

        AsabyrnimadaState.registerListener(commandListener)
        AsabyrnimadaState.setServiceConnected(true)
        AsabyrnimadaState.log("Service Asabyrnimada connecté — Chrome & Via prêts")

        scope.launch {
            prefs.configFlow.collect { cfg ->
                config = cfg
                overlay?.setKeepScreenAwake(cfg.keepScreenAwake)
                overlay?.setVisible(cfg.showFloatingOverlay)
            }
        }
        scope.launch {
            AsabyrnimadaState.chromeState.collect { c ->
                overlay?.updateState(c, AsabyrnimadaState.viaState.value)
            }
        }
        scope.launch {
            AsabyrnimadaState.viaState.collect { v ->
                overlay?.updateState(AsabyrnimadaState.chromeState.value, v)
            }
        }
        scope.launch {
            autoCheckUpdateIfDue()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Polling workers read fresh multi-window trees cleanly without event storms.
    }

    override fun onInterrupt() {
        AsabyrnimadaState.log("Service interrompu par le système", isError = true)
    }

    override fun onDestroy() {
        AsabyrnimadaState.unregisterListener(commandListener)
        stopWorker(BotTarget.CHROME)
        stopWorker(BotTarget.VIA)
        overlay?.remove()
        voiceNotice?.shutdown()
        AsabyrnimadaState.setServiceConnected(false)
        scope.cancel()
        super.onDestroy()
    }

    private fun handleCommand(cmd: AsabyrnimadaState.BotCommand) {
        when (cmd) {
            is AsabyrnimadaState.BotCommand.Start -> startWorker(cmd.target)
            is AsabyrnimadaState.BotCommand.Pause -> pauseWorker(cmd.target)
            is AsabyrnimadaState.BotCommand.Stop -> stopWorker(cmd.target)
            AsabyrnimadaState.BotCommand.StartBoth -> {
                startWorker(BotTarget.CHROME)
                startWorker(BotTarget.VIA)
            }
            AsabyrnimadaState.BotCommand.StopBoth -> {
                stopWorker(BotTarget.CHROME)
                stopWorker(BotTarget.VIA)
            }
            AsabyrnimadaState.BotCommand.TestVoice -> {
                voiceNotice?.speakIfDue(enabled = true, force = true)
            }
        }
    }

    private fun startWorker(target: BotTarget) {
        val worker = if (target == BotTarget.CHROME) chromeWorker else viaWorker
        worker.start()
        voiceNotice?.speakIfDue(config.voiceNoticeEnabled)
        val existing = if (target == BotTarget.CHROME) chromeJob else viaJob
        if (existing?.isActive == true) return
        val job = scope.launch {
            while (worker.isRunning) {
                if (worker.isActive) {
                    try {
                        worker.tick()
                        voiceNotice?.speakIfDue(config.voiceNoticeEnabled)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        AsabyrnimadaState.log("Erreur: ${e.message?.take(48) ?: "inconnue"}", target, isError = true)
                    }
                }
                delay(config.actionIntervalMs.coerceIn(45L, 250L))
            }
        }
        if (target == BotTarget.CHROME) chromeJob = job else viaJob = job
    }

    private fun pauseWorker(target: BotTarget) {
        val worker = if (target == BotTarget.CHROME) chromeWorker else viaWorker
        worker.pause()
    }

    private fun stopWorker(target: BotTarget) {
        val worker = if (target == BotTarget.CHROME) chromeWorker else viaWorker
        worker.stop()
        if (target == BotTarget.CHROME) {
            chromeJob?.cancel()
            chromeJob = null
        } else {
            viaJob?.cancel()
            viaJob = null
        }
    }

    private suspend fun autoCheckUpdateIfDue() {
        val cfg = prefs.configFlow.first()
        if (!cfg.autoCheckUpdate24h) return
        val last = prefs.lastUpdateCheckFlow.first()
        val now = System.currentTimeMillis()
        if (now - last < UpdateChecker.CHECK_INTERVAL_MS) return
        val info = UpdateChecker.checkLatestRelease()
        prefs.saveLastUpdateCheck(info.checkedAtMs)
        AsabyrnimadaState.setUpdateInfo(info)
        if (info.hasUpdate) {
            AsabyrnimadaState.log("Mise à jour disponible: v${info.latestVersion}")
        }
    }

    private fun getVisibleAppWindows(): List<Triple<AccessibilityWindowInfo, AccessibilityNodeInfo, Rect>> {
        val (w, h) = realScreenSize()
        val screen = Rect(0, 0, w, h)
        return runCatching {
            windows.orEmpty().mapNotNull { win ->
                if (win.type != AccessibilityWindowInfo.TYPE_APPLICATION) return@mapNotNull null
                val root = win.root ?: return@mapNotNull null
                if (root.childCount <= 0) return@mapNotNull null
                val r = Rect()
                val ok = runCatching { win.getBoundsInScreen(r) }.isSuccess
                val valid = if (ok && !r.isEmpty) r else screen
                if (valid.width() < 120 || valid.height() < 120 || !Rect.intersects(valid, screen)) {
                    return@mapNotNull null
                }
                Triple(win, root, valid)
            }
        }.getOrDefault(emptyList())
    }

    private fun isMultiWindow(): Boolean =
        (chromeWorker.isActive && viaWorker.isActive) || getVisibleAppWindows().size >= 2

    private fun findWindowFor(matcher: (String) -> Boolean): Pair<AccessibilityNodeInfo, Rect>? {
        val (w, h) = realScreenSize()
        val fallback = Rect(0, 0, w, h)
        val match = getVisibleAppWindows()
            .filter { (_, root, _) -> matcher(root.packageName?.toString().orEmpty()) }
            .sortedWith(
                compareByDescending<Triple<AccessibilityWindowInfo, AccessibilityNodeInfo, Rect>> {
                    it.first.isFocused || it.first.isActive
                }.thenByDescending { it.third.width().toLong() * it.third.height().toLong() }
            )
            .firstOrNull()
        if (match != null) return match.second to match.third

        val active = runCatching { rootInActiveWindow }.getOrNull() ?: return null
        if (matcher(active.packageName?.toString().orEmpty())) {
            val r = Rect()
            val ok = runCatching { active.getBoundsInScreen(r) }.isSuccess
            return active to (if (ok && !r.isEmpty && r.width() > 80 && r.height() > 80) r else fallback)
        }
        return null
    }

    private fun findInstagramWindow(): Pair<AccessibilityNodeInfo, Rect>? {
        val (w, h) = realScreenSize()
        val fallback = Rect(0, 0, w, h)
        val match = getVisibleAppWindows()
            .filter { (_, root, _) -> root.packageName?.toString() in IG_PACKAGES }
            .sortedWith(
                compareByDescending<Triple<AccessibilityWindowInfo, AccessibilityNodeInfo, Rect>> {
                    it.second.packageName?.toString() == "com.instagram.lite"
                }.thenByDescending { it.third.width().toLong() * it.third.height().toLong() }
            )
            .firstOrNull()
        if (match != null) return match.second to match.third

        val active = runCatching { rootInActiveWindow }.getOrNull() ?: return null
        if (active.packageName?.toString() in IG_PACKAGES) {
            val r = Rect()
            val ok = runCatching { active.getBoundsInScreen(r) }.isSuccess
            return active to (if (ok && !r.isEmpty) r else fallback)
        }
        return null
    }

    private fun findChooserWindow(): Pair<AccessibilityNodeInfo, Rect>? {
        val (w, h) = realScreenSize()
        val fallback = Rect(0, 0, w, h)
        return runCatching {
            windows.orEmpty().firstNotNullOfOrNull { win ->
                val root = win.root ?: return@firstNotNullOfOrNull null
                val pkg = root.packageName?.toString().orEmpty()
                if (pkg == "android" || pkg.contains("intentresolver") || pkg.contains("resolver")) {
                    val r = Rect()
                    val ok = runCatching { win.getBoundsInScreen(r) }.isSuccess
                    root to (if (ok && !r.isEmpty) r else fallback)
                } else null
            }
        }.getOrNull()
    }

    private fun launchPackages(packages: List<String>, label: String) {
        for (pkg in packages) {
            val intent = packageManager.getLaunchIntentForPackage(pkg) ?: continue
            intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            if (runCatching { startActivity(intent) }.isSuccess) return
        }
        AsabyrnimadaState.log("$label introuvable", isError = true)
    }

    private fun realScreenSize(): Pair<Int, Int> {
        val wm = getSystemService(WINDOW_SERVICE) as? WindowManager
        if (wm != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val b = wm.maximumWindowMetrics.bounds
                if (b.width() > 0 && b.height() > 0) return b.width() to b.height()
            } else {
                val metrics = DisplayMetrics()
                @Suppress("DEPRECATION")
                wm.defaultDisplay?.getRealMetrics(metrics)
                if (metrics.widthPixels > 0 && metrics.heightPixels > 0) {
                    return metrics.widthPixels to metrics.heightPixels
                }
            }
        }
        return resources.displayMetrics.widthPixels to resources.displayMetrics.heightPixels
    }
}
