package com.example.sahayogi_sathi

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.RectF
import android.os.Bundle
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.sahayogi_sathi.accessibility.SathiAccessibilityService
import com.example.sahayogi_sathi.engine.GuideOrchestrator
import com.example.sahayogi_sathi.engine.GuideSessionState
import com.example.sahayogi_sathi.model.UiScreenSnapshot
import com.example.sahayogi_sathi.overlay.OverlayCommand
import com.example.sahayogi_sathi.overlay.OverlayManager
import com.example.sahayogi_sathi.overlay.OverlayUiState
import com.example.sahayogi_sathi.overlay.OverlayWindowMode
import com.example.sahayogi_sathi.speech.SpeechRecognitionManager
import com.example.sahayogi_sathi.speech.SpeechRecognitionError
import com.example.sahayogi_sathi.speech.VoiceGoalParser
import com.example.sahayogi_sathi.speech.TtsManager
import com.example.sahayogi_sathi.speech.TtsUiState
import com.example.sahayogi_sathi.ui.theme.Sahayogi_sathiTheme
import com.example.sahayogi_sathi.ui.theme.SathiNeededRed
import com.example.sahayogi_sathi.ui.theme.SathiNeededRedContainer
import com.example.sahayogi_sathi.ui.theme.SathiReadyGreen
import com.example.sahayogi_sathi.ui.theme.SathiReadyGreenContainer
import com.example.sahayogi_sathi.ui.theme.SathiVerifyAmber
import com.example.sahayogi_sathi.ui.theme.SathiVerifyAmberContainer
import com.example.sahayogi_sathi.utils.MiuiPermissionHelper
import com.example.sahayogi_sathi.utils.PermissionStatus
import androidx.core.content.ContextCompat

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

private enum class BadgeState {
    READY,
    NEEDED,
    VERIFY,
}

