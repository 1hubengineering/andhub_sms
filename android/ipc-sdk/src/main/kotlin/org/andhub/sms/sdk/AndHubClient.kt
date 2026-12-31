package org.andhub.sms.sdk

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.RemoteException
import java.io.Closeable
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.andhub.sms.ipc.IAndHubSms
import org.andhub.sms.ipc.IpcPage
import org.andhub.sms.ipc.IpcQuery
import org.andhub.sms.ipc.IpcReadQuery
import org.andhub.sms.ipc.IpcReadPage
import org.andhub.sms.ipc.IpcPairingProposal
import org.andhub.sms.ipc.IpcSendResult

data class ConnectorInstall(val component: ComponentName, val signerSha256: String)

enum class ConnectorError {
    UNTRUSTED_INSTALL, ACCESS_DENIED, BAD_REQUEST, UNSUPPORTED_VERSION, SERVICE_UNAVAILABLE, BUSY, NOT_FOUND, INVALID_CURSOR,
    ACTION_APPROVAL_REQUIRED, IDEMPOTENCY_CONFLICT, ACTION_EXPIRED, SIM_UNAVAILABLE,
}

data class SendState(val draftId: String?, val actionId: String?, val state: String, val expiresAt: Long)

sealed interface ConnectorResult<out T> {
    data class Success<T>(val value: T) : ConnectorResult<T>
    data class Failure(val error: ConnectorError) : ConnectorResult<Nothing>
}

data class ReadAccess(val fromInclusive: Long, val untilExclusive: Long, val transactionsOnly: Boolean)

data class MessageQuery(
    val fromInclusive: Long, val untilExclusive: Long, val limit: Int = 25,
    val sender: String? = null, val cursor: String? = null,
)

enum class Direction { INBOX, SENT, UNKNOWN }
data class Message(val id: String, val observedAt: Long, val direction: Direction)
data class MessagePage(val messages: List<Message>, val nextCursor: String?)
data class QueryAccess(val fromInclusive: Long, val untilExclusive: Long, val sim1: String?, val sim2: String?,
                       val scope: ApprovedQueryScope? = null)
data class ApprovedQueryScope(val senders: Set<String>, val allSenders: Boolean, val directions: Set<String>,
                              val fields: Set<String>, val operations: Set<String>, val verification: Boolean) {
    override fun toString() = "ApprovedQueryScope"
}
data class QueryProposal(val senders: List<String>, val allSenders: Boolean, val slots: Set<Int>,
                         val directions: Set<String>, val fields: Set<String>, val operations: Set<String>,
                         val verification: Boolean, val fromInclusive: Long = 0, val untilExclusive: Long = 0) {
    override fun toString() = "QueryProposal"
}
data class ScopedQuery(
    val fromInclusive: Long, val untilExclusive: Long, val limit: Int = 25,
    val senders: List<String>? = null, val fields: List<String>? = null, val direction: Direction? = null,
    val simId: String? = null, val cursor: String? = null, val keyword: String? = null,
)
data class ScopedMessage(
    val id: String, val timestamp: String?, val direction: String?, val sender: String?, val simId: String?, val body: String?,
) {
    override fun toString(): String = "ScopedMessage"
}
data class ScopedPage(val items: List<ScopedMessage>, val nextCursor: String?)

