package com.example.sahayogi_sathi.utils

import android.app.AppOpsManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import androidx.core.net.toUri
import com.example.sahayogi_sathi.accessibility.SathiAccessibilityService

data class PermissionStatus(
    val accessibilityEnabled: Boolean,
    val overlayGranted: Boolean,
    val batteryOptimizationIgnored: Boolean,
    /**
     * Best-effort check for MIUI "Display pop-up windows while running in the background"
     * (AppOps code 10021). Returns null when the check is unavailable on the current ROM.
     */
    val miuiBackgroundPopupGranted: Boolean?,
    val isMiui: Boolean,
) {
    val canShowOverlay: Boolean
        get() = accessibilityEnabled || overlayGranted
}

/**
 * Checks required permissions and launches device/MIUI 12.5 settings pages safely
 * with graceful fallbacks to the standard App Details screen.
 */
object MiuiPermissionHelper {

    private const val TAG = "MiuiPermissionHelper"
    private const val MIUI_OP_BACKGROUND_START_ACTIVITY = 10021
    private const val MIUI_SECURITY_CENTER = "com.miui.securitycenter"
    private const val MIUI_AUTOSTART_ACTIVITY =
        "com.miui.permcenter.autostart.AutoStartManagementActivity"
    private const val MIUI_PERM_EDITOR_ACTION = "miui.intent.action.APP_PERM_EDITOR"
    private const val MIUI_PERM_EDITOR_CLASS_ALT =
        "com.miui.permcenter.permissions.PermissionsEditorActivity"
    private const val MIUI_PERM_EDITOR_CLASS_LEGACY =
        "com.miui.permcenter.permissions.AppPermissionsEditorActivity"

    fun getPermissionStatus(context: Context): PermissionStatus = PermissionStatus(
        accessibilityEnabled = isAccessibilityServiceEnabled(context),
        overlayGranted = isOverlayPermissionGranted(context),
        batteryOptimizationIgnored = isBatteryOptimizationIgnored(context),
        miuiBackgroundPopupGranted = checkMiuiBackgroundPopup(context),
        isMiui = isMiuiDevice(),
    )

    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        if (SathiAccessibilityService.isServiceConnected.value) {
            return true
        }
        val expectedComponent = ComponentName(context, SathiAccessibilityService::class.java)
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false

        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabledServices)
        while (splitter.hasNext()) {
            val componentName = ComponentName.unflattenFromString(splitter.next())
            if (componentName == expectedComponent) {
                return true
            }
        }
        return false
    }

    fun isOverlayPermissionGranted(context: Context): Boolean =
        Settings.canDrawOverlays(context)

    fun isBatteryOptimizationIgnored(context: Context): Boolean {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            ?: return false
        return powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun isMiuiDevice(): Boolean {
        val manufacturer = Build.MANUFACTURER.orEmpty()
        if (manufacturer.equals("Xiaomi", ignoreCase = true) ||
            manufacturer.equals("POCO", ignoreCase = true) ||
            manufacturer.equals("Redmi", ignoreCase = true)
        ) {
            return true
        }
        return try {
            val systemProps = Class.forName("android.os.SystemProperties")
            val get = systemProps.getMethod("get", String::class.java)
            val rawValue = get.invoke(null, "ro.miui.ui.version.name")
            rawValue is String && rawValue.isNotBlank()
        } catch (_: Exception) {
            false
        }
    }

    private fun checkMiuiBackgroundPopup(context: Context): Boolean? {
        if (!isMiuiDevice()) return null
        return try {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
                ?: return null
            val method = AppOpsManager::class.java.getMethod(
                "checkOpNoThrow",
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                String::class.java,
            )
            val mode = method.invoke(
                appOps,
                MIUI_OP_BACKGROUND_START_ACTIVITY,
                Process.myUid(),
                context.packageName,
            ) as? Int ?: return null
            mode == AppOpsManager.MODE_ALLOWED
        } catch (e: Exception) {
            Log.d(TAG, "Unable to query MIUI background pop-up AppOp: ${e.message}")
            null
        }
    }

    fun openAccessibilitySettings(context: Context) {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        launchSafely(context, intent) {
            openAppDetailsSettings(context)
        }
    }

    fun openOverlaySettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            "package:${context.packageName}".toUri(),
        )
        launchSafely(context, intent) {
            openAppDetailsSettings(context)
        }
    }

    fun openMiuiPopupSettings(context: Context) {
        val candidates = listOf(
            Intent(MIUI_PERM_EDITOR_ACTION).apply {
                setClassName(MIUI_SECURITY_CENTER, MIUI_PERM_EDITOR_CLASS_ALT)
                putExtra("extra_pkgname", context.packageName)
            },
            Intent(MIUI_PERM_EDITOR_ACTION).apply {
                setClassName(MIUI_SECURITY_CENTER, MIUI_PERM_EDITOR_CLASS_LEGACY)
                putExtra("extra_pkgname", context.packageName)
            },
            Intent(MIUI_PERM_EDITOR_ACTION).apply {
                putExtra("extra_pkgname", context.packageName)
            },
        )
        launchFirstAvailable(context, candidates) {
            openAppDetailsSettings(context)
        }
    }

    fun openMiuiAutostartSettings(context: Context) {
        val autostartIntent = Intent().apply {
            component = ComponentName(MIUI_SECURITY_CENTER, MIUI_AUTOSTART_ACTIVITY)
        }
        launchSafely(context, autostartIntent) {
            openMiuiPopupSettings(context)
        }
    }

    fun openBatteryOptimizationSettings(context: Context) {
        val candidates = buildList {
            if (!isBatteryOptimizationIgnored(context)) {
                add(
                    Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        "package:${context.packageName}".toUri(),
                    )
                )
            }
            add(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
        launchFirstAvailable(context, candidates) {
            openAppDetailsSettings(context)
        }
    }

    fun openAppDetailsSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            "package:${context.packageName}".toUri(),
        )
        launchSafely(context, intent)
    }

    private fun launchFirstAvailable(
        context: Context,
        intents: List<Intent>,
        fallback: () -> Unit,
    ) {
        for (intent in intents) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
                // Try next intent
            } catch (e: SecurityException) {
                Log.w(TAG, "SecurityException launching $intent: ${e.message}")
            }
        }
        fallback()
    }

    private fun launchSafely(
        context: Context,
        intent: Intent,
        fallback: (() -> Unit)? = null,
    ) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to launch intent $intent: ${e.message}")
            fallback?.invoke()
        }
    }
}
