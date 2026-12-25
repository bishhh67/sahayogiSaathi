package com.example.sahayogi_sathi

import com.example.sahayogi_sathi.accessibility.InteractiveWindowSnapshot
import com.example.sahayogi_sathi.accessibility.NotificationShadeDetector
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationShadeDetectorTest {

    @Test
    fun largeSystemUiWindowIsDetectedAsNotificationShade() {
        val shade = InteractiveWindowSnapshot(
            packageName = "com.android.systemui",
            left = 0,
            top = 0,
            right = 1_000,
            bottom = 1_200,
        )

        assertTrue(NotificationShadeDetector.isOpen(listOf(shade), 1_000, 2_000))
    }

    @Test
    fun headsUpNotificationDoesNotPauseGuidance() {
        val headsUp = InteractiveWindowSnapshot(
            packageName = "com.android.systemui",
            left = 0,
            top = 40,
            right = 1_000,
            bottom = 280,
        )

        assertFalse(NotificationShadeDetector.isOpen(listOf(headsUp), 1_000, 2_000))
    }

    @Test
    fun unrelatedFullScreenWindowDoesNotCountAsNotificationShade() {
        val appWindow = InteractiveWindowSnapshot(
            packageName = "com.whatsapp",
            left = 0,
            top = 0,
            right = 1_000,
            bottom = 2_000,
        )

        assertFalse(NotificationShadeDetector.isOpen(listOf(appWindow), 1_000, 2_000))
    }

    @Test
    fun invalidScreenDimensionsDoNotReportShade() {
        assertFalse(NotificationShadeDetector.isOpen(emptyList(), 0, 2_000))
    }
}
