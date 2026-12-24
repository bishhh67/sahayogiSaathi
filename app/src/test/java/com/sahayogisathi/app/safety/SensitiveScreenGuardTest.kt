package com.sahayogisathi.app.safety

import com.sahayogisathi.app.screen.ScreenBounds
import com.sahayogisathi.app.screen.ScreenNode
import com.sahayogisathi.app.screen.ScreenSnapshot
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveScreenGuardTest {

    private val guard = SensitiveScreenGuard()

    @Test
    fun blocksNepaliBankingAndWalletPackages() {
        val pkgs = listOf("com.f1soft.esewa", "com.khalti", "com.nchl.connectips", "com.nabilbank.nbank")
        for (pkg in pkgs) {
            val snap = ScreenSnapshot(pkg, 1L, emptyList())
            assertTrue("Expected sensitive for $pkg", guard.inspect(snap).isSensitive)
            assertFalse(guard.isSafeForCloud(snap))
        }
    }

    @Test
    fun blocksPasswordFieldAndOtpDialogs() {
        val passwordSnap = ScreenSnapshot(
            packageName = "com.example.app",
            timestampMs = 1L,
            nodes = listOf(ScreenNode("1", isPassword = true, bounds = ScreenBounds(0, 0, 100, 50))),
        )
        assertTrue(guard.inspect(passwordSnap).isSensitive)

        val otpSnap = ScreenSnapshot(
            packageName = "com.example.app",
            timestampMs = 1L,
            nodes = listOf(ScreenNode("1", text = "Enter OTP to confirm payment", bounds = ScreenBounds(0, 0, 400, 100))),
        )
        assertTrue(guard.inspect(otpSnap).isSensitive)
    }

    @Test
    fun allowsNormalWhatsappAndYoutubeScreens() {
        val waSnap = ScreenSnapshot(
            packageName = "com.whatsapp",
            timestampMs = 1L,
            nodes = listOf(
                ScreenNode("1", text = "Chats", bounds = ScreenBounds(0, 0, 200, 80)),
                ScreenNode("2", text = "Ramesh Sharma", bounds = ScreenBounds(0, 100, 500, 200)),
            ),
        )
        assertFalse(guard.inspect(waSnap).isSensitive)
        assertTrue(guard.isSafeForCloud(waSnap))
    }
}
