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
    onSelectTarget: (RobotTarget) -> Unit,
    onStartLane: (RobotTarget) -> Unit,
    onPauseLane: (RobotTarget) -> Unit,
    onStopLane: (RobotTarget) -> Unit,
    onClearLogs: () -> Unit,
    onOpenGuideTab: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeTarget = state.selectedTarget
    val activeLane = if (activeTarget == RobotTarget.CHROME) state.chromeLane else state.firefoxLane
    val otherLane = if (activeTarget == RobotTarget.CHROME) state.firefoxLane else state.chromeLane
    val activeAccent = if (activeTarget == RobotTarget.CHROME) ChromeBlue else FirefoxOrange
    val activeBrowserInstalled = if (activeTarget == RobotTarget.CHROME) {
        state.installedApps.chromeInstalled
    } else {
        state.installedApps.firefoxInstalled
    }
    val igAppInstalled = state.installedApps.instagramLiteInstalled || state.installedApps.instagramFullInstalled

    val isActiveRunning = activeLane.runStatus == RobotRunStatus.RUNNING ||
        activeLane.runStatus == RobotRunStatus.WAITING_LOADING
    val isActivePaused = activeLane.runStatus == RobotRunStatus.PAUSED

    val statusColor by animateColorAsState(
        targetValue = when {
            !state.isServiceEnabled -> WaitAmber
            isActiveRunning -> SignalGreen
            isActivePaused -> EmberOrange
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
                                            "1 flottant actif • ${activeTarget.shortLabel} + App IG"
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
                                text = "PR.social + App Instagram",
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
                                "Safidio Chrome na Firefox eto ambany — 1 ihany ny flottant miseho. Rehefa manao Pause Chrome ianao dia soloana ny kaonty Instagram dia fidio Firefox."
                            } else {
                                "Activez falieryzaoahhh dans Paramètres > Accessibilité pour afficher le bouton flottant choisi (Chrome ou Firefox + App Instagram)."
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
                                label = activeTarget.shortLabel,
                                value = "${activeLane.sessionCompleted}",
                                accent = activeAccent,
                                modifier = Modifier.weight(1f)
                            )
                            MetricPill(
                                label = otherLane.target.shortLabel,
                                value = "${otherLane.sessionCompleted}",
                                accent = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                            MetricPill(
                                label = "Total",
                                value = "${state.totalCompleted}",
                                accent = SignalGreen,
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
                        }
                    }
                }
            }
        }

        // 2. Single Floating Overlay Selector (Chrome vs Firefox — only 1 visible at a time)
        item {
            Card(
                shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Safidio ny flottant hampiasaina",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "1 ihany no miseho eo ambony écran (miaraka amin'ny application Instagram).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        TargetSelectorChip(
                            target = RobotTarget.CHROME,
                            count = state.chromeLane.sessionCompleted,
                            selected = activeTarget == RobotTarget.CHROME,
                            accentColor = ChromeBlue,
                            onClick = { onSelectTarget(RobotTarget.CHROME) },
                            modifier = Modifier.weight(1f)
                        )
                        TargetSelectorChip(
                            target = RobotTarget.FIREFOX,
                            count = state.firefoxLane.sessionCompleted,
                            selected = activeTarget == RobotTarget.FIREFOX,
                            accentColor = FirefoxOrange,
                            onClick = { onSelectTarget(RobotTarget.FIREFOX) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // 3. Active Robot Control Card (Selected Browser + Native Instagram App)
        item {
            val igLabel = when {
                state.installedApps.instagramLiteInstalled -> "Instagram Lite prêt"
                state.installedApps.instagramFullInstalled -> "App Instagram prête"
                else -> "App Instagram tsy hita"
            }
            DualRobotControlCard(
                lane = activeLane,
                accentColor = activeAccent,
                subtitle = "${activeTarget.shortLabel} + $igLabel",
                isServiceEnabled = state.isServiceEnabled,
                isBrowserInstalled = activeBrowserInstalled && igAppInstalled,
                onStart = { onStartLane(activeTarget) },
                onPause = { onPauseLane(activeTarget) },
                onStop = { onStopLane(activeTarget) },
                onOpenBrowser = { onOpenBrowserPrSocial(activeTarget) },
                tagPrefix = if (activeTarget == RobotTarget.CHROME) "chrome_robot" else "firefox_robot"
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
                            text = "Fomba fiasany (${activeTarget.shortLabel} + App IG)",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    Text(
                        text = "Rehefa manokatra lien Instagram avy ao amin'ny ${activeTarget.shortLabel} izy dia miditra ao amin'ny application Instagram (tadidiny aloha ny @anaran'olona), manao Suivre / S'abonner na J'aime, dia miverina eo amin'ny ${activeTarget.shortLabel}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val activeStep = if (isActiveRunning) activeLane.currentStep else WorkflowStep.IDLE
                    val steps = listOf(
                        WorkflowStep.SELECT_TASK to "Tsindry « Abonnement / J'aime » (tsisy Commentaire)",
                        WorkflowStep.OPEN_INSTAGRAM to "Sokafany ao amin'ny App Instagram",
                        WorkflowStep.WAIT_AND_SUIVRE to "Hamarino @username dia Suivre / J'aime",
                        WorkflowStep.RETURN_TO_CHROME to "Miverina ao amin'ny ${activeTarget.shortLabel}",
                        WorkflowStep.TAP_VERIFIER to "Vérifier sy Tâche suivante"
                    )
                    steps.forEach { (step, desc) ->
                        PipelineStepRow(
                            number = step.stepNumber,
                            title = step.label,
                            description = desc,
                            isActive = activeStep == step && isActiveRunning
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
                        text = "Aucune action enregistrée. Safidio Chrome na Firefox (+ App Instagram) dia tsindrio Démarrer.",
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
private fun TargetSelectorChip(
    target: RobotTarget,
    count: Int,
    selected: Boolean,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = if (selected) accentColor.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) accentColor else MaterialTheme.colorScheme.outline
        ),
        modifier = modifier
            .height(58.dp)
            .testTag("select_target_${target.name.lowercase()}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(if (selected) accentColor else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f))
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = target.shortLabel,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = if (selected) accentColor else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "$count ✓",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Actif",
                    tint = accentColor,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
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
