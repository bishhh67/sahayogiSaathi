package com.sahayogisathi.app.screen

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.sahayogisathi.app.core.AppLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * On-device ML Kit OCR fallback engine (supports both Latin and Devanagari offline).
 *
 * Supplements AccessibilityNodeInfo when custom views, icon-only screens, or WebViews
 * expose incomplete accessibility trees. Never replaces accessibility.
 */
@Singleton
class OcrFallbackEngine @Inject constructor() {

    private val latinRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private val devanagariRecognizer by lazy {
        TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
    }

    suspend fun recognize(bitmap: Bitmap, packageName: String): List<ScreenNode> {
        val image = InputImage.fromBitmap(bitmap, 0)
        val latinNodes = runRecognizer(latinRecognizer, image, packageName, prefix = "ocr_lat")
        val devaNodes = runRecognizer(devanagariRecognizer, image, packageName, prefix = "ocr_dev")

        // Merge Latin + Devanagari OCR lines, avoiding overlapping duplicate boxes
        val merged = mutableListOf<ScreenNode>()
        merged.addAll(latinNodes)
        for (node in devaNodes) {
            val overlaps = merged.any {
                it.bounds.intersectionOverUnion(node.bounds) > 0.50
            }
            if (!overlaps) merged.add(node)
        }
        AppLog.d(TAG, "OCR extracted ${merged.size} text regions")
        return merged
    }

    /** Merges OCR nodes into an existing Accessibility snapshot without duplicating overlapping nodes. */
    fun mergeWithAccessibility(
        accessibilitySnapshot: ScreenSnapshot,
        ocrNodes: List<ScreenNode>,
    ): ScreenSnapshot {
        if (ocrNodes.isEmpty()) return accessibilitySnapshot
        val extra = ocrNodes.filter { ocr ->
            accessibilitySnapshot.nodes.none { acc ->
                acc.bounds.intersectionOverUnion(ocr.bounds) > 0.45 &&
                    acc.primaryLabel.equals(ocr.text, ignoreCase = true)
            }
        }
        return accessibilitySnapshot.copy(nodes = accessibilitySnapshot.nodes + extra)
    }

    private suspend fun runRecognizer(
        client: com.google.mlkit.vision.text.TextRecognizer,
        image: InputImage,
        packageName: String,
        prefix: String,
    ): List<ScreenNode> {
        val deferred = CompletableDeferred<List<ScreenNode>>()
        client.process(image)
            .addOnSuccessListener { visionText ->
                val out = mutableListOf<ScreenNode>()
                var idx = 0
                for (block in visionText.textBlocks) {
                    for (line in block.lines) {
                        val text = line.text.trim()
                        val box = line.boundingBox ?: continue
                        if (text.isEmpty()) continue
                        out.add(
                            ScreenNode(
                                id = "${prefix}_${idx++}",
                                text = text,
                                bounds = ScreenBounds(box.left, box.top, box.right, box.bottom),
                                isClickable = true, // OCR targets can be tapped via gesture if consented
                                isEnabled = true,
                                packageName = packageName,
                                source = NodeSource.OCR,
                            ),
                        )
                    }
                }
                deferred.complete(out)
            }
            .addOnFailureListener { e ->
                AppLog.w(TAG, "ML Kit OCR ($prefix) failed", e)
                deferred.complete(emptyList())
            }
        return withTimeoutOrNull(4_000L) { deferred.await() } ?: emptyList()
    }

    companion object {
        private const val TAG = "OcrFallback"
    }
}
