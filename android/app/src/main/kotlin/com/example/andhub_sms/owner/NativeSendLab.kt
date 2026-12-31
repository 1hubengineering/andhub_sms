package com.example.andhub_sms.owner

import android.app.Activity
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.os.SystemClock
import com.example.andhub_sms.allowedInboxClient
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.andhub.sms.core.access.AccessDecision
import org.andhub.sms.core.access.DemoClient
import org.andhub.sms.core.access.LocalCaller
import org.andhub.sms.core.access.SyntheticAccess
import org.andhub.sms.core.sms.SmsReadGrant
import org.andhub.sms.platform.AndroidClientVerifier
import org.andhub.sms.platform.AndroidSmsDispatch

internal enum class SendLabClient { EXPENSES }

internal data class SendLabResult(
    val code: String = "OK",
    val draftId: String? = null,
    val actionId: String? = null,
    val state: String? = null,
    val expiresAt: Long = 0,
)

/** Client carrier sends use the same durable ledger as the owner composer. */
internal class NativeSendLab(
    private val context: Context,
    private val access: SyntheticAccess,
    carrierEnabled: Boolean = false,
    private val composerEnabled: Boolean = false,
    private val roleHistoryEnabled: Boolean = false,
    private val androidClientSendEnabled: Boolean = false,
    internal val directClientSend: Boolean = false,
) {
    private val clientRadioEnabled = androidClientSendEnabled

    init {
        require(!clientRadioEnabled || (composerEnabled && roleHistoryEnabled))
    }

    private val store = SendLabStore(context)
    private val verifier = AndroidClientVerifier(context)
    private val mutex = Mutex()
    private val radio = if (carrierEnabled || composerEnabled) AndroidSmsDispatch(context) else null
    private val ownerActor = if (composerEnabled) COMPOSER_OWNER else CARRIER_OWNER
    private val carrierPayloads = mutableMapOf<String, CarrierPayload>()
    private val clientPayloads = mutableMapOf<String, ClientSmsPayload>()
    private val clientExpiry by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Default) }

    suspend fun retireLegacyIntegrations() = mutex.withLock {
        try {
            store.writableDatabase
            Unit
        } catch (_: SQLiteException) {
            // Opening the ledger for a later operation retries an interrupted migration.
        }
    }

    suspend fun prepare(
        client: SendLabClient, caller: LocalCaller, recipient: String?, body: String?,
        simId: String?, key: String?,
    ) = operation(client, caller) { db, authority, now ->
        if (directClientSend) return@operation denied
        val actor = authority.actor
        if (clientRadioEnabled) {
            return@operation prepareAndroid(db, client, caller, authority, recipient, body, simId, key, now)
        }
        if (recipient != RECIPIENT || body != BODY || simId !in sims || !isUuid(key)) return@operation badRequest
        val previous = db.draft("actor = ? AND prepare_key = ?", actor, requireNotNull(key))
        if (previous != null) return@operation if (previous.simId == simId) previous.result(now) else conflict
        if (db.count() >= MAX_DRAFTS) return@operation SendLabResult("BUSY")
        val id = UUID.randomUUID().toString()
        val expiry = now + DRAFT_LIFETIME
        db.insertOrThrow("drafts", null, ContentValues().apply {
            put("id", id)
            put("client", client.name)
            put("actor", actor)
            put("sim", simId)
            put("prepare_key", key)
            put("created", now)
            put("expires", expiry)
            put("state", "pending_approval")
        })
        SendLabResult(draftId = id, state = "pending_approval", expiresAt = expiry)
    }

    private suspend fun prepareAndroid(
        db: SQLiteDatabase, client: SendLabClient, caller: LocalCaller, authority: SendAuthority,
        recipient: String?, body: String?, simId: String?, key: String?, now: Long,
    ): SendLabResult {
        val number = recipient?.takeIf { it.length <= 64 }?.let(::ownerSmsRecipient) ?: return badRequest
        if (body == null || !validOwnerSmsBody(body) || simId == null || !isUuid(simId) || !isUuid(key)) return badRequest
        requireNotNull(key)
        val existing = db.draft("actor = ? AND prepare_key = ?", authority.actor, key)
        if (existing != null) {
            if (existing.simId != simId) return conflict
            if (existing.state == "cancelled") return denied
            val payload = clientPayloads[existing.id]?.takeIf { it.live(now) && existing.live(now) }?.message
                ?: return expired
            return if (payload.recipient == number && payload.body == body) existing.result(now) else conflict
        }
        if (UUID.fromString(simId) !in authority.scope.subscriptions.orEmpty()) return denied
        val route = clientRoute(simId, authority.scope) ?: return unavailable
        val port = radio ?: return unavailable
        if (!port.fitsSingleSegment(route, body)) return badRequest
        if (db.count() >= MAX_DRAFTS || clientPayloads.values.count { it.caller.principal == caller.principal } >= MAX_CLIENT_DRAFTS) {
            return SendLabResult("BUSY")
        }
        val id = UUID.randomUUID().toString()
        val expiry = now + DRAFT_LIFETIME
        db.insertOrThrow("drafts", null, ContentValues().apply {
            put("id", id)
            put("client", client.name)
            put("actor", authority.actor)
            put("sim", simId)
            put("prepare_key", key)
            put("created", now)
            put("expires", expiry)
            put("state", "pending_approval")
        })
        clientPayloads[id] = ClientSmsPayload(caller, CarrierPayload(route, number, body, now, expiry, true),
            SystemClock.elapsedRealtime() + DRAFT_LIFETIME)
        clientExpiry.launch {
            delay(DRAFT_LIFETIME)
            mutex.withLock { clientPayloads.remove(id) }
        }
        return SendLabResult(draftId = id, state = "pending_approval", expiresAt = expiry)
    }

    suspend fun send(client: SendLabClient, caller: LocalCaller, draftId: String?, key: String?) =
        operation(client, caller) { db, authority, now ->
            if (directClientSend) return@operation denied
            val actor = authority.actor
            if (!isUuid(draftId) || !isUuid(key)) return@operation badRequest
            val draft = db.draft("actor = ? AND id = ?", actor, requireNotNull(draftId))
                ?: return@operation notFound
            val claimed = db.draft("actor = ? AND send_key = ?", actor, requireNotNull(key))
            if (claimed != null) return@operation if (claimed.id == draft.id) result(db, claimed, now) else conflict
            if (draft.actionId != null) return@operation conflict
            if (!draft.live(now) || (draft.state == "approved" && now >= draft.approvedUntil)) {
                return@operation expired
            }
            if (draft.state == "cancelled") return@operation denied
            val clientPayload = if (clientRadioEnabled) {
                clientPayloads[draft.id]?.takeIf { it.caller == caller && it.live(now) }
                    ?: return@operation expired
            } else null
            if (draft.state == "pending_approval") return@operation SendLabResult("ACTION_APPROVAL_REQUIRED", draft.id)
            if (draft.state != "approved") return@operation denied
            val action = UUID.randomUUID().toString()
            if (clientPayload != null) {
                return@operation dispatchAndroid(db, client, caller, authority, draft, requireNotNull(key), action, clientPayload, now)
            }
            // Commit the unique claim before dispatch. Reopening a claimed action never dispatches again.
            db.claim(draft.id, action, requireNotNull(key))
            db.transaction {
                // The fixture dispatch side effect and its callback are durable and observable.
                db.insertOrThrow("deliveries", null, ContentValues().apply {
                    put("action", action)
                    put("sim", draft.simId)
                })
                db.updateDraft(draft.id) { put("state", "submitted") }
            }
            SendLabResult(draftId = draft.id, actionId = action, state = "submitted", expiresAt = draft.expires)
        }

    suspend fun status(client: SendLabClient, caller: LocalCaller, actionId: String?) =
        operation(client, caller) { db, authority, now ->
            if (!isUuid(actionId)) return@operation badRequest
            db.draft("actor = ? AND action = ?", authority.actor, requireNotNull(actionId))?.let { result(db, it, now) } ?: notFound
        }

    suspend fun sendDirect(client: SendLabClient, caller: LocalCaller, recipient: String?, body: String?,
        simId: String?, key: String?): SendLabResult =
        operation(client, caller) { db, authority, now ->
            if (!directClientSend) return@operation denied
            val number = recipient?.takeIf { it.length <= 64 }?.let(::ownerSmsRecipient) ?: return@operation badRequest
            if (body == null || !validOwnerSmsBody(body) || simId == null || !isUuid(simId) || key == null || !isUuid(key)) {
                return@operation badRequest
            }
            if (!authority.allows(client, number) || UUID.fromString(simId) !in authority.scope.subscriptions.orEmpty()) {
                return@operation denied
            }
            val fingerprint = OwnerSmsProtection.digest("request", authority.actor, number, simId, body)
            db.draft("actor = ? AND prepare_key = ?", authority.actor, key)?.let { previous ->
                return@operation if (previous.fingerprint == fingerprint) result(db, previous, now) else conflict
            }
            val route = clientRoute(simId, authority.scope) ?: return@operation SendLabResult("SIM_UNAVAILABLE")
            if (radio?.fitsSingleSegment(route, body) != true) return@operation badRequest
            if (db.count() >= MAX_DRAFTS) return@operation SendLabResult("BUSY")
            val id = UUID.randomUUID().toString()
            val expiry = now + DRAFT_LIFETIME
            // An interrupted admission is terminal. Only the durable claim can reach Android.
            db.insertOrThrow("drafts", null, ContentValues().apply {
                put("id", id)
                put("client", client.name)
                put("actor", authority.actor)
                put("sim", simId)
                put("prepare_key", key)
                put("created", now)
                put("expires", expiry)
                put("approved_until", expiry)
                put("state", "failed")
                put("fingerprint", fingerprint)
            })
            val draft = checkNotNull(db.draft("id = ?", id))
            val payload = ClientSmsPayload(caller, CarrierPayload(route, number, body, now, expiry, true),
                SystemClock.elapsedRealtime() + DRAFT_LIFETIME)
            dispatchAndroid(db, client, caller, authority, draft, key, UUID.randomUUID().toString(), payload, now)
        }

    private suspend fun dispatchAndroid(
        db: SQLiteDatabase, client: SendLabClient, caller: LocalCaller, authority: SendAuthority, draft: StoredDraft,
        key: String, action: String, clientPayload: ClientSmsPayload, now: Long,
    ): SendLabResult {
        val port = radio ?: return unavailable
        val payload = clientPayload.message
        if (clientRoute(draft.simId, authority.scope) != payload.route || !port.fitsSingleSegment(payload.route, payload.body)) {
            return unavailable
        }
        val callback = claimCarrier(db, draft, action, key, now, payload, saveHistory = true)
        clientPayloads.remove(draft.id)
        val authorized = try {
            val current = liveAuthority(db, client, caller)
            current != null && current.actor == draft.actor &&
                (!directClientSend || current.allows(client, payload.recipient)) &&
                clientRoute(draft.simId, current.scope) == payload.route && sameInstallation(client, caller)
        } catch (cancelled: CancellationException) {
            // Android has not been invoked. Preserve Binder cancellation if updating the ledger also fails.
            runCatching { recordImmediateFailure(db, draft.id, callback, AndroidSmsDispatch.Attempt.NOT_INVOKED) }
            throw cancelled
        } catch (_: IOException) {
            false
        } catch (_: SecurityException) {
            false
        } catch (_: SQLiteException) {
            false
        }
        val callerContext = currentCoroutineContext()
        val submittedAt = System.currentTimeMillis()
        val attempt = if (authorized && callerContext.isActive && canSendSystemDraft() && draft.live(submittedAt) &&
            clientPayload.live(submittedAt) && submittedAt < draft.approvedUntil) {
            port.submit(payload.route, payload.recipient, payload.body, callback)
        } else AndroidSmsDispatch.Attempt.NOT_INVOKED
        if (attempt != AndroidSmsDispatch.Attempt.INVOKED) recordImmediateFailure(db, draft.id, callback, attempt)
        return SendLabResult(draftId = draft.id, actionId = action, state = when (attempt) {
            AndroidSmsDispatch.Attempt.INVOKED -> "dispatching"
            AndroidSmsDispatch.Attempt.NOT_INVOKED -> "failed"
            AndroidSmsDispatch.Attempt.UNKNOWN -> "outcome_unknown"
        }, expiresAt = draft.expires)
    }

    private suspend fun clientRoute(simId: String, scope: SmsReadGrant): AndroidSmsDispatch.Route? {
        val id = UUID.fromString(simId)
        if (id !in scope.subscriptions.orEmpty()) return null
        val slot = (1..2).singleOrNull { access.simId(it) == id } ?: return null
        return radio?.resolve(slot)?.takeIf { access.simId(slot) == id }
    }

    private fun result(db: SQLiteDatabase, draft: StoredDraft, now: Long): SendLabResult {
        val previous = draft.result(now)
        if (!clientRadioEnabled || draft.state != "dispatching" || draft.actionId == null) return previous
        val claimedAt = db.query("carrier_claims", arrayOf("claimed"), "action = ? AND result IS NULL",
            arrayOf(draft.actionId), null, null, null).use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else null
        }
        return if (claimedAt != null && now in claimedAt until (claimedAt + CALLBACK_WAIT)) {
            previous.copy(state = "dispatching")
        } else previous
    }

    suspend fun snapshot(): SendLabSnapshot = mutex.withLock {
        val db = store.readableDatabase
        val now = System.currentTimeMillis()
        clientPayloads.entries.removeAll { !it.value.live(now) }
        val storedPending = if (clientRadioEnabled) clientPayloads.keys.mapNotNull { db.draft("id = ?", it) }
        else db.query("drafts", null, "state = ? AND expires > ? AND created <= ?",
            arrayOf("pending_approval", now.toString(), now.toString()), null, null, "created", "20").use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.readDraft()) }
        }
        val pending = buildList {
            for (draft in storedPending) {
                if (clientRadioEnabled) {
                    if (draft.state != "pending_approval" || !draft.live(now)) continue
                    val payload = clientPayloads[draft.id] ?: continue
                    if (validReview(db, draft, payload) == null) continue
                    add(SendLabDraft(draft.id, draft.client, payload.message.recipient,
                        payload.message.body, "SIM ${payload.message.route.slot}"))
                    continue
                }
                val payload = carrierPayloads[draft.id]
                if (draft.actor != CARRIER_OWNER || payload != null) {
                    add(SendLabDraft(draft.id, draft.client, payload?.recipient ?: RECIPIENT, payload?.body ?: BODY,
                        if (draft.simId == sims.first()) "SIM 1" else "SIM 2"))
                }
            }
        }
        val allowed = buildList {
            for (client in SendLabClient.entries) {
                val grant = db.grant(client) ?: continue
                if (directClientSend && grant.recipients.isEmpty()) continue
                if (!clientRadioEnabled || pairedCaller(client)?.let(::grantBinding) == grant.binding) add(client.name)
            }
        }
        val sent = if (clientRadioEnabled) db.rawQuery(
            "SELECT COUNT(*) FROM drafts WHERE client = ? AND actor LIKE ? AND state = 'submitted'",
            arrayOf(SendLabClient.EXPENSES.name, "$ANDROID_ACTOR%"),
        ).use {
            check(it.moveToFirst())
            it.getLong(0)
        } else db.rawQuery(
            "SELECT COUNT(*) FROM deliveries WHERE action IN (SELECT action FROM drafts WHERE client = ?)",
            arrayOf(SendLabClient.EXPENSES.name),
        ).use {
            check(it.moveToFirst())
            it.getLong(0)
        }
        val carrierActions = if (radio == null) emptyList() else ownerActions(db, now)
        SendLabSnapshot(allowed, pending, sent, radio != null, radio?.permitted() == true, carrierActions,
            androidClientSendEnabled.takeIf { it }, directSending = directClientSend.takeIf { it })
    }

    private fun ownerActions(db: SQLiteDatabase, now: Long): List<CarrierLabAction> = db.rawQuery("""
            SELECT d.id, d.sim, d.state, c.claimed, c.result, d.approved_until, c.history
            FROM drafts d LEFT JOIN carrier_claims c ON d.action = c.action
            WHERE d.actor = ? AND (d.state = 'approved' OR d.action IS NOT NULL)
            ORDER BY d.created DESC LIMIT 10
        """.trimIndent(), arrayOf(ownerActor)).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0)
                    val state = when (val recorded = cursor.getString(2)) {
                        "approved" -> if (carrierPayloads[id] != null &&
                            now >= carrierPayloads.getValue(id).created && now < cursor.getLong(5)
                        ) recorded else "expired"
                        "dispatching" -> if (now - cursor.getLong(3) >= CALLBACK_WAIT) "outcome_unknown" else recorded
                        else -> recorded
                    }
                    val history = cursor.getInt(6)
                    add(CarrierLabAction(id, if (cursor.getString(1) == sims.first()) "SIM 1" else "SIM 2",
                        state, if (cursor.isNull(4)) null else cursor.getLong(4),
                        if (state == "submitted" && history != HISTORY_ANDROID_MANAGED) history == HISTORY_SAVED else null))
                }
            }
        }
    suspend fun composerSnapshot(ownerAvailable: () -> Boolean): SmsComposerSnapshot? = mutex.withLock {
        if (!composerEnabled || !ownerAvailable()) return@withLock null
        val port = requireNotNull(radio)
        val routes = (1..2).mapNotNull(port::resolve)
        val now = System.currentTimeMillis()
        val db = store.readableDatabase
        val pending = carrierPayloads.entries.singleOrNull { (_, payload) -> now in payload.created until payload.expires }
            ?.let { (id, payload) ->
                SendLabDraft(id, "OWNER", payload.recipient, payload.body, "SIM ${payload.route.slot}")
            }
        if (!ownerAvailable()) return@withLock null
        SmsComposerSnapshot(port.permitted(), routes.map { it.slot.toLong() },
            port.suggestedSlot(routes)?.toLong(), pending, ownerActions(db, now))
    }

    suspend fun prepareCarrier(recipient: String, slot: Int, ownerAvailable: () -> Boolean): Boolean = mutex.withLock {
        if (composerEnabled || !ownerMobile.matches(recipient)) return@withLock false
        prepareOwnerDraft(recipient, slot, null, ownerAvailable) == null
    }

    suspend fun prepareComposer(recipient: String, body: String, slot: Int, requiresDefaultRole: Boolean,
        ownerAvailable: () -> Boolean): String? =
        mutex.withLock {
            if (!composerEnabled || !ownerAvailable()) return@withLock "SMS sending is unavailable."
            if (requiresDefaultRole && !canSendSystemDraft()) return@withLock "Make AndHub the default SMS app to send this draft."
            val number = ownerSmsRecipient(recipient) ?: return@withLock "Enter an Ethiopian mobile number."
            if (!validOwnerSmsBody(body)) return@withLock "Enter a message that fits in one SMS."
            prepareOwnerDraft(number, slot, body, ownerAvailable, requiresDefaultRole)
        }

    private fun canSendSystemDraft() = roleHistoryEnabled && DefaultSms.held(context)

    private fun prepareOwnerDraft(recipient: String, slot: Int, message: String?, ownerAvailable: () -> Boolean,
        requiresDefaultRole: Boolean = false): String? {
        if (!ownerAvailable()) return "Unlock AndHub to review the SMS."
        val port = radio ?: return "SMS sending is unavailable."
        val route = port.resolve(slot) ?: return "That SIM is unavailable. Refresh and select an active SIM."
        val db = store.writableDatabase
        val now = System.currentTimeMillis()
        val sim = sims[slot - 1]
        carrierPayloads.entries.removeAll { it.value.expires <= now }
        if (composerEnabled) {
            if (clientRadioEnabled) purgeClientClaims(db, now)
            db.transaction {
                db.delete("carrier_claims", "action IN (SELECT action FROM drafts WHERE actor = ? AND expires < ?)",
                    arrayOf(ownerActor, (now - RETENTION).toString()))
                db.delete("drafts", "actor = ? AND expires < ?", arrayOf(ownerActor, (now - RETENTION).toString()))
            }
            if (carrierPayloads.isNotEmpty()) return "Finish or cancel the current review first."
        } else if (db.draft("actor = ? AND sim = ? AND action IS NOT NULL", ownerActor, sim) != null ||
            carrierPayloads.values.any { it.route.slot == slot }) return "A fixture already exists for that SIM."
        if (db.count() >= MAX_DRAFTS) return "The recent SMS limit has been reached."
        val id = UUID.randomUUID().toString()
        val body = message ?: "AndHub carrier fixture SIM $slot ${id.substring(0, 8).uppercase(java.util.Locale.ROOT)}"
        val expiry = now + DRAFT_LIFETIME
        if (message != null && !port.fitsSingleSegment(route, body)) return "Use one SMS segment and an active SIM."
        if (!ownerAvailable()) return "Unlock AndHub to review the SMS."
        db.insertOrThrow("drafts", null, ContentValues().apply {
            put("id", id)
            put("client", if (composerEnabled) "OWNER" else "CARRIER")
            put("actor", ownerActor)
            put("sim", sim)
            put("prepare_key", id)
            put("created", now)
            put("expires", expiry)
            put("state", "pending_approval")
        })
        carrierPayloads[id] = CarrierPayload(route, recipient, body, now, expiry, requiresDefaultRole)
        return null
    }

    suspend fun dispatchCarrier(id: String, ownerAvailable: () -> Boolean): Boolean = mutex.withLock {
        !composerEnabled && dispatchOwner(id, ownerAvailable)
    }

    suspend fun sendComposerNow(recipient: String, body: String, slot: Int, ownerAvailable: () -> Boolean): OwnerSmsSubmission =
        mutex.withLock {
            if (!composerEnabled || !roleHistoryEnabled || !ownerAvailable()) {
                return@withLock OwnerSmsSubmission(null, "SMS sending is unavailable.")
            }
            val number = ownerSmsRecipient(recipient) ?: return@withLock OwnerSmsSubmission(null, "Enter an Ethiopian mobile number.")
            if (!validOwnerSmsBody(body)) return@withLock OwnerSmsSubmission(null, "Enter a message that fits in one SMS.")
            val error = prepareOwnerDraft(number, slot, body, ownerAvailable)
            if (error != null) return@withLock OwnerSmsSubmission(null, error)
            val id = carrierPayloads.keys.single()
            if (dispatchOwner(id, ownerAvailable)) return@withLock OwnerSmsSubmission(id, null)
            carrierPayloads.remove(id)
            store.writableDatabase.updateDraft(id) { put("state", "cancelled") }
            OwnerSmsSubmission(null, "Send was blocked. Check the selected SIM and try again.")
        }

    suspend fun confirmComposer(id: String, ownerAvailable: () -> Boolean): Boolean = mutex.withLock {
        composerEnabled && dispatchOwner(id, ownerAvailable)
    }

    suspend fun cancelComposer(id: String, ownerAvailable: () -> Boolean): Boolean = mutex.withLock {
        if (!composerEnabled || !ownerAvailable() || !carrierPayloads.containsKey(id)) return@withLock false
        val db = store.writableDatabase
        val cancelled = db.update("drafts", ContentValues().apply { put("state", "cancelled") },
            "id = ? AND actor = ? AND state = 'pending_approval' AND action IS NULL", arrayOf(id, ownerActor)) == 1
        if (cancelled) carrierPayloads.remove(id)
        cancelled
    }

    private fun dispatchOwner(id: String, ownerAvailable: () -> Boolean): Boolean {
        val port = radio ?: return false
        if (!ownerAvailable()) return false
        val db = store.writableDatabase
        val draft = db.draft("id = ? AND actor = ?", id, ownerActor) ?: return false
        val payload = carrierPayloads[id] ?: return false
        if (payload.requiresDefaultRole && !canSendSystemDraft()) return false
        val now = System.currentTimeMillis()
        val reviewValid = if (composerEnabled) draft.state == "pending_approval"
            else draft.state == "approved" && now < draft.approvedUntil &&
                db.draft("actor = ? AND sim = ? AND action IS NOT NULL", ownerActor, draft.simId) == null
        if (!reviewValid || !draft.live(now) || draft.actionId != null || !port.fitsSingleSegment(payload.route, payload.body) ||
            !ownerAvailable()) return false
        val action = UUID.randomUUID().toString()
        // SmsManager writes secondary-app sends to the provider. AndHub writes only while it holds the role.
        val saveHistory = roleHistoryEnabled && DefaultSms.held(context)
        val callback = claimCarrier(db, draft, action, action, now, payload, saveHistory, reviewedByComposer = composerEnabled)
        carrierPayloads.remove(id)
        val sameRole = !roleHistoryEnabled || DefaultSms.held(context) == saveHistory
        val attempt = if (ownerAvailable() && sameRole && (!payload.requiresDefaultRole || canSendSystemDraft()))
            port.submit(payload.route, payload.recipient, payload.body, callback)
            else AndroidSmsDispatch.Attempt.NOT_INVOKED
        if (attempt != AndroidSmsDispatch.Attempt.INVOKED) recordImmediateFailure(db, id, callback, attempt)
        return true
    }

    private fun claimCarrier(
        db: SQLiteDatabase, draft: StoredDraft, action: String, key: String, now: Long,
        payload: CarrierPayload, saveHistory: Boolean, reviewedByComposer: Boolean = false,
    ): PendingIntent {
        val result = Intent(context, CarrierLabResultReceiver::class.java)
            .setAction(CARRIER_SENT_ACTION).setData(Uri.parse("andhub-callback://carrier/$action"))
        if (saveHistory) SentSmsPayload(payload.recipient, payload.body, payload.route.subscription).attach(result)
        val callback = PendingIntent.getBroadcast(context, 0, result,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
        try {
            db.transaction {
                db.updateDraft(draft.id) {
                    put("send_key", key)
                    put("action", action)
                    put("state", "dispatching")
                    if (reviewedByComposer) put("approved_until", now)
                }
                db.insertOrThrow("carrier_claims", null, ContentValues().apply {
                    put("action", action)
                    put("claimed", now)
                    put("history", if (saveHistory) HISTORY_EXPECTED else HISTORY_ANDROID_MANAGED)
                })
            }
        } catch (failure: RuntimeException) {
            callback.cancel()
            throw failure
        }
        return callback
    }

    private fun recordImmediateFailure(db: SQLiteDatabase, id: String, callback: PendingIntent, attempt: AndroidSmsDispatch.Attempt) {
        callback.cancel()
        db.updateDraft(id) {
            put("state", if (attempt == AndroidSmsDispatch.Attempt.NOT_INVOKED) "failed" else "outcome_unknown")
        }
    }

    suspend fun recordCarrierResult(action: String, result: Int, sent: SentSmsPayload?): Unit = mutex.withLock {
        if (radio == null || !isUuid(action)) return@withLock
        val db = store.writableDatabase
        val draft = db.draft("action = ?", action) ?: return@withLock
        // A carrier callback already bound to a durable claim can complete after an upgrade.
        if (draft.actor != ownerActor && !(roleHistoryEnabled &&
                (draft.actor.startsWith(ANDROID_ACTOR) || draft.actor.startsWith(RETIRED_MCP_ACTOR)))) {
            return@withLock
        }
        if (draft.state !in setOf("dispatching", "outcome_unknown")) return@withLock
        var captured = false
        db.transaction {
            captured = db.update("carrier_claims", ContentValues().apply { put("result", result) },
                "action = ? AND result IS NULL", arrayOf(action)) == 1
            if (captured) db.updateDraft(draft.id) {
                put("state", if (result == Activity.RESULT_OK) "submitted" else "outcome_unknown")
            }
        }
        if (!captured || result != Activity.RESULT_OK || !roleHistoryEnabled || sent == null) return@withLock
        val claimedAt = db.query("carrier_claims", arrayOf("claimed"), "action = ? AND history = ?",
            arrayOf(action, HISTORY_EXPECTED.toString()), null, null, null).use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else null
        } ?: return@withLock
        // The callback is durably consumed before the provider write. Do not replay an ambiguous insert.
        if (DefaultSms.recordSent(context, sent, claimedAt)) db.update("carrier_claims",
            ContentValues().apply { put("history", HISTORY_SAVED) }, "action = ?", arrayOf(action))
    }

    suspend fun setAllowed(client: SendLabClient, allow: Boolean, ownerAvailable: () -> Boolean) = mutex.withLock {
        if (!ownerAvailable()) return@withLock
        if (directClientSend && allow) return@withLock
        val db = store.writableDatabase
        val previous = db.grant(client)
        if ((!clientRadioEnabled && (previous != null) == allow) || (!allow && previous == null)) return@withLock
        val binding = if (allow) {
            val caller = pairedCaller(client) ?: return@withLock
            if (access.decide(caller, null) !is AccessDecision.Allow) return@withLock
            grantBinding(caller)
        } else ""
        if (allow && (clientRadioEnabled && !canSendSystemDraft() || previous?.binding == binding)) return@withLock
        if (!ownerAvailable()) return@withLock
        db.transaction {
            if (previous != null) {
                db.delete("grants", "client = ?", arrayOf(client.name))
                db.update("drafts", ContentValues().apply { put("state", "cancelled") },
                    "client = ? AND action IS NULL", arrayOf(client.name))
            }
            if (allow) db.insertOrThrow("grants", null, ContentValues().apply {
                put("client", client.name)
                put("epoch", UUID.randomUUID().toString())
                put("binding", binding)
            })
        }
        if (previous != null && clientRadioEnabled) {
            clientPayloads.entries.removeAll { it.value.caller.identity.packageName == client.androidPackage() }
        }
    }

    suspend fun allowDirect(client: SendLabClient, recipients: List<String>, slots: List<Long>,
        ownerAvailable: () -> Boolean): Boolean = mutex.withLock {
        if (!directClientSend || !canSendSystemDraft() || !ownerAvailable() ||
            recipients.size !in 1..20 || slots.size !in 1..2 || slots.any { it !in 1L..2L }) return@withLock false
        val numberHashes = recipients.map {
            val number = it.takeIf { it.length <= 64 }?.let(::ownerSmsRecipient) ?: return@withLock false
            OwnerSmsProtection.digest("recipient", client.name, number)
        }.toSet()
        val caller = pairedCaller(client) ?: return@withLock false
        if (access.decide(caller, null) !is AccessDecision.Allow) return@withLock false
        val simIds = slots.distinct().map { value ->
            val slot = value.toInt()
            val sim = access.simId(slot) ?: return@withLock false
            if (radio?.resolve(slot) == null || access.simId(slot) != sim) return@withLock false
            sim
        }
        if (!ownerAvailable()) return@withLock false
        store.writableDatabase.insertWithOnConflict("grants", null, ContentValues().apply {
            put("client", client.name)
            put("epoch", UUID.randomUUID().toString())
            put("binding", grantBinding(caller))
            put("recipients", numberHashes.joinToString(","))
            put("direct_sims", simIds.joinToString(","))
        }, SQLiteDatabase.CONFLICT_REPLACE) != -1L
    }

    suspend fun review(id: String, approve: Boolean, ownerAvailable: () -> Boolean): Boolean = mutex.withLock {
        if (!ownerAvailable()) return@withLock false
        val db = store.writableDatabase
        val draft = db.draft("id = ?", id) ?: return@withLock false
        val now = System.currentTimeMillis()
        if (draft.state != "pending_approval" || !draft.live(now) ||
            (draft.actor == CARRIER_OWNER && carrierPayloads[id] == null)) return@withLock false
        if (clientRadioEnabled) {
            val payload = clientPayloads[id]?.takeIf { it.live(now) } ?: return@withLock false
            if (approve && validReview(db, draft, payload) == null) return@withLock false
        }
        val reviewedAt = System.currentTimeMillis()
        if (!ownerAvailable() || !draft.live(reviewedAt)) return@withLock false
        db.updateDraft(id) {
            put("state", if (approve) "approved" else "cancelled")
            put("approved_until", minOf(reviewedAt + APPROVAL_LIFETIME, draft.expires))
        }
        if (!approve) {
            carrierPayloads.remove(id)
            clientPayloads.remove(id)
        }
        true
    }

    private suspend fun validReview(db: SQLiteDatabase, draft: StoredDraft, payload: ClientSmsPayload): SendAuthority? {
        val client = SendLabClient.entries.firstOrNull { it.name == draft.client } ?: return null
        val authority = liveAuthority(db, client, payload.caller)?.takeIf { it.actor == draft.actor } ?: return null
        return authority.takeIf { clientRoute(draft.simId, it.scope) == payload.message.route }
    }

    private suspend fun pairedCaller(client: SendLabClient): LocalCaller? {
        val installation = verifier.inspect(client.androidPackage())
            ?.takeIf { !androidClientSendEnabled || it.allowedInboxClient() } ?: return null
        return access.androidCaller(installation)
    }

    private fun sameInstallation(client: SendLabClient, caller: LocalCaller): Boolean {
        val current = verifier.inspect(client.androidPackage())?.takeIf { it.allowedInboxClient() } ?: return false
        return current == caller.installation
    }

    private fun grantBinding(caller: LocalCaller) =
        if (androidClientSendEnabled) "${caller.androidBinding()}:${caller.generation}" else caller.androidBinding()

    private suspend fun liveAuthority(
        db: SQLiteDatabase, client: SendLabClient, caller: LocalCaller,
    ): SendAuthority? {
        if (clientRadioEnabled && (!canSendSystemDraft() || pairedCaller(client) != caller)) return null
        val grant = db.grant(client) ?: return null
        if (grant.binding != grantBinding(caller)) return null
        val scope = (access.decide(caller, null) as? AccessDecision.Allow)?.grant ?: return null
        val actor = if (directClientSend) "direct:${client.name}:${caller.principal}:${caller.generation}"
            else "${client.name}:${caller.principal}:${caller.generation}:${scope.revision}:${grant.epoch}"
        val prefix = if (!clientRadioEnabled) "" else ANDROID_ACTOR
        if (directClientSend && (grant.recipients.isEmpty() || grant.sims.isEmpty())) return null
        return SendAuthority(prefix + actor,
            if (directClientSend) scope.copy(subscriptions = grant.sims) else scope, grant.recipients)
    }

    suspend fun directSlots(client: SendLabClient, caller: LocalCaller): Map<Int, String>? {
        if (!directClientSend) return null
        var slots = emptyMap<Int, String>()
        val response = operation(client, caller) { _, authority, _ ->
            slots = (1..2).mapNotNull { slot ->
                access.simId(slot)?.takeIf { it in authority.scope.subscriptions.orEmpty() }?.let { slot to it.toString() }
            }.toMap()
            SendLabResult()
        }
        return slots.takeIf { response.code == "OK" }
    }

    private suspend fun operation(
        client: SendLabClient, caller: LocalCaller,
        perform: suspend (SQLiteDatabase, SendAuthority, Long) -> SendLabResult,
    ): SendLabResult = mutex.withLock {
        try {
            val db = store.writableDatabase
            val authority = liveAuthority(db, client, caller) ?: return@withLock denied
            val now = System.currentTimeMillis()
            if (clientRadioEnabled) {
                clientPayloads.entries.removeAll { !it.value.live(now) }
                purgeClientClaims(db, now)
            } else {
                db.transaction {
                    db.delete("deliveries", "action IN (SELECT action FROM drafts WHERE client NOT IN ($RETIRED_CLIENT_NAMES) AND expires < ?)",
                        arrayOf((now - RETENTION).toString()))
                    db.delete("drafts", "client NOT IN ($RETIRED_CLIENT_NAMES) AND expires < ? AND (actor != ? OR action IS NULL)",
                        arrayOf((now - RETENTION).toString(), CARRIER_OWNER))
                }
            }
            perform(db, authority, now)
        } catch (_: SQLiteException) {
            unavailable
        } catch (_: IOException) {
            unavailable
        } catch (_: SecurityException) {
            unavailable
        } catch (_: java.security.GeneralSecurityException) {
            unavailable
        }
    }

    private fun purgeClientClaims(db: SQLiteDatabase, now: Long) {
        val selection = "client = ? AND actor LIKE ? AND expires < ?"
        val args = arrayOf(SendLabClient.EXPENSES.name, "$ANDROID_ACTOR%", (now - RETENTION).toString())
        db.transaction {
            db.delete("carrier_claims", "action IN (SELECT action FROM drafts WHERE $selection)", args)
            db.delete("drafts", selection, args)
        }
    }

    companion object {
        const val RECIPIENT = "+14155550123"
        const val BODY = "AndHub synthetic SMS fixture"
        val sims = listOf("8c21d625-0dda-414c-aa36-65e9be0fc151", "8c21d625-0dda-414c-aa36-65e9be0fc152")
        private val notFound = SendLabResult("NOT_FOUND")
        private val denied = SendLabResult("ACCESS_DENIED")
        private val conflict = SendLabResult("IDEMPOTENCY_CONFLICT")
        private val badRequest = SendLabResult("BAD_REQUEST")
        private val unavailable = SendLabResult("SERVICE_UNAVAILABLE")
        private val expired = SendLabResult("ACTION_EXPIRED")
        private const val DRAFT_LIFETIME = 15 * 60_000L
        private const val APPROVAL_LIFETIME = 5 * 60_000L
        private const val RETENTION = 24 * 60 * 60_000L
        private const val MAX_DRAFTS = 128
        private const val MAX_CLIENT_DRAFTS = 4
        private const val ANDROID_ACTOR = "android:"
        private const val RETIRED_MCP_ACTOR = "mcp-radio:"
        private const val CARRIER_OWNER = "owner-carrier"
        private const val COMPOSER_OWNER = "owner-composer"
        private const val CALLBACK_WAIT = 60_000L
        private const val HISTORY_ANDROID_MANAGED = 0
        private const val HISTORY_EXPECTED = 1
        private const val HISTORY_SAVED = 2
        private fun isUuid(value: String?): Boolean = value?.length == 36 &&
            runCatching { UUID.fromString(value).toString() == value }.getOrDefault(false)
    }
}

