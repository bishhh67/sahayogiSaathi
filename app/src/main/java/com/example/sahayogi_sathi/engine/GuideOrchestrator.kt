package com.example.sahayogi_sathi.engine

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import com.example.sahayogi_sathi.accessibility.AccessibilityActionExecutor
import com.example.sahayogi_sathi.accessibility.AutofillResult
import com.example.sahayogi_sathi.accessibility.SathiAccessibilityService
import com.example.sahayogi_sathi.accessibility.NavigationMode
import com.example.sahayogi_sathi.accessibility.NavigationModeDetector
import com.example.sahayogi_sathi.BuildConfig
import com.example.sahayogi_sathi.llm.LlmRecoveryClient
import com.example.sahayogi_sathi.model.GuideOverlayType
import com.example.sahayogi_sathi.model.RecoveryAction
import com.example.sahayogi_sathi.model.RecoveryStatus
import com.example.sahayogi_sathi.model.TaskFlow
import com.example.sahayogi_sathi.model.TaskFlowLoader
import com.example.sahayogi_sathi.model.UiNodeSnapshot
import com.example.sahayogi_sathi.model.UiScreenSnapshot
import com.example.sahayogi_sathi.overlay.OverlayManager
import com.example.sahayogi_sathi.speech.SpeechInstructionDeduplicator
import com.example.sahayogi_sathi.speech.TtsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private data class DeferredRecovery(
    val snapshot: UiScreenSnapshot,
    val action: RecoveryAction,
    val source: String,
)

data class GuideSessionState(
    val isRunning: Boolean = false,
    val isCompleted: Boolean = false,
    val isRecovering: Boolean = false,
    val flowTitle: String = "",
    val contactName: String = "Kevin",
    val currentStepId: String? = null,
    val currentInstruction: String = "",
    val currentPackage: String = "",
    val statusMessage: String = "",
    val autofillStatus: String? = null,
    val recoverySource: String? = null,
    val recoveryReason: String? = null,
    val isPausedForSystemPanel: Boolean = false,
)

/**
 * Central state machine coordinating the deterministic [RuleEngine],
 * Smart Search Bar Autofill ([AccessibilityActionExecutor]),
 * and Milestone 4 deviation recovery ([DeviationDetector] + [LlmRecoveryClient]).
 */
object GuideOrchestrator {

    private const val TAG = "SathiOrchestrator"
    private const val PREFER_NEPALI_SPEECH = true
    private const val PRE_AUTOFILL_HIGHLIGHT_DELAY_MS = 550L
    private const val POST_AUTOFILL_REFRESH_DELAY_MS = 500L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val deviationDetector = DeviationDetector()
    private val llmRecoveryClient = LlmRecoveryClient()

    private var appContext: Context? = null
    private var ttsManager: TtsManager? = null
    private var serviceTtsManager: TtsManager? = null
    private var activeFlow: TaskFlow? = null
    private var activeFlowKind: ActiveFlowKind = ActiveFlowKind.WHATSAPP_CALL
    private var activeContactName: String = "Kevin"
    private var activeQueryText: String = "bhajan"
    private var activeGoalText: String = ""
    private var launcherPackages: Set<String> = emptySet()
    private var engineState = RuleEngineState()
    private val spokenInstructions = SpeechInstructionDeduplicator()
    private var lastExpectedStepId: String? = null

    private var snapshotCollectorJob: Job? = null
    private var systemPanelCollectorJob: Job? = null
    private var autofillJob: Job? = null
    private var recoveryJob: Job? = null
    private var notificationPanelOpen = false
    private var notificationPanelGeneration = 0
    private var deferredRecoveryAction: DeferredRecovery? = null

    private val _state = MutableStateFlow(GuideSessionState())
    val state: StateFlow<GuideSessionState> = _state.asStateFlow()

    private enum class ActiveFlowKind {
        WHATSAPP_CALL,
        YOUTUBE_SEARCH_PLAY,
    }

    private fun activeTts(): TtsManager? = serviceTtsManager ?: ttsManager

