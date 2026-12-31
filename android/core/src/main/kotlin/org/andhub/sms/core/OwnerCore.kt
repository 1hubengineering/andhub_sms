package org.andhub.sms.core

import java.io.IOException

interface OwnerPreferences {
    suspend fun syntheticEnabled(): Boolean
    suspend fun setSyntheticEnabled(enabled: Boolean)
}

fun interface KeyStoreAvailability {
    suspend fun isAvailable(): Boolean
}

enum class OwnerMode { PAUSED, SYNTHETIC, STORAGE_UNAVAILABLE, KEYSTORE_UNAVAILABLE }

data class OwnerSnapshot(val mode: OwnerMode, val fixtureCount: Int = 0)

class OwnerCore(
    private val preferences: OwnerPreferences,
    private val countFixtures: suspend () -> Int,
    private val keyStore: KeyStoreAvailability,
) {
    suspend fun inspect(): OwnerSnapshot = storageOperation {
        snapshot(preferences.syntheticEnabled())
    }

    suspend fun setSyntheticEnabled(enabled: Boolean): OwnerSnapshot = storageOperation {
        if (!enabled) preferences.setSyntheticEnabled(false)
        val status = snapshot(enabled)
        if (status.mode == OwnerMode.SYNTHETIC) preferences.setSyntheticEnabled(true)
        status
    }

    private suspend fun snapshot(enabled: Boolean): OwnerSnapshot = when {
        !keyStore.isAvailable() -> OwnerSnapshot(OwnerMode.KEYSTORE_UNAVAILABLE)
        !enabled -> OwnerSnapshot(OwnerMode.PAUSED)
        else -> OwnerSnapshot(OwnerMode.SYNTHETIC, countFixtures())
    }

    private suspend fun storageOperation(block: suspend () -> OwnerSnapshot): OwnerSnapshot = try {
        block()
    } catch (_: IOException) {
        OwnerSnapshot(OwnerMode.STORAGE_UNAVAILABLE)
    }
}
