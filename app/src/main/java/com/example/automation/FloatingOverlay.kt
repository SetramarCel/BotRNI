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

@SuppressLint("SetTextI18n")
class FloatingOverlay(
    private val context: Context,
    private val wm: WindowManager
) {
    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density).toInt()

    private var rootView: LinearLayout? = null
    private var expandedPanel: LinearLayout? = null
    private var collapseBtn: TextView? = null
    private var chromeDot: View? = null
    private var viaDot: View? = null
    private var chromeDetail: TextView? = null
    private var viaDetail: TextView? = null
    private var chromePlayPause: TextView? = null
    private var viaPlayPause: TextView? = null

    private var isAdded = false
    private var isExpanded = true
    private var keepAwake = true
    private var visibleRequested = false

    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.END
        x = dp(10)
        y = dp(90)
    }

    fun setKeepScreenAwake(enabled: Boolean) {
        if (keepAwake == enabled) return
        keepAwake = enabled
        updateFlags(passthrough = false)
    }

    fun setVisible(visible: Boolean) {
        visibleRequested = visible
        if (visible && !isAdded) {
            buildAndAttach()
        } else if (!visible && isAdded) {
            remove()
        }
    }

    fun setTemporaryPassthrough(enabled: Boolean) {
        if (!isAdded) return
        updateFlags(passthrough = enabled)
        rootView?.alpha = if (enabled) 0.25f else 1.0f
    }

    fun getScreenBounds(): Rect? {
        val v = rootView ?: return null
        if (!isAdded || v.visibility != View.VISIBLE) return null
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        return Rect(loc[0], loc[1], loc[0] + v.width, loc[1] + v.height)
    }

    fun updateState(chrome: BotRuntimeState, via: BotRuntimeState) {
        chromeDot?.background = dotDrawable(statusColor(chrome.status))
        viaDot?.background = dotDrawable(statusColor(via.status))
        chromeDetail?.text = "${chrome.status.label} · ${chrome.tasksCompleted}"
        viaDetail?.text = "${via.status.label} · ${via.tasksCompleted}"
        chromePlayPause?.text = if (chrome.isRunning && !chrome.isPaused) "⏸" else "▶"
        viaPlayPause?.text = if (via.isRunning && !via.isPaused) "⏸" else "▶"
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
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EE0F172A"))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.parseColor("#55F97316"))
            }
        }

        // Header bar (draggable)
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(context).apply {
            text = "Asabyrnimada"
            setTextColor(Color.WHITE)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, dp(8), 0)
        }
        val cDot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { rightMargin = dp(4) }
            background = dotDrawable(Color.GRAY)
        }
        val vDot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { rightMargin = dp(6) }
            background = dotDrawable(Color.GRAY)
        }
        val toggle = TextView(context).apply {
            text = "–"
            setTextColor(Color.parseColor("#FDBA74"))
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minWidth = dp(28)
            minHeight = dp(28)
            setOnClickListener {
                isExpanded = !isExpanded
                expandedPanel?.visibility = if (isExpanded) View.VISIBLE else View.GONE
                text = if (isExpanded) "–" else "+"
            }
        }
        header.addView(title)
        header.addView(cDot)
        header.addView(vDot)
        header.addView(toggle)
        container.addView(header)

        // Expandable controls for BOTH bots independently
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, 0)
        }

        val (chromeRow, cDetail, cBtn) = buildBotRow(BotTarget.CHROME, "#3B82F6")
        val (viaRow, vDetail, vBtn) = buildBotRow(BotTarget.VIA, "#14B8A6")
        panel.addView(chromeRow)
        panel.addView(viaRow)
        container.addView(panel)

        // Dragging on header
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

        chromeDot = cDot
        viaDot = vDot
        chromeDetail = cDetail
        viaDetail = vDetail
        chromePlayPause = cBtn
        viaPlayPause = vBtn
        expandedPanel = panel
        collapseBtn = toggle
        rootView = container

        updateFlags(passthrough = false)
        val ok = runCatching {
            wm.addView(container, params)
            true
        }.getOrDefault(false)
        isAdded = ok
        if (ok) {
            updateState(AsabyrnimadaState.chromeState.value, AsabyrnimadaState.viaState.value)
        }
    }

    private fun buildBotRow(target: BotTarget, accentHex: String): Triple<LinearLayout, TextView, TextView> {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E293B"))
                cornerRadius = dp(10).toFloat()
            }
        }
        val tag = TextView(context).apply {
            text = target.shortLabel
            setTextColor(Color.parseColor(accentHex))
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            minWidth = dp(46)
        }
        val status = TextView(context).apply {
            text = "Arrêté"
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 10f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(dp(84), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val playPause = TextView(context).apply {
            text = "▶"
            setTextColor(Color.WHITE)
            textSize = 12f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(28)).apply { leftMargin = dp(4) }
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F97316"))
                cornerRadius = dp(8).toFloat()
            }
            setOnClickListener {
                val s = if (target == BotTarget.CHROME) AsabyrnimadaState.chromeState.value else AsabyrnimadaState.viaState.value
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
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { leftMargin = dp(4) }
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#334155"))
                cornerRadius = dp(8).toFloat()
            }
            setOnClickListener {
                AsabyrnimadaState.sendCommand(AsabyrnimadaState.BotCommand.Stop(target))
            }
        }
        row.addView(tag)
        row.addView(status)
        row.addView(playPause)
        row.addView(stop)
        return Triple(row, status, playPause)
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
