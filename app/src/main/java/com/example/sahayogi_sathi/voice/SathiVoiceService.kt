package com.example.sahayogi_sathi.voice

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.sahayogi_sathi.MainActivity
import com.example.sahayogi_sathi.R
import com.example.sahayogi_sathi.engine.GuideOrchestrator
import com.example.sahayogi_sathi.overlay.VoiceBubbleOverlay
import com.example.sahayogi_sathi.overlay.VoiceBubbleState
import com.example.sahayogi_sathi.speech.TtsManager
import com.example.sahayogi_sathi.speech.TtsManagerProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persistent foreground service keeping Sahayogi Sathi's floating voice bubble and
 * hands-free Nepali wake-word loop alive on Android 11 (MIUI 12.5).
 */
class SathiVoiceService : Service() {

    private var ttsManager: TtsManager? = null
    private var voiceManager: AlwaysOnVoiceManager? = null
    private var coordinator: VoiceCommandCoordinator? = null
    private var screenReceiverRegistered = false
    private var currentVoiceState: AlwaysOnVoiceState = AlwaysOnVoiceState.IDLE_LISTENING
    private var currentVoicePrompt: String? = null
    private var ttsVoiceNotice: String? = null

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_ON -> voiceManager?.setScreenOn(true)
                Intent.ACTION_SCREEN_OFF -> voiceManager?.setScreenOn(false)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        Log.i(TAG, "SathiVoiceService onCreate")
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START
        val reason = intent?.getStringExtra(EXTRA_START_REASON) ?: "manual"