    private fun navigateHome(): Boolean {
        val service = SathiAccessibilityService.instance ?: return false
        return try {
            val succeeded = service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            Log.i(TAG, "GLOBAL_ACTION_HOME result=$succeeded")
            succeeded
        } catch (e: Exception) {
            Log.w(TAG, "GLOBAL_ACTION_HOME failed: ${e.message}")
            false
        }
    }

    fun attachTts(manager: TtsManager) {
        ttsManager = manager
    }

    fun detachTts(manager: TtsManager) {
        if (ttsManager === manager) {
            ttsManager = null
        }
    }

    fun attachServiceTts(manager: TtsManager) {
        serviceTtsManager = manager
    }

    fun detachServiceTts(manager: TtsManager) {
        if (serviceTtsManager === manager) {
            serviceTtsManager = null
        }
    }

    fun performGlobalBack(): Boolean {
        val service = SathiAccessibilityService.instance ?: return false
        return try {
            val ok = service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            Log.i(TAG, "GLOBAL_ACTION_BACK result=$ok")
            ok
        } catch (e: Exception) {
            Log.w(TAG, "Failed GLOBAL_ACTION_BACK: ${e.message}")
            false
        }
    }

    fun startYouTubeSearchPlay(
        context: Context,
        query: String,
        goToHome: Boolean = true,
    ): Boolean {
        val cleanedQuery = com.example.sahayogi_sathi.voice.EnglishSearchNormalizer
            .toEnglishQuery(query)
            .ifEmpty { "bhajan" }
        val appCtx = context.applicationContext
        appContext = appCtx

        val flow = try {
            TaskFlowLoader.loadFromAssets(
                context = appCtx,
                assetPath = TaskFlowLoader.YOUTUBE_SEARCH_PLAY_ASSET,
                parameters = mapOf("query" to cleanedQuery),
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load YouTube flow asset: ${e.message}", e)
            _state.value = GuideSessionState(
                statusMessage = "Could not start YouTube guidance. Please try again.",
            )
            return false
        }

        stopInternal(hideOverlay = true, stopSpeech = false)

        activeFlow = flow
        activeFlowKind = ActiveFlowKind.YOUTUBE_SEARCH_PLAY
        activeQueryText = cleanedQuery
        activeGoalText = "Search and play $cleanedQuery on YouTube."
        launcherPackages = discoverLauncherPackages(appCtx)
        engineState = RuleEngineState()
        deviationDetector.reset()
        spokenInstructions.reset()
        lastExpectedStepId = null

        val intro = GuideSpeech.introYouTube(cleanedQuery, PREFER_NEPALI_SPEECH)
        _state.value = GuideSessionState(
            isRunning = true,
            isCompleted = false,
            isRecovering = false,
            flowTitle = flow.title,
            contactName = cleanedQuery,
            currentInstruction = intro,
            statusMessage = "Guided YouTube mode active for \"$cleanedQuery\".",
            autofillStatus = null,
            recoverySource = null,
            recoveryReason = null,
        )
        speakIfNew("intro_${flow.id}", intro)

        snapshotCollectorJob = scope.launch {
            SathiAccessibilityService.latestSnapshot.collect { snapshot ->
                if (snapshot != null && _state.value.isRunning) {
                    onSnapshot(snapshot)
                }
            }
        }
        systemPanelCollectorJob = scope.launch {
            SathiAccessibilityService.isNotificationShadeOpen.collect(::onNotificationPanelChanged)
        }

        // Use AccessibilityService for navigation because this can be invoked while the app is backgrounded.
        if (goToHome) {
            if (!navigateHome()) {
                stopInternal(hideOverlay = true, stopSpeech = false)
                _state.value = _state.value.copy(
                    isRunning = false,
                    isRecovering = false,
                    statusMessage = "Could not navigate to Home. Check that Accessibility Service is enabled.",
                )
                return false
            }
        } else {
            SathiAccessibilityService.instance?.captureSnapshotNow()
        }

        return true
    }

    fun startWhatsAppVideoCall(
        context: Context,
        contactName: String,
        goToHome: Boolean = true,
    ): Boolean {
        val cleanedContact = com.example.sahayogi_sathi.voice.EnglishSearchNormalizer
            .toEnglishContact(contactName)
            .ifEmpty { "Kevin" }
        val appCtx = context.applicationContext
        appContext = appCtx

        val flow = try {
            TaskFlowLoader.loadFromAssets(
                context = appCtx,
                assetPath = TaskFlowLoader.WHATSAPP_VIDEO_CALL_ASSET,
                parameters = mapOf("contact" to cleanedContact),
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load flow asset: ${e.message}", e)
            _state.value = GuideSessionState(
                contactName = cleanedContact,
                statusMessage = "Could not start guidance. Please try again.",
            )
            return false
        }

        stopInternal(hideOverlay = true, stopSpeech = false)

        activeFlow = flow
        activeFlowKind = ActiveFlowKind.WHATSAPP_CALL
        activeContactName = cleanedContact
        activeGoalText = "Video call $cleanedContact on WhatsApp."
        launcherPackages = discoverLauncherPackages(appCtx)
        engineState = RuleEngineState()
        deviationDetector.reset()
        spokenInstructions.reset()
        lastExpectedStepId = null

        val intro = GuideSpeech.introWhatsApp(cleanedContact, PREFER_NEPALI_SPEECH)
        _state.value = GuideSessionState(
            isRunning = true,
            isCompleted = false,
            isRecovering = false,
            flowTitle = flow.title,
            contactName = cleanedContact,
            currentInstruction = intro,
            statusMessage = "Guided mode active. Follow the blinking guides and voice instructions.",
            autofillStatus = null,
            recoverySource = null,
            recoveryReason = null,
        )
        speakIfNew("intro_${flow.id}", intro)

        snapshotCollectorJob = scope.launch {
            SathiAccessibilityService.latestSnapshot.collect { snapshot ->
                if (snapshot != null && _state.value.isRunning) {
                    onSnapshot(snapshot)
                }
            }
        }
        systemPanelCollectorJob = scope.launch {
            SathiAccessibilityService.isNotificationShadeOpen.collect(::onNotificationPanelChanged)
        }

        if (goToHome) {
            if (!navigateHome()) {
                stopInternal(hideOverlay = true, stopSpeech = false)
                _state.value = _state.value.copy(
                    isRunning = false,
                    isRecovering = false,
                    statusMessage = "Could not navigate to Home. Check that Accessibility Service is enabled.",
                )
                return false
            }
        } else {
            SathiAccessibilityService.instance?.captureSnapshotNow()
        }

        Log.i(TAG, "Started flow '${flow.id}' for contact='$cleanedContact', launchers=$launcherPackages")
        return true
    }

    fun repeatCurrentInstruction() {
        val instruction = _state.value.currentInstruction
        if (instruction.isNotBlank()) {
            activeTts()?.speak(instruction)
        }
    }

    fun stopGuidance() {
        stopInternal(hideOverlay = true, stopSpeech = true)
        _state.value = _state.value.copy(
            isRunning = false,
            isRecovering = false,
            currentStepId = null,
            statusMessage = "Guidance stopped.",
        )
        Log.i(TAG, "Guidance stopped by user")
    }

    private fun stopInternal(hideOverlay: Boolean, stopSpeech: Boolean) {
        snapshotCollectorJob?.cancel()
        snapshotCollectorJob = null
        systemPanelCollectorJob?.cancel()
        systemPanelCollectorJob = null
        notificationPanelOpen = false
        deferredRecoveryAction = null
        autofillJob?.cancel()
        autofillJob = null
        recoveryJob?.cancel()
        recoveryJob = null
        activeFlow = null
        deviationDetector.reset()
        if (hideOverlay) OverlayManager.hide()
        if (stopSpeech) activeTts()?.stop()
    }

    private fun onSnapshot(snapshot: UiScreenSnapshot) {
        val receivedAtMs = SystemClock.elapsedRealtime()
        if (BuildConfig.DEBUG) {
            Log.d(
                TAG,
                "screen_snapshot_received_elapsed_ms=$receivedAtMs snapshot_epoch_ms=${snapshot.timestampMillis} " +
                    "package=${snapshot.packageName}",
            )
        }
        if (SathiAccessibilityService.isNotificationShadeOpen.value) return
        val ctx = appContext ?: return
        val flow = activeFlow ?: return
        val selfPkg = ctx.packageName
        if (snapshot.packageName == selfPkg) return

        // Avoid interrupting an active click-to-expand / autofill sequence
        if (autofillJob?.isActive == true) return

        // 1. Check for wrong-package deviation (e.g., user tapped Facebook instead of WhatsApp)
        val wrongPkgDeviation = deviationDetector.checkWrongPackage(
            snapshot = snapshot,
            expectedPackage = flow.targetPackage,
            launcherPackages = launcherPackages,
            selfPackage = selfPkg,
            expectedStepId = lastExpectedStepId,
        )
        if (wrongPkgDeviation != null) {
            triggerRecovery(ctx, wrongPkgDeviation)
            return
        }

        // If user is still sitting inside a non-expected, non-launcher app, stay in recovery mode
        val isExpectedOrLauncher =
            snapshot.packageName == flow.targetPackage || snapshot.packageName in launcherPackages ||
                KnownLauncherPackages.all.contains(snapshot.packageName)
        if (!isExpectedOrLauncher) {
            return
        }

        // 2. Evaluate happy-path Rule Engine (or YouTubeGuideFlow)
        val ruleStartedAtMs = SystemClock.elapsedRealtime()
        val decision = when (activeFlowKind) {
            ActiveFlowKind.WHATSAPP_CALL -> RuleEngine.evaluate(
                snapshot = snapshot,
                flow = flow,
                contactName = activeContactName,
                launcherPackages = launcherPackages,
                state = engineState,
                preferNepali = PREFER_NEPALI_SPEECH,
            )
            ActiveFlowKind.YOUTUBE_SEARCH_PLAY -> YouTubeGuideFlow.evaluate(
                snapshot = snapshot,
                flow = flow,
                query = activeQueryText,
                state = YouTubeGuideFlow.fromRuleState(engineState),
                launcherPackages = launcherPackages,
                preferNepali = PREFER_NEPALI_SPEECH,
            )
        }
        if (BuildConfig.DEBUG) {
            val decisionName = when (decision) {
                is RuleDecision.ShowGuide -> "show_guide:${decision.step.id}"
                is RuleDecision.Waiting -> "waiting"
                is RuleDecision.Completed -> "completed"
            }
            val decidedAtMs = SystemClock.elapsedRealtime()
            Log.d(
                TAG,
                "rule_decision_elapsed_ms=$decidedAtMs eval_ms=${decidedAtMs - ruleStartedAtMs} " +
                    "decision=$decisionName package=${snapshot.packageName}",
            )
        }

        when (decision) {
            is RuleDecision.ShowGuide -> {
                // Returning from deviation -> seamlessly resume Rule Engine
                if (_state.value.isRecovering) {
                    Log.i(TAG, "Back on expected path (${snapshot.packageName}); resuming Rule Engine")
                    recoveryJob?.cancel()
                    recoveryJob = null
                    deviationDetector.reset()
                    spokenInstructions.reset() // force speaking the resumed step clearly
                } else {
                    deviationDetector.clearWaiting()
                }

                engineState = decision.updatedState
                lastExpectedStepId = decision.step.id
                renderOverlay(ctx, decision.overlayType, decision.targetNode)
                speakIfNew("${decision.step.id}_${decision.overlayType}", decision.speakText)

                _state.value = _state.value.copy(
                    isRecovering = false,
                    currentStepId = decision.step.id,
                    currentInstruction = decision.speakText,
                    currentPackage = snapshot.packageName,
                    statusMessage = "Step: ${decision.step.id}",
                    recoveryReason = null,
                )

                if (decision.shouldAutofill &&
                    decision.targetNode != null &&
                    !decision.autofillQuery.isNullOrBlank()
                ) {
                    triggerSearchAutofill(decision.targetNode, decision.autofillQuery)
                }
            }

            is RuleDecision.Waiting -> {
                engineState = decision.updatedState
                val stuckDeviation = deviationDetector.checkUnexpectedScreen(
                    snapshot = snapshot,
                    expectedPackage = flow.targetPackage,
                    expectedStepId = lastExpectedStepId,
                    waitingReason = decision.statusMessage,
                    isAutofillActive = autofillJob?.isActive == true,
                )
                if (stuckDeviation != null) {
                    triggerRecovery(ctx, stuckDeviation)
                    return
                }

                if (!_state.value.isRecovering) {
                    OverlayManager.hide()
                    if (!decision.speakText.isNullOrBlank()) {
                        speakIfNew("wait_${decision.statusMessage}", decision.speakText)
                    }
                    _state.value = _state.value.copy(
                        currentPackage = snapshot.packageName,
                        statusMessage = decision.statusMessage,
                    )
                }
            }

            is RuleDecision.Completed -> {
                engineState = decision.updatedState
                OverlayManager.hide()
                speakIfNew("completed_${activeFlowKind}", decision.speakText)
                val completedMessage = if (activeFlowKind == ActiveFlowKind.YOUTUBE_SEARCH_PLAY) {
                    "Completed! Video playing on YouTube."
                } else {
                    "Completed! Video call started."
                }
                _state.value = _state.value.copy(
                    isRunning = false,
                    isCompleted = true,
                    isRecovering = false,
                    currentStepId = "completed",
                    currentInstruction = decision.speakText,
                    currentPackage = snapshot.packageName,
                    statusMessage = completedMessage,
                )
                stopInternal(hideOverlay = false, stopSpeech = false)
            }
        }
    }

    private fun onNotificationPanelChanged(panelOpen: Boolean) {
        if (notificationPanelOpen == panelOpen) return
        notificationPanelOpen = panelOpen
        if (!_state.value.isRunning) return

        if (panelOpen) {
            OverlayManager.hideHighlight()
            appContext?.let(OverlayManager::showNotificationPanelSwipeUp)
            notificationPanelGeneration += 1
            val instruction = GuideSpeech.notificationPanelOpen(PREFER_NEPALI_SPEECH)
            _state.value = _state.value.copy(
                currentInstruction = instruction,
                statusMessage = "Paused while the notification panel is open.",
                isPausedForSystemPanel = true,
            )
            speakIfNew("notification_panel_$notificationPanelGeneration", instruction)
        } else {
            OverlayManager.clearNotificationPanelSwipeUp()
            spokenInstructions.reset()
            _state.value = _state.value.copy(
                statusMessage = "Notification panel closed. Resuming this step.",
                isPausedForSystemPanel = false,
            )
            val deferredRecovery = deferredRecoveryAction
            if (deferredRecovery != null) {
                deferredRecoveryAction = null
                appContext?.let { context ->
                    applyRecoveryAction(
                        context,
                        deferredRecovery.snapshot,
                        deferredRecovery.action,
                        deferredRecovery.source,
                    )
                }
            } else {
                SathiAccessibilityService.instance?.captureSnapshotNow()
            }
        }
    }

    private fun activeTargetAppLabel(): String =
        if (activeFlowKind == ActiveFlowKind.YOUTUBE_SEARCH_PLAY) "YouTube" else "WhatsApp"

    private fun triggerRecovery(context: Context, deviation: DeviationEvent) {
        recoveryJob?.cancel()
        val appLabel = activeTargetAppLabel()
        Log.i(TAG, "Deviation detected (${deviation.type}) while guiding $appLabel")

        val lastInstruction = _state.value.currentInstruction
        _state.value = _state.value.copy(
            isRecovering = true,
            currentPackage = deviation.actualPackage,
            statusMessage = "You left $appLabel. Finding the best way back…",
            recoveryReason = deviation.reason,
        )

        recoveryJob = scope.launch {
            val result = llmRecoveryClient.requestRecovery(
                goal = activeGoalText,
                deviation = deviation,
                lastInstruction = lastInstruction,
                preferNepali = PREFER_NEPALI_SPEECH,
            )
            if (!_state.value.isRunning) return@launch
            applyRecoveryAction(context, deviation.snapshot, result.action, result.source)
        }
    }

    private fun applyRecoveryAction(
        context: Context,
        snapshot: UiScreenSnapshot,
        action: RecoveryAction,
        source: String,
    ) {
        if (SathiAccessibilityService.isNotificationShadeOpen.value) {
            deferredRecoveryAction = DeferredRecovery(snapshot, action, source)
            return
        }

        when (action.status) {
            RecoveryStatus.RESUME_RULE -> {
                Log.i(TAG, "Recovery returned RESUME_RULE ($source)")
                _state.value = _state.value.copy(
                    isRecovering = false,
                    recoverySource = source,
                    recoveryReason = null,
                    statusMessage = "Resuming guided flow…",
                )
                SathiAccessibilityService.instance?.captureSnapshotNow()
            }

            RecoveryStatus.DONE -> {
                OverlayManager.hide()
                speakIfNew("recovery_done_${activeFlowKind}", action.speak)
                _state.value = _state.value.copy(
                    isRunning = false,
                    isCompleted = true,
                    isRecovering = false,
                    currentInstruction = action.speak,
                    recoverySource = source,
                    statusMessage = "Completed.",
                )
                stopInternal(hideOverlay = false, stopSpeech = false)
            }

            RecoveryStatus.CANNOT_HELP -> {
                OverlayManager.hide()
                speakIfNew("recovery_cannot_help_${action.reason}", action.speak)
                _state.value = _state.value.copy(
                    isRecovering = true,
                    currentInstruction = action.speak,
                    recoverySource = source,
                    recoveryReason = action.reason,
                    statusMessage = "Recovery paused — tap Stop or return to ${activeTargetAppLabel()}.",
                )
            }

            RecoveryStatus.RECOVER -> {
                val wantsBackGuidance = action.speak.contains("back", ignoreCase = true) ||
                    action.speak.contains("ब्याक") ||
                    action.speak.contains("पछाडि")
                val spokenText = if (wantsBackGuidance) {
                    when (NavigationModeDetector.detect(context)) {
                        NavigationMode.GESTURAL -> {
                            OverlayManager.showBackGesture(context)
                            GuideSpeech.backGesture(PREFER_NEPALI_SPEECH)
                        }
                        NavigationMode.BUTTONS,
                        NavigationMode.UNKNOWN -> {
                            val backBounds = SathiAccessibilityService.instance?.findSystemBackButtonBounds()
                            if (backBounds != null) {
                                OverlayManager.showHighlight(context, backBounds)
                                GuideSpeech.backButtonHighlighted(PREFER_NEPALI_SPEECH)
                            } else {
                                Log.w(TAG, "System Back bounds unavailable; showing the navigation-bar hint")
                                OverlayManager.showBackButtonHint(context)
                                GuideSpeech.backButtonHint(PREFER_NEPALI_SPEECH)
                            }
                        }
                    }
                } else {
                    val targetBounds = action.resolveBounds(snapshot)
                    when (action.overlayType) {
                        GuideOverlayType.HIGHLIGHT_RECT -> {
                            if (targetBounds != null) {
                                OverlayManager.showHighlight(context, targetBounds)
                            } else {
                                OverlayManager.hide()
                            }
                        }
                        GuideOverlayType.SWIPE_UP -> OverlayManager.showSwipeUp(context)
                        GuideOverlayType.SCROLL_DOWN -> OverlayManager.showScrollDown(context)
                        GuideOverlayType.SCROLL_UP -> OverlayManager.showScrollUp(context)
                        GuideOverlayType.SWIPE_LEFT -> OverlayManager.showSwipeLeft(context)
                        GuideOverlayType.SWIPE_RIGHT -> OverlayManager.showSwipeRight(context)
                        GuideOverlayType.NONE -> OverlayManager.hide()
                    }
                    action.speak
                }

                speakIfNew("recover_${action.reason}_$spokenText", spokenText)

                _state.value = _state.value.copy(
                    isRecovering = true,
                    currentStepId = "recovering",
                    currentInstruction = spokenText,
                    recoverySource = source,
                    recoveryReason = action.reason.ifBlank { _state.value.recoveryReason },
                    statusMessage = "Guiding you back to ${activeTargetAppLabel()}.",
                )

                // If LLM explicitly requested autofilling a visible search field
                val autofillText = action.autofillText
                val targetNode = action.resolveTargetNode(snapshot)
                if (!autofillText.isNullOrBlank() && targetNode != null) {
                    triggerSearchAutofill(targetNode, autofillText)
                }
            }
        }
    }

    private fun triggerSearchAutofill(targetNode: UiNodeSnapshot, query: String) {
        val service = SathiAccessibilityService.instance ?: return
        _state.value = _state.value.copy(autofillStatus = "Typing \"$query\" in search bar…")

        autofillJob = scope.launch {
            delay(PRE_AUTOFILL_HIGHLIGHT_DELAY_MS)
            if (!_state.value.isRunning || SathiAccessibilityService.isNotificationShadeOpen.value) {
                return@launch
            }

            val result = AccessibilityActionExecutor.autofillSearchBar(
                service = service,
                targetSnapshot = targetNode,
                query = query,
            )

            when (result) {
                is AutofillResult.Success -> {
                    Log.i(TAG, "Smart search autofill succeeded via ${result.method}")
                    if (activeFlowKind == ActiveFlowKind.YOUTUBE_SEARCH_PLAY) {
                        val submitted = AccessibilityActionExecutor.submitSearchWithImeEnter(
                            service = service,
                            targetSnapshot = targetNode,
                        )
                        if (submitted) {
                            engineState = engineState.copy(youtubeSearchSubmitted = true)
                            Log.i("SathiYouTubeGuide", "Auto-submitted YouTube search for '$query'")
                        }
                    }
                    _state.value = _state.value.copy(
                        autofillStatus = "Typed \"$query\" in the search bar.",
                    )
                    delay(POST_AUTOFILL_REFRESH_DELAY_MS)
                    if (_state.value.isRunning && !SathiAccessibilityService.isNotificationShadeOpen.value) {
                        service.captureSnapshotNow()
                    }
                }

                is AutofillResult.ExpandedOnly -> {
                    Log.w(TAG, "Search bar expanded only: ${result.reason}")
                    _state.value = _state.value.copy(
                        autofillStatus = "Search opened; please type \"$query\".",
                    )
                    speakIfNew(
                        "search_opened_type_manually_$query",
                        GuideSpeech.searchOpenedTypeManually(query, PREFER_NEPALI_SPEECH),
                    )
                }

                is AutofillResult.Failed -> {
                    Log.w(TAG, "Search autofill failed: ${result.reason}")
                    _state.value = _state.value.copy(
                        autofillStatus = "Please tap the blinking search bar and type \"$query\".",
                    )
                    speakIfNew(
                        "search_autofill_failed_$query",
                        GuideSpeech.searchAutofillFailed(query, PREFER_NEPALI_SPEECH),
                    )
                }
            }
        }
    }

    private fun renderOverlay(
        context: Context,
        overlayType: GuideOverlayType,
        targetNode: UiNodeSnapshot?,
    ) {
        when (overlayType) {
            GuideOverlayType.NONE -> OverlayManager.hide()
            GuideOverlayType.SWIPE_UP -> OverlayManager.showSwipeUp(context)
            GuideOverlayType.SCROLL_DOWN -> OverlayManager.showScrollDown(context)
            GuideOverlayType.SCROLL_UP -> OverlayManager.showScrollUp(context)
            GuideOverlayType.SWIPE_LEFT -> OverlayManager.showSwipeLeft(context)
            GuideOverlayType.SWIPE_RIGHT -> OverlayManager.showSwipeRight(context)
            GuideOverlayType.HIGHLIGHT_RECT -> {
                if (targetNode != null) {
                    OverlayManager.showHighlight(context, targetNode.toRectF())
                } else {
                    OverlayManager.hide()
                }
            }
        }
    }

    private fun speakIfNew(stepKey: String, text: String) {
        if (!spokenInstructions.shouldSpeak(stepKey)) return
        activeTts()?.speak(text)
    }

    private fun discoverLauncherPackages(context: Context): Set<String> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolved = try {
            context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to query launcher packages: ${e.message}")
            emptyList()
        }
        return resolved.mapNotNull { it.activityInfo?.packageName }.toSet()
    }

}
