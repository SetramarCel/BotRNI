package com.example.automation

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

data class ScreenNodeSnapshot(
    val text: String,
    val contentDesc: String,
    val combinedLabel: String,
    val className: String,
    val viewId: String,
    val isSelected: Boolean,
    val bounds: Rect,
    val isClickable: Boolean,
    val node: AccessibilityNodeInfo
) {
    val tapX: Int get() = bounds.centerX()
    val tapY: Int get() = bounds.centerY()
}

enum class InstagramTaskKind {
    FOLLOW,
    LIKE
}

data class AccountProtectionPauseInfo(
    val remainingSeconds: Long?
)

object AccessibilityNodeFinder {

    private const val MAX_DEPTH = 120
    private const val MAX_NODES = 3000

    private val whitespaceRegex = Regex("\\s+")

    private fun norm(s: String): String =
        s.replace('’', '\'')
            .replace('‘', '\'')
            .replace('\u00A0', ' ')
            .replace(whitespaceRegex, " ")
            .trim()

    fun collectVisibleNodes(
        root: AccessibilityNodeInfo?,
        allowScreenBoundsFallback: Boolean = false,
        screenWidth: Int = 1080,
        screenHeight: Int = 2400
    ): List<ScreenNodeSnapshot> {
        if (root == null) return emptyList()
        val result = ArrayList<ScreenNodeSnapshot>(128)
        traverse(root, 0, result, allowScreenBoundsFallback, screenWidth, screenHeight)
        return result
    }

    private fun traverse(
        node: AccessibilityNodeInfo,
        depth: Int,
        out: MutableList<ScreenNodeSnapshot>,
        allowScreenBoundsFallback: Boolean,
        screenWidth: Int,
        screenHeight: Int
    ) {
        if (depth > MAX_DEPTH || out.size >= MAX_NODES) return

        val bounds = Rect()
        val text: String
        val desc: String
        val viewId: String
        val className: String
        val isSelected: Boolean
        val isClickable: Boolean
        val isVisibleToUser: Boolean
        val childCount: Int
        try {
            node.getBoundsInScreen(bounds)
            text = node.text?.toString()?.trim().orEmpty()
            desc = node.contentDescription?.toString()?.trim().orEmpty()
            viewId = node.viewIdResourceName?.trim().orEmpty()
            className = node.className?.toString().orEmpty()
            isSelected = node.isSelected
            isClickable = node.isClickable
            isVisibleToUser = node.isVisibleToUser
            childCount = node.childCount
        } catch (_: Exception) {
            return
        }

        val combined = when {
            text.isNotEmpty() && desc.isNotEmpty() && !text.equals(desc, ignoreCase = true) -> "$text $desc"
            text.isNotEmpty() -> text
            else -> desc
        }

        val isCompactClickable = isClickable &&
            bounds.width() in 18..500 &&
            bounds.height() in 18..350
        val keepUnlabeledActionNode = combined.isEmpty() && (isCompactClickable || viewId.isNotEmpty())
        val inScreenBounds = !bounds.isEmpty &&
            bounds.width() > 2 &&
            bounds.height() > 2 &&
            bounds.right > 0 &&
            bounds.left < screenWidth &&
            bounds.bottom > 0 &&
            bounds.top < screenHeight
        val isVisible = isVisibleToUser || (allowScreenBoundsFallback && inScreenBounds)
        if (isVisible && !bounds.isEmpty && bounds.width() > 2 && bounds.height() > 2 &&
            (combined.isNotEmpty() || keepUnlabeledActionNode)
        ) {
            out.add(
                ScreenNodeSnapshot(
                    text = text,
                    contentDesc = desc,
                    combinedLabel = combined,
                    className = className,
                    viewId = viewId,
                    isSelected = isSelected,
                    bounds = bounds,
                    isClickable = isClickable,
                    node = node
                )
            )
        }

        for (i in 0 until childCount) {
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            traverse(child, depth + 1, out, allowScreenBoundsFallback, screenWidth, screenHeight)
        }
    }

    private fun List<ScreenNodeSnapshot>.pickTightestMatch(
        predicate: (ScreenNodeSnapshot) -> Boolean
    ): ScreenNodeSnapshot? {
        val candidates = filter(predicate)
        if (candidates.isEmpty()) return null
        val visibleReasonable = candidates.filter {
            it.bounds.width() >= 16 &&
                it.bounds.height() >= 10 &&
                it.bounds.top >= 0 &&
                it.bounds.centerX() > 0 &&
                it.bounds.centerY() > 40
        }.ifEmpty { candidates }

        return visibleReasonable.sortedWith(
            compareBy<ScreenNodeSnapshot>(
                { it.bounds.height() > 500 },
                { !it.isClickable },
                { it.bounds.width().toLong() * it.bounds.height().toLong() }
            )
        ).firstOrNull()
    }

