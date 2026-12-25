package com.example.sahayogi_sathi.accessibility

import android.content.Context
import android.provider.Settings

enum class NavigationMode {
    BUTTONS,
    GESTURAL,
    UNKNOWN,
}

object NavigationModeDetector {

    fun detect(context: Context): NavigationMode {
        val secureSetting = Settings.Secure.getInt(
            context.contentResolver,
            NAVIGATION_MODE_SETTING,
            MODE_UNKNOWN,
        )
        decodeMode(secureSetting)?.let { return it }

        val resourceId = context.resources.getIdentifier(
            NAV_BAR_INTERACTION_MODE_RESOURCE,
            "integer",
            "android",
        )
        if (resourceId != 0) {
            decodeMode(context.resources.getInteger(resourceId))?.let { return it }
        }
        return NavigationMode.UNKNOWN
    }

    internal fun decodeMode(value: Int): NavigationMode? = when (value) {
        MODE_THREE_BUTTONS,
        MODE_TWO_BUTTONS -> NavigationMode.BUTTONS
        MODE_GESTURAL -> NavigationMode.GESTURAL
        else -> null
    }

    private const val NAVIGATION_MODE_SETTING = "navigation_mode"
    private const val NAV_BAR_INTERACTION_MODE_RESOURCE = "config_navBarInteractionMode"
    private const val MODE_UNKNOWN = -1
    private const val MODE_THREE_BUTTONS = 0
    private const val MODE_TWO_BUTTONS = 1
    private const val MODE_GESTURAL = 2
}
