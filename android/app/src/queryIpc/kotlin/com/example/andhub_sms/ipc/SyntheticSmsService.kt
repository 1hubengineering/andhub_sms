package com.example.andhub_sms.ipc

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.SystemClock
import android.util.Log
import com.example.andhub_sms.BuildConfig
import com.example.andhub_sms.FoundationApplication
import com.example.andhub_sms.ScopedQueryCheckpoint
import com.example.andhub_sms.allowedInboxClient
import com.example.andhub_sms.owner.NativeSendLab
import com.example.andhub_sms.owner.SendLabClient
import com.example.andhub_sms.owner.SendLabResult
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Semaphore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.andhub.sms.core.access.AccessDecision
import org.andhub.sms.core.access.AccessDenial
import org.andhub.sms.core.access.InstalledAndroidClient
import org.andhub.sms.core.access.LocalCaller
import org.andhub.sms.core.access.QueryGrant
import org.andhub.sms.core.sms.PeerKey
import org.andhub.sms.core.sms.SmsMessage
import org.andhub.sms.core.sms.SmsDirection
import org.andhub.sms.core.sms.SmsField
import org.andhub.sms.core.sms.SmsQuery
import org.andhub.sms.core.sms.SmsReadEngine
import org.andhub.sms.core.sms.SmsReadOperation
import org.andhub.sms.core.sms.SmsReadResult
import org.andhub.sms.core.sms.SmsWindow
import org.andhub.sms.ipc.IAndHubSms
import org.andhub.sms.ipc.IAndHubSms.*
import org.andhub.sms.ipc.IpcAccess
import org.andhub.sms.ipc.IpcHello
import org.andhub.sms.ipc.IpcMessage
import org.andhub.sms.ipc.IpcPage
import org.andhub.sms.ipc.IpcQuery
import org.andhub.sms.ipc.IpcReadQuery
import org.andhub.sms.ipc.IpcReadPage
import org.andhub.sms.ipc.IpcReadMessage
import org.andhub.sms.ipc.IpcReadAccess
import org.andhub.sms.ipc.IpcPairingProposal
import org.andhub.sms.ipc.IpcSendResult
import org.andhub.sms.platform.AndroidClientVerifier

class SyntheticSmsService : Service() {
    private val slots = Semaphore(4)
    private val sessions = LinkedHashMap<String, Session>()
    private val verifier by lazy { AndroidClientVerifier(this) }
    private val foundation get() = application as FoundationApplication
    private val access get() = foundation.syntheticAccess

