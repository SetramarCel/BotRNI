package com.example.data

import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class UpdateCheckResult(
    val checkedSuccessfully: Boolean,
    val hasNewerVersion: Boolean,
    val latestTag: String = "",
    val downloadUrl: String = "",
    val statusMessage: String
)

object AppUpdateChecker {
    const val UPDATE_CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L

    private val validRepoRegex = Regex("^[A-Za-z0-9._-]+/[A-Za-z0-9._-]+$")

    fun isDue(lastCheckMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean {
        return lastCheckMs <= 0L || (nowMs - lastCheckMs) >= UPDATE_CHECK_INTERVAL_MS
    }

    suspend fun checkGitHubUpdate(repoPath: String): UpdateCheckResult = withContext(Dispatchers.IO) {
        val cleanedRepo = repoPath.trim().trim('/')
        if (!validRepoRegex.matches(cleanedRepo)) {
            return@withContext UpdateCheckResult(
                checkedSuccessfully = false,
                hasNewerVersion = false,
                statusMessage = "Anarana dépôt GitHub tsy mety ($cleanedRepo)"
            )
        }

        val apiUrl = "https://api.github.com/repos/$cleanedRepo/releases/latest"
        val actionsUrl = "https://github.com/$cleanedRepo/actions"
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "RNirinaBot-Android/${BuildConfig.VERSION_NAME}")
            }
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                return@withContext UpdateCheckResult(
                    checkedSuccessfully = true,
                    hasNewerVersion = false,
                    downloadUrl = actionsUrl,
                    statusMessage = "Tsy mbola misy Release — efa azo jerena ao amin'ny GitHub Actions"
                )
            }
            if (code !in 200..299) {
                return@withContext UpdateCheckResult(
                    checkedSuccessfully = false,
                    hasNewerVersion = false,
                    downloadUrl = actionsUrl,
                    statusMessage = "Tsy nahazo valiny avy amin'ny GitHub (HTTP $code)"
                )
            }

            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val tag = json.optString("tag_name").trim()
            val htmlUrl = json.optString("html_url").trim().ifBlank { actionsUrl }
            val assets = json.optJSONArray("assets")
            val apkUrl = if (assets != null) {
                (0 until assets.length())
                    .mapNotNull { assets.optJSONObject(it) }
                    .firstOrNull { it.optString("name").endsWith(".apk", ignoreCase = true) }
                    ?.optString("browser_download_url")
                    ?.takeIf { it.isNotBlank() }
            } else {
                null
            } ?: htmlUrl

            val newer = isRemoteTagNewer(remoteTag = tag, localVersion = BuildConfig.VERSION_NAME)
            UpdateCheckResult(
                checkedSuccessfully = true,
                hasNewerVersion = newer,
                latestTag = tag,
                downloadUrl = apkUrl,
                statusMessage = if (newer) {
                    "Misy mise à jour vaovao : $tag"
                } else {
                    "Efa version farany (${BuildConfig.VERSION_NAME})"
                }
            )
        } catch (e: Exception) {
            UpdateCheckResult(
                checkedSuccessfully = false,
                hasNewerVersion = false,
                downloadUrl = actionsUrl,
                statusMessage = "Tsy afaka nanamarina mise à jour (${e.message ?: "hors ligne"})"
            )
        } finally {
            conn?.disconnect()
        }
    }

    private fun isRemoteTagNewer(remoteTag: String, localVersion: String): Boolean {
        val remoteNums = Regex("\\d+").findAll(remoteTag).mapNotNull { it.value.toIntOrNull() }.toList()
        val localNums = Regex("\\d+").findAll(localVersion).mapNotNull { it.value.toIntOrNull() }.toList()
        if (remoteNums.isEmpty()) return false
        val maxLen = maxOf(remoteNums.size, localNums.size)
        for (i in 0 until maxLen) {
            val r = remoteNums.getOrElse(i) { 0 }
            val l = localNums.getOrElse(i) { 0 }
            if (r > l) return true
            if (r < l) return false
        }
        return false
    }
}
