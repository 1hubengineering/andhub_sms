package com.example.andhub_sms.owner

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.PhoneLookup
import android.provider.Telephony.Sms
import android.telephony.SubscriptionManager
import org.andhub.sms.core.sms.PeerKey
import org.andhub.sms.core.sms.PeerNormalizer
import org.andhub.sms.platform.EthiopianPhoneNumbers

/** Owner-only presentation of Android's SMS provider. No message or contact data is stored here. */
internal object OwnerSmsConversations {
    private const val MAX_SCAN = 100_000
    private const val MAX_CONTACT_RESULTS = 60
    private const val MAX_SEARCH = 128
    private const val MAX_ADDRESS = 256
    private const val MAX_NAME = 160
    private const val MAX_PREVIEW = 280
    private const val MAX_BODY = 4096
    private const val dateOrder = "${Sms.DATE} DESC, ${Sms._ID} DESC"
    private const val inbox = Sms.MESSAGE_TYPE_INBOX
    private const val sent = Sms.MESSAGE_TYPE_SENT
    private val peers = PeerNormalizer(EthiopianPhoneNumbers)

    private sealed interface Key {
        val token: String

        // Some provider threads also contain MMS participants. Keep each SMS peer distinct within the thread.
        data class Thread(val id: Long, val peer: String) : Key { override val token get() = "thread:$id:$peer" }
        data class Address(val value: String) : Key { override val token get() = "address:$value" }
        data class Single(val id: Long) : Key { override val token get() = "sms:$id" }

        companion object {
            fun parse(token: String): Key? = when (token.substringBefore(':')) {
                "thread" -> {
                    val parts = token.split(':', limit = 3)
                    val id = parts.getOrNull(1)?.toLongOrNull()?.takeIf { it > 0 }
                    val peer = parts.getOrNull(2)?.takeIf(::usableAddress)
                    if (id == null || peer == null) null else Thread(id, peer)
                }
                "address" -> token.substringAfter(':', "").takeIf(::usableAddress)?.let(::Address)
                "sms" -> token.substringAfter(':', "").toLongOrNull()?.takeIf { it > 0 }?.let(::Single)
                else -> null
            }
        }
    }

    private data class Header(
        val ref: InboxMessageRef,
        val key: Key,
        val address: String,
        val subscription: Int?,
        val outgoing: Boolean,
    )

    private data class Filter(val where: String, val args: List<String>)

    private class Headers {
        private val normalized = mutableMapOf<String, String>()

        fun read(cursor: Cursor): Header? {
            val ref = InboxMessageRef(cursor.getLong(1), cursor.getLong(0))
            val type = cursor.getInt(5)
            if (!ref.valid || type != inbox && type != sent) return null
            val address = cursor.getString(3).orEmpty().takeIf(::usableAddress).orEmpty()
            val threadId = cursor.getLong(2)
            val key = when {
                address.isEmpty() -> Key.Single(ref.rowId)
                threadId > 0 -> Key.Thread(threadId, normalized.getOrPut(address) { lookupNumber(address) ?: address })
                else -> Key.Address(address)
            }
            return Header(ref, key, address, if (cursor.isNull(4)) null else cursor.getInt(4), type == sent)
        }
    }

    private val headerColumns = arrayOf(Sms._ID, Sms.DATE, Sms.THREAD_ID, Sms.ADDRESS, Sms.SUBSCRIPTION_ID, Sms.TYPE)

    fun conversations(
        context: Context,
        search: String,
        after: OwnerSmsInboxCursor?,
        ownerAvailable: () -> Boolean,
    ): OwnerSmsConversationsPage? {
        val authorized = { ownerAvailable() && DefaultSms.canReadInbox(context) }
        if (!authorized() || search.length > MAX_SEARCH || after?.toRef()?.valid == false) return null
        return runCatching {
            val organization = InboxOrganizationStore.snapshot(context)
            val contacts = contactsGranted(context)
            val slots = activeSlots(context)
            val decoder = Headers()
            val term = search.trim()
            val addressMatches = if (contacts && term.isNotEmpty()) contactSearch(context, term) else emptyList()
            if (!authorized()) return null
            val headers = latestConversations(context, term, addressMatches, after?.toRef(), organization, decoder, authorized)
                ?: return null
            if (addressMatches.isNotEmpty() && !contactsGranted(context)) return null
            if (headers.isEmpty()) return OwnerSmsConversationsPage(emptyList(), null, contactsGranted(context))
            val page = headers.take(INBOX_PAGE_SIZE)
            val keys = page.map { it.key }
            val bodies = previews(context, page, authorized) ?: return null
            val counts = unreadCounts(context, keys, decoder, authorized) ?: return null
            val replySlots = lastSendingSlots(context, keys, slots, decoder, authorized) ?: return null
            val names = if (contacts) page.map { contactName(context, it.address, authorized) } else emptyList()
            if (!authorized()) return null
            val stillHasContacts = contactsGranted(context)
            if (addressMatches.isNotEmpty() && !stillHasContacts) return null
            val rows = page.mapIndexed { index, header ->
                val slot = slots[header.subscription]
                OwnerSmsConversation(
                    header.key.token, header.address, names.getOrNull(index).takeIf { stillHasContacts },
                    bodies.getValue(header.ref), header.ref.receivedAt, slot, counts[header.key] ?: 0L,
                    header.outgoing, replyAddress(header.address), replySlots[header.key] ?: slot,
                )
            }
            OwnerSmsConversationsPage(rows,
                page.last().ref.toWire().takeIf { headers.size > INBOX_PAGE_SIZE }, stillHasContacts)
        }.getOrNull()
    }

