package com.example.sahayogi_sathi.engine

import com.example.sahayogi_sathi.model.GuideOverlayType
import com.example.sahayogi_sathi.model.GuideStep
import com.example.sahayogi_sathi.model.StepActionType
import com.example.sahayogi_sathi.model.TargetMatcher
import com.example.sahayogi_sathi.model.TaskFlow
import com.example.sahayogi_sathi.model.UiNodeSnapshot
import com.example.sahayogi_sathi.model.UiScreenSnapshot

data class RuleEngineState(
    val sawAppDrawer: Boolean = false,
    val searchAutofillAttempted: Boolean = false,
    val sawVideoCallButton: Boolean = false,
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

    private val KNOWN_LAUNCHER_PACKAGES = setOf(
        "com.mi.android.globallauncher", // Poco Launcher (Poco M2)
        "com.miui.home",                 // MIUI System Launcher
        "com.android.launcher",
        "com.android.launcher3",
        "com.google.android.apps.nexuslauncher",
        "com.sec.android.app.launcher",
    )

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
    ): RuleDecision {
        val pkg = snapshot.packageName
        if (pkg.isBlank()) {
            return RuleDecision.Waiting("Waiting for active screen…", updatedState = state)
        }

        // Case 1: Target app (WhatsApp)
        if (pkg == flow.targetPackage) {
            return evaluateWhatsApp(snapshot, flow, contactName.trim(), state)
        }

        // Case 2: Launcher (Home Screen or App Drawer)
        val isLauncher = pkg in launcherPackages || pkg in KNOWN_LAUNCHER_PACKAGES
        if (isLauncher) {
            return evaluateLauncher(snapshot, flow, state)
        }

        // Case 3: Unexpected app (Deviation recovery via LLM will be added in Milestone 4)
        return RuleDecision.Waiting(
            statusMessage = "Paused in $pkg. Return to Home or WhatsApp to continue.",
            updatedState = state,
        )
    }

    private fun evaluateLauncher(
        snapshot: UiScreenSnapshot,
        flow: TaskFlow,
        state: RuleEngineState,
    ): RuleDecision {
        // Step 3: If WhatsApp icon is already visible anywhere on Home or App Drawer, highlight it!
        val tapWhatsAppStep = flow.stepById(STEP_DRAWER_TAP_WHATSAPP)
        if (tapWhatsAppStep != null) {
            val whatsAppNode = findBestMatch(
                nodes = snapshot.nodes,
                matcher = tapWhatsAppStep.targetMatcher,
                screenWidth = snapshot.screenWidth,
                screenHeight = snapshot.screenHeight,
                excludeBottomNav = false,
            )
            if (whatsAppNode != null) {
                return RuleDecision.ShowGuide(
                    step = tapWhatsAppStep,
                    targetNode = whatsAppNode,
                    overlayType = tapWhatsAppStep.overlayType,
                    speakText = tapWhatsAppStep.instructionText,
                    updatedState = state,
                )
            }
        }

        // Distinguish App Drawer vs Home Screen
        val looksLikeAppDrawer = state.sawAppDrawer || detectAppDrawer(snapshot)
        if (looksLikeAppDrawer) {
            val scrollStep = flow.stepById(STEP_DRAWER_SCROLL)
                ?: return RuleDecision.Waiting("Scroll down to find WhatsApp.", updatedState = state)
            return RuleDecision.ShowGuide(
                step = scrollStep,
                targetNode = null,
                overlayType = scrollStep.overlayType,
                speakText = scrollStep.instructionText,
                updatedState = state.copy(sawAppDrawer = true),
            )
        }

        // Step 1: Home Screen -> Swipe up
        val homeStep = flow.stepById(STEP_HOME_OPEN_DRAWER)
            ?: return RuleDecision.Waiting("Swipe up to open apps.", updatedState = state)
        return RuleDecision.ShowGuide(
            step = homeStep,
            targetNode = null,
            overlayType = homeStep.overlayType,
            speakText = homeStep.instructionText,
            updatedState = state,
        )
    }

    private fun evaluateWhatsApp(
        snapshot: UiScreenSnapshot,
        flow: TaskFlow,
        contactName: String,
        state: RuleEngineState,
    ): RuleDecision {
        // Check if video call has already started after user tapped the Video Call button
        if (state.sawVideoCallButton && isActiveCallScreen(snapshot)) {
            return RuleDecision.Completed(
                speakText = "Great job! You started a video call with $contactName.",
                updatedState = state,
            )
        }

        // Step 5: Inside the chat screen -> Highlight Video Call button at top right
        val videoCallStep = flow.stepById(STEP_TAP_VIDEO_CALL)
        val videoCallNode = findVideoCallButton(snapshot, videoCallStep?.targetMatcher)
        if (videoCallNode != null && videoCallStep != null) {
            return RuleDecision.ShowGuide(
                step = videoCallStep,
                targetNode = videoCallNode,
                overlayType = videoCallStep.overlayType,
                speakText = videoCallStep.instructionText,
                updatedState = state.copy(sawVideoCallButton = true),
            )
        }

        // Detect whether search is currently active with the contact name typed in
        val searchActive = snapshot.nodes.any { node ->
            node.editable && node.text.contains(contactName, ignoreCase = true)
        }

        // Step 4a / 4b-followup: Look for contact row in WhatsApp Chats or filtered Search results
        val tapContactStep = if (searchActive || state.searchAutofillAttempted) {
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
            return RuleDecision.ShowGuide(
                step = tapContactStep,
                targetNode = contactNode,
                overlayType = tapContactStep.overlayType,
                speakText = tapContactStep.instructionText,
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
                speakText = "I could not find $contactName in WhatsApp. Please check the spelling.",
                updatedState = state,
            )
        }

        // Step 4b: Contact not visible -> Highlight search bar & autofill contactName
        val autofillStep = flow.stepById(STEP_AUTOFILL_SEARCH)
        val searchBarNode = findSearchBarNode(snapshot, autofillStep?.targetMatcher)
        if (searchBarNode != null && autofillStep != null) {
            if (!state.searchAutofillAttempted && !searchActive) {
                return RuleDecision.ShowGuide(
                    step = autofillStep,
                    targetNode = searchBarNode,
                    overlayType = autofillStep.overlayType,
                    speakText = autofillStep.instructionText,
                    shouldAutofill = autofillStep.actionType == StepActionType.AUTOFILL_SEARCH,
                    autofillQuery = autofillStep.autofillQuery ?: contactName,
                    updatedState = state.copy(searchAutofillAttempted = true),
                )
            }
            if (searchActive) {
                return RuleDecision.Waiting(
                    statusMessage = "Waiting for $contactName in filtered search results…",
                    updatedState = state,
                )
            }
            // Autofill was already attempted once and search isn't filled yet -> keep highlight gently
            return RuleDecision.ShowGuide(
                step = autofillStep,
                targetNode = searchBarNode,
                overlayType = GuideOverlayType.HIGHLIGHT_RECT,
                speakText = "Tap the blinking search bar to search for $contactName.",
                shouldAutofill = false,
                updatedState = state,
            )
        }

        return RuleDecision.Waiting(
            statusMessage = "Looking for $contactName or the search bar in WhatsApp…",
            updatedState = state,
        )
    }

    private fun detectAppDrawer(snapshot: UiScreenSnapshot): Boolean {
        val hasDrawerSearch = snapshot.nodes.any { node ->
            val combined = "${node.text} ${node.desc} ${node.viewId.orEmpty()}".lowercase()
            combined.contains("search apps") ||
                combined.contains("find apps") ||
                combined.contains("app_drawer") ||
                (combined.contains("search") && node.editable)
        }
        if (hasDrawerSearch) return true

        val hasScrollableContainer = snapshot.nodes.any { it.scrollable }
        val appLabelCount = snapshot.nodes.count { node ->
            node.text.length in 2..20 &&
                !node.text.contains(':') && // ignore clocks
                (node.clickable || node.desc.isNotBlank())
        }
        return hasScrollableContainer && appLabelCount >= 8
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
}
