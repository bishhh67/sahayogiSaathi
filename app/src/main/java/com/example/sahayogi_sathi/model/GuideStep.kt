package com.example.sahayogi_sathi.model

enum class GuideOverlayType {
    NONE,
    HIGHLIGHT_RECT,
    SWIPE_UP,
    SCROLL_DOWN,
}

enum class StepActionType {
    WAIT_FOR_USER,
    AUTOFILL_SEARCH,
}

data class TargetMatcher(
    val textContains: List<String> = emptyList(),
    val descContains: List<String> = emptyList(),
    val viewIdContains: List<String> = emptyList(),
    val clickablePreferred: Boolean = false,
    val editablePreferred: Boolean = false,
    val excludeEditable: Boolean = false,
)

/**
 * Single deterministic step inside a [TaskFlow].
 */
data class GuideStep(
    val id: String,
    val expectedScreen: String,
    val overlayType: GuideOverlayType,
    val actionType: StepActionType,
    val instructionText: String,
    val targetMatcher: TargetMatcher? = null,
    val autofillQuery: String? = null,
)