@Composable
fun SahayogiSetupScreen() {
    val context = LocalContext.current
    val hostView = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val isServiceConnected by SathiAccessibilityService.isServiceConnected.collectAsState()
    val overlayState by OverlayManager.state.collectAsState()
    val guideState by GuideOrchestrator.state.collectAsState()
    val debugLoggingEnabled by SathiAccessibilityService.debugLoggingEnabled.collectAsState()
    val latestSnapshot by SathiAccessibilityService.latestSnapshot.collectAsState()
    val latestSnapshotJson by SathiAccessibilityService.latestSnapshotJson.collectAsState()

    val ttsManager = remember(context) { TtsManager(context) }
    val ttsState by ttsManager.state.collectAsState()
    val speechRecognitionManager = remember(context) { SpeechRecognitionManager(context) }
    val speechRecognitionState by speechRecognitionManager.state.collectAsState()

    LaunchedEffect(ttsManager) {
        GuideOrchestrator.attachTts(ttsManager)
    }

    DisposableEffect(ttsManager) {
        onDispose {
            ttsManager.shutdown()
        }
    }
    DisposableEffect(speechRecognitionManager) {
        onDispose {
            speechRecognitionManager.shutdown()
        }
    }

    val defaultContact = stringResource(R.string.guide_contact_default)
    var contactName by remember { mutableStateOf(defaultContact) }
    var voicePermissionError by remember { mutableStateOf<String?>(null) }
    var permissionStatus by remember(isServiceConnected) {
        mutableStateOf(MiuiPermissionHelper.getPermissionStatus(context))
    }
    var passThroughTapCount by remember { mutableIntStateOf(0) }
    var targetScreenBounds by remember { mutableStateOf<RectF?>(null) }
    var localError by remember { mutableStateOf<String?>(null) }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionStatus = MiuiPermissionHelper.getPermissionStatus(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val permissionErrorText = stringResource(R.string.overlay_error_permission)
    val sampleInstruction = stringResource(R.string.tts_sample_instruction)
    val microphonePermissionDeniedText = stringResource(R.string.guide_voice_permission_denied)
    val voicePrompt = stringResource(R.string.guide_voice_prompt)
    val microphonePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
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
    val activeVoicePermissionError = voicePermissionError
    val recognizedText = speechRecognitionState.recognizedText
    val voiceStatusText = when {
        activeVoicePermissionError != null -> activeVoicePermissionError
        speechRecognitionState.isListening -> stringResource(R.string.guide_listening)
        recognitionErrorText != null -> stringResource(
            R.string.guide_voice_error,
            recognitionErrorText,
        )
        recognizedText != null -> stringResource(
            R.string.guide_voice_heard,
            recognizedText,
        )
        else -> null
    }

    SahayogiSetupContent(
        permissionStatus = permissionStatus,
        overlayState = overlayState,
        guideState = guideState,
        contactName = contactName,
        isServiceConnected = isServiceConnected,
        debugLoggingEnabled = debugLoggingEnabled,
        latestSnapshot = latestSnapshot,
        latestSnapshotJson = latestSnapshotJson,
        ttsState = ttsState,
        passThroughTapCount = passThroughTapCount,
        inlineError = localError,
        isListening = speechRecognitionState.isListening,
        voiceStatusText = voiceStatusText,
        onContactNameChange = { contactName = it },
        onVoiceInput = {
            if (speechRecognitionState.isListening) {
                speechRecognitionManager.stopListening()
            } else if (
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO,
                ) == PackageManager.PERMISSION_GRANTED
            ) {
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
        onOpenAccessibility = { MiuiPermissionHelper.openAccessibilitySettings(context) },
        onOpenOverlay = { MiuiPermissionHelper.openOverlaySettings(context) },
        onOpenMiuiPopup = { MiuiPermissionHelper.openMiuiPopupSettings(context) },
        onOpenMiuiAutostart = { MiuiPermissionHelper.openMiuiAutostartSettings(context) },
        onOpenBattery = { MiuiPermissionHelper.openBatteryOptimizationSettings(context) },
        onTestHighlight = {
            val bounds = targetScreenBounds ?: fallbackCenterRect(hostView)
            val shown = OverlayManager.showHighlight(context, bounds)
            localError = if (shown) null else permissionErrorText
        },
        onTestSwipeUp = {
            val shown = OverlayManager.showSwipeUp(context)
            localError = if (shown) null else permissionErrorText
        },
        onTestScrollDown = {
            val shown = OverlayManager.showScrollDown(context)
            localError = if (shown) null else permissionErrorText
        },
        onStopOverlay = {
            localError = null
            OverlayManager.hide()
        },
        onPassThroughTap = { passThroughTapCount += 1 },
        onResetTapCount = { passThroughTapCount = 0 },
        onTargetPositioned = { bounds ->
            targetScreenBounds = bounds
        },
        onToggleDebugLogging = { enabled ->
            SathiAccessibilityService.setDebugLoggingEnabled(enabled)
        },
        onCaptureSnapshot = {
            SathiAccessibilityService.instance?.captureSnapshotNow()
        },
        onSelectSpeechRate = { rate ->
            ttsManager.setSpeechRate(rate)
        },
        onTestSpeak = {
            ttsManager.speak(sampleInstruction)
        },
        onStopSpeaking = {
            ttsManager.stop()
        },
        hostView = hostView,
    )
}

@Composable
private fun SahayogiSetupContent(
    permissionStatus: PermissionStatus,
    overlayState: OverlayUiState,
    guideState: GuideSessionState,
    contactName: String,
    isServiceConnected: Boolean,
    debugLoggingEnabled: Boolean,
    latestSnapshot: UiScreenSnapshot?,
    latestSnapshotJson: String,
    ttsState: TtsUiState,
    passThroughTapCount: Int,
    inlineError: String?,
    isListening: Boolean,
    voiceStatusText: String?,
    onContactNameChange: (String) -> Unit,
    onVoiceInput: () -> Unit,
    onSelectContactPreset: (String) -> Unit,
    onStartGuidedCall: () -> Unit,
    onRepeatInstruction: () -> Unit,
    onStopGuidance: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenOverlay: () -> Unit,
    onOpenMiuiPopup: () -> Unit,
    onOpenMiuiAutostart: () -> Unit,
    onOpenBattery: () -> Unit,
    onTestHighlight: () -> Unit,
    onTestSwipeUp: () -> Unit,
    onTestScrollDown: () -> Unit,
    onStopOverlay: () -> Unit,
    onPassThroughTap: () -> Unit,
    onResetTapCount: () -> Unit,
    onTargetPositioned: (RectF) -> Unit,
    onToggleDebugLogging: (Boolean) -> Unit,
    onCaptureSnapshot: () -> Unit,
    onSelectSpeechRate: (Float) -> Unit,
    onTestSpeak: () -> Unit,
    onStopSpeaking: () -> Unit,
    hostView: View? = null,
) {
    val rootLocation = remember { IntArray(2) }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            HeaderCard()

            // Milestone 3: Primary Guided Flow Card
            SectionHeader(
                title = stringResource(R.string.guide_section_title),
                subtitle = stringResource(R.string.guide_section_subtitle),
            )

            GuidedCallCard(
                contactName = contactName,
                guideState = guideState,
                isServiceConnected = isServiceConnected,
                isListening = isListening,
                voiceStatusText = voiceStatusText,
                onContactNameChange = onContactNameChange,
                onVoiceInput = onVoiceInput,
                onSelectContactPreset = onSelectContactPreset,
                onStartGuidedCall = onStartGuidedCall,
                onRepeatInstruction = onRepeatInstruction,
                onStopGuidance = onStopGuidance,
            )

            Spacer(modifier = Modifier.height(6.dp))

            // Section 1: Permissions Checklist
            SectionHeader(
                title = stringResource(R.string.permissions_section_title),
                subtitle = stringResource(R.string.permissions_section_subtitle),
            )

            PermissionCard(
                title = stringResource(R.string.perm_accessibility_title),
                description = stringResource(R.string.perm_accessibility_desc),
                badgeState = if (permissionStatus.accessibilityEnabled) BadgeState.READY else BadgeState.NEEDED,
                primaryButtonLabel = stringResource(
                    if (permissionStatus.accessibilityEnabled) R.string.action_manage else R.string.action_open_settings
                ),
                onPrimaryClick = onOpenAccessibility,
            )

            PermissionCard(
                title = stringResource(R.string.perm_overlay_title),
                description = stringResource(R.string.perm_overlay_desc),
                badgeState = if (permissionStatus.overlayGranted) BadgeState.READY else BadgeState.NEEDED,
                primaryButtonLabel = stringResource(
                    if (permissionStatus.overlayGranted) R.string.action_manage else R.string.action_open_settings
                ),
                onPrimaryClick = onOpenOverlay,
            )

            MiuiPopupCard(
                popupGranted = permissionStatus.miuiBackgroundPopupGranted,
                onOpenPopup = onOpenMiuiPopup,
                onOpenAutostart = onOpenMiuiAutostart,
            )

            PermissionCard(
                title = stringResource(R.string.perm_battery_title),
                description = stringResource(R.string.perm_battery_desc),
                badgeState = if (permissionStatus.batteryOptimizationIgnored) BadgeState.READY else BadgeState.NEEDED,
                primaryButtonLabel = stringResource(
                    if (permissionStatus.batteryOptimizationIgnored) R.string.action_manage else R.string.action_open_settings
                ),
                onPrimaryClick = onOpenBattery,
            )

            Spacer(modifier = Modifier.height(6.dp))

            // Section 2: Overlay Proof-of-Concept
            SectionHeader(
                title = stringResource(R.string.overlay_section_title),
                subtitle = stringResource(R.string.overlay_section_subtitle),
            )

            OverlayModeBanner(
                permissionStatus = permissionStatus,
                overlayState = overlayState,
                inlineError = inlineError,
            )

            // Touch pass-through test button whose dynamic screen bounds feed the blinking ring
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Button(
                        onClick = onPassThroughTap,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 64.dp)
                            .onGloballyPositioned { coordinates ->
                                val rectInRoot = coordinates.boundsInRoot()
                                if (hostView != null) {
                                    hostView.getLocationOnScreen(rootLocation)
                                } else {
                                    rootLocation[0] = 0
                                    rootLocation[1] = 0
                                }
                                onTargetPositioned(
                                    RectF(
                                        rectInRoot.left + rootLocation[0],
                                        rectInRoot.top + rootLocation[1],
                                        rectInRoot.right + rootLocation[0],
                                        rectInRoot.bottom + rootLocation[1],
                                    )
                                )
                            },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = stringResource(R.string.pass_through_target_title),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = stringResource(R.string.pass_through_target_desc, passThroughTapCount),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.pass_through_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f).padding(end = 12.dp),
                        )
                        OutlinedButton(
                            onClick = onResetTapCount,
                            modifier = Modifier.heightIn(min = 56.dp),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text(text = stringResource(R.string.btn_reset_count))
                        }
                    }
                }
            }

            Button(
                onClick = onTestHighlight,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 60.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.secondary,
                    contentColor = MaterialTheme.colorScheme.onSecondary,
                ),
            ) {
                Text(text = stringResource(R.string.btn_test_highlight))
            }

            Button(
                onClick = onTestSwipeUp,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 60.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text(text = stringResource(R.string.btn_test_swipe_up))
            }

            OutlinedButton(
                onClick = onTestScrollDown,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 60.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text(text = stringResource(R.string.btn_test_scroll_down))
            }

            OutlinedButton(
                onClick = onStopOverlay,
                enabled = overlayState.isVisible,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 60.dp),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(
                    width = 2.dp,
                    color = if (overlayState.isVisible) {
                        SathiNeededRed
                    } else {
                        MaterialTheme.colorScheme.outlineVariant
                    },
                ),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = SathiNeededRed,
                ),
            ) {
                Text(text = stringResource(R.string.btn_stop_overlay))
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Section 3: Accessibility Tree Reader (Milestone 2)
            SectionHeader(
                title = stringResource(R.string.tree_section_title),
                subtitle = stringResource(R.string.tree_section_subtitle),
            )

            ScreenTreeDebugCard(
                isServiceConnected = isServiceConnected,
                debugLoggingEnabled = debugLoggingEnabled,
                latestSnapshot = latestSnapshot,
                latestSnapshotJson = latestSnapshotJson,
                onToggleDebugLogging = onToggleDebugLogging,
                onCaptureSnapshot = onCaptureSnapshot,
            )

            Spacer(modifier = Modifier.height(6.dp))

            // Section 4: Voice Output / TTS (Milestone 2)
            SectionHeader(
                title = stringResource(R.string.tts_section_title),
                subtitle = stringResource(R.string.tts_section_subtitle),
            )

            TtsTestCard(
                ttsState = ttsState,
                onSelectSpeechRate = onSelectSpeechRate,
                onTestSpeak = onTestSpeak,
                onStopSpeaking = onStopSpeaking,
            )

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun HeaderCard() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.primary,
    ) {
        Column(
            modifier = Modifier.padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onPrimary,
            )
            Text(
                text = stringResource(R.string.app_subtitle),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.92f),
            )
        }
    }
}

