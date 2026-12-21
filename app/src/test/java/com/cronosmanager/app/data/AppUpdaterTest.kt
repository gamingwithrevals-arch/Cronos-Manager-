package com.cronosmanager.app.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {

    @Test
    fun forwardSemanticUpgradesReturnTrue() {
        assertTrue(AppUpdater.isNewerVersion("1.0.1", "1.0"))
        assertTrue(AppUpdater.isNewerVersion("v1.0.2", "1.0.1"))
        assertTrue(AppUpdater.isNewerVersion("V1.1", "1.0.9"))
        assertTrue(AppUpdater.isNewerVersion("2.0.0", "1.9.9"))
        assertTrue(AppUpdater.isNewerVersion("1.10.0", "1.2.0"))
    }

    @Test
    fun sameVersionAndDowngradesReturnFalse() {
        assertFalse(AppUpdater.isNewerVersion("1.0", "1.0"))
        assertFalse(AppUpdater.isNewerVersion("v1.0.0", "1.0"))
        assertFalse(AppUpdater.isNewerVersion("1.0.1", "1.0.1"))
        assertFalse(AppUpdater.isNewerVersion("1.0.0", "1.0.1"))
        assertFalse(AppUpdater.isNewerVersion("0.9.9", "1.0"))
    }

    @Test
    fun suffixesAndMalformedVersionsHandledSafely() {
        assertTrue(AppUpdater.isNewerVersion("v1.2.0-beta1", "1.1.0"))
        assertFalse(AppUpdater.isNewerVersion("v1.0.1-rc1", "1.0.1"))
        assertFalse(AppUpdater.isNewerVersion("", "1.0.1"))
        assertFalse(AppUpdater.isNewerVersion("invalid", "1.0.1"))
        assertFalse(AppUpdater.isNewerVersion("1.0.2", ""))
    }
}
