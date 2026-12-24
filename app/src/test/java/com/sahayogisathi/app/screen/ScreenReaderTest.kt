package com.sahayogisathi.app.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenReaderTest {

    private val reader = ScreenReader()

    @Test
    fun readsTopToBottomDeduplicatesAndSkipsPasswords() {
        val snap = ScreenSnapshot(
            packageName = "com.whatsapp",
            timestampMs = 1L,
            nodes = listOf(
                ScreenNode("b", text = "Sita", bounds = ScreenBounds(0, 300, 300, 380)),
                ScreenNode("a", text = "WhatsApp", bounds = ScreenBounds(0, 20, 300, 80)),
                ScreenNode("c", text = "Search", bounds = ScreenBounds(700, 20, 800, 80), isClickable = true),
                ScreenNode("d", text = "WhatsApp", bounds = ScreenBounds(10, 25, 290, 75)), // duplicate
                ScreenNode("p", text = "secret", bounds = ScreenBounds(0, 400, 300, 460), isPassword = true),
                ScreenNode("m", text = "••••••", bounds = ScreenBounds(0, 500, 300, 560)),
            ),
        )

        val items = reader.extractReadableItems(snap)
        assertEquals(listOf("WhatsApp", "Search", "Sita"), items)

        val summary = reader.summarizeScreen(snap)
        assertTrue(summary.devanagari.contains("WhatsApp"))
        assertFalse(summary.devanagari.contains("secret"))
        assertFalse(summary.devanagari.contains("••••"))
    }

    @Test
    fun emptySnapshotProducesSafeNepaliMessage() {
        val summary = reader.summarizeScreen(ScreenSnapshot("pkg", 1L, emptyList()))
        assertTrue(summary.devanagari.contains("भेटिएन"))
    }
}
