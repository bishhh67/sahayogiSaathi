package com.sahayogisathi.app.screen

import com.sahayogisathi.app.core.NepaliPhrase
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Implements `READ_SCREEN` by selecting, ordering, deduplicating, and summarizing visible
 * screen labels & buttons into concise, elderly-friendly Nepali.
 *
 * Security: Never includes password fields (`isPassword == true`) or masked dots (`••••`).
 */
@Singleton
class ScreenReader @Inject constructor() {

    fun summarizeScreen(snapshot: ScreenSnapshot, maxItems: Int = 8): NepaliPhrase {
        if (snapshot.nodes.isEmpty()) {
            return NepaliPhrase(
                devanagari = "यो स्क्रिनमा पढ्न मिल्ने अक्षर भेटिएन।",
                roman = "Yo screen ma padhna milne akshar bhetiyena.",
            )
        }

        val visibleItems = extractReadableItems(snapshot, maxItems)
        if (visibleItems.isEmpty()) {
            return NepaliPhrase(
                devanagari = "यो स्क्रिनमा पढ्न मिल्ने मुख्य बटन वा अक्षर देखिएन।",
                roman = "Yo screen ma padhna milne mukhya button wa akshar dekhiyena.",
            )
        }

        val joined = visibleItems.joinToString(", ")
        return NepaliPhrase(
            devanagari = "यो स्क्रिनमा यी कुराहरू छन्: $joined।",
            roman = "Yo screen ma yi kuraharu chhan: $joined.",
        )
    }

    fun extractReadableItems(snapshot: ScreenSnapshot, maxItems: Int = 8): List<String> {
        val candidates = snapshot.nodes
            .asSequence()
            .filter { !it.isPassword }
            .filter { !it.bounds.isEmpty }
            .mapNotNull { node ->
                val label = node.primaryLabel
                if (label.isBlank() || label.length > 80 || isMaskedPassword(label)) {
                    null
                } else {
                    node to label
                }
            }
            // Sort top-to-bottom (grouped into 48px visual rows), then left-to-right
            .sortedWith(
                compareBy<Pair<ScreenNode, String>>(
                    { it.first.bounds.top / 48 },
                    { it.first.bounds.left },
                ),
            )
            .toList()

        val seen = linkedSetOf<String>()
        val result = mutableListOf<String>()
        for ((node, label) in candidates) {
            val key = label.lowercase()
            if (key in seen) continue
            seen.add(key)

            val spokenLabel = if (node.isClickable && !label.contains("बटन")) {
                label
            } else {
                label
            }
            result.add(spokenLabel)
            if (result.size >= maxItems) break
        }
        return result
    }

    private fun isMaskedPassword(label: String): Boolean {
        val trimmed = label.trim()
        return trimmed.length >= 4 && trimmed.all { it == '•' || it == '*' || it == '●' }
    }
}