internal const val CARRIER_SENT_ACTION = "com.example.andhub_sms.CARRIER_FIXTURE_SENT"

private val ownerMobile = Regex("\\+251[79][0-9]{8}")

internal fun ownerSmsRecipient(recipient: String): String? {
    val number = recipient.trim().replace(" ", "").replace("-", "")
        .let { if (it.startsWith("0")) "+251${it.drop(1)}" else it }
    return number.takeIf(ownerMobile::matches)
}

internal fun validOwnerSmsBody(body: String): Boolean = body.isNotBlank() && body.length <= 160 &&
    body.none { Character.isISOControl(it) && it != '\n' || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }

private class CarrierPayload(
    val route: AndroidSmsDispatch.Route, val recipient: String, val body: String, val created: Long, val expires: Long,
    val requiresDefaultRole: Boolean,
)

private class ClientSmsPayload(
    val caller: LocalCaller,
    val message: CarrierPayload,
    private val elapsedExpiry: Long,
) {
    fun live(now: Long) = now in message.created until message.expires && SystemClock.elapsedRealtime() < elapsedExpiry
}

private data class SendAuthority(val actor: String, val scope: SmsReadGrant, val recipients: Set<String>) {
    fun allows(client: SendLabClient, number: String) =
        OwnerSmsProtection.digest("recipient", client.name, number) in recipients
}

