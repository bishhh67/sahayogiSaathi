package com.example.sahayogi_sathi.engine

import android.util.Log
import com.example.sahayogi_sathi.model.GuideOverlayType
import com.example.sahayogi_sathi.model.GuideStep
import com.example.sahayogi_sathi.model.TaskFlow
import com.example.sahayogi_sathi.model.UiNodeSnapshot
import com.example.sahayogi_sathi.model.UiScreenSnapshot

data class YouTubeGuideState(
    val searchAutofillAttempted: Boolean = false,
    val searchSubmitted: Boolean = false,
    val sawResultsList: Boolean = false,
    val sawAppDrawer: Boolean = false,
    val lastLauncherLabels: List<LauncherLabelSnapshot> = emptyList(),
    val lastLauncherGesture: GuideOverlayType? = null,
    val launcherSearchReversed: Boolean = false,
)

/**
 * Pure, deterministic guide evaluator for YouTube (`com.google.android.youtube`).
 * Mirrors WhatsApp's guided experience end-to-end:
 * 1. Guides the user from Home -> App Drawer / Home pages -> blinking YouTube icon (never auto-launches YouTube).
 * 2. Highlights Search icon/bar at the top right inside YouTube.
 * 3. Autofills (and submits via IME enter when possible) the requested query (e.g., "bhajan").
 * 4. Falls back to highlighting the top matching search suggestion if IME submit isn't accepted.
 * 5. Highlights the top relevant video result (avoiding Shorts, ads, chips, and bottom nav).
 * 6. Detects accidental Shorts / Ad views and flags a calm recovery instruction.
 */
object YouTubeGuideFlow {

    private const val TAG = "SathiYouTubeGuide"
    const val YOUTUBE_PACKAGE = "com.google.android.youtube"

    const val STEP_HOME_OPEN_DRAWER = "home_open_drawer"
    const val STEP_DRAWER_SCROLL_YOUTUBE = "drawer_scroll_for_youtube"
    const val STEP_DRAWER_TAP_YOUTUBE = "drawer_tap_youtube"
    const val STEP_TAP_SEARCH = "youtube_tap_search"
    const val STEP_AUTOFILL_SEARCH = "youtube_autofill_search"
    const val STEP_TAP_SUGGESTION = "youtube_tap_suggestion"
    const val STEP_TAP_FIRST_RESULT = "youtube_tap_first_result"

    private val BOTTOM_NAV_LABELS = setOf(
        "home",
        "shorts",
        "subscriptions",
        "library",
        "you",
        "create",
    )

    private val NON_VIDEO_TERMS = listOf(
        "sponsored",
        "ad ·",
        "subscribe",
        "all",
        "recently uploaded",
        "watched",
        "shorts",
        "clear search",
        "voice search",
        "navigate up",
        "cast",
        "notifications",
        "filters",
    )

    private val PLAYER_INDICATOR_TERMS = listOf(
        "pause video",
        "play video",
        "enter fullscreen",
        "exit fullscreen",
        "video player",
        "seek bar",
        "skip ad",
        "collapse player",
        "miniplayer",
    )

    private val SHORTS_INDICATOR_TERMS = listOf(
        "like this video",
        "dislike this video",
        "remix",
        "sound used",
    )

