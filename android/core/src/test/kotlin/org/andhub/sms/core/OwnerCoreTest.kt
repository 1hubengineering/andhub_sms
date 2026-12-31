package org.andhub.sms.core

import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class OwnerCoreTest {
    private class MemoryPreferences(var enabled: Boolean = false) : OwnerPreferences {
        var fail = false

        override suspend fun syntheticEnabled(): Boolean {
            if (fail) throw IOException("Test failure")
            return enabled
        }

        override suspend fun setSyntheticEnabled(enabled: Boolean) {
            if (fail) throw IOException("Test failure")
            this.enabled = enabled
        }
    }

    @Test
    fun ownerCanStartPauseAndRestoreTheFixtureOperation() = runBlocking {
        val preferences = MemoryPreferences()
        val core = OwnerCore(preferences, { 3 }) { true }
        assertEquals(OwnerSnapshot(OwnerMode.PAUSED), core.inspect())
        assertEquals(OwnerSnapshot(OwnerMode.SYNTHETIC, 3), core.setSyntheticEnabled(true))
        assertEquals(OwnerSnapshot(OwnerMode.SYNTHETIC, 3), OwnerCore(preferences, { 3 }) { true }.inspect())
        assertEquals(OwnerSnapshot(OwnerMode.PAUSED), core.setSyntheticEnabled(false))
    }

    @Test
    fun unavailableKeystoreReturnsNoFixturesAndStillAllowsPause() = runBlocking {
        val preferences = MemoryPreferences()
        val core = OwnerCore(preferences, { 3 }) { false }
        val denied = OwnerSnapshot(OwnerMode.KEYSTORE_UNAVAILABLE)
        assertEquals(denied, core.setSyntheticEnabled(true))
        assertFalse(preferences.enabled)
        preferences.enabled = true
        assertEquals(denied, core.inspect())
        assertEquals(denied, core.setSyntheticEnabled(false))
        assertFalse(preferences.enabled)
    }

    @Test
    fun inaccessiblePreferencesKeepTheFixtureOperationClosed() = runBlocking {
        val preferences = MemoryPreferences(enabled = true).apply { fail = true }
        val core = OwnerCore(preferences, { 3 }) { true }
        val denied = OwnerSnapshot(OwnerMode.STORAGE_UNAVAILABLE)
        assertEquals(denied, core.inspect())
        assertEquals(denied, core.setSyntheticEnabled(true))
        assertEquals(denied, core.setSyntheticEnabled(false))
    }
}