    fun detectChromeTaskKind(nodes: List<ScreenNodeSnapshot>): InstagramTaskKind? {
        for (snap in nodes) {
            val l = norm(snap.combinedLabel).lowercase()
            if (l.isEmpty()) continue
            if (l.contains("j'aime sur instagram") ||
                l.contains("jaime sur instagram") ||
                l.contains("ouvrez la publication et aimez-la") ||
                l.contains("aimez la publication") ||
                l.contains("confirmez votre j'aime") ||
                l.contains("verifier mon j'aime") ||
                l.contains("vérifier mon j'aime") ||
                l.contains("verifier le j'aime") ||
                l.contains("vérifier le j'aime")
            ) {
                return InstagramTaskKind.LIKE
            }
            if (l.contains("abonnement sur instagram") ||
                l.contains("ouvrez le profil et suivez-le") ||
                l.contains("confirmez votre abonnement") ||
                l.contains("verifier mon abonnement") ||
                l.contains("vérifier mon abonnement")
            ) {
                return InstagramTaskKind.FOLLOW
            }
        }
        return null
    }

    fun findNextTaskButton(nodes: List<ScreenNodeSnapshot>): ScreenNodeSnapshot? {
        return nodes.pickTightestMatch {
            val l = norm(it.combinedLabel)
            l.contains("Tâche suivante", ignoreCase = true) ||
                l.contains("Tache suivante", ignoreCase = true)
        }
    }

    fun findVerifySubscriptionButton(nodes: List<ScreenNodeSnapshot>): ScreenNodeSnapshot? {
        return nodes.pickTightestMatch {
            val l = norm(it.combinedLabel).lowercase()
            !l.contains("comment") &&
                (l.contains("vérifier mon abonnement") ||
                    l.contains("verifier mon abonnement") ||
                    l.contains("vérifier mon j'aime") ||
                    l.contains("verifier mon j'aime") ||
                    l.contains("vérifier le j'aime") ||
                    l.contains("verifier le j'aime") ||
                    l.contains("vérifier la tâche") ||
                    l.contains("verifier la tache") ||
                    l == "vérifier" ||
                    l == "verifier")
        }
    }

    private fun isCommentKeyword(lowercaseLabel: String): Boolean {
        return lowercaseLabel.contains("commentaire") ||
            lowercaseLabel.contains("commenter") ||
            lowercaseLabel.contains("commentez") ||
            lowercaseLabel.contains("comment on instagram") ||
            lowercaseLabel.contains("vérifier mon commentaire") ||
            lowercaseLabel.contains("verifier mon commentaire") ||
            lowercaseLabel.contains("vérifier le commentaire") ||
            lowercaseLabel.contains("verifier le commentaire") ||
            lowercaseLabel.contains("confirmez votre commentaire")
    }

    fun hasCommentTaskOnScreen(nodes: List<ScreenNodeSnapshot>): Boolean {
        return nodes.any { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            l.isNotEmpty() && isCommentKeyword(l)
        }
    }

