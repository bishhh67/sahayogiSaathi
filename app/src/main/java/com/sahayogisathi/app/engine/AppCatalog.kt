package com.sahayogisathi.app.engine

/** Catalog of approved MVP apps with candidate Android package names and Nepali display labels. */
object AppCatalog {

    data class AppEntry(
        val key: String,
        val displayNepali: String,
        val displayRoman: String,
        val packages: List<String>,
    )

    private val ENTRIES: Map<String, AppEntry> = listOf(
        AppEntry("whatsapp", "व्हाट्सएप", "WhatsApp", listOf("com.whatsapp", "com.whatsapp.w4b")),
        AppEntry("youtube", "युट्युब", "YouTube", listOf("com.google.android.youtube")),
        AppEntry(
            "camera",
            "क्यामेरा",
            "Camera",
            listOf("com.google.android.GoogleCamera", "com.android.camera2", "com.sec.android.app.camera"),
        ),
        AppEntry(
            "gallery",
            "ग्यालरी",
            "Gallery",
            listOf("com.google.android.apps.photos", "com.sec.android.gallery3d", "com.android.gallery3d"),
        ),
        AppEntry("settings", "सेटिङ", "Settings", listOf("com.android.settings")),
        AppEntry(
            "contacts",
            "सम्पर्क सूची",
            "Contacts",
            listOf("com.google.android.contacts", "com.android.contacts", "com.samsung.android.app.contacts"),
        ),
        AppEntry(
            "clock",
            "घडी",
            "Clock",
            listOf("com.google.android.deskclock", "com.android.deskclock", "com.sec.android.app.clockpackage"),
        ),
        AppEntry(
            "phone",
            "फोन",
            "Phone",
            listOf("com.google.android.dialer", "com.android.dialer", "com.samsung.android.dialer"),
        ),
    ).associateBy { it.key }

    fun find(appKey: String?): AppEntry? = appKey?.lowercase()?.trim()?.let { ENTRIES[it] }
}
