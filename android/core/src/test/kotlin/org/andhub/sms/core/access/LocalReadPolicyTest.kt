package org.andhub.sms.core.access

import java.io.IOException
import java.util.UUID
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.andhub.sms.core.sms.PeerKey
import org.andhub.sms.core.sms.PeerNormalizer
import org.andhub.sms.core.sms.SmsBatch
import org.andhub.sms.core.sms.SmsContentClass
import org.andhub.sms.core.sms.SmsDirection
import org.andhub.sms.core.sms.SmsField
import org.andhub.sms.core.sms.SmsIdentity
import org.andhub.sms.core.sms.SmsPosition
import org.andhub.sms.core.sms.SmsQuery
import org.andhub.sms.core.sms.SmsReadEngine
import org.andhub.sms.core.sms.SmsReadOperation
import org.andhub.sms.core.sms.SmsReadResult
import org.andhub.sms.core.sms.SmsRow
import org.andhub.sms.core.sms.SmsRows
import org.andhub.sms.core.sms.SmsWindow
import org.andhub.sms.core.sms.SyntheticSmsRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalReadPolicyTest {
    @Test
    fun requestedScopeCanBeNarrowedButCannotBeExpandedAtApproval() {
        val request = QueryGrant("Android read request", setOf("BANK-A"), false, setOf(1, 2),
            setOf(SmsDirection.INBOX), setOf(SmsField.BODY), setOf(SmsReadOperation.LIST), true, SmsWindow(10, 100))
        val normalize: (String) -> PeerKey = { PeerKey.SenderId(it) }
        val approved = request.copy(sims = setOf(1), verification = false, window = SmsWindow(20, 90))
        assertTrue(approved.isWithin(request, normalize))
        assertFalse(approved.copy(allSenders = true).isWithin(request, normalize))
        assertFalse(approved.copy(senders = setOf("WALLET-B")).isWithin(request, normalize))
        assertFalse(approved.copy(window = null).isWithin(request, normalize))
        assertFalse(approved.copy(operations = setOf(SmsReadOperation.SEARCH)).isWithin(request, normalize))
        assertFalse(approved.copy(fields = setOf(SmsField.PEER)).isWithin(request, normalize))
    }
    private val id = UUID.randomUUID()
    private val identity = AndroidIdentity(0, "org.andhub.test", "a".repeat(64))
    private val caller = LocalCaller(id, 1, identity)
    private val sender = PeerKey.SenderId("DEMO-LAB")
    private val window = SmsWindow(1, 100)
    private val allowedClient = LocalClient(identity, setOf(sender), window, setOf(SmsDirection.INBOX))
    private val pairing = Pairing(1, ReadPreset.METADATA, 1_000, 2_000)
    private val active = AccessState(false, 1, mapOf(id to pairing))

    @Test
    fun replacingAnActiveSubscriptionCannotInheritAnApprovedSlot() = runBlocking {
        val approved = UUID.randomUUID()
        val replacement = UUID.randomUUID()
        var current = approved
        val grant = QueryGrant("Inbox fixture", setOf("LAB"), false, setOf(1), setOf(SmsDirection.INBOX),
            setOf(SmsField.PEER), setOf(SmsReadOperation.LIST), false, window, setOf(approved))
        val state = active.copy(pairings = mapOf(id to pairing.copy(queryGrant = grant)))
        val policy = LocalReadPolicy(MemoryAccessStore(state), mapOf(id to allowedClient),
            { AccessAvailability.AVAILABLE }, subscription = { current }) { 1_500 }
        val before = (policy.decide(caller, SmsReadOperation.LIST) as AccessDecision.Allow).grant
        assertEquals(setOf(approved), before.subscriptions)
        current = replacement
        val after = (policy.decide(caller, SmsReadOperation.LIST) as AccessDecision.Allow).grant
        assertEquals(emptySet<UUID>(), after.subscriptions)
    }

    @Test
    fun retiredFixtureGrantCannotReadTheAndroidProvider() = runBlocking {
        val store = MemoryAccessStore(AccessState(paused = false))
        val normalizer = PeerNormalizer { null }
        val availability: suspend () -> AccessAvailability = { AccessAvailability.AVAILABLE }
        val provider = ScopedInbox(SyntheticSmsRows(listOf(
            SmsRow(SmsPosition(20, 1), SmsDirection.INBOX, "BANK-A", 7, "Approved SMS", 0),
            SmsRow(SmsPosition(21, 2), SmsDirection.INBOX, "WALLET-B", 7, "Excluded SMS", 0),
        )), SmsIdentity(SecretKeySpec(ByteArray(32), "HmacSHA256")), { SmsContentClass.ORDINARY },
            shortTermTrial = false) { slot -> 7.takeIf { slot == 1 } }
        val reader = SyntheticAccess(store, normalizer, availability, provider) { 1_500 }
        val local = SyntheticAccess(store, normalizer, availability) { 1_500 }
        val client = DemoClient.MCP
        val scope = QueryGrant("Legacy fixture", setOf("BANK-A"), false, setOf(1), setOf(SmsDirection.INBOX),
            setOf(SmsField.BODY), setOf(SmsReadOperation.LIST), false, window)
        local.approveQuery(client, scope, null)
        val caller = requireNotNull(local.fixtureEnrollment(client)).caller
        val request = SmsQuery(window, fields = setOf(SmsField.BODY))
        assertNull(reader.fixtureEnrollment(client))
        assertEquals(SmsReadResult.Error.DENIED, reader.queryReader(caller).list(request))
    }

    @Test
    fun pairingRequestRequiresTheExactInstallationAndExpiresOrIsConsumed() {
        var now = 1_500L
        val app = SyntheticAccess(MemoryAccessStore(AccessState()), PeerNormalizer { null }, { AccessAvailability.AVAILABLE }) { now }
        val installed = InstalledAndroidClient(AndroidIdentity(0, DemoClient.EXPENSES.androidPackage, "a".repeat(64)), 10_101, 5)
        val request = requireNotNull(app.requestPairing(installed))
        assertEquals(request, app.requestPairing(installed))
        assertNull(app.consumeRequest(request, installed.copy(installedAt = 6)))
        assertEquals(installed, app.consumeRequest(request, installed)?.installation)
        assertNull(app.consumeRequest(request, installed))
        val declined = requireNotNull(app.requestPairing(installed))
        app.declineRequest(declined)
        assertNull(app.reviewRequest(declined))
        val expiring = requireNotNull(app.requestPairing(installed))
        now += 120_000
        assertNull(app.consumeRequest(expiring, installed))
    }

    @Test
    fun identityGenerationScopeAndCapabilityAreCheckedIndependently() = runBlocking {
        val store = MemoryAccessStore(active)
        var now = 1_500L
        var device = AccessAvailability.AVAILABLE
        val policy = LocalReadPolicy(store, mapOf(id to allowedClient), { device }) { now }

        for (proof in listOf(
            null,
            caller.copy(principal = UUID.randomUUID()),
            caller.copy(generation = 0),
            caller.copy(identity = identity.copy(signer = "b".repeat(64))),
            caller.copy(identity = identity.copy(user = 10)),
            caller.copy(identity = identity.copy(packageName = "org.andhub.other")),
        )) assertEquals(AccessDecision.Deny(AccessDenial.INVALID_CALLER), policy.decide(proof, SmsReadOperation.LIST))

        val grant = (policy.decide(caller, SmsReadOperation.LIST) as AccessDecision.Allow).grant
        assertEquals(setOf(sender), grant.peers)
        assertEquals(window, grant.window)
        assertEquals(setOf(SmsField.OBSERVED_AT, SmsField.DIRECTION), grant.fields)
        assertEquals(AccessDecision.Deny(AccessDenial.OPERATION), policy.decide(caller, SmsReadOperation.SEARCH))
        assertEquals(AccessDecision.Deny(AccessDenial.OPERATION), policy.decide(caller, SmsReadOperation.TIMELINE))
        for ((availability, reason) in listOf(
            AccessAvailability.LOCKED to AccessDenial.LOCKED,
            AccessAvailability.UNAVAILABLE to AccessDenial.UNAVAILABLE,
        )) {
            device = availability
            assertEquals(AccessDecision.Deny(reason), policy.decide(caller, SmsReadOperation.DETAIL))
        }
        device = AccessAvailability.AVAILABLE
        for (time in listOf(999L, 2_000L)) {
            now = time
            assertEquals(AccessDecision.Deny(AccessDenial.EXPIRED), policy.decide(caller, SmsReadOperation.LIST))
        }
        now = 1_500
        store.update { it.copy(paused = true) }
        assertEquals(AccessDecision.Deny(AccessDenial.PAUSED), policy.decide(caller, SmsReadOperation.LIST))
        store.fail = true
        assertEquals(AccessDecision.Deny(AccessDenial.UNAVAILABLE), policy.decide(caller, SmsReadOperation.LIST))
    }

    @Test
    fun visibilityAndGrantRevisionAreRecheckedAfterAReadBegins() = runBlocking {
        for (change in listOf("lock", "revoke", "rotate", "pause", "edit", "unrelated")) {
            val store = MemoryAccessStore(active)
            var device = AccessAvailability.AVAILABLE
            val policy = LocalReadPolicy(store, mapOf(id to allowedClient), { device }) { 1_500 }
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val engine = reader(policy, object : SmsRows {
                override suspend fun scan(window: SmsWindow, after: SmsPosition?, maxRows: Int): SmsBatch {
                    entered.complete(Unit)
                    release.await()
                    return SmsBatch(listOf(row(1)), false)
                }

                override suspend fun find(rowId: Long): SmsRow? = null
            })

            val attempt = async { engine.list(SmsQuery(window)) }
            entered.await()
            when (change) {
                "lock" -> device = AccessAvailability.LOCKED
                "revoke" -> store.update { it.copy(revision = 2, pairings = emptyMap()) }
                "rotate" -> store.update { it.copy(revision = 2, pairings = mapOf(id to pairing.copy(generation = 2))) }
                "pause" -> store.update { it.copy(revision = 2, paused = true) }
                "edit" -> store.update { it.copy(revision = 2, pairings = mapOf(id to pairing.copy(scopeRevision = 2))) }
                "unrelated" -> store.update { it.copy(revision = 2, pairings = it.pairings + (UUID.randomUUID() to pairing)) }
            }
            release.complete(Unit)
            val result = attempt.await()
            if (change == "unrelated") assertTrue(result is SmsReadResult.Ok) else {
                assertEquals(change, SmsReadResult.Error.DENIED, result)
            }
        }
    }

    @Test
    fun readsAndDetailShareOwnerScopeAndTheProtectedContentFloor() = runBlocking {
        val store = MemoryAccessStore(active)
        val policy = LocalReadPolicy(store, mapOf(id to allowedClient), { AccessAvailability.AVAILABLE }) { 1_500 }
        val engine = reader(policy, SyntheticSmsRows(listOf(row(1), row(2), row(3), row(4), row(5, "OTHER"), row(6, time = 100))))
        val allowed = (engine.list(SmsQuery(window)) as SmsReadResult.Ok).value.items
        assertEquals(2, allowed.size)
        assertTrue(allowed.all { it.peer == null && it.body == null })
        val detail = engine.get(allowed.first().id, SmsField.entries.toSet()) as SmsReadResult.Ok
        assertNull(detail.value.body)
        store.update { it.copy(revision = 2, pairings = mapOf(id to pairing.copy(preset = ReadPreset.TRANSACTIONS))) }
        assertEquals(SmsReadResult.Error.NOT_FOUND, engine.get(allowed.last().id, emptySet()))
        val transactions = (engine.list(SmsQuery(window)) as SmsReadResult.Ok).value.items
        assertEquals(listOf(allowed.first().id), transactions.map { it.id })
    }

    @Test
    fun fictionalPairingsRemainIndependentAndAuditContainsOnlyOutcomes() = runBlocking {
        val store = MemoryAccessStore(AccessState())
        var time = 1_500L
        val app = SyntheticAccess(store, PeerNormalizer { null }, { AccessAvailability.AVAILABLE }) { time }
        val expenses = DemoClient.EXPENSES
        val reconciliation = DemoClient.RECONCILIATION
        assertEquals(AccessDenial.PAUSED, app.probe(expenses).denial)
        app.pair(expenses, ReadPreset.METADATA)
        app.pair(reconciliation, ReadPreset.TRANSACTIONS)
        app.setPaused(false)
        assertEquals(2, app.probe(expenses).count)
        assertEquals(1, app.probe(reconciliation).count)
        val previous = store.read().pairings.getValue(expenses.principal)
        app.rotate(expenses)
        val rotated = store.read().pairings.getValue(expenses.principal)
        assertNotEquals(previous.generation, rotated.generation)
        assertEquals(previous.expiresAt, rotated.expiresAt)
        app.revoke(expenses)
        assertEquals(AccessDenial.UNPAIRED, app.probe(expenses).denial)
        assertEquals(1, app.probe(reconciliation).count)
        time = rotated.expiresAt
        assertEquals(AccessDenial.EXPIRED, app.probe(reconciliation).denial)
        assertEquals(AccessAudit(AccessAuditKind.READ_DENIED, reconciliation, time), app.inspect().audit.first())
        assertTrue(app.inspect().audit.size > 5)
    }

    @Test
    fun emergencyRevocationPausesBothClientsInOneRevisionAndPreservesRedactedHistory() = runBlocking {
        val store = MemoryAccessStore(AccessState(paused = false))
        val app = SyntheticAccess(store, PeerNormalizer { null }, { AccessAvailability.AVAILABLE }) { 1_500L }
        for (client in DemoClient.entries) app.pair(client, ReadPreset.METADATA)
        val oldCaller = requireNotNull(app.fixtureEnrollment(DemoClient.EXPENSES)).caller
        val before = store.read().revision

        val overview = app.revokeAll()
        assertTrue(overview.paused && overview.clients.all { it.preset == null })
        assertEquals(before + 1, store.read().revision)
        assertEquals(AccessAudit(AccessAuditKind.REVOKED_ALL, null, 1_500), overview.audit.first())
        app.revokeAll()
        assertEquals(before + 1, store.read().revision)
        app.setPaused(false)
        assertEquals(AccessDecision.Deny(AccessDenial.UNPAIRED), app.decide(oldCaller, SmsReadOperation.LIST))
    }

    @Test
    fun fixtureLeaseCannotUseAnAndroidInstallationOrSurviveGrantRotation() = runBlocking {
        val store = MemoryAccessStore(AccessState(paused = false))
        val app = SyntheticAccess(store, PeerNormalizer { null }, { AccessAvailability.AVAILABLE }) { 1_500L }
        val client = DemoClient.EXPENSES
        val verified = InstalledAndroidClient(AndroidIdentity(0, client.androidPackage, "a".repeat(64)), 10_123, 1_000)
        assertNull(app.fixtureEnrollment(client))
        app.pair(client, ReadPreset.METADATA)
        val lease = requireNotNull(app.fixtureEnrollment(client))
        assertEquals(store.read().pairings.getValue(client.principal).expiresAt, lease.expiresAt)
        assertTrue(app.decide(lease.caller, SmsReadOperation.LIST) is AccessDecision.Allow)
        app.rotate(client)
        assertEquals(AccessDecision.Deny(AccessDenial.INVALID_CALLER), app.decide(lease.caller, SmsReadOperation.LIST))
        val rotated = requireNotNull(app.fixtureEnrollment(client))
        app.pair(client, ReadPreset.METADATA, verified)
        assertNull(app.fixtureEnrollment(client))
        assertEquals(AccessDecision.Deny(AccessDenial.INVALID_CALLER), app.decide(rotated.caller, SmsReadOperation.LIST))
    }

    @Test
    fun installedClientNeedsOwnerBindingAndMatchingInstallationOnEveryRead() = runBlocking {
        val store = MemoryAccessStore(AccessState(paused = false))
        val app = SyntheticAccess(store, PeerNormalizer { null }, { AccessAvailability.AVAILABLE }) { 1_500L }
        val client = DemoClient.EXPENSES
        val verified = InstalledAndroidClient(
            AndroidIdentity(0, client.androidPackage, "a".repeat(64)), 10_123, 1_000,
        )
        app.pair(client, ReadPreset.METADATA)
        assertNull(app.androidCaller(verified))

        app.pair(client, ReadPreset.METADATA, verified)
        val old = requireNotNull(app.androidCaller(verified))
        val first = app.reader(old).list(SmsQuery(SmsWindow(0, 10_000)))
        assertTrue(first is SmsReadResult.Ok && first.value.items.size == 2)
        for (wrong in listOf(
            verified.copy(identity = verified.identity.copy(signer = "b".repeat(64))),
            verified.copy(identity = verified.identity.copy(user = 10)),
            verified.copy(uid = verified.uid + 1),
            verified.copy(installedAt = verified.installedAt + 1),
        )) assertNull(app.androidCaller(wrong))

        app.rotate(client)
        assertEquals(AccessDecision.Deny(AccessDenial.INVALID_CALLER), app.decide(old, SmsReadOperation.LIST))
        val current = requireNotNull(app.androidCaller(verified))
        assertTrue(app.decide(current, SmsReadOperation.LIST) is AccessDecision.Allow)
        app.revoke(client)
        assertNull(app.androidCaller(verified))
        assertEquals(SmsReadResult.Error.DENIED, app.reader(current).list(SmsQuery(SmsWindow(0, 10_000))))
    }

    private fun reader(policy: LocalReadPolicy, rows: SmsRows) = SmsReadEngine(
        rows, { (policy.decide(caller, it) as? AccessDecision.Allow)?.grant }, PeerNormalizer { null },
        SmsIdentity(SecretKeySpec(ByteArray(32), "HmacSHA256")),
        { row -> SmsContentClass.entries[(row.position.rowId.toInt() - 1) % SmsContentClass.entries.size] },
    )

    private fun row(id: Long, address: String = sender.exact, time: Long = id) =
        SmsRow(SmsPosition(time, id), SmsDirection.INBOX, address, null, ('a'..'d').joinToString(""), 0)

    private class MemoryAccessStore(initial: AccessState) : AccessStore {
        private val lock = Mutex()
        private var state = initial
        var fail = false

        override suspend fun read(): AccessState = lock.withLock {
            if (fail) throw IOException("Unavailable fixture store")
            state
        }

        override suspend fun update(transform: (AccessState) -> AccessState): AccessState = lock.withLock {
            transform(state).also { state = it }
        }
    }
}
