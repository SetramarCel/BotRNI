package com.example.automation

import android.graphics.Rect

object InstagramFinder {
    private val urlUserRegex = Regex(
        """instagram\.com/(?:_u/)?([A-Za-z0-9._]{2,32})(?:[/?#\s…·]|$)""",
        RegexOption.IGNORE_CASE
    )
    private val reservedPaths = setOf(
        "p", "reel", "reels", "stories", "explore", "accounts", "about",
        "direct", "tv", "legal", "privacy", "challenge", "login", "web", "_u"
    )
    private val countRegex = Regex("""^[0-9][0-9.,\s]*[kKmM]?$""")

    fun getUrlBarText(nodes: List<NodeSnap>, winBounds: Rect): String {
        val topBand = winBounds.top + (winBounds.height() * 0.22f).toInt()
        val bottomBand = winBounds.top + (winBounds.height() * 0.80f).toInt()
        return nodes
            .filter { snap ->
                val vid = snap.viewId.lowercase()
                val inBarZone = snap.bounds.top <= topBand || snap.bounds.bottom >= bottomBand
                val isBarId = vid.contains("url") || vid.contains("address") ||
                    vid.contains("omnibox") || vid.contains("location") || vid.contains("title")
                val looksLikeDomain = snap.label.contains("pr.social", ignoreCase = true) ||
                    snap.label.contains("instagram.com", ignoreCase = true)
                inBarZone && (isBarId || looksLikeDomain) && snap.label.length <= 180
            }
            .sortedByDescending { snap ->
                val vid = snap.viewId.lowercase()
                if (vid.contains("url") || vid.contains("omnibox") || vid.contains("address")) 2 else 1
            }
            .firstOrNull()
            ?.let { TextNorm.clean(it.label).lowercase() }
            .orEmpty()
    }

    fun extractUsernameFromUrl(url: String): String? {
        val m = urlUserRegex.find(url) ?: return null
        val user = m.groupValues[1].trimEnd('.', '/', '…')
        return user.takeIf { it.length >= 2 && it.lowercase() !in reservedPaths }
    }

    fun isOnInstagramPage(nodes: List<NodeSnap>, winBounds: Rect): Boolean {
        val url = getUrlBarText(nodes, winBounds)
        if (url.contains("pr.social")) return false
        if (url.contains("instagram.com")) return true
        if (PrSocialFinder.isOnPrSocial(nodes, url)) return false

        val hasIgMarker = nodes.any { snap ->
            val l = TextNorm.foldAccents(snap.label)
            l == "instagram" ||
                l.contains("publications") ||
                l.contains("abonnes") ||
                l.contains("abonnement(s)") ||
                l.contains("followers") ||
                l.contains("ouvrir l'application") ||
                l.contains("continuer sur le web") ||
                l.contains("utilisateur introuvable") ||
                l.contains("aucune publication pour le moment")
        }
        val hasAction = nodes.any { snap ->
            val l = TextNorm.key(snap.label)
            l == "suivre" || l == "s'abonner" || l == "sabonner" || l == "s'abonne" || l == "sabonne" ||
                l == "suivi(e)" || l == "suivi" || l == "suivie" ||
                l == "abonné(e)" || l == "abonne(e)" || l == "abonné" || l == "abonne" ||
                l == "demandé" || l == "demande" || l == "follow" || l == "following" ||
                l == "envoyer un message" || l == "message" ||
                l == "j'adore" || l == "jadore" || l == "j'aime" || l == "like"
        }
        return hasIgMarker && hasAction
    }

    fun isProfileHeaderVisible(nodes: List<NodeSnap>): Boolean {
        return nodes.any { snap ->
            val l = TextNorm.foldAccents(snap.label)
            l.contains("publications") ||
                l.contains("abonnes") ||
                l.contains("abonnement(s)") ||
                l.contains("followers") ||
                l.contains("posts")
        }
    }

    fun isExpectedProfileVisible(nodes: List<NodeSnap>, expectedUser: String, winBounds: Rect): Boolean {
        val target = expectedUser.lowercase().removePrefix("@").trim()
        if (target.length < 2) return true

        val urlUser = extractUsernameFromUrl(getUrlBarText(nodes, winBounds))
        if (urlUser != null) {
            if (urlUser.equals(target, ignoreCase = true)) return true
            if (urlUser.length >= 5 && target.startsWith(urlUser.lowercase())) return true
        }

        val maxHeaderY = winBounds.top + (winBounds.height() * 0.55f).toInt()
        val sidebarEdge = winBounds.left + (winBounds.width() * 0.14f).toInt()
        return nodes.any { snap ->
            if (snap.bounds.top > maxHeaderY || snap.cx < sidebarEdge) return@any false
            val l = TextNorm.clean(snap.label).lowercase()
            if (l.contains("instagram.com")) return@any false
            l == target ||
                l == "@$target" ||
                l.startsWith("$target ") ||
                l.startsWith("@$target ") ||
                (l.contains(target) && l.length <= target.length + 14) ||
                (target.length >= 6 && l.startsWith(target.take(6)))
        }
    }

