package com.sahayogisathi.app.engine

import com.sahayogisathi.app.nlu.ScrollDirection
import com.sahayogisathi.app.screen.AccessibilityBridge
import javax.inject.Inject
import javax.inject.Singleton

/** Handles system-level Back, Home, and Scroll navigation cleanly. */
@Singleton
class NavigationManager @Inject constructor(
    private val systemLauncher: SystemActionLauncher,
) {
    fun goBack(): Boolean =
        AccessibilityBridge.getService()?.performBack() ?: systemLauncher.goBack()

    fun goHome(): Boolean =
        AccessibilityBridge.getService()?.performHome() ?: systemLauncher.goHome()

    suspend fun scroll(direction: ScrollDirection): Boolean =
        AccessibilityBridge.getService()?.scrollScreen(direction) ?: false
}
