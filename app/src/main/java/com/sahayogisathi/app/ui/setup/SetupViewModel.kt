package com.sahayogisathi.app.ui.setup

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sahayogisathi.app.data.AliasSaveResult
import com.sahayogisathi.app.data.ContactAliasEntity
import com.sahayogisathi.app.data.ContactRepository
import com.sahayogisathi.app.data.PreferencesRepository
import com.sahayogisathi.app.data.ResolvedContact
import com.sahayogisathi.app.data.UserPreferences
import com.sahayogisathi.app.screen.AccessibilityBridge
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class PermissionStatus(
    val microphoneGranted: Boolean = false,
    val contactsGranted: Boolean = false,
    val overlayGranted: Boolean = false,
    val accessibilityEnabled: Boolean = false,
)

data class AliasUiState(
    val aliases: List<ContactAliasEntity> = emptyList(),
    val deviceContacts: List<ResolvedContact> = emptyList(),
    val editingId: Long? = null,
    val aliasInput: String = "",
    val contactNameInput: String = "",
    val phoneInput: String = "",
    val feedbackMessage: String? = null,
)

@HiltViewModel
class SetupViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val contactRepository: ContactRepository,
    private val preferencesRepository: PreferencesRepository,
) : ViewModel() {

    private val _permissions = MutableStateFlow(readPermissions())
    val permissions: StateFlow<PermissionStatus> = _permissions.asStateFlow()

    val preferences: StateFlow<UserPreferences> = preferencesRepository.preferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UserPreferences())

    private val _aliasUi = MutableStateFlow(AliasUiState())
    val aliasUi: StateFlow<AliasUiState> = _aliasUi.asStateFlow()

    init {
        viewModelScope.launch {
            contactRepository.observeAliases().collect { list ->
                _aliasUi.update { it.copy(aliases = list) }
            }
        }
        viewModelScope.launch {
            AccessibilityBridge.isConnected.collect {
                refreshPermissions()
            }
        }
    }

    fun refreshPermissions() {
        _permissions.value = readPermissions()
        if (_permissions.value.contactsGranted) {
            viewModelScope.launch {
                val contacts = contactRepository.listDeviceContacts().take(50)
                _aliasUi.update { it.copy(deviceContacts = contacts) }
            }
        }
    }

    fun onAliasInputChange(value: String) = _aliasUi.update { it.copy(aliasInput = value, feedbackMessage = null) }
    fun onContactNameChange(value: String) = _aliasUi.update { it.copy(contactNameInput = value, feedbackMessage = null) }
    fun onPhoneChange(value: String) = _aliasUi.update { it.copy(phoneInput = value, feedbackMessage = null) }

    fun pickDeviceContact(contact: ResolvedContact) {
        _aliasUi.update {
            it.copy(
                contactNameInput = contact.displayName,
                phoneInput = contact.phoneNumber,
                feedbackMessage = null,
            )
        }
    }

    fun startEdit(entity: ContactAliasEntity) {
        _aliasUi.update {
            it.copy(
                editingId = entity.id,
                aliasInput = entity.aliasSpoken,
                contactNameInput = entity.contactName,
                phoneInput = entity.phoneNumber,
                feedbackMessage = null,
            )
        }
    }

    fun cancelEdit() {
        _aliasUi.update {
            it.copy(
                editingId = null,
                aliasInput = "",
                contactNameInput = "",
                phoneInput = "",
                feedbackMessage = null,
            )
        }
    }

    fun saveAlias() {
        val current = _aliasUi.value
        viewModelScope.launch {
            when (
                contactRepository.saveAlias(
                    aliasSpoken = current.aliasInput,
                    contactName = current.contactNameInput,
                    phoneNumber = current.phoneInput,
                    editingId = current.editingId,
                )
            ) {
                AliasSaveResult.Saved -> _aliasUi.update {
                    it.copy(
                        editingId = null,
                        aliasInput = "",
                        contactNameInput = "",
                        phoneInput = "",
                        feedbackMessage = "परिवारको नाम सुरक्षित भयो।",
                    )
                }
                AliasSaveResult.DuplicateAlias -> _aliasUi.update {
                    it.copy(feedbackMessage = "यो उपनाम पहिले नै राखिएको छ। कृपया अर्को नाम राख्नुहोस् वा पुरानो सम्पादन गर्नुहोस्।")
                }
                AliasSaveResult.InvalidInput -> _aliasUi.update {
                    it.copy(feedbackMessage = "कृपया उपनाम, पूरा नाम र फोन नम्बर सबै भर्नुहोस्।")
                }
            }
        }
    }

    fun deleteAlias(id: Long) {
        viewModelScope.launch {
            contactRepository.deleteAlias(id)
        }
    }

    fun setCloudFallbackEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setCloudFallbackEnabled(enabled) }
    }

    fun setDirectCallEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setDirectCallEnabled(enabled) }
    }

    fun setAiProxyUrl(url: String) {
        viewModelScope.launch { preferencesRepository.setAiProxyUrl(url) }
    }

    fun setGeminiApiKey(key: String) {
        viewModelScope.launch { preferencesRepository.setGeminiApiKey(key) }
    }

    fun completeOnboarding() {
        viewModelScope.launch { preferencesRepository.setOnboardingCompleted(true) }
    }

    private fun readPermissions(): PermissionStatus = PermissionStatus(
        microphoneGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED,
        contactsGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED,
        overlayGranted = Settings.canDrawOverlays(context),
        accessibilityEnabled = AccessibilityBridge.isConnected.value,
    )
}
