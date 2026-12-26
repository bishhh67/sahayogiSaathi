package com.example.sahayogi_sathi

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.sahayogi_sathi.accessibility.SathiAccessibilityService
import com.example.sahayogi_sathi.contacts.ContactMatchResult
import com.example.sahayogi_sathi.contacts.ContactMatcher
import com.example.sahayogi_sathi.contacts.ContactResolutionState
import com.example.sahayogi_sathi.contacts.DeviceContactsRepository
import com.example.sahayogi_sathi.contacts.PhoneContact
import com.example.sahayogi_sathi.contacts.RecentContactsStore
import com.example.sahayogi_sathi.engine.GuideOrchestrator
import com.example.sahayogi_sathi.speech.ConfirmationResponse
import com.example.sahayogi_sathi.speech.ConfirmationResponseParser
import com.example.sahayogi_sathi.speech.NepaliVoicePrompts
import com.example.sahayogi_sathi.speech.SpeechRecognitionError
import com.example.sahayogi_sathi.speech.SpeechRecognitionManager
import com.example.sahayogi_sathi.speech.TtsManagerProvider
import com.example.sahayogi_sathi.speech.VoiceGoalParser
import com.example.sahayogi_sathi.ui.HomeScreen
import com.example.sahayogi_sathi.ui.SettingsScreen
import com.example.sahayogi_sathi.ui.theme.Sahayogi_sathiTheme
import com.example.sahayogi_sathi.utils.MiuiPermissionHelper
import com.example.sahayogi_sathi.voice.RememberedFamilyRelation
import com.example.sahayogi_sathi.voice.SathiVoiceService
import com.example.sahayogi_sathi.voice.SharedPreferencesFamilyRelationStorage
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds

