package com.sahayogisathi.app.engine

import com.sahayogisathi.app.core.AppLog
import com.sahayogisathi.app.core.NepaliPhrase
import com.sahayogisathi.app.core.NepaliPrompts
import com.sahayogisathi.app.data.CommandHistoryRepository
import com.sahayogisathi.app.data.ContactLookupResult
import com.sahayogisathi.app.data.ContactRepository
import com.sahayogisathi.app.data.PreferencesRepository
import com.sahayogisathi.app.nlu.IntentType
import com.sahayogisathi.app.nlu.RiskLevel
import com.sahayogisathi.app.nlu.ScrollDirection
import com.sahayogisathi.app.safety.ConfirmationManager
import com.sahayogisathi.app.safety.ValidatedAction
import com.sahayogisathi.app.screen.AccessibilityBridge
import com.sahayogisathi.app.screen.ScreenProvider
import com.sahayogisathi.app.screen.TargetMatchResult
import com.sahayogisathi.app.ui.overlay.OverlayPort
import com.sahayogisathi.app.voice.VoiceCommandManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Executes ONLY [ValidatedAction]s issued by `SafetyValidator`.
 *
 * Implements Scenarios A–E end-to-end:
 * - Scenario A: Open YouTube / approved apps + post-action verification.
 * - Scenario B: Call a contact (alias resolution -> ambiguity check -> explicit confirmation -> dialer/call -> verification).
 * - Scenario C: WhatsApp voice/video call (alias resolution -> open WhatsApp -> multi-step visual teaching -> consent-gated Do Mode -> verification).
 * - Scenario D: Read screen aloud in clear Nepali (local only, never sends sensitive content to cloud).
 * - Scenario E: Navigate (Back, Home, Scroll) + verification.
 * - Plus Find Element, Tap Element, and Type Text (confirmation-gated).
 */
