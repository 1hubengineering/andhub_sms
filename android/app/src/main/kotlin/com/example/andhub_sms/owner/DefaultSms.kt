package com.example.andhub_sms.owner

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Telephony
import android.telephony.SubscriptionManager
import java.util.concurrent.Executors

internal object DefaultSms {
    private const val date = Telephony.Sms.DATE
    private const val id = Telephony.Sms._ID

    data class SavedIncomingSms(val address: String, val body: String, val ref: InboxMessageRef?)

    fun held(context: Context): Boolean = if (Build.VERSION.SDK_INT >= 29) {
        context.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_SMS) == true
    } else {
        context.packageName == Telephony.Sms.getDefaultSmsPackage(context)
    }

    @Suppress("DEPRECATION")
    fun request(context: Context): Intent? = if (Build.VERSION.SDK_INT >= 29) {
        context.getSystemService(RoleManager::class.java)?.takeIf { it.isRoleAvailable(RoleManager.ROLE_SMS) }
            ?.createRequestRoleIntent(RoleManager.ROLE_SMS)
    } else {
        Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT)
            .putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, context.packageName)
    }

    fun permitted(context: Context, permission: String): Boolean =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun subscriptions(context: Context) = if (permitted(context, Manifest.permission.READ_PHONE_STATE)) {
        runCatching {
            context.getSystemService(SubscriptionManager::class.java)?.activeSubscriptionInfoList.orEmpty()
        }.getOrDefault(emptyList())
    } else emptyList()

    internal fun subscriptionSlots(context: Context): Map<Int, Long> =
        subscriptions(context).associate { it.subscriptionId to it.simSlotIndex + 1L }

    @Suppress("DEPRECATION")
    private fun receivingSubscription(context: Context, intent: Intent): Int {
        val extra = (intent.extras?.get("subscription") as? Number)?.toLong()
            ?.takeIf { it in 0..Int.MAX_VALUE }?.toInt()
        val slot = intent.getIntExtra("slot", -1)
        val active = subscriptions(context)
        val reported = active.singleOrNull { it.subscriptionId == extra }
        if (reported != null && slot >= 0 && reported.simSlotIndex != slot) {
            return SubscriptionManager.INVALID_SUBSCRIPTION_ID
        }
        return extra ?: active.singleOrNull { it.simSlotIndex == slot }?.subscriptionId
            ?: SubscriptionManager.INVALID_SUBSCRIPTION_ID
    }

    fun accept(context: Context, intent: Intent): SavedIncomingSms? {
        if (!held(context) || !permitted(context, Manifest.permission.RECEIVE_SMS)) return null
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return null
        val first = parts.firstOrNull() ?: return null
        val address = first.originatingAddress?.takeIf(String::isNotBlank) ?: return null
        if (parts.any { it?.originatingAddress != address || it.messageBody == null }) return null
        val body = parts.joinToString("") { it.messageBody }
        val receivedAt = System.currentTimeMillis()
        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, address)
            put(Telephony.Sms.BODY, body)
            put(Telephony.Sms.DATE, receivedAt)
            put(Telephony.Sms.DATE_SENT, first.timestampMillis)
            put(Telephony.Sms.READ, 0)
            put(Telephony.Sms.SEEN, 0)
            put(Telephony.Sms.SUBSCRIPTION_ID, receivingSubscription(context, intent))
        }
        if (!held(context) || !permitted(context, Manifest.permission.RECEIVE_SMS)) return null
        val inserted = context.contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, values) ?: return null
        val ref = inserted.lastPathSegment?.toLongOrNull()?.let { InboxMessageRef(receivedAt, it) }?.takeIf { it.valid }
        return SavedIncomingSms(address, body, ref)
    }

    fun canReadInbox(context: Context) = permitted(context, Manifest.permission.READ_SMS)

    fun canWriteInbox(context: Context) = held(context) && canReadInbox(context)

    fun recordSent(context: Context, sent: SentSmsPayload, submittedAt: Long): Boolean {
        if (!canWriteInbox(context)) return false
        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, sent.recipient)
            put(Telephony.Sms.BODY, sent.body)
            put(Telephony.Sms.DATE, submittedAt)
            put(Telephony.Sms.DATE_SENT, submittedAt)
            put(Telephony.Sms.SUBSCRIPTION_ID, sent.subscription)
            put(Telephony.Sms.READ, 1)
            put(Telephony.Sms.SEEN, 1)
        }
        return runCatching {
            canWriteInbox(context) && context.contentResolver.insert(Telephony.Sms.Sent.CONTENT_URI, values) != null
        }.getOrDefault(false)
    }

    @Synchronized
    fun organize(
        context: Context,
        refs: List<OwnerSmsInboxCursor>,
        action: OwnerSmsInboxAction,
        label: String?,
        ownerAvailable: () -> Boolean,
    ): Boolean {
        val authorized = { ownerAvailable() && canReadInbox(context) }
        if (!authorized() || refs.size !in 1..INBOX_PAGE_SIZE) return false
        return try {
            InboxOrganizationStore.edit(context, refs.map { it.toRef() }.toSet(), action, label,
                { candidates -> existingRefs(context, candidates) }, authorized)
        } catch (_: Exception) {
            false
        }
    }

    fun selection(refs: List<OwnerSmsInboxCursor>): Set<InboxMessageRef>? {
        if (refs.size !in 1..INBOX_PAGE_SIZE) return null
        val selected = refs.map { it.toRef() }.toSet()
        return selected.takeIf { it.size == refs.size && it.all(InboxMessageRef::valid) }
    }

    fun selectionExists(context: Context, refs: Set<InboxMessageRef>): Boolean =
        canWriteInbox(context) && runCatching { existingRefs(context, refs) == refs }.getOrDefault(false)

    @Synchronized
    fun setRead(context: Context, refs: Set<InboxMessageRef>, read: Boolean, ownerAvailable: () -> Boolean): Boolean =
        change(context, refs, ownerAvailable) { where, args ->
            val values = ContentValues().apply {
                put(Telephony.Sms.READ, if (read) 1 else 0)
                if (read) put(Telephony.Sms.SEEN, 1)
            }
            context.contentResolver.update(Telephony.Sms.CONTENT_URI, values, where, args)
        }

    @Synchronized
    fun delete(context: Context, refs: Set<InboxMessageRef>, ownerAvailable: () -> Boolean): Boolean {
        val deleted = change(context, refs, ownerAvailable) { where, args ->
            context.contentResolver.delete(Telephony.Sms.CONTENT_URI, where, args)
        }
        if (deleted) runCatching { InboxOrganizationStore.discard(context, refs) }
        return deleted
    }

    private fun change(
        context: Context,
        refs: Set<InboxMessageRef>,
        ownerAvailable: () -> Boolean,
        write: (String, Array<String>) -> Int,
    ): Boolean {
        if (!ownerAvailable() || !selectionExists(context, refs)) return false
        val args = mutableListOf(Telephony.Sms.MESSAGE_TYPE_INBOX.toString())
        val where = "${Telephony.Sms.TYPE} = ? AND ${matchingRefs(refs, args)}"
        return try {
            ownerAvailable() && canWriteInbox(context) && write(where, args.toTypedArray()) == refs.size
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun existingRefs(context: Context, refs: Set<InboxMessageRef>): Set<InboxMessageRef>? {
        val args = mutableListOf<String>()
        val condition = matchingRefs(refs, args)
        return context.contentResolver.query(Telephony.Sms.Inbox.CONTENT_URI, arrayOf(date, id),
            condition, args.toTypedArray(), null)?.use { cursor ->
            buildSet {
                while (cursor.moveToNext()) add(InboxMessageRef(cursor.getLong(0), cursor.getLong(1)))
            }
        }
    }

    private fun matchingRefs(refs: Collection<InboxMessageRef>, args: MutableList<String>): String =
        refs.joinToString(" OR ", "(", ")") { ref ->
            args.add(ref.receivedAt.toString())
            args.add(ref.rowId.toString())
            "($date = ? AND $id = ?)"
        }

    fun inbox(context: Context, request: OwnerSmsInboxQuery, ownerAvailable: () -> Boolean): OwnerSmsInboxPage? {
        val authorized = { ownerAvailable() && canReadInbox(context) }
        if (!authorized()) return null
        if (request.search.length > 512 || request.since?.let { it < 0 } == true ||
            request.after?.toRef()?.valid == false || request.label?.let { it.length > 32 } == true
        ) return null
        val sent = request.folder == OwnerSmsInboxFolder.SENT
        val metadata = try {
            if (sent) emptyMap() else InboxOrganizationStore.snapshot(context)
        } catch (_: Exception) {
            return null
        }
        val labels = metadata.values.flatMap { it.labels }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)
        val slots = subscriptionSlots(context)
        val conditions = mutableListOf<String>()
        val args = mutableListOf<String>()
        val empty = OwnerSmsInboxPage(emptyList(), null, labels)
        if (sent && (request.label != null || request.unreadOnly)) return empty
        if (request.folder == OwnerSmsInboxFolder.INBOX && request.label == null) {
            val archived = metadata.filterValues { it.archived }.keys
            if (archived.isNotEmpty()) conditions.add("NOT ${matchingRefs(archived, args)}")
        } else if (!sent) {
            val included = metadata.filterValues { item ->
                val matchesFolder = when (request.folder) {
                    OwnerSmsInboxFolder.INBOX -> !item.archived
                    OwnerSmsInboxFolder.PINNED -> item.pinned && !item.archived
                    OwnerSmsInboxFolder.ARCHIVED -> item.archived
                    OwnerSmsInboxFolder.SENT -> false
                }
                matchesFolder && (request.label == null || request.label in item.labels)
            }.keys
            if (included.isEmpty()) return empty
            conditions.add(matchingRefs(included, args))
        }
        val order = if (request.newestFirst) "DESC" else "ASC"
        val seek = if (request.newestFirst) "<" else ">"
        request.search.trim().takeIf { it.isNotEmpty() }?.let { term ->
            conditions.add("(instr(lower(${Telephony.Sms.ADDRESS}), lower(?)) > 0 OR " +
                "instr(lower(${Telephony.Sms.BODY}), lower(?)) > 0)")
            args.addAll(listOf(term, term))
        }
        if (request.unreadOnly) conditions.add("${Telephony.Sms.READ} = 0")
        request.slot?.let { slot ->
            val subscription = slots.entries.singleOrNull { it.value == slot }?.key
                ?: return empty
            conditions.add("${Telephony.Sms.SUBSCRIPTION_ID} = ?")
            args.add(subscription.toString())
        }
        request.since?.let {
            conditions.add("$date >= ?")
            args.add(it.toString())
        }
        request.after?.let {
            conditions.add("($date $seek ? OR ($date = ? AND $id $seek ?))")
            args.addAll(listOf(it.receivedAt.toString(), it.receivedAt.toString(), it.rowId.toString()))
        }
        val columns = arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, date,
            Telephony.Sms.SUBSCRIPTION_ID, Telephony.Sms.READ, id)
        return try {
            if (!authorized()) return null
            val source = if (sent) Telephony.Sms.Sent.CONTENT_URI else Telephony.Sms.Inbox.CONTENT_URI
            context.contentResolver.query(source, columns,
                conditions.joinToString(" AND ").takeIf { it.isNotEmpty() }, args.toTypedArray(),
                "$date $order, $id $order")?.use { cursor ->
                val rows = ArrayList<OwnerIncomingSms>(INBOX_PAGE_SIZE)
                var last: OwnerSmsInboxCursor? = null
                while (rows.size < INBOX_PAGE_SIZE && cursor.moveToNext()) {
                    if (!authorized()) return null
                    val receivedAt = cursor.getLong(2)
                    val ref = InboxMessageRef(receivedAt, cursor.getLong(5))
                    val item = metadata[ref] ?: InboxOrganization()
                    last = ref.toWire()
                    rows.add(OwnerIncomingSms(cursor.getString(0).orEmpty(), cursor.getString(1).orEmpty().take(4096),
                        receivedAt, if (cursor.isNull(3)) null else slots[cursor.getInt(3)],
                        !cursor.isNull(4) && cursor.getInt(4) == 0, last, item.pinned, item.labels.sorted()))
                }
                OwnerSmsInboxPage(rows, if (cursor.moveToNext()) last else null, labels)
            }
        } catch (_: RuntimeException) {
            null
        }
    }
}

class IncomingSmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION || !DefaultSms.held(context)) return
        val delivery = goAsync()
        executor.execute {
            try {
                val saved = runCatching { DefaultSms.accept(context.applicationContext, intent) }.getOrNull()
                delivery.setResultCode(if (saved != null) Activity.RESULT_OK else Telephony.Sms.Intents.RESULT_SMS_GENERIC_ERROR)
                if (saved != null) OwnerIncomingSmsNotifications.received(context, saved)
                else OwnerIncomingSmsNotifications.generic(context, 241, "An incoming SMS could not be saved")
            } finally {
                delivery.finish()
            }
        }
    }

    private companion object {
        val executor = Executors.newSingleThreadExecutor()
    }
}

class QualificationMmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION || !DefaultSms.held(context)) return
        setResultCode(Telephony.Sms.Intents.RESULT_SMS_UNSUPPORTED)
        OwnerIncomingSmsNotifications.generic(context, 242, "MMS is unavailable in the SMS qualification build")
    }
}

