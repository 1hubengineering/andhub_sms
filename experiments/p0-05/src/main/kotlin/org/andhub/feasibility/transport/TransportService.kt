package org.andhub.feasibility.transport

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.cio.CIO
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.header
import io.ktor.server.request.httpMethod
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.server.ServerOptions
import io.modelcontextprotocol.kotlin.sdk.server.mcpStreamableHttp
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.ServerCapabilities
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import java.security.MessageDigest
import java.util.concurrent.Executors
import kotlin.time.Duration.Companion.seconds

internal const val ACTION_START = "org.andhub.feasibility.transport.START"
private const val ACTION_STOP = "org.andhub.feasibility.transport.STOP"
internal const val EXTRA_TOKEN = "fixtureToken"
private const val HOST = "127.0.0.1"
private const val PORT = 18765
private const val TAG = "AndHubTransportLab"
private const val CAP_BYTES = 4096
private const val LEASE_MS = 180_000L
private const val CHANNEL = "loopback-fixture"

internal data class LabSession(val token: String)

internal object LabState {
    @Volatile var session: LabSession? = null
}

class TransportService : Service() {
    private val work = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var stopEngine: (() -> Unit)? = null
    private var active: LabSession? = null
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            stopLab()
        }
    }

    override fun onCreate() {
        super.onCreate()
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(screenOff, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(screenOff, filter)
        }
    }

    override fun onBind(intent: Intent): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != ACTION_START) {
            stopLab()
            return START_NOT_STICKY
        }
        if (active != null) return START_NOT_STICKY
        val token = intent.getStringExtra(EXTRA_TOKEN)
        if (token == null || !token.matches(Regex("[a-f0-9]{48}")) || !isUnlocked()) {
            stopLab()
            return START_NOT_STICKY
        }
        showForegroundNotification()
        val session = LabSession(token)
        active = session
        LabState.session = session
        handler.postDelayed(::stopLab, LEASE_MS)
        work.execute { startServer(session) }
        return START_NOT_STICKY
    }

    private fun isUnlocked(): Boolean {
        val keyguard = getSystemService(KeyguardManager::class.java)
        val power = getSystemService(PowerManager::class.java)
        return !keyguard.isDeviceLocked && power.isInteractive
    }

    private fun live(session: LabSession) = LabState.session === session && isUnlocked()

    private fun startServer(session: LabSession) {
        try {
            val expected = "Bearer ${session.token}".toByteArray(Charsets.US_ASCII)
            val server = embeddedServer(CIO, configure = {
                connectors.clear()
                connector {
                    host = HOST
                    port = PORT
                }
                connectionIdleTimeoutSeconds = 5
            }) {
                intercept(ApplicationCallPipeline.Plugins) {
                    call.response.header(HttpHeaders.CacheControl, "no-store")
                    val headers = call.request.headers
                    val length = call.request.header(HttpHeaders.ContentLength)?.toIntOrNull()
                    val authorization = headers.getAll(HttpHeaders.Authorization)?.singleOrNull()
                    val allowed = when {
                        !live(session) -> HttpStatusCode.ServiceUnavailable
                        headers.getAll(HttpHeaders.Host)?.singleOrNull() != "$HOST:$PORT" ||
                            headers.contains(HttpHeaders.Origin) -> HttpStatusCode.Forbidden
                        authorization == null || authorization.length > 80 ||
                            !MessageDigest.isEqual(expected, authorization.toByteArray(Charsets.UTF_8)) ->
                            HttpStatusCode.Unauthorized
                        call.request.httpMethod == HttpMethod.Post &&
                            (headers.contains(HttpHeaders.TransferEncoding) ||
                                length == null || length !in 1..CAP_BYTES) -> HttpStatusCode.PayloadTooLarge
                        else -> null
                    }
                    if (allowed != null) {
                        call.respond(allowed)
                        finish()
                    }
                }
                routing {
                    get("/health") {
                        call.respondText("""{"status":"fixture-only"}""", ContentType.Application.Json)
                    }
                }
                mcpStreamableHttp(maxSessions = 8, sessionIdleTimeout = 60.seconds) {
                    fixtureServer(session)
                }
            }
            stopEngine = { server.stop(gracePeriodMillis = 0, timeoutMillis = 2_000) }
            if (!live(session)) return
            server.start(wait = false)
            Log.i(TAG, "LOOPBACK_READY")
        } catch (error: Exception) {
            Log.e(TAG, "LOOPBACK_START_FAILED ${error.javaClass.simpleName}")
            handler.post(::stopLab)
        } catch (error: LinkageError) {
            Log.e(TAG, "LOOPBACK_LINKAGE_FAILED ${error.javaClass.simpleName}")
            handler.post(::stopLab)
        }
    }

    private fun fixtureServer(session: LabSession): Server {
        val server = Server(
            Implementation("andhub-fixture-lab", "0.1.0"),
            ServerOptions(ServerCapabilities(tools = ServerCapabilities.Tools(listChanged = false))),
        )
        server.addTool(name = "sms_status", description = "Return the lab capability.") {
            fixtureResult(session, "fixture-only")
        }
        server.addTool(name = "sms_list_messages", description = "Return one fixed manufactured row.") {
            fixtureResult(session, "synthetic-row-1")
        }
        return server
    }

    private fun fixtureResult(session: LabSession, label: String) = if (live(session)) {
        CallToolResult(content = listOf(TextContent(label)))
    } else {
        CallToolResult(content = listOf(TextContent("fixture-session-unavailable")), isError = true)
    }

    private fun showForegroundNotification() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Synthetic loopback lab", NotificationManager.IMPORTANCE_LOW),
        )
        val stop = PendingIntent.getService(this, 1,
            Intent(this, TransportService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE)
        val action = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
            "Stop lab", stop,
        ).build()
        startForeground(1, Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("AndHub synthetic loopback lab")
            .setContentText("Ends on lock or after three minutes")
            .setOngoing(true).addAction(action).build())
    }

    private fun stopLab() {
        if (LabState.session === active) LabState.session = null
        stopSelf()
    }

    override fun onDestroy() {
        if (LabState.session === active) LabState.session = null
        handler.removeCallbacksAndMessages(null)
        unregisterReceiver(screenOff)
        work.execute {
            try {
                stopEngine?.invoke()
            } finally {
                Log.i(TAG, "LOOPBACK_STOPPED")
            }
        }
        work.shutdown()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
