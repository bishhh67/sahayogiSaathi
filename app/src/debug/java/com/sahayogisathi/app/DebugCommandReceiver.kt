package com.sahayogisathi.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.sahayogisathi.app.core.AppLog
import com.sahayogisathi.app.voice.VoiceCommandManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Debug-only receiver for testing the live voice-to-action pipeline on an emulator
 * where microphone speech cannot easily be injected.
 *
 * Usage:
 * `adb shell am broadcast -a com.sahayogisathi.app.debug.COMMAND -p com.sahayogisathi.app.debug --es text "youtube kholnu"`
 */
@AndroidEntryPoint
class DebugCommandReceiver : BroadcastReceiver() {

    @Inject
    lateinit var voiceCommandManager: VoiceCommandManager

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_COMMAND) return
        val text = intent.getStringExtra(EXTRA_TEXT)?.trim().orEmpty()
        if (text.isEmpty()) return
        AppLog.i("DebugCmd", "Injected command: ${AppLog.sensitive(text)}")
        voiceCommandManager.submitTextUtterance(text)
    }

    companion object {
        const val ACTION_COMMAND = "com.sahayogisathi.app.debug.COMMAND"
        const val EXTRA_TEXT = "text"
    }
}
