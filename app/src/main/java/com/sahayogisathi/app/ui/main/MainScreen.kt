package com.sahayogisathi.app.ui.main

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sahayogisathi.app.R
import com.sahayogisathi.app.engine.TeachingState
import com.sahayogisathi.app.ui.theme.SahayogiColors
import com.sahayogisathi.app.voice.OperatingMode
import com.sahayogisathi.app.voice.TtsVoiceSupport
import com.sahayogisathi.app.voice.VoiceStatus

@Composable
fun MainScreen(
    onOpenSettings: () -> Unit,
    viewModel: MainViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.onMicPermissionResult(granted)
    }

    LaunchedEffect(state.needsMicPermissionRequest) {
        if (state.needsMicPermissionRequest) {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    LaunchedEffect(state.needsOverlayPermissionRequest) {
        if (state.needsOverlayPermissionRequest) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}"),
            )
            runCatching { context.startActivity(intent) }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshOverlayPermission()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    MainScreenContent(
        state = state,
        onMicClick = viewModel::onMicClicked,
        onRepeatClick = viewModel::onRepeatClicked,
        onTryAgainClick = viewModel::onTryAgainClicked,
        onCancelClick = viewModel::onCancelClicked,
        onBubbleToggle = viewModel::onBubbleToggled,
        onModeSelected = viewModel::onOperatingModeSelected,
        onOpenSettings = onOpenSettings,
    )
}

