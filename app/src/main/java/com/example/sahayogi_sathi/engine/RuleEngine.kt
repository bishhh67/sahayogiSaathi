package com.example.sahayogi_sathi.engine

import com.example.sahayogi_sathi.model.GuideOverlayType
import com.example.sahayogi_sathi.model.GuideStep
import com.example.sahayogi_sathi.model.ScrollAction
import com.example.sahayogi_sathi.model.StepActionType
import com.example.sahayogi_sathi.model.TargetMatcher
import com.example.sahayogi_sathi.model.TaskFlow
import com.example.sahayogi_sathi.model.UiNodeSnapshot
import com.example.sahayogi_sathi.model.UiScreenSnapshot

data class RuleEngineState(
    val sawAppDrawer: Boolean = false,
    val homeSwipeAttempted: Boolean = false,
    val lastLauncherLabels: List<LauncherLabelSnapshot> = emptyList(),
    val lastLauncherGesture: GuideOverlayType? = null,
    val launcherSearchReversed: Boolean = false,
    val searchAutofillAttempted: Boolean = false,
    val youtubeSearchSubmitted: Boolean = false,
    val sawVideoCallButton: Boolean = false,
)

data class LauncherLabelSnapshot(
    val name: String,
    val bounds: IntArray,
)

sealed interface RuleDecision {
    data class ShowGuide(
        val step: GuideStep,
        val targetNode: UiNodeSnapshot?,
        val overlayType: GuideOverlayType,
        val speakText: String,
        val shouldAutofill: Boolean = false,
        val autofillQuery: String? = null,
        val updatedState: RuleEngineState,
    ) : RuleDecision

    data class Waiting(
        val statusMessage: String,
        val speakText: String? = null,
        val updatedState: RuleEngineState,
    ) : RuleDecision

    data class Completed(
        val speakText: String,
        val updatedState: RuleEngineState,
    ) : RuleDecision
}

/**
 * Pure, deterministic rule matcher for the happy-path guided flows.
 * Zero LLM calls and zero hardcoded screen coordinates—every bounding box is
 * read dynamically from the live [UiScreenSnapshot].
 */
object RuleEngine {

    private val CALL_ACTIVE_TERMS = listOf(
        "end call",
        "ringing",
        "calling",
        "turn off video",
        "switch camera",
        "connecting",
        "video call ended",
    )

    fun evaluate(
        snapshot: UiScreenSnapshot,
        flow: TaskFlow,
        contactName: String,
        launcherPackages: Set<String>,
        state: RuleEngineState,
        preferNepali: Boolean = false,
    ): RuleDecision {
        val pkg = snapshot.packageName
        if (pkg.isBlank()) {
            return RuleDecision.Waiting("Waiting for active screen…", updatedState = state)
        }

        // Case 1: Target app (WhatsApp)
        if (pkg == flow.targetPackage) {
            return evaluateWhatsApp(snapshot, flow, contactName.trim(), state, preferNepali)
        }

        // Case 2: Launcher (Home Screen or App Drawer)
        val isLauncher = pkg in launcherPackages || pkg in KnownLauncherPackages.all
        if (isLauncher) {
            return evaluateLauncher(
                snapshot = snapshot,
                flow = flow,
                state = state,
                targetAppLabel = "WhatsApp",
                homeStepId = STEP_HOME_OPEN_DRAWER,
                scrollStepId = STEP_DRAWER_SCROLL,
                tapStepId = STEP_DRAWER_TAP_WHATSAPP,
                preferNepali = preferNepali,
            )
        }

        // Case 3: Unexpected app (Deviation recovery via LLM)
        return RuleDecision.Waiting(
            statusMessage = "Paused in $pkg. Return to Home or WhatsApp to continue.",
            updatedState = state,
        )
    }

