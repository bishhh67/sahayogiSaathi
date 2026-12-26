package com.example.sahayogi_sathi.speech

object NepaliVoicePrompts {

    fun confirmCall(contactName: String, retry: Boolean): String = if (retry) {
        "के तपाईं $contactName लाई कल गर्न चाहनुहुन्छ? हुन्छ वा हुँदैन भन्नुहोस्।"
    } else {
        "के तपाईं $contactName लाई कल गर्न चाहनुहुन्छ?"
    }

    fun cancelCall(contactName: String): String =
        "ठीक छ। म $contactName लाई कल गर्दिनँ।"

    fun contactNotFound(contactName: String): String =
        "मैले $contactName नामको सम्पर्क भेटिनँ। नाम फेरि भन्नुहोस् वा टाइप गर्नुहोस्।"

    fun contactsPermissionDenied(contactName: String): String =
        "सम्पर्क हेर्ने अनुमति छैन। म तपाईंले भन्नुभएको $contactName नाम प्रयोग गर्नेछु।"

    fun choiceFeedback(): String =
        "मैले त्यो विकल्प बुझिनँ। नाम वा पहिलो, दोस्रो, अथवा तेस्रो भन्नुहोस्।"

    const val CONFIRMATION_UNCLEAR =
        "स्पष्ट जवाफ सुनिएन। कृपया हुन्छ वा हुँदैन भन्नुहोस्।"
    const val TRY_AGAIN =
        "ठीक छ। सही नाम फेरि भन्नुहोस् वा टाइप गर्नुहोस्।"
    const val CHOOSE_CONTACT =
        "कुन व्यक्तिलाई कल गर्ने हो?"
    const val ACCESSIBILITY_REQUIRED =
        "कलको निर्देशन सुरु गर्न पहिले पहुँच सेवा खोल्नुहोस्।"
}
