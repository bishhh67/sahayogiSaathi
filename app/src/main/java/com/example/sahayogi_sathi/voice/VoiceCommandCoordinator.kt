package com.example.sahayogi_sathi.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.sahayogi_sathi.contacts.ContactMatchResult
import com.example.sahayogi_sathi.contacts.ContactMatcher
import com.example.sahayogi_sathi.contacts.DeviceContactsRepository
import com.example.sahayogi_sathi.engine.GuideOrchestrator
import com.example.sahayogi_sathi.llm.LlmRecoveryClient
import com.example.sahayogi_sathi.speech.TtsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Coordinates the hands-free state machine between [AlwaysOnVoiceManager],
 * [NepaliIntentParser], Gemini fallback ([LlmRecoveryClient.parseVoiceIntent]),
 * and [GuideOrchestrator] for both WhatsApp calls and YouTube playback.
 *
 * Guarantees zero wasted API calls on wake words, ambient chatter, or confirmation phrases.
 */
class VoiceCommandCoordinator(
    context: Context,
    private val ttsManager: TtsManager,
    private val onStateTransition: (AlwaysOnVoiceState) -> Unit,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val llmClient = LlmRecoveryClient()
    private var pendingIntent: ParsedVoiceIntent? = null
    private var confirmRetryUsed = false
    private var llmJob: Job? = null
    private var guideObserverJob: Job? = null

    init {
        guideObserverJob = scope.launch {
            var wasRunning = false
            GuideOrchestrator.state.collect { guide ->
                if (guide.isRunning) {
                    wasRunning = true
                } else if (wasRunning) {
                    wasRunning = false
                    pendingIntent = null
                    confirmRetryUsed = false
                    onStateTransition(AlwaysOnVoiceState.IDLE_LISTENING)
                    Log.i(TAG, "Guided session ended; returning voice loop to IDLE_LISTENING")
                }
            }
        }
    }

    fun onTranscript(state: AlwaysOnVoiceState, alternatives: List<String>) {
        val primary = alternatives.firstOrNull().orEmpty()
        if (primary.isBlank()) return
        Log.d(TAG, "stt state=$state alts=$alternatives")

        when (state) {
            AlwaysOnVoiceState.IDLE_LISTENING -> handleIdleTranscript(alternatives)
            AlwaysOnVoiceState.COMMAND_CAPTURE -> handleCommandCapture(alternatives)
            AlwaysOnVoiceState.CONFIRMING -> handleConfirming(alternatives)
            AlwaysOnVoiceState.GUIDING -> handleGuiding(alternatives)
            AlwaysOnVoiceState.PAUSED -> Unit
        }
    }

    fun onCaptureTimeout() {
        val hadPending = pendingIntent != null
        pendingIntent = null
        confirmRetryUsed = false
        llmJob?.cancel()
        if (hadPending) {
            speakPrompt(
                nepali = "ठीक छ, पछि फेरि बाबु भन्नुहोस्।",
            )
        }
        onStateTransition(AlwaysOnVoiceState.IDLE_LISTENING)
    }

    fun shutdown() {
        llmJob?.cancel()
        guideObserverJob?.cancel()
        scope.cancel()
    }

    private fun handleIdleTranscript(alternatives: List<String>) {
        val primary = alternatives.first()
        val hasWakeWord = alternatives.any(NepaliIntentParser::containsWakeWord)
        val phraseType = alternatives
            .map { NepaliIntentParser.classifyPhrase(it, logResult = true) }
            .firstOrNull { it != NepaliPhraseType.NONE }
            ?: NepaliPhraseType.NONE

        if (!hasWakeWord) {
            // Do not trigger commands or call Gemini without wake word in IDLE state.
            // Phrase type was already logged above under SathiVoiceParser for verification.
            if (phraseType != NepaliPhraseType.NONE) {
                Log.d(TAG, "Idle phrase detected without wake word: $phraseType")
            }
            return
        }

        // Check if the user said wake word + full command in one breath.
        val stripped = NepaliIntentParser.stripWakeWord(primary)
        if (stripped.isNotBlank()) {
            val quickLocal = alternatives
                .map(NepaliIntentParser::parseIntent)
                .firstOrNull { it.type != VoiceIntentType.UNKNOWN }
            if (quickLocal != null) {
                Log.i(TAG, "Wake word + command captured in single utterance: ${quickLocal.type}")
                presentIntentForConfirmation(quickLocal)
                return
            }
            if (stripped.split(' ').size >= 2 &&
                NepaliIntentParser.classifyPhrase(stripped, logResult = false) == NepaliPhraseType.NONE
            ) {
                Log.i(TAG, "Wake word + unmatched phrase; routing to command resolver")
                resolveCommand(alternatives)
                return
            }
        }

        // Wake word only -> calm reply and wait for command.
        onStateTransition(AlwaysOnVoiceState.COMMAND_CAPTURE)
        speakPrompt(
            nepali = "हजुर, भन्नुहोस्।",
        )
    }

    private fun handleCommandCapture(alternatives: List<String>) {
        val phrase = alternatives
            .map { NepaliIntentParser.classifyPhrase(it, logResult = true) }
            .firstOrNull { it == NepaliPhraseType.STOP || it == NepaliPhraseType.NEGATIVE }
        if (phrase != null) {
            pendingIntent = null
            speakPrompt(
                nepali = "ठीक छ।",
            )
            onStateTransition(AlwaysOnVoiceState.IDLE_LISTENING)
            return
        }

        resolveCommand(alternatives)
    }

    private fun resolveCommand(alternatives: List<String>) {
        val primary = alternatives.first()
        val localMatch = alternatives
            .map(NepaliIntentParser::parseIntent)
            .firstOrNull { it.type != VoiceIntentType.UNKNOWN }

        if (localMatch != null) {
            presentIntentForConfirmation(localMatch)
            return
        }

        val dummyUnknown = ParsedVoiceIntent(type = VoiceIntentType.UNKNOWN, rawTranscript = primary)
        if (!NepaliIntentParser.shouldUseLlmFallback(primary, dummyUnknown)) {
            Log.d(TAG, "Skipping LLM for short/control utterance: '$primary'")
            speakPrompt(
                nepali = "मैले बुझिन, फेरि भन्नुहोस्।",
            )
            onStateTransition(AlwaysOnVoiceState.COMMAND_CAPTURE)
            return
        }

        llmJob?.cancel()
        llmJob = scope.launch {
            Log.i(TAG, "Local parser returned UNKNOWN; invoking Gemini intent fallback")
            val llmIntent = llmClient.parseVoiceIntent(primary)
            if (llmIntent != null && llmIntent.type != VoiceIntentType.UNKNOWN) {
                presentIntentForConfirmation(llmIntent)
            } else {
                speakPrompt(
                    nepali = "मैले बुझिन, फेरि भन्नुहोस्।",
                )
                onStateTransition(AlwaysOnVoiceState.COMMAND_CAPTURE)
            }
        }
    }

    private fun handleConfirming(alternatives: List<String>) {
        val intent = pendingIntent ?: run {
            onStateTransition(AlwaysOnVoiceState.IDLE_LISTENING)
            return
        }

        val phrase = alternatives
            .map { NepaliIntentParser.classifyPhrase(it, logResult = true) }
            .firstOrNull { it != NepaliPhraseType.NONE }
            ?: NepaliPhraseType.NONE

        when (phrase) {
            NepaliPhraseType.AFFIRMATIVE -> {
                pendingIntent = null
                confirmRetryUsed = false
                Log.i(TAG, "Voice confirmation accepted for intent=${intent.type}")
                launchConfirmedIntent(intent)
            }

            NepaliPhraseType.NEGATIVE,
            NepaliPhraseType.STOP,
            -> {
                pendingIntent = null
                confirmRetryUsed = false
                speakPrompt(
                    nepali = "हुन्छ, मैले रोकें।",
                )
                onStateTransition(AlwaysOnVoiceState.IDLE_LISTENING)
            }

            NepaliPhraseType.REPEAT_HELP -> {
                presentIntentForConfirmation(intent)
            }

            else -> {
                if (!confirmRetryUsed) {
                    confirmRetryUsed = true
                    speakPrompt(
                        nepali = "हो कि होइन भन्नुहोस्।",
                    )
                    onStateTransition(AlwaysOnVoiceState.CONFIRMING)
                } else {
                    pendingIntent = null
                    confirmRetryUsed = false
                    speakPrompt(
                        nepali = "ठीक छ, पछि फेरि बाबु भन्नुहोस्।",
                    )
                    onStateTransition(AlwaysOnVoiceState.IDLE_LISTENING)
                }
            }
        }
    }

    private fun presentIntentForConfirmation(intent: ParsedVoiceIntent) {
        pendingIntent = intent
        confirmRetryUsed = false
        onStateTransition(AlwaysOnVoiceState.CONFIRMING)

        val prompt = when (intent.type) {
            VoiceIntentType.WHATSAPP_CALL -> {
                val contact = intent.targetContact.orEmpty().ifBlank { "Kevin" }
                "व्हाट्सएपमा $contact लाई कल गर्ने हो?"
            }

            VoiceIntentType.YOUTUBE_SEARCH_PLAY -> {
                val query = intent.query.orEmpty().ifBlank { "bhajan" }
                "युट्युबमा $query लगाउने हो?"
            }

            VoiceIntentType.UNKNOWN -> return
        }
        Log.i(TAG, "Confirming intent=${intent.type} target=${intent.targetContact} query=${intent.query} src=${intent.source}")
        speakPrompt(prompt)
    }

    private fun handleGuiding(alternatives: List<String>) {
        val phrase = alternatives
            .map { NepaliIntentParser.classifyPhrase(it, logResult = true) }
            .firstOrNull {
                it == NepaliPhraseType.STOP ||
                    it == NepaliPhraseType.REPEAT_HELP ||
                    it == NepaliPhraseType.GO_BACK
            } ?: return

        when (phrase) {
            NepaliPhraseType.STOP -> {
                Log.i(TAG, "Voice STOP received during guidance")
                GuideOrchestrator.stopGuidance()
                speakPrompt(
                    nepali = "हुन्छ, मैले बन्द गरें।",
                )
                onStateTransition(AlwaysOnVoiceState.IDLE_LISTENING)
            }

            NepaliPhraseType.REPEAT_HELP -> {
                Log.i(TAG, "Voice REPEAT_HELP received during guidance")
                GuideOrchestrator.repeatCurrentInstruction()
            }

            NepaliPhraseType.GO_BACK -> {
                Log.i(TAG, "Voice GO_BACK received during guidance")
                val wentBack = GuideOrchestrator.performGlobalBack()
                if (!wentBack) {
                    speakPrompt(
                        nepali = "पछाडि बटन थिच्नुहोस्।",
                    )
                }
            }

            else -> Unit
        }
    }

    private fun launchConfirmedIntent(intent: ParsedVoiceIntent) {
        when (intent.type) {
            VoiceIntentType.WHATSAPP_CALL -> {
                val rawContact = intent.targetContact.orEmpty().ifBlank { "Kevin" }
                scope.launch {
                    val resolvedName = resolveContactNameHandsFree(rawContact)
                    val started = GuideOrchestrator.startWhatsAppVideoCall(
                        context = appContext,
                        contactName = resolvedName,
                        goToHome = true,
                    )
                    Log.i(TAG, "WhatsApp guidance start result=$started contact='$resolvedName'")
                    if (!started) {
                        speakPrompt("माफ गर्नुहोस्, निर्देशन सुरु गर्न सकिएन।")
                    }
                    onStateTransition(
                        if (started) AlwaysOnVoiceState.GUIDING else AlwaysOnVoiceState.IDLE_LISTENING,
                    )
                }
            }

            VoiceIntentType.YOUTUBE_SEARCH_PLAY -> {
                val query = intent.query.orEmpty().ifBlank { "bhajan" }
                val started = GuideOrchestrator.startYouTubeSearchPlay(
                    context = appContext,
                    query = query,
                )
                Log.i(TAG, "YouTube guidance start result=$started query='$query'")
                if (!started) {
                    speakPrompt("माफ गर्नुहोस्, निर्देशन सुरु गर्न सकिएन।")
                }
                onStateTransition(
                    if (started) AlwaysOnVoiceState.GUIDING else AlwaysOnVoiceState.IDLE_LISTENING,
                )
            }

            VoiceIntentType.UNKNOWN -> {
                onStateTransition(AlwaysOnVoiceState.IDLE_LISTENING)
            }
        }
    }

    private suspend fun resolveContactNameHandsFree(spokenName: String): String {
        val hasContacts = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.READ_CONTACTS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasContacts) return spokenName

        return try {
            withContext(Dispatchers.IO) {
                val contacts = DeviceContactsRepository.loadContacts(appContext)
                when (val result = ContactMatcher.match(listOf(spokenName), contacts)) {
                    is ContactMatchResult.Unique -> result.contact.displayName
                    is ContactMatchResult.Multiple -> result.contacts.firstOrNull()?.displayName ?: spokenName
                    ContactMatchResult.NoMatch -> spokenName
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Hands-free contact resolution failed; using '$spokenName': ${e.message}")
            spokenName
        }
    }

    private fun speakPrompt(nepali: String) = ttsManager.speak(nepali)

    companion object {
        private const val TAG = "SathiVoiceParser"
    }
}
