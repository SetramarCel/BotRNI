package com.example.automation

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

data class ScreenNodeSnapshot(
    val text: String,
    val contentDesc: String,
    val combinedLabel: String,
    val className: String,
    val bounds: Rect,
    val isClickable: Boolean,
    val node: AccessibilityNodeInfo
) {
    val tapX: Int get() = bounds.centerX()
    val tapY: Int get() = bounds.centerY()
}

object AccessibilityNodeFinder {

    private const val MAX_DEPTH = 42
    private const val MAX_NODES = 900

    fun collectVisibleNodes(root: AccessibilityNodeInfo?): List<ScreenNodeSnapshot> {
        if (root == null) return emptyList()
        val result = ArrayList<ScreenNodeSnapshot>(64)
        traverse(root, 0, result)
        return result
    }

    private fun traverse(
        node: AccessibilityNodeInfo,
        depth: Int,
        out: MutableList<ScreenNodeSnapshot>
    ) {
        if (depth > MAX_DEPTH || out.size >= MAX_NODES) return

        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val combined = when {
            text.isNotEmpty() && desc.isNotEmpty() && !text.equals(desc, ignoreCase = true) -> "$text $desc"
            text.isNotEmpty() -> text
            else -> desc
        }

        if (node.isVisibleToUser && !bounds.isEmpty && bounds.width() > 2 && bounds.height() > 2 && combined.isNotEmpty()) {
            out.add(
                ScreenNodeSnapshot(
                    text = text,
                    contentDesc = desc,
                    combinedLabel = combined,
                    className = node.className?.toString().orEmpty(),
                    bounds = bounds,
                    isClickable = node.isClickable,
                    node = node
                )
            )
        }

        val count = node.childCount
        for (i in 0 until count) {
            val child = node.getChild(i) ?: continue
            traverse(child, depth + 1, out)
        }
    }

    fun findNextTaskButton(nodes: List<ScreenNodeSnapshot>): ScreenNodeSnapshot? {
        return nodes.firstOrNull {
            it.combinedLabel.contains("Tâche suivante", ignoreCase = true) ||
                it.combinedLabel.contains("Tache suivante", ignoreCase = true)
        }
    }

    fun findVerifySubscriptionButton(nodes: List<ScreenNodeSnapshot>): ScreenNodeSnapshot? {
        return nodes.firstOrNull {
            it.combinedLabel.contains("Vérifier mon abonnement", ignoreCase = true) ||
                it.combinedLabel.contains("Verifier mon abonnement", ignoreCase = true)
        }
    }

    fun findStartTaskButton(nodes: List<ScreenNodeSnapshot>): ScreenNodeSnapshot? {
        return nodes.firstOrNull { snap ->
            val label = snap.combinedLabel
            (label.contains("Commencer", ignoreCase = true)) &&
                !label.contains("commencée", ignoreCase = true) &&
                !label.contains("commencee", ignoreCase = true)
        }
    }

    fun findInstagramLinkNode(nodes: List<ScreenNodeSnapshot>): ScreenNodeSnapshot? {
        return nodes.firstOrNull { snap ->
            val lower = snap.combinedLabel.lowercase()
            lower.contains("www.instagram") ||
                lower.contains("instagram.com/") ||
                lower.contains("https://instagram")
        }
    }

    fun findCancelTaskButton(nodes: List<ScreenNodeSnapshot>): ScreenNodeSnapshot? {
        return nodes.firstOrNull {
            it.combinedLabel.contains("Annuler la tâche", ignoreCase = true) ||
                it.combinedLabel.contains("Annuler la tache", ignoreCase = true)
        }
    }

    fun isAllSpotsTaken(nodes: List<ScreenNodeSnapshot>): Boolean {
        return nodes.any { snap ->
            val l = snap.combinedLabel
            l.contains("Toutes les places sont prises", ignoreCase = true) ||
                l.contains("dernière place", ignoreCase = true) ||
                l.contains("derniere place", ignoreCase = true)
        }
    }

    fun isTaskModalOpen(nodes: List<ScreenNodeSnapshot>): Boolean {
        return nodes.any { snap ->
            val l = snap.combinedLabel
            l.contains("Commencer", ignoreCase = true) && !l.contains("commencée", ignoreCase = true) ||
                l.contains("Vérifier mon abonnement", ignoreCase = true) ||
                l.contains("Tâche suivante", ignoreCase = true) ||
                l.contains("Toutes les places sont prises", ignoreCase = true) ||
                l.equals("En cours", ignoreCase = true) ||
                l.equals("En vérification", ignoreCase = true) ||
                l.contains("Ouvrez le profil et suivez-le", ignoreCase = true)
        }
    }

