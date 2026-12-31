package org.andhub.sms.platform

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.andhub.sms.core.OwnerCore
import org.andhub.sms.core.OwnerMode
import org.andhub.sms.core.access.AccessState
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DataStoreOwnerPreferencesTest {
    @get:Rule val temp = TemporaryFolder()
    private val schemaKey = intPreferencesKey("owner_schema")
    private val legacyKey = booleanPreferencesKey("demo_enabled")

    @Test
    fun migratesLegacyStateAndRestoresTheNewSettingAfterReopen() = runBlocking {
        val file = File(temp.root, "owner.preferences_pb")
        inScope { scope ->
            val old = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
            old.edit {
                it[schemaKey] = 1
                it[legacyKey] = true
            }
        }
        inScope { scope ->
            val preferences = DataStoreOwnerPreferences(file, scope)
            assertTrue(preferences.syntheticEnabled())
            preferences.setSyntheticEnabled(false)
        }
        inScope { scope ->
            val raw = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
            val data = raw.data.first()
            assertEquals(2, data[schemaKey])
            assertNull(data[legacyKey])
        }
        inScope { scope ->
            assertFalse(DataStoreOwnerPreferences(file, scope).syntheticEnabled())
        }
    }

    @Test
    fun rejectsAFutureSchemaAndPreservesItsData() = runBlocking {
        val file = File(temp.root, "owner.preferences_pb")
        inScope { scope ->
            val future = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
            future.edit { it[schemaKey] = 3 }
        }
        inScope { scope ->
            val core = OwnerCore(DataStoreOwnerPreferences(file, scope), { 3 }) { true }
            assertEquals(OwnerMode.STORAGE_UNAVAILABLE, core.inspect().mode)
            assertEquals(OwnerMode.STORAGE_UNAVAILABLE, core.setSyntheticEnabled(true).mode)
        }
        inScope { scope ->
            val raw = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
            assertEquals(3, raw.data.first()[schemaKey])
        }
    }

    @Test
    fun accessStoreRestoresIndependentPairingsAndPauseAcrossReopen() = runBlocking {
        val file = File(temp.root, "access.preferences_pb")
        val expenses = DemoClient.EXPENSES.principal
        val reconciliation = DemoClient.RECONCILIATION.principal
        val second = Pairing(2, ReadPreset.TRANSACTIONS, 10, 100)
        inScope { scope ->
            val access = DataStoreSyntheticAccess(file, scope)
            assertEquals(AccessState(), access.read())
            access.update {
                AccessState(false, 2, mapOf(expenses to Pairing(1, ReadPreset.METADATA, 10, 100), reconciliation to second))
            }
        }
        inScope { scope ->
            val access = DataStoreSyntheticAccess(file, scope)
            assertFalse(access.read().paused)
            assertEquals(second, access.read().pairings[reconciliation])
            access.update { it.copy(paused = true, revision = 3, pairings = it.pairings - expenses) }
        }
        inScope { scope ->
            assertEquals(AccessState(true, 3, mapOf(reconciliation to second)), DataStoreSyntheticAccess(file, scope).read())
        }
    }

    @Test
    fun unsupportedAccessSchemaFailsClosedAndSurvivesAnUpdateAttempt() = runBlocking {
        val file = File(temp.root, "access.preferences_pb")
        val accessSchema = intPreferencesKey("synthetic_access_schema")
        inScope { scope ->
            val stored = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
            stored.edit { it[accessSchema] = 999 }
        }
        inScope { scope ->
            val access = DataStoreSyntheticAccess(file, scope)
            assertTrue(runCatching { access.read() }.exceptionOrNull() is IOException)
            assertTrue(runCatching { access.update { AccessState(paused = false) } }.exceptionOrNull() is IOException)
        }
        inScope { scope ->
            val stored = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
            assertEquals(999, stored.data.first()[accessSchema])
        }
    }

    @Test
    fun legacySamplePairingRemainsSimulatedUntilAnInstallationIsPaired() = runBlocking {
        val file = File(temp.root, "access.preferences_pb")
        val client = DemoClient.EXPENSES
        val binding = InstalledAndroidClient(AndroidIdentity(0, client.androidPackage, "a".repeat(64)), 10_101, 5)
        inScope { scope ->
            val raw = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
            raw.edit {
                it[intPreferencesKey("synthetic_access_schema")] = 1
                it[booleanPreferencesKey("access_paused")] = false
                it[longPreferencesKey("access_revision")] = 1L
                it[longPreferencesKey("expenses_generation")] = 1L
                it[stringPreferencesKey("expenses_preset")] = ReadPreset.METADATA.name
                it[longPreferencesKey("expenses_issued_at")] = 10L
                it[longPreferencesKey("expenses_expires_at")] = 100L
            }
        }
        inScope { scope ->
            val access = DataStoreSyntheticAccess(file, scope)
            val original = access.read().pairings.getValue(client.principal)
            assertNull(original.installation)
            access.update { it.copy(revision = 2, pairings = mapOf(client.principal to original.copy(generation = 2, installation = binding))) }
        }
        inScope { scope ->
            val access = DataStoreSyntheticAccess(file, scope)
            assertEquals(binding, access.read().pairings.getValue(client.principal).installation)
        }
    }

    @Test
    fun partialInstallationBindingFailsClosedInsteadOfBecomingSimulated() = runBlocking {
        val file = File(temp.root, "access.preferences_pb")
        val client = DemoClient.EXPENSES
        val binding = InstalledAndroidClient(AndroidIdentity(0, client.androidPackage, "a".repeat(64)), 10_101, 5)
        inScope { scope ->
            DataStoreSyntheticAccess(file, scope).update {
                AccessState(false, 1, mapOf(client.principal to Pairing(1, ReadPreset.METADATA, 10, 100, binding)))
            }
        }
        val signer = stringPreferencesKey("expenses_signer")
        val packageName = stringPreferencesKey("expenses_package")
        inScope { scope ->
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { file }).edit { it.remove(signer) }
        }
        inScope { scope ->
            val access = DataStoreSyntheticAccess(file, scope)
            assertTrue(runCatching { access.read() }.exceptionOrNull() is IOException)
            assertTrue(runCatching { access.update { AccessState() } }.exceptionOrNull() is IOException)
        }
        inScope { scope ->
            val raw = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file }).data.first()
            assertEquals(client.androidPackage, raw[packageName])
            assertNull(raw[signer])
        }
    }

    @Test
    fun restoresIndependentQueryGrantsAfterStoreReopen() = runBlocking {
        val file = File(temp.root, "query.preferences_pb")
        val rest = DemoClient.REST.principal
        val mcp = DemoClient.MCP.principal
        val grant = QueryGrant("Synthetic connector", setOf("BANK-A"), false, setOf(2),
            setOf(SmsDirection.INBOX), setOf(SmsField.PEER), setOf(SmsReadOperation.SEARCH), true, SmsWindow(10, 100))
        val expected = AccessState(false, 4, mapOf(
            rest to Pairing(2, ReadPreset.METADATA, 10, Long.MAX_VALUE, queryGrant = grant, scopeRevision = 4),
            mcp to Pairing(3, ReadPreset.METADATA, 11, Long.MAX_VALUE,
                queryGrant = grant.copy(label = "Synthetic MCP", sims = setOf(1, 2), verification = false, window = null,
                    pinnedSims = setOf(UUID.randomUUID(), UUID.randomUUID()))),
        ), pauseRevision = 1)
        inScope { scope -> DataStoreSyntheticAccess(file, scope).update { expected } }
        inScope { scope -> assertEquals(expected, DataStoreSyntheticAccess(file, scope).read()) }
    }

    @Test
    fun retiresLegacyGrantsPermanentlyAndKeepsExpensesAndPause() = runBlocking {
        val file = File(temp.root, "retirement.preferences_pb")
        val expense = DemoClient.EXPENSES
        val installation = InstalledAndroidClient(AndroidIdentity(0, expense.androidPackage, "a".repeat(64)), 10101, 2)
        val scope = QueryGrant("Receipt fixture", setOf("BANK-A"), false, setOf(1),
            setOf(SmsDirection.INBOX), setOf(SmsField.BODY), setOf(SmsReadOperation.LIST), false, SmsWindow(10, 80))
        val approved = Pairing(1, ReadPreset.TRANSACTIONS, 10, Long.MAX_VALUE, installation, scope, scopeRevision = 3)
        val rest = Pairing(2, ReadPreset.METADATA, 10, Long.MAX_VALUE, queryGrant = scope)
        val original = AccessState(true, 5, mapOf(
            expense.principal to approved,
            DemoClient.REST.principal to rest,
            DemoClient.RECONCILIATION.principal to Pairing(3, ReadPreset.METADATA, 10, 100),
            DemoClient.MCP.principal to Pairing(4, ReadPreset.METADATA, 10, Long.MAX_VALUE, queryGrant = scope),
        ), pauseRevision = 5)
        inScope { coroutineScope -> DataStoreSyntheticAccess(file, coroutineScope).update { original } }
        val expected = original.copy(pairings = mapOf(expense.principal to approved, DemoClient.REST.principal to rest))
        repeat(2) {
            inScope { coroutineScope ->
                val access = DataStoreSyntheticAccess(file, coroutineScope, retireLegacyIntegrations = true)
                assertEquals(expected, access.read())
                assertEquals(expected, access.update { it })
            }
        }
        inScope { coroutineScope ->
            assertEquals(expected, DataStoreSyntheticAccess(file, coroutineScope).read())
        }
    }

    private suspend fun inScope(block: suspend (CoroutineScope) -> Unit) {
        val job = Job()
        try {
            block(CoroutineScope(job + Dispatchers.IO))
        } finally {
            job.cancelAndJoin()
        }
    }
}
