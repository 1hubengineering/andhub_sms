package com.example.andhub_sms

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred

/** A one-shot response checkpoint for signed synthetic acceptance APKs. */
internal object ScopedQueryCheckpoint {
    private const val ACTION = "com.example.andhub_sms.SCOPED_LAB_RESPONSE"
    private class Hold(val surface: String) {
        val reached = AtomicBoolean(false)
        val release = CompletableDeferred<Unit>()
    }
    private val active = AtomicReference<Hold?>()

    fun timeout(normal: Long) = if (BuildConfig.SCOPED_LAB) 55_000L else normal

    @Suppress("DEPRECATION")
    @SuppressLint("UnspecifiedRegisterReceiverFlag") // The legacy overload runs only below API 33, with a DUMP permission guard.
    fun register(context: Context) {
        if (!BuildConfig.SCOPED_LAB) return
        val control = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.getStringExtra("command")) {
                    "arm" -> {
                        val surface = intent.getStringExtra("surface")
                        if (surface == "ANDROID") {
                            active.getAndSet(Hold(surface))?.release?.complete(Unit)
                        }
                    }
                    "release" -> active.getAndSet(null)?.release?.complete(Unit)
                }
            }
        }
        val filter = IntentFilter(ACTION)
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(control, filter, Manifest.permission.DUMP, null, Context.RECEIVER_EXPORTED)
        } else {
            context.registerReceiver(control, filter, Manifest.permission.DUMP, null)
        }
    }

    suspend fun beforeResponse(surface: String) {
        if (!BuildConfig.SCOPED_LAB) return
        val hold = active.get()?.takeIf { it.surface == surface } ?: return
        if (!hold.reached.compareAndSet(false, true)) return
        Log.i("AndHubScopedLab", "QUERY_RESPONSE_HELD_$surface")
        try {
            hold.release.await()
        } finally {
            active.compareAndSet(hold, null)
        }
    }
}
