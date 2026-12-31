package com.example.andhub_sms.owner

import android.content.Context
import android.database.Cursor
import android.os.CancellationSignal
import android.provider.Telephony.Sms
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import org.andhub.sms.core.sms.InvalidOwnerExportRegex
import org.andhub.sms.core.sms.MAX_SMS_TIMESTAMP
import org.andhub.sms.core.sms.OwnerExportBatch
import org.andhub.sms.core.sms.OwnerExportText
import org.andhub.sms.core.sms.OwnerSmsExport
import org.andhub.sms.core.sms.PeerKey
import org.andhub.sms.core.sms.PeerNormalizer
import org.andhub.sms.core.sms.SmsPosition
import org.andhub.sms.core.sms.scanOwnerExport
import org.andhub.sms.platform.EthiopianPhoneNumbers

/** Scans stable provider positions in batches, retaining only the match references. */
internal object OwnerExportSearch {
    private const val MAX_RELOAD_ROWS = 100
    private const val MAX_SENDERS = 32
    private const val MAX_ADDRESS_LENGTH = 64
    private const val MAX_LABEL_LENGTH = 32
    private const val INCOMING = "incoming"
    private const val OUTGOING = "outgoing"
    private val peers = PeerNormalizer(EthiopianPhoneNumbers)
    private val literalDialString = Regex("[+0-9][0-9 ().-]{0,63}")
    private val columns = arrayOf(Sms._ID, Sms.DATE, Sms.TYPE, Sms.ADDRESS, Sms.SUBSCRIPTION_ID, Sms.READ, Sms.BODY)

    class Match(val position: SmsPosition, private val fingerprint: ByteArray, val bodyColumnCount: Int) {
        val key get() = "${position.observedAt}:${position.rowId}"

        fun sameRecord(candidate: ByteArray): Boolean = fingerprint.contentEquals(candidate)
    }

    class Scan(val matches: List<Match>, val labels: List<String>, val omittedOversized: Long)

