package com.example.automation

import android.graphics.Rect
import com.example.data.TaskKind

data class TaskRowMatch(
    val node: NodeSnap,
    val kind: TaskKind,
    val username: String?
)

object PrSocialFinder {
    private val usernameRegex = Regex("@([A-Za-z0-9._]{2,32})")
    private val igUrlUserRegex = Regex(
        """instagram\.com/(?:_u/)?([A-Za-z0-9._]{2,32})(?:[/?#.\s…·]|$)""",
        RegexOption.IGNORE_CASE
    )
    private val reservedHandles = setOf(
        "instagram", "p", "reel", "reels", "stories", "explore", "accounts", "about", "direct", "tv"
    )
    private val pauseTimerColonRegex = Regex("""(\d{1,2}):(\d{2})(?::(\d{2}))?""")
    private val pauseMinSecRegex = Regex("""(\d{1,3})\s*(?:min|minute|minutes|m)\b(?:\s*(\d{1,2})\s*(?:s|sec|seconde|secondes)?)?""", RegexOption.IGNORE_CASE)
    private val pauseSecOnlyRegex = Regex("""(\d{1,4})\s*(?:s|sec|seconde|secondes)\b""", RegexOption.IGNORE_CASE)
    private val pauseHourMinRegex = Regex("""(\d{1,2})\s*(?:h|heure|heures)\b(?:\s*(\d{1,2})\s*(?:min|m)?)?""", RegexOption.IGNORE_CASE)

    fun isOnPrSocial(nodes: List<NodeSnap>, urlText: String): Boolean {
        if (urlText.contains("pr.social")) return true
        return nodes.any { snap ->
            val l = TextNorm.foldAccents(snap.label)
            l == "pr.social" ||
                l.contains("abonnement sur instagram") ||
                l.contains("like sur instagram") ||
                l.contains("j'adore sur instagram") ||
                l.contains("verifier mon abonnement") ||
                l.contains("toutes les places sont prises") ||
                l.contains("tableau de bord") ||
                l.contains("comment fonctionne cette page") ||
                l == "classement" ||
                l == "mes taches" ||
                l == "portefeuille"
        }
    }

    /** Finds a left-sidebar navigation item in Desktop PR.social (Light Via & Dark Chrome). */
    fun findSidebarItem(nodes: List<NodeSnap>, itemKey: String, winBounds: Rect): NodeSnap? {
        val target = TextNorm.foldAccents(itemKey)
        val maxX = winBounds.left + (winBounds.width() * 0.45f).toInt()
        val minY = winBounds.top + (winBounds.height() * 0.04f).toInt()
        val maxY = winBounds.top + (winBounds.height() * 0.96f).toInt()
        val maxH = (winBounds.height() * 0.16f).toInt().coerceAtLeast(36)

        fun matchesItem(raw: String): Boolean {
            val l = TextNorm.foldAccents(raw)
            if (l.isEmpty() || l.length > 32) return false
            return when (target) {
                "taches" -> Regex("""^taches?(?:[\s·•\-:]*\(?\d+\)?)?$""").matches(l) || l == "tasks"
                "portefeuille" -> l == "portefeuille" || l == "mon portefeuille" ||
                    l.startsWith("portefeuille ") || l == "wallet" || l == "solde" || l == "balance"
                "classement" -> l == "classement" || l == "ranking" || l == "leaderboard"
                "mes taches" -> l == "mes taches"
                else -> l == target
            }
        }

        val matches = nodes.filter { snap ->
            if (snap.cx > maxX || snap.cy < minY || snap.cy > maxY) return@filter false
            if (snap.bounds.width() < 14 || snap.bounds.height() !in 10..maxH) return@filter false
            matchesItem(snap.text) || matchesItem(snap.contentDesc) || matchesItem(snap.label)
        }
        return matches.sortedWith(
            compareBy<NodeSnap>(
                { it.bounds.left / 24 },
                { !it.isClickable },
                { it.area }
            )
        ).firstOrNull()
    }