        when (action) {
            ACTION_STOP -> {
                Log.i(TAG, "SathiVoiceService stopping (action=ACTION_STOP)")
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_TOGGLE_MUTE -> {
                val manager = voiceManager
                if (manager != null) {
                    val paused = manager.toggleManualPause()
                    updateNotification(if (paused) AlwaysOnVoiceState.PAUSED else AlwaysOnVoiceState.IDLE_LISTENING)
                }
                return START_STICKY
            }

            ACTION_PAUSE_FOR_EXTERNAL_STT -> {
                voiceManager?.setExternalSttActive(true)
                return START_STICKY
            }

            ACTION_RESUME_AFTER_EXTERNAL_STT -> {
                voiceManager?.setExternalSttActive(false)
                return START_STICKY
            }
        }

        val hasAudio = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        val hasOverlay = Settings.canDrawOverlays(this)

        startAsForeground(hasAudio = hasAudio)
        Log.i(TAG, "SathiVoiceService started (reason=$reason, recordAudio=$hasAudio, overlay=$hasOverlay)")

        if (!hasAudio || !hasOverlay) {
            Log.w(TAG, "Missing required permissions for full always-on voice (audio=$hasAudio, overlay=$hasOverlay)")
            updateNotification(AlwaysOnVoiceState.PAUSED)
            return START_STICKY
        }

        initializeVoicePipelineIfNeeded()
        _isRunning.value = true
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTaskRemoved(rootIntent: Intent?) {
        Log.i(TAG, "onTaskRemoved — keeping SathiVoiceService alive")
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        Log.i(TAG, "SathiVoiceService onDestroy")
        unregisterScreenReceiver()
        coordinator?.shutdown()
        coordinator = null
        voiceManager?.shutdown()
        voiceManager = null
        VoiceBubbleOverlay.hide()
        ttsManager?.let { tts ->
            GuideOrchestrator.detachServiceTts(tts)
            tts.setOnSpeakingChangedListener(null)
            TtsManagerProvider.release(tts)
        }
        ttsManager = null
        _isRunning.value = false
        _voiceState.value = AlwaysOnVoiceState.PAUSED
        super.onDestroy()
    }

    private fun initializeVoicePipelineIfNeeded() {
        if (voiceManager != null) {
            if (!VoiceBubbleOverlay.isAttached) {
                attachBubble()
            }
            return
        }

        val tts = TtsManagerProvider.acquire(this)
        ttsManager = tts
        GuideOrchestrator.attachServiceTts(tts)
        tts.whenInitialized { _, canSpeak ->
            ttsVoiceNotice = when {
                !canSpeak -> getString(R.string.voice_notification_no_offline_voice)
                tts.hasLowQualityOfflineVoice -> getString(R.string.voice_notification_low_quality_voice)
                else -> null
            }
            updateNotification(currentVoiceState)
        }

        val coord = VoiceCommandCoordinator(
            context = this,
            ttsManager = tts,
            onStateTransition = { newState ->
                currentVoiceState = newState
                _voiceState.value = newState
                voiceManager?.setState(newState)
                updateNotification(newState)
            },
            onPromptChanged = { prompt ->
                currentVoicePrompt = prompt
                updateNotification(currentVoiceState)
            },
        )
        coordinator = coord

        val manager = AlwaysOnVoiceManager(
            context = this,
            onTranscript = { state, alternatives ->
                coord.onTranscript(state, alternatives)
            },
            onBubbleStateChanged = { bubbleState ->
                VoiceBubbleOverlay.updateState(bubbleState)
            },
            onCaptureTimeout = {
                coord.onCaptureTimeout()
            },
        )
        voiceManager = manager

        tts.setOnSpeakingChangedListener { speaking ->
            manager.setTtsSpeaking(speaking)
        }

        registerScreenReceiver()
        attachBubble()
        currentVoiceState = AlwaysOnVoiceState.IDLE_LISTENING
        _voiceState.value = currentVoiceState
        manager.start()
        updateNotification(currentVoiceState)
    }

    private fun attachBubble() {
        VoiceBubbleOverlay.show(
            context = this,
            initialState = VoiceBubbleState.IDLE_LISTENING,
            onTap = {
                val manager = voiceManager ?: return@show
                val paused = manager.toggleManualPause()
                val newState = if (paused) AlwaysOnVoiceState.PAUSED else AlwaysOnVoiceState.IDLE_LISTENING
                currentVoiceState = newState
                _voiceState.value = newState
                updateNotification(newState)
            },
        )
    }

    private fun startAsForeground(hasAudio: Boolean) {
        val notification = buildNotification(currentVoiceState)
        val serviceType = if (hasAudio) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
            0
        }
        try {
            if (serviceType != 0) {
                startForeground(NOTIFICATION_ID, notification, serviceType)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Foreground mic type rejected (${e.message}); falling back to default type")
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(state: AlwaysOnVoiceState) {
        val nm = getSystemService(NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.notify(NOTIFICATION_ID, buildNotification(state))
    }

    private fun buildNotification(state: AlwaysOnVoiceState): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openAppPending = PendingIntent.getActivity(
            this,
            REQ_OPEN_APP,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val toggleMuteIntent = Intent(this, SathiVoiceService::class.java).apply {
            action = ACTION_TOGGLE_MUTE
        }
        val toggleMutePending = PendingIntent.getService(
            this,
            REQ_TOGGLE_MUTE,
            toggleMuteIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = Intent(this, SathiVoiceService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            REQ_STOP,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val contentText = when (state) {
            AlwaysOnVoiceState.IDLE_LISTENING -> getString(R.string.voice_notification_idle)
            AlwaysOnVoiceState.COMMAND_CAPTURE -> getString(R.string.voice_notification_active)
            AlwaysOnVoiceState.CONFIRMING -> getString(R.string.voice_notification_confirming)
            AlwaysOnVoiceState.CHECKING -> getString(R.string.voice_notification_checking)
            AlwaysOnVoiceState.GUIDING -> getString(R.string.voice_notification_guiding)
            AlwaysOnVoiceState.PAUSED -> getString(R.string.voice_notification_muted)
        }
        val muteLabel = if (state == AlwaysOnVoiceState.PAUSED) {
            getString(R.string.voice_notification_action_resume)
        } else {
            getString(R.string.voice_notification_action_mute)
        }

        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(getString(R.string.voice_notification_title))
            .setContentText(currentVoicePrompt ?: ttsVoiceNotice ?: contentText)
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(currentVoicePrompt ?: ttsVoiceNotice ?: contentText),
            )
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openAppPending)
            .addAction(0, muteLabel, toggleMutePending)
            .addAction(0, getString(R.string.voice_notification_action_stop), stopPending)
            .build()
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            NOTIFICATION_CHANNEL_ID,
            getString(R.string.voice_notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.voice_notification_channel_desc)
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun registerScreenReceiver() {
        if (screenReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        registerReceiver(screenStateReceiver, filter)
        screenReceiverRegistered = true
    }

    private fun unregisterScreenReceiver() {
        if (!screenReceiverRegistered) return
        try {
            unregisterReceiver(screenStateReceiver)
        } catch (_: IllegalArgumentException) {
        }
        screenReceiverRegistered = false
    }

    companion object {
        private const val TAG = "SathiVoiceService"
        const val NOTIFICATION_CHANNEL_ID = "sathi_voice_channel"
        private const val NOTIFICATION_ID = 2001

        private const val REQ_OPEN_APP = 2010
        private const val REQ_TOGGLE_MUTE = 2011
        private const val REQ_STOP = 2012

        const val ACTION_START = "com.example.sahayogi_sathi.voice.START"
        const val ACTION_STOP = "com.example.sahayogi_sathi.voice.STOP"
        const val ACTION_TOGGLE_MUTE = "com.example.sahayogi_sathi.voice.TOGGLE_MUTE"
        const val ACTION_PAUSE_FOR_EXTERNAL_STT = "com.example.sahayogi_sathi.voice.PAUSE_EXTERNAL_STT"
        const val ACTION_RESUME_AFTER_EXTERNAL_STT = "com.example.sahayogi_sathi.voice.RESUME_EXTERNAL_STT"
        const val EXTRA_START_REASON = "extra_start_reason"

        const val REASON_BOOT_COMPLETED = "BOOT_COMPLETED"
        const val REASON_LOCKED_BOOT = "LOCKED_BOOT_COMPLETED"
        const val REASON_USER_APP = "USER_APP"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        private val _voiceState = MutableStateFlow(AlwaysOnVoiceState.PAUSED)
        val voiceState: StateFlow<AlwaysOnVoiceState> = _voiceState.asStateFlow()

        fun createStartIntent(context: Context, reason: String = REASON_USER_APP): Intent =
            Intent(context, SathiVoiceService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_START_REASON, reason)
            }

        fun createStopIntent(context: Context): Intent =
            Intent(context, SathiVoiceService::class.java).apply {
                action = ACTION_STOP
            }

        fun setExternalSttActive(context: Context, active: Boolean) {
            if (!_isRunning.value) return
            val action = if (active) ACTION_PAUSE_FOR_EXTERNAL_STT else ACTION_RESUME_AFTER_EXTERNAL_STT
            try {
                context.startService(Intent(context, SathiVoiceService::class.java).apply {
                    this.action = action
                })
            } catch (e: Exception) {
                Log.d(TAG, "Skipped external STT signal ($action): ${e.message}")
            }
        }
    }
}