    internal fun evaluateLauncher(
        snapshot: UiScreenSnapshot,
        flow: TaskFlow,
        state: RuleEngineState,
        targetAppLabel: String = "WhatsApp",
        homeStepId: String = STEP_HOME_OPEN_DRAWER,
        scrollStepId: String = STEP_DRAWER_SCROLL,
        tapStepId: String = STEP_DRAWER_TAP_WHATSAPP,
        preferNepali: Boolean = false,
    ): RuleDecision {
        // Step 3: If target app icon is already visible anywhere on Home or App Drawer, highlight it!
        val tapAppStep = flow.stepById(tapStepId)
        if (tapAppStep != null) {
            val appNode = findBestMatch(
                nodes = snapshot.nodes,
                matcher = tapAppStep.targetMatcher,
                screenWidth = snapshot.screenWidth,
                screenHeight = snapshot.screenHeight,
                excludeBottomNav = false,
            )
            if (appNode != null) {
                val speak = GuideSpeech.tapAppIcon(targetAppLabel, preferNepali)
                return RuleDecision.ShowGuide(
                    step = tapAppStep.copy(instructionText = speak),
                    targetNode = appNode,
                    overlayType = tapAppStep.overlayType,
                    speakText = speak,
                    updatedState = state,
                )
            }
        }

        val labels = visibleLauncherLabels(snapshot)
        val verticalContainer = findScrollableContainer(snapshot, ScrollAxis.VERTICAL)
        val horizontalContainer = findScrollableContainer(snapshot, ScrollAxis.HORIZONTAL)
        val hasDrawerSearch = hasDrawerSearch(snapshot)
        val observedAxis = observedScrollAxis(snapshot)

        val browseAxis = when {
            hasDrawerSearch -> ScrollAxis.VERTICAL
            observedAxis != null -> observedAxis
            state.sawAppDrawer && verticalContainer != null -> ScrollAxis.VERTICAL
            hasHorizontalPaging(snapshot) -> ScrollAxis.HORIZONTAL
            verticalContainer != null && labels.size >= MIN_DRAWER_LABELS -> ScrollAxis.VERTICAL
            horizontalContainer != null && labels.isNotEmpty() -> ScrollAxis.HORIZONTAL
            state.sawAppDrawer -> ScrollAxis.VERTICAL
            state.homeSwipeAttempted && labels.size >= MIN_HOME_PAGE_LABELS -> ScrollAxis.HORIZONTAL
            else -> null
        }

        if (browseAxis != null) {
            val scrollStep = flow.stepById(scrollStepId)
                ?: return RuleDecision.Waiting(
                    "Swipe through the visible apps to find $targetAppLabel.",
                    updatedState = state,
                )
            val nextGesture = chooseLauncherGesture(
                snapshot = snapshot,
                labels = labels,
                axis = browseAxis,
                state = state,
                targetLabelLower = targetAppLabel.lowercase(),
            )
            if (nextGesture == null) {
                val notFoundSpeak = GuideSpeech.launcherNotFoundOnPage(targetAppLabel, preferNepali)
                return RuleDecision.Waiting(
                    statusMessage = "I checked both directions on this launcher page. Try another home page or open the app list.",
                    speakText = notFoundSpeak,
                    updatedState = state.copy(
                        sawAppDrawer = browseAxis == ScrollAxis.VERTICAL,
                        lastLauncherLabels = labels,
                        launcherSearchReversed = true,
                    ),
                )
            }

            val reachedEnd = snapshot.isScrollEvent &&
                state.lastLauncherGesture?.let { gestureAxis(it) == browseAxis } == true &&
                !hasLauncherMovement(snapshot, labels, state.lastLauncherLabels)
            val updatedState = state.copy(
                sawAppDrawer = browseAxis == ScrollAxis.VERTICAL,
                homeSwipeAttempted = state.homeSwipeAttempted,
                lastLauncherLabels = labels,
                lastLauncherGesture = nextGesture,
                launcherSearchReversed = state.launcherSearchReversed || reachedEnd,
            )
            val gestureSpeak = GuideSpeech.launcherGesture(nextGesture, targetAppLabel, preferNepali)
            val dynamicStep = scrollStep.copy(
                overlayType = nextGesture,
                instructionText = gestureSpeak,
            )
            return RuleDecision.ShowGuide(
                step = dynamicStep,
                targetNode = null,
                overlayType = nextGesture,
                speakText = gestureSpeak,
                updatedState = updatedState,
            )
        }

        // Step 1: Home Screen -> Swipe up to open a drawer before falling back to home pages.
        val homeStep = flow.stepById(homeStepId)
            ?: return RuleDecision.Waiting("Swipe up to open apps.", updatedState = state)
        val homeSpeak = GuideSpeech.homeOpenDrawer(targetAppLabel, preferNepali)
        return RuleDecision.ShowGuide(
            step = homeStep.copy(instructionText = homeSpeak),
            targetNode = null,
            overlayType = homeStep.overlayType,
            speakText = homeSpeak,
            updatedState = state.copy(
                sawAppDrawer = false,
                homeSwipeAttempted = true,
                lastLauncherLabels = labels,
                lastLauncherGesture = null,
                launcherSearchReversed = false,
            ),
        )
    }

