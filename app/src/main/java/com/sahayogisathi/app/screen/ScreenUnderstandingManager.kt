package com.sahayogisathi.app.screen

import com.sahayogisathi.app.core.AppLog
import com.sahayogisathi.app.core.NepaliPhrase
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Abstraction over live screen capture & matching so the teaching orchestrator is unit-testable. */
interface ScreenProvider {
    val isAccessibilityConnected: StateFlow<Boolean>
    val foregroundPackage: StateFlow<String>
    val screenChanges: SharedFlow<ScreenChangeEvent>
    suspend fun getSnapshot(allowOcrFallback: Boolean = false): ScreenSnapshot
    suspend fun findTarget(
        query: String,
        allowOcrFallback: Boolean = true,
        excludePackage: String? = null,
    ): Pair<ScreenSnapshot, TargetMatchResult>
    suspend fun readCurrentScreen(): NepaliPhrase
}

/**
 * Orchestrates multi-layer screen understanding:
 * - Layer 1: AccessibilityService node tree (fast, structured, offline).
 * - Layer 2: ML Kit on-device OCR fallback when Layer 1 finds no match or sparse UI.
 */
@Singleton
class ScreenUnderstandingManager @Inject constructor(
    private val targetMatcher: TargetMatcher,
    private val screenReader: ScreenReader,
    private val ocrFallbackEngine: OcrFallbackEngine,
) : ScreenProvider {

    override val isAccessibilityConnected: StateFlow<Boolean> = AccessibilityBridge.isConnected
    override val foregroundPackage: StateFlow<String> = AccessibilityBridge.foregroundPackage
    override val screenChanges: SharedFlow<ScreenChangeEvent> = AccessibilityBridge.screenChanges

    override suspend fun getSnapshot(allowOcrFallback: Boolean): ScreenSnapshot {
        val service = AccessibilityBridge.getService()
            ?: return ScreenSnapshot(
                packageName = AccessibilityBridge.foregroundPackage.value,
                timestampMs = System.currentTimeMillis(),
                nodes = emptyList(),
            )

        val base = service.captureSnapshot()
        if (!allowOcrFallback) return base

        val readableCount = base.nodes.count { it.primaryLabel.isNotBlank() }
        if (readableCount >= SPARSE_NODE_THRESHOLD) return base

        return enrichWithOcr(service, base)
    }

    override suspend fun findTarget(
        query: String,
        allowOcrFallback: Boolean,
        excludePackage: String?,
    ): Pair<ScreenSnapshot, TargetMatchResult> {
        val service = AccessibilityBridge.getService()
            ?: return ScreenSnapshot("", System.currentTimeMillis(), emptyList()) to TargetMatchResult.NotFound

        val base = service.captureSnapshot()
        val firstPass = targetMatcher.findTarget(base, query, excludePackage = excludePackage)
        if (firstPass !is TargetMatchResult.NotFound || !allowOcrFallback) {
            return base to firstPass
        }

        AppLog.d(TAG, "Layer 1 accessibility did not find target; trying Layer 2 ML Kit OCR")
        val enriched = enrichWithOcr(service, base)
        val secondPass = targetMatcher.findTarget(enriched, query, excludePackage = excludePackage)
        return enriched to secondPass
    }

    override suspend fun readCurrentScreen(): NepaliPhrase {
        val snapshot = getSnapshot(allowOcrFallback = true)
        return screenReader.summarizeScreen(snapshot)
    }

    private suspend fun enrichWithOcr(
        service: SahayogiAccessibilityService,
        base: ScreenSnapshot,
    ): ScreenSnapshot {
        val bmp = service.captureScreenshotBitmap() ?: return base
        return try {
            val ocrNodes = ocrFallbackEngine.recognize(bmp, base.packageName)
            ocrFallbackEngine.mergeWithAccessibility(base, ocrNodes)
        } catch (t: Throwable) {
            AppLog.w(TAG, "OCR fallback error", t)
            base
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
        }
    }

    companion object {
        private const val TAG = "ScreenUnderstand"
        private const val SPARSE_NODE_THRESHOLD = 3
    }
}