private const val TAG = "SahayogiMain"
private const val CONTACT_PREFERENCES = "contact_matching"
private const val CONTACT_PERMISSION_ATTEMPTED_KEY = "permission_attempted"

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
    val isVoiceServiceRunning by SathiVoiceService.isRunning.collectAsState()
    val guideState by GuideOrchestrator.state.collectAsState()
    val ttsManager = remember(context) { TtsManagerProvider.acquire(context) }
    val speechRecognitionManager = remember(context) { SpeechRecognitionManager(context) }
    val speechRecognitionState by speechRecognitionManager.state.collectAsState()
    val coroutineScope = rememberCoroutineScope()
    val contactsPreferences = remember(context) {
        context.getSharedPreferences(CONTACT_PREFERENCES, Context.MODE_PRIVATE)
    }
    val familyRelationStorage = remember(context) { SharedPreferencesFamilyRelationStorage(context) }

    var showingSettings by rememberSaveable { mutableStateOf(false) }
    var contactName by rememberSaveable { mutableStateOf("Kevin") }
    var voiceTapAtMs by remember { mutableStateOf(0L) }
    var pendingVoicePermissionRequest by remember { mutableStateOf(false) }
    var voicePermissionError by remember { mutableStateOf<String?>(null) }
    var contactMatchMessage by remember { mutableStateOf<String?>(null) }
    var contactResolution by remember { mutableStateOf<ContactResolutionState>(ContactResolutionState.Idle) }
    var recentContacts by remember { mutableStateOf(RecentContactsStore.load(context)) }
    var rememberedFamilyRelations by remember {
        mutableStateOf(familyRelationStorage.all())
    }
    var pendingSpokenNames by remember { mutableStateOf(emptyList<String>()) }
    var confirmationRetryUsed by remember { mutableStateOf(false) }
    var confirmationListening by remember { mutableStateOf(false) }
    var pendingConfirmationAudioStart by remember { mutableStateOf(false) }
    var pendingConfirmationPermissionRequest by remember { mutableStateOf(false) }
    var confirmationPromptGeneration by remember { mutableStateOf(0L) }
    var voiceYesBlinking by remember { mutableStateOf(false) }
    var showingContactsPermissionRationale by remember { mutableStateOf(false) }
    var contactsPermissionAttempted by rememberSaveable {
        mutableStateOf(contactsPreferences.getBoolean(CONTACT_PERMISSION_ATTEMPTED_KEY, false))
    }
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
    LaunchedEffect(microphoneGranted, permissionStatus.overlayGranted) {
        if (microphoneGranted && permissionStatus.overlayGranted && !SathiVoiceService.isRunning.value) {
            ContextCompat.startForegroundService(
                context,
                SathiVoiceService.createStartIntent(context, SathiVoiceService.REASON_USER_APP),
            )
        }
    }
    LaunchedEffect(speechRecognitionState.isListening) {
        SathiVoiceService.setExternalSttActive(context, speechRecognitionState.isListening)
    }

    DisposableEffect(ttsManager) {
        onDispose {
            GuideOrchestrator.detachTts(ttsManager)
            TtsManagerProvider.release(ttsManager)
        }
    }
    DisposableEffect(speechRecognitionManager) {
        onDispose { speechRecognitionManager.shutdown() }
    }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionStatus = MiuiPermissionHelper.getPermissionStatus(context)
                rememberedFamilyRelations = familyRelationStorage.all()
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
    val contactChoicePrompt = stringResource(R.string.contact_choice_prompt)
    val contactPermissionDeniedText = stringResource(R.string.contact_permission_denied)
    val contactMatchErrorText = stringResource(R.string.contact_match_error)
    val contactPickerErrorText = stringResource(R.string.contact_picker_error)
    val contactPickerUnavailableText = stringResource(R.string.contact_picker_unavailable)
    val contactChoiceFeedbackText = stringResource(R.string.contact_choice_feedback)
    val contactConfirmationVoicePromptTemplate = stringResource(R.string.contact_confirmation_voice_prompt)
    val contactConfirmationUnclearText = stringResource(R.string.contact_confirmation_voice_unclear)
    val contactConfirmationUnavailableText = stringResource(R.string.contact_confirmation_voice_unavailable)
    val contactConfirmationCancelledTemplate = stringResource(R.string.contact_confirmation_cancelled)
    val contactNoMatchTemplate = stringResource(R.string.contact_no_match)
    val contactTryAgainText = stringResource(R.string.contact_try_again)
    val contactChoiceQuestionText = stringResource(R.string.contact_choice_question)
    val homeStatusNeededBody = stringResource(R.string.home_status_needed_body)

    fun markContactsPermissionAttempted() {
        contactsPermissionAttempted = true
        contactsPreferences.edit()
            .putBoolean(CONTACT_PERMISSION_ATTEMPTED_KEY, true)
            .apply()
    }

    fun useExistingNameBehavior(names: List<String>, message: String?) {
        contactName = names.firstOrNull().orEmpty()
        contactResolution = ContactResolutionState.Idle
        contactMatchMessage = message
        if (!message.isNullOrBlank()) {
            ttsManager.speak(NepaliVoicePrompts.contactsPermissionDenied(names.firstOrNull().orEmpty()))
        }
    }

    fun acceptContact(contact: PhoneContact) {
        confirmationPromptGeneration++
        confirmationListening = false
        pendingConfirmationAudioStart = false
        pendingConfirmationPermissionRequest = false
        voiceYesBlinking = false
        speechRecognitionManager.stopListening()
        ttsManager.stop()
        recentContacts = RecentContactsStore.recordConfirmed(context, contact)
        contactName = contact.displayName
        contactResolution = ContactResolutionState.Idle
        contactMatchMessage = null
    }

    fun speakContactConfirmation(contact: PhoneContact, retry: Boolean) {
        pendingConfirmationAudioStart = false
        confirmationPromptGeneration++
        val promptGeneration = confirmationPromptGeneration
        val message = NepaliVoicePrompts.confirmCall(contact.displayName, retry)
        ttsManager.speak(message) {
            val currentConfirmation = contactResolution as? ContactResolutionState.Confirming
            if (promptGeneration == confirmationPromptGeneration &&
                currentConfirmation?.contact == contact
            ) {
                pendingConfirmationAudioStart = true
            }
        }
    }

    fun showContactConfirmation(contact: PhoneContact) {
        speechRecognitionManager.stopListening()
        contactName = contact.displayName
        contactResolution = ContactResolutionState.Confirming(contact)
        contactMatchMessage = null
        confirmationRetryUsed = false
        confirmationListening = false
        pendingConfirmationPermissionRequest = false
        voiceYesBlinking = false
        speakContactConfirmation(contact, retry = false)
    }

    fun startContactConfirmationListening() {
        val contact = (contactResolution as? ContactResolutionState.Confirming)?.contact ?: return
        confirmationListening = true
        voicePermissionError = null
        speechRecognitionManager.startListening(
            String.format(
                Locale.getDefault(),
                contactConfirmationVoicePromptTemplate,
                contact.displayName,
            ),
            micTapAtMs = SystemClock.elapsedRealtime(),
        )
    }

    fun handleUnclearConfirmation() {
        val contact = (contactResolution as? ContactResolutionState.Confirming)?.contact ?: return
        if (!confirmationRetryUsed) {
            confirmationRetryUsed = true
            contactMatchMessage = null
            speakContactConfirmation(contact, retry = true)
        } else {
            val message = contactConfirmationUnclearText
            contactMatchMessage = message
            ttsManager.speak(NepaliVoicePrompts.CONFIRMATION_UNCLEAR)
        }
    }

    fun cancelContactConfirmationByVoice() {
        val contact = (contactResolution as? ContactResolutionState.Confirming)?.contact ?: return
        confirmationPromptGeneration++
        confirmationListening = false
        pendingConfirmationAudioStart = false
        pendingConfirmationPermissionRequest = false
        voiceYesBlinking = false
        speechRecognitionManager.stopListening()
        ttsManager.stop()
        contactName = ""
        contactResolution = ContactResolutionState.Idle
        val message = String.format(
            Locale.getDefault(),
            contactConfirmationCancelledTemplate,
            contact.displayName,
        )
        contactMatchMessage = message
        ttsManager.speak(NepaliVoicePrompts.cancelCall(contact.displayName))
    }

    fun showNoContactMatch(spokenName: String) {
        contactName = ""
        contactResolution = ContactResolutionState.NoMatch(spokenName)
        contactMatchMessage = String.format(Locale.getDefault(), contactNoMatchTemplate, spokenName)
        ttsManager.speak(NepaliVoicePrompts.contactNotFound(spokenName))
    }

    fun requestNameAgain() {
        confirmationPromptGeneration++
        confirmationListening = false
        pendingConfirmationAudioStart = false
        pendingConfirmationPermissionRequest = false
        voiceYesBlinking = false
        speechRecognitionManager.stopListening()
        ttsManager.stop()
        contactName = ""
        contactResolution = ContactResolutionState.NoMatch(pendingSpokenNames.firstOrNull().orEmpty())
        contactMatchMessage = contactTryAgainText
        ttsManager.speak(NepaliVoicePrompts.TRY_AGAIN)
    }

    suspend fun matchDeviceContacts(spokenNames: List<String>) {
        contactName = ""
        contactMatchMessage = null
        contactResolution = ContactResolutionState.Loading
        try {
            val contacts = DeviceContactsRepository.loadPreparedContacts(context)
            val matchStartedAtMs = SystemClock.elapsedRealtime()
            val result = withContext(Dispatchers.Default) {
                ContactMatcher.matchPrepared(
                    spokenNames = spokenNames,
                    contacts = contacts,
                )
            }
            if (BuildConfig.DEBUG) {
                val candidateCount = when (result) {
                    ContactMatchResult.NoMatch -> 0
                    is ContactMatchResult.Unique -> 1
                    is ContactMatchResult.Multiple -> result.totalCount
                }
                Log.d(
                    TAG,
                    "contact_matching_ms=${SystemClock.elapsedRealtime() - matchStartedAtMs} candidates=$candidateCount",
                )
            }
            when (result) {
                ContactMatchResult.NoMatch -> showNoContactMatch(spokenNames.firstOrNull().orEmpty())
                is ContactMatchResult.Unique -> showContactConfirmation(result.contact)
                is ContactMatchResult.Multiple -> {
                    contactResolution = ContactResolutionState.Choosing(
                        contacts = result.contacts,
                        totalCount = result.totalCount,
                    )
                    ttsManager.speak(NepaliVoicePrompts.CHOOSE_CONTACT)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            Log.w(TAG, "Contacts permission was revoked while matching", e)
            useExistingNameBehavior(spokenNames, contactPermissionDeniedText)
        } catch (e: Exception) {
            Log.e(TAG, "Could not match the spoken name against device contacts", e)
            contactName = ""
            contactResolution = ContactResolutionState.Failed(contactMatchErrorText)
            contactMatchMessage = contactMatchErrorText
        }
    }

    fun beginContactMatching(spokenNames: List<String>) {
        pendingSpokenNames = spokenNames
        contactName = ""
        contactMatchMessage = null
        contactResolution = ContactResolutionState.Loading
        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS,
        ) == PackageManager.PERMISSION_GRANTED
        when {
            hasPermission -> coroutineScope.launch { matchDeviceContacts(spokenNames) }
            !contactsPermissionAttempted -> showingContactsPermissionRationale = true
            else -> useExistingNameBehavior(spokenNames, contactPermissionDeniedText)
        }
    }

    fun handleSpeechAlternatives(alternatives: List<String>) {
        val currentResolution = contactResolution
        if (currentResolution is ContactResolutionState.Confirming) {
            if (!confirmationListening) return
            confirmationListening = false
            when (ConfirmationResponseParser.parse(alternatives)) {
                ConfirmationResponse.YES -> voiceYesBlinking = true
                ConfirmationResponse.NO -> cancelContactConfirmationByVoice()
                ConfirmationResponse.UNCLEAR -> handleUnclearConfirmation()
            }
            return
        }

        if (currentResolution is ContactResolutionState.Choosing) {
            val selectedContact = ContactMatcher.selectFromSpeech(
                alternatives = alternatives.flatMap { alternative ->
                    listOf(alternative, VoiceGoalParser.extractContactName(alternative))
                }.distinct(),
                choices = currentResolution.contacts,
            )
            if (selectedContact != null) {
                acceptContact(selectedContact)
            } else {
                contactResolution = currentResolution.copy(feedback = contactChoiceFeedbackText)
                ttsManager.speak(NepaliVoicePrompts.choiceFeedback())
            }
            return
        }

        val spokenNames = alternatives
            .map(VoiceGoalParser::extractContactName)
            .filter(String::isNotBlank)
            .distinct()
        if (spokenNames.isEmpty()) {
            showNoContactMatch(alternatives.firstOrNull().orEmpty())
        } else {
            beginContactMatching(spokenNames)
        }
    }

    val contactsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        markContactsPermissionAttempted()
        if (granted) {
            coroutineScope.launch { matchDeviceContacts(pendingSpokenNames) }
        } else {
            useExistingNameBehavior(pendingSpokenNames, contactPermissionDeniedText)
        }
    }

    val contactPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickContact(),
    ) { contactUri ->
        if (contactUri != null) {
            coroutineScope.launch {
                try {
                    val selectedContact = DeviceContactsRepository.loadPickedContact(context, contactUri)
                    if (selectedContact == null) {
                        contactName = ""
                        contactResolution = ContactResolutionState.Failed(contactPickerErrorText)
                        contactMatchMessage = contactPickerErrorText
                    } else {
                        showContactConfirmation(selectedContact)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SecurityException) {
                    Log.w(TAG, "Contact picker result could not be read", e)
                    contactName = ""
                    contactResolution = ContactResolutionState.Failed(contactPickerErrorText)
                    contactMatchMessage = contactPickerErrorText
                } catch (e: RuntimeException) {
                    Log.e(TAG, "Could not load the selected contact", e)
                    contactName = ""
                    contactResolution = ContactResolutionState.Failed(contactPickerErrorText)
                    contactMatchMessage = contactPickerErrorText
                }
            }
        }
    }

    val microphonePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        microphoneGranted = granted
        val shouldStartConfirmation = pendingConfirmationPermissionRequest
        pendingConfirmationPermissionRequest = false
        val shouldStartVoice = pendingVoicePermissionRequest
        pendingVoicePermissionRequest = false
        when {
            shouldStartConfirmation && granted -> startContactConfirmationListening()
            shouldStartConfirmation -> {
                confirmationListening = false
                contactMatchMessage = contactConfirmationUnavailableText
            }
            granted && shouldStartVoice -> {
                voicePermissionError = null
                speechRecognitionManager.startListening(
                    if (contactResolution is ContactResolutionState.Choosing) {
                        contactChoicePrompt
                    } else {
                        voicePrompt
                    },
                    micTapAtMs = voiceTapAtMs,
                )
            }
            !granted && shouldStartVoice -> voicePermissionError = microphonePermissionDeniedText
        }
    }

    LaunchedEffect(pendingConfirmationAudioStart) {
        if (!pendingConfirmationAudioStart) return@LaunchedEffect
        pendingConfirmationAudioStart = false
        if (contactResolution !is ContactResolutionState.Confirming) return@LaunchedEffect
        if (microphoneGranted) {
            startContactConfirmationListening()
        } else {
            pendingConfirmationPermissionRequest = true
            microphonePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    LaunchedEffect(voiceYesBlinking) {
        if (!voiceYesBlinking) return@LaunchedEffect
        delay(650.milliseconds)
        val confirmedContact = (contactResolution as? ContactResolutionState.Confirming)?.contact
        if (confirmedContact != null) {
            acceptContact(confirmedContact)
            if (isServiceConnected) {
                GuideOrchestrator.startWhatsAppVideoCall(
                    context = context,
                    contactName = confirmedContact.displayName,
                    goToHome = true,
                )
            } else {
                contactMatchMessage = homeStatusNeededBody
                ttsManager.speak(NepaliVoicePrompts.ACCESSIBILITY_REQUIRED)
            }
        }
        voiceYesBlinking = false
    }

    LaunchedEffect(speechRecognitionState.alternatives) {
        val alternatives = speechRecognitionState.alternatives
        if (alternatives.isNotEmpty()) {
            handleSpeechAlternatives(alternatives)
        }
    }

    LaunchedEffect(speechRecognitionState.error, confirmationListening) {
        val error = speechRecognitionState.error
        if (!confirmationListening || error == null) return@LaunchedEffect
        confirmationListening = false
        if (error == SpeechRecognitionError.NO_MATCH) {
            handleUnclearConfirmation()
        } else {
            contactMatchMessage = contactConfirmationUnavailableText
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
        speechRecognitionState.isListening -> stringResource(
            if (contactResolution is ContactResolutionState.Confirming) {
                R.string.contact_confirmation_listening
            } else {
                R.string.guide_listening
            },
        )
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
            familyRelations = rememberedFamilyRelations,
            onEditFamilyRelation = { entry: RememberedFamilyRelation, relation, newName ->
                familyRelationStorage.update(entry, relation, newName)
                rememberedFamilyRelations = familyRelationStorage.all()
            },
            onForgetFamilyRelation = { entry: RememberedFamilyRelation ->
                familyRelationStorage.forget(entry.relation, entry.contactName)
                rememberedFamilyRelations = familyRelationStorage.all()
            },
            isVoiceServiceRunning = isVoiceServiceRunning,
            onToggleVoiceService = {
                if (isVoiceServiceRunning) {
                    context.startService(SathiVoiceService.createStopIntent(context))
                } else if (microphoneGranted && permissionStatus.overlayGranted) {
                    ContextCompat.startForegroundService(
                        context,
                        SathiVoiceService.createStartIntent(context, SathiVoiceService.REASON_USER_APP),
                    )
                }
            },
            onBack = { showingSettings = false },
            onOpenAccessibility = { MiuiPermissionHelper.openAccessibilitySettings(context) },
            onOpenOverlay = { MiuiPermissionHelper.openOverlaySettings(context) },
            onRequestMicrophone = {
                pendingVoicePermissionRequest = false
                microphonePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            },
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
            contactResolution = contactResolution,
            recentContacts = recentContacts,
            contactMatchMessage = contactMatchMessage,
            isConfirmingYes = voiceYesBlinking,
            onContactNameChange = {
                contactName = it
                contactResolution = ContactResolutionState.Idle
                contactMatchMessage = null
            },
            onVoiceInput = {
                if (speechRecognitionState.isListening) {
                    speechRecognitionManager.stopListening()
                } else {
                    voiceTapAtMs = SystemClock.elapsedRealtime()
                    if (microphoneGranted) {
                        voicePermissionError = null
                        speechRecognitionManager.startListening(
                            if (contactResolution is ContactResolutionState.Choosing) {
                                contactChoicePrompt
                            } else {
                                voicePrompt
                            },
                            micTapAtMs = voiceTapAtMs,
                        )
                    } else {
                        pendingVoicePermissionRequest = true
                        microphonePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
            },
            onSelectRecentContact = ::showContactConfirmation,
            onChooseFromContacts = {
                try {
                    contactPickerLauncher.launch(null)
                } catch (e: ActivityNotFoundException) {
                    Log.w(TAG, "No system contact picker is available", e)
                    contactName = ""
                    contactResolution = ContactResolutionState.Failed(contactPickerUnavailableText)
                    contactMatchMessage = contactPickerUnavailableText
                }
            },
            onConfirmContact = {
                (contactResolution as? ContactResolutionState.Confirming)
                    ?.contact
                    ?.let(::acceptContact)
            },
            onChooseContact = ::acceptContact,
            onRejectContact = ::requestNameAgain,
            onStartGuidedCall = {
                GuideOrchestrator.startWhatsAppVideoCall(
                    context = context,
                    contactName = contactName,
                    goToHome = true,
                )
            },
            onStartYouTubeBhajan = {
                GuideOrchestrator.startYouTubeSearchPlay(
                    context = context,
                    query = "bhajan",
                )
            },
            onRepeatInstruction = { GuideOrchestrator.repeatCurrentInstruction() },
            onStopGuidance = { GuideOrchestrator.stopGuidance() },
            onOpenSettings = { showingSettings = true },
        )
    }

    if (showingContactsPermissionRationale && !showingSettings) {
        AlertDialog(
            onDismissRequest = {
                showingContactsPermissionRationale = false
                markContactsPermissionAttempted()
                useExistingNameBehavior(pendingSpokenNames, contactPermissionDeniedText)
            },
            title = { Text(stringResource(R.string.contacts_permission_title)) },
            text = { Text(stringResource(R.string.contacts_permission_reason)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showingContactsPermissionRationale = false
                        markContactsPermissionAttempted()
                        contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
                    },
                ) {
                    Text(stringResource(R.string.contacts_permission_allow))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showingContactsPermissionRationale = false
                        markContactsPermissionAttempted()
                        useExistingNameBehavior(pendingSpokenNames, contactPermissionDeniedText)
                    },
                ) {
                    Text(stringResource(R.string.contacts_permission_not_now))
                }
            },
        )
    }
}