class AndHubClient(
    context: Context,
    private val install: ConnectorInstall,
    private val bindTimeoutMillis: Long = 8_000,
) {
    private val app = context.applicationContext

    init {
        require(bindTimeoutMillis in 500..20_000)
    }

    /** Launch the returned intent from an Activity after an explicit owner action. */
    suspend fun requestPairing(proposal: QueryProposal? = null): ConnectorResult<Intent> {
        if (!withContext(Dispatchers.IO) { pinnedInstall() }) return failure(ConnectorError.UNTRUSTED_INSTALL)
        val binding = Binding(app)
        try {
            val remote = withTimeoutOrNull(bindTimeoutMillis) {
                withContext(Dispatchers.Main.immediate) { binding.bind(install.component) }
            } ?: return failure(ConnectorError.SERVICE_UNAVAILABLE)
            if (!withContext(Dispatchers.IO) { pinnedInstall() }) return failure(ConnectorError.UNTRUSTED_INSTALL)
            return when (val result = remoteCall {
                if (proposal == null) remote.requestPairing() else remote.requestScopedPairing(IpcPairingProposal().apply {
                    senders = proposal.senders.toTypedArray()
                    allSenders = proposal.allSenders
                    slots = proposal.slots.toIntArray()
                    directions = proposal.directions.toTypedArray()
                    fields = proposal.fields.toTypedArray()
                    operations = proposal.operations.toTypedArray()
                    verification = proposal.verification
                    fromInclusive = proposal.fromInclusive
                    untilExclusive = proposal.untilExclusive
                })
            }) {
                is ConnectorResult.Failure -> result
                is ConnectorResult.Success -> {
                    val request = result.value?.takeIf { it.length == 36 } ?: return failure(ConnectorError.ACCESS_DENIED)
                    val packageName = install.component.packageName
                    val namespace = install.component.className.substringBeforeLast(".ipc.")
                    ConnectorResult.Success(Intent().setClassName(packageName, "$namespace.MainActivity")
                        .putExtra("org.andhub.sms.QUERY_REVIEW", request))
                }
            }
        } catch (_: SecurityException) {
            return failure(ConnectorError.SERVICE_UNAVAILABLE)
        } finally {
            binding.close()
        }
    }

    suspend fun connect(major: Int = 1, minMinor: Int = 0, maxMinor: Int = 0): ConnectorResult<AndHubConnection> {
        if (!withContext(Dispatchers.IO) { pinnedInstall() }) return failure(ConnectorError.UNTRUSTED_INSTALL)
        val binding = Binding(app)
        var transferred = false
        try {
            val remote = withTimeoutOrNull(bindTimeoutMillis) {
                withContext(Dispatchers.Main.immediate) { binding.bind(install.component) }
            } ?: return failure(ConnectorError.SERVICE_UNAVAILABLE)
            if (!withContext(Dispatchers.IO) { pinnedInstall() }) return failure(ConnectorError.UNTRUSTED_INSTALL)
            val negotiated = remoteCall { remote.negotiate(major, minMinor, maxMinor) }
            val reply = when (negotiated) {
                is ConnectorResult.Failure -> return negotiated
                is ConnectorResult.Success -> negotiated.value
            }
            if (reply.status != IAndHubSms.OK) return failure(reply.status)
            if (reply.major != major || reply.minor !in minMinor..maxMinor) return failure(ConnectorError.UNSUPPORTED_VERSION)
            val session = reply.session?.takeIf { it.length == 36 } ?: return failure(ConnectorError.SERVICE_UNAVAILABLE)
            val connection = AndHubConnection(binding, session, reply.major, reply.minor)
            transferred = true
            return ConnectorResult.Success(connection)
        } catch (_: SecurityException) {
            return failure(ConnectorError.SERVICE_UNAVAILABLE)
        } finally {
            if (!transferred) binding.close()
        }
    }

    @Suppress("DEPRECATION")
    private fun pinnedInstall(): Boolean {
        if (!install.signerSha256.matches(Regex("[a-fA-F0-9]{64}"))) return false
        return try {
            val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
            val info = app.packageManager.getPackageInfo(install.component.packageName, flags)
            val signature = if (Build.VERSION.SDK_INT >= 28) {
                info.signingInfo?.takeUnless { it.hasMultipleSigners() }?.apkContentsSigners?.singleOrNull()
            } else info.signatures?.singleOrNull()
            val actual = signature?.let { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).toHexString() }
            actual.equals(install.signerSha256, ignoreCase = true)
        } catch (_: PackageManager.NameNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }
}

