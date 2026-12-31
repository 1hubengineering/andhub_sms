package com.example.andhub_sms.owner

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import com.example.andhub_sms.MainActivity
import java.util.UUID

/** The immutable notification intent targets this private activity, never the exported launcher. */
class OwnerSmsNotificationActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ref = InboxMessageRef(intent.getLongExtra(RECEIVED_AT, -1), intent.getLongExtra(ROW_ID, -1))
        val open = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (ref.valid) OwnerSmsNotificationLaunch.attach(open, ref)
        try {
            startActivity(open)
        } finally {
            finish()
        }
    }

    companion object {
        internal const val ROW_ID = "com.example.andhub_sms.owner.notification.ROW_ID"
        internal const val RECEIVED_AT = "com.example.andhub_sms.owner.notification.RECEIVED_AT"
    }
}

/** Untrusted intents to the exported launcher cannot supply a provider row reference. */
internal object OwnerSmsNotificationLaunch {
    private const val action = "com.example.andhub_sms.owner.OPEN_SMS_NOTIFICATION"
    private const val tokenExtra = "com.example.andhub_sms.owner.notification.TOKEN"
    private const val ttlMs = 30_000L
    private data class Handoff(val token: String, val ref: InboxMessageRef, val expiresAt: Long)
    private var pending: Handoff? = null

    @Synchronized
    fun attach(intent: Intent, ref: InboxMessageRef) {
        val handoff = Handoff(UUID.randomUUID().toString(), ref, SystemClock.elapsedRealtime() + ttlMs)
        pending = handoff
        intent.setAction(action).putExtra(tokenExtra, handoff.token)
    }

    @Synchronized
    fun take(intent: Intent?): InboxMessageRef? {
        if (intent?.action != action) return null
        val handoff = pending ?: return null
        if (SystemClock.elapsedRealtime() >= handoff.expiresAt) {
            pending = null
            return null
        }
        if (intent.getStringExtra(tokenExtra) != handoff.token) return null
        pending = null
        return handoff.ref
    }
}