    suspend fun query(
        context: Context,
        request: OwnerExportQuery,
        ownerAvailable: () -> Boolean,
        progress: (scanned: Long, matched: Long) -> Unit,
    ): Scan? {
        val authorized = { ownerAvailable() && DefaultSms.canReadInbox(context) }
        if (!authorized()) return null
        val filters = try {
            Filters(request)
        } catch (_: InvalidOwnerExportRegex) {
            throw FlutterError("invalid_regex", "Use a valid pattern without backreferences or lookaround.")
        } catch (_: IllegalArgumentException) {
            throw FlutterError("invalid_query", "Check the senders, dates, and filters and try again.")
        }
        return try {
            read(context, request, filters, authorized, progress)?.takeIf { authorized() }
        } catch (error: CancellationException) {
            throw error
        } catch (_: IOException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    private suspend fun read(
        context: Context,
        request: OwnerExportQuery,
        filters: Filters,
        authorized: () -> Boolean,
        progress: (scanned: Long, matched: Long) -> Unit,
    ): Scan? {
        val organization = InboxOrganizationStore.snapshot(context)
        val labels = organization.values.flatMap { it.labels }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)
        val slots = DefaultSms.subscriptionSlots(context).filterValues { it in 1L..2L }
        val conditions = ArrayList<String>()
        val arguments = ArrayList<String>()
        val types = when (request.direction) {
            INCOMING -> listOf(Sms.MESSAGE_TYPE_INBOX)
            OUTGOING -> listOf(Sms.MESSAGE_TYPE_SENT)
            else -> listOf(Sms.MESSAGE_TYPE_INBOX, Sms.MESSAGE_TYPE_SENT)
        }
        conditions.add("${Sms.TYPE} IN (${types.joinToString(",") { "?" }})")
        arguments.addAll(types.map(Int::toString))
        conditions.add("${Sms.DATE} >= ? AND ${Sms.DATE} < ?")
        arguments.add((request.startMillis ?: 0L).toString())
        arguments.add((request.endMillisExclusive ?: MAX_SMS_TIMESTAMP + 1).toString())
        request.simId?.let { expected ->
            val subscription = slots.entries.singleOrNull { it.value.toString() == expected }?.key
                ?: return Scan(emptyList(), labels, 0)
            conditions.add("${Sms.SUBSCRIPTION_ID} = ?")
            arguments.add(subscription.toString())
        }
        checkAuthorized(authorized)
        // Freeze the set of eligible IDs before scanning so new messages wait for the next search.
        val highestId = queryCursor(context, arrayOf(Sms._ID), "${Sms._ID} > 0", emptyList(), "${Sms._ID} DESC") {
            if (it.moveToFirst()) it.getLong(0) else 0L
        }
        if (highestId == 0L) return Scan(emptyList(), labels, 0)
        conditions.add("${Sms._ID} > 0 AND ${Sms._ID} <= ?")
        arguments.add(highestId.toString())
        val selection = conditions.joinToString(" AND ")
        val sort = if (request.oldestFirst) "ASC" else "DESC"
        val compare = if (request.oldestFirst) ">" else "<"
        val matchedIds = HashSet<Long>()
        val digest = MessageDigest.getInstance("SHA-256")
        val scan = scanOwnerExport(request.oldestFirst, authorized, progress) { after, limit ->
            val seek = if (after == null) "" else
                " AND (${Sms.DATE} $compare ? OR (${Sms.DATE} = ? AND ${Sms._ID} $compare ?))"
            val seekArgs = if (after == null) emptyList() else
                listOf(after.observedAt.toString(), after.observedAt.toString(), after.rowId.toString())
            queryCursor(
                context, columns, selection + seek, arguments + seekArgs, "${Sms.DATE} $sort, ${Sms._ID} $sort",
            ) { cursor ->
                val matches = ArrayList<Match>()
                var last: SmsPosition? = null
                var scanned = 0
                var omitted = 0
                while (scanned < limit && cursor.moveToNext()) {
                    if (scanned++ % 32 == 0) checkAuthorized(authorized)
                    val position = cursor.position()
                    val previous = last ?: after
                    require(position.rowId <= highestId)
                    require(previous == null || (if (request.oldestFirst) position > previous else position < previous))
                    last = position
                    val direction = cursor.direction() ?: continue
                    val address = cursor.address()
                    if (!filters.acceptsAddress(address)) continue
                    val read = cursor.readState()
                    if (direction == INCOMING && !filters.acceptsOrganization(
                            read, organization[InboxMessageRef(position.observedAt, position.rowId)] ?: InboxOrganization(),
                        )) continue
                    val body = cursor.getString(6) ?: continue
                    if (body.length > OwnerExportText.MAX_BODY_LENGTH) {
                        omitted++
                        continue
                    }
                    if (!filters.text.matches(body)) continue
                    // A provider row edited across batch boundaries must never be exported twice.
                    if (!matchedIds.add(position.rowId)) throw IOException("SMS changed during search")
                    matches.add(Match(
                        position,
                        fingerprint(digest, address, direction, cursor.slot(slots), read, body),
                        OwnerSmsExport.workbookBodyColumnCount(body),
                    ))
                }
                OwnerExportBatch(scanned, last, matches, omitted)
            }
        } ?: return null
        return Scan(scan.matches, labels, scan.omittedOversized)
    }

    /** Reads one bounded selection in its reviewed order, refusing a changed or deleted record. */
    fun readMatches(
        context: Context,
        matches: List<Match>,
        ownerAvailable: () -> Boolean,
        bodyLimit: Int = OwnerExportText.MAX_BODY_LENGTH,
    ): List<OwnerExportRow>? {
        val authorized = { ownerAvailable() && DefaultSms.canReadInbox(context) }
        require(matches.size <= MAX_RELOAD_ROWS)
        if (!authorized()) return null
        if (matches.isEmpty()) return emptyList()
        val expected = matches.associateBy { it.position.rowId }
        if (expected.size != matches.size) return null
        val placeholders = matches.joinToString(",") { "?" }
        val ids = matches.map { it.position.rowId.toString() }.toTypedArray()
        val slots = DefaultSms.subscriptionSlots(context).filterValues { it in 1L..2L }
        val digest = MessageDigest.getInstance("SHA-256")
        return try {
            context.contentResolver.query(Sms.CONTENT_URI, columns, "${Sms._ID} IN ($placeholders)", ids, null)
                ?.use { cursor ->
                    val loaded = HashMap<Long, OwnerExportRow>(matches.size)
                    while (cursor.moveToNext()) {
                        if (!authorized()) return null
                        val position = cursor.position()
                        val match = expected[position.rowId] ?: return null
                        if (position != match.position || loaded.containsKey(position.rowId)) return null
                        val direction = cursor.direction() ?: return null
                        val body = cursor.getString(6) ?: return null
                        if (body.length > OwnerExportText.MAX_BODY_LENGTH) return null
                        val address = cursor.address()
                        val slot = cursor.slot(slots)
                        if (!match.sameRecord(fingerprint(digest, address, direction, slot, cursor.readState(), body))) {
                            return null
                        }
                        val displayedBody = if (body.length <= bodyLimit) body else {
                            val end = if (bodyLimit > 0 && body[bodyLimit - 1].isHighSurrogate()) bodyLimit - 1 else bodyLimit
                            body.substring(0, end)
                        }
                        loaded[position.rowId] = OwnerExportRow(
                            match.key, address, position.observedAt, direction, slot, displayedBody,
                        )
                    }
                    if (!authorized() || loaded.size != matches.size) return null
                    matches.map { loaded.getValue(it.position.rowId) }
                }
        } catch (_: RuntimeException) {
            null
        }
    }

    private suspend fun <T> queryCursor(
        context: Context,
        projection: Array<String>,
        selection: String,
        arguments: List<String>,
        order: String,
        read: (Cursor) -> T,
    ): T = suspendCancellableCoroutine { continuation ->
        val signal = CancellationSignal()
        continuation.invokeOnCancellation { signal.cancel() }
        val result = try {
            context.contentResolver.query(
                Sms.CONTENT_URI, projection, selection, arguments.toTypedArray(), order, signal,
            )?.use(read) ?: throw IOException("SMS provider query unavailable")
        } catch (error: Exception) {
            continuation.resumeWithException(error)
            return@suspendCancellableCoroutine
        }
        continuation.resume(result)
    }

    private fun checkAuthorized(authorized: () -> Boolean) {
        if (!authorized()) throw SecurityException("SMS access unavailable")
    }

    private fun Cursor.position() = SmsPosition(getLong(1), getLong(0))

    private fun Cursor.direction() = when (getInt(2)) {
        Sms.MESSAGE_TYPE_INBOX -> INCOMING
        Sms.MESSAGE_TYPE_SENT -> OUTGOING
        else -> null
    }

    private fun Cursor.address() = getString(3)?.takeIf {
        it.isNotBlank() && it.length <= MAX_ADDRESS_LENGTH && it.none(Char::isISOControl)
    }

    private fun Cursor.slot(slots: Map<Int, Long>) = if (isNull(4)) null else slots[getInt(4)]?.toString()

    private fun Cursor.readState() = if (isNull(5)) null else getInt(5) != 0

    private fun fingerprint(
        digest: MessageDigest,
        address: String?,
        direction: String,
        sim: String?,
        read: Boolean?,
        body: String,
    ): ByteArray {
        // Bounded address and metadata fields cannot contain the NUL separators. The body is last.
        digest.update("${address.orEmpty()}\u0000$direction\u0000${sim.orEmpty()}\u0000$read\u0000".toByteArray())
        return digest.digest(body.toByteArray())
    }

    private class Filters(private val request: OwnerExportQuery) {
        private val senders: Set<PeerKey>
        val text: OwnerExportText

        init {
            require(request.direction == "both" || request.direction == INCOMING || request.direction == OUTGOING)
            require(request.simId == null || request.simId == "1" || request.simId == "2")
            require((request.startMillis ?: 0) in 0..MAX_SMS_TIMESTAMP)
            val end = request.endMillisExclusive ?: MAX_SMS_TIMESTAMP + 1
            require(end in 1..MAX_SMS_TIMESTAMP + 1 && end > (request.startMillis ?: 0))
            require(request.unreadFilter == "all" || request.unreadFilter == "read" || request.unreadFilter == "unread")
            require(request.organization == "all" || request.organization == "pinned" || request.organization == "archived")
            require(request.label == null || request.label.isNotBlank() && request.label.length <= MAX_LABEL_LENGTH)
            require(request.senderAddresses.size <= MAX_SENDERS)
            senders = request.senderAddresses.map { requireNotNull(senderKey(it)) }.toSet()
            text = OwnerExportText.create(request.keyword, request.matchMode, request.excludedKeywords)
        }

        fun acceptsAddress(address: String?): Boolean = senders.isEmpty() || senderKey(address) in senders

        fun acceptsOrganization(read: Boolean?, item: InboxOrganization): Boolean {
            if (request.unreadFilter == "read" && read != true || request.unreadFilter == "unread" && read != false) {
                return false
            }
            if (request.organization == "archived" && !item.archived ||
                request.organization == "pinned" && (!item.pinned || item.archived)
            ) return false
            return request.label == null || item.labels.any { it.equals(request.label, ignoreCase = true) }
        }
    }

    private fun senderKey(raw: String?): PeerKey? {
        val address = raw?.trim()?.takeIf { it.length in 1..MAX_ADDRESS_LENGTH } ?: return null
        val peer = peers.normalize(address)
        if (peer is PeerKey.SenderId) return PeerKey.SenderId(peer.exact.lowercase(Locale.ROOT))
        if (peer != null) return peer
        // Other regions' national numbers pair by the entire dial string, never by trailing digits.
        if (!literalDialString.matches(address)) return null
        val literal = address.filter { it == '+' || it in '0'..'9' }
        return literal.takeIf { it.any(Char::isDigit) }?.let(PeerKey::Phone)
    }
}
