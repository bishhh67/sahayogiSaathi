package com.sahayogisathi.app.ui.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import androidx.core.app.NotificationCompat
import com.sahayogisathi.app.R
import com.sahayogisathi.app.core.AppLog
import com.sahayogisathi.app.ui.MainActivity
import com.sahayogisathi.app.voice.VoiceCommandManager
import com.sahayogisathi.app.voice.VoiceStatus
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.abs

/**
 * Draggable floating Sahayogi Bubble (`TYPE_APPLICATION_OVERLAY`) that stays accessible over
 * WhatsApp, YouTube, and the Home screen.
 *
 * - Runs as a foreground service (`microphone` type) so elderly users can tap the bubble from
 *   inside any app and speak immediately in Nepali.
 * - Snaps gently to the nearest screen edge after dragging.
 * - Stops safely if `SYSTEM_ALERT_WINDOW` permission is revoked.
 */
@AndroidEntryPoint
class FloatingBubbleService : Service() {

    @Inject
    lateinit var voiceCommandManager: VoiceCommandManager

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var windowManager: WindowManager? = null
    private var bubbleView: ImageView? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (!Settings.canDrawOverlays(this)) {
            AppLog.w(TAG, "Overlay permission missing; cannot start FloatingBubbleService")
            _isRunning.value = false
            stopSelf()
            return START_NOT_STICKY
        }

        startForegroundSafely()
        attachBubbleIfNeeded()
        observeVoiceState()
        _isRunning.value = true
        return START_STICKY
    }

    override fun onDestroy() {
        _isRunning.value = false
        serviceScope.cancel()
        bubbleView?.let { v -> runCatching { windowManager?.removeView(v) } }
        bubbleView = null
        super.onDestroy()
    }

    private fun startForegroundSafely() {
        createNotificationChannel()
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, FloatingBubbleService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("सहयोगी साथी चालु छ")
            .setContentText("तैरने बटन थिचेर नेपालीमा बोल्नुहोस्।")
            .setContentIntent(openIntent)
            .addAction(R.drawable.ic_stop, "बन्द गर्नुहोस्", stopIntent)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                )
            } catch (t: Throwable) {
                // Fallback if microphone permission hasn't been granted yet on API 34+
                AppLog.w(TAG, "Starting foreground without microphone type", t)
                startForeground(NOTIFICATION_ID, notification)
            }
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "सहयोगी साथी तैरने बटन",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "अरू एपमाथि सहयोगी साथीको तैरने बटन देखाउन।"
        }
        nm.createNotificationChannel(channel)
    }

    private fun attachBubbleIfNeeded() {
        if (bubbleView != null) return
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        windowManager = wm
        val density = resources.displayMetrics.density
        val sizePx = (72 * density).toInt()
        val padPx = (16 * density).toInt()

        val view = ImageView(this).apply {
            setImageResource(R.drawable.ic_mic)
            setColorFilter(Color.WHITE)
            setPadding(padPx, padPx, padPx, padPx)
            contentDescription = "सहयोगी साथी बोल्नुहोस्"
            elevation = 8f * density
            background = createBubbleBackground(Color.parseColor("#FFC4122F"))
        }

        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = resources.displayMetrics.widthPixels - sizePx - (12 * density).toInt()
            y = (resources.displayMetrics.heightPixels * 0.45f).toInt()
        }

        view.setOnTouchListener(createDragOrClickListener(wm, params, sizePx))
        runCatching { wm.addView(view, params) }
            .onSuccess {
                bubbleView = view
                layoutParams = params
            }
            .onFailure {
                AppLog.e(TAG, "Failed to attach floating bubble", it)
                stopSelf()
            }
    }

    private fun createDragOrClickListener(
        wm: WindowManager,
        params: WindowManager.LayoutParams,
        bubbleSize: Int,
    ): View.OnTouchListener {
        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        val slopPx = (12 * resources.displayMetrics.density).toInt()

        return View.OnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > slopPx || abs(dy) > slopPx) moved = true
                    params.x = initialX + dx
                    params.y = initialY + dy
                    runCatching { wm.updateViewLayout(v, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        v.performClick()
                        voiceCommandManager.toggleListening()
                    } else {
                        // Snap to nearest horizontal edge so the bubble stays out of the center
                        val screenW = resources.displayMetrics.widthPixels
                        val margin = (10 * resources.displayMetrics.density).toInt()
                        params.x = if (params.x + bubbleSize / 2 < screenW / 2) {
                            margin
                        } else {
                            screenW - bubbleSize - margin
                        }
                        runCatching { wm.updateViewLayout(v, params) }
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun observeVoiceState() {
        serviceScope.launch {
            voiceCommandManager.state.collect { voice ->
                val isListening = voice.status == VoiceStatus.LISTENING
                bubbleView?.let { v ->
                    v.setImageResource(if (isListening) R.drawable.ic_stop else R.drawable.ic_mic)
                    v.background = createBubbleBackground(
                        if (isListening) Color.parseColor("#FF1B7F3B") else Color.parseColor("#FFC4122F"),
                    )
                }
            }
        }
    }

    private fun createBubbleBackground(fillColor: Int): GradientDrawable {
        val density = resources.displayMetrics.density
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fillColor)
            setStroke((3 * density).toInt(), Color.WHITE)
        }
    }

    companion object {
        private const val TAG = "FloatingBubble"
        private const val CHANNEL_ID = "sahayogi_bubble_channel"
        private const val NOTIFICATION_ID = 4101
        const val ACTION_STOP = "com.sahayogisathi.app.STOP_BUBBLE"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, FloatingBubbleService::class.java)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingBubbleService::class.java))
        }
    }
}