    private fun evaluateWhatsApp(
        snapshot: UiScreenSnapshot,
        flow: TaskFlow,
        contactName: String,
        state: RuleEngineState,
        preferNepali: Boolean,
    ): RuleDecision {
        // Check if video call has already started after user tapped the Video Call button
        if (state.sawVideoCallButton && isActiveCallScreen(snapshot)) {
            return RuleDecision.Completed(
                speakText = GuideSpeech.whatsAppCompleted(contactName, preferNepali),
                updatedState = state,
            )
        }

        // Step 5: Inside the chat screen -> Highlight Video Call button at top right
        val videoCallStep = flow.stepById(STEP_TAP_VIDEO_CALL)
        val videoCallNode = findVideoCallButton(snapshot, videoCallStep?.targetMatcher)
        if (videoCallNode != null && videoCallStep != null) {
            val speak = GuideSpeech.whatsAppTapVideoCall(contactName, preferNepali)
            return RuleDecision.ShowGuide(
                step = videoCallStep.copy(instructionText = speak),
                targetNode = videoCallNode,
                overlayType = videoCallStep.overlayType,
                speakText = speak,
                updatedState = state.copy(sawVideoCallButton = true),
            )
        }

        // Detect whether search is currently active with the contact name typed in
        val searchActive = snapshot.nodes.any { node ->
            node.editable && node.text.contains(contactName, ignoreCase = true)
        }

        // Step 4a / 4b-followup: Look for contact row in WhatsApp Chats or filtered Search results
        val isFiltered = searchActive || state.searchAutofillAttempted
        val tapContactStep = if (isFiltered) {
            flow.stepById(STEP_TAP_FILTERED_CONTACT) ?: flow.stepById(STEP_TAP_CONTACT)
        } else {
            flow.stepById(STEP_TAP_CONTACT)
        }

        val contactNode = findContactRow(
            nodes = snapshot.nodes,
            contactName = contactName,
            screenHeight = snapshot.screenHeight,
        )
        if (contactNode != null && tapContactStep != null) {
            val speak = GuideSpeech.whatsAppTapContact(contactName, filtered = isFiltered, nepali = preferNepali)
            return RuleDecision.ShowGuide(
                step = tapContactStep.copy(instructionText = speak),
                targetNode = contactNode,
                overlayType = tapContactStep.overlayType,
                speakText = speak,
                updatedState = state,
            )
        }

        // Check if search returned no results
        val noResultsVisible = searchActive && snapshot.nodes.any { node ->
            val combined = "${node.text} ${node.desc}".lowercase()
            combined.contains("no results") || combined.contains("no chats found")
        }
        if (noResultsVisible) {
            return RuleDecision.Waiting(
                statusMessage = "No WhatsApp chat found for \"$contactName\".",
                speakText = GuideSpeech.whatsAppNoResults(contactName, preferNepali),
                updatedState = state.copy(searchAutofillAttempted = false),
            )
        }

        // Step 4b: Contact not visible -> Highlight search bar & autofill contactName
        val autofillStep = flow.stepById(STEP_AUTOFILL_SEARCH)
        val searchBarNode = findSearchBarNode(snapshot, autofillStep?.targetMatcher)
        if (searchBarNode != null && autofillStep != null) {
            if (!state.searchAutofillAttempted && !searchActive) {
                val speak = GuideSpeech.whatsAppAutofillSearch(contactName, preferNepali)
                return RuleDecision.ShowGuide(
                    step = autofillStep.copy(instructionText = speak),
                    targetNode = searchBarNode,
                    overlayType = autofillStep.overlayType,
                    speakText = speak,
                    shouldAutofill = autofillStep.actionType == StepActionType.AUTOFILL_SEARCH,
                    autofillQuery = autofillStep.autofillQuery ?: contactName,
                    updatedState = state.copy(searchAutofillAttempted = true),
                )
            }
            if (searchActive) {
                return RuleDecision.Waiting(
                    statusMessage = "Waiting for $contactName in filtered search results…",
                    updatedState = state.copy(searchAutofillAttempted = false),
                )
            }
            // Autofill was already attempted once and search isn't filled yet -> keep highlight gently
            val manualSpeak = GuideSpeech.whatsAppTapSearchManually(contactName, preferNepali)
            return RuleDecision.ShowGuide(
                step = autofillStep.copy(instructionText = manualSpeak),
                targetNode = searchBarNode,
                overlayType = GuideOverlayType.HIGHLIGHT_RECT,
                speakText = manualSpeak,
                shouldAutofill = false,
                updatedState = state,
            )
        }

        return RuleDecision.Waiting(
            statusMessage = "Looking for $contactName or the search bar in WhatsApp…",
            updatedState = if (searchActive) {
                state.copy(searchAutofillAttempted = false)
            } else {
                state
            },
        )
    }