    fun evaluate(
        snapshot: UiScreenSnapshot,
        flow: TaskFlow,
        query: String,
        state: YouTubeGuideState,
        launcherPackages: Set<String> = emptySet(),
        preferNepali: Boolean = false,
    ): RuleDecision {
        val cleanedQuery = query.trim().ifEmpty { "bhajan" }
        val pkg = snapshot.packageName

        // Case 1: Launcher (Home Screen or App Drawer) -> guide user to open YouTube just like WhatsApp!
        val isLauncher = pkg in launcherPackages || pkg in KnownLauncherPackages.all
        if (isLauncher) {
            return RuleEngine.evaluateLauncher(
                snapshot = snapshot,
                flow = flow,
                state = state.toRuleState(),
                targetAppLabel = "YouTube",
                homeStepId = STEP_HOME_OPEN_DRAWER,
                scrollStepId = STEP_DRAWER_SCROLL_YOUTUBE,
                tapStepId = STEP_DRAWER_TAP_YOUTUBE,
                preferNepali = preferNepali,
            )
        }

        if (pkg != YOUTUBE_PACKAGE) {
            return RuleDecision.Waiting(
                statusMessage = "Waiting for YouTube to open…",
                updatedState = state.toRuleState(),
            )
        }

        // Guard: Detect if video player is already open and playing (completion!).
        if (isVideoPlaying(snapshot, state)) {
            val doneMsg = GuideSpeech.youTubeCompleted(cleanedQuery, preferNepali)
            safeLog("YouTube video playback detected for query='$cleanedQuery'")
            return RuleDecision.Completed(
                speakText = doneMsg,
                updatedState = state.toRuleState(),
            )
        }

        // Guard: Accidental Shorts screen -> guide back gently.
        if (isShortsScreen(snapshot)) {
            val shortsMsg = GuideSpeech.youTubeShortsWarning(cleanedQuery, preferNepali)
            safeLog("Detected Shorts screen while guiding query='$cleanedQuery'")
            return RuleDecision.Waiting(
                statusMessage = "Shorts opened — tap Back to return to search.",
                speakText = shortsMsg,
                updatedState = state.toRuleState(),
            )
        }

        val editableSearch = findEditableSearchField(snapshot)

        // State 1: Editable search box is visible.
        if (editableSearch != null) {
            val currentText = editableSearch.text.trim().lowercase()
            val queryLower = cleanedQuery.lowercase()
            val alreadyTypedQuery = currentText.contains(queryLower) &&
                !currentText.contains("search youtube")

            if (!alreadyTypedQuery && !state.searchAutofillAttempted) {
                val speak = GuideSpeech.youTubeAutofillSearch(cleanedQuery, preferNepali)
                val step = (flow.stepById(STEP_AUTOFILL_SEARCH)
                    ?: fallbackStep(STEP_AUTOFILL_SEARCH, speak))
                    .copy(instructionText = speak)
                safeLog("Step=$STEP_AUTOFILL_SEARCH query='$cleanedQuery'")
                return RuleDecision.ShowGuide(
                    step = step,
                    targetNode = editableSearch,
                    overlayType = GuideOverlayType.HIGHLIGHT_RECT,
                    speakText = speak,
                    shouldAutofill = true,
                    autofillQuery = cleanedQuery,
                    updatedState = state.copy(searchAutofillAttempted = true).toRuleState(),
                )
            }

            // Query is already typed or autofill was attempted: check for suggestion rows!
            val suggestion = findBestSearchSuggestion(snapshot, cleanedQuery, editableSearch)
            if (suggestion != null) {
                val speak = GuideSpeech.youTubeTapSuggestion(cleanedQuery, preferNepali)
                val step = (flow.stepById(STEP_TAP_SUGGESTION)
                    ?: fallbackStep(STEP_TAP_SUGGESTION, speak))
                    .copy(instructionText = speak)
                safeLog("Step=$STEP_TAP_SUGGESTION matched='${suggestion.text.ifBlank { suggestion.desc }}'")
                return RuleDecision.ShowGuide(
                    step = step,
                    targetNode = suggestion,
                    overlayType = GuideOverlayType.HIGHLIGHT_RECT,
                    speakText = speak,
                    updatedState = state.toRuleState(),
                )
            }
        }

        // State 2: Search results visible (query in top search bar / results list present) -> highlight first video!
        if (state.searchSubmitted || isSearchResultsScreen(snapshot, cleanedQuery)) {
            val firstVideo = findTopVideoResult(snapshot, cleanedQuery)
            if (firstVideo != null) {
                val speak = GuideSpeech.youTubeTapFirstVideo(cleanedQuery, preferNepali)
                val step = (flow.stepById(STEP_TAP_FIRST_RESULT)
                    ?: fallbackStep(STEP_TAP_FIRST_RESULT, speak))
                    .copy(instructionText = speak)
                safeLog("Step=$STEP_TAP_FIRST_RESULT video='${firstVideo.desc.ifBlank { firstVideo.text }.take(50)}'")
                return RuleDecision.ShowGuide(
                    step = step,
                    targetNode = firstVideo,
                    overlayType = GuideOverlayType.HIGHLIGHT_RECT,
                    speakText = speak,
                    updatedState = state.copy(sawResultsList = true).toRuleState(),
                )
            }
        }

        // State 3: Home / feed screen -> highlight Search icon/bar at the top right.
        val searchButton = findTopSearchButton(snapshot)
        if (searchButton != null) {
            val speak = GuideSpeech.youTubeTapSearch(preferNepali)
            val step = (flow.stepById(STEP_TAP_SEARCH)
                ?: fallbackStep(STEP_TAP_SEARCH, speak))
                .copy(instructionText = speak)
            safeLog("Step=$STEP_TAP_SEARCH nodeId=${searchButton.id}")
            return RuleDecision.ShowGuide(
                step = step,
                targetNode = searchButton,
                overlayType = GuideOverlayType.HIGHLIGHT_RECT,
                speakText = speak,
                updatedState = state.toRuleState(),
            )
        }

        return RuleDecision.Waiting(
            statusMessage = "Looking for YouTube search or video results for \"$cleanedQuery\"…",
            updatedState = state.toRuleState(),
        )
    }

