package com.example.andhub_sms.owner

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.telephony.TelephonyManager
import com.example.andhub_sms.BuildConfig
import com.example.andhub_sms.MainActivity
import java.util.UUID

internal object CallReply {
    const val OPEN = "com.example.andhub_sms.OPEN_CALL_REPLY"
    const val REQUEST_ID = "call_reply_request"
    private const val CHANNEL = "call-replies"
    private const val NOTIFICATION_ID = 243
    private const val LIFETIME_MS = 5 * 60_000L

    private data class Request(val id: String, val draft: SystemSmsDraft, val expiresAt: Long)

    private var pending: Request? = null
    private val expiry = Handler(Looper.getMainLooper())

    @Synchronized
    fun accept(context: Context, intent: Intent) {
        if (!BuildConfig.DEFAULT_SMS_QUALIFICATION || !DefaultSms.held(context) ||
            intent.action != TelephonyManager.ACTION_RESPOND_VIA_MESSAGE) return
        val uri = intent.data ?: return
        if (uri.scheme !in setOf("sms", "smsto")) return
        val address = uri.schemeSpecificPart?.takeIf { it.length <= 64 } ?: return
        val recipient = ownerSmsRecipient(address) ?: return
        val body = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
        if (body.isNotEmpty() && !validOwnerSmsBody(body)) return
        if (!DefaultSms.held(context)) return
        pending?.let { cancel(context, it.id) }
        expiry.removeCallbacksAndMessages(null)
        val request = Request(UUID.randomUUID().toString(), SystemSmsDraft(recipient, body, false, true),
            SystemClock.elapsedRealtime() + LIFETIME_MS)
        pending = request
        val id = request.id
        expiry.postDelayed({ expire(context, id) }, LIFETIME_MS)
        notify(context, request.id)
    }

    @Synchronized
    fun pendingId(context: Context): String? = live(context)?.id

    @Synchronized
    fun take(context: Context, id: String): SystemSmsDraft? {
        val request = live(context)?.takeIf { it.id == id } ?: return null
        pending = null
        expiry.removeCallbacksAndMessages(null)
        cancel(context, request.id)
        return request.draft
    }

    private fun live(context: Context): Request? {
        val request = pending ?: return null
        if (SystemClock.elapsedRealtime() < request.expiresAt && DefaultSms.held(context)) return request
        pending = null
        expiry.removeCallbacksAndMessages(null)
        cancel(context, request.id)
        return null
    }

    @Synchronized
    private fun expire(context: Context, id: String) {
        if (pending?.id == id) live(context)
    }

    private fun cancel(context: Context, id: String) {
        context.getSystemService(NotificationManager::class.java)?.cancel(id, NOTIFICATION_ID)
    }

    @SuppressLint("MissingPermission")
    private fun notify(context: Context, id: String) {
        if (Build.VERSION.SDK_INT >= 33 && !DefaultSms.permitted(context, Manifest.permission.POST_NOTIFICATIONS)) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (!manager.areNotificationsEnabled()) return
        val open = PendingIntent.getActivity(context, 0,
            Intent(context, MainActivity::class.java).setAction(OPEN).putExtra(REQUEST_ID, id)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_ONE_SHOT)
        runCatching {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Call replies", NotificationManager.IMPORTANCE_DEFAULT))
            manager.notify(id, NOTIFICATION_ID, Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.sym_action_email)
                .setContentTitle("Review call reply")
                .setContentText("Open AndHub to choose a SIM and review your message.")
                .setVisibility(Notification.VISIBILITY_SECRET)
                .setTimeoutAfter(LIFETIME_MS)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build())
        }
    }
}

class QualificationCallReplyService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent != null) runCatching { CallReply.accept(applicationContext, intent) }
        stopSelf(startId)
        return START_NOT_STICKY
    }
}
