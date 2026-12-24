package com.sahayogisathi.app.core

/**
 * A short spoken/displayed Nepali sentence paired with a Romanized fallback.
 *
 * Devanagari is always shown on screen and spoken when the device has a Nepali (`ne-NP`)
 * or Hindi (`hi-IN`) TTS voice. If a device only has an English/default TTS engine,
 * [roman] is spoken instead so the user still hears intelligible Nepali words rather
 * than silence or gibberish.
 */
data class NepaliPhrase(
    val devanagari: String,
    val roman: String = devanagari,
) {
    fun forTts(supportsDevanagari: Boolean): String =
        if (supportsDevanagari) devanagari else roman
}

object NepaliPrompts {
    val GREETING = NepaliPhrase(
        devanagari = "नमस्ते! म सहयोगी साथी हुँ। बोल्नुहोस् बटन थिचेर भन्नुहोस्।",
        roman = "Namaste! Ma Sahayogi Sathi hu. Bolnuhos button thichera bhannuhos.",
    )
    val LISTENING = NepaliPhrase(
        devanagari = "सुन्दैछु, बोल्नुहोस्।",
        roman = "Sundaichhu, bolnuhos.",
    )
    val DID_NOT_UNDERSTAND = NepaliPhrase(
        devanagari = "मैले राम्ररी बुझिनँ। कृपया फेरि बिस्तारै भन्नुहोस्।",
        roman = "Maile ramrari bujhina. Kripaya pheri bistarai bhannuhos.",
    )
    val NO_SPEECH_HEARD = NepaliPhrase(
        devanagari = "आवाज सुनिएन। फेरि बोल्नुहोस् बटन थिचेर भन्नुहोस्।",
        roman = "Awaaj suniyena. Pheri bolnuhos button thichera bhannuhos.",
    )
    val MIC_PERMISSION_NEEDED = NepaliPhrase(
        devanagari = "सुन्नको लागि माइक्रोफोनको अनुमति चाहिन्छ। कृपया अनुमति दिनुहोस्।",
        roman = "Sunnako lagi microphone ko anumati chahinchha. Kripaya anumati dinuhos.",
    )
    val STT_UNAVAILABLE = NepaliPhrase(
        devanagari = "यो फोनमा आवाज चिन्ने सेवा उपलब्ध छैन।",
        roman = "Yo phone ma awaaj chinne sewa upalabdha chhaina.",
    )
    val NETWORK_NEEDED_FOR_STT = NepaliPhrase(
        devanagari = "आवाज चिन्न इन्टरनेट चाहियो। कृपया इन्टरनेट जाँच गर्नुहोस्।",
        roman = "Awaaj chinna internet chahiyo. Kripaya internet jaanch garnuhos.",
    )
    val OPENING_WHATSAPP = NepaliPhrase(
        devanagari = "व्हाट्सएप खोल्दैछु।",
        roman = "WhatsApp kholdaichhu.",
    )
    val WHATSAPP_NOT_INSTALLED = NepaliPhrase(
        devanagari = "यो फोनमा व्हाट्सएप राखिएको छैन।",
        roman = "Yo phone ma WhatsApp rakhieko chhaina.",
    )
    val OPENING_YOUTUBE = NepaliPhrase(
        devanagari = "युट्युब खोल्दैछु।",
        roman = "YouTube kholdaichhu.",
    )
    val YOUTUBE_NOT_INSTALLED = NepaliPhrase(
        devanagari = "यो फोनमा युट्युब राखिएको छैन।",
        roman = "Yo phone ma YouTube rakhieko chhaina.",
    )
    val GOING_HOME = NepaliPhrase(
        devanagari = "मुख्य स्क्रिनमा जाँदैछु।",
        roman = "Mukhya screen ma jaandaichhu.",
    )
    val GOING_BACK = NepaliPhrase(
        devanagari = "पछाडि जाँदैछु।",
        roman = "Pachhadi jaandaichhu.",
    )
    val BACK_NEEDS_ACCESSIBILITY = NepaliPhrase(
        devanagari = "पछाडि जान फोनको तलको पछाडि बटन थिच्नुहोस्, वा सेटिङमा सहायक सेवा खोल्नुहोस्।",
        roman = "Pachhadi jana phone ko talako back button thichnuhos, wa setting ma sahayak sewa kholnuhos.",
    )
    val BUBBLE_PERMISSION_NEEDED = NepaliPhrase(
        devanagari = "तैरने बटनको लागि अरू एपमाथि देखाउने अनुमति दिनुहोस्।",
        roman = "Tairane button ko lagi aru app mathi dekhaune anumati dinuhos.",
    )
    val CANCELLED = NepaliPhrase(
        devanagari = "ठीक छ, रोकियो।",
        roman = "Thik chha, rokiyo.",
    )
}