    internal fun findTopSearchButton(snapshot: UiScreenSnapshot): UiNodeSnapshot? {
        val topLimit = if (snapshot.screenHeight > 0) (snapshot.screenHeight * 0.22f).toInt() else Int.MAX_VALUE
        var best: UiNodeSnapshot? = null
        var bestScore = Int.MIN_VALUE

        for (node in snapshot.nodes) {
            if (node.bounds[1] > topLimit) continue
            val desc = node.desc.lowercase()
            val text = node.text.lowercase()
            val viewId = node.viewId.orEmpty().lowercase()

            if (desc.contains("voice search") || text.contains("voice search")) continue

            val isSearch = desc == "search" ||
                desc.contains("search youtube") ||
                desc.contains("search") ||
                text.contains("search youtube") ||
                text == "search" ||
                viewId.contains("menu_item_1") ||
                viewId.contains("search_button") ||
                viewId.contains("search_bar")

            if (!isSearch) continue

            var score = 0
            if (desc == "search" || text == "search") score += 220
            if (viewId.contains("search_button") || viewId.contains("menu_item_1")) score += 200
            if (node.clickable) score += 150
            if (snapshot.screenWidth > 0 && node.bounds[0] >= snapshot.screenWidth * 0.55f) {
                score += 120
            }
            if (score > bestScore) {
                bestScore = score
                best = node
            }
        }
        return best
    }

    internal fun findEditableSearchField(snapshot: UiScreenSnapshot): UiNodeSnapshot? {
        val topLimit = if (snapshot.screenHeight > 0) (snapshot.screenHeight * 0.25f).toInt() else Int.MAX_VALUE
        return snapshot.nodes
            .filter { it.editable && it.bounds[1] <= topLimit }
            .maxByOrNull { node ->
                val combined = "${node.text} ${node.desc} ${node.viewId.orEmpty()}".lowercase()
                var score = 0
                if (combined.contains("search")) score += 200
                if (combined.contains("edit_text") || combined.contains("src_text")) score += 120
                score + (node.bounds[2] - node.bounds[0]) / 100
            }
    }

    internal fun findBestSearchSuggestion(
        snapshot: UiScreenSnapshot,
        query: String,
        searchField: UiNodeSnapshot,
    ): UiNodeSnapshot? {
        val queryLower = query.trim().lowercase()
        if (queryLower.isEmpty()) return null
        val minTop = searchField.bounds[3]
        val maxTop = if (snapshot.screenHeight > 0) (snapshot.screenHeight * 0.75f).toInt() else Int.MAX_VALUE

        return snapshot.nodes
            .filter { node ->
                !node.editable &&
                    node.bounds[1] >= minTop &&
                    node.bounds[1] <= maxTop &&
                    node.text.isNotBlank() &&
                    node.text.lowercase().contains(queryLower) &&
                    !NON_VIDEO_TERMS.any { node.text.lowercase() == it }
            }
            .minByOrNull { it.bounds[1] }
    }

