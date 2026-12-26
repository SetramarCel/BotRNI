package com.example.automation

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.example.data.BotRunStatus
import com.example.data.BotRuntimeState
import com.example.data.BotTarget
import kotlin.math.abs

/**
 * Manages TWO separate, independently draggable floating overlays:
 * one dedicated to Chrome and one dedicated to Via Browser.
 */
class FloatingOverlay(
    private val context: Context,
    private val wm: WindowManager
) {
    private val chromeBubble = SingleBotOverlay(context, wm, BotTarget.CHROME, "#3B82F6", initialYDp = 96)
    private val viaBubble = SingleBotOverlay(context, wm, BotTarget.VIA, "#14B8A6", initialYDp = 340)

    fun setKeepScreenAwake(enabled: Boolean) {
        // Only apply KEEP_SCREEN_ON on one window to avoid duplicate flags
        chromeBubble.setKeepScreenAwake(enabled)
        viaBubble.setKeepScreenAwake(false)
    }

    fun setVisible(visible: Boolean) {
        chromeBubble.setVisible(visible)
        viaBubble.setVisible(visible)
    }

    fun setTemporaryPassthrough(enabled: Boolean) {
        chromeBubble.setTemporaryPassthrough(enabled)
        viaBubble.setTemporaryPassthrough(enabled)
    }

    fun getAllScreenBounds(): List<Rect> = listOfNotNull(
        chromeBubble.getScreenBounds(),
        viaBubble.getScreenBounds()
    )

    fun updateState(chrome: BotRuntimeState, via: BotRuntimeState) {
        chromeBubble.updateState(chrome)
        viaBubble.updateState(via)
    }

    fun remove() {
        chromeBubble.remove()
        viaBubble.remove()
    }
}

@SuppressLint("SetTextI18n")
private class SingleBotOverlay(
    private val context: Context,
    private val wm: WindowManager,
    private val target: BotTarget,
    private val accentHex: String,
    initialYDp: Int
) {
    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density).toInt()

    private var rootView: LinearLayout? = null
    private var controlsRow: LinearLayout? = null
    private var statusDot: View? = null
    private var countLabel: TextView? = null
    private var playPauseBtn: TextView? = null
    private var toggleBtn: TextView? = null

    private var isAdded = false
    private var isExpanded = true
    private var keepAwake = false

    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.END
        x = dp(8)
        y = dp(initialYDp)
    }

    fun setKeepScreenAwake(enabled: Boolean) {
        if (keepAwake == enabled) return
        keepAwake = enabled
        updateFlags(passthrough = false)
    }

    fun setVisible(visible: Boolean) {
        if (visible && !isAdded) {
            buildAndAttach()
        } else if (!visible && isAdded) {
            remove()
        }
    }

    fun setTemporaryPassthrough(enabled: Boolean) {
        if (!isAdded) return
        updateFlags(passthrough = enabled)
        rootView?.alpha = if (enabled) 0.22f else 1.0f
    }

    fun getScreenBounds(): Rect? {
        val v = rootView ?: return null
        if (!isAdded || v.visibility != View.VISIBLE) return null
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        return Rect(loc[0], loc[1], loc[0] + v.width, loc[1] + v.height)
    }

    fun updateState(state: BotRuntimeState) {
        statusDot?.background = dotDrawable(statusColor(state.status))
        countLabel?.text = "${state.tasksCompleted}"
        playPauseBtn?.text = if (state.isRunning && !state.isPaused) "⏸" else "▶"
    }

    fun remove() {
        val v = rootView ?: return
        runCatching { wm.removeView(v) }
        rootView = null
        isAdded = false
    }

    private fun updateFlags(passthrough: Boolean) {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        if (keepAwake) flags = flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (passthrough) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        params.flags = flags
        if (isAdded) {
            rootView?.let { runCatching { wm.updateViewLayout(it, params) } }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildAndAttach() {
        val accent = Color.parseColor(accentHex)
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E60F172A"))
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), accent)
            }
        }

        // Draggable header pill: [dot] Chrome [count] [–/+]
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val dot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { rightMargin = dp(5) }
            background = dotDrawable(Color.GRAY)
        }
        val title = TextView(context).apply {
            text = target.shortLabel
            setTextColor(accent)
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, 0, dp(5), 0)
        }
        val count = TextView(context).apply {
            text = "0"
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 10f
            setPadding(0, 0, dp(4), 0)
        }
        val toggle = TextView(context).apply {
            text = "–"
            setTextColor(Color.parseColor("#FDBA74"))
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minWidth = dp(24)
            minHeight = dp(24)
            setOnClickListener {
                isExpanded = !isExpanded
                controlsRow?.visibility = if (isExpanded) View.VISIBLE else View.GONE
                text = if (isExpanded) "–" else "+"
            }
        }
        header.addView(dot)
        header.addView(title)
        header.addView(count)
        header.addView(toggle)
        container.addView(header)

        // Independent action buttons row: [▶/⏸] [■]
        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(5), 0, 0)
        }
        val playPause = TextView(context).apply {
            text = "▶"
            setTextColor(Color.WHITE)
            textSize = 12f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(28)).apply { rightMargin = dp(5) }
            background = GradientDrawable().apply {
                setColor(accent)
                cornerRadius = dp(8).toFloat()
            }
            setOnClickListener {
                val s = if (target == BotTarget.CHROME) {
                    AsabyrnimadaState.chromeState.value
                } else {
                    AsabyrnimadaState.viaState.value
                }
                if (s.isRunning && !s.isPaused) {
                    AsabyrnimadaState.sendCommand(AsabyrnimadaState.BotCommand.Pause(target))
                } else {
                    AsabyrnimadaState.sendCommand(AsabyrnimadaState.BotCommand.Start(target))
                }
            }
        }
        val stop = TextView(context).apply {
            text = "■"
            setTextColor(Color.parseColor("#FCA5A5"))
            textSize = 11f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(28))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#334155"))
                cornerRadius = dp(8).toFloat()
            }
            setOnClickListener {
                AsabyrnimadaState.sendCommand(AsabyrnimadaState.BotCommand.Stop(target))
            }
        }
        actions.addView(playPause)
        actions.addView(stop)
        container.addView(actions)

        // Smooth drag anywhere on the header pill
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        header.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = params.x
                    startY = params.y
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (abs(dx) > 6 || abs(dy) > 6) dragging = true
                    if (dragging) {
                        params.x = (startX - dx).coerceAtLeast(dp(4))
                        params.y = (startY + dy).coerceAtLeast(dp(24))
                        runCatching { wm.updateViewLayout(container, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> dragging
                else -> false
            }
        }

        statusDot = dot
        countLabel = count
        playPauseBtn = playPause
        toggleBtn = toggle
        controlsRow = actions
        rootView = container

        updateFlags(passthrough = false)
        val ok = runCatching {
            wm.addView(container, params)
            true
        }.getOrDefault(false)
        isAdded = ok
        if (ok) {
            updateState(
                if (target == BotTarget.CHROME) AsabyrnimadaState.chromeState.value
                else AsabyrnimadaState.viaState.value
            )
        }
    }

    private fun statusColor(status: BotRunStatus): Int = when (status) {
        BotRunStatus.RUNNING -> Color.parseColor("#22C55E")
        BotRunStatus.WAITING_LOADING, BotRunStatus.WAITING_VERIFY -> Color.parseColor("#F59E0B")
        BotRunStatus.PROTECTION_PAUSE -> Color.parseColor("#EF4444")
        BotRunStatus.PAUSED -> Color.parseColor("#38BDF8")
        else -> Color.parseColor("#64748B")
    }

    private fun dotDrawable(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }
}
