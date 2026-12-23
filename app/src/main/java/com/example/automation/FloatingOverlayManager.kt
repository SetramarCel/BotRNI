package com.example.automation

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.example.MainActivity
import com.example.ui.VoiceCommandActivity
import kotlin.math.abs

@SuppressLint("SetTextI18n")
class FloatingOverlayManager(
    private val context: Context,
    private val windowManager: WindowManager,
    val target: RobotTarget,
    private val initialYDp: Int,
    private val showMicButton: Boolean = false
) {
    private var rootView: LinearLayout? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var isCollapsed = false

    private var statusDot: View? = null
    private var statusText: TextView? = null
    private var counterText: TextView? = null
    private var controlsRow: LinearLayout? = null
    private var collapseButton: TextView? = null

    private var startButton: TextView? = null
    private var pauseButton: TextView? = null
    private var stopButton: TextView? = null
    private var micButton: TextView? = null

    private val accentHex: String
        get() = when (target) {
            RobotTarget.CHROME -> "#3B82F6"
            RobotTarget.FIREFOX -> "#FF6B2C"
        }

    private val accentSoftBgHex: String
        get() = when (target) {
            RobotTarget.CHROME -> "#2B3B82F6"
            RobotTarget.FIREFOX -> "#2BFF6B2C"
        }

    private val accentBorderHex: String
        get() = when (target) {
            RobotTarget.CHROME -> "#883B82F6"
            RobotTarget.FIREFOX -> "#88FF6B2C"
        }

    private val accentTextHex: String
        get() = when (target) {
            RobotTarget.CHROME -> "#93C5FD"
            RobotTarget.FIREFOX -> "#FDBA74"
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
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E6161B22"))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.parseColor(accentBorderHex))
            }
            elevation = dp(8).toFloat()
        }

        // Header drag bar + dot + robot name + counter + collapse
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
        headerRow.addView(dot, LinearLayout.LayoutParams(dp(9), dp(9)).apply {
            marginEnd = dp(6)
        })

        val title = TextView(context).apply {
            text = target.displayName
            setTextColor(Color.parseColor("#F3F6FC"))
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, dp(6), 0)
        }
        headerRow.addView(title, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        val counter = TextView(context).apply {
            text = "0 ✓"
            setTextColor(Color.parseColor(accentTextHex))
            textSize = 10.5f
            typeface = Typeface.MONOSPACE
            setPadding(dp(6), dp(1), dp(6), dp(1))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(accentSoftBgHex))
                cornerRadius = dp(8).toFloat()
            }
        }
        counterText = counter
        headerRow.addView(counter, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            marginEnd = dp(4)
        })

        val collapse = TextView(context).apply {
            text = "—"
            setTextColor(Color.parseColor("#9AA5B8"))
            textSize = 13f
            gravity = Gravity.CENTER
            minWidth = dp(28)
            minHeight = dp(28)
            setOnClickListener { toggleCollapsed() }
        }
        collapseButton = collapse
        headerRow.addView(collapse)

        container.addView(headerRow)

        val status = TextView(context).apply {
            text = "Prêt"
            setTextColor(Color.parseColor("#9AA5B8"))
            textSize = 10.5f
            maxLines = 1
            maxWidth = dp(210)
            setPadding(0, dp(2), 0, dp(5))
            setOnClickListener { openAppDashboard() }
        }
        statusText = status
        container.addView(status)

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        controlsRow = btnRow

        val btnStart = createActionButton("▶ Start", accentHex, "#FFFFFF").apply {
            setOnClickListener { RobotStateStore.sendCommand(RobotCommand.StartOrResume(target)) }
        }
        startButton = btnStart

        val btnPause = createActionButton("⏸ Pause", "#F59E0B", "#1A1200").apply {
            setOnClickListener { RobotStateStore.sendCommand(RobotCommand.Pause(target)) }
        }
        pauseButton = btnPause

        val btnStop = createActionButton("■", "#EF4444", "#FFFFFF").apply {
            setOnClickListener { RobotStateStore.sendCommand(RobotCommand.Stop(target)) }
        }
        stopButton = btnStop

        btnRow.addView(btnStart, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            dp(34)
        ).apply { marginEnd = dp(5) })

        btnRow.addView(btnPause, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            dp(34)
        ).apply { marginEnd = dp(5) })

        btnRow.addView(btnStop, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            dp(34)
        ).apply {
            if (showMicButton) marginEnd = dp(5)
        })

        if (showMicButton) {
            val btnMic = createActionButton("🎙", "#2563EB", "#FFFFFF").apply {
                setOnClickListener { openVoiceCommandModal() }
            }
            micButton = btnMic
            btnRow.addView(btnMic, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(34)
            ))
        }

        container.addView(btnRow)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(10)
            y = dp(initialYDp)
        }

        attachDragListener(headerRow, container, params)

        rootView = container
        layoutParams = params

        runCatching {
            windowManager.addView(container, params)
        }

        renderState(RobotStateStore.getLaneState(target))
    }

    private fun createActionButton(label: String, bgHex: String, textHex: String): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(Color.parseColor(textHex))
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            isSingleLine = true
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(2), dp(8), dp(2))
            minHeight = dp(34)
            minWidth = dp(34)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dp(10).toFloat()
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
        collapseButton?.text = if (isCollapsed) "+" else "—"
        renderState(RobotStateStore.getLaneState(target))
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

    fun renderState(lane: RobotLaneUiState) {
        if (rootView == null) return

        val dotColor = when (lane.runStatus) {
            RobotRunStatus.IDLE -> "#9AA5B8"
            RobotRunStatus.RUNNING -> "#22C55E"
            RobotRunStatus.WAITING_LOADING -> "#F59E0B"
            RobotRunStatus.PAUSED -> "#FBBF24"
            RobotRunStatus.ERROR -> "#EF4444"
        }
        (statusDot?.background as? GradientDrawable)?.setColor(Color.parseColor(dotColor))

        counterText?.text = "${lane.sessionCompleted} ✓"
        statusText?.text = lane.statusDetail

        val isRunning = lane.runStatus == RobotRunStatus.RUNNING ||
            lane.runStatus == RobotRunStatus.WAITING_LOADING
        val isPaused = lane.runStatus == RobotRunStatus.PAUSED

        controlsRow?.visibility = View.VISIBLE
        if (isCollapsed) {
            startButton?.visibility = if (!isRunning) View.VISIBLE else View.GONE
            startButton?.text = "▶"
            pauseButton?.visibility = if (isRunning) View.VISIBLE else View.GONE
            pauseButton?.text = "⏸"
            stopButton?.visibility = if (isRunning || isPaused) View.VISIBLE else View.GONE
            stopButton?.text = "■"
            micButton?.visibility = View.GONE
        } else {
            startButton?.visibility = if (!isRunning) View.VISIBLE else View.GONE
            startButton?.text = if (isPaused) "▶ Reprendre" else "▶ Start"
            pauseButton?.visibility = if (isRunning) View.VISIBLE else View.GONE
            pauseButton?.text = "⏸ Pause"
            stopButton?.visibility = if (isRunning || isPaused) View.VISIBLE else View.GONE
            stopButton?.text = "■"
            micButton?.visibility = View.VISIBLE
        }
    }

    fun setVisible(visible: Boolean) {
        if (visible) show() else remove()
    }

    fun getOverlayScreenBounds(): Rect? {
        val view = rootView ?: return null
        if (!view.isAttachedToWindow || view.visibility != View.VISIBLE || view.width <= 0 || view.height <= 0) {
            return null
        }
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        return Rect(loc[0], loc[1], loc[0] + view.width, loc[1] + view.height)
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
        rootView?.let { view ->
            runCatching { windowManager.removeView(view) }
        }
        rootView = null
        layoutParams = null
    }
}
