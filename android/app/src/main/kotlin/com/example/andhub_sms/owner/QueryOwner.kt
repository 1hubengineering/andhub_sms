package com.example.andhub_sms.owner

import android.Manifest
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import com.example.andhub_sms.BuildConfig
import com.example.andhub_sms.MainActivity
import com.example.andhub_sms.allowedInboxClient
import com.example.andhub_sms.configuredInboxClient
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.andhub.sms.core.access.DemoClient
import org.andhub.sms.core.access.QueryGrant
import org.andhub.sms.core.access.SyntheticAccess
import org.andhub.sms.core.sms.SmsDirection
import org.andhub.sms.core.sms.SmsField
import org.andhub.sms.core.sms.SmsReadOperation
import org.andhub.sms.core.sms.SmsWindow
import org.andhub.sms.platform.AndroidClientVerifier
import org.andhub.sms.platform.AndroidQueryInbox

internal class QueryOwner(
    private val access: SyntheticAccess,
    private val verifier: AndroidClientVerifier,
    private val activity: MainActivity,
    private val inbox: AndroidQueryInbox?,
    private val androidSendAccessGate: Mutex?,
    private val pending: () -> String?,
) : OwnerQueryApi {
    override suspend fun inboxStatus(): InboxQueryStatus? = local {
        inbox?.let { source ->
            val trial = source.currentTrial()
            InboxQueryStatus(source.readGranted(), source.simGranted(),
                (1..2).filter { source.subscriptionForSlot(it) != null }.map(Int::toLong),
                trial?.tag, trial?.window?.untilExclusive, source.beta,
                listOf(QueryClient.EXPENSES).takeIf { BuildConfig.ANDROID_CLIENT_SEND })
        }
    }

    override fun requestInboxPermissions() {
        val source = inbox ?: return
        if (!ownerActive()) return
        val permissions = buildList {
            if (!source.readGranted()) add(Manifest.permission.READ_SMS)
            if (!source.simGranted()) add(Manifest.permission.READ_PHONE_STATE)
        }
        if (permissions.isNotEmpty()) activity.requestPermissions(permissions.toTypedArray(), 113)
    }

    override suspend fun armInbox() = local<Unit> {
        if (!ownerActive() || inbox?.arm() == null) throw FlutterError("trial-unavailable", "Allow SMS and SIM access first.")
    }

    override fun pendingReview(): QueryReview? = pending()?.let(access::reviewRequest)?.takeIf { supportsApp(it.client) }?.let {
        QueryReview(it.id, QueryClient.valueOf(it.client.name), it.installation.identity.packageName,
            it.installation.identity.signer, it.proposal?.toWire())
    }

    override fun decline(request: String) { access.declineRequest(request) }

    override suspend fun inspect(client: QueryClient): QueryScope? = local {
        client.core().takeIf(::supportsApp)?.let { access.queryGrant(it)?.toWire() }
    }

    override suspend fun appStatus(client: QueryClient): QueryAppStatus? = local {
        val core = client.core()
        if (!supportsApp(core)) return@local null
        val installed = verifier.inspect(core.androidPackage)?.takeIf { it.allowedInboxClient() }
        QueryAppStatus(
            canOpen = installed != null && appLaunchIntent(core) != null,
            connected = installed != null && access.queryInstallation(core) == installed,
        )
    }

    override fun launchApp(client: QueryClient, connect: Boolean): Boolean {
        val core = client.core()
        if (!ownerActive() || !activity.hasWindowFocus() || !supportsApp(core)) return false
        val installed = verifier.inspect(core.androidPackage)?.takeIf { it.allowedInboxClient() } ?: return false
        val launch = appLaunchIntent(core) ?: return false
        if (connect) launch.putExtra("${core.androidPackage}.extra.CONNECT_TO_ANDHUB", true)
        if (!ownerActive() || !activity.hasWindowFocus() || verifier.inspect(core.androidPackage) != installed) return false
        return try {
            activity.startActivity(launch)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    private fun supportsApp(client: DemoClient) = configuredInboxClient(client)

    private fun appLaunchIntent(client: DemoClient) =
        activity.packageManager.getLaunchIntentForPackage(client.androidPackage)
            ?.takeIf { it.component?.packageName == client.androidPackage }

    override suspend fun approve(client: QueryClient, scope: QueryScope, request: String?) = local<Unit> {
        val core = client.core()
        if (!supportsApp(core)) throw FlutterError("unsupported", "This connection is unavailable.")
        if (BuildConfig.INBOX_PILOT && scope.verification) {
            throw FlutterError("unsupported", "Verification messages are unavailable in the inbox pilot.")
        }
        val window = if (scope.from == null && scope.until == null) null
            else SmsWindow(requireNotNull(scope.from), requireNotNull(scope.until))
        val slots = scope.sims.map { require(it in 1L..2L); it.toInt() }.toSet()
        val trial = inbox?.let {
            require(ownerActive() && it.readGranted() && it.simGranted() && core.androidPackage.isNotEmpty())
            if (it.beta) {
                require(configuredInboxClient(core) && !scope.allSenders)
                null
            } else {
                it.currentTrial() ?: throw FlutterError("trial-required", "Arm an inbox trial first.")
            }
        }
        val senders = if (scope.allSenders) emptySet() else scope.senders.mapTo(mutableSetOf()) {
            requireNotNull(access.queryPeer(it)).address()
        }
        val config = QueryGrant(
            scope.label.trim(), senders, scope.allSenders,
            slots, scope.directions.map(SmsDirection::valueOf).toSet().also {
                if (inbox != null) require(it == setOf(SmsDirection.INBOX))
            },
            scope.fields.map(SmsField::valueOf).toSet(),
            scope.operations.map(SmsReadOperation::valueOf).toSet(), scope.verification,
            if (trial == null) window else if (window == null) trial.window else requireNotNull(window.intersect(trial.window)),
            if (inbox == null) null else slots.mapTo(mutableSetOf()) { requireNotNull(access.simId(it)) },
        )
        val installed = verifier.inspect(core.androidPackage)?.takeIf { it.allowedInboxClient() }
            ?: throw FlutterError("installation-changed", "The Android app is unavailable")
        if (request == null) {
            if (access.queryInstallation(core) != installed) {
                throw FlutterError("review-required", "Start a new request from the Android app")
            }
        } else if (access.reviewRequest(request)?.client != core || access.consumeRequest(request, installed, config) == null) {
            throw FlutterError("review-required", "Keep approval within the requested scope or start a new request from the Android app")
        }
        access.approveQuery(core, config, installed)
    }

    override suspend fun revoke(client: QueryClient) = local<Unit> {
        val core = client.core()
        if (supportsApp(core)) access.revoke(core)
    }

    override suspend fun issueToken(client: QueryClient): LoopbackLease =
        throw FlutterError("unsupported", "Only Android app connections are available.")

    override fun stop() = Unit

    private fun ownerActive(): Boolean = activity.ownerResumed &&
        activity.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == false

    private fun QueryClient.core() = DemoClient.valueOf(name)

    private fun QueryGrant.toWire() = QueryScope(label, senders.sorted(), allSenders, sims.sorted().map(Int::toLong),
        directions.map { it.name }, fields.map { it.name }, operations.map { it.name }, verification,
        window?.fromInclusive, window?.untilExclusive)

    private suspend fun <T> local(action: suspend () -> T): T = withContext(Dispatchers.IO) {
        try {
            val gate = androidSendAccessGate
            if (gate == null) action() else gate.withLock { action() }
        } catch (_: IOException) {
            throw FlutterError("access-unavailable", "Local access settings are unavailable")
        } catch (_: IllegalArgumentException) {
            throw FlutterError("invalid-grant", "Review the selected permissions")
        }
    }
}
