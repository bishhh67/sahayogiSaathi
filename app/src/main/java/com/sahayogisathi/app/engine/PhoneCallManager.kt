package com.sahayogisathi.app.engine

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import com.sahayogisathi.app.core.AppLog
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Handles normal phone calling and WhatsApp launch/availability checks safely.
 *
 * Policy:
 * - Prefers [Intent.ACTION_DIAL] (opens the system dialer with the number pre-filled —
 *   safe, needs no `CALL_PHONE` permission, lets the user see and confirm the number).
 * - Only uses [Intent.ACTION_CALL] when `directCallEnabled == true` AND `CALL_PHONE`
 *   runtime permission is granted AND the caller has already obtained explicit HIGH-risk confirmation.
 */
@Singleton
class PhoneCallManager @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    fun hasCallPhonePermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED

    fun openDialer(phoneNumber: String): Boolean {
        val clean = phoneNumber.trim()
        if (clean.isEmpty()) return false
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(clean)}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            AppLog.i(TAG, "Opened system dialer")
            true
        }.onFailure { AppLog.e(TAG, "Failed opening dialer", it) }.getOrDefault(false)
    }

    /** Caller MUST obtain explicit HIGH-risk voice confirmation before invoking this. */
    fun placeDirectCall(phoneNumber: String): Boolean {
        if (!hasCallPhonePermission()) {
            return openDialer(phoneNumber)
        }
        val clean = phoneNumber.trim()
        if (clean.isEmpty()) return false
        val intent = Intent(Intent.ACTION_CALL, Uri.parse("tel:${Uri.encode(clean)}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            AppLog.i(TAG, "Initiated direct call after confirmation")
            true
        }.onFailure { AppLog.e(TAG, "Failed placing direct call", it) }.getOrDefault(false)
    }

    fun isWhatsAppInstalled(): Boolean =
        WHATSAPP_PACKAGES.any { pkg ->
            context.packageManager.getLaunchIntentForPackage(pkg) != null
        }

    fun openWhatsApp(): Boolean {
        for (pkg in WHATSAPP_PACKAGES) {
            val intent = context.packageManager.getLaunchIntentForPackage(pkg) ?: continue
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            val launched = runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (launched) return true
        }
        return false
    }

    companion object {
        private const val TAG = "PhoneCallMgr"
        val WHATSAPP_PACKAGES = listOf("com.whatsapp", "com.whatsapp.w4b")
    }
}
