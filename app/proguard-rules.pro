# --- Sahayogi Sathi R8 rules ---

# kotlinx.serialization: keep generated serializers for @Serializable classes.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers @kotlinx.serialization.Serializable class com.sahayogisathi.app.** {
    *** Companion;
    *** INSTANCE;
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class com.sahayogisathi.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Accessibility service & services are referenced from the manifest (kept by AAPT rules),
# but keep their names stable for the accessibility settings component name.
-keep class com.sahayogisathi.app.screen.SahayogiAccessibilityService { *; }

# OkHttp optional platform classes
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Strip verbose/debug logging in release builds.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
