package com.example.sahayogi_sathi.ui

import androidx.annotation.DrawableRes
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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.sahayogi_sathi.R
import com.example.sahayogi_sathi.ui.theme.SathiNeededRed
import com.example.sahayogi_sathi.ui.theme.SathiNeededRedContainer
import com.example.sahayogi_sathi.ui.theme.SathiReadyGreen
import com.example.sahayogi_sathi.ui.theme.SathiReadyGreenContainer
import com.example.sahayogi_sathi.ui.theme.SathiVerifyAmber
import com.example.sahayogi_sathi.ui.theme.SathiVerifyAmberContainer
import com.example.sahayogi_sathi.utils.PermissionStatus
import com.example.sahayogi_sathi.voice.FamilyRelation
import com.example.sahayogi_sathi.voice.RememberedFamilyRelation

private enum class PermissionBadgeState {
    READY,
    NEEDED,
    VERIFY,
}

@Composable
fun SettingsScreen(
    permissionStatus: PermissionStatus,
    microphoneGranted: Boolean,
    isVoiceServiceRunning: Boolean,
    onToggleVoiceService: () -> Unit,
    onBack: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenOverlay: () -> Unit,
    onRequestMicrophone: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenMiuiPopup: () -> Unit,
    onOpenMiuiAutostart: () -> Unit,
    onOpenBattery: () -> Unit,
    familyRelations: List<RememberedFamilyRelation>,
    onEditFamilyRelation: (RememberedFamilyRelation, FamilyRelation, String) -> Unit,
    onForgetFamilyRelation: (RememberedFamilyRelation) -> Unit,
) {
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
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.size(56.dp)) {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_back),
                            contentDescription = stringResource(R.string.settings_back_content_description),
                            tint = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                    Text(
                        text = stringResource(R.string.settings_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
                Text(
                    text = stringResource(R.string.settings_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SettingsPermissionCard(
                    title = stringResource(R.string.perm_accessibility_title),
                    description = stringResource(R.string.perm_accessibility_desc),
                    icon = R.drawable.ic_accessibility,
                    granted = permissionStatus.accessibilityEnabled,
                    actionLabel = stringResource(
                        if (permissionStatus.accessibilityEnabled) R.string.action_manage else R.string.action_open_settings,
                    ),
                    onAction = onOpenAccessibility,
                )
                SettingsPermissionCard(
                    title = stringResource(R.string.perm_overlay_title),
                    description = stringResource(R.string.perm_overlay_desc),
                    icon = R.drawable.ic_overlay,
                    granted = permissionStatus.overlayGranted,
                    actionLabel = stringResource(
                        if (permissionStatus.overlayGranted) R.string.action_manage else R.string.action_open_settings,
                    ),
                    onAction = onOpenOverlay,
                )
                SettingsPermissionCard(
                    title = stringResource(R.string.settings_microphone_title),
                    description = stringResource(R.string.settings_microphone_desc),
                    icon = R.drawable.ic_mic,
                    granted = microphoneGranted,
                    actionLabel = stringResource(
                        if (microphoneGranted) R.string.action_manage else R.string.settings_microphone_action,
                    ),
                    onAction = if (microphoneGranted) onOpenAppSettings else onRequestMicrophone,
                )
                MiuiPermissionCard(
                    popupGranted = permissionStatus.miuiBackgroundPopupGranted,
                    onOpenPopup = onOpenMiuiPopup,
                    onOpenAutostart = onOpenMiuiAutostart,
                )
                SettingsPermissionCard(
                    title = stringResource(R.string.perm_battery_title),
                    description = stringResource(R.string.perm_battery_desc),
                    icon = R.drawable.ic_battery,
                    granted = permissionStatus.batteryOptimizationIgnored,
                    actionLabel = stringResource(
                        if (permissionStatus.batteryOptimizationIgnored) R.string.action_manage else R.string.action_open_settings,
                    ),
                    onAction = onOpenBattery,
                )
                VoiceBubbleServiceCard(
                    isRunning = isVoiceServiceRunning,
                    hasRequiredPermissions = microphoneGranted && permissionStatus.overlayGranted,
                    onToggle = onToggleVoiceService,
                )
                FamilyRelationMemoryCard(
                    entries = familyRelations,
                    onEdit = onEditFamilyRelation,
                    onForget = onForgetFamilyRelation,
                )
            }
        }
    }
}

