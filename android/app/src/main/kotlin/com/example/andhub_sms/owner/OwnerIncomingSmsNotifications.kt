package com.example.andhub_sms.owner

import android.Manifest
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.example.andhub_sms.MainActivity
import org.andhub.sms.core.sms.OwnerExportText

internal object OwnerIncomingSmsNotifications {
    private const val CHANNEL = "sms-reception"
    private const val INCOMING_ID = 240
    private const val APP_TITLE = "AndHub SMS"
    private const val GENERIC_MESSAGE = "New SMS received"
    private const val MAX_PREVIEW_LENGTH = 160
    private const val MAX_SENDER_LENGTH = 80
    private val eligible = OwnerExportText.create("", "phrase", "")
    private val separators = Regex("[\\p{C}\\p{Z}\\s]+")

    @SuppressLint("MissingPermission")
    fun received(context: Context, sms: DefaultSms.SavedIncomingSms) {
        val manager = manager(context) ?: return
        runCatching {
            prepareChannel(manager)
            val ref = sms.ref
            val open = openIntent(context, ref)
            val publicVersion = builder(context, open)
                .setContentText(GENERIC_MESSAGE)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .build()
            val notification = runCatching { detailed(context, sms, open, publicVersion) }.getOrNull()
                ?: builder(context, open).setContentText(GENERIC_MESSAGE).setPublicVersion(publicVersion).build()
            if (DefaultSms.held(context)) {
                val tag = ref?.let { "incoming:${it.rowId}:${it.receivedAt}" }
                manager.notify(tag, INCOMING_ID, notification)
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun generic(context: Context, id: Int, text: String) {
        val manager = manager(context) ?: return
        runCatching {
            prepareChannel(manager)
            if (DefaultSms.held(context)) {
                manager.notify(id, builder(context, openIntent(context, null)).setContentText(text).build())
            }
        }
    }

    private fun manager(context: Context): NotificationManager? {
        if (!DefaultSms.held(context)) return null
        if (Build.VERSION.SDK_INT >= 33 && !DefaultSms.permitted(context, Manifest.permission.POST_NOTIFICATIONS)) return null
        return context.getSystemService(NotificationManager::class.java)?.takeIf { it.areNotificationsEnabled() }
    }

    private fun detailed(
        context: Context,
        sms: DefaultSms.SavedIncomingSms,
        open: PendingIntent,
        publicVersion: Notification,
    ): Notification? {
        if (!canPreview(context) || !eligible.matches(sms.body)) return null
        val preview = shortLine(sms.body, MAX_PREVIEW_LENGTH).ifBlank { return null }
        val sender = OwnerSmsConversations.contactName(context, sms.address) { canPreview(context) } ?: sms.address
        if (!canPreview(context)) return null
        val safeSender = shortLine(sender, MAX_SENDER_LENGTH).ifBlank { "Unknown sender" }
        val time = sms.ref?.receivedAt ?: System.currentTimeMillis()
        return builder(context, open)
            .setContentTitle(safeSender)
            .setContentText(preview)
            .setWhen(time)
            .setStyle(messageStyle(safeSender, preview, time))
            .setPublicVersion(publicVersion)
            .build()
    }

    private fun canPreview(context: Context): Boolean {
        if (!DefaultSms.held(context) || !DefaultSms.canReadInbox(context)) return false
        val keyguard = context.getSystemService(KeyguardManager::class.java) ?: return false
        return !keyguard.isDeviceLocked && !keyguard.isKeyguardLocked
    }

    private fun prepareChannel(manager: NotificationManager) {
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "SMS reception", NotificationManager.IMPORTANCE_DEFAULT))
    }

    private fun builder(context: Context, open: PendingIntent): Notification.Builder = Notification.Builder(context, CHANNEL)
        .setSmallIcon(android.R.drawable.sym_action_email)
        .setContentTitle(APP_TITLE)
        .setContentIntent(open)
        .setCategory(Notification.CATEGORY_MESSAGE)
        .setAutoCancel(true)
        .setVisibility(Notification.VISIBILITY_PRIVATE)

    private fun openIntent(context: Context, ref: InboxMessageRef?): PendingIntent {
        val open = if (ref == null) {
            Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        } else {
            Intent(context, OwnerSmsNotificationActivity::class.java)
                .setData(Uri.parse("andhub-sms-notification://incoming/${ref.rowId}/${ref.receivedAt}"))
                .putExtra(OwnerSmsNotificationActivity.ROW_ID, ref.rowId)
                .putExtra(OwnerSmsNotificationActivity.RECEIVED_AT, ref.receivedAt)
        }
        return PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE)
    }

    @Suppress("DEPRECATION")
    private fun messageStyle(sender: String, preview: String, time: Long): Notification.MessagingStyle =
        if (Build.VERSION.SDK_INT >= 28) {
            Notification.MessagingStyle(Person.Builder().setName("You").build())
                .addMessage(preview, time, Person.Builder().setName(sender).build())
        } else {
            Notification.MessagingStyle("You").addMessage(preview, time, sender)
        }

    private fun shortLine(value: String, limit: Int): String {
        val line = value.replace(separators, " ").trim()
        if (line.length <= limit) return line
        return line.take(limit - 1).trimEnd { it.isHighSurrogate() || it.isWhitespace() } + "…"
    }
}
