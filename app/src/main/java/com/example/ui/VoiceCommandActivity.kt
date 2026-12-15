package com.example.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.automation.ParsedVoiceIntent
import com.example.automation.RobotStateStore
import com.example.automation.VoiceCommandParser
import com.example.data.RobotPreferencesRepository
import com.example.ui.theme.ClickBotTheme
import com.example.ui.theme.EmberOrange
import com.example.ui.theme.SignalGreen
import com.example.ui.theme.StopCrimson
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class VoiceCommandActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ClickBotTheme(darkTheme = true) {
                VoiceCommandOverlayScreen(
                    onFinish = { finish() }
                )
            }
        }
    }
}

@Composable
private fun VoiceCommandOverlayScreen(
    onFinish: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var userName by remember { mutableStateOf("R'Nirina Marcel") }
    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        )
    }
    var isListening by remember { mutableStateOf(false) }
    var partialText by remember { mutableStateOf("") }
    var statusText by remember { mutableStateOf("Mihaino ny feonao…") }
    var errorText by remember { mutableStateOf<String?>(null) }

    val recognizer = remember {
        if (SpeechRecognizer.isRecognitionAvailable(context)) {
            SpeechRecognizer.createSpeechRecognizer(context)
        } else {
            null
        }
    }

    fun startListeningNow() {
        val sr = recognizer
        if (sr == null) {
            errorText = "Tsy hita ny serivisy famantarana feo Google amin'ity finday ity."
            return
        }
        errorText = null
        partialText = ""
        statusText = "Mitenena izao, $userName…"
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fr-FR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        }
        runCatching {
            sr.startListening(intent)
            isListening = true
        }.onFailure {
            errorText = "Tsy afaka nanokatra ny mikrô: ${it.message}"
            isListening = false
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPermission = granted
        if (granted) {
            startListeningNow()
        } else {
            errorText = "Mila alalana Mikrô (Microphone) mba handraisana baiko amin'ny feo."
        }
    }

    LaunchedEffect(Unit) {
        val repo = RobotPreferencesRepository(context)
        userName = repo.configFlow.first().userDisplayName
        if (!hasMicPermission) {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            startListeningNow()
        }
    }

    DisposableEffect(recognizer) {
        val listener = object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                isListening = true
                statusText = "Mitenena izao, $userName…"
            }

            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                isListening = false
                statusText = "Famakiana ny baiko…"
            }

            override fun onError(error: Int) {
                isListening = false
                errorText = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH -> "Tsy nisy feo mazava re — andramo indray."
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Lany ny fotoana — tsindrio ny mikrô raha hanandrana."
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Mila alalana Mikrô."
                    else -> "Tsy naharay feo ($error). Andramo indray."
                }
            }

            override fun onResults(results: Bundle?) {
                isListening = false
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                val spoken = matches.firstOrNull().orEmpty()
                if (spoken.isBlank()) {
                    errorText = "Tsy nisy teny voaray."
                    return
                }
                partialText = spoken
                when (val parsed = VoiceCommandParser.parse(spoken)) {
                    is ParsedVoiceIntent.EngineCommand -> {
                        statusText = "Baiko: ${parsed.feedback}"
                        RobotStateStore.addLog("Feo: « $spoken » → ${parsed.feedback}")
                        RobotStateStore.sendCommand(parsed.command)
                        scope.launch {
                            delay(450L)
                            onFinish()
                        }
                    }
                    is ParsedVoiceIntent.ActionRequest -> {
                        statusText = "Baiko: ${parsed.feedback}"
                        RobotStateStore.addLog("Feo: « $spoken » → ${parsed.feedback}")
                        // Close overlay activity first so target window (Chrome / IG Lite) regains focus before click
                        onFinish()
                        scope.launch {
                            delay(350L)
                            RobotStateStore.sendVoiceRequest(parsed.request)
                        }
                    }
                    null -> {
                        errorText = "Tsy azo ilay baiko: « $spoken »"
                    }
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    .orEmpty()
                if (partial.isNotBlank()) {
                    partialText = partial
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        }

        recognizer?.setRecognitionListener(listener)
        onDispose {
            runCatching { recognizer?.destroy() }
        }
    }

    val pulseTransition = rememberInfiniteTransition(label = "mic_pulse")
    val pulseScale by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = if (isListening) 1.18f else 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(650),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_scale"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onFinish
            )
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                ),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, EmberOrange.copy(alpha = 0.6f))
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Baiko @ Feo — $userName",
                        style = MaterialTheme.typography.titleMedium
                    )
                    IconButton(
                        onClick = onFinish,
                        modifier = Modifier.testTag("close_voice_dialog")
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Hanidy")
                    }
                }

                Box(
                    modifier = Modifier
                        .size(74.dp)
                        .scale(pulseScale)
                        .clip(CircleShape)
                        .background(if (isListening) EmberOrange else SignalGreen.copy(alpha = 0.25f))
                        .clickable {
                            if (hasMicPermission) {
                                startListeningNow()
                            } else {
                                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Mic,
                        contentDescription = "Mikrô",
                        tint = Color.White,
                        modifier = Modifier.size(36.dp)
                    )
                }

                Text(
                    text = if (partialText.isNotBlank()) "« $partialText »" else statusText,
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                    color = if (partialText.isNotBlank()) EmberOrange else MaterialTheme.colorScheme.onSurface
                )

                if (errorText != null) {
                    Text(
                        text = errorText!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = StopCrimson,
                        textAlign = TextAlign.Center
                    )
                }

                Text(
                    text = "Ohatra : « Démarrer », « Pause », « Stop », « Tsindrio Mes tâches », « Clique Solde », « Midina », « Miverena »",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onFinish,
                        modifier = Modifier.weight(1f).height(48.dp)
                    ) {
                        Text("Hiala")
                    }
                    Button(
                        onClick = {
                            if (hasMicPermission) startListeningNow()
                            else permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        },
                        modifier = Modifier.weight(1f).height(48.dp).testTag("retry_voice_btn"),
                        colors = ButtonDefaults.buttonColors(containerColor = EmberOrange)
                    ) {
                        Icon(Icons.Rounded.Mic, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (hasMicPermission) "Hiteny" else "Autoriser")
                    }
                }
            }
        }
    }
}
