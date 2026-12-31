package org.andhub.sms.core.sms

import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException
import java.text.Normalizer
import java.time.Instant
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import org.andhub.sms.core.sms.SmsReadResult.Error
import org.andhub.sms.core.sms.SmsReadResult.Ok

class SmsReadEngine(
    private val rows: SmsRows,
    private val access: SmsReadAccess,
    private val peers: PeerNormalizer,
    private val identity: SmsIdentity,
    private val disclosure: SmsDisclosure,
    private val ticks: () -> Long = System::nanoTime,
) {
    private val cursors = ExpiringEntries<UUID, Cursor>(128, ticks)
    private val messages = ExpiringEntries<ResourceRef, Long>(512, ticks)
    private val conversations = ExpiringEntries<ResourceRef, ConversationKey>(256, ticks)

    suspend fun list(query: SmsQuery, cursor: UUID? = null): SmsReadResult<SmsPage<SmsMessage>> =
        page(query, cursor, PageKind.MESSAGES)

    suspend fun timeline(id: UUID, query: SmsQuery, cursor: UUID? = null): SmsReadResult<SmsPage<SmsMessage>> =
        page(query, cursor, PageKind.TIMELINE, id)

    suspend fun listConversations(query: SmsQuery, cursor: UUID? = null): SmsReadResult<SmsPage<UUID>> =
        when (val result = page(query, cursor, PageKind.CONVERSATIONS)) {
            is Error -> result
            is Ok -> Ok(SmsPage(result.value.items.mapNotNull { it.conversation }.distinct(), result.value.nextCursor))
        }

    suspend fun get(id: UUID, fields: Set<SmsField>, subscription: UUID? = null): SmsReadResult<SmsMessage> = authorized(SmsReadOperation.DETAIL) { grant ->
        val rowId = messages.get(ResourceRef(grant.binding(), id)) ?: return@authorized Error.NOT_FOUND
        val allowedPeers = grant.peers.takeUnless { grant.allPeers }
        val row = rows.findForPeers(rowId, allowedPeers) ?: return@authorized Error.NOT_FOUND
        if (row.position.rowId != rowId || row.position.observedAt !in grant.window) {
            return@authorized Error.NOT_FOUND
        }
        val visible = visible(row, allowedPeers, grant.directions,
            grant.subscriptions.narrow(subscription), grant)
            ?: return@authorized Error.NOT_FOUND
        if (identity.message(row, visible.key.peer) != id) return@authorized Error.NOT_FOUND
        Ok(project(row, visible, fieldsFor(fields, grant, visible.verification)))
    }

    private suspend fun page(
        query: SmsQuery,
        cursor: UUID?,
        kind: PageKind,
        conversationId: UUID? = null,
    ): SmsReadResult<SmsPage<SmsMessage>> = authorized(kind.operation(query)) { grant ->
        if (query.limit !in 1..50 || query.peers.size > 10) return@authorized Error.INVALID_QUERY
        val literal = query.literal?.let {
            if (it.length > 256 || it.isBlank() || kind == PageKind.CONVERSATIONS) {
                return@authorized Error.INVALID_QUERY
            }
            val folded = fold(it)
            if (folded.codePointCount(0, folded.length) !in 2..128) return@authorized Error.INVALID_QUERY
            folded
        }
        val fields = if (kind == PageKind.CONVERSATIONS) setOf(SmsField.CONVERSATION) else query.fields
        if (kind != PageKind.MESSAGES && SmsField.CONVERSATION !in grant.fields) return@authorized Error.DENIED
        if (literal != null && SmsField.BODY !in grant.fields && !grant.includeVerification) return@authorized Error.DENIED
        if (literal != null && kind == PageKind.TIMELINE && grant != current(SmsReadOperation.SEARCH)) {
            return@authorized Error.DENIED
        }
        val binding = grant.binding()
        val conversation = conversationId?.let {
            conversations.get(ResourceRef(binding, it)) ?: return@authorized Error.NOT_FOUND
        }
        if (conversation != null && ((!grant.allPeers && conversation.peer !in grant.peers) ||
                (grant.subscriptions != null && conversation.subscription !in grant.subscriptions))) {
            return@authorized Error.NOT_FOUND
        }
        val filter = Filter(
            grant.window.intersect(query.window),
            when {
                grant.allPeers -> query.peers.takeIf { it.isNotEmpty() }
                query.peers.isEmpty() -> grant.peers
                else -> grant.peers intersect query.peers
            },
            grant.directions.filterTo(mutableSetOf()) { query.direction == null || it == query.direction },
            grant.subscriptions.narrow(query.subscription),
            fields,
            literal,
            query.limit,
            kind,
            conversation,
        )
        val after = cursor?.let {
            val state = cursors.get(it) ?: return@authorized Error.INVALID_CURSOR
            if (state.binding != binding || state.filter != filter) return@authorized Error.INVALID_CURSOR
            state.after
        }
        val window = filter.window ?: return@authorized Ok(SmsPage(emptyList(), null))
        if (filter.peers?.isEmpty() == true || filter.directions.isEmpty() || filter.subscriptions?.isEmpty() == true) {
            return@authorized Ok(SmsPage(emptyList(), null))
        }
        scanPage(grant, filter, window, after, kind.operation(query))
    }

    private suspend fun scanPage(
        grant: SmsReadGrant,
        filter: Filter,
        window: SmsWindow,
        after: SmsPosition?,
        operation: SmsReadOperation,
    ): SmsReadResult<SmsPage<SmsMessage>> {
        val batch = rows.scanForPeers(window, after, SCAN_LIMIT, filter.peers)
        if (batch.rows.size > SCAN_LIMIT || (batch.hasMore && batch.rows.isEmpty())) return Error.UNAVAILABLE

        var previous = after
        for (row in batch.rows) {
            if (row.position.observedAt !in window || (previous != null && row.position >= previous)) {
                return Error.UNAVAILABLE
            }
            previous = row.position
        }

        var consumed = 0
        var remaining = PAGE_BYTES
        val page = ArrayList<PageEntry>(filter.limit)
        for (row in batch.rows) {
            currentCoroutineContext().ensureActive()
            val visible = visible(row, filter.peers, filter.directions, filter.subscriptions, grant)
            if (visible == null || (filter.conversation != null && visible.key != filter.conversation) ||
                (filter.literal != null && ((!visible.verification && SmsField.BODY !in grant.fields) ||
                    !matches(visible.body, filter.literal)))) {
                consumed++
                continue
            }
            val projected = project(row, visible, fieldsFor(filter.fields, grant, visible.verification))
            val cost = METADATA_BYTES + (projected.body?.length ?: 0) * 6
            if (cost > remaining) break
            page += PageEntry(row.position.rowId, visible.key, projected)
            remaining -= cost
            consumed++
            if (page.size == filter.limit) break
        }

        if (grant != current(operation)) return Error.DENIED
        val binding = grant.binding()
        for ((rowId, visible, item) in page) {
            if (filter.kind != PageKind.CONVERSATIONS) {
                messages.put(ResourceRef(binding, item.id), rowId)
            }
            item.conversation?.let {
                conversations.put(ResourceRef(binding, it), visible)
            }
        }
        val next = if (consumed > 0 && (consumed < batch.rows.size || batch.hasMore)) {
            UUID.randomUUID().also { cursors.put(it, Cursor(binding, filter, batch.rows[consumed - 1].position)) }
        } else null
        return Ok(SmsPage(page.map { it.message }, next))
    }

    private fun visible(
        row: SmsRow,
        allowedPeers: Set<PeerKey>?,
        allowedDirections: Set<SmsDirection>,
        allowedSubscriptions: Set<UUID>?,
        grant: SmsReadGrant,
    ): VisibleRow? {
        if (row.incarnation < 0 || row.direction !in allowedDirections) return null
        val peer = peers.normalize(row.rawPeer) ?: return null
        if (allowedPeers != null && peer !in allowedPeers) return null
        val subscription = identity.subscription(row.subscriptionHint)
        if (allowedSubscriptions != null && subscription !in allowedSubscriptions) return null
        val disclosed = disclosure.disclose(row)
        val classification = disclosed.classification
        when (classification) {
            SmsContentClass.PROTECTED, SmsContentClass.UNCLASSIFIED -> return null
            SmsContentClass.ORDINARY -> if (grant.transactionsOnly) return null
            SmsContentClass.TRANSACTION -> Unit
            SmsContentClass.VERIFICATION_CODE -> if (!grant.includeVerification || grant.transactionsOnly) return null
        }
        return VisibleRow(
            ConversationKey(peer, subscription),
            classification == SmsContentClass.VERIFICATION_CODE,
            disclosed.body,
        )
    }

    private fun fieldsFor(requested: Set<SmsField>, grant: SmsReadGrant, verification: Boolean): Set<SmsField> =
        requested intersect if (verification) grant.fields + SmsField.BODY else grant.fields

    private fun Set<UUID>?.narrow(requested: UUID?): Set<UUID>? = when {
        requested == null -> this
        this == null || requested in this -> setOf(requested)
        else -> emptySet()
    }

    private fun project(row: SmsRow, visible: VisibleRow, fields: Set<SmsField>): SmsMessage = SmsMessage(
        id = identity.message(row, visible.key.peer),
        observedAt = if (SmsField.OBSERVED_AT in fields) Instant.ofEpochMilli(row.position.observedAt) else null,
        direction = row.direction.takeIf { SmsField.DIRECTION in fields },
        peer = visible.key.peer.takeIf { SmsField.PEER in fields },
        subscription = visible.key.subscription.takeIf { SmsField.SUBSCRIPTION in fields },
        conversation = if (SmsField.CONVERSATION in fields) identity.conversation(visible.key.peer, visible.key.subscription) else null,
        body = visible.body?.takeIf { SmsField.BODY in fields && it.length <= BODY_LIMIT },
    )

    private fun matches(body: String?, literal: String): Boolean =
        body != null && body.length <= BODY_LIMIT && fold(body).contains(literal)

    private suspend fun current(operation: SmsReadOperation): SmsReadGrant? = access.current(operation)?.let {
        it.copy(
            peers = it.peers.toSet(), directions = it.directions.toSet(), fields = it.fields.toSet(),
            subscriptions = it.subscriptions?.toSet(),
        )
    }

    private suspend fun <T> authorized(
        operation: SmsReadOperation,
        block: suspend (SmsReadGrant) -> SmsReadResult<T>,
    ): SmsReadResult<T> = try {
        withTimeoutOrNull(1_000) {
            val grant = current(operation) ?: return@withTimeoutOrNull Error.DENIED
            val result = block(grant)
            if (result is Ok && grant != current(operation)) Error.DENIED else result
        } ?: Error.UNAVAILABLE
    } catch (_: IOException) {
        Error.UNAVAILABLE
    } catch (_: GeneralSecurityException) {
        Error.UNAVAILABLE
    } catch (_: ProviderException) {
        Error.UNAVAILABLE
    } catch (_: SecurityException) {
        Error.DENIED
    }

    private fun SmsReadGrant.binding() = Binding(principal, revision)
    private data class Binding(val principal: UUID, val revision: Long)
    private data class ResourceRef(val grant: Binding, val id: UUID)
    private data class ConversationKey(val peer: PeerKey, val subscription: UUID?)
    private class VisibleRow(val key: ConversationKey, val verification: Boolean, val body: String?)
    private data class PageEntry(val rowId: Long, val key: ConversationKey, val message: SmsMessage)
    private enum class PageKind {
        MESSAGES, CONVERSATIONS, TIMELINE;

        fun operation(query: SmsQuery): SmsReadOperation = when (this) {
            MESSAGES -> if (query.literal == null) SmsReadOperation.LIST else SmsReadOperation.SEARCH
            CONVERSATIONS -> SmsReadOperation.CONVERSATIONS
            TIMELINE -> SmsReadOperation.TIMELINE
        }
    }
    private data class Filter(
        val window: SmsWindow?, val peers: Set<PeerKey>?, val directions: Set<SmsDirection>,
        val subscriptions: Set<UUID>?, val fields: Set<SmsField>, val literal: String?, val limit: Int,
        val kind: PageKind, val conversation: ConversationKey?,
    )
    private data class Cursor(val binding: Binding, val filter: Filter, val after: SmsPosition)

    private companion object {
        const val SCAN_LIMIT = 256
        const val BODY_LIMIT = 4096
        const val PAGE_BYTES = 64 * 1024
        const val METADATA_BYTES = 512

        fun fold(input: String): String = Normalizer.normalize(input, Normalizer.Form.NFC).lowercase(Locale.ROOT)
    }
}

private class ExpiringEntries<K, V>(private val limit: Int, private val ticks: () -> Long) {
    private data class Entry<V>(val value: V, val created: Long)
    private val entries = LinkedHashMap<K, Entry<V>>()

    @Synchronized
    fun get(key: K): V? {
        val entry = entries[key] ?: return null
        if (ticks() - entry.created >= TTL) {
            entries.remove(key)
            return null
        }
        return entry.value
    }

    @Synchronized
    fun put(key: K, value: V) {
        entries.remove(key)
        entries[key] = Entry(value, ticks())
        if (entries.size > limit) entries.remove(entries.keys.first())
    }

    private companion object {
        val TTL = TimeUnit.MINUTES.toNanos(15)
    }
}