    private fun hasDrawerSearch(snapshot: UiScreenSnapshot): Boolean =
        snapshot.nodes.any { node ->
            val combined = "${node.text} ${node.desc} ${node.viewId.orEmpty()}".lowercase()
            combined.contains("search apps") ||
                combined.contains("find apps") ||
                combined.contains("app_drawer") ||
                (combined.contains("search") && node.editable)
        }

    private fun hasHorizontalPaging(snapshot: UiScreenSnapshot): Boolean =
        snapshot.nodes.any { node ->
            ScrollAction.PAGE_LEFT in node.scrollActions ||
                ScrollAction.PAGE_RIGHT in node.scrollActions
        }

    private fun observedScrollAxis(snapshot: UiScreenSnapshot): ScrollAxis? {
        if (!snapshot.isScrollEvent) return null
        val horizontalDelta = kotlin.math.abs(snapshot.scrollDeltaX.toLong())
        val verticalDelta = kotlin.math.abs(snapshot.scrollDeltaY.toLong())
        return when {
            horizontalDelta == 0L && verticalDelta == 0L -> null
            horizontalDelta > verticalDelta -> ScrollAxis.HORIZONTAL
            else -> ScrollAxis.VERTICAL
        }
    }

    private fun findScrollableContainer(
        snapshot: UiScreenSnapshot,
        axis: ScrollAxis,
    ): UiNodeSnapshot? = snapshot.nodes
        .asSequence()
        .filter { it.scrollable || it.scrollActions.isNotEmpty() }
        .filter { scrollAxis(it) == axis }
        .maxByOrNull { node ->
            (node.bounds[2] - node.bounds[0]).coerceAtLeast(0) *
                (node.bounds[3] - node.bounds[1]).coerceAtLeast(0)
        }

