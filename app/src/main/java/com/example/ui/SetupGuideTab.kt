package com.example.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.theme.EmberOrange
import com.example.ui.theme.SignalGreen
import com.example.ui.theme.StopCrimson

@Composable
fun SetupGuideTab(
    isServiceConnected: Boolean,
    isServiceKilled: Boolean,
    userDisplayName: String,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenAppBatterySettings: () -> Unit,
    onOpenChromePrSocial: () -> Unit,
    onOpenViaPrSocial: () -> Unit,
    onOpenVoiceCommand: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeName = userDisplayName.trim().ifBlank { "R'Nirina Marcel" }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Card(
                shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Démarches & Vahaolana raha misy olana", style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = "Araho ireto dingana ireto mba tsy hiala na ho tapaka mihitsy ny Accessibilité sy hiasa tsara ny Chrome (+ App IG) ary ny Via Browser (IG Web).",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item {
            GuideStepCard(
                stepNumber = 1,
                title = "Activer R'Nirina bot dans Accessibilité",
                done = isServiceConnected,
                isError = isServiceKilled,
                instructions = listOf(
                    "Tsindrio « Ouvrir Paramètres Accessibilité » eto ambany.",
                    "Tadiavo « Services installés » na « Applications téléchargées » → « R'Nirina bot » → Activez.",
                    "Raha tapaka ny Accessibilité (service arrêté) : ataovy OFF indray aloha dia ataovy ON vaovao.",
                    "Huawei / Xiaomi / Samsung : raha voasakana (grisé) ny bokotra, midira Paramètres > Applications > R'Nirina bot > menu ⋮ > Autoriser les paramètres restreints."
                )
            ) {
                Button(
                    onClick = onOpenAccessibilitySettings,
                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("guide_accessibility_btn"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = when {
                            isServiceConnected -> SignalGreen
                            isServiceKilled -> StopCrimson
                            else -> EmberOrange
                        }
                    )
                ) {
                    Icon(
                        imageVector = if (isServiceConnected) Icons.Rounded.CheckCircle else Icons.Rounded.AccessibilityNew,
                        contentDescription = null
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        when {
                            isServiceConnected -> "Service actif ✓ (Paramètres)"
                            isServiceKilled -> "Réactiver Accessibilité (tapaka!)"
                            else -> "Ouvrir Paramètres Accessibilité"
                        }
                    )
                }
            }
        }

        item {
            GuideStepCard(
                stepNumber = 2,
                title = "Tsy ho tapaka ny Accessibilité (Batterie & Arrière-plan)",
                done = false,
                instructions = listOf(
                    "Midira Infos de l'application > Batterie → safidio « Sans restriction » / désactiver économiseur.",
                    "Huawei / Honor : Batterie > Lancement d'application > R'Nirina bot → esory ny « Gérer automatiquement » dia velomy ny 3 (Auto, Secondaire, Arrière-plan).",
                    "Xiaomi / Redmi : Autostart ON + Batterie sans restriction.",
                    "Ao amin'ny menu Récents (bokotra efajoro) : hidio (verrouiller 🔒) ny R'Nirina bot mba tsy ho vonoin'ny RAM."
                )
            ) {
                OutlinedButton(
                    onClick = onOpenAppBatterySettings,
                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("guide_battery_btn")
                ) {
                    Icon(Icons.Rounded.BatteryChargingFull, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Ouvrir Infos & Batterie")
                }
            }
        }

        item {
            GuideStepCard(
                stepNumber = 3,
                title = "PR.social Chrome + Application Instagram",
                done = false,
                instructions = listOf(
                    "Midira amin'ny kaonty Instagram ao amin'ny Instagram Lite (na Instagram).",
                    "Sokafy https://pr.social/tasks ao amin'ny Chrome.",
                    "Rehefa misokatra ny lien Instagram avy ao amin'ny Chrome dia mandeha ao amin'ny App Instagram ny robot, manamarina @anaran'olona, manao Suivre / S'abonner / Follow na J'adore, dia miverina miandry 2s vao Vérifier."
                )
            ) {
                FilledTonalButton(
                    onClick = onOpenChromePrSocial,
                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("guide_chrome_btn")
                ) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Ouvrir pr.social/tasks dans Chrome")
                }
            }
        }

        item {
            GuideStepCard(
                stepNumber = 4,
                title = "PR.social Via Browser (Instagram Web anatiny iany)",
                done = false,
                instructions = listOf(
                    "Ao amin'ny Via Browser, midira ao amin'ny instagram.com (kaontinao) sy pr.social/tasks.",
                    "TENA ILAINA : ao amin'ny Via > Paramètres > Général / Avancé → aza avela hanokatra application ivelany ny lien (mba tsy hivoaka makany Instagram APK fa hijanona ao anatiny Via iany).",
                    "Azo atao demi-écran sy version ordinateur tsara : mi-scroll ny robot mitady Suivre/S'abonner sy J'adore na eny ambany aza."
                )
            ) {
                FilledTonalButton(
                    onClick = onOpenViaPrSocial,
                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("guide_via_btn")
                ) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Ouvrir pr.social/tasks dans Via")
                }
            }
        }

        item {
            GuideStepCard(
                stepNumber = 5,
                title = "Panneau flottant unique & Écran mizara 2–4",
                done = false,
                instructions = listOf(
                    "Raha te hiaraka alefa ny Chrome sy Via : apetraho amin'ny demi-écran (écran partagé) na fenêtre flottante (freeform) mba samy HITA eo amin'ny écran — na mizara 2 na 4 aza ny écran dia mandeha mitokana daholo izy ireo.",
                    "Raha tsy misy fenêtre flottante/demi-écran (plein écran iray ihany) dia alefa iray ihany isaky ny mandeha.",
                    "Mampiasa clic mivantana (ACTION_CLICK) aloha ny robot amin'ny multi-fenêtre ka tsy mivamadibadika na mangalatra focus intsony.",
                    "Mijanona mandeha foana ny écran rehefa miasa na iray fotsiny aza ny bot."
                )
            )
        }

        item {
            GuideStepCard(
                stepNumber = 6,
                title = "Feo R'Nirina bot & Baiko @ Feo",
                done = false,
                instructions = listOf(
                    "Isaky ny manomboka sy isaky ny 3 minitra izy no miteny : « Il est interdit de vendre cet APK, car le partager endommage le bot. »",
                    "Tsindrio « 🎙 » eo amin'ny panneau flottant mba hibaiko amin'ny feo.",
                    "Baiko : « Alefa Chrome », « Stop Chrome », « Alefa Via », « Stop Via », « Alefa daholo », « Stop daholo », « Actualiser », « Midina », « Miverena »."
                )
            ) {
                FilledTonalButton(
                    onClick = onOpenVoiceCommand,
                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("guide_voice_btn")
                ) {
                    Icon(Icons.Rounded.Mic, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Hanandrana Baiko @ Feo")
                }
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }
}

@Composable
private fun GuideStepCard(
    stepNumber: Int,
    title: String,
    done: Boolean,
    isError: Boolean = false,
    instructions: List<String>,
    actionContent: (@Composable () -> Unit)? = null
) {
    val accent = when {
        done -> SignalGreen
        isError -> StopCrimson
        else -> EmberOrange
    }
    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            1.dp,
            if (done || isError) accent.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outline
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.size(28.dp).clip(CircleShape).background(accent),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (done) "✓" else "$stepNumber",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Text(title, style = MaterialTheme.typography.titleMedium)
            }
            instructions.forEach { line ->
                Text(
                    text = "• $line",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (actionContent != null) {
                Spacer(modifier = Modifier.height(2.dp))
                actionContent()
            }
        }
    }
}