    private fun findSuggestionsTop(nodes: List<NodeSnap>, winBounds: Rect): Int {
        val minY = winBounds.top + (winBounds.height() * 0.30f).toInt()
        return nodes.firstOrNull { snap ->
            snap.bounds.top >= minY && snap.bounds.height() <= (winBounds.height() * 0.14f).toInt() && run {
                val l = TextNorm.foldAccents(snap.label)
                l.contains("suggestions pour vous") ||
                    l.contains("suggested for you") ||
                    l.contains("decouvrir des personnes") ||
                    l.contains("discover people") ||
                    l == "suggestions"
            }
        }?.bounds?.top ?: (winBounds.top + (winBounds.height() * 0.96f).toInt())
    }

    private fun isStatsLabel(raw: String): Boolean {
        val l = TextNorm.foldAccents(raw)
        return l.contains("abonnes") ||
            l.contains("abonnements") ||
            l.contains("abonnement(s)") ||
            l.contains("followers") ||
            l.contains("publications") ||
            l.contains("posts") ||
            l.contains("suivi par") ||
            l.contains("followed by") ||
            l.contains("suivi(e)s") ||
            l == "suivis"
    }

    private fun isOnStatsHeaderRow(snap: NodeSnap, nodes: List<NodeSnap>, winHeight: Int): Boolean {
        val tol = (winHeight * 0.055f).toInt().coerceAtLeast(18)
        return nodes.any { other ->
            if (other === snap) return@any false
            if (kotlin.math.abs(other.cy - snap.cy) > tol) return@any false
            val l = TextNorm.foldAccents(other.label)
            l == "followers" || l == "posts" || l == "publications" ||
                l == "abonnes" || l.endsWith(" followers") || l.endsWith(" posts") ||
                l.endsWith(" abonnes") || l.endsWith(" publications")
        }
    }

    /** Matches BOTH "Envoyer un message" (Via Desktop!) and "Message" / "Contacter". */
    private fun findMessageButton(nodes: List<NodeSnap>, winBounds: Rect): NodeSnap? {
        val minY = winBounds.top + (winBounds.height() * 0.06f).toInt()
        val maxY = winBounds.top + (winBounds.height() * 0.78f).toInt()
        val sidebarEdge = winBounds.left + (winBounds.width() * 0.16f).toInt()
        val maxH = (winBounds.height() * 0.14f).toInt()

        return nodes.firstOrNull { snap ->
            if (snap.cy < minY || snap.cy > maxY || snap.cx < sidebarEdge) return@firstOrNull false
            if (snap.bounds.width() < 24 || snap.bounds.height() !in 14..maxH) return@firstOrNull false
            val l = TextNorm.foldAccents(snap.label)
            l == "envoyer un message" || l == "message" || l == "contacter" || l == "send message"
        }
    }

