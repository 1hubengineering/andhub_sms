package com.example.andhub_sms

import android.app.KeyguardManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.WindowManager
import com.example.andhub_sms.http.FixtureHttpApi
import com.example.andhub_sms.http.FixtureRead
import com.example.andhub_sms.http.LocalRequest
import com.example.andhub_sms.http.LoopbackSocket
import com.example.andhub_sms.http.fixtureTools
import com.example.andhub_sms.http.fixtureAuthError
import com.example.andhub_sms.owner.FlutterError
import com.example.andhub_sms.owner.LoopbackLease
import com.example.andhub_sms.owner.OwnerLoopbackApi
import com.example.andhub_sms.owner.PreviewOperation
import com.example.andhub_sms.owner.SampleClient
import java.io.IOException
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.andhub.sms.core.access.AccessDecision
import org.andhub.sms.core.access.DemoClient
import org.andhub.sms.core.access.SyntheticAccess
import org.andhub.sms.core.sms.SmsReadOperation

internal fun createOwnerLoopback(activity: MainActivity, access: SyntheticAccess): OwnerLoopbackApi =
    OwnerLoopbackDebug(activity, access)

private class OwnerLoopbackDebug(
    private val activity: MainActivity,
    private val access: SyntheticAccess,
) : QueryLoopbackHost {
    private var socket: LoopbackSocket? = null
    private var endpoint: FixtureHttpApi? = null
    private val queryEndpoints = mutableMapOf<DemoClient, FixtureHttpApi>()
    private var queryDeadline = 0L
    private val ownerHandler = Handler(Looper.getMainLooper())
    private var expiry: Runnable? = null
    private var epoch = 0L

    override fun operations() = fixtureTools.map { tool ->
        val route = tool.operation.path + if (tool.operation == FixtureRead.DETAIL) "{id}" else ""
        PreviewOperation(route, tool.name)
    }

    override suspend fun start(client: SampleClient): LoopbackLease {
        val startingEpoch = synchronized(this) { epoch }
        val (enrollment, grant) = withContext(Dispatchers.IO) {
            val enrollment = try {
                access.fixtureEnrollment(DemoClient.valueOf(client.name))
            } catch (_: IOException) {
                null
            } ?: throw FlutterError("grant-required", "Pair this simulated client before starting local HTTP.")
            val decision = access.decide(enrollment.caller, SmsReadOperation.LIST) as? AccessDecision.Allow
                ?: throw FlutterError("access-paused", "Resume the simulated grant and unlock the device.")
            enrollment to decision.grant
        }
        withContext(Dispatchers.Main.immediate) {
            if (!canServe()) throw FlutterError("preview-stopped", "Keep the unlocked owner screen open.")
            // Keep the flag through the final Flutter frame and any recents capture.
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        return withContext(Dispatchers.IO) {
            synchronized(this@OwnerLoopbackDebug) {
                if (epoch != startingEpoch || !canServe()) {
                    throw FlutterError("preview-stopped", "Keep the unlocked owner screen open.")
                }
                if (socket?.running == true) throw FlutterError("preview-active", "Stop the current preview first.")
                closeLease()
                val now = System.currentTimeMillis()
                val duration = (enrollment.expiresAt - now).coerceIn(0, 180_000)
                if (duration == 0L) throw FlutterError("grant-expired", "Renew the simulated pairing.")
                val deadline = SystemClock.elapsedRealtime() + duration
                val key = ByteArray(32).also(SecureRandom()::nextBytes)
                val bearer = Base64.getUrlEncoder().withoutPadding().encodeToString(key)
                key.fill(0)
                val api = FixtureHttpApi(access, enrollment, grant, Instant.ofEpochMilli(now + duration), bearer)
                val listener = try {
                    LoopbackSocket({ canServe() && SystemClock.elapsedRealtime() < deadline }, api::respond)
                } catch (_: IOException) {
                    throw FlutterError("bind-failed", "Could not open the localhost port.")
                } catch (_: SecurityException) {
                    throw FlutterError("bind-failed", "Android denied the localhost listener.")
                }
                val expire = Runnable {
                    synchronized(this@OwnerLoopbackDebug) {
                        if (socket === listener) stop()
                    }
                }
                if (!ownerHandler.postDelayed(expire, (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0))) {
                    listener.close()
                    throw FlutterError("preview-stopped", "The owner screen is unavailable.")
                }
                expiry = expire
                socket = listener
                endpoint = api
                listener.start()
                LoopbackLease(bearer, duration)
            }
        }
    }

    override suspend fun checkAccess(bearer: String): Boolean = withContext(Dispatchers.IO) {
        val active = synchronized(this@OwnerLoopbackDebug) {
            endpoint?.takeIf { socket?.running == true }
        } ?: return@withContext false
        val request = LocalRequest("GET", FixtureRead.STATUS.path, mapOf("authorization" to "Bearer $bearer"), ByteArray(0))
        val permitted = active.respond(request).status == 200
        synchronized(this@OwnerLoopbackDebug) { permitted && endpoint === active && socket?.running == true }
    }

    override suspend fun issue(client: DemoClient): LoopbackLease {
        require(client == DemoClient.REST || client == DemoClient.MCP)
        val startingEpoch = synchronized(this) { epoch }
        val (enrollment, grant) = withContext(Dispatchers.IO) {
            if (access.queryGrant(client) == null) throw FlutterError("grant-required", "Approve this query client first.")
            val existing = access.fixtureEnrollment(client) ?: throw FlutterError("grant-required", "Approve this query client first.")
            if (access.decide(existing.caller, null) !is AccessDecision.Allow) {
                throw FlutterError("access-paused", "Resume sharing and unlock the device.")
            }
            access.rotate(client)
            val enrolled = access.fixtureEnrollment(client) ?: throw FlutterError("grant-required", "Approve this query client first.")
            val decision = access.decide(enrolled.caller, null) as? AccessDecision.Allow
                ?: throw FlutterError("access-paused", "Resume sharing and unlock the device.")
            enrolled to decision.grant
        }
        withContext(Dispatchers.Main.immediate) {
            if (!canServe()) throw FlutterError("preview-stopped", "Keep the unlocked owner screen open.")
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        return withContext(Dispatchers.IO) {
            synchronized(this@OwnerLoopbackDebug) {
                if (epoch != startingEpoch || !canServe()) throw FlutterError("preview-stopped", "Keep the owner screen open.")
                if (endpoint != null && socket?.running == true) throw FlutterError("preview-active", "Stop the legacy HTTP preview first.")
                if (socket?.running != true) {
                    closeLease()
                    val deadline = SystemClock.elapsedRealtime() + 180_000
                    val listener = try {
                        LoopbackSocket({ canServe() && SystemClock.elapsedRealtime() < deadline }, ::serveQuery)
                    } catch (_: IOException) {
                        throw FlutterError("bind-failed", "Could not open the localhost port.")
                    } catch (_: SecurityException) {
                        throw FlutterError("bind-failed", "Android denied the localhost listener.")
                    }
                    val expire = Runnable {
                        synchronized(this@OwnerLoopbackDebug) { if (socket === listener) stop() }
                    }
                    if (!ownerHandler.postDelayed(expire, 180_000)) {
                        listener.close()
                        throw FlutterError("preview-stopped", "The owner screen is unavailable.")
                    }
                    queryDeadline = deadline
                    expiry = expire
                    socket = listener
                    listener.start()
                }
                val duration = queryDeadline - SystemClock.elapsedRealtime()
                if (duration <= 0) throw FlutterError("preview-stopped", "Start a new preview.")
                val key = ByteArray(32).also(SecureRandom()::nextBytes)
                val bearer = Base64.getUrlEncoder().withoutPadding().encodeToString(key)
                key.fill(0)
                queryEndpoints[client] = FixtureHttpApi(access, enrollment, grant,
                    Instant.ofEpochMilli(System.currentTimeMillis() + duration), bearer, client)
                LoopbackLease(bearer, duration)
            }
        }
    }

    private fun serveQuery(request: LocalRequest): com.example.andhub_sms.http.LocalResponse {
        val active = synchronized(this) { queryEndpoints.values.firstOrNull { it.accepts(request) } }
            ?: return fixtureAuthError(request.authorization == null)
        val result = active.respond(request)
        return synchronized(this) {
            if (active in queryEndpoints.values) result else fixtureAuthError(false)
        }
    }

    @Synchronized override fun stop() {
        epoch++
        closeLease()
    }

    private fun closeLease() {
        expiry?.let(ownerHandler::removeCallbacks)
        expiry = null
        socket?.close()
        socket = null
        endpoint = null
        queryEndpoints.clear()
        queryDeadline = 0
    }

    private fun canServe(): Boolean {
        if (!activity.ownerResumed) return false
        val power = activity.getSystemService(PowerManager::class.java) ?: return false
        val keyguard = activity.getSystemService(KeyguardManager::class.java) ?: return false
        return power.isInteractive && !keyguard.isKeyguardLocked && !keyguard.isDeviceLocked
    }
}