    fun isCommentTaskModalOpen(nodes: List<ScreenNodeSnapshot>): Boolean {
        val hasExplicitCommentModalText = nodes.any { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            l.contains("écrivez un commentaire") ||
                l.contains("ecrivez un commentaire") ||
                l.contains("écrire un commentaire") ||
                l.contains("ecrire un commentaire") ||
                l.contains("laissez un commentaire") ||
                l.contains("laisser un commentaire") ||
                l.contains("publiez un commentaire") ||
                l.contains("publier un commentaire") ||
                l.contains("ajoutez un commentaire") ||
                l.contains("ajouter un commentaire") ||
                l.contains("commentez la publication") ||
                l.contains("commentez cette publication") ||
                l.contains("envoyer un commentaire") ||
                l.contains("commentaire pertinent") ||
                l.contains("vérifier mon commentaire") ||
                l.contains("verifier mon commentaire") ||
                l.contains("vérifier le commentaire") ||
                l.contains("verifier le commentaire") ||
                l.contains("confirmez votre commentaire")
        }
        if (hasExplicitCommentModalText) return true

        // Never discard a completed Follow/Like task's "Tâche suivante" button due to a background Commentaire row.
        if (findNextTaskButton(nodes) != null) return false

        if (!isTaskModalOpen(nodes)) return false

        // Do not false-positive when a Follow or Like modal instruction is explicitly visible over a background list.
        val hasFollowOrLikeModalInstruction = nodes.any { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            l.contains("ouvrez le profil et suivez-le") ||
                l.contains("confirmez votre abonnement") ||
                l.contains("vérifier mon abonnement") ||
                l.contains("verifier mon abonnement") ||
                l.contains("ouvrez la publication et aimez-la") ||
                l.contains("aimez la publication") ||
                l.contains("confirmez votre j'aime") ||
                l.contains("vérifier mon j'aime") ||
                l.contains("verifier mon j'aime") ||
                l.contains("vérifier le j'aime") ||
                l.contains("verifier le j'aime")
        }
        if (hasFollowOrLikeModalInstruction) return false

        val commentTitles = nodes.filter { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            l.isNotEmpty() && isCommentKeyword(l)
        }
        if (commentTitles.isEmpty()) return false

        val followOrLikeTitles = nodes.filter { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            l.contains("abonnement sur instagram") ||
                l.contains("abonnement sur instagrame") ||
                l.contains("abonnement instagram") ||
                l.contains("j'aime sur instagram") ||
                l.contains("jaime sur instagram") ||
                l.contains("j'aime instagram")
        }
        if (followOrLikeTitles.isEmpty()) return true

        // Discriminate by the task title closest ABOVE the modal anchor (avoids hijacking from background rows).
        val anchorTop = nodes
            .filter { snap ->
                val l = norm(snap.combinedLabel).lowercase()
                l.contains("récompense") ||
                    l.contains("recompense") ||
                    (l.length <= 48 && l.contains("commencer") && !l.contains("commencée") && !l.contains("commencee")) ||
                    l.contains("annuler la tâche") ||
                    l.contains("annuler la tache") ||
                    l == "vérifier" ||
                    l == "verifier"
            }
            .minOfOrNull { it.bounds.top }

        if (anchorTop != null) {
            val closestCommentDist = commentTitles
                .filter { it.bounds.top < anchorTop }
                .minOfOrNull { anchorTop - it.bounds.top }
            val closestFollowLikeDist = followOrLikeTitles
                .filter { it.bounds.top < anchorTop }
                .minOfOrNull { anchorTop - it.bounds.top }

            if (closestCommentDist != null) {
                return closestFollowLikeDist == null || closestCommentDist < closestFollowLikeDist
            }
            if (closestFollowLikeDist != null) return false
        }

        val maxCommentTop = commentTitles.maxOf { it.bounds.top }
        val maxFollowLikeTop = followOrLikeTitles.maxOf { it.bounds.top }
        return maxCommentTop >= maxFollowLikeTop
    }

    fun isStartTaskCountdownActive(nodes: List<ScreenNodeSnapshot>): Boolean {
        return nodes.any { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            l.length <= 48 &&
                l.contains("commencer dans") &&
                snap.bounds.width() >= 20 &&
                snap.bounds.height() in 16..500
        }
    }

    fun findStartTaskButton(nodes: List<ScreenNodeSnapshot>): ScreenNodeSnapshot? {
        return nodes.pickTightestMatch { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            l.length <= 48 &&
                !l.startsWith("@") &&
                l.contains("commencer") &&
                !l.contains("commencer dans") &&
                !l.contains("commencée") &&
                !l.contains("commencee")
        }
    }

    fun findInstagramLinkNode(nodes: List<ScreenNodeSnapshot>): ScreenNodeSnapshot? {
        return nodes.pickTightestMatch { snap ->
            val lower = snap.combinedLabel.lowercase()
            lower.contains("www.instagram") ||
                lower.contains("instagram.com/") ||
                lower.contains("https://instagram")
        }
    }

    fun findCancelTaskButton(nodes: List<ScreenNodeSnapshot>): ScreenNodeSnapshot? {
        return nodes.pickTightestMatch {
            val l = norm(it.combinedLabel)
            l.contains("Annuler la tâche", ignoreCase = true) ||
                l.contains("Annuler la tache", ignoreCase = true)
        }
    }

    fun isAllSpotsTaken(nodes: List<ScreenNodeSnapshot>): Boolean {
        return nodes.any { snap ->
            val l = norm(snap.combinedLabel)
            l.contains("Toutes les places sont prises", ignoreCase = true) ||
                l.contains("dernière place", ignoreCase = true) ||
                l.contains("derniere place", ignoreCase = true)
        }
    }

    fun isNoTasksAvailable(nodes: List<ScreenNodeSnapshot>): Boolean {
        return nodes.any { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            l.contains("aucune tâche") ||
                l.contains("aucune tache") ||
                l.contains("pas de tâche") ||
                l.contains("pas de tache") ||
                l.contains("plus de tâche") ||
                l.contains("plus de tache") ||
                l.contains("aucune mission") ||
                l.contains("revenez plus tard") ||
                l.contains("c'est tout pour l'instant") ||
                l.contains("nouvelles tâches apparaissent") ||
                l.contains("nouvelles taches apparaissent") ||
                l.contains("no tasks")
        }
    }

