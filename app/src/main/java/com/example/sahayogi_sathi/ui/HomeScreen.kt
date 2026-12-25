package com.example.sahayogi_sathi.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.sahayogi_sathi.R
import com.example.sahayogi_sathi.contacts.ContactResolutionState
import com.example.sahayogi_sathi.contacts.PhoneContact
import com.example.sahayogi_sathi.engine.GuideSessionState
import com.example.sahayogi_sathi.ui.theme.SathiNeededRed
import com.example.sahayogi_sathi.ui.theme.SathiNeededRedContainer

@Composable
fun HomeScreen(
    contactName: String,
    guideState: GuideSessionState,
    isServiceConnected: Boolean,
    isListening: Boolean,
    voiceStatusText: String?,
    contactResolution: ContactResolutionState,
    recentContacts: List<PhoneContact>,
    contactMatchMessage: String?,
    isConfirmingYes: Boolean,
    onContactNameChange: (String) -> Unit,
    onVoiceInput: () -> Unit,
    onSelectRecentContact: (PhoneContact) -> Unit,
    onChooseFromContacts: () -> Unit,
    onConfirmContact: () -> Unit,
    onChooseContact: (PhoneContact) -> Unit,
    onRejectContact: () -> Unit,
    onStartGuidedCall: () -> Unit,
    onRepeatInstruction: () -> Unit,
    onStopGuidance: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val yesButtonBlink = remember { Animatable(0f) }
    LaunchedEffect(isConfirmingYes) {
        if (isConfirmingYes) {
            repeat(2) {
                yesButtonBlink.animateTo(1f, animationSpec = tween(150))
                yesButtonBlink.animateTo(0f, animationSpec = tween(150))
            }
        } else {
            yesButtonBlink.snapTo(0f)
        }
    }

    val micContentDescription = stringResource(
        when {
            isListening -> R.string.guide_stop_listening
            contactResolution is ContactResolutionState.Choosing -> R.string.contact_choice_prompt
            else -> R.string.home_mic_content_description
        },
    )
    Scaffold(containerColor = MaterialTheme.colorScheme.background) { contentPadding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(contentPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.size(56.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_settings),
                            contentDescription = stringResource(R.string.home_settings_content_description),
                            tint = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                }

                GuideStatusCard(isServiceConnected = isServiceConnected, onOpenSettings = onOpenSettings)

                Button(
                    onClick = onVoiceInput,
                    enabled = contactResolution != ContactResolutionState.Loading &&
                        contactResolution !is ContactResolutionState.Confirming,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 84.dp)
                        .semantics {
                            contentDescription = micContentDescription
                        },
                    shape = RoundedCornerShape(24.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_mic),
                            contentDescription = null,
                            modifier = Modifier.size(30.dp),
                        )
                        Text(
                            text = stringResource(
                                if (isListening) R.string.guide_stop_listening else R.string.guide_speak_goal,
                            ),
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                }

                if (!voiceStatusText.isNullOrBlank()) {
                    Text(
                        text = voiceStatusText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                OutlinedTextField(
                    value = contactName,
                    onValueChange = onContactNameChange,
                    enabled = contactResolution != ContactResolutionState.Loading,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    label = { Text(stringResource(R.string.guide_contact_label)) },
                    placeholder = { Text(stringResource(R.string.guide_contact_default)) },
                )

                when (val resolution = contactResolution) {
                    ContactResolutionState.Loading -> Text(
                        text = stringResource(R.string.contact_matching),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    is ContactResolutionState.Choosing -> ContactChoiceCard(
                        resolution = resolution,
                        onChooseContact = onChooseContact,
                        onRejectContact = onRejectContact,
                    )
                    is ContactResolutionState.NoMatch,
                    is ContactResolutionState.Failed -> contactMatchMessage?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    else -> contactMatchMessage?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (recentContacts.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.guide_voice_quick_picks),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            recentContacts.forEach { recentContact ->
                                AssistChip(
                                    enabled = contactResolution != ContactResolutionState.Loading &&
                                        contactResolution !is ContactResolutionState.Confirming,
                                    onClick = { onSelectRecentContact(recentContact) },
                                    modifier = Modifier.heightIn(min = 56.dp),
                                    label = {
                                        Text(
                                            text = recentContact.displayName,
                                            style = MaterialTheme.typography.titleMedium,
                                        )
                                    },
                                )
                            }
                        }
                    }
                }

                OutlinedButton(
                    onClick = onChooseFromContacts,
                    enabled = contactResolution != ContactResolutionState.Loading &&
                        contactResolution !is ContactResolutionState.Confirming,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                ) {
                    Text(
                        text = stringResource(R.string.contact_choose_from_contacts),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }

                Button(
                    onClick = onStartGuidedCall,
                    enabled = isServiceConnected &&
                        contactName.isNotBlank() &&
                        contactResolution == ContactResolutionState.Idle,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
                    shape = RoundedCornerShape(18.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.secondary,
                        contentColor = MaterialTheme.colorScheme.onSecondary,
                    ),
                ) {
                    Text(
                        text = stringResource(R.string.home_start_guided),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }

                if (guideState.isRunning || guideState.isCompleted || guideState.statusMessage.isNotBlank()) {
                    GuideSessionCard(
                        guideState = guideState,
                        onRepeatInstruction = onRepeatInstruction,
                        onStopGuidance = onStopGuidance,
                    )
                }
            }
            (contactResolution as? ContactResolutionState.Confirming)?.let { confirmation ->
                AlertDialog(
                    onDismissRequest = onRejectContact,
                    title = { Text(stringResource(R.string.contact_confirmation_title)) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                stringResource(
                                    R.string.contact_confirmation_message,
                                    confirmation.contact.displayName,
                                ),
                            )
                            if (isListening) {
                                Text(
                                    stringResource(R.string.contact_confirmation_listening),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            contactMatchMessage?.let { message ->
                                Text(message, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    },
                    confirmButton = {
                        val blinkScale = 1f + (0.12f * yesButtonBlink.value)
                        androidx.compose.material3.TextButton(
                            onClick = onConfirmContact,
                            colors = ButtonDefaults.textButtonColors(
                                containerColor = lerp(
                                    Color.Transparent,
                                    MaterialTheme.colorScheme.primaryContainer,
                                    yesButtonBlink.value,
                                ),
                            ),
                            modifier = Modifier.graphicsLayer {
                                scaleX = blinkScale
                                scaleY = blinkScale
                            },
                        ) {
                            Text(stringResource(R.string.contact_confirmation_yes))
                        }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton(onClick = onRejectContact) {
                            Text(stringResource(R.string.contact_confirmation_no))
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun ContactChoiceCard(
    resolution: ContactResolutionState.Choosing,
    onChooseContact: (PhoneContact) -> Unit,
    onRejectContact: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.contact_choice_question),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            resolution.contacts.forEach { contact ->
                Button(
                    onClick = { onChooseContact(contact) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = contact.displayName.firstOrNull(Char::isLetterOrDigit)
                                ?.uppercase()
                                ?: "?",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Column {
                            Text(
                                text = contact.displayName,
                                style = MaterialTheme.typography.titleLarge,
                            )
                            val phoneEnding = contact.phoneNumber
                                .filter(Char::isDigit)
                                .takeLast(4)
                            if (phoneEnding.isNotBlank()) {
                                Text(
                                    text = stringResource(R.string.contact_number_ending, phoneEnding),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                }
            }
            if (resolution.totalCount > resolution.contacts.size) {
                Text(
                    text = stringResource(
                        R.string.contact_choice_top_notice,
                        resolution.contacts.size,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            resolution.feedback?.let { feedback ->
                Text(
                    text = feedback,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            androidx.compose.material3.OutlinedButton(
                onClick = onRejectContact,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) {
                Text(
                    text = stringResource(R.string.contact_none_of_these),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}

@Composable
private fun GuideStatusCard(isServiceConnected: Boolean, onOpenSettings: () -> Unit) {
    val title = stringResource(
        if (isServiceConnected) R.string.home_status_ready_title else R.string.home_status_needed_title,
    )
    val body = stringResource(
        if (isServiceConnected) R.string.home_status_ready_body else R.string.home_status_needed_body,
    )
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isServiceConnected) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                SathiNeededRedContainer
            },
        ),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = if (isServiceConnected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    SathiNeededRed
                },
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = if (isServiceConnected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    Color(0xFF4A1815)
                },
            )
            if (!isServiceConnected) {
                OutlinedButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = SathiNeededRed),
                ) {
                    Text(
                        text = stringResource(R.string.home_open_settings),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }
        }
    }
}

@Composable
private fun GuideSessionCard(
    guideState: GuideSessionState,
    onRepeatInstruction: () -> Unit,
    onStopGuidance: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!guideState.currentStepId.isNullOrBlank()) {
                Text(
                    text = stringResource(R.string.guide_step_label, guideState.currentStepId),
                    style = MaterialTheme.typography.titleMedium,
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
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!guideState.autofillStatus.isNullOrBlank()) {
                Text(
                    text = guideState.autofillStatus,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
            if (!guideState.recoverySource.isNullOrBlank()) {
                Text(
                    text = stringResource(R.string.guide_recovery_source, guideState.recoverySource),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
            if (!guideState.recoveryReason.isNullOrBlank()) {
                Text(
                    text = stringResource(R.string.guide_recovery_reason, guideState.recoveryReason),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    onClick = onRepeatInstruction,
                    enabled = guideState.currentInstruction.isNotBlank(),
                    modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text(
                        text = stringResource(R.string.btn_repeat_instruction),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                OutlinedButton(
                    onClick = onStopGuidance,
                    enabled = guideState.isRunning,
                    modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text(
                        text = stringResource(R.string.btn_stop_guidance),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }
        }
    }
}
