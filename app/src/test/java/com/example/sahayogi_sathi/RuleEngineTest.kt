package com.example.sahayogi_sathi

import com.example.sahayogi_sathi.engine.RuleDecision
import com.example.sahayogi_sathi.engine.RuleEngine
import com.example.sahayogi_sathi.engine.RuleEngineState
import com.example.sahayogi_sathi.model.GuideOverlayType
import com.example.sahayogi_sathi.model.GuideStep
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
    ) = UiNodeSnapshot(
        id = id,
        text = text,
        desc = desc,
        className = if (editable) "EditText" else "TextView",
        clickable = clickable,
        editable = editable,
        bounds = bounds,
        viewId = viewId,
    )
}
