package com.sahayogisathi.app.screen

import com.sahayogisathi.app.nlu.NepaliNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TargetMatcherTest {

    private val matcher = TargetMatcher(NepaliNormalizer())

    private fun node(
        id: String,
        text: String = "",
        desc: String = "",
        left: Int = 0,
        top: Int = 0,
        right: Int = 200,
        bottom: Int = 100,
        clickable: Boolean = true,
        password: Boolean = false,
    ) = ScreenNode(
        id = id,
        text = text,
        contentDescription = desc,
        bounds = ScreenBounds(left, top, right, bottom),
        isClickable = clickable,
        isPassword = password,
        packageName = "com.whatsapp",
    )

    @Test
    fun findsExactAndPartialContactMatch() {
        val snap = ScreenSnapshot(
            packageName = "com.whatsapp",
            timestampMs = 1L,
            nodes = listOf(
                node("1", text = "Ramesh Sharma", top = 100, bottom = 200),
                node("2", text = "Sita Gurung", top = 220, bottom = 320),
            ),
        )
        val res = matcher.findTarget(snap, "ramesh")
        assertTrue(res is TargetMatchResult.Found)
        assertEquals("1", (res as TargetMatchResult.Found).match.node.id)
    }

    @Test
    fun matchesNepaliExpressionToEnglishContentDescription() {
        val snap = ScreenSnapshot(
            packageName = "com.whatsapp",
            timestampMs = 1L,
            nodes = listOf(
                node("1", desc = "Video call", left = 700, top = 50, right = 820, bottom = 150),
                node("2", desc = "Voice call", left = 840, top = 50, right = 960, bottom = 150),
                node("3", desc = "Navigate up", left = 10, top = 50, right = 110, bottom = 150),
            ),
        )

        val video = matcher.findTarget(snap, "भिडियो कल")
        assertTrue(video is TargetMatchResult.Found)
        assertEquals("1", (video as TargetMatchResult.Found).match.node.id)

        val back = matcher.findTarget(snap, "पछाडि")
        assertTrue(back is TargetMatchResult.Found)
        assertEquals("3", (back as TargetMatchResult.Found).match.node.id)
    }

    @Test
    fun detectsAmbiguousContactsAndRefusesToGuess() {
        val snap = ScreenSnapshot(
            packageName = "com.whatsapp",
            timestampMs = 1L,
            nodes = listOf(
                node("1", text = "Ramesh Sharma", top = 100, bottom = 200),
                node("2", text = "Ramesh Thapa", top = 220, bottom = 320),
            ),
        )
        val res = matcher.findTarget(snap, "Ramesh")
        assertTrue("Expected Ambiguous, got $res", res is TargetMatchResult.Ambiguous)
        assertEquals(2, (res as TargetMatchResult.Ambiguous).candidates.size)
    }

    @Test
    fun ignoresPasswordNodesAndReturnsNotFoundOnEmptyScreen() {
        val snap = ScreenSnapshot(
            packageName = "com.example",
            timestampMs = 1L,
            nodes = listOf(
                node("1", text = "1234", password = true),
            ),
        )
        assertEquals(TargetMatchResult.NotFound, matcher.findTarget(snap, "1234"))
        assertEquals(
            TargetMatchResult.NotFound,
            matcher.findTarget(ScreenSnapshot("pkg", 1L, emptyList()), "Search"),
        )
    }
}
