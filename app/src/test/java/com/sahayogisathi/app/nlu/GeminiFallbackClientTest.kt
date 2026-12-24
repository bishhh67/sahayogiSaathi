package com.sahayogisathi.app.nlu

import com.sahayogisathi.app.core.DispatcherProvider
import com.sahayogisathi.app.safety.SensitiveScreenGuard
import com.sahayogisathi.app.screen.ScreenBounds
import com.sahayogisathi.app.screen.ScreenNode
import com.sahayogisathi.app.screen.ScreenSnapshot
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GeminiFallbackClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: GeminiFallbackClient

    private val testDispatchers = object : DispatcherProvider {
        override val main: CoroutineDispatcher = Dispatchers.Unconfined
        override val io: CoroutineDispatcher = Dispatchers.IO
        override val default: CoroutineDispatcher = Dispatchers.Default
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = GeminiFallbackClient(
            httpClient = OkHttpClient(),
            sensitiveScreenGuard = SensitiveScreenGuard(),
            dispatchers = testDispatchers,
        ).apply {
            proxyUrlOverride = server.url("/v1/intent").toString()
        }
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun parsesValidStructuredResponseFromProxy() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "intent": "OPEN_APP",
                      "target": "youtube",
                      "confidence": 0.91,
                      "nepali_prompt": "YouTube खोल्दैछु।"
                    }
                    """.trimIndent(),
                ),
        )

        val outcome = client.classify("मलाई भजन हेर्न युट्युब देखाइदिनुहोस्")
        assertTrue(outcome is GeminiFallbackOutcome.Success)
        val parsed = (outcome as GeminiFallbackOutcome.Success).parsed
        assertEquals(IntentType.OPEN_APP, parsed.intent)
        assertEquals("youtube", parsed.target)
    }

    @Test
    fun rejectsInvalidAiResponseWithoutCrashing() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"intent": "TRANSFER_MONEY", "confidence": 0.99}"""),
        )

        val outcome = client.classify("send money")
        assertTrue(outcome is GeminiFallbackOutcome.Failed)
    }

    @Test
    fun handles429QuotaExhaustionGracefullyWithoutRetrying() = runTest {
        server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":"quota"}"""))

        val outcome = client.classify("केही अनौठो कुरा")
        assertEquals(GeminiFallbackOutcome.QuotaExhausted, outcome)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun blocksCloudRequestBeforeSendingWhenSensitiveScreenIsActive() = runTest {
        val esewaScreen = ScreenSnapshot(
            packageName = "com.f1soft.esewa",
            timestampMs = 1L,
            nodes = listOf(ScreenNode("1", text = "Enter MPIN", bounds = ScreenBounds(0, 0, 200, 100))),
        )

        val outcome = client.classify("यो थिचिदिनुहोस्", esewaScreen)
        assertTrue(outcome is GeminiFallbackOutcome.BlockedSensitive)
        assertEquals("Zero network calls must be sent on sensitive screens", 0, server.requestCount)
    }
}
