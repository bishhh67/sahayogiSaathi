package com.sahayogisathi.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLogTest {
    @Test
    fun sensitiveValuesAreTruncatedInDebug() {
        val long = "x".repeat(200)
        val out = AppLog.sensitive(long)
        assertTrue(out.length <= 81)
    }

    @Test
    fun nullIsHandled() {
        assertEquals("null", AppLog.sensitive(null))
    }
}
