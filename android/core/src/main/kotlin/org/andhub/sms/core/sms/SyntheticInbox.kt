package org.andhub.sms.core.sms

import java.io.IOException
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.spec.SecretKeySpec

/** Synthetic-only index for the owner demo and fixture tests. */
class SyntheticSmsRows(rows: Collection<SmsRow>) : SmsRows {
    private val byId = rows.associateBy { it.position.rowId }
    private val ordered = rows.sortedByDescending { it.position }

    init {
        require(byId.size == rows.size)
    }

    override suspend fun scan(window: SmsWindow, after: SmsPosition?, maxRows: Int): SmsBatch {
        require(maxRows > 0)
        val firstInWindow = firstIndex { it.observedAt < window.untilExclusive }
        val firstAfterCursor = if (after == null) 0 else firstIndex { it < after }
        val start = maxOf(firstInWindow, firstAfterCursor)
        val end = firstIndex { it.observedAt < window.fromInclusive }
        if (start >= end) return SmsBatch(emptyList(), false)
        val count = minOf(maxRows, end - start)
        return SmsBatch(ordered.subList(start, start + count), start + count < end)
    }

    override suspend fun find(rowId: Long): SmsRow? = byId[rowId]

    private inline fun firstIndex(isMatch: (SmsPosition) -> Boolean): Int {
        var low = 0
        var high = ordered.size
        while (low < high) {
            val middle = low + (high - low) / 2
            if (isMatch(ordered[middle].position)) high = middle else low = middle + 1
        }
        return low
    }
}

class SyntheticInbox(normalizer: PeerNormalizer) {
    private val window = SmsWindow(0, 10_000)
    private val sender = "ANDHUB-LAB"
    private val permittedSender = PeerKey.SenderId(sender)
    private val grant = SmsReadGrant(
        UUID.randomUUID(), 1, setOf(permittedSender), window, SmsDirection.entries.toSet(), emptySet(),
    )
    private val engine = SmsReadEngine(
        rows = SyntheticSmsRows((1L..4L).map { id ->
            SmsRow(SmsPosition(id * 1000, id), SmsDirection.INBOX, sender, 0, null, 0)
        }),
        access = { grant },
        peers = normalizer,
        identity = SmsIdentity(SecretKeySpec(ByteArray(32).apply(SecureRandom()::nextBytes), "HmacSHA256")),
        disclosure = { if (it.position.rowId in 1L..3L) SmsContentClass.ORDINARY else SmsContentClass.PROTECTED },
    )

    suspend fun countVisible(): Int = when (val result = engine.list(SmsQuery(window, fields = emptySet()))) {
        is SmsReadResult.Ok -> result.value.items.size
        is SmsReadResult.Error -> throw IOException("Synthetic inbox unavailable")
    }
}
