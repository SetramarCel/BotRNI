package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.AppConfig
import com.example.data.BrokenLinkAction
import com.example.data.UpdateInfo
import kotlin.math.roundToLong

@Composable
fun SettingsTab(
    config: AppConfig,
    updateInfo: UpdateInfo?,
    onUpdateConfig: ((AppConfig) -> AppConfig) -> Unit,
    onTestVoice: () -> Unit,
    onCheckUpdates: () -> Unit,
    onOpenRelease: (String) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Vitesses & Délais", style = MaterialTheme.typography.titleMedium)

                    SliderRow(
                        title = "Réaction du bot",
                        valueText = "${config.actionIntervalMs} ms",
                        value = config.actionIntervalMs.toFloat(),
                        range = 50f..400f,
                        onValueChange = { v -> onUpdateConfig { it.copy(actionIntervalMs = v.roundToLong()) } }
                    )

                    SliderRow(
                        title = "Attente avant Vérifier",
                        valueText = "${String.format("%.1f", config.postReturnVerifyDelayMs / 1000.0)} s",
                        value = config.postReturnVerifyDelayMs.toFloat(),
                        range = 1500f..5000f,
                        onValueChange = { v -> onUpdateConfig { it.copy(postReturnVerifyDelayMs = (v / 100f).roundToLong() * 100L) } }
                    )

                    SliderRow(
                        title = "Délai après clic Suivre / J'adore",
                        valueText = "${config.followSettleDelayMs} ms",
                        value = config.followSettleDelayMs.toFloat(),
                        range = 500f..1800f,
                        onValueChange = { v -> onUpdateConfig { it.copy(followSettleDelayMs = (v / 50f).roundToLong() * 50L) } }
                    )
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Comportement", style = MaterialTheme.typography.titleMedium)

                    SwitchRow(
                        title = "2 panneaux flottants séparés",
                        subtitle = "Un flottant Chrome + un flottant Via déplaçables",
                        checked = config.showFloatingOverlay,
                        tag = "switch_overlay",
                        onCheckedChange = { c -> onUpdateConfig { it.copy(showFloatingOverlay = c) } }
                    )
                    SwitchRow(
                        title = "Garder l'écran allumé",
                        subtitle = "Pendant le travail et les pauses de sécurité",
                        checked = config.keepScreenAwake,
                        tag = "switch_keep_awake",
                        onCheckedChange = { c -> onUpdateConfig { it.copy(keepScreenAwake = c) } }
                    )
                    SwitchRow(
                        title = "Chrome : Instagram Web intégré",
                        subtitle = "Recommandé en écran partagé (désactiver pour APK IG)",
                        checked = config.preferChromeIgWeb,
                        tag = "switch_chrome_ig_web",
                        onCheckedChange = { c -> onUpdateConfig { it.copy(preferChromeIgWeb = c) } }
                    )

                    Text(
                        text = "Si le profil/lien est introuvable :",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = config.brokenLinkAction == BrokenLinkAction.SKIP_AND_CONTINUE,
                            onClick = { onUpdateConfig { it.copy(brokenLinkAction = BrokenLinkAction.SKIP_AND_CONTINUE) } },
                            label = { Text("Ignorer & continuer") },
                            modifier = Modifier.testTag("chip_broken_skip")
                        )
                        FilterChip(
                            selected = config.brokenLinkAction == BrokenLinkAction.PAUSE_AND_NOTIFY,
                            onClick = { onUpdateConfig { it.copy(brokenLinkAction = BrokenLinkAction.PAUSE_AND_NOTIFY) } },
                            label = { Text("Pause") },
                            modifier = Modifier.testTag("chip_broken_pause")
                        )
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Alerte vocale (français / 3 min)", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "« Il est interdit de vendre cet APK, car le partager endommage le bot. »",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    SwitchRow(
                        title = "Activer l'alerte vocale",
                        subtitle = "Répétée toutes les 3 minutes",
                        checked = config.voiceNoticeEnabled,
                        tag = "switch_voice",
                        onCheckedChange = { c -> onUpdateConfig { it.copy(voiceNoticeEnabled = c) } }
                    )
                    OutlinedButton(
                        onClick = onTestVoice,
                        modifier = Modifier.testTag("test_voice_button")
                    ) {
                        Icon(Icons.Rounded.VolumeUp, contentDescription = null)
                        Text("  Tester la voix")
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Mises à jour (24h auto)", style = MaterialTheme.typography.titleMedium)
                    SwitchRow(
                        title = "Vérification automatique quotidienne",
                        subtitle = updateInfo?.statusMessage ?: "Contrôle toutes les 24 heures",
                        checked = config.autoCheckUpdate24h,
                        tag = "switch_auto_update",
                        onCheckedChange = { c -> onUpdateConfig { it.copy(autoCheckUpdate24h = c) } }
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(
                            onClick = onCheckUpdates,
                            modifier = Modifier.testTag("check_update_button")
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null)
                            Text("  Vérifier")
                        }
                        if (updateInfo?.hasUpdate == true) {
                            OutlinedButton(onClick = { onOpenRelease(updateInfo.releaseUrl) }) {
                                Text("Télécharger")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SliderRow(
    title: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(valueText, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(value = value, onValueChange = onValueChange, valueRange = range)
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    tag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, modifier = Modifier.testTag(tag))
    }
}
