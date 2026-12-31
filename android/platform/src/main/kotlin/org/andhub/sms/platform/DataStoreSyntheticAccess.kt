package org.andhub.sms.platform

import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import org.andhub.sms.core.access.AccessState
import org.andhub.sms.core.access.AccessStore
import org.andhub.sms.core.access.AndroidIdentity
import org.andhub.sms.core.access.DemoClient
import org.andhub.sms.core.access.InstalledAndroidClient
import org.andhub.sms.core.access.Pairing
import org.andhub.sms.core.access.QueryGrant
import org.andhub.sms.core.access.ReadPreset
import org.andhub.sms.core.sms.SmsDirection
import org.andhub.sms.core.sms.SmsField
import org.andhub.sms.core.sms.SmsReadOperation
import org.andhub.sms.core.sms.SmsWindow

class DataStoreSyntheticAccess(
    file: File,
    scope: CoroutineScope,
    retireLegacyIntegrations: Boolean = false,
) : AccessStore {
    private val activeSlots = if (retireLegacyIntegrations) slots - retiredPrincipals else slots
    private val store = PreferenceDataStoreFactory.create(
        migrations = if (retireLegacyIntegrations) listOf(RetireLegacyIntegrations()) else emptyList(),
        scope = scope,
        produceFile = { file },
    )

    override suspend fun read(): AccessState = store.data.first().decode()

    override suspend fun update(transform: (AccessState) -> AccessState): AccessState =
        store.edit { data ->
            val state = transform(data.decode())
            data[schema] = SCHEMA_VERSION
            data[paused] = state.paused
            data[revision] = state.revision
            data[pauseRevision] = state.pauseRevision
            for ((id, keys) in activeSlots) keys.write(data, state.pairings[id])
        }.decode()

    private fun Preferences.decode(): AccessState {
        if (asMap().isEmpty()) return AccessState()
        try {
            val version = this[schema]
            if (version == null || version !in 1..SCHEMA_VERSION) throw IOException("Unsupported synthetic access schema")
            val epoch = this[revision] ?: throw IOException("Missing access revision")
            val inactive = this[paused] ?: throw IOException("Missing access switch")
            if (epoch < 0) throw IOException("Invalid access revision")
            val records = activeSlots.mapNotNull { (id, keys) -> keys.read(this, epoch)?.let { id to it } }.toMap()
            val pauseEpoch = this[pauseRevision] ?: if (version == SCHEMA_VERSION) {
                throw IOException("Missing pause revision")
            } else 0L
            if (pauseEpoch !in 0..epoch) throw IOException("Invalid pause revision")
            return AccessState(inactive, epoch, records, pauseEpoch)
        } catch (error: ClassCastException) {
            throw IOException("Invalid synthetic access settings", error)
        } catch (error: IllegalArgumentException) {
            throw IOException("Invalid query access settings", error)
        }
    }

    private class RetireLegacyIntegrations : DataMigration<Preferences> {
        override suspend fun shouldMigrate(currentData: Preferences): Boolean =
            currentData.asMap().keys.any(::retired)

        override suspend fun migrate(currentData: Preferences): Preferences =
            currentData.toMutablePreferences().apply {
                currentData.asMap().keys.filter(::retired).forEach { remove(it) }
            }

        override suspend fun cleanUp() = Unit

        private fun retired(key: Preferences.Key<*>): Boolean =
            key.name.startsWith("mcp_") || key.name.startsWith("reconciliation_")
    }

    private class Slot(prefix: String) {
        private val generation = longPreferencesKey("${prefix}_generation")
        private val preset = stringPreferencesKey("${prefix}_preset")
        private val issuedAt = longPreferencesKey("${prefix}_issued_at")
        private val expiresAt = longPreferencesKey("${prefix}_expires_at")
        private val packageName = stringPreferencesKey("${prefix}_package")
        private val signer = stringPreferencesKey("${prefix}_signer")
        private val user = intPreferencesKey("${prefix}_user")
        private val uid = intPreferencesKey("${prefix}_uid")
        private val installedAt = longPreferencesKey("${prefix}_installed_at")
        private val scopeRevision = longPreferencesKey("${prefix}_scope_revision")
        private val scope = stringPreferencesKey("${prefix}_query_scope")
        private val scopeLabel = stringPreferencesKey("${prefix}_query_label")

        fun read(data: Preferences, revision: Long): Pairing? {
            val gen = data[generation]
            val label = data[preset]
            val start = data[issuedAt]
            val end = data[expiresAt]
            val binding = installation(data)
            val config = data[scope]
            val title = data[scopeLabel]
            if ((config == null) != (title == null)) throw IOException("Incomplete query grant")
            val query = if (config != null && title != null) decodeScope(config, title) else null
            val scopeEpoch = data[scopeRevision]
            if (gen == null && label == null && start == null && end == null && binding == null && query == null && scopeEpoch == null) return null
            val choice = ReadPreset.entries.firstOrNull { it.name == label }
            if (gen == null || gen !in 1..revision || choice == null || start == null || end == null ||
                start < 0 || end <= start || (query == null && end - start > 1_800_000L) ||
                (query != null && (end != Long.MAX_VALUE || scopeEpoch == null)) ||
                (scopeEpoch != null && scopeEpoch !in (if (query == null) 1L else gen)..revision)) {
                throw IOException("Invalid synthetic pairing")
            }
            return Pairing(gen, choice, start, end, binding, query, maxOf(scopeEpoch ?: gen, gen))
        }

        private fun decodeScope(raw: String, title: String): QueryGrant {
            val parts = raw.split('|')
            require(parts.size in 9..10)
            fun values(index: Int) = parts[index].split(',').filter(String::isNotEmpty)
            return QueryGrant(
                title, values(0).toSet(), parts[1].toBooleanStrict(), values(2).map(String::toInt).toSet(),
                values(3).map(SmsDirection::valueOf).toSet(), values(4).map(SmsField::valueOf).toSet(),
                values(5).map(SmsReadOperation::valueOf).toSet(), parts[6].toBooleanStrict(),
                if (parts[7].isEmpty() && parts[8].isEmpty()) null else SmsWindow(parts[7].toLong(), parts[8].toLong()),
                if (parts.size == 10) values(9).map(UUID::fromString).toSet() else null,
            )
        }

        private fun installation(data: Preferences): InstalledAndroidClient? {
            val name = data[packageName]
            val hash = data[signer]
            val userSerial = data[user]
            val appUid = data[uid]
            val firstInstall = data[installedAt]
            if (name == null && hash == null && userSerial == null && appUid == null && firstInstall == null) return null
            if (name == null || hash == null || !hash.matches(SHA256) || userSerial == null || userSerial < 0 ||
                appUid == null || appUid <= 0 || firstInstall == null || firstInstall <= 0) {
                throw IOException("Invalid Android installation binding")
            }
            return InstalledAndroidClient(AndroidIdentity(userSerial, name, hash), appUid, firstInstall)
        }

        fun write(data: MutablePreferences, pairing: Pairing?) {
            val query = pairing?.queryGrant
            if (query == null) {
                data.remove(scope)
                data.remove(scopeLabel)
            } else {
                data[scopeLabel] = query.label
                val values = listOf(query.senders.sorted().joinToString(","), query.allSenders, query.sims.sorted().joinToString(","),
                    query.directions.sorted().joinToString(","), query.fields.sorted().joinToString(","),
                    query.operations.sorted().joinToString(","), query.verification,
                    query.window?.fromInclusive ?: "", query.window?.untilExclusive ?: "")
                data[scope] = (values + listOfNotNull(query.pinnedSims?.sorted()?.joinToString(","))).joinToString("|")
            }
            if (pairing == null) data.remove(scopeRevision) else data[scopeRevision] = pairing.scopeRevision
            val binding = pairing?.installation
            if (binding == null) {
                data.remove(packageName)
                data.remove(signer)
                data.remove(user)
                data.remove(uid)
                data.remove(installedAt)
            } else {
                data[packageName] = binding.identity.packageName
                data[signer] = binding.identity.signer
                data[user] = binding.identity.user
                data[uid] = binding.uid
                data[installedAt] = binding.installedAt
            }
            if (pairing == null) {
                data.remove(generation)
                data.remove(preset)
                data.remove(issuedAt)
                data.remove(expiresAt)
            } else {
                data[generation] = pairing.generation
                data[preset] = pairing.preset.name
                data[issuedAt] = pairing.issuedAt
                data[expiresAt] = pairing.expiresAt
            }
        }
    }

    private companion object {
        const val SCHEMA_VERSION = 3
        val SHA256 = Regex("[a-f0-9]{64}")
        val schema = intPreferencesKey("synthetic_access_schema")
        val paused = booleanPreferencesKey("access_paused")
        val revision = longPreferencesKey("access_revision")
        val pauseRevision = longPreferencesKey("pause_revision")
        val retiredPrincipals = setOf(DemoClient.MCP.principal, DemoClient.RECONCILIATION.principal)
        val slots = mapOf(
            DemoClient.EXPENSES.principal to Slot("expenses"),
            DemoClient.RECONCILIATION.principal to Slot("reconciliation"),
            DemoClient.REST.principal to Slot("rest"),
            DemoClient.MCP.principal to Slot("mcp"),
        )
    }
}
