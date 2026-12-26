package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.asabyrnimadaDataStore by preferencesDataStore(name = "asabyrnimada_prefs")

class PreferencesStore(private val context: Context) {
    private object Keys {
        val ACTION_INTERVAL_MS = longPreferencesKey("action_interval_ms")
        val VERIFY_DELAY_MS = longPreferencesKey("verify_delay_ms")
        val FOLLOW_SETTLE_MS = longPreferencesKey("follow_settle_ms")
        val LOADING_TIMEOUT_SEC = intPreferencesKey("loading_timeout_sec")
        val SHOW_OVERLAY = booleanPreferencesKey("show_overlay")
        val KEEP_AWAKE = booleanPreferencesKey("keep_awake")
        val AUTO_UPDATE_24H = booleanPreferencesKey("auto_update_24h")
        val VOICE_NOTICE = booleanPreferencesKey("voice_notice")
        val BROKEN_LINK_ACTION = stringPreferencesKey("broken_link_action")
        val PREFER_CHROME_IG_WEB = booleanPreferencesKey("prefer_chrome_ig_web")
        val LAST_UPDATE_CHECK_MS = longPreferencesKey("last_update_check_ms")
    }

    val configFlow: Flow<AppConfig> = context.asabyrnimadaDataStore.data.map { prefs ->
        val brokenAction = runCatching {
            BrokenLinkAction.valueOf(
                prefs[Keys.BROKEN_LINK_ACTION] ?: BrokenLinkAction.SKIP_AND_CONTINUE.name
            )
        }.getOrDefault(BrokenLinkAction.SKIP_AND_CONTINUE)

        AppConfig(
            actionIntervalMs = (prefs[Keys.ACTION_INTERVAL_MS] ?: 160L).coerceIn(100L, 1000L),
            postReturnVerifyDelayMs = (prefs[Keys.VERIFY_DELAY_MS] ?: 2_000L).coerceIn(1500L, 6000L),
            followSettleDelayMs = (prefs[Keys.FOLLOW_SETTLE_MS] ?: 850L).coerceIn(500L, 2000L),
            loadingTimeoutSeconds = (prefs[Keys.LOADING_TIMEOUT_SEC] ?: 20).coerceIn(10, 45),
            showFloatingOverlay = prefs[Keys.SHOW_OVERLAY] ?: true,
            keepScreenAwake = prefs[Keys.KEEP_AWAKE] ?: true,
            autoCheckUpdate24h = prefs[Keys.AUTO_UPDATE_24H] ?: true,
            voiceNoticeEnabled = prefs[Keys.VOICE_NOTICE] ?: true,
            brokenLinkAction = brokenAction,
            preferViaIgWeb = true,
            preferChromeIgWeb = prefs[Keys.PREFER_CHROME_IG_WEB] ?: true
        )
    }

    val lastUpdateCheckFlow: Flow<Long> = context.asabyrnimadaDataStore.data.map {
        it[Keys.LAST_UPDATE_CHECK_MS] ?: 0L
    }

    suspend fun updateConfig(transform: (AppConfig) -> AppConfig) {
        context.asabyrnimadaDataStore.edit { prefs ->
            val current = AppConfig(
                actionIntervalMs = prefs[Keys.ACTION_INTERVAL_MS] ?: 160L,
                postReturnVerifyDelayMs = prefs[Keys.VERIFY_DELAY_MS] ?: 2_000L,
                followSettleDelayMs = prefs[Keys.FOLLOW_SETTLE_MS] ?: 850L,
                loadingTimeoutSeconds = prefs[Keys.LOADING_TIMEOUT_SEC] ?: 20,
                showFloatingOverlay = prefs[Keys.SHOW_OVERLAY] ?: true,
                keepScreenAwake = prefs[Keys.KEEP_AWAKE] ?: true,
                autoCheckUpdate24h = prefs[Keys.AUTO_UPDATE_24H] ?: true,
                voiceNoticeEnabled = prefs[Keys.VOICE_NOTICE] ?: true,
                brokenLinkAction = runCatching {
                    BrokenLinkAction.valueOf(
                        prefs[Keys.BROKEN_LINK_ACTION] ?: BrokenLinkAction.SKIP_AND_CONTINUE.name
                    )
                }.getOrDefault(BrokenLinkAction.SKIP_AND_CONTINUE),
                preferViaIgWeb = true,
                preferChromeIgWeb = prefs[Keys.PREFER_CHROME_IG_WEB] ?: true
            )
            val next = transform(current)
            prefs[Keys.ACTION_INTERVAL_MS] = next.actionIntervalMs.coerceIn(100L, 1000L)
            prefs[Keys.VERIFY_DELAY_MS] = next.postReturnVerifyDelayMs.coerceIn(1500L, 6000L)
            prefs[Keys.FOLLOW_SETTLE_MS] = next.followSettleDelayMs.coerceIn(500L, 2000L)
            prefs[Keys.LOADING_TIMEOUT_SEC] = next.loadingTimeoutSeconds.coerceIn(10, 45)
            prefs[Keys.SHOW_OVERLAY] = next.showFloatingOverlay
            prefs[Keys.KEEP_AWAKE] = next.keepScreenAwake
            prefs[Keys.AUTO_UPDATE_24H] = next.autoCheckUpdate24h
            prefs[Keys.VOICE_NOTICE] = next.voiceNoticeEnabled
            prefs[Keys.BROKEN_LINK_ACTION] = next.brokenLinkAction.name
            prefs[Keys.PREFER_CHROME_IG_WEB] = next.preferChromeIgWeb
        }
    }

    suspend fun saveLastUpdateCheck(timestampMs: Long) {
        context.asabyrnimadaDataStore.edit { prefs ->
            prefs[Keys.LAST_UPDATE_CHECK_MS] = timestampMs
        }
    }
}