    /** True when currently viewing Classement / Portefeuille / Mes tâches / etc. instead of Tâches. */
    fun isOnOtherSection(nodes: List<NodeSnap>, winBounds: Rect): Boolean {
        if (isTaskPanelOpen(nodes)) return false
        val hasTaskList = nodes.any { snap ->
            val l = TextNorm.foldAccents(snap.label)
            l.contains("abonnement sur instagram") ||
                l.contains("like sur instagram") ||
                l.contains("commenter sur instagram") ||
                l.contains("les mieux payees") ||
                l.contains("autres reseaux") ||
                Regex("""^\d+\s+taches\b""").containsMatchIn(l)
        }
        if (hasTaskList) return false

        val minHeaderY = winBounds.top + (winBounds.height() * 0.04f).toInt()
        val maxHeaderY = winBounds.top + (winBounds.height() * 0.34f).toInt()
        val sidebarEdge = winBounds.left + (winBounds.width() * 0.24f).toInt()
        return nodes.any { snap ->
            if (snap.cx <= sidebarEdge || snap.bounds.top !in minHeaderY..maxHeaderY) return@any false
            val l = TextNorm.foldAccents(snap.label)
            l == "classement" || l == "portefeuille" || l == "mon portefeuille" ||
                l == "mes taches" || l == "tableau de bord" || l == "solde" ||
                l == "retrait" || l == "outils" || l == "parrainage" || l == "profil et securite"
        }
    }

    fun isTaskPanelOpen(nodes: List<NodeSnap>): Boolean {
        return nodes.any { snap ->
            val l = TextNorm.foldAccents(snap.label)
            l.startsWith("commencer") ||
                l.contains("verifier mon abonnement") ||
                l.contains("verifier mon j'aime") ||
                l.contains("verifier mon like") ||
                l.contains("toutes les places sont prises") ||
                l.contains("tache suivante") ||
                l.contains("ouvrez le profil et suivez") ||
                l.contains("confirmez votre abonnement") ||
                l.contains("annuler la tache") ||
                l.contains("le lien ne fonctionne pas") ||
                l.contains("en verification")
        }
    }

    /** Finds a clickable Instagram task row (Abonnement / Like only; skips Commenter). */
    fun findInstagramTaskRow(nodes: List<NodeSnap>, winBounds: Rect): TaskRowMatch? {
        val minX = winBounds.left + (winBounds.width() * 0.14f).toInt()
        val minY = winBounds.top + (winBounds.height() * 0.09f).toInt()
        val maxY = winBounds.top + (winBounds.height() * 0.96f).toInt()
        // When Via shows the right-side detail panel (3 columns), avoid tapping headers inside that panel!
        val hasRightPanel = nodes.any { snap ->
            snap.cx > winBounds.left + (winBounds.width() * 0.66f).toInt() && isPanelMarker(snap.label)
        }
        val maxX = if (hasRightPanel) {
            winBounds.left + (winBounds.width() * 0.68f).toInt()
        } else {
            winBounds.right
        }
        val maxRowHeight = (winBounds.height() * 0.24f).toInt().coerceAtLeast(120)

        val candidates = nodes.mapNotNull { snap ->
            if (snap.cx < minX || snap.cx > maxX || snap.cy < minY || snap.cy > maxY) return@mapNotNull null
            if (snap.bounds.height() > maxRowHeight || snap.bounds.width() < 40) return@mapNotNull null

            val l = TextNorm.foldAccents(snap.label)
            if (l.contains("commenter") || l.contains("commentaire") || l.contains("comment on")) return@mapNotNull null
            if (l.contains("ouvrir « mes taches »") || l.contains("en verification")) return@mapNotNull null

            val kind = when {
                l.contains("abonnement sur instagram") ||
                    l.contains("s'abonner sur instagram") ||
                    l.contains("sabonner sur instagram") ||
                    l.contains("follow on instagram") -> TaskKind.FOLLOW
                l.contains("like sur instagram") ||
                    l.contains("j'adore sur instagram") ||
                    l.contains("jadore sur instagram") ||
                    l.contains("j'aime sur instagram") ||
                    l.contains("jaime sur instagram") -> TaskKind.LIKE
                else -> return@mapNotNull null
            }

            // Look for @username right on this row or immediately below it
            val rowUser = extractHandleFromText(snap.label) ?: findNearbyUsername(nodes, snap)
            TaskRowMatch(snap, kind, rowUser)
        }

        return candidates.sortedWith(
            compareBy<TaskRowMatch>(
                { if (it.kind == TaskKind.FOLLOW) 0 else 1 },
                { it.node.bounds.top },
                { !it.node.isClickable },
                { it.node.area }
            )
        ).firstOrNull()
    }