@Composable
private fun FamilyRelationMemoryCard(
    entries: List<RememberedFamilyRelation>,
    onEdit: (RememberedFamilyRelation, FamilyRelation, String) -> Unit,
    onForget: (RememberedFamilyRelation) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_family_relations_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.settings_family_relations_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (entries.isEmpty()) {
                Text(
                    text = stringResource(R.string.settings_family_relations_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            entries.forEach { entry ->
                var editedName by remember(entry.relation, entry.contactName) {
                    mutableStateOf(entry.contactName)
                }
                var editedRelation by remember(entry.relation, entry.contactName) {
                    mutableStateOf(entry.relation)
                }
                var relationMenuExpanded by remember(entry.relation, entry.contactName) {
                    mutableStateOf(false)
                }
                Text(
                    text = "${entry.relation.nepaliLabel}: ${entry.contactName}",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.settings_family_relation_label),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Box {
                    OutlinedButton(
                        onClick = { relationMenuExpanded = true },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text("${editedRelation.nepaliLabel} (${editedRelation.englishLabel})")
                    }
                    DropdownMenu(
                        expanded = relationMenuExpanded,
                        onDismissRequest = { relationMenuExpanded = false },
                    ) {
                        FamilyRelation.entries.forEach { relation ->
                            DropdownMenuItem(
                                text = { Text("${relation.nepaliLabel} (${relation.englishLabel})") },
                                onClick = {
                                    editedRelation = relation
                                    relationMenuExpanded = false
                                },
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = editedName,
                    onValueChange = { editedName = it },
                    label = { Text(stringResource(R.string.settings_family_relation_contact_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = { onEdit(entry, editedRelation, editedName.trim()) },
                    enabled = editedName.isNotBlank() && (
                        editedRelation != entry.relation || !editedName.trim().equals(entry.contactName, true)
                    ),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text(stringResource(R.string.settings_family_relation_save))
                }
                OutlinedButton(
                    onClick = { onForget(entry) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text(stringResource(R.string.settings_family_relation_forget))
                }
            }
        }
    }
}

@Composable
private fun VoiceBubbleServiceCard(
    isRunning: Boolean,
    hasRequiredPermissions: Boolean,
    onToggle: () -> Unit,
) {
    val badgeState = when {
        isRunning -> PermissionBadgeState.READY
        hasRequiredPermissions -> PermissionBadgeState.VERIFY
        else -> PermissionBadgeState.NEEDED
    }
    val descriptionRes = when {
        isRunning -> R.string.voice_bubble_card_running
        hasRequiredPermissions -> R.string.voice_bubble_card_stopped
        else -> R.string.voice_bubble_card_missing_perms
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_mic),
                    contentDescription = stringResource(R.string.voice_bubble_card_title),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(30.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.voice_bubble_card_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                PermissionStatusBadge(badgeState)
            }
            Text(
                text = stringResource(descriptionRes),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = onToggle,
                enabled = isRunning || hasRequiredPermissions,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text(
                    text = stringResource(
                        if (isRunning) R.string.voice_bubble_stop else R.string.voice_bubble_start,
                    ),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}

@Composable
private fun SettingsPermissionCard(
    title: String,
    description: String,
    @DrawableRes icon: Int,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = title,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(30.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                PermissionStatusBadge(if (granted) PermissionBadgeState.READY else PermissionBadgeState.NEEDED)
            }
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = onAction,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text(text = actionLabel, style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
private fun MiuiPermissionCard(
    popupGranted: Boolean?,
    onOpenPopup: () -> Unit,
    onOpenAutostart: () -> Unit,
) {
    val badgeState = when (popupGranted) {
        true -> PermissionBadgeState.READY
        false -> PermissionBadgeState.NEEDED
        null -> PermissionBadgeState.VERIFY
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_popup),
                    contentDescription = stringResource(R.string.perm_miui_popup_title),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(30.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.perm_miui_popup_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                PermissionStatusBadge(badgeState)
            }
            Text(
                text = stringResource(R.string.perm_miui_popup_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = onOpenPopup,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text(
                    text = stringResource(R.string.perm_miui_popup_button),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            OutlinedButton(
                onClick = onOpenAutostart,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text(
                    text = stringResource(R.string.perm_miui_autostart_button),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}

@Composable
private fun PermissionStatusBadge(state: PermissionBadgeState) {
    val (label, background, foreground) = when (state) {
        PermissionBadgeState.READY -> Triple(
            stringResource(R.string.status_ready),
            SathiReadyGreenContainer,
            SathiReadyGreen,
        )
        PermissionBadgeState.NEEDED -> Triple(
            stringResource(R.string.status_needed),
            SathiNeededRedContainer,
            SathiNeededRed,
        )
        PermissionBadgeState.VERIFY -> Triple(
            stringResource(R.string.status_verify),
            SathiVerifyAmberContainer,
            SathiVerifyAmber,
        )
    }
    Surface(color = background, shape = RoundedCornerShape(50)) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = foreground,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}
