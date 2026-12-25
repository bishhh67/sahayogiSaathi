package com.example.sahayogi_sathi

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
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
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.core.content.ContextCompat
import com.example.sahayogi_sathi.accessibility.SathiAccessibilityService
import com.example.sahayogi_sathi.engine.GuideOrchestrator
import com.example.sahayogi_sathi.engine.GuideSessionState
import com.example.sahayogi_sathi.speech.SpeechRecognitionError
import com.example.sahayogi_sathi.speech.SpeechRecognitionManager
import com.example.sahayogi_sathi.speech.TtsManager
import com.example.sahayogi_sathi.speech.VoiceGoalParser
import com.example.sahayogi_sathi.ui.theme.Sahayogi_sathiTheme
import com.example.sahayogi_sathi.ui.theme.SathiNeededRed
import com.example.sahayogi_sathi.ui.theme.SathiNeededRedContainer
import com.example.sahayogi_sathi.ui.theme.SathiReadyGreen
import com.example.sahayogi_sathi.ui.theme.SathiReadyGreenContainer
import com.example.sahayogi_sathi.ui.theme.SathiVerifyAmber
import com.example.sahayogi_sathi.ui.theme.SathiVerifyAmberContainer
import com.example.sahayogi_sathi.utils.MiuiPermissionHelper
import com.example.sahayogi_sathi.utils.PermissionStatus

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
    val lifecycleOwner = LocalLifecycleOwner.current
    val isServiceConnected by SathiAccessibilityService.isServiceConnected.collectAsState()
    val guideState by GuideOrchestrator.state.collectAsState()
    val ttsManager = remember(context) { TtsManager(context) }
    val speechRecognitionManager = remember(context) { SpeechRecognitionManager(context) }
    val speechRecognitionState by speechRecognitionManager.state.collectAsState()

    LaunchedEffect(ttsManager) {
        GuideOrchestrator.attachTts(ttsManager)
    }

    DisposableEffect(ttsManager) {
        onDispose { ttsManager.shutdown() }
    }
    DisposableEffect(speechRecognitionManager) {
        onDispose { speechRecognitionManager.shutdown() }
    }

    val defaultContact = stringResource(R.string.guide_contact_default)
    var contactName by remember { mutableStateOf(defaultContact) }
    var voicePermissionError by remember { mutableStateOf<String?>(null) }
    var permissionStatus by remember(isServiceConnected) {
        mutableStateOf(MiuiPermissionHelper.getPermissionStatus(context))
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionStatus = MiuiPermissionHelper.getPermissionStatus(context)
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
    val voiceStatusText = when {
        voicePermissionError != null -> voicePermissionError
        speechRecognitionState.isListening -> stringResource(R.string.guide_listening)
        recognitionErrorText != null -> stringResource(R.string.guide_voice_error, recognitionErrorText)
        speechRecognitionState.recognizedText != null -> stringResource(
            R.string.guide_voice_heard,
            speechRecognitionState.recognizedText!!,
        )
        else -> null
    }

    SahayogiSetupContent(
        permissionStatus = permissionStatus,
        guideState = guideState,
        contactName = contactName,
        isServiceConnected = isServiceConnected,
        isListening = speechRecognitionState.isListening,
        voiceStatusText = voiceStatusText,
        onContactNameChange = { contactName = it },
        onVoiceInput = {
            if (speechRecognitionState.isListening) {
                speechRecognitionManager.stopListening()
            } else if (
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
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
    )
}

@Composable
private fun SahayogiSetupContent(
    permissionStatus: PermissionStatus,
    guideState: GuideSessionState,
    contactName: String,
    isServiceConnected: Boolean,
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
) {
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
            SectionHeader(
                title = stringResource(R.string.permissions_section_title),
                subtitle = stringResource(R.string.permissions_section_subtitle),
            )
            PermissionCard(
                title = stringResource(R.string.perm_accessibility_title),
                description = stringResource(R.string.perm_accessibility_desc),
                badgeState = if (permissionStatus.accessibilityEnabled) BadgeState.READY else BadgeState.NEEDED,
                primaryButtonLabel = stringResource(
                    if (permissionStatus.accessibilityEnabled) R.string.action_manage else R.string.action_open_settings,
                ),
                onPrimaryClick = onOpenAccessibility,
            )
            PermissionCard(
                title = stringResource(R.string.perm_overlay_title),
                description = stringResource(R.string.perm_overlay_desc),
                badgeState = if (permissionStatus.overlayGranted) BadgeState.READY else BadgeState.NEEDED,
                primaryButtonLabel = stringResource(
                    if (permissionStatus.overlayGranted) R.string.action_manage else R.string.action_open_settings,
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
                    if (permissionStatus.batteryOptimizationIgnored) R.string.action_manage else R.string.action_open_settings,
                ),
                onPrimaryClick = onOpenBattery,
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
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(text = stringResource(R.string.perm_miui_popup_button))
            }
            OutlinedButton(
                onClick = onOpenAutostart,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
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
        guideState.isRunning || guideState.isCompleted -> BadgeState.READY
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
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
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
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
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
                    color = if (isListening) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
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
                modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp),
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
                                text = stringResource(R.string.guide_instruction_label, guideState.currentInstruction),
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
                                text = stringResource(R.string.guide_recovery_source, guideState.recoverySource),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                        if (!guideState.recoveryReason.isNullOrBlank()) {
                            Text(
                                text = stringResource(R.string.guide_recovery_reason, guideState.recoveryReason),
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
                    modifier = Modifier.weight(1f).heightIn(min = 56.dp),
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
                    modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(
                        width = 1.5.dp,
                        color = if (guideState.isRunning) SathiNeededRed
                        else MaterialTheme.colorScheme.outlineVariant,
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = SathiNeededRed),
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
