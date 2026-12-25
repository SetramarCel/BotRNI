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
    private val invisibleCharsRegex = Regex("[\\u200B-\\u200F\\u2060\\uFEFF]")

    private fun norm(s: String): String =
        s.replace(invisibleCharsRegex, "")
            .replace('’', '\'')
            .replace('‘', '\'')
            .replace('\u02BC', '\'')
            .replace('`', '\'')
            .replace('´', '\'')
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
            val lower = l.lowercase()
            l.length <= 36 &&
                !lower.contains("commentaire") &&
                !lower.contains("après") &&
                !lower.contains("apres") &&
                (lower.contains("tâche suivante") || lower.contains("tache suivante"))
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
            if (l.length > 36 || l.startsWith("@")) return@pickTightestMatch false
            if (l.contains("commencer dans") ||
                l.contains("commencée") ||
                l.contains("commencee") ||
                l.contains("comment") ||
                l.contains("pour commencer") ||
                l.contains("avant de commencer") ||
                l.contains("ne pas commencer") ||
                l.contains("commentaire")
            ) {
                return@pickTightestMatch false
            }
            l == "commencer" ||
                l == "commencer →" ||
                l == "commencer la tâche" ||
                l == "commencer la tache" ||
                l == "commencer maintenant" ||
                l.startsWith("commencer ")
        }
    }

    fun findInstagramLinkNode(
        nodes: List<ScreenNodeSnapshot>,
        screenHeight: Int = 2400,
        windowBounds: Rect? = null
    ): ScreenNodeSnapshot? {
        if (!isTaskModalOpen(nodes)) return null
        val wb = resolveBounds(windowBounds, 1080, screenHeight)
        val minTop = wb.top + (wb.height() * 0.12f).toInt()
        return nodes.pickTightestMatch { snap ->
            val lower = norm(snap.combinedLabel).lowercase()
            val vid = snap.viewId.lowercase()
            val isUrlBar = vid.contains("url_bar") ||
                vid.contains("location_bar") ||
                vid.contains("url_field") ||
                vid.contains("omnibox") ||
                vid.contains("address") ||
                vid.contains("toolbar_url")
            !isUrlBar &&
                snap.bounds.top >= minTop &&
                !lower.contains("copier") &&
                !lower.contains("copy") &&
                (lower.contains("www.instagram") ||
                    lower.contains("instagram.com/") ||
                    lower.contains("https://instagram"))
        }
    }

    fun findCancelTaskButton(nodes: List<ScreenNodeSnapshot>): ScreenNodeSnapshot? {
        return nodes.pickTightestMatch {
            val l = norm(it.combinedLabel)
            l.length <= 32 &&
                (l.contains("Annuler la tâche", ignoreCase = true) ||
                    l.contains("Annuler la tache", ignoreCase = true))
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

    private val sidebarTachesRegex = Regex("^t[âa]ches(?:\\s*\\(?\\d+\\)?)?$")

    private fun resolveBounds(windowBounds: Rect?, width: Int, height: Int): Rect {
        return if (windowBounds != null && !windowBounds.isEmpty && windowBounds.width() > 50 && windowBounds.height() > 50) {
            windowBounds
        } else {
            Rect(0, 0, width.coerceAtLeast(1), height.coerceAtLeast(1))
        }
    }

    fun isDesktopPrSocialLayout(
        nodes: List<ScreenNodeSnapshot>,
        screenWidth: Int,
        screenHeight: Int,
        windowBounds: Rect? = null
    ): Boolean {
        val wb = resolveBounds(windowBounds, screenWidth, screenHeight)
        val sidebarMaxX = wb.left + (wb.width() * 0.36f).toInt()
        return nodes.any { snap ->
            if (snap.bounds.centerX() > sidebarMaxX) return@any false
            val l = norm(snap.combinedLabel).lowercase()
            l == "tableau de bord" ||
                l == "portefeuille" ||
                l == "parrainage" ||
                l == "profil et sécurité" ||
                l == "profil et securite"
        }
    }

    fun isOnOtherPrSocialSection(
        nodes: List<ScreenNodeSnapshot>,
        screenWidth: Int,
        screenHeight: Int,
        windowBounds: Rect? = null
    ): Boolean {
        if (isTaskModalOpen(nodes)) return false
        if (findInstagramTaskRow(nodes, screenHeight, screenWidth, windowBounds) != null) return false
        if (isNoTasksAvailable(nodes)) return false

        val hasTaskListMarker = nodes.any { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            l == "les mieux payées" || l == "les mieux payees" ||
                l.contains("les mieux pa") ||
                l.contains("autres réseaux") || l.contains("autres reseaux") ||
                l.contains("associer un compte") ||
                l.contains("abonnement sur instagram") ||
                l.contains("j'aime sur instagram") ||
                l.contains("jaime sur instagram") ||
                l.contains("c'est tout pour l'instant") ||
                l.contains("nouvelles tâches apparaissent")
        }
        if (hasTaskListMarker) return false

        val wb = resolveBounds(windowBounds, screenWidth, screenHeight)
        val isDesktop = isDesktopPrSocialLayout(nodes, screenWidth, screenHeight, wb)
        val contentMinX = if (isDesktop) wb.left + (wb.width() * 0.22f).toInt() else wb.left

        return nodes.any { snap ->
            if (snap.bounds.centerX() < contentMinX) return@any false
            val l = norm(snap.combinedLabel).lowercase()
            if (isDesktop && (l == "portefeuille" || l == "tableau de bord" || l == "parrainage" || l == "profil et sécurité" || l == "profil et securite")) {
                return@any true
            }
            l.contains("solde disponible") ||
                l.contains("demander un retrait") ||
                l.contains("historique des retraits") ||
                l.contains("historique des transactions") ||
                l.contains("aucune transaction") ||
                l.contains("moyen de retrait") ||
                l.contains("lien de parrainage") ||
                l.contains("vos filleuls") ||
                l.contains("tâches effectuées") ||
                l.contains("taches effectuees") ||
                l.contains("gains totaux") ||
                l.contains("mot de passe")
        }
    }

    fun findPrSocialBottomTab(
        nodes: List<ScreenNodeSnapshot>,
        targetTab: String,
        screenHeight: Int,
        screenWidth: Int = 1080,
        windowBounds: Rect? = null
    ): ScreenNodeSnapshot? {
        val wb = resolveBounds(windowBounds, screenWidth, screenHeight)
        val wantSolde = targetTab.equals("solde", ignoreCase = true)
        val isDesktop = isDesktopPrSocialLayout(nodes, screenWidth, screenHeight, wb)

        // 1. Mobile bottom navigation bar ("Solde" / "Tâches") — ONLY when NOT in desktop sidebar layout
        if (!isDesktop) {
            val minTop = wb.top + (wb.height() * 0.72f).toInt()
            val maxBottom = wb.top + (wb.height() * 0.99f).toInt()
            val maxItemHeight = (wb.height() * 0.24f).toInt()
            val mobileMatch = nodes
                .filter { snap ->
                    if (snap.bounds.top < minTop || snap.bounds.bottom > maxBottom) return@filter false
                    if (snap.bounds.width() < 20 || snap.bounds.height() !in 10..maxItemHeight) {
                        return@filter false
                    }
                    val t = norm(snap.text).lowercase()
                    val d = norm(snap.contentDesc).lowercase()
                    val l = norm(snap.combinedLabel).lowercase()
                    if (wantSolde) {
                        t == "solde" || d == "solde" || l == "solde" ||
                            t == "portefeuille" || d == "portefeuille" || l == "portefeuille"
                    } else {
                        t == "tâches" || t == "taches" ||
                            d == "tâches" || d == "taches" ||
                            l == "tâches" || l == "taches" ||
                            sidebarTachesRegex.matches(l)
                    }
                }
                .sortedWith(
                    compareBy<ScreenNodeSnapshot>(
                        { !it.isClickable },
                        { it.bounds.width().toLong() * it.bounds.height().toLong() }
                    )
                )
                .firstOrNull()
            if (mobileMatch != null) return mobileMatch
        }

        // 2. Desktop ("version ordinateur") left sidebar ("Portefeuille"/"Tableau de bord" <-> "Tâches [N]")
        // Anchor horizontally using known sidebar items so it works in narrow split-screen without hitting the right-pane heading.
        val sidebarSearchMaxX = wb.left + (wb.width() * 0.36f).toInt()
        val sidebarAnchorLeft = nodes
            .filter { snap ->
                if (snap.bounds.centerX() > sidebarSearchMaxX) return@filter false
                val l = norm(snap.combinedLabel).lowercase()
                l == "tableau de bord" || l == "portefeuille" ||
                    l == "parrainage" || l == "profil et sécurité" || l == "profil et securite"
            }
            .minOfOrNull { it.bounds.left }
        val sidebarMaxX = if (sidebarAnchorLeft != null) {
            minOf(sidebarSearchMaxX, sidebarAnchorLeft + (wb.width() * 0.24f).toInt())
        } else {
            wb.left + (wb.width() * 0.28f).toInt()
        }
        val sidebarMinTop = wb.top + (wb.height() * 0.05f).toInt()
        val sidebarMaxBottom = wb.top + (wb.height() * 0.96f).toInt()
        val sidebarMaxHeight = (wb.height() * 0.16f).toInt()

        val desktopCandidates = nodes.filter { snap ->
            if (snap.bounds.centerX() > sidebarMaxX) return@filter false
            if (sidebarAnchorLeft != null && snap.bounds.left > sidebarAnchorLeft + (wb.width() * 0.12f).toInt()) {
                return@filter false
            }
            if (snap.bounds.top < sidebarMinTop || snap.bounds.bottom > sidebarMaxBottom) return@filter false
            if (snap.bounds.width() < 20 || snap.bounds.height() !in 10..sidebarMaxHeight) return@filter false

            val t = norm(snap.text).lowercase()
            val d = norm(snap.contentDesc).lowercase()
            val l = norm(snap.combinedLabel).lowercase()

            if (wantSolde) {
                t == "portefeuille" || d == "portefeuille" || l == "portefeuille" ||
                    t == "solde" || d == "solde" || l == "solde" ||
                    t == "tableau de bord" || d == "tableau de bord" || l == "tableau de bord"
            } else {
                !l.contains("mes t") && !l.contains("·") &&
                    (t == "tâches" || t == "taches" ||
                        d == "tâches" || d == "taches" ||
                        sidebarTachesRegex.matches(l) ||
                        sidebarTachesRegex.matches(t) ||
                        sidebarTachesRegex.matches(d))
            }
        }
        return desktopCandidates
            .sortedWith(
                compareBy<ScreenNodeSnapshot>(
                    {
                        if (wantSolde) {
                            val l = norm(it.combinedLabel).lowercase()
                            when {
                                l.contains("portefeuille") -> 0
                                l.contains("solde") -> 1
                                else -> 2
                            }
                        } else {
                            val hasCountBadge = norm(it.combinedLabel).any { ch -> ch.isDigit() }
                            if (hasCountBadge) 0 else 1
                        }
                    },
                    { it.bounds.left },
                    { !it.isClickable },
                    { it.bounds.width().toLong() * it.bounds.height().toLong() }
                )
            )
            .firstOrNull()
    }

    fun findRefreshPageButton(
        nodes: List<ScreenNodeSnapshot>,
        screenHeight: Int,
        windowBounds: Rect? = null
    ): ScreenNodeSnapshot? {
        val wb = resolveBounds(windowBounds, 1080, screenHeight)
        val maxTop = wb.top + (wb.height() * 0.85f).toInt()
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
        screenHeight: Int,
        screenWidth: Int = 1080,
        windowBounds: Rect? = null
    ): ScreenNodeSnapshot? {
        if (isTaskModalOpen(nodes)) return null
        val wb = resolveBounds(windowBounds, screenWidth, screenHeight)
        val isDesktop = isDesktopPrSocialLayout(nodes, screenWidth, screenHeight, wb)
        val minTop = wb.top + (wb.height() * 0.10f).toInt()
        val maxBottom = wb.top + (wb.height() * if (isDesktop) 0.96f else 0.86f).toInt()
        val minLeft = if (isDesktop) wb.left + (wb.width() * 0.22f).toInt() else wb.left
        val maxRowHeight = (wb.height() * 0.34f).toInt()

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
                    snap.bounds.centerX() >= minLeft &&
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
                snap.bounds.centerX() >= minLeft &&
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
                snap.bounds.centerX() >= minLeft &&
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
                snap.bounds.centerX() >= minLeft &&
                snap.bounds.top >= minTop &&
                snap.bounds.bottom <= maxBottom
        }
        for (ig in igHeaders) {
            val paired = tacheNodes.any { t ->
                kotlin.math.abs(t.bounds.centerY() - ig.bounds.centerY()) <= (wb.height() * 0.11f)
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
                l == "tableau de bord" ||
                l == "portefeuille" ||
                l == "parrainage" ||
                l == "profil et sécurité" ||
                l == "profil et securite" ||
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
        screenHeight: Int,
        windowBounds: Rect? = null
    ): AccountProtectionPauseInfo? {
        val wb = resolveBounds(windowBounds, 1080, screenHeight)
        val anchor = nodes.firstOrNull { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            l.contains("une pause pour protéger") ||
                l.contains("une pause pour proteger") ||
                l.contains("pause pour protéger vos comptes") ||
                l.contains("pause pour proteger vos comptes") ||
                l.contains("limite horaire atteinte") ||
                l.contains("limite quotidienne atteinte")
        } ?: return null

        val minTop = (anchor.bounds.top - (wb.height() * 0.05f).toInt()).coerceAtLeast(wb.top)
        val maxBottom = anchor.bounds.bottom + (wb.height() * 0.30f).toInt()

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

    private val igUrlUsernameRegex = Regex(
        "(?:https?://)?(?:www\\.|m\\.)?instagram\\.com/(?:_u/)?([A-Za-z0-9._]{2,35})(?:[/?#\\s]|$)",
        RegexOption.IGNORE_CASE
    )
    private val igReservedPaths = setOf(
        "p", "reel", "reels", "stories", "tv", "explore", "accounts",
        "direct", "s", "share", "about", "legal", "developer", "privacy", "help",
        "_u", "_n", "u", "l", "invite", "login", "signup", "challenge",
        "consent", "terms", "policies", "web", "your_activity", "settings"
    )

    fun extractUsernameFromInstagramUrl(rawLabel: String): String? {
        val match = igUrlUsernameRegex.find(rawLabel) ?: return null
        val candidate = match.groupValues[1].trimEnd('.', '_').lowercase()
        val raw = match.groupValues[1].trimEnd('.').lowercase()
        if (raw.length < 2 || raw in igReservedPaths || candidate.isEmpty()) return null
        return raw
    }

    fun extractModalTargetUsername(
        nodes: List<ScreenNodeSnapshot>,
        screenHeight: Int,
        windowBounds: Rect? = null
    ): String? {
        val wb = resolveBounds(windowBounds, 1080, screenHeight)
        // Prefer the exact username from the active modal's instagram.com link (ignoring URL bar & copy button)
        findInstagramLinkNode(nodes, screenHeight, wb)?.let { linkNode ->
            extractUsernameFromInstagramUrl(linkNode.combinedLabel)?.let { return it }
        }
        val minTop = wb.top + (wb.height() * 0.14f).toInt()
        nodes.forEach { snap ->
            if (snap.bounds.top < minTop) return@forEach
            val vid = snap.viewId.lowercase()
            if (vid.contains("url_bar") || vid.contains("address") || vid.contains("omnibox") || vid.contains("location_bar")) {
                return@forEach
            }
            val l = snap.combinedLabel.lowercase()
            if (l.contains("instagram.com/")) {
                extractUsernameFromInstagramUrl(snap.combinedLabel)?.let { return it }
            }
        }

        // Fallback: inspect nodes inside the open modal (between "En cours" and "RÉCOMPENSE" / "COMPTE")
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

        val modalAnchorTop = enCoursNode?.let { (it.bounds.top - (wb.height() * 0.05f).toInt()).coerceAtLeast(wb.top) }
            ?: recompenseTop?.let { (it - (wb.height() * 0.20f).toInt()).coerceAtLeast(wb.top) }
            ?: return null

        val modalMaxBottom = recompenseTop ?: (modalAnchorTop + (wb.height() * 0.24f).toInt())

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
        screenHeight: Int,
        windowBounds: Rect? = null
    ): Boolean {
        val wb = resolveBounds(windowBounds, 1080, screenHeight)
        val needle = expectedUsername.trim().removePrefix("@").lowercase()
        if (needle.isEmpty()) return false
        val urlText = getBrowserUrlBarText(nodes, screenHeight, wb)
        if (urlText.contains("instagram.com/$needle") || urlText.contains(needle)) return true

        val maxProfileHeaderBottom = wb.top + (wb.height() * 0.85f).toInt()
        val topBarBottom = wb.top + (wb.height() * 0.36f).toInt()

        return nodes.any { snap ->
            if (snap.bounds.top > maxProfileHeaderBottom) return@any false
            val l = norm(snap.combinedLabel).lowercase()
            val cleaned = l.removePrefix("@").trim()
            val exactOrMention = cleaned == needle || l == "@$needle" || l.contains(needle)
            val ellipsizedTopHeader = needle.length >= 6 &&
                snap.bounds.top <= topBarBottom &&
                cleaned.startsWith(needle.take(5)) &&
                (cleaned.endsWith("...") || cleaned.endsWith("…"))
            exactOrMention || ellipsizedTopHeader
        }
    }

    fun isInstagramReelsOrPostScreen(
        nodes: List<ScreenNodeSnapshot>,
        screenWidth: Int,
        screenHeight: Int,
        windowBounds: Rect? = null
    ): Boolean {
        val wb = resolveBounds(windowBounds, screenWidth, screenHeight)
        val topBarBottom = wb.top + (wb.height() * 0.22f).toInt()
        val hasReelsTitle = nodes.any { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            (l == "reels" || l == "vidéos" || l == "videos" || l == "publication" || l == "publications") &&
                snap.bounds.top <= topBarBottom
        }
        if (hasReelsTitle) return true

        val hasLikeOrUnlike = findInstagramLikeButton(nodes, screenWidth, screenHeight, wb) != null ||
            isAlreadyLikedOnInstagram(nodes, screenHeight, wb)
        val hasProfileMessage = findProfileMessageButton(nodes, screenHeight, wb) != null
        return hasLikeOrUnlike && !hasProfileMessage
    }

    fun hasInstagramTopLoadingBar(
        root: AccessibilityNodeInfo?,
        screenWidth: Int,
        screenHeight: Int,
        density: Float,
        windowBounds: Rect? = null
    ): Boolean {
        if (root == null) return false
        val wb = resolveBounds(windowBounds, screenWidth, screenHeight)
        val maxProgressTop = wb.top + (wb.height() * 0.16f).toInt()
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

                    val isStaticDivider = vid.contains("divider") || vid.contains("separator") ||
                        vid.contains("border") || vid.contains("shadow") || vid.contains("indicator")
                    if (!isStaticDivider && rect.top in wb.top..maxProgressTop && w > 4 && h > 0) {
                        val range = runCatching { node.rangeInfo }.getOrNull()
                        val isCompleteProgress = range != null && range.max > 0f && range.current >= range.max
                        val isProgressClass = cls.contains("progressbar") && h <= maxProgressHeight && !isCompleteProgress
                        val isLoadingViewId = (vid.contains("progress_bar") || vid.contains("progressbar") ||
                            vid.contains("loading_bar") || vid.contains("page_loading") ||
                            vid.contains("loader") || vid.contains("buffering")) &&
                            h <= maxProgressHeight && !isCompleteProgress
                        if (isProgressClass || isLoadingViewId) {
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
        screenHeight: Int,
        windowBounds: Rect? = null
    ): ScreenNodeSnapshot? {
        val wb = resolveBounds(windowBounds, screenWidth, screenHeight)
        val minCenterY = wb.top + (wb.height() * 0.06f).toInt()
        val maxBottom = wb.top + (wb.height() * 0.99f).toInt()
        val maxNodeHeight = (wb.height() * 0.25f).toInt()

        fun isExcludedUnlikeOrOther(l: String): Boolean {
            return l.contains("je n'aime plus") || l.contains("je naime plus") ||
                l.contains("je n'adore plus") || l.contains("je nadore plus") ||
                l.contains("unlike") || l.contains("ne plus aimer") || l.contains("ne plus adorer") ||
                l.contains("retirer la mention j'aime") || l.contains("retirer j'aime") ||
                l.contains("supprimer la mention j'aime") || l.contains("supprimer j'aime") ||
                l.contains("retirer la mention j'adore") || l.contains("retirer j'adore") ||
                l.contains("supprimer la mention j'adore") || l.contains("supprimer j'adore") ||
                l.contains("retirer la mention jadore") || l.contains("retirer jadore") ||
                l.contains("supprimer la mention jadore") || l.contains("supprimer jadore") ||
                l.contains("comment") || l.contains("partag") || l.contains("share") ||
                l.contains("enregistr") || l.contains("save") || l.contains("bookmark") ||
                l.contains("republi") || l.contains("repost") || l.contains("whatsapp") ||
                l.contains("suivre") || l.contains("follow") ||
                l.contains("notification") || l.contains("profil") || l.contains("profile") ||
                l.contains("sur instagram") || l.contains("confirmez") || l.contains("vérifier") ||
                l.contains("verifier")
        }

        fun likeRank(snap: ScreenNodeSnapshot): Int? {
            if (snap.bounds.centerY() < minCenterY || snap.bounds.bottom > maxBottom) return null
            if (snap.bounds.top < wb.top + (wb.height() * 0.03f).toInt()) return null
            if (snap.bounds.width() < 16 || snap.bounds.height() !in 14..maxNodeHeight) return null
            if (snap.isSelected) return null

            val t = norm(snap.text).lowercase()
            val d = norm(snap.contentDesc).lowercase()
            val l = norm(snap.combinedLabel).lowercase()
            val vid = snap.viewId.lowercase()

            if (isExcludedUnlikeOrOther(l)) return null
            if (t == "adoré" || d == "adoré" || t == "adorée" || d == "adorée" ||
                t == "aimé" || d == "aimé" || t == "aimée" || d == "aimée" ||
                t == "liked" || d == "liked"
            ) {
                return null
            }

            val isPureCounter = l.isNotEmpty() && l.first().isDigit() &&
                !l.contains("j'adore") && !l.contains("jadore") && !l.contains("adore") &&
                !l.contains("j'aime") && !l.contains("jaime") && !l.contains("aime") &&
                !l.contains("like")
            if (isPureCounter) return null

            val isExactJadore = t == "j'adore" || d == "j'adore" ||
                t == "jadore" || d == "jadore" ||
                t == "adorer" || d == "adorer" ||
                t == "adore" || d == "adore"
            if (isExactJadore) return 0

            val isExactOtherLike = t == "j'aime" || d == "j'aime" ||
                t == "jaime" || d == "jaime" ||
                t == "aimer" || d == "aimer" ||
                t == "aime" || d == "aime" ||
                t == "like" || d == "like" ||
                t == "heart" || d == "heart" ||
                t == "coeur" || d == "coeur" ||
                t == "cœur" || d == "cœur" ||
                t == "me gusta" || d == "me gusta" ||
                t == "curtir" || d == "curtir"
            if (isExactOtherLike) return 1

            val isLikeViewId = (vid.contains("like_button") || vid.contains("clips_like") ||
                vid.contains("ufi_like") || vid.contains("heart")) &&
                !vid.contains("count") &&
                !vid.contains("likers")
            if (isLikeViewId) return 2

            val hasLikePhrase = { s: String ->
                s.length <= 42 &&
                    (s.contains("j'adore") || s.contains("jadore") ||
                        s.contains("mention j'adore") || s.contains("bouton j'adore") ||
                        s.contains("adorer ") ||
                        s.contains("j'aime") || s.contains("jaime") ||
                        s.contains("mention j'aime") || s.contains("aimer ") ||
                        s.contains("bouton j'aime") || s.contains("like ") ||
                        s.contains("heart")) &&
                    !s.contains("par ") &&
                    !s.contains("personne") &&
                    !s.contains("aimez-la") &&
                    !s.contains("aimez la")
            }
            if (hasLikePhrase(d) || hasLikePhrase(t)) return 3

            return null
        }

        return nodes
            .mapNotNull { snap -> likeRank(snap)?.let { rank -> snap to rank } }
            .sortedWith(
                compareBy<Pair<ScreenNodeSnapshot, Int>>(
                    { it.second },
                    { !it.first.isClickable },
                    { it.first.bounds.width().toLong() * it.first.bounds.height().toLong() },
                    { it.first.bounds.top }
                )
            )
            .firstOrNull()
            ?.first
    }

    fun findReelsHeartFallbackPoint(
        nodes: List<ScreenNodeSnapshot>,
        screenWidth: Int,
        screenHeight: Int,
        density: Float,
        windowBounds: Rect? = null
    ): Pair<Pair<Int, Int>, ScreenNodeSnapshot?>? {
        val wb = resolveBounds(windowBounds, screenWidth, screenHeight)
        val railMinX = wb.left + (wb.width() * 0.75f).toInt()
        val railMinY = wb.top + (wb.height() * 0.08f).toInt()
        val unanchoredMinY = wb.top + (wb.height() * 0.13f).toInt()
        val railMaxY = wb.top + (wb.height() * 0.86f).toInt()

        // 1. Locate the topmost right-rail numeric counter (e.g. "16.6 K", "193 K")
        val countRegex = Regex("^[0-9][0-9.,\\s]*[kKmM]?$")
        val rightCounters = nodes
            .filter { snap ->
                val l = norm(snap.combinedLabel)
                snap.bounds.centerX() >= railMinX &&
                    snap.bounds.top >= wb.top + (wb.height() * 0.10f).toInt() &&
                    snap.bounds.centerY() in (wb.top + (wb.height() * 0.11f).toInt())..(wb.top + (wb.height() * 0.84f).toInt()) &&
                    l.isNotEmpty() &&
                    countRegex.matches(l)
            }
            .sortedBy { it.bounds.top }
        val isExplicitReelsTitle = nodes.any { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            (l == "reels" || l == "vidéos" || l == "videos") &&
                snap.bounds.top <= wb.top + (wb.height() * 0.22f).toInt()
        }
        // Only trust the right-edge heart heuristic when we clearly see a Reels vertical action rail (>=2 counters) or explicit Reels title.
        if (rightCounters.size >= 2 || isExplicitReelsTitle) {
            val topCounter = rightCounters.firstOrNull()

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
                    snap.bounds.width() in 18..(wb.width() * 0.24f).toInt() &&
                    snap.bounds.height() in 18..(wb.height() * 0.14f).toInt() &&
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
        }

        // 4. Bottom-bar post fallback (when J'adore moved below the image/video next to Comment & Share!)
        val bottomMinY = wb.top + (wb.height() * 0.25f).toInt()
        val bottomMaxY = wb.top + (wb.height() * 0.98f).toInt()
        val commentIcon = nodes.firstOrNull { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            val d = norm(snap.contentDesc).lowercase()
            snap.bounds.centerY() in bottomMinY..bottomMaxY &&
                snap.bounds.width() in 16..(wb.width() * 0.22f).toInt() &&
                snap.bounds.height() in 16..(wb.height() * 0.12f).toInt() &&
                snap.bounds.centerX() in (wb.left + (wb.width() * 0.12f).toInt())..(wb.left + (wb.width() * 0.65f).toInt()) &&
                (d == "commenter" || d == "comment" || d.startsWith("commenter") || l == "commenter" || l == "comment")
        }
        if (commentIcon != null) {
            val leftIcon = nodes
                .filter { snap ->
                    val l = norm(snap.combinedLabel).lowercase()
                    snap.bounds.centerX() < commentIcon.bounds.left + 8 &&
                        snap.bounds.centerX() >= wb.left &&
                        kotlin.math.abs(snap.bounds.centerY() - commentIcon.bounds.centerY()) <= (36 * density).toInt() &&
                        snap.bounds.width() in 16..(wb.width() * 0.20f).toInt() &&
                        snap.bounds.height() in 16..(wb.height() * 0.12f).toInt() &&
                        !l.contains("comment") && !l.contains("partag") && !l.contains("share") &&
                        !l.contains("enregistr") && !l.contains("save") &&
                        !l.contains("je n'adore plus") && !l.contains("je n'aime plus") && !l.contains("unlike")
                }
                .sortedByDescending { it.bounds.centerX() }
                .firstOrNull()
            if (leftIcon != null) {
                return (leftIcon.tapX to leftIcon.tapY) to leftIcon
            }
            val estX = (commentIcon.bounds.left - (28 * density).toInt()).coerceAtLeast(wb.left + (20 * density).toInt())
            return (estX to commentIcon.tapY) to null
        }

        return null
    }

    fun isAlreadyLikedOnInstagram(
        nodes: List<ScreenNodeSnapshot>,
        screenHeight: Int,
        windowBounds: Rect? = null
    ): Boolean {
        val wb = resolveBounds(windowBounds, 1080, screenHeight)
        val minCenterY = wb.top + (wb.height() * 0.08f).toInt()
        val maxBottom = wb.top + (wb.height() * 0.96f).toInt()

        return nodes.any { snap ->
            if (snap.bounds.centerY() < minCenterY || snap.bounds.bottom > maxBottom) return@any false
            val t = norm(snap.text).lowercase()
            val d = norm(snap.contentDesc).lowercase()
            val vid = snap.viewId.lowercase()

            val byLabel = t == "je n'adore plus" || d == "je n'adore plus" ||
                t.startsWith("je n'adore plus") || d.startsWith("je n'adore plus") ||
                t == "je nadore plus" || d == "je nadore plus" ||
                t.contains("ne plus adorer") || d.contains("ne plus adorer") ||
                t.contains("retirer la mention j'adore") || d.contains("retirer la mention j'adore") ||
                t.contains("retirer j'adore") || d.contains("retirer j'adore") ||
                t.contains("supprimer la mention j'adore") || d.contains("supprimer la mention j'adore") ||
                t.contains("supprimer j'adore") || d.contains("supprimer j'adore") ||
                t.contains("retirer la mention jadore") || d.contains("retirer la mention jadore") ||
                t.contains("retirer jadore") || d.contains("retirer jadore") ||
                t.contains("supprimer la mention jadore") || d.contains("supprimer la mention jadore") ||
                t.contains("supprimer jadore") || d.contains("supprimer jadore") ||
                t == "adoré" || d == "adoré" ||
                t == "adorée" || d == "adorée" ||
                t == "adoree" || d == "adoree" ||
                t == "je n'aime plus" || d == "je n'aime plus" ||
                t.startsWith("je n'aime plus") || d.startsWith("je n'aime plus") ||
                t == "je naime plus" || d == "je naime plus" ||
                t == "ne plus aimer" || d == "ne plus aimer" ||
                t.contains("ne plus aimer") || d.contains("ne plus aimer") ||
                t.contains("retirer la mention j'aime") || d.contains("retirer la mention j'aime") ||
                t.contains("retirer j'aime") || d.contains("retirer j'aime") ||
                t.contains("supprimer la mention j'aime") || d.contains("supprimer la mention j'aime") ||
                t.contains("supprimer j'aime") || d.contains("supprimer j'aime") ||
                t == "aimé" || d == "aimé" ||
                t == "aimée" || d == "aimée" ||
                t == "unlike" || d == "unlike" ||
                t == "liked" || d == "liked" ||
                d.startsWith("unlike ")

            val bySelectedId = (vid.contains("like_button") || vid.contains("clips_like") ||
                vid.contains("ufi_like") || vid.contains("heart")) &&
                !vid.contains("count") &&
                !vid.contains("likers") &&
                snap.isSelected

            byLabel || bySelectedId
        }
    }

    fun isInstagramProfileHeaderVisible(nodes: List<ScreenNodeSnapshot>): Boolean {
        return nodes.any { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            l.contains("publications") ||
                l.contains("publicati") ||
                l.contains("abonnés") ||
                l.contains("abonnes") ||
                l.contains("abonnements") ||
                l.contains("abonn") ||
                l.contains("followers") ||
                l.contains("following") ||
                l.contains("posts")
        }
    }

    fun hasSuggestionsSectionVisible(
        nodes: List<ScreenNodeSnapshot>,
        screenHeight: Int,
        windowBounds: Rect? = null
    ): Boolean {
        val wb = resolveBounds(windowBounds, 1080, screenHeight)
        val minY = wb.top + (wb.height() * 0.25f).toInt()
        return nodes.any { snap ->
            if (snap.bounds.top < minY) return@any false
            val l = norm(snap.combinedLabel).lowercase()
            l.contains("suggestions pour vous") ||
                l.contains("suggested for you") ||
                l.contains("découvrir des personnes") ||
                l.contains("discover people") ||
                l.contains("membres similaires") ||
                l == "suggestions"
        }
    }

    private fun findSuggestionsBoundaryTop(
        nodes: List<ScreenNodeSnapshot>,
        screenHeight: Int,
        windowBounds: Rect? = null
    ): Int {
        val wb = resolveBounds(windowBounds, 1080, screenHeight)
        val minY = wb.top + (wb.height() * 0.28f).toInt()
        val maxLabelHeight = (wb.height() * 0.14f).toInt()
        return nodes
            .filter { it.bounds.top >= minY && it.bounds.height() <= maxLabelHeight }
            .firstOrNull { snap ->
                val l = norm(snap.combinedLabel).lowercase()
                l.contains("suggestions pour vous") ||
                    l.contains("suggested for you") ||
                    l.contains("découvrir des personnes") ||
                    l.contains("discover people") ||
                    l.contains("membres similaires") ||
                    l == "suggestions"
            }?.bounds?.top ?: (wb.top + (wb.height() * 0.94f).toInt())
    }

    private fun findProfileMessageButton(
        nodes: List<ScreenNodeSnapshot>,
        screenHeight: Int,
        windowBounds: Rect? = null
    ): ScreenNodeSnapshot? {
        val wb = resolveBounds(windowBounds, 1080, screenHeight)
        val minTop = wb.top + (wb.height() * 0.07f).toInt()
        val maxBottom = wb.top + (wb.height() * 0.78f).toInt()
        val maxBtnHeight = (wb.height() * 0.14f).toInt()
        val sidebarCutoffX = wb.left + (wb.width() * 0.22f).toInt()
        val isDesktop = isDesktopPrSocialLayout(nodes, wb.width(), screenHeight, wb)
        return nodes.firstOrNull { snap ->
            val t = norm(snap.text).lowercase()
            val d = norm(snap.contentDesc).lowercase()
            val isMsg = t == "message" || d == "message" ||
                t == "contacter" || d == "contacter"
            val notSidebar = !isDesktop || snap.bounds.centerX() > sidebarCutoffX
            isMsg &&
                notSidebar &&
                snap.bounds.top >= minTop &&
                snap.bounds.bottom <= maxBottom &&
                snap.bounds.width() >= 24 &&
                snap.bounds.height() in 16..maxBtnHeight
        }
    }

    private fun stripFollowDecorations(raw: String): String {
        return norm(raw)
            .lowercase()
            .trim(' ', '+', '✓', '✔', '▾', '▼', '⌄', '›', '>', '»', '•', '.', ',', ':', '!', '·', '—', '–', '-')
            .replace(whitespaceRegex, " ")
            .trim()
    }

    private fun isProfileStatsCounterLabel(raw: String): Boolean {
        val v = stripFollowDecorations(raw)
        return v.contains("abonnés") ||
            v.contains("abonnes") ||
            v.contains("abonnements") ||
            v.contains("followers") ||
            v.contains("publications") ||
            v.contains("posts") ||
            v.contains("suivi par") ||
            v.contains("followed by") ||
            v.contains("suivi(e)s") ||
            v == "suivis"
    }

    private fun isOnStatsHeaderRow(
        snap: ScreenNodeSnapshot,
        nodes: List<ScreenNodeSnapshot>,
        windowHeight: Int
    ): Boolean {
        val rowTolerance = (windowHeight * 0.055f).toInt().coerceAtLeast(18)
        return nodes.any { other ->
            if (other === snap) return@any false
            if (kotlin.math.abs(other.bounds.centerY() - snap.bounds.centerY()) > rowTolerance) {
                return@any false
            }
            val l = stripFollowDecorations(other.combinedLabel)
            l == "followers" || l == "posts" || l == "publications" ||
                l == "abonnés" || l == "abonnes" ||
                l.endsWith(" followers") || l.endsWith(" posts") ||
                l.endsWith(" abonnés") || l.endsWith(" abonnes") ||
                l.endsWith(" publications")
        }
    }

    fun findInstagramFollowButton(
        nodes: List<ScreenNodeSnapshot>,
        screenWidth: Int,
        screenHeight: Int,
        windowBounds: Rect? = null
    ): ScreenNodeSnapshot? {
        val wb = resolveBounds(windowBounds, screenWidth, screenHeight)
        val minTop = wb.top + (wb.height() * 0.03f).toInt()
        val suggestionTop = findSuggestionsBoundaryTop(nodes, screenHeight, wb)
        val maxBottom = minOf(wb.top + (wb.height() * 0.95f).toInt(), suggestionTop)
        val messageBtn = findProfileMessageButton(nodes, screenHeight, wb)

        fun matchesExactFollow(v: String): Int? = when (v) {
            "suivre", "suivre en retour" -> 0
            "follow", "follow back" -> 1
            "s'abonner", "sabonner", "s'abonne", "sabonne",
            "s'abonner en retour", "sabonner en retour",
            "s'abonne en retour", "sabonne en retour",
            "seguir", "seguir de volta" -> 2
            else -> null
        }

        fun matchesPrefixFollow(v: String, maxLen: Int): Boolean {
            if (v.length > maxLen) return false
            if (v.contains("suivez") || v.contains("par ") || v.contains("by ")) return false
            return v.startsWith("suivre ") ||
                v.startsWith("s'abonner ") ||
                v.startsWith("sabonner ") ||
                v.startsWith("s'abonne ") ||
                v.startsWith("sabonne ") ||
                v.startsWith("follow ") ||
                v.startsWith("seguir ")
        }

        fun baseFollowRank(snap: ScreenNodeSnapshot): Int? {
            val t = stripFollowDecorations(snap.text)
            val d = stripFollowDecorations(snap.contentDesc)
            val l = stripFollowDecorations(snap.combinedLabel)
            if (t.isEmpty() && d.isEmpty() && l.isEmpty()) return null
            if (isProfileStatsCounterLabel(l) || l.contains("following")) return null
            if (l.contains("abonné à") || l.contains("abonne à") || l.contains("abonne a")) return null

            val exactRank = listOfNotNull(
                matchesExactFollow(t),
                matchesExactFollow(d),
                matchesExactFollow(l)
            ).minOrNull()
            val prefixFollow = matchesPrefixFollow(d, 48) ||
                matchesPrefixFollow(t, 32) ||
                matchesPrefixFollow(l, 42)

            val rank = when {
                exactRank != null -> exactRank
                prefixFollow -> 3
                else -> return null
            }

            if (snap.bounds.centerY() < minTop || snap.bounds.centerY() > maxBottom) return null
            if (snap.bounds.width() < 16 || snap.bounds.height() < 12) return null
            if (snap.bounds.height() > (wb.height() * 0.22f).toInt()) return null
            return rank
        }

        val allMatches = nodes.mapNotNull { snap -> baseFollowRank(snap)?.let { rank -> snap to rank } }
        if (allMatches.isEmpty()) return null

        // First pass: prefer a follow button aligned horizontally left of the profile "Message" button
        if (messageBtn != null) {
            val alignedWithMessage = allMatches.filter { (snap, _) ->
                val sameRow = kotlin.math.abs(snap.bounds.centerY() - messageBtn.bounds.centerY()) <= (wb.height() * 0.16f)
                val leftOfMessage = snap.bounds.centerX() < messageBtn.bounds.centerX()
                sameRow && leftOfMessage
            }
            if (alignedWithMessage.isNotEmpty()) {
                return alignedWithMessage.sortedWith(
                    compareBy<Pair<ScreenNodeSnapshot, Int>>(
                        { it.second },
                        { !it.first.isClickable },
                        { it.first.bounds.top }
                    )
                ).first().first
            }
        }

        // Second pass fallback: accept the topmost main profile Follow button above Suggestions
        // (guards against stray "Message" nav tabs or wrapped Desktop/split-screen buttons!)
        val safePositionMatches = allMatches.filter { (snap, _) ->
            snap.bounds.centerX() <= wb.left + (wb.width() * 0.90f) ||
                snap.bounds.width() >= (wb.width() * 0.20f)
        }.ifEmpty { allMatches }

        return safePositionMatches
            .sortedWith(
                compareBy<Pair<ScreenNodeSnapshot, Int>>(
                    { it.first.bounds.top / 48 },
                    { it.second },
                    { !it.first.isClickable }
                )
            )
            .firstOrNull()
            ?.first
    }

    fun isAlreadyFollowingOnInstagram(
        nodes: List<ScreenNodeSnapshot>,
        screenWidth: Int,
        screenHeight: Int,
        windowBounds: Rect? = null
    ): Boolean {
        val wb = resolveBounds(windowBounds, screenWidth, screenHeight)
        val minTop = wb.top + (wb.height() * 0.03f).toInt()
        val suggestionTop = findSuggestionsBoundaryTop(nodes, screenHeight, wb)
        val maxBottom = minOf(wb.top + (wb.height() * 0.95f).toInt(), suggestionTop)
        val messageBtn = findProfileMessageButton(nodes, screenHeight, wb)

        fun isFollowingToken(s: String): Boolean {
            val v = stripFollowDecorations(s)
            if (v.isEmpty() || v.length > 34) return false
            // Never treat stat counters ("Following 123", "Abonnés", "Suivi par ...") as already-followed buttons
            if (v.any { it.isDigit() } || isProfileStatsCounterLabel(v)) return false
            val exact = v == "suivi(e)" || v == "suivi" || v == "suivie" ||
                v == "abonné(e)" || v == "abonne(e)" ||
                v == "abonné" || v == "abonne" || v == "abonnée" || v == "abonnee" ||
                v == "demandé(e)" || v == "demande(e)" ||
                v == "demandé" || v == "demande" || v == "demandée" || v == "demandee" ||
                v == "following" || v == "requested" ||
                v == "siguiendo" || v == "seguindo"
            if (exact) return true

            val prefixes = listOf(
                "suivi(e) ", "abonné(e) ", "abonne(e) ",
                "demandé(e) ", "demande(e) ", "following "
            )
            val matchedPrefix = prefixes.firstOrNull { v.startsWith(it) } ?: return false
            val rest = v.removePrefix(matchedPrefix).trim()
            return rest.startsWith("@") ||
                rest == "menu" || rest == "options" ||
                rest == "bouton" || rest == "button" ||
                rest == "le compte" || rest == "ce compte" ||
                rest == "this account" || rest == "ouvrir le menu"
        }

        val matches = nodes.filter { snap ->
            if (snap.bounds.centerY() < minTop || snap.bounds.centerY() > maxBottom) return@filter false
            if (snap.bounds.width() < 18 || snap.bounds.height() < 12) return@filter false
            if (snap.bounds.height() > (wb.height() * 0.22f).toInt()) return@filter false

            val matched = isFollowingToken(snap.text) ||
                isFollowingToken(snap.contentDesc) ||
                isFollowingToken(snap.combinedLabel)
            if (!matched) return@filter false

            // Guard against English/mixed stat header row: "Posts | Followers | Following"
            val normText = stripFollowDecorations(snap.combinedLabel)
            if ((normText == "following" || normText == "abonnements" || normText == "suivis") &&
                isOnStatsHeaderRow(snap, nodes, wb.height())
            ) {
                return@filter false
            }
            true
        }
        if (matches.isEmpty()) return false

        if (messageBtn != null) {
            val aligned = matches.any { snap ->
                val sameRow = kotlin.math.abs(snap.bounds.centerY() - messageBtn.bounds.centerY()) <= (wb.height() * 0.16f)
                val leftOfMessage = snap.bounds.centerX() < messageBtn.bounds.centerX()
                sameRow && leftOfMessage
            }
            if (aligned) return true
        }

        return matches.any { snap ->
            snap.bounds.centerX() <= wb.left + (wb.width() * 0.90f) ||
                snap.bounds.width() >= (wb.width() * 0.20f)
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
            val l = norm(it.combinedLabel).lowercase()
            l.contains("ouvrir avec") || l.contains("open with") || l.contains("toujours") || l.contains("une seule fois")
        }
        if (!hasChooser) return null
        // Prefer Instagram Lite first, then full Instagram app; never tap dialog title or browser!
        return nodes.firstOrNull { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            l.contains("instagram lite") &&
                !l.contains("ouvrir avec") &&
                !l.contains("open with") &&
                l.length <= 36
        } ?: nodes.firstOrNull { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            (l == "instagram" || l.startsWith("instagram ")) &&
                !l.contains("ouvrir avec") &&
                !l.contains("open with") &&
                !l.contains("chrome") &&
                !l.contains("via") &&
                l.length <= 36
        }
    }

    fun findAppChooserVia(nodes: List<ScreenNodeSnapshot>): ScreenNodeSnapshot? {
        val hasChooser = nodes.any {
            val l = norm(it.combinedLabel).lowercase()
            l.contains("ouvrir avec") || l.contains("open with") || l.contains("toujours") || l.contains("une seule fois")
        }
        if (!hasChooser) return null
        return nodes.firstOrNull { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            (l == "via" || l == "via browser" || l == "navigateur via" || l.startsWith("via ")) &&
                !l.contains("ouvrir avec") &&
                !l.contains("open with") &&
                !l.contains("instagram") &&
                !l.contains("chrome") &&
                l.length <= 36
        }
    }

    fun getBrowserUrlBarText(
        nodes: List<ScreenNodeSnapshot>,
        screenHeight: Int,
        windowBounds: Rect? = null
    ): String {
        val wb = resolveBounds(windowBounds, 1080, screenHeight)
        val maxTop = wb.top + (wb.height() * 0.24f).toInt()
        val bottomToolbarMinTop = wb.top + (wb.height() * 0.80f).toInt()
        return nodes
            .firstOrNull { snap ->
                val vid = snap.viewId.lowercase()
                val l = norm(snap.combinedLabel).lowercase()
                val isExplicitUrlId = vid.contains("url_bar") ||
                    vid.contains("location_bar") ||
                    vid.contains("url_field") ||
                    vid.contains("omnibox") ||
                    vid.contains("address") ||
                    vid.contains("toolbar_url")
                val inTopZone = snap.bounds.top >= wb.top - 20 && snap.bounds.top <= maxTop
                val inBottomToolbarZone = snap.bounds.top >= bottomToolbarMinTop && snap.bounds.bottom <= wb.bottom + 20
                val looksLikeDomain = l.length <= 120 && (l.contains("pr.social") || l.contains("instagram.com"))
                (isExplicitUrlId && (inTopZone || inBottomToolbarZone)) ||
                    ((inTopZone || inBottomToolbarZone) && looksLikeDomain)
            }
            ?.let { norm(it.combinedLabel).lowercase() }
            .orEmpty()
    }

    fun isBrowserOnInstagramWebPage(
        nodes: List<ScreenNodeSnapshot>,
        screenHeight: Int,
        windowBounds: Rect? = null
    ): Boolean {
        val url = getBrowserUrlBarText(nodes, screenHeight, windowBounds)
        if (url.contains("pr.social")) return false
        if (url.contains("instagram.com")) return true
        if (isOnPrSocialPage(nodes)) return false

        val hasIgMarker = nodes.any { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            l == "instagram" ||
                l.contains("publications") ||
                l.contains("abonnés") ||
                l.contains("abonnes") ||
                l.contains("followers") ||
                l.contains("ouvrir l'application") ||
                l.contains("ouvrir dans l'app") ||
                l.contains("continuer sur le web") ||
                l.contains("utilisateur introuvable") ||
                l.contains("cette page n'est pas disponible")
        }
        val hasAction = nodes.any { snap ->
            val l = stripFollowDecorations(snap.combinedLabel)
            l == "suivre" || l == "suivre en retour" || l == "suivi(e)" || l == "suivi" || l == "suivie" ||
                l == "s'abonner" || l == "sabonner" || l == "s'abonne" || l == "sabonne" ||
                l == "s'abonner en retour" || l == "sabonner en retour" ||
                l == "abonné(e)" || l == "abonne(e)" || l == "abonné" || l == "abonne" || l == "abonnée" || l == "abonnee" ||
                l == "demandé" || l == "demande" || l == "demandé(e)" || l == "demande(e)" || l == "requested" ||
                l == "follow" || l == "follow back" || l == "following" ||
                l == "seguir" || l == "siguiendo" || l == "seguindo" ||
                l == "j'adore" || l == "jadore" || l == "je n'adore plus" || l == "je nadore plus" ||
                l == "ne plus adorer" ||
                l == "j'aime" || l == "jaime" || l == "like" ||
                l == "je n'aime plus" || l == "unlike" || l == "message"
        }
        return hasIgMarker && hasAction
    }

    fun findInstagramWebDismissPopupButton(
        nodes: List<ScreenNodeSnapshot>,
        screenHeight: Int = 2400,
        windowBounds: Rect? = null
    ): ScreenNodeSnapshot? {
        val wb = resolveBounds(windowBounds, 1080, screenHeight)
        val toolbarBottom = wb.top + (wb.height() * 0.14f).toInt()
        return nodes.pickTightestMatch { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            val vid = snap.viewId.lowercase()
            val isBrowserToolbarClose = snap.bounds.top < toolbarBottom ||
                vid.contains("toolbar") ||
                vid.contains("close_button")
            if (isBrowserToolbarClose && (l == "fermer" || l == "close")) {
                return@pickTightestMatch false
            }
            l.length <= 42 && (
                l == "pas maintenant" ||
                    l == "plus tard" ||
                    l == "non merci" ||
                    l == "not now" ||
                    l == "continuer sur le web" ||
                    l == "continuer dans le navigateur" ||
                    l == "refuser les cookies optionnels" ||
                    l == "fermer" ||
                    l == "close"
                )
        }
    }

    fun findBrowserTabSwitcherButton(
        nodes: List<ScreenNodeSnapshot>,
        screenWidth: Int,
        screenHeight: Int,
        windowBounds: Rect? = null
    ): ScreenNodeSnapshot? {
        val wb = resolveBounds(windowBounds, screenWidth, screenHeight)
        val minTop = wb.top - 20
        val maxBottom = wb.top + (wb.height() * 0.25f).toInt()
        val strictDigitMaxTop = wb.top + (wb.height() * 0.18f).toInt()
        val bottomToolbarMinTop = wb.top + (wb.height() * 0.80f).toInt()
        val minLeft = wb.left + (wb.width() * 0.60f).toInt()
        return nodes
            .mapNotNull { snap ->
                if (snap.bounds.centerX() < minLeft) return@mapNotNull null
                val inTopZone = snap.bounds.top >= minTop && snap.bounds.bottom <= maxBottom
                val inBottomToolbarZone = snap.bounds.top >= bottomToolbarMinTop && snap.bounds.bottom <= wb.bottom + 20
                val vid = snap.viewId.lowercase()
                val d = norm(snap.contentDesc).lowercase()
                val t = norm(snap.text).trim()
                val isTabCounterId = vid.contains("tab_counter") ||
                    vid.contains("counter_box") ||
                    vid.contains("tabs_button") ||
                    vid.contains("tab_switcher_button") ||
                    vid.contains("toggle_tab_switcher") ||
                    vid.contains("tab_button")
                val isTabDesc = d.contains("onglet") ||
                    d.contains("tabs") ||
                    d.contains("tab ") ||
                    d.contains("switch or close") ||
                    d.contains("changer d'onglet") ||
                    d.contains("open tabs")
                val isSafeDigit = inTopZone &&
                    snap.bounds.top <= strictDigitMaxTop &&
                    !vid.contains("webview") &&
                    !t.contains("$") && !t.contains("%") && !t.contains("€") &&
                    t.matches(Regex("^\\d{1,2}$")) &&
                    snap.bounds.width() <= (wb.width() * 0.18f).toInt()
                when {
                    (isTabCounterId || isTabDesc) && (inTopZone || inBottomToolbarZone) -> snap to 0
                    isSafeDigit -> snap to 1
                    else -> null
                }
            }
            .sortedWith(
                compareBy<Pair<ScreenNodeSnapshot, Int>>(
                    { it.second },
                    { !it.first.isClickable },
                    { it.first.bounds.width() * it.first.bounds.height() }
                )
            )
            .firstOrNull()?.first
    }

    fun findBrowserToolbarBackButton(
        nodes: List<ScreenNodeSnapshot>,
        screenWidth: Int,
        screenHeight: Int,
        windowBounds: Rect? = null
    ): ScreenNodeSnapshot? {
        val wb = resolveBounds(windowBounds, screenWidth, screenHeight)
        val maxBottom = wb.top + (wb.height() * 0.26f).toInt()
        val bottomToolbarMinTop = wb.top + (wb.height() * 0.80f).toInt()
        val maxRight = wb.left + (wb.width() * 0.28f).toInt()
        return nodes.firstOrNull { snap ->
            if (snap.bounds.centerX() > maxRight) return@firstOrNull false
            val inTopZone = snap.bounds.top >= wb.top - 20 && snap.bounds.bottom <= maxBottom
            val inBottomToolbarZone = snap.bounds.top >= bottomToolbarMinTop && snap.bounds.bottom <= wb.bottom + 20
            if (!inTopZone && !inBottomToolbarZone) return@firstOrNull false
            val vid = snap.viewId.lowercase()
            val d = norm(snap.contentDesc).lowercase()
            vid.contains("back_button") ||
                vid.contains("navigate_back") ||
                d == "retour" ||
                d == "back" ||
                d.contains("page précédente") ||
                d.contains("page precedente") ||
                d.contains("go back")
        }
    }

    fun parseBrowserTabCount(tabBtn: ScreenNodeSnapshot?): Int? {
        if (tabBtn == null) return null
        val match = Regex("(\\d{1,3})").find(tabBtn.combinedLabel) ?: return null
        return match.groupValues[1].toIntOrNull()
    }

    fun isBrowserTabTrayOpen(nodes: List<ScreenNodeSnapshot>): Boolean {
        return nodes.any { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            val vid = snap.viewId.lowercase()
            vid.contains("tab_tray") ||
                vid.contains("tab_switcher_list") ||
                vid.contains("tab_list_view") ||
                l.contains("fermer tous les onglets") ||
                l.contains("onglets ouverts") ||
                l.contains("open tabs") ||
                l.contains("close all tabs") ||
                l.contains("nouvel onglet privé") ||
                l.contains("nouvel onglet prive") ||
                l.contains("navigation privée") ||
                l.contains("fermer l'onglet") ||
                l.contains("close tab")
        }
    }

    fun findBrowserPrSocialTabInTray(nodes: List<ScreenNodeSnapshot>): ScreenNodeSnapshot? {
        return nodes.pickTightestMatch { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            !l.contains("fermer") &&
                !l.contains("close") &&
                !l.contains("supprimer") &&
                !l.contains("nouvel onglet") &&
                !l.contains("new tab") &&
                !l.contains("paramètres") &&
                !l.contains("settings") &&
                (l.contains("pr.social") || l.contains("tâches") || l.contains("taches"))
        }
    }

    fun findBrowserCloseInstagramTabInTray(
        nodes: List<ScreenNodeSnapshot>,
        screenHeight: Int,
        windowBounds: Rect? = null
    ): ScreenNodeSnapshot? {
        val wb = resolveBounds(windowBounds, 1080, screenHeight)
        val igCards = nodes.filter { snap ->
            val l = norm(snap.combinedLabel).lowercase()
            l.contains("instagram") && !l.contains("pr.social") &&
                snap.bounds.height() in 20..(wb.height() * 0.55f).toInt()
        }
        for (card in igCards) {
            val closeBtn = nodes.firstOrNull { snap ->
                val l = norm(snap.combinedLabel).lowercase()
                // Never tap "Fermer tous les onglets" / "Close all tabs"!
                if (l.contains("tous") || l.contains("all") || l.contains("tout fermer")) {
                    return@firstOrNull false
                }
                val isClose = l.contains("fermer l'onglet") ||
                    l.contains("close tab") ||
                    l.startsWith("fermer ") ||
                    l.startsWith("close ") ||
                    l == "fermer" ||
                    l == "close"
                val sameRowOrCard = kotlin.math.abs(snap.bounds.centerY() - card.bounds.centerY()) <= (wb.height() * 0.22f) &&
                    snap.bounds.centerX() >= card.bounds.left - 40
                isClose && sameRowOrCard
            }
            if (closeBtn != null) return closeBtn
        }
        return null
    }

    fun findChromeInRecents(nodes: List<ScreenNodeSnapshot>): ScreenNodeSnapshot? {
        return nodes.firstOrNull { snap ->
            val l = snap.combinedLabel.lowercase()
            l == "chrome" || l.contains("google chrome")
        }
    }

    fun findViaInRecents(nodes: List<ScreenNodeSnapshot>): ScreenNodeSnapshot? {
        return nodes.firstOrNull { snap ->
            val l = snap.combinedLabel.lowercase()
            l == "via" || l == "via browser" || l.contains("navigateur via")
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
