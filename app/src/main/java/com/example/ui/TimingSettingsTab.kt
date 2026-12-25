package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.data.BrokenLinkAction
import com.example.data.ReturnToChromeMode
import com.example.data.RobotConfig
import com.example.ui.theme.EmberOrange
import com.example.ui.theme.SignalGreen
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TimingSettingsTab(
    config: RobotConfig,
    updateStatus: UpdateUiStatus,
    onMinDelayChange: (Long) -> Unit,
    onMaxDelayChange: (Long) -> Unit,
    onFollowSettleDelayChange: (Long) -> Unit,
    onLoadingTimeoutChange: (Int) -> Unit,
    onMaxTasksChange: (Int) -> Unit,
    onReturnModeChange: (ReturnToChromeMode) -> Unit,
    onBrokenLinkActionChange: (BrokenLinkAction) -> Unit,
    onShowOverlayChange: (Boolean) -> Unit,
    onVoiceEnabledChange: (Boolean) -> Unit,
    onUserDisplayNameChange: (String) -> Unit,
    onAutoUpdateChange: (Boolean) -> Unit,
    onUpdateRepoChange: (String) -> Unit,
    onCheckUpdateNow: () -> Unit,
    onOpenUpdateUrl: (String) -> Unit,
    onTestVoice: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Auto-Update (24h) Card
        item {
            Card(
                shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.testTag("auto_update_settings_card")
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.SystemUpdate, contentDescription = null, tint = EmberOrange, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Mise à jour isan'andro (24h)", style = MaterialTheme.typography.titleMedium)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Fanamarinana automatique isaky ny 24h", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "Version ankehitriny : ${BuildConfig.VERSION_NAME} • Last check : ${formatTimestamp(config.lastUpdateCheckMs)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = config.autoUpdateCheckEnabled,
                            onCheckedChange = onAutoUpdateChange,
                            modifier = Modifier.testTag("toggle_auto_update")
                        )
                    }
                    OutlinedTextField(
                        value = config.updateRepoPath,
                        onValueChange = onUpdateRepoChange,
                        label = { Text("Dépôt GitHub (owner/repo)") },
                        placeholder = { Text("SetramarCel/BotRNI") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("update_repo_input")
                    )
                    if (updateStatus.message.isNotBlank()) {
                        Text(
                            text = updateStatus.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (config.latestUpdateTag.isNotBlank()) SignalGreen else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(
                            onClick = onCheckUpdateNow,
                            enabled = !updateStatus.isChecking,
                            modifier = Modifier.weight(1f).height(48.dp).testTag("check_update_button")
                        ) {
                            Text(if (updateStatus.isChecking) "Mitady…" else "Hizaha izao")
                        }
                        val linkToOpen = config.latestUpdateUrl.ifBlank {
                            "https://github.com/${config.updateRepoPath.trim().ifBlank { "SetramarCel/BotRNI" }}/actions"
                        }
                        OutlinedButton(
                            onClick = { onOpenUpdateUrl(linkToOpen) },
                            modifier = Modifier.height(48.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "Ouvrir GitHub", modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(if (config.latestUpdateTag.isNotBlank()) "Alaivo" else "GitHub")
                        }
                    }
                }
            }
        }

        // Combined Mode summary
        item {
            Card(
                shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Public, contentDescription = null, tint = EmberOrange, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Fomba fiasany mitambatra", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        text = "• Chrome : pr.social ao amin'ny Chrome + Instagram APK (Lite / Instagram).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "• Via Browser : pr.social sy Instagram Web ao anatiny Via iany (tsy mivoaka APK).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "• Miandry 2s alohan'ny Vérifier, ary manohana Suivre / S'abonner / Follow + J'adore (ambony sy ambany).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Voice settings (R'Nirina Marcel)
        item {
            Card(
                shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.testTag("voice_settings_card")
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.RecordVoiceOver, contentDescription = null, tint = EmberOrange, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Feo Vocal & Baiko", style = MaterialTheme.typography.titleMedium)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Feo fampidirana (averina isaky ny 3 min)", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "« Il est interdit de vendre cet APK, car le partager endommage le bot. »",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = config.voiceEnabled,
                            onCheckedChange = onVoiceEnabledChange,
                            modifier = Modifier.testTag("toggle_voice_enabled")
                        )
                    }
                    OutlinedTextField(
                        value = config.userDisplayName,
                        onValueChange = onUserDisplayNameChange,
                        label = { Text("Anarana tononina (Nom vocal)") },
                        placeholder = { Text("R'Nirina Marcel") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("user_display_name_input")
                    )
                    Button(
                        onClick = onTestVoice,
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("test_voice_button"),
                        colors = ButtonDefaults.buttonColors(containerColor = EmberOrange)
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Andramo ny feo (Tester)")
                    }
                }
            }
        }

        // Delays & Loading
        item {
            Card(
                shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Rythme & Chargements", style = MaterialTheme.typography.titleMedium)
                    SliderRow(
                        title = "Délai minimum",
                        valueLabel = formatMs(config.minHumanDelayMs),
                        value = config.minHumanDelayMs.toFloat(),
                        range = 300f..3000f,
                        onValueChange = { onMinDelayChange((it / 100f).roundToInt() * 100L) }
                    )
                    SliderRow(
                        title = "Délai maximum",
                        valueLabel = formatMs(config.maxHumanDelayMs),
                        value = config.maxHumanDelayMs.toFloat(),
                        range = (config.minHumanDelayMs + 200f)..4500f,
                        onValueChange = { onMaxDelayChange((it / 100f).roundToInt() * 100L) }
                    )
                    SliderRow(
                        title = "Attente après Suivre / S'abonner",
                        valueLabel = formatMs(config.followSettleDelayMs),
                        value = config.followSettleDelayMs.toFloat(),
                        range = 800f..4500f,
                        onValueChange = { onFollowSettleDelayChange((it / 100f).roundToInt() * 100L) }
                    )
                    SliderRow(
                        title = "Timeout chargement max",
                        valueLabel = "${config.loadingTimeoutSeconds}s",
                        value = config.loadingTimeoutSeconds.toFloat(),
                        range = 10f..60f,
                        onValueChange = { onLoadingTimeoutChange(it.roundToInt()) }
                    )
                }
            }
        }

        // Task limit
        item {
            Card(
                shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Limite par bot / session", style = MaterialTheme.typography.titleMedium)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val options = listOf(0 to "Illimité", 5 to "5", 10 to "10", 25 to "25", 50 to "50")
                        options.forEach { (count, label) ->
                            FilterChip(
                                selected = config.maxTasksPerRun == count,
                                onClick = { onMaxTasksChange(count) },
                                label = { Text(label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = EmberOrange.copy(alpha = 0.22f),
                                    selectedLabelColor = EmberOrange
                                )
                            )
                        }
                    }
                }
            }
        }

        // Return Mode
        item {
            Card(
                shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Retour d'App Instagram vers Chrome", style = MaterialTheme.typography.titleMedium)
                    ReturnToChromeMode.entries.forEach { mode ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = config.returnToChromeMode == mode,
                                onClick = { onReturnModeChange(mode) }
                            )
                            Column(modifier = Modifier.padding(start = 6.dp)) {
                                Text(mode.label, style = MaterialTheme.typography.titleSmall)
                                Text(mode.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }

        // Broken link action
        item {
            Card(
                shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Si un profil Instagram ne charge pas", style = MaterialTheme.typography.titleMedium)
                    BrokenLinkAction.entries.forEach { action ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = config.brokenLinkAction == action,
                                onClick = { onBrokenLinkActionChange(action) }
                            )
                            Column(modifier = Modifier.padding(start = 6.dp)) {
                                Text(action.label, style = MaterialTheme.typography.titleSmall)
                                Text(action.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }

        // Floating overlay switch
        item {
            Card(
                shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Panneau flottant unique (Chrome + Via)", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "Affiche un seul panneau flottant permettant de contrôler Chrome et Via séparément ou ensemble.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = config.showFloatingOverlay,
                        onCheckedChange = onShowOverlayChange,
                        modifier = Modifier.testTag("toggle_floating_overlay")
                    )
                }
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }
}

@Composable
private fun SliderRow(
    title: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(valueLabel, style = MaterialTheme.typography.labelMedium, color = EmberOrange)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(thumbColor = EmberOrange, activeTrackColor = EmberOrange)
        )
    }
}

private fun formatMs(ms: Long): String = String.format(Locale.US, "%.1fs", ms / 1000.0)

private fun formatTimestamp(ms: Long): String {
    if (ms <= 0L) return "mbola tsy natao"
    return SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(ms))
}