    /** Finds the right-panel / modal region bounds to scope button & username searches cleanly. */
    private fun findPanelBounds(nodes: List<NodeSnap>, winBounds: Rect): Rect {
        val markers = nodes.filter { isPanelMarker(it.label) }
        if (markers.isEmpty()) return winBounds
        val isRightColumn = markers.all { it.cx >= winBounds.left + (winBounds.width() * 0.60f).toInt() }
        return if (isRightColumn) {
            Rect(
                winBounds.left + (winBounds.width() * 0.60f).toInt(),
                winBounds.top,
                winBounds.right,
                winBounds.bottom
            )
        } else {
            winBounds
        }
    }

    private fun isPanelMarker(raw: String): Boolean {
        val l = TextNorm.foldAccents(raw)
        return l.startsWith("commencer") ||
            l.contains("tache suivante") ||
            l.contains("verifier mon abonnement") ||
            l.contains("verifier mon j'aime") ||
            l.contains("toutes les places sont prises") ||
            l.contains("ouvrez le profil et suivez") ||
            l.contains("recompense") ||
            l.contains("places restantes") ||
            l.contains("annuler la tache") ||
            l.contains("le lien ne fonctionne pas") ||
            l.contains("en verification")
    }

    fun extractPanelTaskKind(nodes: List<NodeSnap>, winBounds: Rect): TaskKind {
        val panel = findPanelBounds(nodes, winBounds)
        val hasLike = nodes.any { snap ->
            panel.contains(snap.cx, snap.cy) && run {
                val l = TextNorm.foldAccents(snap.label)
                l.contains("like sur instagram") ||
                    l.contains("j'adore sur instagram") ||
                    l.contains("jadore sur instagram") ||
                    l.contains("j'aime sur instagram") ||
                    l.contains("jaime sur instagram") ||
                    l.contains("verifier mon j'aime") ||
                    l.contains("verifier mon like")
            }
        }
        return if (hasLike) TaskKind.LIKE else TaskKind.FOLLOW
    }

    /** Captures target @username from the panel subtitle (skipping the user's own COMPTE handle!). */
    fun extractPanelUsername(nodes: List<NodeSnap>, winBounds: Rect): String? {
        val panel = findPanelBounds(nodes, winBounds)
        val scoped = nodes.filter { panel.contains(it.cx, it.cy) }

        // 1. Prefer an explicit www.instagram.com/<user> link inside the panel
        val linkUser = scoped.firstNotNullOfOrNull { snap ->
            val clean = TextNorm.clean(snap.label)
            val m = igUrlUserRegex.find(clean) ?: return@firstNotNullOfOrNull null
            val candidate = m.groupValues[1].trimEnd('.', '/', '…')
            // Ignore truncated handles ending with ellipsis (e.g. "larevuedes...")
            if (clean.contains("instagram.com/$candidate…") || clean.contains("instagram.com/$candidate...")) {
                null
            } else {
                candidate.takeIf { it.length >= 2 && it.lowercase() !in reservedHandles }
            }
        }
        if (linkUser != null) return linkUser

        // 2. Find the "COMPTE" label to exclude the worker's own Instagram username
        val compteNode = scoped.firstOrNull { TextNorm.foldAccents(it.label) == "compte" }
        val headerNode = scoped.firstOrNull { snap ->
            val l = TextNorm.foldAccents(snap.label)
            l.contains("abonnement sur instagram") || l.contains("like sur instagram") ||
                l.contains("j'adore sur instagram") || l.contains("j'aime sur instagram")
        }

        // 3. Subtitle @username right below "Abonnement sur Instagram"
        if (headerNode != null) {
            val belowHeader = scoped
                .filter { snap ->
                    snap.bounds.top >= headerNode.bounds.top - 4 &&
                        snap.bounds.top <= headerNode.bounds.bottom + (winBounds.height() * 0.14f).toInt() &&
                        snap.label.contains("@") &&
                        (compteNode == null || kotlin.math.abs(snap.cy - compteNode.cy) > 12)
                }
                .sortedBy { it.bounds.top }
            for (snap in belowHeader) {
                val h = extractHandleFromText(snap.label)
                if (h != null) return h
            }
        }

        // 4. Fallback: first @handle in panel that is not right next to "COMPTE"
        return scoped
            .sortedBy { it.bounds.top }
            .firstNotNullOfOrNull { snap ->
                if (compteNode != null && snap.bounds.top in (compteNode.bounds.top - 6)..(compteNode.bounds.bottom + (winBounds.height() * 0.08f).toInt())) {
                    return@firstNotNullOfOrNull null
                }
                extractHandleFromText(snap.label)
            }
    }