    private val binder = object : IAndHubSms.Stub() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code in FIRST_CALL_TRANSACTION..LAST_CALL_TRANSACTION && data.dataSize() > REQUEST_BYTES) {
                reply?.writeException(IllegalArgumentException("IPC request exceeds the preview limit"))
                return true
            }
            return super.onTransact(code, data, reply, flags)
        }

        override fun negotiate(major: Int, minMinor: Int, maxMinor: Int): IpcHello = call(::hello) { installed ->
            val caller = access.androidCaller(installed) ?: return@call hello(ACCESS_DENIED)
            val decision = access.decide(caller, null)
            if (decision is AccessDecision.Deny) return@call hello(decision.status())
            val custom = access.customCaller(caller)
            if (BuildConfig.INBOX_QUERY && !custom) return@call hello(ACCESS_DENIED)
            val minor = minOf(maxMinor, when {
                BuildConfig.BETA_CLIENT_SEND -> 3
                foundation.sendLab != null || BuildConfig.ANDROID_CLIENT_SEND -> 2
                custom -> 1
                else -> 0
            })
            if (major != 1 || minor !in minMinor..maxMinor || (custom && minor < 1)) {
                return@call hello(UNSUPPORTED_VERSION)
            }
            val token = UUID.randomUUID().toString()
            synchronized(sessions) {
                sessions[token] = Session(caller, if (custom) access.queryReader(caller) else access.reader(caller),
                    SystemClock.elapsedRealtime(), custom, minor)
                if (sessions.size > 32) sessions.remove(sessions.keys.first())
            }
            if (!foundation.ownerEngineAttached) Log.i(TAG, "OWNER_ENGINE_ABSENT")
            hello(OK).apply { this.major = 1; this.minor = minor; session = token }
        }

        override fun requestPairing(): String? = call({ null }) { installed ->
            if (BuildConfig.INBOX_BETA) null else access.requestPairing(installed)
        }

        override fun requestScopedPairing(proposal: IpcPairingProposal?): String? = call({ null }) { installed ->
            val request = proposal?.toGrant() ?: return@call null
            access.requestPairing(installed, request)
        }

        override fun getQueryAccess(session: String?): IpcReadAccess = call(::queryAccess) { installed ->
            val bound = sessionFor(session, installed)?.takeIf { it.custom } ?: return@call queryAccess(ACCESS_DENIED)
            when (val decision = access.decide(bound.caller, null)) {
                is AccessDecision.Deny -> queryAccess(decision.status())
                is AccessDecision.Allow -> queryAccess(OK).apply {
                    fromInclusive = decision.grant.window.fromInclusive
                    untilExclusive = decision.grant.window.untilExclusive
                    sim1 = access.simId(1)?.takeIf { it in decision.grant.subscriptions.orEmpty() }?.toString()
                    sim2 = access.simId(2)?.takeIf { it in decision.grant.subscriptions.orEmpty() }?.toString()
                    senders = decision.grant.peers.map(PeerKey::address).sorted().toTypedArray()
                    allSenders = decision.grant.allPeers
                    directions = decision.grant.directions.map { it.name }.toTypedArray()
                    fields = decision.grant.fields.map { it.name }.toTypedArray()
                    operations = decision.grant.operations.map { it.name }.toTypedArray()
                    verification = decision.grant.includeVerification
                }
            }
        }

        override fun queryMessages(session: String?, request: IpcReadQuery?): IpcReadPage = call(::readPage) { installed ->
            val bound = sessionFor(session, installed)?.takeIf { it.custom } ?: return@call readPage(ACCESS_DENIED)
            if (request == null) return@call readPage(BAD_REQUEST)
            val cursor = request.cursor?.let { uuid(it) ?: return@call readPage(INVALID_CURSOR) }
            val query = readQuery(request) ?: return@call readPage(BAD_REQUEST)
            val operation = if (query.literal == null) SmsReadOperation.LIST else SmsReadOperation.SEARCH
            val grant = access.decide(bound.caller, operation)
            if (grant is AccessDecision.Deny) return@call readPage(grant.status())
            val result = bound.reader.list(query, cursor)
            if (result is SmsReadResult.Ok) {
                ScopedQueryCheckpoint.beforeResponse("ANDROID")
                if (access.decide(bound.caller, operation) != grant) return@call readPage(ACCESS_DENIED)
            }
            access.recordRead(bound.caller, result is SmsReadResult.Ok)
            when (result) {
                is SmsReadResult.Ok -> readProjection(result.value.items, result.value.nextCursor)
                is SmsReadResult.Error -> readPage(result.status())
            }
        }

        override fun queryMessage(session: String?, messageId: String?, simId: String?, fields: Array<out String>?): IpcReadPage = call(::readPage) { installed ->
            val bound = sessionFor(session, installed)?.takeIf { it.custom } ?: return@call readPage(ACCESS_DENIED)
            val id = uuid(messageId) ?: return@call readPage(BAD_REQUEST)
            val sim = simId?.let { uuid(it) ?: return@call readPage(BAD_REQUEST) }
            val selected = readFields(fields) ?: return@call readPage(BAD_REQUEST)
            val grant = access.decide(bound.caller, SmsReadOperation.DETAIL)
            if (grant is AccessDecision.Deny) return@call readPage(grant.status())
            val result = bound.reader.get(id, selected, sim)
            if (result is SmsReadResult.Ok) {
                ScopedQueryCheckpoint.beforeResponse("ANDROID")
                if (access.decide(bound.caller, SmsReadOperation.DETAIL) != grant) return@call readPage(ACCESS_DENIED)
            }
            access.recordRead(bound.caller, result is SmsReadResult.Ok)
            when (result) {
                is SmsReadResult.Ok -> readProjection(listOf(result.value), null)
                is SmsReadResult.Error -> readPage(result.status())
            }
        }

        override fun getAccess(session: String?): IpcAccess = call(::accessResult) { installed ->
            val bound = sessionFor(session, installed) ?: return@call accessResult(ACCESS_DENIED)
            when (val result = access.decide(bound.caller, SmsReadOperation.LIST)) {
                is AccessDecision.Deny -> accessResult(result.status())
                is AccessDecision.Allow -> accessResult(OK).apply {
                    fromInclusive = result.grant.window.fromInclusive
                    untilExclusive = result.grant.window.untilExclusive
                    transactionsOnly = result.grant.transactionsOnly
                }
            }
        }

        override fun prepareDraft(session: String?, recipient: String?, body: String?, simId: String?,
                                  idempotencyKey: String?): IpcSendResult = sendCall(session) { lab, client, caller ->
            lab.prepare(client, caller, recipient, body, simId, idempotencyKey)
        }

        override fun sendDraft(session: String?, draftId: String?, idempotencyKey: String?): IpcSendResult =
            sendCall(session) { lab, client, caller -> lab.send(client, caller, draftId, idempotencyKey) }

        override fun getSendStatus(session: String?, actionId: String?): IpcSendResult =
            sendCall(session) { lab, client, caller -> lab.status(client, caller, actionId) }

        override fun sendSms(session: String?, recipient: String?, body: String?, simId: String?, key: String?): IpcSendResult =
            sendCall(session, minimumMinor = 3) { lab, client, caller -> lab.sendDirect(client, caller, recipient, body, simId, key) }

        override fun getSendAccess(session: String?): IpcReadAccess {
            var slots: Map<Int, String>? = null
            val result = sendCall(session, minimumMinor = 3) { lab, client, caller ->
                slots = lab.directSlots(client, caller)
                if (slots == null) SendLabResult("ACCESS_DENIED") else SendLabResult()
            }
            return IpcReadAccess().apply { status = result.status; sim1 = slots?.get(1); sim2 = slots?.get(2) }
        }

        override fun listMessages(session: String?, request: IpcQuery?): IpcPage = call(::page) { installed ->
            val bound = sessionFor(session, installed)?.takeUnless { it.custom } ?: return@call page(ACCESS_DENIED)
            val requestWindow = request?.window() ?: return@call page(BAD_REQUEST)
            val sender = request.sender
            if (request.limit !in 1..50 || (sender != null && !SENDER.matches(sender))) return@call page(BAD_REQUEST)
            val cursor = request.cursor?.let { uuid(it) ?: return@call page(INVALID_CURSOR) }
            val peers = if (sender == null) emptySet() else setOf(PeerKey.SenderId(sender))
            val result = bound.reader.list(SmsQuery(requestWindow, peers = peers, limit = request.limit), cursor)
            if (result is SmsReadResult.Ok) {
                access.recordRead(bound.caller, true)
                boundedPage(result.value.items, result.value.nextCursor)
            } else {
                access.recordRead(bound.caller, false)
                page((result as SmsReadResult.Error).status())
            }
        }

        override fun getMessage(session: String?, messageId: String?): IpcPage = call(::page) { installed ->
            val bound = sessionFor(session, installed)?.takeUnless { it.custom } ?: return@call page(ACCESS_DENIED)
            val id = uuid(messageId) ?: return@call page(BAD_REQUEST)
            val result = bound.reader.get(id, org.andhub.sms.core.sms.SmsField.entries.toSet())
            if (result is SmsReadResult.Ok) {
                access.recordRead(bound.caller, true)
                boundedPage(listOf(result.value), null)
            } else {
                access.recordRead(bound.caller, false)
                page((result as SmsReadResult.Error).status())
            }
        }
    }

    override fun onBind(intent: Intent): IBinder? = binder.takeIf { intent.action == ACTION }

    private fun sendCall(
        token: String?,
        minimumMinor: Int = 2,
        perform: suspend (NativeSendLab, SendLabClient, LocalCaller) -> SendLabResult,
    ): IpcSendResult = call(::sendResult) { installed ->
        val lab = foundation.sendLab ?: foundation.androidClientSend ?: return@call sendResult(UNSUPPORTED_VERSION)
        val bound = sessionFor(token, installed) ?: return@call sendResult(ACCESS_DENIED)
        if (bound.minor < minimumMinor) return@call sendResult(UNSUPPORTED_VERSION)
        val result = foundation.withAndroidSendAccess { perform(lab, SendLabClient.EXPENSES, bound.caller) }
        sendResult(when (result.code) {
            "OK" -> OK
            "ACCESS_DENIED" -> ACCESS_DENIED
            "NOT_FOUND" -> NOT_FOUND
            "BAD_REQUEST" -> BAD_REQUEST
            "ACTION_APPROVAL_REQUIRED" -> ACTION_APPROVAL_REQUIRED
            "IDEMPOTENCY_CONFLICT" -> IDEMPOTENCY_CONFLICT
            "ACTION_EXPIRED" -> ACTION_EXPIRED
            "SIM_UNAVAILABLE" -> IAndHubSms.SIM_UNAVAILABLE
            "BUSY" -> BUSY
            else -> SERVICE_UNAVAILABLE
        }).apply {
            draftId = result.draftId
            actionId = result.actionId
            state = result.state
            expiresAt = result.expiresAt
        }
    }

    private fun sendResult(code: Int) = IpcSendResult().apply { status = code }

    private fun <T> call(error: (Int) -> T, work: suspend (InstalledAndroidClient) -> T): T {
        val uid = Binder.getCallingUid()
        if (!slots.tryAcquire()) return error(BUSY)
        try {
            val verified = verifier.verifyCaller(uid)?.takeIf(InstalledAndroidClient::allowedInboxClient)
                ?: return error(ACCESS_DENIED)
            val previous = Binder.clearCallingIdentity()
            try {
                return runBlocking(Dispatchers.IO) { withTimeoutOrNull(ScopedQueryCheckpoint.timeout(1_800)) { work(verified) } }
                    ?: error(SERVICE_UNAVAILABLE)
            } finally {
                Binder.restoreCallingIdentity(previous)
            }
        } catch (_: IOException) {
            return error(SERVICE_UNAVAILABLE)
        } catch (_: SecurityException) {
            return error(ACCESS_DENIED)
        } finally {
            slots.release()
        }
    }

    private fun sessionFor(token: String?, installed: InstalledAndroidClient): Session? = synchronized(sessions) {
        if (token?.length != 36) return@synchronized null
        val session = sessions[token] ?: return@synchronized null
        if (SystemClock.elapsedRealtime() - session.created >= 900_000) {
            sessions.remove(token)
            return@synchronized null
        }
        session.takeIf { it.caller.installation == installed }
    }

    private fun boundedPage(items: List<SmsMessage>, cursor: UUID?): IpcPage {
        val response = page(OK).apply {
            messages = items.map { item ->
                IpcMessage().apply {
                    id = item.id.toString()
                    observedAt = requireNotNull(item.observedAt).toEpochMilli()
                    direction = requireNotNull(item.direction).name
                }
            }.toTypedArray()
            nextCursor = cursor?.toString()
        }
        val parcel = Parcel.obtain()
        return try {
            response.writeToParcel(parcel, 0)
            if (parcel.dataSize() + 64 <= RESPONSE_BYTES) response else page(SERVICE_UNAVAILABLE)
        } finally {
            parcel.recycle()
        }
    }

    private fun IpcQuery.window(): SmsWindow? = try {
        SmsWindow(fromInclusive, untilExclusive)
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun readQuery(query: IpcReadQuery): SmsQuery? {
        val senders = query.senders.orEmpty()
        if (senders.size > 10 || senders.toSet().size != senders.size) return null
        val peers = senders.mapTo(mutableSetOf()) { access.queryPeer(it) ?: return null }
        val direction = query.direction?.let { name -> SmsDirection.entries.firstOrNull { it.name == name } ?: return null }
        val sim = query.simId?.let { uuid(it) ?: return null }
        val fields = readFields(query.fields) ?: return null
        return try {
            SmsQuery(SmsWindow(query.fromInclusive, query.untilExclusive), peers,
                direction, fields, query.limit, query.query, sim)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun IpcPairingProposal.toGrant(): QueryGrant? = try {
        val requestedSlots = this.slots ?: intArrayOf()
        require(senders.orEmpty().size <= 10 && requestedSlots.size <= 2 && directions.orEmpty().size <= 2 &&
            fields.orEmpty().size <= QueryGrant.previewFields.size && operations.orEmpty().size <= QueryGrant.previewOperations.size)
        QueryGrant("Android read request", senders.orEmpty().toSet(), allSenders, requestedSlots.toSet(),
            directions.orEmpty().map(SmsDirection::valueOf).toSet(), fields.orEmpty().map(SmsField::valueOf).toSet(),
            operations.orEmpty().map(SmsReadOperation::valueOf).toSet(), verification && !BuildConfig.INBOX_PILOT,
            if (fromInclusive == 0L && untilExclusive == 0L) null else SmsWindow(fromInclusive, untilExclusive))
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun readFields(fields: Array<out String>?): Set<SmsField>? {
        if (fields == null) return projectionFields.values.toSet()
        if (fields.size !in 1..projectionFields.size || fields.toSet().size != fields.size) return null
        return fields.mapTo(mutableSetOf()) { projectionFields[it] ?: return null }
    }

    private fun readProjection(items: List<SmsMessage>, cursor: UUID?): IpcReadPage {
        val result = readPage(OK).apply {
            messages = items.map { item -> IpcReadMessage().apply {
                id = item.id.toString()
                timestamp = item.observedAt?.toString()
                direction = item.direction?.name
                sender = when (val peer = item.peer) {
                    is PeerKey.SenderId -> peer.exact
                    is PeerKey.Phone -> peer.e164
                    is PeerKey.ShortCode -> peer.digits
                    null -> null
                }
                simId = item.subscription?.toString()
                body = item.body
            } }.toTypedArray()
            nextCursor = cursor?.toString()
        }
        val parcel = Parcel.obtain()
        return try {
            result.writeToParcel(parcel, 0)
            if (parcel.dataSize() + 64 <= RESPONSE_BYTES) result else readPage(SERVICE_UNAVAILABLE)
        } finally { parcel.recycle() }
    }

    private fun uuid(text: String?): UUID? {
        if (text?.length != 36) return null
        return try {
            UUID.fromString(text).takeIf { it.toString() == text }
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun AccessDecision.Deny.status() = if (reason == AccessDenial.UNAVAILABLE) SERVICE_UNAVAILABLE else ACCESS_DENIED

    private fun SmsReadResult.Error.status() = when (this) {
        SmsReadResult.Error.INVALID_QUERY -> BAD_REQUEST
        SmsReadResult.Error.INVALID_CURSOR -> INVALID_CURSOR
        SmsReadResult.Error.DENIED -> ACCESS_DENIED
        SmsReadResult.Error.NOT_FOUND -> NOT_FOUND
        SmsReadResult.Error.UNAVAILABLE -> SERVICE_UNAVAILABLE
    }

    private fun hello(code: Int) = IpcHello().apply { status = code }
    private fun page(code: Int) = IpcPage().apply { status = code }
    private fun accessResult(code: Int) = IpcAccess().apply { status = code }
    private fun readPage(code: Int) = IpcReadPage().apply { status = code }
    private fun queryAccess(code: Int) = IpcReadAccess().apply { status = code }

    private data class Session(val caller: LocalCaller, val reader: SmsReadEngine, val created: Long,
                               val custom: Boolean, val minor: Int)

    private companion object {
        const val ACTION = "org.andhub.sms.ipc.BIND_V1"
        const val TAG = "AndHubIpc"
        const val REQUEST_BYTES = 16 * 1024
        const val RESPONSE_BYTES = 96 * 1024
        val SENDER = Regex("[A-Z0-9-]{1,32}")
        val projectionFields = mapOf("timestamp" to SmsField.OBSERVED_AT, "direction" to SmsField.DIRECTION,
            "sender" to SmsField.PEER, "simId" to SmsField.SUBSCRIPTION, "body" to SmsField.BODY)
    }
}