    private fun scrollAxis(node: UiNodeSnapshot): ScrollAxis? {
        val actions = node.scrollActions
        val hasHorizontalPageActions = actions.any {
            it == ScrollAction.PAGE_LEFT || it == ScrollAction.PAGE_RIGHT
        }
        val hasVerticalPageActions = actions.any {
            it == ScrollAction.PAGE_UP || it == ScrollAction.PAGE_DOWN
        }
        val hasHorizontalActions = hasHorizontalPageActions || actions.any {
            it == ScrollAction.LEFT || it == ScrollAction.RIGHT ||
                it == ScrollAction.PAGE_LEFT || it == ScrollAction.PAGE_RIGHT
        }
        val hasVerticalActions = hasVerticalPageActions || actions.any {
            it == ScrollAction.UP || it == ScrollAction.DOWN ||
                it == ScrollAction.PAGE_UP || it == ScrollAction.PAGE_DOWN
        }
        return when {
            hasHorizontalPageActions && !hasVerticalPageActions -> ScrollAxis.HORIZONTAL
            hasVerticalPageActions && !hasHorizontalPageActions -> ScrollAxis.VERTICAL
            hasHorizontalPageActions && hasVerticalPageActions -> axisFromBounds(node)
            hasHorizontalActions && hasVerticalActions -> axisFromBounds(node)
            hasHorizontalActions -> ScrollAxis.HORIZONTAL
            hasVerticalActions -> ScrollAxis.VERTICAL
            actions.contains(ScrollAction.FORWARD) || actions.contains(ScrollAction.BACKWARD) ->
                ScrollAxis.VERTICAL
            else -> null
        }
    }

    private fun axisFromBounds(node: UiNodeSnapshot): ScrollAxis {
        val width = node.bounds[2] - node.bounds[0]
        val height = node.bounds[3] - node.bounds[1]
        return if (width > height) ScrollAxis.HORIZONTAL else ScrollAxis.VERTICAL
    }

    private fun visibleLauncherLabels(snapshot: UiScreenSnapshot): List<LauncherLabelSnapshot> {
        val seen = mutableSetOf<String>()
        return snapshot.nodes.mapNotNull { node ->
            if (!node.clickable || node.editable) return@mapNotNull null
            val rawName = (node.text.ifBlank { node.desc })
                .substringBefore(',')
                .trim()
            val normalized = rawName.lowercase().replace(Regex("\\s+"), " ")
            if (normalized.length !in 2..MAX_APP_LABEL_LENGTH ||
                normalized.contains(':') ||
                normalized in NON_APP_LABELS ||
                normalized.any(Char::isLetter).not() ||
                !seen.add(normalized)
            ) {
                return@mapNotNull null
            }
            LauncherLabelSnapshot(rawName, node.bounds)
        }
    }

    private fun chooseLauncherGesture(
        snapshot: UiScreenSnapshot,
        labels: List<LauncherLabelSnapshot>,
        axis: ScrollAxis,
        state: RuleEngineState,
        targetLabelLower: String,
    ): GuideOverlayType? {
        val previousGesture = state.lastLauncherGesture?.takeIf { gestureAxis(it) == axis }
        val movement = hasLauncherMovement(snapshot, labels, state.lastLauncherLabels)
        val reachedEnd = snapshot.isScrollEvent && !movement && previousGesture != null
        if (reachedEnd && state.launcherSearchReversed) return null

        if (reachedEnd) return oppositeGesture(previousGesture)
        if (state.launcherSearchReversed && previousGesture != null) {
            return if (movement && snapshot.isScrollEvent) {
                observedGesture(snapshot, labels, state.lastLauncherLabels, axis) ?: previousGesture
            } else {
                previousGesture
            }
        }

        val alphabeticalGesture = alphabeticalGesture(labels, axis, targetLabelLower)
        return when {
            alphabeticalGesture != null -> alphabeticalGesture
            movement && snapshot.isScrollEvent ->
                observedGesture(snapshot, labels, state.lastLauncherLabels, axis) ?: previousGesture ?: forwardGesture(axis)
            previousGesture != null -> previousGesture
            else -> forwardGesture(axis)
        }
    }

