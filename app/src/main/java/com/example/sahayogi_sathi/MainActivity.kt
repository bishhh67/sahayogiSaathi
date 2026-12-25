package com.example.sahayogi_sathi

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.sahayogi_sathi.accessibility.SathiAccessibilityService
import com.example.sahayogi_sathi.engine.GuideOrchestrator
import com.example.sahayogi_sathi.speech.SpeechRecognitionError
import com.example.sahayogi_sathi.speech.SpeechRecognitionManager
import com.example.sahayogi_sathi.speech.TtsManager
import com.example.sahayogi_sathi.speech.VoiceGoalParser
import com.example.sahayogi_sathi.ui.HomeScreen
import com.example.sahayogi_sathi.ui.SettingsScreen
import com.example.sahayogi_sathi.ui.theme.Sahayogi_sathiTheme
import com.example.sahayogi_sathi.utils.MiuiPermissionHelper

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            Sahayogi_sathiTheme {
                SahayogiSetupScreen()
            }
        }
    }
}

@Composable
fun SahayogiSetupScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isServiceConnected by SathiAccessibilityService.isServiceConnected.collectAsState()
    val guideState by GuideOrchestrator.state.collectAsState()
    val ttsManager = remember(context) { TtsManager(context) }
    val speechRecognitionManager = remember(context) { SpeechRecognitionManager(context) }
    val speechRecognitionState by speechRecognitionManager.state.collectAsState()

    var showingSettings by rememberSaveable { mutableStateOf(false) }
    var contactName by rememberSaveable { mutableStateOf("Kevin") }
    var voicePermissionError by remember { mutableStateOf<String?>(null) }
    var permissionStatus by remember(isServiceConnected) {
        mutableStateOf(MiuiPermissionHelper.getPermissionStatus(context))
    }
    var microphoneGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }

    LaunchedEffect(ttsManager) {
        GuideOrchestrator.attachTts(ttsManager)
    }

    DisposableEffect(ttsManager) {
        onDispose { ttsManager.shutdown() }
    }
    DisposableEffect(speechRecognitionManager) {
        onDispose { speechRecognitionManager.shutdown() }
    }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionStatus = MiuiPermissionHelper.getPermissionStatus(context)
                microphoneGranted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO,
                ) == PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val microphonePermissionDeniedText = stringResource(R.string.guide_voice_permission_denied)
    val voicePrompt = stringResource(R.string.guide_voice_prompt)
    val microphonePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        microphoneGranted = granted
        if (granted) {
            voicePermissionError = null
            speechRecognitionManager.startListening(voicePrompt)
        } else {
            voicePermissionError = microphonePermissionDeniedText
        }
    }

    LaunchedEffect(speechRecognitionState.recognizedText) {
        speechRecognitionState.recognizedText?.let { transcript ->
            contactName = VoiceGoalParser.extractContactName(transcript)
        }
    }

    val recognitionErrorText = speechRecognitionState.error?.let { error ->
        stringResource(
            when (error) {
                SpeechRecognitionError.UNAVAILABLE -> R.string.guide_voice_unavailable
                SpeechRecognitionError.PERMISSION_DENIED -> R.string.guide_voice_no_permission
                SpeechRecognitionError.NO_MATCH -> R.string.guide_voice_no_match
                SpeechRecognitionError.NETWORK -> R.string.guide_voice_network_error
                SpeechRecognitionError.TRY_AGAIN -> R.string.guide_voice_try_again
            },
        )
    }
    val recognizedText = speechRecognitionState.recognizedText
    val voiceStatusText = when {
        voicePermissionError != null -> voicePermissionError
        speechRecognitionState.isListening -> stringResource(R.string.guide_listening)
        recognitionErrorText != null -> stringResource(R.string.guide_voice_error, recognitionErrorText)
        recognizedText != null -> stringResource(
            R.string.guide_voice_heard,
            recognizedText,
        )
        else -> null
    }

    BackHandler(enabled = showingSettings) {
        showingSettings = false
    }

    if (showingSettings) {
        SettingsScreen(
            permissionStatus = permissionStatus,
            microphoneGranted = microphoneGranted,
            onBack = { showingSettings = false },
            onOpenAccessibility = { MiuiPermissionHelper.openAccessibilitySettings(context) },
            onOpenOverlay = { MiuiPermissionHelper.openOverlaySettings(context) },
            onRequestMicrophone = { microphonePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
            onOpenAppSettings = { MiuiPermissionHelper.openAppDetailsSettings(context) },
            onOpenMiuiPopup = { MiuiPermissionHelper.openMiuiPopupSettings(context) },
            onOpenMiuiAutostart = { MiuiPermissionHelper.openMiuiAutostartSettings(context) },
            onOpenBattery = { MiuiPermissionHelper.openBatteryOptimizationSettings(context) },
        )
    } else {
        HomeScreen(
            contactName = contactName,
            guideState = guideState,
            isServiceConnected = isServiceConnected,
            isListening = speechRecognitionState.isListening,
            voiceStatusText = voiceStatusText,
            onContactNameChange = { contactName = it },
            onVoiceInput = {
                if (speechRecognitionState.isListening) {
                    speechRecognitionManager.stopListening()
                } else if (microphoneGranted) {
                    voicePermissionError = null
                    speechRecognitionManager.startListening(voicePrompt)
                } else {
                    microphonePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            },
            onSelectContactPreset = { contactName = it },
            onStartGuidedCall = {
                GuideOrchestrator.startWhatsAppVideoCall(
                    context = context,
                    contactName = contactName,
                    goToHome = true,
                )
            },
            onRepeatInstruction = { GuideOrchestrator.repeatCurrentInstruction() },
            onStopGuidance = { GuideOrchestrator.stopGuidance() },
            onOpenSettings = { showingSettings = true },
        )
    }
}
