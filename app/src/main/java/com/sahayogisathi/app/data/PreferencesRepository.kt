package com.sahayogisathi.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.sahayogisathi.app.voice.NepaliTextToSpeech
import com.sahayogisathi.app.voice.OperatingMode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.sahayogiPrefs: DataStore<Preferences> by preferencesDataStore(name = "sahayogi_prefs")

data class UserPreferences(
    val onboardingCompleted: Boolean = false,
    val cloudFallbackEnabled: Boolean = true,
    val directCallEnabled: Boolean = false,
    val speechRate: Float = NepaliTextToSpeech.DEFAULT_SPEECH_RATE,
    val aiProxyUrl: String = "",
    val geminiApiKey: String = "",
    val operatingMode: OperatingMode = OperatingMode.TEACH,
)

@Singleton
class PreferencesRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    val preferences: Flow<UserPreferences> = context.sahayogiPrefs.data.map { prefs ->
        val modeName = prefs[KEY_OPERATING_MODE] ?: OperatingMode.TEACH.name
        val mode = runCatching { OperatingMode.valueOf(modeName) }.getOrDefault(OperatingMode.TEACH)
        UserPreferences(
            onboardingCompleted = prefs[KEY_ONBOARDING_COMPLETED] ?: false,
            cloudFallbackEnabled = prefs[KEY_CLOUD_FALLBACK] ?: true,
            directCallEnabled = prefs[KEY_DIRECT_CALL] ?: false,
            speechRate = prefs[KEY_SPEECH_RATE] ?: NepaliTextToSpeech.DEFAULT_SPEECH_RATE,
            aiProxyUrl = prefs[KEY_AI_PROXY_URL] ?: "",
            geminiApiKey = prefs[KEY_GEMINI_API_KEY] ?: "",
            operatingMode = mode,
        )
    }

    suspend fun setOperatingMode(mode: OperatingMode) {
        context.sahayogiPrefs.edit { it[KEY_OPERATING_MODE] = mode.name }
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        context.sahayogiPrefs.edit { it[KEY_ONBOARDING_COMPLETED] = completed }
    }

    suspend fun setCloudFallbackEnabled(enabled: Boolean) {
        context.sahayogiPrefs.edit { it[KEY_CLOUD_FALLBACK] = enabled }
    }

    suspend fun setDirectCallEnabled(enabled: Boolean) {
        context.sahayogiPrefs.edit { it[KEY_DIRECT_CALL] = enabled }
    }

    suspend fun setSpeechRate(rate: Float) {
        context.sahayogiPrefs.edit { it[KEY_SPEECH_RATE] = rate.coerceIn(0.6f, 1.15f) }
    }

    suspend fun setAiProxyUrl(url: String) {
        context.sahayogiPrefs.edit { it[KEY_AI_PROXY_URL] = url.trim() }
    }

    suspend fun setGeminiApiKey(key: String) {
        context.sahayogiPrefs.edit { it[KEY_GEMINI_API_KEY] = key.trim() }
    }

    companion object {
        private val KEY_ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        private val KEY_CLOUD_FALLBACK = booleanPreferencesKey("cloud_fallback_enabled")
        private val KEY_DIRECT_CALL = booleanPreferencesKey("direct_call_enabled")
        private val KEY_SPEECH_RATE = floatPreferencesKey("speech_rate")
        private val KEY_AI_PROXY_URL = stringPreferencesKey("ai_proxy_url")
        private val KEY_GEMINI_API_KEY = stringPreferencesKey("gemini_api_key")
        private val KEY_OPERATING_MODE = stringPreferencesKey("operating_mode")
    }
}