private fun SendLabClient.androidPackage(): String = when (this) {
    SendLabClient.EXPENSES -> DemoClient.EXPENSES.androidPackage
}

private const val RETIRED_CLIENT_NAMES = "'RECONCILIATION','MCP'"

private class SendLabStore(context: Context) : SQLiteOpenHelper(
    context, java.io.File(context.noBackupFilesDir, "sms-send-lab.db").absolutePath, null, 4,
) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE grants (client TEXT PRIMARY KEY NOT NULL, epoch TEXT NOT NULL, binding TEXT NOT NULL)")
        db.execSQL("""
            CREATE TABLE drafts (
                id TEXT PRIMARY KEY NOT NULL, client TEXT NOT NULL, actor TEXT NOT NULL,
                sim TEXT NOT NULL, prepare_key TEXT NOT NULL, send_key TEXT, action TEXT UNIQUE,
                created INTEGER NOT NULL, expires INTEGER NOT NULL, approved_until INTEGER NOT NULL DEFAULT 0,
                state TEXT NOT NULL, UNIQUE(actor, prepare_key), UNIQUE(actor, send_key)
            )
        """.trimIndent())
        db.execSQL("CREATE TABLE deliveries (action TEXT PRIMARY KEY NOT NULL, sim TEXT NOT NULL)")
        createCarrierClaims(db)
        addDirectColumns(db)
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        if (db.isReadOnly) return
        db.transaction {
            db.execSQL("UPDATE drafts SET state = 'outcome_unknown' WHERE state = 'dispatching'")
            db.delete("grants", "client IN ($RETIRED_CLIENT_NAMES)", null)
            db.delete("drafts", "client IN ($RETIRED_CLIENT_NAMES) AND action IS NULL", null)
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        check(newVersion == 4 && oldVersion in 1..3)
        if (oldVersion == 1) createCarrierClaims(db)
        if (oldVersion == 2) db.execSQL("ALTER TABLE carrier_claims ADD COLUMN history INTEGER NOT NULL DEFAULT 0")
        addDirectColumns(db)
        db.execSQL("UPDATE drafts SET state = 'cancelled' WHERE action IS NULL AND client = 'EXPENSES'")
    }

    private fun addDirectColumns(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE grants ADD COLUMN recipients TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE grants ADD COLUMN direct_sims TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE drafts ADD COLUMN fingerprint TEXT")
    }

    private fun createCarrierClaims(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE carrier_claims (action TEXT PRIMARY KEY NOT NULL, claimed INTEGER NOT NULL, " +
            "result INTEGER, history INTEGER NOT NULL DEFAULT 0)")
    }
}

