package com.sahayogisathi.app.safety

import com.sahayogisathi.app.core.NepaliPhrase
import com.sahayogisathi.app.nlu.ConfirmationReply
import com.sahayogisathi.app.nlu.IntentParser
import com.sahayogisathi.app.nlu.RiskLevel
import com.sahayogisathi.app.voice.VoiceCommandManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Manages explicit voice confirmation prompts for MEDIUM and HIGH risk actions.
 * Uses a [Mutex] so duplicate confirmation prompts can never overlap.
 */
@Singleton
class ConfirmationManager @Inject constructor(
    private val voiceManager: VoiceCommandManager,
    private val intentParser: IntentParser,
) {
    private val mutex = Mutex()
    var listenTimeoutMs: Long = 8_000L

    fun buildPrompt(action: ValidatedAction, resolvedTargetLabel: String? = null): NepaliPhrase {
        val label = resolvedTargetLabel ?: action.secondaryTarget ?: action.target ?: ""
        return when (action.risk) {
            RiskLevel.HIGH -> NepaliPhrase(
                devanagari = "$label लाई कल गर्ने हो? पक्का भए 'हो' भन्नुहोस्।",
                roman = "$label lai call garne ho? Pakka bhaye 'ho' bhannuhos.",
            )
            RiskLevel.MEDIUM -> NepaliPhrase(
                devanagari = "यो काम गरूँ? '$label' को लागि 'हो' भन्नुहोस्।",
                roman = "Yo kaam garu? '$label' ko lagi 'ho' bhannuhos.",
            )
            else -> NepaliPhrase(
                devanagari = "अगाडि बढूँ? 'हो' भन्नुहोस्।",
                roman = "Agadi badhu? 'ho' bhannuhos.",
            )
        }
    }

    suspend fun requestConfirmation(prompt: NepaliPhrase): Boolean = mutex.withLock {
        voiceManager.speakAndWait(prompt)
        delay(200L)
        voiceManager.startListening()

        val reply = withTimeoutOrNull(listenTimeoutMs) {
            voiceManager.recognizedUtterances.first()
        } ?: return@withLock false

        return@withLock intentParser.parseConfirmation(reply.primary) == ConfirmationReply.YES
    }
}
