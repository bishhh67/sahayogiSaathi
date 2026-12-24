package com.sahayogisathi.app.screen

/**
 * Nepali-to-English and UI synonym mappings used by [TargetMatcher] so users can say
 * natural Nepali terms ("भिडियो कल", "फोन", "खोज्नुहोस्", "पछाडि") and match real
 * English/Nepali Android UI labels without hardcoding view IDs.
 */
object UiSynonyms {

    private val GROUPS: List<Set<String>> = listOf(
        setOf("video call", "video", "start video call", "भिडियो कल", "भिडियो फोन", "video phone"),
        setOf("voice call", "audio call", "call", "phone", "dial", "फोन", "कल", "आवाज कल"),
        setOf("back", "navigate up", "up", "pachhadi", "पछाडि", "फिर्ता"),
        setOf("search", "find", "khoja", "खोज्नुहोस्", "खोज", "ask meta ai or search"),
        setOf("send", "pathaunu", "पठाउनुहोस्", "पठाऊ"),
        setOf("end call", "hang up", "cut call", "phone kata", "कल काट्नुहोस्"),
        setOf("mute", "unmute", "chup", "आवाज बन्द"),
        setOf("speaker", "loudspeaker", "स्पिकर"),
        setOf("chats", "messages", "सन्देश"),
        setOf("calls", "call log", "कलहरू"),
        setOf("contacts", "new chat", "सम्पर्क"),
        setOf("settings", "सेटिङ", "सेटिङ्स"),
        setOf("home", "मुख्य", "घर"),
        setOf("play", "चलाउनुहोस्"),
        setOf("pause", "रोक्नुहोस्"),
        setOf("more options", "menu", "थप विकल्प"),
    )

    /** Returns all synonym strings associated with [query] (including [query] itself). */
    fun expand(query: String): Set<String> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptySet()
        val result = linkedSetOf(q)
        for (group in GROUPS) {
            if (q in group) {
                result.addAll(group)
            }
        }
        return result
    }
}
