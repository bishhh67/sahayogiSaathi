package com.sahayogisathi.app.engine

import com.sahayogisathi.app.core.NepaliPrompts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InitialCommandDispatcherTest {

    private class FakeLauncher(
        var installedPackages: Set<String> = setOf("com.whatsapp", "com.google.android.youtube"),
        var backSupported: Boolean = false,
    ) : SystemActionLauncher {
        var lastLaunched: List<String>? = null
        var homeCalled = false
        var backCalled = false

        override fun launchApp(packageNames: List<String>): Boolean {
            lastLaunched = packageNames
            return packageNames.any { it in installedPackages }
        }

        override fun goHome(): Boolean {
            homeCalled = true
            return true
        }

        override fun goBack(): Boolean {
            backCalled = true
            return backSupported
        }
    }

    @Test
    fun opensWhatsappInDevanagariAndRoman() {
        val launcher = FakeLauncher()
        val dispatcher = InitialCommandDispatcher(launcher)

        val res1 = dispatcher.dispatch("व्हाट्सएप खोल्नु") as InitialCommandResult.Handled
        assertTrue(res1.succeeded)
        assertEquals(NepaliPrompts.OPENING_WHATSAPP, res1.response)
        assertEquals(InitialCommandDispatcher.WHATSAPP_PACKAGES, launcher.lastLaunched)

        val res2 = dispatcher.dispatch("watts up kholnu") as InitialCommandResult.Handled
        assertTrue(res2.succeeded)
    }

    @Test
    fun handlesWhatsappNotInstalledGracefully() {
        val launcher = FakeLauncher(installedPackages = emptySet())
        val dispatcher = InitialCommandDispatcher(launcher)

        val res = dispatcher.dispatch("WhatsApp kholnu") as InitialCommandResult.Handled
        assertFalse(res.succeeded)
        assertEquals(NepaliPrompts.WHATSAPP_NOT_INSTALLED, res.response)
    }

    @Test
    fun opensYoutubeInDevanagariAndRoman() {
        val launcher = FakeLauncher()
        val dispatcher = InitialCommandDispatcher(launcher)

        val res = dispatcher.dispatch("युट्युब खोल") as InitialCommandResult.Handled
        assertTrue(res.succeeded)
        assertEquals(NepaliPrompts.OPENING_YOUTUBE, res.response)
        assertEquals(InitialCommandDispatcher.YOUTUBE_PACKAGES, launcher.lastLaunched)
    }

    @Test
    fun goesHomeForNepaliAndEnglishCommands() {
        val launcher = FakeLauncher()
        val dispatcher = InitialCommandDispatcher(launcher)

        val res = dispatcher.dispatch("घर जाऊ") as InitialCommandResult.Handled
        assertTrue(res.succeeded)
        assertTrue(launcher.homeCalled)
        assertEquals(NepaliPrompts.GOING_HOME, res.response)
    }

    @Test
    fun goBackGivesHelpfulGuidanceWhenAccessibilityNotActive() {
        val launcher = FakeLauncher(backSupported = false)
        val dispatcher = InitialCommandDispatcher(launcher)

        val res = dispatcher.dispatch("पछाडि जाऊ") as InitialCommandResult.Handled
        assertFalse(res.succeeded)
        assertTrue(launcher.backCalled)
        assertEquals(NepaliPrompts.BACK_NEEDS_ACCESSIBILITY, res.response)
    }

    @Test
    fun unknownUtteranceReturnsUnrecognized() {
        val dispatcher = InitialCommandDispatcher(FakeLauncher())
        val res = dispatcher.dispatch("आज मौसम कस्तो छ")
        assertTrue(res is InitialCommandResult.Unrecognized)
    }
}
