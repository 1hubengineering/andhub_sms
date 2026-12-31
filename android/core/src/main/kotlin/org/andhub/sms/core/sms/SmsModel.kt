package org.andhub.sms.core.sms

import java.time.Instant
import java.util.UUID

enum class SmsDirection { INBOX, SENT }
enum class SmsField { OBSERVED_AT, DIRECTION, PEER, SUBSCRIPTION, CONVERSATION, BODY }

sealed class PeerKey {
    fun address(): String = when (this) {
        is Phone -> e164
        is ShortCode -> digits
        is SenderId -> exact
    }
    final override fun toString(): String = "PeerKey"

    data class Phone(val e164: String) : PeerKey()
    data class ShortCode(val digits: String) : PeerKey()
    data class SenderId(val exact: String) : PeerKey()
}

fun interface PhoneNumbers {
    fun e164(raw: String): String?
}

class PeerNormalizer(private val phones: PhoneNumbers) {
    fun normalize(raw: String?): PeerKey? {
        if (raw.isNullOrBlank() || raw.length > 64) return null
        val dialString = raw.trim(' ')
        // Contact editors can group short-code digits, including a leading 00.
        if (shortCode.matches(dialString)) return PeerKey.ShortCode(dialString.replace(" ", ""))
        if (telephone.matches(dialString)) return phones.e164(dialString)?.let(PeerKey::Phone)
        if (raw.any(Char::isLetter) && senderId.matches(raw)) return PeerKey.SenderId(raw)
        return null
    }

    private companion object {
        val shortCode = Regex("[0-9](?: *[0-9]){1,5}")
        val telephone = Regex("[+0-9][0-9 ().-]{1,63}")
        val senderId = Regex("[\\p{L}\\p{Nd}_. -]{1,32}")
    }
}

const val MAX_SMS_TIMESTAMP = 253402300799999L

data class SmsWindow(val fromInclusive: Long, val untilExclusive: Long) {
    init {
        require(fromInclusive >= 0 && fromInclusive < untilExclusive && untilExclusive <= MAX_SMS_TIMESTAMP + 1)
    }

    operator fun contains(time: Long): Boolean = time >= fromInclusive && time < untilExclusive

    fun intersect(other: SmsWindow): SmsWindow? {
        val start = maxOf(fromInclusive, other.fromInclusive)
        val end = minOf(untilExclusive, other.untilExclusive)
        return if (start < end) SmsWindow(start, end) else null
    }
}

/** A source-internal seek position. It never appears in a projected result. */
data class SmsPosition(val observedAt: Long, val rowId: Long) : Comparable<SmsPosition> {
    init {
        require(observedAt in 0..MAX_SMS_TIMESTAMP && rowId > 0)
    }

    override fun compareTo(other: SmsPosition): Int =
        compareValuesBy(this, other, SmsPosition::observedAt, SmsPosition::rowId)
}

class SmsRow(
    val position: SmsPosition,
    val direction: SmsDirection?,
    val rawPeer: String?,
    val subscriptionHint: Int?,
    val body: String?,
    val incarnation: Long,
)

data class SmsBatch(val rows: List<SmsRow>, val hasMore: Boolean)

interface SmsRows {
    /** Ordered newest first, strictly before [after], limited to [maxRows]. */
    suspend fun scan(window: SmsWindow, after: SmsPosition?, maxRows: Int): SmsBatch
    suspend fun find(rowId: Long): SmsRow?

    /** Provider sources can avoid materializing message bodies for excluded sender identities. */
    suspend fun scanForPeers(window: SmsWindow, after: SmsPosition?, maxRows: Int, peers: Set<PeerKey>?): SmsBatch =
        scan(window, after, maxRows)

    suspend fun findForPeers(rowId: Long, peers: Set<PeerKey>?): SmsRow? = find(rowId)
}

enum class SmsContentClass { ORDINARY, TRANSACTION, PROTECTED, UNCLASSIFIED, VERIFICATION_CODE }
enum class SmsReadOperation { LIST, SEARCH, DETAIL, CONVERSATIONS, TIMELINE }

fun interface SmsDisclosure {
    fun classify(row: SmsRow): SmsContentClass

    fun disclose(row: SmsRow): SmsDisclosureResult = SmsDisclosureResult(classify(row), row.body)
}

class SmsDisclosureResult(val classification: SmsContentClass, val body: String?)

data class SmsReadGrant(
    val principal: UUID,
    val revision: Long,
    val peers: Set<PeerKey>,
    val window: SmsWindow,
    val directions: Set<SmsDirection>,
    val fields: Set<SmsField>,
    val subscriptions: Set<UUID>? = null,
    val transactionsOnly: Boolean = false,
    val allPeers: Boolean = false,
    val includeVerification: Boolean = false,
    val operations: Set<SmsReadOperation> = SmsReadOperation.entries.toSet(),
)

fun interface SmsReadAccess {
    /** Native entry points supply a current grant. Absence denies the operation. */
    suspend fun current(operation: SmsReadOperation): SmsReadGrant?
}

data class SmsQuery(
    val window: SmsWindow,
    val peers: Set<PeerKey> = emptySet(),
    val direction: SmsDirection? = null,
    val fields: Set<SmsField> = SmsField.entries.toSet(),
    val limit: Int = 25,
    val literal: String? = null,
    val subscription: UUID? = null,
) {
    override fun toString(): String = "SmsQuery"
}

class SmsMessage(
    val id: UUID,
    val observedAt: Instant?,
    val direction: SmsDirection?,
    val peer: PeerKey?,
    val subscription: UUID?,
    val conversation: UUID?,
    val body: String?,
)

data class SmsPage<T>(val items: List<T>, val nextCursor: UUID?)

sealed interface SmsReadResult<out T> {
    data class Ok<T>(val value: T) : SmsReadResult<T>
    enum class Error : SmsReadResult<Nothing> { INVALID_QUERY, INVALID_CURSOR, DENIED, NOT_FOUND, UNAVAILABLE }
}