    fun findPrSocialBottomTab(
        nodes: List<ScreenNodeSnapshot>,
        targetTab: String,
        screenHeight: Int
    ): ScreenNodeSnapshot? {
        val minTop = (screenHeight * 0.74f).toInt()
        val maxBottom = (screenHeight * 0.98f).toInt()
        val wantSolde = targetTab.equals("solde", ignoreCase = true)

        return nodes
            .filter { snap ->
                if (snap.bounds.top < minTop || snap.bounds.bottom > maxBottom) return@filter false
                if (snap.bounds.width() < 20 || snap.bounds.height() !in 10..(screenHeight * 0.22f).toInt()) {
                    return@filter false
                }
                val t = norm(snap.text).lowercase()
                val d = norm(snap.contentDesc).lowercase()
                val l = norm(snap.combinedLabel).lowercase()
                if (wantSolde) {
                    t == "solde" || d == "solde" || l == "solde"
                } else {
                    t == "tâches" || t == "taches" ||
                        d == "tâches" || d == "taches" ||
                        l == "tâches" || l == "taches"
                }
            }
            .sortedWith(
                compareBy<ScreenNodeSnapshot>(
                    { !it.isClickable },
                    { it.bounds.width().toLong() * it.bounds.height().toLong() }
                )
            )
            .firstOrNull()
    }

    fun findRefreshPageButton(
        nodes: List<ScreenNodeSnapshot>,
        screenHeight: Int
    ): ScreenNodeSnapshot? {
        val maxTop = (screenHeight * 0.85f).toInt()
        return nodes.pickTightestMatch { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            snap.bounds.top <= maxTop &&
                l.length <= 40 &&
                (l == "actualiser" || l == "rafraîchir" || l == "rafraichir" ||
                    l == "recharger" || l == "reload" || l == "refresh")
        }
    }

    fun isTaskModalOpen(nodes: List<ScreenNodeSnapshot>): Boolean {
        return nodes.any { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            (l.length <= 48 && l.contains("commencer") && !l.contains("commencée") && !l.contains("commencee")) ||
                l.contains("vérifier mon abonnement") ||
                l.contains("verifier mon abonnement") ||
                l.contains("vérifier mon j'aime") ||
                l.contains("verifier mon j'aime") ||
                l.contains("vérifier le j'aime") ||
                l.contains("tâche suivante") ||
                l.contains("tache suivante") ||
                l.contains("toutes les places sont prises") ||
                l.contains("ouvrez le profil et suivez-le") ||
                l.contains("ouvrez la publication et aimez-la") ||
                l.contains("confirmez votre abonnement") ||
                l.contains("confirmez votre j'aime") ||
                l.contains("confirmez votre commentaire") ||
                l.contains("vérifier mon commentaire") ||
                l.contains("verifier mon commentaire") ||
                l.contains("écrivez un commentaire") ||
                l.contains("ecrivez un commentaire") ||
                l.contains("laissez un commentaire") ||
                l.contains("publiez un commentaire") ||
                l.contains("annuler la tâche") ||
                l.contains("annuler la tache")
        }
    }

    fun findInstagramTaskRow(
        nodes: List<ScreenNodeSnapshot>,
        screenHeight: Int
    ): ScreenNodeSnapshot? {
        if (isTaskModalOpen(nodes)) return null
        val minTop = (screenHeight * 0.14f).toInt()
        val maxBottom = (screenHeight * 0.84f).toInt()
        val maxRowHeight = (screenHeight * 0.30f).toInt()

        val directTask = nodes
            .filter { snap ->
                val label = norm(snap.combinedLabel).lowercase()
                !isCommentKeyword(label) &&
                    !label.contains("comment") &&
                    (label.contains("abonnement sur instagram") ||
                        label.contains("abonnement sur instagrame") ||
                        label.contains("abonnement instagram") ||
                        label.contains("j'aime sur instagram") ||
                        label.contains("j'aime instagram") ||
                        label.contains("jaime sur instagram")) &&
                    snap.bounds.top >= minTop &&
                    snap.bounds.bottom <= maxBottom &&
                    snap.bounds.width() >= 16 &&
                    snap.bounds.height() in 10..maxRowHeight
            }
            .sortedWith(
                compareBy<ScreenNodeSnapshot>(
                    { it.bounds.top / 24 },
                    { !it.isClickable },
                    { it.bounds.width().toLong() * it.bounds.height().toLong() }
                )
            )
            .firstOrNull()
        if (directTask != null) return directTask

        // If the list/filter section or empty-state notice is already open, do not click category headers when no Follow/Like row exists.
        val isFilterOrListShown = nodes.any { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            snap.bounds.top in minTop..maxBottom &&
                (l == "type" || l == "tri" || l.startsWith("type ") || l.startsWith("tri ") ||
                    l == "tous" || l.contains("les mieux pa") ||
                    l.contains("associer un compte") ||
                    l.contains("autres réseaux") ||
                    l.contains("autres reseaux") ||
                    l.contains("c'est tout pour l'instant") ||
                    l.contains("commentaire") ||
                    l.contains("0 tâche") || l.contains("0 tache") || l.contains("0 task"))
        }
        if (isFilterOrListShown || isNoTasksAvailable(nodes)) return null

        // Fallback: pr.social/tasks collapsed category card ("Instagram" + ">0 tâches")
        val igHeaders = nodes.filter { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            (l == "instagram" || l.startsWith("instagram ") || l.startsWith("instagram\n")) &&
                !l.contains("instagram.com") &&
                snap.bounds.top >= minTop &&
                snap.bounds.bottom <= maxBottom &&
                snap.bounds.width() >= 20 &&
                snap.bounds.height() in 16..maxRowHeight
        }
        val tacheNodes = nodes.filter { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            val hasZeroCount = l.startsWith("0 ") || l.contains(" 0 tâche") || l.contains(" 0 tache") || l.contains(" 0 task")
            (l.contains("tâche") || l.contains("tache") || l.contains("task")) &&
                !l.equals("tâches", ignoreCase = true) &&
                !l.equals("taches", ignoreCase = true) &&
                !l.contains("@") &&
                !hasZeroCount &&
                snap.bounds.top >= minTop &&
                snap.bounds.bottom <= maxBottom
        }
        for (ig in igHeaders) {
            val paired = tacheNodes.any { t ->
                kotlin.math.abs(t.bounds.centerY() - ig.bounds.centerY()) <= (screenHeight * 0.09f)
            }
            if (paired) return ig
        }
        return null
    }