    fun isAllPlacesTaken(nodes: List<NodeSnap>): Boolean {
        return nodes.any { snap ->
            val l = TextNorm.foldAccents(snap.label)
            l.contains("toutes les places sont prises") ||
                l.contains("derniere place") ||
                l.contains("deja pris") ||
                l.contains("no spots left")
        }
    }

    fun isVerifyingState(nodes: List<NodeSnap>, winBounds: Rect): Boolean {
        if (findStartButton(nodes, winBounds) != null ||
            findVerifyButton(nodes, winBounds) != null ||
            findInstagramLinkNode(nodes, winBounds) != null
        ) {
            return false
        }
        val panel = findPanelBounds(nodes, winBounds)
        return nodes.any { snap ->
            panel.contains(snap.cx, snap.cy) && run {
                val l = TextNorm.foldAccents(snap.label)
                l == "en verification" ||
                    l.contains("verification en cours") ||
                    l.contains("la recompense est ajoutee")
            }
        }
    }

    fun findStartButton(nodes: List<NodeSnap>, winBounds: Rect): NodeSnap? {
        val panel = findPanelBounds(nodes, winBounds)
        val maxH = (winBounds.height() * 0.24f).toInt().coerceAtLeast(48)

        fun matchesStart(raw: String): Boolean {
            val l = TextNorm.foldAccents(raw)
            if (l.isEmpty() || l.length > 42) return false
            if (l.startsWith("commencer par") || l.startsWith("commencer a ")) return false
            return l == "commencer" ||
                l == "start" ||
                l.startsWith("commencer ") ||
                l.startsWith("commencer·") ||
                l.startsWith("commencer•") ||
                l.startsWith("commencer-") ||
                l.startsWith("commencer|") ||
                l.startsWith("commencer$") ||
                (l.startsWith("commencer") && l.contains("$")) ||
                l.startsWith("start ") ||
                l.startsWith("start·") ||
                l.startsWith("start•")
        }

        return nodes
            .filter { snap ->
                panel.contains(snap.cx, snap.cy) &&
                    snap.bounds.width() >= 24 &&
                    snap.bounds.height() in 10..maxH &&
                    (matchesStart(snap.text) || matchesStart(snap.contentDesc) || matchesStart(snap.label))
            }
            .sortedWith(compareBy<NodeSnap>({ !it.isClickable }, { it.area }))
            .firstOrNull()
    }

    fun findNextTaskButton(nodes: List<NodeSnap>, winBounds: Rect): NodeSnap? {
        val panel = findPanelBounds(nodes, winBounds)
        return nodes
            .filter { snap ->
                panel.contains(snap.cx, snap.cy) && snap.bounds.height() in 18..(winBounds.height() * 0.16f).toInt() && run {
                    val l = TextNorm.foldAccents(snap.label).trimEnd('→', '>', ' ')
                    l == "tache suivante" || l.startsWith("tache suivante") || l == "next task"
                }
            }
            .sortedWith(compareBy<NodeSnap>({ !it.isClickable }, { it.area }))
            .firstOrNull()
    }

    fun findVerifyButton(nodes: List<NodeSnap>, winBounds: Rect): NodeSnap? {
        val panel = findPanelBounds(nodes, winBounds)
        return nodes
            .filter { snap ->
                panel.contains(snap.cx, snap.cy) && snap.bounds.height() in 18..(winBounds.height() * 0.16f).toInt() && run {
                    val l = TextNorm.foldAccents(snap.label)
                    l == "verifier mon abonnement" ||
                        l == "verifier mon j'aime" ||
                        l == "verifier mon like" ||
                        l == "verifier" ||
                        l == "verifie" ||
                        l == "confirmer mon abonnement" ||
                        l.startsWith("verifier mon ") ||
                        l == "verify"
                }
            }
            .sortedWith(compareBy<NodeSnap>({ !it.isClickable }, { it.area }))
            .firstOrNull()
    }

