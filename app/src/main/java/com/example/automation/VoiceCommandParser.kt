package com.example.automation

import java.text.Normalizer

sealed interface ParsedVoiceIntent {
    data class EngineCommand(val command: RobotCommand, val feedback: String) : ParsedVoiceIntent
    data class ActionRequest(val request: VoiceActionRequest, val feedback: String) : ParsedVoiceIntent
}

object VoiceCommandParser {

    fun parse(rawInput: String): ParsedVoiceIntent? {
        val cleaned = rawInput.trim()
        if (cleaned.isEmpty()) return null
        val norm = normalize(cleaned)

        // 1. Robot lifecycle commands (French + Malagasy + English)
        when {
            matchesAny(norm, "demarrer", "start", "alefa", "mandehana", "reprendre", "tohizo", "commencer robot", "lance robot") -> {
                return ParsedVoiceIntent.EngineCommand(
                    RobotCommand.START_OR_RESUME,
                    "Manomboka ny robot"
                )
            }
            matchesAny(norm, "pause", "mijanona", "mijanona kely", "atsofony") -> {
                return ParsedVoiceIntent.EngineCommand(
                    RobotCommand.PAUSE,
                    "Mijanona kely ny robot"
                )
            }
            matchesAny(norm, "stop", "ajanony", "ajanona", "tapaho", "janony", "arreter", "arrete") -> {
                return ParsedVoiceIntent.EngineCommand(
                    RobotCommand.STOP,
                    "Najanona ny robot"
                )
            }
            matchesAny(norm, "retour", "miverena", "miverina", "back", "precedent") -> {
                return ParsedVoiceIntent.ActionRequest(
                    VoiceActionRequest.GlobalBack,
                    "Miverina"
                )
            }
            matchesAny(norm, "scroll", "midina", "descends", "descendre", "ambany") -> {
                return ParsedVoiceIntent.ActionRequest(
                    VoiceActionRequest.ScrollDown,
                    "Midina ambany"
                )
            }
            matchesAny(norm, "actualiser", "actualise", "rafraichir", "rafraichis", "recharger", "recharge", "refresh", "avaozina") -> {
                return ParsedVoiceIntent.ActionRequest(
                    VoiceActionRequest.RefreshPage,
                    "Manavao (actualiser) ny pejy"
                )
            }
            matchesAny(norm, "ouvrir chrome", "sokafy chrome", "chrome", "pr social", "makany chrome") -> {
                return ParsedVoiceIntent.ActionRequest(
                    VoiceActionRequest.OpenChrome,
                    "Manokatra Chrome"
                )
            }
        }

        // 2. Dynamic screen tap commands ("clique X", "tsindrio X", "kitio X", or direct button text "X")
        val target = stripCommandPrefix(cleaned)
        if (target.isBlank()) return null

        return ParsedVoiceIntent.ActionRequest(
            request = VoiceActionRequest.TapByText(targetQuery = target, rawSpeech = cleaned),
            feedback = "Mitady sy manindry $target"
        )
    }

    private fun stripCommandPrefix(input: String): String {
        val prefixes = listOf(
            "clique sur ",
            "cliquer sur ",
            "clique ",
            "cliquer ",
            "appuie sur ",
            "appuyer sur ",
            "appuie ",
            "touche ",
            "toucher ",
            "tsindrio ny ",
            "tsindrio ilay ",
            "tsindrio ",
            "kitio ny ",
            "kitio ilay ",
            "kitio ",
            "manindry ",
            "sokafy ny ",
            "sokafy ",
            "ouvrir ",
            "ouvre ",
            "tap on ",
            "tap ",
            "click on ",
            "click "
        )
        val lower = input.trim().lowercase()
        for (prefix in prefixes) {
            if (lower.startsWith(prefix)) {
                return input.trim().substring(prefix.length).trim()
            }
        }
        return input.trim()
    }

    private fun matchesAny(norm: String, vararg phrases: String): Boolean {
        return phrases.any { phrase ->
            norm == phrase || norm.startsWith("$phrase ") || norm.endsWith(" $phrase")
        }
    }

    fun normalize(text: String): String {
        val decomposed = Normalizer.normalize(text.lowercase().trim(), Normalizer.Form.NFD)
        return decomposed
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace(Regex("[^a-z0-9@._ ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