    fun isOnPrSocialPage(nodes: List<ScreenNodeSnapshot>): Boolean {
        return nodes.any { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            l.contains("pr.social") ||
                l.contains("abonnement sur instagram") ||
                l.contains("j'aime sur instagram") ||
                l.contains("commentaire sur instagram") ||
                l.contains("écrivez un commentaire") ||
                l.contains("ecrivez un commentaire") ||
                l.contains("laissez un commentaire") ||
                l.contains("publiez un commentaire") ||
                l.contains("une pause pour protéger") ||
                l.contains("une pause pour proteger") ||
                l.contains("pause pour protéger vos comptes") ||
                l.contains("pause pour proteger vos comptes") ||
                l.contains("limite horaire atteinte") ||
                l.contains("mes tâches") ||
                l == "solde" ||
                l == "tâches" ||
                l.contains("associer un compte") ||
                l.contains("c'est tout pour l'instant") ||
                l.contains("places :") ||
                l.contains("vérifier mon abonnement") ||
                l.contains("verifier mon abonnement") ||
                l.contains("vérifier mon j'aime") ||
                l.contains("verifier mon j'aime") ||
                l.contains("vérifier mon commentaire") ||
                l.contains("verifier mon commentaire") ||
                l.contains("tâche suivante") ||
                l.contains("ouvrez le profil et suivez-le") ||
                l.contains("ouvrez la publication et aimez-la") ||
                l.contains("commencer dans") ||
                l.contains("annuler la tâche") ||
                ((l.contains("tâche") || l.contains("task")) &&
                    nodes.any { it.combinedLabel.equals("Instagram", ignoreCase = true) })
        }
    }

    private val pauseHoursMinutesRegex = Regex("(\\d{1,2})\\s*(?:h|heure|heures)\\s*(\\d{1,2})?(?:\\s*(?:min|mn|minute|minutes|m))?", RegexOption.IGNORE_CASE)
    private val pauseMinutesRegex = Regex("(\\d{1,4})\\s*(?:min|mn|minute|minutes)\\b", RegexOption.IGNORE_CASE)
    private val pauseShortMinRegex = Regex("^\\s*(\\d{1,4})\\s*m\\s*$", RegexOption.IGNORE_CASE)
    private val pauseSecondsRegex = Regex("(\\d{1,4})\\s*(?:s|sec|seconde|secondes)\\b", RegexOption.IGNORE_CASE)
    private val pauseClockHhMmSsRegex = Regex("\\b(\\d{1,2}):(\\d{2}):(\\d{2})\\b")
    private val pauseClockMmSsRegex = Regex("\\b(\\d{1,2}):(\\d{2})\\b")

