package com.example.sahayogi_sathi.engine

import com.example.sahayogi_sathi.model.UiScreenSnapshot

data class DeviationEvent(
    val type: DeviationType,
    val actualPackage: String,
    val expectedPackage: String,
    val expectedStepId: String?,
    val reason: String,
    val snapshot: UiScreenSnapshot,
)

enum class DeviationType {
    WRONG_PACKAGE,
    UNEXPECTED_SCREEN,
}

/**
 * Decides strictly when the user has deviated from the Rule Engine path so the
 * LLM recovery client is invoked only as a fallback (never on every UI event).
 */
class DeviationDetector(
    private val minCooldownMs: Long = DEFAULT_COOLDOWN_MS,
    private val stuckThresholdMs: Long = DEFAULT_STUCK_THRESHOLD_MS,
) {
    private var lastTriggeredSignature: String? = null
    private var lastTriggeredAtMs: Long = 0L
    private var waitingSinceMs: Long = 0L
    private var waitingPackage: String? = null

    fun reset() {
        lastTriggeredSignature = null
        lastTriggeredAtMs = 0L
        waitingSinceMs = 0L
        waitingPackage = null
    }

    /**
     * Checks whether a snapshot in an unexpected package should escalate to recovery.
     * Returns null for launchers, target package, self package, keyboards, or throttled repeats.
     */
    fun checkWrongPackage(
        snapshot: UiScreenSnapshot,
        expectedPackage: String,
        launcherPackages: Set<String>,
        selfPackage: String,
        expectedStepId: String?,
        nowMs: Long = System.currentTimeMillis(),
    ): DeviationEvent? {
        val pkg = snapshot.packageName
        if (pkg.isBlank()) return null
        if (pkg == expectedPackage || pkg == selfPackage) return null
        if (pkg in launcherPackages || pkg in KNOWN_LAUNCHER_PACKAGES) return null
        if (isIgnoredTransientPackage(pkg)) return null

        val signature = "WRONG_PKG:$pkg"
        if (!canTrigger(signature, nowMs)) return null

        lastTriggeredSignature = signature
        lastTriggeredAtMs = nowMs
        waitingSinceMs = 0L
        waitingPackage = null

        return DeviationEvent(
            type = DeviationType.WRONG_PACKAGE,
            actualPackage = pkg,
            expectedPackage = expectedPackage,
            expectedStepId = expectedStepId,
            reason = "Foreground package $pkg does not match expected $expectedPackage",
            snapshot = snapshot,
        )
    }

    /**
     * Tracks how long the Rule Engine has returned Waiting inside the expected package
     * (e.g., user opened WhatsApp Settings/Status instead of Chats).
     */
    fun checkUnexpectedScreen(
        snapshot: UiScreenSnapshot,
        expectedPackage: String,
        expectedStepId: String?,
        waitingReason: String,
        isAutofillActive: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): DeviationEvent? {
        if (isAutofillActive || snapshot.packageName != expectedPackage) {
            waitingSinceMs = 0L
            waitingPackage = null
            return null
        }

        if (waitingPackage != snapshot.packageName || waitingSinceMs == 0L) {
            waitingPackage = snapshot.packageName
            waitingSinceMs = nowMs
            return null
        }

        if ((nowMs - waitingSinceMs) < stuckThresholdMs) return null

        val signature = "STUCK:${snapshot.packageName}:${snapshot.nodes.size}:${expectedStepId.orEmpty()}"
        if (!canTrigger(signature, nowMs)) return null

        lastTriggeredSignature = signature
        lastTriggeredAtMs = nowMs
        return DeviationEvent(
            type = DeviationType.UNEXPECTED_SCREEN,
            actualPackage = snapshot.packageName,
            expectedPackage = expectedPackage,
            expectedStepId = expectedStepId,
            reason = waitingReason,
            snapshot = snapshot,
        )
    }

    fun clearWaiting() {
        waitingSinceMs = 0L
        waitingPackage = null
    }

    private fun canTrigger(signature: String, nowMs: Long): Boolean {
        if (signature != lastTriggeredSignature) return true
        return (nowMs - lastTriggeredAtMs) >= minCooldownMs
    }

    private fun isIgnoredTransientPackage(pkg: String): Boolean {
        val lower = pkg.lowercase()
        if (lower in IGNORED_SYSTEM_PACKAGES) return true
        return lower.contains("inputmethod") ||
            lower.contains("keyboard") ||
            lower.contains("gboard") ||
            lower.contains("swiftkey")
    }

    companion object {
        const val DEFAULT_COOLDOWN_MS = 8_000L
        const val DEFAULT_STUCK_THRESHOLD_MS = 6_000L

        private val KNOWN_LAUNCHER_PACKAGES = setOf(
            "com.mi.android.globallauncher",
            "com.miui.home",
            "com.android.launcher",
            "com.android.launcher3",
            "com.google.android.apps.nexuslauncher",
            "com.sec.android.app.launcher",
        )

        private val IGNORED_SYSTEM_PACKAGES = setOf(
            "android",
            "com.android.systemui",
            "com.google.android.permissioncontroller",
            "com.android.permissioncontroller",
        )
    }
}