    /** ALWAYS prioritizes active Suivre / S'abonner / Sabonner / S'abonne / Follow buttons above Suggestions! */
    fun findFollowButton(nodes: List<NodeSnap>, winBounds: Rect): NodeSnap? {
        val minY = winBounds.top + (winBounds.height() * 0.04f).toInt()
        val maxY = minOf(winBounds.top + (winBounds.height() * 0.95f).toInt(), findSuggestionsTop(nodes, winBounds))
        val sidebarEdge = winBounds.left + (winBounds.width() * 0.10f).toInt()
        val maxH = (winBounds.height() * 0.22f).toInt()
        val msgBtn = findMessageButton(nodes, winBounds)

        fun exactRank(v: String): Int? = when (v) {
            "suivre", "suivre en retour" -> 0
            "s'abonner", "sabonner", "s'abonne", "sabonne",
            "s'abonner en retour", "sabonner en retour",
            "s'abonne en retour", "sabonne en retour" -> 1
            "follow", "follow back" -> 2
            "seguir", "seguir de volta" -> 3
            else -> null
        }

        fun prefixMatch(v: String, maxLen: Int): Boolean {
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

        val matches = nodes.mapNotNull { snap ->
            if (snap.cy < minY || snap.cy > maxY || snap.cx < sidebarEdge) return@mapNotNull null
            if (snap.bounds.width() < 18 || snap.bounds.height() !in 12..maxH) return@mapNotNull null

            val t = TextNorm.key(snap.text)
            val d = TextNorm.key(snap.contentDesc)
            val l = TextNorm.key(snap.label)
            if (t.isEmpty() && d.isEmpty() && l.isEmpty()) return@mapNotNull null
            if (isStatsLabel(l) || l.contains("following") || l.contains("abonné à") || l.contains("abonne à")) {
                return@mapNotNull null
            }

            val rank = listOfNotNull(exactRank(t), exactRank(d), exactRank(l)).minOrNull()
                ?: if (prefixMatch(d, 48) || prefixMatch(t, 32) || prefixMatch(l, 42)) 4 else return@mapNotNull null

            snap to rank
        }
        if (matches.isEmpty()) return null

        // First pass: aligned left of "Envoyer un message" / "Message" (Via Desktop layout!)
        if (msgBtn != null) {
            val aligned = matches.filter { (snap, _) ->
                kotlin.math.abs(snap.cy - msgBtn.cy) <= (winBounds.height() * 0.14f) &&
                    snap.cx < msgBtn.cx
            }
            if (aligned.isNotEmpty()) {
                return aligned.sortedWith(
                    compareBy<Pair<NodeSnap, Int>>({ it.second }, { !it.first.isClickable }, { it.first.bounds.top })
                ).first().first
            }
        }

        // Second pass: topmost main follow button (handles full-width Chrome Desktop button!)
        return matches.sortedWith(
            compareBy<Pair<NodeSnap, Int>>({ it.first.bounds.top / 48 }, { it.second }, { !it.first.isClickable })
        ).first().first
    }

    /** STRICT already-followed check: ignores digits, stats rows, "abonnement(s)", and "Suivi par...". */
    fun isAlreadyFollowing(nodes: List<NodeSnap>, winBounds: Rect): Boolean {
        val minY = winBounds.top + (winBounds.height() * 0.04f).toInt()
        val maxY = minOf(winBounds.top + (winBounds.height() * 0.95f).toInt(), findSuggestionsTop(nodes, winBounds))
        val sidebarEdge = winBounds.left + (winBounds.width() * 0.10f).toInt()
        val maxH = (winBounds.height() * 0.22f).toInt()
        val msgBtn = findMessageButton(nodes, winBounds)

        fun isToken(raw: String): Boolean {
            val v = TextNorm.key(raw)
            if (v.isEmpty() || v.length > 34) return false
            if (v.any { it.isDigit() } || isStatsLabel(v)) return false
            val exact = v == "suivi(e)" || v == "suivi" || v == "suivie" ||
                v == "abonné(e)" || v == "abonne(e)" || v == "abonné" || v == "abonne" ||
                v == "abonnée" || v == "abonnee" ||
                v == "demandé(e)" || v == "demande(e)" || v == "demandé" || v == "demande" ||
                v == "following" || v == "requested" ||
                v == "siguiendo" || v == "seguindo"
            if (exact) return true

            val prefixes = listOf("suivi(e) ", "abonné(e) ", "abonne(e) ", "demandé(e) ", "following ")
            val p = prefixes.firstOrNull { v.startsWith(it) } ?: return false
            val rest = v.removePrefix(p).trim()
            return rest.startsWith("@") || rest == "menu" || rest == "options" ||
                rest == "bouton" || rest == "button" || rest == "ce compte" || rest == "this account"
        }

        val matches = nodes.filter { snap ->
            if (snap.cy < minY || snap.cy > maxY || snap.cx < sidebarEdge) return@filter false
            if (snap.bounds.width() < 18 || snap.bounds.height() !in 12..maxH) return@filter false
            val matched = isToken(snap.text) || isToken(snap.contentDesc) || isToken(snap.label)
            if (!matched) return@filter false
            val folded = TextNorm.foldAccents(snap.label)
            if (folded == "following" && isOnStatsHeaderRow(snap, nodes, winBounds.height())) return@filter false
            true
        }
        if (matches.isEmpty()) return false

        if (msgBtn != null) {
            val aligned = matches.any { snap ->
                kotlin.math.abs(snap.cy - msgBtn.cy) <= (winBounds.height() * 0.14f) && snap.cx < msgBtn.cx
            }
            if (aligned) return true
        }
        return true
    }

    fun findLikeButton(nodes: List<NodeSnap>, winBounds: Rect): NodeSnap? {
        val minY = winBounds.top + (winBounds.height() * 0.06f).toInt()
        val maxY = winBounds.top + (winBounds.height() * 0.98f).toInt()
        val maxH = (winBounds.height() * 0.24f).toInt()

        fun isExcluded(l: String): Boolean =
            l.contains("je n'aime plus") || l.contains("je naime plus") ||
                l.contains("je n'adore plus") || l.contains("je nadore plus") ||
                l.contains("unlike") || l.contains("ne plus aimer") || l.contains("ne plus adorer") ||
                l.contains("retirer j'aime") || l.contains("retirer j'adore") ||
                l.contains("supprimer j'aime") || l.contains("supprimer j'adore") ||
                l.contains("comment") || l.contains("partag") || l.contains("share") ||
                l.contains("enregistr") || l.contains("save") || l.contains("suivre") ||
                l.contains("follow") || l.contains("notification")

        val matches = nodes.mapNotNull { snap ->
            if (snap.cy < minY || snap.bounds.bottom > maxY || snap.isSelected) return@mapNotNull null
            if (snap.bounds.width() < 16 || snap.bounds.height() !in 14..maxH) return@mapNotNull null
            val t = TextNorm.key(snap.text)
            val d = TextNorm.key(snap.contentDesc)
            val l = TextNorm.key(snap.label)
            val vid = snap.viewId.lowercase()
            if (isExcluded(l)) return@mapNotNull null
            if (t == "adoré" || d == "adoré" || t == "aimé" || d == "aimé" || t == "liked" || d == "liked") {
                return@mapNotNull null
            }

            val rank = when {
                t == "j'adore" || d == "j'adore" || t == "jadore" || d == "jadore" || t == "adorer" || d == "adorer" -> 0
                t == "j'aime" || d == "j'aime" || t == "jaime" || d == "jaime" ||
                    t == "like" || d == "like" || t == "heart" || d == "heart" ||
                    t == "me gusta" || d == "me gusta" || t == "curtir" || d == "curtir" -> 1
                (vid.contains("like_button") || vid.contains("clips_like") || vid.contains("ufi_like")) &&
                    !vid.contains("count") && !vid.contains("likers") -> 2
                else -> return@mapNotNull null
            }
            snap to rank
        }
        return matches.sortedWith(
            compareBy<Pair<NodeSnap, Int>>({ it.second }, { !it.first.isClickable }, { it.first.area })
        ).firstOrNull()?.first
    }

    fun isAlreadyLiked(nodes: List<NodeSnap>, winBounds: Rect): Boolean {
        val minY = winBounds.top + (winBounds.height() * 0.06f).toInt()
        val maxY = winBounds.top + (winBounds.height() * 0.98f).toInt()
        return nodes.any { snap ->
            if (snap.cy < minY || snap.bounds.bottom > maxY) return@any false
            val l = TextNorm.foldAccents(snap.label)
            val vid = snap.viewId.lowercase()
            val byLabel = l.contains("je n'adore plus") || l.contains("ne plus adorer") ||
                l.contains("je n'aime plus") || l.contains("ne plus aimer") ||
                l == "adore" || l == "adoree" || l == "aime" || l == "aimee" ||
                l == "unlike" || l == "liked" || l.startsWith("unlike ")
            val bySel = (vid.contains("like_button") || vid.contains("clips_like") || vid.contains("ufi_like")) &&
                !vid.contains("count") && !vid.contains("likers") && snap.isSelected
            byLabel || bySel
        }
    }

    fun findReelsHeartFallback(nodes: List<NodeSnap>, winBounds: Rect): Pair<Int, Int>? {
        val minX = winBounds.left + (winBounds.width() * 0.78f).toInt()
        val counters = nodes.filter { snap ->
            snap.cx >= minX &&
                snap.cy in (winBounds.top + (winBounds.height() * 0.14f).toInt())..(winBounds.top + (winBounds.height() * 0.85f).toInt()) &&
                countRegex.matches(TextNorm.clean(snap.label))
        }.sortedBy { it.bounds.top }
        if (counters.size < 2) return null
        val topCounter = counters.first()
        return topCounter.cx to (topCounter.bounds.top - (winBounds.height() * 0.045f).toInt()).coerceAtLeast(winBounds.top + 40)
    }

    fun isProfileUnavailable(nodes: List<NodeSnap>): Boolean {
        return nodes.any { snap ->
            val l = TextNorm.foldAccents(snap.label)
            l.contains("utilisateur introuvable") ||
                l.contains("user not found") ||
                l.contains("publication introuvable") ||
                l.contains("cette page n'est pas disponible") ||
                l.contains("sorry, this page isn't available") ||
                l.contains("impossible de charger")
        }
    }

    fun findPopupDismissButton(nodes: List<NodeSnap>, winBounds: Rect): NodeSnap? {
        val topBar = winBounds.top + (winBounds.height() * 0.12f).toInt()
        return nodes.firstOrNull { snap ->
            val l = TextNorm.foldAccents(snap.label)
            val isClose = l == "fermer" || l == "close"
            if (isClose && snap.bounds.top < topBar) return@firstOrNull false
            l == "continuer sur le web" ||
                l == "plus tard" ||
                l == "pas maintenant" ||
                l == "not now" ||
                l == "continue on web" ||
                l == "ne pas ouvrir" ||
                isClose
        }
    }

    fun findTabSwitcherButton(nodes: List<NodeSnap>, winBounds: Rect): NodeSnap? {
        val topBand = winBounds.top + (winBounds.height() * 0.24f).toInt()
        val bottomBand = winBounds.top + (winBounds.height() * 0.80f).toInt()
        return nodes.filter { snap ->
            if (snap.bounds.top > topBand && snap.bounds.bottom < bottomBand) return@filter false
            val vid = snap.viewId.lowercase()
            val d = TextNorm.foldAccents(snap.contentDesc)
            val t = TextNorm.clean(snap.text)
            vid.contains("tab_switcher") ||
                vid.contains("tab_button") ||
                vid.contains("tabs_button") ||
                d.contains("onglet") ||
                d.contains("open tab") ||
                d.contains("tabs") ||
                (Regex("""^\d{1,3}$""").matches(t) && snap.isClickable && snap.bounds.width() in 24..140)
        }.sortedByDescending { snap ->
            if (snap.viewId.lowercase().contains("tab")) 2 else 1
        }.firstOrNull()
    }

    fun parseTabCount(tabBtn: NodeSnap?): Int? {
        if (tabBtn == null) return null
        val t = Regex("""\d{1,3}""").find(tabBtn.text)?.value?.toIntOrNull()
        if (t != null) return t
        return Regex("""\d{1,3}""").find(tabBtn.contentDesc)?.value?.toIntOrNull()
    }

    fun findPrSocialTabInTray(nodes: List<NodeSnap>): NodeSnap? {
        return nodes.firstOrNull { snap ->
            val l = TextNorm.foldAccents(snap.label)
            l.contains("pr.social") && !l.contains("fermer") && !l.contains("close")
        }
    }

    fun findCloseInstagramTabInTray(nodes: List<NodeSnap>): NodeSnap? {
        return nodes.firstOrNull { snap ->
            val l = TextNorm.foldAccents(snap.label)
            l.contains("instagram") && (l.contains("fermer") || l.contains("close"))
        }
    }

    fun findToolbarBackButton(nodes: List<NodeSnap>, winBounds: Rect): NodeSnap? {
        val topBand = winBounds.top + (winBounds.height() * 0.22f).toInt()
        val bottomBand = winBounds.top + (winBounds.height() * 0.80f).toInt()
        return nodes.firstOrNull { snap ->
            if (snap.bounds.top > topBand && snap.bounds.bottom < bottomBand) return@firstOrNull false
            val vid = snap.viewId.lowercase()
            val d = TextNorm.foldAccents(snap.contentDesc)
            vid.contains("back_button") || vid.contains("nav_back") ||
                d == "retour" || d == "back" || d.contains("page precedente")
        }
    }

    fun findToolbarRefreshButton(nodes: List<NodeSnap>, winBounds: Rect): NodeSnap? {
        val topBand = winBounds.top + (winBounds.height() * 0.22f).toInt()
        val bottomBand = winBounds.top + (winBounds.height() * 0.80f).toInt()
        return nodes.firstOrNull { snap ->
            if (snap.bounds.top > topBand && snap.bounds.bottom < bottomBand) return@firstOrNull false
            val vid = snap.viewId.lowercase()
            val d = TextNorm.foldAccents(snap.contentDesc)
            vid.contains("refresh") || vid.contains("reload") ||
                d == "actualiser" || d == "recharger" || d == "refresh" || d == "reload"
        }
    }

    fun findAppChooserMatch(nodes: List<NodeSnap>, preferLabel: String): NodeSnap? {
        val isChooser = nodes.any {
            val l = TextNorm.foldAccents(it.label)
            l.contains("ouvrir avec") || l.contains("open with") || l.contains("toujours") || l.contains("une seule fois")
        }
        if (!isChooser) return null
        val target = TextNorm.foldAccents(preferLabel)
        return nodes.firstOrNull { snap ->
            val l = TextNorm.foldAccents(snap.label)
            l.contains(target) && !l.contains("ouvrir avec") && !l.contains("open with") && l.length <= 36
        }
    }
}
