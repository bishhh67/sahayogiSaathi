package com.sahayogisathi.app.engine

import android.content.Context
import android.content.Intent
import com.sahayogisathi.app.core.AppLog
import com.sahayogisathi.app.core.NepaliPhrase
import com.sahayogisathi.app.core.NepaliPrompts
import com.sahayogisathi.app.screen.AccessibilityBridge
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Abstraction over OS-level app launches and navigation for unit testability. */
interface SystemActionLauncher {
    fun launchApp(packageNames: List<String>): Boolean
    fun goHome(): Boolean
    fun goBack(): Boolean
}

@Singleton
class AndroidSystemActionLauncher @Inject constructor(
    @ApplicationContext private val context: Context,
) : SystemActionLauncher {

    override fun launchApp(packageNames: List<String>): Boolean {
        val pm = context.packageManager
        for (pkg in packageNames) {
            val intent = pm.getLaunchIntentForPackage(pkg) ?: continue
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            return try {
                context.startActivity(intent)
                AppLog.i(TAG, "Launched package=$pkg")
                true
            } catch (t: Throwable) {
                AppLog.e(TAG, "Failed to launch package=$pkg", t)
                false
            }
        }
        AppLog.w(TAG, "None of packages installed: $packageNames")
        return false
    }

    override fun goHome(): Boolean {
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            true
        } catch (t: Throwable) {
            AppLog.e(TAG, "Failed to launch HOME intent", t)
            false
        }
    }

    override fun goBack(): Boolean =
        AccessibilityBridge.getService()?.performBack() ?: false

    companion object {
        private const val TAG = "SysLauncher"
    }
}

sealed interface InitialCommandResult {
    data class Handled(val response: NepaliPhrase, val succeeded: Boolean) : InitialCommandResult
    data class Unrecognized(val response: NepaliPhrase = NepaliPrompts.DID_NOT_UNDERSTAND) : InitialCommandResult
}

/**
 * Phase 1 local dispatcher for the four initial commands:
 * Open WhatsApp, Open YouTube, Go Back, Go Home.
 *
 * Replaced/extended by the full NepaliNormalizer + RuleEngine + TeachingOrchestrator in Phases 2–7.
 */
@Singleton
class InitialCommandDispatcher @Inject constructor(
    private val launcher: SystemActionLauncher,
) {
    fun dispatch(rawUtterance: String): InitialCommandResult {
        val text = rawUtterance.trim().lowercase()
        if (text.isEmpty()) return InitialCommandResult.Unrecognized()

        if (matchesAny(text, WHATSAPP_TOKENS)) {
            val ok = launcher.launchApp(WHATSAPP_PACKAGES)
            return InitialCommandResult.Handled(
                response = if (ok) NepaliPrompts.OPENING_WHATSAPP else NepaliPrompts.WHATSAPP_NOT_INSTALLED,
                succeeded = ok,
            )
        }

        if (matchesAny(text, YOUTUBE_TOKENS)) {
            val ok = launcher.launchApp(YOUTUBE_PACKAGES)
            return InitialCommandResult.Handled(
                response = if (ok) NepaliPrompts.OPENING_YOUTUBE else NepaliPrompts.YOUTUBE_NOT_INSTALLED,
                succeeded = ok,
            )
        }

        if (matchesAny(text, HOME_TOKENS)) {
            val ok = launcher.goHome()
            return InitialCommandResult.Handled(
                response = if (ok) NepaliPrompts.GOING_HOME else NepaliPrompts.DID_NOT_UNDERSTAND,
                succeeded = ok,
            )
        }

        if (matchesAny(text, BACK_TOKENS)) {
            val ok = launcher.goBack()
            return InitialCommandResult.Handled(
                response = if (ok) NepaliPrompts.GOING_BACK else NepaliPrompts.BACK_NEEDS_ACCESSIBILITY,
                succeeded = ok,
            )
        }

        return InitialCommandResult.Unrecognized()
    }

    private fun matchesAny(text: String, tokens: List<String>): Boolean =
        tokens.any { text.contains(it) }

    companion object {
        val WHATSAPP_PACKAGES = listOf("com.whatsapp", "com.whatsapp.w4b")
        val YOUTUBE_PACKAGES = listOf("com.google.android.youtube")

        private val WHATSAPP_TOKENS = listOf(
            "whatsapp", "whats app", "watts up", "whatsup", "watsap",
            "व्हाट्सएप", "व्हाट्सएप्प", "वाट्सएप", "ह्वाट्सएप", "भ्वाट्सएप",
        )
        private val YOUTUBE_TOKENS = listOf(
            "youtube", "you tube", "utube",
            "युट्युब", "यूट्यूब", "युटुब",
        )
        private val HOME_TOKENS = listOf(
            "home", "ghar", "mukhya", "suru",
            "होम", "घर", "मुख्य", "सुरु",
        )
        private val BACK_TOKENS = listOf(
            "back", "pachhadi", "pachadi", "firta", "phirta",
            "पछाडि", "फिर्ता", "ब्याक",
        )
    }
}
