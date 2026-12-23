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
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import com.example.data.BrokenLinkAction
import com.example.data.BrowserProfileMode
import com.example.data.ReturnToChromeMode
import com.example.data.RobotConfig
import com.example.ui.theme.EmberOrange
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TimingSettingsTab(
    config: RobotConfig,
    onBrowserProfileModeChange: (BrowserProfileMode) -> Unit,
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
    onTestVoice: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Card(
                shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.testTag("browser_mode_settings_card")
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Public,
                            contentDescription = null,
                            tint = EmberOrange,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Flottant actif (Chrome / Firefox + App IG)",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    BrowserProfileMode.entries.forEach { mode ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = config.browserProfileMode == mode,
                                onClick = { onBrowserProfileModeChange(mode) },
                                modifier = Modifier.testTag("browser_mode_${mode.name.lowercase()}")
                            )
                            Column(modifier = Modifier.padding(start = 6.dp)) {
                                Text(mode.label, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    mode.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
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
                        Icon(
                            imageVector = Icons.Rounded.RecordVoiceOver,
                            contentDescription = null,
                            tint = EmberOrange,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Feo Vocal & Baiko",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Feo fampidirana (averina isaky ny 3 min)",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = "Annonce en français au démarrage puis toutes les 3 minutes : « [Nom] a créé cette application, et elle n'est pas à vendre. »",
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
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("user_display_name_input")
                    )

                    FilledTonalButton(
                        onClick = onTestVoice,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("test_voice_button")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Andramo ny feo (Tester)")
                    }
                }
            }
        }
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
                    Text(
                        text = "Rythme humain & Chargements",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "Le robot choisit un délai aléatoire entre Min et Max avant chaque clic, et attend la fin des chargements.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    SliderRow(
                        title = "Délai humain minimum",
                        valueLabel = formatMs(config.minHumanDelayMs),
                        value = config.minHumanDelayMs.toFloat(),
                        range = 400f..3000f,
                        onValueChange = { onMinDelayChange((it / 100f).roundToInt() * 100L) }
                    )

                    SliderRow(
                        title = "Délai humain maximum",
                        valueLabel = formatMs(config.maxHumanDelayMs),
                        value = config.maxHumanDelayMs.toFloat(),
                        range = (config.minHumanDelayMs + 200f)..4500f,
                        onValueChange = { onMaxDelayChange((it / 100f).roundToInt() * 100L) }
                    )

                    SliderRow(
                        title = "Attente après clic « Suivre »",
                        valueLabel = formatMs(config.followSettleDelayMs),
                        value = config.followSettleDelayMs.toFloat(),
                        range = 1000f..5000f,
                        onValueChange = { onFollowSettleDelayChange((it / 100f).roundToInt() * 100L) }
                    )

                    SliderRow(
                        title = "Timeout max de chargement",
                        valueLabel = "${config.loadingTimeoutSeconds}s",
                        value = config.loadingTimeoutSeconds.toFloat(),
                        range = 10f..45f,
                        onValueChange = { onLoadingTimeoutChange(it.roundToInt()) }
                    )
                }
            }
        }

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
                    Text(
                        text = "Limite de boucle par session",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "Nombre de tâches avant arrêt automatique (ou Illimité jusqu'à Stop).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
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
                    Text(
                        text = "Retour d'App Instagram vers navigateur",
                        style = MaterialTheme.typography.titleMedium
                    )
                    ReturnToChromeMode.entries.forEach { mode ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = config.returnToChromeMode == mode,
                                onClick = { onReturnModeChange(mode) }
                            )
                            Column(modifier = Modifier.padding(start = 6.dp)) {
                                Text(mode.label, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    mode.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }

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
                    Text(
                        text = "Si un profil Instagram ne charge pas",
                        style = MaterialTheme.typography.titleMedium
                    )
                    BrokenLinkAction.entries.forEach { action ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = config.brokenLinkAction == action,
                                onClick = { onBrokenLinkActionChange(action) }
                            )
                            Column(modifier = Modifier.padding(start = 6.dp)) {
                                Text(action.label, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    action.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Card(
                shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Panneau flottant Démarrer / Stop",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = "Affiche un seul panneau flottant (Chrome ou Firefox) par-dessus le navigateur et l'application Instagram.",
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
            Text(
                valueLabel,
                style = MaterialTheme.typography.labelMedium,
                color = EmberOrange
            )
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = EmberOrange,
                activeTrackColor = EmberOrange
            )
        )
    }
}

private fun formatMs(ms: Long): String {
    val sec = ms / 1000.0
    return String.format("%.1fs", sec)
}
