package com.sahayogisathi.app.ui.setup

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sahayogisathi.app.ui.theme.SahayogiColors

/**
 * Prominent Nepali + English privacy and accessibility disclosure screen
 * (supports family-assisted first-time setup and Google Play Accessibility policy).
 */
@Composable
fun SetupScreen(
    onContinue: () -> Unit,
    viewModel: SetupViewModel = hiltViewModel(),
) {
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()

    Surface(modifier = Modifier.fillMaxSize(), color = SahayogiColors.Background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = "सहयोगी साथी सेटअप",
                style = MaterialTheme.typography.headlineMedium,
                color = SahayogiColors.Primary,
            )

            Card(
                colors = CardDefaults.cardColors(containerColor = SahayogiColors.Surface),
                border = BorderStroke(2.dp, SahayogiColors.CardBorder),
                shape = RoundedCornerShape(18.dp),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "गोपनीयता र सहायक सेवा जानकारी",
                        style = MaterialTheme.typography.titleLarge,
                        color = SahayogiColors.Primary,
                    )
                    Text(
                        text = "• सहयोगी साथीले स्क्रिनमा भएका बटनहरू पढेर तपाईंलाई नेपालीमा सिकाउँछ र सही ठाउँमा गोलो घेरा देखाउँछ।\n" +
                            "• यसले पहिले सिकाउँछ; तपाईंको स्पष्ट 'हो' अनुमति बिना कुनै बटन थिच्दैन।\n" +
                            "• बैंकिङ, eSewa, Khalti, OTP, PIN र पासवर्ड स्क्रिनमा यो स्वचालित रूपमा रोकिन्छ र कुनै विवरण इन्टरनेटमा पठाउँदैन।",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = "Accessibility Disclosure (For Family Setup): Sahayogi Sathi uses Android AccessibilityService solely to read visible UI labels so it can highlight the right button and teach elderly users step by step in Nepali. Banking, payment, OTP, and password screens are automatically blocked and never sent to cloud AI.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SahayogiColors.TextSecondary,
                    )
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = SahayogiColors.Surface),
                border = BorderStroke(1.5.dp, SahayogiColors.CardBorder),
                shape = RoundedCornerShape(16.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("AI सहायता (Cloud Fallback)", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "नचिनिएका वाक्य बुझ्न सुरक्षित सर्भर प्रयोग गर्ने",
                                style = MaterialTheme.typography.bodySmall,
                                color = SahayogiColors.TextSecondary,
                            )
                        }
                        Switch(
                            checked = prefs.cloudFallbackEnabled,
                            onCheckedChange = viewModel::setCloudFallbackEnabled,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("सीधा फोन कल (Direct Call)", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "बन्द राख्दा सुरक्षित डायलर खुल्छ (सिफारिस गरिएको)",
                                style = MaterialTheme.typography.bodySmall,
                                color = SahayogiColors.TextSecondary,
                            )
                        }
                        Switch(
                            checked = prefs.directCallEnabled,
                            onCheckedChange = viewModel::setDirectCallEnabled,
                        )
                    }
                    if (prefs.cloudFallbackEnabled) {
                        OutlinedTextField(
                            value = prefs.geminiApiKey,
                            onValueChange = viewModel::setGeminiApiKey,
                            label = { Text("Gemini API Key (वैकल्पिक — परीक्षणको लागि)") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = prefs.aiProxyUrl,
                            onValueChange = viewModel::setAiProxyUrl,
                            label = { Text("AI Proxy URL (वैकल्पिक — उत्पादनको लागि)") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                    }
                }
            }

            Button(
                onClick = onContinue,
                colors = ButtonDefaults.buttonColors(containerColor = SahayogiColors.Primary),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().height(60.dp),
            ) {
                Text("अनुमतिहरू सेट गर्नुहोस् →", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
fun PermissionScreen(
    onContinue: () -> Unit,
    viewModel: SetupViewModel = hiltViewModel(),
) {
    val perms by viewModel.permissions.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        viewModel.refreshPermissions()
    }
    val contactsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        viewModel.refreshPermissions()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshPermissions()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = SahayogiColors.Background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = "आवश्यक अनुमतिहरू",
                style = MaterialTheme.typography.headlineMedium,
                color = SahayogiColors.Primary,
            )

            PermissionRowCard(
                title = "१. माइक्रोफोन (Microphone)",
                subtitle = "तपाईंको नेपाली आवाज सुन्नको लागि।",
                granted = perms.microphoneGranted,
                actionLabel = "अनुमति दिनुहोस्",
                onAction = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
            )

            PermissionRowCard(
                title = "२. सहायक सेवा (Accessibility Service)",
                subtitle = "स्क्रिन पढ्न र सही बटनमा गोलो घेरा देखाउन।",
                granted = perms.accessibilityEnabled,
                actionLabel = "सेटिङ खोल्नुहोस्",
                onAction = {
                    runCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                },
            )

            PermissionRowCard(
                title = "३. अरू एपमाथि देखाउने (Overlay)",
                subtitle = "व्हाट्सएप र युट्युबमाथि तैरने बटन देखाउन।",
                granted = perms.overlayGranted,
                actionLabel = "सेटिङ खोल्नुहोस्",
                onAction = {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}"),
                    )
                    runCatching { context.startActivity(intent) }
                },
            )

            PermissionRowCard(
                title = "४. सम्पर्क सूची (Contacts)",
                subtitle = "नाम वा उपनामबाट फोन नम्बर खोज्न।",
                granted = perms.contactsGranted,
                actionLabel = "अनुमति दिनुहोस्",
                onAction = { contactsLauncher.launch(Manifest.permission.READ_CONTACTS) },
            )

            Spacer(Modifier.height(4.dp))
            Button(
                onClick = onContinue,
                colors = ButtonDefaults.buttonColors(containerColor = SahayogiColors.Primary),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().height(60.dp),
            ) {
                Text("परिवारका नामहरू राख्नुहोस् →", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
private fun PermissionRowCard(
    title: String,
    subtitle: String,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (granted) SahayogiColors.SoftGreen else SahayogiColors.Surface,
        ),
        border = BorderStroke(
            2.dp,
            if (granted) SahayogiColors.ListeningGreen else SahayogiColors.CardBorder,
        ),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = SahayogiColors.TextSecondary)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (granted) "✓ अनुमति दिइएको छ" else "बाँकी छ",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (granted) SahayogiColors.ListeningGreen else SahayogiColors.Warning,
                )
                if (!granted) {
                    Button(
                        onClick = onAction,
                        colors = ButtonDefaults.buttonColors(containerColor = SahayogiColors.Primary),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(actionLabel)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ContactAliasScreen(
    onDone: () -> Unit,
    viewModel: SetupViewModel = hiltViewModel(),
) {
    val ui by viewModel.aliasUi.collectAsStateWithLifecycle()
    val presets = listOf("छोरा", "छोरी", "भाइ", "दिदी", "आमा", "बुबा")

    Surface(modifier = Modifier.fillMaxSize(), color = SahayogiColors.Background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = "परिवारका उपनामहरू",
                style = MaterialTheme.typography.headlineMedium,
                color = SahayogiColors.Primary,
            )
            Text(
                text = "जस्तै: 'छोरा' भन्दा रमेश शर्मालाई फोन लाग्ने गरी यहाँ राख्नुहोस्।",
                style = MaterialTheme.typography.bodyMedium,
                color = SahayogiColors.TextSecondary,
            )

            // Quick Nepali family alias chips
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                presets.forEach { preset ->
                    FilterChip(
                        selected = ui.aliasInput == preset,
                        onClick = { viewModel.onAliasInputChange(preset) },
                        label = { Text(preset, style = MaterialTheme.typography.bodyMedium) },
                    )
                }
            }

            OutlinedTextField(
                value = ui.aliasInput,
                onValueChange = viewModel::onAliasInputChange,
                label = { Text("बोल्ने नाम / उपनाम (जस्तै: छोरा वा Chhora)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            OutlinedTextField(
                value = ui.contactNameInput,
                onValueChange = viewModel::onContactNameChange,
                label = { Text("वास्तविक नाम (जस्तै: Ramesh Sharma)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            OutlinedTextField(
                value = ui.phoneInput,
                onValueChange = viewModel::onPhoneChange,
                label = { Text("फोन नम्बर (जस्तै: 9841000000)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )

            ui.feedbackMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodyMedium,
                    color = SahayogiColors.Primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = viewModel::saveAlias,
                    colors = ButtonDefaults.buttonColors(containerColor = SahayogiColors.ListeningGreen),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f).height(56.dp),
                ) {
                    Text(if (ui.editingId != null) "अद्यावधिक गर्नुहोस्" else "सुरक्षित गर्नुहोस्")
                }
                if (ui.editingId != null) {
                    OutlinedButton(
                        onClick = viewModel::cancelEdit,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.height(56.dp),
                    ) {
                        Text("रद्द")
                    }
                }
            }

            if (ui.aliases.isNotEmpty()) {
                Text(
                    text = "सुरक्षित गरिएका नामहरू (${ui.aliases.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = SahayogiColors.Primary,
                )
                ui.aliases.forEach { alias ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = SahayogiColors.Surface),
                        border = BorderStroke(1.5.dp, SahayogiColors.CardBorder),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${alias.aliasSpoken} → ${alias.contactName}",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    text = alias.phoneNumber,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = SahayogiColors.TextSecondary,
                                )
                            }
                            Row {
                                TextButton(onClick = { viewModel.startEdit(alias) }) {
                                    Text("बदल्नुहोस्")
                                }
                                TextButton(onClick = { viewModel.deleteAlias(alias.id) }) {
                                    Text("हटाउनुहोस्", color = SahayogiColors.Danger)
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
            Button(
                onClick = {
                    viewModel.completeOnboarding()
                    onDone()
                },
                colors = ButtonDefaults.buttonColors(containerColor = SahayogiColors.Primary),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().height(60.dp),
            ) {
                Text("सकियो — मुख्य स्क्रिनमा जानुहोस्", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}
