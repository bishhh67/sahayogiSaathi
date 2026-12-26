package com.example.sahayogi_sathi.speech

internal class SpeechInstructionDeduplicator {
    private val spokenKeys = mutableSetOf<String>()

    fun shouldSpeak(key: String): Boolean = key.isNotBlank() && spokenKeys.add(key)

    fun reset() {
        spokenKeys.clear()
    }
}

internal object SpeechTransitionPolicy {
    const val PAUSE_MS = 200L

    fun shouldPauseBeforeReplacement(flushQueue: Boolean, speechActive: Boolean): Boolean =
        flushQueue && speechActive
}
