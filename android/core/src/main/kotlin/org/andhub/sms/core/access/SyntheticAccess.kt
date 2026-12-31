package org.andhub.sms.core.access

import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.spec.SecretKeySpec
import org.andhub.sms.core.sms.PeerKey
import org.andhub.sms.core.sms.PeerNormalizer
import org.andhub.sms.core.sms.SmsContentClass
import org.andhub.sms.core.sms.SmsDisclosure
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

enum class DemoClient(val principal: UUID) {
    EXPENSES(UUID.nameUUIDFromBytes("andhub-demo-expenses".encodeToByteArray())),
    RECONCILIATION(UUID.nameUUIDFromBytes("andhub-demo-reconciliation".encodeToByteArray())),
    REST(UUID.nameUUIDFromBytes("andhub-fixture-rest".encodeToByteArray())),
    MCP(UUID.nameUUIDFromBytes("andhub-fixture-mcp".encodeToByteArray())),
    ;

    val androidPackage: String get() = when (this) {
        EXPENSES -> "org.andhub.samples.expenses"
        RECONCILIATION -> "org.andhub.samples.reconciliation"
        REST, MCP -> ""
    }
}

enum class AccessAuditKind { PAIRED, ROTATED, REVOKED, PAUSED, RESUMED, READ_ALLOWED, READ_DENIED, REVOKED_ALL }

data class AccessAudit(val kind: AccessAuditKind, val client: DemoClient?, val at: Long)

data class ClientAccessView(
    val client: DemoClient, val sender: String, val preset: ReadPreset?, val expiresAt: Long?,
    val androidPaired: Boolean,
)

data class AccessOverview(
    val paused: Boolean,
    val clients: List<ClientAccessView>,
    val audit: List<AccessAudit>,
    val availability: AccessAvailability,
)

data class AccessProbe(val count: Int?, val denial: AccessDenial? = null)

data class FixtureEnrollment(val caller: LocalCaller, val expiresAt: Long)
data class QueryPairingRequest(val id: String, val client: DemoClient, val installation: InstalledAndroidClient, val until: Long,
                               val proposal: QueryGrant?)

class ScopedInbox(
    val rows: SmsRows,
    val identity: SmsIdentity,
    val disclosure: SmsDisclosure,
    val shortTermTrial: Boolean = true,
    val subscription: (Int) -> Int?,
)

