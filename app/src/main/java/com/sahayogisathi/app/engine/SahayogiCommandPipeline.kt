package com.sahayogisathi.app.engine

import com.sahayogisathi.app.core.AppLog
import com.sahayogisathi.app.core.NepaliPhrase
import com.sahayogisathi.app.core.NepaliPrompts
import com.sahayogisathi.app.data.PreferencesRepository
import com.sahayogisathi.app.di.ApplicationScope
import com.sahayogisathi.app.nlu.GeminiFallbackClient
import com.sahayogisathi.app.nlu.GeminiFallbackOutcome
import com.sahayogisathi.app.nlu.IntentParser
import com.sahayogisathi.app.nlu.IntentType
import com.sahayogisathi.app.nlu.RuleEngine
import com.sahayogisathi.app.safety.SafetyValidator
import com.sahayogisathi.app.safety.ValidationOutcome
import com.sahayogisathi.app.screen.ScreenProvider
import com.sahayogisathi.app.voice.OperatingMode
import com.sahayogisathi.app.voice.VoiceCommandManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Process-wide command pipeline connecting:
 * VoiceCommandManager → IntentParser (RuleEngine → optional GeminiFallbackClient)
 * → SafetyValidator → ActionExecutor.
 *
 * Works identically whether the user speaks from MainScreen, FloatingBubbleService,
 * or DebugCommandReceiver.
 */
@Singleton
class SahayogiCommandPipeline @Inject constructor(
    private val voiceManager: VoiceCommandManager,
    private val intentParser: IntentParser,
    private val ruleEngine: RuleEngine,
    private val geminiFallbackClient: GeminiFallbackClient,
    private val safetyValidator: SafetyValidator,
    private val screenProvider: ScreenProvider,
    private val preferencesRepository: PreferencesRepository,
    private val teachingOrchestrator: TeachingOrchestrator,
    private val actionExecutor: ActionExecutor,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val started = AtomicBoolean(false)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            voiceManager.recognizedUtterances.collect { utterance ->
                // If the orchestrator is awaiting a "हो"/"होइन" consent reply, let it consume the utterance!
                if (teachingOrchestrator.sessionState.value.isAwaitingConsent) {
                    AppLog.d(TAG, "Utterance reserved for active consent prompt")
                    return@collect
                }
                processUtterance(utterance.primary, utterance.alternatives)
            }
        }
    }

    suspend fun processUtterance(rawUtterance: String, alternatives: List<String> = emptyList()) {
        val currentScreen = if (screenProvider.isAccessibilityConnected.value) {
            screenProvider.getSnapshot(allowOcrFallback = false)
        } else {
            null
        }

        val prefs = runCatching {
            preferencesRepository.preferences.first()
        }.getOrNull()
        val cloudAllowed = prefs?.cloudFallbackEnabled == true
        val userDoItYourself = ruleEngine.hasDoItYourselfIntent(rawUtterance)
        val autoExecute = (prefs?.operatingMode == OperatingMode.DO) || userDoItYourself

        var cloudBlockedWarning: NepaliPhrase? = null
        var cloudQuotaExhausted = false

        val parsed = intentParser.parse(
            rawUtterance = rawUtterance,
            alternatives = alternatives,
            cloudFallback = if (cloudAllowed) {
                { text ->
                    when (
                        val res = geminiFallbackClient.classify(
                            utterance = text,
                            currentScreen = currentScreen,
                            configuredProxyUrl = prefs.aiProxyUrl,
                            userGeminiApiKey = prefs.geminiApiKey,
                        )
                    ) {
                        is GeminiFallbackOutcome.Success -> res.parsed.copy(doItYourself = userDoItYourself)
                        is GeminiFallbackOutcome.BlockedSensitive -> {
                            cloudBlockedWarning = res.warning
                            null
                        }
                        GeminiFallbackOutcome.QuotaExhausted -> {
                            cloudQuotaExhausted = true
                            null
                        }
                        GeminiFallbackOutcome.NotConfigured,
                        is GeminiFallbackOutcome.Failed,
                        -> null
                    }
                }
            } else {
                null
            },
        )

        cloudBlockedWarning?.let { warning ->
            voiceManager.speak(warning)
            return
        }

        // If user simply said "आफैँ गर्नुहोस्" / "do it yourself" without another action, switch to Do Mode!
        if (parsed.intent == IntentType.UNKNOWN && userDoItYourself) {
            preferencesRepository.setOperatingMode(OperatingMode.DO)
            voiceManager.speak(
                NepaliPhrase(
                    devanagari = "ठीक छ, अब म आफैँ गर्ने मोड (Do Mode) मा छु। के काम गर्ने भन्नुहोस्।",
                    roman = "Thik chha, aba ma aafai garne mode (Do Mode) ma chhu. Ke kaam garne bhannuhos.",
                ),
            )
            return
        }

        when (val outcome = safetyValidator.validate(parsed, currentScreen)) {
            is ValidationOutcome.Blocked -> {
                voiceManager.speak(outcome.prompt)
            }
            is ValidationOutcome.NeedsClarification -> {
                val prompt = if (cloudQuotaExhausted) {
                    NepaliPhrase(
                        devanagari = "मैले यो वाक्य बुझिनँ। कृपया सरल शब्दमा जस्तै 'युट्युब खोल' वा 'छोरालाई फोन गर' भन्नुहोस्।",
                        roman = "Maile yo wakya bujhina. Kripaya saral shabdama jastai 'YouTube khol' wa 'Chhora lai phone gara' bhannuhos.",
                    )
                } else {
                    outcome.prompt
                }
                voiceManager.speak(prompt)
            }
            is ValidationOutcome.Approved -> {
                actionExecutor.execute(outcome.action, autoExecute = autoExecute)
            }
        }
    }

    companion object {
        private const val TAG = "CommandPipeline"
    }
}