    private fun alphabeticalGesture(
        labels: List<LauncherLabelSnapshot>,
        axis: ScrollAxis,
        targetLabelLower: String,
    ): GuideOverlayType? {
        if (labels.size < MIN_ALPHABETICAL_LABELS) return null
        val names = labels.map { it.name.lowercase() }
        val ascending = names.zipWithNext().all { (left, right) -> left <= right }
        val descending = names.zipWithNext().all { (left, right) -> left >= right }
        if (!ascending && !descending) return null

        val lowest = if (ascending) names.first() else names.last()
        val highest = if (ascending) names.last() else names.first()
        val target = targetLabelLower
        val forward = when {
            target > highest -> true
            target < lowest -> false
            else -> {
                val middle = names[names.size / 2]
                if (ascending) target > middle else target < middle
            }
        }
        return if (forward) forwardGesture(axis) else backwardGesture(axis)
    }

    private fun hasLauncherMovement(
        snapshot: UiScreenSnapshot,
        currentLabels: List<LauncherLabelSnapshot>,
        previousLabels: List<LauncherLabelSnapshot>,
    ): Boolean {
        if (currentLabels.map { it.name.lowercase() } != previousLabels.map { it.name.lowercase() }) {
            return true
        }
        val previousByName = previousLabels.associateBy { it.name.lowercase() }
        if (currentLabels.any { current ->
                previousByName[current.name.lowercase()]?.bounds?.contentEquals(current.bounds) == false
            }
        ) {
            return true
        }
        return snapshot.scrollDeltaX != 0 || snapshot.scrollDeltaY != 0
    }

    private fun observedGesture(
        snapshot: UiScreenSnapshot,
        currentLabels: List<LauncherLabelSnapshot>,
        previousLabels: List<LauncherLabelSnapshot>,
        axis: ScrollAxis,
    ): GuideOverlayType? {
        val previousByName = previousLabels.associateBy { it.name.lowercase() }
        val shared = currentLabels.mapNotNull { current ->
            previousByName[current.name.lowercase()]?.let { previous -> previous to current }
        }
        if (shared.isNotEmpty()) {
            val movement = shared.sumOf { (previous, current) ->
                if (axis == ScrollAxis.VERTICAL) {
                    current.bounds[1] + current.bounds[3] - previous.bounds[1] - previous.bounds[3]
                } else {
                    current.bounds[0] + current.bounds[2] - previous.bounds[0] - previous.bounds[2]
                }
            }
            if (movement != 0) {
                return when {
                    axis == ScrollAxis.VERTICAL && movement < 0 -> GuideOverlayType.SCROLL_DOWN
                    axis == ScrollAxis.VERTICAL -> GuideOverlayType.SCROLL_UP
                    axis == ScrollAxis.HORIZONTAL && movement < 0 -> GuideOverlayType.SWIPE_LEFT
                    else -> GuideOverlayType.SWIPE_RIGHT
                }
            }
        }

        return when {
            axis == ScrollAxis.VERTICAL && snapshot.scrollDeltaY > 0 -> GuideOverlayType.SCROLL_DOWN
            axis == ScrollAxis.VERTICAL && snapshot.scrollDeltaY < 0 -> GuideOverlayType.SCROLL_UP
            axis == ScrollAxis.HORIZONTAL && snapshot.scrollDeltaX > 0 -> GuideOverlayType.SWIPE_LEFT
            axis == ScrollAxis.HORIZONTAL && snapshot.scrollDeltaX < 0 -> GuideOverlayType.SWIPE_RIGHT
            else -> null
        }
    }

    private fun forwardGesture(axis: ScrollAxis) = when (axis) {
        ScrollAxis.VERTICAL -> GuideOverlayType.SCROLL_DOWN
        ScrollAxis.HORIZONTAL -> GuideOverlayType.SWIPE_LEFT
    }

    private fun backwardGesture(axis: ScrollAxis) = when (axis) {
        ScrollAxis.VERTICAL -> GuideOverlayType.SCROLL_UP
        ScrollAxis.HORIZONTAL -> GuideOverlayType.SWIPE_RIGHT
    }

    private fun oppositeGesture(gesture: GuideOverlayType) = when (gesture) {
        GuideOverlayType.SCROLL_DOWN -> GuideOverlayType.SCROLL_UP
        GuideOverlayType.SCROLL_UP -> GuideOverlayType.SCROLL_DOWN
        GuideOverlayType.SWIPE_LEFT -> GuideOverlayType.SWIPE_RIGHT
        GuideOverlayType.SWIPE_RIGHT -> GuideOverlayType.SWIPE_LEFT
        else -> GuideOverlayType.SCROLL_DOWN
    }