    fun thread(
        context: Context,
        key: String,
        before: OwnerSmsInboxCursor?,
        ownerAvailable: () -> Boolean,
    ): OwnerSmsThreadPage? {
        val authorized = { ownerAvailable() && DefaultSms.canReadInbox(context) }
        if (!authorized() || key.length > MAX_ADDRESS + 32 || before?.toRef()?.valid == false) return null
        val conversation = Key.parse(key) ?: return null
        return runCatching {
            val organization = InboxOrganizationStore.snapshot(context)
            val slots = activeSlots(context)
            val decoder = Headers()
            val group = matchKeys(listOf(conversation))
            val types = bothTypes()
            val args = (types.args + group.args).toMutableList()
            val where = mutableListOf(types.where, group.where)
            before?.let {
                where.add("(${Sms.DATE} < ? OR (${Sms.DATE} = ? AND ${Sms._ID} < ?))")
                args.addAll(listOf(it.receivedAt.toString(), it.receivedAt.toString(), it.rowId.toString()))
            }
            val columns = headerColumns + arrayOf(Sms.BODY, Sms.READ)
            context.contentResolver.query(Sms.CONTENT_URI, columns, where.joinToString(" AND "),
                args.toTypedArray(), dateOrder)?.use { cursor ->
                val rows = ArrayList<OwnerSmsThreadMessage>(INBOX_PAGE_SIZE)
                var more = false
                var scanned = 0
                while (cursor.moveToNext()) {
                    if (++scanned > MAX_SCAN || scanned % 128 == 0 && !authorized()) return null
                    val header = decoder.read(cursor) ?: continue
                    if (header.key != conversation) continue
                    if (rows.size == INBOX_PAGE_SIZE) {
                        more = true
                        break
                    }
                    val item = organization[header.ref] ?: InboxOrganization()
                    val message = OwnerIncomingSms(header.address, cursor.getString(6).orEmpty().take(MAX_BODY),
                        header.ref.receivedAt, slots[header.subscription],
                        !header.outgoing && !cursor.isNull(7) && cursor.getInt(7) == 0,
                        header.ref.toWire(), item.pinned, item.labels.sorted())
                    rows.add(OwnerSmsThreadMessage(message, header.outgoing))
                }
                OwnerSmsThreadPage(rows, if (more) rows.last().message.ref else null).takeIf { authorized() }
            }
        }.getOrNull()
    }

    fun fromNotification(
        context: Context,
        ref: InboxMessageRef,
        ownerAvailable: () -> Boolean,
    ): OwnerSmsConversation? {
        if (!ref.valid || !ownerAvailable()) return null
        return runCatching {
            val decoder = Headers()
            val header = context.contentResolver.query(
                Sms.Inbox.CONTENT_URI, headerColumns, "${Sms._ID} = ? AND ${Sms.DATE} = ?",
                arrayOf(ref.rowId.toString(), ref.receivedAt.toString()), null,
            )?.use { cursor -> if (cursor.moveToFirst()) decoder.read(cursor) else null } ?: return null
            if (header.ref != ref || header.outgoing || !ownerAvailable()) return null
            val slots = activeSlots(context)
            val slot = slots[header.subscription]
            val replySlots = lastSendingSlots(context, listOf(header.key), slots, decoder, ownerAvailable) ?: return null
            val name = contactName(context, header.address, ownerAvailable)
            if (!ownerAvailable()) return null
            OwnerSmsConversation(
                header.key.token, header.address, name.takeIf { contactsGranted(context) }, "", ref.receivedAt,
                slot, 0L, false, replyAddress(header.address), replySlots[header.key] ?: slot,
            )
        }.getOrNull()
    }