@Singleton
class ActionExecutor @Inject constructor(
    private val systemLauncher: SystemActionLauncher,
    private val phoneCallManager: PhoneCallManager,
    private val navigationManager: NavigationManager,
    private val contactRepository: ContactRepository,
    private val preferencesRepository: PreferencesRepository,
    private val historyRepository: CommandHistoryRepository,
    private val screenProvider: ScreenProvider,
    private val confirmationManager: ConfirmationManager,
    private val teachingOrchestrator: TeachingOrchestrator,
    private val overlayPort: OverlayPort,
    private val actionVerifier: ActionVerifier,
    private val voiceManager: VoiceCommandManager,
) {
    suspend fun execute(action: ValidatedAction, autoExecute: Boolean = false) {
        val succeeded = when (action.intent) {
            IntentType.OPEN_APP -> handleOpenApp(action, autoExecute)
            IntentType.MAKE_CALL -> handleMakeCall(action, autoExecute)
            IntentType.READ_SCREEN -> handleReadScreen()
            IntentType.GO_BACK -> handleGoBack()
            IntentType.GO_HOME -> handleGoHome()
            IntentType.SCROLL -> handleScroll(action.direction ?: ScrollDirection.DOWN)
            IntentType.FIND_ELEMENT -> handleFindElement(action)
            IntentType.TAP_ELEMENT -> handleTapElement(action, autoExecute)
            IntentType.TYPE_TEXT -> handleTypeText(action, autoExecute)
            IntentType.UNKNOWN -> {
                voiceManager.speak(NepaliPrompts.DID_NOT_UNDERSTAND)
                false
            }
        }

        runCatching {
            historyRepository.record(
                utterance = action.parsed.rawUtterance,
                intentName = action.intent.name,
                succeeded = succeeded,
            )
        }
    }

    private suspend fun handleOpenApp(action: ValidatedAction, autoExecute: Boolean): Boolean {
        val entry = AppCatalog.find(action.target)
        if (entry == null) {
            voiceManager.speak(
                NepaliPhrase(
                    devanagari = "यो एप खोल्ने जानकारी भेटिएन।",
                    roman = "Yo app kholne jankari bhetiyena.",
                ),
            )
            return false
        }

        if (action.requiresConfirmation && !autoExecute) {
            val ok = confirmationManager.requestConfirmation(
                confirmationManager.buildPrompt(action, entry.displayNepali),
            )
            if (!ok) {
                voiceManager.speak(NepaliPrompts.CANCELLED)
                return false
            }
        }

        voiceManager.speak(
            NepaliPhrase("${entry.displayNepali} खोल्दैछु।", "${entry.displayRoman} kholdaichhu."),
        )
        val launched = systemLauncher.launchApp(entry.packages)
        if (!launched) {
            voiceManager.speak(
                NepaliPhrase(
                    devanagari = "यो फोनमा ${entry.displayNepali} राखिएको छैन।",
                    roman = "Yo phone ma ${entry.displayRoman} rakhieko chhaina.",
                ),
            )
            return false
        }

        if (screenProvider.isAccessibilityConnected.value) {
            val verify = actionVerifier.verifyAppOpened(entry.packages, entry.displayNepali)
            voiceManager.speak(verify.nepaliMessage)
            return verify.verified
        }
        return true
    }

    private suspend fun handleMakeCall(action: ValidatedAction, autoExecute: Boolean): Boolean {
        val channel = action.target?.lowercase() ?: "phone"
        val spokenTarget = action.secondaryTarget?.trim().orEmpty()
        if (spokenTarget.isEmpty()) {
            voiceManager.speak(
                NepaliPhrase("कसलाई फोन गर्ने हो? नाम भन्नुहोस्।", "Kaslai phone garne ho? Naam bhannuhos."),
            )
            return false
        }

        val lookup = contactRepository.resolveContact(spokenTarget)
        val contact = when (lookup) {
            is ContactLookupResult.Found -> lookup.contact
            is ContactLookupResult.Ambiguous -> lookup.candidates.first()
            ContactLookupResult.NotFound -> {
                if (channel.startsWith("whatsapp")) {
                    null
                } else {
                    voiceManager.speak(
                        NepaliPhrase(
                            devanagari = "“$spokenTarget” नामको सम्पर्क भेटिएन। कृपया सेटिङमा परिवारको नाम थप्नुहोस्।",
                            roman = "\"$spokenTarget\" naamko samparka bhetiyena. Kripaya setting ma pariwarko naam thapnuhos.",
                        ),
                    )
                    return false
                }
            }
        }

        return if (channel.startsWith("whatsapp")) {
            handleWhatsAppCall(
                contactName = contact?.displayName ?: spokenTarget,
                spokenAlias = contact?.matchedAlias ?: spokenTarget,
                isVideo = channel == "whatsapp_video",
                autoExecute = autoExecute,
            )
        } else {
            handleNormalPhoneCall(action, contact!!, autoExecute)
        }
    }

    private suspend fun handleNormalPhoneCall(
        action: ValidatedAction,
        contact: com.sahayogisathi.app.data.ResolvedContact,
        autoExecute: Boolean,
    ): Boolean {
        val prefs = runCatching { preferencesRepository.preferences.first() }.getOrNull()
        val useDirectCall = (autoExecute || prefs?.directCallEnabled == true) && phoneCallManager.hasCallPhonePermission()

        if (useDirectCall) {
            if (!autoExecute) {
                val confirmPrompt = confirmationManager.buildPrompt(action, contact.displayName)
                val confirmed = confirmationManager.requestConfirmation(confirmPrompt)
                if (!confirmed) {
                    voiceManager.speak(NepaliPrompts.CANCELLED)
                    return false
                }
            } else {
                voiceManager.speak(
                    NepaliPhrase("${contact.displayName} लाई आफैँ फोन लगाउँदैछु।", "${contact.displayName} lai aafai phone lagaudaichhu."),
                )
            }
            val started = phoneCallManager.placeDirectCall(contact.phoneNumber)
            if (!started) {
                voiceManager.speak(NepaliPhrase("फोन लगाउन सकिएन।", "Phone lagauna sakiyena."))
                return false
            }
            if (screenProvider.isAccessibilityConnected.value) {
                val verify = actionVerifier.verifyCallStarted(contact.displayName)
                voiceManager.speak(verify.nepaliMessage)
                return verify.verified
            }
            return true
        }

        // Open dialer pre-filled with the number; in Teach Mode guide with circle+arrow, in Do Mode auto-tap Call!
        val opened = phoneCallManager.openDialer(contact.phoneNumber)
        if (!opened) {
            voiceManager.speak(
                NepaliPhrase(
                    devanagari = "फोन डायलर खोल्न सकिएन। कृपया फेरि प्रयास गर्नुहोस्।",
                    roman = "Phone dialer kholna sakiyena. Kripaya pheri prayas garnuhos.",
                ),
            )
            return false
        }

        if (screenProvider.isAccessibilityConnected.value) {
            delay(1_000L)
            val callStep = TeachingStep(
                id = "dialer_tap_call",
                targetQuery = "Call",
                instruction = NepaliPhrase(
                    devanagari = "${contact.displayName} को नम्बर खुल्यो। अब यहाँ हरियो फोन बटनमा थिच्नुहोस्।",
                    roman = "${contact.displayName} ko number khulyo. Aba yaha hariyo phone button ma thichnuhos.",
                ),
                risk = RiskLevel.HIGH,
                highRiskTargetLabel = "${contact.displayName} लाई फोन कल",
                expectedAnyLabelAfter = listOf("End call", "Calling", "Dialing", "Speaker", "Mute"),
            )
            teachingOrchestrator.startGuidedSteps(
                steps = listOf(callStep),
                completionPhrase = NepaliPhrase(
                    devanagari = "${contact.displayName} लाई कल लाग्यो।",
                    roman = "${contact.displayName} lai call lagyo.",
                ),
                autoExecute = autoExecute,
            )
            return true
        } else {
            voiceManager.speak(
                NepaliPhrase(
                    devanagari = "${contact.displayName} को नम्बर खुल्यो। अब हरियो फोन बटन थिच्नुहोस्।",
                    roman = "${contact.displayName} ko number khulyo. Aba hariyo phone button thichnuhos.",
                ),
            )
            return true
        }
    }

    private suspend fun handleWhatsAppCall(
        contactName: String,
        spokenAlias: String,
        isVideo: Boolean,
        autoExecute: Boolean,
    ): Boolean {
        if (!phoneCallManager.isWhatsAppInstalled()) {
            voiceManager.speak(NepaliPrompts.WHATSAPP_NOT_INSTALLED)
            return false
        }

        voiceManager.speak(NepaliPrompts.OPENING_WHATSAPP)
        if (!phoneCallManager.openWhatsApp()) {
            voiceManager.speak(NepaliPrompts.WHATSAPP_NOT_INSTALLED)
            return false
        }

        if (!screenProvider.isAccessibilityConnected.value) {
            voiceManager.speak(
                NepaliPhrase(
                    devanagari = "व्हाट्सएप खुल्यो। स्क्रिनमा देखाउन सेटिङबाट सहायक सेवा खोल्नुहोस्।",
                    roman = "WhatsApp khulyo. Screen ma dekhauna setting bata sahayak sewa kholnuhos.",
                ),
            )
            return true
        }

        delay(1_300L)

        val (_, initialMatch) = screenProvider.findTarget(contactName, allowOcrFallback = false)
        val steps = mutableListOf<TeachingStep>()

        if (initialMatch is TargetMatchResult.NotFound) {
            steps.add(
                TeachingStep(
                    id = "wa_tap_search",
                    targetQuery = "Search",
                    instruction = NepaliPhrase(
                        devanagari = "पहिले माथि खोज्ने (Search) ठाउँमा थिच्नुहोस्।",
                        roman = "Pahile mathi khojne (Search) thauma thichnuhos.",
                    ),
                    risk = RiskLevel.LOW,
                    typeTextAfterTransition = contactName,
                    skipIfNotFound = true,
                ),
            )
        }

        val callButtonQuery = if (isVideo) "Video call" else "Voice call"
        val callButtonNepali = if (isVideo) "भिडियो कल" else "फोन कल"

        steps.add(
            TeachingStep(
                id = "wa_select_contact",
                targetQuery = contactName,
                instruction = NepaliPhrase(
                    devanagari = "अब $spokenAlias ($contactName) को नाममा थिच्नुहोस्।",
                    roman = "Aba $spokenAlias ($contactName) ko naam ma thichnuhos.",
                ),
                risk = RiskLevel.LOW,
            ),
        )
        steps.add(
            TeachingStep(
                id = "wa_tap_call_button",
                targetQuery = callButtonQuery,
                instruction = NepaliPhrase(
                    devanagari = "अब माथि रहेको $callButtonNepali को बटनमा थिच्नुहोस्।",
                    roman = "Aba mathi raheko $callButtonNepali ko button ma thichnuhos.",
                ),
                risk = RiskLevel.HIGH,
                highRiskTargetLabel = "$contactName लाई $callButtonNepali",
                expectedAnyLabelAfter = listOf("End call", "Calling", "Ringing", "Mute", "Speaker"),
            ),
        )

        teachingOrchestrator.startGuidedSteps(
            steps = steps,
            completionPhrase = NepaliPhrase(
                devanagari = "$contactName लाई व्हाट्सएप $callButtonNepali लाग्यो।",
                roman = "$contactName lai WhatsApp $callButtonNepali lagyo.",
            ),
            autoExecute = autoExecute,
        )
        return true
    }

    private suspend fun handleReadScreen(): Boolean {
        if (!screenProvider.isAccessibilityConnected.value) {
            voiceManager.speak(
                NepaliPhrase(
                    devanagari = "स्क्रिन पढ्नको लागि सेटिङमा सहायक सेवा चालु गर्नुहोस्।",
                    roman = "Screen padhnako lagi setting ma sahayak sewa chalu garnuhos.",
                ),
            )
            return false
        }
        val summary = screenProvider.readCurrentScreen()
        voiceManager.speak(summary)
        return true
    }

    private suspend fun handleGoBack(): Boolean {
        val before = screenProvider.getSnapshot(allowOcrFallback = false)
        val ok = navigationManager.goBack()
        if (!ok) {
            voiceManager.speak(NepaliPrompts.BACK_NEEDS_ACCESSIBILITY)
            return false
        }
        val verify = actionVerifier.verifyScreenChanged(before, "पछाडि जाने काम")
        voiceManager.speak(verify.nepaliMessage)
        return verify.verified
    }

    private suspend fun handleGoHome(): Boolean {
        val ok = navigationManager.goHome()
        voiceManager.speak(if (ok) NepaliPrompts.GOING_HOME else NepaliPrompts.DID_NOT_UNDERSTAND)
        return ok
    }

    private suspend fun handleScroll(direction: ScrollDirection): Boolean {
        if (!screenProvider.isAccessibilityConnected.value) {
            voiceManager.speak(
                NepaliPhrase(
                    devanagari = "स्क्रिन सार्न सेटिङमा सहायक सेवा चालु गर्नुहोस्।",
                    roman = "Screen sarna setting ma sahayak sewa chalu garnuhos.",
                ),
            )
            return false
        }
        val before = screenProvider.getSnapshot(allowOcrFallback = false)
        val ok = navigationManager.scroll(direction)
        if (!ok) {
            voiceManager.speak(
                NepaliPhrase("यो स्क्रिन सार्न मिलेन।", "Yo screen sarna milena."),
            )
            return false
        }
        val verify = actionVerifier.verifyScreenChanged(before, "स्क्रिन सार्ने काम")
        voiceManager.speak(verify.nepaliMessage)
        return verify.verified
    }

    private suspend fun handleFindElement(action: ValidatedAction): Boolean {
        val query = action.target ?: return false
        val (_, match) = screenProvider.findTarget(query, allowOcrFallback = true)
        return when (match) {
            is TargetMatchResult.Found -> {
                val node = match.match.node
                val label = node.primaryLabel
                val prompt = NepaliPhrase(
                    devanagari = "“$label” यहाँ छ। गोलो घेरामा हेर्नुहोस्।",
                    roman = "\"$label\" yaha chha. Golo gherama hernuhos.",
                )
                overlayPort.showHighlight(node.highlightBounds, prompt.devanagari) {
                    overlayPort.hideHighlight()
                }
                voiceManager.speak(prompt)
                true
            }
            is TargetMatchResult.Ambiguous -> {
                val names = match.candidates.take(3).joinToString(", ") { it.node.primaryLabel }
                voiceManager.speak(
                    NepaliPhrase(
                        devanagari = "यहाँ एकभन्दा बढी बटन छन्: $names। कुन चाहियो?",
                        roman = "Yaha ekbhanda badhi button chhan: $names. Kun chahiyo?",
                    ),
                )
                false
            }
            TargetMatchResult.NotFound -> {
                voiceManager.speak(
                    NepaliPhrase(
                        devanagari = "यो स्क्रिनमा “$query” भेटिएन।",
                        roman = "Yo screen ma \"$query\" bhetiyena.",
                    ),
                )
                false
            }
        }
    }

    private suspend fun handleTapElement(action: ValidatedAction, autoExecute: Boolean): Boolean {
        val query = action.target ?: return false
        val step = TeachingStep(
            id = "tap_$query",
            targetQuery = query,
            instruction = NepaliPhrase(
                devanagari = "यहाँ “$query” मा थिच्नुहोस्।",
                roman = "Yaha \"$query\" ma thichnuhos.",
            ),
            risk = action.risk,
            highRiskTargetLabel = query,
        )
        teachingOrchestrator.startGuidedSteps(listOf(step), autoExecute = autoExecute)
        return true
    }

    private suspend fun handleTypeText(action: ValidatedAction, autoExecute: Boolean): Boolean {
        val text = action.textToType ?: return false
        if (!autoExecute) {
            val confirmed = confirmationManager.requestConfirmation(
                confirmationManager.buildPrompt(action, text),
            )
            if (!confirmed) {
                voiceManager.speak(NepaliPrompts.CANCELLED)
                return false
            }
        }
        val service = AccessibilityBridge.getService()
        if (service == null) {
            voiceManager.speak(
                NepaliPhrase(
                    devanagari = "लेख्नको लागि सेटिङमा सहायक सेवा चालु गर्नुहोस्।",
                    roman = "Lekhnako lagi setting ma sahayak sewa chalu garnuhos.",
                ),
            )
            return false
        }
        val snap = screenProvider.getSnapshot(allowOcrFallback = false)
        val editable = snap.nodes.firstOrNull { it.isEditable && !it.isPassword }
        if (editable == null) {
            voiceManager.speak(
                NepaliPhrase(
                    devanagari = "लेख्ने कोठा भेटिएन। पहिले लेख्ने ठाउँमा थिच्नुहोस्।",
                    roman = "Lekhne kotha bhetiyena. Pahile lekhne thauma thichnuhos.",
                ),
            )
            return false
        }
        val typed = service.setTextOnNode(editable.id, text)
        if (typed) {
            voiceManager.speak(NepaliPhrase("“$text” लेखियो।", "\"$text\" lekhiyo."))
        } else {
            AppLog.w("ActionExecutor", "setTextOnNode failed")
            voiceManager.speak(NepaliPhrase("लेख्न सकिएन।", "Lekhna sakiyena."))
        }
        return typed
    }
}