    internal fun findTopVideoResult(
        snapshot: UiScreenSnapshot,
        query: String,
    ): UiNodeSnapshot? {
        val screenH = snapshot.screenHeight.coerceAtLeast(1)
        val screenW = snapshot.screenWidth.coerceAtLeast(1)
        val minTop = (screenH * 0.14f).toInt()
        val maxBottom = (screenH * 0.87f).toInt()
        val queryLower = query.trim().lowercase()

        var best: UiNodeSnapshot? = null
        var bestScore = Int.MIN_VALUE

        for (node in snapshot.nodes) {
            if (node.editable) continue
            if (node.bounds[1] < minTop || node.bounds[1] > maxBottom) continue
            val label = "${node.text} ${node.desc}".trim()
            val labelLower = label.lowercase()
            if (labelLower.length < 6) continue
            if (labelLower in BOTTOM_NAV_LABELS) continue
            if (NON_VIDEO_TERMS.any { labelLower == it || labelLower.startsWith("sponsored ") || labelLower.contains("ad ·") }) {
                continue
            }

            val width = node.bounds[2] - node.bounds[0]
            val height = node.bounds[3] - node.bounds[1]
            if (width < screenW * 0.45f || height < 56) continue

            val viewId = node.viewId.orEmpty().lowercase()
            if (viewId.contains("ad_") || viewId.contains("shorts") || viewId.contains("chip")) continue

            var score = 0
            if (node.clickable) score += 160
            if (queryLower.isNotEmpty() && labelLower.contains(queryLower)) score += 220
            if (labelLower.contains("minute") || labelLower.contains("view") || labelLower.contains("ago") || labelLower.contains(":")) {
                score += 180
            }
            if (height >= (screenH * 0.12f).toInt()) score += 120
            if (viewId.contains("thumbnail") || viewId.contains("video") || viewId.contains("title")) {
                score += 100
            }
            val yRatio = node.bounds[1].toFloat() / screenH
            score += ((1f - yRatio) * 120).toInt()

            if (score > bestScore) {
                bestScore = score
                best = node
            }
        }
        return best
    }

    internal fun isSearchResultsScreen(snapshot: UiScreenSnapshot, query: String): Boolean {
        val queryLower = query.trim().lowercase()
        val topCutoff = if (snapshot.screenHeight > 0) (snapshot.screenHeight * 0.16f).toInt() else Int.MAX_VALUE
        val hasQueryInTopBar = snapshot.nodes.any { node ->
            !node.editable &&
                node.bounds[1] <= topCutoff &&
                node.text.lowercase().contains(queryLower) &&
                queryLower.length >= 2
        }
        val hasFilterChip = snapshot.nodes.any { node ->
            val lower = "${node.text} ${node.desc}".lowercase()
            lower.contains("filters") || lower.contains("recently uploaded") || lower.contains("videos")
        }
        return hasQueryInTopBar || (hasFilterChip && snapshot.nodes.size >= 8)
    }

    internal fun isVideoPlaying(snapshot: UiScreenSnapshot, state: YouTubeGuideState): Boolean {
        if (!state.sawResultsList && !state.searchSubmitted && !state.searchAutofillAttempted) {
            return false
        }
        return snapshot.nodes.any { node ->
            val combined = "${node.text} ${node.desc} ${node.viewId.orEmpty()}".lowercase()
            PLAYER_INDICATOR_TERMS.any { combined.contains(it) }
        }
    }

    internal fun isShortsScreen(snapshot: UiScreenSnapshot): Boolean {
        var hits = 0
        for (node in snapshot.nodes) {
            val combined = "${node.text} ${node.desc}".lowercase()
            if (SHORTS_INDICATOR_TERMS.any { combined.contains(it) }) {
                hits++
                if (hits >= 2) return true
            }
        }
        return false
    }

    private fun fallbackStep(id: String, instruction: String): GuideStep = GuideStep(
        id = id,
        expectedScreen = id.uppercase(),
        overlayType = GuideOverlayType.HIGHLIGHT_RECT,
        actionType = com.example.sahayogi_sathi.model.StepActionType.WAIT_FOR_USER,
        instructionText = instruction,
    )

    private fun YouTubeGuideState.toRuleState(): RuleEngineState = RuleEngineState(
        sawAppDrawer = sawAppDrawer,
        lastLauncherLabels = lastLauncherLabels,
        lastLauncherGesture = lastLauncherGesture,
        launcherSearchReversed = launcherSearchReversed,
        searchAutofillAttempted = searchAutofillAttempted,
        youtubeSearchSubmitted = searchSubmitted,
        sawVideoCallButton = sawResultsList,
    )

    fun fromRuleState(ruleState: RuleEngineState): YouTubeGuideState = YouTubeGuideState(
        searchAutofillAttempted = ruleState.searchAutofillAttempted,
        searchSubmitted = ruleState.youtubeSearchSubmitted,
        sawResultsList = ruleState.sawVideoCallButton,
        sawAppDrawer = ruleState.sawAppDrawer,
        lastLauncherLabels = ruleState.lastLauncherLabels,
        lastLauncherGesture = ruleState.lastLauncherGesture,
        launcherSearchReversed = ruleState.launcherSearchReversed,
    )

    private fun safeLog(message: String) {
        try {
            Log.i(TAG, message)
        } catch (_: RuntimeException) {
            // Ignored in local JVM unit tests where android.util.Log is stubbed.
        }
    }
}
