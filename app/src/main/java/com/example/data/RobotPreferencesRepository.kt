package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "clickbot_prefs")

class RobotPreferencesRepository(private val context: Context) {

    private object Keys {
        val MIN_HUMAN_DELAY_MS = longPreferencesKey("min_human_delay_ms")
        val MAX_HUMAN_DELAY_MS = longPreferencesKey("max_human_delay_ms")
        val FOLLOW_SETTLE_DELAY_MS = longPreferencesKey("follow_settle_delay_ms")
        val LOADING_TIMEOUT_SEC = intPreferencesKey("loading_timeout_sec")
        val MAX_TASKS_PER_RUN = intPreferencesKey("max_tasks_per_run")
        val RETURN_TO_CHROME_MODE = stringPreferencesKey("return_to_chrome_mode")
        val BROKEN_LINK_ACTION = stringPreferencesKey("broken_link_action")
        val SHOW_FLOATING_OVERLAY = booleanPreferencesKey("show_floating_overlay")
        val TOTAL_COMPLETED_TASKS = intPreferencesKey("total_completed_tasks")
        val VOICE_ENABLED = booleanPreferencesKey("voice_enabled")
        val USER_DISPLAY_NAME = stringPreferencesKey("user_display_name")
        val BROWSER_PROFILE_MODE = stringPreferencesKey("browser_profile_mode")
        val AUTO_UPDATE_CHECK_ENABLED = booleanPreferencesKey("auto_update_check_enabled")
        val UPDATE_REPO_PATH = stringPreferencesKey("update_repo_path")
        val LAST_UPDATE_CHECK_MS = longPreferencesKey("last_update_check_ms")
        val LATEST_UPDATE_TAG = stringPreferencesKey("latest_update_tag")
        val LATEST_UPDATE_URL = stringPreferencesKey("latest_update_url")
    }

    val configFlow: Flow<RobotConfig> = context.dataStore.data.map { prefs ->
        val minDelay = prefs[Keys.MIN_HUMAN_DELAY_MS] ?: 450L
        val maxDelay = (prefs[Keys.MAX_HUMAN_DELAY_MS] ?: 900L).coerceAtLeast(minDelay + 200L)
        RobotConfig(
            browserProfileMode = BrowserProfileMode.CHROME_AND_VIA,
            minHumanDelayMs = minDelay,
            maxHumanDelayMs = maxDelay,
            followSettleDelayMs = prefs[Keys.FOLLOW_SETTLE_DELAY_MS] ?: 1600L,
            loadingTimeoutSeconds = prefs[Keys.LOADING_TIMEOUT_SEC] ?: 45,
            maxTasksPerRun = prefs[Keys.MAX_TASKS_PER_RUN] ?: 0,
            returnToChromeMode = prefs[Keys.RETURN_TO_CHROME_MODE]?.let { name ->
                runCatching { ReturnToChromeMode.valueOf(name) }.getOrNull()
            } ?: ReturnToChromeMode.DIRECT_LAUNCH,
            brokenLinkAction = prefs[Keys.BROKEN_LINK_ACTION]?.let { name ->
                runCatching { BrokenLinkAction.valueOf(name) }.getOrNull()
            } ?: BrokenLinkAction.CANCEL_AND_CONTINUE,
            showFloatingOverlay = prefs[Keys.SHOW_FLOATING_OVERLAY] ?: true,
            voiceEnabled = prefs[Keys.VOICE_ENABLED] ?: true,
            userDisplayName = prefs[Keys.USER_DISPLAY_NAME]?.takeIf { it.isNotBlank() } ?: "R'Nirina Marcel",
            autoUpdateCheckEnabled = prefs[Keys.AUTO_UPDATE_CHECK_ENABLED] ?: true,
            updateRepoPath = prefs[Keys.UPDATE_REPO_PATH]?.takeIf { it.isNotBlank() } ?: "SetramarCel/BotRNI",
            lastUpdateCheckMs = prefs[Keys.LAST_UPDATE_CHECK_MS] ?: 0L,
            latestUpdateTag = prefs[Keys.LATEST_UPDATE_TAG].orEmpty(),
            latestUpdateUrl = prefs[Keys.LATEST_UPDATE_URL].orEmpty()
        )
    }

    val totalCompletedTasksFlow: Flow<Int> = context.dataStore.data.map { prefs ->
        prefs[Keys.TOTAL_COMPLETED_TASKS] ?: 0
    }

