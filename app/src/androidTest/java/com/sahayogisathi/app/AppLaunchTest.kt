package com.sahayogisathi.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sahayogisathi.app.ui.MainActivity
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class AppLaunchTest {
    @get:Rule(order = 0)
    val hilt = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    @Before
    fun setUp() = hilt.inject()

    @Test
    fun mainScreenDisplaysElderlyControls() {
        compose.onNodeWithText("सहयोगी साथी").assertIsDisplayed()
        compose.onNodeWithText("बोल्नुहोस्").assertIsDisplayed()
        compose.onNodeWithContentDescription("बोल्नुहोस्").assertIsDisplayed()
        compose.onNodeWithText("सिकाउने मोड (Teach Mode)").assertIsDisplayed()
        compose.onNodeWithText("फेरि सुन्नुहोस्").assertIsDisplayed()
        compose.onNodeWithText("फेरि बोल्नुहोस्").assertIsDisplayed()
        compose.onNodeWithText("तैरने बटन (Floating Bubble)").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun setupFlowNavigatesThroughDisclosurePermissionsAndAliases() {
        compose.onNodeWithText("सेटिङ").performClick()
        compose.onNodeWithText("सहयोगी साथी सेटअप").assertIsDisplayed()
        compose.onNodeWithText("गोपनीयता र सहायक सेवा जानकारी").assertIsDisplayed()

        compose.onNodeWithText("अनुमतिहरू सेट गर्नुहोस् →").performScrollTo().performClick()
        compose.onNodeWithText("आवश्यक अनुमतिहरू").assertIsDisplayed()

        compose.onNodeWithText("परिवारका नामहरू राख्नुहोस् →").performScrollTo().performClick()
        compose.onNodeWithText("परिवारका उपनामहरू").assertIsDisplayed()

        compose.onNodeWithText("सकियो — मुख्य स्क्रिनमा जानुहोस्").performScrollTo().performClick()
        compose.onNodeWithText("बोल्नुहोस्").assertIsDisplayed()
    }
}
