package com.example.automation

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

data class NodeSnap(
    val text: String,
    val contentDesc: String,
    val label: String,
    val viewId: String,
    val className: String,
    val isClickable: Boolean,
    val isSelected: Boolean,
    val isEnabled: Boolean,
    val bounds: Rect,
    val node: AccessibilityNodeInfo
) {
    val cx: Int get() = bounds.centerX()
    val cy: Int get() = bounds.centerY()
    val area: Long get() = bounds.width().toLong() * bounds.height().toLong()
}

object TextNorm {
    private val whitespaceRegex = Regex("\\s+")
    private val invisibleRegex = Regex("[\\u200B-\\u200F\\u2060\\uFEFF]")

    fun clean(raw: String): String =
        raw.replace(invisibleRegex, "")
            .replace('’', '\'')
            .replace('‘', '\'')
            .replace('\u02BC', '\'')
            .replace('`', '\'')
            .replace('´', '\'')
            .replace('\u00A0', ' ')
            .replace(whitespaceRegex, " ")
            .trim()

    fun key(raw: String): String =
        clean(raw)
            .lowercase()
            .trim(' ', '+', '✓', '✔', '▾', '▼', '⌄', '›', '>', '»', '•', '.', ',', ':', '!', '·', '—', '–', '-')
            .replace(whitespaceRegex, " ")
            .trim()

    fun foldAccents(raw: String): String =
        key(raw)
            .replace('é', 'e')
            .replace('è', 'e')
            .replace('ê', 'e')
            .replace('ë', 'e')
            .replace('à', 'a')
            .replace('â', 'a')
            .replace('î', 'i')
            .replace('ï', 'i')
            .replace('ô', 'o')
            .replace('û', 'u')
            .replace('ù', 'u')
            .replace('ç', 'c')
}

object ScreenReader {
    private const val MAX_DEPTH = 120
    private const val MAX_NODES = 3000

    fun collect(
        root: AccessibilityNodeInfo?,
        winBounds: Rect,
        includeInvisibleInBounds: Boolean = false
    ): List<NodeSnap> {
        if (root == null) return emptyList()
        val out = ArrayList<NodeSnap>(160)
        walk(root, 0, winBounds, includeInvisibleInBounds, out)
        return out
    }

    fun collectSmart(root: AccessibilityNodeInfo?, winBounds: Rect): List<NodeSnap> {
        val visible = collect(root, winBounds, includeInvisibleInBounds = false)
        // In split-screen, unfocused Chrome often exposes toolbar nodes as visible while WebView DOM
        // nodes are marked isVisibleToUser=false! Check for real page content before trusting `visible`.
        val hasPageContent = visible.any { snap ->
            val l = TextNorm.foldAccents(snap.label)
            l.contains("abonnement sur instagram") ||
                l.contains("like sur instagram") ||
                l.startsWith("commencer") ||
                l.contains("verifier mon") ||
                l.contains("tache suivante") ||
                l.contains("www.instagram") ||
                l == "taches" ||
                l == "portefeuille" ||
                l == "s'abonner" ||
                l == "sabonner" ||
                l == "suivre" ||
                l == "follow" ||
                l.contains("publications") ||
                l.contains("abonnes")
        }
        if (hasPageContent && visible.size >= 24) return visible
        val expanded = collect(root, winBounds, includeInvisibleInBounds = true)
        return if (expanded.size > visible.size) expanded else visible
    }