@Composable
private fun SectionHeader(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PermissionCard(
    title: String,
    description: String,
    badgeState: BadgeState,
    primaryButtonLabel: String,
    onPrimaryClick: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f).padding(end = 10.dp),
                )
                StatusBadge(badgeState)
            }
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = onPrimaryClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .semantics { contentDescription = "$primaryButtonLabel for $title" },
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(text = primaryButtonLabel)
            }
        }
    }
}

@Composable
private fun MiuiPopupCard(
    popupGranted: Boolean?,
    onOpenPopup: () -> Unit,
    onOpenAutostart: () -> Unit,
) {
    val badgeState = when (popupGranted) {
        true -> BadgeState.READY
        false -> BadgeState.NEEDED
        null -> BadgeState.VERIFY
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.perm_miui_popup_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f).padding(end = 10.dp),
                )
                StatusBadge(badgeState)
            }
            Text(
                text = stringResource(R.string.perm_miui_popup_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = onOpenPopup,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(text = stringResource(R.string.perm_miui_popup_button))
            }
            OutlinedButton(
                onClick = onOpenAutostart,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(text = stringResource(R.string.perm_miui_autostart_button))
            }
        }
    }
}

@Composable
private fun StatusBadge(state: BadgeState) {
    val (labelRes, bgColor, fgColor) = when (state) {
        BadgeState.READY -> Triple(R.string.status_ready, SathiReadyGreenContainer, SathiReadyGreen)
        BadgeState.NEEDED -> Triple(R.string.status_needed, SathiNeededRedContainer, SathiNeededRed)
        BadgeState.VERIFY -> Triple(R.string.status_verify, SathiVerifyAmberContainer, SathiVerifyAmber)
    }
    Box(
        modifier = Modifier
            .background(color = bgColor, shape = RoundedCornerShape(50))
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = fgColor,
        )
    }
}