    fun findAccountProtectionPause(
        nodes: List<ScreenNodeSnapshot>,
        screenHeight: Int
    ): AccountProtectionPauseInfo? {
        val anchor = nodes.firstOrNull { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            l.contains("une pause pour protéger") ||
                l.contains("une pause pour proteger") ||
                l.contains("pause pour protéger vos comptes") ||
                l.contains("pause pour proteger vos comptes") ||
                l.contains("limite horaire atteinte") ||
                l.contains("limite quotidienne atteinte")
        } ?: return null

        val minTop = (anchor.bounds.top - (screenHeight * 0.04f).toInt()).coerceAtLeast(0)
        val maxBottom = anchor.bounds.bottom + (screenHeight * 0.25f).toInt()

        val cardCandidates = nodes
            .filter { snap ->
                snap.bounds.top >= minTop && snap.bounds.top <= maxBottom
            }
            .sortedBy { it.bounds.top }

        for (snap in cardCandidates) {
            val l = norm(snap.combinedLabel).lowercase()
            if (l.isEmpty() || l.contains("$") || l.contains("tâche") || l.contains("tache") ||
                l.contains("réseau") || l.contains("reseau") || l.contains("places")
            ) {
                continue
            }
            // Do not read the limit count (e.g. "Limite horaire atteinte: 50.") as a duration.
            if (l.contains("limite horaire") || l.contains("limite quotidienne")) continue
            val parsed = parseCooldownDurationSeconds(l)
            if (parsed != null && parsed > 0L) {
                return AccountProtectionPauseInfo(remainingSeconds = parsed)
            }
        }

        // Also check if the duration was embedded inside the anchor node itself (e.g. multi-line card node)
        val anchorText = norm(anchor.combinedLabel).lowercase()
            .replace(Regex("limite\\s+\\S+\\s+atteinte\\s*:?\\s*\\d+\\.?"), "")
        val anchorParsed = parseCooldownDurationSeconds(anchorText)
        return AccountProtectionPauseInfo(remainingSeconds = anchorParsed?.takeIf { it > 0L })
    }

    private fun parseCooldownDurationSeconds(label: String): Long? {
        pauseClockHhMmSsRegex.find(label)?.let { m ->
            val h = m.groupValues[1].toLongOrNull() ?: return@let
            val min = m.groupValues[2].toLongOrNull() ?: return@let
            val s = m.groupValues[3].toLongOrNull() ?: return@let
            return h * 3600L + min * 60L + s
        }
        pauseClockMmSsRegex.find(label)?.let { m ->
            val min = m.groupValues[1].toLongOrNull() ?: return@let
            val s = m.groupValues[2].toLongOrNull() ?: return@let
            return min * 60L + s
        }
        var total = 0L
        var matchedAny = false
        pauseHoursMinutesRegex.find(label)?.let { m ->
            val h = m.groupValues[1].toLongOrNull() ?: 0L
            val min = m.groupValues[2].toLongOrNull() ?: 0L
            total += h * 3600L + min * 60L
            matchedAny = true
        }
        if (!matchedAny) {
            pauseMinutesRegex.find(label)?.let { m ->
                total += (m.groupValues[1].toLongOrNull() ?: 0L) * 60L
                matchedAny = true
            } ?: pauseShortMinRegex.find(label)?.let { m ->
                total += (m.groupValues[1].toLongOrNull() ?: 0L) * 60L
                matchedAny = true
            }
        }
        if (!matchedAny) {
            pauseSecondsRegex.find(label)?.let { m ->
                total += m.groupValues[1].toLongOrNull() ?: 0L
                matchedAny = true
            }
        }
        return if (matchedAny && total > 0L) total else null
    }

    private val usernameRegex = Regex("@([A-Za-z0-9._]{2,35})")

