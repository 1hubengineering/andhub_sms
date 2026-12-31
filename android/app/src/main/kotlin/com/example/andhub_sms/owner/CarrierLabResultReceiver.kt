package com.example.andhub_sms.owner

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteException
import com.example.andhub_sms.BuildConfig
import com.example.andhub_sms.FoundationApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class CarrierLabResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if ((!BuildConfig.CARRIER_LAB && !BuildConfig.OWNER_SMS) || intent.action != CARRIER_SENT_ACTION) return
        val action = intent.data?.takeIf { it.scheme == "andhub-callback" && it.host == "carrier" }?.lastPathSegment
            ?: return
        val app = context.applicationContext as FoundationApplication
        val lab = app.smsComposer ?: app.sendLab ?: return
        val result = resultCode
        val sent = if (BuildConfig.DEFAULT_SMS_QUALIFICATION) SentSmsPayload.from(intent) else null
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                lab.recordCarrierResult(action, result, sent)
            } catch (_: SQLiteException) {
                // The durable claim remains uncertain if its callback cannot be recorded.
            } finally {
                pending.finish()
            }
        }
    }
}

internal data class SentSmsPayload(val recipient: String, val body: String, val subscription: Int) {
    fun attach(intent: Intent) {
        intent.putExtra(RECIPIENT, recipient).putExtra(BODY, body).putExtra(SUBSCRIPTION, subscription)
    }

    companion object {
        private const val RECIPIENT = "sent_recipient"
        private const val BODY = "sent_body"
        private const val SUBSCRIPTION = "sent_subscription"

        fun from(intent: Intent): SentSmsPayload? {
            val recipient = intent.getStringExtra(RECIPIENT)?.takeIf(String::isNotBlank) ?: return null
            val body = intent.getStringExtra(BODY)?.takeIf { it.isNotBlank() && it.length <= 160 } ?: return null
            val subscription = intent.getIntExtra(SUBSCRIPTION, -1)
            return if (subscription >= 0) SentSmsPayload(recipient, body, subscription) else null
        }
    }
}