    fun findInstagramTaskRow(
        nodes: List<ScreenNodeSnapshot>,
        screenHeight: Int
    ): ScreenNodeSnapshot? {
        if (isTaskModalOpen(nodes)) return null
        val minTop = (screenHeight * 0.27f).toInt()
        val maxBottom = (screenHeight * 0.89f).toInt()
        return nodes.firstOrNull { snap ->
            val label = snap.combinedLabel
            (label.contains("Abonnement sur Instagram", ignoreCase = true) ||
                label.contains("Abonnement sur instagrame", ignoreCase = true)) &&
                snap.bounds.top >= minTop &&
                snap.bounds.bottom <= maxBottom
        }
    }

    fun isOnPrSocialPage(nodes: List<ScreenNodeSnapshot>): Boolean {
        return nodes.any { snap ->
            val l = snap.combinedLabel.lowercase()
            l.contains("pr.social") ||
                l.contains("abonnement sur instagram") ||
                l.contains("mes tâches") ||
                l.contains("vérifier mon abonnement") ||
                l.contains("tâche suivante")
        }
    }

    fun findInstagramFollowButton(
        nodes: List<ScreenNodeSnapshot>,
        screenHeight: Int
    ): ScreenNodeSnapshot? {
        val minTop = (screenHeight * 0.18f).toInt()
        val maxBottom = (screenHeight * 0.88f).toInt()
        return nodes.firstOrNull { snap ->
            val t = snap.text.trim().lowercase()
            val d = snap.contentDesc.trim().lowercase()
            val exactMatch = t == "suivre" || t == "suivre en retour" || t == "follow" || t == "follow back" ||
                d == "suivre" || d == "suivre en retour" || d == "follow" || d == "follow back"
            exactMatch && snap.bounds.top >= minTop && snap.bounds.bottom <= maxBottom
        }
    }

    fun isAlreadyFollowingOnInstagram(
        nodes: List<ScreenNodeSnapshot>,
        screenHeight: Int
    ): Boolean {
        val minTop = (screenHeight * 0.18f).toInt()
        val maxBottom = (screenHeight * 0.88f).toInt()
        return nodes.any { snap ->
            val t = snap.text.trim().lowercase()
            val d = snap.contentDesc.trim().lowercase()
            val matched = t == "suivi(e)" || t == "abonné(e)" || t == "abonne(e)" ||
                t == "demandé(e)" || t == "following" || t == "requested" ||
                d == "suivi(e)" || d == "abonné(e)" || d == "following" || d == "requested"
            matched && snap.bounds.top >= minTop && snap.bounds.bottom <= maxBottom
        }
    }

    fun isInstagramProfileUnavailable(nodes: List<ScreenNodeSnapshot>): Boolean {
        return nodes.any { snap ->
            val l = snap.combinedLabel.lowercase()
            l.contains("utilisateur introuvable") ||
                l.contains("user not found") ||
                l.contains("page n'est malheureusement pas disponible") ||
                l.contains("cette page n'est pas disponible") ||
                l.contains("sorry, this page isn't available") ||
                l.contains("impossible de charger")
        }
    }

    fun findAppChooserInstagram(nodes: List<ScreenNodeSnapshot>): ScreenNodeSnapshot? {
        val hasChooser = nodes.any {
            val l = it.combinedLabel.lowercase()
            l.contains("ouvrir avec") || l.contains("open with") || l.contains("toujours") || l.contains("une seule fois")
        }
        if (!hasChooser) return null
        return nodes.firstOrNull {
            it.combinedLabel.contains("Instagram Lite", ignoreCase = true)
        } ?: nodes.firstOrNull {
            it.combinedLabel.equals("Instagram", ignoreCase = true)
        } ?: nodes.firstOrNull {
            it.combinedLabel.equals("Une seule fois", ignoreCase = true) ||
                it.combinedLabel.equals("Just once", ignoreCase = true)
        }
    }

    fun findChromeInRecents(nodes: List<ScreenNodeSnapshot>): ScreenNodeSnapshot? {
        return nodes.firstOrNull { snap ->
            val l = snap.combinedLabel.lowercase()
            l == "chrome" || l.startsWith("pr.social") || l.contains("google chrome")
        }
    }

    fun safeInstagramLinkTapPoint(snap: ScreenNodeSnapshot, screenWidth: Int): Pair<Int, Int> {
        // Avoid accidentally tapping the copy button on the far right of the www.instagram link card
        val x = if (snap.bounds.width() > screenWidth * 0.55f) {
            snap.bounds.left + (snap.bounds.width() * 0.30f).toInt()
        } else {
            snap.bounds.centerX()
        }
        return x to snap.bounds.centerY()
    }
}
