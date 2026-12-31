package org.andhub.sms.core.access

import java.io.IOException
import java.util.UUID
import org.andhub.sms.core.sms.PeerKey
import org.andhub.sms.core.sms.SmsDirection
import org.andhub.sms.core.sms.SmsField
import org.andhub.sms.core.sms.SmsReadGrant
import org.andhub.sms.core.sms.SmsReadOperation
import org.andhub.sms.core.sms.SmsWindow

enum class ReadPreset { METADATA, TRANSACTIONS }

data class Pairing(
    val generation: Long,
    val preset: ReadPreset,
    val issuedAt: Long,
    val expiresAt: Long,
    val installation: InstalledAndroidClient? = null,
    val queryGrant: QueryGrant? = null,
    val scopeRevision: Long = generation,
) {
    fun activeAt(now: Long): Boolean = now >= issuedAt && now < expiresAt
}

data class AccessState(
    val paused: Boolean = true,
    val revision: Long = 0,
    val pairings: Map<UUID, Pairing> = emptyMap(),
    val pauseRevision: Long = 0,
)

interface AccessStore {
    suspend fun read(): AccessState
    suspend fun update(transform: (AccessState) -> AccessState): AccessState
}

/** Transport adapters supply the identity they verified for this call. */
data class AndroidIdentity(val user: Int, val packageName: String, val signer: String) {
    override fun toString(): String = "AndroidIdentity"
}

data class InstalledAndroidClient(val identity: AndroidIdentity, val uid: Int, val installedAt: Long)

data class LocalCaller(
    val principal: UUID,
    val generation: Long,
    val identity: AndroidIdentity,
    val installation: InstalledAndroidClient? = null,
)

data class LocalClient(
    val identity: AndroidIdentity,
    val peers: Set<PeerKey>,
    val window: SmsWindow,
    val directions: Set<SmsDirection>,
)

enum class AccessAvailability { AVAILABLE, LOCKED, UNAVAILABLE }
enum class AccessDenial { INVALID_CALLER, UNPAIRED, EXPIRED, PAUSED, LOCKED, UNAVAILABLE, OPERATION }

sealed interface AccessDecision {
    data class Allow(val grant: SmsReadGrant) : AccessDecision
    data class Deny(val reason: AccessDenial) : AccessDecision
}

class LocalReadPolicy(
    private val store: AccessStore,
    private val clients: Map<UUID, LocalClient>,
    private val availability: suspend () -> AccessAvailability,
    private val subscription: (Int) -> UUID? = { null },
    private val queryPeer: (String) -> PeerKey? = { PeerKey.SenderId(it) },
    private val now: () -> Long,
) {
    suspend fun decide(caller: LocalCaller?, operation: SmsReadOperation?): AccessDecision {
        return try {
            evaluate(caller, operation)
        } catch (_: IOException) {
            AccessDecision.Deny(AccessDenial.UNAVAILABLE)
        } catch (_: SecurityException) {
            AccessDecision.Deny(AccessDenial.UNAVAILABLE)
        }
    }

    private suspend fun evaluate(caller: LocalCaller?, operation: SmsReadOperation?): AccessDecision {
        if (caller == null) return AccessDecision.Deny(AccessDenial.INVALID_CALLER)
        val client = clients[caller.principal] ?: return AccessDecision.Deny(AccessDenial.INVALID_CALLER)
        val installation = caller.installation
        if (installation == null && client.identity != caller.identity) return AccessDecision.Deny(AccessDenial.INVALID_CALLER)
        if (installation != null && installation.identity != caller.identity) return AccessDecision.Deny(AccessDenial.INVALID_CALLER)
        val state = store.read()
        if (state.paused) return AccessDecision.Deny(AccessDenial.PAUSED)
        val pairing = state.pairings[caller.principal] ?: return AccessDecision.Deny(AccessDenial.UNPAIRED)
        if (pairing.installation != installation) return AccessDecision.Deny(AccessDenial.INVALID_CALLER)
        if (pairing.generation != caller.generation) return AccessDecision.Deny(AccessDenial.INVALID_CALLER)
        if (!pairing.activeAt(now())) return AccessDecision.Deny(AccessDenial.EXPIRED)
        when (availability()) {
            AccessAvailability.LOCKED -> return AccessDecision.Deny(AccessDenial.LOCKED)
            AccessAvailability.UNAVAILABLE -> return AccessDecision.Deny(AccessDenial.UNAVAILABLE)
            AccessAvailability.AVAILABLE -> Unit
        }
        val custom = pairing.queryGrant
        if (operation != null && operation !in (custom?.operations ?: readOperations)) {
            return AccessDecision.Deny(AccessDenial.OPERATION)
        }
        val latest = store.read()
        if (latest.paused || latest.pauseRevision != state.pauseRevision ||
            latest.pairings[caller.principal] != pairing) return AccessDecision.Deny(AccessDenial.INVALID_CALLER)
        if (!pairing.activeAt(now())) return AccessDecision.Deny(AccessDenial.EXPIRED)

        return AccessDecision.Allow(SmsReadGrant(
            principal = caller.principal,
            revision = maxOf(pairing.scopeRevision, state.pauseRevision),
            peers = custom?.senders?.mapNotNullTo(mutableSetOf(), queryPeer) ?: client.peers,
            window = custom?.windowAt(now()) ?: client.window,
            directions = custom?.directions ?: client.directions,
            fields = custom?.fields ?: fields,
            subscriptions = custom?.let {
                val active = it.sims.mapNotNull(subscription).toSet()
                it.pinnedSims?.intersect(active) ?: active
            },
            transactionsOnly = custom == null && pairing.preset == ReadPreset.TRANSACTIONS,
            allPeers = custom?.allSenders == true,
            includeVerification = custom?.verification == true,
            operations = custom?.operations ?: readOperations,
        ))
    }

    private companion object {
        val readOperations = setOf(SmsReadOperation.LIST, SmsReadOperation.DETAIL)
        val fields = setOf(SmsField.OBSERVED_AT, SmsField.DIRECTION)
    }
}
