package com.sahayogisathi.app.nlu

import com.sahayogisathi.app.core.NepaliPhrase
import com.sahayogisathi.app.core.NepaliPrompts

/** Strict allowlist of MVP intents. Never execute an intent outside this enum. */
enum class IntentType {
    OPEN_APP,
    MAKE_CALL,
    GO_BACK,
    GO_HOME,
    SCROLL,
    TAP_ELEMENT,
    READ_SCREEN,
    FIND_ELEMENT,
    TYPE_TEXT,
    UNKNOWN,
}

enum class ScrollDirection {
    UP,
    DOWN,
    LEFT,
    RIGHT,
}

enum class RiskLevel {
    LOW,
    MEDIUM,
    HIGH,
    CRITICAL,
}

enum class CommandSource {
    RULE_ENGINE,
    GEMINI_FALLBACK,
    SAFETY_OVERRIDE,
}

enum class ConfirmationReply {
    YES,
    NO,
    UNKNOWN,
}

/**
 * Strongly typed result of NLU (local RuleEngine or validated GeminiFallbackClient).
 */
data class ParsedIntent(
    val intent: IntentType,
    val target: String? = null,
    val secondaryTarget: String? = null,
    val direction: ScrollDirection? = null,
    val textToType: String? = null,
    val confidence: Double = 0.0,
    val requiresConfirmation: Boolean = false,
    val risk: RiskLevel = RiskLevel.LOW,
    val nepaliResponse: NepaliPhrase = NepaliPrompts.DID_NOT_UNDERSTAND,
    val clarificationQuestion: NepaliPhrase? = null,
    val source: CommandSource = CommandSource.RULE_ENGINE,
    val rawUtterance: String = "",
    val normalizedUtterance: String = "",
    /** True when the user explicitly asked the assistant to do it itself ("आफैँ गर्नुहोस्" / "do it yourself"). */
    val doItYourself: Boolean = false,
)