    private fun gestureAxis(gesture: GuideOverlayType) = when (gesture) {
        GuideOverlayType.SCROLL_DOWN, GuideOverlayType.SCROLL_UP -> ScrollAxis.VERTICAL
        GuideOverlayType.SWIPE_LEFT, GuideOverlayType.SWIPE_RIGHT -> ScrollAxis.HORIZONTAL
        else -> null
    }

    private fun isActiveCallScreen(snapshot: UiScreenSnapshot): Boolean =
        snapshot.nodes.any { node ->
            val combined = "${node.text} ${node.desc}".lowercase()
            CALL_ACTIVE_TERMS.any { combined.contains(it) }
        }

    private fun findVideoCallButton(
        snapshot: UiScreenSnapshot,
        matcher: TargetMatcher?,
    ): UiNodeSnapshot? {
        val topCutoff = (snapshot.screenHeight * 0.22f).toInt()
        val leftCutoff = (snapshot.screenWidth * 0.45f).toInt()

        val topBarCandidates = snapshot.nodes.filter { node ->
            node.bounds[1] <= topCutoff && node.bounds[2] >= leftCutoff
        }

        // Strict video call match first
        val strictMatch = topBarCandidates.firstOrNull { node ->
            val combined = "${node.text} ${node.desc} ${node.viewId.orEmpty()}".lowercase()
            combined.contains("video call") || combined.contains("video_call")
        }
        if (strictMatch != null) return strictMatch

        // Fallback: matcher inside top-right area (only if chat-like context is also visible)
        val hasChatContext = snapshot.nodes.any { node ->
            val combined = "${node.text} ${node.desc} ${node.viewId.orEmpty()}".lowercase()
            (node.editable && node.bounds[3] >= (snapshot.screenHeight * 0.60f).toInt()) ||
                combined.contains("voice call") ||
                combined.contains("message")
        }
        if (!hasChatContext) return null

        return findBestMatch(
            nodes = topBarCandidates,
            matcher = matcher,
            screenWidth = snapshot.screenWidth,
            screenHeight = snapshot.screenHeight,
            excludeBottomNav = false,
        )
    }

    private fun findContactRow(
        nodes: List<UiNodeSnapshot>,
        contactName: String,
        screenHeight: Int,
    ): UiNodeSnapshot? {
        if (contactName.isBlank()) return null
        val targetLower = contactName.lowercase()
        val topSearchCutoff = (screenHeight * 0.14f).toInt()
        val bottomTabCutoff = (screenHeight * 0.87f).toInt()

        var bestNode: UiNodeSnapshot? = null
        var bestScore = Int.MIN_VALUE

        for (node in nodes) {
            if (node.editable) continue
            if (node.bounds[1] > bottomTabCutoff) continue
            if (node.bounds[3] < topSearchCutoff) continue

            val textLower = node.text.trim().lowercase()
            val descLower = node.desc.trim().lowercase()
            val textMatches = textLower.contains(targetLower)
            val descMatches = descLower.contains(targetLower)
            if (!textMatches && !descMatches) continue

            // Ignore generic search bar prompts that echo the query
            val viewIdLower = node.viewId.orEmpty().lowercase()
            if (viewIdLower.contains("search_src_text") || viewIdLower.contains("search_input")) {
                continue
            }

            var score = 100
            if (textLower == targetLower) score += 400
            else if (textLower.startsWith("$targetLower ") || textLower.contains(" $targetLower ")) score += 250
            else if (textLower.startsWith(targetLower)) score += 180
            if (node.clickable) score += 120
            // Prefer shorter labels (contact name row over long chat message snippet)
            val labelLen = textLower.ifEmpty { descLower }.length
            score += (60 - labelLen).coerceAtLeast(0)
            // Slightly prefer rows higher in the list
            score += (100 - ((node.bounds[1].toFloat() / screenHeight.coerceAtLeast(1)) * 100).toInt())

            if (score > bestScore) {
                bestScore = score
                bestNode = node
            }
        }

        return bestNode
    }