@Composable
private fun OverlayModeBanner(
    permissionStatus: PermissionStatus,
    overlayState: OverlayUiState,
    inlineError: String?,
) {
    val (modeText, bgColor, fgColor) = when {
        permissionStatus.accessibilityEnabled -> Triple(
            stringResource(R.string.overlay_mode_accessibility),
            SathiReadyGreenContainer,
            SathiReadyGreen,
        )
        permissionStatus.overlayGranted -> Triple(
            stringResource(R.string.overlay_mode_app),
            SathiVerifyAmberContainer,
            SathiVerifyAmber,
        )
        else -> Triple(
            stringResource(R.string.overlay_mode_unavailable),
            SathiNeededRedContainer,
            SathiNeededRed,
        )
    }

    val activeLabel = when (overlayState.activeCommand) {
        is OverlayCommand.HighlightRect -> stringResource(R.string.overlay_type_highlight)
        is OverlayCommand.SwipeUp -> stringResource(R.string.overlay_type_swipe_up)
        is OverlayCommand.ScrollDown -> stringResource(R.string.overlay_type_scroll_down)
        OverlayCommand.None -> null
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = bgColor,
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = modeText,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = fgColor,
                )
                Text(
                    text = if (activeLabel != null) {
                        val windowSuffix = if (overlayState.windowMode == OverlayWindowMode.ACCESSIBILITY_OVERLAY) {
                            " (Accessibility)"
                        } else {
                            " (App Overlay)"
                        }
                        stringResource(R.string.overlay_status_active, activeLabel + windowSuffix)
                    } else {
                        stringResource(R.string.overlay_status_idle)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = fgColor.copy(alpha = 0.9f),
                )
            }
        }

        if (!inlineError.isNullOrBlank()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = SathiNeededRedContainer,
            ) {
                Text(
                    text = inlineError,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF7A120C),
                    modifier = Modifier.padding(14.dp),
                )
            }
        }
    }
}

