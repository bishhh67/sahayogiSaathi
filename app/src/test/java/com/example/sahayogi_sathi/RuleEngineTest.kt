package com.example.sahayogi_sathi

import com.example.sahayogi_sathi.engine.RuleDecision
import com.example.sahayogi_sathi.engine.RuleEngine
import com.example.sahayogi_sathi.engine.RuleEngineState
import com.example.sahayogi_sathi.model.GuideOverlayType
import com.example.sahayogi_sathi.model.GuideStep
import com.example.sahayogi_sathi.model.ScrollAction
import com.example.sahayogi_sathi.model.StepActionType
import com.example.sahayogi_sathi.model.TargetMatcher
import com.example.sahayogi_sathi.model.TaskFlow
import com.example.sahayogi_sathi.model.UiNodeSnapshot
import com.example.sahayogi_sathi.model.UiScreenSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleEngineTest {

    private val launchers = setOf("com.mi.android.globallauncher")
    private val contact = "Kevin"

    private val flow = TaskFlow(
        id = "whatsapp_video_call",
        title = "Video Call on WhatsApp",
        targetPackage = "com.whatsapp",
        steps = listOf(
            GuideStep(
                id = RuleEngine.STEP_HOME_OPEN_DRAWER,
                expectedScreen = "HOME",
                overlayType = GuideOverlayType.SWIPE_UP,
                actionType = StepActionType.WAIT_FOR_USER,
                instructionText = "Swipe up from the bottom of the screen to open your apps.",
            ),
            GuideStep(
                id = RuleEngine.STEP_DRAWER_SCROLL,
                expectedScreen = "APP_DRAWER",
                overlayType = GuideOverlayType.SCROLL_DOWN,
                actionType = StepActionType.WAIT_FOR_USER,
                instructionText = "Scroll down a little more to find WhatsApp.",
            ),
            GuideStep(
                id = RuleEngine.STEP_DRAWER_TAP_WHATSAPP,
                expectedScreen = "APP_DRAWER",
                overlayType = GuideOverlayType.HIGHLIGHT_RECT,
                actionType = StepActionType.WAIT_FOR_USER,
                targetMatcher = TargetMatcher(
                    textContains = listOf("WhatsApp"),
                    descContains = listOf("WhatsApp"),
                    clickablePreferred = true,
                ),
                instructionText = "Tap the green WhatsApp icon that is blinking.",
            ),
            GuideStep(
                id = RuleEngine.STEP_TAP_CONTACT,
                expectedScreen = "WHATSAPP_CHATS",
                overlayType = GuideOverlayType.HIGHLIGHT_RECT,
                actionType = StepActionType.WAIT_FOR_USER,
                targetMatcher = TargetMatcher(
                    textContains = listOf(contact),
                    descContains = listOf(contact),
                    clickablePreferred = true,
                    excludeEditable = true,
                ),
                instructionText = "Tap on $contact's name in the list.",
            ),
            GuideStep(
                id = RuleEngine.STEP_AUTOFILL_SEARCH,
                expectedScreen = "WHATSAPP_CHATS",
                overlayType = GuideOverlayType.HIGHLIGHT_RECT,
                actionType = StepActionType.AUTOFILL_SEARCH,
                targetMatcher = TargetMatcher(
                    editablePreferred = true,
                    textContains = listOf("Ask Meta AI or Search", "Search"),
                    descContains = listOf("Search"),
                    viewIdContains = listOf("search"),
                ),
                autofillQuery = contact,
                instructionText = "$contact isn't at the top, so I'll type $contact's name in the search bar for you.",
            ),
            GuideStep(
                id = RuleEngine.STEP_TAP_FILTERED_CONTACT,
                expectedScreen = "WHATSAPP_SEARCH_RESULTS",
                overlayType = GuideOverlayType.HIGHLIGHT_RECT,
                actionType = StepActionType.WAIT_FOR_USER,
                targetMatcher = TargetMatcher(
                    textContains = listOf(contact),
                    descContains = listOf(contact),
                    clickablePreferred = true,
                    excludeEditable = true,
                ),
                instructionText = "Great! Now tap on $contact's name.",
            ),
            GuideStep(
                id = RuleEngine.STEP_TAP_VIDEO_CALL,
                expectedScreen = "WHATSAPP_CHAT",
                overlayType = GuideOverlayType.HIGHLIGHT_RECT,
                actionType = StepActionType.WAIT_FOR_USER,
                targetMatcher = TargetMatcher(
                    textContains = listOf("Video call"),
                    descContains = listOf("Video call", "Video"),
                    viewIdContains = listOf("video_call"),
                    clickablePreferred = true,
                ),
                instructionText = "Now tap the video call button at the top right to call $contact.",
            ),
        ),
    )

    @Test
    fun step1_homeScreen_showsSwipeUp() {
        val snapshot = UiScreenSnapshot(
            packageName = "com.mi.android.globallauncher",
            screenWidth = 1080,
            screenHeight = 2340,
            nodes = listOf(
                node(1, "12:30", "", true, false, intArrayOf(100, 200, 500, 320)),
                node(2, "Phone", "Phone", true, false, intArrayOf(80, 2000, 260, 2180)),
            ),
        )
        val decision = RuleEngine.evaluate(snapshot, flow, contact, launchers, RuleEngineState())
        assertTrue(decision is RuleDecision.ShowGuide)
        decision as RuleDecision.ShowGuide
        assertEquals(RuleEngine.STEP_HOME_OPEN_DRAWER, decision.step.id)
        assertEquals(GuideOverlayType.SWIPE_UP, decision.overlayType)
    }

    @Test
    fun step2_appDrawerWithoutWhatsApp_showsScrollDown() {
        val snapshot = UiScreenSnapshot(
            packageName = "com.mi.android.globallauncher",
            screenWidth = 1080,
            screenHeight = 2340,
            nodes = listOf(
                node(1, "Search apps", "Search apps", true, true, intArrayOf(60, 120, 1020, 230)),
                node(2, "Calculator", "", true, false, intArrayOf(80, 400, 260, 600)),
            ),
        )
        val decision = RuleEngine.evaluate(snapshot, flow, contact, launchers, RuleEngineState())
        assertTrue(decision is RuleDecision.ShowGuide)
        decision as RuleDecision.ShowGuide
        assertEquals(RuleEngine.STEP_DRAWER_SCROLL, decision.step.id)
        assertEquals(GuideOverlayType.SCROLL_DOWN, decision.overlayType)
        assertTrue(decision.updatedState.sawAppDrawer)
    }

    @Test
    fun alphabeticalVerticalDrawer_swipesUpWhenWhatsAppFollowsVisibleNames() {
        val snapshot = launcherSnapshot(
            nodes = listOf(
                node(1, "Search apps", "", true, true, intArrayOf(0, 0, 800, 100)),
                scrollContainer(2, ScrollAction.UP, ScrollAction.DOWN, ScrollAction.FORWARD, ScrollAction.BACKWARD),
                node(3, "Calculator", "", true, false, intArrayOf(0, 120, 200, 260)),
                node(4, "Camera", "", true, false, intArrayOf(200, 120, 400, 260)),
                node(5, "Clock", "", true, false, intArrayOf(400, 120, 600, 260)),
                node(6, "Contacts", "", true, false, intArrayOf(600, 120, 800, 260)),
            ),
        )

        val decision = RuleEngine.evaluate(snapshot, flow, contact, launchers, RuleEngineState())

        assertTrue(decision is RuleDecision.ShowGuide)
        decision as RuleDecision.ShowGuide
        assertEquals(GuideOverlayType.SCROLL_DOWN, decision.overlayType)
        assertTrue(decision.speakText.contains("Swipe up"))
    }

    @Test
    fun alphabeticalVerticalDrawer_swipesDownWhenWhatsAppPrecedesVisibleNames() {
        val snapshot = launcherSnapshot(
            nodes = listOf(
                node(1, "Search apps", "", true, true, intArrayOf(0, 0, 800, 100)),
                scrollContainer(2, ScrollAction.UP, ScrollAction.DOWN, ScrollAction.FORWARD, ScrollAction.BACKWARD),
                node(3, "Xender", "", true, false, intArrayOf(0, 120, 200, 260)),
                node(4, "YouTube", "", true, false, intArrayOf(200, 120, 400, 260)),
                node(5, "Zoom", "", true, false, intArrayOf(400, 120, 600, 260)),
                node(6, "Zoomer", "", true, false, intArrayOf(600, 120, 800, 260)),
            ),
        )

        val decision = RuleEngine.evaluate(snapshot, flow, contact, launchers, RuleEngineState())

        assertTrue(decision is RuleDecision.ShowGuide)
        decision as RuleDecision.ShowGuide
        assertEquals(GuideOverlayType.SCROLL_UP, decision.overlayType)
        assertTrue(decision.speakText.contains("Swipe down"))
    }

    @Test
    fun appDrawerSearch_prefersVerticalScrollingOverPageActions() {
        val snapshot = launcherSnapshot(
            nodes = listOf(
                node(1, "Search apps", "", true, true, intArrayOf(0, 0, 800, 100)),
                scrollContainer(
                    2,
                    ScrollAction.UP,
                    ScrollAction.DOWN,
                    ScrollAction.PAGE_LEFT,
                    ScrollAction.PAGE_RIGHT,
                ),
                node(3, "Calculator", "", true, false, intArrayOf(0, 120, 200, 260)),
                node(4, "Camera", "", true, false, intArrayOf(200, 120, 400, 260)),
                node(5, "Clock", "", true, false, intArrayOf(400, 120, 600, 260)),
                node(6, "Contacts", "", true, false, intArrayOf(600, 120, 800, 260)),
            ),
        )

        val decision = RuleEngine.evaluate(snapshot, flow, contact, launchers, RuleEngineState())

        assertTrue(decision is RuleDecision.ShowGuide)
        decision as RuleDecision.ShowGuide
        assertEquals(GuideOverlayType.SCROLL_DOWN, decision.overlayType)
    }

    @Test
    fun verticalDrawer_reversesAtEndAndKeepsReverseDirection() {
        val initialNodes = listOf(
            node(1, "Search apps", "", true, true, intArrayOf(0, 0, 800, 100)),
            scrollContainer(2, ScrollAction.UP, ScrollAction.DOWN),
            node(3, "Calculator", "", true, false, intArrayOf(0, 120, 200, 260)),
            node(4, "Camera", "", true, false, intArrayOf(200, 120, 400, 260)),
            node(5, "Clock", "", true, false, intArrayOf(400, 120, 600, 260)),
            node(6, "Contacts", "", true, false, intArrayOf(600, 120, 800, 260)),
        )
        val initial = RuleEngine.evaluate(
            launcherSnapshot(initialNodes),
            flow,
            contact,
            launchers,
            RuleEngineState(),
        ) as RuleDecision.ShowGuide
        val atEnd = RuleEngine.evaluate(
            launcherSnapshot(initialNodes, isScrollEvent = true),
            flow,
            contact,
            launchers,
            initial.updatedState,
        ) as RuleDecision.ShowGuide

        assertEquals(GuideOverlayType.SCROLL_UP, atEnd.overlayType)

        val movedDown = launcherSnapshot(
            nodes = initialNodes.map { node ->
                if (node.id in 3..6) {
                    node.copy(bounds = node.bounds.copyOf().apply {
                        this[1] += 40
                        this[3] += 40
                    })
                } else {
                    node
                }
            },
            isScrollEvent = true,
        )
        val afterReverseMove = RuleEngine.evaluate(
            movedDown,
            flow,
            contact,
            launchers,
            atEnd.updatedState,
        ) as RuleDecision.ShowGuide

        assertEquals(GuideOverlayType.SCROLL_UP, afterReverseMove.overlayType)
        assertTrue(afterReverseMove.speakText.contains("Swipe down"))

        val secondEnd = RuleEngine.evaluate(
            movedDown.copy(isScrollEvent = true),
            flow,
            contact,
            launchers,
            afterReverseMove.updatedState,
        )
        assertTrue(secondEnd is RuleDecision.Waiting)
    }

    @Test
    fun observedHorizontalScroll_returnsFromDrawerToHomePaging() {
        val snapshot = launcherSnapshot(
            nodes = listOf(
                node(1, "Camera", "", true, false, intArrayOf(0, 200, 200, 360)),
                node(2, "Photos", "", true, false, intArrayOf(220, 200, 420, 360)),
            ),
            isScrollEvent = true,
            scrollDeltaX = 24,
        )

        val decision = RuleEngine.evaluate(
            snapshot,
            flow,
            contact,
            launchers,
            RuleEngineState(sawAppDrawer = true),
        )

        assertTrue(decision is RuleDecision.ShowGuide)
        decision as RuleDecision.ShowGuide
        assertEquals(GuideOverlayType.SWIPE_LEFT, decision.overlayType)
        assertFalse(decision.updatedState.sawAppDrawer)
    }

    @Test
    fun horizontalHomePages_useSwipeLeftAndReverseAtEnd() {
        val nodes = listOf(
            scrollContainer(1, ScrollAction.PAGE_LEFT, ScrollAction.PAGE_RIGHT),
            node(2, "Weather", "", true, false, intArrayOf(0, 200, 200, 360)),
            node(3, "Camera", "", true, false, intArrayOf(220, 200, 420, 360)),
        )
        val first = RuleEngine.evaluate(
            launcherSnapshot(nodes),
            flow,
            contact,
            launchers,
            RuleEngineState(),
        )
        assertTrue(first is RuleDecision.ShowGuide)
        first as RuleDecision.ShowGuide
        assertEquals(GuideOverlayType.SWIPE_LEFT, first.overlayType)

        val atEnd = RuleEngine.evaluate(
            launcherSnapshot(nodes, isScrollEvent = true),
            flow,
            contact,
            launchers,
            first.updatedState,
        )

        assertTrue(atEnd is RuleDecision.ShowGuide)
        atEnd as RuleDecision.ShowGuide
        assertEquals(GuideOverlayType.SWIPE_RIGHT, atEnd.overlayType)
    }

    @Test
    fun horizontalHomePages_correctDirectionFromObservedMovement() {
        val firstNodes = listOf(
            scrollContainer(1, ScrollAction.PAGE_LEFT, ScrollAction.PAGE_RIGHT),
            node(2, "Weather", "", true, false, intArrayOf(300, 200, 500, 360)),
            node(3, "Camera", "", true, false, intArrayOf(520, 200, 720, 360)),
        )
        val first = RuleEngine.evaluate(
            launcherSnapshot(firstNodes),
            flow,
            contact,
            launchers,
            RuleEngineState(),
        ) as RuleDecision.ShowGuide

        val movedRight = launcherSnapshot(
            nodes = listOf(
                scrollContainer(1, ScrollAction.PAGE_LEFT, ScrollAction.PAGE_RIGHT),
                node(2, "Weather", "", true, false, intArrayOf(340, 200, 540, 360)),
                node(3, "Camera", "", true, false, intArrayOf(560, 200, 760, 360)),
            ),
            isScrollEvent = true,
        )
        val decision = RuleEngine.evaluate(movedRight, flow, contact, launchers, first.updatedState)

        assertTrue(decision is RuleDecision.ShowGuide)
        decision as RuleDecision.ShowGuide
        assertEquals(GuideOverlayType.SWIPE_RIGHT, decision.overlayType)
        assertTrue(decision.speakText.contains("Swipe right"))
    }

    @Test
    fun noDrawerHomePageAfterOpenDrawerAttempt_usesHorizontalPaging() {
        val snapshot = launcherSnapshot(
            nodes = listOf(
                node(1, "Camera", "", true, false, intArrayOf(0, 200, 200, 360)),
                node(2, "Photos", "", true, false, intArrayOf(220, 200, 420, 360)),
            ),
        )

        val decision = RuleEngine.evaluate(
            snapshot,
            flow,
            contact,
            launchers,
            RuleEngineState(homeSwipeAttempted = true),
        )

        assertTrue(decision is RuleDecision.ShowGuide)
        decision as RuleDecision.ShowGuide
        assertEquals(GuideOverlayType.SWIPE_LEFT, decision.overlayType)
    }

    @Test
    fun step3_appDrawerWithWhatsApp_highlightsIcon() {
        val snapshot = UiScreenSnapshot(
            packageName = "com.mi.android.globallauncher",
            screenWidth = 1080,
            screenHeight = 2340,
            nodes = listOf(
                node(1, "WhatsApp", "WhatsApp", true, false, intArrayOf(500, 900, 720, 1120)),
            ),
        )
        val decision = RuleEngine.evaluate(snapshot, flow, contact, launchers, RuleEngineState(sawAppDrawer = true))
        assertTrue(decision is RuleDecision.ShowGuide)
        decision as RuleDecision.ShowGuide
        assertEquals(RuleEngine.STEP_DRAWER_TAP_WHATSAPP, decision.step.id)
        assertEquals(1, decision.targetNode?.id)
    }

    @Test
    fun step4a_whatsAppContactVisible_highlightsContactDirectly() {
        val snapshot = UiScreenSnapshot(
            packageName = "com.whatsapp",
            screenWidth = 1080,
            screenHeight = 2340,
            nodes = listOf(
                node(1, "Ask Meta AI or Search", "Search", true, false, intArrayOf(40, 220, 1040, 340), viewId = "com.whatsapp:id/my_search_bar"),
                node(2, "Kevin", "", true, false, intArrayOf(180, 420, 960, 540)),
            ),
        )
        val decision = RuleEngine.evaluate(snapshot, flow, contact, launchers, RuleEngineState())
        assertTrue(decision is RuleDecision.ShowGuide)
        decision as RuleDecision.ShowGuide
        assertEquals(RuleEngine.STEP_TAP_CONTACT, decision.step.id)
        assertFalse(decision.shouldAutofill)
        assertEquals(2, decision.targetNode?.id)
    }

    @Test
    fun step4b_whatsAppContactMissing_triggersSearchAutofillThenResumes() {
        val listSnapshot = UiScreenSnapshot(
            packageName = "com.whatsapp",
            screenWidth = 1080,
            screenHeight = 2340,
            nodes = listOf(
                node(1, "Ask Meta AI or Search", "Search", true, false, intArrayOf(40, 220, 1040, 340), viewId = "com.whatsapp:id/my_search_bar"),
                node(2, "Mom", "", true, false, intArrayOf(180, 420, 960, 540)),
            ),
        )
        val autofillDecision = RuleEngine.evaluate(listSnapshot, flow, contact, launchers, RuleEngineState())
        assertTrue(autofillDecision is RuleDecision.ShowGuide)
        autofillDecision as RuleDecision.ShowGuide
        assertEquals(RuleEngine.STEP_AUTOFILL_SEARCH, autofillDecision.step.id)
        assertTrue(autofillDecision.shouldAutofill)
        assertEquals("Kevin", autofillDecision.autofillQuery)

        // After autofill, editable search box contains "Kevin" and filtered row appears
        val filteredSnapshot = UiScreenSnapshot(
            packageName = "com.whatsapp",
            screenWidth = 1080,
            screenHeight = 2340,
            nodes = listOf(
                node(1, "Kevin", "Search", true, true, intArrayOf(140, 120, 940, 220), viewId = "com.whatsapp:id/search_input"),
                node(2, "Kevin", "", true, false, intArrayOf(180, 420, 960, 540)),
            ),
        )
        val resumeDecision = RuleEngine.evaluate(
            filteredSnapshot,
            flow,
            contact,
            launchers,
            autofillDecision.updatedState,
        )
        assertTrue(resumeDecision is RuleDecision.ShowGuide)
        resumeDecision as RuleDecision.ShowGuide
        assertEquals(RuleEngine.STEP_TAP_FILTERED_CONTACT, resumeDecision.step.id)
        assertEquals(2, resumeDecision.targetNode?.id) // Must NOT highlight editable node #1
    }

    @Test
    fun autofillCanRetryAfterAnActiveSearchIsClosedWithoutFindingContact() {
        val activeSearch = UiScreenSnapshot(
            packageName = "com.whatsapp",
            screenWidth = 1080,
            screenHeight = 2340,
            nodes = listOf(
                node(
                    1,
                    "Kevin",
                    "Search",
                    clickable = true,
                    editable = true,
                    bounds = intArrayOf(40, 220, 1040, 340),
                    viewId = "com.whatsapp:id/search_input",
                ),
            ),
        )
        val waiting = RuleEngine.evaluate(
            activeSearch,
            flow,
            contact,
            launchers,
            RuleEngineState(searchAutofillAttempted = true),
        )

        assertTrue(waiting is RuleDecision.Waiting)
        val waitingState = (waiting as RuleDecision.Waiting).updatedState
        assertFalse(waitingState.searchAutofillAttempted)

        val reopenedChats = UiScreenSnapshot(
            packageName = "com.whatsapp",
            screenWidth = 1080,
            screenHeight = 2340,
            nodes = listOf(
                node(1, "Ask Meta AI or Search", "Search", true, false, intArrayOf(40, 220, 1040, 340), viewId = "com.whatsapp:id/my_search_bar"),
                node(2, "Mom", "", true, false, intArrayOf(180, 420, 960, 540)),
            ),
        )
        val retried = RuleEngine.evaluate(
            reopenedChats,
            flow,
            contact,
            launchers,
            waitingState,
        )

        assertTrue(retried is RuleDecision.ShowGuide)
        assertTrue((retried as RuleDecision.ShowGuide).shouldAutofill)
    }

    @Test
    fun step5_whatsAppChatScreen_highlightsVideoCallAndCompletes() {
        val chatSnapshot = UiScreenSnapshot(
            packageName = "com.whatsapp",
            screenWidth = 1080,
            screenHeight = 2340,
            nodes = listOf(
                node(1, "Kevin", "", true, false, intArrayOf(180, 100, 560, 200)),
                node(2, "", "Video call", true, false, intArrayOf(760, 90, 880, 210), viewId = "com.whatsapp:id/menuitem_video_call"),
                node(3, "Message", "", true, true, intArrayOf(120, 2100, 860, 2240)),
            ),
        )
        val decision = RuleEngine.evaluate(chatSnapshot, flow, contact, launchers, RuleEngineState())
        assertTrue(decision is RuleDecision.ShowGuide)
        decision as RuleDecision.ShowGuide
        assertEquals(RuleEngine.STEP_TAP_VIDEO_CALL, decision.step.id)
        assertNotNull(decision.targetNode)
        assertEquals(2, decision.targetNode?.id)

        val callSnapshot = UiScreenSnapshot(
            packageName = "com.whatsapp",
            screenWidth = 1080,
            screenHeight = 2340,
            nodes = listOf(
                node(1, "Ringing…", "", false, false, intArrayOf(300, 300, 780, 380)),
                node(2, "", "End call", true, false, intArrayOf(460, 2000, 620, 2160)),
            ),
        )
        val done = RuleEngine.evaluate(callSnapshot, flow, contact, launchers, decision.updatedState)
        assertTrue(done is RuleDecision.Completed)
    }

    private fun node(
        id: Int,
        text: String,
        desc: String,
        clickable: Boolean,
        editable: Boolean,
        bounds: IntArray,
        viewId: String? = null,
        scrollable: Boolean = false,
        scrollActions: Set<ScrollAction> = emptySet(),
    ) = UiNodeSnapshot(
        id = id,
        text = text,
        desc = desc,
        className = if (editable) "EditText" else "TextView",
        clickable = clickable,
        editable = editable,
        bounds = bounds,
        scrollable = scrollable,
        viewId = viewId,
        scrollActions = scrollActions,
    )

    private fun scrollContainer(id: Int, vararg actions: ScrollAction) = node(
        id = id,
        text = "",
        desc = "",
        clickable = false,
        editable = false,
        bounds = intArrayOf(0, 100, 1080, 2200),
        scrollable = true,
        scrollActions = actions.toSet(),
    )

    private fun launcherSnapshot(
        nodes: List<UiNodeSnapshot>,
        isScrollEvent: Boolean = false,
        scrollDeltaX: Int = 0,
        scrollDeltaY: Int = 0,
    ) = UiScreenSnapshot(
        packageName = "com.mi.android.globallauncher",
        screenWidth = 1080,
        screenHeight = 2340,
        nodes = nodes,
        isScrollEvent = isScrollEvent,
        scrollDeltaX = scrollDeltaX,
        scrollDeltaY = scrollDeltaY,
    )
}
