package com.example.sahayogi_sathi

import com.example.sahayogi_sathi.engine.GuideSpeech
import com.example.sahayogi_sathi.engine.RuleDecision
import com.example.sahayogi_sathi.engine.YouTubeGuideFlow
import com.example.sahayogi_sathi.engine.YouTubeGuideState
import com.example.sahayogi_sathi.model.GuideOverlayType
import com.example.sahayogi_sathi.model.GuideStep
import com.example.sahayogi_sathi.model.StepActionType
import com.example.sahayogi_sathi.model.TargetMatcher
import com.example.sahayogi_sathi.model.TaskFlow
import com.example.sahayogi_sathi.model.UiNodeSnapshot
import com.example.sahayogi_sathi.model.UiScreenSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeGuideFlowTest {

    private val testFlow = TaskFlow(
        id = "youtube_search_play",
        title = "Play on YouTube",
        targetPackage = YouTubeGuideFlow.YOUTUBE_PACKAGE,
        steps = listOf(
            GuideStep(
                id = YouTubeGuideFlow.STEP_HOME_OPEN_DRAWER,
                expectedScreen = "HOME",
                overlayType = GuideOverlayType.SWIPE_UP,
                actionType = StepActionType.WAIT_FOR_USER,
                instructionText = "Swipe up to open apps.",
            ),
            GuideStep(
                id = YouTubeGuideFlow.STEP_DRAWER_SCROLL_YOUTUBE,
                expectedScreen = "APP_DRAWER",
                overlayType = GuideOverlayType.SCROLL_DOWN,
                actionType = StepActionType.WAIT_FOR_USER,
                instructionText = "Scroll to find YouTube.",
            ),
            GuideStep(
                id = YouTubeGuideFlow.STEP_DRAWER_TAP_YOUTUBE,
                expectedScreen = "APP_DRAWER",
                overlayType = GuideOverlayType.HIGHLIGHT_RECT,
                actionType = StepActionType.WAIT_FOR_USER,
                targetMatcher = TargetMatcher(
                    textContains = listOf("YouTube"),
                    descContains = listOf("YouTube"),
                    clickablePreferred = true,
                ),
                instructionText = "Tap YouTube.",
            ),
            GuideStep(
                id = YouTubeGuideFlow.STEP_TAP_SEARCH,
                expectedScreen = "YOUTUBE_HOME",
                overlayType = GuideOverlayType.HIGHLIGHT_RECT,
                actionType = StepActionType.WAIT_FOR_USER,
                instructionText = "Tap Search.",
            ),
            GuideStep(
                id = YouTubeGuideFlow.STEP_AUTOFILL_SEARCH,
                expectedScreen = "YOUTUBE_SEARCH_INPUT",
                overlayType = GuideOverlayType.HIGHLIGHT_RECT,
                actionType = StepActionType.AUTOFILL_SEARCH,
                instructionText = "Typing bhajan.",
            ),
            GuideStep(
                id = YouTubeGuideFlow.STEP_TAP_SUGGESTION,
                expectedScreen = "YOUTUBE_SEARCH_SUGGESTIONS",
                overlayType = GuideOverlayType.HIGHLIGHT_RECT,
                actionType = StepActionType.WAIT_FOR_USER,
                instructionText = "Tap bhajan suggestion.",
            ),
            GuideStep(
                id = YouTubeGuideFlow.STEP_TAP_FIRST_RESULT,
                expectedScreen = "YOUTUBE_SEARCH_RESULTS",
                overlayType = GuideOverlayType.HIGHLIGHT_RECT,
                actionType = StepActionType.WAIT_FOR_USER,
                instructionText = "Tap top video.",
            ),
        ),
    )

    @Test
    fun guidesUserFromHomeScreenToOpenAppsInNepali() {
        val homeSnapshot = UiScreenSnapshot(
            packageName = "com.miui.home",
            screenWidth = 1080,
            screenHeight = 2340,
            nodes = listOf(
                node(1, text = "Clock", desc = "Clock", clickable = true, bounds = intArrayOf(60, 200, 260, 400)),
            ),
        )

        val decision = YouTubeGuideFlow.evaluate(
            snapshot = homeSnapshot,
            flow = testFlow,
            query = "bhajan",
            state = YouTubeGuideState(),
            launcherPackages = setOf("com.miui.home"),
            preferNepali = true,
        )

        assertTrue(decision is RuleDecision.ShowGuide)
        decision as RuleDecision.ShowGuide
        assertEquals(YouTubeGuideFlow.STEP_HOME_OPEN_DRAWER, decision.step.id)
        assertEquals(GuideOverlayType.SWIPE_UP, decision.overlayType)
        assertTrue(decision.speakText.any { it in '\u0900'..'\u097F' })
        // homeSwipeAttempted must NOT flip youtubeSearchSubmitted!
        assertFalse(decision.updatedState.youtubeSearchSubmitted)
    }

    @Test
    fun highlightsYouTubeIconOnLauncherInNepali() {
        val drawerSnapshot = UiScreenSnapshot(
            packageName = "com.miui.home",
            screenWidth = 1080,
            screenHeight = 2340,
            nodes = listOf(
                node(1, text = "Camera", desc = "Camera", clickable = true, bounds = intArrayOf(60, 400, 260, 600)),
                node(2, text = "YouTube", desc = "YouTube", clickable = true, bounds = intArrayOf(300, 400, 500, 600)),
            ),
        )

        val decision = YouTubeGuideFlow.evaluate(
            snapshot = drawerSnapshot,
            flow = testFlow,
            query = "bhajan",
            state = YouTubeGuideState(),
            launcherPackages = setOf("com.miui.home"),
            preferNepali = true,
        )

        assertTrue(decision is RuleDecision.ShowGuide)
        decision as RuleDecision.ShowGuide
        assertEquals(YouTubeGuideFlow.STEP_DRAWER_TAP_YOUTUBE, decision.step.id)
        assertEquals(2, decision.targetNode?.id)
        assertTrue(decision.speakText.contains("चम्किरहेको"))
        assertTrue(decision.speakText.contains("युट्युब"))
    }

    @Test
    fun highlightsTopRightSearchButtonOnYouTubeHome() {
        val snapshot = UiScreenSnapshot(
            packageName = YouTubeGuideFlow.YOUTUBE_PACKAGE,
            screenWidth = 1080,
            screenHeight = 2340,
            nodes = listOf(
                node(1, text = "YouTube", desc = "YouTube", bounds = intArrayOf(30, 100, 320, 180)),
                node(2, text = "", desc = "Search", viewId = "com.google.android.youtube:id/menu_item_1", clickable = true, bounds = intArrayOf(820, 96, 940, 200)),
                node(3, text = "Home", desc = "Home", clickable = true, bounds = intArrayOf(0, 2150, 216, 2320)),
            ),
        )

        val decision = YouTubeGuideFlow.evaluate(snapshot, testFlow, "bhajan", YouTubeGuideState())

        assertTrue(decision is RuleDecision.ShowGuide)
        decision as RuleDecision.ShowGuide
        assertEquals(YouTubeGuideFlow.STEP_TAP_SEARCH, decision.step.id)
        assertEquals(2, decision.targetNode?.id)
    }

    @Test
    fun requestsAutofillWhenEditableSearchBoxIsOpen() {
        val snapshot = UiScreenSnapshot(
            packageName = YouTubeGuideFlow.YOUTUBE_PACKAGE,
            screenWidth = 1080,
            screenHeight = 2340,
            nodes = listOf(
                node(10, text = "Search YouTube", desc = "Search", viewId = "com.google.android.youtube:id/search_edit_text", editable = true, bounds = intArrayOf(120, 100, 920, 210)),
            ),
        )

        val decision = YouTubeGuideFlow.evaluate(snapshot, testFlow, "bhajan", YouTubeGuideState())

        assertTrue(decision is RuleDecision.ShowGuide)
        decision as RuleDecision.ShowGuide
        assertEquals(YouTubeGuideFlow.STEP_AUTOFILL_SEARCH, decision.step.id)
        assertTrue(decision.shouldAutofill)
        assertEquals("bhajan", decision.autofillQuery)
    }

    @Test
    fun highlightsFirstVideoResultAndSkipsSponsoredAd() {
        val snapshot = UiScreenSnapshot(
            packageName = YouTubeGuideFlow.YOUTUBE_PACKAGE,
            screenWidth = 1080,
            screenHeight = 2340,
            nodes = listOf(
                node(1, text = "bhajan", bounds = intArrayOf(140, 100, 820, 190)),
                node(2, text = "Filters", desc = "Filters", clickable = true, bounds = intArrayOf(900, 100, 1040, 190)),
                node(3, text = "Sponsored Buy Now Ad · Store", clickable = true, bounds = intArrayOf(0, 360, 1080, 960)),
                node(4, text = "Morning Shiva Bhajan", desc = "Morning Shiva Bhajan - 12 minutes - 1M views", clickable = true, bounds = intArrayOf(0, 980, 1080, 1620)),
                node(5, text = "Home", desc = "Home", clickable = true, bounds = intArrayOf(0, 2150, 216, 2320)),
            ),
        )

        val decision = YouTubeGuideFlow.evaluate(
            snapshot = snapshot,
            flow = testFlow,
            query = "bhajan",
            state = YouTubeGuideState(searchAutofillAttempted = true, searchSubmitted = true),
        )

        assertTrue(decision is RuleDecision.ShowGuide)
        decision as RuleDecision.ShowGuide
        assertEquals(YouTubeGuideFlow.STEP_TAP_FIRST_RESULT, decision.step.id)
        assertEquals(4, decision.targetNode?.id)
    }

    @Test
    fun detectsVideoPlaybackAsCompleted() {
        val snapshot = UiScreenSnapshot(
            packageName = YouTubeGuideFlow.YOUTUBE_PACKAGE,
            screenWidth = 1080,
            screenHeight = 2340,
            nodes = listOf(
                node(1, desc = "Pause video", clickable = true, bounds = intArrayOf(460, 320, 620, 480)),
                node(2, desc = "Enter fullscreen", clickable = true, bounds = intArrayOf(960, 560, 1060, 660)),
            ),
        )

        val decision = YouTubeGuideFlow.evaluate(
            snapshot = snapshot,
            flow = testFlow,
            query = "bhajan",
            state = YouTubeGuideState(sawResultsList = true),
        )

        assertTrue(decision is RuleDecision.Completed)
    }

    @Test
    fun detectsAccidentalShortsAndWarnsUser() {
        val snapshot = UiScreenSnapshot(
            packageName = YouTubeGuideFlow.YOUTUBE_PACKAGE,
            screenWidth = 1080,
            screenHeight = 2340,
            nodes = listOf(
                node(1, desc = "Like this video", clickable = true, bounds = intArrayOf(920, 1200, 1050, 1320)),
                node(2, desc = "Dislike this video", clickable = true, bounds = intArrayOf(920, 1380, 1050, 1500)),
                node(3, desc = "Remix", clickable = true, bounds = intArrayOf(920, 1560, 1050, 1680)),
            ),
        )

        val decision = YouTubeGuideFlow.evaluate(
            snapshot = snapshot,
            flow = testFlow,
            query = "bhajan",
            state = YouTubeGuideState(searchAutofillAttempted = true),
        )

        assertTrue(decision is RuleDecision.Waiting)
        decision as RuleDecision.Waiting
        assertTrue(decision.speakText?.contains("Shorts") == true)
    }

    @Test
    fun guideSpeechUsesDevanagariForNepaliMode() {
        val whatsAppTap = GuideSpeech.tapAppIcon("WhatsApp", nepali = true)
        val backHint = GuideSpeech.backButtonHint(nepali = true)
        val recovery = GuideSpeech.wrongAppFallback("Facebook", "YouTube", nepali = true)
        assertTrue(whatsAppTap.any { it in '\u0900'..'\u097F' })
        assertTrue(backHint.any { it in '\u0900'..'\u097F' })
        assertTrue(recovery.any { it in '\u0900'..'\u097F' })
    }

    private fun node(
        id: Int,
        text: String = "",
        desc: String = "",
        viewId: String? = null,
        clickable: Boolean = false,
        editable: Boolean = false,
        bounds: IntArray,
    ) = UiNodeSnapshot(
        id = id,
        text = text,
        desc = desc,
        className = "android.view.View",
        clickable = clickable,
        editable = editable,
        bounds = bounds,
        viewId = viewId,
    )
}
