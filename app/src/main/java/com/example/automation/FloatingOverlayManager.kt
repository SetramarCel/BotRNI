package com.example.automation

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import com.example.MainActivity
import com.example.ui.VoiceCommandActivity
import kotlin.math.abs

@SuppressLint("SetTextI18n")
class FloatingOverlayManager(
    private val context: Context,
    private val windowManager: WindowManager
) {
    private var rootView: LinearLayout? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var isCollapsed = false

    private var statusDot: View? = null
    private var titleText: TextView? = null
    private var statusText: TextView? = null
    private var counterText: TextView? = null
    private var controlsRow: LinearLayout? = null
    private var collapseButton: TextView? = null

    private var startButton: TextView? = null
    private var pauseButton: TextView? = null
    private var stopButton: TextView? = null
    private var micButton: TextView? = null

    private var quoteBanner: LinearLayout? = null
    private var quoteGestureIcon: TextView? = null
    private var quoteText: TextView? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private var quoteIndex = 0
    private var isQuoteLoopRunning = false
    private var wasPausedState = false
    private var idlePulseAnimator: ObjectAnimator? = null

    private val runningQuotes = listOf(
        "Aizeee aza kamo velona,",
        "Fatako anie fa i.....,",
        "ra kev's sy junior no..,",
        "Napianatra anareo anio eu.....",
        "Zah ngah mihome amnao...😹",
        "By 'Nirina🇲🇬"
    )

    private val quoteTicker = object : Runnable {
        override fun run() {
            if (!isQuoteLoopRunning || rootView == null) return
            quoteIndex = (quoteIndex + 1) % runningQuotes.size
            animateQuoteChange(runningQuotes[quoteIndex])
            mainHandler.postDelayed(this, QUOTE_ROTATE_INTERVAL_MS)
        }
    }

    companion object {
        private const val QUOTE_ROTATE_INTERVAL_MS = 10_000L
    }

    private fun dp(value: Int): Int {
        return (value * context.resources.displayMetrics.density).toInt()
    }

    fun show() {
        if (rootView != null) {
            rootView?.visibility = View.VISIBLE
            return
        }

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EE161B22"))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.parseColor("#FF2D3646"))
            }
            elevation = dp(8).toFloat()
        }

        // Top drag bar + status + collapse + counter
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val dot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#9AA5B8"))
            }
        }
        statusDot = dot
        headerRow.addView(dot, LinearLayout.LayoutParams(dp(10), dp(10)).apply {
            marginEnd = dp(8)
        })

        val title = TextView(context).apply {
            text = "falieryzaoahhh"
            setTextColor(Color.parseColor("#F3F6FC"))
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
        }
        titleText = title
        headerRow.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val counter = TextView(context).apply {
            text = "0 ✓"
            setTextColor(Color.parseColor("#FF8A54"))
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setPadding(dp(8), dp(2), dp(8), dp(2))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#2BFF6B2C"))
                cornerRadius = dp(10).toFloat()
            }
        }
        counterText = counter
        headerRow.addView(counter, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            marginEnd = dp(6)
        })

        val collapse = TextView(context).apply {
            text = "—"
            setTextColor(Color.parseColor("#9AA5B8"))
            textSize = 14f
            gravity = Gravity.CENTER
            minWidth = dp(36)
            minHeight = dp(36)
            setOnClickListener { toggleCollapsed() }
        }
        collapseButton = collapse
        headerRow.addView(collapse)

        container.addView(headerRow)

        val status = TextView(context).apply {
            text = "Prêt — cliquez Démarrer"
            setTextColor(Color.parseColor("#9AA5B8"))
            textSize = 11.5f
            maxLines = 2
            setPadding(0, dp(4), 0, dp(8))
            setOnClickListener { openAppDashboard() }
        }
        statusText = status
        container.addView(status)

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        controlsRow = btnRow

        val btnStart = createActionButton("▶ Démarrer", "#FF6B2C", "#FFFFFF").apply {
            setOnClickListener { RobotStateStore.sendCommand(RobotCommand.START_OR_RESUME) }
        }
        startButton = btnStart

        val btnPause = createActionButton("⏸ Pause", "#F59E0B", "#1A1200").apply {
            setOnClickListener { RobotStateStore.sendCommand(RobotCommand.PAUSE) }
        }
        pauseButton = btnPause

        val btnStop = createActionButton("■ Stop", "#EF4444", "#FFFFFF").apply {
            setOnClickListener { RobotStateStore.sendCommand(RobotCommand.STOP) }
        }
        stopButton = btnStop

        val btnMic = createActionButton("🎙 Feo", "#2563EB", "#FFFFFF").apply {
            setOnClickListener { openVoiceCommandModal() }
        }
        micButton = btnMic

        btnRow.addView(btnStart, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            dp(40)
        ).apply { marginEnd = dp(6) })

        btnRow.addView(btnPause, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            dp(40)
        ).apply { marginEnd = dp(6) })

        btnRow.addView(btnStop, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            dp(40)
        ).apply { marginEnd = dp(6) })

        btnRow.addView(btnMic, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            dp(40)
        ))

        container.addView(btnRow)

        // Subtle animated banner below the robot controls while running
        val qBanner = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#24FF6B2C"))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.parseColor("#55FF8A54"))
            }
        }
        quoteBanner = qBanner

        val qIcon = TextView(context).apply {
            text = "🤖"
            textSize = 13f
            setPadding(0, 0, dp(6), 0)
        }
        quoteGestureIcon = qIcon
        qBanner.addView(qIcon)

        val qText = TextView(context).apply {
            text = runningQuotes.first()
            setTextColor(Color.parseColor("#FFE4D6"))
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 2
            maxWidth = dp(245)
        }
        quoteText = qText
        qBanner.addView(qText, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        container.addView(qBanner, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(110)
        }

        attachDragListener(headerRow, container, params)

        rootView = container
        layoutParams = params

        runCatching {
            windowManager.addView(container, params)
        }

        renderState(
            status = RobotStateStore.runStatus.value,
            detail = RobotStateStore.statusDetail.value,
            count = RobotStateStore.sessionCompletedCount.value
        )
    }

    private fun createActionButton(label: String, bgHex: String, textHex: String): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(Color.parseColor(textHex))
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(6), dp(12), dp(6))
            minHeight = dp(40)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dp(12).toFloat()
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragListener(
        dragTarget: View,
        root: View,
        params: WindowManager.LayoutParams
    ) {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isDragging = false

        dragTarget.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isDragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (abs(dx) > dp(4) || abs(dy) > dp(4)) {
                        isDragging = true
                    }
                    if (isDragging) {
                        params.x = (initialX + dx).coerceAtLeast(0)
                        params.y = (initialY + dy).coerceAtLeast(dp(24))
                        runCatching { windowManager.updateViewLayout(root, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!isDragging) {
                        toggleCollapsed()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun toggleCollapsed() {
        isCollapsed = !isCollapsed
        statusText?.visibility = if (isCollapsed) View.GONE else View.VISIBLE
        if (isCollapsed) {
            collapseButton?.text = "+"
            renderState(
                RobotStateStore.runStatus.value,
                RobotStateStore.statusDetail.value,
                RobotStateStore.sessionCompletedCount.value
            )
        } else {
            collapseButton?.text = "—"
            controlsRow?.visibility = View.VISIBLE
            renderState(
                RobotStateStore.runStatus.value,
                RobotStateStore.statusDetail.value,
                RobotStateStore.sessionCompletedCount.value
            )
        }
    }

    private fun openAppDashboard() {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        runCatching { context.startActivity(intent) }
    }

    private fun openVoiceCommandModal() {
        val intent = Intent(context, VoiceCommandActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        runCatching { context.startActivity(intent) }
    }

    fun renderState(status: RobotRunStatus, detail: String, count: Int) {
        if (rootView == null) return

        val dotColor = when (status) {
            RobotRunStatus.IDLE -> "#9AA5B8"
            RobotRunStatus.RUNNING -> "#22C55E"
            RobotRunStatus.WAITING_LOADING -> "#F59E0B"
            RobotRunStatus.PAUSED -> "#FF6B2C"
            RobotRunStatus.ERROR -> "#EF4444"
        }
        (statusDot?.background as? GradientDrawable)?.setColor(Color.parseColor(dotColor))

        counterText?.text = "$count ✓"
        statusText?.text = detail

        val isRunning = status == RobotRunStatus.RUNNING || status == RobotRunStatus.WAITING_LOADING
        val isPaused = status == RobotRunStatus.PAUSED

        if (isCollapsed) {
            controlsRow?.visibility = View.VISIBLE
            startButton?.visibility = if (!isRunning) View.VISIBLE else View.GONE
            startButton?.text = "▶"
            pauseButton?.visibility = View.GONE
            stopButton?.visibility = if (isRunning || isPaused) View.VISIBLE else View.GONE
            stopButton?.text = "■"
            micButton?.visibility = View.VISIBLE
            micButton?.text = "🎙"
        } else {
            controlsRow?.visibility = View.VISIBLE
            startButton?.visibility = if (!isRunning) View.VISIBLE else View.GONE
            startButton?.text = if (isPaused) "▶ Reprendre" else "▶ Démarrer"
            pauseButton?.visibility = if (isRunning) View.VISIBLE else View.GONE
            stopButton?.visibility = if (isRunning || isPaused) View.VISIBLE else View.GONE
            stopButton?.text = "■ Stop"
            micButton?.visibility = View.VISIBLE
            micButton?.text = "🎙 Feo"
        }

        if (isRunning && !isCollapsed) {
            quoteBanner?.visibility = View.VISIBLE
            startQuoteRotation(resetToFirst = !wasPausedState && !isQuoteLoopRunning)
        } else {
            quoteBanner?.visibility = View.GONE
            stopQuoteRotation()
        }
        setKeepScreenOn(isRunning)
        wasPausedState = isPaused
    }

    private fun startQuoteRotation(resetToFirst: Boolean) {
        if (isQuoteLoopRunning) return
        isQuoteLoopRunning = true
        if (resetToFirst) {
            quoteIndex = 0
        }
        animateQuoteChange(runningQuotes[quoteIndex])
        mainHandler.removeCallbacks(quoteTicker)
        mainHandler.postDelayed(quoteTicker, QUOTE_ROTATE_INTERVAL_MS)
        startRobotGesturePulse()
    }

    private fun stopQuoteRotation() {
        isQuoteLoopRunning = false
        mainHandler.removeCallbacks(quoteTicker)
        idlePulseAnimator?.cancel()
        idlePulseAnimator = null
    }

    private fun startRobotGesturePulse() {
        val icon = quoteGestureIcon ?: return
        idlePulseAnimator?.cancel()
        idlePulseAnimator = ObjectAnimator.ofFloat(icon, View.ROTATION, -8f, 8f).apply {
            duration = 900L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }
    }

    private fun animateQuoteChange(newQuote: String) {
        val label = quoteText ?: return
        val icon = quoteGestureIcon
        val shift = dp(5).toFloat()

        label.animate().cancel()
        label.animate()
            .alpha(0f)
            .translationY(-shift)
            .setDuration(160L)
            .withEndAction {
                label.text = newQuote
                label.translationY = shift
                label.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(240L)
                    .start()
            }
            .start()

        if (icon != null) {
            AnimatorSet().apply {
                playTogether(
                    ObjectAnimator.ofFloat(icon, View.SCALE_X, 1f, 1.28f, 1f),
                    ObjectAnimator.ofFloat(icon, View.SCALE_Y, 1f, 1.28f, 1f)
                )
                duration = 380L
                interpolator = OvershootInterpolator()
                start()
            }
        }
    }

    fun setVisible(visible: Boolean) {
        if (visible) {
            show()
        } else {
            remove()
        }
    }

    fun getOverlayScreenBounds(): android.graphics.Rect? {
        val view = rootView ?: return null
        if (!view.isAttachedToWindow || view.visibility != View.VISIBLE || view.width <= 0 || view.height <= 0) return null
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        return android.graphics.Rect(loc[0], loc[1], loc[0] + view.width, loc[1] + view.height)
    }

    fun setKeepScreenOn(keepOn: Boolean) {
        val view = rootView ?: return
        val params = layoutParams ?: return
        if (!view.isAttachedToWindow) return
        val hasFlag = (params.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0
        if (keepOn == hasFlag) return
        params.flags = if (keepOn) {
            params.flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        } else {
            params.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON.inv()
        }
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    fun setTemporaryPassthrough(passthrough: Boolean) {
        val view = rootView ?: return
        val params = layoutParams ?: return
        if (!view.isAttachedToWindow) return
        if (passthrough) {
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            view.visibility = View.INVISIBLE
        } else {
            params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            view.visibility = View.VISIBLE
        }
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    fun remove() {
        stopQuoteRotation()
        rootView?.let { view ->
            runCatching { windowManager.removeView(view) }
        }
        rootView = null
        layoutParams = null
    }
}
