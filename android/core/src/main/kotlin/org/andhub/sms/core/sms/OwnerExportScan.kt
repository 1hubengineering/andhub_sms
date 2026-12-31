package org.andhub.sms.core.sms

import kotlinx.coroutines.yield

data class OwnerExportBatch<Match>(
    val scanned: Int,
    val last: SmsPosition?,
    val matches: List<Match>,
    val omittedOversized: Int,
)

class OwnerExportScan<Match>(
    val matches: List<Match>,
    val omittedOversized: Long,
)

/**
 * Accumulates match references, never message bodies, across ordered provider batches.
 * A full batch may be followed by an empty batch. Partial data is unavailable if access is lost.
 */
suspend fun <Match> scanOwnerExport(
    oldestFirst: Boolean,
    authorized: () -> Boolean,
    progress: (scanned: Long, matched: Long) -> Unit,
    readBatch: suspend (after: SmsPosition?, limit: Int) -> OwnerExportBatch<Match>,
): OwnerExportScan<Match>? {
    val batchSize = 256
    val matches = ArrayList<Match>()
    var after: SmsPosition? = null
    var scanned = 0L
    var omitted = 0L
    while (authorized()) {
        val batch = readBatch(after, batchSize)
        if (!authorized()) return null
        require(batch.scanned in 0..batchSize && batch.matches.size + batch.omittedOversized <= batch.scanned)
        require(batch.omittedOversized >= 0 && (batch.last == null) == (batch.scanned == 0))
        batch.last?.let { position ->
            val previous = after
            require(previous == null || (if (oldestFirst) position > previous else position < previous))
            after = position
        }
        scanned += batch.scanned
        omitted += batch.omittedOversized
        matches.addAll(batch.matches)
        progress(scanned, matches.size.toLong())
        if (batch.scanned < batchSize) return OwnerExportScan(matches, omitted).takeIf { authorized() }
        yield()
    }
    return null
}
