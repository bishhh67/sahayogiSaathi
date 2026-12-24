package com.sahayogisathi.app.engine

import com.sahayogisathi.app.core.NepaliPhrase
import com.sahayogisathi.app.screen.ScreenBounds
import com.sahayogisathi.app.screen.ScreenChangeEvent
import com.sahayogisathi.app.screen.ScreenNode
import com.sahayogisathi.app.screen.ScreenProvider
import com.sahayogisathi.app.screen.ScreenSnapshot
import com.sahayogisathi.app.screen.TargetMatchResult
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionVerifierTest {

    private class StubScreenProvider(var snapshot: ScreenSnapshot) : ScreenProvider {
        override val isAccessibilityConnected = MutableStateFlow(true)
        override val foregroundPackage = MutableStateFlow(snapshot.packageName)
        override val screenChanges: SharedFlow<ScreenChangeEvent> = MutableSharedFlow()
        override suspend fun getSnapshot(allowOcrFallback: Boolean) = snapshot
        override suspend fun findTarget(query: String, allowOcrFallback: Boolean, excludePackage: String?) =
            snapshot to TargetMatchResult.NotFound
        override suspend fun readCurrentScreen() = NepaliPhrase("")
    }

    @Test
    fun verifiesAppOpenedOnlyWhenExpectedPackageIsForeground() = runTest {
        val provider = StubScreenProvider(ScreenSnapshot("com.google.android.youtube", 1L, emptyList()))
        val verifier = ActionVerifier(provider).apply { transitionWaitMs = 0L }

        val ok = verifier.verifyAppOpened(listOf("com.google.android.youtube"), "YouTube")
        assertTrue(ok.verified)

        provider.snapshot = ScreenSnapshot("com.android.launcher", 2L, emptyList())
        val failed = verifier.verifyAppOpened(listOf("com.google.android.youtube"), "YouTube")
        assertFalse("Must not produce false success when YouTube didn't open", failed.verified)
    }

    @Test
    fun verifiesCallStartedOnlyWhenCallIndicatorPresent() = runTest {
        val callingSnap = ScreenSnapshot(
            packageName = "com.whatsapp",
            timestampMs = 1L,
            nodes = listOf(ScreenNode("1", contentDescription = "End call", bounds = ScreenBounds(0, 0, 100, 100))),
        )
        val provider = StubScreenProvider(callingSnap)
        val verifier = ActionVerifier(provider).apply { transitionWaitMs = 0L }

        assertTrue(verifier.verifyCallStarted("Chhora").verified)

        provider.snapshot = ScreenSnapshot("com.whatsapp", 2L, listOf(ScreenNode("1", text = "Chats")))
        assertFalse(verifier.verifyCallStarted("Chhora").verified)
    }
}
