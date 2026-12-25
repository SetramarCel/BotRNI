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
    private val windowManager: WindowManager
) {
    private class BotRowRefs(
        val rowContainer: LinearLayout,
        val dot: View,
        val counter: TextView,
        val status: TextView,
        val playPauseBtn: TextView,
        val stopBtn: TextView,
        val accentHex: String
    )

    private var rootView: LinearLayout? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var isCollapsed = false

    private var collapseButton: TextView? = null
    private var headerCountersText: TextView? = null
    private var micButton: TextView? = null
    private var chromeRow: BotRowRefs? = null
    private var viaRow: BotRowRefs? = null
    private var allRow: LinearLayout? = null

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
            setPadding(dp(9), dp(6), dp(9), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EC131820"))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.parseColor("#66FF6B2C"))
            }
            elevation = dp(8).toFloat()
        }

        // Single Header: Drag + Title + Counters (when collapsed) + Mic + Collapse
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val title = TextView(context).apply {
            text = "PR.social"
            setTextColor(Color.parseColor("#F3F6FC"))
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            isSingleLine = true
            setPadding(dp(2), 0, dp(6), 0)
            setOnClickListener { openAppDashboard() }
        }
        headerRow.addView(title)

        val compactCounters = TextView(context).apply {
            text = "0•0"
            setTextColor(Color.parseColor("#FDBA74"))
            textSize = 10.5f
            typeface = Typeface.MONOSPACE
            visibility = View.GONE
            setPadding(dp(5), dp(1), dp(5), dp(1))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#2BFF6B2C"))
                cornerRadius = dp(8).toFloat()
            }
        }
        headerCountersText = compactCounters
        headerRow.addView(compactCounters, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(4) })

        val spacer = View(context)
        headerRow.addView(spacer, LinearLayout.LayoutParams(0, dp(1), 1f))

        val btnMic = createSmallButton("🎙", "#EA580C", "#FFFFFF", minW = 30, minH = 26).apply {
            setOnClickListener { openVoiceCommandModal() }
        }
        micButton = btnMic
        headerRow.addView(btnMic, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            dp(26)
        ).apply { marginEnd = dp(4) })

        val collapse = TextView(context).apply {
            text = "—"
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 13f
            gravity = Gravity.CENTER
            minWidth = dp(28)
            minHeight = dp(26)
            setOnClickListener { toggleCollapsed() }
        }
        collapseButton = collapse
        headerRow.addView(collapse)

        container.addView(headerRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        // Row 1: Chrome (+ App IG)
        val cRow = buildBotRow(
            target = BotTarget.CHROME,
            label = "Chrome",
            accentHex = "#3B82F6",
            softBgHex = "#243B82F6"
        )
        chromeRow = cRow
        container.addView(cRow.rowContainer, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(5) })

        // Row 2: Via (IG Web)
        val vRow = buildBotRow(
            target = BotTarget.VIA,
            label = "Via",
            accentHex = "#10B981",
            softBgHex = "#2410B981"
        )
        viaRow = vRow
        container.addView(vRow.rowContainer, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(4) })

        // Quick row for starting or stopping both together
        val quickRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val btnAllStart = createSmallButton("▶ Les 2", "#FF6B2C", "#FFFFFF", minW = 58, minH = 26).apply {
            setOnClickListener { RobotStateStore.sendCommand(RobotCommand.StartAll) }
        }
        val btnAllStop = createSmallButton("■ Stop tout", "#374151", "#F8FAFC", minW = 68, minH = 26).apply {
            setOnClickListener { RobotStateStore.sendCommand(RobotCommand.StopAll) }
        }
        quickRow.addView(btnAllStart, LinearLayout.LayoutParams(0, dp(26), 1f).apply { marginEnd = dp(4) })
        quickRow.addView(btnAllStop, LinearLayout.LayoutParams(0, dp(26), 1f))
        allRow = quickRow
        container.addView(quickRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(5) })

        val params = WindowManager.LayoutParams(
            dp(236),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(8)
            y = dp(64)
        }

        attachDragListener(headerRow, container, params)

        rootView = container
        layoutParams = params

        runCatching {
            windowManager.addView(container, params)
        }

        renderBoth(
            chrome = RobotStateStore.chromeState.value,
            via = RobotStateStore.viaState.value
        )
    }

    private fun buildBotRow(
        target: BotTarget,
        label: String,
        accentHex: String,
        softBgHex: String
    ): BotRowRefs {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(4), dp(6), dp(4))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1AFFFFFF"))
                cornerRadius = dp(10).toFloat()
            }
        }

        val dot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#9AA5B8"))
            }
        }
        row.addView(dot, LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(5) })

        val infoCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setOnClickListener { openAppDashboard() }
        }
        val topInfo = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val nameTv = TextView(context).apply {
            text = label
            setTextColor(Color.parseColor("#F3F6FC"))
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            isSingleLine = true
            setPadding(0, 0, dp(4), 0)
        }
        val counterTv = TextView(context).apply {
            text = "0✓"
            setTextColor(Color.parseColor(accentHex))
            textSize = 10f
            typeface = Typeface.MONOSPACE
            isSingleLine = true
            setPadding(dp(4), 0, dp(4), 0)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(softBgHex))
                cornerRadius = dp(6).toFloat()
            }
        }
        topInfo.addView(nameTv)
        topInfo.addView(counterTv)

        val statusTv = TextView(context).apply {
            text = "Prêt"
            setTextColor(Color.parseColor("#9AA5B8"))
            textSize = 9.5f
            isSingleLine = true
            maxLines = 1
        }
        infoCol.addView(topInfo)
        infoCol.addView(statusTv)
        row.addView(infoCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(4)
        })

        val playPauseBtn = createSmallButton("▶", accentHex, "#FFFFFF", minW = 32, minH = 28).apply {
            setOnClickListener {
                val cur = RobotStateStore.stateOf(target).runStatus
                val isRunning = cur == RobotRunStatus.RUNNING || cur == RobotRunStatus.WAITING_LOADING
                RobotStateStore.sendCommand(
                    if (isRunning) RobotCommand.Pause(target) else RobotCommand.StartOrResume(target)
                )
            }
        }
        val stopBtn = createSmallButton("■", "#EF4444", "#FFFFFF", minW = 28, minH = 28).apply {
            setOnClickListener { RobotStateStore.sendCommand(RobotCommand.Stop(target)) }
        }

        row.addView(playPauseBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            dp(28)
        ).apply { marginEnd = dp(4) })

        row.addView(stopBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            dp(28)
        ))

        return BotRowRefs(
            rowContainer = row,
            dot = dot,
            counter = counterTv,
            status = statusTv,
            playPauseBtn = playPauseBtn,
            stopBtn = stopBtn,
            accentHex = accentHex
        )
    }

    private fun createSmallButton(
        label: String,
        bgHex: String,
        textHex: String,
        minW: Int,
        minH: Int
    ): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(Color.parseColor(textHex))
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            isSingleLine = true
            gravity = Gravity.CENTER
            setPadding(dp(7), 0, dp(7), 0)
            minWidth = dp(minW)
            minHeight = dp(minH)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dp(8).toFloat()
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
        val vis = if (isCollapsed) View.GONE else View.VISIBLE
        chromeRow?.rowContainer?.visibility = vis
        viaRow?.rowContainer?.visibility = vis
        allRow?.visibility = vis
        headerCountersText?.visibility = if (isCollapsed) View.VISIBLE else View.GONE
        collapseButton?.text = if (isCollapsed) "+" else "—"
        layoutParams?.let { params ->
            params.width = if (isCollapsed) WindowManager.LayoutParams.WRAP_CONTENT else dp(236)
            rootView?.let { runCatching { windowManager.updateViewLayout(it, params) } }
        }
        renderBoth(
            chrome = RobotStateStore.chromeState.value,
            via = RobotStateStore.viaState.value
        )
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

    fun renderBoth(chrome: BotRuntimeState, via: BotRuntimeState) {
        if (rootView == null) return
        headerCountersText?.text = "C:${chrome.sessionCompleted} V:${via.sessionCompleted}"
        chromeRow?.let { renderBotRow(it, chrome) }
        viaRow?.let { renderBotRow(it, via) }
    }

    private fun renderBotRow(refs: BotRowRefs, state: BotRuntimeState) {
        val dotColor = when (state.runStatus) {
            RobotRunStatus.IDLE -> "#9AA5B8"
            RobotRunStatus.RUNNING -> "#22C55E"
            RobotRunStatus.WAITING_LOADING -> "#F59E0B"
            RobotRunStatus.PAUSED -> "#FBBF24"
            RobotRunStatus.ERROR -> "#EF4444"
        }
        (refs.dot.background as? GradientDrawable)?.setColor(Color.parseColor(dotColor))
        refs.counter.text = "${state.sessionCompleted}✓"
        refs.status.text = state.statusDetail

        val isRunning = state.runStatus == RobotRunStatus.RUNNING || state.runStatus == RobotRunStatus.WAITING_LOADING
        val isPaused = state.runStatus == RobotRunStatus.PAUSED
        refs.playPauseBtn.text = if (isRunning) "⏸" else "▶"
        (refs.playPauseBtn.background as? GradientDrawable)?.setColor(
            Color.parseColor(if (isRunning) "#F59E0B" else refs.accentHex)
        )
        refs.playPauseBtn.setTextColor(Color.parseColor(if (isRunning) "#1A1200" else "#FFFFFF"))
        refs.stopBtn.visibility = if (isRunning || isPaused) View.VISIBLE else View.GONE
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
        chromeRow = null
        viaRow = null
    }
}
