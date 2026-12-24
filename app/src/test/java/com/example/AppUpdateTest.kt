package com.example

import com.example.update.AppUpdate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateTest {
    @Test
    fun onlyANewerVersionIsOffered() {
        assertTrue(AppUpdate.isNewer("1.6.0", "1.5.0"))
        assertTrue(AppUpdate.isNewer("1.10.0", "1.9.9"))
        assertTrue(AppUpdate.isNewer("2.0", "1.9.9"))
        assertTrue(AppUpdate.isNewer("1.6.0.1", "1.6.0"))
        assertFalse(AppUpdate.isNewer("1.6.0", "1.6.0"))
        assertFalse(AppUpdate.isNewer("1.6", "1.6.0"))
        assertFalse(AppUpdate.isNewer("1.5.9", "1.6.0"))
    }

    @Test
    fun theVersionComesFromTheReleaseAddress() {
        val repo = "https://github.com/R-Dilipkumar/LiveSub-Offline-Translator"
        assertEquals("1.6.0", AppUpdate.versionIn("$repo/releases/tag/v1.6.0"))
        assertNull(AppUpdate.versionIn("$repo/releases"))
        assertEquals("$repo/releases/download/v1.6.0/LiveSub-v1.6.0.apk", AppUpdate.downloadUrl("1.6.0"))
    }
}