/** The private owner surface runs a fictional client through the same read authority as a native adapter. */
class SyntheticAccess(
    private val store: AccessStore,
    normalizer: PeerNormalizer,
    private val availability: suspend () -> AccessAvailability,
    private val scopedInbox: ScopedInbox? = null,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val clients = DemoClient.entries.associate { client ->
        val sender = client.sender()
        val identity = AndroidIdentity(0, "org.andhub.demo.${client.name.lowercase(java.util.Locale.ROOT)}",
            (if (client == DemoClient.EXPENSES) "a" else "b").repeat(64))
        client.principal to LocalClient(identity, setOf(PeerKey.SenderId(sender)), window, setOf(SmsDirection.INBOX))
    }
    private val identity = SmsIdentity(SecretKeySpec(ByteArray(32).apply(SecureRandom()::nextBytes), "HmacSHA256"))
    // Stable references are for logical test slots only. Real Android SIM identities are outside this preview.
    private val queryIdentity = scopedInbox?.identity ?: SmsIdentity(SecretKeySpec(ByteArray(32) { 23 }, "HmacSHA256"))
    private val policy = LocalReadPolicy(store, clients, availability, ::simId, normalizer::normalize, now = now)
    private val classes = listOf(SmsContentClass.ORDINARY, SmsContentClass.TRANSACTION,
        SmsContentClass.PROTECTED, SmsContentClass.UNCLASSIFIED)
    private val rows = SyntheticSmsRows(androidClients.flatMapIndexed { index, client ->
        classes.indices.map { offset ->
            val id = (index * classes.size + offset).toLong() + 1
            SmsRow(SmsPosition(id * 1000, id), SmsDirection.INBOX, client.sender(), index, null, 0)
        }
    })
    private val fixtureTime = now().coerceAtLeast(60 * QueryGrant.dayMillis) / QueryGrant.dayMillis * QueryGrant.dayMillis
    private val fixtures = listOf(
        fixture(101, "BANK-A", 1, "Payment from SIM one"),
        fixture(102, "BANK-A", 2, "Payment from SIM two"),
        fixture(103, "WALLET-B", 1, "Payment from another sender"),
        fixture(104, "BANK-A", null, "Payment with unknown SIM"),
        fixture(105, "BANK-A", 1, "Payment outside the window", time = fixtureTime - 40 * QueryGrant.dayMillis),
        fixture(106, "BANK-A", 1, "Your verification code is 824163. It is valid for five minutes."),
        fixture(107, "WALLET-B", 1, "Your verification code is 865632. It is valid for five minutes."),
        fixture(108, "BANK-A", 2, "Your verification code is 599273. It is valid for five minutes."),
        fixture(109, "BANK-A", 1, "Private password reset instruction"),
        fixture(110, "BANK-A", 1, "Unclassified verification content"),
        fixture(111, "BANK-A", 1, "Payment sent from SIM one", direction = SmsDirection.SENT),
    )
    private val queryRows = SyntheticSmsRows(fixtures)
    private val requests = mutableMapOf<DemoClient, QueryPairingRequest>()
    private val peerNormalizer = normalizer
    private val audit = ArrayDeque<AccessAudit>()

    suspend fun inspect(): AccessOverview = overview(store.read())

    suspend fun setPaused(paused: Boolean): AccessOverview = change(
        if (paused) AccessAuditKind.PAUSED else AccessAuditKind.RESUMED,
    ) { state, _ ->
        if (paused == state.paused) state else state.nextRevision().let {
            state.copy(paused = paused, revision = it, pauseRevision = it)
        }
    }

    suspend fun pair(client: DemoClient, preset: ReadPreset, installation: InstalledAndroidClient? = null): AccessOverview =
        change(AccessAuditKind.PAIRED, client) { state, at ->
        require(installation == null || installation.identity.packageName == client.androidPackage)
        val revision = state.nextRevision()
        state.copy(revision = revision, pairings = state.pairings + (
            client.principal to Pairing(revision, preset, at, at + PAIRING_LIFETIME, installation)
        ))
    }

    suspend fun rotate(client: DemoClient): AccessOverview = change(AccessAuditKind.ROTATED, client) { state, at ->
        val pairing = state.pairings[client.principal]?.takeIf { it.activeAt(at) } ?: return@change state
        val revision = state.nextRevision()
        state.copy(revision = revision, pairings = state.pairings + (
            client.principal to pairing.copy(generation = revision, scopeRevision = revision)
        ))
    }

    suspend fun revoke(client: DemoClient): AccessOverview = change(AccessAuditKind.REVOKED, client) { state, _ ->
        if (client.principal !in state.pairings) state
        else state.copy(revision = state.nextRevision(), pairings = state.pairings - client.principal)
    }

    suspend fun revokeAll(): AccessOverview = change(AccessAuditKind.REVOKED_ALL) { state, _ ->
        if (state.paused && state.pairings.isEmpty()) state
        else state.nextRevision().let {
            state.copy(paused = true, revision = it, pauseRevision = it, pairings = emptyMap())
        }
    }

    suspend fun probe(client: DemoClient): AccessProbe {
        val record = store.read().pairings[client.principal]
        val caller = LocalCaller(client.principal, record?.generation ?: 0, clients.getValue(client.principal).identity)
        val starting = policy.decide(caller, SmsReadOperation.LIST)
        if (starting is AccessDecision.Deny) return denied(client, starting.reason)
        return when (val read = reader(caller).list(SmsQuery(window, fields = emptySet()))) {
            is SmsReadResult.Ok -> {
                append(AccessAuditKind.READ_ALLOWED, client)
                AccessProbe(read.value.items.size)
            }
            is SmsReadResult.Error -> {
                val decision = policy.decide(caller, SmsReadOperation.LIST)
                denied(client, (decision as? AccessDecision.Deny)?.reason ?: AccessDenial.UNAVAILABLE)
            }
        }
    }

    suspend fun androidCaller(installation: InstalledAndroidClient): LocalCaller? {
        val client = androidClients.firstOrNull { it.androidPackage == installation.identity.packageName } ?: return null
        val pairing = store.read().pairings[client.principal] ?: return null
        if (pairing.installation != installation) return null
        return LocalCaller(client.principal, pairing.generation, installation.identity, installation)
    }

    /** Only an owner-started fixture transport may issue a credential for this simulated grant. */
    suspend fun fixtureEnrollment(client: DemoClient): FixtureEnrollment? {
        val pairing = store.read().pairings[client.principal] ?: return null
        if (pairing.installation != null || scopedInbox != null) return null
        val caller = LocalCaller(client.principal, pairing.generation, clients.getValue(client.principal).identity)
        return FixtureEnrollment(caller, pairing.expiresAt)
    }

    suspend fun decide(caller: LocalCaller, operation: SmsReadOperation?) = policy.decide(caller, operation)

    suspend fun queryGrant(client: DemoClient): QueryGrant? = store.read().pairings[client.principal]?.queryGrant

    suspend fun customCaller(caller: LocalCaller): Boolean = store.read().pairings[caller.principal]?.queryGrant != null

    fun requestPairing(installation: InstalledAndroidClient, proposal: QueryGrant? = null): String? {
        val client = androidClients.firstOrNull { it.androidPackage == installation.identity.packageName } ?: return null
        if (proposal != null && (proposal.pinnedSims != null || proposal.senders.any { queryPeer(it) == null })) return null
        return synchronized(requests) {
            val previous = requests[client]?.takeIf { it.installation == installation && it.until > now() && it.proposal == proposal }
            val request = previous ?: QueryPairingRequest(UUID.randomUUID().toString(), client, installation, now() + 120_000, proposal)
            requests[client] = request
            request.id
        }
    }

    fun reviewRequest(id: String): QueryPairingRequest? = synchronized(requests) {
        requests.values.firstOrNull { it.id == id && it.until > now() }
    }

    fun consumeRequest(id: String, installation: InstalledAndroidClient, approved: QueryGrant? = null): QueryPairingRequest? = synchronized(requests) {
        val request = reviewRequest(id)?.takeIf { it.installation == installation } ?: return@synchronized null
        if (request.proposal != null && approved?.isWithin(request.proposal, ::queryPeer) != true) return@synchronized null
        requests.remove(request.client)
        request
    }

    fun declineRequest(id: String) = synchronized(requests) {
        requests.entries.removeAll { it.value.id == id }
    }

    suspend fun approveQuery(client: DemoClient, config: QueryGrant, installation: InstalledAndroidClient?) =
        change(AccessAuditKind.PAIRED, client) { state, at ->
            val existing = state.pairings[client.principal]
            require(if (client in androidClients) installation?.identity?.packageName == client.androidPackage else installation == null)
            if (scopedInbox == null) {
                require(config.pinnedSims == null && config.senders.all { it in QueryGrant.fixtureSenders })
            } else {
                require(installation != null && config.pinnedSims != null &&
                    (if (scopedInbox.shortTermTrial) config.window != null else !config.allSenders &&
                        config.directions == setOf(SmsDirection.INBOX) &&
                        (config.window == null || config.window.intersect(QueryGrant.recentWindow(at)) == config.window)) &&
                    config.senders.all { peerNormalizer.normalize(it) != null })
            }
            val revision = state.nextRevision()
            val generation = existing?.takeIf { it.queryGrant != null && it.installation == installation }?.generation ?: revision
            val pair = Pairing(generation, ReadPreset.METADATA, at, Long.MAX_VALUE, installation, config, revision)
            state.copy(revision = revision, pairings = state.pairings + (client.principal to pair))
        }

    suspend fun queryInstallation(client: DemoClient): InstalledAndroidClient? =
        store.read().pairings[client.principal]?.takeIf { it.queryGrant != null }?.installation

    fun simId(slot: Int): UUID? = queryIdentity.subscription(if (scopedInbox == null) slot else scopedInbox.subscription(slot))

    fun queryPeer(address: String): PeerKey? = if (scopedInbox == null) {
        address.takeIf { it.matches(Regex("[A-Z0-9-]{1,32}")) }?.let(PeerKey::SenderId)
    } else peerNormalizer.normalize(address)

    fun queryReader(caller: LocalCaller): SmsReadEngine = SmsReadEngine(scopedInbox?.rows ?: queryRows, { operation ->
        val grant = (policy.decide(caller, operation) as? AccessDecision.Allow)?.grant
        grant?.takeIf { scopedInbox == null || caller.installation != null }
    }, peerNormalizer, queryIdentity, scopedInbox?.disclosure ?: SmsDisclosure { row ->
        when (row.position.rowId) {
            in 106L..108L -> SmsContentClass.VERIFICATION_CODE
            109L -> SmsContentClass.PROTECTED
            110L -> SmsContentClass.UNCLASSIFIED
            else -> SmsContentClass.ORDINARY
        }
    })

    fun reader(caller: LocalCaller): SmsReadEngine = SmsReadEngine(rows, { operation ->
            (policy.decide(caller, operation) as? AccessDecision.Allow)?.grant
        }, peerNormalizer, identity, { classes[(it.position.rowId.toInt() - 1) % classes.size] })

    fun recordRead(caller: LocalCaller, permitted: Boolean) {
        val client = androidClients.firstOrNull { it.principal == caller.principal } ?: return
        append(if (permitted) AccessAuditKind.READ_ALLOWED else AccessAuditKind.READ_DENIED, client)
    }

    private fun denied(client: DemoClient, reason: AccessDenial): AccessProbe {
        append(AccessAuditKind.READ_DENIED, client)
        return AccessProbe(null, reason)
    }

    private suspend fun change(
        event: AccessAuditKind,
        client: DemoClient? = null,
        transform: (AccessState, Long) -> AccessState,
    ): AccessOverview {
        var changed = false
        val state = store.update { before -> transform(before, now()).also { changed = before != it } }
        if (changed) append(event, client)
        return overview(state)
    }

    private suspend fun overview(state: AccessState): AccessOverview = AccessOverview(
        state.paused,
        androidClients.map { client ->
            val pair = state.pairings[client.principal]
            ClientAccessView(client, client.sender(), pair?.preset, pair?.takeIf { it.queryGrant == null }?.expiresAt,
                pair?.installation != null)
        },
        synchronized(audit) { audit.toList().asReversed() },
        availability(),
    )

    private fun append(kind: AccessAuditKind, client: DemoClient?) = synchronized(audit) {
        if (audit.size == 64) audit.removeFirst()
        audit.addLast(AccessAudit(kind, client, now()))
    }

    private fun AccessState.nextRevision(): Long = Math.incrementExact(revision)

    private fun DemoClient.sender(): String = when (this) {
        DemoClient.EXPENSES -> "DEMO-EXPENSES"
        DemoClient.RECONCILIATION -> "DEMO-RECONCILIATION"
        DemoClient.REST -> "DEMO-REST"
        DemoClient.MCP -> "DEMO-MCP"
    }

    private fun fixture(id: Long, sender: String, sim: Int?, body: String, time: Long = fixtureTime,
                        direction: SmsDirection = SmsDirection.INBOX) =
        SmsRow(SmsPosition(time + id, id), direction, sender, sim, body, 0)

    private companion object {
        val window = SmsWindow(0, 10_000)
        val PAIRING_LIFETIME = TimeUnit.MINUTES.toMillis(30)
        private val androidClients = listOf(DemoClient.EXPENSES, DemoClient.RECONCILIATION)
    }
}
