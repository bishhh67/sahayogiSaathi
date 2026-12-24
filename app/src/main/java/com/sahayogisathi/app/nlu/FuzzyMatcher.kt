package com.sahayogisathi.app.nlu

import kotlin.math.max
import kotlin.math.min

/**
 * Pure Kotlin Levenshtein edit distance & similarity utilities for typo/STT-tolerant matching.
 */
object FuzzyMatcher {

    fun levenshteinDistance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length

        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)

        for (i in 1..a.length) {
            curr[0] = i
            val ca = a[i - 1]
            for (j in 1..b.length) {
                val cost = if (ca == b[j - 1]) 0 else 1
                curr[j] = min(
                    min(curr[j - 1] + 1, prev[j] + 1),
                    prev[j - 1] + cost,
                )
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[b.length]
    }

    /** Returns normalized similarity in `[0.0, 1.0]`. */
    fun similarity(a: String, b: String): Double {
        if (a.isEmpty() && b.isEmpty()) return 1.0
        val maxLen = max(a.length, b.length)
        if (maxLen == 0) return 1.0
        val dist = levenshteinDistance(a, b)
        return (1.0 - dist.toDouble() / maxLen.toDouble()).coerceIn(0.0, 1.0)
    }

    data class FuzzyMatch(
        val candidate: String,
        val matchedToken: String,
        val similarity: Double,
    )

    /**
     * Finds the best fuzzy match between any token (or adjacent bigram) in [tokens] and [candidates].
     * Returns null if no pair meets [minSimilarity].
     */
    fun bestMatch(
        tokens: List<String>,
        candidates: Collection<String>,
        minSimilarity: Double = 0.78,
    ): FuzzyMatch? {
        var best: FuzzyMatch? = null
        val probes = buildList {
            addAll(tokens)
            for (i in 0 until tokens.size - 1) {
                add("${tokens[i]} ${tokens[i + 1]}")
                add("${tokens[i]}${tokens[i + 1]}")
            }
        }
        for (probe in probes) {
            if (probe.length < 3) continue
            for (cand in candidates) {
                if (cand.length < 3) continue
                // Guard against wildly different lengths
                val lenDiff = kotlin.math.abs(probe.length - cand.length)
                if (lenDiff > max(2, cand.length / 3)) continue
                val sim = similarity(probe, cand)
                if (sim >= minSimilarity && (best == null || sim > best.similarity)) {
                    best = FuzzyMatch(cand, probe, sim)
                }
            }
        }
        return best
    }
}