    private fun latestConversations(
        context: Context,
        term: String,
        addressMatches: List<String>,
        after: InboxMessageRef?,
        organization: Map<InboxMessageRef, InboxOrganization>,
        decoder: Headers,
        authorized: () -> Boolean,
    ): List<Header>? {
        val types = bothTypes()
        val args = types.args.toMutableList()
        val where = mutableListOf(types.where)
        if (term.isNotEmpty()) {
            val textClauses = mutableListOf("instr(lower(${Sms.ADDRESS}), lower(?)) > 0",
                "instr(lower(${Sms.BODY}), lower(?)) > 0")
            args.addAll(listOf(term, term))
            if (addressMatches.isNotEmpty()) {
                textClauses.add("${Sms.ADDRESS} IN (${placeholders(addressMatches.size)})")
                args.addAll(addressMatches)
            }
            where.add(textClauses.joinToString(" OR ", "(", ")"))
        }
        val seen = mutableSetOf<Key>()
        return context.contentResolver.query(Sms.CONTENT_URI, headerColumns, where.joinToString(" AND "),
            args.toTypedArray(), dateOrder)?.use { cursor ->
            val rows = ArrayList<Header>(INBOX_PAGE_SIZE + 1)
            var scanned = 0
            while (rows.size <= INBOX_PAGE_SIZE && cursor.moveToNext()) {
                if (++scanned > MAX_SCAN || scanned % 128 == 0 && !authorized()) return null
                val item = decoder.read(cursor) ?: continue
                if (organization[item.ref]?.archived == true || !seen.add(item.key)) continue
                if (after != null && (item.ref.receivedAt > after.receivedAt ||
                            item.ref.receivedAt == after.receivedAt && item.ref.rowId >= after.rowId)) continue
                rows.add(item)
            }
            rows.takeIf { authorized() }
        }
    }

    private fun previews(context: Context, rows: List<Header>, authorized: () -> Boolean): Map<InboxMessageRef, String>? {
        val args = mutableListOf<String>()
        val where = rows.joinToString(" OR ", "(", ")") {
            args.addAll(listOf(it.ref.rowId.toString(), it.ref.receivedAt.toString(), if (it.outgoing) "$sent" else "$inbox"))
            "(${Sms._ID} = ? AND ${Sms.DATE} = ? AND ${Sms.TYPE} = ?)"
        }
        return context.contentResolver.query(Sms.CONTENT_URI, arrayOf(Sms._ID, Sms.DATE, Sms.BODY), where,
            args.toTypedArray(), null)?.use { cursor ->
            val bodies = buildMap {
                while (cursor.moveToNext()) {
                    val ref = InboxMessageRef(cursor.getLong(1), cursor.getLong(0))
                    put(ref, cursor.getString(2).orEmpty().take(MAX_PREVIEW))
                }
            }
            // Discard a summary if the provider changed while filling the page.
            bodies.takeIf { it.size == rows.size && authorized() }
        }
    }

    private fun unreadCounts(
        context: Context, keys: List<Key>, decoder: Headers, authorized: () -> Boolean,
    ): Map<Key, Long>? {
        val matching = matchKeys(keys)
        val where = "${Sms.TYPE} = ? AND ${Sms.READ} = 0 AND ${matching.where}"
        return context.contentResolver.query(Sms.CONTENT_URI, headerColumns, where,
            (listOf("$inbox") + matching.args).toTypedArray(), null)?.use { cursor ->
            val counts = mutableMapOf<Key, Long>()
            var scanned = 0
            while (cursor.moveToNext()) {
                if (++scanned > MAX_SCAN || scanned % 128 == 0 && !authorized()) return null
                val key = decoder.read(cursor)?.key ?: continue
                if (key in keys) counts[key] = (counts[key] ?: 0) + 1
            }
            counts.takeIf { authorized() }
        }
    }

    private fun lastSendingSlots(
        context: Context, keys: List<Key>, slots: Map<Int, Long>, decoder: Headers, authorized: () -> Boolean,
    ): Map<Key, Long>? {
        if (slots.isEmpty()) return emptyMap()
        val groups = matchKeys(keys)
        val where = "${Sms.TYPE} = ? AND ${Sms.SUBSCRIPTION_ID} IN (${placeholders(slots.size)}) AND ${groups.where}"
        val args = listOf("$sent") + slots.keys.map(Int::toString) + groups.args
        return context.contentResolver.query(Sms.CONTENT_URI, headerColumns, where, args.toTypedArray(), dateOrder)
            ?.use { cursor ->
                val result = mutableMapOf<Key, Long>()
                var scanned = 0
                while (result.size < keys.size && cursor.moveToNext()) {
                    // A missing suggestion still leaves the owner's existing default SIM selection available.
                    if (++scanned > MAX_SCAN) break
                    if (scanned % 128 == 0 && !authorized()) return null
                    val row = decoder.read(cursor) ?: continue
                    val slot = slots[row.subscription] ?: continue
                    if (row.key in keys) result.putIfAbsent(row.key, slot)
                }
                result.takeIf { authorized() }
            }
    }