private data class StoredDraft(
    val id: String, val client: String, val simId: String, val actionId: String?,
    val state: String, val created: Long, val expires: Long, val approvedUntil: Long, val actor: String, val fingerprint: String?,
) {
    fun live(now: Long) = now in created until expires
    fun result(now: Long) = SendLabResult(draftId = id, actionId = actionId, expiresAt = expires, state = when {
        state == "dispatching" -> "outcome_unknown"
        state == "approved" && now >= approvedUntil -> "expired"
        actionId == null && !live(now) && state != "cancelled" -> "expired"
        else -> state
    })
}

private fun Cursor.readDraft() = StoredDraft(
    getString(getColumnIndexOrThrow("id")), getString(getColumnIndexOrThrow("client")),
    getString(getColumnIndexOrThrow("sim")), getString(getColumnIndexOrThrow("action")),
    getString(getColumnIndexOrThrow("state")), getLong(getColumnIndexOrThrow("created")),
    getLong(getColumnIndexOrThrow("expires")), getLong(getColumnIndexOrThrow("approved_until")),
    getString(getColumnIndexOrThrow("actor")),
    getString(getColumnIndexOrThrow("fingerprint")),
)

private fun SQLiteDatabase.draft(selection: String, vararg args: String) =
    query("drafts", null, selection, args, null, null, null).use { if (it.moveToFirst()) it.readDraft() else null }

