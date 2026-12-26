package com.example.ui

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
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SystemUpdate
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
import com.example.data.BotRunStatus
import com.example.data.BotRuntimeState
import com.example.data.BotTarget
import com.example.data.LogEntry
import com.example.data.UpdateInfo
import com.example.ui.theme.ChromeAccent
import com.example.ui.theme.ErrorRed
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.ViaAccent
import com.example.ui.theme.WarningAmber

@Composable
fun HomeTab(
    serviceConnected: Boolean,
    chromeState: BotRuntimeState,
    viaState: BotRuntimeState,
    logs: List<LogEntry>,
    updateInfo: UpdateInfo?,
    onOpenAccessibility: () -> Unit,
    onOpenChrome: () -> Unit,
    onOpenVia: () -> Unit,
    onStartBot: (BotTarget) -> Unit,
    onPauseBot: (BotTarget) -> Unit,
    onStopBot: (BotTarget) -> Unit,
    onStartBoth: () -> Unit,
    onStopBoth: () -> Unit,
    onClearLogs: () -> Unit,
    onOpenRelease: (String) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            HeroCard(serviceConnected = serviceConnected, onOpenAccessibility = onOpenAccessibility)
        }

        if (updateInfo?.hasUpdate == true) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp).fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SystemUpdate,
                            contentDescription = "Mise à jour disponible",
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Nouvelle version v${updateInfo.latestVersion}",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                text = "Disponible sur GitHub Releases",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                        FilledTonalButton(
                            onClick = { onOpenRelease(updateInfo.releaseUrl) },
                            modifier = Modifier.testTag("open_update_button")
                        ) {
                            Text("Ouvrir")
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onStartBoth,
                    enabled = serviceConnected,
                    modifier = Modifier.weight(1f).testTag("start_both_button")
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Lancer les 2")
                }
                OutlinedButton(
                    onClick = onStopBoth,
                    modifier = Modifier.weight(1f).testTag("stop_both_button")
                ) {
                    Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Tout arrêter")
                }
            }
        }

        item {
            BotControlCard(
                state = chromeState,
                accent = ChromeAccent,
                subtitle = "PR.social Chrome · Version ordinateur",
                enabled = serviceConnected,
                onOpenBrowser = onOpenChrome,
                onStart = { onStartBot(BotTarget.CHROME) },
                onPause = { onPauseBot(BotTarget.CHROME) },
                onStop = { onStopBot(BotTarget.CHROME) }
            )
        }

        item {
            BotControlCard(
                state = viaState,
                accent = ViaAccent,
                subtitle = "PR.social Via · Instagram Web intégré",
                enabled = serviceConnected,
                onOpenBrowser = onOpenVia,
                onStart = { onStartBot(BotTarget.VIA) },
                onPause = { onPauseBot(BotTarget.VIA) },
                onStop = { onStopBot(BotTarget.VIA) }
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Journal en direct",
                    style = MaterialTheme.typography.titleMedium
                )
                IconButton(
                    onClick = onClearLogs,
                    modifier = Modifier.testTag("clear_logs_button")
                ) {
                    Icon(Icons.Rounded.DeleteSweep, contentDescription = "Effacer le journal")
                }
            }
        }

        if (logs.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Aucune activité pour le moment. Ouvrez Chrome et Via en écran partagé (version ordinateur), puis appuyez sur Démarrer.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(logs, key = { it.id }) { entry ->
                LogRow(entry = entry)
            }
        }
    }
}

@Composable
private fun HeroCard(
    serviceConnected: Boolean,
    onOpenAccessibility: () -> Unit
) {
    Card(
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(modifier = Modifier.fillMaxWidth().height(168.dp)) {
            Image(
                painter = painterResource(id = R.drawable.img_robot_hero),
                contentDescription = stringResource(R.string.cd_hero_banner),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0x660B1220),
                                Color(0xE60B1220)
                            )
                        )
                    )
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (serviceConnected) SuccessGreen.copy(alpha = 0.22f) else ErrorRed.copy(alpha = 0.22f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = if (serviceConnected) Icons.Rounded.CheckCircle else Icons.Rounded.AccessibilityNew,
                            contentDescription = null,
                            tint = if (serviceConnected) SuccessGreen else Color(0xFFFCA5A5),
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (serviceConnected) "Accessibilité active" else "Accessibilité inactive",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Double écran · Desktop",
                            style = MaterialTheme.typography.titleLarge,
                            color = Color.White
                        )
                        Text(
                            text = "Chrome + Via indépendants · Tâches ↔ Portefeuille",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFCBD5E1)
                        )
                    }
                    if (!serviceConnected) {
                        Button(
                            onClick = onOpenAccessibility,
                            modifier = Modifier.testTag("enable_accessibility_button")
                        ) {
                            Text("Activer")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BotControlCard(
    state: BotRuntimeState,
    accent: Color,
    subtitle: String,
    enabled: Boolean,
    onOpenBrowser: () -> Unit,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onStop: () -> Unit
) {
    val statusColor = when (state.status) {
        BotRunStatus.RUNNING -> SuccessGreen
        BotRunStatus.WAITING_LOADING, BotRunStatus.WAITING_VERIFY -> WarningAmber
        BotRunStatus.PROTECTION_PAUSE -> ErrorRed
        BotRunStatus.PAUSED -> ChromeAccent
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(accent)
                    )
                    Column {
                        Text(
                            text = state.target.fullLabel,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(
                    onClick = onOpenBrowser,
                    modifier = Modifier.testTag("open_${state.target.name.lowercase()}_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = "Ouvrir ${state.target.shortLabel}",
                        tint = accent
                    )
                }
            }

            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Text(
                        text = state.status.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = statusColor
                    )
                    Text(
                        text = state.detail,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                StatChip(label = "Faites", value = "${state.tasksCompleted}")
                StatChip(label = "Déjà suivi", value = "${state.skippedAlreadyDone}")
                StatChip(label = "Actualis.", value = "${state.refreshCycles}")
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val isRunningNow = state.isRunning && !state.isPaused
                Button(
                    onClick = if (isRunningNow) onPause else onStart,
                    enabled = enabled,
                    colors = ButtonDefaults.buttonColors(containerColor = if (isRunningNow) WarningAmber else accent),
                    modifier = Modifier
                        .weight(1f)
                        .testTag(if (isRunningNow) "pause_${state.target.name.lowercase()}" else "start_${state.target.name.lowercase()}")
                ) {
                    Icon(
                        imageVector = if (isRunningNow) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(if (isRunningNow) "Pause" else if (state.isPaused) "Reprendre" else "Démarrer")
                }
                OutlinedButton(
                    onClick = onStop,
                    modifier = Modifier.testTag("stop_${state.target.name.lowercase()}")
                ) {
                    Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Stop")
                }
            }
        }
    }
}

@Composable
private fun StatChip(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun LogRow(entry: LogEntry) {
    val badgeColor = when (entry.target) {
        BotTarget.CHROME -> ChromeAccent
        BotTarget.VIA -> ViaAccent
        null -> MaterialTheme.colorScheme.primary
    }
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = entry.timeText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            entry.target?.let { t ->
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = badgeColor.copy(alpha = 0.18f)
                ) {
                    Text(
                        text = t.shortLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = badgeColor,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
            Text(
                text = entry.message,
                style = MaterialTheme.typography.bodySmall,
                color = if (entry.isError) ErrorRed else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
