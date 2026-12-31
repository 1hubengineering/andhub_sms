package org.andhub.sms.platform

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SmsManager
import android.telephony.SubscriptionManager

/** Android radio adapter. A caller must durably claim an approved action before invoking it. */
class AndroidSmsDispatch(private val context: Context) {
    data class Route(val slot: Int, val subscription: Int)

    enum class Attempt { INVOKED, NOT_INVOKED, UNKNOWN }

    fun permitted(): Boolean = missingPermissions(context).isEmpty()

    @SuppressLint("MissingPermission")
    fun resolve(slot: Int): Route? {
        if (!permitted() || slot !in 1..2) return null
        return try {
            val subscriptions = context.getSystemService(SubscriptionManager::class.java) ?: return null
            val active = subscriptions.getActiveSubscriptionInfoForSimSlotIndex(slot - 1) ?: return null
            if (active.simSlotIndex != slot - 1 || active.subscriptionId < 0) return null
            Route(slot, active.subscriptionId)
        } catch (_: RuntimeException) {
            null
        }
    }

    fun suggestedSlot(routes: List<Route>): Int? {
        val defaultSubscription = runCatching { SubscriptionManager.getDefaultSmsSubscriptionId() }.getOrNull()
        return routes.firstOrNull { it.subscription == defaultSubscription }?.slot ?: routes.singleOrNull()?.slot
    }

    fun fitsSingleSegment(route: Route, body: String): Boolean {
        if (resolve(route.slot) != route) return false
        val manager = manager(route) ?: return false
        return runCatching { manager.divideMessage(body).size == 1 }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    fun submit(route: Route, recipient: String, body: String, result: PendingIntent): Attempt {
        if (resolve(route.slot) != route) return Attempt.NOT_INVOKED
        val manager = manager(route) ?: return Attempt.NOT_INVOKED
        if (!runCatching { manager.divideMessage(body).size == 1 }.getOrDefault(false)) return Attempt.NOT_INVOKED
        if (resolve(route.slot) != route) return Attempt.NOT_INVOKED
        return try {
            manager.sendTextMessage(recipient, null, body, result, null)
            Attempt.INVOKED
        } catch (_: RuntimeException) {
            Attempt.UNKNOWN
        }
    }

    @Suppress("DEPRECATION")
    private fun manager(route: Route): SmsManager? =
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                context.getSystemService(SmsManager::class.java)?.createForSubscriptionId(route.subscription)
            } else {
                SmsManager.getSmsManagerForSubscriptionId(route.subscription)
            }
        } catch (_: RuntimeException) {
            null
        }

    companion object {
        private val requiredPermissions = arrayOf(Manifest.permission.SEND_SMS, Manifest.permission.READ_PHONE_STATE)

        fun missingPermissions(context: Context): Array<String> = requiredPermissions
            .filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            .toTypedArray()
    }
}
