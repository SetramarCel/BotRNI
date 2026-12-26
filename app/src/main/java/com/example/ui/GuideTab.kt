package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@Composable
fun GuideTab(
    onOpenAccessibility: () -> Unit,
    onOpenChrome: () -> Unit,
    onOpenVia: () -> Unit
) {
    val steps = listOf(
        "1. Activer l'accessibilité" to "Dans Paramètres Android → Accessibilité → Asabyrnimada, activez le service. Si le système le coupe, revenez ici pour le réactiver.",
        "2. Ouvrir Chrome & Via en double écran" to "Ouvrez pr.social/tasks dans Via Browser et dans Chrome, activez « Version ordinateur » dans les deux, puis mettez-les en écran partagé (moitié/moitié).",
        "3. Workflow automatique" to "Tâches → Abonnement / Like sur Instagram → capture du @nom → Commencer → si déjà pris : Tâche suivante → sinon clic www.instagram → S'abonner / Suivre / J'adore → retour onglet PR.social → attente 2s → Vérifier mon abonnement → Tâche suivante.",
        "4. Profil déjà suivi" to "Si le compte affiche déjà Suivi(e) / Abonné(e) / Demandé sans bouton Suivre / S'abonner, le bot ne touche à rien et retourne directement vérifier sur PR.social.",
        "5. Actualisation sans tâche" to "Quand aucune tâche Instagram n'est disponible, le bot passe par Portefeuille puis revient immédiatement sur Tâches (avec vérification) jusqu'à trouver une nouvelle tâche abonnement.",
        "6. Pauses de sécurité" to "Dès qu'un compte à rebours « pour protéger votre compte » s'affiche, le bot concerné se met en pause, garde l'écran allumé et reprend tout seul à la fin."
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Démarrage rapide",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onOpenAccessibility,
                            modifier = Modifier.testTag("guide_accessibility_btn")
                        ) {
                            Icon(Icons.Rounded.AccessibilityNew, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Accessibilité")
                        }
                        FilledTonalButton(onClick = onOpenVia) {
                            Icon(Icons.Rounded.OpenInBrowser, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Via")
                        }
                        FilledTonalButton(onClick = onOpenChrome) {
                            Text("Chrome")
                        }
                    }
                }
            }
        }

        steps.forEach { (title, body) ->
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircleOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(title, style = MaterialTheme.typography.titleMedium)
                            Text(
                                body,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}