    suspend fun updateConfig(transform: (RobotConfig) -> RobotConfig) {
        context.dataStore.edit { prefs ->
            val current = RobotConfig(
                browserProfileMode = BrowserProfileMode.CHROME_AND_VIA,
                minHumanDelayMs = prefs[Keys.MIN_HUMAN_DELAY_MS] ?: 450L,
                maxHumanDelayMs = prefs[Keys.MAX_HUMAN_DELAY_MS] ?: 900L,
                followSettleDelayMs = prefs[Keys.FOLLOW_SETTLE_DELAY_MS] ?: 1600L,
                loadingTimeoutSeconds = prefs[Keys.LOADING_TIMEOUT_SEC] ?: 45,
                maxTasksPerRun = prefs[Keys.MAX_TASKS_PER_RUN] ?: 0,
                returnToChromeMode = prefs[Keys.RETURN_TO_CHROME_MODE]?.let {
                    runCatching { ReturnToChromeMode.valueOf(it) }.getOrNull()
                } ?: ReturnToChromeMode.DIRECT_LAUNCH,
                brokenLinkAction = prefs[Keys.BROKEN_LINK_ACTION]?.let {
                    runCatching { BrokenLinkAction.valueOf(it) }.getOrNull()
                } ?: BrokenLinkAction.CANCEL_AND_CONTINUE,
                showFloatingOverlay = prefs[Keys.SHOW_FLOATING_OVERLAY] ?: true,
                voiceEnabled = prefs[Keys.VOICE_ENABLED] ?: true,
                userDisplayName = prefs[Keys.USER_DISPLAY_NAME]?.takeIf { it.isNotBlank() } ?: "R'Nirina Marcel",
                autoUpdateCheckEnabled = prefs[Keys.AUTO_UPDATE_CHECK_ENABLED] ?: true,
                updateRepoPath = prefs[Keys.UPDATE_REPO_PATH]?.takeIf { it.isNotBlank() } ?: "SetramarCel/BotRNI",
                lastUpdateCheckMs = prefs[Keys.LAST_UPDATE_CHECK_MS] ?: 0L,
                latestUpdateTag = prefs[Keys.LATEST_UPDATE_TAG].orEmpty(),
                latestUpdateUrl = prefs[Keys.LATEST_UPDATE_URL].orEmpty()
            )
            val updated = transform(current)
            prefs[Keys.BROWSER_PROFILE_MODE] = updated.browserProfileMode.name
            prefs[Keys.MIN_HUMAN_DELAY_MS] = updated.minHumanDelayMs
            prefs[Keys.MAX_HUMAN_DELAY_MS] = updated.maxHumanDelayMs.coerceAtLeast(updated.minHumanDelayMs + 200L)
            prefs[Keys.FOLLOW_SETTLE_DELAY_MS] = updated.followSettleDelayMs
            prefs[Keys.LOADING_TIMEOUT_SEC] = updated.loadingTimeoutSeconds
            prefs[Keys.MAX_TASKS_PER_RUN] = updated.maxTasksPerRun
            prefs[Keys.RETURN_TO_CHROME_MODE] = updated.returnToChromeMode.name
            prefs[Keys.BROKEN_LINK_ACTION] = updated.brokenLinkAction.name
            prefs[Keys.SHOW_FLOATING_OVERLAY] = updated.showFloatingOverlay
            prefs[Keys.VOICE_ENABLED] = updated.voiceEnabled
            prefs[Keys.USER_DISPLAY_NAME] = updated.userDisplayName.ifBlank { "R'Nirina Marcel" }
            prefs[Keys.AUTO_UPDATE_CHECK_ENABLED] = updated.autoUpdateCheckEnabled
            prefs[Keys.UPDATE_REPO_PATH] = updated.updateRepoPath.trim().ifBlank { "SetramarCel/BotRNI" }
            prefs[Keys.LAST_UPDATE_CHECK_MS] = updated.lastUpdateCheckMs
            prefs[Keys.LATEST_UPDATE_TAG] = updated.latestUpdateTag
            prefs[Keys.LATEST_UPDATE_URL] = updated.latestUpdateUrl
        }
    }

    suspend fun incrementTotalCompletedTasks() {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.TOTAL_COMPLETED_TASKS] ?: 0
            prefs[Keys.TOTAL_COMPLETED_TASKS] = current + 1
        }
    }
}
