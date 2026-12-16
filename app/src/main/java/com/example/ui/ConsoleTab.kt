package com.example.ui

import androidx.compose.animation.animateColorAsState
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
import com.example.automation.RobotRunStatus
import com.example.automation.WorkflowStep
import com.example.ui.theme.EmberOrange
import com.example.ui.theme.SignalGreen
import com.example.ui.theme.StopCrimson
import com.example.ui.theme.WaitAmber

@Composable
fun ConsoleTab(
    state: RobotDashboardUiState,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenChromePrSocial: () -> Unit,
    onOpenVoiceCommand: () -> Unit,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onStop: () -> Unit,
    onClearLogs: () -> Unit,
    onOpenGuideTab: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isRunning = state.runStatus == RobotRunStatus.RUNNING ||
        state.runStatus == RobotRunStatus.WAITING_LOADING
    val isPaused = state.runStatus == RobotRunStatus.PAUSED

    val statusColor by animateColorAsState(
        targetValue = when {
            !state.isServiceEnabled -> WaitAmber
            state.runStatus == RobotRunStatus.RUNNING -> SignalGreen
            state.runStatus == RobotRunStatus.WAITING_LOADING -> WaitAmber
            state.runStatus == RobotRunStatus.PAUSED -> EmberOrange
            state.runStatus == RobotRunStatus.ERROR -> StopCrimson
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        label = "status_color"
    )

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Hero Automation Console Banner
        item {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.outline
                )
            ) {
                Column {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(144.dp)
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
                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Surface(
                                    color = statusColor.copy(alpha = 0.18f),
                                    shape = RoundedCornerShape(50),
                                    border = androidx.compose.foundation.BorderStroke(
                                        1.dp,
                                        statusColor.copy(alpha = 0.5f)
                                    )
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
                                                state.runStatus.label
                                            } else {
                                                "Accessibilité requise"
                                            },
                                            style = MaterialTheme.typography.labelMedium,
                                            color = statusColor
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "Robot pr.social × IG Lite",
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = Color(0xFFF3F6FC)
                                )
                            }
                        }
                    }

                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = if (state.isServiceEnabled) {
                                state.statusDetail
                            } else {
                                "Activez falieryzaoahhh dans Paramètres > Accessibilité pour afficher le contrôle flottant et démarrer."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (state.config.voiceEnabled && state.lastVoiceAnnouncement.isNotBlank()) {
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = EmberOrange.copy(alpha = 0.12f),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    EmberOrange.copy(alpha = 0.35f)
                                ),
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

                        // Metrics strip
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            MetricPill(
                                label = "Session",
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
                                label = "Limite",
                                value = if (state.config.maxTasksPerRun == 0) "∞" else "${state.config.maxTasksPerRun}",
                                accent = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        // Primary Action Controls
                        if (!state.isServiceEnabled) {
                            Button(
                                onClick = onOpenAccessibilitySettings,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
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
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                if (!isRunning) {
                                    Button(
                                        onClick = onStart,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(52.dp)
                                            .testTag("start_robot_button"),
                                        shape = MaterialTheme.shapes.medium,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = if (isPaused) SignalGreen else EmberOrange
                                        )
                                    ) {
                                        Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (isPaused) "Reprendre" else "Démarrer",
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                    }
                                } else {
                                    Button(
                                        onClick = onPause,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(52.dp)
                                            .testTag("pause_robot_button"),
                                        shape = MaterialTheme.shapes.medium,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = WaitAmber,
                                            contentColor = Color(0xFF1F1600)
                                        )
                                    ) {
                                        Icon(Icons.Rounded.Pause, contentDescription = null)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Pause", style = MaterialTheme.typography.labelLarge)
                                    }
                                }

                                if (isRunning || isPaused) {
                                    Button(
                                        onClick = onStop,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(52.dp)
                                            .testTag("stop_robot_button"),
                                        shape = MaterialTheme.shapes.medium,
                                        colors = ButtonDefaults.buttonColors(containerColor = StopCrimson)
                                    ) {
                                        Icon(Icons.Rounded.Stop, contentDescription = null)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Stop", style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                            }

                            FilledTonalButton(
                                onClick = onOpenChromePrSocial,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("open_pr_social_button"),
                                shape = MaterialTheme.shapes.medium
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Ouvrir pr.social/tasks dans Chrome")
                            }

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
                }
            }
        }

        // 2. Installed Target Apps Check
        item {
            Card(
                shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AppPresenceChip(
                        title = "Chrome",
                        installed = state.installedApps.chromeInstalled,
                        modifier = Modifier.weight(1f)
                    )
                    AppPresenceChip(
                        title = "Instagram Lite",
                        installed = state.installedApps.instagramLiteInstalled ||
                            state.installedApps.instagramFullInstalled,
                        subtitle = if (!state.installedApps.instagramLiteInstalled && state.installedApps.instagramFullInstalled) {
                            "IG standard détecté"
                        } else null,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // 3. Live 7-Step Automation Pipeline
        item {
            Card(
                shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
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
                            text = "Séquence automatique détectée",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    Text(
                        text = "Le robot attend les chargements à chaque étape avant de cliquer, puis boucle automatiquement.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    val steps = listOf(
                        WorkflowStep.SELECT_TASK to "Clique « Abonnement sur Instagram »",
                        WorkflowStep.TAP_COMMENCER to "Attend l'ouverture puis clique « Commencer »",
                        WorkflowStep.OPEN_INSTAGRAM to "Attend le lien et clique « www.instagram »",
                        WorkflowStep.WAIT_AND_SUIVRE to "Attend chargement IG Lite puis clique « Suivre »",
                        WorkflowStep.RETURN_TO_CHROME to "Revient automatiquement sur Chrome (pr.social)",
                        WorkflowStep.TAP_VERIFIER to "Clique « Vérifier mon abonnement » et attend",
                        WorkflowStep.TAP_NEXT_TASK to "Clique « Tâche suivante → » puis recommence"
                    )

                    steps.forEach { (step, desc) ->
                        val active = state.currentStep == step && isRunning
                        PipelineStepRow(
                            number = step.stepNumber,
                            title = step.label,
                            description = desc,
                            isActive = active
                        )
                    }
                }
            }
        }

        // 4. Execution Logs Header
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
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Text(
                        text = "Aucune action enregistrée pour le moment. Activez le service puis appuyez sur Démarrer.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                    )
                }
            }
        } else {
            items(state.logs.take(15), key = { it.id }) { entry ->
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = if (entry.isError) {
                        StopCrimson.copy(alpha = 0.12f)
                    } else {
                        MaterialTheme.colorScheme.surface
                    },
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        if (entry.isError) StopCrimson.copy(alpha = 0.4f) else MaterialTheme.colorScheme.outlineVariant
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 9.dp),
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
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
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
private fun AppPresenceChip(
    title: String,
    installed: Boolean,
    subtitle: String? = null,
    modifier: Modifier = Modifier
) {
    val tint = if (installed) SignalGreen else WaitAmber
    Row(
        modifier = modifier
            .clip(MaterialTheme.shapes.small)
            .background(tint.copy(alpha = 0.10f))
            .border(1.dp, tint.copy(alpha = 0.35f), MaterialTheme.shapes.small)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (installed) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Column {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle ?: if (installed) "Installé" else "Non détecté",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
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
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(if (isActive) EmberOrange else MaterialTheme.colorScheme.outline),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "$number",
                style = MaterialTheme.typography.labelMedium,
                color = Color.White
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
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
