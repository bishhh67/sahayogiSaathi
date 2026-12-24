package com.sahayogisathi.app.core

import android.util.Log

/**
 * Privacy-aware logger.
 *
 * Rules enforced here:
 *  - Debug/verbose output is emitted only in debuggable builds.
 *  - [sensitive] content (anything derived from screen contents, recognised speech, contact
 *    names or phone numbers) is never written in release builds, and is length-limited in
 *    debug builds. Callers must route such data through [sensitive] rather than string
 *    interpolation into normal messages.
 */
object AppLog {
    @Volatile
    private var debuggable: Boolean = false

    /** When true (JVM unit tests), log to stdout instead of android.util.Log. */
    @Volatile
    var jvmMode: Boolean = runCatching { Class.forName("org.junit.Test"); true }.getOrDefault(false)

    fun init(debuggable: Boolean) {
        this.debuggable = debuggable
        jvmMode = false
    }

    fun d(tag: String, msg: String) {
        if (!debuggable && !jvmMode) return
        emit(Log.DEBUG, tag, msg, null)
    }

    fun i(tag: String, msg: String) = emit(Log.INFO, tag, msg, null)

    fun w(tag: String, msg: String, t: Throwable? = null) = emit(Log.WARN, tag, msg, t)

    fun e(tag: String, msg: String, t: Throwable? = null) = emit(Log.ERROR, tag, msg, t)

    /**
     * Wraps user/screen derived content. Returns a redacted placeholder in release builds.
     */
    fun sensitive(value: CharSequence?): String {
        if (value == null) return "null"
        if (!debuggable && !jvmMode) return "<redacted:${value.length}>"
        return if (value.length > 80) value.substring(0, 80) + "…" else value.toString()
    }

    private fun emit(priority: Int, tag: String, msg: String, t: Throwable?) {
        val fullTag = "Sahayogi.$tag".take(23)
        if (jvmMode) {
            println("[$fullTag] $msg" + (t?.let { " :: ${it.javaClass.simpleName}: ${it.message}" } ?: ""))
            return
        }
        try {
            when (priority) {
                Log.DEBUG -> Log.d(fullTag, msg, t)
                Log.INFO -> Log.i(fullTag, msg, t)
                Log.WARN -> Log.w(fullTag, msg, t)
                else -> Log.e(fullTag, msg, t)
            }
        } catch (_: RuntimeException) {
            // android.util.Log not mocked (plain JVM); ignore.
        }
    }
}
