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

    private val usernameRegex = Regex("@([A-Za-z0-9._]{2,35})")

    fun extractModalTargetUsername(
        nodes: List<ScreenNodeSnapshot>,
        screenHeight: Int
    ): String? {
        // Only inspect nodes inside the open modal (between "En cours" / "Ouvrez le profil" and "RÉCOMPENSE" / "COMPTE")
        val recompenseTop = nodes.firstOrNull { snap ->
            val l = snap.combinedLabel.uppercase()
            l == "COMPTE" || l.startsWith("COMPTE ") || l.contains("RÉCOMPENSE") || l.contains("RECOMPENSE")
        }?.bounds?.top

        val enCoursNode = nodes.firstOrNull { snap ->
            val l = snap.combinedLabel.trim()
            l.equals("En cours", ignoreCase = true) ||
                l.startsWith("En cours ", ignoreCase = true) ||
                l.contains("En cours @", ignoreCase = true)
        }

        val modalAnchorTop = enCoursNode?.let { (it.bounds.top - (screenHeight * 0.04f).toInt()).coerceAtLeast(0) }
            ?: recompenseTop?.let { (it - (screenHeight * 0.16f).toInt()).coerceAtLeast(0) }
            ?: return null

        val modalMaxBottom = recompenseTop ?: (modalAnchorTop + (screenHeight * 0.18f).toInt())

        // Prefer the @username closest above RÉCOMPENSE/COMPTE (or aligned with "En cours"), never background handles above modal
        val candidates = nodes
            .filter { snap ->
                snap.bounds.top >= modalAnchorTop && snap.bounds.top < modalMaxBottom
            }
            .sortedByDescending { it.bounds.top }

        for (snap in candidates) {
            val label = snap.combinedLabel.trim()
            if (label.contains("COMPTE", ignoreCase = true)) continue
            val match = usernameRegex.find(label) ?: continue
            val endIndex = match.range.last + 1
            val tail = if (endIndex < label.length) label.substring(endIndex) else ""
            if (tail.startsWith("...") || tail.startsWith("…")) continue
            val username = match.groupValues[1].trimEnd('.').lowercase()
            if (username.length >= 2) {
                return username
            }
        }
        return null
    }

    fun isExpectedProfileVisible(
        nodes: List<ScreenNodeSnapshot>,
        expectedUsername: String,
        screenHeight: Int
    ): Boolean {
        val needle = expectedUsername.trim().removePrefix("@").lowercase()
        if (needle.isEmpty()) return false
        val maxProfileHeaderBottom = (screenHeight * 0.54f).toInt()
        val topBarBottom = (screenHeight * 0.18f).toInt()

        return nodes.any { snap ->
            if (snap.bounds.top > maxProfileHeaderBottom) return@any false
            val l = snap.combinedLabel.trim().lowercase()
            val exactOrMention = l == needle || l == "@$needle" || l.contains(needle)
            val ellipsizedTopHeader = needle.length >= 12 &&
                snap.bounds.top <= topBarBottom &&
                l.startsWith(needle.take(10)) &&
                (l.endsWith("...") || l.endsWith("…"))
            exactOrMention || ellipsizedTopHeader
        }
    }

    private fun findSuggestionsBoundaryTop(
        nodes: List<ScreenNodeSnapshot>,
        screenHeight: Int
    ): Int {
        val minY = (screenHeight * 0.30f).toInt()
        return nodes
            .filter { it.bounds.top >= minY }
            .firstOrNull { snap ->
                val l = snap.combinedLabel.lowercase()
                l.contains("suggestions pour vous") ||
                    l.contains("suggested for you") ||
                    l.contains("découvrir des personnes") ||
                    l.contains("discover people") ||
                    l.contains("membres similaires") ||
                    l == "suggestions"
            }?.bounds?.top ?: (screenHeight * 0.68f).toInt()
    }

    private fun findProfileMessageButton(
        nodes: List<ScreenNodeSnapshot>,
        screenHeight: Int
    ): ScreenNodeSnapshot? {
        val minTop = (screenHeight * 0.20f).toInt()
        val maxBottom = (screenHeight * 0.68f).toInt()
        return nodes.firstOrNull { snap ->
            val t = snap.text.trim().lowercase()
            val d = snap.contentDesc.trim().lowercase()
            val isMsg = t == "message" || d == "message" ||
                t == "contacter" || d == "contacter"
            isMsg && snap.bounds.top >= minTop && snap.bounds.bottom <= maxBottom
        }
    }

    fun findInstagramFollowButton(
        nodes: List<ScreenNodeSnapshot>,
        screenWidth: Int,
        screenHeight: Int
    ): ScreenNodeSnapshot? {
        val minTop = (screenHeight * 0.20f).toInt()
        val suggestionTop = findSuggestionsBoundaryTop(nodes, screenHeight)
        val maxBottom = minOf((screenHeight * 0.68f).toInt(), suggestionTop)
        val messageBtn = findProfileMessageButton(nodes, screenHeight)

        return nodes
            .filter { snap ->
                val t = snap.text.trim().lowercase()
                val d = snap.contentDesc.trim().lowercase()
                val exactText = t == "suivre" || t == "suivre en retour" || t == "follow" || t == "follow back"
                val exactDesc = d == "suivre" || d == "suivre en retour" || d == "follow" || d == "follow back" ||
                    (d.startsWith("suivre ") && !d.contains("suivez") && !d.contains("par "))
                if (!(exactText || exactDesc)) return@filter false
                if (snap.bounds.top < minTop || snap.bounds.bottom > maxBottom) return@filter false
                if (snap.bounds.width() <= 20 || snap.bounds.height() <= 16) return@filter false

                if (messageBtn != null) {
                    val sameRow = kotlin.math.abs(snap.bounds.centerY() - messageBtn.bounds.centerY()) <= (screenHeight * 0.08f)
                    val leftOfMessage = snap.bounds.centerX() < messageBtn.bounds.centerX()
                    sameRow && leftOfMessage
                } else {
                    // Main profile button without Message sits on left/center or spans wide; never a small right-side suggestion button
                    snap.bounds.centerX() <= (screenWidth * 0.65f) || snap.bounds.width() >= (screenWidth * 0.35f)
                }
            }
            .minByOrNull { it.bounds.top }
    }

    fun isAlreadyFollowingOnInstagram(
        nodes: List<ScreenNodeSnapshot>,
        screenWidth: Int,
        screenHeight: Int
    ): Boolean {
        val minTop = (screenHeight * 0.20f).toInt()
        val suggestionTop = findSuggestionsBoundaryTop(nodes, screenHeight)
        val maxBottom = minOf((screenHeight * 0.68f).toInt(), suggestionTop)
        val messageBtn = findProfileMessageButton(nodes, screenHeight)

        return nodes.any { snap ->
            val t = snap.text.trim().lowercase()
            val d = snap.contentDesc.trim().lowercase()
            val matched = t == "suivi(e)" || t == "abonné(e)" || t == "abonne(e)" ||
                t == "demandé(e)" || t == "following" || t == "requested" ||
                d == "suivi(e)" || d == "abonné(e)" || d == "abonne(e)" ||
                d == "demandé(e)" || d == "following" || d == "requested"
            if (!matched) return@any false
            if (snap.bounds.top < minTop || snap.bounds.bottom > maxBottom) return@any false

            if (messageBtn != null) {
                val sameRow = kotlin.math.abs(snap.bounds.centerY() - messageBtn.bounds.centerY()) <= (screenHeight * 0.08f)
                val leftOfMessage = snap.bounds.centerX() < messageBtn.bounds.centerX()
                sameRow && leftOfMessage
            } else {
                snap.bounds.centerX() <= (screenWidth * 0.65f) || snap.bounds.width() >= (screenWidth * 0.35f)
            }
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

    fun findNodeBySpokenText(
        nodes: List<ScreenNodeSnapshot>,
        spokenQuery: String
    ): ScreenNodeSnapshot? {
        val normQuery = VoiceCommandParser.normalize(spokenQuery)
        if (normQuery.isEmpty()) return null

        val exact = nodes.firstOrNull { VoiceCommandParser.normalize(it.combinedLabel) == normQuery }
        if (exact != null) return exact

        val starts = nodes.firstOrNull { VoiceCommandParser.normalize(it.combinedLabel).startsWith(normQuery) }
        if (starts != null) return starts

        val contains = nodes.firstOrNull { VoiceCommandParser.normalize(it.combinedLabel).contains(normQuery) }
        if (contains != null) return contains

        // Word-level fallback (all words in query appear in node label)
        val tokens = normQuery.split(" ").filter { it.length >= 2 }
        if (tokens.isNotEmpty()) {
            return nodes.firstOrNull { snap ->
                val normLabel = VoiceCommandParser.normalize(snap.combinedLabel)
                tokens.all { token -> normLabel.contains(token) }
            }
        }
        return null
    }
}