class AndHubConnection internal constructor(
    private val binding: Binding,
    private val session: String,
    val major: Int,
    val minor: Int,
) : Closeable {
    val isConnected: Boolean get() = binding.remote?.asBinder()?.isBinderAlive == true

    suspend fun prepareDraft(recipient: String, body: String, simId: String, idempotencyKey: String) =
        sendOperation { it.prepareDraft(session, recipient, body, simId, idempotencyKey) }

    suspend fun sendDraft(draftId: String, idempotencyKey: String) =
        sendOperation { it.sendDraft(session, draftId, idempotencyKey) }

    suspend fun getSendStatus(actionId: String) = sendOperation { it.getSendStatus(session, actionId) }

    suspend fun sendSms(recipient: String, body: String, simId: String, idempotencyKey: String): ConnectorResult<SendState> {
        if (minor < 3) return failure(ConnectorError.UNSUPPORTED_VERSION)
        return sendOperation { it.sendSms(session, recipient, body, simId, idempotencyKey) }
    }

    suspend fun sendSims(): ConnectorResult<Map<Int, String>> = invoke { remote ->
        if (minor < 3) return@invoke failure(ConnectorError.UNSUPPORTED_VERSION)
        val response = remote.getSendAccess(session)
        if (response.status != IAndHubSms.OK) failure(response.status)
        else ConnectorResult.Success(mapOf(1 to response.sim1, 2 to response.sim2).mapNotNull { (slot, id) ->
            id?.let { slot to it }
        }.toMap())
    }

    private suspend fun sendOperation(call: (IAndHubSms) -> IpcSendResult): ConnectorResult<SendState> {
        if (minor < 2) return failure(ConnectorError.UNSUPPORTED_VERSION)
        return invoke { remote ->
            val result = call(remote)
            when {
                result.status != IAndHubSms.OK -> failure(result.status)
                result.state == null -> failure(ConnectorError.SERVICE_UNAVAILABLE)
                else -> ConnectorResult.Success(SendState(result.draftId, result.actionId, result.state, result.expiresAt))
            }
        }
    }

    suspend fun access(): ConnectorResult<ReadAccess> = invoke { remote ->
        val response = remote.getAccess(session)
        if (response.status != IAndHubSms.OK) failure(response.status)
        else ConnectorResult.Success(ReadAccess(response.fromInclusive, response.untilExclusive, response.transactionsOnly))
    }

    suspend fun listMessages(query: MessageQuery): ConnectorResult<MessagePage> = invoke { remote ->
        remote.listMessages(session, IpcQuery().apply {
            fromInclusive = query.fromInclusive
            untilExclusive = query.untilExclusive
            limit = query.limit
            sender = query.sender
            cursor = query.cursor
        }).decode()
    }

    suspend fun getMessage(id: String): ConnectorResult<Message> = invoke { remote ->
        when (val page = remote.getMessage(session, id).decode()) {
            is ConnectorResult.Failure -> page
            is ConnectorResult.Success -> page.value.messages.singleOrNull()?.let { ConnectorResult.Success(it) }
                ?: failure(ConnectorError.SERVICE_UNAVAILABLE)
        }
    }

    suspend fun queryAccess(): ConnectorResult<QueryAccess> = invoke { remote ->
        if (minor < 1) return@invoke failure(ConnectorError.UNSUPPORTED_VERSION)
        val response = remote.getQueryAccess(session)
        if (response.status != IAndHubSms.OK) failure(response.status)
        else ConnectorResult.Success(QueryAccess(response.fromInclusive, response.untilExclusive, response.sim1, response.sim2,
            response.operations?.let {
                ApprovedQueryScope(response.senders.orEmpty().toSet(), response.allSenders,
                    response.directions.orEmpty().toSet(), response.fields.orEmpty().toSet(), it.toSet(), response.verification)
            }))
    }

    suspend fun queryMessages(query: ScopedQuery): ConnectorResult<ScopedPage> = invoke { remote ->
        if (minor < 1) return@invoke failure(ConnectorError.UNSUPPORTED_VERSION)
        remote.queryMessages(session, IpcReadQuery().apply {
            fromInclusive = query.fromInclusive
            untilExclusive = query.untilExclusive
            limit = query.limit
            senders = query.senders?.toTypedArray()
            fields = query.fields?.toTypedArray()
            direction = query.direction?.name
            simId = query.simId
            cursor = query.cursor
            this.query = query.keyword
        }).scoped()
    }

    suspend fun queryMessage(id: String, simId: String? = null, fields: List<String>? = null): ConnectorResult<ScopedMessage> = invoke { remote ->
        if (minor < 1) return@invoke failure(ConnectorError.UNSUPPORTED_VERSION)
        when (val result = remote.queryMessage(session, id, simId, fields?.toTypedArray()).scoped()) {
            is ConnectorResult.Failure -> result
            is ConnectorResult.Success -> result.value.items.singleOrNull()?.let { ConnectorResult.Success(it) }
                ?: failure(ConnectorError.SERVICE_UNAVAILABLE)
        }
    }

    private fun IpcReadPage.scoped(): ConnectorResult<ScopedPage> {
        if (status != IAndHubSms.OK) return failure(status)
        val rows = messages ?: return failure(ConnectorError.SERVICE_UNAVAILABLE)
        if (rows.size > 50) return failure(ConnectorError.SERVICE_UNAVAILABLE)
        return ConnectorResult.Success(ScopedPage(rows.map { row ->
            val id = row?.id?.takeIf { it.length == 36 } ?: return failure(ConnectorError.SERVICE_UNAVAILABLE)
            ScopedMessage(id, row.timestamp, row.direction, row.sender, row.simId, row.body)
        }, nextCursor))
    }

    override fun close() = binding.close()

    private suspend fun <T> invoke(call: (IAndHubSms) -> ConnectorResult<T>): ConnectorResult<T> {
        val remote = binding.remote ?: return failure(ConnectorError.SERVICE_UNAVAILABLE)
        return when (val result = remoteCall { call(remote) }) {
            is ConnectorResult.Failure -> result
            is ConnectorResult.Success -> result.value
        }
    }

    private fun IpcPage.decode(): ConnectorResult<MessagePage> {
        if (status != IAndHubSms.OK) return failure(status)
        val rows = messages ?: return failure(ConnectorError.SERVICE_UNAVAILABLE)
        if (rows.size > 50) return failure(ConnectorError.SERVICE_UNAVAILABLE)
        val projected = ArrayList<Message>(rows.size)
        for (row in rows) {
            val id = row?.id?.takeIf { it.length == 36 } ?: return failure(ConnectorError.SERVICE_UNAVAILABLE)
            val direction = Direction.entries.firstOrNull { it.name == row.direction } ?: Direction.UNKNOWN
            projected.add(Message(id, row.observedAt, direction))
        }
        return ConnectorResult.Success(MessagePage(projected, nextCursor))
    }
}

