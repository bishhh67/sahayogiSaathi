package com.sahayogisathi.app.ui.main

import android.content.Context
import android.provider.Settings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sahayogisathi.app.core.NepaliPhrase
import com.sahayogisathi.app.core.NepaliPrompts
import com.sahayogisathi.app.data.PreferencesRepository
import com.sahayogisathi.app.engine.TeachingOrchestrator
import com.sahayogisathi.app.engine.TeachingState
import com.sahayogisathi.app.screen.AccessibilityBridge
import com.sahayogisathi.app.ui.overlay.FloatingBubbleService
import com.sahayogisathi.app.voice.OperatingMode
import com.sahayogisathi.app.voice.SpeechError
import com.sahayogisathi.app.voice.TtsVoiceSupport
import com.sahayogisathi.app.voice.VoiceCommandManager
import com.sahayogisathi.app.voice.VoiceStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class MainUiState(
    val voiceStatus: VoiceStatus = VoiceStatus.IDLE,
    val partialText: String = "",
    val recognizedText: String = "",
    val assistantMessage: NepaliPhrase = NepaliPrompts.GREETING,
    val operatingMode: OperatingMode = OperatingMode.TEACH,
    val teachingState: TeachingState = TeachingState.IDLE,
    val floatingBubbleEnabled: Boolean = false,
    val hasOverlayPermission: Boolean = false,
    val isAccessibilityEnabled: Boolean = false,
    val ttsSupport: TtsVoiceSupport = TtsVoiceSupport.INITIALIZING,
    val isNepaliSttSupported: Boolean = true,
    val error: SpeechError? = null,
    val needsMicPermissionRequest: Boolean = false,
    val needsOverlayPermissionRequest: Boolean = false,
)

@HiltViewModel
class MainViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val voiceManager: VoiceCommandManager,
    private val teachingOrchestrator: TeachingOrchestrator,
    private val preferencesRepository: PreferencesRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        MainUiState(
            hasOverlayPermission = Settings.canDrawOverlays(context),
            isAccessibilityEnabled = AccessibilityBridge.isConnected.value,
            floatingBubbleEnabled = FloatingBubbleService.isRunning.value,
        ),
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            voiceManager.state.collect { voice ->
                _uiState.update {
                    it.copy(
                        voiceStatus = voice.status,
                        partialText = voice.partialText,
                        recognizedText = voice.recognizedText,
                        assistantMessage = voice.assistantMessage,
                        ttsSupport = voice.ttsSupport,
                        isNepaliSttSupported = voice.isNepaliSttSupported,
                        error = voice.error,
                    )
                }
            }
        }
        viewModelScope.launch {
            preferencesRepository.preferences.collect { prefs ->
                _uiState.update { it.copy(operatingMode = prefs.operatingMode) }
            }
        }
        viewModelScope.launch {
            teachingOrchestrator.sessionState.collect { session ->
                _uiState.update { it.copy(teachingState = session.state) }
            }
        }
        viewModelScope.launch {
            FloatingBubbleService.isRunning.collect { running ->
                _uiState.update { it.copy(floatingBubbleEnabled = running) }
            }
        }
        viewModelScope.launch {
            AccessibilityBridge.isConnected.collect { connected ->
                _uiState.update { it.copy(isAccessibilityEnabled = connected) }
            }
        }
    }

    fun onOperatingModeSelected(mode: OperatingMode) {
        viewModelScope.launch {
            preferencesRepository.setOperatingMode(mode)
        }
        _uiState.update { it.copy(operatingMode = mode) }
        val announcement = if (mode == OperatingMode.TEACH) {
            NepaliPhrase(
                devanagari = "सिकाउने मोड (Teach Mode) चालु भयो। म तपाईंलाई चरणबद्ध सिकाउनेछु।",
                roman = "Sikaune mode (Teach Mode) chalu bhayo. Ma tapailai charanbaddha sikaunechhu.",
            )
        } else {
            NepaliPhrase(
                devanagari = "आफैँ गर्ने मोड (Do Mode) चालु भयो। म तपाईंको काम आफैँ गरिदिनेछु।",
                roman = "Aafai garne mode (Do Mode) chalu bhayo. Ma tapaiko kaam aafai garidinechhu.",
            )
        }
        voiceManager.speak(announcement)
    }

    fun onMicClicked() {
        if (_uiState.value.voiceStatus == VoiceStatus.LISTENING) {
            voiceManager.stopListening()
            return
        }
        if (!voiceManager.hasMicrophonePermission()) {
            _uiState.update { it.copy(needsMicPermissionRequest = true) }
            return
        }
        voiceManager.startListening()
    }

    fun onMicPermissionResult(granted: Boolean) {
        _uiState.update { it.copy(needsMicPermissionRequest = false) }
        if (granted) {
            voiceManager.startListening()
        } else {
            voiceManager.onPermissionDenied()
        }
    }

    fun onRepeatClicked() = voiceManager.repeatLastMessage()

    fun onTryAgainClicked() {
        if (!voiceManager.hasMicrophonePermission()) {
            _uiState.update { it.copy(needsMicPermissionRequest = true) }
            return
        }
        voiceManager.startListening()
    }

    fun onCancelClicked() {
        teachingOrchestrator.cancel(speakCancellation = false)
        voiceManager.cancel()
    }

    fun onBubbleToggled(enabled: Boolean) {
        val canDraw = Settings.canDrawOverlays(context)
        _uiState.update { it.copy(hasOverlayPermission = canDraw) }
        if (enabled && !canDraw) {
            _uiState.update {
                it.copy(
                    floatingBubbleEnabled = false,
                    needsOverlayPermissionRequest = true,
                )
            }
            voiceManager.speak(NepaliPrompts.BUBBLE_PERMISSION_NEEDED)
            return
        }
        if (enabled) {
            FloatingBubbleService.start(context)
        } else {
            FloatingBubbleService.stop(context)
        }
        _uiState.update {
            it.copy(
                floatingBubbleEnabled = enabled,
                needsOverlayPermissionRequest = false,
            )
        }
    }

    fun refreshOverlayPermission() {
        val canDraw = Settings.canDrawOverlays(context)
        _uiState.update {
            it.copy(
                hasOverlayPermission = canDraw,
                isAccessibilityEnabled = AccessibilityBridge.isConnected.value,
                needsOverlayPermissionRequest = false,
                floatingBubbleEnabled = if (!canDraw) false else FloatingBubbleService.isRunning.value,
            )
        }
    }
}
