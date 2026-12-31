package org.andhub.sms.platform

import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import org.andhub.sms.core.OwnerPreferences
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first

class DataStoreOwnerPreferences(file: File, scope: CoroutineScope) : OwnerPreferences {
    private val store = PreferenceDataStoreFactory.create(
        migrations = listOf(OwnerSchemaMigration),
        scope = scope,
        produceFile = { file },
    )

    override suspend fun syntheticEnabled(): Boolean = store.data.first()[enabledKey] ?: false

    override suspend fun setSyntheticEnabled(enabled: Boolean) {
        store.edit { it[enabledKey] = enabled }
    }
}

private val schemaKey = intPreferencesKey("owner_schema")
private val legacyEnabledKey = booleanPreferencesKey("demo_enabled")
private val enabledKey = booleanPreferencesKey("synthetic_enabled")
private const val CURRENT_SCHEMA = 2

private object OwnerSchemaMigration : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences): Boolean {
        val version = currentData[schemaKey] ?: 1
        if (version !in 1..CURRENT_SCHEMA) throw IOException("Unsupported owner preference schema")
        return version < CURRENT_SCHEMA
    }

    override suspend fun migrate(currentData: Preferences): Preferences =
        currentData.toMutablePreferences().apply {
            this[enabledKey] = this[legacyEnabledKey] ?: false
            remove(legacyEnabledKey)
            this[schemaKey] = CURRENT_SCHEMA
        }

    override suspend fun cleanUp() = Unit
}