private fun fallbackCenterRect(view: View): RectF {
    val width = view.width.toFloat().coerceAtLeast(300f)
    val height = view.height.toFloat().coerceAtLeast(600f)
    val location = IntArray(2)
    view.getLocationOnScreen(location)
    val left = location[0] + width * 0.15f
    val right = location[0] + width * 0.85f
    val top = location[1] + height * 0.42f
    val bottom = location[1] + height * 0.56f
    return RectF(left, top, right, bottom)
}

@Composable
private fun ScreenTreeDebugCard(
    isServiceConnected: Boolean,
    debugLoggingEnabled: Boolean,
    latestSnapshot: UiScreenSnapshot?,
    latestSnapshotJson: String,
    onToggleDebugLogging: (Boolean) -> Unit,
    onCaptureSnapshot: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.tree_debug_toggle_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f).padding(end = 10.dp),
                )
                StatusBadge(if (isServiceConnected) BadgeState.READY else BadgeState.NEEDED)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.tree_debug_toggle_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                )
                Switch(
                    checked = debugLoggingEnabled,
                    onCheckedChange = onToggleDebugLogging,
                )
            }

            Text(
                text = if (latestSnapshot != null) {
                    stringResource(
                        R.string.tree_snapshot_summary,
                        latestSnapshot.packageName.ifBlank { "unknown" },
                        latestSnapshot.nodes.size,
                        latestSnapshot.screenWidth,
                        latestSnapshot.screenHeight,
                    )
                } else {
                    stringResource(R.string.tree_snapshot_empty)
                },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )

            Button(
                onClick = onCaptureSnapshot,
                enabled = isServiceConnected,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(text = stringResource(R.string.btn_capture_snapshot))
            }

            if (latestSnapshotJson.isNotBlank()) {
                Text(
                    text = stringResource(R.string.tree_preview_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp),
                    ) {
                        Text(
                            text = latestSnapshotJson.take(2400),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TtsTestCard(
    ttsState: TtsUiState,
    onSelectSpeechRate: (Float) -> Unit,
    onTestSpeak: () -> Unit,
    onStopSpeaking: () -> Unit,
) {
    val badgeState = when {
        ttsState.errorMessage != null -> BadgeState.NEEDED
        ttsState.isReady -> BadgeState.READY
        else -> BadgeState.VERIFY
    }
    val rateOptions = listOf(
        0.75f to R.string.tts_rate_slower,
        0.85f to R.string.tts_rate_default,
        1.0f to R.string.tts_rate_normal,
    )

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.tts_rate_label, ttsState.speechRate),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f).padding(end = 10.dp),
                )
                StatusBadge(badgeState)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rateOptions.forEach { (rate, labelRes) ->
                    val selected = kotlin.math.abs(ttsState.speechRate - rate) < 0.02f
                    if (selected) {
                        Button(
                            onClick = { onSelectSpeechRate(rate) },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 56.dp),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text(
                                text = stringResource(labelRes),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    } else {
                        OutlinedButton(
                            onClick = { onSelectSpeechRate(rate) },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 56.dp),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text(
                                text = stringResource(labelRes),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
            }

            if (ttsState.isSpeaking) {
                Text(
                    text = stringResource(R.string.tts_speaking_now),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            if (!ttsState.errorMessage.isNullOrBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = SathiNeededRedContainer,
                ) {
                    Text(
                        text = ttsState.errorMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFF7A120C),
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            Button(
                onClick = onTestSpeak,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 60.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.secondary,
                    contentColor = MaterialTheme.colorScheme.onSecondary,
                ),
            ) {
                Text(text = stringResource(R.string.btn_test_speak))
            }

            OutlinedButton(
                onClick = onStopSpeaking,
                enabled = ttsState.isSpeaking,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text(text = stringResource(R.string.btn_stop_speaking))
            }
        }
    }
}

@Composable
private fun GuidedCallCard(
    contactName: String,
    guideState: GuideSessionState,
    isServiceConnected: Boolean,
    isListening: Boolean,
    voiceStatusText: String?,
    onContactNameChange: (String) -> Unit,
    onVoiceInput: () -> Unit,
    onSelectContactPreset: (String) -> Unit,
    onStartGuidedCall: () -> Unit,
    onRepeatInstruction: () -> Unit,
    onStopGuidance: () -> Unit,
) {
    val badgeState = when {
        guideState.isRunning -> BadgeState.READY
        guideState.isCompleted -> BadgeState.READY
        !isServiceConnected -> BadgeState.NEEDED
        else -> BadgeState.VERIFY
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.guide_contact_label),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                StatusBadge(badgeState)
            }

            OutlinedTextField(
                value = contactName,
                onValueChange = onContactNameChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                placeholder = { Text(stringResource(R.string.guide_contact_default)) },
            )

            Text(
                text = stringResource(R.string.guide_voice_quick_picks),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    R.string.guide_preset_kevin,
                    R.string.guide_preset_mom,
                    R.string.guide_preset_alex,
                ).forEach { presetId ->
                    val preset = stringResource(presetId)
                    AssistChip(
                        onClick = { onSelectContactPreset(preset) },
                        label = { Text(preset) },
                    )
                }
            }

            OutlinedButton(
                onClick = onVoiceInput,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(
                    text = stringResource(
                        if (isListening) R.string.guide_stop_listening else R.string.guide_speak_goal,
                    ),
                    style = MaterialTheme.typography.labelLarge,
                )
            }

            if (!voiceStatusText.isNullOrBlank()) {
                Text(
                    text = voiceStatusText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isListening) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }

            if (!isServiceConnected) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = SathiNeededRedContainer,
                ) {
                    Text(
                        text = stringResource(R.string.guide_needs_accessibility),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFF7A120C),
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            Button(
                onClick = onStartGuidedCall,
                enabled = isServiceConnected && contactName.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 60.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.secondary,
                    contentColor = MaterialTheme.colorScheme.onSecondary,
                ),
            ) {
                Text(text = stringResource(R.string.btn_start_guided))
            }

            if (guideState.isRunning || guideState.isCompleted || guideState.statusMessage.isNotBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (!guideState.currentStepId.isNullOrBlank()) {
                            Text(
                                text = stringResource(R.string.guide_step_label, guideState.currentStepId),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        if (guideState.currentInstruction.isNotBlank()) {
                            Text(
                                text = stringResource(
                                    R.string.guide_instruction_label,
                                    guideState.currentInstruction,
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        if (guideState.statusMessage.isNotBlank()) {
                            Text(
                                text = guideState.statusMessage,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (!guideState.autofillStatus.isNullOrBlank()) {
                            Text(
                                text = guideState.autofillStatus,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                        if (!guideState.recoverySource.isNullOrBlank()) {
                            Text(
                                text = stringResource(
                                    R.string.guide_recovery_source,
                                    guideState.recoverySource,
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                        if (!guideState.recoveryReason.isNullOrBlank()) {
                            Text(
                                text = stringResource(
                                    R.string.guide_recovery_reason,
                                    guideState.recoveryReason,
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onRepeatInstruction,
                    enabled = guideState.currentInstruction.isNotBlank(),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 56.dp),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.btn_repeat_instruction),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                OutlinedButton(
                    onClick = onStopGuidance,
                    enabled = guideState.isRunning,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 56.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(
                        width = 1.5.dp,
                        color = if (guideState.isRunning) {
                            SathiNeededRed
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        },
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = SathiNeededRed,
                    ),
                ) {
                    Text(
                        text = stringResource(R.string.btn_stop_guidance),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }
}

@Preview(name = "Setup Screen (Light)", showBackground = true)
@Composable
private fun SahayogiSetupLightPreview() {
    Sahayogi_sathiTheme(darkTheme = false) {
        SahayogiSetupContent(
            permissionStatus = PermissionStatus(
                accessibilityEnabled = true,
                overlayGranted = false,
                batteryOptimizationIgnored = false,
                miuiBackgroundPopupGranted = null,
                isMiui = true,
            ),
            overlayState = OverlayUiState(
                activeCommand = OverlayCommand.SwipeUp,
                windowMode = OverlayWindowMode.ACCESSIBILITY_OVERLAY,
            ),
            guideState = GuideSessionState(
                isRunning = true,
                contactName = "Kevin",
                currentStepId = "whatsapp_autofill_search",
                currentInstruction = "Kevin isn't at the top, so I'll type Kevin's name in the search bar for you.",
                statusMessage = "Step: whatsapp_autofill_search",
                autofillStatus = "Autofilled \"Kevin\" (ACTION_SET_TEXT)",
            ),
            contactName = "Kevin",
            isServiceConnected = true,
            debugLoggingEnabled = true,
            latestSnapshot = UiScreenSnapshot(
                packageName = "com.whatsapp",
                screenWidth = 1080,
                screenHeight = 2340,
                nodes = emptyList(),
            ),
            latestSnapshotJson = """
                {
                  "packageName": "com.whatsapp",
                  "screenWidth": 1080,
                  "screenHeight": 2340,
                  "nodes": []
                }
            """.trimIndent(),
            ttsState = TtsUiState(isReady = true, isSpeaking = false),
            passThroughTapCount = 3,
            inlineError = null,
            onContactNameChange = {},
            isListening = false,
            voiceStatusText = null,
            onVoiceInput = {},
            onSelectContactPreset = {},
            onStartGuidedCall = {},
            onRepeatInstruction = {},
            onStopGuidance = {},
            onOpenAccessibility = {},
            onOpenOverlay = {},
            onOpenMiuiPopup = {},
            onOpenMiuiAutostart = {},
            onOpenBattery = {},
            onTestHighlight = {},
            onTestSwipeUp = {},
            onTestScrollDown = {},
            onStopOverlay = {},
            onPassThroughTap = {},
            onResetTapCount = {},
            onTargetPositioned = {},
            onToggleDebugLogging = {},
            onCaptureSnapshot = {},
            onSelectSpeechRate = {},
            onTestSpeak = {},
            onStopSpeaking = {},
        )
    }
}

@Preview(
    name = "Setup Screen (Dark)",
    showBackground = true,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun SahayogiSetupDarkPreview() {
    Sahayogi_sathiTheme(darkTheme = true) {
        SahayogiSetupContent(
            permissionStatus = PermissionStatus(
                accessibilityEnabled = false,
                overlayGranted = false,
                batteryOptimizationIgnored = true,
                miuiBackgroundPopupGranted = false,
                isMiui = true,
            ),
            overlayState = OverlayUiState(),
            guideState = GuideSessionState(),
            contactName = "Kevin",
            isServiceConnected = false,
            debugLoggingEnabled = false,
            latestSnapshot = null,
            latestSnapshotJson = "",
            ttsState = TtsUiState(isReady = false, isSpeaking = false),
            passThroughTapCount = 0,
            inlineError = null,
            onContactNameChange = {},
            isListening = false,
            voiceStatusText = null,
            onVoiceInput = {},
            onSelectContactPreset = {},
            onStartGuidedCall = {},
            onRepeatInstruction = {},
            onStopGuidance = {},
            onOpenAccessibility = {},
            onOpenOverlay = {},
            onOpenMiuiPopup = {},
            onOpenMiuiAutostart = {},
            onOpenBattery = {},
            onTestHighlight = {},
            onTestSwipeUp = {},
            onTestScrollDown = {},
            onStopOverlay = {},
            onPassThroughTap = {},
            onResetTapCount = {},
            onTargetPositioned = {},
            onToggleDebugLogging = {},
            onCaptureSnapshot = {},
            onSelectSpeechRate = {},
            onTestSpeak = {},
            onStopSpeaking = {},
        )
    }
}