    /** Returns the Instagram link node inside the started task panel (caller taps left-center to avoid copy icon!). */
    fun findInstagramLinkNode(nodes: List<NodeSnap>, winBounds: Rect): NodeSnap? {
        val panel = findPanelBounds(nodes, winBounds)
        val toolbarCutoff = winBounds.top + (winBounds.height() * 0.10f).toInt()
        return nodes
            .filter { snap ->
                val vid = snap.viewId.lowercase()
                val isUrlBar = vid.contains("url_bar") || vid.contains("address") || vid.contains("omnibox") ||
                    vid.contains("location") || snap.bounds.top < toolbarCutoff
                if (isUrlBar || !panel.contains(snap.cx, snap.cy)) return@filter false
                if (snap.bounds.height() !in 16..(winBounds.height() * 0.14f).toInt()) return@filter false
                val l = TextNorm.clean(snap.label).lowercase()
                l.contains("www.instagram") ||
                    l.contains("www.instagr") ||
                    l.contains("instagram.com/")
            }
            .sortedWith(compareBy<NodeSnap>({ !it.isClickable }, { it.area }))
            .firstOrNull()
    }

    fun findCancelOrBrokenLinkButton(nodes: List<NodeSnap>, winBounds: Rect): NodeSnap? {
        val panel = findPanelBounds(nodes, winBounds)
        return nodes
            .filter { snap ->
                panel.contains(snap.cx, snap.cy) && run {
                    val l = TextNorm.foldAccents(snap.label)
                    l.contains("le lien ne fonctionne pas") || l.contains("annuler la tache")
                }
            }
            .sortedWith(compareBy<NodeSnap>({ !it.isClickable }, { it.area }))
            .firstOrNull()
    }

    fun detectProtectionPauseSeconds(nodes: List<NodeSnap>): Long? {
        val allText = nodes.joinToString(" | ") { TextNorm.foldAccents(it.label) }
        val hasPauseContext = allText.contains("proteger votre compte") ||
            allText.contains("protege votre compte") ||
            allText.contains("compte a rebours") ||
            allText.contains("temps de pause") ||
            allText.contains("tant de pause") ||
            allText.contains("en pause pour") ||
            allText.contains("limite atteinte") ||
            allText.contains("patientez avant")
        if (!hasPauseContext) return null

        // Look specifically at nodes near the pause message for a countdown duration
        for (snap in nodes) {
            val l = TextNorm.foldAccents(snap.label)
            if (l.length > 140) continue
            pauseTimerColonRegex.find(l)?.let { m ->
                val a = m.groupValues[1].toLongOrNull() ?: 0L
                val b = m.groupValues[2].toLongOrNull() ?: 0L
                val c = m.groupValues[3].toLongOrNull()
                return if (c != null) (a * 3600L + b * 60L + c) else (a * 60L + b)
            }
            pauseHourMinRegex.find(l)?.let { m ->
                val h = m.groupValues[1].toLongOrNull() ?: 0L
                val min = m.groupValues[2].toLongOrNull() ?: 0L
                if (h > 0L) return h * 3600L + min * 60L
            }
            pauseMinSecRegex.find(l)?.let { m ->
                val min = m.groupValues[1].toLongOrNull() ?: 0L
                val sec = m.groupValues[2].toLongOrNull() ?: 0L
                if (min > 0L) return min * 60L + sec
            }
            pauseSecOnlyRegex.find(l)?.let { m ->
                val sec = m.groupValues[1].toLongOrNull() ?: 0L
                if (sec >= 5L) return sec
            }
        }
        return 120L
    }

    private fun extractHandleFromText(raw: String): String? {
        val m = usernameRegex.find(TextNorm.clean(raw)) ?: return null
        val h = m.groupValues[1].trimEnd('.', '…')
        return h.takeIf { it.length >= 2 && it.lowercase() !in reservedHandles }
    }

    private fun findNearbyUsername(nodes: List<NodeSnap>, row: NodeSnap): String? {
        return nodes.firstNotNullOfOrNull { other ->
            if (other === row) return@firstNotNullOfOrNull null
            val closeVert = other.bounds.top >= row.bounds.top - 4 &&
                other.bounds.bottom <= row.bounds.bottom + 64 &&
                other.cx in (row.bounds.left - 16)..(row.bounds.right + 16)
            if (closeVert) extractHandleFromText(other.label) else null
        }
    }
}