    private fun walk(
        node: AccessibilityNodeInfo,
        depth: Int,
        winBounds: Rect,
        includeInvisibleInBounds: Boolean,
        out: MutableList<NodeSnap>
    ) {
        if (depth > MAX_DEPTH || out.size >= MAX_NODES) return

        val rect = Rect()
        val text: String
        val desc: String
        val viewId: String
        val className: String
        val isClickable: Boolean
        val isSelected: Boolean
        val isEnabled: Boolean
        val isVisible: Boolean
        val childCount: Int
        try {
            node.getBoundsInScreen(rect)
            text = TextNorm.clean(node.text?.toString().orEmpty())
            desc = TextNorm.clean(node.contentDescription?.toString().orEmpty())
            viewId = node.viewIdResourceName?.trim().orEmpty()
            className = node.className?.toString().orEmpty()
            isClickable = node.isClickable
            isSelected = node.isSelected
            isEnabled = node.isEnabled
            isVisible = node.isVisibleToUser
            childCount = node.childCount
        } catch (_: Exception) {
            return
        }

        val combined = when {
            text.isNotEmpty() && desc.isNotEmpty() && !text.equals(desc, ignoreCase = true) -> "$text $desc"
            text.isNotEmpty() -> text
            else -> desc
        }

        val insideWindow = !rect.isEmpty &&
            rect.width() > 2 &&
            rect.height() > 2 &&
            rect.right > winBounds.left &&
            rect.left < winBounds.right &&
            rect.bottom > winBounds.top &&
            rect.top < winBounds.bottom

        val keep = (isVisible || (includeInvisibleInBounds && insideWindow)) &&
            insideWindow &&
            (combined.isNotEmpty() || (isClickable && rect.width() in 16..520 && rect.height() in 16..380) || viewId.isNotEmpty())

        if (keep) {
            out.add(
                NodeSnap(
                    text = text,
                    contentDesc = desc,
                    label = combined,
                    viewId = viewId,
                    className = className,
                    isClickable = isClickable,
                    isSelected = isSelected,
                    isEnabled = isEnabled,
                    bounds = rect,
                    node = node
                )
            )
        }

        for (i in 0 until childCount) {
            val child = try {
                node.getChild(i)
            } catch (_: Exception) {
                null
            } ?: continue
            walk(child, depth + 1, winBounds, includeInvisibleInBounds, out)
        }
    }

    /** Detects a genuine active top loading ProgressBar (ignores static dividers & finished bars). */
    fun hasActiveTopLoadingBar(
        root: AccessibilityNodeInfo?,
        winBounds: Rect,
        density: Float
    ): Boolean {
        if (root == null) return false
        val maxY = winBounds.top + (winBounds.height() * 0.22f).toInt()
        val maxThick = (16f * density).toInt().coerceAtLeast(18)
        val minWidth = (winBounds.width() * 0.14f).toInt()
        return scanLoadingBar(root, 0, maxY, maxThick, minWidth)
    }

    private fun scanLoadingBar(
        node: AccessibilityNodeInfo,
        depth: Int,
        maxY: Int,
        maxThick: Int,
        minWidth: Int
    ): Boolean {
        if (depth > 30) return false
        val rect = Rect()
        val cls: String
        val vid: String
        val visible: Boolean
        val childCount: Int
        val range: AccessibilityNodeInfo.RangeInfo?
        try {
            node.getBoundsInScreen(rect)
            cls = node.className?.toString().orEmpty().lowercase()
            vid = node.viewIdResourceName?.lowercase().orEmpty()
            visible = node.isVisibleToUser
            childCount = node.childCount
            range = node.rangeInfo
        } catch (_: Exception) {
            return false
        }

        if (visible && !rect.isEmpty && rect.top <= maxY && rect.width() >= minWidth && rect.height() in 1..maxThick) {
            val isIgnoredDecor = vid.contains("divider") || vid.contains("separator") ||
                vid.contains("border") || vid.contains("shadow") || vid.contains("indicator")
            val isProgress = cls.contains("progressbar") || vid.contains("progress_bar") ||
                vid.contains("progressbar") || vid.contains("loading_bar")
            if (isProgress && !isIgnoredDecor) {
                // Only treat a ProgressBar as actively loading when it reports an in-flight range (0.02..0.97)
                // so idle Chrome toolbar progress bars never stall PR.social!
                if (range != null) {
                    val span = (range.max - range.min).coerceAtLeast(1f)
                    val pct = (range.current - range.min) / span
                    if (pct in 0.02f..0.97f) return true
                }
            }
        }

        for (i in 0 until childCount) {
            val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
            if (scanLoadingBar(child, depth + 1, maxY, maxThick, minWidth)) return true
        }
        return false
    }
}