    private fun findSearchBarNode(
        snapshot: UiScreenSnapshot,
        matcher: TargetMatcher?,
    ): UiNodeSnapshot? {
        val topCutoff = (snapshot.screenHeight * 0.30f).toInt()
        val upperNodes = snapshot.nodes.filter { it.bounds[1] <= topCutoff }

        // Prefer an already-open editable search field
        val editableSearch = upperNodes.firstOrNull { node ->
            val combined = "${node.text} ${node.desc} ${node.viewId.orEmpty()}".lowercase()
            node.editable && (combined.contains("search") || node.bounds[1] <= topCutoff)
        }
        if (editableSearch != null) return editableSearch

        return findBestMatch(
            nodes = upperNodes,
            matcher = matcher,
            screenWidth = snapshot.screenWidth,
            screenHeight = snapshot.screenHeight,
            excludeBottomNav = false,
        )
    }

    private fun findBestMatch(
        nodes: List<UiNodeSnapshot>,
        matcher: TargetMatcher?,
        screenWidth: Int,
        screenHeight: Int,
        excludeBottomNav: Boolean,
    ): UiNodeSnapshot? {
        if (matcher == null) return null
        val bottomCutoff = if (excludeBottomNav) (screenHeight * 0.87f).toInt() else Int.MAX_VALUE

        var bestNode: UiNodeSnapshot? = null
        var bestScore = Int.MIN_VALUE

        for (node in nodes) {
            if (matcher.excludeEditable && node.editable) continue
            if (node.bounds[1] > bottomCutoff) continue
            if (screenWidth > 0 && node.bounds[2] <= 0) continue

            val textLower = node.text.lowercase()
            val descLower = node.desc.lowercase()
            val viewIdLower = node.viewId.orEmpty().lowercase()

            val textHit = matcher.textContains.any { textLower.contains(it.lowercase()) }
            val descHit = matcher.descContains.any { descLower.contains(it.lowercase()) }
            val viewIdHit = matcher.viewIdContains.any { viewIdLower.contains(it.lowercase()) }

            if (!textHit && !descHit && !viewIdHit) continue

            var score = 0
            if (textHit) score += 200
            if (descHit) score += 180
            if (viewIdHit) score += 150
            if (matcher.editablePreferred && node.editable) score += 300
            if (matcher.clickablePreferred && node.clickable) score += 120
            // Exact text match bonus (e.g. "WhatsApp" over "WhatsApp Business")
            if (matcher.textContains.any { textLower == it.lowercase() }) score += 100
            if (matcher.descContains.any { descLower == it.lowercase() }) score += 80

            if (score > bestScore) {
                bestScore = score
                bestNode = node
            }
        }

        return bestNode
    }

    const val STEP_HOME_OPEN_DRAWER = "home_open_drawer"
    const val STEP_DRAWER_SCROLL = "drawer_scroll_for_whatsapp"
    const val STEP_DRAWER_TAP_WHATSAPP = "drawer_tap_whatsapp"
    const val STEP_TAP_CONTACT = "whatsapp_tap_contact"
    const val STEP_AUTOFILL_SEARCH = "whatsapp_autofill_search"
    const val STEP_TAP_FILTERED_CONTACT = "whatsapp_tap_filtered_contact"
    const val STEP_TAP_VIDEO_CALL = "whatsapp_tap_video_call"

    private enum class ScrollAxis {
        VERTICAL,
        HORIZONTAL,
    }

    private const val MIN_DRAWER_LABELS = 2
    private const val MIN_HOME_PAGE_LABELS = 2
    private const val MIN_ALPHABETICAL_LABELS = 4
    private const val MAX_APP_LABEL_LENGTH = 40
    private val NON_APP_LABELS = setOf(
        "search apps",
        "find apps",
        "all apps",
        "apps",
        "widgets",
        "recent",
        "recommended",
    )
}
