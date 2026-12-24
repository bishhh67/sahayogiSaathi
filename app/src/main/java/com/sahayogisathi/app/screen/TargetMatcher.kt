package com.sahayogisathi.app.screen

import com.sahayogisathi.app.nlu.FuzzyMatcher
import com.sahayogisathi.app.nlu.NepaliNormalizer
import javax.inject.Inject
import javax.inject.Singleton

data class ScoredNode(
    val node: ScreenNode,
    val score: Double,
    val reason: String,
)

sealed interface TargetMatchResult {
    data class Found(val match: ScoredNode) : TargetMatchResult
    data class Ambiguous(val candidates: List<ScoredNode>) : TargetMatchResult
    data object NotFound : TargetMatchResult
}

/**
 * Locates UI elements in a [ScreenSnapshot] using:
 * - Exact text / contentDescription match
 * - Partial text / contentDescription match
 * - Fuzzy Levenshtein matching
 * - Nepali-to-English UI synonym expansion ([UiSynonyms])
 * - Never guesses between equally plausible distinct elements; returns [TargetMatchResult.Ambiguous].
 */
@Singleton
class TargetMatcher @Inject constructor(
    private val normalizer: NepaliNormalizer,
) {
    fun findTarget(
        snapshot: ScreenSnapshot,
        query: String,
        preferClickable: Boolean = true,
        excludePackage: String? = null,
    ): TargetMatchResult {
        val rawQuery = query.trim().lowercase()
        if (rawQuery.isEmpty() || snapshot.nodes.isEmpty()) return TargetMatchResult.NotFound

        val normQuery = normalizer.normalize(rawQuery).normalized
        val expandedQueries = buildSet {
            add(rawQuery)
            if (normQuery.isNotBlank()) add(normQuery)
            addAll(UiSynonyms.expand(rawQuery))
            if (normQuery.isNotBlank()) addAll(UiSynonyms.expand(normQuery))
        }.filter { it.isNotBlank() }

        val scored = mutableListOf<ScoredNode>()
        for (node in snapshot.nodes) {
            if (!node.isEnabled || node.isPassword || node.highlightBounds.isEmpty) continue
            if (excludePackage != null && node.packageName == excludePackage) continue

            val label = node.primaryLabel
            if (label.isEmpty()) continue

            val (baseScore, reason) = scoreNode(node, expandedQueries, rawQuery, normQuery)
            if (baseScore < MIN_MATCH_SCORE) continue

            val clickableBonus = when {
                !preferClickable -> 0.0
                node.isClickable -> 0.05
                node.clickableAncestorId != null -> 0.03
                else -> -0.04
            }
            val finalScore = (baseScore + clickableBonus).coerceIn(0.0, 1.0)
            scored.add(ScoredNode(node, finalScore, reason))
        }

        if (scored.isEmpty()) return TargetMatchResult.NotFound

        // Deduplicate nodes representing the same clickable container or overlapping bounds.
        val deduped = deduplicateByRegion(scored.sortedByDescending { it.score })
        if (deduped.size == 1) return TargetMatchResult.Found(deduped.first())

        val top = deduped[0]
        val second = deduped[1]

        // If two distinct elements have nearly equal scores, DO NOT guess — ask user!
        val sameLabel = top.node.primaryLabel.equals(second.node.primaryLabel, ignoreCase = true)
        if ((top.score - second.score) <= AMBIGUITY_MARGIN || (sameLabel && second.score >= 0.78)) {
            val closeCandidates = deduped.filter { top.score - it.score <= AMBIGUITY_MARGIN || it.score >= 0.80 }
                .take(4)
            return TargetMatchResult.Ambiguous(closeCandidates)
        }

        return TargetMatchResult.Found(top)
    }

    private fun scoreNode(
        node: ScreenNode,
        expandedQueries: List<String>,
        rawQuery: String,
        normQuery: String,
    ): Pair<Double, String> {
        val candidates = listOf(node.text.trim(), node.contentDescription.trim())
            .filter { it.isNotBlank() }
            .flatMap { rawLabel ->
                val lower = rawLabel.lowercase()
                val normLabel = normalizer.normalize(lower).normalized
                listOf(lower, normLabel).filter { it.isNotBlank() }
            }
            .distinct()

        var bestScore = 0.0
        var bestReason = ""

        for (label in candidates) {
            for (q in expandedQueries) {
                val isPrimaryQuery = (q == rawQuery || q == normQuery)
                val synPenalty = if (isPrimaryQuery) 0.0 else 0.04

                // 1. Exact match
                if (label == q) {
                    val s = 0.96 - synPenalty
                    if (s > bestScore) {
                        bestScore = s
                        bestReason = if (isPrimaryQuery) "exact" else "synonym_exact"
                    }
                    continue
                }

                // 2. Whole-word or prefix match (e.g. query "ramesh" matches "Ramesh Sharma")
                val labelTokens = label.split(' ').filter { it.isNotBlank() }
                val queryTokens = q.split(' ').filter { it.isNotBlank() }
                if (queryTokens.all { qt -> labelTokens.any { it == qt || it.startsWith(qt) && qt.length >= 3 } }) {
                    val coverage = queryTokens.size.toDouble() / labelTokens.size.coerceAtLeast(1)
                    val s = (0.84 + 0.08 * coverage) - synPenalty
                    if (s > bestScore) {
                        bestScore = s
                        bestReason = if (isPrimaryQuery) "token_match" else "synonym_token"
                    }
                    continue
                }

                // 3. Substring match
                if (q.length >= 3 && label.contains(q)) {
                    val s = 0.80 - synPenalty
                    if (s > bestScore) {
                        bestScore = s
                        bestReason = "partial"
                    }
                    continue
                }

                // 4. Fuzzy Levenshtein match against full label or individual label tokens
                if (q.length >= 4) {
                    val fullSim = FuzzyMatcher.similarity(q, label)
                    val tokenSim = labelTokens
                        .filter { it.length >= 3 }
                        .maxOfOrNull { FuzzyMatcher.similarity(q, it) } ?: 0.0
                    val sim = maxOf(fullSim, tokenSim)
                    if (sim >= 0.78) {
                        val s = (sim * 0.85) - synPenalty
                        if (s > bestScore) {
                            bestScore = s
                            bestReason = "fuzzy"
                        }
                    }
                }
            }
        }
        return bestScore to bestReason
    }

    private fun deduplicateByRegion(sorted: List<ScoredNode>): List<ScoredNode> {
        val kept = mutableListOf<ScoredNode>()
        for (item in sorted) {
            val isDuplicate = kept.any { existing ->
                existing.node.actionableNodeId == item.node.actionableNodeId ||
                    existing.node.highlightBounds.intersectionOverUnion(item.node.highlightBounds) > 0.55
            }
            if (!isDuplicate) kept.add(item)
        }
        return kept
    }

    companion object {
        private const val MIN_MATCH_SCORE = 0.65
        private const val AMBIGUITY_MARGIN = 0.06
    }
}