    fun extractModalTargetUsername(
        nodes: List<ScreenNodeSnapshot>,
        screenHeight: Int
    ): String? {
        // Only inspect nodes inside the open modal (between "En cours" and "RÉCOMPENSE" / "COMPTE")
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

    fun isInstagramReelsOrPostScreen(
        nodes: List<ScreenNodeSnapshot>,
        screenWidth: Int,
        screenHeight: Int
    ): Boolean {
        val topBarBottom = (screenHeight * 0.18f).toInt()
        val hasReelsTitle = nodes.any { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            (l == "reels" || l == "vidéos" || l == "videos" || l == "publication" || l == "publications") &&
                snap.bounds.top <= topBarBottom
        }
        if (hasReelsTitle) return true

        val hasLikeOrUnlike = findInstagramLikeButton(nodes, screenWidth, screenHeight) != null ||
            isAlreadyLikedOnInstagram(nodes, screenHeight)
        val hasProfileMessage = findProfileMessageButton(nodes, screenHeight) != null
        return hasLikeOrUnlike && !hasProfileMessage
    }

    fun hasInstagramTopLoadingBar(
        root: AccessibilityNodeInfo?,
        screenWidth: Int,
        screenHeight: Int,
        density: Float
    ): Boolean {
        if (root == null) return false
        val maxProgressTop = (screenHeight * 0.12f).toInt()
        val maxScrubberTop = (screenHeight * 0.08f).toInt()
        val minBarTop = (screenHeight * 0.02f).toInt()
        val maxThinBarHeight = (8 * density).toInt().coerceAtLeast(10)
        val maxProgressHeight = (28 * density).toInt().coerceAtLeast(36)
        val rect = Rect()
        val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>(64)
        stack.addLast(root to 0)
        var visited = 0

        while (stack.isNotEmpty() && visited < 1200) {
            val (node, depth) = stack.removeLast()
            visited++
            val visible = runCatching { node.isVisibleToUser }.getOrDefault(false)
            if (visible) {
                val readOk = runCatching { node.getBoundsInScreen(rect) }.isSuccess
                if (readOk) {
                    val cls = runCatching { node.className?.toString()?.lowercase().orEmpty() }.getOrDefault("")
                    val vid = runCatching { node.viewIdResourceName?.lowercase().orEmpty() }.getOrDefault("")
                    val w = rect.width()
                    val h = rect.height()

                    if (rect.top in 0..maxProgressTop && w > 4 && h > 0) {
                        val isProgressClass = cls.contains("progressbar") && h <= maxProgressHeight
                        val isLoadingViewId = (vid.contains("progress") || vid.contains("loading") ||
                            vid.contains("loader") || vid.contains("buffering")) && h <= maxProgressHeight
                        val isThinTopScrubber = rect.top in minBarTop..maxScrubberTop &&
                            h in 2..maxThinBarHeight &&
                            rect.left <= (screenWidth * 0.08f).toInt() &&
                            w in (screenWidth * 0.08f).toInt()..(screenWidth * 0.95f).toInt()
                        if (isProgressClass || isLoadingViewId || isThinTopScrubber) {
                            return true
                        }
                    }
                }
            }
            if (depth < 30) {
                val count = runCatching { node.childCount }.getOrDefault(0)
                for (i in 0 until count) {
                    val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                    stack.addLast(child to (depth + 1))
                }
            }
        }
        return false
    }

    fun findInstagramLikeButton(
        nodes: List<ScreenNodeSnapshot>,
        screenWidth: Int,
        screenHeight: Int
    ): ScreenNodeSnapshot? {
        val minCenterY = (screenHeight * 0.08f).toInt()
        val maxBottom = (screenHeight * 0.92f).toInt()
        val maxNodeHeight = (screenHeight * 0.25f).toInt()

        return nodes
            .filter { snap ->
                if (snap.bounds.centerY() < minCenterY || snap.bounds.bottom > maxBottom) return@filter false
                if (snap.bounds.top < (screenHeight * 0.04f).toInt()) return@filter false
                if (snap.bounds.width() < 18 || snap.bounds.height() !in 14..maxNodeHeight) return@filter false

                val t = norm(snap.text).lowercase()
                val d = norm(snap.contentDesc).lowercase()
                val l = norm(snap.combinedLabel).lowercase()
                val vid = snap.viewId.lowercase()

                if (l.contains("je n'aime plus") || l.contains("unlike") || l.contains("ne plus aimer") ||
                    l.contains("retirer la mention j'aime") || l.contains("retirer j'aime") ||
                    l.contains("supprimer la mention j'aime") ||
                    l.contains("comment") || l.contains("partag") || l.contains("share") ||
                    l.contains("republi") || l.contains("repost") || l.contains("whatsapp") ||
                    l.contains("suivre") || l.contains("follow") ||
                    l.contains("notification") || l.contains("profil") || l.contains("profile") ||
                    l.contains("sur instagram") || l.contains("confirmez") || l.contains("vérifier")
                ) {
                    return@filter false
                }

                val isPureCounter = l.isNotEmpty() && l.first().isDigit() &&
                    !l.contains("j'aime") && !l.contains("jaime") && !l.contains("j'adore") &&
                    !l.contains("aime") && !l.contains("like")
                if (isPureCounter) return@filter false

                val isExactLike = t == "j'aime" || d == "j'aime" ||
                    t == "jaime" || d == "jaime" ||
                    t == "j'adore" || d == "j'adore" ||
                    t == "aimer" || d == "aimer" ||
                    t == "aime" || d == "aime" ||
                    t == "like" || d == "like" ||
                    t == "heart" || d == "heart" ||
                    t == "coeur" || d == "coeur" ||
                    t == "cœur" || d == "cœur"

                val hasLikePhrase = { s: String ->
                    (s.contains("j'aime") || s.contains("jaime") || s.contains("j'adore") ||
                        s.contains("mention j'aime") || s.contains("aimer ") ||
                        s.contains("bouton j'aime") || s.contains("like ") ||
                        s.contains("heart")) &&
                        !s.contains("par ") &&
                        !s.contains("personne") &&
                        !s.contains("aimez-la")
                }
                val isPhraseLike = hasLikePhrase(d) || hasLikePhrase(t)

                val isLikeViewId = (vid.contains("like_button") || vid.contains("clips_like") ||
                    vid.contains("ufi_like") || vid.contains("heart")) &&
                    !vid.contains("count") &&
                    !vid.contains("likers") &&
                    !snap.isSelected

                (isExactLike || isPhraseLike || isLikeViewId) && !snap.isSelected
            }
            .sortedWith(
                compareBy<ScreenNodeSnapshot>(
                    { !it.isClickable },
                    { it.bounds.centerX() < (screenWidth * 0.65f).toInt() },
                    { it.bounds.top }
                )
            )
            .firstOrNull()
    }

    fun findReelsHeartFallbackPoint(
        nodes: List<ScreenNodeSnapshot>,
        screenWidth: Int,
        screenHeight: Int,
        density: Float
    ): Pair<Pair<Int, Int>, ScreenNodeSnapshot?>? {
        val railMinX = (screenWidth * 0.75f).toInt()
        val railMinY = (screenHeight * 0.08f).toInt()
        val unanchoredMinY = (screenHeight * 0.13f).toInt()
        val railMaxY = (screenHeight * 0.82f).toInt()

        // 1. Locate the topmost right-rail numeric counter (e.g. "16.6 K", "193 K")
        val countRegex = Regex("^[0-9][0-9.,\\s]*[kKmM]?$")
        val topCounter = nodes
            .filter { snap ->
                val l = norm(snap.combinedLabel)
                snap.bounds.centerX() >= railMinX &&
                    snap.bounds.top >= (screenHeight * 0.10f).toInt() &&
                    snap.bounds.centerY() in (screenHeight * 0.11f).toInt()..(screenHeight * 0.80f).toInt() &&
                    l.isNotEmpty() &&
                    countRegex.matches(l)
            }
            .minByOrNull { it.bounds.top }

        // 2. Check compact clickable icons on the right rail without known Comment/Share/Menu/Header labels
        val excludedLabels = listOf(
            "comment", "republi", "repost", "partag", "share", "whatsapp",
            "option", "plus", "more", "menu", "suivre", "follow",
            "caméra", "camera", "son", "audio", "muet", "mute",
            "retour", "back", "fermer", "close", "enregistr", "save",
            "bookmark", "recherch", "search", "envoyer", "send",
            "profil", "profile", "avatar", "notification"
        )
        val maxHeartCenterY = topCounter?.bounds?.centerY() ?: railMaxY
        val minHeartCenterY = topCounter?.let {
            (it.bounds.top - (110 * density).toInt()).coerceAtLeast(railMinY)
        } ?: unanchoredMinY

        val railClickable = nodes.filter { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            snap.isClickable &&
                snap.bounds.centerX() >= railMinX &&
                snap.bounds.top >= (if (topCounter != null) railMinY else unanchoredMinY) &&
                snap.bounds.centerY() in minHeartCenterY..maxHeartCenterY &&
                snap.bounds.width() in 18..(screenWidth * 0.24f).toInt() &&
                snap.bounds.height() in 18..(screenHeight * 0.14f).toInt() &&
                l.firstOrNull()?.isDigit() != true &&
                excludedLabels.none { kw -> l.contains(kw) }
        }.sortedBy { it.bounds.top }

        if (railClickable.isNotEmpty()) {
            val topIcon = railClickable.first()
            return (topIcon.tapX to topIcon.tapY) to topIcon
        }

        // 3. Fallback directly above topCounter when the Heart ImageView itself isn't exposed as clickable
        if (topCounter != null) {
            val heartY = (topCounter.bounds.top - (26 * density).toInt()).coerceAtLeast(railMinY)
            return (topCounter.tapX to heartY) to null
        }

        return null
    }

    fun isAlreadyLikedOnInstagram(
        nodes: List<ScreenNodeSnapshot>,
        screenHeight: Int
    ): Boolean {
        val minCenterY = (screenHeight * 0.08f).toInt()
        val maxBottom = (screenHeight * 0.92f).toInt()

        return nodes.any { snap ->
            if (snap.bounds.centerY() < minCenterY || snap.bounds.bottom > maxBottom) return@any false
            val t = norm(snap.text).lowercase()
            val d = norm(snap.contentDesc).lowercase()
            val vid = snap.viewId.lowercase()

            val byLabel = t == "je n'aime plus" || d == "je n'aime plus" ||
                t.startsWith("je n'aime plus") || d.startsWith("je n'aime plus") ||
                t == "ne plus aimer" || d == "ne plus aimer" ||
                t.contains("ne plus aimer") || d.contains("ne plus aimer") ||
                t.contains("retirer la mention j'aime") || d.contains("retirer la mention j'aime") ||
                t.contains("retirer j'aime") || d.contains("retirer j'aime") ||
                t.contains("supprimer la mention j'aime") || d.contains("supprimer la mention j'aime") ||
                t == "aimé" || d == "aimé" ||
                t == "aimée" || d == "aimée" ||
                t == "unlike" || d == "unlike" ||
                t == "liked" || d == "liked" ||
                d.startsWith("unlike ")

            val bySelectedId = (vid.contains("like_button") || vid.contains("clips_like") || vid.contains("ufi_like")) &&
                !vid.contains("count") &&
                snap.isSelected

            byLabel || bySelectedId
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
            val l = norm(snap.combinedLabel).lowercase()
            l.contains("utilisateur introuvable") ||
                l.contains("user not found") ||
                l.contains("publication introuvable") ||
                l.contains("cette publication n'est plus disponible") ||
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
