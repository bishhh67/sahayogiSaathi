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
import com.example.sahayogi_sathi.speech.VoiceGoalParser
import kotlinx.coroutines.CancellationException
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
    private val correctionResolver: SpeechCorrectionResolver =
        SpeechCorrectionResolver(LlmRecoveryClient()),
    private val onPromptChanged: (String?) -> Unit = {},
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val relationWorkflow = FamilyRelationWorkflow(SharedPreferencesFamilyRelationStorage(appContext))
    private var pendingIntent: ParsedVoiceIntent? = null
    private var pendingRelationNameCapture: FamilyRelation? = null
    private var pendingRelationChoice: FamilyRelationResolution? = null
    private var pendingRelationConfirmation: FamilyRelationResolution.Confirm? = null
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

        if (state == AlwaysOnVoiceState.COMMAND_CAPTURE &&
            (pendingRelationNameCapture != null || pendingRelationChoice != null)
        ) {
            onPromptChanged(null)
        }
        when (state) {
            AlwaysOnVoiceState.IDLE_LISTENING -> handleIdleTranscript(alternatives)
            AlwaysOnVoiceState.COMMAND_CAPTURE -> handleCommandCapture(alternatives)
            AlwaysOnVoiceState.CONFIRMING -> handleConfirming(alternatives)
            AlwaysOnVoiceState.CHECKING -> Unit
            AlwaysOnVoiceState.GUIDING -> handleGuiding(alternatives)
            AlwaysOnVoiceState.PAUSED -> Unit
        }
    }

    fun onCaptureTimeout() {
        val hadPending = pendingIntent != null || pendingRelationNameCapture != null || pendingRelationChoice != null
        pendingIntent = null
        pendingRelationNameCapture = null
        pendingRelationChoice = null
        pendingRelationConfirmation = null
        confirmRetryUsed = false
        llmJob?.cancel()
        onPromptChanged(null)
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
                if (quickLocal.type == VoiceIntentType.WHATSAPP_CALL) {
                    resolveCommand(alternatives)
                } else {
                    presentIntentForConfirmation(quickLocal)
                }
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
        val phrase = NepaliIntentParser.classifyAlternatives(alternatives)
        if (phrase == NepaliPhraseType.STOP || phrase == NepaliPhraseType.NEGATIVE) {
            pendingIntent = null
            pendingRelationNameCapture = null
            pendingRelationChoice = null
            pendingRelationConfirmation = null
            onPromptChanged(null)
            speakPrompt(nepali = "ठीक छ।")
            onStateTransition(AlwaysOnVoiceState.IDLE_LISTENING)
            return
        }

        pendingRelationNameCapture?.let { relation ->
            pendingRelationNameCapture = null
            resolveRelationName(relation, alternatives)
            return
        }
        pendingRelationChoice?.let { choice ->
            resolveRelationChoice(choice, alternatives)
            return
        }
        resolveCommand(alternatives)
    }

    private fun resolveCommand(alternatives: List<String>) {
        val primary = alternatives.first()
        val localMatch = alternatives
            .map(NepaliIntentParser::parseIntent)
            .firstOrNull { it.type != VoiceIntentType.UNKNOWN }

        if (localMatch?.type == VoiceIntentType.YOUTUBE_SEARCH_PLAY) {
            presentIntentForConfirmation(localMatch)
            return
        }
        if (localMatch?.type == VoiceIntentType.WHATSAPP_CALL &&
            localMatch.relation != null && localMatch.targetContact.isNullOrBlank() &&
            extractNameGuesses(alternatives, localMatch).isEmpty()
        ) {
            showRelationResolution(relationWorkflow.begin(localMatch.relation))
            return
        }

        val dummyUnknown = ParsedVoiceIntent(type = VoiceIntentType.UNKNOWN, rawTranscript = primary)
        val shouldTryCorrection = localMatch?.type == VoiceIntentType.WHATSAPP_CALL ||
            alternatives.any { NepaliIntentParser.shouldUseLlmFallback(it, dummyUnknown) }
        if (!shouldTryCorrection) {
            Log.d(TAG, "Skipping LLM for short/control utterance: '$primary'")
            speakPrompt(
                nepali = "मैले बुझिन, फेरि भन्नुहोस्।",
            )
            onStateTransition(AlwaysOnVoiceState.COMMAND_CAPTURE)
            return
        }

        llmJob?.cancel()
        llmJob = scope.launch {
            onStateTransition(AlwaysOnVoiceState.CHECKING)
            val originalNameGuesses = extractNameGuesses(alternatives, localMatch)
            val localContactMatch = if (localMatch?.type == VoiceIntentType.WHATSAPP_CALL) {
                matchDeviceContacts(originalNameGuesses)
            } else {
                null
            }
            if (localContactMatch is ContactMatchResult.Unique) {
                presentIntentForConfirmation(
                    localMatch!!.copy(targetContact = localContactMatch.contact.displayName),
                )
                return@launch
            }

            val correction = try {
                correctionResolver.resolve(alternatives)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Speech correction failed (${e.javaClass.simpleName}): ${e.message}")
                null
            }
            if (correction == null) {
                when {
                    localMatch?.type == VoiceIntentType.WHATSAPP_CALL &&
                        localContactMatch is ContactMatchResult.Multiple -> {
                        if (localMatch.relation != null) {
                            showRelationResolution(
                                FamilyRelationResolution.ChooseContacts(
                                    localMatch.relation,
                                    localContactMatch.contacts,
                                    localContactMatch.totalCount,
                                ),
                            )
                        } else {
                            askForFullContactName()
                        }
                    }
                    localMatch?.type == VoiceIntentType.WHATSAPP_CALL &&
                        localMatch.relation != null ->
                        showRelationResolution(FamilyRelationResolution.AskForName(localMatch.relation))
                    localMatch?.type == VoiceIntentType.WHATSAPP_CALL &&
                        localMatch.targetContact.isNullOrBlank() -> askForContactName()
                    localMatch?.relation != null ->
                        showRelationResolution(FamilyRelationResolution.AskForName(localMatch.relation))
                    localMatch != null -> presentIntentForConfirmation(localMatch)
                    else -> {
                        speakPrompt(
                            nepali = "मैले बुझिन, फेरि भन्नुहोस्।",
                        )
                        onStateTransition(AlwaysOnVoiceState.COMMAND_CAPTURE)
                    }
                }
                return@launch
            }

            val relation = correction.relation ?: localMatch?.relation
            when {
                correction.intent == CorrectedSpeechIntent.CALL &&
                    correction.confidence >= MIN_CALL_CONFIDENCE -> {
                    val candidates = (correction.correctedNameGuesses + originalNameGuesses)
                        .map(EnglishSearchNormalizer::toEnglishContact)
                        .filter(String::isNotBlank)
                        .distinct()
                    if (candidates.isEmpty() && relation != null) {
                        showRelationResolution(relationWorkflow.begin(relation))
                        return@launch
                    }
                    val contactMatch = matchDeviceContacts(candidates)
                    when (contactMatch) {
                        is ContactMatchResult.Unique -> presentIntentForConfirmation(
                            ParsedVoiceIntent(
                                type = VoiceIntentType.WHATSAPP_CALL,
                                targetContact = contactMatch.contact.displayName,
                                confidence = correction.confidence,
                                source = "llm-correction",
                                rawTranscript = primary,
                                relation = relation,
                            ),
                        )
                        is ContactMatchResult.Multiple -> {
                            if (relation != null) {
                                showRelationResolution(
                                    FamilyRelationResolution.ChooseContacts(
                                        relation,
                                        contactMatch.contacts,
                                        contactMatch.totalCount,
                                    ),
                                )
                            } else {
                                askForFullContactName()
                            }
                        }
                        ContactMatchResult.NoMatch,
                        null,
                        -> {
                            if (relation != null) {
                                showRelationResolution(FamilyRelationResolution.AskForName(relation))
                                return@launch
                            }
                            val guessedName = candidates.firstOrNull()
                                ?: localMatch?.targetContact.orEmpty()
                            if (guessedName.isBlank()) {
                                speakPrompt(nepali = "कृपया सम्पर्कको नाम भन्नुहोस्।")
                                onStateTransition(AlwaysOnVoiceState.COMMAND_CAPTURE)
                            } else {
                                presentIntentForConfirmation(
                                    ParsedVoiceIntent(
                                        type = VoiceIntentType.WHATSAPP_CALL,
                                        targetContact = guessedName,
                                        confidence = correction.confidence,
                                        source = "llm-correction",
                                        rawTranscript = primary,
                                    ),
                                )
                            }
                        }
                    }
                }
                localMatch?.type == VoiceIntentType.WHATSAPP_CALL &&
                    localContactMatch is ContactMatchResult.Multiple -> {
                    if (localMatch.relation != null) {
                        showRelationResolution(
                            FamilyRelationResolution.ChooseContacts(
                                localMatch.relation,
                                localContactMatch.contacts,
                                localContactMatch.totalCount,
                            ),
                        )
                    } else {
                        askForFullContactName()
                    }
                }
                localMatch?.type == VoiceIntentType.WHATSAPP_CALL &&
                    localMatch.relation != null ->
                    showRelationResolution(FamilyRelationResolution.AskForName(localMatch.relation))
                localMatch?.type == VoiceIntentType.WHATSAPP_CALL &&
                    localMatch.targetContact.isNullOrBlank() -> askForContactName()
                localMatch?.relation != null ->
                    showRelationResolution(FamilyRelationResolution.AskForName(localMatch.relation))
                localMatch != null -> presentIntentForConfirmation(localMatch)
                else -> {
                    speakPrompt(nepali = "मैले बुझिन, फेरि भन्नुहोस्।")
                    onStateTransition(AlwaysOnVoiceState.COMMAND_CAPTURE)
                }
            }
        }
    }

    private fun extractNameGuesses(
        alternatives: List<String>,
        localMatch: ParsedVoiceIntent?,
    ): List<String> = (alternatives.mapNotNull { alternative ->
        NepaliIntentParser.parseIntent(alternative).targetContact
            ?.takeIf(String::isNotBlank)
            ?: VoiceGoalParser.extractContactName(alternative).takeIf(String::isNotBlank)
    } + listOfNotNull(localMatch?.targetContact?.takeIf(String::isNotBlank)))
        .map(EnglishSearchNormalizer::toEnglishContact)
        .filter(String::isNotBlank)
        .distinct()

    private suspend fun matchDeviceContacts(names: List<String>): ContactMatchResult? {
        if (names.isEmpty() ||
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.READ_CONTACTS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }

        return try {
            withContext(Dispatchers.IO) {
                ContactMatcher.match(names, DeviceContactsRepository.loadContacts(appContext))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "On-device contact matching failed (${e.javaClass.simpleName})")
            null
        }
    }

    private fun askForFullContactName() {
        speakPrompt(nepali = "धेरै मिल्दोजुल्दो नाम भेटिए। कृपया पूरा नाम भन्नुहोस्।")
        onStateTransition(AlwaysOnVoiceState.COMMAND_CAPTURE)
    }

    private fun askForContactName() {
        speakPrompt(nepali = "कृपया सम्पर्कको नाम भन्नुहोस्।")
        onStateTransition(AlwaysOnVoiceState.COMMAND_CAPTURE)
    }

    private fun resolveRelationName(relation: FamilyRelation, alternatives: List<String>) {
        scope.launch {
            val hasContactsPermission = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.READ_CONTACTS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasContactsPermission) {
                pendingRelationNameCapture = null
                speakRelationPrompt(
                    "पहिले Sahayogi Sathi मा सम्पर्क अनुमति दिनुहोस्, त्यसपछि फेरि भन्नुहोस्।",
                    "Please open Sahayogi Sathi and allow Contacts permission, then try again.",
                    isCurrent = { true },
                    resumeState = AlwaysOnVoiceState.IDLE_LISTENING,
                )
                return@launch
            }
            val guesses = extractNameGuesses(alternatives, null) + alternatives
            val match = matchDeviceContacts(guesses.distinct())
            val resolution = when (match) {
                is ContactMatchResult.Unique -> FamilyRelationResolution.Confirm(
                    relation,
                    match.contact.displayName,
                    remembered = false,
                )
                is ContactMatchResult.Multiple -> FamilyRelationResolution.ChooseContacts(
                    relation,
                    match.contacts,
                    match.totalCount,
                )
                ContactMatchResult.NoMatch, null -> FamilyRelationResolution.NoContact(
                    relation,
                    alternatives.firstOrNull().orEmpty(),
                )
            }
            showRelationResolution(resolution)
        }
    }

    private fun resolveRelationChoice(
        choice: FamilyRelationResolution,
        alternatives: List<String>,
    ) {
        val selected = when (choice) {
            is FamilyRelationResolution.ChooseRemembered ->
                relationWorkflow.chooseRemembered(choice, alternatives)
            is FamilyRelationResolution.ChooseContacts ->
                relationWorkflow.chooseContact(choice, alternatives)
            else -> null
        }
        if (selected == null) {
            showRelationResolution(choice)
        } else {
            showRelationResolution(selected)
        }
    }

    private fun showRelationResolution(resolution: FamilyRelationResolution) {
        when (resolution) {
            is FamilyRelationResolution.AskForName -> askRelationName(resolution.relation)
            is FamilyRelationResolution.Confirm -> {
                pendingRelationNameCapture = null
                pendingRelationChoice = null
                pendingRelationConfirmation = resolution
                presentIntentForConfirmation(
                    ParsedVoiceIntent(
                        type = VoiceIntentType.WHATSAPP_CALL,
                        targetContact = resolution.contactName,
                        confidence = 1f,
                        source = "family-relation",
                        relation = resolution.relation,
                    ),
                )
            }
            is FamilyRelationResolution.ChooseRemembered -> {
                pendingRelationNameCapture = null
                pendingRelationChoice = resolution
                onStateTransition(AlwaysOnVoiceState.COMMAND_CAPTURE)
                val names = resolution.names.take(3)
                val nepali = "यीमध्ये कसलाई कल गर्नुहुन्छ? " +
                    names.mapIndexed { index, name -> "${index + 1}. $name" }.joinToString(", ") +
                    " भन्नुहोस्।"
                val english = "Which ${resolution.relation.englishLabel} would you like to call? " +
                    names.mapIndexed { index, name -> "${index + 1}. $name" }.joinToString(", ") +
                    ". Say the name or first, second, or third."
                speakRelationPrompt(nepali, english) { pendingRelationChoice == resolution }
            }
            is FamilyRelationResolution.ChooseContacts -> {
                pendingRelationNameCapture = null
                pendingRelationChoice = resolution
                onStateTransition(AlwaysOnVoiceState.COMMAND_CAPTURE)
                val names = resolution.contacts.take(3).map { it.displayName }
                val nepali = "यी मिल्दोजुल्दा नाममध्ये कसलाई कल गर्नुहुन्छ? " +
                    names.mapIndexed { index, name -> "${index + 1}. $name" }.joinToString(", ") +
                    " भन्नुहोस्।"
                val english = "Which contact should I use? " +
                    names.mapIndexed { index, name -> "${index + 1}. $name" }.joinToString(", ") +
                    ". Say the name or first, second, or third."
                speakRelationPrompt(nepali, english) { pendingRelationChoice == resolution }
            }
            is FamilyRelationResolution.NoContact -> askRelationName(resolution.relation, retry = true)
        }
    }

    private fun askRelationName(
        relation: FamilyRelation,
        retry: Boolean = false,
        correction: Boolean = false,
    ) {
        pendingRelationNameCapture = relation
        pendingRelationChoice = null
        onStateTransition(AlwaysOnVoiceState.COMMAND_CAPTURE)
        val nepaliPrefix = when {
            correction -> "ठीक छ, त्यो सम्बन्ध हटाएँ। सही नाम भन्नुहोस्। "
            retry -> "सम्पर्क भेटिएन। फेरि भन्नुहोस्। "
            else -> ""
        }
        val englishPrefix = when {
            correction -> "Okay, I removed that relation. Please say the correct name. "
            retry -> "I couldn't match that with a contact. Please try again. "
            else -> ""
        }
        val question = when (relation) {
            FamilyRelation.SON -> "छोराको"
            FamilyRelation.DAUGHTER -> "छोरीको"
            FamilyRelation.GRANDSON -> "नातिको"
            FamilyRelation.GRANDDAUGHTER -> "नातिनीको"
            FamilyRelation.DAUGHTER_IN_LAW -> "बुहारीको"
            FamilyRelation.OLDER_BROTHER -> "दाइको"
            FamilyRelation.BROTHER -> "भाइको"
            FamilyRelation.OLDER_SISTER -> "दिदीको"
            FamilyRelation.YOUNGER_SISTER -> "बहिनीको"
            FamilyRelation.MOTHER -> "आमाको"
            FamilyRelation.FATHER -> "बुबाको"
            FamilyRelation.HUSBAND -> "श्रीमान्को"
            FamilyRelation.WIFE -> "श्रीमतीको"
        }
        speakRelationPrompt(
            "${nepaliPrefix}हजुरको $question नाम के हो?",
            "${englishPrefix}What is your ${relation.englishLabel}'s name?",
        ) { pendingRelationNameCapture == relation }
    }

    private fun speakRelationPrompt(
        nepaliPrompt: String,
        englishPrompt: String,
        resumeState: AlwaysOnVoiceState? = null,
        isCurrent: () -> Boolean,
    ) {
        val targetState = resumeState ?: if (pendingIntent?.relation != null) {
            AlwaysOnVoiceState.CONFIRMING
        } else {
            AlwaysOnVoiceState.COMMAND_CAPTURE
        }
        onStateTransition(AlwaysOnVoiceState.CHECKING)
        ttsManager.whenInitialized { hasNepaliVoice, canSpeak ->
            if (!isCurrent()) return@whenInitialized
            val spokenPrompt = if (hasNepaliVoice) nepaliPrompt else englishPrompt
            val visiblePrompt = if (hasNepaliVoice) {
                nepaliPrompt
            } else {
                "No Nepali voice is installed. Install it in Android Settings > Text-to-speech output > Install voice data. $englishPrompt"
            }
            onPromptChanged(visiblePrompt)
            if (!canSpeak) {
                onStateTransition(targetState)
                return@whenInitialized
            }
            ttsManager.speak(spokenPrompt, onDone = {
                onPromptChanged(null)
                onStateTransition(targetState)
            })
        }
    }

    private fun handleConfirming(alternatives: List<String>) {
        val intent = pendingIntent ?: run {
            onStateTransition(AlwaysOnVoiceState.IDLE_LISTENING)
            return
        }

        when (NepaliIntentParser.classifyAlternatives(alternatives)) {
            NepaliPhraseType.AFFIRMATIVE -> {
                pendingIntent = null
                confirmRetryUsed = false
                Log.i(TAG, "Voice confirmation accepted for intent=${intent.type}")
                launchConfirmedIntent(intent)
                return
            }

            NepaliPhraseType.NEGATIVE,
            NepaliPhraseType.STOP,
            -> {
                rejectPendingIntent(
                    relationCorrection = NepaliIntentParser.isRelationCorrectionPhrase(alternatives),
                )
                return
            }

            NepaliPhraseType.REPEAT_HELP -> {
                presentIntentForConfirmation(intent)
                return
            }

            else -> Unit
        }

        llmJob?.cancel()
        llmJob = scope.launch {
            onStateTransition(AlwaysOnVoiceState.CHECKING)
            val correction = try {
                correctionResolver.resolve(alternatives)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Confirmation correction failed (${e.javaClass.simpleName}): ${e.message}")
                null
            }
            when {
                correction?.intent == CorrectedSpeechIntent.NO ||
                    correction?.intent == CorrectedSpeechIntent.CANCEL -> rejectPendingIntent()
                correction?.intent == CorrectedSpeechIntent.YES &&
                    correction.confidence >= MIN_YES_CONFIDENCE -> {
                    pendingIntent = null
                    confirmRetryUsed = false
                    launchConfirmedIntent(intent)
                }
                else -> handleUnclearConfirmation()
            }
        }
    }

    private fun handleUnclearConfirmation() {
        if (!confirmRetryUsed) {
            confirmRetryUsed = true
            val relation = pendingRelationConfirmation
            if (relation != null) {
                val intent = pendingIntent
                val prompt = "${relation.contactName} हजुरको ${relation.relation.nepaliLabel} हो, कल गरौँ?"
                val english = "Is ${relation.contactName} your ${relation.relation.englishLabel}? Say yes or no."
                speakRelationPrompt(prompt, english) { pendingIntent == intent }
            } else {
                speakPrompt(nepali = "हो कि होइन भन्नुहोस्।")
            }
            onStateTransition(AlwaysOnVoiceState.CONFIRMING)
        } else {
            pendingIntent = null
            pendingRelationConfirmation = null
            confirmRetryUsed = false
            onPromptChanged(null)
            speakPrompt(nepali = "ठीक छ, पछि फेरि बाबु भन्नुहोस्।")
            onStateTransition(AlwaysOnVoiceState.IDLE_LISTENING)
        }
    }

    private fun rejectPendingIntent(relationCorrection: Boolean = false) {
        val relationConfirmation = pendingRelationConfirmation
        pendingIntent = null
        pendingRelationConfirmation = null
        confirmRetryUsed = false
        onPromptChanged(null)
        if (relationCorrection && relationConfirmation != null) {
            relationWorkflow.forget(relationConfirmation)
            askRelationName(relationConfirmation.relation, correction = true)
            return
        }
        speakPrompt(nepali = "हुन्छ, मैले रोकें।")
        onStateTransition(AlwaysOnVoiceState.IDLE_LISTENING)
    }

    private fun presentIntentForConfirmation(intent: ParsedVoiceIntent) {
        pendingIntent = intent
        confirmRetryUsed = false
        val relation = intent.relation
        val contact = intent.targetContact.orEmpty().trim()
        pendingRelationConfirmation = if (relation == null || contact.isBlank()) {
            null
        } else {
            pendingRelationConfirmation?.takeIf {
                it.relation == relation && it.contactName.equals(contact, ignoreCase = true)
            } ?: FamilyRelationResolution.Confirm(relation, contact, remembered = false)
        }
        onStateTransition(AlwaysOnVoiceState.CONFIRMING)

        val prompt = when (intent.type) {
            VoiceIntentType.WHATSAPP_CALL -> {
                val contact = intent.targetContact.orEmpty().trim()
                if (contact.isBlank()) {
                    askForContactName()
                    return
                }
                if (relation != null) {
                    "$contact हजुरको ${relation.nepaliLabel} हो, कल गरौँ?"
                } else {
                    "व्हाट्सएपमा $contact लाई कल गर्ने हो?"
                }
            }

            VoiceIntentType.YOUTUBE_SEARCH_PLAY -> {
                val query = intent.query.orEmpty().ifBlank { "bhajan" }
                "युट्युबमा $query लगाउने हो?"
            }

            VoiceIntentType.UNKNOWN -> return
        }
        Log.i(TAG, "Confirming intent=${intent.type} source=${intent.source}")
        if (relation != null && intent.type == VoiceIntentType.WHATSAPP_CALL) {
            val englishPrompt = "Is $contact your ${relation.englishLabel}? Would you like to call?"
            speakRelationPrompt(prompt, englishPrompt) {
                pendingIntent?.relation == relation &&
                    pendingIntent?.targetContact.equals(contact, ignoreCase = true)
            }
        } else {
            speakPrompt(prompt)
        }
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
        pendingRelationConfirmation?.let { relationWorkflow.confirm(it, accepted = true) }
        pendingRelationConfirmation = null
        onPromptChanged(null)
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
                    Log.i(TAG, "WhatsApp guidance start result=$started")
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
                    is ContactMatchResult.Multiple -> spokenName
                    ContactMatchResult.NoMatch -> spokenName
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Hands-free contact resolution failed (${e.javaClass.simpleName})")
            spokenName
        }
    }

    private fun speakPrompt(nepali: String) = ttsManager.speak(nepali)

    companion object {
        private const val TAG = "SathiVoiceParser"
        private const val MIN_CALL_CONFIDENCE = 0.65f
        private const val MIN_YES_CONFIDENCE = 0.8f
    }
}
