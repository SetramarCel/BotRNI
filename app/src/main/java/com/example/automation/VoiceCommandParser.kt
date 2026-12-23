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

        // 1. Robot lifecycle commands (French + Malagasy + English, supporting Chrome/Firefox targeting)
        val mentionsChrome = norm.contains("chrome") || norm.contains("chrone")
        val mentionsFirefox = norm.contains("firefox") || norm.contains("forex")
        when {
            matchesAny(norm, "demarrer", "start", "alefa", "mandehana", "reprendre", "tohizo", "commencer robot", "lance robot") -> {
                val cmd = when {
                    mentionsChrome && !mentionsFirefox -> RobotCommand.StartOrResume(RobotTarget.CHROME)
                    mentionsFirefox && !mentionsChrome -> RobotCommand.StartOrResume(RobotTarget.FIREFOX)
                    else -> RobotCommand.StartAll
                }
                val label = when (cmd) {
                    is RobotCommand.StartOrResume -> "Manomboka ${cmd.target.displayName}"
                    else -> "Manomboka ny robot 2"
                }
                return ParsedVoiceIntent.EngineCommand(cmd, label)
            }
            matchesAny(norm, "pause", "mijanona", "mijanona kely", "atsofony") -> {
                val cmd = when {
                    mentionsChrome && !mentionsFirefox -> RobotCommand.Pause(RobotTarget.CHROME)
                    mentionsFirefox && !mentionsChrome -> RobotCommand.Pause(RobotTarget.FIREFOX)
                    else -> RobotCommand.PauseAll
                }
                val label = when (cmd) {
                    is RobotCommand.Pause -> "Mijanona kely ${cmd.target.displayName}"
                    else -> "Mijanona kely ny robot 2"
                }
                return ParsedVoiceIntent.EngineCommand(cmd, label)
            }
            matchesAny(norm, "stop", "ajanony", "ajanona", "tapaho", "janony", "arreter", "arrete") -> {
                val cmd = when {
                    mentionsChrome && !mentionsFirefox -> RobotCommand.Stop(RobotTarget.CHROME)
                    mentionsFirefox && !mentionsChrome -> RobotCommand.Stop(RobotTarget.FIREFOX)
                    else -> RobotCommand.StopAll
                }
                val label = when (cmd) {
                    is RobotCommand.Stop -> "Najanona ${cmd.target.displayName}"
                    else -> "Najanona ny robot 2"
                }
                return ParsedVoiceIntent.EngineCommand(cmd, label)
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
