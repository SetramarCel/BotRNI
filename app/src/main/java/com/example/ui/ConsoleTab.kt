package com.example.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.automation.BotRuntimeState
import com.example.automation.BotTarget
import com.example.automation.RobotRunStatus
import com.example.ui.theme.EmberOrange
import com.example.ui.theme.SignalGreen
import com.example.ui.theme.StopCrimson
import com.example.ui.theme.WaitAmber

private val ChromeBlue = Color(0xFF3B82F6)
private val ViaEmerald = Color(0xFF10B981)

@Composable
fun ConsoleTab(
    state: RobotDashboardUiState,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenChromePrSocial: () -> Unit,
    onOpenViaPrSocial: () -> Unit,
    onOpenVoiceCommand: () -> Unit,
    onStartOrResume: (BotTarget) -> Unit,
    onPause: (BotTarget) -> Unit,
    onStop: (BotTarget) -> Unit,
    onStartAll: () -> Unit,
    onStopAll: () -> Unit,
    onOpenUpdateUrl: (String) -> Unit,
    onClearLogs: () -> Unit,
    onOpenGuideTab: () -> Unit,
    modifier: Modifier = Modifier
) {
    val chromeRunning = state.chromeState.runStatus == RobotRunStatus.RUNNING ||
        state.chromeState.runStatus == RobotRunStatus.WAITING_LOADING
    val viaRunning = state.viaState.runStatus == RobotRunStatus.RUNNING ||
        state.viaState.runStatus == RobotRunStatus.WAITING_LOADING
    val anyRunning = chromeRunning || viaRunning
    val igAppInstalled = state.installedApps.instagramLiteInstalled || state.installedApps.instagramFullInstalled

    val statusColor by animateColorAsState(
        targetValue = when {
            state.isServiceKilled -> StopCrimson
            !state.isServiceEnabled -> WaitAmber
            anyRunning -> SignalGreen
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        label = "status_color"
    )

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Update available banner (24h auto-check)
        if (state.config.latestUpdateTag.isNotBlank() && state.config.latestUpdateUrl.isNotBlank()) {
            item {
                Card(
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = SignalGreen.copy(alpha = 0.14f)),
                    border = BorderStroke(1.dp, SignalGreen.copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SystemUpdate,
                            contentDescription = "Mise à jour",
                            tint = SignalGreen,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Mise à jour ${state.config.latestUpdateTag} disponible",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = "Tsindrio raha hisintona ny version farany.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = { onOpenUpdateUrl(state.config.latestUpdateUrl) },
                            colors = ButtonDefaults.buttonColors(containerColor = SignalGreen),
                            modifier = Modifier.height(48.dp)
                        ) {
                            Text("Alaivo")
                        }
                    }
                }
            }
        }

        // Accessibility dropped / killed warning card
        if (state.isServiceKilled) {
            item {
                Card(
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = StopCrimson.copy(alpha = 0.14f)),
                    border = BorderStroke(1.dp, StopCrimson.copy(alpha = 0.55f))
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = StopCrimson)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Tapaka ny Accessibilité!",
                                style = MaterialTheme.typography.titleSmall,
                                color = StopCrimson
                            )
                        }
                        Text(
                            text = "Novonoin'ny telefona ny service. Tsindrio ny Accessibilité, atao OFF dia ON indray ny R'Nirina bot, ary araho ny Démarches (Batterie Sans restriction).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = onOpenAccessibilitySettings,
                                colors = ButtonDefaults.buttonColors(containerColor = StopCrimson),
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) {
                                Text("Réactiver")
                            }
                            OutlinedButton(
                                onClick = onOpenGuideTab,
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) {
                                Text("Démarches")
                            }
                        }
                    }
                }
            }
        }

        // 1. Hero Banner
        item {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(118.dp)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.img_robot_hero),
                            contentDescription = stringResource(R.string.cd_robot_banner),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(Color(0x330E1117), Color(0xEE161B22))
                                    )
                                )
                        )
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .padding(14.dp)
                        ) {
                            Surface(
                                color = statusColor.copy(alpha = 0.18f),
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(1.dp, statusColor.copy(alpha = 0.5f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(statusColor)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = when {
                                            state.isServiceConnected -> "Chrome + Via • Panneau flottant unique"
                                            state.isServiceKilled -> "Service arrêté"
                                            else -> "Accessibilité requise"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = statusColor
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "PR.social Chrome & Via",
                                style = MaterialTheme.typography.headlineSmall,
                                color = Color(0xFFF3F6FC)
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (state.config.voiceEnabled && state.lastVoiceAnnouncement.isNotBlank()) {
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = EmberOrange.copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, EmberOrange.copy(alpha = 0.35f)),
                                modifier = Modifier.fillMaxWidth().testTag("voice_announcement_banner")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                                        contentDescription = "Feo vocal",
                                        tint = EmberOrange,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = state.lastVoiceAnnouncement,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            MetricPill("Session", "${state.sessionCompletedTotal}", EmberOrange, Modifier.weight(1f))
                            MetricPill("Total vérifié", "${state.totalCompleted}", SignalGreen, Modifier.weight(1f))
                            MetricPill(
                                "Limite",
                                if (state.config.maxTasksPerRun == 0) "∞" else "${state.config.maxTasksPerRun}",
                                MaterialTheme.colorScheme.onSurface,
                                Modifier.weight(1f)
                            )
                        }

                        if (!state.isServiceEnabled) {
                            Button(
                                onClick = onOpenAccessibilitySettings,
                                modifier = Modifier.fillMaxWidth().height(50.dp).testTag("enable_accessibility_button"),
                                shape = MaterialTheme.shapes.medium,
                                colors = ButtonDefaults.buttonColors(containerColor = EmberOrange)
                            ) {
                                Icon(Icons.Rounded.AccessibilityNew, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Activer dans Accessibilité", style = MaterialTheme.typography.labelLarge)
                            }
                            OutlinedButton(
                                onClick = onOpenGuideTab,
                                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("open_guide_button"),
                                shape = MaterialTheme.shapes.medium
                            ) {
                                Text("Voir les démarches pas à pas")
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = onStartAll,
                                    enabled = state.isServiceConnected,
                                    modifier = Modifier.weight(1f).height(48.dp).testTag("start_all_button"),
                                    shape = MaterialTheme.shapes.medium,
                                    colors = ButtonDefaults.buttonColors(containerColor = EmberOrange)
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Alefa ny 2")
                                }
                                OutlinedButton(
                                    onClick = onStopAll,
                                    modifier = Modifier.weight(1f).height(48.dp).testTag("stop_all_button"),
                                    shape = MaterialTheme.shapes.medium
                                ) {
                                    Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(18.dp), tint = StopCrimson)
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Stop daholo")
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Chrome (+ Instagram APK) Card
        item {
            BotControlCard(
                botState = state.chromeState,
                subtitle = when {
                    !state.installedApps.chromeInstalled -> "Chrome tsy hita"
                    state.installedApps.instagramLiteInstalled -> "Chrome + Instagram Lite"
                    state.installedApps.instagramFullInstalled -> "Chrome + App Instagram"
                    else -> "Chrome (App IG tsy hita)"
                },
                allReady = state.installedApps.chromeInstalled && igAppInstalled,
                accentColor = ChromeBlue,
                isServiceConnected = state.isServiceConnected,
                openButtonLabel = "Chrome",
                tagPrefix = "chrome",
                onStartOrResume = { onStartOrResume(BotTarget.CHROME) },
                onPause = { onPause(BotTarget.CHROME) },
                onStop = { onStop(BotTarget.CHROME) },
                onOpenBrowser = onOpenChromePrSocial
            )
        }

        // 3. Via Browser (IG Web ONLY) Card
        item {
            BotControlCard(
                botState = state.viaState,
                subtitle = if (state.installedApps.viaInstalled) {
                    "Via Browser (IG Web anatiny iany)"
                } else {
                    "Via Browser tsy hita"
                },
                allReady = state.installedApps.viaInstalled,
                accentColor = ViaEmerald,
                isServiceConnected = state.isServiceConnected,
                openButtonLabel = "Via",
                tagPrefix = "via",
                onStartOrResume = { onStartOrResume(BotTarget.VIA) },
                onPause = { onPause(BotTarget.VIA) },
                onStop = { onStop(BotTarget.VIA) },
                onOpenBrowser = onOpenViaPrSocial
            )
        }

        // 4. Voice Command Button
        if (state.isServiceEnabled) {
            item {
                OutlinedButton(
                    onClick = onOpenVoiceCommand,
                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("voice_command_button"),
                    shape = MaterialTheme.shapes.medium
                ) {
                    Icon(Icons.Rounded.Mic, contentDescription = null, tint = EmberOrange)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Baiko @ Feo (Chrome / Via / Les 2)")
                }
            }
        }

        // 5. Live Logs Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Journal en direct", style = MaterialTheme.typography.titleMedium)
                if (state.logs.isNotEmpty()) {
                    IconButton(onClick = onClearLogs, modifier = Modifier.testTag("clear_logs_button")) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteSweep,
                            contentDescription = "Effacer le journal",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        if (state.logs.isEmpty()) {
            item {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Text(
                        text = "Aucune action enregistrée. Sokafy pr.social ao amin'ny Chrome na Via Browser dia tsindrio Démarrer.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(16.dp)
                    )
                }
            }
        } else {
            items(state.logs.take(20), key = { it.id }) { entry ->
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = if (entry.isError) StopCrimson.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.dp,
                        if (entry.isError) StopCrimson.copy(alpha = 0.4f) else MaterialTheme.colorScheme.outlineVariant
                    )
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = entry.timestamp,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = entry.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (entry.isError) StopCrimson else MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }
}

@Composable
private fun BotControlCard(
    botState: BotRuntimeState,
    subtitle: String,
    allReady: Boolean,
    accentColor: Color,
    isServiceConnected: Boolean,
    openButtonLabel: String,
    tagPrefix: String,
    onStartOrResume: () -> Unit,
    onPause: () -> Unit,
    onStop: () -> Unit,
    onOpenBrowser: () -> Unit
) {
    val isRunning = botState.runStatus == RobotRunStatus.RUNNING ||
        botState.runStatus == RobotRunStatus.WAITING_LOADING
    val isPaused = botState.runStatus == RobotRunStatus.PAUSED
    val badgeColor = when (botState.runStatus) {
        RobotRunStatus.RUNNING -> SignalGreen
        RobotRunStatus.WAITING_LOADING -> WaitAmber
        RobotRunStatus.PAUSED -> WaitAmber
        RobotRunStatus.ERROR -> StopCrimson
        RobotRunStatus.IDLE -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = if (isRunning) 1.5.dp else 1.dp,
            color = if (isRunning) accentColor else MaterialTheme.colorScheme.outline
        )
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(accentColor.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Public,
                            contentDescription = botState.target.displayLabel,
                            tint = accentColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = botState.target.displayLabel,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = accentColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.4f))
                ) {
                    Text(
                        text = "${botState.sessionCompleted} ✓",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = accentColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(badgeColor))
                Text(
                    text = "${botState.runStatus.label} • ${botState.statusDetail}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = if (allReady) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                    contentDescription = if (allReady) "Installé" else "Non détecté",
                    tint = if (allReady) SignalGreen else WaitAmber,
                    modifier = Modifier.size(16.dp)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!isRunning) {
                    Button(
                        onClick = onStartOrResume,
                        enabled = isServiceConnected,
                        modifier = Modifier.weight(1f).height(48.dp).testTag("${tagPrefix}_robot_start_button"),
                        shape = MaterialTheme.shapes.medium,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isPaused) SignalGreen else accentColor
                        )
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(if (isPaused) "Reprendre" else "Démarrer", maxLines = 1)
                    }
                } else {
                    Button(
                        onClick = onPause,
                        modifier = Modifier.weight(1f).height(48.dp).testTag("${tagPrefix}_robot_pause_button"),
                        shape = MaterialTheme.shapes.medium,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = WaitAmber,
                            contentColor = Color(0xFF1F1600)
                        )
                    ) {
                        Icon(Icons.Rounded.Pause, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Pause", maxLines = 1)
                    }
                }

                if (isRunning || isPaused) {
                    Button(
                        onClick = onStop,
                        modifier = Modifier.height(48.dp).testTag("${tagPrefix}_robot_stop_button"),
                        shape = MaterialTheme.shapes.medium,
                        colors = ButtonDefaults.buttonColors(containerColor = StopCrimson)
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = "Stop", modifier = Modifier.size(18.dp))
                    }
                }

                FilledTonalButton(
                    onClick = onOpenBrowser,
                    modifier = Modifier.height(48.dp).testTag("${tagPrefix}_robot_open_button"),
                    shape = MaterialTheme.shapes.medium
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = "Ouvrir $openButtonLabel",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(openButtonLabel, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun MetricPill(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = accent
            )
        }
    }
}