@Composable
fun MainScreenContent(
    state: MainUiState,
    onMicClick: () -> Unit,
    onRepeatClick: () -> Unit,
    onTryAgainClick: () -> Unit,
    onCancelClick: () -> Unit = {},
    onBubbleToggle: (Boolean) -> Unit,
    onModeSelected: (OperatingMode) -> Unit = {},
    onOpenSettings: () -> Unit,
) {
    val isListening = state.voiceStatus == VoiceStatus.LISTENING

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = SahayogiColors.Background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Top bar: App title + large accessible Settings button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "सहयोगी साथी",
                        style = MaterialTheme.typography.headlineMedium,
                        color = SahayogiColors.Primary,
                    )
                }
                Button(
                    onClick = onOpenSettings,
                    colors = ButtonDefaults.buttonColors(containerColor = SahayogiColors.Primary),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.height(56.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_settings),
                        contentDescription = "सेटिङ",
                        modifier = Modifier.size(24.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("सेटिङ", style = MaterialTheme.typography.labelLarge)
                }
            }

            // Interactive Teach Mode / Do Mode selector (tappable!)
            ModeSelectorRow(
                selectedMode = state.operatingMode,
                onSelect = onModeSelected,
            )

            // Optional notice if Nepali voice pack isn't installed
            if (state.ttsSupport == TtsVoiceSupport.ROMAN_FALLBACK ||
                state.ttsSupport == TtsVoiceSupport.UNAVAILABLE
            ) {
                NoticeBanner(
                    text = if (state.ttsSupport == TtsVoiceSupport.UNAVAILABLE) {
                        "यो फोनमा बोल्ने सेवा उपलब्ध छैन। निर्देशन स्क्रिनमा देखिनेछ।"
                    } else {
                        "नेपाली आवाज प्याक छैन — सरल आवाज प्रयोग भइरहेको छ।"
                    },
                )
            }

            // Heard Text & Assistant Guidance Card
            HeardAndGuidanceCard(
                status = state.voiceStatus,
                partialText = state.partialText,
                recognizedText = state.recognizedText,
                assistantText = state.assistantMessage.devanagari,
            )

            // Huge Center Microphone Button
            Spacer(Modifier.height(4.dp))
            HugeMicButton(
                isListening = isListening,
                onClick = onMicClick,
            )
            Text(
                text = if (isListening) "सुन्दैछु... बोल्नुहोस्" else "बोल्नुहोस्",
                style = MaterialTheme.typography.headlineMedium,
                color = if (isListening) SahayogiColors.ListeningGreen else SahayogiColors.MicRed,
                textAlign = TextAlign.Center,
            )

            // Repeat & Try Again buttons (big touch targets)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    onClick = onRepeatClick,
                    border = BorderStroke(2.dp, SahayogiColors.Primary),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(64.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_volume),
                        contentDescription = null,
                        tint = SahayogiColors.Primary,
                        modifier = Modifier.size(24.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "फेरि सुन्नुहोस्",
                        style = MaterialTheme.typography.titleMedium,
                        color = SahayogiColors.Primary,
                    )
                }

                Button(
                    onClick = onTryAgainClick,
                    colors = ButtonDefaults.buttonColors(containerColor = SahayogiColors.Primary),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(64.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_refresh),
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "फेरि बोल्नुहोस्",
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }

            // Active teaching session cancel button
            if (state.teachingState != TeachingState.IDLE) {
                Button(
                    onClick = onCancelClick,
                    colors = ButtonDefaults.buttonColors(containerColor = SahayogiColors.Danger),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().height(60.dp),
                ) {
                    Text("✕ अहिलेको सिकाइ रोक्नुहोस्", style = MaterialTheme.typography.titleMedium)
                }
            }

            // Helpful Nepali example phrases when nothing has been spoken yet
            if (state.recognizedText.isBlank() && state.partialText.isBlank()) {
                Surface(
                    color = SahayogiColors.SoftBlue,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "तपाईं यसो भन्न सक्नुहुन्छ:",
                            style = MaterialTheme.typography.titleMedium,
                            color = SahayogiColors.Primary,
                        )
                        Text(
                            text = "• “छोरालाई व्हाट्सएपमा भिडियो कल गर्नु छ”\n" +
                                "• “युट्युब खोल्नु”  •  “यो स्क्रिन पढ्नुहोस्”\n" +
                                "• “पछाडि जाऊ”  •  “घर जाऊ”",
                            style = MaterialTheme.typography.bodyMedium,
                            color = SahayogiColors.TextPrimary,
                        )
                    }
                }
            }

            // Floating Bubble Toggle Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = SahayogiColors.Surface),
                border = BorderStroke(2.dp, SahayogiColors.CardBorder),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "तैरने बटन (Floating Bubble)",
                            style = MaterialTheme.typography.titleMedium,
                            color = SahayogiColors.TextPrimary,
                        )
                        Text(
                            text = if (state.floatingBubbleEnabled) {
                                "चालु छ — अरू एपमाथि पनि देखिन्छ"
                            } else {
                                "बन्द छ — अरू एपमा सहयोग लिन चालु गर्नुहोस्"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = SahayogiColors.TextSecondary,
                        )
                    }
                    Switch(
                        checked = state.floatingBubbleEnabled,
                        onCheckedChange = onBubbleToggle,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = SahayogiColors.ListeningGreen,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun ModeSelectorRow(
    selectedMode: OperatingMode,
    onSelect: (OperatingMode) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val teachSelected = selectedMode == OperatingMode.TEACH
        val doSelected = selectedMode == OperatingMode.DO

        Surface(
            color = if (teachSelected) SahayogiColors.Primary else SahayogiColors.Surface,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(2.dp, SahayogiColors.Primary),
            modifier = Modifier
                .weight(1f)
                .height(56.dp)
                .clip(RoundedCornerShape(14.dp))
                .clickable(role = Role.Button) { onSelect(OperatingMode.TEACH) },
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
                Text(
                    text = "सिकाउने मोड (Teach Mode)",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (teachSelected) Color.White else SahayogiColors.Primary,
                    textAlign = TextAlign.Center,
                )
            }
        }

        Surface(
            color = if (doSelected) SahayogiColors.ListeningGreen else SahayogiColors.Surface,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(2.dp, SahayogiColors.ListeningGreen),
            modifier = Modifier
                .weight(1f)
                .height(56.dp)
                .clip(RoundedCornerShape(14.dp))
                .clickable(role = Role.Button) { onSelect(OperatingMode.DO) },
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
                Text(
                    text = "आफैँ गर्ने मोड (Do Mode)",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (doSelected) Color.White else SahayogiColors.ListeningGreen,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun NoticeBanner(text: String) {
    Surface(
        color = SahayogiColors.SoftYellow,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.5.dp, SahayogiColors.Warning),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = SahayogiColors.Warning,
            modifier = Modifier.padding(14.dp),
        )
    }
}

@Composable
private fun HeardAndGuidanceCard(
    status: VoiceStatus,
    partialText: String,
    recognizedText: String,
    assistantText: String,
) {
    val displayedSpeech = when {
        partialText.isNotBlank() -> partialText
        recognizedText.isNotBlank() -> recognizedText
        else -> ""
    }
    val cardColor = when (status) {
        VoiceStatus.LISTENING -> SahayogiColors.SoftGreen
        VoiceStatus.ERROR -> SahayogiColors.SoftYellow
        else -> SahayogiColors.Surface
    }
    val borderColor = when (status) {
        VoiceStatus.LISTENING -> SahayogiColors.ListeningGreen
        VoiceStatus.ERROR -> SahayogiColors.Warning
        else -> SahayogiColors.CardBorder
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = cardColor),
        border = BorderStroke(2.5.dp, borderColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (displayedSpeech.isNotBlank()) {
                Text(
                    text = if (partialText.isNotBlank()) "सुन्दैछु:" else "तपाईंले भन्नुभयो:",
                    style = MaterialTheme.typography.labelMedium,
                    color = SahayogiColors.TextSecondary,
                )
                Text(
                    text = "“$displayedSpeech”",
                    style = MaterialTheme.typography.titleLarge,
                    color = SahayogiColors.Primary,
                    fontWeight = FontWeight.Bold,
                )
            }
            Text(
                text = assistantText,
                style = MaterialTheme.typography.bodyLarge,
                color = SahayogiColors.TextPrimary,
            )
        }
    }
}

@Composable
private fun HugeMicButton(
    isListening: Boolean,
    onClick: () -> Unit,
) {
    val pulseTransition = rememberInfiniteTransition(label = "micPulse")
    val pulseScale by pulseTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = if (isListening) 1.14f else 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 700),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulseScale",
    )

    val buttonColor = if (isListening) SahayogiColors.ListeningGreen else SahayogiColors.MicRed
    val ringColor = buttonColor.copy(alpha = if (isListening) 0.28f else 0.14f)
    val description = if (isListening) "सुन्न रोक्नुहोस्" else "बोल्नुहोस्"

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(216.dp),
    ) {
        Box(
            modifier = Modifier
                .size(204.dp)
                .scale(pulseScale)
                .clip(CircleShape)
                .background(ringColor),
        )
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(172.dp)
                .clip(CircleShape)
                .background(buttonColor)
                .semantics { contentDescription = description }
                .clickable(role = Role.Button, onClick = onClick),
        ) {
            Icon(
                painter = painterResource(if (isListening) R.drawable.ic_stop else R.drawable.ic_mic),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(76.dp),
            )
        }
    }
}
