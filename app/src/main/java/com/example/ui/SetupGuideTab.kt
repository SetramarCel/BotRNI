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

@Composable
fun SetupGuideTab(
    isServiceEnabled: Boolean,
    userDisplayName: String,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenAppBatterySettings: () -> Unit,
    onOpenChromePrSocial: () -> Unit,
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
                    Text(
                        text = "Démarches pour l'activer sur votre téléphone",
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        text = "Suivez ces 5 étapes simples (zavatra kitina ao amin'ny Paramètres) pour faire fonctionner falieryzaoahhh FF et les commandes vocales.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item {
            GuideStepCard(
                stepNumber = 1,
                title = "Activer falieryzaoahhh FF dans Accessibilité",
                done = isServiceEnabled,
                instructions = listOf(
                    "Appuyez sur « Ouvrir Paramètres Accessibilité » ci-dessous.",
                    "Cherchez « Services installés » ou « Applications téléchargées ».",
                    "Touchez « falieryzaoahhh FF Robot » puis activez l'interrupteur (Autoriser).",
                    "Note Huawei / EMUI : si le bouton est grisé ou bloqué, allez dans Paramètres > Applications > falieryzaoahhh FF > menu ⋮ en haut > Autoriser les paramètres restreints."
                )
            ) {
                Button(
                    onClick = onOpenAccessibilitySettings,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("guide_accessibility_btn"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isServiceEnabled) SignalGreen else EmberOrange
                    )
                ) {
                    Icon(
                        imageVector = if (isServiceEnabled) Icons.Rounded.CheckCircle else Icons.Rounded.AccessibilityNew,
                        contentDescription = null
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        if (isServiceEnabled) "Service activé ✓ (Paramètres)" else "Ouvrir Paramètres Accessibilité"
                    )
                }
            }
        }

        item {
            GuideStepCard(
                stepNumber = 2,
                title = "Empêcher la coupure en arrière-plan",
                done = false,
                instructions = listOf(
                    "Ouvrez les infos de l'application falieryzaoahhh FF ci-dessous.",
                    "Allez dans Batterie (ou Lancement d'application sur Huawei).",
                    "Désactivez « Gérer automatiquement » / mettez sur « Sans restriction » pour que le robot ne s'arrête pas entre Firefox et Instagram Lite."
                )
            ) {
                OutlinedButton(
                    onClick = onOpenAppBatterySettings,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("guide_battery_btn")
                ) {
                    Icon(Icons.Rounded.BatteryChargingFull, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Ouvrir Infos & Batterie falieryzaoahhh FF")
                }
            }
        }

        item {
            GuideStepCard(
                stepNumber = 3,
                title = "Préparer Firefox et Instagram Lite",
                done = false,
                instructions = listOf(
                    "Connectez-vous à votre compte Instagram dans Instagram Lite (ou Instagram).",
                    "Dans Firefox > Paramètres > Ouvrir les liens dans les applis → choisissez « Toujours » (mba hisokatra ao amin'ny APK Instagram).",
                    "Ouvrez Firefox sur https://pr.social/tasks (onglet Tâches).",
                    "Assurez-vous que le panneau flottant orange PR.social Firefox est visible."
                )
            ) {
                FilledTonalButton(
                    onClick = onOpenChromePrSocial,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("guide_chrome_btn")
                ) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Ouvrir pr.social/tasks dans Firefox")
                }
            }
        }

        item {
            GuideStepCard(
                stepNumber = 4,
                title = "Démarrer, Pause et Stop",
                done = false,
                instructions = listOf(
                    "Le robot ne démarre jamais seul : appuyez sur « ▶ Démarrer » sur la bulle flottante quand vous êtes prêt.",
                    "Il gère Abonnement (Suivre) et J'aime sur Instagram, attend le chrono « Commencer dans… » ainsi que le chargement en haut avant de cliquer.",
                    "Appuyez sur « ⏸ Pause » ou « ■ Stop » à tout moment pour arrêter immédiatement."
                )
            )
        }

        item {
            GuideStepCard(
                stepNumber = 5,
                title = "Feo fampidirana & Baiko amin'ny feo",
                done = false,
                instructions = listOf(
                    "Alohan'ny hanombohan'ny robot sy isaky ny 3 minitra izy no miteny amin'ny teny frantsay hoe : « $activeName a créé cette application, et elle n'est pas à vendre. »",
                    "Raha hibaiko ny robot amin'ny feo, tsindrio « 🎙 Feo » eo amin'ny panneau flottant (na eto ambany), dia omeo alalana ny Mikrô (Microphone) amin'ny voalohany.",
                    "Baiko azo tenenina : « Démarrer / Alefa », « Pause », « Stop / Ajanony », « Tsindrio <anarana bokotra> », « Midina », « Miverena »."
                )
            ) {
                FilledTonalButton(
                    onClick = onOpenVoiceCommand,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("guide_voice_btn")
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
    instructions: List<String>,
    actionContent: (@Composable () -> Unit)? = null
) {
    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            1.dp,
            if (done) SignalGreen.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outline
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(if (done) SignalGreen else EmberOrange),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (done) "✓" else "$stepNumber",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium
                )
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
