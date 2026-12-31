package org.andhub.sms.core.access

import java.util.UUID
import org.andhub.sms.core.sms.PeerKey
import org.andhub.sms.core.sms.SmsDirection
import org.andhub.sms.core.sms.SmsField
import org.andhub.sms.core.sms.SmsReadOperation
import org.andhub.sms.core.sms.SmsWindow

/** The preview's scope uses logical fixture slots. Native adapters project opaque SIM references. */
data class QueryGrant(
    val label: String,
    val senders: Set<String>,
    val allSenders: Boolean,
    val sims: Set<Int>,
    val directions: Set<SmsDirection>,
    val fields: Set<SmsField>,
    val operations: Set<SmsReadOperation>,
    val verification: Boolean,
    val window: SmsWindow?,
    val pinnedSims: Set<UUID>? = null,
) {
    init {
        require(label.isNotBlank() && label.length <= 60 && label.none(Char::isISOControl))
        require(senders.size <= maxSenders && senders.all { it.length in 1..64 && it.none { ch -> ch.isISOControl() || ch in ",|" } })
        require(allSenders || senders.isNotEmpty())
        require(sims.isNotEmpty() && sims.all { it == 1 || it == 2 })
        require(pinnedSims == null || pinnedSims.size == sims.size)
        require(directions.isNotEmpty())
        require(operations.isNotEmpty() && previewOperations.containsAll(operations))
        require(previewFields.containsAll(fields))
    }

    fun windowAt(now: Long): SmsWindow = window ?: recentWindow(now)

    fun isWithin(proposal: QueryGrant, normalize: (String) -> PeerKey?): Boolean {
        val proposedPeers = proposal.senders.mapNotNullTo(mutableSetOf(), normalize)
        val approvedWindow = window
        return (proposal.allSenders || (!allSenders && senders.all { normalize(it) in proposedPeers })) &&
            proposal.sims.containsAll(sims) && proposal.directions.containsAll(directions) &&
            proposal.fields.containsAll(fields) && proposal.operations.containsAll(operations) &&
            (!verification || proposal.verification) &&
            (proposal.window == null || (approvedWindow != null && proposal.window.intersect(approvedWindow) == approvedWindow))
    }

    override fun toString(): String = "QueryGrant"

    companion object {
        const val maxSenders = 10
        const val dayMillis = 86_400_000L
        fun recentWindow(now: Long): SmsWindow {
            val end = (now.coerceAtLeast(dayMillis) / dayMillis + 1) * dayMillis
            return SmsWindow((end - 30 * dayMillis).coerceAtLeast(0), end)
        }
        val fixtureSenders = setOf("BANK-A", "WALLET-B")
        val previewOperations = setOf(SmsReadOperation.LIST, SmsReadOperation.DETAIL, SmsReadOperation.SEARCH)
        val previewFields = SmsField.entries.toSet() - SmsField.CONVERSATION
    }
}