private data class StoredGrant(val epoch: String, val binding: String, val recipients: Set<String>, val sims: Set<UUID>)

private fun LocalCaller.androidBinding() =
    "$principal:$generation:${identity.user}:${identity.packageName}:${identity.signer}:${installation?.uid}:${installation?.installedAt}"

private fun SQLiteDatabase.grant(client: SendLabClient) =
    query("grants", arrayOf("epoch", "binding", "recipients", "direct_sims"), "client = ?", arrayOf(client.name), null, null, null)
        .use {
            if (!it.moveToFirst()) null else StoredGrant(it.getString(0), it.getString(1),
                it.getString(2).split(',').filter(String::isNotEmpty).toSet(),
                it.getString(3).split(',').filter(String::isNotEmpty).map(UUID::fromString).toSet())
        }

private fun SQLiteDatabase.count() = rawQuery("SELECT COUNT(*) FROM drafts WHERE client NOT IN ($RETIRED_CLIENT_NAMES)", null).use {
    check(it.moveToFirst())
    it.getInt(0)
}

private fun SQLiteDatabase.updateDraft(id: String, fields: ContentValues.() -> Unit) {
    check(update("drafts", ContentValues().apply(fields), "id = ?", arrayOf(id)) == 1)
}

private fun SQLiteDatabase.claim(id: String, action: String, key: String) = transaction {
    updateDraft(id) {
        put("send_key", key)
        put("action", action)
        put("state", "dispatching")
    }
}

private inline fun SQLiteDatabase.transaction(body: () -> Unit) {
    beginTransaction()
    try {
        body()
        setTransactionSuccessful()
    } finally {
        endTransaction()
    }
}
