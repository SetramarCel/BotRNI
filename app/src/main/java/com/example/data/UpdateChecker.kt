package com.example.data

import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object UpdateChecker {
    private const val LATEST_RELEASE_API = "https://api.github.com/repos/SetramarCel/BotRNI/releases/latest"
    private const val REPO_ACTIONS_URL = "https://github.com/SetramarCel/BotRNI/actions"
    const val CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L

    suspend fun checkLatestRelease(): UpdateInfo = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val currentVersion = BuildConfig.VERSION_NAME
        var conn: HttpURLConnection? = null
        try {
            val url = URL(LATEST_RELEASE_API)
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8_000
                readTimeout = 8_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Asabyrnimada-Android/$currentVersion")
            }
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_OK) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                val tag = json.optString("tag_name").removePrefix("v").trim()
                val htmlUrl = json.optString("html_url").ifBlank { REPO_ACTIONS_URL }
                val newer = tag.isNotBlank() && isNewerVersion(tag, currentVersion)
                UpdateInfo(
                    latestVersion = tag.ifBlank { currentVersion },
                    releaseUrl = htmlUrl,
                    hasUpdate = newer,
                    checkedAtMs = now,
                    statusMessage = if (newer) {
                        "Nouvelle version v$tag disponible"
                    } else {
                        "À jour (v$currentVersion)"
                    }
                )
            } else {
                UpdateInfo(
                    latestVersion = currentVersion,
                    releaseUrl = REPO_ACTIONS_URL,
                    hasUpdate = false,
                    checkedAtMs = now,
                    statusMessage = "Version actuelle v$currentVersion"
                )
            }
        } catch (_: Exception) {
            UpdateInfo(
                latestVersion = currentVersion,
                releaseUrl = REPO_ACTIONS_URL,
                hasUpdate = false,
                checkedAtMs = now,
                statusMessage = "Vérification hors ligne"
            )
        } finally {
            conn?.disconnect()
        }
    }

    private fun isNewerVersion(remote: String, local: String): Boolean {
        val rParts = remote.split('.').mapNotNull { it.filter(Char::isDigit).toIntOrNull() }
        val lParts = local.split('.').mapNotNull { it.filter(Char::isDigit).toIntOrNull() }
        val maxLen = maxOf(rParts.size, lParts.size)
        for (i in 0 until maxLen) {
            val r = rParts.getOrElse(i) { 0 }
            val l = lParts.getOrElse(i) { 0 }
            if (r != l) return r > l
        }
        return false
    }
}
