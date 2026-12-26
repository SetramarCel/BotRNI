package com.example.automation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.random.Random

class GestureExecutor(
    private val service: AccessibilityService,
    private val screenSizeProvider: () -> Pair<Int, Int>,
    private val isMultiWindowProvider: () -> Boolean,
    private val overlayBoundsProvider: () -> Rect?,
    private val setOverlayPassthrough: (Boolean) -> Unit
) {
    private val gestureMutex = Mutex()

    suspend fun tapNode(
        snap: NodeSnap,
        preferNodeClick: Boolean = false,
        allowAutoNodeFirst: Boolean = true,
        overrideX: Int = snap.cx,
        overrideY: Int = snap.cy,
        explicitWindowBounds: Rect? = null
    ): Boolean {
        val ownBounds = explicitWindowBounds ?: runCatching {
            val r = Rect()
            snap.node.window?.getBoundsInScreen(r)
            if (!r.isEmpty && r.width() > 40 && r.height() > 40) r else null
        }.getOrNull()

        if (ownBounds != null) {
            val safe = Rect(ownBounds.left - 4, ownBounds.top - 4, ownBounds.right + 4, ownBounds.bottom + 4)
            if (!safe.contains(overrideX, overrideY)) {
                return clickNodeOrParent(snap.node)
            }
        }

        val tryNodeFirst = preferNodeClick || (allowAutoNodeFirst && isMultiWindowProvider())
        if (tryNodeFirst && clickNodeOrParent(snap.node)) {
            return true
        }

        val tapped = tapPoint(overrideX, overrideY)
        if (tapped) return true
        return clickNodeOrParent(snap.node)
    }

    suspend fun tapPoint(rawX: Int, rawY: Int): Boolean {
        return gestureMutex.withLock {
            val pad = (8f * service.resources.displayMetrics.density).toInt()
            val covered = overlayBoundsProvider()?.let { r ->
                Rect(r.left - pad, r.top - pad, r.right + pad, r.bottom + pad).contains(rawX, rawY)
            } == true
            if (covered) {
                setOverlayPassthrough(true)
                try {
                    delay(120L)
                    val ok = dispatchTap(rawX, rawY)
                    delay(50L)
                    ok
                } finally {
                    setOverlayPassthrough(false)
                }
            } else {
                dispatchTap(rawX, rawY)
            }
        }
    }

    suspend fun swipeVertical(
        winBounds: Rect,
        startYFrac: Float,
        endYFrac: Float,
        durationMs: Long = 240L,
        xFrac: Float = 0.50f
    ): Boolean {
        val x = winBounds.left + winBounds.width() * xFrac
        val startY = (winBounds.top + winBounds.height() * startYFrac)
            .coerceIn(winBounds.top + 16f, winBounds.bottom - 16f)
        val endY = (winBounds.top + winBounds.height() * endYFrac)
            .coerceIn(winBounds.top + 16f, winBounds.bottom - 16f)

        val band = Rect(
            (x - 24f).toInt(),
            minOf(startY, endY).toInt() - 16,
            (x + 24f).toInt(),
            maxOf(startY, endY).toInt() + 16
        )

        return gestureMutex.withLock {
            val covered = overlayBoundsProvider()?.let { Rect.intersects(it, band) } == true
            if (covered) setOverlayPassthrough(true)
            try {
                if (covered) delay(90L)
                val path = Path().apply {
                    moveTo(x, startY)
                    lineTo(x, endY)
                }
                val gesture = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
                    .build()
                dispatch(gesture, durationMs + 1500L)
            } finally {
                if (covered) setOverlayPassthrough(false)
            }
        }
    }

    private fun clickNodeOrParent(node: AccessibilityNodeInfo): Boolean {
        val (_, realH) = screenSizeProvider()
        val maxHeight = (realH * 0.36f).toInt()
        val maxFallback = (realH * 0.14f).toInt()
        val rect = Rect()

        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 10) {
            val ok = runCatching {
                cur.getBoundsInScreen(rect)
                if ((depth == 0 || rect.height() <= maxHeight) && cur.isClickable && cur.isEnabled) {
                    cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                } else {
                    false
                }
            }.getOrDefault(false)
            if (ok) return true
            cur = runCatching { cur.parent }.getOrNull()
            depth++
        }

        cur = node
        depth = 0
        while (cur != null && depth < 4) {
            val ok = runCatching {
                cur.getBoundsInScreen(rect)
                val hasAction = cur.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK }
                if (rect.height() <= maxFallback && cur.isEnabled && hasAction) {
                    cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                } else {
                    false
                }
            }.getOrDefault(false)
            if (ok) return true
            cur = runCatching { cur.parent }.getOrNull()
            depth++
        }
        return false
    }

    private suspend fun dispatchTap(rawX: Int, rawY: Int): Boolean {
        val (realW, realH) = screenSizeProvider()
        val jitter = (2f * service.resources.displayMetrics.density).toInt().coerceAtLeast(1)
        val x = (rawX + Random.nextInt(-jitter, jitter + 1)).coerceIn(8, realW - 8)
        val y = (rawY + Random.nextInt(-jitter, jitter + 1)).coerceIn(8, realH - 8)
        val path = Path().apply {
            moveTo(x.toFloat(), y.toFloat())
            lineTo((x + 1f).coerceAtMost(realW - 1f), (y + 1f).coerceAtMost(realH - 1f))
        }
        val duration = Random.nextLong(42L, 68L)
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, duration))
            .build()
        return dispatch(gesture, 1800L)
    }

    private suspend fun dispatch(gesture: GestureDescription, timeoutMs: Long): Boolean {
        return withTimeoutOrNull(timeoutMs) {
            suspendCoroutine { cont ->
                var resumed = false
                val dispatched = runCatching {
                    service.dispatchGesture(
                        gesture,
                        object : AccessibilityService.GestureResultCallback() {
                            override fun onCompleted(gestureDescription: GestureDescription?) {
                                if (!resumed) { resumed = true; cont.resume(true) }
                            }
                            override fun onCancelled(gestureDescription: GestureDescription?) {
                                if (!resumed) { resumed = true; cont.resume(false) }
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
}
