package com.example.sahayogi_sathi

import com.example.sahayogi_sathi.accessibility.NavigationMode
import com.example.sahayogi_sathi.accessibility.NavigationModeDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NavigationModeDetectorTest {

    @Test
    fun decodesAndroidNavigationModes() {
        assertEquals(NavigationMode.BUTTONS, NavigationModeDetector.decodeMode(0))
        assertEquals(NavigationMode.BUTTONS, NavigationModeDetector.decodeMode(1))
        assertEquals(NavigationMode.GESTURAL, NavigationModeDetector.decodeMode(2))
        assertNull(NavigationModeDetector.decodeMode(-1))
    }
}
