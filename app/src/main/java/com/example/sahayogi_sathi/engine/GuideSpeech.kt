package com.example.sahayogi_sathi.engine

import com.example.sahayogi_sathi.model.GuideOverlayType

/**
 * Central spoken/instruction strings in short, crisp Devanagari Nepali (for `ne-NP` TTS)
 * and calm English fallback (when a Nepali TTS voice pack is unavailable).
 *
 * App names in Nepali strings use Devanagari (`व्हाट्सएप`, `युट्युब`) so the `ne-NP` voice
 * does not stumble switching between English and Nepali mid-sentence.
 */
object GuideSpeech {

    private fun nepaliAppName(appLabel: String): String = when {
        appLabel.equals("WhatsApp", ignoreCase = true) -> "व्हाट्सएप"
        appLabel.equals("YouTube", ignoreCase = true) -> "युट्युब"
        appLabel.equals("Facebook", ignoreCase = true) -> "फेसबुक"
        appLabel.equals("Settings", ignoreCase = true) -> "सेटिङ्स"
        appLabel.equals("Chrome", ignoreCase = true) -> "क्रोम"
        appLabel.equals("Camera", ignoreCase = true) -> "क्यामेरा"
        else -> appLabel
    }

    fun introWhatsApp(contactName: String, nepali: Boolean): String = if (nepali) {
        "व्हाट्सएपमा $contactName लाई कल गरौं।"
    } else {
        "Let's call $contactName on WhatsApp."
    }

    fun introYouTube(query: String, nepali: Boolean): String = if (nepali) {
        "युट्युबमा $query खोजौं।"
    } else {
        "Let's find $query on YouTube."
    }

    fun homeOpenDrawer(appLabel: String, nepali: Boolean): String = if (nepali) {
        "तलबाट माथि सार्नुहोस्।"
    } else {
        "Swipe up from the bottom of the screen to open your apps and find $appLabel."
    }

    fun launcherGesture(gesture: GuideOverlayType, appLabel: String, nepali: Boolean): String = if (nepali) {
        val app = nepaliAppName(appLabel)
        when (gesture) {
            GuideOverlayType.SCROLL_DOWN -> "$app खोज्न माथि सार्नुहोस्।"
            GuideOverlayType.SCROLL_UP -> "$app खोज्न तल सार्नुहोस्।"
            GuideOverlayType.SWIPE_LEFT -> "$app खोज्न बायाँ सार्नुहोस्।"
            GuideOverlayType.SWIPE_RIGHT -> "$app खोज्न दायाँ सार्नुहोस्।"
            else -> "$app खोज्नुहोस्।"
        }
    } else {
        when (gesture) {
            GuideOverlayType.SCROLL_DOWN -> "Swipe up on the app list to scroll down toward $appLabel."
            GuideOverlayType.SCROLL_UP -> "Swipe down on the app list to scroll up toward $appLabel."
            GuideOverlayType.SWIPE_LEFT -> "Swipe left to see the next home screen page and look for $appLabel."
            GuideOverlayType.SWIPE_RIGHT -> "Swipe right to return to the previous home screen page and look for $appLabel."
            else -> "Swipe through the visible apps to find $appLabel."
        }
    }

    fun launcherNotFoundOnPage(appLabel: String, nepali: Boolean): String = if (nepali) {
        val app = nepaliAppName(appLabel)
        "यहाँ $app भेटिएन। अर्को पेज हेर्नुहोस्।"
    } else {
        "I could not find $appLabel on this page. Try another home page or open the app list."
    }

    fun tapAppIcon(appLabel: String, nepali: Boolean): String = if (nepali) {
        val app = nepaliAppName(appLabel)
        "चम्किरहेको $app मा थिच्नुहोस्।"
    } else {
        "Tap the blinking $appLabel icon."
    }

    fun whatsAppTapContact(contactName: String, filtered: Boolean, nepali: Boolean): String = if (nepali) {
        if (filtered) {
            "अब $contactName को नाममा थिच्नुहोस्।"
        } else {
            "$contactName को नाममा थिच्नुहोस्।"
        }
    } else {
        if (filtered) {
            "Great! Now tap on $contactName's name."
        } else {
            "Tap on $contactName's name in the list."
        }
    }

    fun whatsAppAutofillSearch(contactName: String, nepali: Boolean): String = if (nepali) {
        "म सर्चमा $contactName लेखिदिन्छु।"
    } else {
        "$contactName isn't at the top, so I'll type $contactName's name in the search bar for you."
    }