internal class Binding(private val app: Context) : Closeable {
    private val bound = AtomicBoolean(false)
    private var connection: ServiceConnection? = null
    @Volatile var remote: IAndHubSms? = null
        private set

    suspend fun bind(component: ComponentName): IAndHubSms? = suspendCancellableCoroutine { result ->
        val callback = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                if (!bound.get()) return
                if (!result.isActive) return
                remote = if (name == component) IAndHubSms.Stub.asInterface(binder) else null
                result.resume(remote)
            }

            override fun onServiceDisconnected(name: ComponentName) { remote = null }

            override fun onBindingDied(name: ComponentName) = invalidate()

            override fun onNullBinding(name: ComponentName) = invalidate()

            private fun invalidate() {
                remote = null
                if (result.isActive) result.resume(null)
            }
        }
        connection = callback
        val accepted = app.bindService(Intent(BIND_ACTION).setComponent(component), callback, Context.BIND_AUTO_CREATE)
        // Android requires unbinding the registered connection even when the service was unavailable.
        bound.set(true)
        if (!accepted) result.resume(null)
    }

    override fun close() {
        remote = null
        if (bound.compareAndSet(true, false)) connection?.let(app::unbindService)
    }

    private companion object { const val BIND_ACTION = "org.andhub.sms.ipc.BIND_V1" }
}

private suspend fun <T> remoteCall(call: () -> T): ConnectorResult<T> = withContext(Dispatchers.IO) {
    try {
        ConnectorResult.Success(call())
    } catch (_: RemoteException) {
        failure(ConnectorError.SERVICE_UNAVAILABLE)
    } catch (_: IllegalArgumentException) {
        failure(ConnectorError.BAD_REQUEST)
    } catch (_: SecurityException) {
        failure(ConnectorError.ACCESS_DENIED)
    }
}

private fun failure(error: ConnectorError) = ConnectorResult.Failure(error)

private fun failure(status: Int) = failure(when (status) {
    IAndHubSms.ACCESS_DENIED -> ConnectorError.ACCESS_DENIED
    IAndHubSms.BAD_REQUEST -> ConnectorError.BAD_REQUEST
    IAndHubSms.UNSUPPORTED_VERSION -> ConnectorError.UNSUPPORTED_VERSION
    IAndHubSms.BUSY -> ConnectorError.BUSY
    IAndHubSms.NOT_FOUND -> ConnectorError.NOT_FOUND
    IAndHubSms.INVALID_CURSOR -> ConnectorError.INVALID_CURSOR
    IAndHubSms.ACTION_APPROVAL_REQUIRED -> ConnectorError.ACTION_APPROVAL_REQUIRED
    IAndHubSms.IDEMPOTENCY_CONFLICT -> ConnectorError.IDEMPOTENCY_CONFLICT
    IAndHubSms.ACTION_EXPIRED -> ConnectorError.ACTION_EXPIRED
    IAndHubSms.SIM_UNAVAILABLE -> ConnectorError.SIM_UNAVAILABLE
    else -> ConnectorError.SERVICE_UNAVAILABLE
})
