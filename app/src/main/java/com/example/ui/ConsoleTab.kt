package com.example.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Stop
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
import com.example.automation.RobotLaneUiState
import com.example.automation.RobotRunStatus
import com.example.automation.RobotTarget
import com.example.automation.WorkflowStep
import com.example.ui.theme.EmberOrange
import com.example.ui.theme.SignalGreen
import com.example.ui.theme.StopCrimson
import com.example.ui.theme.WaitAmber

private val ChromeBlue = Color(0xFF3B82F6)
private val FirefoxOrange = Color(0xFFFF6B2C)

@Composable
fun ConsoleTab(
    state: RobotDashboardUiState,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenBrowserPrSocial: (RobotTarget) -> Unit,
    onOpenVoiceCommand: () -> Unit,
    onStartLane: (RobotTarget) -> Unit,
    onPauseLane: (RobotTarget) -> Unit,
    onStopLane: (RobotTarget) -> Unit,
    onStartAll: () -> Unit,
    onPauseAll: () -> Unit,
    onStopAll: () -> Unit,
    onClearLogs: () -> Unit,
    onOpenGuideTab: () -> Unit,
    modifier: Modifier = Modifier
) {
    val anyRunning = state.chromeLane.runStatus == RobotRunStatus.RUNNING ||
        state.chromeLane.runStatus == RobotRunStatus.WAITING_LOADING ||
        state.firefoxLane.runStatus == RobotRunStatus.RUNNING ||
        state.firefoxLane.runStatus == RobotRunStatus.WAITING_LOADING
    val anyPaused = state.chromeLane.runStatus == RobotRunStatus.PAUSED ||
        state.firefoxLane.runStatus == RobotRunStatus.PAUSED

    val statusColor by animateColorAsState(
        targetValue = when {
            !state.isServiceEnabled -> WaitAmber
            anyRunning -> SignalGreen
            anyPaused -> EmberOrange
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        label = "status_color"
    )

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Hero Banner + Global Summary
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
                            .height(126.dp)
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
                                        colors = listOf(
                                            Color(0x330E1117),
                                            Color(0xEE161B22)
                                        )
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
                                        text = if (state.isServiceEnabled) {
                                            "2 robots Web actifs • 2 flottants"
                                        } else {
                                            "Accessibilité requise"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = statusColor
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "PR.social Chrome & Firefox",
                                style = MaterialTheme.typography.headlineSmall,
                                color = Color(0xFFF3F6FC)
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = if (state.isServiceEnabled) {
                                "Mijanona ao anaty navigateur avy ny Chrome sy Firefox (IG Web — tsy mila APK Instagram). Afaka manao Pause ny iray tsy manakorontana ny iray!"
                            } else {
                                "Activez falieryzaoahhh dans Paramètres > Accessibilité pour afficher les 2 boutons flottants (Chrome & Firefox)."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (state.config.voiceEnabled && state.lastVoiceAnnouncement.isNotBlank()) {
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = EmberOrange.copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, EmberOrange.copy(alpha = 0.35f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("voice_announcement_banner")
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
                                        color = MaterialTheme.colorScheme.onSurface,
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
                            MetricPill(
                                label = "Session (2)",
                                value = "${state.sessionCompleted}",
                                accent = EmberOrange,
                                modifier = Modifier.weight(1f)
                            )
                            MetricPill(
                                label = "Total vérifié",
                                value = "${state.totalCompleted}",
                                accent = SignalGreen,
                                modifier = Modifier.weight(1f)
                            )
                            MetricPill(
                                label = "Limite/robot",
                                value = if (state.config.maxTasksPerRun == 0) "∞" else "${state.config.maxTasksPerRun}",
                                accent = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        if (!state.isServiceEnabled) {
                            Button(
                                onClick = onOpenAccessibilitySettings,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .testTag("enable_accessibility_button"),
                                shape = MaterialTheme.shapes.medium,
                                colors = ButtonDefaults.buttonColors(containerColor = EmberOrange)
                            ) {
                                Icon(Icons.Rounded.AccessibilityNew, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Activer dans Accessibilité", style = MaterialTheme.typography.labelLarge)
                            }
                            OutlinedButton(
                                onClick = onOpenGuideTab,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("open_guide_button"),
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
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("start_all_robots_button"),
                                    shape = MaterialTheme.shapes.medium,
                                    colors = ButtonDefaults.buttonColors(containerColor = SignalGreen)
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Alefa ny 2", maxLines = 1)
                                }
                                Button(
                                    onClick = onPauseAll,
                                    enabled = anyRunning,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("pause_all_robots_button"),
                                    shape = MaterialTheme.shapes.medium,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = WaitAmber,
                                        contentColor = Color(0xFF1F1600)
                                    )
                                ) {
                                    Icon(Icons.Rounded.Pause, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Pause 2", maxLines = 1)
                                }
                                Button(
                                    onClick = onStopAll,
                                    enabled = anyRunning || anyPaused,
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("stop_all_robots_button"),
                                    shape = MaterialTheme.shapes.medium,
                                    colors = ButtonDefaults.buttonColors(containerColor = StopCrimson)
                                ) {
                                    Icon(Icons.Rounded.Stop, contentDescription = "Tout arrêter", modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Robot Card #1: PR.social Chrome (Web-only, no IG APK)
        item {
            DualRobotControlCard(
                lane = state.chromeLane,
                accentColor = ChromeBlue,
                subtitle = "Chrome Web + Instagram Web (tsisy APK IG)",
                isServiceEnabled = state.isServiceEnabled,
                isBrowserInstalled = state.installedApps.chromeInstalled,
                onStart = { onStartLane(RobotTarget.CHROME) },
                onPause = { onPauseLane(RobotTarget.CHROME) },
                onStop = { onStopLane(RobotTarget.CHROME) },
                onOpenBrowser = { onOpenBrowserPrSocial(RobotTarget.CHROME) },
                tagPrefix = "chrome_robot"
            )
        }

        // 3. Robot Card #2: PR.social Firefox (Web-only, no IG APK)
        item {
            DualRobotControlCard(
                lane = state.firefoxLane,
                accentColor = FirefoxOrange,
                subtitle = "Firefox Web + Instagram Web (tsisy APK IG)",
                isServiceEnabled = state.isServiceEnabled,
                isBrowserInstalled = state.installedApps.firefoxInstalled,
                onStart = { onStartLane(RobotTarget.FIREFOX) },
                onPause = { onPauseLane(RobotTarget.FIREFOX) },
                onStop = { onStopLane(RobotTarget.FIREFOX) },
                onOpenBrowser = { onOpenBrowserPrSocial(RobotTarget.FIREFOX) },
                tagPrefix = "firefox_robot"
            )
        }

        // 4. Voice Command Button
        if (state.isServiceEnabled) {
            item {
                OutlinedButton(
                    onClick = onOpenVoiceCommand,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("voice_command_button"),
                    shape = MaterialTheme.shapes.medium
                ) {
                    Icon(Icons.Rounded.Mic, contentDescription = null, tint = EmberOrange)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Baiko @ Feo (Commande vocale)")
                }
            }
        }

        // 5. Compact 7-Step Web Pipeline Summary
        item {
            Card(
                shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.SmartToy,
                            contentDescription = null,
                            tint = EmberOrange,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Fomba fiasany (Chrome & Firefox Web)",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    Text(
                        text = "Samy manana ny bouton flottant-ny ny PR.social Chrome sy PR.social Firefox. Rehefa zaraina 2 ny écran dia afaka miasa miaraka izy 2, ary mijanona ao anaty navigateur avy ny Instagram Web.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val activeStep = when {
                        state.chromeLane.runStatus == RobotRunStatus.RUNNING -> state.chromeLane.currentStep
                        state.firefoxLane.runStatus == RobotRunStatus.RUNNING -> state.firefoxLane.currentStep
                        else -> WorkflowStep.IDLE
                    }
                    val steps = listOf(
                        WorkflowStep.SELECT_TASK to "Tsindry « Abonnement / J'aime » (tsisy Commentaire)",
                        WorkflowStep.OPEN_INSTAGRAM to "Sokafany ao anaty onglet Instagram Web",
                        WorkflowStep.WAIT_AND_SUIVRE to "Suivre / J'aime ao anaty navigateur ihany",
                        WorkflowStep.RETURN_TO_CHROME to "Miverina amin'ny onglet pr.social",
                        WorkflowStep.TAP_VERIFIER to "Vérifier sy Tâche suivante"
                    )
                    steps.forEach { (step, desc) ->
                        PipelineStepRow(
                            number = step.stepNumber,
                            title = step.label,
                            description = desc,
                            isActive = activeStep == step && anyRunning
                        )
                    }
                }
            }
        }

        // 6. Live Logs Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Journal en direct",
                    style = MaterialTheme.typography.titleMedium
                )
                if (state.logs.isNotEmpty()) {
                    IconButton(
                        onClick = onClearLogs,
                        modifier = Modifier.testTag("clear_logs_button")
                    ) {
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
                        text = "Aucune action enregistrée. Activez le service puis démarrez Chrome, Firefox, ou les deux.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                    )
                }
            }
        } else {
            items(state.logs.take(18), key = { it.id }) { entry ->
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = if (entry.isError) StopCrimson.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.dp,
                        if (entry.isError) StopCrimson.copy(alpha = 0.4f) else MaterialTheme.colorScheme.outlineVariant
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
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
private fun DualRobotControlCard(
    lane: RobotLaneUiState,
    accentColor: Color,
    subtitle: String,
    isServiceEnabled: Boolean,
    isBrowserInstalled: Boolean,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onStop: () -> Unit,
    onOpenBrowser: () -> Unit,
    tagPrefix: String
) {
    val isRunning = lane.runStatus == RobotRunStatus.RUNNING ||
        lane.runStatus == RobotRunStatus.WAITING_LOADING
    val isPaused = lane.runStatus == RobotRunStatus.PAUSED
    val badgeColor = when (lane.runStatus) {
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
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(accentColor.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Public,
                            contentDescription = lane.target.displayName,
                            tint = accentColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = lane.target.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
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
                        text = "${lane.sessionCompleted} ✓",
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
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(badgeColor)
                )
                Text(
                    text = "${lane.runStatus.label} • ${lane.statusDetail}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = if (isBrowserInstalled) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                    contentDescription = if (isBrowserInstalled) "Installé" else "Non détecté",
                    tint = if (isBrowserInstalled) SignalGreen else WaitAmber,
                    modifier = Modifier.size(16.dp)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!isRunning) {
                    Button(
                        onClick = onStart,
                        enabled = isServiceEnabled,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("${tagPrefix}_start_button"),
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
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("${tagPrefix}_pause_button"),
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
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("${tagPrefix}_stop_button"),
                        shape = MaterialTheme.shapes.medium,
                        colors = ButtonDefaults.buttonColors(containerColor = StopCrimson)
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = "Stop ${lane.target.shortLabel}", modifier = Modifier.size(18.dp))
                    }
                }

                FilledTonalButton(
                    onClick = onOpenBrowser,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("${tagPrefix}_open_button"),
                    shape = MaterialTheme.shapes.medium
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = "Ouvrir ${lane.target.shortLabel}",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(lane.target.shortLabel, maxLines = 1)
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

@Composable
private fun PipelineStepRow(
    number: Int,
    title: String,
    description: String,
    isActive: Boolean
) {
    val bg = if (isActive) EmberOrange.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    val borderColor = if (isActive) EmberOrange else Color.Transparent

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(bg)
            .border(1.dp, borderColor, MaterialTheme.shapes.small)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(if (isActive) EmberOrange else MaterialTheme.colorScheme.outline),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "$number",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = if (isActive) EmberOrange else MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