    fun whatsAppTapSearchManually(contactName: String, nepali: Boolean): String = if (nepali) {
        "$contactName खोज्न सर्चमा थिच्नुहोस्।"
    } else {
        "Tap the blinking search bar to search for $contactName."
    }

    fun whatsAppNoResults(contactName: String, nepali: Boolean): String = if (nepali) {
        "$contactName भेटिएन।"
    } else {
        "I could not find $contactName in WhatsApp. Please check the spelling."
    }

    fun whatsAppTapVideoCall(contactName: String, nepali: Boolean): String = if (nepali) {
        "माथि दायाँ भिडियो कलमा थिच्नुहोस्।"
    } else {
        "Now tap the video call button at the top right to call $contactName."
    }

    fun whatsAppCompleted(contactName: String, nepali: Boolean): String = if (nepali) {
        "$contactName सँग कल सुरु भयो।"
    } else {
        "Great job! You started a video call with $contactName."
    }

    fun youTubeTapSearch(nepali: Boolean): String = if (nepali) {
        "माथि दायाँ सर्चमा थिच्नुहोस्।"
    } else {
        "Tap the blinking Search icon at the top right of YouTube."
    }

    fun youTubeAutofillSearch(query: String, nepali: Boolean): String = if (nepali) {
        "म सर्चमा $query लेखिदिन्छु।"
    } else {
        "I will type $query in the YouTube search bar for you."
    }

    fun youTubeTapSuggestion(query: String, nepali: Boolean): String = if (nepali) {
        "खोज्न $query मा थिच्नुहोस्।"
    } else {
        "Tap on $query in the list to search."
    }

    fun youTubeTapFirstVideo(query: String, nepali: Boolean): String = if (nepali) {
        "माथिको भिडियोमा थिच्नुहोस्।"
    } else {
        "Now tap the blinking video at the top to play $query."
    }

    fun youTubeShortsWarning(query: String, nepali: Boolean): String = if (nepali) {
        "यो सर्ट्स हो। पछाडि थिच्नुहोस्।"
    } else {
        "You opened Shorts by mistake. Tap Back to return and find $query."
    }

    fun youTubeCompleted(query: String, nepali: Boolean): String = if (nepali) {
        "भिडियो सुरु भयो।"
    } else {
        "Enjoy your $query on YouTube!"
    }

    fun notificationPanelOpen(nepali: Boolean): String = if (nepali) {
        "माथिको प्यानल खुल्यो। तलबाट माथि सार्नुहोस्।"
    } else {
        "The notification panel is open. Swipe up from the bottom of the screen to close it. I will continue from where we left off."
    }

    fun backGesture(nepali: Boolean): String = if (nepali) {
        "बायाँ छेउबाट बीचतिर सार्नुहोस्।"
    } else {
        "Swipe from the left edge of the screen toward the middle to go back."
    }

    fun backButtonHighlighted(nepali: Boolean): String = if (nepali) {
        "तल चम्किरहेको ब्याक थिच्नुहोस्।"
    } else {
        "Tap the highlighted Back button in the navigation bar to return."
    }

    fun backButtonHint(nepali: Boolean): String = if (nepali) {
        "तलको ब्याक बटन थिच्नुहोस्।"
    } else {
        "Tap the Back button in the navigation bar to return."
    }

    fun searchOpenedTypeManually(query: String, nepali: Boolean): String = if (nepali) {
        "सर्च खुल्यो। $query लेख्नुहोस्।"
    } else {
        "I opened the search bar. Please type $query."
    }

    fun searchAutofillFailed(query: String, nepali: Boolean): String = if (nepali) {
        "सर्चमा थिचेर $query लेख्नुहोस्।"
    } else {
        "Please tap the blinking search bar and type $query."
    }

    fun wrongAppFallback(actualApp: String, expectedApp: String, nepali: Boolean): String = if (nepali) {
        val actual = nepaliAppName(actualApp)
        val expected = nepaliAppName(expectedApp)
        "$actual खुल्यो। ब्याक थिचेर $expected मा जानुहोस्।"
    } else {
        "You opened $actualApp by mistake. Tap Back to return to $expectedApp."
    }

    fun unexpectedScreenFallback(expectedApp: String, nepali: Boolean): String = if (nepali) {
        val expected = nepaliAppName(expectedApp)
        "ब्याक थिचेर $expected मा फर्किनुहोस्।"
    } else {
        "This screen looks different than expected. Tap Back to return to $expectedApp."
    }
}