    private fun matchKeys(keys: List<Key>): Filter {
        val conditions = mutableListOf<String>()
        val args = mutableListOf<String>()
        val threadIds = keys.filterIsInstance<Key.Thread>().map { it.id.toString() }.distinct()
        val addresses = keys.filterIsInstance<Key.Address>().map { it.value }
        val ids = keys.filterIsInstance<Key.Single>().map { it.id.toString() }
        if (threadIds.isNotEmpty()) {
            conditions.add("${Sms.THREAD_ID} IN (${placeholders(threadIds.size)})")
            args.addAll(threadIds)
        }
        if (addresses.isNotEmpty()) {
            conditions.add("((${Sms.THREAD_ID} IS NULL OR ${Sms.THREAD_ID} <= 0) AND " +
                "${Sms.ADDRESS} IN (${placeholders(addresses.size)}))")
            args.addAll(addresses)
        }
        if (ids.isNotEmpty()) {
            conditions.add("${Sms._ID} IN (${placeholders(ids.size)})")
            args.addAll(ids)
        }
        return Filter(conditions.joinToString(" OR ", "(", ")"), args)
    }

    private fun bothTypes() = Filter("${Sms.TYPE} IN (?, ?)", listOf("$inbox", "$sent"))

    private fun usableAddress(address: String): Boolean =
        address.isNotBlank() && address.length <= MAX_ADDRESS && address.none(Char::isISOControl)

    private fun placeholders(count: Int): String = List(count) { "?" }.joinToString(",")

    private fun contactsGranted(context: Context) = DefaultSms.permitted(context, Manifest.permission.READ_CONTACTS)

    private fun replyAddress(address: String): String? = ownerSmsRecipient(address)
        ?: (peers.normalize(address) as? PeerKey.Phone)?.e164?.let(::ownerSmsRecipient)

    private fun lookupNumber(address: String): String? =
        (peers.normalize(address) as? PeerKey.Phone)?.e164 ?: ownerSmsRecipient(address)

    @SuppressLint("MissingPermission")
    private fun activeSlots(context: Context): Map<Int, Long> {
        if (!DefaultSms.permitted(context, Manifest.permission.READ_PHONE_STATE)) return emptyMap()
        return runCatching {
            context.getSystemService(SubscriptionManager::class.java)?.activeSubscriptionInfoList.orEmpty()
                .filter { it.simSlotIndex in 0..1 }.associate { it.subscriptionId to it.simSlotIndex + 1L }
        }.getOrDefault(emptyMap())
    }

    fun contactName(context: Context, address: String, authorized: () -> Boolean): String? {
        if (!authorized() || !contactsGranted(context)) return null
        val nationalOrInternational = lookupNumber(address) ?: return null
        val uri = Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(nationalOrInternational))
        return runCatching {
            context.contentResolver.query(uri, arrayOf(PhoneLookup.DISPLAY_NAME, PhoneLookup.LOOKUP_KEY),
                null, null, null)?.use { cursor ->
                var lookup: String? = null
                var name: String? = null
                var scanned = 0
                while (cursor.moveToNext()) {
                    if (++scanned > MAX_CONTACT_RESULTS) return null
                    val nextLookup = cursor.getString(1)?.takeIf { it.isNotBlank() } ?: return null
                    val nextName = cursor.getString(0)?.trim()?.takeIf { it.isNotEmpty() && it.none(Char::isISOControl) }
                        ?.take(MAX_NAME) ?: return null
                    if (lookup != null && (lookup != nextLookup || name != nextName)) return null
                    lookup = nextLookup
                    name = nextName
                }
                name.takeIf { authorized() && contactsGranted(context) }
            }
        }.getOrNull()
    }

    private fun contactSearch(context: Context, term: String): List<String> {
        val uri = Uri.withAppendedPath(Phone.CONTENT_FILTER_URI, Uri.encode(term))
        return runCatching {
            context.contentResolver.query(uri, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER), null, null, null)?.use { cursor ->
                buildSet {
                    var scanned = 0
                    while (scanned++ < MAX_CONTACT_RESULTS && cursor.moveToNext()) {
                        if (cursor.getString(0)?.contains(term, ignoreCase = true) != true) continue
                        val raw = cursor.getString(1).orEmpty()
                        val phone = lookupNumber(raw) ?: continue
                        add(raw)
                        add(raw.filterNot { it in " -()" })
                        add(phone)
                        add("00${phone.drop(1)}")
                        if (phone.startsWith("+251")) add("0${phone.drop(4)}")
                    }
                }.toList()
            }
        }.getOrNull().orEmpty()
    }
}
