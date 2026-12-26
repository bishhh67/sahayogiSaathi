package com.example.sahayogi_sathi.voice

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.sahayogi_sathi.MainActivity
import com.example.sahayogi_sathi.R

/**
 * Automatically starts [SathiVoiceService] after device boot on Android 11+ (MIUI 12.5).
 * Posts a gentle setup notification instead of crashing if required permissions are missing.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action !in SUPPORTED_ACTIONS) return

        Log.i(TAG, "Received boot broadcast action=$action")

        val hasAudio = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        val hasOverlay = Settings.canDrawOverlays(context)

        if (!hasAudio || !hasOverlay) {
            Log.w(
                TAG,
                "Skipping auto-start on $action: missing permissions (recordAudio=$hasAudio, overlay=$hasOverlay)",
            )
            postMissingPermissionNotification(context)
            return
        }

        val serviceIntent = SathiVoiceService.createStartIntent(
            context = context,
            reason = if (action == Intent.ACTION_LOCKED_BOOT_COMPLETED) {
                SathiVoiceService.REASON_LOCKED_BOOT
            } else {
                SathiVoiceService.REASON_BOOT_COMPLETED
            },
        )
        try {
            ContextCompat.startForegroundService(context, serviceIntent)
            Log.i(TAG, "Started SathiVoiceService from $action")
        } catch (e: SecurityException) {
            Log.w(TAG, "SecurityException starting SathiVoiceService from $action: ${e.message}")
            postMissingPermissionNotification(context)
        } catch (e: IllegalStateException) {
            Log.w(TAG, "IllegalStateException starting SathiVoiceService from $action: ${e.message}")
        }
    }

    private fun postMissingPermissionNotification(context: Context) {
        val notificationManager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val channel = NotificationChannel(
            SathiVoiceService.NOTIFICATION_CHANNEL_ID,
            context.getString(R.string.voice_notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(R.string.voice_notification_channel_desc)
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(channel)

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_REQUEST_CODE,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(context, SathiVoiceService.NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(context.getString(R.string.voice_boot_missing_perm_title))
            .setContentText(context.getString(R.string.voice_boot_missing_perm_body))
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(context.getString(R.string.voice_boot_missing_perm_body)),
            )
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        notificationManager.notify(MISSING_PERM_NOTIFICATION_ID, notification)
    }

    companion object {
        private const val TAG = "SathiVoiceService"
        private const val NOTIFICATION_REQUEST_CODE = 2041
        private const val MISSING_PERM_NOTIFICATION_ID = 2042
        private val SUPPORTED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON",
        )
    }
}
